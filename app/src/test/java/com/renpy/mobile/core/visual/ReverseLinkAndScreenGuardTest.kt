package com.renpy.mobile.core.visual

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReverseLinkAndScreenGuardTest {
    @Test
    fun reverseDragFromTopFindsSpecificBottomOutputPort() {
        val a = VisualNode("a", VisualNodeType.DIALOGUE, x = 0.0, y = 0.0)
        val m = VisualNode(
            "m", VisualNodeType.MENU, x = 500.0, y = 0.0,
            menuChoices = listOf(VisualMenuChoice("选项1"), VisualMenuChoice("选项2")),
        )
        val target = VisualNode("t", VisualNodeType.DIALOGUE, x = 600.0, y = 300.0)
        val start = VisualNode("st", VisualNodeType.START, x = 600.0, y = -200.0)
        val g = VisualGraph("g1", "ve_test", nodes = listOf(start, a, m, target))

        val hit = ConnectionSnap.sourcePortAt(g, "t", 120.0, 76.0)
        assertEquals(Pair("a", VisualEdge.PORT_NEXT), hit)

        val hitChoice = ConnectionSnap.sourcePortAt(g, "t", 620.0, 128.0)
        assertNotNull(hitChoice)
        assertEquals("m", hitChoice!!.first)
        assertTrue(hitChoice.second.startsWith("choice:"))

        assertNull(ConnectionSnap.sourcePortAt(g, "a", 120.0, 76.0)
            ?.takeIf { it.first == "a" })
        assertNull(ConnectionSnap.sourcePortAt(g, "t", 9999.0, 9999.0))
    }

    @Test
    fun callAndShowScreenGuardedByHasScreenAndKnownScreensWarning() {
        val start = VisualNode("s", VisualNodeType.START, x = 0.0, y = 0.0)
        val scr = VisualNode("sc", VisualNodeType.SCREEN, x = 0.0, y = 120.0, screenName = "my_screen", screenMode = "call")
        val g = VisualGraph("g1", "ve_test", nodes = listOf(start, scr), edges = listOf(VisualEdge("e1", "s", "sc")))
        val proj = VisualProject(name = "T", graphs = listOf(g), activeGraphId = "g1")
        val out = RpyExporter.export(proj).values.joinToString("\n")
        assertTrue(out.contains("if renpy.has_screen(\"my_screen\"):"))
        assertTrue(out.contains("call screen my_screen"))

        val issues = VisualValidator.validate(proj, knownScreens = setOf("main_menu"))
        assertTrue(issues.any { it.severity == "warning" && it.message.contains("my_screen") })
        val okIssues = VisualValidator.validate(proj, knownScreens = setOf("my_screen"))
        assertTrue(okIssues.none { it.message.contains("my_screen") })
    }
}
