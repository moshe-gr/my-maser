package com.example.mymaser.finance.paper

import com.example.mymaser.document.UNREADABLE_CELL
import com.example.mymaser.finance.statement.isDate
import com.example.mymaser.finance.statement.looksLikeDate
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

/**
 * Payments with their columns told by their numbers, and how many lines like a payment aren't like
 * them. Unless it [isClear], what they have for a balance may be what's owed before each payment.
 */
internal class ProvenRows(
    val rows: List<ScheduleRow>,
    val others: Int,
    val isClear: Boolean,
    /** From the first payment to the last. */
    val lines: Set<Int>
)

private class DatedLine(val at: Int, val day: String, val amounts: List<PaperCell>) {
    val values = amounts.map { parseMoney(it.text)?.minor ?: 0L }
}

/** Fewer values beside a day may be what's over the table, or the day the loan was given. */
private const val MIN_VALUES = 2

/** Whether it's a payment with a day or amounts that may be missing, or can't be read. */
private fun PaperLine.isLikePayment(): Boolean {
    val day = firstOrNull { looksLikeDate(it.text.replace(UNREADABLE_CELL, "1")) }
        ?: firstOrNull { it.text == UNREADABLE_CELL } ?: return false
    return count { it !== day && (parseMoney(it.text) != null || isUnreadable(it.text)) } >=
        MIN_VALUES && count { cell -> cell.text.any(Char::isLetter) } <= 1 &&
        !isTotal()
}

/**
 * How many lines like a payment there are between those [at], or right before or after them, where
 * nothing in the numbers of the others tells that one is missing. Titles may be in between.
 */
private fun List<PaperLine>.missedAround(at: List<Int>, known: Set<Int>): Int {
    fun beside(places: IntProgression) = places.asSequence()
        .filter { place -> this[place].any { cell -> cell.text.any { it.isDigit() || it == '?' } } }
        .takeWhile { it in known || this[it].isLikePayment() }
    val places = beside(at.first() - 1 downTo 0) + beside(at.last() + 1..lastIndex) +
        (at.first()..at.last()).filter { this[it].isLikePayment() }
    return places.count { it !in known }
}

/**
 * The payments of a loan whatever the titles over them say, if any. Only in the right columns does
 * what's left go down by the principal each time, with the principal and the interest coming to the
 * payment. So a bank's schedule the app never saw can be read. Null when no columns agree, or more
 * than one way does.
 */
internal fun provenPayments(lines: List<PaperLine>): ProvenRows? {
    val dated = lines.mapIndexedNotNull { at, line ->
        val day = line.firstOrNull { isDate(it.text) } ?: return@mapIndexedNotNull null
        val amounts = line.filter { it !== day && parseMoney(it.text) != null }
        DatedLine(at, day.text, amounts).takeIf { amounts.size in AMOUNTS }
    }
    // Lines with an empty cell would have the others under wrong columns.
    val usual = dated.groupingBy { it.amounts.size }.eachCount().maxByOrNull { it.value }?.key
    val rows = dated.filter { it.amounts.size == usual }
    val others = dated.size - rows.size
    if (rows.size < MIN_PROVEN_PAYMENTS || others * ROWS_PER_OTHER > rows.size) return null
    val ways = columnsOf(rows.map { it.values })
    val clear = ways.filter { columns ->
        isLeftAfter(rows.map { it.values[columns.getValue(ScheduleColumn.Balance)] })
    }
    val columns = (if (clear.isEmpty()) ways.firstOrNull() else clear.singleOrNull()) ?: return null
    return ProvenRows(
        rows.map { row ->
            columns.mapValues { [_, index] -> row.amounts[index].text } +
                (ScheduleColumn.Day to row.day)
        },
        others + lines.missedAround(rows.map { it.at }, dated.map { it.at }.toSet()),
        isClear = clear.isNotEmpty(),
        lines = (rows.first().at..rows.last().at).toSet()
    )
}

/**
 * Whether [balances] are surely what's left after each payment. When the principal is the same each
 * time, what was owed before it goes down just so, and only the last payment tells: nothing is left
 * after it.
 */
private fun isLeftAfter(balances: List<Long>): Boolean {
    val paidOff = balances.zipWithNext { one, next -> one - next }
    return balances.last() <= ROUNDED ||
        !paidOff.zipWithNext().all { [one, next] -> isNear(one, next) }
}

internal fun isNear(one: Long, other: Long) = abs(one - other) <= ROUNDED

/** Each way in which all of [rows] agree. */
private fun columnsOf(rows: List<List<Long>>): List<Map<ScheduleColumn, Int>> {
    val indices = rows.first().indices
    return indices.filter { index -> isPaidOff(rows.map { it[index] }) }.flatMap { balance ->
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
}

/** Whether [balances] only go down. Nothing is paid off at first when only interest is paid. */
private fun isPaidOff(balances: List<Long>): Boolean = balances.all { it >= 0 } &&
    balances.zipWithNext().all { [one, next] -> next <= one } &&
    balances.zipWithNext().count { [one, next] -> next < one } >= MIN_PROVEN_PAYMENTS - 1
