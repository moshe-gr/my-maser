package com.example.mymaser.ai.chat

import com.example.mymaser.ai.gemini.AiInput
import com.example.mymaser.ai.gemini.TEXT_ROOM_BYTES
import com.example.mymaser.ai.gemini.addInputs
import com.example.mymaser.ai.gemini.sentBytes
import com.example.mymaser.ai.gemini.utf8Size
import com.example.mymaser.ai.reading.MAX_CHAT_PDF_TEXT_CHARS
import com.example.mymaser.ai.reading.lockedPdfChars
import com.example.mymaser.ai.reading.unlockPdfs
import com.example.mymaser.document.MIME_PDF
import com.example.mymaser.document.PdfOpen
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.FunctionCallPart
import com.google.firebase.ai.type.FunctionResponsePart
import com.google.firebase.ai.type.InlineDataPart
import com.google.firebase.ai.type.TextPart
import com.google.firebase.ai.type.content
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

class GeminiChatTest {

    private fun question(text: String, vararg fileSizes: Int): Content = content {
        addInputs(fileSizes.map { AiInput.File(ByteArray(it), MIME_PDF) })
        text(text)
    }

    /** Each message's parts, files as their size. */
    private fun List<Content>.summary() = map { message ->
        message.parts.map { part ->
            when (part) {
                is InlineDataPart -> part.inlineData.size
                is TextPart -> part.text
                else -> error("unexpected part")
            }
        }
    }

    @Test
    fun `earlier files stay for follow-up questions while they fit`() {
        val history = listOf(question("first", 40), content("model") { text("answer") })
        val kept = keepLatestFiles(history, limit = 40 + "firstanswer".length)
        assertEquals(listOf(listOf(40, "first"), listOf("answer")), kept.summary())
        assertEquals(listOf("user", "model"), kept.map { it.role })
    }

    @Test
    fun `the oldest files are dropped first, their questions stay`() {
        val history = listOf(question("first", 10), question("second", 30, 40))
        assertEquals(
            listOf(listOf(DROPPED_FILE, "first"), listOf(DROPPED_FILE, 40, "second")),
            keepLatestFiles(history, limit = 60 + "firstsecond".length).summary()
        )
    }

    @Test
    fun `the conversation's text takes room from earlier files, by its size as sent`() {
        val hebrew = "א".repeat(15)
        val history = listOf(question(hebrew, 10))
        assertEquals(listOf(listOf(10, hebrew)), keepLatestFiles(history, limit = 40).summary())
        assertEquals(
            listOf(listOf(DROPPED_FILE, hebrew)),
            keepLatestFiles(history, limit = 39).summary()
        )
    }

    @Test
    fun `a conversation too long to send beside new files is left out`() {
        val fits = listOf(question("a".repeat(TEXT_ROOM_BYTES)))
        assertEquals(fits.summary(), keepLatestFiles(fits, limit = 0).summary())
        val tooLong = listOf(question("a".repeat(TEXT_ROOM_BYTES + 1)))
        assertEquals(emptyList<Content>(), keepLatestFiles(tooLong, limit = 0))
    }

    @Test
    fun `tool results count toward the limit`() {
        val result = JsonObject(mapOf("rows" to JsonPrimitive("x".repeat(20))))
        val history = listOf(
            question("q", 10),
            content("user") { part(FunctionResponsePart("find_entries", result)) }
        )
        val size = "q".length + result.toString().length
        val kept = keepLatestFiles(history, limit = size + 10)[0].parts[0] as InlineDataPart
        assertEquals(10, kept.inlineData.size)
        assertEquals(
            DROPPED_FILE,
            (keepLatestFiles(history, limit = size + 9)[0].parts[0] as TextPart).text
        )
    }

    @Test
    fun `tool calls count toward the limit, with the items they pass`() {
        val args = mapOf("name" to JsonPrimitive("א".repeat(20)))
        val history = listOf(
            question("q", 10),
            content("model") { part(FunctionCallPart("compare_document", args)) }
        )
        val size = "q".length + args.toString().utf8Size()
        val kept = keepLatestFiles(history, limit = size + 10)[0].parts[0] as InlineDataPart
        assertEquals(10, kept.inlineData.size)
        assertEquals(
            DROPPED_FILE,
            (keepLatestFiles(history, limit = size + 9)[0].parts[0] as TextPart).text
        )
    }

    @Test
    fun `a locked PDF's text counts toward the limit`() {
        assertEquals(30, AiInput.Text("א".repeat(15)).sentBytes)
        assertEquals(10, AiInput.File(ByteArray(10), MIME_PDF).sentBytes)
    }

    @Test
    fun `documents read before are kept until a file is added or the conversation is dropped`() {
        val earlier = listOf(question("first", 10))
        val read: DocumentReads = mapOf("report" to emptyMap())
        assertEquals(read, documentsFor(added = 0, earlier, read))
        assertEquals(emptyMap<String, Any>(), documentsFor(added = 1, earlier, read))
        assertEquals(emptyMap<String, Any>(), documentsFor(added = 0, emptyList(), read))
    }

    @Test
    fun `files are counted over the whole conversation`() {
        val earlier = listOf(question("first", 10))
        assertEquals(1, filesInConversation(added = 1, emptyList(), before = 0))
        assertEquals(3, filesInConversation(added = 1, earlier, before = 2))
        assertEquals(0, filesInConversation(added = 0, emptyList(), before = 2))
    }

    @Test
    fun `new files that take all the room leave none for earlier ones`() {
        assertEquals(
            listOf(listOf(DROPPED_FILE, "first")),
            keepLatestFiles(listOf(question("first", 10)), limit = 0).summary()
        )
    }

    private fun lockedPdf(chars: Int): AiInput = unlockPdfs(
        listOf(AiInput.File(byteArrayOf(1), MIME_PDF)),
        { _, _ -> PdfOpen.Text("Shul 10.0\n".repeat(chars / 10)) },
        emptyList(),
        maxChars = chars
    ).inputs.single()

    @Test
    fun `locked PDFs' text is kept up to its own limit, the latest first`() {
        val history = listOf(10, 20, 30).map { chars ->
            content {
                addInputs(listOf(lockedPdf(chars)))
                text("q$chars")
            }
        }

        fun kept(pdfChars: Int) = keepLatestFiles(history, limit = 1000, pdfChars)
            .map { message -> lockedPdfChars((message.parts[0] as TextPart).text) }
        assertEquals(listOf(10, 20, 30), kept(pdfChars = 60))
        assertEquals(listOf(null, 20, 30), kept(pdfChars = 59))
        assertEquals(listOf(null, null, 30), kept(pdfChars = 49))
        val dropped = keepLatestFiles(history, limit = 1000, pdfChars = 0).summary()
        assertEquals(listOf(DROPPED_FILE, "q10"), dropped[0])
    }

    @Test
    fun `a long locked PDF beside new files is dropped, not the conversation`() {
        val history = listOf(
            content {
                addInputs(listOf(lockedPdf(TEXT_ROOM_BYTES * 2)))
                text("q")
            }
        )
        assertEquals(
            listOf(listOf(DROPPED_FILE, "q")),
            keepLatestFiles(history, limit = 0, pdfChars = TEXT_ROOM_BYTES * 2).summary()
        )
    }

    @Test
    fun `locked PDFs attached together share one limit`() {
        assertEquals(MAX_CHAT_PDF_TEXT_CHARS, pdfTextLeft(emptyList()))
        val files = listOf(lockedPdf(100), AiInput.File(ByteArray(10), MIME_PDF), lockedPdf(50))
        assertEquals(MAX_CHAT_PDF_TEXT_CHARS - 150, pdfTextLeft(files))
        assertEquals(0, pdfTextLeft(listOf(lockedPdf(MAX_CHAT_PDF_TEXT_CHARS))))
    }
}
