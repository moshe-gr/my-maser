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

/** With so many other mortgages paid about then, it's tried how each may have been paid. */
private const val MORTGAGES_TRIED = 3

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
    private val payments: List<Payment>
) {
    val day = payments.first().day
    private val currency = payments.first().currency
    val amount = payments.sumOf { it.amount }

    /** A little less than for all of the tracks, a line may be just for one of them. */
    fun mayBePaidBy(line: Line) = line.txn.currency == currency && line.isAbout(amount) &&
        (line.isFor(amount) || payments.none { line.isFor(it.amount) })
}

private class Fit(val due: Due, val line: Line) {
    val isSame = line.isFor(due.amount)
    val difference = if (isSame) 0 else abs(line.amount - due.amount)
    val days = daysBetween(due.day, line.txn.day)

    /** Of two amounts that are both a little different, the nearer one proves nothing. */
    fun isAsGoodAs(other: Fit) = !other.isSame || (isSame && days <= other.days)
}

private val BEST_FIRST =
    compareBy<Fit>({ !it.isSame }, { !it.line.saysLoan }, { it.difference }, { it.days })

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
    return (matching.checked(statements) + paidByTerms(undated, matching.unused))
        .sortedBy { it.day }
}

/**
 * The places of as many as can have one of its [choices] each, when none is shared. Of two that
 * can't both have one it's the first.
 */
private fun mostPaid(choices: List<List<Line>>): List<Int> {
    val takenBy = mutableMapOf<Line, Int>()

    /** Those that have a line already may have to go to another one of theirs. */
    fun find(one: Int, tried: MutableSet<Line>): Boolean = choices[one].any { line ->
        tried.add(line) && (takenBy[line]?.let { find(it, tried) } ?: true).also {
            if (it) takenBy[line] = one
        }
    }
    return choices.indices.filter { find(it, mutableSetOf()) }
}

/**
 * Finds which of [lines] paid which of [payments], each of them once: first whether the tracks of
 * a mortgage were paid together, then a line for as many as can have one, the nearest first, and
 * last which of these may as well have paid another.
 */
private class Matching(
    private val payments: List<Payment>,
    private val lines: List<Line>,
    private val undated: List<UndatedLoan>
) {
    private val linesOn = lines.groupBy { it.txn.day }

    /** In a month of grace there may be nothing to pay. */
    private val past = payments.indices.filter {
        val payment = payments[it]
        payment.kind.isLoan && !payment.isAhead && payment.amount > 0
    }
    private val alone = past.associateWith { Due(listOf(it), listOf(payments[it])) }

    /** A mortgage is often paid by one line for all of its tracks. */
    private val together = past.filter { payments[it].mortgage != null }.groupBy {
        val payment = payments[it]
        Triple(labelKey(payment.mortgage.orEmpty()), payment.day, payment.currency)
    }.values.filter { it.size > 1 }.map { at -> Due(at, at.map(payments::get)) }

    /** Of each due of a mortgage all of them, as it's paid in one of these ways or the other. */
    private val waysOf = together.map { tracksOf(it) + it }
        .flatMap { all -> all.map { it to all } }.toMap()

    private val fitsOf = (together + alone.values).associateWith(::fits)
    private val fitsWith = fitsOf.values.flatten().groupBy { it.line }

    /** Those that still look for a line: of a mortgage all together, each track, or as yet both. */
    private val waiting = fitsOf.keys.toMutableSet()

    /** Each line with what it paid, or may have paid. */
    private val taken = mutableMapOf<Line, Fit>()
    private val found = mutableMapOf<Int, Fit>()

    /** Two loans may have been paid by one line, so nothing can be said of either. */
    private val unsure = mutableSetOf<Int>()

    init {
        val mortgages = together.filter { fitsOf.getValue(it).isNotEmpty() }
        val [either, whole] = mortgages.partition { all ->
            all.at.size == mostPaidOf(tracksOf(all), onlySame = isExact(all))
        }
        whole.forEach { waiting -= tracksOf(it) }
        either.forEach { waiting -= if (isRatherSplit(it)) listOf(it) else tracksOf(it) }
        val bestFirst = fitsOf.values.flatten().sortedWith(BEST_FIRST)
        bestFirst.forEach(::take)
        // Another loan has the line that was for all of the tracks.
        mortgages.filter { it in waiting }.forEach {
            waiting -= it
            waiting += tracksOf(it)
        }
        bestFirst.forEach(::take)
        doubt()
    }

    /** The lines that paid nothing here, for sure. */
    val unused: List<Line> get() = lines.filter { it !in taken }

    private fun linesNear(day: LocalDate, within: Long): List<Line> =
        (-within..within).flatMap { linesOn[day.plusDays(it)].orEmpty() }

    private fun fits(due: Due): List<Fit> = linesNear(due.day, DAYS_APART)
        .filter(due::mayBePaidBy).map { Fit(due, it) }
        // It's exactly what one of those pays, and only about as much as this.
        .filter { fit -> fit.isSame || undated.none { it.mayHavePaid(fit.line, isSame = true) } }

    private fun tracksOf(all: Due): List<Due> = all.at.map(alone::getValue)

    /** Whether some line is for the same amount as [all] the tracks. */
    private fun isExact(all: Due) = fitsOf.getValue(all).any { it.isSame }

    private fun linesFor(due: Due, onlySame: Boolean): List<Line> = fitsOf.getValue(due)
        .filter { it.line !in taken && (it.isSame || !onlySame) }.map { it.line }

    /** How many payments can have a line, those of a mortgage's tracks sharing one. */
    private fun mostPaidOf(dues: Collection<Due>, onlySame: Boolean): Int {
        val largestFirst = dues.sortedByDescending { it.at.size }
        return mostPaid(largestFirst.map { linesFor(it, onlySame) })
            .sumOf { largestFirst[it].at.size }
    }

    /** The same, with [undecided] mortgages paid in whichever way has most of all paid. */
    private fun mostPaidOf(dues: Collection<Due>, undecided: List<Due>, onlySame: Boolean): Int {
        val next = undecided.firstOrNull() ?: return mostPaidOf(dues, onlySame)
        return listOf(listOf(next), tracksOf(next))
            .maxOf { mostPaidOf(dues + it, undecided.drop(1), onlySame) }
    }

    /** [dues] and all waiting that could have a line of theirs, or one of these, and so on. */
    private fun groupOf(dues: List<Due>, onlySame: Boolean): Set<Due> {
        val group = dues.toMutableSet()
        val next = ArrayDeque(dues)
        while (next.isNotEmpty()) {
            linesFor(next.removeFirst(), onlySame).flatMap(fitsWith::getValue)
                .filter { it.isSame || !onlySame }.flatMap { waysOf[it.due] ?: listOf(it.due) }
                .filter { it in waiting && group.add(it) }.forEach { next += it }
        }
        return group
    }

    /** Whether no fewer payments have a line when the tracks of [all] don't share one. */
    private fun isRatherSplit(all: Due): Boolean {
        val tracks = tracksOf(all)
        val group = groupOf(tracks + all, onlySame = isExact(all)) - all - tracks.toSet()
        val undecided = group.filter { waiting.containsAll(tracksOf(it)) && it.at.size > 1 }
        val others = group - undecided.toSet() - undecided.flatMap(::tracksOf).toSet() +
            undecided.drop(MORTGAGES_TRIED)

        fun paid(dues: List<Due>) =
            mostPaidOf(others + dues, undecided.take(MORTGAGES_TRIED), onlySame = isExact(all))
        return paid(tracks) >= paid(listOf(all))
    }

    /** Unless it would leave another without the only line it can have. */
    private fun take(fit: Fit) {
        if (fit.due !in waiting || fit.line in taken) return
        val others = (groupOf(listOf(fit.due), fit.isSame) - fit.due)
            .map { linesFor(it, fit.isSame) }
        val most = mostPaid(others + listOf(linesFor(fit.due, fit.isSame))).size
        if (1 + mostPaid(others.map { it - fit.line }).size < most) return
        waiting -= fit.due
        taken[fit.line] = fit
        fit.due.at.forEach { found[it] = fit }
    }

    /**
     * Takes back each line that may as well have paid one that's left without. The one that had
     * it may then have been paid by a line that yet another has, and so on.
     */
    private fun doubt() {
        val without = ArrayDeque(fitsOf.keys.filter { due -> due.at.any { it !in found } })

        fun takeBack(fit: Fit) {
            unsure += fit.due.at
            if (found.keys.removeAll(fit.due.at.toSet())) without += fit.due
        }
        taken.values.filter(::mayBeOfUndated).forEach(::takeBack)
        while (without.isNotEmpty()) {
            val due = without.removeFirst()
            val claimed = fitsOf.getValue(due).mapNotNull { fit ->
                taken[fit.line]?.takeIf { it.due != due && fit.isAsGoodAs(it) }
            }
            if (claimed.isNotEmpty()) {
                // What some of its tracks have by themselves is in doubt too.
                (claimed + due.at.mapNotNull(found::get)).forEach(::takeBack)
                unsure += due.at
            }
        }
    }

    /** Whether there's no other line for a loan that no day is known of. */
    private fun mayBeOfUndated(fit: Fit): Boolean {
        val choices = undated.filter { it.mayHavePaid(fit.line, fit.isSame) }.map { loan ->
            linesNear(fit.line.txn.day, HALF_MONTH)
                .filter { it !in taken && loan.mayHavePaid(it, fit.isSame) }
        }
        return mostPaid(choices).size < choices.size
    }

    /** All of the payments, with what's known of each. */
    fun checked(statements: List<Statement>): List<Payment> {
        val covered = statements.groupBy { it.accountId }.mapValues { stretches(it.value) }
        val foundOf = found.keys.sortedBy { payments[it].day }.groupBy { payments[it].source }
        val unfound = past.toSet() - found.keys - unsure
        return payments.mapIndexed { index, payment ->
            val inBank = found[index]?.inBank() ?: foundOf[payment.source]
                ?.takeIf { index in unfound }
                ?.let { signOfUnfound(payment, it, covered) }?.let(::InBank)
            if (inBank == null) payment else payment.copy(inBank = inBank)
        }
    }

    private fun Fit.inBank() = InBank(
        if (isSame) BankSign.Found else BankSign.Different,
        line.txn,
        isTogether = due.at.size > 1
    )

    /**
     * By [others] of the loan, which were found. Before the first of them it may have been paid
     * from another account, so nothing is said.
     */
    private fun signOfUnfound(
        payment: Payment,
        others: List<Int>,
        covered: Map<Long, List<ClosedRange<LocalDate>>>
    ): BankSign? {
        val before = others.lastOrNull { payments[it].day < payment.day }
        val account = found.getValue(before ?: others.first()).line.txn.accountId
        // It could be some days before the first ones a statement has, or after the last ones.
        val hasDays = covered[account].orEmpty().any {
            payment.day.minusDays(DAYS_APART) in it && payment.day.plusDays(DAYS_APART) in it
        }
        // What was only estimated may have been paid with a very different amount.
        val mayBeAnother = payment.isEstimate && linesNear(payment.day, DAYS_APART).any {
            it !in taken && it.saysLoan && it.txn.currency == payment.currency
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
 * A loan that has no schedule to go by, that left it, or that goes on after one that was cut
 * short. No day is known for what it pays, so only a line that says it's of a loan counts.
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
    return loanOutlooks(plans, today).mapNotNull { loan ->
        val id = loan.holding.id
        val planned = when {
            !loan.hasSchedule -> lastPast[id]

            // By its terms, which are of a month, it goes on from where the schedule stops.
            loan.stopsWith != null && loan.isMonthly ->
                plans.schedules.first { it.plan.holdingId == id }.payments.last().day

            else -> return@mapNotNull null
        }
        plans.loanTerms.firstOrNull { it.holdingId == id }?.let {
            UndatedLoan(loan.holding, it.payment, planned, loan.worth.known)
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
