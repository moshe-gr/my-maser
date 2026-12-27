package com.example.mymaser.finance.domain

import com.example.mymaser.finance.data.BalancePoint
import com.example.mymaser.finance.data.LoanPayment
import com.example.mymaser.finance.data.LoanPlan
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToLong

/** A bank's own balance and the plan's may differ by some interest, but not by more than this. */
private const val AGREES_WITHIN = 100

/** The [payments] of a loan's [plan], oldest first. */
data class LoanSchedule(val plan: LoanPlan, val payments: List<LoanPayment>) {

    fun balanceOn(day: LocalDate): Long =
        payments.lastOrNull { it.day <= day }?.balance ?: plan.opening

    fun nextAfter(day: LocalDate): LoanPayment? = payments.firstOrNull { it.day > day }

    fun interestAfter(day: LocalDate): Long = payments.filter { it.day > day }.sumOf { it.interest }

    /** Whether the loan was where the plan has it, to within one part in [AGREES_WITHIN]. */
    fun agreesWith(point: BalancePoint): Boolean {
        val planned = balanceOn(point.day)
        return abs(planned - point.amount) <= maxOf(planned, point.amount) / AGREES_WITHIN
    }

    /**
     * Whether the balance still goes by the plan after [known], what it was found to be meanwhile:
     * the last one tells. An index, or paying a part of it early, takes a loan off its plan.
     */
    fun isFollowed(known: List<BalancePoint>): Boolean =
        known.maxByOrNull { it.day }?.let(::agreesWith) ?: true

    /** What the plan says it came to up to [today], but for days when it wasn't followed. */
    fun pointsUntil(today: LocalDate, known: List<BalancePoint>): List<BalancePoint> {
        val inOrder = known.sortedBy { it.day }
        return payments.filter { payment ->
            payment.day <= today &&
                inOrder.lastOrNull { it.day <= payment.day }?.let(::agreesWith) != false
        }.map { BalancePoint(it.holdingId, it.day, it.balance) }
    }
}

fun loanSchedules(plans: List<LoanPlan>, payments: List<LoanPayment>): List<LoanSchedule> {
    val paymentsOf = payments.groupBy { it.holdingId }
    return plans.map { plan ->
        LoanSchedule(plan, paymentsOf[plan.holdingId].orEmpty().sortedBy { it.day })
    }
}

private const val MONTHLY_RATE_PARTS = 100_000.0 * 12

/** No loan is for more, and typing a digit too many mustn't make a list without end. */
const val MAX_LOAN_PAYMENTS = 100 * 12

/** What's paid each month to pay [borrowed] back in [count] equal payments. */
fun equalPayment(borrowed: Long, count: Int, yearlyRate: Int): Long {
    val rate = yearlyRate / MONTHLY_RATE_PARTS
    if (rate == 0.0) return borrowed / count
    return (borrowed * rate / (1 - (1 + rate).pow(-count))).roundToLong()
}

/** What was borrowed when [total] is paid back in [count] equal payments. */
fun borrowedFor(total: Long, count: Int, yearlyRate: Int): Long {
    val rate = yearlyRate / MONTHLY_RATE_PARTS
    if (rate == 0.0) return total
    return (total.toDouble() / count * (1 - (1 + rate).pow(-count)) / rate).roundToLong()
}

/**
 * Monthly payments from [firstDay] on that pay [borrowed] back, the last one with whatever is left
 * by then. Null when [payment] doesn't pay it back in about [count] of them, so one of these is
 * wrong. Of no holding yet.
 */
fun equalPayments(
    borrowed: Long,
    count: Int,
    yearlyRate: Int,
    firstDay: LocalDate,
    payment: Long = equalPayment(borrowed, count, yearlyRate)
): List<LoanPayment>? {
    if (borrowed <= 0 || payment <= 0 || count !in 1..MAX_LOAN_PAYMENTS) return null
    var left = borrowed
    val payments = List(count) { index ->
        val interest = (left * (yearlyRate / MONTHLY_RATE_PARTS)).roundToLong()
        val isLast = index == count - 1
        val paid = if (isLast) left + interest else payment
        if (!isLast && (payment <= interest || payment - interest >= left)) return null
        left -= paid - interest
        LoanPayment(0, firstDay.plusMonths(index.toLong()), paid, interest, left)
    }
    // The rounding of all the others comes to far less than one more payment.
    return payments.takeIf { it.last().payment <= payment * 2 }
}
