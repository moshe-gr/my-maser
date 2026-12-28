package com.example.mymaser.finance.paper

import com.example.mymaser.finance.statement.isDate
import com.example.mymaser.finance.statement.parseMoney
import kotlin.math.abs

/** Fewer payments may agree with wrong columns by chance. */
private const val MIN_PROVEN_PAYMENTS = 4

/** One dated line in so many may be something else, such as a remark. */
private const val ROWS_PER_OTHER = 10

/** Amounts of a row are each rounded by themselves. */
private const val ROUNDED = 3L

/** The balance and two of its parts, and beside them numbers, rates or fees. */
private val AMOUNTS = 3..10

/** Payments with their columns told by their numbers, and how many dated lines aren't like them. */
internal class ProvenRows(val rows: List<ScheduleRow>, val others: Int)

private class DatedLine(val day: String, val amounts: List<PaperCell>) {
    val values = amounts.map { parseMoney(it.text)?.minor ?: 0L }
}

/**
 * The payments of a loan whatever the titles over them say, if any. Only in the right columns does
 * what's left go down by the principal each time, with the principal and the interest coming to the
 * payment. So a bank's schedule the app never saw can be read. Null when no columns agree, or more
 * than one way does.
 */
internal fun provenPayments(lines: List<PaperLine>): ProvenRows? {
    val dated = lines.mapNotNull { line ->
        val day = line.firstOrNull { isDate(it.text) } ?: return@mapNotNull null
        val amounts = line.filter { it !== day && parseMoney(it.text) != null }
        DatedLine(day.text, amounts).takeIf { amounts.size in AMOUNTS }
    }
    // Lines with an empty cell would have the others under wrong columns.
    val usual = dated.groupingBy { it.amounts.size }.eachCount().maxByOrNull { it.value }?.key
    val rows = dated.filter { it.amounts.size == usual }
    val others = dated.size - rows.size
    if (rows.size < MIN_PROVEN_PAYMENTS || others * ROWS_PER_OTHER > rows.size) return null
    val columns = columnsOf(rows.map { it.values }) ?: return null
    return ProvenRows(
        rows.map { row ->
            columns.mapValues { [_, index] -> row.amounts[index].text } +
                (ScheduleColumn.Day to row.day)
        },
        others
    )
}

private fun isNear(one: Long, other: Long) = abs(one - other) <= ROUNDED

private fun columnsOf(rows: List<List<Long>>): Map<ScheduleColumn, Int>? {
    val indices = rows.first().indices
    val ways = indices.filter { index -> isPaidOff(rows.map { it[index] }) }.flatMap { balance ->
        val paidOff = rows.zipWithNext { one, next -> one[balance] - next[balance] }
        // What the first one paid off isn't known, as nothing is printed before it.
        val paid = rows.drop(1)

        fun agrees(isRight: (row: List<Long>, paidOff: Long) -> Boolean) =
            paid.indices.all { isRight(paid[it], paidOff[it]) }

        val others = indices - balance
        val principals = others.filter { index -> agrees { row, off -> isNear(row[index], off) } }
        val parts = others.flatMap { payment -> (others - payment).map { payment to it } }
            .filter { [payment, interest] ->
                rows.all { it[interest] >= 0 && it[payment] >= it[interest] } &&
                    rows.any { it[interest] > 0 } &&
                    agrees { row, off -> isNear(row[payment] - row[interest], off) }
            }
        parts.flatMap { [payment, interest] ->
            val found = mapOf(
                ScheduleColumn.Balance to balance,
                ScheduleColumn.Payment to payment,
                ScheduleColumn.Interest to interest
            )
            (principals - payment - interest).map { found + (ScheduleColumn.Principal to it) }
                .ifEmpty { listOf(found) }
        }
    }
    return ways.singleOrNull()
}

/** Whether [balances] only go down. Nothing is paid off at first when only interest is paid. */
private fun isPaidOff(balances: List<Long>): Boolean = balances.all { it >= 0 } &&
    balances.zipWithNext().all { [one, next] -> next <= one } &&
    balances.zipWithNext().count { [one, next] -> next < one } >= MIN_PROVEN_PAYMENTS - 1
