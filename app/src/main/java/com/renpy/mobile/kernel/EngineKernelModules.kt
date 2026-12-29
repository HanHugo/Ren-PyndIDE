package com.renpy.mobile.kernel

import android.content.Context
import com.renpy.mobile.core.kernel.CoreServices
import com.renpy.mobile.core.kernel.EventBus
import com.renpy.mobile.core.kernel.IdeModule
import com.renpy.mobile.core.kernel.JobCenter
import com.renpy.mobile.core.kernel.JobDomainBusyException
import com.renpy.mobile.core.kernel.JobSnapshot
import com.renpy.mobile.core.kernel.JobState
import com.renpy.mobile.core.kernel.ModuleContext
import com.renpy.mobile.core.kernel.ModuleDescriptor
import com.renpy.mobile.core.kernel.PreviewStateChangedEvent
import com.renpy.mobile.core.kernel.ServiceHub
import com.renpy.mobile.engine.ApkBuilder
import com.renpy.mobile.engine.CompileService
import com.renpy.mobile.engine.EngineBridge
import com.renpy.mobile.engine.PreviewLauncher
import com.renpy.mobile.installer.BuildToolchainInstaller
import com.renpy.mobile.model.LogLevel
import com.renpy.mobile.project.ProjectInfo
import com.renpy.mobile.termux.TermuxBootstrap
import java.io.File

/**
 * Android 引擎域官方内核模块集合（由 RenPyKernel.init 作为 extraModules 注入 IdeKernel）。
 * 依赖规则：
 * - JobCenter 从 ServiceHub 的 CoreServices.JobCenterService 获取（不碰全局单例）；
 * - build.package 在编译阶段通过 CompileEngineService 预编译，与编辑器编译共用互斥域 engine.compile。
 */
fun androidEngineModules(appContext: Context): List<IdeModule> {
    val ctx = appContext.applicationContext
    return listOf(
        compileModule(ctx),
        buildPackageModule(ctx),
        buildPreviewModule(ctx),
        object : IdeModule {
            override val descriptor = ModuleDescriptor(id = "engine.runtime", capabilities = setOf("runtime-info"))
            private var hub: ServiceHub? = null
            override fun onLoad(moduleCtx: ModuleContext) {
                hub = moduleCtx.services
                moduleCtx.services.register(
                    KernelEngineServices.RuntimeEnv,
                    object : RuntimeEnvService {
                        override fun sdkBasePath(): String? = EngineBridge.sdkBase(ctx)?.absolutePath
                        override fun isSdkReady(): Boolean = sdkBasePath()?.let { File(it, "renpy.py").isFile } == true
                        override fun isTermuxBootstrapInstalled(): Boolean = TermuxBootstrap.isInstalled(ctx)
                        override fun isBuildToolchainInstalled(): Boolean = BuildToolchainInstaller.isInstalled()
                    },
                )
            }
            override fun onUnload() {
                runCatching { hub?.unregister(KernelEngineServices.RuntimeEnv) }
            }
        },
    )
}

private fun compileModule(ctx: Context): IdeModule = object : IdeModule {
    override val descriptor = ModuleDescriptor(id = "engine.compile", capabilities = setOf("compile"))
    private var hub: ServiceHub? = null
    private var impl: CompileEngineService? = null

    override fun onLoad(moduleCtx: ModuleContext) {
        hub = moduleCtx.services
        val jc = moduleCtx.services.require(CoreServices.JobCenterService)
        val created = object : CompileEngineService {
            override fun activeJob(): JobSnapshot? = jc.activeForDomain("engine.compile")

            override fun cancelActive(): Boolean {
                val active = activeJob() ?: return false
                val ok = jc.cancel(active.id)
                CompileService.cancel(ctx)
                CompileService.cancelExternalTree(ctx)
                return ok
            }

            override suspend fun compile(
                project: ProjectInfo,
                onLog: (LogLevel, String) -> Unit,
                onProgress: (Int, Int, String, String) -> Unit,
            ): EngineBridge.CompileResult {
                val snap = try {
                    jc.runExclusive(
                        kind = "compile",
                        domain = "engine.compile",
                        label = "编译 ${project.name}",
                        timeoutMs = 15L * 60_000L,
                        initialStage = "准备编译环境",
                    ) { jobCtx ->
                        jobCtx.onCancel {
                            CompileService.cancel(ctx)
                            CompileService.cancelExternalTree(ctx)
                        }
                        val runOnce = suspend {
                            EngineBridge.compile(
                                context = ctx,
                                project = project,
                                onLog = { level, msg ->
                                    jobCtx.log(msg)
                                    onLog(level, msg)
                                },
                                onProgress = { done, total, file, phase ->
                                    val p = if (total > 0) done.toFloat() / total else 0f
                                    jobCtx.updateProgress(p, phase)
                                    onProgress(done, total, file, phase)
                                },
                            )
                        }
                        var r = runOnce()
                        jobCtx.checkCancelled()
                        if (!r.success && r.message.contains("NATIVE_CRASH")) {
                            jobCtx.log("引擎 native 崩溃，自动重试一次…")
                            onLog(LogLevel.WARNING, "引擎 native 崩溃，自动重试一次…")
                            r = runOnce()
                        }
                        jobCtx.storeResult(r)
                        jobCtx.setMessage(r.message)
                        jobCtx.setPayload(r.rpycCount.toString())
                    }
                } catch (busy: JobDomainBusyException) {
                    return EngineBridge.CompileResult(
                        false, LogLevel.WARNING,
                        "已有另一个编译任务正在运行（${busy.runningJobLabel}），请等待完成或先取消", 0,
                    )
                }
                return when (snap.state) {
                    JobState.SUCCEEDED -> (jc.resultOf(snap.id) as? EngineBridge.CompileResult)
                        ?: EngineBridge.CompileResult(false, LogLevel.ERROR, snap.message, 0)
                    JobState.TIMED_OUT -> EngineBridge.CompileResult(false, LogLevel.ERROR, "编译超时已终止子进程", 0)
                    JobState.CANCELLED -> EngineBridge.CompileResult(false, LogLevel.WARNING, "编译已取消", 0)
                    else -> EngineBridge.CompileResult(false, LogLevel.ERROR, snap.message.ifEmpty { "编译失败" }, 0)
                }
            }
        }
        impl = created
        moduleCtx.services.register(KernelEngineServices.Compile, created)
    }

    override fun onUnload() {
        runCatching { impl?.cancelActive() }
        runCatching { hub?.unregister(KernelEngineServices.Compile) }
        impl = null
        hub = null
    }
}

private fun buildPackageModule(ctx: Context): IdeModule = object : IdeModule {
    override val descriptor = ModuleDescriptor(
        id = "build.package",
        dependencies = setOf("engine.compile"),
        capabilities = setOf("package"),
    )
    private var hub: ServiceHub? = null

    override fun onLoad(moduleCtx: ModuleContext) {
        hub = moduleCtx.services
        val jc = moduleCtx.services.require(CoreServices.JobCenterService)
        val compileService = moduleCtx.services.require(KernelEngineServices.Compile)
        moduleCtx.services.register(
            KernelEngineServices.Package,
            object : PackageBuildService {
                override fun activeJob(): JobSnapshot? = jc.activeForDomain("build.package")
                override fun currentJob(): JobSnapshot? = jc.latestForKind("package")
                override fun logsFor(jobId: String): List<String> = jc.logs(jobId)

                override fun startBuild(project: ProjectInfo, config: ApkBuilder.BuildConfig): String {
                    val started = jc.start(
                        kind = "package",
                        domain = "build.package",
                        label = "打包 ${config.appName.ifBlank { project.name }}",
                        timeoutMs = 30L * 60_000L,
                        initialStage = "准备打包环境",
                    ) { jobCtx ->
                        jobCtx.onCancel {
                            ApkBuilder.cancelCurrentBuildAsync(ctx)
                            CompileService.cancel(ctx)
                            CompileService.cancelExternalTree(ctx)
                        }
                        jobCtx.log("检查并编译最新脚本…")
                        jobCtx.updateProgress(0f, "编译：准备中…")
                        val pre = compileService.compile(
                            project = project,
                            onLog = { level, msg ->
                                jobCtx.log("[${level.name}] $msg")
                            },
                            onProgress = { done, total, _, phase ->
                                val scaled = if (total > 0) (done.toFloat() / total) * 0.3f else 0f
                                jobCtx.updateProgress(scaled, "编译：$phase")
                            },
                        )
                        jobCtx.checkCancelled()
                        if (!pre.success) {
                            jobCtx.log("编译失败，已中止打包")
                            throw IllegalStateException(pre.message.ifEmpty { "编译失败，无法打包" })
                        }

                        jobCtx.updateProgress(0.31f, "开始打包…")
                        jobCtx.log("编译通过，开始 RAPT 打包…")
                        val result = ApkBuilder.build(
                            context = ctx,
                            project = project,
                            config = config,
                            onLog = { s -> jobCtx.log(s) },
                            onProgress = { st, pct ->
                                jobCtx.updateProgress(pct.coerceIn(0, 100) / 100f, st.label, pct)
                            },
                        )
                        jobCtx.checkCancelled()
                        jobCtx.setMessage(result.message)
                        jobCtx.setPayload(result.apkPath.orEmpty())
                        jobCtx.storeResult(result.apkPath)
                        if (!result.success) {
                            throw IllegalStateException(result.message.ifEmpty { "打包失败" })
                        }
                    }
                    return started.jobId
                }

                override fun cancelCurrent(): Boolean {
                    val active = activeJob() ?: return false
                    return jc.cancel(active.id)
                }
            },
        )
    }

    override fun onUnload() {
        runCatching { jcCancelPackages() }
        runCatching { ApkBuilder.cancelCurrentBuildAsync(ctx) }
        runCatching { hub?.unregister(KernelEngineServices.Package) }
        hub = null
    }

    private fun jcCancelPackages() {
        val hub = hub ?: return
        hub.require(CoreServices.JobCenterService).cancelDomain("build.package")
    }
}

private fun buildPreviewModule(ctx: Context): IdeModule = object : IdeModule {
    override val descriptor = ModuleDescriptor(
        id = "preview.session",
        dependencies = setOf("engine.compile"),
        capabilities = setOf("preview"),
    )
    private var hub: ServiceHub? = null
    private var events: EventBus? = null

    override fun onLoad(moduleCtx: ModuleContext) {
        hub = moduleCtx.services
        events = moduleCtx.events
        val jc = moduleCtx.services.require(CoreServices.JobCenterService)
        moduleCtx.services.register(
            KernelEngineServices.Preview,
            object : PreviewEngineService {
                override fun latestJob(): JobSnapshot? = jc.latestForKind("preview")

                override suspend fun launch(
                    projectPath: String,
                    debugEnabled: Boolean,
                    skipCompile: Boolean,
                ): PreviewLauncher.Result {
                    val snap = try {
                        jc.runExclusive(
                            kind = "preview",
                            domain = "preview.session",
                            label = "启动游戏预览",
                            timeoutMs = 10L * 60_000L,
                            initialStage = "准备预览环境",
                        ) { jobCtx ->
                            jobCtx.updateProgress(0.2f, "检查调试钩子与脚本")
                            val r = PreviewLauncher.launch(
                                context = ctx,
                                projectPath = projectPath,
                                debugEnabled = debugEnabled,
                                skipCompile = skipCompile,
                            )
                            jobCtx.storeResult(r)
                            jobCtx.setMessage(r.message)
                            jobCtx.setPayload(r.detail)
                            if (r.ok) {
                                events?.post(PreviewStateChangedEvent("RUNNING", logPath = projectPath))
                            }
                        }
                    } catch (busy: JobDomainBusyException) {
                        return PreviewLauncher.Result(false, "已有预览启动任务正在执行，请稍候")
                    }
                    return when (snap.state) {
                        JobState.SUCCEEDED -> (jc.resultOf(snap.id) as? PreviewLauncher.Result)
                            ?: PreviewLauncher.Result(false, snap.message)
                        JobState.CANCELLED, JobState.TIMED_OUT ->
                            PreviewLauncher.Result(false, if (snap.state == JobState.TIMED_OUT) "预览启动超时" else "预览启动已取消")
                        else -> PreviewLauncher.Result(false, snap.message.ifEmpty { "预览启动失败" })
                    }
                }
            },
        )
    }

    override fun onUnload() {
        runCatching { hub?.require(CoreServices.JobCenterService)?.cancelDomain("preview.session") }
        runCatching { hub?.unregister(KernelEngineServices.Preview) }
        hub = null
        events = null
    }
}
