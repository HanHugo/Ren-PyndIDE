package com.renpy.mobile.core.kernel

import java.io.File
import java.io.InputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

data class ProcessRunResult(
    val exitCode: Int,
    val outputTail: String,
    val timedOut: Boolean,
    val durationMs: Long,
)

/**
 * 纯 JVM 子进程执行器（微内核底层原语，不依赖 android.*）：
 * - stdout/stderr 合并后由独立线程持续排空，绝不因管道缓冲区满而卡死；
 * - 内存只保留尾部 maxOutputChars 个字符，命令输出几个 GB 也不会撑爆堆内存；
 * - 超时使用 Process.waitFor(timeout) 真实计时，超时后杀整个子进程树（不是只杀 bash 外壳留下孤儿 sleep）；
 * - 取消时可由调用方在另一线程中断。
 */
object ProcessRunner {

    fun run(
        argv: List<String>,
        workingDir: File? = null,
        env: Map<String, String>? = null,
        timeoutMs: Long = 60_000L,
        maxOutputChars: Int = 8000,
    ): ProcessRunResult {
        require(argv.isNotEmpty()) { "argv 不能为空" }
        val start = System.nanoTime()
        val pb = ProcessBuilder(argv)
        if (workingDir != null) pb.directory(workingDir)
        if (env != null) {
            pb.environment().clear()
            pb.environment().putAll(env)
        }
        pb.redirectErrorStream(true)
        val process = pb.start()

        val tail = BoundedTail(maxOutputChars)
        val readerDone = AtomicLong(0L)
        val readerThread = Thread({
            try {
                process.inputStream.use { input -> drain(input, tail) }
            } catch (_: Exception) {
                // 进程被强杀时管道关闭抛 IOException 属正常现象
            } finally {
                readerDone.incrementAndGet()
            }
        }, "process-runner-reader").apply {
            isDaemon = true
            start()
        }

        val timedOut = try {
            !process.waitFor(timeoutMs.coerceAtLeast(1L), TimeUnit.MILLISECONDS)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            killTree(process)
            throw e
        }

        if (timedOut) {
            killTree(process)
            readerThread.join(1500L)
        } else {
            readerThread.join(3000L)
        }
        val durationMs = (System.nanoTime() - start) / 1_000_000L
        return ProcessRunResult(
            exitCode = if (timedOut) -1 else process.exitValue(),
            outputTail = tail.snapshot(),
            timedOut = timedOut,
            durationMs = durationMs,
        )
    }

    private fun drain(input: InputStream, tail: BoundedTail) {
        val buf = ByteArray(8192)
        val decoder = java.nio.charset.Charset.forName("UTF-8").newDecoder()
        val cb = java.nio.CharBuffer.allocate(8192)
        val bb = java.nio.ByteBuffer.allocate(16384)
        while (true) {
            val n = input.read(buf)
            if (n < 0) {
                bb.flip()
                cb.clear()
                decoder.decode(bb, cb, true)
                cb.flip()
                if (cb.hasRemaining()) tail.append(cb.toString())
                break
            }
            bb.put(buf, 0, n)
            if (bb.position() > bb.capacity() - 8) {
                bb.flip()
                cb.clear()
                decoder.decode(bb, cb, false)
                cb.flip()
                tail.append(cb.toString())
                bb.compact()
            }
        }
    }

    private fun killTree(p: Process) {
        try {
            p.descendants().forEach { handle ->
                runCatching { handle.destroyForcibly() }
            }
        } catch (_: Throwable) {
            // 部分老内核/受限环境不支持遍历子进程句柄，退化为直接强杀主进程
        }
        runCatching { p.destroy() }
        try {
            if (!p.waitFor(400, TimeUnit.MILLISECONDS)) {
                p.destroyForcibly()
                p.waitFor(1000, TimeUnit.MILLISECONDS)
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            runCatching { p.destroyForcibly() }
        }
    }

    /** 线程安全的有界尾部字符串缓冲，避免输出无限增长耗尽内存。 */
    private class BoundedTail(private val maxChars: Int) {
        private val sb = StringBuilder()
        fun append(text: String) {
            if (text.isEmpty()) return
            synchronized(this) {
                sb.append(text)
                if (sb.length > maxChars * 2) {
                    sb.delete(0, sb.length - maxChars)
                }
            }
        }
        fun snapshot(): String = synchronized(this) {
            if (sb.length > maxChars) sb.substring(sb.length - maxChars) else sb.toString()
        }
    }
}
