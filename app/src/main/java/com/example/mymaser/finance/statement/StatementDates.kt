package com.example.mymaser.finance.statement

import com.example.mymaser.ai.parseDate
import java.time.LocalDate

/** Which of the first two numbers in `11/05/2026` is the day. */
internal enum class DateOrder {
    DayFirst,
    MonthFirst,

    /** The same column has dates that fit only one and dates that fit only the other. */
    Unclear
}

private val THREE_NUMBERS = Regex("(\\d{1,2})[/.-](\\d{1,2})[/.-](\\d{4}|\\d{2})")
private const val LAST_MONTH = 12
private const val LAST_DAY = 31

/** The day it is either way round, null when there's no such day. */
private class PrintedDate(val dayFirst: LocalDate?, val monthFirst: LocalDate?)

private fun printedDate(text: String): PrintedDate? {
    val date = text.visible().substringBefore('T').substringBefore(' ')
    val [_, first, second, year] = THREE_NUMBERS.matchEntire(date)?.groupValues ?: return null
    return PrintedDate(parseDate("$first/$second/$year"), parseDate("$second/$first/$year"))
}

/**
 * Israeli statements print the day first; month first takes a date that can't be otherwise. When
 * all of [dates] may be either, it's [otherwise].
 */
internal fun dateOrder(dates: List<String>, otherwise: DateOrder = DateOrder.DayFirst): DateOrder {
    val printed = dates.mapNotNull(::printedDate)
    val isMonthFirst = printed.any { it.dayFirst == null && it.monthFirst != null }
    val isDayFirst = printed.any { it.monthFirst == null && it.dayFirst != null }
    return when {
        isMonthFirst && isDayFirst -> DateOrder.Unclear
        isMonthFirst -> DateOrder.MonthFirst
        isDayFirst -> DateOrder.DayFirst
        else -> otherwise
    }
}

/** The day in [text], or null when it isn't one or, with an unclear [order], may be another. */
internal fun readDate(text: String, order: DateOrder): LocalDate? {
    val printed = printedDate(text)
    if (order == DateOrder.DayFirst || printed == null) return parseDate(text)
    if (order == DateOrder.MonthFirst) return printed.monthFirst
    return listOfNotNull(printed.dayFirst, printed.monthFirst).distinct().singleOrNull()
}

private val DAY_AND_MONTH = Regex("(\\d{1,2})[/.](\\d{1,2})")

/** The day in [text], which has no year: the last such day until [until]. */
internal fun readDayAndMonth(text: String, until: LocalDate): LocalDate? {
    val [_, day, month] = DAY_AND_MONTH.matchEntire(text.visible())?.groupValues ?: return null
    return listOf(until.year, until.year - 1)
        .mapNotNull { parseDate("$day/$month/$it") }
        .firstOrNull { !it.isAfter(until) }
}

/**
 * The day a statement is of, going by the dates over its table, for transactions without a year.
 * Null when there are none, or they're so far apart that the year could be another.
 */
internal fun statementDay(preface: List<String>, today: LocalDate): LocalDate? {
    val days = preface.flatMap { DATE_IN_TEXT.findAll(it.visible()) }
        .mapNotNull { anyDate(it.value) }
        .filter { it.year in STATEMENT_YEARS && !it.isAfter(today) }
    val last = days.maxOrNull() ?: return null
    return last.takeIf { days.min().isAfter(it.minusYears(1)) }
}

private const val SHORTEST_DATE = 6

private fun anyDate(text: String): LocalDate? {
    val visible = text.visible()
    // Most cells aren't dates, and finding that out by parsing is slow.
    if (visible.length < SHORTEST_DATE || !visible.first().isDigit()) return null
    return readDate(visible, DateOrder.DayFirst) ?: readDate(visible, DateOrder.MonthFirst)
}

internal fun isDate(text: String): Boolean = anyDate(text) != null

/** Also a day without a year, as long as nothing else is beside it. */
internal fun isDay(text: String): Boolean =
    isDate(text) || (' ' !in text.visible() && looksLikeDate(text))

private const val MONTH_NAME =
    "(?:jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?|aug(?:ust)?|" +
        "sept?(?:ember)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?|" +
        "[בל]?(?:ינואר|פברואר|מרץ|מרס|אפריל|מאי|יוני|יולי|אוגוסט|ספטמבר|אוקטובר|נובמבר|דצמבר))"
private const val DAY_NUMBER = "\\d{1,2}(?:st|nd|rd|th)?"
private val DATE_LIKE = Regex(
    "(?:\\d{4}[/.-]\\d{1,2}[/.-]\\d{1,2}|\\d{1,2}[/.-]\\d{1,2}[/.-](?:\\d{4}|\\d{2})|" +
        "(\\d{1,2})/(\\d{1,2})|" +
        "$DAY_NUMBER[ -]?$MONTH_NAME(?!\\p{L})(?:\\d{4}|\\d{2})?|" +
        "$MONTH_NAME\\.?[ -]?$DAY_NUMBER)(?![\\d/])",
    RegexOption.IGNORE_CASE
)

/**
 * Whether a cell starts with a day in any way one is printed, such as `03/25` or `Mar 25`. Wider
 * than what can be read, as it only tells what a document is. `12.05` isn't one: it may be an
 * amount.
 */
internal fun looksLikeDate(text: String): Boolean {
    val match = DATE_LIKE.matchAt(text.visible(), 0) ?: return false
    val numbers = match.groupValues.drop(1).filter { it.isNotEmpty() }.map(String::toInt)
    return numbers.isEmpty() ||
        (numbers.all { it in 1..LAST_DAY } && numbers.any { it <= LAST_MONTH })
}

private val DATE_IN_TEXT =
    Regex("(?<![\\d/.-])\\d{1,4}[/.-]\\d{1,2}[/.-]\\d{1,4}(?![/-]?\\d)")
private val MONTH_IN_TEXT = Regex(
    "(?<![\\d/.-])(?:0?[1-9]|1[0-2])[/.-]20\\d{2}(?![/-]?\\d)|" +
        "(?:שנת|\\byear|$MONTH_NAME(?: $DAY_NUMBER)?),? 20\\d{2}(?!\\d)",
    RegexOption.IGNORE_CASE
)
private val STATEMENT_YEARS = 2000..2049

/** [text] with a line break for every day, month and year, whose digits are no account's. */
internal fun withoutDates(text: String): String = text.replace('\n', ' ')
    .replace(DATE_IN_TEXT) { if (anyDate(it.value)?.year in STATEMENT_YEARS) "\n" else it.value }
    .replace(MONTH_IN_TEXT, "\n")
