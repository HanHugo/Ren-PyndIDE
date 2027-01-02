package com.renpy.mobile.core.visual

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class VisualCoreTest {

    private fun sampleProject(): VisualProject {
        val nodes = listOf(
            VisualNode("n1", VisualNodeType.START),
            VisualNode("n2", VisualNodeType.SCENE, imageName = "bg room", transition = "dissolve"),
            VisualNode("n3", VisualNodeType.SHOW, imageName = "eileen happy", atPosition = "center"),
            VisualNode("n4", VisualNodeType.DIALOGUE, characterId = "c1", text = "你好，\"世界\"！"),
            VisualNode("n5", VisualNodeType.NARRATION, text = "她笑了笑。"),
            VisualNode(
                "n6", VisualNodeType.MENU, menuPrompt = "去哪？",
                menuChoices = listOf(
                    VisualMenuChoice("去公园"),
                    VisualMenuChoice("回家", condition = "affection > 0"),
                ),
            ),
            VisualNode("n7", VisualNodeType.ASSIGN, expression = "affection", valueExpression = "affection + 1"),
            VisualNode("n8", VisualNodeType.JUMP, targetLabel = "ending"),
            VisualNode("n9", VisualNodeType.PAUSE, expression = "0.5"),
            VisualNode("n10", VisualNodeType.RETURN),
        )
        val edges = listOf(
            VisualEdge("e1", "n1", "n2"),
            VisualEdge("e2", "n2", "n3"),
            VisualEdge("e3", "n3", "n4"),
            VisualEdge("e4", "n4", "n5"),
            VisualEdge("e5", "n5", "n6"),
            VisualEdge("e6", "n6", "n7", VisualEdge.choicePort(0)),
            VisualEdge("e7", "n6", "n9", VisualEdge.choicePort(1)),
            VisualEdge("e8", "n7", "n8"),
            VisualEdge("e9", "n9", "n10"),
            VisualEdge("e10", "n6", "n10"),
        )
        return VisualProject(
            name = "示例",
            graphs = listOf(VisualGraph("g1", "start", nodes, edges)),
            characters = listOf(VisualCharacter("c1", "e", "艾琳", "#c8ffc8")),
            images = listOf(VisualImageDef("i1", "bg room", "images/bg_room.png")),
            variables = listOf(VisualVariable("v1", "affection", "0")),
            activeGraphId = "g1",
        )
    }

    @Test
    fun codecRoundTripsProjectAndExtraFields() {
        val project = sampleProject().copy(extra = mapOf("futureField" to "keep-me"))
        val decoded = VisualCodec.decode(VisualCodec.encode(project))
        assertEquals("示例", decoded.name)
        assertEquals(VISUAL_SCHEMA_VERSION, decoded.schemaVersion)
        assertEquals("keep-me", decoded.extra["futureField"])
        assertEquals(1, decoded.graphs.size)
        val graph = decoded.graphs[0]
        assertEquals("start", graph.label)
        assertEquals(10, graph.nodes.size)
        assertEquals(10, graph.edges.size)
        val menu = graph.nodeById("n6")!!
        assertEquals(2, menu.menuChoices.size)
        assertEquals("affection > 0", menu.menuChoices[1].condition)
        assertEquals("c1", graph.nodeById("n4")!!.characterId)
        assertEquals("艾琳", decoded.characters[0].name)
        assertEquals("bg room", decoded.images[0].name)
        assertEquals("affection", decoded.variables[0].name)
    }

    @Test
    fun exporterProducesMultiFileLayoutWithNodeMapping() {
        val files = RpyExporter.export(sampleProject())
        assertTrue(files.keys.contains("ve_generated/00_ve_settings.rpy"))
        assertTrue(files.keys.contains("ve_generated/01_ve_definitions.rpy"))
        val story = files["ve_generated/10_ve_story_start.rpy"]!!
        assertTrue(story.contains("label start:"))
        assertTrue(story.contains("# @ve:node=g1:n4"))
        assertTrue(story.contains("scene bg room with dissolve"))
        assertTrue(story.contains("show eileen happy at center"))
        assertTrue(story.contains("e \"你好，\\\"世界\\\"！\""))
        assertTrue(story.contains("\"她笑了笑。\""))
        val defs = files["ve_generated/01_ve_definitions.rpy"]!!
        assertTrue(defs.contains("define e = Character(\"艾琳\", color=\"#c8ffc8\")"))
        assertTrue(defs.contains("image bg room = \"images/bg_room.png\""))
        assertTrue(defs.contains("default affection = 0"))
    }

    @Test
    fun exporterMenuBranchesAndMerge() {
        val story = RpyExporter.export(sampleProject())["ve_generated/10_ve_story_start.rpy"]!!
        assertTrue(story.contains("menu:"))
        assertTrue(story.contains("\"去哪？\""))
        assertTrue(story.contains("\"去公园\":"))
        assertTrue(story.contains("\"回家\" if affection > 0:"))
        assertTrue(story.contains("\$ affection = affection + 1"))
        assertTrue(story.contains("jump ending"))
        assertTrue(story.contains("pause 0.5"))
        // menu 汇合点 n10 只展开一次（return），分支内不重复
        assertEquals(1, story.split("return").size - 1)
    }

    @Test
    fun exporterConditionBranches() {
        val project = VisualProject(
            graphs = listOf(
                VisualGraph(
                    "g", "start",
                    nodes = listOf(
                        VisualNode("a", VisualNodeType.START),
                        VisualNode("b", VisualNodeType.CONDITION, expression = "affection > 5"),
                        VisualNode("c", VisualNodeType.NARRATION, text = "好感很高"),
                        VisualNode("d", VisualNodeType.NARRATION, text = "还行"),
                        VisualNode("e", VisualNodeType.RETURN),
                    ),
                    edges = listOf(
                        VisualEdge("1", "a", "b"),
                        VisualEdge("2", "b", "c", VisualEdge.PORT_TRUE),
                        VisualEdge("3", "b", "d", VisualEdge.PORT_FALSE),
                        VisualEdge("4", "c", "e"),
                        VisualEdge("5", "d", "e"),
                        VisualEdge("6", "b", "e"),
                    ),
                ),
            ),
        )
        val story = RpyExporter.export(project)["ve_generated/10_ve_story_start.rpy"]!!
        assertTrue(story.contains("if affection > 5:"))
        assertTrue(story.contains("else:"))
        assertTrue(story.contains("\"好感很高\""))
        assertTrue(story.contains("\"还行\""))
        assertEquals(1, story.split("return").size - 1)
    }

    @Test
    fun quoteEscapesStringLayerOnlyAndKeepsRenpyMarkup() {
        assertEquals("\"a\\\"b\"", RpyExporter.quote("a\"b"))
        assertEquals("\"a\\\\b\"", RpyExporter.quote("a\\b"))
        assertEquals("\"[name]\"", RpyExporter.quote("[name]"))
        assertEquals("\"{b}粗{/b}\"", RpyExporter.quote("{b}粗{/b}"))
        assertEquals("\"[[转义]] 100%\"", RpyExporter.quote("[[转义]] 100%"))
        assertEquals("\"第一行\\n第二行\"", RpyExporter.quote("第一行\n第二行"))
        val sample = "你好 [name] {b}粗{/b} [[转义]] 100% \"引号\""
        assertEquals(sample, RpyImporter.unquote(RpyExporter.quote(sample)))
    }

    @Test
    fun validatorRejectsBadLabelAndDanglingEdge() {
        val bad = VisualProject(
            graphs = listOf(
                VisualGraph(
                    "g", "1bad label",
                    nodes = listOf(VisualNode("a", VisualNodeType.START)),
                    edges = listOf(VisualEdge("e", "a", "missing")),
                ),
            ),
        )
        val errors = VisualValidator.validate(bad).filter { it.severity == "error" }
        assertTrue(errors.size >= 2)
        try {
            RpyExporter.export(bad)
            fail("校验失败应抛异常")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message!!.contains("校验失败"))
        }
    }

    @Test
    fun projectIndexScansSymbolsAndAssets() {
        val root = Files.createTempDirectory("rpy-visual-index").toFile()
        val game = File(root, "game").apply { mkdirs() }
        File(game, "script.rpy").writeText(
            "define e = Character(\"艾琳\")\nlabel start:\n    e \"hi\"\nlabel ending:\n    return\n",
        )
        File(game, "images").mkdirs()
        File(game, "images/bg.png").writeBytes(byteArrayOf(1, 2, 3))
        File(game, "audio").mkdirs()
        File(game, "audio/bgm.ogg").writeBytes(byteArrayOf(1, 2, 3))
        val index = ProjectIndex.build(root)
        assertTrue(index.hasLabel("start"))
        assertTrue(index.hasLabel("ending"))
        assertTrue(index.characters.any { it.name == "e" })
        assertEquals(listOf("images/bg.png"), index.imageAssets)
        assertEquals(listOf("audio/bgm.ogg"), index.audioAssets)
    }
}
