package com.example.mymaser.finance.domain

import com.example.mymaser.finance.data.BalancePoint
import com.example.mymaser.finance.data.Holding
import com.example.mymaser.finance.data.Statement
import com.example.mymaser.finance.data.Txn
import com.example.mymaser.finance.paper.labelKey
import com.example.mymaser.finance.statement.StatementKind
import java.time.LocalDate
import kotlin.math.abs

/** Whether the bank's statements have a loan's past payment. */
enum class BankSign {
    Found,

    /** Found, but not for the amount it should have been. */
    Different,

    /** Not there, though a statement of the account that pays the loan has those days. */
    Missing,
    NoStatement
}

/** What the bank's statements tell of a payment. */
data class InBank(
    val sign: BankSign,
    /** The line it was paid by, if it was found. */
    val txn: Txn? = null,
    /** The line pays other tracks of the mortgage too. */
    val isTogether: Boolean = false,
    /** There's nothing but the line that tells of the payment. */
    val isOnlySource: Boolean = false
)

/** A bank may take a payment some days later, over a weekend or a holiday, or sooner. */
private const val DAYS_APART = 5L

/** Between two payments of a month there's more than this. */
private const val HALF_MONTH = 15L

/** A payment and what the bank took for it may differ by one part in so many, and not more. */
private const val SMALL_PART = 20

/** A loan's papers may be rounded where the bank isn't. */
private const val ROUNDING = MINOR_PER_UNIT.toLong()

/** Statements that follow each other may have some days without transactions between them. */
private const val QUIET_DAYS = 4L

/** For how long what's wrong with a payment is worth telling without being asked. */
private const val MONTHS_TOLD = 3L

private val LOAN_CATEGORIES = setOf(Category.Loans, Category.Mortgage)

/** Money out of a bank account that may have paid a loan. */
private class Line(val txn: Txn, category: Category?) {
    val amount = -txn.amount

    /** Otherwise nothing tells what it's for. */
    val saysLoan = category in LOAN_CATEGORIES

    /** Whether it's for what should have been paid, and not only for about as much. */
    fun isFor(due: Long) =
        abs(amount - due) <= if (saysLoan) minOf(ROUNDING, due / SMALL_PART) else 0

    fun isAbout(due: Long) = isFor(due) || (saysLoan && abs(amount - due) <= due / SMALL_PART)
}

/** What one line may pay: a payment, or those of all the tracks of a mortgage on one day. */
private class Due(
    /** The places of its payments in the list of all. */
    val at: List<Int>,
    payments: List<Payment>
) {
    val day = payments.first().day
    val currency = payments.first().currency
    val amount = payments.sumOf { it.amount }
}

private class Fit(val due: Due, val line: Line) {
    val isSame = line.isFor(due.amount)
    val difference = if (isSame) 0 else abs(line.amount - due.amount)
    val days = daysBetween(due.day, line.txn.day)
}

private val BEST_FIRST = compareBy<Fit>(
    { !it.isSame },
    { !it.line.saysLoan },
    // For another amount, the largest track alone may seem nearer than the whole mortgage.
    { !it.isSame && it.due.at.size == 1 },
    { it.difference },
    { it.days },
    { -it.due.at.size }
)

/**
 * [payments], of which the past ones of loans have what the bank's statements tell of them, and
 * with those that only the statements tell of: a loan's terms alone say nothing of its past.
 *
 * Nothing of it is stored. A line whose category isn't of a loan is never one, so that's how the
 * user corrects a wrong one.
 */
fun Money.inBank(payments: List<Payment>, plans: Plans, today: LocalDate): List<Payment> {
    val lines = sorted.filter {
        it.kind == StatementKind.Bank && it.counted < 0 &&
            (it.category == null || it.category in LOAN_CATEGORIES)
    }.map { Line(it.txn, it.category) }
    if (lines.isEmpty()) return payments
    val undated = undatedLoans(plans, payments, today)
    val matching = Matching(payments, lines, undated)
    val unused = lines.filterNot(matching::isUsed)
    val checked = matching.checked(statements, unused)
    return (checked + paidByTerms(undated, unused)).sortedBy { it.day }
}

/** How many of those that may each have one of its [choices] can have one, when none is shared. */
private fun mostPaid(choices: List<List<Line>>): Int {
    val takenBy = mutableMapOf<Line, Int>()

    /** Those that have a line already may have to go to another one of theirs. */
    fun find(one: Int, tried: MutableSet<Line>): Boolean = choices[one].any { line ->
        tried.add(line) && (takenBy[line]?.let { find(it, tried) } ?: true).also {
            if (it) takenBy[line] = one
        }
    }
    return choices.indices.count { find(it, mutableSetOf()) }
}

/** Finds which of [lines] paid which of [payments], each of them once. */
private class Matching(
    private val payments: List<Payment>,
    private val lines: List<Line>,
    private val undated: List<UndatedLoan>
) {
    private val found = mutableMapOf<Int, InBank>()

    /** Two loans may have been paid by one line, so nothing can be said of either. */
    private val unsure = mutableSetOf<Int>()
    private val used = mutableSetOf<Line>()

    /** In a month of grace there may be nothing to pay. */
    private val past = payments.indices.filter {
        val payment = payments[it]
        payment.kind.isLoan && !payment.isAhead && payment.amount > 0
    }

    init {
        val linesOn = lines.groupBy { it.txn.day }
        val fits = dues().flatMap { due ->
            (-DAYS_APART..DAYS_APART).flatMap { linesOn[due.day.plusDays(it)].orEmpty() }
                .filter { it.txn.currency == due.currency && it.isAbout(due.amount) }
                .map { Fit(due, it) }
        }
        val ofLine = fits.groupBy { it.line }
        val ofDue = fits.groupBy { it.due }
        fits.sortedWith(BEST_FIRST).forEach { fit ->
            if (!isOpen(fit)) return@forEach
            // Tracks that are paid together don't contend with their own mortgage.
            val others = ofLine.getValue(fit.line).filter {
                isOpen(it) && it.due.at.none(fit.due.at::contains) && it.isSame == fit.isSame
            }
            val rivals = others.filter { it.isAsGoodAs(fit) }.map { it.due }
            // It's exactly what one of those pays, and only about as much as this.
            if (!fit.isSame && undated.any { it.mayHavePaid(fit.line, isSame = true) }) {
                return@forEach
            }
            val ofUndated = undated.filter { it.mayHavePaid(fit.line, fit.isSame) }

            fun choices(due: Due) = ofDue.getValue(due).filter {
                isOpen(it) && it.isSame == fit.isSame && it.line.saysLoan == fit.line.saysLoan
            }.map { it.line }
            val contending = (rivals + fit.due).map(::choices) + ofUndated.map { loan ->
                lines.filter {
                    it !in used && loan.mayHavePaid(it, fit.isSame) &&
                        daysBetween(it.txn.day, fit.line.txn.day) <= HALF_MONTH
                }
            }
            val ofOthers = others.map { choices(it.due) }
            val most = mostPaid(ofOthers + listOf(choices(fit.due)))
            when {
                mostPaid(contending) < contending.size -> {
                    (rivals + fit.due).forEach { unsure += it.at }
                    used += fit.line
                }

                // Taken by this one, it would leave another without the only line it can have.
                1 + mostPaid(ofOthers.map { it - fit.line }) >= most -> settle(fit)
            }
        }
    }

    fun isUsed(line: Line) = line in used

    private fun isOpen(fit: Fit) =
        fit.line !in used && fit.due.at.none { it in found || it in unsure }

    /** Of two amounts that are both a little different, the nearer one proves nothing. */
    private fun Fit.isAsGoodAs(other: Fit) = !other.isSame || days == other.days

    /** A mortgage is often paid by one line for all of its tracks. */
    private fun dues(): List<Due> {
        val together = past.filter { payments[it].mortgage != null }.groupBy {
            val payment = payments[it]
            Triple(labelKey(payment.mortgage.orEmpty()), payment.day, payment.currency)
        }.values.filter { it.size > 1 }
        return (together + past.map(::listOf)).map { at -> Due(at, at.map(payments::get)) }
    }

    private fun settle(fit: Fit) {
        val sign = if (fit.isSame) BankSign.Found else BankSign.Different
        val inBank = InBank(sign, fit.line.txn, isTogether = fit.due.at.size > 1)
        fit.due.at.forEach { found[it] = inBank }
        used += fit.line
    }

    /** All of the payments, with what's known of each. */
    fun checked(statements: List<Statement>, unused: List<Line>): List<Payment> {
        val covered = statements.groupBy { it.accountId }.mapValues { stretches(it.value) }
        val foundOf = found.keys.sortedBy { payments[it].day }.groupBy { payments[it].source }
        val unfound = past.toSet() - found.keys - unsure
        return payments.mapIndexed { index, payment ->
            val inBank = found[index] ?: if (index !in unfound) {
                null
            } else {
                foundOf[payment.source]?.let { signOfUnfound(payment, it, covered, unused) }
                    ?.let(::InBank)
            }
            if (inBank == null) payment else payment.copy(inBank = inBank)
        }
    }

    /**
     * By [others] of the loan, which were found. Before the first of them it may have been paid
     * from another account, so nothing is said.
     */
    private fun signOfUnfound(
        payment: Payment,
        others: List<Int>,
        covered: Map<Long, List<ClosedRange<LocalDate>>>,
        unused: List<Line>
    ): BankSign? {
        val before = others.lastOrNull { payments[it].day < payment.day }
        val account = found.getValue(before ?: others.first()).txn?.accountId
        // It could be some days before the first ones a statement has, or after the last ones.
        val hasDays = covered[account].orEmpty().any {
            payment.day.minusDays(DAYS_APART) in it && payment.day.plusDays(DAYS_APART) in it
        }
        // What was only estimated may have been paid with a very different amount.
        val mayBeAnother = payment.isEstimate && unused.any {
            it.saysLoan && it.txn.currency == payment.currency &&
                daysBetween(it.txn.day, payment.day) <= DAYS_APART
        }
        return when {
            !hasDays -> BankSign.NoStatement
            before == null || mayBeAnother -> null
            else -> BankSign.Missing
        }
    }
}

/**
 * The days that [statements] of one bank account have, without the ones between two that are too
 * far apart: a month's overview may overlook those, but a payment could have been on one.
 */
private fun stretches(statements: List<Statement>): List<ClosedRange<LocalDate>> =
    statements.sortedBy { it.firstDay }.fold(emptyList()) { all, next ->
        val last = all.lastOrNull()
        if (last != null && next.firstDay <= last.endInclusive.plusDays(QUIET_DAYS)) {
            all.dropLast(1) + listOf(last.start..maxOf(last.endInclusive, next.lastDay))
        } else {
            all + listOf(next.firstDay..next.lastDay)
        }
    }

/**
 * A loan that has no schedule to go by, or that left it. No day is known for what it pays, so only
 * a line that says it's of a loan counts.
 */
private class UndatedLoan(
    val holding: Holding,
    private val payment: Long,
    /** The last day its schedule tells of. */
    private val planned: LocalDate?,
    /** What's known to have been owed, oldest first. */
    private val known: List<BalancePoint>
) {
    /** Exactly for what it pays when it [isSame], or else for nearly as much. */
    fun mayHavePaid(line: Line, isSame: Boolean): Boolean {
        val day = line.txn.day
        return line.saysLoan && line.txn.currency == holding.currency &&
            (if (isSame) line.isFor(payment) else line.isAbout(payment)) &&
            (planned == null || day > planned.plusDays(HALF_MONTH)) &&
            // What's paid on the day it's paid off is the last of it.
            known.lastOrNull { it.day < day }?.amount != 0L
    }
}

private fun undatedLoans(
    plans: Plans,
    payments: List<Payment>,
    today: LocalDate
): List<UndatedLoan> {
    val lastPast = payments.filter { !it.isAhead }.groupBy { it.holdingId }
        .mapValues { [_, all] -> all.maxOf { it.day } }
    return loanOutlooks(plans, today).filter { !it.hasSchedule }.mapNotNull { loan ->
        val id = loan.holding.id
        plans.loanTerms.firstOrNull { it.holdingId == id }?.let {
            UndatedLoan(loan.holding, it.payment, lastPast[id], loan.worth.known)
        }
    }
}

/** What the lines that fit only one of [loans] paid of it. */
private fun paidByTerms(loans: List<UndatedLoan>, unused: List<Line>): List<Payment> =
    unused.mapNotNull { line ->
        val loan = loans.filter { it.mayHavePaid(line, isSame = true) }
            .ifEmpty { loans.filter { it.mayHavePaid(line, isSame = false) } }
            .singleOrNull()?.holding ?: return@mapNotNull null
        Payment(
            kind = PaymentKind.of(loan.kind),
            holdingId = loan.id,
            name = loan.name,
            owner = loan.owner,
            institution = loan.institution,
            mortgage = loan.mortgage,
            day = line.txn.day,
            isDayKnown = true,
            isAhead = false,
            amount = line.amount,
            currency = line.txn.currency,
            parts = emptyMap(),
            inBank = InBank(BankSign.Found, line.txn, isOnlySource = true)
        )
    }

/**
 * Whether it's of the last months and wasn't found, or not for the right amount. An estimate is
 * bound to differ from what's paid, so that's nothing to look into.
 */
internal fun Payment.isToCheck(today: LocalDate): Boolean = day > today.minusMonths(MONTHS_TOLD) &&
    (inBank?.sign == BankSign.Missing || (inBank?.sign == BankSign.Different && !isEstimate))

fun toLookInto(payments: List<Payment>, today: LocalDate): List<Payment> =
    payments.filter { it.isToCheck(today) }
