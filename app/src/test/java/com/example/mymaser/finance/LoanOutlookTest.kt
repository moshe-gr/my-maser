package com.example.mymaser.finance

import com.example.mymaser.finance.data.BalancePoint
import com.example.mymaser.finance.data.Holding
import com.example.mymaser.finance.data.HoldingKind
import com.example.mymaser.finance.data.LoanDetails
import com.example.mymaser.finance.data.LoanPlan
import com.example.mymaser.finance.data.LoanTerms
import com.example.mymaser.finance.domain.LoanOutlook
import com.example.mymaser.finance.domain.LoanSchedule
import com.example.mymaser.finance.domain.Plans
import com.example.mymaser.finance.domain.equalPayments
import com.example.mymaser.finance.domain.loanOutlooks
import com.example.mymaser.finance.domain.nextPayments
import com.example.mymaser.finance.domain.payingMore
import com.example.mymaser.finance.domain.paymentsAhead
import com.example.mymaser.finance.domain.totalOf
import com.example.mymaser.finance.domain.worthOf
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val TODAY = LocalDate.of(2026, 12, 15)

/** 100,000 over two years at 12%, or 1% a month, of which half was paid. */
private fun schedule(id: Long, isCalculated: Boolean = true, isLinked: Boolean = false) =
    LoanSchedule(
        LoanPlan(id, 10_000_000, isCalculated, isLinked),
        equalPayments(10_000_000, 24, 12_000, LocalDate.of(2026, 1, 10)).orEmpty()
            .map { it.copy(holdingId = id) }
    )

class LoanOutlookTest {

    private fun outlook(
        balance: BalancePoint,
        terms: LoanTerms? = null,
        schedule: LoanSchedule? = null,
        details: LoanDetails? = null,
        currency: String = "ILS",
        kind: HoldingKind = HoldingKind.Loan
    ): LoanOutlook {
        val holding = Holding(balance.holdingId, kind, "Loan", currency)
        val worth = worthOf(
            emptyList(),
            emptyList(),
            listOf(holding),
            listOf(balance),
            TODAY,
            listOfNotNull(schedule)
        )
        return loanOutlooks(
            Plans(
                worth = worth,
                loanTerms = listOfNotNull(terms),
                schedules = listOfNotNull(schedule),
                loanDetails = listOfNotNull(details)
            ),
            TODAY
        ).single()
    }

    private fun scheduled(id: Long = 1, isCalculated: Boolean = true, isLinked: Boolean = false) =
        schedule(id, isCalculated, isLinked).let {
            val day = LocalDate.of(2026, 6, 20)
            outlook(BalancePoint(id, day, it.balanceOn(day)), schedule = it)
        }

    @Test
    fun `a loan ends when its payments cover it and the interest`() {
        fun ahead(balance: Long, payment: Long, rate: Int) =
            paymentsAhead(balance, TODAY, LoanTerms(1, payment, rate))

        fun ends(balance: Long, payment: Long, rate: Int) = ahead(balance, payment, rate)
            ?.let { all -> YearMonth.from(all.last().day) to all.sumOf { it.interest } }
        assertEquals(YearMonth.of(2027, 10) to 0L, ends(100_000, 10_000, rate = 0))
        // The last payment is a smaller one.
        assertEquals(YearMonth.of(2027, 11) to 0L, ends(100_001, 10_000, rate = 0))
        assertEquals(1L, ahead(100_001, 10_000, rate = 0)!!.last().payment)
        // 100,000 at 12% a year is 1% a month: the common formula gives 8,884.88 for a year.
        assertEquals(YearMonth.of(2027, 12) to 661_853L, ends(10_000_000, 888_488, rate = 12_000))
        assertNull(ahead(10_000_000, 100_000, rate = 12_000))
        // Hardly anything over the interest, or a tiny payment, would take over a century.
        assertNull(ahead(10_000_000, 41_700, rate = 5_000))
        assertNull(ahead(1_000_000_000, 10_000, rate = 0))
        assertTrue(ahead(0, 10_000, rate = 0)!!.isEmpty())
    }

    @Test
    fun `a schedule tells what's ahead and what was paid this year`() {
        val payments = schedule(1).payments
        val loan = scheduled()
        assertTrue(loan.hasSchedule)
        assertEquals(payments[11].balance, loan.owed)
        assertEquals(payments.drop(12), loan.ahead)
        assertEquals(payments.take(12).sumOf { it.interest }, loan.interestThisYear)
        assertEquals(payments.drop(12).sumOf { it.interest }, loan.interestLeft)
        assertEquals(10_000_000 - payments[11].balance, loan.paidOff)
        val year = loan.years().single()
        assertEquals(listOf(2027, 12), listOf(year.year, year.payments))
        assertEquals(loan.owed to 0L, year.principal to year.balance)
    }

    @Test
    fun `a printed schedule may have begun before it does`() {
        val loan = scheduled(isCalculated = false)
        assertFalse(loan.isEstimate)
        // It doesn't say what was lent, or what was paid before its first line.
        assertNull(loan.paidOff)
        assertNull(loan.interestThisYear)
        assertTrue(scheduled(isCalculated = false, isLinked = true).isEstimate)
    }

    @Test
    fun `a loan that left its schedule goes by its terms`() {
        val balance = BalancePoint(1, TODAY, 3_000_000)
        val left = outlook(balance, schedule = schedule(1, isLinked = true))
        assertFalse(left.hasSchedule || left.neverEnds)
        assertTrue(left.isLinked && left.ahead.isEmpty())
        val byTerms = outlook(balance, LoanTerms(1, 1_000_000, 0), schedule(1))
        assertEquals(3, byTerms.ahead.size)
        assertTrue(byTerms.isEstimate)
        assertTrue(outlook(balance, LoanTerms(1, 10, 12_000)).neverEnds)
        // One that should have ended by now isn't one that never does.
        val old = BalancePoint(1, TODAY.minusYears(1), 3_000_000)
        val ended = outlook(old, LoanTerms(1, 1_000_000, 0))
        assertTrue(ended.ahead.isEmpty() && !ended.neverEnds)
    }

    @Test
    fun `what the paper says is kept only while it's still ahead`() {
        val balance = BalancePoint(1, TODAY, 3_000_000)
        val day = TODAY.plusYears(3)
        val details = LoanDetails(1, 4_000_000, lastDay = day, nextRateDay = day, isLinked = true)
        val loan = outlook(balance, details = details)
        assertEquals(1_000_000L, loan.paidOff)
        assertEquals(listOf(day, day), listOf(loan.lastDay, loan.nextRateDay))
        assertTrue(loan.isLinked)
        val passed = outlook(balance, details = LoanDetails(1, 2_000_000, TODAY, TODAY))
        assertNull(passed.lastDay ?: passed.nextRateDay)
        // An index may have it owing more than was lent.
        assertNull(passed.paidOff)
    }

    @Test
    fun `paying more ends it sooner and saves interest`() {
        val loan = scheduled()
        assertNull(loan.payingMore(0))
        val faster = loan.payingMore(checkNotNull(loan.next).payment)!!
        // Twice the payment: 12 are left, and with less interest it's in 6.
        assertEquals(6, faster.monthsSaved)
        assertEquals(YearMonth.of(2027, 6), YearMonth.from(faster.lastDay))
        assertTrue(faster.interestSaved in 1 until checkNotNull(loan.interestLeft))
        val whole = loan.payingMore(100_000_000)!!
        assertEquals(LocalDate.of(2027, 1, 10) to 11, whole.lastDay to whole.monthsSaved)
        assertNull(outlook(BalancePoint(1, TODAY, 5)).payingMore(5))
    }

    @Test
    fun `a sum says how many it doesn't have all of`() {
        val loans = listOf(
            scheduled(),
            scheduled(2, isLinked = true),
            outlook(BalancePoint(3, TODAY, 500), details = LoanDetails(3, isLinked = true)),
            outlook(BalancePoint(4, TODAY, 700), currency = "USD"),
            // Paid off.
            outlook(BalancePoint(5, TODAY, 0))
        )
        val sum = totalOf(loans, TODAY) { amount, from, _ -> amount.takeIf { from == "ILS" } }
        val one = loans.first()
        assertEquals(one.owed * 2 + 500, sum.owed)
        assertEquals(one.owed + 500, sum.linked)
        assertEquals(checkNotNull(one.next).payment * 2, sum.monthly)
        assertEquals(checkNotNull(one.interestLeft) * 2, sum.interestLeft)
        assertEquals(1 to 1, sum.withoutPayments to sum.unconverted)
        assertEquals(YearMonth.of(2027, 12), sum.lastMonth)
    }

    @Test
    fun `only a schedule knows the day of the next payment`() {
        val byTerms = outlook(BalancePoint(9, TODAY, 5_000), LoanTerms(9, 1_000, 0))
        val [first, second] = listOf(scheduled(1), scheduled(2))
        val later = second.copy(ahead = second.ahead.drop(1))
        assertEquals(listOf(first), nextPayments(listOf(byTerms, later, first)))
        assertTrue(nextPayments(listOf(byTerms)).isEmpty())
    }
}
