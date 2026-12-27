package com.example.mymaser.history

import com.example.mymaser.core.roundedToCents
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs

enum class SummaryPeriod { ThisMonth, ThisYear, LastYear, Last12Months, AllTime }

data class MonthTotal(val month: YearMonth, val total: Double)

/** One monthly occurrence of a source; a source paid twice a month has two. */
data class Recurrence(
    val typicalDay: Int,
    val nextExpected: LocalDate,
    /** The source's entries closest to this occurrence: all of them when it is the only one. */
    val entries: List<History>
)

data class NameAnalytics(
    /** Entries for this name and type inside the period, newest first. */
    val entries: List<History>,
    val total: Double,
    val average: Double,
    val highest: Double?,
    val lowest: Double?,
    val firstTime: Long?,
    val lastTime: Long?,
    /** Total for the comparable earlier period, or null when the period has none. */
    val previousTotal: Double?,
    /** This name's fraction of everything of the same type in the period, or null if that is zero. */
    val shareOfType: Double?,
    /** Net change this name made to the maser balance in the period. */
    val maserEffect: Double,
    /** The last 12 months, oldest first, ending with the current month. */
    val monthly: List<MonthTotal>,
    /** By usual day; empty when the name doesn't recur. */
    val recurrences: List<Recurrence>
) {
    val count: Int get() = entries.size

    /** Relative change versus [previousTotal], or null when there is nothing to compare with. */
    val change: Double?
        get() = relativeChange(total, previousTotal)
}

internal const val MONTHS_IN_CHART = 12
private const val RECURRENCE_LOOKBACK_DAYS = 365L
private const val RECURRENCE_MIN_MONTHS = 3
private const val RECURRENCE_DAY_TOLERANCE = 3
private const val RECURRENCE_MIN_SHARE = 0.75

/** More occurrences a month than this look weekly or random rather than monthly. */
private const val RECURRENCE_MAX_PER_MONTH = 3

/** About two missed months; a source quiet for longer has stopped. */
private const val RECURRENCE_STALE_DAYS = 62L

/** An entry up to this long before the expected date is that occurrence logged early. */
internal const val EARLY_LOG_DAYS = 5

/** An occurrence is offered for logging, and an entry counts as it logged late, up to this long after. */
internal const val LATE_LOG_DAYS = 10

/** [day] of this month, or its last day when the month is shorter. */
internal fun YearMonth.atDayClamped(day: Int): LocalDate = atDay(minOf(day, lengthOfMonth()))

/** Whether the occurrence [expected] is logged: a little early, a little late, or later in its own month. */
internal fun List<LocalDate>.hasEntryFor(expected: LocalDate): Boolean = any { date ->
    ChronoUnit.DAYS.between(expected, date) in -EARLY_LOG_DAYS..LATE_LOG_DAYS ||
        (date.isAfter(expected) && YearMonth.from(date) == YearMonth.from(expected))
}

/** The latest entry of the usual [amount], so a one-off's flags don't stand for the whole source. */
internal fun List<History>.latestOfAmount(amount: Double, currency: String? = null): History =
    filter { it.amount == amount && (currency == null || it.currency == currency) }
        .maxByOrNull { it.timeStamp } ?: maxBy { it.timeStamp }

/** Entries grouped by type and name, the unit recurrence is detected on; unnamed entries are left out. */
internal fun List<History>.bySource(): Map<Pair<Boolean, String>, List<History>> =
    groupBy { it.isDonation to nameKey(it.name) }.filterKeys { [_, key] -> key.isNotEmpty() }

fun periodRange(period: SummaryPeriod, now: ZonedDateTime): TimeRange? = when (period) {
    SummaryPeriod.ThisMonth -> monthRange(now)

    SummaryPeriod.ThisYear -> yearRange(now)

    SummaryPeriod.LastYear -> previousYearRange(now)

    SummaryPeriod.Last12Months -> {
        val start = YearMonth.from(now).minusMonths(MONTHS_IN_CHART - 1L).atDay(1)
        TimeRange(start.startMillis(now.zone), now.toLocalDate().plusDays(1).startMillis(now.zone))
    }

    SummaryPeriod.AllTime -> null
}

/**
 * The earlier stretch [period] is fairly compared with, or null when there is none. This year
 * compares with last year up to the same date, so a year in progress isn't measured against a
 * whole one. This month has no comparison: most entries come once a month, on their own day.
 */
fun previousPeriodRange(period: SummaryPeriod, now: ZonedDateTime): TimeRange? {
    val today = now.toLocalDate()
    val zone = now.zone
    return when (period) {
        SummaryPeriod.ThisYear -> {
            val lastYearToday = today.minusYears(1)
            TimeRange(
                lastYearToday.withDayOfYear(1).startMillis(zone),
                lastYearToday.plusDays(1).startMillis(zone)
            )
        }

        SummaryPeriod.LastYear -> {
            val start = today.withDayOfYear(1).minusYears(2)
            TimeRange(start.startMillis(zone), start.plusYears(1).startMillis(zone))
        }

        SummaryPeriod.Last12Months -> {
            val current = periodRange(SummaryPeriod.Last12Months, now)!!
            val start = YearMonth.from(today).minusMonths(2L * MONTHS_IN_CHART - 1).atDay(1)
            TimeRange(start.startMillis(zone), current.start)
        }

        SummaryPeriod.ThisMonth, SummaryPeriod.AllTime -> null
    }
}

private fun List<History>.within(range: TimeRange?) =
    if (range == null) this else filter { it.timeStamp in range }

private fun List<History>.sumAmounts() = sumOf { it.amount }

fun computeNameAnalytics(
    history: List<History>,
    entry: History,
    period: SummaryPeriod,
    now: ZonedDateTime
): NameAnalytics {
    val key = nameKey(entry.name)
    val sameType = history.filter { it.isDonation == entry.isDonation }
    val forName = sameType.filter { nameKey(it.name) == key }
    val range = periodRange(period, now)
    val inPeriod = forName.within(range).sortedByDescending { it.timeStamp }
    val total = inPeriod.sumAmounts()
    val typeTotal = sameType.within(range).sumAmounts()
    val currentMonth = YearMonth.from(now)

    return NameAnalytics(
        entries = inPeriod,
        total = total,
        average = if (inPeriod.isEmpty()) 0.0 else total / inPeriod.size,
        highest = inPeriod.maxOfOrNull { it.amount },
        lowest = inPeriod.minOfOrNull { it.amount },
        firstTime = inPeriod.lastOrNull()?.timeStamp,
        lastTime = inPeriod.firstOrNull()?.timeStamp,
        previousTotal = previousPeriodRange(period, now)?.let { forName.within(it).sumAmounts() },
        shareOfType = if (typeTotal > 0) total / typeTotal else null,
        maserEffect = inPeriod.sumOf { it.maserDelta },
        monthly = (MONTHS_IN_CHART - 1 downTo 0).map { back ->
            val month = currentMonth.minusMonths(back.toLong())
            MonthTotal(
                month,
                forName.filter { YearMonth.from(it.localDate(now.zone)) == month }.sumAmounts()
            )
        },
        recurrences = detectRecurrences(forName, now)
    )
}

internal fun circularDayDistance(a: Int, b: Int): Int {
    val diff = abs(a - b)
    return minOf(diff, 31 - diff)
}

/**
 * How a name recurs monthly, one [Recurrence] per occurrence in a month, sorted by usual day.
 *
 * A name recurs once a month when, over the past year, it appeared in at least three different
 * months, most of its entries landed within a few days of the same day of the month, and it
 * hasn't gone quiet. Failing that, it recurs several times a month when most of its entries fall
 * into a few such days, each kept up nearly every month; days that went quiet are left out.
 */
fun detectRecurrences(entries: List<History>, now: ZonedDateTime): List<Recurrence> {
    val since = now.minusDays(RECURRENCE_LOOKBACK_DAYS).toInstant().toEpochMilli()
    val dates = entries.filter { it.timeStamp >= since }.map { it.localDate(now.zone) }
    val single = onceMonthlyDay(dates, now.toLocalDate())
    if (single != null) return listOf(recurrence(single, entries, now))

    val lastByDay = severalMonthlyDays(dates)
    if (lastByDay.isEmpty()) return emptyList()
    // Stopped days still claim their own entries, so those don't sway an active day's amount.
    val byDay = entries.groupBy { entry ->
        val day = entry.localDate(now.zone).dayOfMonth
        lastByDay.keys.minBy { circularDayDistance(day, it) }
    }
    return lastByDay
        .filterValues { ChronoUnit.DAYS.between(it, now.toLocalDate()) <= RECURRENCE_STALE_DAYS }
        .keys
        .sorted()
        .map { recurrence(it, byDay[it].orEmpty(), now) }
}

private fun onceMonthlyDay(dates: List<LocalDate>, today: LocalDate): Int? {
    if (dates.map(YearMonth::from).distinct().size < RECURRENCE_MIN_MONTHS) return null
    if (ChronoUnit.DAYS.between(dates.max(), today) > RECURRENCE_STALE_DAYS) return null
    val typicalDay = typicalDay(dates)
    val consistent =
        dates.count { circularDayDistance(it.dayOfMonth, typicalDay) <= RECURRENCE_DAY_TOLERANCE }
    return typicalDay.takeIf { consistent >= dates.size * RECURRENCE_MIN_SHARE }
}

/** Each usual day with the last date it was kept; empty unless a few days explain most entries. */
private fun severalMonthlyDays(dates: List<LocalDate>): Map<Int, LocalDate> {
    val clusters = mutableListOf<List<LocalDate>>()
    var left = dates
    while (left.isNotEmpty()) {
        val center = (1..31).maxBy { candidate ->
            left.count { circularDayDistance(it.dayOfMonth, candidate) <= RECURRENCE_DAY_TOLERANCE }
        }
        val [cluster, rest] = left.partition {
            circularDayDistance(it.dayOfMonth, center) <= RECURRENCE_DAY_TOLERANCE
        }
        if (!cluster.isNearlyEveryMonth()) break
        clusters += cluster
        left = rest
    }
    if (clusters.size !in 2..RECURRENCE_MAX_PER_MONTH) return emptyMap()
    if (clusters.sumOf { it.size } < dates.size * RECURRENCE_MIN_SHARE) return emptyMap()
    return clusters.associate { typicalDay(it) to it.max() }
}

/** In at least three months, and in most months from its first to its last. */
private fun List<LocalDate>.isNearlyEveryMonth(): Boolean {
    val months = map(YearMonth::from).distinct()
    if (months.size < RECURRENCE_MIN_MONTHS) return false
    val span = ChronoUnit.MONTHS.between(months.min(), months.max()) + 1
    return months.size >= span * RECURRENCE_MIN_SHARE
}

private fun typicalDay(dates: List<LocalDate>): Int =
    (1..31).minBy { candidate -> dates.sumOf { circularDayDistance(it.dayOfMonth, candidate) } }

/** Next expected is the first occurrence not logged yet; last month's only while it can still be logged late. */
private fun recurrence(typicalDay: Int, entries: List<History>, now: ZonedDateTime): Recurrence {
    val currentMonth = YearMonth.from(now)
    val dates = entries.map { it.localDate(now.zone) }
    val lateLimit = now.toLocalDate().minusDays(LATE_LOG_DAYS.toLong())
    val nextExpected = generateSequence(currentMonth.minusMonths(1)) { it.plusMonths(1) }
        .map { it.atDayClamped(typicalDay) }
        .filter { YearMonth.from(it) >= currentMonth || !it.isBefore(lateLimit) }
        .first { !dates.hasEntryFor(it) }
    return Recurrence(typicalDay, nextExpected, entries)
}

private val CSV_DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT)
private val FORMULA_START = setOf('=', '+', '-', '@', '\t', '\r')

/** Quotes a CSV field, and defuses text a spreadsheet would otherwise run as a formula. */
private fun csvField(value: String): String {
    val safe = if (value.firstOrNull() in FORMULA_START) "'$value" else value
    return "\"" + safe.replace("\"", "\"\"") + "\""
}

private fun Double.csvNumber() = roundedToCents().toPlainString()

/**
 * CSV of [entries] as shown (converted), oldest first, with each entry's stored amount and
 * currency from [originalOf] alongside.
 */
fun entriesToCsv(
    entries: List<History>,
    zone: ZoneId,
    originalOf: (History) -> History = { it }
): String = buildString {
    appendLine(
        "date,name,type,amount,currency,original_amount,original_currency," +
            "maser_percentage,maser_effect,tax_only,tax_credit,receipt_number,note,to_take_care_of,remind_on"
    )
    entries.sortedBy { it.timeStamp }.forEach { entry ->
        val original = originalOf(entry)
        appendLine(
            listOf(
                Instant.ofEpochMilli(entry.timeStamp).atZone(zone).format(CSV_DATE_TIME),
                csvField(entry.name),
                if (entry.isDonation) "donation" else "income",
                entry.amount.csvNumber(),
                entry.currency,
                original.amount.csvNumber(),
                original.currency,
                entry.maserPercentage.toDouble().csvNumber(),
                entry.maserDelta.csvNumber(),
                entry.isTaxOnlyDonation.toString(),
                entry.isTaxCreditDonation.toString(),
                csvField(entry.receipt),
                csvField(entry.note),
                entry.followUp.toString(),
                entry.followUpDay?.toString().orEmpty()
            ).joinToString(",")
        )
    }
}
