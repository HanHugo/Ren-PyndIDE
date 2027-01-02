package com.renpy.mobile.core.diagnostic

import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CompileErrorFilterTest {
    private val sample = listOf(
        "stage init",
        "Full traceback:",
        "  File \"renpy/common/00mixers.rpy\", line 53, in script",
        "    renpy.music",
        "AttributeError: module 'renpy' has no attribute 'music'",
        "While running game code:",
        "AttributeError: module 'renpy' has no attribute 'music'",
        "Full traceback:",
        "  File \"renpy/common/00library.rpy\", line 438, in script",
        "AttributeError: module 'renpy' has no attribute 'load_module'",
        "While running game code:",
        "AttributeError: module 'renpy' has no attribute 'load_module'",
        "compile finished",
    )

    @Test
    fun singleRuleDropsWholeTraceBlockWithoutTouchingNeighborBlock() {
        val r = CompileErrorFilter.filter(sample, listOf("has no attribute 'music'"))
        // 第 1 段 6 行（traceback..music 摘要）被整块删除，第 2 段保留
        assertFalse(r.lines.any { it.contains("'music'") })
        assertTrue(r.lines.any { it.contains("'load_module'") })
        assertEquals("stage init", r.lines.first())
        assertEquals("compile finished", r.lines.last())
    }

    @Test
    fun renpyCommonPresetFiltersAllThreeNoiseBlocks() {
        val allNoise = sample + listOf(
            "Full traceback:",
            "AttributeError: module 'renpy' has no attribute 'list_files'",
        )
        val r = CompileErrorFilter.filter(allNoise, CompileErrorIgnoreStore.PRESET_RENPY_COMMON)
        assertEquals(listOf("stage init", "compile finished"), r.lines)
        assertTrue(r.removedCount == allNoise.size - 2)
    }

    @Test
    fun storeAddListRemoveClearRoundTrip() {
        val dir = Files.createTempDirectory("ign-test").toFile()
        try {
            val (okAdd, _) = CompileErrorIgnoreStore.applyAction(dir, "add", "module 'renpy' has no attribute 'music'", "renpy_common")
            assertTrue(okAdd)
            val loaded = CompileErrorIgnoreStore.load(dir)
            assertTrue(loaded.contains("module 'renpy' has no attribute 'music'"))
            // music 重复添加不应重复入库
            CompileErrorIgnoreStore.applyAction(dir, "add", "module 'renpy' has no attribute 'music'", "")
            assertEquals(loaded.size, CompileErrorIgnoreStore.load(dir).size)

            val (okRem, _) = CompileErrorIgnoreStore.applyAction(dir, "remove", "load_module", "")
            assertTrue(okRem)
            assertFalse(CompileErrorIgnoreStore.load(dir).any { it.contains("load_module") })

            val (okClear, _) = CompileErrorIgnoreStore.applyAction(dir, "clear", "", "")
            assertTrue(okClear)
            assertTrue(CompileErrorIgnoreStore.load(dir).isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }
}
