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
}
