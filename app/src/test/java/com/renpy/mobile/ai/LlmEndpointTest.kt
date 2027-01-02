package com.renpy.mobile.ai

import com.renpy.mobile.ai.AiConfig.ApiFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LlmEndpointTest {
    @Test
    fun openaiModelsSupportV1RootAndAnthropicSuffix() {
        val v1 = LlmClient.modelsCandidates("https://api.deepseek.com/v1", ApiFormat.OPENAI)
        assertEquals("https://api.deepseek.com/v1/models", v1.first())
        assertTrue("https://api.deepseek.com/models" in v1)

        val root = LlmClient.modelsCandidates("https://api.deepseek.com", ApiFormat.OPENAI)
        assertEquals("https://api.deepseek.com/models", root.first())
        assertTrue("https://api.deepseek.com/v1/models" in root)

        val anth = LlmClient.modelsCandidates("https://api.deepseek.com/anthropic", ApiFormat.ANTHROPIC)
        assertTrue("https://api.deepseek.com/v1/models" in anth)
        assertTrue("https://api.deepseek.com/models" in anth)

        val officialAnth = LlmClient.modelsCandidates("https://api.anthropic.com/v1", ApiFormat.ANTHROPIC)
        assertEquals("https://api.anthropic.com/v1/models", officialAnth.first())

        val gemini = LlmClient.modelsCandidates("https://generativelanguage.googleapis.com", ApiFormat.GOOGLE)
        assertEquals("https://generativelanguage.googleapis.com/v1beta/models", gemini.first())

        assertTrue(LlmClient.modelsCandidates("abc", ApiFormat.OPENAI).isEmpty())
    }

    @Test
    fun balanceCandidatesPrioritizeKnownProviderAndNeverUseAnthropicPath() {
        val ds = LlmClient.balanceCandidates("https://api.deepseek.com/v1")
        assertEquals("https://api.deepseek.com/user/balance", ds.first())

        val kimi = LlmClient.balanceCandidates("https://api.moonshot.cn/v1")
        assertEquals("https://api.moonshot.cn/v1/users/me/balance", kimi.first())

        val or = LlmClient.balanceCandidates("https://openrouter.ai/api/v1")
        assertEquals("https://openrouter.ai/api/v1/credits", or.first())

        val anth = LlmClient.balanceCandidates("https://api.deepseek.com/anthropic")
        assertEquals("https://api.deepseek.com/user/balance", anth.first())
        assertFalse(anth.any { it.contains("/anthropic/") })

        assertTrue(LlmClient.balanceCandidates("").isEmpty())
    }
}
