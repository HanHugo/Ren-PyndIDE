package com.renpy.mobile.core.kernel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProcessRunnerTest {
    @Test
    fun simpleCommandReturnsOutputAndZeroExit() {
        val r = ProcessRunner.run(listOf("/bin/sh", "-c", "printf 'hello-renpy'"), timeoutMs = 5000)
        assertFalse(r.timedOut)
        assertEquals(0, r.exitCode)
        assertTrue(r.outputTail.contains("hello-renpy"))
    }

    @Test
    fun timeoutActuallyKillsLongSleepFast() {
        val t0 = System.nanoTime()
        val r = ProcessRunner.run(listOf("/bin/sh", "-c", "sleep 10"), timeoutMs = 300)
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000L
        assertTrue(r.timedOut)
        assertEquals(-1, r.exitCode)
        assertTrue("超时未在合理时间内返回，实际 ${elapsedMs}ms", elapsedMs < 3000)
    }

    @Test
    fun hugeOutputDoesNotDeadlockOrGrowUnbounded() {
        // 持续输出约 200KB，验证管道不会因未排空而堵塞，且内存尾部缓冲不超过上限
        val r = ProcessRunner.run(listOf("/bin/sh", "-c", "seq 1 40000"), timeoutMs = 5000, maxOutputChars = 2048)
        assertFalse(r.timedOut)
        assertEquals(0, r.exitCode)
        assertTrue(r.outputTail.length <= 2048)
        assertTrue("管道必须完整排空到最后一行 40000，实际尾部=${r.outputTail.takeLast(60)}", r.outputTail.trim().endsWith("40000"))
    }

    @Test
    fun multibyteUtf8AcrossPipeChunksIsNotCorrupted() {
        // 生成 6000 次「中文字符」跨越任意 8192 字节块边界，验证不丢字不乱码且正常退出
        val py = if (java.io.File("/usr/bin/python3").canExecute()) "/usr/bin/python3" else "python3"
        val code = "import sys; sys.stdout.write(chr(0x7532)+chr(0x4e59)+chr(0x4e19)+chr(0x4e01))" +
            ".join(['']) if False else sys.stdout.write((chr(0x7532)+chr(0x4e59)+chr(0x4e19)+chr(0x4e01)) * 6000)"
        val r = ProcessRunner.run(listOf(py, "-c", code), timeoutMs = 8000, maxOutputChars = 100000)
        assertFalse(r.timedOut)
        assertEquals(0, r.exitCode)
        assertEquals("甲乙丙丁".repeat(6000), r.outputTail)
    }


    @Test
    fun killProcessTreeEliminatesBackgroundChildren() {
        val pidFile = java.io.File.createTempFile("test-tree-", ".pid")
        pidFile.delete()
        val script = "echo $$ > " + pidFile.absolutePath + "; sleep 20 & sleep 20 & wait"
        val proc = ProcessBuilder("/bin/sh", "-c", script).start()
        try {
            var rootPid = -1
            repeat(50) {
                val v = runCatching { pidFile.readText().trim().toIntOrNull() }.getOrNull()
                if (v != null && v > 0) { rootPid = v; return@repeat }
                Thread.sleep(40)
            }
            assertTrue("未拿到 shell 写入的根 PID", rootPid > 0)
            Thread.sleep(200)
            val kids = ProcessRunner.collectDescendants(rootPid)
            assertTrue("应通过 /proc 枚举到后台 sleep 子进程，实际=$kids", kids.isNotEmpty())
            val t0 = System.nanoTime()
            ProcessRunner.killProcessTree(proc, rootPid)
            val elapsed = (System.nanoTime() - t0) / 1_000_000L
            assertTrue("杀进程树耗时异常 ${elapsed}ms", elapsed < 3000)
            Thread.sleep(200)
            val alive = kids.filter { pid ->
                val stat = java.io.File("/proc/$pid/stat")
                if (!stat.exists()) false
                else {
                    val txt = stat.readText()
                    val rparen = txt.lastIndexOf(')')
                    val state = if (rparen >= 0) txt.substring(rparen + 2).firstOrNull() else '?'
                    state != 'Z'
                }
            }
            assertTrue("仍存在未被杀掉的子进程 PID：$alive", alive.isEmpty())
        } finally {
            pidFile.delete()
            proc.destroyForcibly()
        }
    }
}
