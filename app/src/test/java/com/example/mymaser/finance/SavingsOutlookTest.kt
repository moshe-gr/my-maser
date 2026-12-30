package com.example.mymaser.finance

import com.example.mymaser.finance.data.BalancePoint
import com.example.mymaser.finance.data.DepositKind
import com.example.mymaser.finance.data.Holding
import com.example.mymaser.finance.data.HoldingKind
import com.example.mymaser.finance.data.PayDeposit
import com.example.mymaser.finance.data.Payslip
import com.example.mymaser.finance.data.PayslipWithDeposits
import com.example.mymaser.finance.domain.Change
import com.example.mymaser.finance.domain.Deposited
import com.example.mymaser.finance.domain.depositedInYear
import com.example.mymaser.finance.domain.savingOutlooks
import com.example.mymaser.finance.domain.worthOf
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val TODAY = LocalDate.of(2026, 12, 15)

class SavingsOutlookTest {

    private fun savings(kinds: List<HoldingKind>, vararg balances: BalancePoint) = savingOutlooks(
        worthOf(
            emptyList(),
            emptyList(),
            kinds.mapIndexed { index, kind -> Holding(index + 1L, kind, "Fund", "ILS") },
            balances.toList(),
            TODAY
        ),
        TODAY
    )

    @Test
    fun `a fund's change is since the last balance and over a year`() {
        val old = TODAY.minusMonths(14)
        val spring = TODAY.minusMonths(6)
        val fund = savings(
            listOf(HoldingKind.Pension),
            BalancePoint(1, old, 1_000),
            BalancePoint(1, spring, 1_700),
            BalancePoint(1, TODAY, 1_500)
        ).single()
        assertEquals(Change(-200, spring), fund.sinceLast)
        assertEquals(Change(500, old), fund.sinceYear)
        val new = savings(listOf(HoldingKind.Pension), BalancePoint(1, old, 1_000)).single()
        assertNull(new.sinceLast ?: new.sinceYear)
        assertTrue(new.isOld)
    }

    @Test
    fun `one change is told once, and none at all isn't told`() {
        val old = TODAY.minusMonths(14)

        fun changes(before: Long) = savings(
            listOf(HoldingKind.Pension),
            BalancePoint(1, old, before),
            BalancePoint(1, TODAY, 1_500)
        ).single().changes()
        assertEquals(listOf(Change(500, old)), changes(1_000))
        assertEquals(emptyList<Change>(), changes(1_500))
    }

    @Test
    fun `only what's put aside is there, by its kind`() {
        val kinds = listOf(
            HoldingKind.Savings,
            HoldingKind.Loan,
            HoldingKind.Property,
            HoldingKind.Pension
        )
        val balances = List(kinds.size) { BalancePoint(it + 1L, TODAY, 1_000) }
        assertEquals(
            listOf(HoldingKind.Pension, HoldingKind.Savings),
            savings(kinds, *balances.toTypedArray()).map { it.holding.kind }
        )
    }

    @Test
    fun `deposits of the last twelve months are summed for each currency`() {
        fun slip(month: LocalDate, currency: String = "ILS", kind: DepositKind) =
            PayslipWithDeposits(
                Payslip(
                    employer = "Work",
                    month = month,
                    currency = currency,
                    gross = 900,
                    net = 700
                ),
                listOf(PayDeposit(0, 0, kind, "", 10, 20, 5))
            )
        val slips = listOf(
            slip(LocalDate.of(2026, 12, 1), kind = DepositKind.Pension),
            slip(LocalDate.of(2026, 1, 1), kind = DepositKind.Pension),
            slip(LocalDate.of(2025, 12, 1), kind = DepositKind.Pension),
            slip(LocalDate.of(2026, 5, 1), "USD", DepositKind.Pension),
            slip(LocalDate.of(2026, 5, 1), kind = DepositKind.StudyFund)
        )
        assertEquals(
            mapOf("ILS" to Deposited(20, 40, 10), "USD" to Deposited(10, 20, 5)),
            depositedInYear(slips, DepositKind.Pension, TODAY)
        )
        assertEquals(
            setOf("ILS"),
            depositedInYear(slips, DepositKind.StudyFund, TODAY).keys
        )
    }
}
