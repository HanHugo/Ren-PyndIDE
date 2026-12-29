package com.renpy.mobile.core.kernel

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class SupervisedProcessRunnerTest {

    private fun tempPidFile(): File {
        val f = File.createTempFile("sup-build-", ".pid")
        f.delete()
        f.deleteOnExit()
        return f
    }

    private fun tempLogFile(): File = File.createTempFile("sup-build-", ".log").apply { deleteOnExit() }

    private fun childPidOf(shellPid: Int): Int? {
        val children = ProcessRunner.collectDescendants(shellPid)
        return children.firstOrNull { it != shellPid }
    }

    @Test
    fun normalCommandReturnsZeroAndCleansPidFile() {
        val pidFile = tempPidFile()
        val log = tempLogFile()
        val token = ProcessCancelToken()
        val r = SupervisedProcessRunner.run(
            argv = listOf("/bin/sh", "-c", "echo supervised-ok"),
            workingDir = File("/tmp"), env = null, logFile = log, pidFile = pidFile,
            timeoutMs = 10_000L, cancelToken = token,
        )
        assertFalse(r.cancelled)
        assertFalse(r.timedOut)
        assertEquals(0, r.exitCode)
        assertTrue(log.readText().contains("supervised-ok"))
        assertFalse("正常结束必须删除 pidFile", pidFile.exists())
    }

    @Test
    fun timeoutKillsWholeProcessTreeAndReturnsTimeoutCode() {
        val pidFile = tempPidFile()
        val log = tempLogFile()
        val token = ProcessCancelToken()
        // sh 起一个后台 sleep 孙进程，防止只杀根留孤儿
        val script = "sleep 25 & echo ${'$'}! > '${log.absolutePath}.child'; sleep 25 & wait"
        val r = SupervisedProcessRunner.run(
            argv = listOf("/bin/sh", "-c", script),
            workingDir = File("/tmp"), env = null, logFile = log, pidFile = pidFile,
            timeoutMs = 350L, cancelToken = token,
        )
        assertTrue(r.timedOut)
        assertFalse(r.cancelled)
        assertEquals(SupervisedProcessRunner.EXIT_TIMEOUT, r.exitCode)
        assertTrue(r.durationMs < 8000L)
        val childPid = File(log.absolutePath + ".child").let { if (it.isFile) it.readText().trim().toIntOrNull() else null }
        assertNotNull("应记录到孙进程 PID", childPid)
        assertTrue("超时时孙进程也须被杀死", childPid == null || ProcessPidRegistry.isGoneOrZombie(childPid))
        assertFalse(pidFile.exists())
    }

    @Test
    fun externalCancelTokenKillsTreeAndReturnsCancelled() {
        val pidFile = tempPidFile()
        val log = tempLogFile()
        val token = ProcessCancelToken()
        Thread {
            Thread.sleep(300L)
            token.cancel()
        }.start()
        val t0 = System.currentTimeMillis()
        val r = SupervisedProcessRunner.run(
            argv = listOf("/bin/sh", "-c", "sleep 20"),
            workingDir = File("/tmp"), env = null, logFile = log, pidFile = pidFile,
            timeoutMs = 30_000L, cancelToken = token,
        )
        val elapsed = System.currentTimeMillis() - t0
        assertTrue(r.cancelled)
        assertFalse(r.timedOut)
        assertEquals(SupervisedProcessRunner.EXIT_CANCELLED, r.exitCode)
        assertTrue("外部取消应在 3 秒内杀死进程，实际 ${elapsed}ms", elapsed < 3500L)
        assertFalse(pidFile.exists())
    }

    @Test
    fun activeBuildRegistryPreventsConcurrentBuilds() {
        val t1 = ProcessCancelToken()
        val t2 = ProcessCancelToken()
        assertTrue(ActiveBuildRegistry.tryAcquire(t1))
        assertFalse("第二个并发打包必须被拒绝", ActiveBuildRegistry.tryAcquire(t2))
        assertTrue(ActiveBuildRegistry.isActive())
        assertTrue(ActiveBuildRegistry.cancelActive())
        assertTrue(t1.isCancelled)
        assertFalse(t2.isCancelled)
        ActiveBuildRegistry.release(t1)
        assertFalse(ActiveBuildRegistry.isActive())
        assertTrue(ActiveBuildRegistry.tryAcquire(t2))
        ActiveBuildRegistry.release(t2)
    }
}
