package com.example.mymaser.gui.finance

import com.example.mymaser.finance.domain.BankSign
import com.example.mymaser.finance.domain.InBank
import com.example.mymaser.finance.domain.Payment
import com.example.mymaser.finance.domain.PaymentKind
import com.example.mymaser.finance.domain.PaymentLabel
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
        assertTrue(options.labels.isEmpty())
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
        // As the latest payslip has it.
        assertEquals(
            mapOf(PaymentLabel.Employer to listOf("Other", "Example Ltd")),
            options.labels.mapValues { it.value.values.toList() }
        )
        assertEquals(listOf(2026, 2025), options.years)
    }

    @Test
    fun `one person is something to choose while some payments are nobody's`() {
        val all = listOf(payment("2026-01-01"), payment("2026-02-01").copy(owner = "Dana"))
        assertEquals(
            mapOf(PaymentLabel.Owner to mapOf("dana" to "Dana")),
            paymentOptions(all, TODAY).labels
        )
        assertTrue(paymentOptions(all.takeLast(1), TODAY).labels.isEmpty())
    }

    @Test
    fun `what the bank tells is to choose from when it isn't the same of all`() {
        fun payment(sign: BankSign?) =
            payment("2026-01-01", kind = PaymentKind.Loan).copy(inBank = sign?.let(::InBank))

        fun signs(vararg all: BankSign?) = paymentOptions(all.map(::payment), TODAY).signs
        assertEquals(
            listOf(BankSign.Found, BankSign.Missing),
            signs(BankSign.Missing, null, BankSign.Found)
        )
        assertEquals(emptyList<BankSign>(), signs(BankSign.Found, BankSign.Found))
        assertEquals(emptyList<BankSign>(), signs(null))
    }

    @Test
    fun `days go up to the last payment, and never end before today`() {
        fun until(vararg days: String) = paymentOptions(days.map { payment(it) }, TODAY).until
        assertEquals(TODAY, until())
        assertEquals(TODAY, until("2026-01-01"))
        assertEquals(LocalDate.of(2028, 1, 1), until("2026-01-01", "2028-01-01"))
    }
}
