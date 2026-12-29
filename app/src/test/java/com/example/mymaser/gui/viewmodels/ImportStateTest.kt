package com.example.mymaser.gui.viewmodels

import com.example.mymaser.ai.gemini.AiError
import com.example.mymaser.ai.gemini.AiInput
import com.example.mymaser.ai.reading.ExtractedEntry
import com.example.mymaser.ai.review.ReviewEntry
import com.example.mymaser.document.MIME_PDF
import org.junit.Assert.assertEquals
import org.junit.Test

class ImportStateTest {

    private fun review(name: String) = ImportState.Review(
        entries = listOf(
            ReviewEntry(
                ExtractedEntry(true, name, 180.0, "ILS", date = null, onPhone = true),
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

    @Test
    fun `reading again with Gemini keeps which statements the user allowed`() {
        val shown = ImportState.Review(emptyList(), skipped = 0)
        val file = AiInput.File(byteArrayOf(1), MIME_PDF)
        val options = ReadOptions().anyway(listOf(file)).withGemini(shown)
        assertEquals(ReadOptions(readHere = false, allowed = setOf(file), shown), options)
        assertEquals(options, ReadOptions().withGemini(shown).anyway(listOf(file)))
    }

    @Test
    fun `agreeing to send some files whole allows no statements, and the other way round`() {
        val file = AiInput.File(byteArrayOf(1), MIME_PDF)
        val whole = ReadOptions().withWhole(listOf(file))
        assertEquals(ReadOptions(sendWhole = setOf(file)), whole)
        assertEquals(emptySet<AiInput.File>(), ReadOptions().anyway(listOf(file)).sendWhole)
        assertEquals(emptySet<AiInput.File>(), whole.allowed)
        assertEquals(setOf(file), whole.anyway(emptyList()).withGemini(null).sendWhole)
    }

    @Test
    fun `pictures the phone checked stay checked, whatever is answered of the others`() {
        val [statement, checked, other] = List(3) { AiInput.File(byteArrayOf(1), "image/jpeg") }
        val options = ReadOptions().clearing(setOf(checked)).anyway(listOf(statement))
        assertEquals(setOf(checked), options.withWhole(listOf(other)).withGemini(null).cleared)
        assertEquals(setOf(checked, other), options.clearing(setOf(other)).cleared)
        // Being checked lets nothing be sent that wasn't.
        assertEquals(setOf(statement), options.allowed)
        assertEquals(emptySet<AiInput.File>(), options.sendWhole)
    }
}
