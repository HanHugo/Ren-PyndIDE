package com.renpy.mobile.kernel

import com.renpy.mobile.core.kernel.JobCenter
import com.renpy.mobile.core.kernel.JobSnapshot
import com.renpy.mobile.core.kernel.ServiceKey
import com.renpy.mobile.engine.ApkBuilder
import com.renpy.mobile.engine.EngineBridge
import com.renpy.mobile.engine.PreviewLauncher
import com.renpy.mobile.model.LogLevel
import com.renpy.mobile.project.ProjectInfo

/** 引擎域在内核 ServiceHub 中注册的强类型服务键（模块只通过这些接口交互，不再摸全局单例）。 */
object KernelEngineServices {
    val Compile = ServiceKey<CompileEngineService>("engine.compile.service")
    val Package = ServiceKey<PackageBuildService>("build.package.service")
    val Preview = ServiceKey<PreviewEngineService>("preview.session.service")
    val RuntimeEnv = ServiceKey<RuntimeEnvService>("engine.runtime.service")
}

interface CompileEngineService {
    fun activeJob(): JobSnapshot?
    fun cancelActive(): Boolean
    /**
     * 在内核互斥域 engine.compile 下编译项目（含一次偶发 native SIGSEGV 自动重试策略）。
     * 与打包前预编译共用同一互斥域，杜绝并发编译互杀 CompileService 子进程。
     */
    suspend fun compile(
        project: ProjectInfo,
        onLog: (LogLevel, String) -> Unit = { _, _ -> },
        onProgress: (done: Int, total: Int, file: String, phase: String) -> Unit = { _, _, _, _ -> },
    ): EngineBridge.CompileResult
}

interface PackageBuildService {
    /** 当前正在运行的打包任务（跨页面切换后重新进入仍可取到）。 */
    fun activeJob(): JobSnapshot?
    /** 最近一次打包任务（含终态快照，供重进页面恢复阶段/进度/完成弹窗）。 */
    fun currentJob(): JobSnapshot?
    fun logsFor(jobId: String): List<String>
    /**
     * 在内核 JobCenter 中启动独立打包任务（立即返回 jobId，任务不依赖调用方 UI 协程存活）。
     * 预编译与 ApkBuilder.build 都在同一内核任务生命周期内，取消时杀编译树与打包树。
     */
    fun startBuild(project: ProjectInfo, config: ApkBuilder.BuildConfig): String
    fun cancelCurrent(): Boolean
}

interface PreviewEngineService {
    fun latestJob(): JobSnapshot?
    suspend fun launch(
        projectPath: String,
        debugEnabled: Boolean,
        skipCompile: Boolean = true,
    ): PreviewLauncher.Result
}

interface RuntimeEnvService {
    fun isSdkReady(): Boolean
    fun sdkBasePath(): String?
    fun isTermuxBootstrapInstalled(): Boolean
    fun isBuildToolchainInstalled(): Boolean
}
