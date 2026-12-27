package com.example.mymaser.history

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrefillTest {

    @Test
    fun `a new entry keeps its own rate, or takes the usual one`() {
        val income = NewEntry("Acme", 1000.0, "ILS", isDonation = false, timeStamp = 1)
        assertEquals(10F, income.toHistory(usualPercentage = 10F).maserPercentage)
        assertEquals(20F, income.copy(rate = 20F).toHistory(usualPercentage = 10F).maserPercentage)
    }

    @Test
    fun `new income can't be tax-only or a tax credit`() {
        val income =
            NewEntry(
                "Acme",
                1000.0,
                "ILS",
                isDonation = false,
                timeStamp = 1,
                isTaxOnly = true,
                taxCredit = true
            )
        val stored = income.toHistory(usualPercentage = 10F)
        assertFalse(stored.isTaxOnly)
        assertFalse(stored.taxCredit)
    }

    @Test
    fun `a new entry keeps its receipt number, note and mark, income never a receipt number`() {
        val donation = NewEntry(
            "Shul",
            50.0,
            "ILS",
            isDonation = true,
            timeStamp = 1,
            receipt = " 10234 ",
            note = " Ask ",
            followUp = true
        )
        val stored = donation.toHistory(usualPercentage = 10F)
        assertEquals("10234", stored.receipt)
        assertEquals("Ask", stored.note)
        assertTrue(stored.followUp)
        val income = donation.copy(isDonation = false).toHistory(usualPercentage = 10F)
        assertEquals("", income.receipt)
        assertEquals("Ask", income.note)
        assertTrue(income.followUp)
    }

    @Test
    fun `editing income takes the new rate and never tax flags`() {
        val income = History(id = 3, name = "Acme", amount = 1000.0, maserPercentage = 10F)
        val edited =
            income.applyEdit(
                EntryEdit(
                    "Acme Ltd",
                    1200.0,
                    isTaxOnly = true,
                    taxCredit = true,
                    rate = 20F,
                    receipt = "17",
                    note = "",
                    followUp = false
                )
            )
        assertEquals(
            History(id = 3, name = "Acme Ltd", amount = 1200.0, maserPercentage = 20F),
            edited
        )
    }

    @Test
    fun `editing a donation keeps its rate and takes the tax flags`() {
        val donation =
            History(id = 4, name = "Shul", amount = 50.0, isDonation = true, maserPercentage = 10F)
        val edited =
            donation.applyEdit(
                EntryEdit(
                    "Shul",
                    60.0,
                    isTaxOnly = true,
                    taxCredit = true,
                    rate = 20F,
                    receipt = " 10234 ",
                    note = " Ask about it ",
                    followUp = true
                )
            )
        assertEquals(10F, edited.maserPercentage)
        assertEquals(60.0, edited.amount, 0.0)
        assertEquals("10234", edited.receipt)
        assertEquals("Ask about it", edited.note)
        assertTrue(edited.followUp)
        assertTrue(edited.isTaxOnly)
        assertTrue(edited.taxCredit)
    }

    @Test
    fun `marking an entry as taken care of changes nothing else`() {
        val entry = History(
            id = 5,
            timeStamp = 7,
            name = "Shul",
            amount = 50.0,
            isDonation = true,
            currency = "USD",
            taxCredit = true,
            receipt = "10234",
            note = "Missing from the report",
            followUp = true
        )
        assertEquals(entry, entry.applyEdit(entry.toEdit()))
        assertEquals(
            entry.copy(followUp = false),
            entry.applyEdit(entry.toEdit().copy(followUp = false))
        )
    }

    @Test
    fun `a new entry's day to be reminded needs the mark`() {
        val day = LocalDate.of(2026, 11, 15)
        val new = NewEntry("Fund", 50.0, "ILS", true, followUp = true, remindOn = day)
        assertEquals(day, new.toHistory(10F).followUpDay)
        assertEquals(null, new.copy(followUp = false).toHistory(10F).followUpDay)
    }

    @Test
    fun `the day to be reminded goes with the mark`() {
        val day = LocalDate.of(2026, 11, 15)
        val entry = History(name = "Fund", amount = 50.0, isDonation = true)
        val marked = entry.applyEdit(entry.toEdit().copy(followUp = true, remindOn = day))
        assertEquals(day, marked.followUpDay)
        assertEquals(marked, marked.applyEdit(marked.toEdit()))
        assertEquals(entry, marked.applyEdit(marked.toEdit().copy(followUp = false)))
    }
}
