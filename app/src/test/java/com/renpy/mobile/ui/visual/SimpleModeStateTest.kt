package com.renpy.mobile.ui.visual

import com.renpy.mobile.core.visual.RpyExporter
import com.renpy.mobile.core.visual.VisualEdge
import com.renpy.mobile.core.visual.VisualNodeType
import com.renpy.mobile.core.visual.VisualProject
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SimpleModeStateTest {

    private fun stateWithSimpleStart(): Pair<VisualEditorState, String> {
        val editor = VisualEditorState(VisualProject(name = "Demo"))
        val graphId = editor.addGraphWithDisplayName("第一章 相遇")
        return editor to graphId
    }

    @Test
    fun newGraphWithChineseDisplayNameAutoGeneratesSafeLabelAndEndReturn() {
        val (editor, gid) = stateWithSimpleStart()
        val g = editor.state.value.activeGraph!!
        assertEquals("start", g.label)
        assertEquals("第一章 相遇", editor.displayNameOf(g))
        assertEquals(gid, editor.state.value.activeGraphId)
        assertTrue(editor.state.value.issues.none { it.severity == "error" })
        val nextId = g.outgoing(g.startNode()!!.id, VisualEdge.PORT_NEXT)?.toNodeId
        assertEquals(VisualNodeType.RETURN, g.nodeById(nextId!!)?.type)

        val gid2 = editor.addGraphWithDisplayName("第二章 分别")
        val g2 = editor.state.value.project.graphs.first { it.id == gid2 }
        assertTrue(g2.label != "start")
        assertTrue(g2.label.matches(Regex("[A-Za-z_][A-Za-z0-9_]*")))
    }

    @Test
    fun insertMoveDeleteStepsKeepsMainChainConnected() {
        val (editor, _) = stateWithSimpleStart()
        val n1 = editor.insertSimpleStep(VisualNodeType.NARRATION, null)
        val n2 = editor.insertSimpleStep(VisualNodeType.DIALOGUE, n1)
        editor.updateNode(n2) { it.copy(text = "你好呀") }
        val n3 = editor.insertSimpleStep(VisualNodeType.SCENE, n2)
        editor.updateNode(n3) { it.copy(imageName = "bg class") }

        var g = editor.state.value.activeGraph!!
        assertEquals(listOf(n1, n2, n3), editor.simpleSteps(g).map { it.id })
        assertEquals(n1, g.outgoing(g.startNode()!!.id, VisualEdge.PORT_NEXT)?.toNodeId)
        assertEquals(n2, g.outgoing(n1, VisualEdge.PORT_NEXT)?.toNodeId)
        assertEquals(n3, g.outgoing(n2, VisualEdge.PORT_NEXT)?.toNodeId)
        val endTarget = g.outgoing(n3, VisualEdge.PORT_NEXT)?.toNodeId
        assertEquals(VisualNodeType.RETURN, g.nodeById(endTarget!!)?.type)

        editor.moveSimpleStep(n3, -1)
        g = editor.state.value.activeGraph!!
        assertEquals(listOf(n1, n3, n2), editor.simpleSteps(g).map { it.id })
        assertEquals(n3, g.outgoing(n1, VisualEdge.PORT_NEXT)?.toNodeId)
        assertEquals(n2, g.outgoing(n3, VisualEdge.PORT_NEXT)?.toNodeId)

        editor.deleteSimpleStep(n1)
        g = editor.state.value.activeGraph!!
        assertEquals(listOf(n3, n2), editor.simpleSteps(g).map { it.id })
        assertEquals(n3, g.outgoing(g.startNode()!!.id, VisualEdge.PORT_NEXT)?.toNodeId)
        assertTrue(editor.state.value.issues.none { it.severity == "error" })
    }

    @Test
    fun jumpStepsStayAtTailSoFollowingStepsNeverBecomeUnreachable() {
        val (editor, _) = stateWithSimpleStart()
        editor.insertSimpleStep(VisualNodeType.JUMP, null)
        val afterJump = editor.insertSimpleStep(VisualNodeType.NARRATION, null)
        val steps = editor.simpleSteps(editor.state.value.activeGraph!!)
        assertEquals(VisualNodeType.NARRATION, steps.first().type)
        assertEquals(afterJump, steps.first().id)
        assertEquals(VisualNodeType.JUMP, steps.last().type)
        editor.moveSimpleStep(steps.last().id, -1)
        assertEquals(VisualNodeType.JUMP, editor.simpleSteps(editor.state.value.activeGraph!!).last().type)
    }

    @Test
    fun menuOptionJumpAndContinueProducesCleanNativeRenpyAndCleansOrphans() {
        val (editor, _) = stateWithSimpleStart()
        editor.addGraphWithDisplayName("去教室")
        val targetLabel = editor.state.value.project.graphs.last().label
        val startGraphId = editor.state.value.project.graphs.first { it.label == "start" }.id
        editor.selectGraph(startGraphId)

        val sceneId = editor.insertSimpleStep(VisualNodeType.SCENE, null)
        editor.updateNode(sceneId) { it.copy(imageName = "bg room", transition = "dissolve") }
        val menuId = editor.insertSimpleStep(VisualNodeType.MENU, sceneId)
        val afterId = editor.insertSimpleStep(VisualNodeType.NARRATION, menuId)
        editor.updateNode(afterId) { it.copy(text = "汇合台词") }

        editor.setMenuChoiceTarget(menuId, 0, targetLabel)
        editor.setMenuChoiceTarget(menuId, 1, null)
        assertEquals(targetLabel, editor.menuChoiceTargetLabel(editor.state.value.activeGraph!!, menuId, 0))
        assertNull(editor.menuChoiceTargetLabel(editor.state.value.activeGraph!!, menuId, 1))

        val files = RpyExporter.export(editor.state.value.project)
        val story = files.entries.first { it.key.contains("10_ve_story_start") }.value
        assertTrue(story.contains("menu:"))
        assertTrue(story.contains("\"选项一\":"))
        assertTrue(story.contains("jump $targetLabel"))
        assertTrue(story.contains("pass"))

        val defs = files.entries.firstOrNull { it.key.contains("01_ve_definitions") }?.value ?: ""
        val settings = files.entries.firstOrNull { it.key.contains("00_ve_settings") }?.value ?: ""
        val dir = File("/tmp/simple-mode-rpy").apply { mkdirs() }
        File(dir, "00_settings.rpy").writeText(settings, Charsets.UTF_8)
        File(dir, "01_defs.rpy").writeText(defs, Charsets.UTF_8)
        File(dir, "10_story.rpy").writeText(story, Charsets.UTF_8)

        editor.setMenuChoiceTarget(menuId, 1, targetLabel)
        assertEquals(2, editor.state.value.activeGraph!!.nodes.count { it.type == VisualNodeType.JUMP })
        editor.deleteSimpleStep(menuId)
        val gAfter = editor.state.value.activeGraph!!
        assertEquals(0, gAfter.nodes.count { it.type == VisualNodeType.JUMP })
        assertTrue(editor.state.value.issues.none { it.severity == "error" })
    }

    @Test
    fun sceneBlankImageBlockedAndCharacterCreationClean() {
        val (editor, _) = stateWithSimpleStart()
        editor.defaultSceneImage = ""
        val sceneId = editor.insertSimpleStep(VisualNodeType.SCENE, null)
        assertTrue(editor.state.value.issues.any { it.nodeId == sceneId && it.severity == "error" })
        editor.updateNode(sceneId) { it.copy(imageName = "bg room") }
        assertTrue(editor.state.value.issues.none { it.nodeId == sceneId && it.severity == "error" })

        val chId = editor.addCharacterForSimple("小明")
        val dId = editor.insertSimpleStep(VisualNodeType.DIALOGUE, null)
        editor.updateNode(dId) { it.copy(characterId = chId, text = "今天天气真好") }
        val out = RpyExporter.export(editor.state.value.project)
        val allText = out.values.joinToString("\n")
        assertTrue(allText.contains("小明"))
        assertTrue(allText.contains("今天天气真好"))
        assertTrue(editor.state.value.issues.none { it.severity == "error" })
        assertNotNull(editor.addCharacterForSimple("小红"))
    }
}
