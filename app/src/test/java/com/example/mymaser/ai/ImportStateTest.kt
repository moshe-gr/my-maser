package com.example.mymaser.ai

import org.junit.Assert.assertEquals
import org.junit.Test

class ImportStateTest {

    private fun review(name: String) = ImportState.Review(
        entries = listOf(
            ReviewEntry(
                ExtractedEntry(true, name, 180F, "ILS", date = null, onPhone = true),
                documentName = null
            )
        ),
        skipped = 1,
        locked = 2,
        canUseGemini = true
    )

    @Test
    fun `what the phone read stays when Gemini fails on the rest`() {
        val onPhone = review("Shul")
        assertEquals(
            onPhone.copy(canUseGemini = false, failure = AiError.QuotaExceeded),
            afterFailure(AiError.QuotaExceeded, before = null, onPhone = onPhone)
        )
    }

    @Test
    fun `the review that was open comes back when Gemini fails to read it again`() {
        val before = review("Shul")
        val again = afterFailure(AiError.Network, before, onPhone = null)
        assertEquals(before.copy(canUseGemini = false, failure = AiError.Network), again)
        // Also when trying again fails for another reason.
        assertEquals(
            before.copy(canUseGemini = false, failure = AiError.Busy),
            afterFailure(AiError.Busy, again as ImportState.Review, onPhone = null)
        )
    }

    @Test
    fun `with nothing read it only says why`() {
        assertEquals(
            ImportState.Failed(AiError.Failed),
            afterFailure(AiError.Failed, before = null, onPhone = null)
        )
    }
}
