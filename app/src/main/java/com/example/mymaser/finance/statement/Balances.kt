package com.example.mymaser.finance.statement

import kotlin.math.abs

/** [check] is None when a single balance leaves nothing to compare it with. */
internal data class Balances(
    val check: SumCheck,
    val opening: Long,
    val closing: Long,
    val currency: String,
    /** The places of the rows that lead from one balance to the next one. */
    val proven: Set<Int> = emptySet()
)

/**
 * Follows the running balance over [rows], which may be printed newest or oldest first; only some
 * may have one, such as the last of each day. Null when there are none.
 */
internal fun checkBalances(rows: List<StatementRow>): Balances? {
    val main = rows.withIndex().groupBy { it.value.currency }
        .maxByOrNull { it.value.size }?.value.orEmpty()
    val balances = main.count { it.value.balance != null }
    if (balances == 0) return null
    val [forward, backward] = listOf(main, main.asReversed()).map(::follow)
    val days = main.map { it.value.day }
    val isForward = when {
        days.first() != days.last() && days == days.sorted() -> true

        days.first() != days.last() && days == days.sortedDescending() -> false

        // The days don't tell, so it's the way the balances agree with.
        forward.breaks != backward.breaks -> forward.breaks < backward.breaks

        else -> !days.first().isAfter(days.last())
    }
    if (balances == 1) {
        // Nothing tells which of one day's rows came last.
        val isOrderKnown = days.first() != days.last()
        if (!isOrderKnown && forward.result.closing != backward.result.closing) return null
        return (if (isForward) forward else backward).result.copy(check = SumCheck.None)
    }
    return (if (isForward) forward else backward).result
}

private class Followed(val breaks: Int, val result: Balances)

private fun follow(oldestFirst: List<IndexedValue<StatementRow>>): Followed {
    val currency = oldestFirst.first().value.currency
    val proven = mutableSetOf<Int>()
    val between = mutableListOf<Int>()
    var known: Long? = null
    var opening = 0L
    var since = 0L
    var breaks = 0
    var off: SumCheck.Off? = null
    for ([place, row] in oldestFirst) {
        since += row.amount
        between += place
        val balance = row.balance ?: continue
        val before = known
        if (before == null) {
            opening = balance - since
        } else if (before + since != balance) {
            breaks++
            if (off == null) off = SumCheck.Off(abs(balance - before - since), row.day)
        } else {
            proven += between
        }
        between.clear()
        known = balance
        since = 0L
    }
    val closing = (known ?: 0L) + since
    return Followed(breaks, Balances(off ?: SumCheck.AddsUp, opening, closing, currency, proven))
}
