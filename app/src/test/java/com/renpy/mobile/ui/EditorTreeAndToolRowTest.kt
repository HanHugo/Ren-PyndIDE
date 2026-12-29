package com.renpy.mobile.ui

import com.renpy.mobile.ai.AiNativeTools
import com.renpy.mobile.ai.ToolRowModel
import com.renpy.mobile.model.FileNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorTreeAndToolRowTest {

    @Test
    fun treeFiltersRpycAndSavesByDefaultAndKeepsWhenEnabled() {
        val tree = listOf(
            FileNode("game", isDirectory = true, children = listOf(
                FileNode("script.rpy", false),
                FileNode("script.rpyc", false),
                FileNode("saves", true, listOf(FileNode("1-1.save", false))),
                FileNode("images", true, listOf(FileNode("bg.png", false))),
            ), path = "/p/game"),
            FileNode(".git", true, listOf(FileNode("config", false))),
            FileNode(".renpyndide", true, listOf(FileNode("snapshots", true))),
        )
        val clean = EditorTreePolicy.filterTree(tree, showArtifacts = false)
        assertEquals(listOf("game"), clean.map { it.name })
        val gameKids = clean.first().children.map { it.name }
        assertTrue(gameKids.containsAll(listOf("script.rpy", "images")))
        assertTrue("script.rpyc" !in gameKids && "saves" !in gameKids)

        val withArtifacts = EditorTreePolicy.filterTree(tree, showArtifacts = true)
        val kids2 = withArtifacts.first().children.map { it.name }
        assertTrue(kids2.contains("script.rpyc") && kids2.contains("saves"))
        assertEquals("始终隐藏快照目录 .renpyndide", false, withArtifacts.any { it.name == ".renpyndide" })
    }

    @Test
    fun outlineExtractsLabelsScreensMenusDefinesAndLines() {
        val text = """
            # comment label fake:
            define e = Character("E")
            default persistent.score = 0
            image bg room = "bg.png"

            label start:
                scene bg room
                menu:
                    "继续":
                        jump next

            screen hud():
                text "hi"

            label next:
                return
        """.trimIndent()
        val outline = EditorTreePolicy.outline(text)
        val names = outline.map { it.name }
        assertTrue("start" in names && "hud" in names && "next" in names)
        assertTrue("e" in names && "bg room" in names)
        val start = outline.first { it.name == "start" }
        val next = outline.first { it.name == "next" }
        assertTrue(start.line < next.line && start.line > 5)
        assertEquals(1, outline.count { it.kind == "menu" })
        assertEquals(false, names.contains("fake"))
    }

    @Test
    fun toolRowModelFormatsHumanReadableTargets() {
        val w = ToolRowModel.describe(AiNativeTools.WRITE_FILE, """{"path":"game/script.rpy","content":"abc"}""")
        assertEquals("写入", w.verb)
        assertEquals("game/script.rpy", w.target)
        val m = ToolRowModel.describe(AiNativeTools.MOVE_FILE, """{"path":"game/a.rpy","target_path":"game/b.rpy"}""")
        assertEquals("移动", m.verb)
        assertTrue(m.target.contains("a.rpy") && m.target.contains("b.rpy"))
        val t = ToolRowModel.describe(AiNativeTools.TERMINAL, """{"script":"ls -la"}""")
        assertEquals("终端", t.verb)
        assertEquals("ls -la", t.target)
    }
}
