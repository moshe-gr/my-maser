package com.example.mymaser.finance.domain

import com.example.mymaser.finance.data.Holding
import com.example.mymaser.finance.data.LoanDetails
import com.example.mymaser.finance.data.LoanPayment
import com.example.mymaser.finance.data.LoanTerms
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs
import kotlin.math.roundToLong

/** What's paid in a year: [balance] is what's owed at the end of it. */
data class LoanYear(
    val year: Int,
    val payments: Int,
    val paid: Long,
    val interest: Long,
    val balance: Long
) {
    val principal: Long get() = paid - interest
}

/** Where a loan stands today and what's ahead of it, by its schedule or else by its terms. */
data class LoanOutlook(
    val holding: Holding,
    val worth: Worth,
    /** What's owed today, as far as it's known. */
    val owed: Long,
    val yearlyRate: Int?,
    /** The payments after today; empty when they aren't known. */
    val ahead: List<LoanPayment>,
    /** Up to today; null when it isn't known for all of the year. */
    val interestThisYear: Long?,
    val hasSchedule: Boolean,
    /** Goes by an index or the prime rate. */
    val isLinked: Boolean,
    /** Worked out here, or bound to change, and not what the bank says it will be. */
    val isEstimate: Boolean,
    val borrowed: Long?,
    val nextRateDay: LocalDate?,
    /** Going by its terms, the payment would never pay it off. */
    val neverEnds: Boolean,
    /** What the paper says is the last day, when the payments ahead aren't known. */
    private val printedLastDay: LocalDate?
) {
    val next: LoanPayment? get() = ahead.firstOrNull()

    /** Null when they aren't known. */
    val interestLeft: Long? = ahead.takeIf { it.isNotEmpty() }?.sumOf { it.interest }
    val lastDay: LocalDate? get() = ahead.lastOrNull()?.day ?: printedLastDay

    /** Of what was borrowed. Null when that isn't known, or an index has it owing more. */
    val paidOff: Long? get() = borrowed?.minus(owed)?.takeIf { it >= 0 && borrowed > 0 }

    /** The payments ahead in each year, so only what's left of this one. */
    fun years(): List<LoanYear> = ahead.groupBy { it.day.year }.map { [year, all] ->
        LoanYear(
            year,
            all.size,
            all.sumOf { it.payment },
            all.sumOf { it.interest },
            all.last().balance
        )
    }
}

/** The parts of [worth] that are owed and have been typed in or imported, as they are [today]. */
fun loanOutlooks(plans: Plans, today: LocalDate): List<LoanOutlook> =
    plans.worth.filter { it.holding?.kind?.isOwed == true }.mapNotNull { worth ->
        val holding = worth.holding ?: return@mapNotNull null
        loanOutlook(
            holding,
            worth,
            plans.loanTerms.firstOrNull { it.holdingId == holding.id },
            plans.schedules.firstOrNull { it.plan.holdingId == holding.id },
            plans.loanDetails.firstOrNull { it.holdingId == holding.id },
            today
        )
    }

fun loanOutlook(
    holding: Holding,
    worth: Worth,
    terms: LoanTerms?,
    schedule: LoanSchedule?,
    details: LoanDetails?,
    today: LocalDate
): LoanOutlook {
    // One that was left says nothing of what's ahead.
    val followed = schedule?.takeIf { it.isFollowed(worth.known) }
    val latest = worth.latest
    val owed = abs(latest.amount)
    val byTerms = terms.takeIf { followed == null }?.let { paymentsAhead(owed, latest.day, it) }
    // Printed on a paper, a schedule may begin long after the loan did.
    val lent = schedule?.plan?.takeIf { it.isCalculated }?.opening
    return LoanOutlook(
        holding = holding,
        worth = worth,
        owed = owed,
        yearlyRate = terms?.yearlyRate,
        ahead = followed?.payments?.filter { it.day > today }
            ?: byTerms.orEmpty().filter { it.day > today },
        interestThisYear = followed?.interestInYear(today),
        hasSchedule = followed != null,
        isLinked = schedule?.plan?.isLinked == true || details?.isLinked == true,
        isEstimate = followed == null || followed.plan.isCalculated || followed.plan.isLinked,
        borrowed = details?.borrowed ?: lent,
        nextRateDay = details?.nextRateDay?.takeIf { it > today },
        neverEnds = followed == null && terms != null && byTerms == null,
        printedLastDay = details?.lastDay?.takeIf { it > today }
    )
}

/** Null for one that begins in the middle of the year, as it may leave out what was paid before. */
private fun LoanSchedule.interestInYear(today: LocalDate): Long? {
    val isWhole = plan.isCalculated || payments.any { it.day.year < today.year }
    return if (isWhole) {
        payments.filter { it.day.year == today.year && it.day <= today }.sumOf { it.interest }
    } else {
        null
    }
}

/** Those of [loans] that are paid next, by schedules, as only these know the day. */
fun nextPayments(loans: List<LoanOutlook>): List<LoanOutlook> {
    val dated = loans.filter { it.hasSchedule && it.next != null }
    val day = dated.minOfOrNull { it.next?.day ?: LocalDate.MAX }
    return dated.filter { it.next?.day == day }
}

private const val MONTHLY_RATE_PARTS = 100_000.0 * 12

/**
 * The payments that pay off a [balance] owed on [day], once a month from the next month on, as if
 * the rate and the payment never change. Null when they never would:
 * the payment doesn't cover the interest, or it would take longer than any loan is for.
 */
fun paymentsAhead(balance: Long, day: LocalDate, terms: LoanTerms): List<LoanPayment>? =
    paidOff(balance, terms.payment, terms.yearlyRate / MONTHLY_RATE_PARTS) { index ->
        day.plusMonths(index + 1L)
    }

private fun paidOff(
    balance: Long,
    payment: Long,
    monthlyRate: Double,
    dayOf: (index: Int) -> LocalDate
): List<LoanPayment>? {
    var left = balance
    return buildList {
        while (left > 0) {
            val interest = (left * monthlyRate).roundToLong()
            if (payment <= interest || size == MAX_LOAN_PAYMENTS) return null
            val paid = minOf(payment, left + interest)
            left -= paid - interest
            add(LoanPayment(0, dayOf(size), paid, interest, left))
        }
    }
}

/** What paying more each month comes to. */
data class PaidFaster(val lastDay: LocalDate, val monthsSaved: Int, val interestSaved: Long)

/**
 * As if [more] is paid with each payment from the next one on, at the interest of the next one. The
 * bank's fee for paying early isn't in it. Null when what's ahead isn't known or ends right away.
 */
fun LoanOutlook.payingMore(more: Long): PaidFaster? {
    val next = next ?: return null
    // By then it's this much, also when the last balance that's known is older.
    val left = next.balance + next.payment - next.interest
    if (more <= 0 || left <= 0) return null
    val rate = next.interest.toDouble() / left

    fun pay(payment: Long) = paidOff(left, payment, rate) { next.day.plusMonths(it.toLong()) }
    // Both are worked out in the same way, so nothing but the payment differs.
    val asNow = pay(next.payment) ?: return null
    val faster = pay(next.payment + more) ?: return null
    return PaidFaster(
        faster.last().day,
        asNow.size - faster.size,
        asNow.sumOf { it.interest } - faster.sumOf { it.interest }
    )
}

/** What several loans come to, in one currency. */
data class LoansTotal(
    val owed: Long,
    /** What's paid for all of them each month, by the next payment of each. */
    val monthly: Long,
    val interestLeft: Long,
    val lastMonth: YearMonth?,
    val linked: Long,
    /** How many aren't in [monthly] and [interestLeft], as their payments aren't known. */
    val withoutPayments: Int,
    /** How many are in none of the sums, as there's no exchange rate. */
    val unconverted: Int,
    val isEstimate: Boolean
)

/** [convert] gives an amount of a currency on a day in the one of the sums, or null. */
fun totalOf(
    loans: List<LoanOutlook>,
    today: LocalDate,
    convert: (amount: Long, from: String, day: LocalDate) -> Long?
): LoansTotal {
    fun LoanOutlook.inSums(amount: Long) = convert(amount, holding.currency, today)
    val [known, unknown] = loans.filter { it.owed > 0 }.partition { it.inSums(it.owed) != null }
    val paid = known.filter { it.next != null }

    fun List<LoanOutlook>.sum(amount: (LoanOutlook) -> Long) = sumOf { it.inSums(amount(it)) ?: 0L }
    return LoansTotal(
        owed = known.sum { it.owed },
        monthly = paid.sum { it.next?.payment ?: 0L },
        interestLeft = paid.sum { it.interestLeft ?: 0L },
        lastMonth = known.mapNotNull { it.lastDay }.maxOrNull()?.let(YearMonth::from),
        linked = known.filter { it.isLinked }.sum { it.owed },
        withoutPayments = known.size - paid.size,
        unconverted = unknown.size,
        isEstimate = paid.any { it.isEstimate }
    )
}
