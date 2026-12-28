package com.example.mymaser.ai.quickadd

import androidx.compose.runtime.saveable.SaverScope
import com.example.mymaser.gui.components.AmountInput
import com.example.mymaser.history.NewEntry
import com.example.mymaser.history.Prefill
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotePatternsTest {

    private val today = LocalDate.of(2026, 11, 12)
    private val names = listOf("Yad Eliezer", "קופת העיר")

    /** What's learned when [note], read as [name], is saved. */
    private fun learned(
        note: String,
        name: String = "Tzedaka box",
        amount: Double = 50.0,
        currency: String = "ILS",
        readAs: Prefill? = null,
        before: List<NotePattern> = emptyList(),
        change: (NewEntry) -> NewEntry = { it }
    ): List<NotePattern> {
        val form = Prefill(name, amount, currency, isDonation = true)
            .withNote(note, names, today, readAs)
        return before.learning(change(NewEntry(name, amount, currency, true, typedAs = form.note)))
    }

    private fun read(note: String, patterns: List<NotePattern>) =
        fromPatterns(note, patterns, names, today)

    @Test
    fun `a wording saved once is read without Gemini, with any amount`() {
        val patterns = learned("tzedaka box 50")
        assertEquals(
            QuickAdd.Parsed(Prefill("Tzedaka box", 1200.5, null, isDonation = true)),
            read("Tzedaka box:  1,200.50", patterns)
        )
        assertEquals(LocalDate.of(2026, 11, 11), read("tzedaka box 20 yesterday", patterns)?.date)
        assertNull(read("tzedaka box today", patterns))
        assertNull(read("the tzedaka box 50", patterns))
        assertNull(read("50 tzedaka box", patterns))
        assertNull(read("tzedaka box 50 and 20", patterns))
        val hebrew = learned("50 לקופה בבית הכנסת", "קופת העיר")
        assertEquals("קופת העיר", read("70 לקופה בבית הכנסת", hebrew)?.prefill?.name)
    }

    @Test
    fun `a name that's also a month is no time, but the month beside it is`() {
        val names = names + "May"

        fun learned(note: String) = emptyList<NotePattern>().learning(
            NewEntry(
                "May",
                50.0,
                "ILS",
                true,
                typedAs = Prefill("May", 50.0, "ILS", isDonation = true)
                    .withNote(note, names, today, readAs = null).note
            )
        )
        assertEquals("May", learned("box 50 for May").single().name)
        assertTrue(learned("box 50 for May in may").isEmpty())
        assertTrue(learned("box 50 for May last week").isEmpty())
    }

    @Test
    fun `a currency in the wording is part of it`() {
        val dollars = learned("box \$50", currency = "USD")
        assertEquals("USD", read("box \$20", dollars)?.prefill?.currency)
        assertNull(read("box 20", dollars))
        assertNull(read("box €20", dollars))
        val plain = learned("box 50")
        assertNull(read("box 20", plain)?.prefill?.currency)
        assertNull(read("box \$20", plain))
    }

    @Test
    fun `a note that's unclear, or that was misread, isn't learned`() {
        listOf(
            "tzedaka box",
            "tzedaka box fifty",
            "tzedaka box 50 60",
            "tzedaka box 50 last week",
            "tzedaka box 50 tomorrow",
            "קופה 50 ביום ראשון",
            "קופה 50 יום ב׳",
            "קופה 50 באוקטובר",
            "tzedaka box2 50",
            "50",
            "50 ₪ to"
        ).forEach { assertEquals(it, emptyList<NotePattern>(), learned(it)) }
        // Read as another amount than the note's, or changed by the user.
        assertTrue(learned("tzedaka box 5", amount = 50.0).isEmpty())
        assertTrue(learned("tzedaka box 50") { it.copy(amount = 60.0) }.isEmpty())
        assertTrue(learned("tzedaka box 50") { it.copy(currency = "USD") }.isEmpty())
        assertTrue(learned("tzedaka box 50") { it.copy(typedAs = null) }.isEmpty())
    }

    @Test
    fun `the name saved last wins, and one the app reads by itself isn't kept`() {
        val first = learned("tzedaka box 50")
        val second = learned("tzedaka box 20", amount = 20.0, before = first) {
            it.copy(name = "Yad Eliezer ", isDonation = false)
        }
        assertEquals(
            listOf(NotePattern("tzedaka box {amount}", "Yad Eliezer", isDonation = false)),
            second
        )
        val same = Prefill("Tzedaka box", 50.0, null, isDonation = true)
        assertTrue(learned("tzedaka box 50", readAs = same, before = second).isEmpty())
        val corrected = learned("tzedaka box 50", readAs = same) { it.copy(name = "Shul") }
        assertEquals("Shul", corrected.single().name)
    }

    @Test
    fun `a note outlives the form it opened, and its wording means the type that's saved`() {
        val readAs = Prefill("Refund", 50.0, "ILS", isDonation = true)
        val opened = Prefill("Refund", 50.0, "ILS", isDonation = true)
            .withNote("refund 50", names, today, readAs)
        val input = AmountInput("50", "ILS", "50", opened.note)
        val saved = with(AmountInput.Saver) { SaverScope { true }.save(input) }
        val note = AmountInput.Saver.restore(saved!!)?.note
        assertEquals(opened.note?.template, note?.template)
        val income = NewEntry("Refund", 50.0, "ILS", isDonation = false, typedAs = note)
        assertEquals(false, emptyList<NotePattern>().learning(income).single().isDonation)
        // As it was read, so there is nothing to learn.
        assertTrue(emptyList<NotePattern>().learning(income.copy(isDonation = true)).isEmpty())
        input.clear()
        assertNull(input.note)
        val cleared = with(AmountInput.Saver) { SaverScope { true }.save(input) }
        assertNull(AmountInput.Saver.restore(cleared!!)?.note)
    }

    @Test
    fun `an amount from a note is the user's own, also when its wording can't be learned`() {
        val prefill = Prefill("Route 66", 180.0, null, isDonation = true)
        assertFalse(prefill.isStated)
        for (note in listOf("tzedaka box 180", "180 to Route 66")) {
            assertTrue(note, prefill.withNote(note, emptyList(), today, readAs = null).isStated)
        }
        assertNull(prefill.withNote("180 to Route 66", emptyList(), today, readAs = null).note)
    }

    @Test
    fun `a currency is the user's own only when the note says one`() {
        fun stated(note: String, currency: String?, fallback: String? = "ILS") =
            Prefill("Yad Eliezer", 500.0, currency, isDonation = true)
                .withNote(note, emptyList(), today, readAs = null, fallback).isCurrencyStated

        assertFalse(stated("gave five hundred to Yad Eliezer", "ILS"))
        assertFalse(stated("500 to Yad Eliezer", null, fallback = null))
        assertTrue(stated("gave five hundred shekels to Yad Eliezer", "ILS"))
        assertTrue(stated("תרמתי חמש מאות ש\"ח ליד אליעזר", "ILS"))
        for (note in listOf("₪500 to Yad Eliezer", "500₪ to Yad Eliezer", "500nis Yad Eliezer")) {
            assertTrue(note, stated(note, "ILS"))
        }
        // No word the app knows, but Gemini read a currency other than the one it falls back to.
        assertTrue(stated("gave five hundred bucks to Yad Eliezer", "USD"))
    }

    @Test
    fun `they're stored and read back, and anything damaged is dropped`() {
        val patterns = learned("box \$50", currency = "USD", before = learned("קופה 50"))
        assertEquals(2, patterns.size)
        assertEquals(patterns, notesFromJson(notesToJson(patterns)))
        listOf(
            null,
            "",
            "{",
            "[]",
            """{"version":2,"notes":[]}""",
            """{"version":1,"notes":[1,{"note":"box"},{"note":"box {amount}","name":" "}]}"""
        ).forEach { assertTrue(notesFromJson(it).isEmpty()) }
    }
}
