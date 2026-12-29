package com.renpy.mobile.core.kernel

import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 进程取消令牌：线程安全的布尔位 + 异步触发强杀回调（回调跑在独立守护线程，UI 主线程调 cancel() 立即返回）。
 */
class ProcessCancelToken {
    private val cancelledFlag = AtomicBoolean(false)
    @Volatile
    var killHook: (() -> Unit)? = null

    val isCancelled: Boolean get() = cancelledFlag.get()

    fun cancel() {
        if (cancelledFlag.compareAndSet(false, true)) {
            val hook = killHook
            killHook = null
            if (hook != null) {
                Thread({ runCatching { hook.invoke() } }, "cancel-token-kill").apply {
                    isDaemon = true
                    start()
                }
            }
        }
    }
}

/** 纯 JVM 全局互斥登记：防止同一 workDir 叠出多个并发打包任务。 */
object ActiveBuildRegistry {
    private val lock = Any()
    private var activeToken: ProcessCancelToken? = null

    fun tryAcquire(token: ProcessCancelToken): Boolean = synchronized(lock) {
        if (activeToken != null) false else {
            activeToken = token
            true
        }
    }

    fun release(token: ProcessCancelToken) = synchronized(lock) {
        if (activeToken === token) activeToken = null
    }

    fun isActive(): Boolean = synchronized(lock) { activeToken != null }

    fun cancelActive(): Boolean {
        val t = synchronized(lock) { activeToken } ?: return false
        t.cancel()
        return true
    }
}

/**
 * 受监管子进程执行器（微内核原语，纯 JVM）：
 * - 启动后立即把 PID+starttime 写入 pidFile（主进程重启后仍可凭 starttime 安全强杀残留树）；
 * - 支持外部取消令牌立即杀树、硬超时杀整棵进程树（含孙进程）；
 * - 协程取消或任意异常逃逸时强制取消令牌并清理进程树，绝不留下孤儿 python/gradle 继续抢写目录；
 * - 正常结束清理 pidFile；只有进程被强杀（来不及跑 finally）才留 pidFile 供重启后恢复清理。
 */
object SupervisedProcessRunner {

    const val EXIT_CANCELLED = -15
    const val EXIT_TIMEOUT = -124
    const val EXIT_LAUNCH_FAILED = -126

    data class Result(
        val exitCode: Int,
        val cancelled: Boolean,
        val timedOut: Boolean,
        val durationMs: Long,
        val errorMessage: String? = null,
    )

    fun run(
        argv: List<String>,
        workingDir: File,
        env: Map<String, String>?,
        logFile: File,
        pidFile: File,
        timeoutMs: Long,
        cancelToken: ProcessCancelToken,
        pollMs: Long = 150L,
    ): Result {
        require(argv.isNotEmpty()) { "argv 不能为空" }
        val start = System.nanoTime()
        fun elapsedMs() = (System.nanoTime() - start) / 1_000_000L

        pidFile.parentFile?.mkdirs()
        logFile.parentFile?.mkdirs()
        val process = try {
            val pb = ProcessBuilder(argv)
            pb.directory(workingDir)
            if (env != null) {
                pb.environment().clear()
                pb.environment().putAll(env)
            }
            pb.redirectErrorStream(true)
            pb.redirectOutput(ProcessBuilder.Redirect.appendTo(logFile))
            pb.start()
        } catch (t: Throwable) {
            pidFile.delete()
            return Result(EXIT_LAUNCH_FAILED, cancelled = false, timedOut = false, durationMs = elapsedMs(), errorMessage = t.message ?: t.toString())
        }

        val pid = ProcessPidRegistry.pidOf(process)
        if (pid > 0) ProcessPidRegistry.record(pidFile, pid)

        // 取消令牌触发时立即强杀树（不等下一轮轮询）
        cancelToken.killHook = {
            runCatching { ProcessPidRegistry.killRecordedTree(pidFile) }
            runCatching { process.destroyForcibly() }
        }

        var cancelled = false
        var timedOut = false
        try {
            while (true) {
                if (process.waitFor(pollMs.coerceAtLeast(30L), TimeUnit.MILLISECONDS)) break
                if (cancelToken.isCancelled) {
                    cancelled = true
                    break
                }
                if (timeoutMs > 0L && elapsedMs() >= timeoutMs) {
                    timedOut = true
                    break
                }
            }
        } catch (t: Throwable) {
            cancelled = true
            cancelToken.cancel()
            runCatching { ProcessPidRegistry.killRecordedTree(pidFile) }
            pidFile.delete()
            throw t
        } finally {
            if (cancelled || timedOut) {
                cancelToken.killHook = null
                runCatching { ProcessPidRegistry.killRecordedTree(pidFile) }
                runCatching { process.destroyForcibly() }
                runCatching { process.waitFor(1500L, TimeUnit.MILLISECONDS) }
            }
            cancelToken.killHook = null
            pidFile.delete()
        }

        return when {
            cancelled || cancelToken.isCancelled -> Result(EXIT_CANCELLED, cancelled = true, timedOut = false, durationMs = elapsedMs())
            timedOut -> Result(EXIT_TIMEOUT, cancelled = false, timedOut = true, durationMs = elapsedMs())
            else -> Result(process.exitValue(), cancelled = false, timedOut = false, durationMs = elapsedMs())
        }
    }
}
