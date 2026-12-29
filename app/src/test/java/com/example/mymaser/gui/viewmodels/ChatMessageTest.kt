package com.example.mymaser.gui.viewmodels

import com.example.mymaser.ai.chat.ChatAnswer
import com.example.mymaser.ai.gemini.AiInput
import com.example.mymaser.ai.reading.Unlocked
import com.example.mymaser.ai.review.AppliedChanges
import com.example.mymaser.ai.review.ChatProposal
import com.example.mymaser.ai.review.ChosenChanges
import com.example.mymaser.ai.review.EntryChange
import com.example.mymaser.ai.review.NameLink
import com.example.mymaser.history.History
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
    fun `only a new day to be reminded on asks whether reminders are on`() {
        val nothing =
            AppliedChanges(emptyList(), emptyList(), emptyList(), emptyMap(), emptyMap())
        val marked = History(1, followUp = true, followUpOn = 20_000)

        fun edited(before: History, after: History) =
            nothing.copy(edits = listOf(EntryChange(before, after))).setsReminder
        assertFalse(nothing.setsReminder)
        assertFalse(nothing.copy(added = listOf(History(2))).setsReminder)
        assertTrue(nothing.copy(added = listOf(marked)).setsReminder)
        assertTrue(edited(History(1), marked))
        assertTrue(edited(marked, marked.copy(followUpOn = 20_001)))
        assertFalse(edited(marked, marked.copy(amount = 5.0)))
        assertFalse(edited(marked, marked.copy(followUpOn = null)))
    }

    @Test
    fun `a photo that is or may be a statement waits for the user's word`() {
        val file = ChatFile("photo.jpg", isPdf = false)
        val photo = AiInput.File(byteArrayOf(1), "image/jpeg")
        val nothing = Unlocked(emptyList(), locked = 0, unreadable = 0)

        fun add(opened: Unlocked, bytesLeft: Int = 1) =
            ChatDraft(reading = true).adding(file, opened, bytesLeft)

        val receipt = add(nothing.copy(inputs = listOf(photo)))
        assertEquals(listOf<AiInput>(photo), receipt.attachments.map { it.input })
        assertTrue((receipt.statements + receipt.unchecked).isEmpty())

        val statement = add(nothing.copy(statements = listOf(photo)))
        assertTrue(statement.attachments.isEmpty())
        assertEquals(listOf<AiInput>(photo), statement.onlyStatements.map { it.input })
        assertTrue(statement.statementsDecided(attach = false).unchecked.isEmpty())

        val unread = add(nothing.copy(unchecked = listOf(photo)))
        assertTrue(unread.attachments.isEmpty())
        assertEquals(listOf<AiInput>(photo), unread.unchecked.map { it.input })

        // One that doesn't fit is said to be left out.
        val tooLarge = add(nothing.copy(inputs = listOf(photo)), bytesLeft = 0)
        assertTrue(tooLarge.attachments.isEmpty())
        assertEquals(1, tooLarge.skipped)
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
