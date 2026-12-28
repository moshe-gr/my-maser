package com.example.mymaser.finance

import com.example.mymaser.ai.reading.ExtractedEntry
import com.example.mymaser.ai.review.ReviewEntry
import com.example.mymaser.ai.review.aliasKey
import com.example.mymaser.ai.review.names
import com.example.mymaser.ai.review.prepareReview
import com.example.mymaser.currency.SupportedCurrency
import com.example.mymaser.finance.data.FinanceSnapshot
import com.example.mymaser.finance.data.ShopRule
import com.example.mymaser.finance.data.Txn
import com.example.mymaser.finance.domain.Category
import com.example.mymaser.finance.domain.CategoryFlow
import com.example.mymaser.finance.domain.DonationNames
import com.example.mymaser.finance.domain.MINOR_PER_UNIT
import com.example.mymaser.finance.domain.SortedTxn
import com.example.mymaser.finance.domain.isMoneyIn
import com.example.mymaser.finance.domain.ruleKey
import com.example.mymaser.finance.domain.shopKey
import com.example.mymaser.finance.domain.sortTxns
import com.example.mymaser.finance.statement.MASK
import com.example.mymaser.finance.statement.minorToAmount
import com.example.mymaser.finance.statement.visible
import com.example.mymaser.history.History
import com.example.mymaser.history.localDate
import com.example.mymaser.preferences.MaserBasis
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.roundToLong

/** Income and donations of the statements against the maser records. */
data class MaserGaps(
    /** Not in the records as far as can be told, oldest first. */
    val missing: List<SortedTxn> = emptyList(),
    /**
     * Salaries not in the records, whose payslips are needed: the user counts maser from the gross
     * pay, and what reaches the bank is the net.
     */
    val salaries: List<SortedTxn> = emptyList(),
    /** Those that are in the records, by id. */
    val recorded: Set<Long> = emptySet(),
    /** The ids of the entries that are for those, and so not for the missing ones. */
    val entries: Set<Int> = emptySet()
) {
    val incomes: Int get() = missing.count { it.isIncome }
    val donations: Int get() = missing.size - incomes
}

/** Came from someone and nothing tells what for, so it may be income or not. */
private val SortedTxn.isUnexplained: Boolean
    get() = category == Category.Transfer && !isDecided && !isBetweenOwn

/**
 * Money that came in, rather than back or from another place of the user's own. The month doesn't
 * count a transfer as income, but it's better to ask about one than to miss its maser.
 */
val SortedTxn.isIncome: Boolean
    get() = flow == CategoryFlow.In || (isUnexplained && isMoneyIn(txn.amount, kind))

private val SortedTxn.isDonation get() = category == Category.Donations && txn.amount < 0

/** Whether it may belong in the maser records. */
val SortedTxn.isForMaser: Boolean
    get() = (isIncome || isDonation) && counted != 0L &&
        SupportedCurrency.fromCode(txn.currency) != null

/** A donation is written down around the day it's given, and charged within a few. */
private const val DONATION_DAYS = 5L

/** A payslip may be dated at the end of the month, and the salary paid on the 10th. */
private const val INCOME_DAYS = 15L

/** The most a gross salary can be of its net. */
private const val MAX_GROSS = 2.5

/** Older ones than the records reach may have been left out of them on purpose. */
private const val WITHOUT_RECORDS_DAYS = 60L

/** Whether it's only a part of what was bought. "1 of 1" is all of it. */
private val Txn.isInParts get() = (installments ?: 1) > 1

/** What an entry for it may say: the amount charged, or what was given in another currency. */
private fun Txn.amounts(): Set<Pair<String, Long>> = setOfNotNull(
    currency to abs(amount),
    // Of an installment it's the price of the whole.
    originalAmount?.takeIf { !isInParts }
        ?.let { (originalCurrency ?: currency) to abs(it) }
)

/** What an entry for all the installments of it together may say. */
private fun Txn.wholeAmounts(): Set<Pair<String, Long>> = setOfNotNull(
    currency to abs(amount) * (installments ?: 1),
    originalAmount?.let { (originalCurrency ?: currency) to abs(it) }
)

/**
 * What a card company paid may be written down whole, or without what refunds explain of it. Either
 * is for the same money, so the rest isn't offered beside it.
 */
private fun SortedTxn.amounts(): Set<Pair<String, Long>> =
    txn.amounts() + (txn.currency to abs(counted))

/** What was added for it, from either statement that lists it. */
private fun SortedTxn.addedEntries(): List<Int> = listOfNotNull(txn.maserEntry, twin?.maserEntry)

/** Whether the user decided about it, in either statement that lists it. */
private val SortedTxn.isDecidedForMaser
    get() = addedEntries().isNotEmpty() || txn.isNotMaser || twin?.isNotMaser == true

/** What tells apart what was bought, which the installments of one purchase share. */
private fun SortedTxn.purchase(): List<Any?> = if (!txn.isInParts) {
    listOf(txn.id)
} else {
    listOf(
        txn.accountId,
        txn.day,
        txn.installments,
        txn.originalAmount,
        shopKey(txn.description)
    )
}

/** An entry that may be for [one]. */
private class Possible(val one: SortedTxn, val entry: History, val isExact: Boolean, val days: Long)

private fun daysFrom(day: LocalDate, one: Txn, countedOn: LocalDate): Long = minOf(
    abs(ChronoUnit.DAYS.between(countedOn, day)),
    abs(ChronoUnit.DAYS.between(one.day, day))
)

private fun daysFor(isIncome: Boolean) = if (isIncome) INCOME_DAYS else DONATION_DAYS

private fun History.minor() = (amount * MINOR_PER_UNIT).roundToLong()

/** What of [sorted] isn't in [history], from when its records start and at most a year back. */
fun findMaserGaps(
    sorted: List<SortedTxn>,
    history: List<History>,
    basis: MaserBasis,
    today: LocalDate,
    zone: ZoneId
): MaserGaps {
    val candidates = sorted.filter { it.isForMaser && !it.countedOn.isAfter(today) }
    val days = history.associate { it.id to it.localDate(zone) }

    fun needsPayslip(one: SortedTxn) = basis == MaserBasis.Gross && one.category == Category.Salary

    fun distance(one: SortedTxn, entry: History): Long =
        daysFrom(days.getValue(entry.id), one.txn, one.countedOn)
    val entries = history.groupBy { it.isDonation }
    // Added from here, whatever the user made of the entry since. One that a card's statement lists
    // too is that one's.
    val byId = history.associateBy { it.id }
    val linked = sorted.filter { it.counted != 0L }.flatMap { one ->
        one.addedEntries().filter { byId[it]?.isDonation == !one.isIncome }.map { it to one }
    }
    val linkedIds = linked.map { [_, one] -> one.txn.id }.toSet()
    val recorded = linkedIds.toMutableSet()
    // What each entry is for: a transaction, or a purchase with all of its installments.
    val taken = linked.associate { [entry, one] -> entry to one.purchase() }.toMutableMap()
    // One entry stands for one transaction, so the second of two equal ones is still found missing.
    candidates.filter { it.txn.id !in linkedIds }.flatMap { one ->
        val amounts = one.amounts()
        val net = abs(one.txn.amount)
        entries[!one.isIncome].orEmpty().mapNotNull { entry ->
            val isExact = entry.currency to entry.minor() in amounts
            val isGross = needsPayslip(one) && entry.currency == one.txn.currency &&
                entry.minor() in net..(net * MAX_GROSS).toLong()
            Possible(one, entry, isExact, distance(one, entry))
                .takeIf { (isExact || isGross) && it.days <= daysFor(one.isIncome) }
        }
    }.sortedWith(compareBy({ !it.isExact }, { it.days })).forEach {
        if (it.one.txn.id in recorded || it.entry.id in taken) return@forEach
        recorded += it.one.txn.id
        taken[it.entry.id] = it.one.purchase()
    }
    // A donation in installments may have been written down once, with all it comes to. The same
    // payment of it twice means that there were two such donations. The first of them tell which
    // purchase an entry is for, and the later ones may be charged long after it.
    val covered = mutableSetOf<Pair<Int, Int?>>()
    candidates.filter { !it.isIncome && it.txn.isInParts }
        .sortedWith(compareBy({ it.txn.id !in linkedIds }, { it.countedOn }))
        .forEach { one ->
            val whole = one.txn.wholeAmounts()
            val purchase = one.purchase()
            val entry = entries[true].orEmpty().firstOrNull {
                val isForIt = when (taken[it.id]) {
                    null -> distance(one, it) <= DONATION_DAYS
                    else -> taken[it.id] == purchase
                }
                isForIt && it.currency to it.minor() in whole &&
                    it.id to one.txn.installment !in covered
            } ?: return@forEach
            recorded += one.txn.id
            taken[entry.id] = purchase
            covered += entry.id to one.txn.installment
        }

    val start = days.values.minOrNull()?.let { maxOf(it, today.minusYears(1)) }
        ?: today.minusDays(WITHOUT_RECORDS_DAYS)
    val [salaries, missing] = candidates.filter {
        !it.isDecidedForMaser && it.txn.id !in recorded && !it.countedOn.isBefore(start)
    }.sortedBy { it.countedOn }.partition(::needsPayslip)
    return MaserGaps(
        missing = missing,
        salaries = salaries,
        recorded = recorded,
        entries = taken.keys
    )
}

/**
 * The [backup] without links to entries that aren't theirs. The maser records are backed up
 * and restored apart from Finances, so an id may be of no entry by now, or of another. One the user
 * changed since stays as long as it's around the day and about as much: a gross salary is more than
 * its net. The day has to fit even for the same amount, as many give or get the same each month.
 */
fun withoutLostEntries(
    backup: FinanceSnapshot,
    history: List<History>,
    zone: ZoneId
): FinanceSnapshot {
    val byId = history.associateBy { it.id }
    val names = DonationNames(history.names(isDonation = true))
    val [accounts, statements, txns, _, rules] = backup
    val sorted = sortTxns(accounts, statements, txns, rules, names::isIn).associateBy { it.txn.id }

    fun isFor(one: SortedTxn, entry: History): Boolean {
        val isIncome = one.txn.amount > 0
        val amount = entry.minor().toDouble()
        val isAsMuch = (one.amounts() + one.txn.wholeAmounts()).any { [currency, of] ->
            currency == entry.currency && amount in of / MAX_GROSS..of * MAX_GROSS
        }
        return entry.isDonation != isIncome && isAsMuch &&
            daysFrom(entry.localDate(zone), one.txn, one.countedOn) <= daysFor(isIncome)
    }
    val kept = txns.map { txn ->
        val entry = byId[txn.maserEntry]
        val one = sorted[txn.id]
        if (entry != null && one != null && isFor(one, entry)) txn else txn.copy(maserEntry = null)
    }
    return backup.copy(txns = kept)
}

private val MASKED_NUMBER = Regex("$MASK\\d*")
private val SPACES = Regex("\\s+")

/** A bank's description as a name to save, without what's kept of an account's number. */
private fun nameIn(description: String): String =
    description.visible().replace(MASKED_NUMBER, " ").replace(SPACES, " ").trim()

/**
 * Transactions as entries for the maser records, under the user's own names for them where known.
 * [rules] hold those the user gave before, and [aliases] the ones from documents. [taken] are the
 * ids of entries that are for other transactions, so they don't say that one of these is logged.
 */
fun toReview(
    txns: List<SortedTxn>,
    rules: List<ShopRule>,
    aliases: Map<String, String>,
    history: List<History>,
    now: ZonedDateTime,
    taken: Set<Int> = emptySet()
): List<ReviewEntry> {
    val names = rules.associate { it.key to it.maserName }
    val entries = txns.map { one ->
        ExtractedEntry(
            isDonation = !one.isIncome,
            name = nameIn(one.txn.description),
            // Without what a card's refunds explain of what its company paid in.
            amount = minorToAmount(abs(one.counted)),
            currency = one.txn.currency,
            date = one.countedOn
        )
    }
    val taught = txns.zip(entries).mapNotNull { [one, entry] ->
        val name = one.txn.ruleKey(one.kind)?.let(names::get) ?: return@mapNotNull null
        aliasKey(entry.isDonation, entry.name) to name
    }
    return prepareReview(entries, history, aliases + taught, now).zip(txns) { entry, one ->
        entry.copy(
            sourceId = one.txn.id,
            isUnsure = one.category == null || one.isUnexplained,
            loggedAs = entry.loggedAs?.takeIf { it.id !in taken },
            // A document may list a receipt twice, but these are two that were paid.
            repeat = false
        )
    }
}
