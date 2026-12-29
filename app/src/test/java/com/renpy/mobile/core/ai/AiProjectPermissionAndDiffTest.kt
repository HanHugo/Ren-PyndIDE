package com.renpy.mobile.core.ai

import com.renpy.mobile.core.diff.LineDiff
import com.renpy.mobile.core.kernel.ActionType
import com.renpy.mobile.core.kernel.AiPermissionMode
import com.renpy.mobile.core.kernel.ApprovalDecision
import com.renpy.mobile.core.kernel.Approver
import com.renpy.mobile.core.kernel.CallerKind
import com.renpy.mobile.core.kernel.ToolAction
import com.renpy.mobile.core.kernel.ToolCaller
import com.renpy.mobile.core.kernel.ToolGateway
import com.renpy.mobile.core.snapshot.LocalFileSnapshotter
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiProjectPermissionAndDiffTest {

    private fun tempDir(prefix: String): File = Files.createTempDirectory(prefix).toFile()

    @Test
    fun permissionModesMatrix() {
        val full = AiPermissionMode.FULL_PROJECT
        assertFalse(full.needsApprovalForAi(ActionType.WRITE_FILE))
        assertFalse(full.needsApprovalForAi(ActionType.DELETE_FILE))
        assertFalse(full.needsApprovalForAi(ActionType.RENAME_FILE))
        assertFalse(full.needsApprovalForAi(ActionType.RUN_SHELL))
        assertFalse(full.needsApprovalForAi(ActionType.CHANGE_BUILD_MODE))
        assertFalse(full.needsApprovalForAi(ActionType.BUILD_APK))
        // 签名私钥与安装系统 APK 即使在项目全权下也保留审批
        assertTrue(full.needsApprovalForAi(ActionType.CHANGE_SIGNING))
        assertTrue(full.needsApprovalForAi(ActionType.INSTALL_APK))

        val autoEdits = AiPermissionMode.AUTO_EDITS
        assertFalse(autoEdits.needsApprovalForAi(ActionType.WRITE_FILE))
        assertTrue(autoEdits.needsApprovalForAi(ActionType.DELETE_FILE))
        assertTrue(autoEdits.needsApprovalForAi(ActionType.RUN_SHELL))

        val all = AiPermissionMode.APPROVE_ALL
        assertTrue(all.needsApprovalForAi(ActionType.WRITE_FILE))
        assertTrue(all.needsApprovalForAi(ActionType.BUILD_APK))
        assertEquals(AiPermissionMode.FULL_PROJECT, AiPermissionMode.fromName("garbage"))
    }

    @Test
    fun fullProjectNoPromptAndEscapeStillBlocked() = runBlocking {
        val root = tempDir("proj-")
        val outDir = tempDir("out-")
        try {
            var prompts = 0
            val snap = LocalFileSnapshotter(File(root.parentFile, root.name + "-snaps"))
            val gw = ToolGateway(
                allowedRoots = listOf(root), approver = Approver { prompts++; ApprovalDecision.ALLOW },
                snapshotter = snap, modeProvider = { AiPermissionMode.FULL_PROJECT },
            )
            // 写、删目录、终端、移动在 FULL_PROJECT 下全部零弹窗直接执行
            val r1 = gw.execute(ToolCaller(CallerKind.AI, "ai"), ToolAction(ActionType.WRITE_FILE, File(root, "game/a.rpy").path)) {
                File(root, "game").mkdirs(); File(root, "game/a.rpy").writeText("old"); "ok"
            }
            assertTrue(r1.ok); assertEquals(0, prompts); assertNotNull(r1.snapshotId)

            // 越界 ../ 依然被硬拒，不弹窗不执行
            val r2 = gw.execute(ToolCaller(CallerKind.AI, "ai"), ToolAction(ActionType.WRITE_FILE, File(root, "../escape.txt").path)) {
                File(root, "../escape.txt").writeText("bad"); "bad"
            }
            assertFalse(r2.ok)
            assertFalse(File(root.parentFile, "escape.txt").exists())
            assertEquals(0, prompts)

            // 连续两次写同一文件，逆序回滚应恢复到最初（文件不存在 → 被删除）
            val f = File(root, "game/a.rpy")
            gw.execute(ToolCaller(CallerKind.AI, "ai"), ToolAction(ActionType.WRITE_FILE, f.path)) { f.writeText("v2"); "ok" }
            assertEquals("v2", f.readText())
            val snapIds = gw.auditLog().mapNotNull { it.snapshotId }
            assertTrue(snapIds.size >= 2)
            gw.rollbackSnapshots(snapIds)
            assertFalse("快照回滚后新建的 game/a.rpy 应被清除", f.exists())
        } finally {
            root.deleteRecursively(); outDir.deleteRecursively()
            File(root.parentFile, root.name + "-snaps").deleteRecursively()
        }
    }

    @Test
    fun directoryDeleteAndMoveRollbackRestoresEverything() {
        val root = tempDir("proj-dir-")
        val snapDir = tempDir("snaps-dir-")
        try {
            val snap = LocalFileSnapshotter(snapDir)
            val sub = File(root, "game/images").apply { mkdirs() }
            File(sub, "bg.png").writeBytes(byteArrayOf(1, 2, 3, 4))
            val snap1 = snap.snapshot(listOf(sub))!!
            sub.deleteRecursively()
            assertFalse(sub.exists())
            assertEquals(1, snap.rollback(snap1))
            assertEquals(4L, File(root, "game/images/bg.png").length())

            // 移动 src→dst（dst 不存在）：快照两个路径联合，回滚后 src 恢复、dst 消失
            val src = File(root, "game/old.rpy").apply { writeText("label start:\n    return\n") }
            val dst = File(root, "game/new_name.rpy")
            val snapMove = snap.snapshot(listOf(src, dst))!!
            assertTrue(src.renameTo(dst))
            assertFalse(src.exists()); assertTrue(dst.exists())
            val n = snap.rollback(snapMove)
            assertTrue("回滚项数应 >=2，实际 $n", n >= 2)
            assertEquals("label start:\n    return\n", src.readText())
            assertFalse("移动目标在快照前不存在，回滚后应删除", dst.exists())
        } finally {
            root.deleteRecursively(); snapDir.deleteRecursively()
        }
    }

    @Test
    fun projectFsOpsFullCoverageAndBoundaries() {
        val root = tempDir("fsops-")
        try {
            val mk = ProjectFsOps.makeDir(root, "assets/bg")
            assertTrue(mk.ok)
            assertTrue(File(root, "assets/bg").isDirectory)

            val w = ProjectFsOps.writeText(root, "game/script.rpy", "label start:\n    e \"hi\"\n    return\n")
            assertTrue(w.ok); assertTrue(w.added >= 3)

            // ../ 与绝对路径逃逸被拒绝
            assertEquals(null, ProjectFsOps.resolveInside(root, "../evil.rpy"))
            assertEquals(null, ProjectFsOps.resolveInside(root, "/etc/passwd"))

            // 根目录保护：不能删根、不能移动根
            assertFalse(ProjectFsOps.deletePath(root, ".", recursive = true).ok)
            assertFalse(ProjectFsOps.movePath(root, "game", ".", overwrite = true).ok)

            // 非空目录不带 recursive 拒绝删，带 recursive 可删
            assertFalse(ProjectFsOps.deletePath(root, "game", recursive = false).ok)
            assertTrue(ProjectFsOps.deletePath(root, "game", recursive = true).ok)
            assertFalse(File(root, "game").exists())

            // 复制与防自身无限递归
            ProjectFsOps.writeText(root, "game/a.rpy", "label a:\n    pass\n")
            assertTrue(ProjectFsOps.copyPath(root, "game", "game_copy").ok)
            assertTrue(File(root, "game_copy/a.rpy").isFile)
            assertFalse(ProjectFsOps.copyPath(root, "game", "game/inside").ok)

            // 搜索文件名与内容
            val hit = ProjectFsOps.searchFiles(root, "pass")
            assertTrue(hit.ok); assertTrue(hit.detail.contains("game/a.rpy:2:"))
            val byName = ProjectFsOps.searchFiles(root, "", filePattern = "*.rpy")
            assertTrue(byName.detail.contains("game_copy/a.rpy"))

            // 分页读取大文件
            val bigLines = (1..200).joinToString("\n") { "line_$it" }
            ProjectFsOps.writeText(root, "game/big.rpy", bigLines)
            val page1 = ProjectFsOps.readText(root, "game/big.rpy", maxChars = 250, offsetLine = 1)
            assertTrue(page1.detail.contains("offset_line="))
            val page2 = ProjectFsOps.readText(root, "game/big.rpy", maxChars = 30000, offsetLine = 2)
            assertTrue(page2.detail.contains("line_2"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun pngDimensionsParsedPurely() {
        val root = tempDir("png-")
        try {
            val f = File(root, "t.png")
            val header = byteArrayOf(
                0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
                0, 0, 0, 13, 0x49, 0x48, 0x44, 0x52,
                0x00, 0x00, 0x07, 0x80.toByte(), // 1920
                0x00, 0x00, 0x04, 0x38, // 1080
            ) + ByteArray(8)
            f.writeBytes(header)
            assertEquals(1920 to 1080, ProjectFsOps.readImageDimensions(f))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun lineDiffCountsAndSnippet() {
        val oldT = "a\nb\nc\nd\n"
        val newT = "a\nx\nc\nd\ne\n"
        val r = LineDiff.compute(oldT, newT)
        assertEquals(2, r.added) // +x, +e
        assertEquals(1, r.removed) // -b
        val sn = LineDiff.snippet(oldT, newT)
        assertTrue(sn.any { it.startsWith("- b") })
        assertTrue(sn.any { it.startsWith("+ x") })
        assertEquals(0, LineDiff.compute("same", "same").removed)
    }
}
