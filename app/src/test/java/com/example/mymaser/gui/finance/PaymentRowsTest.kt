package com.example.mymaser.gui.finance

import com.example.mymaser.finance.domain.Payment
import com.example.mymaser.finance.domain.PaymentFilter
import com.example.mymaser.finance.domain.PaymentKind
import com.example.mymaser.finance.domain.TxnOrder
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private val TODAY = LocalDate.of(2026, 12, 15)

class PaymentRowsTest {

    private fun payments(vararg days: String, isEstimate: Boolean = false) =
        days.map(LocalDate::parse).map { day ->
            Payment(
                kind = PaymentKind.Loan,
                holdingId = 1,
                name = "Loan",
                day = day,
                isDayKnown = true,
                isAhead = day > TODAY,
                amount = 1_000,
                currency = "ILS",
                parts = emptyMap(),
                isEstimate = isEstimate
            )
        }

    /** The headings, `|` for today, and the place of each payment among its neighbours. */
    private fun shape(found: List<Payment>, filter: PaymentFilter = PaymentFilter()) =
        rowsOf(found, filter).joinToString(" ") {
            when (it) {
                is PaymentRow.Heading -> "${it.group.year}"
                PaymentRow.Today -> "|"
                is PaymentRow.One -> "${it.index + 1}/${it.count}"
            }
        }

    @Test
    fun `today is between the last that was paid and the first ahead`() {
        val year = payments("2026-11-01", "2026-12-01", "2026-12-20", "2027-01-20")
        assertEquals("2026 1/2 2/2 | 1/1 2027 1/1", shape(year))
        assertEquals("2026 1/1 | 2027 1/1", shape(payments("2026-12-01", "2027-01-01")))
        val newest = PaymentFilter(chosenOrder = TxnOrder.Newest)
        assertEquals("2027 1/1 2026 1/1 | 1/2 2/2", shape(year.asReversed(), newest))
    }

    @Test
    fun `there's no today without both, or when they aren't by time`() {
        assertEquals("2027 1/2 2/2", shape(payments("2027-01-01", "2027-02-01")))
        val largest = PaymentFilter(chosenOrder = TxnOrder.Largest)
        assertEquals("1/2 2/2", shape(payments("2027-01-01", "2026-02-01"), largest))
        assertEquals("", shape(emptyList()))
    }

    @Test
    fun `each says it's an estimate only among ones that aren't`() {
        fun List<Payment>.says() = rowsOf(this, PaymentFilter())
            .filterIsInstance<PaymentRow.One>().any { it.saysEstimate }
        val estimates = payments("2027-01-01", isEstimate = true)
        assertFalse(estimates.says())
        assertTrue((payments("2026-01-01") + estimates).says())
    }
}
