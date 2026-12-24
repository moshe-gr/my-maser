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

/** A month's money, in the smallest unit of [currency]. */
data class MonthOverview(
    val month: YearMonth,
    val currency: String,
    val moneyIn: Long,
    val moneyOut: Long,
    /** What was spent on, most first. */
    val spending: List<CategoryTotal>,
    /** Transactions left out of the totals, as there's no exchange rate for them. */
    val unconverted: Int,
    /** Accounts whose statements don't cover the month, so there may be more to it. */
    val incomplete: List<Account>
) {
    val left: Long get() = moneyIn - moneyOut
}

/** All that's needed to tell any month. */
class Money(
    val sorted: List<SortedTxn>,
    val accounts: List<Account>,
    private val statements: List<Statement>,
    val currency: String,
    private val rates: RateTable
) {
    val months: ClosedRange<YearMonth>? = monthsOf(sorted)
    val latest: YearMonth? = latestMonth(sorted)

    /** What exchange rates are needed for, and from when. */
    val currencies: Set<String> = sorted.map { it.txn.currency }.toSet()
    val firstDay: LocalDate? = sorted.minOfOrNull { it.countedOn }

    fun month(month: YearMonth): MonthOverview =
        monthOverview(sorted, month, currency, accounts, statements) { amount, from, day ->
            rates.convert(minorToAmount(amount), from, currency, day.toEpochDay())
                // A refund is rounded as its purchase was, so that they cancel out.
                ?.let { (abs(it) * MINOR_PER_UNIT).roundToLong() * if (it < 0) -1 else 1 }
        }
}

internal const val MINOR_PER_UNIT = 100

/** The first or last days of a month may just have no transactions. */
private const val QUIET_DAYS = 4L

/** The same between two statements; a month's statement left out makes a longer gap. */
private const val GAP_DAYS = 15L

/** The currency most transactions are in; the others are converted to it. */
fun mainCurrency(sorted: List<SortedTxn>): String? =
    sorted.groupingBy { it.txn.currency }.eachCount().maxByOrNull { it.value }?.key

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

/** [convert] gives an amount of a currency on a day in [currency], or null without a rate. */
fun monthOverview(
    sorted: List<SortedTxn>,
    month: YearMonth,
    currency: String,
    accounts: List<Account>,
    statements: List<Statement>,
    convert: (amount: Long, from: String, day: LocalDate) -> Long?
): MonthOverview {
    var unconverted = 0
    val counted = sorted.mapNotNull { sorted ->
        val isCounted = YearMonth.from(sorted.countedOn) == month && sorted.counted != 0L &&
            sorted.flow != CategoryFlow.Neither
        if (!isCounted) return@mapNotNull null
        val amount = if (sorted.txn.currency == currency) {
            sorted.counted
        } else {
            convert(sorted.counted, sorted.txn.currency, sorted.countedOn)
        }
        if (amount == null) unconverted++
        amount?.let { sorted to it }
    }
    val [incoming, outgoing] = counted.partition { it.first.flow == CategoryFlow.In }
    return MonthOverview(
        month = month,
        currency = currency,
        moneyIn = incoming.sumOf { it.second },
        moneyOut = -outgoing.sumOf { it.second },
        spending = outgoing.groupBy { it.first.category }
            .map { [category, of] -> CategoryTotal(category, -of.sumOf { it.second }, of.size) }
            .sortedByDescending { it.total },
        unconverted = unconverted,
        incomplete = accounts.filter { account ->
            periods(statements.filter { it.accountId == account.id }, sorted).none {
                !it.start.isAfter(month.atDay(1).plusDays(QUIET_DAYS)) &&
                    !it.endInclusive.isBefore(month.atEndOfMonth().minusDays(QUIET_DAYS))
            }
        }
    )
}

/** What [statements] of one account cover, as one period where they follow each other. */
private fun periods(
    statements: List<Statement>,
    sorted: List<SortedTxn>
): List<ClosedRange<LocalDate>> {
    val txnsOf = sorted.groupBy { it.txn.statementId }
    val each = statements.map { statement ->
        val txns = txnsOf[statement.id].orEmpty()
        // An installment is listed with the day of a purchase made long before the statement.
        val firstDay = if (txns.any { it.txn.installment != null }) {
            txns.filter { it.txn.installment == null }.minOfOrNull { it.txn.day }
                ?: statement.lastDay
        } else {
            statement.firstDay
        }
        firstDay..statement.lastDay
    }.sortedBy { it.start }
    return each.fold(emptyList()) { joined, next ->
        val last = joined.lastOrNull()
        if (last != null && !next.start.isAfter(last.endInclusive.plusDays(GAP_DAYS))) {
            joined.dropLast(1) + listOf(last.start..maxOf(last.endInclusive, next.endInclusive))
        } else {
            joined + listOf(next)
        }
    }
}
