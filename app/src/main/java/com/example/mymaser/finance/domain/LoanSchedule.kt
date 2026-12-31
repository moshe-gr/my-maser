package com.example.mymaser.finance.domain

import com.example.mymaser.finance.data.BalancePoint
import com.example.mymaser.finance.data.LoanPayment
import com.example.mymaser.finance.data.LoanPlan
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToLong

/** A bank's own balance and the plan's may differ by some interest, but not by more than this. */
private const val AGREES_WITHIN = 100

/** Rounding may leave this part of a payment owed after the last one, and not more. */
private const val LEFT_BY_ROUNDING = 100

private const val LONGEST_MONTH = 31

/** Whether so much is owed after the last [payment] that's printed that more of them have to come. */
fun isStillOwed(balance: Long, payment: Long): Boolean = balance > payment / LEFT_BY_ROUNDING

/**
 * What each of [payments] takes off a loan of [before]. The rest of it is the interest and maybe
 * fees, insurance or what an index added, so it's told by what's owed before and after it.
 */
internal fun principalsOf(before: Long, payments: List<LoanPayment>): List<Long> {
    var owed = before
    return payments.map { one ->
        val principal = minOf(owed - one.balance, one.payment - one.interest).coerceAtLeast(0L)
        owed = one.balance
        principal
    }
}

/** The [payments] of a loan's [plan], oldest first. */
data class LoanSchedule(val plan: LoanPlan, val payments: List<LoanPayment>) {

    /** Its last payments are missing, as when only some of its pages were read. */
    val isCutShort: Boolean
        get() = payments.lastOrNull()?.let { isStillOwed(it.balance, it.payment) } == true

    /**
     * From one payment to the next, as most of them are. Hardly any loan is paid every other month,
     * so when it's so only once a payment is missing there, and of as many the shorter tells.
     */
    val monthsApart: Int by lazy {
        payments.zipWithNext { one, next ->
            ChronoUnit.MONTHS.between(YearMonth.from(one.day), YearMonth.from(next.day)).toInt()
        }.filter { it > 0 }.groupingBy { it }.eachCount()
            .filterNot { [months, times] -> months == 2 && times == 1 }
            .maxWithOrNull(compareBy({ it.value }, { -it.key }))?.key ?: 1
    }

    /**
     * Each two with others missing from between them: they're too far apart, or more came off the
     * loan than was paid.
     */
    private val gaps: List<Pair<LoanPayment, LoanPayment>> by lazy {
        val longest = (monthsApart + 0.5) * LONGEST_MONTH
        payments.zipWithNext().filter { [one, next] ->
            val rounding = next.payment / LEFT_BY_ROUNDING
            ChronoUnit.DAYS.between(one.day, next.day) > longest ||
                one.balance - next.balance > next.payment - next.interest + rounding
        }
    }

    /** Whether some of the payments after [day] are missing, not counting those after the last. */
    fun hasGapAfter(day: LocalDate): Boolean = gaps.any { [_, next] -> next.day > day }

    /** Whether some of those of the year of [today] up to it may be missing. */
    fun hasGapInYear(today: LocalDate): Boolean = gaps.any { [one, next] ->
        val missing = daysBetween(one.day, next.day)
        if (missing.none()) {
            one.day <= today && next.day.year >= today.year
        } else {
            // A misread number may have the next one a million years ahead.
            missing.takeWhile { it <= today }.any { it.year == today.year }
        }
    }

    /** When payments would be between these two, none if there's no room for any. */
    private fun daysBetween(one: LocalDate, next: LocalDate): Sequence<LocalDate> {
        // It may be paid some days sooner or later.
        val last = next.minusDays(monthsApart * LONGEST_MONTH / 2L)
        return generateSequence(1L) { it + 1 }.map { one.plusMonths(it * monthsApart) }
            .takeWhile { it < last }
    }

    /** The next payment after [day], or else the last one, without fees and the like. */
    fun loanPaymentAfter(day: LocalDate): Long? {
        val at = payments.indexOfFirst { it.day > day }.takeIf { it >= 0 } ?: payments.lastIndex
        val principal = principalsOf(plan.opening, payments).getOrNull(at) ?: return null
        return principal + payments[at].interest
    }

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

    /** Those up to [today], but for days when it wasn't followed. */
    fun followedUntil(today: LocalDate, known: List<BalancePoint>): List<LoanPayment> {
        val inOrder = known.sortedBy { it.day }
        return payments.filter { payment ->
            payment.day <= today &&
                inOrder.lastOrNull { it.day <= payment.day }?.let(::agreesWith) != false
        }
    }

    /** What the plan says it came to on each of those days. */
    fun pointsUntil(today: LocalDate, known: List<BalancePoint>): List<BalancePoint> =
        followedUntil(today, known).map { BalancePoint(it.holdingId, it.day, it.balance) }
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
