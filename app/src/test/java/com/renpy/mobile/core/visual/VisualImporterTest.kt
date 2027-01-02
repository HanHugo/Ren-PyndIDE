package com.renpy.mobile.core.visual

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VisualImporterTest {

    private fun sampleProject(): VisualProject {
        val nodes = listOf(
            VisualNode("n1", VisualNodeType.START),
            VisualNode("n2", VisualNodeType.SCENE, imageName = "bg room", transition = "dissolve"),
            VisualNode("n4", VisualNodeType.DIALOGUE, characterId = "c1", text = "你好，\"世界\"！[name] {b}100%"),
            VisualNode(
                "n6", VisualNodeType.MENU, menuPrompt = "去哪？",
                menuChoices = listOf(
                    VisualMenuChoice("去公园"),
                    VisualMenuChoice("回家", condition = "affection > 0"),
                ),
            ),
            VisualNode("n7", VisualNodeType.ASSIGN, expression = "affection", valueExpression = "affection + 1"),
            VisualNode("n9", VisualNodeType.PAUSE, expression = "0.5"),
            VisualNode("n10", VisualNodeType.RETURN),
        )
        val edges = listOf(
            VisualEdge("e1", "n1", "n2"),
            VisualEdge("e2", "n2", "n4"),
            VisualEdge("e3", "n4", "n6"),
            VisualEdge("e4", "n6", "n7", VisualEdge.choicePort(0)),
            VisualEdge("e5", "n6", "n9", VisualEdge.choicePort(1)),
            VisualEdge("e6", "n7", "n10"),
            VisualEdge("e7", "n9", "n10"),
            VisualEdge("e8", "n6", "n10"),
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
    fun exportImportExportRoundTrip() {
        val files1 = RpyExporter.export(sampleProject())
        val imported = RpyImporter.importFiles(files1, "示例").project
        // @ve 注释恢复 graph/node id
        val graph = imported.graphs.single { it.label == "start" }
        assertEquals("g1", graph.id)
        assertTrue(graph.nodes.any { it.id == "n1" && it.type == VisualNodeType.START })
        assertTrue(graph.nodes.any { it.id == "n6" && it.type == VisualNodeType.MENU })
        // 转义还原
        val dialogue = graph.nodeById("n4")!!
        assertEquals("你好，\"世界\"！[name] {b}100%", dialogue.text)
        assertEquals("艾琳", imported.characters.single().name)
        assertEquals("#c8ffc8", imported.characters.single().color)
        assertEquals("bg room", imported.images.single().name)
        assertEquals("affection", imported.variables.single().name)
        // 再导出与第一次导出逐文件一致
        val files2 = RpyExporter.export(imported)
        assertEquals(files1.keys, files2.keys)
        for (k in files1.keys) assertEquals("文件 $k 往返不一致", files1[k], files2[k])
    }

    @Test
    fun importHandwrittenScript() {
        val script = """
            define e = Character("艾琳", color="#c8ffc8")
            define narrator_name = "旁白"
            default affection = 0
            image bg room = "images/bg_room.png"

            label start:
                scene bg room with dissolve
                show eileen happy at center
                e "你好。"
                "她笑了笑。"
                ${'$'} affection += 1
                if affection > 5:
                    e "好感很高"
                elif affection > 0:
                    e "还行"
                else:
                    e "冷淡"
                menu:
                    "去哪？"
                    "去公园":
                        jump park
                    "回家":
                        pause 0.5
                return

            label park:
                e "公园到了"
                call helper
                return

            label helper:
                hide eileen with fade
                return
        """.trimIndent()
        val result = RpyImporter.importScript(script)
        val project = result.project
        assertEquals(3, project.graphs.size)
        assertEquals("艾琳", project.characters.single().name)
        assertTrue(project.variables.any { it.name == "affection" && it.isDefault })
        assertTrue(project.variables.any { it.name == "narrator_name" && !it.isDefault })
        val start = project.graphs.single { it.label == "start" }
        assertTrue(start.nodes.any { it.type == VisualNodeType.SCENE && it.transition == "dissolve" })
        assertTrue(start.nodes.any { it.type == VisualNodeType.SHOW && it.atPosition == "center" })
        assertTrue(start.nodes.any {
            it.type == VisualNodeType.ASSIGN && it.expression == "affection" &&
                it.valueExpression == "affection + (1)"
        })
        // elif 嵌套 condition
        assertEquals(2, start.nodes.count { it.type == VisualNodeType.CONDITION })
        val menu = start.nodes.single { it.type == VisualNodeType.MENU }
        assertEquals("去哪？", menu.menuPrompt)
        assertEquals(2, menu.menuChoices.size)
        assertTrue(start.nodes.any { it.type == VisualNodeType.JUMP && it.targetLabel == "park" })
        val park = project.graphs.single { it.label == "park" }
        assertTrue(park.nodes.any { it.type == VisualNodeType.CALL && it.targetLabel == "helper" })
        // 导入后可再导出且校验无 error
        val errors = VisualValidator.validate(project).filter { it.severity == "error" }
        assertTrue("校验错误：$errors", errors.isEmpty())
        val exported = RpyExporter.export(project)
        val story = exported["ve_generated/10_ve_story_start.rpy"]!!
        assertTrue(story.contains("jump park"))
        assertTrue(story.contains("if affection > 5:"))
    }

    @Test
    fun unknownStatementsDegradeToPythonNodes() {
        val script = """
            label start:
                play music "audio/bgm.ogg" fadein 1.0
                window hide
                while True:
                    ${'$'} x = renpy.random.randint(1, 6)
                    if x == 6:
                        break
                e "掷出了六点"
                return
        """.trimIndent()
        val project = RpyImporter.importScript(script).project
        val graph = project.graphs.single()
        val python = graph.nodes.filter { it.type == VisualNodeType.PYTHON }
        assertTrue(python.any { it.text.contains("play music") })
        assertTrue(python.any { it.text.contains("window hide") })
        assertTrue(python.any { it.text.contains("while True:") && it.text.contains("break") })
        // 降级不丢内容：再导出仍含原文
        val story = RpyExporter.export(project)["ve_generated/10_ve_story_start.rpy"]!!
        assertTrue(story.contains("play music \"audio/bgm.ogg\" fadein 1.0"))
        assertTrue(story.contains("while True:"))
    }

    @Test
    fun commentsAndEscapesImport() {
        val script = """
            label start:
                # 这是注释
                # 第二行
                e "他说：\"走吧\"\n[[不是插值] 100%%"
                return
        """.trimIndent()
        val project = RpyImporter.importScript(script).project
        val graph = project.graphs.single()
        val comment = graph.nodes.single { it.type == VisualNodeType.COMMENT }
        assertEquals("这是注释\n第二行", comment.text)
        val dialogue = graph.nodes.single { it.type == VisualNodeType.DIALOGUE }
        assertEquals("他说：\"走吧\"\n[[不是插值] 100%%", dialogue.text)
        assertEquals("e", dialogue.speaker)
    }

    @Test
    fun topLevelBlocksPreservedAsRawDefinitions() {
        val script = """
            screen main_menu():
                tag menu
                text "标题"

            label start:
                return
        """.trimIndent()
        val result = RpyImporter.importScript(script)
        assertEquals(1, result.project.graphs.size)
        val raw = result.project.extra["rawDefinitions"] as List<*>
        assertTrue(raw.any { it.toString().contains("screen main_menu") })
        assertTrue(result.warnings.isNotEmpty())
    }
}
