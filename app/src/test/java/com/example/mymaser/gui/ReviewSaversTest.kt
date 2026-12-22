package com.example.mymaser.gui

import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.SaverScope
import androidx.compose.runtime.toMutableStateList
import com.example.mymaser.ai.ChangeReview
import com.example.mymaser.ai.EntryChange
import com.example.mymaser.ai.ExtractedEntry
import com.example.mymaser.ai.ReviewEntry
import com.example.mymaser.gui.components.ReviewRow
import com.example.mymaser.gui.components.reviewRowsSaver
import com.example.mymaser.gui.components.selectSplit
import com.example.mymaser.gui.components.selectionSaver
import com.example.mymaser.history.History
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Choices made in one review mustn't be applied to another that opens after a restart. */
class ReviewSaversTest {

    private fun <T, S : Any> Saver<T, S>.saved(value: T): S =
        with(SaverScope { true }) { save(value) }!!

    private fun reviewOf(vararg deletes: History) =
        ChangeReview(emptyList(), emptyList(), deletes.toList(), emptyList())

    private fun added(name: String) =
        ReviewEntry(ExtractedEntry(true, name, 100F, "ILS", date = null), documentName = name)

    @Test
    fun `choices come back for the same review only`() {
        val review = reviewOf(History(1), History(2))
        val saved = selectionSaver(review).saved(listOf(true, false).toMutableStateList())
        val same = reviewOf(History(1), History(2))
        assertEquals(listOf(true, false), selectionSaver(same).restore(saved)?.toList())
        val longer = reviewOf(History(1), History(2), History(3))
        assertNull(selectionSaver(longer).restore(saved))
        assertNull(selectionSaver(reviewOf(History(1), History(3))).restore(saved))
    }

    @Test
    fun `corrections of added entries come back for the same ones only`() {
        val items = listOf(added("Shul"))
        val rows = listOf(ReviewRow(items.single(), selected = false, name = "My shul"))
        val saved = reviewRowsSaver(items).saved(rows.toMutableStateList())
        assertEquals(rows, reviewRowsSaver(items).restore(saved)?.toList())
        assertNull(reviewRowsSaver(listOf(added("Kollel"))).restore(saved))
    }

    @Test
    fun `the parts of a split are chosen together, and nothing else with them`() {
        val changes = listOf(1, 2).map { EntryChange(History(it), History(it, amount = 5F)) }
        val items = listOf(added("Vaad").copy(splitOf = 1), added("Shul"))
        val review = ChangeReview(items, changes, emptyList(), emptyList())
        val edits = mutableListOf(true, true)
        val adds = items.map { ReviewRow(it) }.toMutableList()
        selectSplit(1, false, review, edits, adds)
        assertEquals(listOf(false, true), edits)
        assertEquals(listOf(false, true), adds.map { it.selected })
        selectSplit(1, true, review, edits, adds)
        assertEquals(listOf(true, true), edits)
        assertEquals(listOf(true, true), adds.map { it.selected })
    }
}
