package com.example.mymaser.ai

import com.example.mymaser.history.History
import com.example.mymaser.history.isMaserDonation
import com.example.mymaser.history.isTaxCreditDonation
import com.example.mymaser.history.localDate
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Collections
import java.util.IdentityHashMap
import kotlin.math.abs

/** A line read from an attached document, such as one donation in a yearly tax report. */
data class DocumentItem(
    val date: LocalDate?,
    val name: String,
    val amount: Double,
    /** Null when the document doesn't say; it's then taken to be the records' currency. */
    val currency: String? = null,
    val reference: String? = null
)

/** Which records a document is compared with. */
enum class RecordSet(val key: String) {
    TaxCredit("tax_credit"),
    AllDonations("all_donations"),
    MaserDonations("maser_donations"),
    Income("income");

    fun includes(entry: History): Boolean = when (this) {
        TaxCredit -> entry.isTaxCreditDonation
        AllDonations -> entry.isDonation
        MaserDonations -> entry.isMaserDonation
        Income -> !entry.isDonation
    }

    companion object {
        fun fromKey(key: String): RecordSet? = entries.firstOrNull { it.key == key }
    }
}

data class ItemMatch(val item: DocumentItem, val record: History)

/** How a document's items line up with the records in [from]..[to]. */
data class Reconciliation(
    val from: LocalDate?,
    val to: LocalDate?,
    val documentTotal: Double,
    /** The compared set's records dated in [from]..[to]. */
    val recordsTotal: Double,
    val matched: List<ItemMatch>,
    val dateDiffers: List<ItemMatch>,
    val amountDiffers: List<ItemMatch>,
    /** Same amount within a few days, but the names don't look alike, e.g. in another script. */
    val nameDiffers: List<ItemMatch>,
    /** Logged as a donation, but not marked as counting for the tax credit. */
    val notMarkedTaxCredit: List<ItemMatch>,
    val onlyInDocument: List<DocumentItem>,
    val onlyInRecords: List<History>,
    /** Items in a currency other than the records', which can't be compared. */
    val otherCurrency: List<DocumentItem>
)

internal const val MATCH_DAYS = 7L
internal const val NAME_DIFFERS_DAYS = 3L
internal const val DATE_DIFFERS_DAYS = 45L
private const val AMOUNT_TOLERANCE = 0.5

/**
 * Pairs each of [items] with at most one of [records], strictest rule first, so repeated
 * identical donations pair up one to one. Without [from] and [to], the range is the whole
 * calendar years the items' dates fall in. [records] must already be in [currency].
 */
fun reconcile(
    items: List<DocumentItem>,
    records: List<History>,
    set: RecordSet,
    currency: String,
    aliases: Map<String, String>,
    zone: ZoneId,
    from: LocalDate? = null,
    to: LocalDate? = null
): Reconciliation {
    val [comparable, otherCurrency] =
        items.partition { it.currency == null || it.currency.equals(currency, ignoreCase = true) }
    val dates = comparable.mapNotNull { it.date }
    val start = from ?: dates.minOrNull()?.withDayOfYear(1)
    val end = to ?: dates.maxOrNull()?.let { it.withDayOfYear(it.lengthOfYear()) }
    val inCurrency = records.filter { it.currency == currency }
    val dayOf = inCurrency.associateWith { it.localDate(zone) }

    fun within(record: History, slack: Long): Boolean {
        val day = dayOf.getValue(record)
        return (start == null || !day.isBefore(start.minusDays(slack))) &&
            (end == null || !day.isAfter(end.plusDays(slack)))
    }

    val candidates = inCurrency.filter { set.includes(it) && within(it, DATE_DIFFERS_DAYS) }
    val unmarked = if (set == RecordSet.TaxCredit) {
        inCurrency.filter { it.isDonation && !it.taxCredit && within(it, DATE_DIFFERS_DAYS) }
    } else {
        emptyList()
    }
    val matcher = Matcher(comparable, dayOf, aliases, isDonation = set != RecordSet.Income)
    with(matcher) {
        val matched = pair(candidates) { item, record, days ->
            sameName(item, record) && sameAmount(item, record) && days <= MATCH_DAYS
        }
        val dateDiffers = pair(candidates) { item, record, days ->
            sameName(item, record) && sameAmount(item, record) && days <= DATE_DIFFERS_DAYS
        }
        val amountDiffers = pair(candidates) { item, record, days ->
            sameName(item, record) && days <= MATCH_DAYS
        }
        val notMarkedByName = pair(unmarked) { item, record, days ->
            sameName(item, record) && sameAmount(item, record) && days <= DATE_DIFFERS_DAYS
        }
        val nameDiffers = pair(candidates) { item, record, days ->
            sameAmount(item, record) && days <= NAME_DIFFERS_DAYS
        }
        val notMarkedByAmount = pair(unmarked) { item, record, days ->
            sameAmount(item, record) && days <= NAME_DIFFERS_DAYS
        }
        val inRange = candidates.filter { within(it, slack = 0) }
        return Reconciliation(
            from = start,
            to = end,
            documentTotal = comparable.sumOf { it.amount },
            recordsTotal = inRange.sumOf { it.amount.toDouble() },
            matched = matched,
            dateDiffers = dateDiffers,
            amountDiffers = amountDiffers,
            nameDiffers = nameDiffers,
            notMarkedTaxCredit = (notMarkedByName + notMarkedByAmount).sortedBy { it.item.date },
            onlyInDocument = unpaired(),
            onlyInRecords = inRange.filter { it !in used }.sortedBy { it.timeStamp },
            otherCurrency = otherCurrency
        )
    }
}

private fun sameAmount(item: DocumentItem, record: History): Boolean =
    abs(item.amount - record.amount) <= AMOUNT_TOLERANCE

private class Matcher(
    items: List<DocumentItem>,
    private val dayOf: Map<History, LocalDate>,
    private val aliases: Map<String, String>,
    private val isDonation: Boolean
) {
    /** Items not paired yet; a document can list the same donation twice. */
    private val left = items.sortedWith(compareBy(nullsLast()) { it.date }).toMutableList()
    /** By identity, since two records can be equal field for field. */
    val used: MutableSet<History> = Collections.newSetFromMap(IdentityHashMap())

    fun sameName(item: DocumentItem, record: History): Boolean =
        sameSource(item.name, record.name, isDonation, aliases)

    /** Days apart; an undated item is taken to be on the record's day. */
    private fun days(item: DocumentItem, record: History): Long =
        item.date?.let { abs(ChronoUnit.DAYS.between(it, dayOf.getValue(record))) } ?: 0L

    /** Closest pairs first; each item and record is paired once. */
    fun pair(
        records: List<History>,
        rule: (DocumentItem, History, Long) -> Boolean
    ): List<ItemMatch> {
        val options = left.indices.flatMap { index ->
            val item = left[index]
            records.filter { it !in used }.mapNotNull { record ->
                val days = days(item, record)
                if (rule(item, record, days)) Triple(index, record, days) else null
            }
        }.sortedWith(compareBy({ it.third }, { abs(left[it.first].amount - it.second.amount) }))
        val taken = mutableSetOf<Int>()
        val pairs = mutableListOf<ItemMatch>()
        options.forEach { [index, record, _] ->
            if (index in taken || record in used) return@forEach
            taken += index
            used += record
            pairs += ItemMatch(left[index], record)
        }
        val remaining = left.filterIndexed { index, _ -> index !in taken }
        left.clear()
        left += remaining
        return pairs.sortedWith(compareBy(nullsLast()) { it.item.date })
    }

    fun unpaired(): List<DocumentItem> = left.toList()
}
