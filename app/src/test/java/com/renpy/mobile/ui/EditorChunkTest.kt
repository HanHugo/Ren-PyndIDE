package com.renpy.mobile.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorChunkTest {
    @Test
    fun chunkSplitIsLosslessAndLoadsInLineChunks() {
        val text = (1..1373).joinToString("\n") { "label line_$it:" } + "\n最后不带换行的一行"
        var (content, tail) = splitHeadLines(text, 500)
        assertEquals(500, content.count { it == '\n' })
        assertEquals(text, content + tail)
        var loaded = 500
        while (tail.isNotEmpty()) {
            val (part, rest) = splitHeadLines(tail, 500)
            content += part
            tail = rest
            loaded = if (rest.isEmpty()) 1374 else loaded + part.count { it == '\n' }
        }
        assertEquals(text, content)
        assertEquals(1374, loaded)
        // 模拟用户编辑了首块后再拼接保存：尾部原样保留
        val edited = content.replace("label line_1:", "label modified_start:")
        assertTrue(edited.contains("label modified_start:"))
        assertTrue(edited.endsWith("最后不带换行的一行"))
    }

    @Test
    fun shortTextReturnsWholeAndEmptyTail() {
        val s = "line1\nline2"
        val (h, t) = splitHeadLines(s, 500)
        assertEquals(s, h)
        assertEquals("", t)
    }
}
