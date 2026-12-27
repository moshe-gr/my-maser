package com.example.mymaser.currency

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ConversionTest {

    private fun day(year: Int, month: Int, dayOfMonth: Int) =
        LocalDate.of(year, month, dayOfMonth).toEpochDay()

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
    fun `same currency needs no rate`() {
        assertEquals(10.0, RateTable.EMPTY.convert(10.0, "ILS", "ILS", 0)!!, 0.0001)
    }

    @Test
    fun `euro is the base`() {
        assertEquals(40.0, rates.convert(10.0, "EUR", "ILS", day(2024, 1, 5))!!, 0.0001)
        assertEquals(2.5, rates.convert(10.0, "ILS", "EUR", day(2024, 1, 5))!!, 0.0001)
    }

    @Test
    fun `cross rates go through the euro`() {
        assertEquals(1.1 / 4.0 * 100, rates.convert(100.0, "ILS", "USD", day(2024, 1, 5))!!, 0.0001)
    }

    @Test
    fun `weekends use the last business day before`() {
        assertEquals(40.0, rates.convert(10.0, "EUR", "ILS", day(2024, 1, 7))!!, 0.0001)
        assertEquals(42.0, rates.convert(10.0, "EUR", "ILS", day(2024, 1, 8))!!, 0.0001)
    }

    @Test
    fun `missing or too early rates give null`() {
        assertNull(rates.convert(10.0, "GBP", "ILS", day(2024, 1, 5)))
        assertNull(rates.convert(10.0, "USD", "ILS", day(2024, 1, 4)))
    }

    @Test
    fun `parses a date range response`() {
        val json = """
            {"amount":1.0,"base":"EUR","start_date":"2024-01-05","end_date":"2024-01-08",
             "rates":{"2024-01-05":{"ILS":4.0,"USD":1.1},"2024-01-08":{"ILS":4.2}}}
        """.trimIndent()
        val parsed = parseRates(json).sortedWith(compareBy({ it.epochDay }, { it.currency }))
        assertEquals(
            listOf(
                ExchangeRate(day(2024, 1, 5), "ILS", 4.0),
                ExchangeRate(day(2024, 1, 5), "USD", 1.1),
                ExchangeRate(day(2024, 1, 8), "ILS", 4.2)
            ),
            parsed
        )
    }

    @Test
    fun `parses a single day response`() {
        val json = """{"amount":1.0,"base":"EUR","date":"2024-03-15","rates":{"USD":1.09}}"""
        assertEquals(listOf(ExchangeRate(day(2024, 3, 15), "USD", 1.09)), parseRates(json))
    }
}
