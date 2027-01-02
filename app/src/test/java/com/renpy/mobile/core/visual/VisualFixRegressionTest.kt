package com.renpy.mobile.core.visual

import com.renpy.mobile.ui.visual.VisualEditorState
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 可视化修复回归测试（覆盖代码审查发现的 P0/P1 问题）。
 * 导出的样例同步写入 [FIXTURE_OUT]，供测试外用真实 Ren'Py lexer/parser 再校验一遍。
 */
class VisualFixRegressionTest {

    companion object {
        val FIXTURE_OUT: File = File("/tmp/ve-fixed-rpy").apply { mkdirs() }
    }

    private fun saveFixture(name: String, project: VisualProject) {
        val dir = File(FIXTURE_OUT, name).apply { deleteRecursively(); mkdirs() }
        val files = RpyExporter.export(project)
        for ((rel, text) in files) {
            val f = File(dir, "game/$rel")
            f.parentFile?.mkdirs()
            f.writeText(text)
        }
    }

    private fun storyText(files: Map<String, String>): String =
        files.entries.filter { it.key.contains("10_ve_story_") }.joinToString("\n") { it.value }

    @Test
    fun multilinePythonKeepsRelativeIndent() {
        val src = """
label start:
    python:
        x = 1
        if x:
            y = 2
    while True:
        ${'$'} x += 1
        if x > 3:
            ${'$'} break
    "done"
    return
""".trimIndent()
        val project = RpyImporter.importScript(src).project
        val story = storyText(RpyExporter.export(project))
        assertTrue("python 块内缩进应保留", story.contains("python:\n        x = 1\n        if x:\n            y = 2"))
        assertTrue("while 块内缩进应保留", story.contains("while True:\n        ${'$'} x += 1\n        if x > 3:\n            ${'$'} break"))
        saveFixture("python_multiline", project)
    }

    @Test
    fun takeoverKeepsOriginalScriptsInGameAndWritesBackInPlace() {
        val root = Files.createTempDirectory("ve-takeover").toFile()
        val game = File(root, "game").apply { mkdirs() }
        val origScript = "label start:\n    \"Hello\"\n    return\n"
        val origChars = "define e = Character(\"Eileen\", color=\"#c8ffc8\")\n"
        val origUi = "screen my_screen():\n    text \"hi\"\n"
        File(game, "script.rpy").writeText(origScript)
        File(game, "chars.rpy").writeText(origChars)
        File(game, "ui.rpy").writeText(origUi)

        val (p, _) = VisualEditorState.openProject(root, "demo")
        val state = VisualEditorState(p).apply { load(p) }
        // 无 label 的 options/chars/ui 完全不导入接管
        assertTrue(p.graphs.all { g -> g.extra["sourceFile"] == "script.rpy" })
        val res = state.saveAndExport(root)
        assertTrue("保存失败: ${res.errors}", res.success)
        assertEquals(1, res.backedUpCount)

        // 原脚本永远留在 game/ 原位，绝不挪进 visual_editor 或隐藏备份后消失
        assertTrue(File(game, "script.rpy").isFile)
        assertEquals(origChars, File(game, "chars.rpy").readText())
        assertEquals(origUi, File(game, "ui.rpy").readText())
        assertFalse(File(root, "visual_editor").exists())
        assertFalse(File(root, ".renpyndide/visual-editor/imported_backup").exists())
        // 纯净原稿在隐藏目录留了一份备份，写回后的 script.rpy 带生成器标记
        assertEquals(origScript, File(root, ".renpyndide/visual-editor/original_backup/script.rpy").readText())
        assertTrue(File(game, "script.rpy").readText().contains(RpyExporter.GENERATOR_MARK))

        // 全工程只剩一处 label start，且不产生重复的 10_ve_story 文件
        val labelCount = game.walkTopDown().filter { it.isFile && it.extension == "rpy" }
            .count { it.readText().contains("label start:") }
        assertEquals(1, labelCount)
        assertFalse(File(game, "ve_generated/10_ve_story_start.rpy").exists())
        assertFalse(File(game, "ve_generated/05_ve_raw_top_level.rpy").let { it.isFile && it.readText().contains("screen my_screen():") })

        // 二次打开/保存幂等成功且不重复 label
        val (p2, _) = VisualEditorState.openProject(root, "demo")
        val st2 = VisualEditorState(p2).apply { load(p2) }
        assertTrue(st2.saveAndExport(root).success)
        val labelCount2 = game.walkTopDown().filter { it.isFile && it.extension == "rpy" }
            .count { it.readText().contains("label start:") }
        assertEquals(1, labelCount2)

        // 还原备份：恢复最初纯净原稿，ve_generated 和 project.json 移出 game 编译路径
        val (ok, msg) = VisualEditorState.restoreImportedBackup(root)
        assertTrue("$msg", ok)
        assertEquals(origScript, File(game, "script.rpy").readText())
        assertEquals(origUi, File(game, "ui.rpy").readText())
        assertFalse(File(game, "ve_generated").exists())
        assertFalse(File(root, ".renpyndide/visual-editor/project.json").exists())
        val restoredStash = File(root, ".renpyndide/visual-editor")
            .listFiles { d -> d.isDirectory && d.name.startsWith("restore_backup_") }
            ?.flatMap { it.listFiles()?.toList().orEmpty() } ?: emptyList()
        assertTrue(restoredStash.any { it.name == "project.json" })
    }

    @Test
    fun multiLabelSameFileMergedAndUnlabeledOptionsUntouched() {
        val root = Files.createTempDirectory("ve-multi").toFile()
        val game = File(root, "game").apply { mkdirs() }
        File(game, "options.rpy").writeText("define config.name = \"测试\"\n")
        File(game, "script.rpy").writeText("label start:\n    jump chapter2\n\nlabel chapter2:\n    \"第二章\"\n    return\n")

        val (p, _) = VisualEditorState.openProject(root, "demo")
        assertEquals(2, p.graphs.size)
        val st = VisualEditorState(p).apply { load(p) }
        assertTrue(st.saveAndExport(root).success)
        val scriptText = File(game, "script.rpy").readText()
        assertEquals(1, Regex("(?m)^label start:").findAll(scriptText).count())
        assertEquals(1, Regex("(?m)^label chapter2:").findAll(scriptText).count())
        assertEquals("define config.name = \"测试\"\n", File(game, "options.rpy").readText())
        assertFalse(File(game, "ve_generated/10_ve_story_chapter2.rpy").exists())
    }

    @Test
    fun legacyImportedBackupScriptsAreRecoveredBackToGame() {
        val root = Files.createTempDirectory("ve-recover").toFile()
        val bakGame = File(root, "visual_editor/imported_backup/game").apply { mkdirs() }
        File(bakGame, "script.rpy").writeText("label start:\n    \"旧版被搬走的脚本\"\n    return\n")
        File(bakGame, "options.rpy").writeText("define config.name = \"旧工程\"\n")
        val pjDir = File(root, ".renpyndide/visual-editor").apply { mkdirs() }
        // 模拟旧存档里带 importedSources 的 project.json（先放一个不含 importedSources 再手动加键）
        val proj = VisualProject(graphs = listOf(VisualGraph("g1", "start", listOf(VisualNode("s", VisualNodeType.START)))))
        val dirtyJson = VisualCodec.encode(proj).replace("\"extra\":{", "\"extra\":{\"importedSources\":[\"script.rpy\",\"options.rpy\"],")
        File(pjDir, "project.json").writeText(dirtyJson)

        val (p, _) = VisualEditorState.openProject(root, "demo")
        assertEquals("旧版被搬走的脚本", File(root, "game/script.rpy").let { f ->
            val t = f.readText()
            if (t.contains("旧版被搬走的脚本")) "旧版被搬走的脚本" else "missing"
        })
        assertTrue(File(root, "game/options.rpy").isFile)
        assertFalse(File(root, "visual_editor").exists())
        assertFalse(p.extra.containsKey("importedSources"))
        val savedJson = File(pjDir, "project.json").readText()
        assertFalse("保存的 project.json 不应再含 importedSources", VisualCodec.decode(savedJson).extra.containsKey("importedSources"))
    }

    @Test
    fun legacyProjectJsonWithoutSourceFileBackfillsInPlaceTarget() {
        val root = Files.createTempDirectory("ve-backfill").toFile()
        File(root, "game").mkdirs()
        File(root, "game/script.rpy").writeText("label start:\n    \"hello\"\n    return\n")
        val legacyGraph = VisualGraph("g_old", "start", listOf(VisualNode("s", VisualNodeType.START)))
        val legacyProj = VisualProject(graphs = listOf(legacyGraph))
        val pjDir = File(root, ".renpyndide/visual-editor").apply { mkdirs() }
        File(pjDir, "project.json").writeText(VisualCodec.encode(legacyProj))

        val (p, _) = VisualEditorState.openProject(root, "demo")
        assertEquals("script.rpy", p.graphs.first().extra["sourceFile"])
        val st = VisualEditorState(p).apply { load(p) }
        assertTrue(st.saveAndExport(root).success)
        val allCount = File(root, "game").walkTopDown().filter { it.isFile && it.extension == "rpy" }
            .sumOf { f -> Regex("(?m)^label start:").findAll(f.readText()).count() }
        assertEquals(1, allCount)
    }

    @Test
    fun deleteGraphRemovesChapterAndUndoRestores() {
        val g1 = VisualGraph("g1", "ch1", listOf(VisualNode("s1", VisualNodeType.START)))
        val g2 = VisualGraph("g2", "ch2", listOf(VisualNode("s2", VisualNodeType.START)))
        val proj = VisualProject(graphs = listOf(g1, g2), activeGraphId = "g2")
        val st = VisualEditorState(proj).apply { load(proj) }
        st.deleteGraph("g2")
        assertEquals(1, st.state.value.project.graphs.size)
        assertEquals("g1", st.state.value.activeGraphId)
        st.deleteGraph("g1")
        assertEquals("最后一段不可删除", 1, st.state.value.project.graphs.size)
        st.undo()
        assertEquals(2, st.state.value.project.graphs.size)
    }

    @Test
    fun gb18030ScriptDecodedCorrectly() {
        val root = Files.createTempDirectory("ve-gbk").toFile()
        File(root, "game").mkdirs()
        File(root, "game/script.rpy").writeBytes(
            "label start:\n    \"你好世界\"\n    return\n".toByteArray(charset("GB18030")),
        )
        val (p, _) = VisualEditorState.openProject(root, "demo")
        assertTrue(p.graphs.flatMap { it.nodes }.any { it.text.contains("你好世界") })
        val st = VisualEditorState(p).apply { load(p) }
        assertTrue(st.saveAndExport(root).success)
        val written = File(root, "game/script.rpy").readText(Charsets.UTF_8)
        assertTrue(written.contains("你好世界") && !written.contains('\uFFFD'))
    }

    @Test
    fun staleGeneratedFilesRemovedButForeignFilesKept() {
        val root = Files.createTempDirectory("ve-stale").toFile()
        File(root, "game/ve_generated").mkdirs()
        File(root, "game/ve_generated/manual_note.rpy").writeText("# 用户手写文件\nlabel user_manual:\n    return\n")
        val start = VisualNode("s", VisualNodeType.START)
        val st = VisualEditorState(
            VisualProject(graphs = listOf(VisualGraph("g1", "first_chapter", listOf(start)))),
        )
        assertTrue(st.saveAndExport(root).success)
        assertTrue(File(root, "game/ve_generated/10_ve_story_first_chapter.rpy").isFile)
        st.renameGraphLabel("g1", "second_chapter")
        assertTrue(st.saveAndExport(root).success)
        assertFalse(File(root, "game/ve_generated/10_ve_story_first_chapter.rpy").exists())
        assertTrue(File(root, "game/ve_generated/10_ve_story_second_chapter.rpy").isFile)
        assertTrue("用户自建文件不能删", File(root, "game/ve_generated/manual_note.rpy").isFile)
    }

    @Test
    fun removeMenuChoiceReindexesEdgesAndUndoWorks() {
        val start = VisualNode("s", VisualNodeType.START)
        val menu = VisualNode(
            "m", VisualNodeType.MENU, menuPrompt = "选",
            menuChoices = listOf(VisualMenuChoice("A"), VisualMenuChoice("B"), VisualMenuChoice("C")),
        )
        val a = VisualNode("na", VisualNodeType.NARRATION, text = "选了A")
        val b = VisualNode("nb", VisualNodeType.NARRATION, text = "选了B")
        val c = VisualNode("nc", VisualNodeType.NARRATION, text = "选了C")
        val g = VisualGraph(
            "g", "start", listOf(start, menu, a, b, c),
            listOf(
                VisualEdge("e0", "s", "m"),
                VisualEdge("e1", "m", "na", "choice:0"),
                VisualEdge("e2", "m", "nb", "choice:1"),
                VisualEdge("e3", "m", "nc", "choice:2"),
            ),
        )
        val state = VisualEditorState(VisualProject(graphs = listOf(g)))
        state.removeMenuChoice("m", 0)
        val mAfter = state.state.value.project.graphs[0].nodeById("m")!!
        assertEquals(listOf("B", "C"), mAfter.menuChoices.map { it.text })
        val ports = state.state.value.project.graphs[0].edges.filter { it.fromNodeId == "m" }
            .associate { it.port to it.toNodeId }
        assertEquals(mapOf("choice:0" to "nb", "choice:1" to "nc"), ports)

        val story = storyText(RpyExporter.export(state.state.value.project))
        val idxB = story.indexOf("\"B\":")
        val idxC = story.indexOf("\"C\":")
        assertTrue(idxB >= 0 && idxC > idxB)
        assertTrue(story.substring(idxB, idxC).contains("选了B") && !story.substring(idxB, idxC).contains("选了C"))
        assertTrue("被断开的 A 分支节点文本仍保留在导出文件里（兜底）", story.contains("选了A"))
        assertTrue(VisualValidator.validate(state.state.value.project).none { it.severity == "error" })
    }

    @Test
    fun emptyMenuBlockedAsError() {
        val start = VisualNode("s", VisualNodeType.START)
        val menu = VisualNode("m", VisualNodeType.MENU, menuPrompt = "空", menuChoices = emptyList())
        val p = VisualProject(graphs = listOf(VisualGraph("g", "start", listOf(start, menu))))
        assertTrue(VisualValidator.validate(p).any { it.severity == "error" && it.nodeId == "m" })
        val root = Files.createTempDirectory("ve-emptymenu").toFile()
        val st = VisualEditorState(p)
        st.updateNode("m") { it.copy(menuPrompt = "空") } // 标记 dirty
        val r = st.saveAndExport(root)
        assertFalse(r.success)
        assertTrue(st.state.value.dirty)
    }

    @Test
    fun jumpLocalRoundTripKeepsAllTextAndSingleStart() {
        val src = "label start:\n    \"第一句\"\n    jump .skip_me\n    \"跳过的台词\"\n    label .skip_me:\n        \"落点台词\"\n        return\n"
        val project = RpyImporter.importScript(src).project
        val story = storyText(RpyExporter.export(project))
        assertTrue(story.contains("\"第一句\""))
        assertTrue(story.contains("\"跳过的台词\""))
        assertTrue(story.contains("\"落点台词\""))
        assertEquals(1, Regex("""(?m)^label [^.\s][^\s]*\s*:""").findAll(story).count())
        saveFixture("jump_local", project)
    }

    @Test
    fun externalLabelConflictBlocksExportAndKeepsDirtyAndOriginal() {
        val root = Files.createTempDirectory("ve-conflict").toFile()
        File(root, "game").mkdirs()
        File(root, "game/script.rpy").writeText("label start:\n    return\n")
        val (p, _) = VisualEditorState.openProject(root, "demo")
        val st = VisualEditorState(p).apply { load(p) }
        // 打开编辑器之后外部又新增了一个脚本定义了 extra_end
        File(root, "game/extra.rpy").writeText("label extra_end:\n    return\n")
        val gId = st.state.value.project.graphs.first().id
        st.renameGraphLabel(gId, "extra_end")
        val res = st.saveAndExport(root)
        assertFalse(res.success)
        assertTrue(res.errors.any { it.contains("extra_end") })
        assertTrue(st.state.value.dirty)
        assertTrue("冲突的外部脚本不能被搬走", File(root, "game/extra.rpy").isFile)
        assertTrue("原 script.rpy 也不应在失败时被搬走", File(root, "game/script.rpy").isFile)
    }

    @Test
    fun interpolationAndExtrasSurviveRoundTrip() {
        val src = """
define e = Character("E", color="#ff0000", voice_tag="e")
label start(p):
    e happy "你获得了 [gold] 金币 {b}加粗{/b} [[字面量]"
    call sub(1, flag=True)
    return gold
label sub(a, flag=False):
    return a
""".trimIndent()
        val p1 = RpyImporter.importScript(src).project
        val files1 = RpyExporter.export(p1)
        val story1 = storyText(files1)
        assertTrue(story1.contains("label start(p):"))
        assertTrue(story1.contains("e happy \"你获得了 [gold] 金币 {b}加粗{/b} [[字面量]\""))
        assertTrue(story1.contains("call sub(1, flag=True)"))
        assertTrue(story1.contains("return gold"))
        val defs1 = files1["ve_generated/01_ve_definitions.rpy"]!!
        assertTrue(defs1.contains("voice_tag=\"e\""))

        val p2 = RpyImporter.importFiles(files1).project
        val files2 = RpyExporter.export(p2)
        assertEquals(files1.keys, files2.keys)
        for (k in files1.keys) assertEquals("往返不一致 $k", files1[k], files2[k])
        saveFixture("interpolation_extras", p1)
    }

    @Test
    fun mixedInitPythonBlockPreservedWithHeader() {
        val src = """
init python:
    import math
    def helper(x):
        return math.sqrt(x)
    INSIDE_VAR = 1

label start:
    "hi"
    return
""".trimIndent()
        val p = RpyImporter.importScript(src).project
        val files = RpyExporter.export(p)
        val rawFile = files["ve_generated/05_ve_raw_top_level.rpy"]
        assertNotNull(rawFile)
        assertTrue(rawFile!!.contains("init python:\n    import math\n    def helper(x):\n        return math.sqrt(x)\n    INSIDE_VAR = 1"))
        saveFixture("mixed_init_python", p)
    }

    @Test
    fun stageImageNameUsesSubdirectories() {
        assertEquals("eileen happy", StageImageResolver.imageNameOf("images/eileen/happy.png"))
        assertEquals("bg room", StageImageResolver.imageNameOf("images/bg_room.png"))
        assertEquals("images/eileen/happy.png", StageImageResolver.resolve("eileen happy", listOf("images/eileen/happy.png")))
    }

    @Test
    fun largeScreenImportProducesFewSummaryWarningsAndNoOverlapLayout() {
        val screenLines = (1..180).joinToString("\n") { index -> "    text \"line" + index + "\"" }
        val src = """
screen big_screen():
    tag menu
$screenLines

label start:
    call screen md3_main(menu="home")
    menu:
        "第一个":
            "选了第一个"
        "第二个":
            "选了第二个"
        "第三个":
            "选了第三个"
        "第四个":
            "选了第四个"
    return
""".trimIndent()
        val result = RpyImporter.importScript(src)
        // 574 条逐行提示应压缩为少量汇总说明，同时原文一个不少地保留
        assertTrue("警告过多: ${result.warnings.size}", result.warnings.size <= 3)
        val raw = (result.project.extra["rawDefinitions"] as List<*>).map { it.toString() }
        assertEquals(182, raw.size)
        // call screen 保留完整原文（不被当成 label "screen" 的 CALL）
        val pyNodes = result.project.graphs.first().nodes.filter { it.type == VisualNodeType.PYTHON }
        assertTrue(pyNodes.any { it.text == "call screen md3_main(menu=\"home\")" })
        val files = RpyExporter.export(result.project)
        assertTrue(files["ve_generated/05_ve_raw_top_level.rpy"]!!.contains("text \"line180\""))
        val story = storyText(files)
        assertTrue(story.contains("call screen md3_main(menu=\"home\")"))

        // 所有节点包围盒互不重叠（卡片宽 240dp，高 88 或 88+26*n dp）
        val nodes = result.project.graphs.first().nodes
        for (i in nodes.indices) {
            for (j in i + 1 until nodes.size) {
                val a = nodes[i]; val b = nodes[j]
                val ah = if (a.type == VisualNodeType.MENU) 88 + a.menuChoices.size.coerceAtMost(6) * 26 else 88
                val bh = if (b.type == VisualNodeType.MENU) 88 + b.menuChoices.size.coerceAtMost(6) * 26 else 88
                val overlap = a.x < b.x + 240 && b.x < a.x + 240 && a.y < b.y + bh && b.y < a.y + ah
                assertFalse("节点重叠: $i (${a.x},${a.y}) 与 $j (${b.x},${b.y})", overlap)
            }
        }
        assertEquals(VisualNodeType.START, nodes.first().type)
        assertTrue(nodes.first().y <= nodes.minOf { it.y })
        saveFixture("md3_like_import", result.project)
    }
}
