package com.renpy.mobile.core.project

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class FileSyncAndAtomicSaveTest {

    @Test
    fun syncPolicyNeverOverwritesDirtyTabSilently() {
        assertEquals(FileSyncPolicy.Action.UNCHANGED, FileSyncPolicy.decide("h1", "h1", dirty = false))
        assertEquals(FileSyncPolicy.Action.RELOAD_CLEAN, FileSyncPolicy.decide("h2", "h1", dirty = false))
        assertEquals(FileSyncPolicy.Action.NOTIFY_DIRTY_CONFLICT, FileSyncPolicy.decide("h2", "h1", dirty = true))
        assertEquals(FileSyncPolicy.Action.DELETED_ON_DISK, FileSyncPolicy.decide(null, "h1", dirty = false))
    }

    @Test
    fun atomicSaveWithExpectedHashRejectsExternalWriteAndLeavesNoTempFiles() {
        val root = Files.createTempDirectory("atomic-save-").toFile()
        try {
            val game = File(root, "game").apply { mkdirs() }
            val f = File(game, "script.rpy")
            val store = ProjectFileStore(root)
            val initial = store.writeUtf8(f, "label start:\n    \"v1\"\n")
            assertTrue(initial is WriteOutcome.Written)
            val baseHash = (initial as WriteOutcome.Written).newHash

            // 模拟 AI 在编辑器打开期间改了盘
            f.writeText("label start:\n    \"ai_change\"\n")
            val blocked = store.writeUtf8(f, "label start:\n    \"user_overwrite\"\n", expectedHash = baseHash)
            assertTrue("旧哈希保存必须返回冲突拒绝覆盖", blocked is WriteOutcome.Conflict)
            assertEquals("label start:\n    \"ai_change\"\n", f.readText())

            // 用户明确选备份后覆盖后才允许写新哈希
            val overwritten = store.writeUtf8(f, "label start:\n    \"resolved\"\n", expectedHash = null)
            assertTrue(overwritten is WriteOutcome.Written)
            assertFalse("原子替换不应在目录里遗留 .renpy-save 临时文件",
                game.listFiles()!!.any { it.name.startsWith(".renpy-save-") })
        } finally {
            root.deleteRecursively()
        }
    }
}
