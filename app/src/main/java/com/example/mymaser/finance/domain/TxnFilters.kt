package com.example.mymaser.finance.domain

import com.example.mymaser.finance.data.Txn
import com.example.mymaser.history.nameKey
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs

enum class PeriodKind {
    All,
    ThisMonth,
    LastMonth,
    NextMonth,
    ThisYear,
    LastYear,
    NextYear,
    Month,
    Year,
    Days
}

/** When to show transactions or payments of, by the day they count on. */
data class TxnPeriod(
    val kind: PeriodKind = PeriodKind.All,
    /** Of [PeriodKind.Month]. */
    val month: YearMonth? = null,
    /** Of [PeriodKind.Days], either of which may be open. */
    val from: LocalDate? = null,
    val until: LocalDate? = null,
    /** Of [PeriodKind.Year]. */
    val year: Int? = null
) {
    constructor(month: YearMonth) : this(PeriodKind.Month, month)

    fun holds(day: LocalDate, today: LocalDate): Boolean = when (kind) {
        PeriodKind.All -> true
        PeriodKind.ThisMonth -> YearMonth.from(day) == YearMonth.from(today)
        PeriodKind.LastMonth -> YearMonth.from(day) == YearMonth.from(today).minusMonths(1)
        PeriodKind.NextMonth -> YearMonth.from(day) == YearMonth.from(today).plusMonths(1)
        PeriodKind.ThisYear -> day.year == today.year
        PeriodKind.LastYear -> day.year == today.year - 1
        PeriodKind.NextYear -> day.year == today.year + 1
        PeriodKind.Month -> month == null || YearMonth.from(day) == month
        PeriodKind.Year -> year == null || day.year == year
        PeriodKind.Days -> from?.isAfter(day) != true && until?.isBefore(day) != true
    }
}

enum class TxnOrder { Newest, Oldest, Largest }

/** What the transactions list shows. An empty set leaves out nothing. */
data class TxnFilter(
    val text: String = "",
    val period: TxnPeriod = TxnPeriod(),
    val flows: Set<CategoryFlow> = emptySet(),
    /** Null is what has none. */
    val categories: Set<Category?> = emptySet(),
    val accounts: Set<Long> = emptySet(),
    /** Of [SearchableTxn.size]. One without a rate is kept, and the list says it has some. */
    val atLeast: Long? = null,
    val atMost: Long? = null,
    val isInstallments: Boolean = false,
    val order: TxnOrder = TxnOrder.Newest
) {
    /** Whether an amount matters to what is shown, or to its order. */
    val comparesAmounts: Boolean
        get() = atLeast != null || atMost != null || order == TxnOrder.Largest

    fun holds(searchable: SearchableTxn, today: LocalDate): Boolean {
        val sorted = searchable.sorted
        val txn = sorted.txn
        val size = searchable.size
        return period.holds(sorted.countedOn, today) &&
            (flows.isEmpty() || sorted.countedAs in flows) &&
            (categories.isEmpty() || sorted.category in categories) &&
            (accounts.isEmpty() || txn.accountId in accounts) &&
            (atLeast == null || size == null || size >= atLeast) &&
            (atMost == null || size == null || size <= atMost) &&
            (!isInstallments || txn.installment != null)
    }
}

/** What a row of a month's totals stands for: all of a [flow], or only its [categories]. */
data class MonthPart(
    val month: YearMonth,
    val flow: CategoryFlow,
    val categories: Set<Category?> = emptySet()
) {
    val filter: TxnFilter
        get() = TxnFilter(
            period = TxnPeriod(month),
            flows = setOf(flow),
            categories = categories
        )
}

/** Which total of a month it's part of. One that another line stands for is in none. */
val SortedTxn.countedAs: CategoryFlow get() = if (counted == 0L) CategoryFlow.Neither else flow

/** Those of one [day], or all of them when they aren't by day. */
data class TxnDay(val day: LocalDate?, val txns: List<SortedTxn>)

/**
 * A transaction with its text and amounts ready to search, as preparing them for thousands takes
 * too long to do again at each letter typed.
 */
class SearchableTxn(
    val sorted: SortedTxn,
    /** Its amount in the main currency, whichever way it went, or null without a rate. */
    val size: Long? = abs(sorted.txn.amount)
) {
    val txn: Txn get() = sorted.txn
    private val texts = listOf(txn.description, txn.details, txn.note, txn.reference)
        .filter { it.isNotEmpty() }.map(::nameKey)
    private val amounts =
        listOfNotNull(txn.amount, txn.originalAmount).distinct().map(::searchableAmount)

    fun mentions(key: String): Boolean = texts.any { key in it }

    /** `40` finds 40.00 and 40.50, and `40.5` finds 40.50. */
    fun isFor(typed: String): Boolean = amounts.any { it.startsWith(typed) }
}

/** An amount as it's searched by, whichever way it went. */
internal fun searchableAmount(minor: Long): String =
    BigDecimal.valueOf(abs(minor), 2).toPlainString()

/** The amount a search is for, or null when it has no digits. */
internal fun searchedAmount(text: String): String? =
    text.replace(",", "").trim().takeIf { it.any(Char::isDigit) }

/** All of them, with their amounts in the main currency to compare. */
fun Money.searchable(): List<SearchableTxn> = sorted.map { SearchableTxn(it, sizeOf(it)) }

/** How many [of] them have no rate to compare them by, also of those that no total counts. */
fun Money.withoutRate(of: List<SortedTxn>): Int = of.count { sizeOf(it) == null }

private fun Money.sizeOf(sorted: SortedTxn): Long? =
    convert(sorted.txn.amount, sorted.txn.currency, sorted.countedOn)?.let(::abs)

/** [txns], which come newest first, that fit [filter]. */
fun filterTxns(txns: List<SearchableTxn>, filter: TxnFilter, today: LocalDate): List<TxnDay> {
    val key = nameKey(filter.text)
    val amount = searchedAmount(filter.text)
    val found = txns.filter { searchable ->
        filter.holds(searchable, today) && (
            key.isEmpty() || searchable.mentions(key) ||
                (amount != null && searchable.isFor(amount))
            )
    }
    if (filter.order == TxnOrder.Largest) {
        // Those without a rate come last.
        return listOf(TxnDay(null, found.sortedByDescending { it.size }.map { it.sorted }))
            .filter { it.txns.isNotEmpty() }
    }
    return (if (filter.order == TxnOrder.Oldest) found.asReversed() else found).map { it.sorted }
        .groupBy { it.txn.day }.map { [day, onDay] -> TxnDay(day, onDay) }
}
