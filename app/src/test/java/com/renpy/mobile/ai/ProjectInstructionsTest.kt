package com.renpy.mobile.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ProjectInstructionsTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun readsAgentsMdAndCapsUtf8WithoutCorruption() {
        val root = temp.root
        assertEquals("", ProjectInstructions.load(root))
        val content = "项目统一用亮色主题，禁止紫色网格。\n".repeat(200)
        File(root, "AGENTS.md").writeText(content, Charsets.UTF_8)
        val suffix = ProjectInstructions.systemSuffix(root)
        assertTrue(suffix.contains("AGENTS.md"))
        assertTrue(suffix.contains("项目统一用亮色主题"))

        val small = ProjectInstructions.load(root, maxBytes = 130)
        assertFalse("UTF-8 截断不能产生替换乱码符", small.contains('\uFFFD'))
        assertTrue(small.length >= 10)
    }

    @Test
    fun prefersAgentsMdOverClaudeMd() {
        val root = temp.root
        File(root, "CLAUDE.md").writeText("claude rule")
        File(root, "AGENTS.md").writeText("agents rule")
        val loaded = ProjectInstructions.load(root)
        assertEquals("agents rule", loaded)
    }
}
