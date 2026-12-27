package com.example.mymaser.history

import com.example.mymaser.core.withoutFloatNoise
import com.example.mymaser.currency.ExchangeRate
import com.example.mymaser.currency.RateTable
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DisplayHistoryTest {

    private val zone = ZoneId.of("Asia/Jerusalem")

    private fun day(year: Int, month: Int, dayOfMonth: Int) =
        LocalDate.of(year, month, dayOfMonth).toEpochDay()

    private fun at(year: Int, month: Int, dayOfMonth: Int) =
        ZonedDateTime.of(year, month, dayOfMonth, 12, 0, 0, 0, zone).toInstant().toEpochMilli()

    /** Friday 2024-01-05 and Monday 2024-01-08; the weekend between has no rate. */
    private val rates = RateTable(
        listOf(
            ExchangeRate(day(2024, 1, 5), "ILS", 4.0),
            ExchangeRate(day(2024, 1, 5), "USD", 1.1),
            ExchangeRate(day(2024, 1, 8), "ILS", 4.2),
            ExchangeRate(day(2024, 1, 8), "USD", 1.05)
        )
    )

    @Test
    fun `display keeps unconvertible entries and counts them`() {
        val entries = listOf(
            History(id = 1, timeStamp = at(2024, 1, 5), amount = 100.0, currency = "ILS"),
            History(id = 2, timeStamp = at(2024, 1, 5), amount = 100.0, currency = "EUR"),
            History(id = 3, timeStamp = at(2024, 1, 5), amount = 100.0, currency = "GBP")
        )
        val shown = toDisplay(entries, "ILS", rates, zone)
        assertEquals(1, shown.unconverted)
        assertEquals(400.0, shown.entries[1].amount, 0.001)
        assertEquals("ILS", shown.entries[1].currency)
        assertEquals("GBP", shown.entries[2].currency)
        assertEquals(listOf(1, 2), shown.countable("ILS").map { it.id })
    }

    @Test
    fun `a large amount is converted to the agora`() {
        val entry = History(timeStamp = at(2024, 1, 5), amount = 1_234_567.89, currency = "EUR")
        val shown = toDisplay(listOf(entry), "ILS", rates, zone).entries.single()
        assertEquals(4_938_271.56, shown.amount, 1e-6)
    }

    @Test
    fun `balance converts each entry at its own date and leaves out unconverted ones`() {
        val entries = listOf(
            History(timeStamp = at(2024, 1, 5), amount = 1000.0, currency = "EUR"),
            History(
                timeStamp = at(2024, 1, 8),
                amount = 100.0,
                currency = "ILS",
                isDonation = true
            ),
            History(timeStamp = at(2024, 1, 8), amount = 999.0, currency = "GBP")
        )
        val shown = toDisplay(entries, "ILS", rates, zone)
        assertEquals(400.0 - 100.0, maserBalance(shown, null, "ILS", rates), 0.001)
    }

    @Test
    fun `balance includes the opening adjustment, converted`() {
        val shown = toDisplay(emptyList(), "ILS", rates, zone)
        val adjustment = BalanceAdjustment(10.0, "EUR", day(2024, 1, 8))
        assertEquals(42.0, maserBalance(shown, adjustment, "ILS", rates), 0.001)
    }

    @Test
    fun `making amounts exact doesn't change the balance`() {
        // Two years of pay and donations, as typed.
        val typed = (0..<24).flatMap { month ->
            listOf(9_876.54 + month * 11.11, -180.0, -(33.35 + month), -(412.9 + month * 0.37))
        }
        val before = typed.sumOf {
            val stored = abs(it).toFloat()
            (if (it < 0) -stored else stored * (10F / 100F)).toDouble()
        }
        val entries = typed.map {
            val upgraded = abs(it).toFloat().toDouble().withoutFloatNoise()
            History(amount = upgraded, isDonation = it < 0)
        }
        val after = maserBalance(DisplayHistory(entries, 0), null, "ILS", RateTable.EMPTY)
        assertEquals(before, after, 0.005)
        assertEquals(typed.sumOf { if (it < 0) it else it / 10 }, after, 1e-9)
    }

    @Test
    fun `opening adjustment is the gap between the old total and the entries`() {
        val entries = listOf(
            History(amount = 1000.0),
            History(amount = 30.0, isDonation = true)
        )
        assertNull(openingAdjustment(70F, entries))
        assertEquals(5.0, openingAdjustment(75F, entries)!!, 0.001)
        assertNull(openingAdjustment(null, entries))
    }
}
