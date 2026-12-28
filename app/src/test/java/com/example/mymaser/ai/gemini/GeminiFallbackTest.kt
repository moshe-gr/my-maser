package com.example.mymaser.ai.gemini

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class GeminiFallbackTest {

    private fun fallback(vararg replies: AiResult<String>): Pair<AiResult<String>, List<Int>> {
        val called = mutableListOf<Int>()
        val result = runBlocking {
            withFallback(replies.indices.toList(), beforeNext = {}) { index ->
                called += index
                replies[index]
            }
        }
        return result to called
    }

    @Test
    fun `busy or out of quota falls back to the next model`() {
        val [result, called] = fallback(AiResult.Error(AiError.Busy), AiResult.Success("ok"))
        assertEquals(AiResult.Success("ok"), result)
        assertEquals(listOf(0, 1), called)
        assertEquals(
            AiResult.Success("ok"),
            fallback(AiResult.Error(AiError.QuotaExceeded), AiResult.Success("ok")).first
        )
    }

    @Test
    fun `no other model is asked once it isn't allowed any more`() {
        listOf(0, 1).forEach { allowed ->
            val called = mutableListOf<Int>()
            val result = runBlocking {
                withFallback(
                    listOf(0, 1),
                    beforeNext = {},
                    isAllowed = { called.size < allowed }
                ) { model ->
                    called += model
                    AiResult.Error(AiError.Busy)
                }
            }
            assertEquals(AiResult.Error(AiError.Disabled), result)
            assertEquals(allowed, called.size)
        }
    }

    @Test
    fun `other failures don't fall back`() {
        listOf(AiError.Failed, AiError.Network, AiError.Unavailable).forEach { error ->
            val [result, called] = fallback(AiResult.Error(error), AiResult.Success("ok"))
            assertEquals(AiResult.Error(error), result)
            assertEquals(listOf(0), called)
        }
    }

    @Test
    fun `when every model is busy the last error comes back`() {
        val [result, called] = fallback(
            AiResult.Error(AiError.Busy),
            AiResult.Error(AiError.QuotaExceeded)
        )
        assertEquals(AiResult.Error(AiError.QuotaExceeded), result)
        assertEquals(listOf(0, 1), called)
    }

    @Test
    fun `transient server errors count as busy`() {
        assertEquals(
            AiError.Busy,
            serverError("An internal error has occurred. Please retry or report in ...")
        )
        assertEquals(AiError.Busy, serverError("The model is overloaded. Please try again later."))
        assertEquals(AiError.Failed, serverError("Request contains an invalid argument."))
        assertEquals(AiError.Failed, serverError(null))
    }
}
