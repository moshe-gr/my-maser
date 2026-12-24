package com.example.mymaser.finance.domain

import com.example.mymaser.finance.data.Txn
import com.example.mymaser.history.nameKey
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs

enum class TxnDirection { All, In, Out }

/** What the transactions list shows. */
data class TxnFilter(
    val accountId: Long? = null,
    val direction: TxnDirection = TxnDirection.All,
    val text: String = "",
    /** Only what makes up a category's total in a month. */
    val part: MonthPart? = null
)

/** A null [category] is what has none. */
data class MonthPart(val month: YearMonth, val category: Category?) {
    fun holds(sorted: SortedTxn): Boolean = YearMonth.from(sorted.countedOn) == month &&
        sorted.category == category && sorted.flow == (category?.flow ?: CategoryFlow.Out) &&
        sorted.counted != 0L
}

data class TxnDay(val day: LocalDate, val txns: List<SortedTxn>)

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

/** [txns] that fit [filter], by day in the order they come. */
fun filterTxns(txns: List<SearchableTxn>, filter: TxnFilter): List<TxnDay> {
    val key = nameKey(filter.text)
    val amount = filter.text.replace(",", "").trim().takeIf { it.any(Char::isDigit) }
    return txns.filter { searchable ->
        val txn = searchable.txn
        val isRightWay = when (filter.direction) {
            TxnDirection.All -> true
            TxnDirection.In -> txn.amount > 0
            TxnDirection.Out -> txn.amount < 0
        }
        isRightWay && (filter.accountId == null || txn.accountId == filter.accountId) &&
            filter.part?.holds(searchable.sorted) != false &&
            (
                key.isEmpty() || searchable.mentions(key) ||
                    (amount != null && searchable.isFor(amount))
                )
    }.groupBy({ it.txn.day }, { it.sorted }).map { [day, onDay] -> TxnDay(day, onDay) }
}
