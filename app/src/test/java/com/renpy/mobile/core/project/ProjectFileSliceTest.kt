package com.renpy.mobile.core.project

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Test

class ProjectFileSliceTest {
    private fun tempRoot(): File = Files.createTempDirectory("rpy-slice-test").toFile()

    @Test
    fun mixedLineEndingsAndNoTrailingNewlineRoundTripExact() {
        val root = tempRoot()
        val f = File(root, "script.rpy")
        val original = "label start:\r\n    \"你好\"\n    return"
        f.writeBytes(original.toByteArray(Charsets.UTF_8))
        val store = ProjectFileStore(root)

        val s1 = store.readSlice(f, 1, 1)
        val s2 = store.readSlice(f, 2, 2)
        assertEquals(3, s1.totalLines)
        assertEquals("label start:\r\n", s1.text)
        assertEquals("    \"你好\"\n    return", s2.text)
        // 分块 1 与分块 2 直接相加必须逐字等于原文件解码文本，绝无多余 '\n' 拼行
        assertEquals(original, s1.text + s2.text)
        assertEquals(s1.sourceHash, s2.sourceHash)
    }

    @Test
    fun gbkEncodedChineseFileDecodesAndSlicesProperly() {
        val root = tempRoot()
        val f = File(root, "cn.rpy")
        val original = "label start:\n    \"测试中文台词\"\n"
        f.writeBytes(original.toByteArray(charset("GBK")))
        val store = ProjectFileStore(root)
        val s = store.readSlice(f, 2, 1)
        assertEquals("    \"测试中文台词\"\n", s.text)
        assertEquals(2, s.totalLines)
        assertEquals("gb18030", s.sourceEncoding)
    }

    @Test
    fun trailingNewlineDoesNotInventPhantomExtraLine() {
        val s = ProjectFileStore.sliceLines("a\nb\n", 1, 100)
        assertEquals(2, s.totalLines)
        assertEquals("b\n", ProjectFileStore.sliceLines("a\nb\n", 2, 10).text)
    }
}
