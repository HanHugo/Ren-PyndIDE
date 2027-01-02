package com.renpy.mobile.core.visual

import com.renpy.mobile.ui.visual.nodeHeight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NodeNoteTest {
    @Test
    fun notePersistsInCodecAndKeepsNodeHeight() {
        val base = VisualNode(id = "n1", type = VisualNodeType.DIALOGUE, text = "你好")
        val noted = base.copy(note = "这一幕放在第二章开头\n玩家需要先有钥匙")
        val proj = VisualProject(
            graphs = listOf(VisualGraph(id = "g1", label = "start", nodes = listOf(noted))),
        )
        val decoded = VisualCodec.decode(VisualCodec.encode(proj))
        val dn = decoded.graphs.first().nodes.first()
        assertEquals("这一幕放在第二章开头\n玩家需要先有钥匙", dn.note)
        assertTrue("note 不应重复进 extra", !dn.extra.containsKey("note"))
        assertEquals(nodeHeight(base) + 48f, nodeHeight(noted), 0.01f)
        assertEquals(0f, nodeHeight(base) - (76f), 0.01f)
    }
}
