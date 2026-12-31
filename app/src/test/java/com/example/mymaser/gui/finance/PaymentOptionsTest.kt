package com.example.mymaser.gui.finance

import com.example.mymaser.finance.domain.Payment
import com.example.mymaser.finance.domain.PaymentKind
import com.example.mymaser.finance.domain.employerKey
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private val TODAY = LocalDate.of(2026, 12, 15)

class PaymentOptionsTest {

    private fun payment(
        day: String,
        name: String = "Fund",
        employer: String? = "Example Ltd",
        kind: PaymentKind = PaymentKind.Pension
    ) = Payment(
        kind = kind,
        name = name,
        employer = employer,
        day = LocalDate.parse(day),
        isDayKnown = false,
        isAhead = false,
        amount = 1_000,
        currency = "ILS",
        parts = emptyMap()
    )

    @Test
    fun `there's nothing to choose of only one`() {
        val options = paymentOptions(listOf(payment("2026-01-01"), payment("2026-02-01")), TODAY)
        assertTrue(options.kinds.isEmpty())
        assertTrue(options.sources.isEmpty())
        assertTrue(options.employers.isEmpty())
    }

    @Test
    fun `kinds, funds and employers are each there once, and the latest year is first`() {
        val payments = listOf(
            payment("2025-01-01", "Study", "Other", PaymentKind.StudyFund),
            payment("2026-01-01", employer = "EXAMPLE LTD"),
            payment("2026-02-01", employer = "Example Ltd")
        )
        val options = paymentOptions(payments, TODAY)
        assertEquals(listOf(PaymentKind.Pension, PaymentKind.StudyFund), options.kinds)
        assertEquals(payments.map { it.source }.toSet(), options.sources.keys)
        assertEquals(payments.map { it.employerKey }.toSet(), options.employers.keys)
        // As the latest payslip has it.
        assertEquals(listOf("Other", "Example Ltd"), options.employers.values.toList())
        assertEquals(listOf(2026, 2025), options.years)
    }

    @Test
    fun `days go up to the last payment, and never end before today`() {
        fun until(vararg days: String) = paymentOptions(days.map { payment(it) }, TODAY).until
        assertEquals(TODAY, until())
        assertEquals(TODAY, until("2026-01-01"))
        assertEquals(LocalDate.of(2028, 1, 1), until("2026-01-01", "2028-01-01"))
    }
}
