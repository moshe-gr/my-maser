package com.example.mymaser.finance.domain

import com.example.mymaser.finance.data.Txn
import com.example.mymaser.history.nameKey
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs

enum class PeriodKind { All, ThisMonth, LastMonth, ThisYear, LastYear, Month, Days }

/** When to show transactions of, by the day they count on. */
data class TxnPeriod(
    val kind: PeriodKind = PeriodKind.All,
    /** Of [PeriodKind.Month]. */
    val month: YearMonth? = null,
    /** Of [PeriodKind.Days], either of which may be open. */
    val from: LocalDate? = null,
    val until: LocalDate? = null
) {
    constructor(month: YearMonth) : this(PeriodKind.Month, month)

    fun holds(day: LocalDate, today: LocalDate): Boolean = when (kind) {
        PeriodKind.All -> true
        PeriodKind.ThisMonth -> YearMonth.from(day) == YearMonth.from(today)
        PeriodKind.LastMonth -> YearMonth.from(day) == YearMonth.from(today).minusMonths(1)
        PeriodKind.ThisYear -> day.year == today.year
        PeriodKind.LastYear -> day.year == today.year - 1
        PeriodKind.Month -> month == null || YearMonth.from(day) == month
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
    /** In the smallest unit of the transaction's own currency, whichever way it went. */
    val atLeast: Long? = null,
    val atMost: Long? = null,
    val isInstallments: Boolean = false,
    val order: TxnOrder = TxnOrder.Newest
) {
    /** How many ways it's narrowed down, besides [text]. */
    val count: Int
        get() = listOf(
            period.kind != PeriodKind.All,
            flows.isNotEmpty(),
            categories.isNotEmpty(),
            accounts.isNotEmpty(),
            atLeast != null || atMost != null,
            isInstallments
        ).count { it }

    fun holds(sorted: SortedTxn, today: LocalDate): Boolean {
        val txn = sorted.txn
        return period.holds(sorted.countedOn, today) &&
            (flows.isEmpty() || sorted.countedAs in flows) &&
            (categories.isEmpty() || sorted.category in categories) &&
            (accounts.isEmpty() || txn.accountId in accounts) &&
            (atLeast == null || abs(txn.amount) >= atLeast) &&
            (atMost == null || abs(txn.amount) <= atMost) &&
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
class SearchableTxn(val sorted: SortedTxn) {
    val txn: Txn get() = sorted.txn
    private val texts = listOf(txn.description, txn.details, txn.note, txn.reference)
        .filter { it.isNotEmpty() }.map(::nameKey)
    private val amounts = listOfNotNull(txn.amount, txn.originalAmount).distinct().map {
        BigDecimal.valueOf(abs(it), 2).toPlainString()
    }

    fun mentions(key: String): Boolean = texts.any { key in it }

    /** `40` finds 40.00 and 40.50, and `40.5` finds 40.50. */
    fun isFor(typed: String): Boolean = amounts.any { it.startsWith(typed) }
}

/** [txns], which come newest first, that fit [filter]. */
fun filterTxns(txns: List<SearchableTxn>, filter: TxnFilter, today: LocalDate): List<TxnDay> {
    val key = nameKey(filter.text)
    val amount = filter.text.replace(",", "").trim().takeIf { it.any(Char::isDigit) }
    val found = txns.filter { searchable ->
        filter.holds(searchable.sorted, today) && (
            key.isEmpty() || searchable.mentions(key) ||
                (amount != null && searchable.isFor(amount))
            )
    }.map { it.sorted }
    if (filter.order == TxnOrder.Largest) {
        return listOf(TxnDay(null, found.sortedByDescending { abs(it.txn.amount) }))
            .filter { it.txns.isNotEmpty() }
    }
    return (if (filter.order == TxnOrder.Oldest) found.asReversed() else found)
        .groupBy { it.txn.day }.map { [day, onDay] -> TxnDay(day, onDay) }
}
