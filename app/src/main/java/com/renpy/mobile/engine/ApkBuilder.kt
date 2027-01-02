package com.renpy.mobile.engine

import android.content.Context
import android.util.Base64
import com.renpy.mobile.installer.BuildToolchainInstaller
import com.renpy.mobile.installer.Live2dManager
import com.renpy.mobile.project.ProjectInfo
import com.renpy.mobile.termux.TermuxBootstrap
import com.renpy.mobile.termux.TermuxSessionManager
import com.renpy.mobile.core.kernel.ActiveBuildRegistry
import com.renpy.mobile.core.kernel.ProcessCancelToken
import com.renpy.mobile.core.kernel.ProcessPidRegistry
import com.renpy.mobile.core.kernel.SupervisedProcessRunner
import com.renpy.mobile.core.diagnostic.BuildErrorParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import com.renpy.mobile.i18n.t

/**
 * 设备端 APK 打包器。
 *
 * 复用 Ren'Py 官方 RAPT（rapt.zip）+ Termux arm64 工具链，完全绕开 PC：
 *
 * 流程：
 *  1) 组装标准 Ren'Py distribution 目录（game/ + renpy/ + lib/ + main.py），
 *     其中 game/ 直接来自项目（编译后的 .rpyc + 资源），renpy/lib 来自 SDK。
 *  2) 生成 android.json 配置（包名/名称/版本/方向）。
 *  3) 生成签名密钥 android.keystore（keytool，alias=android，密码=android）。
 *  4) 用 Termux 的 Python 执行驱动脚本：设置 rapt.plat 路径，调用
 *     rapt.build.build() 生成 gradle 工程并构建 APK。
 *  5) 通过自定义 Interface 拦截 gradlew 调用，在构建前把 arm64 aapt2 路径和
 *     Maven 镜像写进 gradle.properties / local.properties（关键适配）。
 *  6) 产出 APK 复制到项目 apk-out/ 目录。
 *
 * 所有进度/日志通过 [onProgress] / [onLog] 回传。
 */
object ApkBuilder {

    data class BuildConfig(
        val packageName: String,
        val appName: String,
        val version: String,
        val orientation: String = "sensorLandscape",
        val iconName: String = appName,
        /** 自定义图标绝对路径（项目 .apk-assets/icon.png），空表示用默认图标。 */
        val iconPath: String = "",
        /** 自定义启动图绝对路径（项目 .apk-assets/splash.png），空表示用默认启动图。 */
        val splashPath: String = "",
        /** 签名模式：auto=自动生成 android.keystore（默认）；custom=使用用户导入的 keystore。 */
        val signingMode: String = "auto",
        /** 自定义 keystore 绝对路径（私有目录或用户选择的 keystore 绝对路径），custom 模式必填。 */
        val keystorePath: String = "",
        /** 自定义签名别名。 */
        val keyAlias: String = "android",
        /** keystore 存储口令。 */
        val storePassword: String = "android",
        /** 别名口令。 */
        val keyPassword: String = "android",
        /** 是否注入 Live2D Cubism Core 原生库（需用户已导入 SDK）。 */
        val live2dEnabled: Boolean = false,
        /** 构建模式：debug 会在生成的游戏 APK 内注入 DebugGameProvider（暴露私有 game 目录），release 不注入。 */
        val buildMode: String = "release",
    )

    data class BuildResult(
        val success: Boolean,
        val message: String,
        val apkPath: String? = null,
        /** 失败时提炼出的真实错误行（来自完整 build.log 或异常堆栈）。 */
        val errorLines: List<String> = emptyList(),
        /** 完整 build.log 文件路径（位于应用私有目录，供导出完整日志使用）。 */
        val logPath: String = "",
    )

    /** 打包阶段（供 UI 显示进度）。 */
    enum class Stage(val label: String) {
        PREPARE(t("准备打包环境")),
        DISTRIBUTION(t("组装游戏发布目录")),
        CONFIGURE(t("写入打包配置")),
        KEYSTORE(t("生成签名密钥")),
        GENERATE_PROJECT(t("生成 Android 工程")),
        BUILD_APK(t("编译 APK")),
        FINISH(t("收尾")),
    }

    private val COMPILE_LINE = Regex(""" Compiling|\.rpyc|BUILD SUCCESSFUL|BUILD FAILED|FAILURE:|error:|Exception|Traceback""", RegexOption.IGNORE_CASE)

    /** 打包工作目录。 */
    fun workDir(context: Context) = File(context.cacheDir, "apk-build").apply { mkdirs() }

    private const val BUILD_PID_FILE = "package-build.pid"
    const val DEFAULT_BUILD_TIMEOUT_MS = 25L * 60_000L

    /** 应用级 UI 打包协程域：切换底部标签不销毁，避免后台打包变成无主孤儿。 */
    val uiBuildScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    fun isBuildRunning(): Boolean = ActiveBuildRegistry.isActive()

    /** 非阻塞取消打包：先置取消令牌触发异步杀树，再异步清理任何跨进程重启残留的 pid 记录树。 */
    fun cancelCurrentBuildAsync(context: Context): Boolean {
        val pidFile = File(workDir(context), BUILD_PID_FILE)
        val hadRecorded = ProcessPidRegistry.isRecordedAlive(pidFile)
        val activeCancelled = ActiveBuildRegistry.cancelActive()
        Thread({
            runCatching { ProcessPidRegistry.killRecordedTree(pidFile) }
        }, "apk-build-cancel-cleanup").apply { isDaemon = true; start() }
        return activeCancelled || hadRecorded
    }

    /**
     * 执行一次打包。调用方需保证：SDK 已装、工具链已装、项目已编译（有 rpyc）。
     * 本函数阻塞式跑在调用方的 IO 协程里。
     */
    suspend fun build(
        context: Context,
        project: ProjectInfo,
        config: BuildConfig,
        onLog: (String) -> Unit,
        onProgress: (stage: Stage, percent: Int) -> Unit,
        timeoutMs: Long = DEFAULT_BUILD_TIMEOUT_MS,
    ): BuildResult = withContext(Dispatchers.IO) {
        val buildToken = ProcessCancelToken()
        if (!ActiveBuildRegistry.tryAcquire(buildToken)) {
            val busyMsg = t("已有另一个打包任务正在运行，请先取消或等待其完成")
            onLog(busyMsg)
            return@withContext BuildResult(false, busyMsg)
        }
        val runTag = System.currentTimeMillis().toString(36).uppercase()
        val work = workDir(context).apply { mkdirs() }
        val logFile = File(work, "build.log")
        val buildT0 = System.currentTimeMillis()
        val runHeader = "[build] runTag=$runTag builder=0.6.0.8"
        logFile.writeText(runHeader + "\n")
        onLog(runHeader)
        onLog("[apk] 任务启动：${config.appName} v${config.version}（${config.packageName}），屏幕方向=${config.orientation}，签名方式=${if (config.signingMode == "custom") "自定义密钥" else "自动默认密钥"}")

        fun earlyFail(msg: String): BuildResult {
            onLog(msg)
            runCatching { logFile.appendText(msg + "\n") }
            return BuildResult(false, msg, logPath = logFile.absolutePath)
        }

        try {
            if (!BuildToolchainInstaller.isInstalled()) {
                return@withContext earlyFail(t("打包工具链未安装，请先在设置中安装"))
            }
            if (!TermuxBootstrap.isInstalled(context)) {
                return@withContext earlyFail(t("Termux 环境未安装"))
            }
            val sdkBase = EngineBridge.sdkBase(context)
                ?: return@withContext earlyFail(t("未找到 Ren'Py SDK"))
            val raptBase = findRaptDir(context)
                ?: return@withContext earlyFail(t("未安装 RAPT 打包工具：请到「设置 → SDK 管理」下载安装 Android 打包工具 RAPT（约 69MB）"))
            if (!File(raptBase, "buildlib/rapt/build.py").exists()) {
                return@withContext earlyFail(t("RAPT 目录不完整：缺少 buildlib/rapt/build.py"))
            }

            // ── Live2D Core 库状态：注入开关 + 内容指纹（参与缓存判定）──
            // RAPT 的 copy_libs() 每次 build 从 prototype/renpyandroid/src/main/jniLibs 覆盖到
            // project，因此注入 prototype 即可让 Core 库随 gradle 打包进 APK 的 lib/<abi>/。
            val live2dInject = config.live2dEnabled && Live2dManager.isInstalled(context)
            val live2dFp = if (live2dInject) Live2dManager.fingerprint(context) else "off"

            // ── 打包缓存：配置 + 图标/启动图 + 游戏内容 + SDK + Live2D 全一致则直接复用上次 APK ──
            // 命中时跳过整个 Gradle 构建（分钟级），这是提速的关键路径。
            val fp = ApkCache.fingerprint(project, config, sdkBase.absolutePath, live2dFp)
            val cached = ApkCache.hit(project, fp)
            if (cached != null) {
                onProgress(Stage.PREPARE, 50)
                onLog("[apk] 缓存指纹 ${fp.toString().take(12)} 完全一致，命中打包缓存，跳过 Gradle 构建")
                onLog(t("打包配置与游戏内容均未变化，使用缓存 APK，跳过 Gradle 构建"))
                onProgress(Stage.FINISH, 100)
                onLog(t("打包完成（缓存）：{0}（{1} MB）", cached.name, cached.length() / 1024 / 1024))
                runCatching { logFile.appendText("使用打包缓存，跳过 Gradle 构建：" + cached.absolutePath + "\n") }
                return@withContext BuildResult(true, t("打包完成（缓存）：{0}", cached.name), cached.absolutePath)
            }
            onLog(t("未命中打包缓存（配置或游戏内容有变化），开始完整打包"))
            // 进入完整打包即视为缓存已过期；失败时不写新缓存，下次仍会重打。
            ApkCache.invalidate(project)

            // ── Live2D Core 库日志提示 ──
            if (config.live2dEnabled && !Live2dManager.isInstalled(context)) {
                onLog(t("提示：未导入 Live2D Cubism SDK，本次打包不含 Live2D 支持"))
            } else if (live2dInject) {
                onLog(t("将注入 Live2D Cubism Core 库：{0}", Live2dManager.installedAbis(context).joinToString("、")))
            }

            // ── 签名密钥校验：必须在公共目录，不可写/缺失时明确报错，绝不静默回退私有目录 ──
            try {
                SigningKeys.ensureWritable(context)
            } catch (e: Exception) {
                return@withContext earlyFail(e.message ?: t("签名密钥目录不可写"))
            }
            if (config.signingMode == "custom") {
                if (config.keystorePath.isBlank() || !File(config.keystorePath).isFile) {
                    return@withContext earlyFail(t("自定义签名密钥文件不存在，请重新导入"))
                }
                onLog(t("使用自定义签名密钥：{0}", File(config.keystorePath).name))
            } else {
                onLog(t("使用应用私有目录默认签名密钥：{0}", SigningKeys.defaultKeystorePath(context)))
            }

            val dist = File(work, "dist")
            val apkOut = File(project.path, "apk-out").apply { mkdirs() }

            onProgress(Stage.PREPARE, 5)
            onLog(t("打包目录：{0}", work.absolutePath))
            onLog("[apk] 环境路径：JAVA_HOME=${BuildToolchainInstaller.javaHome()}，ANDROID_SDK=${BuildToolchainInstaller.androidSdkDir().absolutePath}，RAPT=${raptBase.absolutePath}")

            // ── 1) 组装 distribution ──
            onProgress(Stage.DISTRIBUTION, 15)
            val distT0 = System.currentTimeMillis()
            onLog("[apk] 开始复制游戏脚本、Ren'Py 运行时与 Python 标准库到构建分发目录…")
            assembleDistribution(sdkBase, project, dist, onLog)
            val distBytes = runCatching { dist.walkTopDown().filter { it.isFile }.sumOf { it.length() } }.getOrDefault(0L)
            onLog("[apk] 分发目录组装完成：%.1f MB，耗时 %.1f 秒".format(distBytes / 1048576.0, (System.currentTimeMillis() - distT0) / 1000.0))

            // ── 1b) 写入图标/启动图资源：无论是否自选图标都生成齐 15 个密度 PNG，
            // 否则 RAPT 原型 mipmap-anydpi-v26/icon.xml 引用的 icon_background/icon_foreground 会缺失导致 AAPT2 链接失败。 ──
            onLog(t("正在生成各密度应用图标" + (if (config.iconPath.isNotEmpty()) "与启动图…" else "（默认图标）…")))
            onLog("[apk] 写入 15 个密度的 mipmap 图标资源（避免 AAPT2 链接缺资源）")
            ApkAssets.applyToDistribution(
                ApkAssets.Config(iconPath = config.iconPath, splashPath = config.splashPath),
                dist,
                raptDir = raptBase,
            )

            // ── 2) android.json（RAPT 从 distribution 目录读取，必须写到 dist）──
            onProgress(Stage.CONFIGURE, 25)
            writeAndroidJson(dist, config)
            // 同时写一份到项目根，供下次打包回显配置
            writeAndroidJson(File(project.path), config)

            // ── 2b) 把 APK 内置的 Java 信任库解到工作目录 ──
            // 驱动脚本会把它复制到 JDK 的 lib/security/cacerts（纯文件复制，秒级），
            // 避免运行时调用 keytool 逐张导入证书（在部分 ROM 上启动 JVM 会死锁/极慢）。
            val cacertsFile = File(work, "java-cacerts.jks")
            try {
                context.assets.open("java-cacerts.jks").use { input ->
                    cacertsFile.outputStream().use { out -> input.copyTo(out) }
                }
                onLog(t("已就绪 Java 信任库（{0} KB）", cacertsFile.length() / 1024))
            } catch (e: Exception) {
                onLog(t("警告：内置信任库读取失败（{0}）", e.message ?: ""))
            }

            // ── 2c) 把 APK 内置的真实 Android platform 元数据解到工作目录 ──
            // AGP 判定 platform 是否安装靠 build.prop / source.properties / package.xml
            // 等元数据。设备端 SDK 是手动拼的桩，缺这些文件 → "Build properties not found"
            // / "Failed to find target with hash string 'android-36'"。这里把从真实 SDK
            // 提取的元数据（架构无关的文本 + 纯 Java jar）解出来，驱动脚本覆盖到 android-36。
            val platformMeta = File(work, "android-platform-meta.tar")
            try {
                val cachedMeta = RemoteBundles.ensureAvailable(context, RemoteBundles.PLATFORM_META_TAR)
                cachedMeta.copyTo(platformMeta, overwrite = true)
                onLog(t("已就绪 Android platform 元数据（{0} KB）", platformMeta.length() / 1024))
            } catch (e: Exception) {
                onLog(t("警告：platform 元数据读取失败（{0}）", e.message ?: ""))
            }

            // ── 2d) 把 APK 内置的 build-tools 骨架解到工作目录 ──
            // AGP 的 BuildToolInfo.isValid() 会检查 build-tools/<rev>/ 下一整套工具文件
            // 是否存在（aapt/aidl/zipalign/lld/*-ld/core-lambda-stubs.jar 等），缺任一即
            // 判定 "Build Tools revision corrupted"。设备端只有 arm64 aapt2，这里补一套
            // 真实路径骨架（纯 Java jar 用真品，x86_64 大二进制用占位——只要求 exists）。
            val buildToolsSkeleton = File(work, "android-buildtools-35.tar")
            try {
                val cachedBt = RemoteBundles.ensureAvailable(context, RemoteBundles.BUILD_TOOLS_TAR)
                cachedBt.copyTo(buildToolsSkeleton, overwrite = true)
                onLog(t("已就绪 build-tools 骨架（{0} KB）", buildToolsSkeleton.length() / 1024))
            } catch (e: Exception) {
                onLog(t("警告：build-tools 骨架读取失败（{0}）", e.message ?: ""))
            }

            // ── 2e) 把 APK 内置的真实 android.jar 解到工作目录 ──
            // 设备端 android.jar 来自网络下载的 stubs tarball，国内直连 GitHub 常被截断，
            // 产生 zip 结构损坏（zip END header not found）→ Gradle PlatformAttrTransform 失败。
            // 这里内置一份完整副本（API 36），驱动脚本校验设备端 jar 损坏时直接覆盖，彻底离线自愈。
            val androidJarAsset = File(work, "android-api-36.jar")
            try {
                val wasCached = RemoteBundles.isCached(context, RemoteBundles.ANDROID_JAR)
                var lastPctLog = -1
                val cachedJar = RemoteBundles.ensureAvailable(context, RemoteBundles.ANDROID_JAR) { d, total, _ ->
                    if (!wasCached && total > 0L) {
                        val pct = (d * 100L / total).toInt()
                        if (pct / 10 != lastPctLog) {
                            lastPctLog = pct / 10
                            onLog(t("下载 Android API 36 桩（首次）：{0}%", pct))
                        }
                    }
                }
                cachedJar.copyTo(androidJarAsset, overwrite = true)
                onLog(t("已就绪 Android API 36 桩（{0} KB）", androidJarAsset.length() / 1024))
            } catch (e: Exception) {
                onLog(t("警告：内置 android.jar 读取失败（{0}）", e.message ?: ""))
            }

            // ── 3) 生成驱动脚本 ──
            onProgress(Stage.KEYSTORE, 35)
            val script = buildDriverScript(
                context = context,
                raptBase = raptBase,
                sdkBase = sdkBase,
                project = project,
                dist = dist,
                config = config,
                apkOut = apkOut,
                logFile = logFile,
                cacertsFile = cacertsFile,
                platformMetaFile = platformMeta,
                buildToolsFile = buildToolsSkeleton,
                androidJarFile = androidJarAsset,
                live2dEnabled = live2dInject,
                live2dCoreDir = Live2dManager.live2dRoot(context).absolutePath,
            )
            val scriptFile = File(work, "run_build.py")
            scriptFile.writeText(script)
            onLog(t("已生成打包驱动脚本") + "（${scriptFile.length()} 字节）")
            onLog("[apk] android.jar=${androidJarAsset.absolutePath}（${androidJarAsset.length() / 1024} KB），build-tools骨架=${buildToolsSkeleton.absolutePath}（${buildToolsSkeleton.length() / 1024} KB）")

            // 清理上次异常退出或进程重启留下的打包进程记录树（按 starttime 校验，不误杀无关进程）
            ProcessPidRegistry.killRecordedTree(File(workDir(context), BUILD_PID_FILE))

            // ── 4) 在 Termux 执行 ──
            onProgress(Stage.GENERATE_PROJECT, 45)
            val prefix = TermuxBootstrap.prefixDir(context).absolutePath
            val py = "$prefix/bin/python"
            val command = "cd '$prefix/bin' && $py '${scriptFile.absolutePath}' >> '${logFile.absolutePath}' 2>&1"

            onLog(t("开始运行打包（日志：build.log）…"))
            val runRes = try {
                runTermuxCommand(context, command, logFile, onLog, onProgress, buildToken, timeoutMs)
            } catch (ce: CancellationException) {
                buildToken.cancel()
                ProcessPidRegistry.killRecordedTree(File(workDir(context), BUILD_PID_FILE))
                throw ce
            }
            if (runRes.cancelled) {
                onLog(t("打包已取消，全部打包子进程已终止"))
                return@withContext BuildResult(false, t("打包已取消"))
            }
            if (runRes.timedOut) {
                val mins = timeoutMs / 60_000L
                onLog(t("打包超时（超过 {0} 分钟），已终止全部打包子进程", mins))
                return@withContext BuildResult(false, t("打包超时（超过 {0} 分钟），已自动清理子进程", mins))
            }
            val exitCode = runRes.exitCode

            onProgress(Stage.FINISH, 95)
            val tail = runCatching { if (logFile.exists()) logFile.readText().takeLast(3000) else "" }.getOrDefault("")

            // 找产出 APK
            val apks = apkOut.walkTopDown().filter { it.isFile && it.name.endsWith(".apk", true) }.toList()
            val ok = exitCode == 0 && apks.isNotEmpty()
            if (ok) {
                val apk = apks.maxByOrNull { it.lastModified() }!!
                onProgress(Stage.FINISH, 100)
                // 打包成功：写入缓存，下次配置/内容不变即可秒级复用
                val cacheApk = ApkCache.save(project, fp, apk)
                if (cacheApk != null) onLog(t("已写入打包缓存，下次无变化可直接复用"))
                val apkSha = runCatching {
                    val md = java.security.MessageDigest.getInstance("SHA-256")
                    apk.inputStream().use { ins ->
                        val buf = ByteArray(65536)
                        while (true) { val n = ins.read(buf); if (n <= 0) break; md.update(buf, 0, n) }
                    }
                    md.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
                }.getOrDefault("")
                onLog("[apk] APK 校验信息：大小 %.2f MB（${apk.length()} 字节），SHA-256=${apkSha.take(16)}…".format(apk.length() / 1048576.0))
                onLog("[apk] 产物绝对路径：${apk.absolutePath}")
                onLog("[apk] 本次完整打包总耗时 %.1f 秒".format((System.currentTimeMillis() - buildT0) / 1000.0))
                onLog(t("打包成功：{0}（{1} MB）", apk.name, apk.length() / 1024 / 1024))
                BuildResult(true, t("打包成功：{0}", apk.name), apk.absolutePath)
            } else {
                val fullLog = runCatching { if (logFile.exists()) logFile.readText() else "" }.getOrDefault("")
                val rawErrors = BuildErrorParser.extractBuildErrors(fullLog)
                val msg = BuildErrorParser.summarizeBuildFailure(exitCode, noApk = apks.isEmpty(), errors = rawErrors)
                val errLines = rawErrors.ifEmpty { listOf(msg) }
                val summaryBlock = BuildErrorParser.formatSummaryBlock(errLines)
                onLog(msg)
                onLog(summaryBlock)
                runCatching { logFile.appendText("\n\n" + summaryBlock + "\n") }
                onLog("--- 日志尾部（完整日志可点导出按钮保存） ---\n$tail")
                BuildResult(
                    success = false,
                    message = msg,
                    errorLines = errLines.ifEmpty { listOf(msg) },
                    logPath = logFile.absolutePath,
                )
            }
        } catch (ce: CancellationException) {
            buildToken.cancel()
            ProcessPidRegistry.killRecordedTree(File(workDir(context), BUILD_PID_FILE))
            throw ce
        } catch (e: Exception) {
            buildToken.cancel()
            ProcessPidRegistry.killRecordedTree(File(workDir(context), BUILD_PID_FILE))
            val sw = java.io.StringWriter()
            e.printStackTrace(java.io.PrintWriter(sw))
            val trace = sw.toString()
            val logFile = File(workDir(context), "build.log")
            runCatching { logFile.appendText("\n[IDE 打包异常堆栈]\n$trace\n") }
            val msg = "打包异常：${e.javaClass.simpleName}: ${e.message ?: t("未知错误")}"
            onLog(msg)
            onLog(trace.takeLast(2500))
            val frames = trace.lines().map { it.trim() }.filter { it.startsWith("at ") }.take(5)
            BuildResult(
                false,
                msg,
                errorLines = listOf(msg) + frames,
                logPath = logFile.absolutePath,
            )
        } finally {
            ActiveBuildRegistry.release(buildToken)
        }
    }

    /** 复制目录并跳过预览调试后门文件与 __pycache__，避免污染测试/正式 APK。 */
    private fun copyFilteredTree(src: File, dst: File, skipDebugArtifacts: Boolean, relBase: String = "") {
        if (!src.exists()) return
        val rel = if (relBase.isEmpty()) src.name else relBase
        if (com.renpy.mobile.core.project.BuildArtifactFilter.shouldSkip(rel, skipDebugArtifacts)) return
        if (src.isDirectory) {
            if (!dst.exists()) dst.mkdirs()
            val children = src.listFiles() ?: return
            for (c in children) {
                copyFilteredTree(c, File(dst, c.name), skipDebugArtifacts, "$rel/${c.name}")
            }
        } else {
            dst.parentFile?.mkdirs()
            src.copyTo(dst, overwrite = true)
        }
    }

    /** 组装 Ren'Py distribution：game/（项目） + renpy/ + lib/（SDK） + main.py。 */
    private fun assembleDistribution(sdkBase: File, project: ProjectInfo, dist: File, onLog: (String) -> Unit) {
        if (dist.exists()) dist.deleteRecursively()
        dist.mkdirs()

        // game/：直接复制项目的 game 目录（含编译后的 rpyc + 资源）
        val srcGame = File(project.path, "game")
        if (srcGame.exists()) {
            copyFilteredTree(srcGame, File(dist, "game"), skipDebugArtifacts = true)
            onLog(t("已复制游戏脚本与资源：game/"))
        } else {
            onLog(t("警告：项目 game/ 目录不存在"))
        }

        // renpy/ 与 lib/：从 SDK 复制
        val sdkRenpy = File(sdkBase, "renpy")
        if (sdkRenpy.exists()) {
            copyFilteredTree(sdkRenpy, File(dist, "renpy"), skipDebugArtifacts = false)
            onLog(t("已复制 Ren'Py 运行时：renpy/"))
        }
        val sdkLib = File(sdkBase, "lib")
        if (sdkLib.exists()) {
            copyFilteredTree(sdkLib, File(dist, "lib"), skipDebugArtifacts = false)
            onLog(t("已复制 Python 运行时：lib/"))
        }

        // main.py：用 SDK 的 renpy.py 作为标准入口
        val renpyPy = File(sdkBase, "renpy.py")
        if (renpyPy.exists()) {
            renpyPy.copyTo(File(dist, "main.py"), overwrite = true)
        }
    }

    private fun writeAndroidJson(dir: File, config: BuildConfig) {
        val json = buildString {
            append("{\n")
            append("  \"package\": \"${config.packageName.replace("\\", "\\\\").replace("\"", "\\\"")}\",\n")
            append("  \"name\": \"${config.appName.replace("\\", "\\\\").replace("\"", "\\\"")}\",\n")
            append("  \"icon_name\": \"${config.iconName.replace("\\", "\\\\").replace("\"", "\\\"")}\",\n")
            append("  \"version\": \"${config.version.replace("\"", "\\\"")}\",\n")
            append("  \"numeric_version\": 1,\n")
            append("  \"orientation\": \"${config.orientation}\",\n")
            append("  \"permissions\": [\"VIBRATE\", \"INTERNET\"],\n")
            append("  \"store\": \"none\",\n")
            // 始终启用 iconmaker：dist 中已预生成齐 15 个 android-{name}-{dpi}.png，
            // IconMaker.write_icon 全部走 shutil.copy，不触发 pygame.image 图像处理。
            append("  \"update_icons\": true,\n")
            append("  \"update_always\": true,\n")
            append("  \"update_keystores\": true\n")
            append("}\n")
        }
        File(dir, "android.json").writeText(json)
    }

    /**
     * debug 模式注入到生成游戏工程里的 DocumentsProvider 源码。
     *
     * 作用：把游戏私有目录下的 game 文件夹（Ren'Py 调试脚本目录）通过存储访问框架暴露，
     * 让 AI 助手（ide_game_debug_write）能直接把 .rpy 脚本写进去——游戏下次启动即加载新脚本，
     * 无需重新打包 APK。仅在 debug 模式注入，release 模式完全不含此类。
     *
     * [pkg] 为游戏包名，同时作为 provider 的 authority（${pkg}.debuggame）。
     */
    private fun debugProviderJava(pkg: String): String = """
package $pkg;

import android.database.Cursor;
import android.database.MatrixCursor;
import android.os.Binder;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.provider.BaseColumns;
import android.provider.DocumentsContract;
import android.provider.DocumentsProvider;
import java.io.File;

/**
 * 暴露 Ren'Py 游戏私有调试目录（filesDir/game）给存储访问框架。
 * 由 RenPyndIDE 的 AI 助手通过 SAF 直接写脚本，实现免重打包热修复。
 */
public class DebugGameProvider extends DocumentsProvider {
    public static final String AUTHORITY = "$pkg.debuggame";
    private static final String ROOT_ID = "game";
    private static final String IDE_PACKAGE = "com.renpy.mobile";

    /** 仅允许本 IDE（同签或同 applicationId 包名进程）或本应用自身 UID 访问，阻断第三方 App 直接 ContentResolver 调用。 */
    private void enforceCaller() {
        int uid = Binder.getCallingUid();
        if (uid == android.os.Process.myUid()) return;
        String[] pkgs = getContext().getPackageManager().getPackagesForUid(uid);
        if (pkgs != null) for (String p : pkgs) if (IDE_PACKAGE.equals(p)) return;
        throw new SecurityException("DebugGameProvider: caller uid " + uid + " is not allowed");
    }

    private static boolean isValidDisplayName(String name) {
        if (name == null || name.isEmpty() || name.equals(".") || name.equals("..")) return false;
        return name.indexOf('/') < 0 && name.indexOf('\\') < 0 && name.indexOf('\0') < 0;
    }
    private static final String[] ROOT_COLS = {
        DocumentsContract.Root.COLUMN_ROOT_ID,
        DocumentsContract.Root.COLUMN_FLAGS,
        DocumentsContract.Root.COLUMN_TITLE,
        DocumentsContract.Root.COLUMN_DOCUMENT_ID,
        DocumentsContract.Root.COLUMN_MIME_TYPES,
        DocumentsContract.Root.COLUMN_ICON,
    };
    private static final String[] DOC_COLS = {
        BaseColumns._ID,
        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_MIME_TYPE,
        DocumentsContract.Document.COLUMN_FLAGS,
        DocumentsContract.Document.COLUMN_SIZE,
        DocumentsContract.Document.COLUMN_LAST_MODIFIED,
    };

    @Override public boolean onCreate() { return true; }

    /** Ren'Py 私有 game 目录：filesDir/game，不存在时回退到 filesDir。 */
    private File rootDir() {
        File g = new File(getContext().getFilesDir(), "game");
        if (!g.exists()) g.mkdirs();
        return g.isDirectory() ? g : getContext().getFilesDir();
    }

    /** documentId 为相对根目录的斜杠路径；game 表示根本身。 */
    private File resolve(String id) {
        if (id == null || id.isEmpty() || id.equals(ROOT_ID)) return rootDir();
        File base = rootDir();
        File f = new File(base, id);
        try {
            String bp = base.getCanonicalPath();
            String fp = f.getCanonicalPath();
            if (!fp.equals(bp) && !fp.startsWith(bp + File.separator)) return null;
        } catch (Exception e) { return null; }
        return f;
    }

    private String docId(File f) {
        String rel = f.getAbsolutePath().replace(rootDir().getAbsolutePath(), "")
            .replace(File.separatorChar, '/').replaceAll("^/+", "");
        return rel.isEmpty() ? ROOT_ID : rel;
    }

    private String mime(String name) {
        String ext = name.contains(".") ? name.substring(name.lastIndexOf('.') + 1).toLowerCase() : "";
        switch (ext) {
            case "rpy": case "txt": case "rpyc": case "py": return "text/plain";
            case "png": return "image/png";
            case "jpg": case "jpeg": return "image/jpeg";
            case "webp": return "image/webp";
            case "ogg": case "wav": case "mp3": return "audio/*";
            default: return "application/octet-stream";
        }
    }

    @Override public Cursor queryRoots(String[] projection) {
        enforceCaller();
        MatrixCursor c = new MatrixCursor(projection == null ? ROOT_COLS : projection);
        c.newRow()
            .add(DocumentsContract.Root.COLUMN_ROOT_ID, ROOT_ID)
            .add(DocumentsContract.Root.COLUMN_FLAGS, DocumentsContract.Root.FLAG_SUPPORTS_CREATE)
            .add(DocumentsContract.Root.COLUMN_TITLE, "Ren'Py 游戏脚本")
            .add(DocumentsContract.Root.COLUMN_DOCUMENT_ID, ROOT_ID)
            .add(DocumentsContract.Root.COLUMN_MIME_TYPES, "*/*");
        return c;
    }

    private void addRow(MatrixCursor c, File f) {
        boolean dir = f.isDirectory();
        c.newRow()
            .add(BaseColumns._ID, docId(f).hashCode())
            .add(DocumentsContract.Document.COLUMN_DOCUMENT_ID, docId(f))
            .add(DocumentsContract.Document.COLUMN_DISPLAY_NAME, f.getName())
            .add(DocumentsContract.Document.COLUMN_MIME_TYPE, dir ? DocumentsContract.Document.MIME_TYPE_DIR : mime(f.getName()))
            .add(DocumentsContract.Document.COLUMN_FLAGS, dir
                ? DocumentsContract.Document.FLAG_DIR_SUPPORTS_CREATE
                : DocumentsContract.Document.FLAG_SUPPORTS_WRITE
                    | DocumentsContract.Document.FLAG_SUPPORTS_DELETE
                    | DocumentsContract.Document.FLAG_SUPPORTS_RENAME)
            .add(DocumentsContract.Document.COLUMN_SIZE, dir ? 0L : f.length())
            .add(DocumentsContract.Document.COLUMN_LAST_MODIFIED, f.lastModified());
    }

    @Override public Cursor queryDocument(String documentId, String[] projection) {
        enforceCaller();
        MatrixCursor c = new MatrixCursor(projection == null ? DOC_COLS : projection);
        File f = resolve(documentId);
        if (f != null) addRow(c, f);
        return c;
    }

    @Override public Cursor queryChildDocuments(String parentId, String[] projection, String sortOrder) {
        enforceCaller();
        MatrixCursor c = new MatrixCursor(projection == null ? DOC_COLS : projection);
        File d = resolve(parentId);
        if (d != null && d.isDirectory()) {
            File[] fs = d.listFiles();
            if (fs != null) for (File f : fs) addRow(c, f);
        }
        return c;
    }

    @Override public String getDocumentType(String documentId) {
        enforceCaller();
        File f = resolve(documentId);
        if (f == null) return "application/octet-stream";
        return f.isDirectory() ? DocumentsContract.Document.MIME_TYPE_DIR : mime(f.getName());
    }

    @Override public ParcelFileDescriptor openDocument(String documentId, String mode, CancellationSignal signal) throws java.io.FileNotFoundException {
        enforceCaller();
        File f = resolve(documentId);
        if (f == null) throw new java.io.FileNotFoundException(documentId);
        int m = ParcelFileDescriptor.MODE_READ_ONLY;
        if (mode != null && (mode.contains("w") || mode.contains("t")))
            m = ParcelFileDescriptor.MODE_READ_WRITE | ParcelFileDescriptor.MODE_CREATE | ParcelFileDescriptor.MODE_TRUNCATE;
        return ParcelFileDescriptor.open(f, m);
    }

    @Override public String createDocument(String parentId, String mimeType, String displayName) {
        enforceCaller();
        File d = resolve(parentId);
        if (d == null || !d.isDirectory() || !isValidDisplayName(displayName)) return null;
        File f = new File(d, displayName);
        try {
            File parentCanon = d.getCanonicalFile();
            File targetCanon = f.getCanonicalFile();
            if (targetCanon.getParentFile() == null || !targetCanon.getParentFile().equals(parentCanon)) return null;
        } catch (Exception e) { return null; }
        try {
            if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mimeType)) { if (!f.mkdirs()) return null; }
            else { if (!f.createNewFile()) return null; }
        } catch (Exception e) { return null; }
        return docId(f);
    }

    @Override public void deleteDocument(String documentId) {
        enforceCaller();
        File f = resolve(documentId);
        if (f != null) deleteRec(f);
    }
    private void deleteRec(File f) {
        if (f.isDirectory()) { File[] fs = f.listFiles(); if (fs != null) for (File c : fs) deleteRec(c); }
        f.delete();
    }

    @Override public String renameDocument(String documentId, String displayName) {
        enforceCaller();
        File f = resolve(documentId);
        if (f == null || f.getParentFile() == null || !isValidDisplayName(displayName)) return null;
        File t = new File(f.getParentFile(), displayName);
        try {
            File parentCanon = f.getParentFile().getCanonicalFile();
            File targetCanon = t.getCanonicalFile();
            if (targetCanon.getParentFile() == null || !targetCanon.getParentFile().equals(parentCanon)) return null;
        } catch (Exception e) { return null; }
        return f.renameTo(t) ? docId(t) : null;
    }
}
""".trimIndent()

    /**
     * 生成 Termux Python 驱动脚本。
     *
     * 关键适配：
     *  - 把 RAPT 的 buildlib 加入 sys.path，import rapt.*
     *  - 覆盖 plat.java/javac/keytool/sdk/gradlew 为 Termux 实际路径
     *  - 自定义 Interface.call：拦截 gradlew，注入 arm64 aapt2 override 与国内 Maven 镜像
     *  - 用 keytool 生成 android.keystore / bundle.keystore
     *  - 调 rapt.build.build() 产出 APK
     */
    private fun buildDriverScript(
        context: Context,
        raptBase: File,
        sdkBase: File,
        project: ProjectInfo,
        dist: File,
        config: BuildConfig,
        apkOut: File,
        logFile: File,
        cacertsFile: File,
        platformMetaFile: File,
        buildToolsFile: File,
        androidJarFile: File,
        live2dEnabled: Boolean,
        live2dCoreDir: String,
    ): String {
        val prefix = TermuxBootstrap.prefixDir(context).absolutePath
        val home = TermuxBootstrap.homeDir(context).absolutePath
        // Gradle Wrapper 的 user home 必须指向 App 私有可写目录。Java 的 user.home
        // 在 Termux 上被编译期硬编码为 /data/data/com.termux/files/home，不跟随 $HOME，
        // 不显式指定 GRADLE_USER_HOME 就会写到无权限路径 → 创建 .lck 失败。
        val gradleHome = File(home, ".gradle").absolutePath
        val javaHome = BuildToolchainInstaller.javaHome()
        val aapt2 = BuildToolchainInstaller.aapt2Path()
        val androidSdk = BuildToolchainInstaller.androidSdkDir().absolutePath
        // RAPT 官方用 <rapt>/project/gradlew（由 copy_project 从 prototype 复制生成）
        val gradlew = File(raptBase, "project/gradlew").absolutePath
        val base = project.path // 临时构建目录仍用项目根，签名密钥另走公共目录
        val version = config.version

        // ── 签名配置 ──
        // auto：用公共目录的 android.keystore（不存在则生成）；custom：用用户导入的 keystore。
        val customSign = config.signingMode == "custom" && config.keystorePath.isNotBlank()
        val keystorePath = if (customSign) config.keystorePath else SigningKeys.defaultKeystorePath(context)
        val keyAlias = if (customSign) config.keyAlias else "android"
        val storePass = if (customSign) config.storePassword else "android"
        val keyPass = if (customSign) config.keyPassword else "android"

        // debug 模式：把生成的 DebugGameProvider.java 以 base64 注入驱动脚本，
        // 由 _patch_gradle 在工程生成后写入 src/main/java 并改 AndroidManifest。
        val debugMode = false // debug 热更新已移除：不再注入 DebugGameProvider
        val debugProviderB64 = if (debugMode) // 恒空字符串，禁用注入
            Base64.encodeToString(debugProviderJava(config.packageName).toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        else ""

        // 用 Python 单引号字符串注入路径（Android 路径无单引号，转义反斜杠即可）。
        fun pyq(s: String) = "'" + s.replace("\\", "\\\\").replace("'", "\\'") + "'"
        return """
import os, sys, subprocess, time, shutil, glob

def log(msg):
    print("[apk] " + time.strftime("%H:%M:%S") + "  " + str(msg), flush=True)

RAPT        = __RAPT__
DIST        = __DIST__
BASE        = __BASE__
APKOUT      = __APKOUT__
JAVA_HOME   = __JAVA_HOME__
AAPT2       = __AAPT2__
ANDROID_SDK = __ANDROID_SDK__
GRADLEW     = __GRADLEW__
VERSION     = __VERSION__
TERMUX_SH   = __TERMUX_SH__
PREFIX      = __PREFIX__
HOME_DIR    = __HOME_DIR__
GRADLE_HOME = __GRADLE_HOME__
CACERTS_ASSET = __CACERTS_ASSET__
PLATFORM_META = __PLATFORM_META__
BUILDTOOLS   = __BUILDTOOLS__
ANDROID_JAR  = __ANDROID_JAR__
LOGFILE     = __LOGFILE__
KEYSTORE     = __KEYSTORE__
KEY_ALIAS    = __KEY_ALIAS__
STORE_PASS   = __STORE_PASS__
KEY_PASS     = __KEY_PASS__
CUSTOM_SIGN  = __CUSTOM_SIGN__
LIVE2D_CORE_DIR = __LIVE2D_CORE_DIR__
LIVE2D_ENABLED  = __LIVE2D_ENABLED__
DEBUG_MODE      = __DEBUG_MODE__
DEBUG_PROVIDER_B64 = __DEBUG_PROVIDER_B64__
GAME_PKG        = __GAME_PKG__

os.environ["JAVA_HOME"] = JAVA_HOME
os.environ["ANDROID_HOME"] = ANDROID_SDK
os.environ["ANDROID_SDK_ROOT"] = ANDROID_SDK
os.environ["PATH"] = JAVA_HOME + "/bin:" + os.environ.get("PATH", "")
os.environ["RAPT_NO_TERMS"] = "1"
# AGP 8.x 用 ANDROID_USER_HOME 定位 .android（analytics.settings 等用户配置）。
# 不设置则回退到 JVM user.home/.android = /data/data/com.termux/files/home/.android（无权限写）。
os.environ["ANDROID_USER_HOME"] = os.path.join(HOME_DIR, ".android")
os.makedirs(os.environ["ANDROID_USER_HOME"], exist_ok=True)
# curl 在私有 prefix 下硬编码了 com.termux 的 CA 路径，显式指向真实 bundle。
_ca = os.path.join(PREFIX, "etc", "tls", "cert.pem")
if os.path.isfile(_ca):
    os.environ["SSL_CERT_FILE"] = _ca
    os.environ["CURL_CA_BUNDLE"] = _ca

# 关键：Gradle Wrapper 会通过 user.home/.gradle 找缓存和下载 distribution——
# Java 的 user.home 在 Termux 上硬编码为 /data/data/com.termux/files/home（本 App 无权限写），
# 导致 "Could not create parent directory for lock file .../.gradle/wrapper/dists/...zip.lck"。
# 这里三重保险：
#  1) 显式设置 GRADLE_USER_HOME 到 App 私有可写目录；
#  2) GRADLE_OPTS 覆盖 JVM 的 user.home / java.io.tmpdir（gradlew 会把它传给 gradle JVM）；
#  3) 预创建目录（含 wrapper/dists、daemon、caches、native），避免首次写入失败。
os.environ["HOME"] = HOME_DIR
os.environ["GRADLE_USER_HOME"] = GRADLE_HOME
os.environ["GRADLE_OPTS"] = os.environ.get("GRADLE_OPTS", "") + (
    " -Duser.home=" + HOME_DIR +
    " -Djava.io.tmpdir=" + HOME_DIR + "/.tmp" +
    " -Djavax.net.ssl.trustStore=" + JAVA_HOME + "/lib/security/cacerts" +
    " -Djavax.net.ssl.trustStorePassword=changeit" +
    " -Dandroid.builder.sdkDownload=false"
)
for _d in ("wrapper/dists", "daemon", "caches", "native"):
    os.makedirs(os.path.join(GRADLE_HOME, _d), exist_ok=True)
os.makedirs(os.path.join(HOME_DIR, ".tmp"), exist_ok=True)

# ===== 修复 Java cacerts 信任库（纯文件复制，零 keytool 调用）=====
# 工具链通过 apt-get -d + 手动 dpkg-deb 解压安装，跳过了 ca-certificates 的
# postinst，导致 ${'$'}JAVA_HOME/lib/security/cacerts 为空 → HTTPS 报 trustAnchors empty。
# APK 内置了一个完整的 cacerts（154 个根证书），这里直接复制过去即可，秒级完成。
# 绝不能在打包时调用 keytool 逐张导入：那会启动上百个 JVM，在部分 ROM 上死锁/极慢。
def install_cacerts():
    dst = os.path.join(JAVA_HOME, "lib", "security", "cacerts")
    # 目标已非空则跳过（幂等）
    try:
        if os.path.isfile(dst) and os.path.getsize(dst) > 10000:
            log("cacerts already present (" + str(os.path.getsize(dst)) + " bytes)")
            return
    except Exception:
        pass
    os.makedirs(os.path.dirname(dst), exist_ok=True)
    # 若目标是符号链接（Termux 常把 cacerts 链到 ca-certificates 目录），先删链接，
    # 否则 shutil.copy 会跟随链接写到可能无权限的目标路径。
    try:
        if os.path.islink(dst):
            os.remove(dst)
    except Exception:
        pass
    srcs = []
    if CACERTS_ASSET and os.path.isfile(CACERTS_ASSET):
        srcs.append(CACERTS_ASSET)
    srcs += [os.path.join(PREFIX, "etc", "ssl", "certs", "java", "cacerts"),
             os.path.join(PREFIX, "etc", "ssl", "certs", "cacerts")]
    for src in srcs:
        try:
            if os.path.isfile(src) and os.path.getsize(src) > 10000:
                shutil.copy(src, dst)
                log("cacerts installed from " + src + " (" + str(os.path.getsize(dst)) + " bytes)")
                return
        except Exception as e:
            log("WARN cacerts copy failed: " + str(e))
    log("WARN no usable cacerts source")

try:
    install_cacerts()
except Exception as e:
    log("WARN install_cacerts error: " + str(e))

# ===== 预置 Gradle distribution（绕开 Java 下载器）=====
# services.gradle.org 在国内常断流（Software caused connection abort），Java 下载器
# 不支持断点续传。这里用 curl（支持 -C - 续传 + 重试）从腾讯云镜像下载 9.1.0，
# 解压到 wrapper 缓存目录并写 .ok 标记；gradlew 检测到缓存就绪会直接跳过下载。
# 缓存 hash = base36(MD5(distributionUrl))，services.gradle.org 官方 URL 对应 9agqghryom9wkf8r80qlhnts3。
GRADLE_DIST_VER = "9.1.0"
GRADLE_DIST_HASH = "9agqghryom9wkf8r80qlhnts3"
GRADLE_MIRRORS = [
    "https://mirrors.cloud.tencent.com/gradle/gradle-9.1.0-bin.zip",
    "https://services.gradle.org/distributions/gradle-9.1.0-bin.zip",
]

def _gradle_ready():
    base = os.path.join(GRADLE_HOME, "wrapper", "dists", "gradle-9.1.0-bin", GRADLE_DIST_HASH)
    gradle_bin = os.path.join(base, "gradle-9.1.0", "bin", "gradle")
    ok = os.path.join(base, "gradle-9.1.0-bin.zip.ok")
    return os.path.isfile(gradle_bin) and os.path.isfile(ok)

def ensure_gradle_dist():
    if _gradle_ready():
        log("gradle dist cached, skip download")
        return True
    base = os.path.join(GRADLE_HOME, "wrapper", "dists", "gradle-9.1.0-bin", GRADLE_DIST_HASH)
    os.makedirs(base, exist_ok=True)
    zpath = os.path.join(base, "gradle-9.1.0-bin.zip")
    curl = os.path.join(PREFIX, "bin", "curl")
    if not os.path.isfile(curl):
        curl = "curl"
    # curl 断点续传 + 多次重试；每个镜像试 3 轮，校验 zip 完整性。
    # curl 的进度直接写 logFile（构建日志实时可见），避免用户误以为卡住。
    log("gradle dist downloading ~130MB (first run only, may take a few minutes)...")
    for mirror in GRADLE_MIRRORS:
        for attempt in range(3):
            try:
                with open(LOGFILE, "a") as lf:
                    subprocess.run(
                        [curl, "-fL", "-C", "-", "--retry", "3", "--retry-delay", "2",
                         "--connect-timeout", "20", "--max-time", "900", "-sS",
                         "-o", zpath, mirror],
                        stdout=lf, stderr=subprocess.STDOUT, timeout=960,
                    )
            except Exception as e:
                log("gradle download error: " + str(e)[:120])
                continue
            # 校验：zip 能列出且含 gradle bin
            good = False
            try:
                import zipfile
                with zipfile.ZipFile(zpath) as zf:
                    good = ("gradle-9.1.0/bin/gradle" in zf.namelist())
            except Exception:
                good = False
            if good:
                log("gradle dist downloaded from " + mirror)
                # 解压到 base（zip 顶层就是 gradle-9.1.0/）
                try:
                    import zipfile
                    with zipfile.ZipFile(zpath) as zf:
                        zf.extractall(base)
                    gbin = os.path.join(base, "gradle-9.1.0", "bin", "gradle")
                    os.chmod(gbin, 0o755)
                    open(os.path.join(base, "gradle-9.1.0-bin.zip.ok"), "w").close()
                    log("gradle dist extracted & ready")
                    return True
                except Exception as e:
                    log("gradle extract error: " + str(e)[:120])
                    return False
            else:
                log("gradle zip invalid from " + mirror + ", retry " + str(attempt + 1))
    log("WARN gradle dist preload failed; gradlew will try itself")
    return False

try:
    ensure_gradle_dist()
except Exception as e:
    log("WARN ensure_gradle_dist error: " + str(e))

sys.path.insert(0, os.path.join(RAPT, "buildlib"))
sys.path.insert(0, RAPT)

# RAPT 的 iconmaker 顶层 import renpy.pygame。设备端没有真 pygame，
# 注入 stub：iconmaker 只用 display 的几个空操作 + 预生成的 android-icon-*.png，
# write_icon 检测到这些文件会直接 shutil.copy，不走 pygame.image.load/transform。
try:
    import renpy
    import renpy.pygame
except ImportError:
    import types
    _renpy = sys.modules.get("renpy") or types.ModuleType("renpy")
    _pyg = sys.modules.get("renpy.pygame") or types.ModuleType("renpy.pygame")
    for _n in ("Surface", "Color", "Rect"):
        setattr(_pyg, _n, type(_n, (), {})())
    _pyg.BLEND_RGBA_MULT = 0
    _display = types.ModuleType("renpy.pygame.display")
    _display.get_surface = lambda: None
    _display.init = lambda: None
    _display.hint = lambda *a, **k: None
    _display.set_mode = lambda *a, **k: None
    _display.quit = lambda: None
    _event = types.ModuleType("renpy.pygame.event")
    _event.pump = lambda: None
    _pyg.display = _display
    _pyg.event = _event
    _renpy.pygame = _pyg
    sys.modules["renpy"] = _renpy
    sys.modules["renpy.pygame"] = _pyg
    sys.modules["renpy.pygame.display"] = _display
    sys.modules["renpy.pygame.event"] = _event

import rapt.plat as plat
import rapt.build as rbuild
import rapt.interface as riface

plat.java    = os.path.join(JAVA_HOME, "bin", "java")
plat.javac   = os.path.join(JAVA_HOME, "bin", "javac")
plat.keytool = os.path.join(JAVA_HOME, "bin", "keytool")
plat.sdk     = ANDROID_SDK
plat.adb     = os.path.join(ANDROID_SDK, "platform-tools", "adb")
plat.gradlew = GRADLEW

ICON_DPI_NAMES = ("mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi")
ICON_BASE_NAMES = ("icon_background", "icon_foreground", "icon")

def _ensure_icons_into_project():
    # direct-res-v7：不依赖 IconMaker 是否被调用，也不依赖 pygame.image。
    # 在 Gradle 启动前（copy_project / IconMaker 均已结束后）把预生成的 15 张 PNG
    # 直接写入 plat.path("project/app/src/main/res/mipmap-<dpi>/") 并逐张校验非空。
    src_missing = []
    for dpi in ICON_DPI_NAMES:
        for name in ICON_BASE_NAMES:
            sp = os.path.join(DIST, "android-" + name + "-" + dpi + ".png")
            if not os.path.isfile(sp) or os.path.getsize(sp) <= 0:
                src_missing.append(sp)
    if src_missing:
        raise RuntimeError("图标预生成源文件缺失（15 个未齐）：" + ", ".join(src_missing))

    written = 0
    for dpi in ICON_DPI_NAMES:
        res_dir = plat.path("project/app/src/main/res/mipmap-" + dpi)
        os.makedirs(res_dir, exist_ok=True)
        for name in ICON_BASE_NAMES:
            sp = os.path.join(DIST, "android-" + name + "-" + dpi + ".png")
            dp = os.path.join(res_dir, name + ".png")
            shutil.copyfile(sp, dp)
            if not os.path.isfile(dp) or os.path.getsize(dp) <= 0:
                raise RuntimeError("图标写入工程后校验失败（0 字节）：" + dp)
            written += 1
    sample = plat.path("project/app/src/main/res/mipmap-mdpi/icon_background.png")
    anydpi_xml = plat.path("project/app/src/main/res/mipmap-anydpi-v26/icon.xml")
    log("icons direct-write OK: " + str(written) + "/15 -> " + plat.path("project/app/src/main/res")
        + " (icon_background mdpi=" + str(os.path.getsize(sample)) + "B"
        + ", anydpi-icon.xml=" + str(os.path.isfile(anydpi_xml)) + ")")

class BuilderInterface(riface.Interface):
    def info(self, prompt):
        log("INFO " + str(prompt).replace("\n", " ")[:200])
    def success(self, prompt):
        log("OK " + str(prompt).replace("\n", " ")[:200])
    def final_success(self, prompt):
        log("SUCCESS " + str(prompt).replace("\n", " ")[:200])
    def fail(self, prompt):
        log("FAIL " + str(prompt).replace("\n", " ")[:300])
        raise RuntimeError(str(prompt))
    def background(self, f):
        f()
    def terms(self, url, prompt):
        log("terms: " + url)
    def yesno(self, prompt):
        return True
    def say(self, prompt):
        log(str(prompt)[:200])
    def call(self, args, cancel=False, use_path=False, yes=False):
        args = [str(a) for a in args]
        if args and "gradlew" in args[0]:
            self._patch_gradle()
            _ensure_icons_into_project()
            # SDK 解压到设备时 prototype/gradlew 丢失了可执行位，copytree 复制后仍是 644，
            # 直接执行会 PermissionError。双保险：chmod +x，并改用 `sh gradlew ...` 显式调用，
            # 绕开 shebang 里可能存在的硬编码 /data/data/com.termux 路径。
            gpath = args[0]
            try:
                os.chmod(gpath, 0o755)
            except OSError:
                pass
            args = [TERMUX_SH, gpath] + args[1:]
        _tr = time.time()
        log("执行构建子命令：" + " ".join(args)[:240])
        subprocess.check_call(args, cwd=plat.RAPT_PATH)
        log("子命令完成，耗时 %.1f 秒" % (time.time() - _tr))
    def _patch_gradle(self):
        proj = plat.path("project")
        # ===== debug 模式：注入 DebugGameProvider =====
        # 把游戏私有 game 目录通过 SAF 暴露，AI 可直接写脚本免重打包。
        # 全部包在 try 里：任何结构差异都只警告，绝不让 debug 注入拖垮正常打包。
        if DEBUG_MODE and DEBUG_PROVIDER_B64:
            try:
                import base64
                java_src = base64.b64decode(DEBUG_PROVIDER_B64).decode("utf-8")
                pkg_dir = os.path.join(proj, "app", "src", "main", "java", GAME_PKG.replace(".", "/"))
                os.makedirs(pkg_dir, exist_ok=True)
                with open(os.path.join(pkg_dir, "DebugGameProvider.java"), "w", encoding="utf-8") as jf:
                    jf.write(java_src)
                log("debug: injected DebugGameProvider.java")
                # AndroidManifest.xml 注册 provider（在 </application> 前插入）
                mf = os.path.join(proj, "app", "src", "main", "AndroidManifest.xml")
                if os.path.isfile(mf):
                    mtxt = open(mf, encoding="utf-8").read()
                    if "DebugGameProvider" not in mtxt:
                        # exported=true 供 SAF/DocumentsUI 发现根目录；访问控制在 DebugGameProvider 内通过
                        # Binder.getCallingUid() 包名白名单强制校验，第三方 App 无法直接读写。
                        prov = ('<provider android:name=".DebugGameProvider" '
                                'android:authorities="' + GAME_PKG + '.debuggame" '
                                'android:exported="true" '
                                'android:grantUriPermissions="true">'
                                '<intent-filter><action android:name="android.content.action.DOCUMENTS_PROVIDER" />'
                                '</intent-filter></provider>')
                        mtxt = mtxt.replace("</application>", prov + "</application>")
                        open(mf, "w", encoding="utf-8").write(mtxt)
                        log("debug: registered DebugGameProvider in manifest")
                else:
                    log("WARN debug: AndroidManifest.xml not found at " + mf)
            except Exception as e:
                log("WARN debug provider injection failed: " + str(e)[:200])
        gp = os.path.join(proj, "gradle.properties")
        lp = os.path.join(proj, "local.properties")
        with open(gp, "a") as f:
            f.write("\nandroid.aapt2FromMavenOverride=" + AAPT2 + "\n")
            f.write("org.gradle.daemon=false\n")
            f.write("org.gradle.jvmargs=-Xmx1536m\n")
            # 禁止 AGP 用 sdkmanager 联网下载 SDK 组件（设备端无 Google 网络/权限）。
            f.write("android.builder.sdkDownload=false\n")
        with open(lp, "w") as f:
            f.write("sdk.dir=" + ANDROID_SDK.replace("\\", "/") + "\n")
            f.write("key.alias=" + KEY_ALIAS + "\n")
            f.write("key.store.password=" + STORE_PASS + "\n")
            f.write("key.alias.password=" + KEY_PASS + "\n")
            f.write("key.store=" + KEYSTORE.replace("\\", "/") + "\n")
        self._prepare_sdk()

    def _prepare_sdk(self):
        # AGP 通过 ${'$'}SDK/licenses/* 判断是否接受 license、通过各包的 source.properties
        # 判断包是否已安装。我们的 SDK 是手动拼的桩，缺这些元数据 → AGP 误判组件缺失，
        # 触发 sdkmanager 自动安装 → 因 license 未接受而 FAIL。这里补全元数据，
        # 让 AGP 认为 platform 36 / build-tools 35+36 已安装且 license 已接受。
        sdk = ANDROID_SDK
        lic_dir = os.path.join(sdk, "licenses")
        os.makedirs(lic_dir, exist_ok=True)
        licenses = {
            "android-sdk-license": [
                "8933bad161af4178b1185d1a37fbf41ea5269c55",
                "d56f5187479451eabf01fb78af6dfcb131a6481e",
                "24333f8a63b6825ea9c5514f83c2829b004d1fee",
            ],
            "android-sdk-preview-license": ["84831b9409646a918e30573bab4c9c91346d8abd"],
            "android-gdk-license": ["33b6a2b1del07b803d59cf3d79e37abc6132eb2b"],
            "intel-android-extra-license": ["d975f751698a77b662f1254ddbeed3901e976f5a"],
            "android-googletv-license": ["601085b94cd77f0b54ff86406957099ebe79c4d6"],
        }
        for name, hashes in licenses.items():
            p = os.path.join(lic_dir, name)
            existing = ""
            try:
                if os.path.isfile(p):
                    existing = open(p, errors="ignore").read()
            except Exception:
                pass
            missing = [h for h in hashes if h not in existing]
            if missing:
                try:
                    with open(p, "a") as f:
                        for h in missing:
                            f.write("\n" + h + "\n")
                except Exception as e:
                    log("WARN write license " + name + ": " + str(e)[:100])

        # platform android-36 元数据：
        # 先从 APK 内置的真实 SDK 元数据 tar 解压覆盖（build.prop / source.properties /
        # package.xml / framework.aidl / core-for-system-modules.jar 等），这是 AGP 判定
        # "target android-36" 存在与 desugar 的真正依据。纯文本 + 纯 Java jar，架构无关。
        p36 = os.path.join(sdk, "platforms", "android-36")
        os.makedirs(p36, exist_ok=True)
        if PLATFORM_META and os.path.isfile(PLATFORM_META):
            try:
                import tarfile
                with tarfile.open(PLATFORM_META, "r:*") as tf:
                    for m in tf.getmembers():
                        # 只接受平铺文件名或 optional/ 下一层，杜绝路径穿越。
                        if m.name.startswith("/") or ".." in m.name.split("/"):
                            continue
                        if not (m.isfile() or m.isdir()):
                            continue
                        # 覆盖解压：真实元数据优先于设备上的桩文件。
                        tf.extract(m, path=p36)
                log("platform metadata extracted from asset")
            except Exception as e:
                log("WARN platform meta extract: " + str(e)[:120])
        # ── android.jar 完整性自愈 ──
        # 设备端 android.jar 由工具链安装时从 GitHub 下载 stubs tarball 得到，国内直连
        # 常被截断，产生 zip 结构损坏（zip END header not found），AGP 的
        # PlatformAttrTransform 读取时直接失败。这里用 zipfile 校验：能打开且能遍历
        # 中央目录才算有效；损坏/缺失则用 APK 内置的真实 API 36 副本覆盖（纯离线）。
        aj = os.path.join(p36, "android.jar")
        def _jar_ok(p):
            if not os.path.isfile(p) or os.path.getsize(p) < 1024:
                return False
            try:
                import zipfile
                with zipfile.ZipFile(p) as zf:
                    return zf.testzip() is None and len(zf.namelist()) > 100
            except Exception:
                return False
        if not _jar_ok(aj):
            log("android.jar 损坏或缺失，使用 APK 内置副本修复")
            try:
                if ANDROID_JAR and os.path.isfile(ANDROID_JAR):
                    shutil.copyfile(ANDROID_JAR, aj)
                    log("android.jar 已修复（{0} KB）" .format(os.path.getsize(aj) // 1024))
                else:
                    log("WARN 内置 android.jar 不可用，无法自愈")
            except Exception as e:
                log("WARN android.jar 修复失败: " + str(e)[:120])
        else:
            log("android.jar 校验通过（{0} KB）".format(os.path.getsize(aj) // 1024))

        # 兜底：若真实元数据没解出 source.properties，写一个最小可用版本。
        sp = os.path.join(p36, "source.properties")
        try:
            if not os.path.isfile(sp) or os.path.getsize(sp) < 40:
                with open(sp, "w") as f:
                    f.write("Pkg.Desc=Android SDK Platform 16\nPkg.UserSrc=false\n")
                    f.write("Platform.Version=16\nPkg.Revision=2\n")
                    f.write("AndroidVersion.ApiLevel=36\nAndroidVersion.ExtensionLevel=17\n")
                    f.write("AndroidVersion.IsBaseSdk=true\nLayoutlib.Api=15\n")
                    f.write("Layoutlib.Revision=1\nPlatform.MinToolsRev=22\n")
        except Exception as e:
            log("WARN platform source.properties: " + str(e)[:100])

        # build-tools：AGP 8.13 用 35.0.0。它的 isValid() 要求该目录下一整套工具文件
        # 都存在（aapt/aidl/zipalign/lld/*-ld/core-lambda-stubs.jar/lib/d8.jar ...），
        # 缺任一即 "Build Tools revision corrupted"。设备端只有 arm64 aapt2，这里解压
        # APK 内置的真实 build-tools 骨架覆盖（路径百分百正确，纯 Java jar 为真品，
        # x86_64 大二进制为占位——isValid 只查 exists；aapt2 已 override 到 arm64）。
        bt35 = os.path.join(sdk, "build-tools", "35.0.0")
        os.makedirs(bt35, exist_ok=True)
        if BUILDTOOLS and os.path.isfile(BUILDTOOLS):
            try:
                import tarfile
                with tarfile.open(BUILDTOOLS, "r:*") as tf:
                    for m in tf.getmembers():
                        n = m.name[2:] if m.name.startswith("./") else m.name
                        if not n or n.startswith("/") or ".." in n.split("/"):
                            continue
                        if not (m.isfile() or m.isdir()):
                            continue
                        tf.extract(m, path=bt35)
                log("build-tools skeleton extracted (35.0.0)")
            except Exception as e:
                log("WARN build-tools extract: " + str(e)[:120])
        # 确保 aapt2 是真品（arm64，来自 prefix/bin）——override 指向它，且占位可能覆盖过。
        for tool in ("aapt2",):
            src = os.path.join(PREFIX, "bin", tool)
            if os.path.isfile(src) or os.path.islink(src):
                try:
                    shutil.copy2(src, os.path.join(bt35, tool))
                    os.chmod(os.path.join(bt35, tool), 0o755)
                except Exception:
                    pass
        # source.properties 用骨架自带的真实版本（revision 35.0.0）——覆盖兜底。
        sp = os.path.join(bt35, "source.properties")
        try:
            if not os.path.isfile(sp) or os.path.getsize(sp) < 20:
                with open(sp, "w") as f:
                    f.write("Pkg.UserSrc=false\nPkg.Revision=35.0.0\nPkg.Path=build-tools;35.0.0\n")
        except Exception as e:
            log("WARN bt35 source.properties: " + str(e)[:100])
        # 36.0.0 保持设备现状，仅补元数据（防止 AGP 偶尔选它）。
        bt36 = os.path.join(sdk, "build-tools", "36.0.0")
        os.makedirs(bt36, exist_ok=True)
        try:
            with open(os.path.join(bt36, "source.properties"), "w") as f:
                f.write("Pkg.UserSrc=false\nPkg.Revision=36.0.0\nPkg.Path=build-tools;36.0.0\n")
        except Exception:
            pass
        log("sdk metadata ready (licenses + platform 36 + build-tools 35/36)")

iface = BuilderInterface()
log("STAGE=CONFIGURE")
# 签名密钥一律在公共文档目录（卸载 App 不丢失）；CUSTOM_SIGN=1 时用用户导入的密钥。
if not os.path.isdir(os.path.dirname(KEYSTORE)):
    os.makedirs(os.path.dirname(KEYSTORE), exist_ok=True)
if CUSTOM_SIGN:
    if not os.path.isfile(KEYSTORE):
        raise RuntimeError("自定义签名密钥不存在: " + KEYSTORE)
    log("use custom keystore: " + KEYSTORE)
else:
    if not os.path.exists(KEYSTORE):
        log("gen keystore in public dir: " + KEYSTORE)
        subprocess.check_call([
            plat.keytool, "-genkeypair", "-keystore", KEYSTORE,
            "-alias", KEY_ALIAS, "-keyalg", "RSA", "-keysize", "2048",
            "-keypass", KEY_PASS, "-storepass", STORE_PASS,
            "-dname", "CN=RenPyndIDE", "-validity", "20000",
        ])
    else:
        log("reuse existing public keystore: " + KEYSTORE)
# RAPT 的 update_project_keys(BASE) 期望 BASE/android.keystore 存在，因此打包时把
# 公共目录的权威密钥复制一份到项目根作为工作副本（权威副本始终在公共目录，卸载不丢）。
shutil.copy(KEYSTORE, os.path.join(BASE, "android.keystore"))
if not os.path.exists(os.path.join(BASE, "bundle.keystore")):
    shutil.copy(KEYSTORE, os.path.join(BASE, "bundle.keystore"))
# 不要在这里调 rkeys.update_project_keys(BASE)：它要写 rapt/project/local.properties，
# 而 project/ 目录是 rbuild.build() 内部 copy_project() 才创建的。build() 自身在
# copy_project() 之后、update_keystores=true 时会自动调用它，我们提前调用只会 FileNotFoundError。

# ===== 注入 Live2D Cubism Core 原生库 =====
# RAPT 的 copy_libs() 每次 build 从 prototype/renpyandroid/src/main/jniLibs 覆盖到
# project，所以把用户导入的 Core .so 放进 prototype 的对应 ABI 目录即可随 APK 打包。
# 只处理 arm64-v8a / armeabi-v7a（x86_64 平台 Ren'Py 不支持 Live2D）。
if LIVE2D_ENABLED:
    proto_jni = plat.path("prototype/renpyandroid/src/main/jniLibs")
    for abi in ("arm64-v8a", "armeabi-v7a"):
        src = os.path.join(LIVE2D_CORE_DIR, abi, "libLive2DCubismCore.so")
        if not os.path.isfile(src):
            continue
        dst_dir = os.path.join(proto_jni, abi)
        os.makedirs(dst_dir, exist_ok=True)
        shutil.copy(src, os.path.join(dst_dir, "libLive2DCubismCore.so"))
        log("injected Live2D core: " + abi)
else:
    # 未启用时清理旧的 Core 库，避免复用之前残留导致缓存/工程串味
    proto_jni = plat.path("prototype/renpyandroid/src/main/jniLibs")
    for abi in ("arm64-v8a", "armeabi-v7a"):
        stale = os.path.join(proto_jni, abi, "libLive2DCubismCore.so")
        if os.path.isfile(stale):
            os.remove(stale)

_t_script_end = time.time()
log("构建配置汇总：包名=" + GAME_PKG + "  版本=" + VERSION + "  签名=" + ("自定义密钥" if CUSTOM_SIGN else "默认自动密钥") + "  Live2D=" + str(LIVE2D_ENABLED))
for _lbl, _p in (("android.jar", ANDROID_JAR), ("build-tools包", BUILDTOOLS), ("platform元数据", PLATFORM_META)):
    log("组件体积：%s = %.2f MB (%s)" % (_lbl, os.path.getsize(_p)/1048576.0, _p))
log("工具链路径：JAVA_HOME=" + JAVA_HOME + "  ANDROID_SDK=" + ANDROID_SDK)
log("STAGE=BUILD")
log("开始调用 RAPT 打包引擎 rbuild.build（Gradle assembleRelease，含资源编译/dex合并/签名）…")
_t_rapt = time.time()
rbuild.build(iface, DIST, BASE, install=False, bundle=False, launch=False, version=VERSION)
log("RAPT/Gradle 打包引擎执行完成，耗时 %.1f 秒" % (time.time() - _t_rapt))

apk_dir = plat.path("project/app/build/outputs/apk/release")
for a in glob.glob(os.path.join(apk_dir, "*.apk")):
    _outp = os.path.join(APKOUT, os.path.basename(a))
    shutil.copy(a, _outp)
    log("APK 已输出：" + _outp + "（%.2f MB）" % (os.path.getsize(_outp)/1048576.0))
log("驱动脚本全部阶段结束")
log("DONE")
""".trimIndent()
            .replace("__RAPT__", pyq(raptBase.absolutePath))
            .replace("__DIST__", pyq(dist.absolutePath))
            .replace("__BASE__", pyq(base))
            .replace("__APKOUT__", pyq(apkOut.absolutePath))
            .replace("__JAVA_HOME__", pyq(javaHome))
            .replace("__AAPT2__", pyq(aapt2))
            .replace("__ANDROID_SDK__", pyq(androidSdk))
            .replace("__GRADLEW__", pyq(gradlew))
            .replace("__VERSION__", pyq(version))
            .replace("__TERMUX_SH__", pyq("$prefix/bin/sh"))
            .replace("__PREFIX__", pyq(prefix))
            .replace("__HOME_DIR__", pyq(home))
            .replace("__GRADLE_HOME__", pyq(gradleHome))
            .replace("__CACERTS_ASSET__", pyq(cacertsFile.absolutePath))
            .replace("__PLATFORM_META__", pyq(platformMetaFile.absolutePath))
            .replace("__BUILDTOOLS__", pyq(buildToolsFile.absolutePath))
            .replace("__ANDROID_JAR__", pyq(androidJarFile.absolutePath))
            .replace("__LOGFILE__", pyq(logFile.absolutePath))
            .replace("__KEYSTORE__", pyq(keystorePath))
            .replace("__KEY_ALIAS__", pyq(keyAlias))
            .replace("__STORE_PASS__", pyq(storePass))
            .replace("__KEY_PASS__", pyq(keyPass))
            .replace("__CUSTOM_SIGN__", if (customSign) "True" else "False")
            .replace("__LIVE2D_CORE_DIR__", pyq(live2dCoreDir))
            .replace("__LIVE2D_ENABLED__", if (live2dEnabled) "True" else "False")
            .replace("__DEBUG_MODE__", if (debugMode) "True" else "False")
            .replace("__DEBUG_PROVIDER_B64__", pyq(debugProviderB64))
            .replace("__GAME_PKG__", pyq(config.packageName))
    }

    /** 定位 RAPT 目录：filesDir/sdk/8.6.1/rapt/。 */
    private fun findRaptDir(context: Context): File? {
        val root = File(context.filesDir, "sdk")
        return root.walkTopDown().firstOrNull { dir ->
            dir.name == "rapt" && File(dir, "buildlib").isDirectory && File(dir, "prototype").isDirectory
        }
    }

    /** 在后台执行 Termux 打包命令，纳入 SupervisedProcessRunner 生命周期监管并轮询日志推进度。 */
    private suspend fun runTermuxCommand(
        context: Context,
        command: String,
        logFile: File,
        onLog: (String) -> Unit,
        onProgress: (Stage, Int) -> Unit,
        token: ProcessCancelToken,
        timeoutMs: Long,
    ): SupervisedProcessRunner.Result = withContext(Dispatchers.IO) {
        val mgr = TermuxSessionManager(context)
        val envMap = mgr.buildEnv().associate { kv ->
            val idx = kv.indexOf('=')
            if (idx > 0) kv.substring(0, idx) to kv.substring(idx + 1) else kv to ""
        }
        val prefix = TermuxBootstrap.prefixDir(context).absolutePath
        val pidFile = File(workDir(context), BUILD_PID_FILE)
        val def = async(Dispatchers.IO) {
            SupervisedProcessRunner.run(
                argv = listOf("$prefix/bin/bash", "--norc", "-c", command),
                workingDir = TermuxBootstrap.homeDir(context),
                env = envMap,
                logFile = logFile,
                pidFile = pidFile,
                timeoutMs = timeoutMs,
                cancelToken = token,
            )
        }
        var lastLen = 0
        var pct = 45
        try {
            while (def.isActive) {
                val text = if (logFile.exists()) runCatching { logFile.readText() }.getOrDefault("") else ""
                if (text.length > lastLen) {
                    val fresh = text.substring(lastLen)
                    lastLen = text.length
                    fresh.lineSequence().forEach { line: String ->
                        val l = line.trim()
                        if (l.isBlank()) return@forEach
                        if (COMPILE_LINE.containsMatchIn(l) || l.startsWith("[apk]") || l.startsWith("> Task ") ||
                            l.startsWith("BUILD SUCCESSFUL") || l.startsWith("BUILD FAILED") || BuildErrorParser.isBuildErrorLine(l)) onLog(l.take(400))
                        when {
                            l.contains("STAGE=CONFIGURE", true) -> { pct = 55; onProgress(Stage.GENERATE_PROJECT, 55) }
                            l.contains("STAGE=BUILD", true) -> { pct = 70; onProgress(Stage.BUILD_APK, 70) }
                            l.contains("BUILD SUCCESSFUL", true) -> { pct = 90; onProgress(Stage.FINISH, 90) }
                        }
                    }
                }
                delay(400)
            }
            val res = def.await()
            val finalText = if (logFile.exists()) runCatching { logFile.readText() }.getOrDefault("") else ""
            if (finalText.length > lastLen) {
                finalText.substring(lastLen).lineSequence().forEach { line: String ->
                    val l = line.trim()
                    if (l.isNotBlank() && (COMPILE_LINE.containsMatchIn(l) || l.startsWith("[apk]") || l.startsWith("> Task ") ||
                        l.startsWith("BUILD SUCCESSFUL") || l.startsWith("BUILD FAILED") || BuildErrorParser.isBuildErrorLine(l))) onLog(l.take(400))
                }
            }
            res
        } catch (ce: CancellationException) {
            token.cancel()
            ProcessPidRegistry.killRecordedTree(pidFile)
            throw ce
        } catch (t: Throwable) {
            token.cancel()
            ProcessPidRegistry.killRecordedTree(pidFile)
            SupervisedProcessRunner.Result(SupervisedProcessRunner.EXIT_LAUNCH_FAILED, false, false, 0L, t.message)
        }
    }

}