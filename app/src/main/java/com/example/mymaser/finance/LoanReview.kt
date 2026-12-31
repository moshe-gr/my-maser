package com.example.mymaser.finance

import com.example.mymaser.finance.data.BalancePoint
import com.example.mymaser.finance.data.DocumentDetail
import com.example.mymaser.finance.data.Holding
import com.example.mymaser.finance.data.HoldingKind
import com.example.mymaser.finance.data.LoanDetails
import com.example.mymaser.finance.data.LoanPayment
import com.example.mymaser.finance.data.LoanPlan
import com.example.mymaser.finance.data.LoanTerms
import com.example.mymaser.finance.data.LoanUpdate
import com.example.mymaser.finance.domain.LoanSchedule
import com.example.mymaser.finance.domain.TermsInput
import com.example.mymaser.finance.domain.borrowedFor
import com.example.mymaser.finance.domain.equalPayment
import com.example.mymaser.finance.domain.equalPayments
import com.example.mymaser.finance.domain.isStillOwed
import com.example.mymaser.finance.domain.minorToTyped
import com.example.mymaser.finance.domain.rateToTyped
import com.example.mymaser.finance.domain.typedToMinor
import com.example.mymaser.finance.domain.typedToRate
import com.example.mymaser.finance.paper.LoanPaperKind
import com.example.mymaser.finance.paper.PrintedSchedule
import com.example.mymaser.finance.paper.ReadLoan
import com.example.mymaser.finance.paper.ReadLoans
import com.example.mymaser.finance.paper.ScheduleCheck
import com.example.mymaser.finance.statement.StatementTable
import java.time.LocalDate
import kotlin.math.abs

/** What a paper means by a total: only what was borrowed, or the interest with it. */
enum class LoanTotal { Borrowed, PaidBack }

/** A loan as it was read from a paper and as the user corrects it: amounts are as they're typed. */
data class LoanDraft(
    val name: String = "",
    val kind: HoldingKind = HoldingKind.Loan,
    val currency: String,
    val lastDigits: String? = null,
    /** The bank, as the paper has it. */
    val institution: String? = null,
    /** The loan it's of, when it's there already. */
    val target: Long? = null,
    /** Of several in a paper, the user may want only some. */
    val isIncluded: Boolean = true,
    val balance: String = "",
    /** The day [balance] is of. */
    val day: LocalDate? = null,
    val payment: String = "",
    val rate: String = "",
    val isLinked: Boolean = false,
    val total: String = "",
    /** Null when the paper doesn't say, so the user has to. */
    val totalIs: LoanTotal? = null,
    val count: String = "",
    /** Of payment number 1, whichever the paper begins with. */
    val firstDay: LocalDate? = null,
    /** What was lent at first, when the paper isn't of the terms, which have it as the [total]. */
    val borrowed: String = "",
    val lastDay: LocalDate? = null,
    val nextRateDay: LocalDate? = null,
    val schedule: PrintedSchedule? = null,
    /** What a bot's document says of it that the app only shows. */
    val more: List<DocumentDetail> = emptyList(),
    /** See [LoanUpdate.said]. */
    val said: Set<String> = emptySet()
) {
    /** A schedule that numbers its payments and doesn't date them. */
    val needsFirstDay: Boolean get() = schedule?.payments?.any { it.day == null } == true

    /** What's still owed after the last payment of its schedule, when that isn't the loan's end. */
    val stopsWith: Long?
        get() = schedule?.payments?.lastOrNull()
            ?.takeIf { isStillOwed(it.balance, it.payment) }?.balance

    /**
     * What it's read by in a [paper] of several loans: a schedule may be there for only some of them,
     * and of the others it says what's owed.
     */
    fun goesBy(paper: LoanPaperKind): LoanPaperKind =
        if (paper == LoanPaperKind.Schedule && schedule == null) LoanPaperKind.Balance else paper

    /** The plan of the payments with what's typed so far, or null while they can't be known. */
    fun plan(paper: LoanPaperKind): LoanSchedule? = when (goesBy(paper)) {
        LoanPaperKind.Balance -> null
        LoanPaperKind.Schedule -> printedPlan()
        LoanPaperKind.Terms -> calculatedPlan()
    }

    /** Whether payments after [today] are missing in between, which those that are here don't tell. */
    fun hasGap(today: LocalDate): Boolean = printedPlan()?.hasGapAfter(today) == true

    private fun printedPlan(): LoanSchedule? {
        val printed = schedule ?: return null
        val payments = printed.payments.map { one ->
            // The paper may begin later than the loan, or lack one that couldn't be read.
            val day = printed.dayOf(one, firstDay)
            LoanPayment(0, day ?: return null, one.payment, one.interest, one.balance)
        }
        return LoanSchedule(
            LoanPlan(0, printed.opening, isCalculated = false, isLinked = isLinked),
            payments
        )
    }

    private fun calculatedPlan(): LoanSchedule? {
        val amount = typedToMinor(total)?.takeIf { it > 0 } ?: return null
        val payments = count.toIntOrNull()?.takeIf { it > 0 } ?: return null
        val yearly = typedToRate(rate) ?: return null
        val start = firstDay ?: return null
        val typed = if (payment.isBlank()) null else typedToMinor(payment) ?: return null
        val borrowed = when (totalIs) {
            LoanTotal.Borrowed -> amount
            LoanTotal.PaidBack -> borrowedFor(amount, payments, yearly)
            null -> return null
        }
        val each = typed ?: equalPayment(borrowed, payments, yearly)
        return equalPayments(borrowed, payments, yearly, start, each)?.let {
            LoanSchedule(LoanPlan(0, borrowed, isCalculated = true, isLinked = isLinked), it)
        }
    }

    /** All of the terms are there, and still don't make a loan that's paid back. */
    val doTermsDisagree: Boolean
        get() = typedToMinor(total) != null && totalIs != null && count.toIntOrNull() != null &&
            typedToRate(rate) != null && firstDay != null &&
            (payment.isBlank() || typedToMinor(payment) != null) && calculatedPlan() == null

    /** What to save, or null while something is missing. [holdings] are those there are. */
    fun toUpdate(paper: LoanPaperKind, holdings: List<Holding>, today: LocalDate): LoanUpdate? {
        val known = holdings.loansIn(currency).firstOrNull { it.id == target }
        if (known == null && name.isBlank()) return null
        val holding = known?.copy(
            lastDigits = lastDigits ?: known.lastDigits,
            institution = known.institution ?: institution
        ) ?: Holding(
            kind = kind,
            name = name.trim(),
            currency = currency,
            lastDigits = lastDigits,
            institution = institution
        )
        val lent = typedToMinor(borrowed)
        // Of the terms it isn't asked for, as their total says it.
        val isAsked = goesBy(paper) != LoanPaperKind.Terms
        if (isAsked && lent == null && borrowed.isNotBlank()) return null
        if (goesBy(paper) == LoanPaperKind.Balance) {
            val point = BalancePoint(0, day ?: return null, typedToMinor(balance) ?: return null)
            // One without the other tells nothing of when it ends, but the balance is still good.
            return LoanUpdate(
                holding,
                point,
                TermsInput(payment, rate).terms,
                details = details(lent, lastDay),
                more = more,
                said = said
            )
        }
        val plan = plan(paper) ?: return null
        // From today on it goes by this paper, whatever was known before.
        return LoanUpdate(
            holding,
            BalancePoint(0, today, plan.balanceOn(today)),
            terms = termsOf(plan, today),
            plan = plan.plan,
            payments = plan.payments,
            details = details(
                if (plan.plan.isCalculated) plan.plan.opening else lent,
                // Of a whole plan it's the day of the last payment.
                lastDay.takeIf { plan.isCutShort }
            ),
            more = more,
            said = said
        )
    }

    /**
     * Its interest, and the payment to go on with once it's past the plan or off it. Terms are of a
     * month, so of a payment for several it's the part of one.
     */
    private fun termsOf(plan: LoanSchedule, today: LocalDate): LoanTerms? {
        val yearly = typedToRate(rate) ?: return null
        return plan.loanPaymentAfter(today)?.let { it / plan.monthsApart }?.takeIf { it > 0 }
            ?.let { LoanTerms(0, it, yearly) }
    }

    private fun details(lent: Long?, lastDay: LocalDate?): LoanDetails? =
        LoanDetails(0, lent?.takeIf { it > 0 }, lastDay, nextRateDay, isLinked)
            .takeUnless { it.isEmpty }
}

/**
 * What [schedule] out of this table says of itself. With pages missing, payments may be too, though
 * those that came go on from each other.
 */
internal fun StatementTable.checkOf(schedule: PrintedSchedule): ScheduleCheck =
    if (schedule.check == ScheduleCheck.AddsUp && (leftOut > 0 || emptyPages.isNotEmpty())) {
        ScheduleCheck.None
    } else {
        schedule.check
    }

/** Those a loan's paper may be of. */
internal fun List<Holding>.loansIn(currency: String): List<Holding> =
    filter { it.kind.isOwed && it.currency == currency }

/**
 * The loan among [holdings] that [draft] is of: the only one with its number, or of several, as the
 * tracks of a mortgage, the one of its name too. Where one of them has no number the name decides.
 */
private fun loanFor(draft: LoanDraft, holdings: List<Holding>): Holding? {
    val loans = holdings.loansIn(draft.currency)
    val numbered = loans.filter { draft.lastDigits != null && it.lastDigits == draft.lastDigits }
    return numbered.singleOrNull { it.name == draft.name } ?: numbered.singleOrNull()
        ?: loans.singleOrNull {
            it.name == draft.name && (it.lastDigits == null || draft.lastDigits == null)
        }
}

/**
 * Each with the one of [holdings] it surely is of, as two tracks can't both be one loan. When each
 * [comesAlone], nothing tells tracks with their mortgage's number apart but their names.
 */
internal fun List<LoanDraft>.matchedWith(
    holdings: List<Holding>,
    comesAlone: Boolean = false
): List<LoanDraft> {
    val found = map { loanFor(it, holdings) }
    return mapIndexed { index, draft ->
        val one = found[index]
        val isByNumber = found.count { it == one } == 1 &&
            !(comesAlone && draft.kind == HoldingKind.Mortgage)
        val isSure = one != null && (one.name == draft.name || isByNumber)
        draft.copy(target = one?.id?.takeIf { isSure })
    }
}

/** One part in so many may be the interest since the last payment, or rounding. */
private const val AGREES_WITHIN = 100

/**
 * Whether its schedule has it owing something else than the paper says, about [day], with or
 * without the interest and fees it has apart. A payment of about then may be in the balance or not.
 */
private fun ReadLoan.isAtOdds(day: LocalDate): Boolean {
    val owed = listOfNotNull(balance ?: return false, principal)
    val payments = schedule?.payments ?: return false
    val days = payments.map { schedule.dayOf(it, firstDay) }
    // Each with the interest until the next payment, which is more when it's for a quarter.
    val left = (listOf(schedule.opening) + payments.map { it.balance })
        .zip(payments.map { it.interest } + 0L)
    val near = if (null in days) {
        left
    } else {
        val paid = days.count { it != null && it <= day }
        left.subList(maxOf(paid - 1, 0), minOf(paid + 2, left.size))
    }
    return near.none { [balance, interest] ->
        owed.any { abs(balance - it) <= maxOf(maxOf(balance, it) / AGREES_WITHIN, interest) }
    }
}

/**
 * These, said to have other balances where a schedule doesn't go by what's owed beside it: it's the
 * schedule that's saved, so the paper's total would say nothing of it. Of [today] unless the paper
 * says its day.
 */
internal fun ReadLoans.comparedOn(today: LocalDate): ReadLoans =
    if (loans.any { it.isAtOdds(day ?: today) }) {
        copy(total = null, hasOtherBalances = true)
    } else {
        this
    }

/** [currency] is for a paper that prints none. */
internal fun ReadLoans.toDrafts(
    currency: String,
    holdings: List<Holding>,
    today: LocalDate
): List<LoanDraft> = loans.map { it.toDraft(this, currency, today) }.matchedWith(holdings)

private fun ReadLoan.toDraft(paper: ReadLoans, currency: String, today: LocalDate): LoanDraft {
    val total = borrowed ?: paidBack ?: total
    return LoanDraft(
        name = listOfNotNull(paper.institution, name).distinct().joinToString(" · "),
        kind = paper.holding,
        currency = paper.currency ?: currency,
        lastDigits = lastDigits,
        institution = paper.institution,
        balance = balance?.let(::minorToTyped).orEmpty(),
        // One to pay it off on a day ahead isn't owed yet.
        day = paper.day?.takeIf { it <= today },
        payment = payment?.let(::minorToTyped).orEmpty(),
        rate = yearlyRate?.let(::rateToTyped).orEmpty(),
        isLinked = isLinked,
        total = total?.let(::minorToTyped).orEmpty(),
        totalIs = when {
            borrowed != null -> LoanTotal.Borrowed
            paidBack != null -> LoanTotal.PaidBack
            else -> null
        },
        count = count?.toString().orEmpty(),
        firstDay = firstDay,
        borrowed = borrowed?.let(::minorToTyped).orEmpty(),
        lastDay = lastDay,
        nextRateDay = nextRateDay,
        schedule = schedule
    )
}
