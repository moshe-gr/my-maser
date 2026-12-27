package com.example.mymaser.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Amounts used to be Floats. What they were kept as has to become what was typed again. */
class ExactAmountTest {

    @Test
    fun `an amount kept as a Float becomes what was typed`() {
        val typed = listOf("19.99", "0.1", "0.01", "4321.09", "99999.99", "250000.55", "1.005") +
            listOf("0.12345", "33.333", "1234.567")
        typed.forEach {
            assertEquals(it, it.toDouble(), it.toFloat().toDouble().withoutFloatNoise(), 0.0)
        }
        // Every amount up to a thousand, and some with as many digits as a Float has.
        (1..100_000).forEach { cents ->
            assertEquals(cents / 100.0, (cents / 100f).toExact(), 0.0)
            val large = (9_000_000 + cents) / 100.0
            assertEquals(large, large.toFloat().toExact(), 0.0)
        }
    }

    @Test
    fun `an amount too large for a Float keeps the agora it was shown with`() {
        assertEquals(1234567.875, 1234567.89f.toDouble(), 0.0)
        assertEquals(1234567.88, 1234567.89f.toExact(), 0.0)
    }

    @Test
    fun `whole and exact amounts stay as they are`() {
        listOf(0.0, 1.0, 12000.0, 0.5, 1234.25, 16777216.0, 3e30).forEach {
            assertEquals(it, it.withoutFloatNoise(), 0.0)
        }
        listOf(19.99, 1234567.89, 250000.55, 0.1 + 0.2).forEach {
            assertEquals(it, it.withoutFloatNoise(), 0.0)
        }
    }

    @Test
    fun `more decimals than the form takes are rounded to what it takes`() {
        assertEquals(0.33333, (1f / 3).toExact(), 0.0)
        assertEquals("0.33333", formatAmountInput(1.0 / 3))
    }

    @Test
    fun `the form shows an amount in full`() {
        val shown = listOf("0", "0.00001", "19.99", "100", "250000.55", "12000000", "999999999999")
        shown.forEach { assertEquals(it, formatAmountInput(it.toDouble())) }
        assertEquals("0.3", formatAmountInput(0.1 + 0.2))
    }

    @Test
    fun `an amount the form can't hold isn't usable`() {
        listOf(0.00001, 0.01, 19.99, 999_999_999_999.99).forEach { assertTrue(isUsableAmount(it)) }
        listOf(0.0, -1.0, 1e-50, 1e12, 1e100, Double.POSITIVE_INFINITY, Double.NaN)
            .forEach { assertFalse(isUsableAmount(it)) }
    }

    @Test
    fun `what Gemini added up is the amount it stands for`() {
        assertEquals(300.3, usableAmount(100.1 + 200.2)!!, 0.0)
        listOf(0.00001, 19.99, 1_234_567.89, 999_999_999_999.99)
            .forEach { assertEquals(it, usableAmount(it)!!, 0.0) }
        listOf(0.0, -5.0, 1e-50, 999_999_999_999.999999, 1e300, Double.NaN)
            .plus(Double.POSITIVE_INFINITY)
            .forEach { assertNull(usableAmount(it)) }
    }

    @Test
    fun `half a cent is rounded up, also when it comes out a hair less`() {
        fun cents(amount: Double) = amount.roundedToCents().toPlainString()
        assertEquals("0.62", cents(4.10 * 15 / 100))
        assertEquals("0.61", cents(0.6149))
        assertEquals("1234567.89", cents(1_234_567.89))
        // The sign of a balance goes with the amount shown.
        assertEquals("0.01" to 1, cents(0.005) to 0.005.roundedToCents().signum())
        assertEquals("-0.01" to -1, cents(-0.005) to (-0.005).roundedToCents().signum())
        assertEquals("0.00" to 0, cents(-0.0049) to (-0.0049).roundedToCents().signum())
    }

    @Test
    fun `an amount is known by what a Float kept of it`() {
        listOf(19.99, 250_000.57, 1_234_567.89, 16_777_217.0).forEach {
            assertTrue(isSameAmount(it, it.toFloat().toExact()))
        }
        assertEquals(250_000.56, 250_000.57f.toExact(), 0.0)
        assertFalse(isSameAmount(19.99, 20.0))
        assertFalse(isSameAmount(99_999.98, 99_999.99))
        assertFalse(isSameAmount(250_000.57, 250_000.67))
    }
}
