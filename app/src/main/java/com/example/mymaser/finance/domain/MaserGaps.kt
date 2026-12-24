package com.example.mymaser.finance.domain

import com.example.mymaser.ai.ExtractedEntry
import com.example.mymaser.ai.ReviewEntry
import com.example.mymaser.ai.aliasKey
import com.example.mymaser.ai.prepareReview
import com.example.mymaser.currency.SupportedCurrency
import com.example.mymaser.finance.data.ShopRule
import com.example.mymaser.finance.statement.MASK
import com.example.mymaser.finance.statement.minorToAmount
import com.example.mymaser.finance.statement.visible
import com.example.mymaser.history.History
import com.example.mymaser.history.localDate
import com.example.mymaser.settings.MaserBasis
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

/** Money that came in, rather than back or from another place of the user's own. */
val SortedTxn.isIncome: Boolean get() = flow == CategoryFlow.In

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

/** What an entry for it may say: the amount charged, or what was given in another currency. */
private fun SortedTxn.amounts(): Set<Pair<String, Long>> = setOfNotNull(
    txn.currency to abs(txn.amount),
    // Of an installment it's the price of the whole.
    txn.originalAmount?.takeIf { txn.installment == null }
        ?.let { (txn.originalCurrency ?: txn.currency) to abs(it) }
)

/** What an entry for all the installments of it together may say. */
private fun SortedTxn.wholeAmounts(): Set<Pair<String, Long>> = setOfNotNull(
    txn.currency to abs(txn.amount) * (txn.installments ?: 1),
    txn.originalAmount?.let { (txn.originalCurrency ?: txn.currency) to abs(it) }
)

/** What tells apart what was bought, which the installments of one purchase share. */
private fun SortedTxn.purchase(): List<Any?> = if (txn.installments == null) {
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

private fun History.minor() = (amount.toDouble() * MINOR_PER_UNIT).roundToLong()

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

    fun distance(one: SortedTxn, entry: History): Long = minOf(
        abs(ChronoUnit.DAYS.between(one.countedOn, days.getValue(entry.id))),
        abs(ChronoUnit.DAYS.between(one.txn.day, days.getValue(entry.id)))
    )

    fun within(one: SortedTxn) = if (one.isIncome) INCOME_DAYS else DONATION_DAYS
    val entries = history.groupBy { it.isDonation }
    // Added from here, whatever the user made of the entry since.
    val byId = history.associateBy { it.id }
    val linked = sorted.filter {
        it.txn.maserEntry?.let(byId::get)?.isDonation == !it.isIncome
    }.associate { it.txn.id to it.txn.maserEntry!! }
    val recorded = linked.keys.toMutableSet()
    // What each entry is for: a transaction, or a purchase with all of its installments.
    val taken = sorted.filter { it.txn.id in linked }
        .associate { linked.getValue(it.txn.id) to it.purchase() }.toMutableMap()
    // One entry stands for one transaction, so the second of two equal ones is still found missing.
    candidates.filter { it.txn.id !in linked }.flatMap { one ->
        val amounts = one.amounts()
        val net = abs(one.txn.amount)
        entries[!one.isIncome].orEmpty().mapNotNull { entry ->
            val isExact = entry.currency to entry.minor() in amounts
            val isGross = needsPayslip(one) && entry.currency == one.txn.currency &&
                entry.minor() in net..(net * MAX_GROSS).toLong()
            Possible(one, entry, isExact, distance(one, entry))
                .takeIf { (isExact || isGross) && it.days <= within(one) }
        }
    }.sortedWith(compareBy({ !it.isExact }, { it.days })).forEach {
        if (it.one.txn.id in recorded || it.entry.id in taken) return@forEach
        recorded += it.one.txn.id
        taken[it.entry.id] = it.one.purchase()
    }
    // A donation in installments may have been written down once, with all it comes to. The same
    // payment of it twice means that there were two such donations.
    val covered = mutableSetOf<Pair<Int, Int?>>()
    candidates.filter { !it.isIncome && it.txn.installments != null }.forEach { one ->
        val whole = one.wholeAmounts()
        val purchase = one.purchase()
        val entry = entries[true].orEmpty().firstOrNull {
            it.currency to it.minor() in whole && distance(one, it) <= DONATION_DAYS &&
                taken.getOrDefault(it.id, purchase) == purchase &&
                it.id to one.txn.installment !in covered
        } ?: return@forEach
        recorded += one.txn.id
        taken[entry.id] = purchase
        covered += entry.id to one.txn.installment
    }

    val start = days.values.minOrNull()?.let { maxOf(it, today.minusYears(1)) }
        ?: today.minusDays(WITHOUT_RECORDS_DAYS)
    val [salaries, missing] = candidates.filter {
        !it.txn.isNotMaser && it.txn.maserEntry == null && it.txn.id !in recorded &&
            !it.countedOn.isBefore(start)
    }.sortedBy { it.countedOn }.partition(::needsPayslip)
    return MaserGaps(
        missing = missing,
        salaries = salaries,
        recorded = recorded,
        entries = taken.keys
    )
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
            amount = minorToAmount(abs(one.txn.amount)).toFloat(),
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
            isUnsure = one.category == null,
            loggedAs = entry.loggedAs?.takeIf { it.id !in taken },
            // A document may list a receipt twice, but these are two that were paid.
            repeat = false
        )
    }
}
