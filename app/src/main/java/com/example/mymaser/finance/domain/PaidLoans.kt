package com.example.mymaser.finance.domain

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
    val matching = Matching(payments, lines)
    val unused = lines.filterNot(matching::isUsed)
    val checked = matching.checked(statements, unused)
    return (checked + paidByTerms(plans, payments, unused, today)).sortedBy { it.day }
}

/** Finds which of [lines] paid which of [payments], each of them once. */
private class Matching(private val payments: List<Payment>, lines: List<Line>) {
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
            val rivals = ofLine.getValue(fit.line).filter {
                isOpen(it) && it.due.at.none(fit.due.at::contains) && it.isAsGoodAs(fit)
            }.map { it.due }
            val dues = rivals + fit.due
            val others = dues.flatMap(ofDue::getValue).filter {
                isOpen(it) && it.isSame == fit.isSame && it.line.saysLoan == fit.line.saysLoan
            }
            if (others.distinctBy { it.line }.size >= dues.size) {
                settle(fit)
            } else {
                dues.forEach { unsure += it.at }
                used += fit.line
            }
        }
    }

    fun isUsed(line: Line) = line in used

    private fun isOpen(fit: Fit) =
        fit.line !in used && fit.due.at.none { it in found || it in unsure }

    /** Of two amounts that are both a little different, the nearer one proves nothing. */
    private fun Fit.isAsGoodAs(other: Fit) = !other.isSame || (isSame && days == other.days)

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
        // It could still come some days after the last ones a statement has.
        val hasDays = covered[account].orEmpty().any {
            payment.day in it && payment.day.plusDays(DAYS_APART) in it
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
 * What was paid for loans that have no schedule to go by, or since they left it. No day is known
 * for these, so only a line that says it's of a loan counts, and only when it fits one of them.
 */
private fun paidByTerms(
    plans: Plans,
    payments: List<Payment>,
    unused: List<Line>,
    today: LocalDate
): List<Payment> {
    val terms = plans.loanTerms.associateBy { it.holdingId }
    val loans = loanOutlooks(plans, today)
        .filter { !it.hasSchedule && it.holding.id in terms }.map { it.holding }
    val lastPast = payments.filter { !it.isAhead }.groupBy { it.holdingId }
        .mapValues { [_, all] -> all.maxOf { it.day }.plusDays(HALF_MONTH) }
    return unused.filter { it.saysLoan && it.txn.day <= today }.mapNotNull { line ->
        val open = loans.filter {
            it.currency == line.txn.currency && line.txn.day > (lastPast[it.id] ?: LocalDate.MIN)
        }

        fun List<Holding>.fitting(fits: (Long) -> Boolean) =
            filter { fits(terms.getValue(it.id).payment) }
        val loan = open.fitting(line::isFor).ifEmpty { open.fitting(line::isAbout) }.singleOrNull()
            ?: return@mapNotNull null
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
}

/**
 * Those of the last months that weren't found, or not for the right amount. An estimate is bound to
 * differ from what's paid, so that's nothing to look into.
 */
fun toLookInto(payments: List<Payment>, today: LocalDate): List<Payment> = payments.filter {
    val sign = it.inBank?.sign
    it.day > today.minusMonths(MONTHS_TOLD) &&
        (sign == BankSign.Missing || (sign == BankSign.Different && !it.isEstimate))
}
