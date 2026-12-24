package com.example.mymaser.finance.domain

import com.example.mymaser.ai.ExtractedEntry
import com.example.mymaser.ai.ReviewEntry
import com.example.mymaser.ai.aliasKey
import com.example.mymaser.ai.prepareReview
import com.example.mymaser.currency.SupportedCurrency
import com.example.mymaser.finance.data.MaserMark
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
    val recorded: Set<Long> = emptySet()
) {
    val incomes: Int get() = missing.count { it.isIncome }
    val donations: Int get() = missing.size - incomes
}

/** Money that came in, rather than back or from another place of the user's own. */
val SortedTxn.isIncome: Boolean get() = flow == CategoryFlow.In

private val SortedTxn.isDonation get() = category == Category.Donations && txn.amount < 0

/** Whether it may belong in the maser records. */
val SortedTxn.isForMaser: Boolean
    get() = (isIncome || isDonation) && SupportedCurrency.fromCode(txn.currency) != null

/** A donation is written down around the day it's given, and charged within a few. */
private const val DONATION_DAYS = 5L

/** A payslip may be dated at the end of the month, and the salary paid on the 10th. */
private const val INCOME_DAYS = 15L

/** The most a gross salary can be of its net. */
private const val MAX_GROSS = 2.5

/** Older ones than the records reach may have been left out of them on purpose. */
private const val WITHOUT_RECORDS_DAYS = 60L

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

    val entries = history.groupBy { it.isDonation to it.currency }
    val pairs = candidates.flatMap { one ->
        val amount = abs(one.txn.amount)
        entries[!one.isIncome to one.txn.currency].orEmpty().mapNotNull { entry ->
            val isSame = entry.minor() == amount ||
                (needsPayslip(one) && entry.minor() in amount..(amount * MAX_GROSS).toLong())
            val within = if (one.isIncome) INCOME_DAYS else DONATION_DAYS
            val days = distance(one, entry)
            if (isSame && days <= within) Triple(one, entry, days) else null
        }
    }.sortedBy { it.third }
    // One entry stands for one transaction, so the second of two equal ones is still found missing.
    val recorded = mutableSetOf<Long>()
    val taken = mutableSetOf<Int>()
    pairs.forEach { [one, entry, _] ->
        if (one.txn.id in recorded || entry.id in taken) return@forEach
        recorded += one.txn.id
        taken += entry.id
    }
    // A donation in installments may have been written down once, with all it comes to.
    candidates.filter { !it.isIncome && it.txn.installments != null }.forEach { one ->
        val whole = setOfNotNull(
            abs(one.txn.amount) * (one.txn.installments ?: 1),
            one.txn.originalAmount?.takeIf { one.txn.originalCurrency == null }
        )
        val isThere = entries[true to one.txn.currency].orEmpty()
            .any { it.minor() in whole && distance(one, it) <= DONATION_DAYS }
        if (isThere) recorded += one.txn.id
    }

    val start = days.values.minOrNull()?.let { maxOf(it, today.minusYears(1)) }
        ?: today.minusDays(WITHOUT_RECORDS_DAYS)
    val [salaries, missing] = candidates.filter {
        it.txn.maser == null && it.txn.id !in recorded && !it.countedOn.isBefore(start)
    }.sortedBy { it.countedOn }.partition(::needsPayslip)
    return MaserGaps(
        missing = missing,
        salaries = salaries,
        recorded = recorded + sorted.filter { it.txn.maser == MaserMark.Added }.map { it.txn.id }
    )
}

private val MASKED_NUMBER = Regex("$MASK\\d*")
private val SPACES = Regex("\\s+")

/** A bank's description as a name to save, without what's kept of an account's number. */
private fun nameIn(description: String): String =
    description.visible().replace(MASKED_NUMBER, " ").replace(SPACES, " ").trim()

/**
 * Transactions as entries for the maser records, under the user's own names for them where known.
 * [rules] hold those the user gave before, and [aliases] the ones from documents.
 */
fun toReview(
    txns: List<SortedTxn>,
    rules: List<ShopRule>,
    aliases: Map<String, String>,
    history: List<History>,
    now: ZonedDateTime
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
        entry.copy(sourceId = one.txn.id, isUnsure = one.category == null)
    }
}
