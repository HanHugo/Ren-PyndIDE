package com.renpy.mobile.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Test

class LlmFailureClassifyTest {

    @Test
    fun insufficientPermissionsIsNotMisclassifiedAsQuota() {
        val kind = LlmClient.classifyFailure(403, "{\"error\":{\"message\":\"insufficient permissions to access model gpt-4o\"}}")
        assertEquals(LlmClient.LlmFailureKind.RESPONSE_REFUSAL, kind)
    }

    @Test
    fun parameterTokenWordIsNotMisclassifiedAsContextOverflow() {
        assertNotEquals(
            LlmClient.LlmFailureKind.CONTEXT_OVERFLOW,
            LlmClient.classifyFailure(400, "{\"error\":{\"message\":\"max_tokens must be an integer, budget_tokens token param invalid\"}}"),
        )
        assertEquals(
            LlmClient.LlmFailureKind.RESPONSE_REFUSAL,
            LlmClient.classifyFailure(400, "maximum of 10 tools allowed per request"),
        )
    }

    @Test
    fun realContextOverflowsAcrossProvidersAreDetected() {
        assertEquals(
            LlmClient.LlmFailureKind.CONTEXT_OVERFLOW,
            LlmClient.classifyFailure(400, "This model's maximum context length is 65536 tokens. However, your messages resulted in 70000 tokens."),
        )
        assertEquals(
            LlmClient.LlmFailureKind.CONTEXT_OVERFLOW,
            LlmClient.classifyFailure(400, "{\"error\":{\"code\":\"context_length_exceeded\"}}"),
        )
        assertEquals(
            LlmClient.LlmFailureKind.CONTEXT_OVERFLOW,
            LlmClient.classifyFailure(400, "prompt is too long: 205000 tokens > 200000 maximum"),
        )
        assertEquals(
            LlmClient.LlmFailureKind.CONTEXT_OVERFLOW,
            LlmClient.classifyFailure(400, "input token count (150000) exceeds the maximum number of tokens allowed (100000)"),
        )
        assertEquals(
            LlmClient.LlmFailureKind.CONTEXT_OVERFLOW,
            LlmClient.classifyFailure(413, "Payload too large"),
        )
        assertEquals(
            LlmClient.LlmFailureKind.CONTEXT_OVERFLOW,
            LlmClient.classifyStreamError("Error: context_length_exceeded in upstream"),
        )
    }

    @Test
    fun statusCodePriorityAndQuotaVsRateLimit() {
        assertEquals(LlmClient.LlmFailureKind.INVALID_CREDENTIAL, LlmClient.classifyFailure(401, "invalid api key"))
        assertEquals(LlmClient.LlmFailureKind.RATE_LIMIT, LlmClient.classifyFailure(429, "rate limit exceeded"))
        assertEquals(LlmClient.LlmFailureKind.QUOTA, LlmClient.classifyFailure(429, "{\"error\":{\"code\":\"insufficient_quota\"}}"))
        assertEquals(LlmClient.LlmFailureKind.OVERLOAD, LlmClient.classifyFailure(503, "service overloaded"))
        assertEquals(LlmClient.LlmFailureKind.QUOTA, LlmClient.classifyFailure(400, "账户余额不足，请充值"))
        assertFalse(LlmClient.LlmFailureKind.CONTEXT_OVERFLOW.retryable)
        assertFalse(LlmClient.LlmFailureKind.QUOTA.retryable)
    }
}
