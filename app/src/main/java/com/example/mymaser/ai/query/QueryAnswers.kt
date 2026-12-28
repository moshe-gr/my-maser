package com.example.mymaser.ai.query

import com.example.mymaser.ai.review.ChatProposal
import com.example.mymaser.ai.review.aliasKey
import com.example.mymaser.ai.review.alikeNames
import com.example.mymaser.ai.review.byContainment
import com.example.mymaser.ai.review.searchKey
import com.example.mymaser.ai.review.spellingKey
import com.example.mymaser.history.History
import com.example.mymaser.history.HistoryQuery
import com.example.mymaser.history.TimeFilter
import com.example.mymaser.history.TypeFilter
import com.example.mymaser.history.bySource
import com.example.mymaser.history.detectRecurrences
import com.example.mymaser.history.localDate
import com.example.mymaser.history.maserDelta
import com.example.mymaser.history.nameKey
import com.example.mymaser.history.taxYearCredit
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

/** What a [RecordQuery] came to, worked out on the phone. */
sealed interface QueryAnswer {

    /** A figure the suggested questions show too. */
    data class Known(val answer: LocalAnswer) : QueryAnswer

    /** No entry has the name asked about, but [suggestions] may be what was meant. */
    data class UnknownName(
        val query: RecordQuery,
        val name: String,
        val suggestions: List<String>,
        /** What was to be done with its entries, if it wasn't a question. */
        val action: RecordAction? = null
    ) : QueryAnswer

    data class Records(
        val query: RecordQuery,
        val range: DayRange,
        /** The user's names that match the one asked about. */
        val names: List<String>,
        val total: Double,
        val count: Int,
        val rows: List<AnswerRow>,
        /** Rows there are in all, which can be more than [rows] holds. */
        val rowCount: Int,
        val currency: String,
        /** Calendar months a monthly average is over. */
        val months: Int = 1,
        /** The same for the period it's compared with. */
        val before: PeriodTotal? = null,
        val waitingForRates: Int = 0,
        /** The entries it's about: all that match, or with a limit those its rows are made of. */
        val entryIds: List<Int> = emptyList()
    ) : QueryAnswer {
        /** Whether it has more rows than it holds, though the question didn't limit them. */
        val isCut: Boolean get() = rows.size < rowCount

        val average: Double get() = if (count == 0) 0.0 else total / count
        val monthlyAverage: Double get() = total / months
    }

    data class Recurring(
        val query: RecordQuery,
        val names: List<String>,
        val sources: List<RecurringSource>,
        val currency: String
    ) : QueryAnswer

    /** Changes the user asked for, waiting for them to review. */
    data class Changes(val proposal: ChatProposal) : QueryAnswer

    /** Changes the user asked for that aren't needed. */
    data class Unchanged(val reason: UnchangedReason) : QueryAnswer
}

enum class UnchangedReason {
    /** The entries already are the way they were asked to be. */
    AlreadySo,

    /** All that's usual this month is logged. */
    UsualLogged,

    /** What's usual this month and isn't logged is due later on. */
    UsualAhead
}

data class PeriodTotal(val range: DayRange, val total: Double, val count: Int) {
    val average: Double get() = if (count == 0) 0.0 else total / count
}

/** One line of an answer's table; [open] shows it in History, when History can show just that. */
data class AnswerRow(
    val label: RowLabel,
    val total: Double,
    val count: Int,
    val open: HistoryQuery? = null
) {
    val average: Double get() = if (count == 0) 0.0 else total / count
}

sealed interface RowLabel {
    data class Month(val month: YearMonth) : RowLabel

    data class Year(val year: Int) : RowLabel

    data class Name(val name: String) : RowLabel

    data class Period(val range: DayRange) : RowLabel

    data class Entry(val name: String, val date: LocalDate, val isDonation: Boolean) : RowLabel
}

/** A monthly source; one that comes twice a month is two of them. */
data class RecurringSource(
    val name: String,
    val isDonation: Boolean,
    val typicalDay: Int,
    val lastAmount: Double,
    val lastDate: LocalDate,
    val nextExpected: LocalDate
)

private const val MONTHS_IN_YEAR = 12L

/**
 * Answers [query] from [data]. Null when it asks about a name that isn't in the records and nothing
 * like it is either.
 */
fun runQuery(query: RecordQuery, data: ChatData): QueryAnswer? {
    val today = data.now.toLocalDate()
    when (query.measure) {
        QueryMeasure.MaserLeft ->
            return QueryAnswer.Known(answerLocally(SuggestedQuestion.MaserLeft, data))

        QueryMeasure.TaxCredit ->
            return QueryAnswer.Known(taxCreditOf(query.taxYear(today) ?: today.year, data))

        else -> Unit
    }
    val names = query.name?.let { asked ->
        val known = data.entries.filter { query.of.sameKind(it) }.map { it.name.trim() }
            .distinctBy(::nameKey)
        val matching = matchingNames(asked, query.of, known, data.aliases)
        if (matching.isEmpty()) {
            val suggestions = suggestedNames(asked, known)
            return if (suggestions.isEmpty()) {
                null
            } else {
                QueryAnswer.UnknownName(query, asked, suggestions)
            }
        }
        matching
    }
    val nameKeys = names?.map(::nameKey)?.toSet()
    if (query.measure == QueryMeasure.Recurring) {
        val sources = recurringSources(data.entries, data).filter {
            (nameKeys == null || nameKey(it.name) in nameKeys) && when (query.of) {
                QuerySubject.Income -> !it.isDonation
                QuerySubject.Donations -> it.isDonation
                else -> true
            }
        }
        return QueryAnswer.Recurring(query, names.orEmpty(), sources, data.currency)
    }

    fun select(range: DayRange) = EntryFilter(
        range = range,
        subjects = listOf(query.of),
        min = query.min,
        max = query.max
    ).select(data).filter { nameKeys == null || nameKey(it.name) in nameKeys }

    return QueryRun(query, names.orEmpty(), data, today).answer(::select)
}

private class QueryRun(
    private val query: RecordQuery,
    private val names: List<String>,
    private val data: ChatData,
    private val today: LocalDate
) {
    private val range = query.period.range(today)

    fun answer(select: (DayRange) -> List<History>): QueryAnswer.Records {
        val matching = select(range)
        val before = query.compareWith?.let { comparison ->
            val earlier = range.before(comparison, today)
            select(earlier).let { PeriodTotal(earlier, it.total(), it.size) }
        }
        val groups = when {
            before != null -> listOf(
                groupOf(RowLabel.Period(range), matching, range),
                Group(
                    AnswerRow(
                        RowLabel.Period(before.range),
                        before.total,
                        before.count,
                        open(before.range)
                    )
                )
            )

            query.measure == QueryMeasure.Entries -> singles(matching)

            else -> groupsOf(matching, query.groupBy ?: breakdown(matching))
        }
        val limit = minOf(query.limit ?: MAX_QUERY_ROWS, MAX_QUERY_ROWS)
        val latestLast = query.measure != QueryMeasure.Entries && query.sort == null &&
            query.groupBy != QueryGrouping.Name
        val shown = if (latestLast) groups.takeLast(limit) else groups.take(limit)
        return QueryAnswer.Records(
            query = query,
            range = range,
            names = names,
            total = matching.total(),
            count = matching.size,
            rows = shown.map { it.row },
            rowCount = if (query.limit == null) groups.size else shown.size,
            currency = data.currency,
            months = monthsCovered(),
            before = before,
            waitingForRates = data.waitingForRates,
            entryIds = when {
                query.limit != null -> shown.flatMap { it.entries }
                query.measure == QueryMeasure.Entries -> groups.flatMap { it.entries }
                else -> matching
            }.map { it.id }
        )
    }

    /** A row and the entries it's made of. */
    private class Group(val row: AnswerRow, val entries: List<History> = emptyList())

    private fun History.value(): Double =
        if (query.of == QuerySubject.MaserFromIncome) maserDelta else amount

    private fun List<History>.total() = sumOf { it.value() }

    private fun History.month() = YearMonth.from(localDate(data.now.zone))

    /** What a figure is made up of: its years or months, or its entries when they'd be one row. */
    private fun breakdown(entries: List<History>): QueryGrouping? {
        val months = entries.map { it.month() }.distinct()
        if (months.size < 2) return null
        val years = months.map { it.year }.distinct().size
        val span = ChronoUnit.MONTHS.between(months.min(), months.max())
        return if (years > 1 && span >= MONTHS_IN_YEAR) QueryGrouping.Year else QueryGrouping.Month
    }

    private fun groupsOf(entries: List<History>, grouping: QueryGrouping?): List<Group> {
        val groups = when (grouping) {
            null -> return singles(entries)

            QueryGrouping.Month -> {
                val byMonth = entries.groupBy { it.month() }
                // The month with the least may be one with nothing in it, which has no average.
                val hasGaps = query.sort == null ||
                    (query.sort == QuerySort.Smallest && query.measure != QueryMeasure.Average)
                val months = if (hasGaps) byMonth.keys.withGaps() else byMonth.keys.sorted()
                months.map { month ->
                    groupOf(RowLabel.Month(month), byMonth[month].orEmpty(), DayRange.of(month))
                }
            }

            QueryGrouping.Year ->
                entries.groupBy { it.month().year }.toSortedMap().map { [year, group] ->
                    groupOf(RowLabel.Year(year), group, DayRange.ofYear(year))
                }

            QueryGrouping.Name ->
                entries.groupBy { it.isDonation to spellingKey(it.name) }.values.map { group ->
                    val name = group.maxBy { it.timeStamp }.name.trim()
                    val keys = group.map { nameKey(it.name) }.toSet()
                    // Income and donations under one name are two rows, which History can't split.
                    val text =
                        if (query.of ==
                            QuerySubject.Everything
                        ) {
                            null
                        } else {
                            searchFor(keys, listOf(name))
                        }
                    Group(
                        AnswerRow(
                            RowLabel.Name(name),
                            group.total(),
                            group.size,
                            text?.let { open(range, it) }
                        ),
                        group
                    )
                }
        }
        val value: (Group) -> Double = when (query.measure) {
            QueryMeasure.Count -> { group -> group.row.count.toDouble() }
            QueryMeasure.Average -> { group -> group.row.average }
            else -> { group -> group.row.total }
        }
        val sort = query.sort ?: if (grouping == QueryGrouping.Name) QuerySort.Largest else null
        return when (sort) {
            QuerySort.Largest -> groups.sortedByDescending(value)
            QuerySort.Smallest -> groups.sortedBy(value)
            QuerySort.Newest -> groups.asReversed()
            QuerySort.Oldest, null -> groups
        }
    }

    /** With the empty months in between, so a gap shows as one. In order either way. */
    private fun Set<YearMonth>.withGaps(): List<YearMonth> {
        if (isEmpty()) return emptyList()
        val last = max()
        return generateSequence(min()) { it.plusMonths(1) }.takeWhile { it <= last }.toList()
    }

    private fun sorted(entries: List<History>): List<History> = when (query.sort) {
        QuerySort.Oldest -> entries.sortedBy { it.timeStamp }
        QuerySort.Largest -> entries.sortedByDescending { it.amount }
        QuerySort.Smallest -> entries.sortedBy { it.amount }
        QuerySort.Newest, null -> entries.sortedByDescending { it.timeStamp }
    }

    /** A row for each entry. */
    private fun singles(entries: List<History>): List<Group> =
        sorted(entries).map { Group(entryRow(it), listOf(it)) }

    private fun entryRow(entry: History): AnswerRow {
        val name = entry.name.trim()
        val day = entry.localDate(data.now.zone)
        return AnswerRow(
            RowLabel.Entry(name, day, entry.isDonation),
            entry.value(),
            1,
            HistoryQuery(
                text = name,
                nameOnly = true,
                type = if (entry.isDonation) TypeFilter.Donations else TypeFilter.Income,
                time = TimeFilter.SpecificMonth,
                month = YearMonth.from(day)
            )
        )
    }

    private fun groupOf(label: RowLabel, entries: List<History>, days: DayRange) = Group(
        AnswerRow(
            label,
            entries.total(),
            entries.size,
            if (entries.isEmpty()) null else open(days)
        ),
        entries
    )

    /** The names a row could be searched by, each with its key. */
    private val nameKeys: List<Pair<String, String>> by lazy {
        data.entries.filter { query.of.sameKind(it) }.map { it.name }.distinct()
            .map { it to nameKey(it) }
    }

    /** What History can be searched for to show the names asked about; empty when none were. */
    private val searchText: String? = if (names.isEmpty()) {
        ""
    } else {
        searchFor(names.map(::nameKey).toSet(), names + listOfNotNull(query.name))
    }

    /** The one of [texts] that finds entries under the names in [keys] and no others. */
    private fun searchFor(keys: Set<String>, texts: List<String>): String? =
        texts.firstOrNull { text ->
            nameKeys.all { [name, key] -> name.contains(text, ignoreCase = true) == (key in keys) }
        }

    /** History filtered to exactly the entries [days] has in this answer, or null if it can't be. */
    private fun open(days: DayRange, text: String? = searchText): HistoryQuery? {
        if (query.min != null || query.max != null || text == null) return null
        val type = when (query.of) {
            QuerySubject.Everything -> TypeFilter.All
            QuerySubject.Income, QuerySubject.MaserFromIncome -> TypeFilter.Income
            QuerySubject.Donations -> TypeFilter.Donations
            QuerySubject.TaxOnlyDonations -> TypeFilter.TaxOnly
            QuerySubject.MaserDonations, QuerySubject.TaxCreditDonations -> return null
        }
        // A month at the edge of the asked days may have entries outside them.
        if (days != range && query.compareWith == null && !days.isWithin(range)) return null
        val search = HistoryQuery(text = text, nameOnly = text.isNotEmpty(), type = type)
        val from = days.from ?: return search.takeIf { days == DayRange.ALL }
        return when (days) {
            DayRange.of(YearMonth.from(from)) ->
                search.copy(time = TimeFilter.SpecificMonth, month = YearMonth.from(from))

            DayRange.ofYear(from.year) ->
                search.copy(time = TimeFilter.SpecificYear, year = from.year)

            else -> null
        }
    }

    private fun DayRange.isWithin(other: DayRange): Boolean =
        (other.from == null || (from != null && from >= other.from)) &&
            (other.to == null || (to != null && to <= other.to))

    /** The months asked about that have begun, from the first the user logged anything in. */
    private fun monthsCovered(): Int {
        val first = data.entries.minOfOrNull { it.localDate(data.now.zone) } ?: today
        val start = YearMonth.from(maxOf(range.from ?: first, first))
        val end = YearMonth.from(minOf(range.to ?: today, today))
        return (ChronoUnit.MONTHS.between(start, end) + 1).toInt().coerceAtLeast(1)
    }
}

/**
 * The days to compare this range with. A year still running is compared with the same part of the
 * one before, as on the overview; other periods with whole ones.
 */
internal fun DayRange.before(comparison: QueryComparison, today: LocalDate): DayRange {
    requireNotNull(from)
    requireNotNull(to)
    if (this == DayRange.ofYear(today.year)) {
        return DayRange(from.minusYears(1), today.minusYears(1))
    }
    val start = YearMonth.from(from)
    val end = YearMonth.from(to)
    val wholeMonths = from == start.atDay(1) && to == end.atEndOfMonth()
    return when {
        wholeMonths -> {
            val back = if (comparison == QueryComparison.LastYear) {
                MONTHS_IN_YEAR
            } else {
                ChronoUnit.MONTHS.between(start, end) + 1
            }
            DayRange(start.minusMonths(back).atDay(1), end.minusMonths(back).atEndOfMonth())
        }

        comparison == QueryComparison.LastYear -> DayRange(from.minusYears(1), to.minusYears(1))

        else -> {
            val days = ChronoUnit.DAYS.between(from, to) + 1
            DayRange(from.minusDays(days), from.minusDays(1))
        }
    }
}

/** Whether the name asked about could be this entry's: a payer isn't one the user gave to. */
private fun QuerySubject.sameKind(entry: History): Boolean = when (this) {
    QuerySubject.Everything -> true
    QuerySubject.Income, QuerySubject.MaserFromIncome -> !entry.isDonation
    else -> entry.isDonation
}

/** The [known] names [asked] is, or is part of; at the start of a word when any has it there. */
private fun matchingNames(
    asked: String,
    of: QuerySubject,
    known: List<String>,
    aliases: Map<String, String>
): List<String> {
    val key = searchKey(asked)
    if (key.isEmpty()) return emptyList()
    val containing = known.filter { key in searchKey(it) }
    val atWord = containing.filter { " $key" in " ${searchKey(it)}" }
    if (containing.isNotEmpty()) return atWord.ifEmpty { containing }
    val renamed = when (of) {
        QuerySubject.Everything -> listOf(true, false)
        QuerySubject.Income, QuerySubject.MaserFromIncome -> listOf(false)
        else -> listOf(true)
    }.mapNotNull { aliases[aliasKey(it, asked)] }.map(::nameKey)
    return known.filter {
        nameKey(it) in renamed || spellingKey(it) == spellingKey(asked)
    }
}

private fun suggestedNames(asked: String, known: List<String>): List<String> =
    (listOfNotNull(byContainment(asked, known)) + alikeNames(asked, known)).distinct()

private fun taxCreditOf(year: Int, data: ChatData): LocalAnswer {
    if (year == data.now.year) return answerLocally(SuggestedQuestion.TaxCredit, data)
    val credit = taxYearCredit(data.shekelEntries, year, data.now)
    return LocalAnswer.TaxCredit(
        credit,
        credit,
        isOver = true,
        waitingForRates = data.shekelsWaitingForRates
    )
}

/** The sources among [entries] that come every month. */
internal fun recurringSources(entries: List<History>, data: ChatData): List<RecurringSource> =
    entries.bySource().values.flatMap { source ->
        val name = source.maxBy { it.timeStamp }.name.trim()
        detectRecurrences(source, data.now).map { recurrence ->
            val latest = recurrence.entries.maxBy { it.timeStamp }
            RecurringSource(
                name = name,
                isDonation = latest.isDonation,
                typicalDay = recurrence.typicalDay,
                lastAmount = latest.amount,
                lastDate = latest.localDate(data.now.zone),
                nextExpected = recurrence.nextExpected
            )
        }
    }
