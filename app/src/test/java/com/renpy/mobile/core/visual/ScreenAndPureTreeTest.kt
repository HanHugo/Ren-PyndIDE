package com.renpy.mobile.core.visual

import com.renpy.mobile.model.FileNode
import com.renpy.mobile.ui.EditorTreePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenAndPureTreeTest {

    @Test
    fun screenNodeExportsCallShowHideAndCodecRoundTrips() {
        val start = VisualNode("s", VisualNodeType.START, x = 0.0, y = 0.0)
        val scr = VisualNode(
            "sc1", VisualNodeType.SCREEN, x = 0.0, y = 120.0,
            screenName = "main_menu", screenMode = "call",
            extra = mapOf("screenArgs" to "from_game=True"),
        )
        val show = VisualNode("sc2", VisualNodeType.SCREEN, x = 0.0, y = 260.0, screenName = "hud", screenMode = "show")
        val g = VisualGraph(
            id = "g1", label = "ve_test", nodes = listOf(start, scr, show),
            edges = listOf(
                VisualEdge("e1", "s", "sc1"),
                VisualEdge("e2", "sc1", "sc2"),
            ),
        )
        val project = VisualProject(name = "T", graphs = listOf(g), activeGraphId = "g1")
        val out = RpyExporter.export(project)
        val story = out.values.joinToString("\n")
        assertTrue(story.contains("call screen main_menu(from_game=True)"))
        assertTrue(story.contains("show screen hud"))

        val decoded = VisualCodec.decode(VisualCodec.encode(project))
        val nodes = decoded.graphs.first().nodes
        assertEquals("main_menu", nodes.first { it.id == "sc1" }.screenName)
        assertEquals("show", nodes.first { it.id == "sc2" }.screenMode)

        // 空界面名不阻断导出且导出 pass 兜底，但给出 warning 提示
        val blank = VisualNode("b", VisualNodeType.SCREEN, screenName = "")
        val issues = VisualValidator.validate(VisualProject(graphs = listOf(VisualGraph("g", "start", nodes = listOf(blank)))))
        assertTrue(issues.none { it.severity == "error" })
        assertTrue(issues.any { it.severity == "warning" })
        assertTrue(RpyExporter.export(VisualProject(graphs = listOf(VisualGraph("g", "start", nodes = listOf(blank))))).values.joinToString("\n").contains("pass"))
    }

    @Test
    fun pureTreeHidesIdeConfigAndBackupsButKeepsGameFiles() {
        val root = "/proj"
        val nodes = listOf(
            FileNode("game", true, listOf(
                FileNode("script.rpy", false, path = "$root/game/script.rpy"),
                FileNode("options.rpy", false, path = "$root/game/options.rpy"),
                FileNode("saves", true, listOf(FileNode("1-1.save", false, path = "$root/game/saves/1-1.save")), "$root/game/saves"),
                FileNode("images", true, listOf(FileNode("bg.png", false, path = "$root/game/images/bg.png")), "$root/game/images"),
                FileNode("options.rpyc", false, path = "$root/game/options.rpyc"),
            ), "$root/game"),
            FileNode("visual_editor", true, listOf(
                FileNode("imported_backup", true, listOf(
                    FileNode("game", true, listOf(FileNode("script.rpy", false, path = "$root/visual_editor/imported_backup/game/script.rpy")), "$root/visual_editor/imported_backup/game"),
                ), "$root/visual_editor/imported_backup"),
            ), "$root/visual_editor"),
            FileNode("android-build.json", false, path = "$root/android-build.json"),
            FileNode("local.properties", false, path = "$root/local.properties"),
            FileNode("README.md", false, path = "$root/README.md"),
        )
        val filtered = EditorTreePolicy.filterPureTree(nodes, root)
        val topNames = filtered.map { it.name }
        assertFalse("visual_editor" in topNames)
        assertFalse("android-build.json" in topNames)
        assertFalse("local.properties" in topNames)
        assertTrue("game" in topNames && "README.md" in topNames)

        val gameKids = filtered.first { it.name == "game" }.children.map { it.name }
        assertEquals(listOf("images", "options.rpy", "script.rpy").sorted(), gameKids.sorted())
    }
}
