package com.renpy.mobile.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolRowModelTest {

    @Test
    fun allNativeBridgeAndVirtualToolsHaveChineseTitles() {
        val names = AiNativeTools.ALL.toList() + listOf(
            "ask_user", "todo_write", "subagent", "list_tool_groups", "load_tool_group",
            "get_project_overview", "read_label", "add_say", "update_menu_choice", "find_missing_assets",
            "apply_unified_diff", "exec_python_in_init", "unknown_bridge_weird_thing",
        )
        for (n in names) {
            val title = ToolRowModel.chineseTitle(n)
            assertTrue("标题不能为空: $n", title.isNotBlank())
            assertFalse("标题不能含英文代号: $n -> $title", Regex("[a-zA-Z_]").containsMatchIn(title))
        }
    }

    @Test
    fun bridgeDescribeNeverFallsBackToRawSnakeCase() {
        val info = ToolRowModel.describe("add_label", """{"label":"chapter2"}""")
        assertEquals("新建剧情标签", info.verb)
        assertEquals("chapter2", info.target)
        assertFalse(info.verb.contains("_"))
        val sub = ToolRowModel.describe("subagent", """{"task":"检查人物设定一致性"}""")
        assertEquals("子任务", sub.verb)
        assertEquals("检查人物设定一致性", sub.target)
    }

    @Test
    fun leadInAvoidsRepeatingPreviousSentence() {
        val a = ToolRowModel.leadInText(listOf("ide_read_file"), avoid = null)
        val b = ToolRowModel.leadInText(listOf("ide_read_file"), avoid = a)
        assertTrue(a.endsWith("。"))
        assertNotEquals(a, b)
        assertFalse(ToolRowModel.leadInText(listOf("ide_compile")).contains("_"))
    }
}
