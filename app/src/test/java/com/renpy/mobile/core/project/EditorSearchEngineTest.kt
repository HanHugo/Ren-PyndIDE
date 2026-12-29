package com.renpy.mobile.core.project

import org.junit.Assert.*
import org.junit.Test

class EditorSearchEngineTest {

    @Test
    fun findSupportsCaseAndWholeWordAndNonOverlap() {
        val text = "label start:\n    renpy.jump('start')\n    myrenpy = 1\n    RENPY = 2"
        val ci = EditorSearchEngine.findAll(text, "renpy")
        assertEquals(3, ci.size) // renpy, myrenpy 内的子串? 非全词时 myrenpy 也包含 renpy
        // 上面非全词下：renpy, myrenpy 中的 renpy, RENPY 共 3 处
        val whole = EditorSearchEngine.findAll(text, "renpy", caseSensitive = false, wholeWord = true)
        assertEquals("全词模式下 myrenpy 不算匹配", 2, whole.size)
        val cs = EditorSearchEngine.findAll(text, "renpy", caseSensitive = true, wholeWord = true)
        assertEquals(1, cs.size)
        // 非重叠替换 "aa" in "aaaa" 应为 2 次而非重叠 3 次
        assertEquals(2, EditorSearchEngine.findAll("aaaa", "aa").size)
        assertTrue(EditorSearchEngine.findAll(text, "").isEmpty())
    }

    @Test
    fun nextPrevWrapAndReplaceSemantics() {
        val text = "foo bar foo baz foo"
        val m = EditorSearchEngine.findAll(text, "foo")
        assertEquals(3, m.size)
        assertEquals(1, EditorSearchEngine.nextMatchIndex(m, m[0].end))
        assertEquals(0, "到末尾后回绕到第 0 个", EditorSearchEngine.nextMatchIndex(m, m[2].end))
        assertEquals(1, EditorSearchEngine.prevMatchIndex(m, m[2].start))
        assertEquals(2, "开头向前找上一个回绕到最后一个", EditorSearchEngine.prevMatchIndex(m, 0))

        // 连续替换：先选中第 0 个，replaceCurrentAndFindNext 应替换第 0 个并选中下一个 foo
        val r1 = EditorSearchEngine.replaceCurrentAndFindNext(text, m[0], "qux", "foo")
        assertEquals(1, r1.replacedCount)
        assertEquals("qux bar foo baz foo", r1.newText)
        assertEquals("qux bar ", r1.newText.substring(0, r1.nextStart))
        assertEquals("foo", r1.newText.substring(r1.nextStart, r1.nextEnd))

        // 字面量替换不解析 $ 和反斜杠
        val (replacedAll, count) = EditorSearchEngine.replaceAll("foo foo foo", "foo", "$1\\x")
        assertEquals(3, count)
        assertEquals("$1\\x $1\\x $1\\x", replacedAll)
    }

    @Test
    fun lineSelectionHandlesCrlfUnicodeAndClamping() {
        val text = "第一行🎮\r\nlabel s2:\r\n第三行"
        assertEquals(3, EditorSearchEngine.totalLineCount(text))
        val (s1, e1) = EditorSearchEngine.lineSelectionRange(text, 1)
        assertEquals("第一行🎮", text.substring(s1, e1))
        val (s2, e2) = EditorSearchEngine.lineSelectionRange(text, 2)
        assertEquals("label s2:", text.substring(s2, e2))
        val (sLast, eLast) = EditorSearchEngine.lineSelectionRange(text, 99)
        assertEquals("第三行", text.substring(sLast, eLast))
        val (sFirst, eFirst) = EditorSearchEngine.lineSelectionRange(text, -5)
        assertEquals("第一行🎮", text.substring(sFirst, eFirst))
    }
}
