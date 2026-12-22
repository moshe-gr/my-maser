package com.example.mymaser.ai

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
}
