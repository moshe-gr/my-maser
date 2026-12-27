package com.example.mymaser.gui

import androidx.compose.runtime.saveable.SaverScope
import com.example.mymaser.gui.components.AmountInput
import com.example.mymaser.history.AmountSuggestion
import com.example.mymaser.history.Prefill
import com.example.mymaser.history.QuickNote
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What picking a name on the add form does to the amount, which may be there before the name. */
class AmountInputTest {

    private val dollars = AmountSuggestion(3000.0, "USD")
    private val shekels = AmountSuggestion(180.0, "ILS")

    private fun AmountInput.shown() = text to currency

    @Test
    fun `a typed amount stays and takes the currency usual for the name`() {
        val input = AmountInput(text = "3500")
        input.follow("US client", true, dollars)
        assertEquals("3500" to "USD", input.shown())
    }

    @Test
    fun `another name brings its own currency, or none`() {
        val input = AmountInput(text = "3500")
        input.follow("US client", true, dollars)
        input.follow("Yad Eliezer", true, shekels)
        assertEquals("3500" to "ILS", input.shown())
        input.follow("US client", true, dollars)
        input.follow("Someone new", true, null)
        assertEquals("3500" to null, input.shown())
    }

    @Test
    fun `a chosen currency stays, and an amount in another one isn't filled in`() {
        val typed = AmountInput(text = "3500").apply { choose("EUR") }
        typed.follow("US client", true, dollars)
        assertEquals("3500" to "EUR", typed.shown())

        val empty = AmountInput().apply { choose("EUR") }
        empty.follow("US client", true, dollars)
        assertEquals("" to "EUR", empty.shown())
        empty.follow("Shul", true, AmountSuggestion(50.0, "EUR"))
        assertEquals("50" to "EUR", empty.shown())
    }

    @Test
    fun `a suggested amount is replaced by the next name's, unless the user changed it`() {
        val input = AmountInput()
        input.follow("US client", true, dollars)
        assertEquals("3000" to "USD", input.shown())
        input.follow("Yad Eliezer", true, shekels)
        assertEquals("180" to "ILS", input.shown())
        input.text = "200"
        input.follow("US client", true, dollars)
        assertEquals("200" to "USD", input.shown())
        input.text = ""
        input.follow("Someone new", true, null)
        assertEquals("" to null, input.shown())
    }

    @Test
    fun `an amount the user stated stays with any name`() {
        val input = AmountInput()
        input.fill(Prefill("Yad Eliezer", 500.0, null, isDonation = true, isStated = true))
        input.follow("Yad Eliezer", true, shekels)
        assertEquals("500" to "ILS", input.shown())
        input.follow("US client", true, dollars)
        assertEquals("500" to "USD", input.shown())

        val euros = Prefill("Yad Eliezer", 500.0, "EUR", isDonation = true, isStated = true)
        input.fill(euros.copy(isCurrencyStated = true))
        input.follow("US client", true, dollars)
        assertEquals("500" to "EUR", input.shown())
    }

    @Test
    fun `a currency the user didn't state gives way to another name's, but the amount stays`() {
        val input = AmountInput()
        input.fill(Prefill("Yad Eliezer", 500.0, "ILS", isDonation = true, isStated = true))
        input.follow("Yad Eliezer", true, dollars)
        assertEquals("500" to "ILS", input.shown())
        input.follow("US client", true, dollars)
        assertEquals("500" to "USD", input.shown())
    }

    @Test
    fun `a name typed after another was picked still brings its own once it's picked`() {
        val input = AmountInput()
        input.follow("US client", true, dollars)
        // The form's name is edited to "Yad Eliezer" here, which the amount doesn't follow.
        input.follow("Yad Eliezer", true, shekels)
        assertEquals("180" to "ILS", input.shown())
        input.text = "200"
        input.follow(" yad  eliezer", true, shekels)
        assertEquals("200" to "ILS", input.shown())
    }

    @Test
    fun `a source of income isn't taken for the same name given to`() {
        val input = AmountInput()
        input.follow("Dad", true, shekels)
        input.follow("Dad", false, dollars)
        assertEquals("3000" to "USD", input.shown())
    }

    @Test
    fun `whose amount it is outlives a restart`() {
        val input = AmountInput()
        input.fill(Prefill("Yad Eliezer", 200.0, "ILS", isDonation = true))
        val saved = with(AmountInput.Saver) { SaverScope { true }.save(input) }
        val restored = AmountInput.Saver.restore(saved!!)!!
        restored.follow("Yad Eliezer", true, shekels)
        assertEquals("200" to "ILS", restored.shown())
        restored.follow("US client", true, dollars)
        assertEquals("3000" to "USD", restored.shown())
    }

    @Test
    fun `a note saved before amounts were exact is still read`() {
        // The text, its currency and what's known of them, then the note, its amount second.
        val saved = listOf("19.99", null, "", false, null, "gave {amount}", 19.99F, "ILS", true) +
            listOf(null, null)
        val note = AmountInput.Saver.restore(saved)!!.note!!
        assertEquals(QuickNote("gave {amount}", 19.99, "ILS", true), note)
        // One saved since is exact already, also when a Float could hold it.
        val exact = saved.toMutableList().also { it[6] = 1_234_567.875 }
        assertEquals(1_234_567.875, AmountInput.Saver.restore(exact)!!.note!!.amount, 0.0)
    }

    @Test
    fun `an expected amount stays with its own name only`() {
        val input = AmountInput()
        input.fill(Prefill("Yad Eliezer", 200.0, "ILS", isDonation = true))
        input.follow("Yad Eliezer", true, shekels)
        assertEquals("200" to "ILS", input.shown())
        input.follow("US client", true, dollars)
        assertEquals("3000" to "USD", input.shown())
    }

    @Test
    fun `an erased amount is filled in again by the same name`() {
        val input = AmountInput()
        input.follow("Yad Eliezer", true, shekels)
        input.text = ""
        input.follow("Yad Eliezer", true, shekels)
        assertEquals("180" to "ILS", input.shown())
    }

    @Test
    fun `a chosen currency is still the user's after a restart, but not after saving`() {
        val input = AmountInput(text = "3500").apply { choose("EUR") }
        val saved = with(AmountInput.Saver) { SaverScope { true }.save(input) }
        val restored = AmountInput.Saver.restore(saved!!)!!
        restored.follow("US client", true, dollars)
        assertEquals("3500" to "EUR", restored.shown())
        restored.clear()
        assertNull(restored.currency)
        restored.follow("US client", true, dollars)
        assertEquals("3000" to "USD", restored.shown())
    }
}
