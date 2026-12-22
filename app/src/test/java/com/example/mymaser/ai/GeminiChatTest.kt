package com.example.mymaser.ai

import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.InlineDataPart
import com.google.firebase.ai.type.TextPart
import com.google.firebase.ai.type.content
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
        val kept = keepLatestFiles(history, limit = 40)
        assertEquals(listOf(listOf(40, "first"), listOf("answer")), kept.summary())
        assertEquals(listOf("user", "model"), kept.map { it.role })
    }

    @Test
    fun `the oldest files are dropped first, their questions stay`() {
        val history = listOf(question("first", 10), question("second", 30, 40))
        assertEquals(
            listOf(listOf(DROPPED_FILE, "first"), listOf(DROPPED_FILE, 40, "second")),
            keepLatestFiles(history, limit = 60).summary()
        )
    }

    @Test
    fun `new files that take all the room leave none for earlier ones`() {
        assertEquals(
            listOf(listOf(DROPPED_FILE, "first")),
            keepLatestFiles(listOf(question("first", 10)), limit = 0).summary()
        )
    }
}
