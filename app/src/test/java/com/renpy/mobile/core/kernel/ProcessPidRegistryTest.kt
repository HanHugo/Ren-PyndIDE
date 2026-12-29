package com.renpy.mobile.core.kernel

import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class ProcessPidRegistryTest {

    @Test
    fun parseStatHandlesSpacesAndParenthesesInComm() {
        val afterComm = "S " + (1..18).joinToString(" ") + " 987654"
        val text = "4242 (my proc) weird) $afterComm 99"
        val parsed = ProcessPidRegistry.parseStat(text)
        assertNotNull(parsed)
        assertEquals('S', parsed!!.first)
        assertEquals(987654L, parsed.second)
        assertNull(ProcessPidRegistry.parseStat("broken"))
    }

    @Test
    fun killRecordedTreeKillsChildrenAndRootButRefusesPidReuse() {
        val dir = Files.createTempDirectory("pidreg-test-").toFile()
        val childList = File(dir, "children.txt")
        val pidFile = File(dir, "root.pid")
        var proc: Process? = null
        try {
            val script = "sleep 30 & echo \$! >> ${childList.absolutePath}; sleep 30 & echo \$! >> ${childList.absolutePath}; wait"
            proc = ProcessBuilder("/bin/sh", "-c", script).start()
            val rootPid = ProcessPidRegistry.pidOf(proc)
            assertTrue("应能拿到真实根 PID", rootPid > 0)
            assertTrue(ProcessPidRegistry.record(pidFile, rootPid))
            assertTrue(ProcessPidRegistry.isRecordedAlive(pidFile))

            val deadline = System.currentTimeMillis() + 3000
            while (System.currentTimeMillis() < deadline) {
                val lines = if (childList.isFile) childList.readLines().filter { it.isNotBlank() } else emptyList()
                if (lines.size >= 2) break
                Thread.sleep(50)
            }
            val childPids = childList.readLines().mapNotNull { it.trim().toIntOrNull() }
            assertEquals(2, childPids.size)

            val killed = ProcessPidRegistry.killRecordedTree(pidFile)
            assertTrue("至少向根和后代发送 SIGKILL", killed >= 1)
            proc.waitFor(3, TimeUnit.SECONDS)

            val checkDeadline = System.currentTimeMillis() + 3000
            while (System.currentTimeMillis() < checkDeadline) {
                val allGone = ProcessPidRegistry.isGoneOrZombie(rootPid) && childPids.all { ProcessPidRegistry.isGoneOrZombie(it) }
                if (allGone) break
                Thread.sleep(100)
            }
            assertTrue("根进程已终止或为僵尸态", ProcessPidRegistry.isGoneOrZombie(rootPid))
            for (cp in childPids) {
                assertTrue("子进程 $cp 不应作为孤儿残留运行", ProcessPidRegistry.isGoneOrZombie(cp))
            }

            // PID 复用防护：starttime 不匹配时绝不杀进程
            proc = ProcessBuilder("sleep", "30").start()
            assertTrue(ProcessPidRegistry.record(pidFile, ProcessPidRegistry.pidOf(proc)))
            val realLine = pidFile.readText().trim().split(" ")
            pidFile.writeText("${realLine[0]} ${realLine[1].toLong() + 12345}\n")
            assertFalse(ProcessPidRegistry.isRecordedAlive(pidFile))
            assertEquals(0, ProcessPidRegistry.killRecordedTree(pidFile))
            assertTrue("starttime 不匹配的进程绝不能被误杀", proc.isAlive)
        } finally {
            runCatching { proc?.destroyForcibly()?.waitFor(2, TimeUnit.SECONDS) }
            dir.deleteRecursively()
        }
    }
}
