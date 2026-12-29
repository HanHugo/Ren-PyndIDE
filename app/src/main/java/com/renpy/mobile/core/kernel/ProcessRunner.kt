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
        val pidFile = try { java.io.File.createTempFile("renpy-run-", ".pid") } catch (_: Throwable) { null }
        val d = "$"
        val pidScript = "echo " + d + d + " > \"" + "$1" + "\"; shift; exec \"" + "$@" + "\""
        val realArgv = if (pidFile != null) {
            listOf("/bin/sh", "-c", pidScript, "renpy-pid-wrapper", pidFile.absolutePath) + argv
        } else argv
        val pb = ProcessBuilder(realArgv)
        if (workingDir != null) pb.directory(workingDir)
        if (env != null) {
            pb.environment().clear()
            pb.environment().putAll(env)
        }
        pb.redirectErrorStream(true)
        val process = pb.start()
        val knownPid = pidFile?.let { readPidFile(it) }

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
            killTree(process, knownPid)
            throw e
        }

        if (timedOut) {
            killTree(process, knownPid)
            readerThread.join(1500L)
        } else {
            readerThread.join(3000L)
        }
        runCatching { pidFile?.delete() }
        val durationMs = (System.nanoTime() - start) / 1_000_000L
        return ProcessRunResult(
            exitCode = if (timedOut) -1 else process.exitValue(),
            outputTail = tail.snapshot(),
            timedOut = timedOut,
            durationMs = durationMs,
        )
    }

    /**
     * 持续排空子进程输出：用纯字节数组切分完整 UTF-8 字符边界（残余不完整字节最多 3 字节存入 carry），
     * 不使用固定容量 CharBuffer 池，杜绝 compact 积压 → BufferOverflow 退出读取线程 → 关管道触发子进程 SIGPIPE。
     */
    private fun drain(input: InputStream, tail: BoundedTail) {
        val buf = ByteArray(8192)
        var carry = ByteArray(0)
        while (true) {
            val n = input.read(buf)
            if (n < 0) {
                if (carry.isNotEmpty()) tail.append(String(carry, Charsets.UTF_8))
                break
            }
            val data = if (carry.isEmpty()) buf.copyOfRange(0, n) else carry + buf.copyOfRange(0, n)
            var cut = data.size
            var i = data.size - 1
            var cont = 0
            while (i >= 0 && cont < 3 && (data[i].toInt() and 0xC0) == 0x80) {
                cont++; i--
            }
            if (i >= 0) {
                val lead = data[i].toInt() and 0xFF
                val expectedLen = when {
                    lead and 0x80 == 0 -> 1
                    lead and 0xE0 == 0xC0 -> 2
                    lead and 0xF0 == 0xE0 -> 3
                    lead and 0xF8 == 0xF0 -> 4
                    else -> 1
                }
                val actualLen = data.size - i
                if (expectedLen > 1 && actualLen < expectedLen) cut = i
            }
            if (cut > 0) tail.append(String(data, 0, cut, Charsets.UTF_8))
            carry = data.copyOfRange(cut, data.size)
        }
    }

    /**
     * 终止整个进程树（兼容 Android API 26+ 的 java.lang.Process，不依赖 Java 9 的 descendants()）：
     * 从 /proc/<pid>/task/<pid>/children 自底向上收集子进程，先发 SIGKILL 杀干净孙进程再杀主进程，
     * 防止只杀外层 bash 留下孤儿 sleep / python 子进程继续跑。
     */
    fun killProcessTree(p: Process, knownRootPid: Int? = null) {
        val rootPid = knownRootPid ?: reflectivePid(p)
        if (rootPid > 0) {
            val children = collectDescendants(rootPid)
            for (cpid in children.asReversed()) {
                killPid(cpid)
            }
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
        if (rootPid > 0) {
            // 若主进程在收集后又有新子进程 fork 出来，再兜底扫一次
            for (cpid in collectDescendants(rootPid).asReversed()) killPid(cpid)
        }
    }

    private fun readPidFile(f: File): Int? {
        repeat(30) {
            val v = runCatching { f.readText().trim().toIntOrNull() }.getOrNull()
            if (v != null && v > 0) return v
            Thread.sleep(20L)
        }
        return null
    }

    private fun reflectivePid(p: Process): Int {
        runCatching {
            val m = Process::class.java.getMethod("pid")
            val v = (m.invoke(p) as Number).toInt()
            if (v > 0) return v
        }
        for (fieldName in listOf("pid", "processId")) {
            runCatching {
                val f = p.javaClass.getDeclaredField(fieldName)
                f.isAccessible = true
                val v = (f.get(p) as Number).toInt()
                if (v > 0) return v
            }
        }
        return -1
    }

    private fun killPid(pid: Int) {
        val exe = when {
            File("/system/bin/kill").canExecute() -> "/system/bin/kill"
            File("/bin/kill").canExecute() -> "/bin/kill"
            else -> "kill"
        }
        try {
            val killer = ProcessBuilder(exe, "-9", pid.toString()).redirectErrorStream(true).start()
            killer.waitFor(500, TimeUnit.MILLISECONDS)
        } catch (_: Throwable) {
            // 进程可能已自行退出
        }
    }

    /** 读取 /proc/<pid>/task/<pid>/children 获取直接子进程 PID（Linux/Android 原生接口）。 */
    fun directChildren(pid: Int): List<Int> = try {
        val txt = File("/proc/$pid/task/$pid/children").readText()
        txt.trim().split(' ', '\t', '\n', '\r').mapNotNull { it.trim().toIntOrNull() }
    } catch (_: Throwable) {
        emptyList()
    }

    fun collectDescendants(rootPid: Int, maxNodes: Int = 512): List<Int> {
        val result = mutableListOf<Int>()
        val queue = ArrayDeque<Int>()
        queue.add(rootPid)
        var visited = 0
        while (queue.isNotEmpty() && visited < maxNodes) {
            val cur = queue.removeFirst()
            visited++
            val kids = directChildren(cur)
            for (k in kids) {
                if (k != rootPid && k !in result) {
                    result.add(k)
                    queue.add(k)
                }
            }
        }
        return result
    }

    private fun killTree(p: Process, knownPid: Int? = null) = killProcessTree(p, knownPid)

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
