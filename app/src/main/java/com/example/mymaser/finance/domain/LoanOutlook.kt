package com.example.mymaser.finance.domain

import com.example.mymaser.finance.data.Holding
import com.example.mymaser.finance.data.LoanDetails
import com.example.mymaser.finance.data.LoanPayment
import com.example.mymaser.finance.data.LoanTerms
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.roundToLong

/** What's paid in a year: [balance] is what's owed at the end of it. */
data class LoanYear(
    val year: Int,
    val payments: Int,
    val paid: Long,
    /** What goes to the loan itself. */
    val principal: Long,
    val interest: Long,
    val balance: Long
) {
    /** Fees, insurance or what an index added, when a schedule has them in its payments. */
    val other: Long get() = paid - principal - interest
}

/** Where a loan stands today and what's ahead of it, by its schedule or else by its terms. */
data class LoanOutlook(
    val holding: Holding,
    val worth: Worth,
    /** What's owed today, as far as it's known. */
    val owed: Long,
    val yearlyRate: Int?,
    /** What's owed before the first of [ahead], also when [owed] is of an older day. */
    private val before: Long,
    /** The payments after today; empty when they aren't known. */
    val ahead: List<LoanPayment>,
    /** Whether [ahead] goes on until nothing is owed. */
    private val isToEnd: Boolean,
    /** Some of [ahead] are missing from the schedule. */
    val hasGap: Boolean,
    /** From one payment to the next. */
    private val monthsApart: Int,
    /** How many of [ahead], the first ones, a schedule has: of the others the day isn't known. */
    private val printedAhead: Int,
    /** What a schedule worked out here, or one that's bound to change, says is an estimate too. */
    private val isPlanEstimate: Boolean,
    /** The payments up to today by its schedule, but for when it wasn't followed. */
    private val passed: List<SplitPayment>,
    /** There were others too, or may have been, that no schedule tells of. */
    val hasUnknownPast: Boolean,
    /** There may have been others before the first of its schedule, which nothing here tells. */
    val mayLackStart: Boolean,
    /** Up to today; null when it isn't known for all of the year. */
    val interestThisYear: Long?,
    val hasSchedule: Boolean,
    /** What's still owed after the last payment of its schedule, when that isn't the loan's end. */
    val stopsWith: Long?,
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
    /** Whether [ahead] is all there is to pay, and not only what a part of a schedule has. */
    val isWhole: Boolean get() = isToEnd && !hasGap

    /** Whether [ahead] ends where its schedule does, with some of it still owed. */
    val stopsShort: Boolean get() = stopsWith != null && !isToEnd
    val isMonthly: Boolean get() = monthsApart == 1
    val next: LoanPayment? get() = ahead.firstOrNull()

    /** The day of the next payment is one that a schedule has. */
    val isNextDated: Boolean get() = printedAhead > 0

    /** What each payment ahead takes off the loan. */
    private val principals: List<Long> = principalsOf(before, ahead)
    val nextPrincipal: Long? get() = principals.firstOrNull()

    /** As much as [next] is for each month, when it isn't paid every month. */
    val monthly: Long? get() = next?.let { (it.payment.toDouble() / monthsApart).roundToLong() }

    /** Null when they aren't all known. */
    val interestLeft: Long? = ahead.takeIf { isWhole }?.sumOf { it.interest }
    val lastDay: LocalDate? get() = ahead.lastOrNull()?.day?.takeIf { isToEnd } ?: printedLastDay

    /** Of what was borrowed. Null when that isn't known, or an index has it owing more. */
    val paidOff: Long? get() = borrowed?.minus(owed)?.takeIf { it >= 0 && borrowed > 0 }

    /** Whether [payments] has any. */
    val hasPayments: Boolean get() = passed.isNotEmpty() || ahead.isNotEmpty()

    /** All that are known, past and ahead, oldest first. */
    fun payments(): List<Payment> {
        val before = passed.map { payment(it, isAhead = false, isPrinted = true) }
        val after = ahead.zip(principals).mapIndexed { index, [one, principal] ->
            payment(
                SplitPayment(one, principal),
                isAhead = true,
                isPrinted = index < printedAhead
            )
        }
        return before + after
    }

    private fun payment(one: SplitPayment, isAhead: Boolean, isPrinted: Boolean) = Payment(
        kind = PaymentKind.of(holding.kind),
        holdingId = holding.id,
        name = holding.name,
        owner = holding.owner,
        institution = holding.institution,
        mortgage = holding.mortgage,
        day = one.payment.day,
        isDayKnown = isPrinted,
        isAhead = isAhead,
        amount = one.payment.payment,
        currency = holding.currency,
        parts = mapOf(
            PaymentPart.Principal to one.principal,
            PaymentPart.Interest to one.payment.interest,
            PaymentPart.Other to one.payment.payment - one.principal - one.payment.interest
        ).filterValues { it > 0 },
        balance = one.payment.balance,
        isEstimate = isPlanEstimate || !isPrinted
    )

    /** The payments ahead in each year, so only what's left of this one. */
    fun years(): List<LoanYear> = ahead.zip(principals).groupBy { [one, _] -> one.day.year }
        .map { [year, all] ->
            LoanYear(
                year,
                all.size,
                paid = all.sumOf { it.first.payment },
                principal = all.sumOf { it.second },
                interest = all.sumOf { it.first.interest },
                balance = all.last().first.balance
            )
        }

    /**
     * As if [more] is paid with each payment from the next one on, at the interest that's known
     * now. The bank's fee for paying early isn't in it. Null when what's ahead isn't all known.
     */
    fun payingMore(more: Long): PaidFaster? {
        if (more <= 0 || !isWhole || ahead.isEmpty()) return null
        var left = before
        var owed = before
        var interest = 0L

        fun paidOn(day: LocalDate) = PaidFaster(
            day,
            ChronoUnit.MONTHS.between(YearMonth.from(day), YearMonth.from(ahead.last().day))
                .toInt(),
            ahead.sumOf { it.interest } - interest
        )
        ahead.zip(principals).forEach { [one, principal] ->
            // On what's left by then, the same part of it as the payment has.
            val due = if (owed > 0) {
                (left * (one.interest.toDouble() / owed)).roundToLong()
            } else {
                0L
            }
            interest += due
            left -= principal + one.interest + more - due
            if (left <= 0) return paidOn(one.day)
            owed = one.balance
        }
        return paidOn(ahead.last().day)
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
    val stopsWith = followed?.takeIf { it.isCutShort }?.payments?.last()?.balance
    val isCutShort = stopsWith != null
    // They go on from where a schedule stops too.
    val [from, day] = followed?.payments?.lastOrNull()?.let { it.balance to it.day }
        ?: (owed to latest.day)
    // Terms are of a month, so they don't go on from payments that aren't.
    val goesByTerms = followed == null || (isCutShort && followed.monthsApart == 1)
    val byTerms = terms.takeIf { goesByTerms }
        ?.let { paymentsAhead(from, day, it) }
    val printed = followed?.payments.orEmpty()
    val [passed, ahead] = (printed + byTerms.orEmpty()).partition { it.day <= today }
    // Printed on a paper, a schedule may begin long after the loan did.
    val lent = schedule?.plan?.takeIf { it.isCalculated }?.opening
    val isLinked = schedule?.plan?.isLinked == true || details?.isLinked == true
    val paid = schedule?.passedUntil(today, worth).orEmpty()
    val lacksStart = schedule?.lacksStart(details?.borrowed)
    return LoanOutlook(
        holding = holding,
        worth = worth,
        owed = owed,
        yearlyRate = terms?.yearlyRate,
        before = passed.lastOrNull()?.balance ?: followed?.plan?.opening ?: owed,
        ahead = ahead,
        isToEnd = ahead.isNotEmpty() && (!isCutShort || byTerms != null),
        hasGap = followed?.hasGapAfter(today) == true,
        monthsApart = followed?.monthsApart ?: 1,
        printedAhead = printed.count { it.day > today },
        isPlanEstimate = schedule?.plan?.isCalculated == true || isLinked,
        passed = paid,
        hasUnknownPast = schedule == null || schedule.lacksSome(paid, today) || lacksStart == true,
        mayLackStart = schedule != null && lacksStart == null,
        interestThisYear = followed?.interestInYear(today),
        hasSchedule = followed != null,
        stopsWith = stopsWith,
        isLinked = isLinked,
        isEstimate = followed == null || followed.plan.isCalculated || isLinked || byTerms != null,
        borrowed = details?.borrowed ?: lent,
        nextRateDay = details?.nextRateDay?.takeIf { it > today },
        neverEnds = goesByTerms && terms != null && byTerms == null,
        printedLastDay = details?.lastDay?.takeIf { it > today }
    )
}

/** A payment, and what of it is taken off the loan. */
data class SplitPayment(val payment: LoanPayment, val principal: Long)

private fun LoanSchedule.passedUntil(today: LocalDate, worth: Worth): List<SplitPayment> {
    val followed = followedUntil(today, worth.known).toSet()
    // By what's owed before each, so they're split before any is left out.
    return payments.zip(principalsOf(plan.opening, payments), ::SplitPayment)
        .filter { it.payment in followed }
}

/** Whether it was left, or stopped, while there were more payments up to [today] than [paid]. */
private fun LoanSchedule.lacksSome(paid: List<SplitPayment>, today: LocalDate): Boolean {
    val last = payments.lastOrNull() ?: return true
    return payments.count { it.day <= today } > paid.size ||
        (isCutShort && last.day.plusMonths(monthsApart.toLong()) <= today)
}

/**
 * Whether payments were made before its first one, as a paper may begin long after the loan did.
 * Null when what was [borrowed] doesn't tell: an index may have added to it since.
 */
private fun LoanSchedule.lacksStart(borrowed: Long?): Boolean? {
    val first = payments.firstOrNull()?.payment
    if (plan.isCalculated || first == null) return false
    return when {
        borrowed == null -> null
        isStillOwed(borrowed - plan.opening, first) -> true
        isStillOwed(plan.opening - borrowed, first) -> null
        else -> false
    }
}

/**
 * Null for one that begins in the middle of the year, as it may leave out what was paid before, that
 * lacks payments of it, or that stops before [today] while something is still owed.
 */
private fun LoanSchedule.interestInYear(today: LocalDate): Long? {
    val isWhole = (plan.isCalculated || payments.any { it.day.year < today.year }) &&
        (!isCutShort || payments.any { it.day >= today }) && !hasGapInYear(today)
    return if (isWhole) {
        payments.filter { it.day.year == today.year && it.day <= today }.sumOf { it.interest }
    } else {
        null
    }
}

/** Those of [loans] that are paid next, by schedules, as only these know the day. */
fun nextPayments(loans: List<LoanOutlook>): List<LoanOutlook> {
    val dated = loans.filter { it.isNextDated && it.next != null }
    val day = dated.minOfOrNull { it.next?.day ?: LocalDate.MAX }
    return dated.filter { it.next?.day == day }
}

/** What's paid on [day] for all of the loans that are paid then. */
data class NextPayment(val day: LocalDate, val amount: Long)

/**
 * See [nextPayments]; [convert] is as for [totalOf]. Null when none is known, or when one of them
 * can't be converted, as without it it would be too little.
 */
fun nextPayment(
    loans: List<LoanOutlook>,
    today: LocalDate,
    convert: (amount: Long, from: String, day: LocalDate) -> Long?
): NextPayment? {
    val next = nextPayments(loans).mapNotNull { loan -> loan.next?.let { loan to it } }
    val day = next.firstOrNull()?.second?.day ?: return null
    return NextPayment(
        day,
        next.sumOf { [loan, one] ->
            convert(one.payment, loan.holding.currency, today) ?: return null
        }
    )
}

private const val MONTHLY_RATE_PARTS = 100_000.0 * 12

/**
 * The payments that pay off a [balance] owed on [day], once a month from the next month on, as if
 * the rate and the payment never change. Null when they never would:
 * the payment doesn't cover the interest, or it would take longer than any loan is for.
 */
fun paymentsAhead(balance: Long, day: LocalDate, terms: LoanTerms): List<LoanPayment>? {
    var left = balance
    return buildList {
        while (left > 0) {
            val interest = (left * (terms.yearlyRate / MONTHLY_RATE_PARTS)).roundToLong()
            if (terms.payment <= interest || size == MAX_LOAN_PAYMENTS) return null
            val paid = minOf(terms.payment, left + interest)
            left -= paid - interest
            add(LoanPayment(0, day.plusMonths(size + 1L), paid, interest, left))
        }
    }
}

/** What paying more each month comes to. */
data class PaidFaster(val lastDay: LocalDate, val monthsSaved: Int, val interestSaved: Long)

/** What several loans come to, in one currency. */
data class LoansTotal(
    val owed: Long,
    /** What's paid for all of them each month, by the next payment of each. */
    val monthly: Long,
    val interestLeft: Long,
    val lastMonth: YearMonth?,
    val linked: Long,
    /** How many aren't in [monthly] and [interestLeft], as not all of their payments are known. */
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
    val paid = known.filter { it.isWhole }

    fun List<LoanOutlook>.sum(amount: (LoanOutlook) -> Long) = sumOf { it.inSums(amount(it)) ?: 0L }
    return LoansTotal(
        owed = known.sum { it.owed },
        monthly = paid.sum { it.monthly ?: 0L },
        interestLeft = paid.sum { it.interestLeft ?: 0L },
        lastMonth = known.mapNotNull { it.lastDay }.maxOrNull()?.let(YearMonth::from),
        linked = known.filter { it.isLinked }.sum { it.owed },
        withoutPayments = known.size - paid.size,
        unconverted = unknown.size,
        isEstimate = paid.any { it.isEstimate }
    )
}
