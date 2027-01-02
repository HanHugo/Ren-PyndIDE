package com.renpy.mobile.core.visual

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VisualStageTest {

    private fun projectWithShow(placement: StagePlacement): VisualProject {
        val show = StagePlacement.applyTo(
            VisualNode("n3", VisualNodeType.SHOW, imageName = "eileen happy"),
            placement,
        )
        val nodes = listOf(
            VisualNode("n1", VisualNodeType.START),
            VisualNode("n2", VisualNodeType.SCENE, imageName = "bg room", transition = "dissolve"),
            show,
            VisualNode("n4", VisualNodeType.DIALOGUE, speaker = "e", text = "你好"),
            VisualNode("n5", VisualNodeType.RETURN),
        )
        val edges = listOf(
            VisualEdge("e1", "n1", "n2"), VisualEdge("e2", "n2", "n3"),
            VisualEdge("e3", "n3", "n4"), VisualEdge("e4", "n4", "n5"),
        )
        return VisualProject(graphs = listOf(VisualGraph("g1", "start", nodes, edges)))
    }

    @Test
    fun presetPlacementExportsAtPresetWithoutTransform() {
        val files = RpyExporter.export(projectWithShow(StagePlacement(1.0, 1.0, 1.0)))
        val story = files["ve_generated/10_ve_story_start.rpy"]!!
        assertTrue(story.contains("show eileen happy at right"))
        assertTrue(!files["ve_generated/01_ve_definitions.rpy"]!!.contains("transform ve_pos_"))
    }

    @Test
    fun customPlacementExportsTransformAndRoundTrips() {
        val placement = StagePlacement(0.72, 0.9, 1.25)
        val files = RpyExporter.export(projectWithShow(placement))
        val defs = files["ve_generated/01_ve_definitions.rpy"]!!
        assertTrue(defs.contains("transform ve_pos_g1_n3:"))
        assertTrue(defs.contains("    xalign 0.72"))
        assertTrue(defs.contains("    yalign 0.9"))
        assertTrue(defs.contains("    zoom 1.25"))
        val story = files["ve_generated/10_ve_story_start.rpy"]!!
        assertTrue(story.contains("show eileen happy at ve_pos_g1_n3"))
        // 往返：导入还原 extra，再导出逐文件一致
        val imported = RpyImporter.importFiles(files).project
        val show = imported.graphs[0].nodes.first { it.type == VisualNodeType.SHOW }
        assertEquals(0.72, StagePlacement.of(show).xalign, 0.0001)
        assertEquals(0.9, StagePlacement.of(show).yalign, 0.0001)
        assertEquals(1.25, StagePlacement.of(show).zoom, 0.0001)
        val reexported = RpyExporter.export(imported)
        assertEquals(files.keys, reexported.keys)
        for (key in files.keys) assertEquals("文件 $key 往返不一致", files[key], reexported[key])
    }

    @Test
    fun snapAndApplyTo() {
        // 靠近 center 吸附；y 靠近底部吸附
        assertEquals("center", StagePlacement(0.52, 0.98, 1.0).snapped().preset)
        assertNull(StagePlacement(0.6, 1.0, 1.0).snapped().preset)
        // zoom 非 1 不是预设
        assertNull(StagePlacement(0.5, 1.0, 1.2).preset)
        val node = StagePlacement.applyTo(
            VisualNode("n", VisualNodeType.SHOW, imageName = "eileen"),
            StagePlacement(0.0, 1.0, 1.0),
        )
        assertEquals("left", node.atPosition)
        assertTrue(!StagePlacement.hasCustom(node))
    }

    @Test
    fun sceneBuilderRebuildsStageAtFocus() {
        val nodes = listOf(
            VisualNode("a", VisualNodeType.START),
            VisualNode("b", VisualNodeType.SCENE, imageName = "bg room"),
            VisualNode("c", VisualNodeType.SHOW, imageName = "eileen happy", atPosition = "left"),
            VisualNode("d", VisualNodeType.SHOW, imageName = "lucy smile", atPosition = "right"),
            VisualNode("e", VisualNodeType.SHOW, imageName = "eileen sad", atPosition = "center"),
            VisualNode("f", VisualNodeType.DIALOGUE, speaker = "e", text = "……"),
            VisualNode("g", VisualNodeType.HIDE, imageName = "lucy"),
            VisualNode("h", VisualNodeType.RETURN),
        )
        val edges = listOf("a" to "b", "b" to "c", "c" to "d", "d" to "e", "e" to "f", "f" to "g", "g" to "h")
            .mapIndexed { i, (from, to) -> VisualEdge("e$i", from, to) }
        val graph = VisualGraph("g", "start", nodes, edges)

        val atDialogue = StageSceneBuilder.build(graph, "f")
        assertEquals("bg room", atDialogue.backgroundImage)
        assertEquals(2, atDialogue.sprites.size)
        // eileen 被 sad 替换且位置更新
        val eileen = atDialogue.sprites.first { it.tag == "eileen" }
        assertEquals("eileen sad", eileen.imageName)
        assertEquals(0.5, eileen.placement.xalign, 0.0001)
        assertEquals("f", atDialogue.dialogueNodeId)

        // 焦点 hide：lucy 还在但标记 willHide
        val atHide = StageSceneBuilder.build(graph, "g")
        assertTrue(atHide.sprites.first { it.tag == "lucy" }.willHide)
    }

    @Test
    fun imageResolverMatchesRenpyConventions() {
        val assets = listOf(
            "images/bg_room.png", "images/eileen_happy.png",
            "images/lucy/smile.png", "gui/main_menu.png",
        )
        assertEquals("images/bg_room.png", StageImageResolver.resolve("bg room", assets))
        assertEquals("images/eileen_happy.png", StageImageResolver.resolve("eileen happy", assets))
        assertEquals("images/lucy/smile.png", StageImageResolver.resolve("lucy smile", assets))
        assertNull(StageImageResolver.resolve("nobody here", assets))
        assertEquals(
            "images/custom.png",
            StageImageResolver.resolve(
                "bg room", assets,
                listOf(VisualImageDef("i", "bg room", "images/custom.png")),
            ),
        )
        assertEquals("bg room", StageImageResolver.imageNameOf("images/bg_room.png"))
    }
}
