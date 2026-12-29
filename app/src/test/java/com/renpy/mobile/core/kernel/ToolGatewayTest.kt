package com.renpy.mobile.core.kernel

import com.renpy.mobile.core.snapshot.LocalFileSnapshotter
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ToolGatewayTest {

    private fun withGateway(
        approver: Approver,
        blockBody: (File, File, ToolGateway, LocalFileSnapshotter) -> Unit,
    ) = runBlocking {
        val root = Files.createTempDirectory("gw-root-").toFile()
        val outside = Files.createTempDirectory("gw-out-").toFile()
        try {
            val snap = LocalFileSnapshotter(File(root, ".snapshots"))
            val gw = ToolGateway(listOf(root), approver, snap)
            blockBody(root, outside, gw, snap)
        } finally {
            root.deleteRecursively()
            outside.deleteRecursively()
        }
    }

    @Test
    fun dotDotAndSymlinkEscapeBlockedBeforeApprover() {
        var approverCalls = 0
        withGateway(approver = Approver { approverCalls++; ApprovalDecision.ALLOW }) { root, outside, gw, _ ->
            runBlocking {
                val outsideFile = File(outside, "stolen.txt")
                outsideFile.writeText("untouched")

                val r1 = gw.execute(
                    ToolCaller(CallerKind.AI, "ai"),
                    ToolAction(ActionType.WRITE_FILE, targetPath = File(root, "../evil.txt").path),
                ) { File(root, "../evil.txt").writeText("bad"); "done" }
                assertFalse(r1.ok)
                assertEquals(ApprovalDecision.DENY, r1.approved)

                // 在项目目录内放指向外部目录文件的软链接：canonical 解析后越界，必须拦截
                val link = File(root, "link.txt")
                try {
                    Files.createSymbolicLink(link.toPath(), outsideFile.toPath())
                    val r2 = gw.execute(
                        ToolCaller(CallerKind.AI, "ai"),
                        ToolAction(ActionType.WRITE_FILE, targetPath = link.path),
                    ) { link.writeText("pwned"); "done" }
                    assertFalse(r2.ok)
                    assertEquals("untouched", outsideFile.readText())
                } catch (e: UnsupportedOperationException) {
                    // 极少数文件系统不支持软链接时跳过此子断言
                }

                assertEquals("越界请求绝不应弹出审批框询问用户", 0, approverCalls)
            }
        }
    }

    @Test
    fun writeSnapshotAndRollbackRestoresOriginal() {
        withGateway(Approver { ApprovalDecision.ALLOW }) { root, _, gw, snap ->
            runBlocking {
                val f = File(root, "script.rpy").apply { writeText("label start:\n") }
                val out = gw.execute(
                    ToolCaller(CallerKind.AI, "ai"),
                    ToolAction(ActionType.WRITE_FILE, targetPath = f.path),
                ) { f.writeText("broken text"); "ok" }
                assertTrue(out.ok)
                assertNotNull(out.snapshotId)
                assertEquals("broken text", f.readText())

                val n = snap.rollback(out.snapshotId!!)
                assertEquals(1, n)
                assertEquals("label start:\n", f.readText())
            }
        }
    }

    @Test
    fun sessionApprovalNeverRemembersShell() {
        var approveCalls = 0
        val approver = Approver { approveCalls++; ApprovalDecision.ALLOW_SESSION }
        withGateway(approver) { root, _, gw, _ ->
            runBlocking {
                val f = File(root, "a.txt")
                gw.execute(ToolCaller(CallerKind.AI, "ai"), ToolAction(ActionType.WRITE_FILE, f.path)) { "1" }
                gw.execute(ToolCaller(CallerKind.AI, "ai"), ToolAction(ActionType.WRITE_FILE, f.path)) { "2" }
                assertEquals("WRITE_FILE 会话内低风险写可记忆一次授权", 1, approveCalls)

                gw.execute(ToolCaller(CallerKind.AI, "ai"), ToolAction(ActionType.RUN_SHELL, summary = "ls")) { "3" }
                gw.execute(ToolCaller(CallerKind.AI, "ai"), ToolAction(ActionType.RUN_SHELL, summary = "id")) { "4" }
                assertEquals("RUN_SHELL 绝不允许会话记忆绕过审批", 3, approveCalls)
            }
        }
    }

    @Test
    fun timeoutEnforcedAndAuditWritten() {
        withGateway(Approver { ApprovalDecision.ALLOW }) { _, _, gw, _ ->
            runBlocking {
                val t0 = System.currentTimeMillis()
                val out = gw.execute(
                    ToolCaller(CallerKind.AI, "ai"),
                    ToolAction(ActionType.RUN_SHELL, summary = "sleep 10"),
                    timeoutMs = 120L,
                ) {
                    delay(10_000)
                    "never reached"
                }
                val elapsed = System.currentTimeMillis() - t0
                assertFalse(out.ok)
                assertTrue(out.message.contains("超时"))
                assertTrue("超时应快速返回，实际耗时 ${elapsed}ms", elapsed < 3000L)

                val logs = gw.auditLog()
                assertEquals(1, logs.size)
                assertFalse(logs[0].ok)
            }
        }
    }

    @Test
    fun aiBuildRequiresApprovalWhileUserBuildDoesNot() {
        var prompts = 0
        withGateway(Approver { prompts++; ApprovalDecision.ALLOW }) { _, _, gw, _ ->
            runBlocking {
                gw.execute(ToolCaller(CallerKind.USER, "button"), ToolAction(ActionType.BUILD_APK)) { "built" }
                assertEquals(0, prompts)
                gw.execute(ToolCaller(CallerKind.AI, "ai"), ToolAction(ActionType.BUILD_APK)) { "built" }
                assertEquals(1, prompts)
            }
        }
    }
}
