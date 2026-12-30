package com.example.mymaser.finance

import com.example.mymaser.finance.data.BalancePoint
import com.example.mymaser.finance.data.Holding
import com.example.mymaser.finance.data.HoldingKind
import com.example.mymaser.finance.data.LoanDetails
import com.example.mymaser.finance.data.LoanPayment
import com.example.mymaser.finance.data.LoanPlan
import com.example.mymaser.finance.data.LoanTerms
import com.example.mymaser.finance.domain.LoanOutlook
import com.example.mymaser.finance.domain.LoanSchedule
import com.example.mymaser.finance.domain.NextPayment
import com.example.mymaser.finance.domain.Plans
import com.example.mymaser.finance.domain.equalPayments
import com.example.mymaser.finance.domain.loanOutlooks
import com.example.mymaser.finance.domain.nextPayment
import com.example.mymaser.finance.domain.nextPayments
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

/** Each payment's interest may be rounded otherwise. */
private const val ROUNDED = 12.0

class LoanOutlookTest {

    private fun outlook(
        balance: BalancePoint,
        terms: LoanTerms? = null,
        schedule: LoanSchedule? = null,
        details: LoanDetails? = null,
        currency: String = "ILS",
        kind: HoldingKind = HoldingKind.Loan,
        today: LocalDate = TODAY
    ): LoanOutlook {
        val holding = Holding(balance.holdingId, kind, "Loan", currency)
        val worth = worthOf(
            emptyList(),
            emptyList(),
            listOf(holding),
            listOf(balance),
            today,
            listOfNotNull(schedule)
        )
        return loanOutlooks(
            Plans(
                worth = worth,
                loanTerms = listOfNotNull(terms),
                schedules = listOfNotNull(schedule),
                loanDetails = listOfNotNull(details)
            ),
            today
        ).single()
    }

    private fun scheduled(id: Long = 1, isCalculated: Boolean = true, isLinked: Boolean = false) =
        schedule(id, isCalculated, isLinked).let {
            val day = LocalDate.of(2026, 6, 20)
            outlook(BalancePoint(id, day, it.balanceOn(day)), schedule = it)
        }

    /** The loan of [schedule] on [today], owing what the schedule says. */
    private fun followed(
        schedule: LoanSchedule,
        today: LocalDate = TODAY,
        terms: LoanTerms? = null,
        details: LoanDetails? = null
    ) = outlook(
        BalancePoint(schedule.plan.holdingId, today, schedule.balanceOn(today)),
        terms,
        schedule,
        details,
        today = today
    )

    /** A printed schedule of [rows], each with its payment, interest and what's left. */
    private fun printed(opening: Long, vararg rows: LongArray, step: Int = 1) = LoanSchedule(
        LoanPlan(1, opening, isCalculated = false, isLinked = false),
        rows.mapIndexed { index, [payment, interest, balance] ->
            val day = LocalDate.of(2027, 1, 10).plusMonths(index.toLong() * step)
            LoanPayment(1, day, payment, interest, balance)
        }
    )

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
        // Worked out apart from the app, at exactly 1% a month.
        assertEquals(167_835.0, faster.interestSaved.toDouble(), ROUNDED)
        val whole = loan.payingMore(100_000_000)!!
        assertEquals(LocalDate.of(2027, 1, 10) to 11, whole.lastDay to whole.monthsSaved)
        assertEquals(297_679.0, whole.interestSaved.toDouble(), ROUNDED)
        val little = loan.payingMore(100_000)!!
        assertEquals(LocalDate.of(2027, 10, 10) to 2, little.lastDay to little.monthsSaved)
        assertEquals(60_157.0, little.interestSaved.toDouble(), ROUNDED)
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

    @Test
    fun `loans paid on one day are paid together, and not without one that can't be converted`() {
        val both = listOf(scheduled(1), scheduled(2))
        val next = checkNotNull(both.first().next)
        assertEquals(
            NextPayment(next.day, next.payment * 2),
            nextPayment(both, TODAY) { amount, _, _ -> amount }
        )
        assertNull(nextPayment(both, TODAY) { _, _, _ -> null })
        assertNull(nextPayment(emptyList(), TODAY) { amount, _, _ -> amount })
    }

    @Test
    fun `interest of this year is only what was paid in it by today`() {
        val today = LocalDate.of(2027, 6, 15)
        val payments = schedule(1).payments
        // Printed, it began the year before, so all of this year is in it too.
        listOf(true, false).forEach { isCalculated ->
            val loan = followed(schedule(1, isCalculated), today)
            assertEquals(254_385L, loan.interestThisYear)
            assertEquals(payments.subList(12, 18).sumOf { it.interest }, loan.interestThisYear)
        }
    }

    @Test
    fun `each year has its own payments and what's left at its end`() {
        val [first, second] = followed(schedule(1), LocalDate.of(2026, 6, 15)).years()
        assertEquals(
            listOf(2026L, 6L, 2_824_410L, 403_330L, 5_298_153L),
            listOf(first.year, first.payments, first.paid, first.interest, first.balance)
                .map { it.toLong() }
        )
        assertEquals(
            listOf(2027L, 12L, 5_648_814L, 350_661L, 0L),
            listOf(second.year, second.payments, second.paid, second.interest, second.balance)
                .map { it.toLong() }
        )
        assertEquals(
            listOf(2_824_410L - 403_330L, 5_298_153L),
            listOf(first.principal, second.principal)
        )
    }

    /** 1% a month, and 50.00 of insurance in each payment. */
    private val insured = printed(
        300_000,
        longArrayOf(108_000, 3_000, 200_000),
        longArrayOf(107_000, 2_000, 100_000),
        longArrayOf(106_000, 1_000, 0)
    )

    @Test
    fun `insurance in a payment isn't paid off the loan`() {
        val loan = followed(insured)
        val year = loan.years().single()
        assertEquals(300_000L to 6_000L, year.principal to year.interest)
        // 1,030 and 1,000 more take 2,000 off; then 1,000 and its interest are left.
        val faster = loan.payingMore(100_000)!!
        assertEquals(LocalDate.of(2027, 2, 10) to 1, faster.lastDay to faster.monthsSaved)
        assertEquals(2_000L, faster.interestSaved)
    }

    @Test
    fun `paying more during a grace period takes it all off the loan`() {
        val grace = printed(
            300_000,
            longArrayOf(3_000, 3_000, 300_000),
            longArrayOf(103_000, 3_000, 200_000),
            longArrayOf(102_000, 2_000, 100_000),
            longArrayOf(101_000, 1_000, 0)
        )
        // 3,000 and 2,000 of interest in place of 9,000.
        val faster = followed(grace).payingMore(100_000)!!
        assertEquals(LocalDate.of(2027, 2, 10) to 2, faster.lastDay to faster.monthsSaved)
        assertEquals(4_000L, faster.interestSaved)
    }

    @Test
    fun `payments that go down are compared as they are`() {
        // 1,000 off the loan each month for ten years, and 1% of what's left.
        val rows = Array(120) { index ->
            val interest = (120 - index) * 1_000L
            longArrayOf(100_000 + interest, interest, (119 - index) * 100_000L)
        }
        val faster = followed(printed(12_000_000, *rows)).payingMore(50_000)!!
        assertEquals(50, faster.monthsSaved)
        assertEquals(2_808_809.0, faster.interestSaved.toDouble(), 120.0)
    }

    @Test
    fun `payments once a quarter aren't once a month`() {
        // 1.5% a quarter.
        val rows = equalPayments(10_000_000, 24, 18_000, TODAY).orEmpty()
            .map { longArrayOf(it.payment, it.interest, it.balance) }
        val loan = followed(printed(10_000_000, *rows.toTypedArray(), step = 3))
        assertEquals(499_241L, loan.next?.payment)
        val sum = totalOf(listOf(loan), TODAY) { amount, _, _ -> amount }
        assertEquals(166_414.0, sum.monthly.toDouble(), 1.0)
        val faster = loan.payingMore(50_000)!!
        assertEquals(LocalDate.of(2032, 4, 10) to 6, faster.lastDay to faster.monthsSaved)
        assertEquals(213_903.0, faster.interestSaved.toDouble(), ROUNDED)
    }

    @Test
    fun `monthly terms don't go on from payments once a quarter`() {
        val rows = equalPayments(10_000_000, 24, 18_000, TODAY).orEmpty().take(4)
            .map { longArrayOf(it.payment, it.interest, it.balance) }
        val quarterly = printed(10_000_000, *rows.toTypedArray(), step = 3)
        val terms = LoanTerms(1, 200_000, 6_000)
        val loan = followed(quarterly, terms = terms)
        assertEquals(4, loan.ahead.size)
        assertFalse(loan.isWhole || loan.isMonthly || loan.neverEnds)
        assertNull(loan.interestLeft)
        assertNull(loan.payingMore(50_000))
        assertEquals(166_414.0, loan.monthly!!.toDouble(), 1.0)
        // Once they've passed nothing is known of what's next.
        assertNull(followed(quarterly, LocalDate.of(2028, 1, 1), terms).next)
    }

    @Test
    fun `a schedule that lacks payments in between isn't all there is to pay`() {
        val all = insured.payments
        val lacking = LoanSchedule(insured.plan, listOf(all[0], all[2]))
        val loan = followed(lacking)
        assertTrue(loan.hasGap)
        assertFalse(loan.isWhole)
        assertNull(loan.interestLeft)
        assertNull(loan.payingMore(100_000))
        // Its end is still known.
        assertEquals(all[2].day, loan.lastDay)
        // Among more payments the days tell it, also when little was paid off.
        val whole = schedule(1, isCalculated = false)
        assertFalse(followed(whole).hasGap)
        val gap = LoanSchedule(whole.plan, whole.payments.filterIndexed { at, _ -> at != 14 })
        assertTrue(followed(gap).hasGap)
        assertNull(followed(gap, LocalDate.of(2027, 6, 15)).interestThisYear)
        // One that was before today changes nothing of what's ahead.
        assertFalse(followed(gap, LocalDate.of(2027, 6, 15)).hasGap)
    }

    @Test
    fun `interest of this year is known when only another year lacks a payment`() {
        val today = LocalDate.of(2027, 1, 15)
        val whole = schedule(1, isCalculated = false)

        fun interest(missing: Int, on: LocalDate = today) = followed(
            LoanSchedule(whole.plan, whole.payments.filterIndexed { at, _ -> at != missing }),
            on
        ).interestThisYear
        // That of December, and then that of January.
        assertEquals(whole.payments[12].interest, interest(missing = 11))
        assertNull(interest(missing = 12, on = LocalDate.of(2027, 2, 15)))
        assertNull(interest(missing = 12))
    }

    @Test
    fun `a payment of interest alone is missed too, however few there are`() {
        val rows = printed(
            300_000,
            longArrayOf(3_000, 3_000, 300_000),
            longArrayOf(3_000, 3_000, 300_000),
            longArrayOf(153_000, 3_000, 150_000),
            longArrayOf(151_500, 1_500, 0)
        )

        fun without(vararg missing: Int) = LoanSchedule(
            rows.plan,
            rows.payments.filterIndexed { at, _ -> at !in missing }
        )
        assertEquals(10_500L, followed(rows).interestLeft)
        listOf(without(1), without(1, 3), without(0, 2)).forEach {
            assertEquals(1, it.monthsApart)
            assertTrue(followed(it).hasGap)
            assertNull(followed(it).interestLeft)
        }
        // Every other month for sure, and once a quarter with only two left.
        val everyOther = printed(
            300_000,
            longArrayOf(103_000, 3_000, 200_000),
            longArrayOf(102_000, 2_000, 100_000),
            longArrayOf(101_000, 1_000, 0),
            step = 2
        )
        assertEquals(2, everyOther.monthsApart)
        assertEquals(6_000L, followed(everyOther).interestLeft)
        val quarterly = printed(
            200_000,
            longArrayOf(102_000, 2_000, 100_000),
            longArrayOf(101_000, 1_000, 0),
            step = 3
        )
        assertEquals(3, quarterly.monthsApart)
        assertEquals(3_000L, followed(quarterly).interestLeft)
    }

    @Test
    fun `every other payment missing is told by what's owed`() {
        val whole = schedule(1, isCalculated = false)
        val today = LocalDate.of(2027, 6, 15)
        val lacking =
            LoanSchedule(whole.plan, whole.payments.filterIndexed { at, _ -> at % 2 == 0 })
        // By its days alone it's paid every other month.
        assertEquals(2, lacking.monthsApart)
        val loan = followed(lacking, today)
        assertTrue(loan.hasGap)
        assertNull(loan.interestLeft)
        assertNull(loan.interestThisYear)
        // A few agorot more than was paid are only rounding.
        val rounded = printed(
            300_000,
            longArrayOf(101_000, 1_000, 200_000),
            longArrayOf(101_000, 1_000, 99_999),
            longArrayOf(101_000, 1_000, 0)
        )
        assertEquals(3_000L, followed(rounded).interestLeft)
    }

    @Test
    fun `of two steps as common the shorter one tells what's missing`() {
        val rows = printed(
            300_000,
            longArrayOf(3_000, 3_000, 300_000),
            longArrayOf(3_000, 3_000, 300_000),
            longArrayOf(3_000, 3_000, 300_000),
            longArrayOf(153_000, 3_000, 150_000),
            longArrayOf(153_000, 3_000, 0)
        )
        val lacking =
            LoanSchedule(rows.plan, rows.payments.filterIndexed { at, _ -> at !in 1..2 })
        assertEquals(1, lacking.monthsApart)
        assertTrue(followed(lacking).hasGap)
    }

    @Test(timeout = 5_000)
    fun `a last payment by a misread number, millions of years ahead, takes no time`() {
        val whole = schedule(1, isCalculated = false)
        val last = whole.payments.last()
        val far = last.copy(day = whole.payments.first().day.plusMonths(2_000_000_000))
        val lacking = LoanSchedule(whole.plan, whole.payments.dropLast(1) + far)
        val loan = followed(lacking, LocalDate.of(2027, 6, 15))
        assertTrue(loan.hasGap)
        assertEquals(254_385L, loan.interestThisYear)
        // The one of December is missing.
        assertNull(followed(lacking, LocalDate.of(2027, 12, 31)).interestThisYear)
    }

    @Test
    fun `a loan said to be linked beside its schedule is an estimate too`() {
        val plan = schedule(1, isCalculated = false)
        assertFalse(followed(plan).isEstimate)
        val linked = followed(plan, details = LoanDetails(1, isLinked = true))
        assertTrue(linked.isLinked && linked.isEstimate)
    }

    /** The first pages of a schedule: 14 of its 24 payments. */
    private val cut = schedule(1, isCalculated = false).let {
        it.copy(payments = it.payments.take(14))
    }

    @Test
    fun `a schedule that stops while a balance is owed isn't the end of the loan`() {
        val last = TODAY.plusYears(3)
        val loan = followed(cut, details = LoanDetails(1, lastDay = last))
        assertEquals(cut.payments.drop(12), loan.ahead)
        assertNull(loan.interestLeft)
        assertEquals(last, loan.lastDay)
        // All that's known of it is printed.
        assertFalse(loan.isEstimate)
        assertNull(followed(cut).lastDay)
        assertNull(loan.payingMore(100_000))
    }

    @Test
    fun `after the last payment of a schedule that was cut the terms go on`() {
        val whole = schedule(1).payments
        val terms = LoanTerms(1, whole.first().payment, 12_000)
        listOf(TODAY to 12, LocalDate.of(2027, 6, 20) to 6).forEach { [today, left] ->
            val loan = followed(cut, today, terms)
            assertEquals(left, loan.ahead.size)
            assertEquals(whole.last().day, loan.lastDay)
            assertEquals(
                whole.takeLast(left).sumOf { it.interest }.toDouble(),
                checkNotNull(loan.interestLeft).toDouble(),
                ROUNDED
            )
            assertTrue(loan.isEstimate)
        }
    }

    @Test
    fun `loans of other currencies are summed in one, by today's rate`() {
        val one = scheduled(isCalculated = false)
        val dollars = outlook(
            BalancePoint(4, TODAY, 5_000),
            LoanTerms(4, 1_000, 0),
            details = LoanDetails(4, isLinked = true),
            currency = "USD"
        )

        fun sum(vararg loans: LoanOutlook) = totalOf(loans.toList(), TODAY) { amount, from, day ->
            assertEquals(TODAY, day)
            if (from == "USD") amount * 4 else amount
        }
        val both = sum(one, dollars)
        assertEquals(one.owed + 20_000, both.owed)
        assertEquals(checkNotNull(one.next).payment + 4_000, both.monthly)
        assertEquals(one.interestLeft, both.interestLeft)
        assertEquals(20_000L to 0, both.linked to both.unconverted)
        assertTrue(both.isEstimate)
        assertFalse(sum(one).isEstimate)
    }
}
