package com.example.mymaser.history

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrefillTest {

    @Test
    fun `a new entry keeps its own rate, or takes the usual one`() {
        val income = NewEntry("Acme", 1000F, "ILS", isDonation = false, timeStamp = 1)
        assertEquals(10F, income.toHistory(usualPercentage = 10F).maserPercentage)
        assertEquals(20F, income.copy(rate = 20F).toHistory(usualPercentage = 10F).maserPercentage)
    }

    @Test
    fun `new income can't be tax-only or a tax credit`() {
        val income =
            NewEntry(
                "Acme",
                1000F,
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
    fun `editing income takes the new rate and never tax flags`() {
        val income = History(id = 3, name = "Acme", amount = 1000F, maserPercentage = 10F)
        val edited =
            income.applyEdit(
                EntryEdit("Acme Ltd", 1200F, isTaxOnly = true, taxCredit = true, rate = 20F)
            )
        assertEquals(
            History(id = 3, name = "Acme Ltd", amount = 1200F, maserPercentage = 20F),
            edited
        )
    }

    @Test
    fun `editing a donation keeps its rate and takes the tax flags`() {
        val donation =
            History(id = 4, name = "Shul", amount = 50F, isDonation = true, maserPercentage = 10F)
        val edited =
            donation.applyEdit(
                EntryEdit("Shul", 60F, isTaxOnly = true, taxCredit = true, rate = 20F)
            )
        assertEquals(10F, edited.maserPercentage)
        assertEquals(60F, edited.amount)
        assertTrue(edited.isTaxOnly)
        assertTrue(edited.taxCredit)
    }
}
