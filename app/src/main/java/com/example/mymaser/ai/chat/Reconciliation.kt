package com.example.mymaser.ai.chat

import com.example.mymaser.ai.query.includes
import com.example.mymaser.ai.reading.receiptKey
import com.example.mymaser.ai.review.aliasKey
import com.example.mymaser.ai.review.byContainment
import com.example.mymaser.ai.review.sameSource
import com.example.mymaser.ai.review.spellingKey
import com.example.mymaser.history.History
import com.example.mymaser.history.isMaserDonation
import com.example.mymaser.history.isTaxCreditDonation
import com.example.mymaser.history.localDate
import java.time.LocalDate
import java.time.YearMonth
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

data class ItemMatch(val item: DocumentItem, val record: History) {
    /** The document's receipt number, when the record has none yet. */
    val newReceipt: String? get() = item.reference?.takeIf { record.receipt.isBlank() }

    val receiptDiffers: Boolean
        get() = item.reference != null && record.receipt.isNotBlank() &&
            receiptKey(item.reference) != receiptKey(record.receipt)

    val amountsDiffer: Boolean get() = !sameAmount(item, record)
}

/** One organisation's or payer's part of [Reconciliation]'s two totals. */
data class NameComparison(
    /** The user's name for it when there's one, else the document's. */
    val name: String,
    val items: List<DocumentItem>,
    val records: List<History>,
    /** Its donations not marked as tax credit, left out of [records]. */
    val notMarkedTaxCredit: List<History>
) {
    val documentTotal: Double get() = items.sumOf { it.amount }
    val recordsTotal: Double get() = records.sumOf { it.amount }
}

/** How a document's items line up with the records in [from]..[to], when it covers a period. */
data class Reconciliation(
    /** Null when there's no period: only records matching the items were looked for. */
    val from: LocalDate?,
    val to: LocalDate?,
    val documentTotal: Double,
    /** The compared set's records dated in [from]..[to], or without a period only the paired ones. */
    val recordsTotal: Double,
    val matched: List<ItemMatch>,
    /** Also records a few days off but outside the period, since [recordsTotal] leaves them out. */
    val dateDiffers: List<ItemMatch>,
    val amountDiffers: List<ItemMatch>,
    /** Same amount within a few days, but the names don't look alike, e.g. in another script. */
    val nameDiffers: List<ItemMatch>,
    /** Logged as a donation, but not marked as counting for the tax credit. */
    val notMarkedTaxCredit: List<ItemMatch>,
    val onlyInDocument: List<DocumentItem>,
    /** Always empty without a period, when a missing record means nothing. */
    val onlyInRecords: List<History>,
    /** Items in a currency other than the records', which can't be compared. */
    val otherCurrency: List<DocumentItem>,
    /** Items dated outside the period asked for, left out of [documentTotal]. */
    val outsidePeriod: List<DocumentItem>,
    /** Both totals split by name, the biggest differences first. */
    val byName: List<NameComparison>
) {
    val pairs: List<ItemMatch>
        get() = matched + dateDiffers + amountDiffers + nameDiffers + notMarkedTaxCredit

    /** Whether [day] is in the period; every day is when there's none. */
    fun covers(day: LocalDate): Boolean =
        (from == null || !day.isBefore(from)) && (to == null || !day.isAfter(to))

    /** Whether [match]'s record is dated well away from its item, or outside the period. */
    fun datesDiffer(match: ItemMatch, zone: ZoneId): Boolean {
        val day = match.record.localDate(zone)
        return !covers(day) || (match.item.date?.let { daysBetween(it, day) } ?: 0L) > MATCH_DAYS
    }
}

/**
 * The same money on both sides, split differently: one receipt for several [records], or one record
 * for several [items]. Adding or changing entries item by item would count it twice.
 */
internal data class SplitMoney(val items: List<DocumentItem>, val records: List<History>)

internal const val MATCH_DAYS = 7L
internal const val NAME_DIFFERS_DAYS = 3L
internal const val DATE_DIFFERS_DAYS = 45L

/** A monthly donation further off than this, in another month, is likelier to be that month's. */
internal const val REPEATING_DATE_DIFFERS_DAYS = 15L

/** Two months: how far around an item to look for the same donation in other months. */
private const val REPEAT_WINDOW_DAYS = 62L
private const val AMOUNT_TOLERANCE = 0.5

/** How far into the next year a receipt may still be for the year before. */
private const val YEARLY_RECEIPT_MONTHS = 3L

/**
 * Pairs each of [items] with at most one of [records], strictest rule first, so repeated
 * identical donations pair up one to one. [from] and [to] are the period the document covers. Without
 * them, a tax credit document with several dates covers the whole calendar years they fall in, and
 * any other has no period. Separate [receipts] say nothing about other organisations, so only
 * records under the names on them are looked for in the period. The items' references pair them only
 * when they're [receiptNumbers], not a bank's own. [records] must already be in [currency].
 */
fun reconcile(
    items: List<DocumentItem>,
    records: List<History>,
    set: RecordSet,
    currency: String,
    aliases: Map<String, String>,
    zone: ZoneId,
    from: LocalDate? = null,
    to: LocalDate? = null,
    receipts: Boolean = false,
    receiptNumbers: Boolean = true
): Reconciliation {
    val dates = items.mapNotNull { it.date }
    val yearly = set == RecordSet.TaxCredit && dates.size > 1
    val start = from ?: if (yearly) dates.min().withDayOfYear(1) else null
    val end = to ?: if (yearly) dates.max().let { it.withDayOfYear(it.lengthOfYear()) } else null
    val hasPeriod = start != null || end != null

    fun within(day: LocalDate, slack: Long = 0): Boolean =
        (start == null || !day.isBefore(start.minusDays(slack))) &&
            (end == null || !day.isAfter(end.plusDays(slack)))

    val [inPeriod, outsidePeriod] = items.partition { it.date == null || within(it.date) }
    val [comparable, otherCurrency] = inPeriod
        .partition { it.currency == null || it.currency.equals(currency, ignoreCase = true) }
    val inCurrency = records.filter { it.currency == currency }
    val dayOf = inCurrency.associateWith { it.localDate(zone) }
    val nearby = inCurrency.filter { within(dayOf.getValue(it), DATE_DIFFERS_DAYS) }

    val candidates = nearby.filter { set.includes(it) }
    val unmarked = if (set == RecordSet.TaxCredit) {
        nearby.filter { it.isDonation && !it.taxCredit }
    } else {
        emptyList()
    }
    val candidateSet = Collections.newSetFromMap(IdentityHashMap<History, Boolean>())
        .apply { addAll(candidates) }
    val matcher = Matcher(comparable, dayOf, aliases, isDonation = set != RecordSet.Income)
    with(matcher) {
        // The surest sign, so a same-sized donation from another week doesn't take the item.
        val byReceipt = if (receiptNumbers) pairByReceipt(candidates + unmarked) else emptyList()
        val [receiptUnmarked, receiptMarked] = byReceipt.partition { it.record !in candidateSet }
        val [receiptSameAmount, receiptAmountDiffers] =
            receiptMarked.partition { sameAmount(it.item, it.record) }
        val [receiptExact, receiptDateDiffers] = receiptSameAmount.partition {
            val day = dayOf.getValue(it.record)
            within(day) && (it.item.date == null || daysBetween(it.item.date, day) <= MATCH_DAYS)
        }
        val exact = receiptExact + pair(candidates, MATCH_DAYS) { item, record, _ ->
            within(dayOf.getValue(record)) && sameAmount(item, record) && sameName(item, record)
        }
        // Before the looser rules, so another marked donation doesn't take the item.
        val exactUnmarked = pair(unmarked, MATCH_DAYS) { item, record, _ ->
            sameAmount(item, record) && sameName(item, record)
        }
        val dateDiffers =
            receiptDateDiffers + pair(candidates, DATE_DIFFERS_DAYS) { item, record, days ->
                sameAmount(item, record) && sameName(item, record) && isSameOne(item, record, days)
            }
        val undated = pairUndated(candidates.filter { within(dayOf.getValue(it)) })
        val amountDiffers = receiptAmountDiffers + pair(candidates, MATCH_DAYS) { item, record, _ ->
            sameName(item, record)
        }
        val farUnmarked = pair(unmarked, DATE_DIFFERS_DAYS) { item, record, days ->
            sameAmount(item, record) && sameName(item, record) && isSameOne(item, record, days)
        }
        val undatedUnmarked = pairUndated(unmarked.filter { within(dayOf.getValue(it)) })
        val nameDiffers = pair(candidates, NAME_DIFFERS_DAYS) { item, record, _ ->
            sameAmount(item, record)
        }
        val unmarkedByAmount = pair(unmarked, NAME_DIFFERS_DAYS) { item, record, _ ->
            sameAmount(item, record)
        }
        val matched = (exact + undated).byDate()

        fun inScope(record: History) = within(dayOf.getValue(record)) &&
            (!receipts || record in used || comparable.any { sameName(it, record) })
        val compared = if (hasPeriod) {
            candidates.filter(::inScope)
        } else {
            (matched + dateDiffers + amountDiffers + nameDiffers).map { it.record }
        }
        val notMarked =
            (receiptUnmarked + exactUnmarked + farUnmarked + undatedUnmarked + unmarkedByAmount)
                .byDate()
        val pairs = matched + dateDiffers + amountDiffers + nameDiffers + notMarked
        return Reconciliation(
            from = start,
            to = end,
            documentTotal = comparable.sumOf { it.amount },
            recordsTotal = compared.sumOf { it.amount },
            matched = matched,
            dateDiffers = dateDiffers.byDate(),
            amountDiffers = amountDiffers.byDate(),
            nameDiffers = nameDiffers,
            notMarkedTaxCredit = notMarked,
            onlyInDocument = unpaired(),
            onlyInRecords = compared.filter { it !in used }.sortedBy { it.timeStamp },
            otherCurrency = otherCurrency,
            outsidePeriod = outsidePeriod,
            byName = compareNames(
                items = comparable,
                records = compared,
                unmarked = if (hasPeriod) {
                    unmarked.filter(::inScope)
                } else {
                    notMarked.map { it.record }
                },
                pairs = pairs,
                aliases = aliases,
                isDonation = set != RecordSet.Income
            )
        )
    }
}

/**
 * Groups both sides by name, a name's spellings and the user's renames of it together. An item goes
 * with the record it was paired with by name and amount, so both land in one group. Otherwise it goes
 * with the user's name that its own name matches, else with the one most of the items under its name
 * were paired with, as for names in another script, else its name stands alone.
 */
private fun compareNames(
    items: List<DocumentItem>,
    records: List<History>,
    unmarked: List<History>,
    pairs: List<ItemMatch>,
    aliases: Map<String, String>,
    isDonation: Boolean
): List<NameComparison> {
    val keys = mutableMapOf<String, String>()

    // Records from before a rename still have the document's name.
    fun keyOf(name: String) =
        keys.getOrPut(name) { spellingKey(aliases[aliasKey(isDonation, name)] ?: name) }

    val known = (records + unmarked + pairs.map { it.record }).sortedByDescending { it.timeStamp }
        .distinctBy { keyOf(it.name) }
        .associate { keyOf(it.name) to it.name.trim() }
    val recordOf = pairs.associateTo(IdentityHashMap()) { it.item to it.record }

    fun knownKey(name: String): String? = keyOf(name).takeIf { it in known }
        ?: byContainment(name, known.values.toList())?.let(::keyOf)

    val itemsByName = items.groupBy { keyOf(it.name) }
    val knownKeys = itemsByName.mapValues { [_, listed] ->
        listed.map { it.name }.distinct().firstNotNullOfOrNull(::knownKey)
    }

    /** Never a name the document has itself, whose items would then hide this one's. */
    fun mostPairedKey(listed: List<DocumentItem>): String? =
        listed.mapNotNull { recordOf[it] }.groupingBy { keyOf(it.name) }.eachCount()
            .filter { it.value * 2 > listed.size }.keys.singleOrNull()
            ?.takeIf { it !in knownKeys.values }

    val itemsByKey = itemsByName.flatMap { [name, listed] ->
        val key = knownKeys[name] ?: mostPairedKey(listed) ?: name
        listed.map { item ->
            val record = recordOf[item]?.takeIf {
                sameAmount(item, it) && sameSource(item.name, it.name, isDonation, aliases)
            }
            (record?.let { keyOf(it.name) } ?: key) to item
        }
    }.groupBy({ it.first }, { it.second })
    val recordsByKey = records.groupBy { keyOf(it.name) }
    val unmarkedByKey = unmarked.groupBy { keyOf(it.name) }
    return (itemsByKey.keys + recordsByKey.keys).map { key ->
        val listed = itemsByKey[key].orEmpty()
        NameComparison(
            name = known[key] ?: listed.firstOrNull()?.name?.trim() ?: key,
            items = listed,
            records = recordsByKey[key].orEmpty(),
            notMarkedTaxCredit = unmarkedByKey[key].orEmpty()
        )
    }.sortedWith(
        compareByDescending<NameComparison> { abs(it.documentTotal - it.recordsTotal) }
            .thenByDescending { it.documentTotal }
    )
}

/**
 * The [SplitMoney] of each item that isn't paired, or is paired with another amount. [records] are
 * all those the items were compared with, since without a period [Reconciliation.byName] has only
 * the paired ones. Only neighbouring entries of one year count, so a chance sum of a few unrelated
 * ones doesn't hide a donation that's really missing. When the document is [complete], listing
 * everything in its period, a name whose totals agree is split too. Each record covers the items of
 * one name only, though several names may match it.
 */
internal fun Reconciliation.splitMoney(
    records: List<History>,
    aliases: Map<String, String>,
    isDonation: Boolean,
    zone: ZoneId,
    complete: Boolean,
    receiptNumbers: Boolean = true
): Map<DocumentItem, SplitMoney> {
    val found = IdentityHashMap<DocumentItem, SplitMoney>()
    val recordOf = pairs.filter { it.amountsDiffer }
        .associateTo(IdentityHashMap()) { it.item to it.record }
    val open = Collections.newSetFromMap(IdentityHashMap<DocumentItem, Boolean>())
        .apply { addAll(onlyInDocument + recordOf.keys) }
    val paired = pairs.map { it.record.id }.toSet()
    val dayOf = records.associate { it.id to it.localDate(zone) }
    val unpaired = records.filter { it.id !in paired && covers(dayOf.getValue(it.id)) }
        .groupBy { it.name }
    val taken = mutableSetOf<Int>()

    fun dayOf(record: History) = dayOf[record.id] ?: record.localDate(zone)

    byName.forEach { group ->
        val items = group.items.filter { it in open }.sortedWith(compareBy(nullsLast()) { it.date })
        if (items.isEmpty()) return@forEach
        val names = (items.map { it.name } + group.name).distinct()
        val free = unpaired.filterKeys { name ->
            names.any { sameSource(it, name, isDonation, aliases) }
        }.values.flatten().filter { it.id !in taken }.sortedBy { it.timeStamp }.toMutableList()

        fun take(records: List<History>) {
            taken += records.map { it.id }
            free -= records.toSet()
        }

        fun splitInto(item: DocumentItem, split: List<History>) {
            found[item] = SplitMoney(listOf(item), split)
            take(split)
        }

        // Those with a record of their own first, as only a sum with that one will do.
        items.sortedBy { it !in recordOf }.forEach { item ->
            val own = recordOf[item]
            val number = item.reference?.takeIf { receiptNumbers }?.let(::receiptKey)
            val sameReceipt = free.filter {
                own != null && number != null && receiptKey(it.receipt) == number &&
                    daysBetween(dayOf(it), dayOf(own)) <= DATE_DIFFERS_DAYS
            }
            val inTime = free.filter { item.date == null || dayOf(it) in item.date.coveredDays() }
            val split = if (sameReceipt.isEmpty()) {
                (inTime + listOfNotNull(own)).sortedBy { it.timeStamp }
                    .groupBy { dayOf(it).year }.values
                    .firstNotNullOfOrNull { year ->
                        year.neighboursOf(item.amount, own) { it.amount }
                    }
            } else {
                sameReceipt + listOfNotNull(own)
            }
            split?.let { splitInto(item, it) }
        }

        val owned = items.mapNotNull { item -> recordOf[item]?.let { it to item } }
        (free.map { it to null } + owned).forEach { [record, own] ->
            items.filter {
                it !in found && (it === own || it !in recordOf) &&
                    (it.date == null || it.date.year == dayOf(record).year)
            }.neighboursOf(record.amount, own) { it.amount }?.let { together ->
                together.forEach { found[it] = SplitMoney(together, listOf(record)) }
                take(listOf(record))
            }
        }

        val left = items.filter { it !in found }
        val logged = free + left.mapNotNull { recordOf[it] }
        val sameTotals =
            abs(left.sumOf { it.amount } - logged.sumOf { it.amount }) <=
                AMOUNT_TOLERANCE
        if (complete && sameTotals && logged.size > left.size) {
            left.forEach { found[it] = SplitMoney(left, logged) }
            take(logged)
        }
    }
    return found
}

/** A receipt of this day is for donations before it, of the same year or of the one just over. */
private fun LocalDate.coveredDays() =
    minusMonths(YEARLY_RECEIPT_MONTHS).withDayOfYear(1)..plusDays(MATCH_DAYS)

/** Two or more neighbours that add up to [total], with [own] among them when there's one. */
private fun <T : Any> List<T>.neighboursOf(
    total: Double,
    own: T?,
    amount: (T) -> Double
): List<T>? {
    indices.forEach { start ->
        var sum = amount(this[start])
        for (end in start + 1..lastIndex) {
            sum += amount(this[end])
            if (sum > total + AMOUNT_TOLERANCE) break
            val neighbours = subList(start, end + 1)
            if (sum >= total - AMOUNT_TOLERANCE && (own == null || neighbours.any { it === own })) {
                return neighbours.toList()
            }
        }
    }
    return null
}

private fun List<ItemMatch>.byDate() = sortedWith(compareBy(nullsLast()) { it.item.date })

private fun sameAmount(item: DocumentItem, record: History): Boolean =
    abs(item.amount - record.amount) <= AMOUNT_TOLERANCE

private fun daysBetween(a: LocalDate, b: LocalDate): Long = abs(ChronoUnit.DAYS.between(a, b))

private class Matcher(
    private val items: List<DocumentItem>,
    private val dayOf: Map<History, LocalDate>,
    private val aliases: Map<String, String>,
    private val isDonation: Boolean
) {
    /** Items not paired yet; a document can list the same donation twice. */
    private val left = items.sortedWith(compareBy(nullsLast()) { it.date }).toMutableList()

    /** By identity, since two records can be equal field for field. */
    val used: MutableSet<History> = Collections.newSetFromMap(IdentityHashMap())

    /** Names repeat across items, records and rules, and comparing them is the slow part. */
    private val sameNames = mutableMapOf<Pair<String, String>, Boolean>()

    fun sameName(item: DocumentItem, record: History): Boolean = sameName(item, record.name)

    private fun sameName(item: DocumentItem, name: String): Boolean =
        sameNames.getOrPut(item.name to name) { sameSource(item.name, name, isDonation, aliases) }

    /** Whether [record], [days] away from [item], is that donation and not another month's. */
    fun isSameOne(item: DocumentItem, record: History, days: Long): Boolean =
        days <= REPEATING_DATE_DIFFERS_DAYS ||
            item.date?.let(YearMonth::from) == YearMonth.from(dayOf.getValue(record)) ||
            !repeats(item)

    /** Whether [item] also comes in other months around it, by the document or by the records. */
    private fun repeats(item: DocumentItem): Boolean {
        val date = item.date ?: return false

        fun isNear(day: LocalDate) = daysBetween(date, day) <= REPEAT_WINDOW_DAYS

        val listed = items.mapNotNull { other ->
            other.date?.takeIf {
                isNear(it) && other.amount == item.amount && sameName(item, other.name)
            }
        }
        val logged = dayOf.filter { [record, day] ->
            isNear(day) && record.isDonation == isDonation && sameAmount(item, record) &&
                sameName(item, record)
        }.values
        return listOf(listed, logged).any { days -> days.distinctBy(YearMonth::from).size > 1 }
    }

    /** Pairs dated items with records up to [maxDays] away that fit [rule], closest first. */
    fun pair(
        records: List<History>,
        maxDays: Long,
        rule: (DocumentItem, History, days: Long) -> Boolean
    ): List<ItemMatch> = pairClosest(records) { item, record ->
        item.date?.let { daysBetween(it, dayOf.getValue(record)) }
            ?.takeIf { it <= maxDays && rule(item, record, it) }
    }

    /** By name too, since each organisation numbers its own; and near, as numbers can start over. */
    fun pairByReceipt(records: List<History>): List<ItemMatch> {
        val keys = IdentityHashMap<History, String>()
        records.forEach { record ->
            receiptKey(record.receipt).takeIf { it.isNotEmpty() }?.let { keys[record] = it }
        }
        val itemKeys = IdentityHashMap<DocumentItem, String>()
        left.forEach { item -> item.reference?.let { itemKeys[item] = receiptKey(it) } }
        return pairClosest(records.filter { it in keys }) { item, record ->
            val days = item.date?.let { daysBetween(it, dayOf.getValue(record)) } ?: 0L
            days.takeIf {
                it <= DATE_DIFFERS_DAYS &&
                    itemKeys[item] == keys[record] && sameName(item, record)
            }
        }
    }

    /**
     * With no date to go by, only the same name and amount will do. A record under just that name
     * is taken before one that also names a branch, then the latest.
     */
    fun pairUndated(records: List<History>): List<ItemMatch> =
        pairClosest(records.sortedByDescending { it.timeStamp }) { item, record ->
            (if (isNamedAlike(item, record)) 0L else 1L)
                .takeIf { item.date == null && sameAmount(item, record) && sameName(item, record) }
        }

    private fun isNamedAlike(item: DocumentItem, record: History): Boolean {
        val key = spellingKey(record.name)
        return spellingKey(item.name) == key ||
            aliases[aliasKey(isDonation, item.name)]?.let(::spellingKey) == key
    }

    /** Each item and record is paired once; [distance] is null for those that don't fit. */
    private fun pairClosest(
        records: List<History>,
        distance: (DocumentItem, History) -> Long?
    ): List<ItemMatch> {
        val free = records.filter { it !in used }
        val options = left.indices.flatMap { index ->
            free.mapNotNull { record ->
                distance(left[index], record)?.let { Triple(index, record, it) }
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
        return pairs.byDate()
    }

    fun unpaired(): List<DocumentItem> = left.toList()
}
