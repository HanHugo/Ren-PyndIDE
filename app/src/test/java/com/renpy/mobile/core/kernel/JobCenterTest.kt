package com.renpy.mobile.core.kernel

import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class JobCenterTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun progressLogsResultAndDomainMutexWork() = runBlocking {
        val bus = EventBus()
        val events = mutableListOf<KernelJobChangedEvent>()
        bus.subscribe<KernelJobChangedEvent> { events.add(it) }
        val jc = JobCenter(events = bus)
        try {
            val s1 = jc.start("compile", "engine.compile", "编译A") { ctx ->
                ctx.log("line-1")
                ctx.updateProgress(0.5f, "编译脚本", 50)
                ctx.storeResult("typed-result")
                ctx.setPayload("payload-path")
            }
            val snap1 = jc.await(s1.jobId)
            assertEquals(JobState.SUCCEEDED, snap1.state)
            assertEquals(50, snap1.percent)
            assertEquals("编译脚本", snap1.stage)
            assertEquals("payload-path", snap1.payload)
            assertEquals("typed-result", jc.resultOf(s1.jobId))
            assertTrue(jc.logs(s1.jobId).contains("line-1"))
            assertTrue(events.any { it.snapshot.state == JobState.SUCCEEDED })

            // 互斥域：A 未结束时同域第二个启动被拒绝，不同域可启动
            val slow = jc.start("package", "build.package", "打包慢") { ctx ->
                // 循环等待直到被取消
                val end = System.currentTimeMillis() + 30_000L
                while (!ctx.isCancelled && System.currentTimeMillis() < end) {
                    Thread.sleep(50)
                    ctx.updateProgress(0.1f)
                }
            } ?: error("首个任务不应为空")
            assertNotNull(jc.activeForDomain("build.package"))
            assertNull(jc.tryStart("package", "build.package", "重复打包") { })
            try {
                jc.start("package", "build.package", "重复打包2") { }
                fail("start 应抛 JobDomainBusyException")
            } catch (_: JobDomainBusyException) { }
            // 不同互斥域不受影响
            val other = jc.tryStart("compile", "engine.compile", "另一个编译") { } ?: error("不同 domain 应该允许并行")
            jc.await(other.jobId)

            assertTrue(jc.cancel(slow.jobId))
            val slowDone = jc.await(slow.jobId)
            assertEquals(JobState.CANCELLED, slowDone.state)
            assertNull(jc.activeForDomain("build.package"))
            // 域释放后可再次启动
            val again = jc.tryStart("package", "build.package", "再次打包") { } ?: error("域释放后应可重启")
            assertEquals(JobState.SUCCEEDED, jc.await(again.jobId).state)
        } finally {
            jc.close()
        }
        Unit
    }

    @Test
    fun cancelKillsSupervisedChildProcessTree() = runBlocking {
        val jc = JobCenter()
        try {
            val dir = tmp.newFolder("proc-cancel")
            val logFile = File(dir, "out.log")
            val pidFile = File(dir, "job.pid")
            val childPidFile = File(dir, "child.pid")
            val job = jc.start("package", "build.package", "测试杀树", timeoutMs = 20_000L) { ctx ->
                ctx.runProcess(
                    argv = listOf("bash", "-c", "sleep 25 & echo ${'$'}! > ${childPidFile.absolutePath}; wait"),
                    workingDir = dir, env = null, logFile = logFile, pidFile = pidFile, timeoutMs = 20_000L,
                )
            }
            // 等孙进程 pid 写入文件
            var childPid = 0
            val deadline = System.currentTimeMillis() + 4000L
            while (System.currentTimeMillis() < deadline) {
                if (childPidFile.exists()) {
                    childPid = childPidFile.readText().trim().toIntOrNull() ?: 0
                    if (childPid > 0) break
                }
                Thread.sleep(40)
            }
            assertTrue("子进程 pid 应已写入", childPid > 0)
            assertFalse(ProcessPidRegistry.isGoneOrZombie(childPid))

            assertTrue(jc.cancel(job.jobId))
            val finalSnap = withTimeoutOrNullCompat(6000L) { jc.await(job.jobId) }
            assertNotNull("取消后应及时返回终态", finalSnap)
            assertEquals(JobState.CANCELLED, finalSnap!!.state)
            assertTrue("孙进程应已被强杀", ProcessPidRegistry.isGoneOrZombie(childPid))
            assertFalse(pidFile.exists())
        } finally {
            jc.close()
        }
        Unit
    }

    @Test
    fun timeoutMarksTimedOutAndKillsProcess() = runBlocking {
        val jc = JobCenter()
        try {
            val dir = tmp.newFolder("proc-timeout")
            val job = jc.start("package", "build.package", "超时测试", timeoutMs = 350L) { ctx ->
                ctx.runProcess(
                    argv = listOf("bash", "-c", "sleep 20"),
                    workingDir = dir, env = null,
                    logFile = File(dir, "t.log"), pidFile = File(dir, "t.pid"), timeoutMs = 15_000L,
                )
            }
            val snap = jc.await(job.jobId)
            assertEquals(JobState.TIMED_OUT, snap.state)
            assertTrue(snap.message.contains("超时") || snap.message.contains("取消"))
        } finally {
            jc.close()
        }
        Unit
    }

    @Test
    fun ringBufferCapsAtMaxLines() = runBlocking {
        val jc = JobCenter()
        try {
            val job = jc.start("test", "test.d", "日志测试") { ctx ->
                for (i in 1..500) ctx.log("row-$i")
            }
            jc.await(job.jobId)
            val logs = jc.logs(job.jobId)
            assertEquals(JobCenter.MAX_LOG_LINES, logs.size)
            assertEquals("row-500", logs.last())
            assertEquals("row-201", logs.first())
            assertEquals(500L, jc.get(job.jobId)!!.totalLogCount)
        } finally {
            jc.close()
        }
        Unit
    }

    private suspend fun withTimeoutOrNullCompat(ms: Long, block: suspend () -> JobSnapshot): JobSnapshot? {
        return kotlinx.coroutines.withTimeoutOrNull(ms) { block() }
    }
}
