package com.example.mymaser.gui

import androidx.compose.runtime.saveable.SaverScope
import com.example.mymaser.gui.components.AmountInput
import com.example.mymaser.history.AmountSuggestion
import com.example.mymaser.history.Prefill
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What picking a name on the add form does to the amount, which may be there before the name. */
class AmountInputTest {

    private val dollars = AmountSuggestion(3000F, "USD")
    private val shekels = AmountSuggestion(180F, "ILS")

    private fun AmountInput.shown() = text to currency

    @Test
    fun `a typed amount stays and takes the currency usual for the name`() {
        val input = AmountInput(text = "3500")
        input.follow(dollars, isNewName = true)
        assertEquals("3500" to "USD", input.shown())
    }

    @Test
    fun `another name brings its own currency, or none`() {
        val input = AmountInput(text = "3500")
        input.follow(dollars, isNewName = true)
        input.follow(shekels, isNewName = true)
        assertEquals("3500" to "ILS", input.shown())
        input.follow(dollars, isNewName = true)
        input.follow(null, isNewName = true)
        assertEquals("3500" to null, input.shown())
    }

    @Test
    fun `a chosen currency stays, and an amount in another one isn't filled in`() {
        val typed = AmountInput(text = "3500").apply { choose("EUR") }
        typed.follow(dollars, isNewName = true)
        assertEquals("3500" to "EUR", typed.shown())

        val empty = AmountInput().apply { choose("EUR") }
        empty.follow(dollars, isNewName = true)
        assertEquals("" to "EUR", empty.shown())
        empty.follow(AmountSuggestion(50F, "EUR"), isNewName = true)
        assertEquals("50" to "EUR", empty.shown())
    }

    @Test
    fun `a suggested amount is replaced by the next name's, unless the user changed it`() {
        val input = AmountInput()
        input.follow(dollars, isNewName = true)
        assertEquals("3000" to "USD", input.shown())
        input.follow(shekels, isNewName = true)
        assertEquals("180" to "ILS", input.shown())
        input.text = "200"
        input.follow(dollars, isNewName = true)
        assertEquals("200" to "USD", input.shown())
        input.text = ""
        input.follow(null, isNewName = true)
        assertEquals("" to null, input.shown())
    }

    @Test
    fun `an amount the user stated stays with any name`() {
        val input = AmountInput()
        input.fill(Prefill("Yad Eliezer", 500F, null, isDonation = true, isStated = true))
        input.follow(shekels, isNewName = false)
        assertEquals("500" to "ILS", input.shown())
        input.follow(dollars, isNewName = true)
        assertEquals("500" to "USD", input.shown())

        input.fill(Prefill("Yad Eliezer", 500F, "EUR", isDonation = true, isStated = true))
        input.follow(dollars, isNewName = true)
        assertEquals("500" to "EUR", input.shown())
    }

    @Test
    fun `an expected amount stays with its own name only`() {
        val input = AmountInput()
        input.fill(Prefill("Yad Eliezer", 200F, "ILS", isDonation = true))
        input.follow(shekels, isNewName = false)
        assertEquals("200" to "ILS", input.shown())
        input.follow(dollars, isNewName = true)
        assertEquals("3000" to "USD", input.shown())
    }

    @Test
    fun `an erased amount is filled in again by the same name`() {
        val input = AmountInput()
        input.follow(shekels, isNewName = true)
        input.text = ""
        input.follow(shekels, isNewName = false)
        assertEquals("180" to "ILS", input.shown())
    }

    @Test
    fun `a chosen currency is still the user's after a restart, but not after saving`() {
        val input = AmountInput(text = "3500").apply { choose("EUR") }
        val saved = with(AmountInput.Saver) { SaverScope { true }.save(input) }
        val restored = AmountInput.Saver.restore(saved!!)!!
        restored.follow(dollars, isNewName = true)
        assertEquals("3500" to "EUR", restored.shown())
        restored.clear()
        assertNull(restored.currency)
        restored.follow(dollars, isNewName = true)
        assertEquals("3000" to "USD", restored.shown())
    }
}
