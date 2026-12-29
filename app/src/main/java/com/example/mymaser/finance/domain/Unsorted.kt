package com.example.mymaser.finance.domain

import kotlin.math.abs

/** Transactions with no category that one choice is likely right for, newest first. */
class Unsorted(
    val txns: List<SortedTxn>,
    /** In the main currency, or null without a rate. */
    val total: Long?,
    /** Whether the choice may go for all of its name, or else it's for the only one of [txns]. */
    val isNamed: Boolean
) {
    val latest: SortedTxn get() = txns.first()

    /** In the currency of [latest], or null when they aren't all in it. */
    val ownTotal: Long?
        get() = txns.sumOf { it.counted }
            .takeIf { txns.all { it.txn.currency == latest.txn.currency } }
}

private val SortedTxn.isUnsorted get() = category == null && counted != 0L

/** Whether [unsorted] has any, without the work of putting them together. */
val Money.hasUnsorted: Boolean get() = sorted.any { it.isUnsorted }

/** What counts and nothing tells what it's for, the largest first. */
fun Money.unsorted(): List<Unsorted> {
    val [named, others] = sorted.filter { it.isUnsorted }.partition { it.isNamed }
    val byName = named.groupBy { it.txn.ruleKeys(it.kind).toSet() }.values
    return (byName.map { it to true } + others.map { listOf(it) to false })
        .map { [txns, isNamed] ->
            val amounts = txns.map { convert(it.counted, it.txn.currency, it.countedOn) }
            Unsorted(
                txns,
                amounts.filterNotNull().sum().takeIf { null !in amounts },
                isNamed
            )
        }.sortedByDescending { abs(it.total ?: 0) }
}

/**
 * Whether what it's for is likely true of the next of its name. One transfer or cheque says little
 * about the next, which may be to someone else. What a card company pays may be a refund the next
 * time.
 */
internal val SortedTxn.isNamed: Boolean
    get() {
        val key = shopKey(txn.description)
        val isOfCard = category == Category.CardPayment || (category == null && namesCard(key))
        return key.isNotEmpty() && !isOfCard && !saysNoName(key)
    }
