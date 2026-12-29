package com.example.mymaser.finance.domain

import com.example.mymaser.currency.RateTable
import com.example.mymaser.finance.data.Account
import com.example.mymaser.finance.data.Statement
import com.example.mymaser.finance.statement.StatementKind
import com.example.mymaser.finance.statement.minorToAmount
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs
import kotlin.math.roundToLong

/** What went to one category, less what came back. */
data class CategoryTotal(val category: Category?, val total: Long, val txns: Int)

/** What transactions come to, in the smallest unit of one currency. */
data class FlowTotals(
    val moneyIn: Long,
    val moneyOut: Long,
    /** Transfers and loans, which are neither income nor spending as far as is known. */
    val movedIn: Long,
    val movedOut: Long,
    /** Transactions left out, as there's no exchange rate for them. */
    val unconverted: Int
) {
    val moved: Long get() = movedIn - movedOut
    val left: Long get() = moneyIn - moneyOut + moved
}

/** A month's money, in the smallest unit of [currency]. */
data class MonthOverview(
    val month: YearMonth,
    val currency: String,
    val totals: FlowTotals,
    /** What was spent on, most first. */
    val spending: List<CategoryTotal>,
    /** Accounts whose statements don't cover the month, so there may be more to it. */
    val incomplete: List<Account>
) {
    val moneyIn: Long get() = totals.moneyIn
    val moneyOut: Long get() = totals.moneyOut
    val left: Long get() = totals.left
    val unconverted: Int get() = totals.unconverted
}

/** All that's needed to tell any month. */
class Money(
    val sorted: List<SortedTxn>,
    val accounts: List<Account>,
    val statements: List<Statement>,
    val currency: String,
    private val rates: RateTable
) {
    private val byStatement = sorted.byStatement()
    val months: ClosedRange<YearMonth>? = monthsOf(sorted)
    val latest: YearMonth? = latestMonth(sorted)

    /** What exchange rates are needed for, and from when. */
    val currencies: Set<String> = sorted.map { it.txn.currency }.toSet()
    val firstDay: LocalDate? = sorted.minOfOrNull { it.countedOn }

    fun month(month: YearMonth): MonthOverview =
        monthOverview(sorted, month, currency, accounts, statements, byStatement, ::convert)

    /** What any of the transactions come to, counted as a month counts them. */
    fun totals(of: List<SortedTxn>): FlowTotals = flowTotals(of.counted(currency, ::convert))

    /** The month the user [chose], as long as there's anything in it, or the latest. */
    fun shownMonth(chosen: String?, today: LocalDate): YearMonth {
        val all = months ?: return YearMonth.from(today)
        return (chosen?.let(YearMonth::parse) ?: latest ?: all.endInclusive).coerceIn(all)
    }

    /** An [amount] of a currency on a [day] in [currency], or null without a rate. */
    fun convert(amount: Long, from: String, day: LocalDate): Long? = if (from == currency) {
        amount
    } else {
        rates.convert(minorToAmount(amount), from, currency, day.toEpochDay())
            // A refund is rounded as its purchase was, so that they cancel out.
            ?.let { (abs(it) * MINOR_PER_UNIT).roundToLong() * if (it < 0) -1 else 1 }
    }
}

internal const val MINOR_PER_UNIT = 100

/** The first or last days of a month may just have no transactions. */
private const val QUIET_DAYS = 4L

/** The same between two statements. One left out makes a longer gap, even that of February. */
private const val GAP_DAYS = 28L

/** From one charge of a card to the next, which a weekend or a holiday may put off. */
private const val CHARGE_DAYS = 35L

/** The currency most transactions are in, or [chosen] without any; others are converted to it. */
fun mainCurrency(sorted: List<SortedTxn>, chosen: String): String =
    sorted.groupingBy { it.txn.currency }.eachCount().maxByOrNull { it.value }?.key ?: chosen

private fun List<SortedTxn>.byStatement() = groupBy { it.txn.statementId }

/** From the first month with a transaction to the last. */
fun monthsOf(sorted: List<SortedTxn>): ClosedRange<YearMonth>? {
    val first = sorted.minOfOrNull { it.countedOn } ?: return null
    return YearMonth.from(first)..YearMonth.from(sorted.maxOf { it.countedOn })
}

/**
 * The month to show first: the last one a bank account has something in. A card's statement often
 * has a few purchases of the month after, which on their own would look like all there was.
 */
fun latestMonth(sorted: List<SortedTxn>): YearMonth? =
    (sorted.filter { it.kind == StatementKind.Bank }.ifEmpty { sorted })
        .maxOfOrNull { it.countedOn }?.let(YearMonth::from)

/** A transaction that's part of a total. Its [amount] is null when there's no rate for it. */
private class Counted(val flow: CategoryFlow, val category: Category?, val amount: Long?)

private fun List<SortedTxn>.counted(
    currency: String,
    convert: (amount: Long, from: String, day: LocalDate) -> Long?
): List<Counted> = filter { it.countedAs != CategoryFlow.Neither }.map {
    val amount = if (it.txn.currency == currency) {
        it.counted
    } else {
        convert(it.counted, it.txn.currency, it.countedOn)
    }
    Counted(it.flow, it.category, amount)
}

private fun flowTotals(counted: List<Counted>): FlowTotals {
    fun amounts(flow: CategoryFlow) = counted.filter { it.flow == flow }.mapNotNull { it.amount }
    val [movedIn, movedOut] = amounts(CategoryFlow.Moved).partition { it > 0 }
    return FlowTotals(
        moneyIn = amounts(CategoryFlow.In).sum(),
        moneyOut = -amounts(CategoryFlow.Out).sum(),
        movedIn = movedIn.sum(),
        movedOut = -movedOut.sum(),
        unconverted = counted.count { it.amount == null }
    )
}

/** [convert] gives an amount of a currency on a day in [currency], or null without a rate. */
fun monthOverview(
    sorted: List<SortedTxn>,
    month: YearMonth,
    currency: String,
    accounts: List<Account>,
    statements: List<Statement>,
    /** Grouped only once for many months, as there may be thousands. */
    byStatement: Map<Long, List<SortedTxn>> = sorted.byStatement(),
    convert: (amount: Long, from: String, day: LocalDate) -> Long?
): MonthOverview {
    val counted = sorted.filter { YearMonth.from(it.countedOn) == month }
        .counted(currency, convert)
    return MonthOverview(
        month = month,
        currency = currency,
        totals = flowTotals(counted),
        spending = counted.filter { it.flow == CategoryFlow.Out }.groupBy { it.category }
            .mapNotNull { [category, all] ->
                val of = all.mapNotNull { it.amount }
                CategoryTotal(category, -of.sum(), of.size).takeIf { of.isNotEmpty() }
            }.sortedByDescending { it.total },
        incomplete = accounts.filter { account ->
            periods(statements.filter { it.accountId == account.id }, byStatement).none {
                !it.from.isAfter(month.atDay(1).plusDays(QUIET_DAYS)) &&
                    !it.until.isBefore(month.atEndOfMonth().minusDays(QUIET_DAYS))
            }
        }
    )
}

/** From the first transaction of a statement to the last, or of several that follow each other. */
private class Period(
    val from: LocalDate,
    val until: LocalDate,
    /** When a card was last charged for it, if the statement says so. */
    val chargedOn: LocalDate?
) {
    /** A card may be used so little that only the days it's charged on tell. */
    fun isFollowedBy(next: Period): Boolean = !next.from.isAfter(until.plusDays(GAP_DAYS)) || (
        chargedOn != null && next.chargedOn != null &&
            !next.chargedOn.isAfter(chargedOn.plusDays(CHARGE_DAYS))
        )

    operator fun plus(next: Period) = Period(
        from,
        maxOf(until, next.until),
        listOfNotNull(chargedOn, next.chargedOn).maxOrNull()
    )
}

/** What [statements] of one account cover, as one period where they follow each other. */
private fun periods(statements: List<Statement>, txnsOf: Map<Long, List<SortedTxn>>): List<Period> {
    val each = statements.map { statement ->
        val txns = txnsOf[statement.id].orEmpty()
        val chargedOn = txns.filter { it.kind == StatementKind.Card }
            .mapNotNull { it.txn.chargeDay }.maxOrNull()
        // An installment is listed with the day of a purchase made long before the statement.
        val [installments, others] = txns.partition { it.txn.installment != null }
        when {
            installments.isEmpty() -> Period(statement.firstDay, statement.lastDay, chargedOn)

            others.isEmpty() -> installments.maxOf { it.countedOn }
                .let { Period(it, it, chargedOn) }

            else -> Period(others.minOf { it.txn.day }, statement.lastDay, chargedOn)
        }
    }.sortedBy { it.from }
    return each.fold(emptyList()) { joined, next ->
        val last = joined.lastOrNull()
        if (last != null && last.isFollowedBy(next)) {
            joined.dropLast(1) + (last + next)
        } else {
            joined + next
        }
    }
}
