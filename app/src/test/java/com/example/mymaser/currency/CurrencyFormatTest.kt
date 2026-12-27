package com.example.mymaser.currency

import com.example.mymaser.history.History
import com.example.mymaser.history.entriesToCsv
import com.example.mymaser.history.maserDelta
import com.example.mymaser.history.relativeChange
import java.time.ZoneOffset
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CurrencyFormatTest {

    private val locale = Locale.getDefault()

    @Before
    fun useEnglish() = Locale.setDefault(Locale.US)

    @After
    fun restoreLocale() = Locale.setDefault(locale)

    private fun full(amount: Double) = formatNumber(amount, trimWholeDecimals = false)

    private fun trimmed(amount: Double) = formatNumber(amount, trimWholeDecimals = true)

    @Test
    fun `half an agora is rounded up, as in the CSV`() {
        val income = History(name = "Acme", amount = 100.25, maserPercentage = 10F)
        assertEquals("10.03", full(income.maserDelta))
        assertTrue(",10.03," in entriesToCsv(listOf(income), ZoneOffset.UTC))
        assertEquals("-10.03", full(-10.025))
        // 0.6149999999999999 by itself.
        val small = History(name = "Acme", amount = 4.10, maserPercentage = 15F)
        assertEquals("0.62", full(small.maserDelta))
        assertTrue(",0.62," in entriesToCsv(listOf(small), ZoneOffset.UTC))
        assertEquals("0.13", full(0.125))
        assertEquals("1.01", full(1.005))
    }

    @Test
    fun `other amounts are shown as they were`() {
        assertEquals("1,234,567.89", full(1_234_567.89))
        assertEquals("10.02", full(10.0249))
        assertEquals("0.30", full(0.1 + 0.2))
        assertEquals("180.00", full(180.0))
        assertEquals("0.00", full(0.0))
    }

    @Test
    fun `decimals are left out only when there would be none`() {
        assertEquals("180", trimmed(180.0))
        assertEquals("180", trimmed(179.996))
        assertEquals("180", trimmed(180.004))
        assertEquals("10.01", trimmed(10.005))
        assertEquals("10.50", trimmed(10.5))
        assertEquals("1,000", trimmed(1000.0))
        assertEquals("0", trimmed(-0.001))
    }

    @Test
    fun `equal totals have no change, whatever order they were added up in`() {
        val now = 19.99 + 49.90 + 30.10
        val before = 30.10 + 49.90 + 19.99
        assertNotEquals(now, before, 0.0)
        assertEquals("0%", formatPercent(relativeChange(now, before)!!, signed = true))
        assertEquals("0%", formatPercent(relativeChange(before, now)!!, signed = true))
        assertEquals("+25%", formatPercent(0.25, signed = true))
        assertEquals("−25%", formatPercent(-0.25, signed = true))
        assertEquals("25%", formatPercent(0.25))
    }
}
