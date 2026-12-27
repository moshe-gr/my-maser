package com.example.mymaser.ai

import com.example.mymaser.document.MIME_PDF
import com.example.mymaser.preferences.MaserBasis
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentImporterTest {

    private class FakeClient(private val result: AiResult<String>) : AiClient {
        var called = false
        var sent: List<AiInput> = emptyList()

        override suspend fun extract(inputs: List<AiInput>): AiResult<String> {
            called = true
            sent = inputs
            return result
        }
    }

    private fun read(client: AiClient, enabled: Boolean = true) = runBlocking {
        DocumentImporter(client, isEnabled = { enabled }).read(
            inputs = listOf(AiInput.Text("doc")),
            basis = MaserBasis.Net,
            fallbackCurrency = "ILS",
            today = LocalDate.of(2026, 11, 12)
        )
    }

    @Test
    fun `nothing is sent while AI is off`() {
        val client = FakeClient(AiResult.Success("""{"entries":[]}"""))
        assertEquals(AiResult.Error(AiError.Disabled), read(client, enabled = false))
        assertFalse(client.called)
    }

    @Test
    fun `errors pass through`() {
        val client = FakeClient(AiResult.Error(AiError.QuotaExceeded))
        assertEquals(AiResult.Error(AiError.QuotaExceeded), read(client))
    }

    @Test
    fun `an unreadable reply is a failure, not an empty document`() {
        assertEquals(AiResult.Error(AiError.Failed), read(FakeClient(AiResult.Success("{\"entr"))))
        assertEquals(
            AiResult.Success(emptyList<ExtractedEntry>()),
            read(FakeClient(AiResult.Success("""{"entries":[]}""")))
        )
    }

    @Test
    fun `only the document is sent, and its own name comes back`() {
        val json = """{"entries":[{"kind":"donation","name":"יד אליעזר ע\"ר","amount":180}]}"""
        val client = FakeClient(AiResult.Success(json))
        val entry = (read(client) as AiResult.Success).value.single()
        assertEquals("יד אליעזר ע\"ר", entry.name)
        assertEquals(listOf<AiInput>(AiInput.Text("doc")), client.sent)
    }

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

    @Test
    fun `reading again with Gemini keeps that the user allowed statements`() {
        val shown = ImportState.Review(emptyList(), skipped = 0)
        val options = ReadOptions().anyway().withGemini(shown)
        assertEquals(ReadOptions(readHere = false, allowStatements = true, shown), options)
        assertEquals(options, ReadOptions().withGemini(shown).anyway())
    }

    @Test
    fun `agreeing to send some files whole allows no statements, and the other way round`() {
        val file = AiInput.File(byteArrayOf(1), MIME_PDF)
        val whole = ReadOptions().withWhole(listOf(file))
        assertEquals(ReadOptions(sendWhole = setOf(file)), whole)
        assertEquals(emptySet<AiInput.File>(), ReadOptions().anyway().sendWhole)
        assertEquals(setOf(file), whole.anyway().withGemini(null).sendWhole)
    }
}
