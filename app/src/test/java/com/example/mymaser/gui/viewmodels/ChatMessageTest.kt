package com.example.mymaser.gui.viewmodels

import com.example.mymaser.ai.AppliedChanges
import com.example.mymaser.ai.ChatAnswer
import com.example.mymaser.ai.ChatProposal
import com.example.mymaser.ai.ChosenChanges
import com.example.mymaser.ai.EntryChange
import com.example.mymaser.ai.NameLink
import com.example.mymaser.history.History
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatMessageTest {

    @Test
    fun `answers saved at the same time don't unlock each other`() {
        val chosen = ChosenChanges(links = listOf(NameLink("Formal", "Shul", true)))
        val answer = ChatMessage.Answer("Text", saved = 2)
        val both = listOf(answer, answer).withAnswer(0) { it.copy(saving = true) }
            .withAnswer(1) { it.copy(saving = true) }
        val applied =
            AppliedChanges(emptyList(), emptyList(), emptyList(), emptyMap(), emptyMap(), links = 1)
        val one = both.withAnswer(1) { it.withSaved(chosen, applied) }
        assertEquals(listOf(answer.copy(saving = true), answer.copy(saved = 1)), one)
        // Which entries were changed is remembered too.
        val edited = applied.copy(edits = listOf(EntryChange(History(7), History(7, amount = 5.0))))
        val saved = answer.withSaved(chosen, edited)
        assertEquals(setOf(7), saved.savedEdits)
        assertEquals(answer, saved.withUndone(answer, undone = setOf(7)))
        // The user edited it again before the undo, which then left it alone.
        assertEquals(setOf(7), saved.withUndone(answer, undone = emptySet()).savedEdits)
        // Nothing was saved when the names couldn't be stored.
        val failed = both.withAnswer(0) { it.withSaved(chosen, applied.copy(links = 0)) }
        assertEquals(answer, failed.first())
    }

    @Test
    fun `an answer is shown with its own text and changes`() {
        val proposal = ChatProposal(deletes = setOf(1))
        assertEquals(
            ChatMessage.Answer("₪500 left", proposal),
            ChatAnswer("₪500 left", proposal).toMessage()
        )
    }
}
