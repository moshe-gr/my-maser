package com.example.mymaser.ai.query

import java.time.DateTimeException
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeParseException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/** What a question wants to know. [key] is how the form Gemini fills in says it. */
enum class QueryMeasure(val key: String) {
    Total("total"),
    Count("count"),

    /** For each entry, unlike [MonthlyAverage]. */
    Average("average"),
    MonthlyAverage("average_per_month"),
    Entries("list"),
    MaserLeft("maser_left"),
    TaxCredit("tax_credit"),
    Recurring("recurring")
}

/** Which entries a question is about. */
enum class QuerySubject(val key: String) {
    Everything("everything"),
    Income("income"),
    Donations("donations"),
    MaserDonations("maser_donations"),
    TaxOnlyDonations("tax_only_donations"),
    TaxCreditDonations("tax_credit_donations"),

    /** The maser that income added, rather than the income. */
    MaserFromIncome("maser_from_income")
}

enum class QueryGrouping(val key: String) { Month("month"), Year("year"), Name("name") }

enum class QuerySort(val key: String) {
    Newest("newest"),
    Oldest("oldest"),
    Largest("largest"),
    Smallest("smallest")
}

enum class QueryComparison(val key: String) {
    PreviousPeriod("previous_period"),
    LastYear("same_period_last_year")
}

/** Days from [from] to [to], both included; null for no limit. */
data class DayRange(val from: LocalDate?, val to: LocalDate?) {
    operator fun contains(day: LocalDate): Boolean =
        (from == null || !day.isBefore(from)) && (to == null || !day.isAfter(to))

    companion object {
        val ALL = DayRange(null, null)

        fun of(month: YearMonth) = DayRange(month.atDay(1), month.atEndOfMonth())

        fun ofYear(year: Int) = DayRange(LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31))
    }
}

/** When a question is about, kept as it was said so "this year" stays right next year. */
sealed interface QueryPeriod {
    data object AllTime : QueryPeriod

    data object Today : QueryPeriod

    data object ThisMonth : QueryPeriod

    data object LastMonth : QueryPeriod

    data object ThisYear : QueryPeriod

    data object LastYear : QueryPeriod

    /** The last [count] months, ending with the current one. */
    data class LastMonths(val count: Int) : QueryPeriod

    data class Year(val year: Int) : QueryPeriod

    /** Without a [year], the latest such month that has begun. */
    data class Month(val month: Int, val year: Int?) : QueryPeriod

    data class Between(val from: LocalDate, val to: LocalDate) : QueryPeriod

    fun range(today: LocalDate): DayRange {
        val thisMonth = YearMonth.from(today)
        return when (this) {
            AllTime -> DayRange.ALL

            Today -> DayRange(today, today)

            ThisMonth -> DayRange.of(thisMonth)

            LastMonth -> DayRange.of(thisMonth.minusMonths(1))

            ThisYear -> DayRange.ofYear(today.year)

            LastYear -> DayRange.ofYear(today.year - 1)

            is LastMonths ->
                DayRange(thisMonth.minusMonths(count - 1L).atDay(1), thisMonth.atEndOfMonth())

            is Year -> DayRange.ofYear(year)

            is Month -> {
                val inThisYear = YearMonth.of(year ?: today.year, month)
                val begun = year != null || inThisYear <= thisMonth
                DayRange.of(if (begun) inThisYear else inThisYear.minusYears(1))
            }

            is Between -> DayRange(from, to)
        }
    }
}

/**
 * A question about the records in a fixed form, which Gemini fills in from the question alone and
 * the phone answers from the records, see [runQuery].
 */
data class RecordQuery(
    val measure: QueryMeasure,
    val of: QuerySubject = QuerySubject.Everything,
    val name: String? = null,
    val period: QueryPeriod = QueryPeriod.AllTime,
    val min: Double? = null,
    val max: Double? = null,
    val groupBy: QueryGrouping? = null,
    val compareWith: QueryComparison? = null,
    val sort: QuerySort? = null,
    val limit: Int? = null
)

/** A question's form; [query] and [action] are null when the form can't express it. */
data class QueryPlan(
    val query: RecordQuery?,
    /** Clear on its own, rather than a follow-up to an earlier question. */
    val standalone: Boolean = false,
    /** For a request to change the records rather than a question about them. */
    val action: RecordAction? = null
)

/** The form's fields and the values that aren't in the enums above. */
internal object QueryFields {
    const val FITS = "fits"
    const val STANDALONE = "standalone"
    const val MEASURE = "measure"
    const val OF = "of"
    const val NAME = "name"
    const val PERIOD = "period"
    const val MONTHS = "months"
    const val MONTH = "month"
    const val YEAR = "year"
    const val FROM = "from"
    const val TO = "to"
    const val MIN = "min_amount"
    const val MAX = "max_amount"
    const val GROUP_BY = "group_by"
    const val COMPARE_WITH = "compare_with"
    const val SORT = "sort"
    const val LIMIT = "limit"

    const val ALL_TIME = "all_time"
    const val TODAY = "today"
    const val THIS_MONTH = "this_month"
    const val LAST_MONTH = "last_month"
    const val THIS_YEAR = "this_year"
    const val LAST_YEAR = "last_year"
    const val LAST_MONTHS = "last_months"
    const val SPECIFIC_YEAR = "specific_year"
    const val SPECIFIC_MONTH = "specific_month"
    const val BETWEEN = "between"

    val PERIODS = listOf(
        ALL_TIME, TODAY, THIS_MONTH, LAST_MONTH, THIS_YEAR, LAST_YEAR, LAST_MONTHS, SPECIFIC_YEAR,
        SPECIFIC_MONTH, BETWEEN
    )
}

/** Years a question can be about; anything else is a misread, e.g. 26 for 2026. */
internal val QUERY_YEARS = 1900..2100
private const val MAX_QUERY_MONTHS = 600
internal const val MAX_QUERY_ROWS = 100
private const val MAX_QUERY_NAME = 200

/**
 * Reads the form in Gemini's [reply]. Anything unknown, impossible or contradictory makes it a
 * question that doesn't fit, as a wrong guess would give a wrong answer that looks right.
 */
fun parseQueryPlan(reply: String, today: LocalDate): QueryPlan {
    val form = try {
        Json.parseToJsonElement(reply) as? JsonObject
    } catch (_: IllegalArgumentException) {
        null
    } ?: return QueryPlan(null)
    if ((form[QueryFields.FITS] as? JsonPrimitive)?.booleanOrNull != true) return QueryPlan(null)
    val standalone = (form[QueryFields.STANDALONE] as? JsonPrimitive)?.booleanOrNull == true
    if (form[ActionFields.ACTION].let { it != null && it !is JsonNull }) {
        return QueryPlan(null, standalone, parseAction(form, today))
    }
    if (ActionFields.ONLY_FOR_REQUESTS.any(form::isFilledIn)) return QueryPlan(null)
    val query = parseQuery(form, today) ?: return QueryPlan(null)
    return QueryPlan(query, standalone)
}

/** Gemini fills in an empty text, false or 0 for some fields it means to leave out. */
private fun JsonObject.isFilledIn(key: String): Boolean {
    val value = (this[key] as? JsonPrimitive)?.contentOrNull?.trim() ?: return false
    return value.isNotEmpty() && value != "false" && value.toDoubleOrNull() != 0.0
}

/** The same for the form alone, as [toJson] writes it. */
internal fun parseQuery(form: JsonObject, today: LocalDate): RecordQuery? =
    readQuery(form, today)?.takeIf { it.makesSense(today) }

/** Without [makesSense], for a stored form whose year and month are only stand-ins. */
internal fun readQuery(form: JsonObject, today: LocalDate): RecordQuery? = try {
    FormReader(form).query(today)
} catch (_: IllegalArgumentException) {
    null
} catch (_: DateTimeException) {
    null
}

internal class FormReader(private val form: JsonObject) {

    /** With [expected], the form may leave the measure out but not have another. */
    fun query(today: LocalDate, expected: QueryMeasure? = null): RecordQuery {
        val given = choice(QueryFields.MEASURE, QueryMeasure.entries) { it.key }
        require(expected == null || given == null || given == expected)
        val measure = requireNotNull(expected ?: given)
        val period = period()
        requireAgrees(period.range(today), today)
        return RecordQuery(
            measure = measure,
            of = choice(QueryFields.OF, QuerySubject.entries) { it.key } ?: QuerySubject.Everything,
            name = name(),
            period = period,
            min = amount(QueryFields.MIN),
            max = amount(QueryFields.MAX),
            groupBy = choice(QueryFields.GROUP_BY, QueryGrouping.entries) { it.key },
            compareWith = choice(QueryFields.COMPARE_WITH, QueryComparison.entries) { it.key },
            sort = choice(QueryFields.SORT, QuerySort.entries) { it.key },
            limit = whole(QueryFields.LIMIT)?.also { require(it in 1..MAX_QUERY_ROWS) }
        )
    }

    fun name(key: String = QueryFields.NAME): String? =
        text(key)?.also { require(it.length <= MAX_QUERY_NAME) }

    fun flag(key: String): Boolean = (form[key] as? JsonPrimitive)?.booleanOrNull == true

    private fun period(): QueryPeriod = when (text(QueryFields.PERIOD)) {
        null, QueryFields.ALL_TIME -> QueryPeriod.AllTime

        QueryFields.TODAY -> QueryPeriod.Today

        QueryFields.THIS_MONTH -> QueryPeriod.ThisMonth

        QueryFields.LAST_MONTH -> QueryPeriod.LastMonth

        QueryFields.THIS_YEAR -> QueryPeriod.ThisYear

        QueryFields.LAST_YEAR -> QueryPeriod.LastYear

        QueryFields.LAST_MONTHS -> QueryPeriod.LastMonths(
            requireNotNull(whole(QueryFields.MONTHS)).also { require(it in 1..MAX_QUERY_MONTHS) }
        )

        QueryFields.SPECIFIC_YEAR -> QueryPeriod.Year(requireNotNull(year()))

        QueryFields.SPECIFIC_MONTH -> QueryPeriod.Month(requireNotNull(month()), year())

        QueryFields.BETWEEN -> {
            val from = requireNotNull(day(QueryFields.FROM))
            val to = requireNotNull(day(QueryFields.TO))
            require(!to.isBefore(from))
            QueryPeriod.Between(from, to)
        }

        else -> throw IllegalArgumentException("Unknown period")
    }

    /** Fields the period doesn't need may be filled in too, but not with another time. */
    private fun requireAgrees(range: DayRange, today: LocalDate) {
        year()?.let { require(range.from?.year == it && range.to?.year == it) }
        month()?.let { require(range.from?.monthValue == it && range.to?.monthValue == it) }
        day(QueryFields.FROM)?.let { require(it == range.from) }
        day(QueryFields.TO)?.let { require(it == range.to || (it == today && it in range)) }
        whole(QueryFields.MONTHS)?.let { count ->
            val from = YearMonth.from(requireNotNull(range.from))
            require(from.plusMonths(count - 1L) == YearMonth.from(requireNotNull(range.to)))
        }
    }

    fun text(key: String): String? =
        (form[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

    fun <T> choice(key: String, values: List<T>, keyOf: (T) -> String): T? =
        text(key)?.let { value -> requireNotNull(values.firstOrNull { keyOf(it) == value }) }

    /** Gemini fills in 0 for some numbers it means to leave out. */
    private fun number(key: String): Double? = text(key)?.let {
        requireNotNull(it.toDoubleOrNull()?.takeIf(Double::isFinite))
    }?.takeIf { it != 0.0 }

    fun amount(key: String): Double? = number(key)?.also { require(it > 0) }

    private fun whole(key: String): Int? =
        number(key)?.let { value -> value.toInt().also { require(it.toDouble() == value) } }

    private fun year(): Int? = whole(QueryFields.YEAR)?.also { require(it in QUERY_YEARS) }

    private fun month(): Int? = whole(QueryFields.MONTH)?.also { require(it in 1..12) }

    fun day(key: String): LocalDate? = text(key)?.let {
        try {
            LocalDate.parse(it).also { day -> require(day.year in QUERY_YEARS) }
        } catch (_: DateTimeParseException) {
            throw IllegalArgumentException("Not a date")
        }
    }
}

/** These answers are about all there is, so the form may only say what they cover anyway. */
private val MASER_LEFT_OF = setOf(
    QuerySubject.Everything,
    QuerySubject.Donations,
    QuerySubject.MaserDonations,
    QuerySubject.MaserFromIncome
)
private val TAX_CREDIT_OF =
    setOf(QuerySubject.Everything, QuerySubject.Donations, QuerySubject.TaxCreditDonations)

/** Whether every part of the form means something for its measure, so none is silently ignored. */
internal fun RecordQuery.makesSense(today: LocalDate): Boolean {
    val range = period.range(today)
    if (range.from?.isAfter(today) == true) return false
    if (min != null && max != null && min > max) return false
    val narrowed = min != null || max != null
    val arranged = groupBy != null || compareWith != null || sort != null || limit != null
    return when (measure) {
        QueryMeasure.MaserLeft ->
            isAboutNow(today) && name == null && !narrowed && !arranged && of in MASER_LEFT_OF

        QueryMeasure.TaxCredit -> (period == QueryPeriod.AllTime || taxYear(today) != null) &&
            name == null && !narrowed && !arranged && of in TAX_CREDIT_OF

        QueryMeasure.Recurring -> isAboutNow(today) && !narrowed && !arranged &&
            of in setOf(QuerySubject.Everything, QuerySubject.Income, QuerySubject.Donations)

        QueryMeasure.Entries ->
            groupBy == null && compareWith == null &&
                of != QuerySubject.MaserFromIncome

        QueryMeasure.MonthlyAverage ->
            !arranged && of != QuerySubject.Everything &&
                period != QueryPeriod.Today

        QueryMeasure.Total, QueryMeasure.Count, QueryMeasure.Average -> {
            val summable = when (measure) {
                QueryMeasure.Total -> of != QuerySubject.Everything
                QueryMeasure.Count -> of != QuerySubject.MaserFromIncome
                else -> of != QuerySubject.Everything && of != QuerySubject.MaserFromIncome
            }
            val byTime = sort == QuerySort.Newest || sort == QuerySort.Oldest
            summable && (compareWith == null || (groupBy == null && range != DayRange.ALL)) &&
                (groupBy != null || (sort == null && limit == null)) &&
                !(groupBy == QueryGrouping.Name && byTime) &&
                !(limit != null && sort == null && groupBy != QueryGrouping.Name)
        }
    }
}

/** The balance and what recurs are only known as they are now. */
private fun RecordQuery.isAboutNow(today: LocalDate): Boolean {
    val range = period.range(today)
    return range == DayRange.ALL || range == DayRange.ofYear(today.year) ||
        range == DayRange.of(YearMonth.from(today)) || range == DayRange(today, today)
}

/** The year a tax credit question is about; null when the period isn't one. */
internal fun RecordQuery.taxYear(today: LocalDate): Int? {
    val range = period.range(today)
    if (range == DayRange.ALL) return today.year
    val year = range.from?.year ?: return null
    return year.takeIf { range == DayRange.ofYear(it) }
}

/** The form as [parseQuery] reads it back. */
internal fun RecordQuery.toJson(): JsonObject = JsonObject(
    buildMap<String, JsonElement> {
        fun put(key: String, value: String?) {
            if (value != null) put(key, JsonPrimitive(value))
        }

        fun put(key: String, value: Number?) {
            if (value != null) put(key, JsonPrimitive(value))
        }

        put(QueryFields.MEASURE, measure.key)
        put(QueryFields.OF, of.key)
        put(QueryFields.NAME, name)
        when (period) {
            QueryPeriod.AllTime -> put(QueryFields.PERIOD, QueryFields.ALL_TIME)

            QueryPeriod.Today -> put(QueryFields.PERIOD, QueryFields.TODAY)

            QueryPeriod.ThisMonth -> put(QueryFields.PERIOD, QueryFields.THIS_MONTH)

            QueryPeriod.LastMonth -> put(QueryFields.PERIOD, QueryFields.LAST_MONTH)

            QueryPeriod.ThisYear -> put(QueryFields.PERIOD, QueryFields.THIS_YEAR)

            QueryPeriod.LastYear -> put(QueryFields.PERIOD, QueryFields.LAST_YEAR)

            is QueryPeriod.LastMonths -> {
                put(QueryFields.PERIOD, QueryFields.LAST_MONTHS)
                put(QueryFields.MONTHS, period.count)
            }

            is QueryPeriod.Year -> {
                put(QueryFields.PERIOD, QueryFields.SPECIFIC_YEAR)
                put(QueryFields.YEAR, period.year)
            }

            is QueryPeriod.Month -> {
                put(QueryFields.PERIOD, QueryFields.SPECIFIC_MONTH)
                put(QueryFields.MONTH, period.month)
                put(QueryFields.YEAR, period.year)
            }

            is QueryPeriod.Between -> {
                put(QueryFields.PERIOD, QueryFields.BETWEEN)
                put(QueryFields.FROM, period.from.toString())
                put(QueryFields.TO, period.to.toString())
            }
        }
        put(QueryFields.MIN, min)
        put(QueryFields.MAX, max)
        put(QueryFields.GROUP_BY, groupBy?.key)
        put(QueryFields.COMPARE_WITH, compareWith?.key)
        put(QueryFields.SORT, sort?.key)
        put(QueryFields.LIMIT, limit)
    }
)
