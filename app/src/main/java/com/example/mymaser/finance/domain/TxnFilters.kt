package com.example.mymaser.finance.domain

import com.example.mymaser.finance.data.Txn
import com.example.mymaser.finance.statement.minorToAmount
import com.example.mymaser.history.nameKey
import java.math.BigDecimal
import java.time.LocalDate
import kotlin.math.abs

enum class TxnDirection { All, In, Out }

/** What the transactions list shows. */
data class TxnFilter(
    val accountId: Long? = null,
    val direction: TxnDirection = TxnDirection.All,
    val text: String = ""
)

data class TxnDay(val day: LocalDate, val txns: List<Txn>)

/** [txns] that fit [filter], by day in the order they come. */
fun filterTxns(txns: List<Txn>, filter: TxnFilter): List<TxnDay> {
    val key = nameKey(filter.text)
    val amount = filter.text.replace(",", "").trim().takeIf { it.any(Char::isDigit) }
    return txns.filter { txn ->
        val isRightWay = when (filter.direction) {
            TxnDirection.All -> true
            TxnDirection.In -> txn.amount > 0
            TxnDirection.Out -> txn.amount < 0
        }
        isRightWay && (filter.accountId == null || txn.accountId == filter.accountId) &&
            (key.isEmpty() || txn.mentions(key) || (amount != null && txn.isFor(amount)))
    }.groupBy { it.day }.map { [day, onDay] -> TxnDay(day, onDay) }
}

private fun Txn.mentions(key: String): Boolean =
    listOf(description, details, note, reference).any { key in nameKey(it) }

/** `40` finds 40.00 and 40.50, and `40.5` finds 40.50. */
private fun Txn.isFor(typed: String): Boolean = listOfNotNull(amount, originalAmount).any {
    BigDecimal(minorToAmount(abs(it)).toString()).setScale(2).toPlainString().startsWith(typed)
}
