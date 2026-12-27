package com.example.mymaser.finance

import com.example.mymaser.finance.data.BalancePoint
import com.example.mymaser.finance.data.LoanPayment
import com.example.mymaser.finance.data.LoanPlan
import com.example.mymaser.finance.domain.LoanSchedule
import com.example.mymaser.finance.domain.borrowedFor
import com.example.mymaser.finance.domain.equalPayment
import com.example.mymaser.finance.domain.equalPayments
import com.example.mymaser.finance.domain.loanSchedules
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val FIRST = LocalDate.of(2026, 1, 31)

class LoanScheduleTest {

    private val schedule = LoanSchedule(
        LoanPlan(1, opening = 400_000, isCalculated = false, isLinked = false),
        List(4) {
            LoanPayment(1, LocalDate.of(2026, 1 + it, 10), 101_000, 1_000, 300_000L - it * 100_000)
        }
    )

    @Test
    fun `equal payments pay a loan off to the last agora`() {
        // By the common formula: 100,000 at 6% a year over 12 months is 8,606.64 a month.
        assertEquals(860_664L, equalPayment(10_000_000, 12, 6_000))
        val payments = equalPayments(10_000_000, 12, 6_000, FIRST)!!
        assertEquals(0L, payments.last().balance)
        assertEquals(50_000L, payments.first().interest)
        assertEquals(10_000_000L, payments.sumOf { it.payment - it.interest })
        // A month without a 31st doesn't move the ones after it.
        assertEquals(
            listOf(LocalDate.of(2026, 2, 28), LocalDate.of(2026, 3, 31)),
            payments.subList(1, 3).map { it.day }
        )
        val long = equalPayments(100_000_000, 360, 4_500, FIRST)!!
        // 1,000,000 at 4.5% over 30 years is 5,066.85 a month.
        assertEquals(506_685L, long.first().payment)
        assertEquals(0L, long.last().balance)
        val free = equalPayments(10_001, 4, 0, FIRST)!!
        assertEquals(listOf(2_500L, 2_500L, 2_500L, 2_501L), free.map { it.payment })
    }

    @Test
    fun `a payment that doesn't fit the rest makes no schedule`() {
        // Printed rounded to a shekel, it still does.
        assertEquals(12, equalPayments(10_000_000, 12, 6_000, FIRST, payment = 860_700)!!.size)
        assertNull(equalPayments(10_000_000, 12, 6_000, FIRST, payment = 50_000))
        assertNull(equalPayments(10_000_000, 12, 6_000, FIRST, payment = 500_000))
        assertNull(equalPayments(10_000_000, 12, 6_000, FIRST, payment = 2_000_000))
        assertNull(equalPayments(10_000_000, 0, 6_000, FIRST))
        assertNull(equalPayments(10_000_000, 1_000_000, 0, FIRST))
    }

    @Test
    fun `what was borrowed is worked out from all that's paid back`() {
        val paidBack = equalPayments(10_000_000, 12, 6_000, FIRST)!!.sumOf { it.payment }
        assertEquals(10_000_000.0, borrowedFor(paidBack, 12, 6_000).toDouble(), 100.0)
        assertEquals(500L, borrowedFor(500, 5, 0))
    }

    @Test
    fun `payments ahead aren't made yet`() {
        val today = LocalDate.of(2026, 2, 10)
        assertEquals(400_000L, schedule.balanceOn(LocalDate.of(2026, 1, 9)))
        assertEquals(200_000L, schedule.balanceOn(today))
        assertEquals(LocalDate.of(2026, 3, 10), schedule.nextAfter(today)?.day)
        assertEquals(2_000L, schedule.interestAfter(today))
        assertEquals(
            listOf(300_000L, 200_000L),
            schedule.pointsUntil(today, emptyList()).map { it.amount }
        )
    }

    @Test
    fun `a balance that's off the plan ends it, until one that's on it again`() {
        val today = LocalDate.of(2026, 4, 10)
        val close = BalancePoint(1, LocalDate.of(2026, 2, 20), 201_500)
        assertTrue(schedule.isFollowed(listOf(close)))
        assertEquals(4, schedule.pointsUntil(today, listOf(close)).size)
        val off = close.copy(amount = 150_000)
        assertFalse(schedule.isFollowed(listOf(off)))
        assertEquals(
            listOf(300_000L, 200_000L),
            schedule.pointsUntil(today, listOf(off)).map { it.amount }
        )
        val again = BalancePoint(1, LocalDate.of(2026, 3, 10), 100_000)
        assertTrue(schedule.isFollowed(listOf(again, off)))
        assertEquals(
            listOf(300_000L, 200_000L, 100_000L, 0L),
            schedule.pointsUntil(today, listOf(again, off)).map { it.amount }
        )
    }

    @Test
    fun `each plan has its own payments, oldest first`() {
        val other = LoanPlan(2, 5, isCalculated = true, isLinked = false)
        val [one, two] =
            loanSchedules(listOf(schedule.plan, other), schedule.payments.asReversed())
        assertEquals(schedule, one)
        assertTrue(two.payments.isEmpty())
    }
}
