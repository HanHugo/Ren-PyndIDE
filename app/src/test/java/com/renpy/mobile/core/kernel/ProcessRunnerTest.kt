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
        val script = "i=0; while [ $i -lt 10000 ]; do printf '0123456789abcdef'; i=$((i+1)); done"
        val r = ProcessRunner.run(listOf("/bin/sh", "-c", script), timeoutMs = 5000, maxOutputChars = 2048)
        assertFalse(r.timedOut)
        assertEquals(0, r.exitCode)
        assertTrue(r.outputTail.length <= 2048)
    }

    @Test
    fun killProcessTreeEliminatesBackgroundChildren() {
        val proc = ProcessBuilder("/bin/sh", "-c", "sleep 20 & sleep 20 & wait").start()
        try {
            Thread.sleep(350)
            val rootPid = try { proc.javaClass.getMethod("pid").invoke(proc) as Int } catch (_: Exception) {
                val f = proc.javaClass.getDeclaredField("pid"); f.isAccessible = true; f.getInt(proc)
            }
            val kids = ProcessRunner.collectDescendants(rootPid)
            assertTrue("应通过 /proc 枚举到后台 sleep 子进程，实际=$kids", kids.isNotEmpty())
            val t0 = System.nanoTime()
            ProcessRunner.killProcessTree(proc)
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
            proc.destroyForcibly()
        }
    }

}
