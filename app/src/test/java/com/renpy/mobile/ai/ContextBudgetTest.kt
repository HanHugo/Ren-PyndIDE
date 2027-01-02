package com.renpy.mobile.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextBudgetTest {

    @Test
    fun contextWindowInferenceUsesExplicitThenTagThenFamily() {
        assertEquals(40_960, ContextBudget.inferContextWindow("deepseek-chat", 40_960))
        assertEquals(8_192, ContextBudget.inferContextWindow("moonshot-v1-8k"))
        assertEquals(128 * 1024, ContextBudget.inferContextWindow("foo-128k-bar"))
        assertEquals(200_000, ContextBudget.inferContextWindow("claude-sonnet-4-5"))
        assertEquals(1_000_000, ContextBudget.inferContextWindow("gemini-2.5-pro"))
        assertEquals(65_536, ContextBudget.inferContextWindow("deepseek-chat"))
        assertEquals(65_536, ContextBudget.inferContextWindow("totally-unknown-model"))
    }

    @Test
    fun budgetThresholdAndRetainRespectPressureScale() {
        val b = ContextBudget.resolveBudget(65_536, 8192)
        assertTrue(b.thresholdTokens < b.contextWindowTokens)
        assertTrue(b.retainTokens < b.thresholdTokens)
        assertTrue(b.thresholdTokens <= (65_536 * 0.8).toInt())
        val tighter = ContextBudget.resolveBudget(65_536, 8192, pressureScale = 0.5, retainScale = 0.5)
        assertTrue(tighter.thresholdTokens < b.thresholdTokens)
        assertTrue(tighter.retainTokens < b.retainTokens)
    }

    @Test
    fun pruneTextNeverSplitsSurrogatePairsAndKeepsHeadTail() {
        val emoji = "😀" // UTF-16 代理对，length=2
        val sb = StringBuilder()
        repeat(4_000) { sb.append(emoji) }
        val raw = sb.toString()
        // 故意挑选容易切在高低代理之间的阈值
        val pruned = ContextBudget.pruneText(raw, thresholdChars = 1000, headChars = 333, tailChars = 777)
        assertTrue(pruned.length < raw.length)
        assertTrue(pruned.contains("[omitted"))
        var i = 0
        while (i < pruned.length) {
            val c = pruned[i]
            if (Character.isHighSurrogate(c)) {
                assertTrue("孤立高代理", i + 1 < pruned.length && Character.isLowSurrogate(pruned[i + 1]))
                i += 2
            } else {
                assertFalse("孤立低代理", Character.isLowSurrogate(c))
                i++
            }
        }
        val short = "短文本不需要剪枝"
        assertEquals(short, ContextBudget.pruneText(short, 1000, 300, 100))
    }

    @Test
    fun selectCutKeepsToolCallsBalancedAndPreservesCheckpoint() {
        val metas = mutableListOf<ContextBudget.Meta>()
        metas += ContextBudget.Meta("user", 300, 0, isCheckpoint = true)
        repeat(10) {
            metas += ContextBudget.Meta("user", 400)
            metas += ContextBudget.Meta("assistant", 100, toolCallDelta = 2)
            metas += ContextBudget.Meta("tool", 600, toolCallDelta = -1)
            metas += ContextBudget.Meta("tool", 600, toolCallDelta = -1)
            metas += ContextBudget.Meta("assistant", 200, toolCallDelta = 0)
        }
        val cut = ContextBudget.selectCut(metas, retainTokens = 4_000, minKeep = 2)
        assertNotNull(cut)
        cut!!
        assertTrue("切点不能落在工具调用与结果之间", cut.compressCount >= 1)
        val planIdx = cut.keepFrom
        val cuts = ContextBudget.balancedCuts(metas)!!
        assertTrue(cuts[planIdx])

        // 孤立 tool 结果导致整段历史不配平时，安全返回 null
        val broken = listOf(
            ContextBudget.Meta("user", 100),
            ContextBudget.Meta("tool", 100, -1),
            ContextBudget.Meta("user", 100),
            ContextBudget.Meta("user", 100),
            ContextBudget.Meta("user", 100),
        )
        assertNull(ContextBudget.selectCut(broken, retainTokens = 100, minKeep = 2))
    }

    @Test
    fun fallbackSummaryMergesPreviousAndKeepsErrorsAndFiles() {
        val summary = ContextBudget.buildFallbackSummary(
            turns = listOf(
                ContextBudget.TurnDigest(
                    goal = "给游戏加设置界面",
                    conclusion = "写了 game/screens.rpy",
                    changedFiles = listOf("game/screens.rpy"),
                    errors = listOf("Screen 'prefs' not found"),
                )
            ),
            previousSummary = "<compacted-summary>\n用户喜欢简洁亮色 UI\n</compacted-summary>",
        )
        assertTrue(summary.contains("用户喜欢简洁亮色 UI"))
        assertTrue(summary.contains("game/screens.rpy"))
        assertTrue(summary.contains("Screen 'prefs' not found"))
    }
}
