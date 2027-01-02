package com.renpy.mobile.core.visual

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class VisualEnhancementsTest {

    @Test
    fun autoLayoutProducesNonOverlappingGridAlignedLayers() {
        val start = VisualNode(id = "s", type = VisualNodeType.START, x = 100.0, y = 50.0)
        val d1 = VisualNode(id = "d1", type = VisualNodeType.DIALOGUE, x = 110.0, y = 240.0, text = "hi")
        val m1 = VisualNode(id = "m1", type = VisualNodeType.MENU, x = 130.0, y = 430.0)
        val d2 = VisualNode(id = "d2", type = VisualNodeType.DIALOGUE, x = 0.0, y = 600.0)
        val orphan = VisualNode(id = "orphan", type = VisualNodeType.DIALOGUE, x = 900.0, y = 0.0)
        val edges = listOf(
            VisualEdge(id = "e1", fromNodeId = "s", toNodeId = "d1"),
            VisualEdge(id = "e2", fromNodeId = "d1", toNodeId = "m1"),
            VisualEdge(id = "e3", fromNodeId = "m1", toNodeId = "d2", port = "choice_0"),
        )
        val graph = VisualGraph(id = "g", label = "start", nodes = listOf(start, d1, m1, d2, orphan), edges = edges)
        val pos = GraphAutoLayout.layout(graph)
        assertEquals(5, pos.size)
        for ((_, p) in pos) {
            assertEquals(0.0, p.first % GraphAutoLayout.GRID, 1e-6)
            assertEquals(0.0, p.second % GraphAutoLayout.GRID, 1e-6)
        }
        // 后续层级 y 必须严格递增
        assertTrue(pos.getValue("s").second < pos.getValue("d1").second)
        assertTrue(pos.getValue("d1").second < pos.getValue("m1").second)
        assertTrue(pos.getValue("m1").second < pos.getValue("d2").second)
        assertTrue(pos.getValue("d2").second < pos.getValue("orphan").second)
    }

    @Test
    fun clonePositionAvoidsExistingCards() {
        val src = VisualNode(id = "a", type = VisualNodeType.DIALOGUE, x = 0.0, y = 0.0)
        val graph = VisualGraph(id = "g", label = "start", nodes = listOf(src))
        val (x, y) = GraphAutoLayout.clonePosition(graph, src)
        val h = GraphAutoLayout.estimateHeight(src)
        assertTrue(kotlin.math.abs(y - src.y) >= h - 10.0 || kotlin.math.abs(x - src.x) >= GraphAutoLayout.CARD_WIDTH - 20.0)
    }

    @Test
    fun screenSkeletonWritesOnceAndDetectsDuplicates() {
        val root = Files.createTempDirectory("ve_screen_test").toFile()
        try {
            assertFalse(ScreenSkeleton.isValidName("1bad"))
            assertFalse(ScreenSkeleton.isValidName("has space"))
            assertTrue(ScreenSkeleton.isValidName("main_menu"))
            val (ok1, _) = ScreenSkeleton.createInProject(root, "custom_panel")
            assertTrue(ok1)
            val file = File(root, "game/ve_screens.rpy")
            assertTrue(file.isFile)
            val text = file.readText(Charsets.UTF_8)
            assertTrue(text.contains("screen custom_panel():"))
            assertTrue(text.contains("action Return(True)"))
            assertTrue(ScreenSkeleton.hasScreenDefinition(root, "custom_panel"))
            val (ok2, _) = ScreenSkeleton.createInProject(root, "custom_panel")
            assertTrue(ok2)
            assertEquals(text, file.readText(Charsets.UTF_8))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun legacyVisualEditorFolderMigratesWithoutDataLossAndIsIdempotent() {
        val root = Files.createTempDirectory("ve_mig_test").toFile()
        try {
            val legacy = File(root, "visual_editor").apply { mkdirs() }
            File(legacy, "project.json").writeText("{\"project\":1}", Charsets.UTF_8)
            val bakDir = File(legacy, "imported_backup/game/sub").apply { mkdirs() }
            File(bakDir, "a.rpy").writeText("label start:\n    return\n", Charsets.UTF_8)
            val stash = File(legacy, "restore_backup_123").apply { mkdirs() }
            File(stash, "ve_generated.rpyc").writeBytes(byteArrayOf(1, 2, 3))

            assertTrue(VisualStorage.migrateLegacyStorage(root))
            assertFalse("旧 visual_editor 目录应已移除", legacy.exists())
            val newDir = File(root, VisualStorage.STORAGE_DIR)
            assertEquals("{\"project\":1}", File(newDir, "project.json").readText(Charsets.UTF_8))
            assertEquals("label start:\n    return\n",
                File(newDir, "imported_backup/game/sub/a.rpy").readText(Charsets.UTF_8))
            assertEquals(3, File(newDir, "restore_backup_123/ve_generated.rpyc").length().toInt())

            // 再次执行幂等无副作用
            assertFalse(VisualStorage.migrateLegacyStorage(root))
            assertTrue(File(newDir, "project.json").isFile)
        } finally {
            root.deleteRecursively()
        }
    }
}
