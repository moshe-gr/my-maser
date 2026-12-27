package com.example.mymaser.finance.statement

import com.example.mymaser.document.fullYear
import com.example.mymaser.document.parseDate
import java.time.LocalDate
import java.time.YearMonth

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
    val [one, other] = listOf(first, second).map(String::toInt)
    return PrintedDate(
        dayOf(fullYear(year), month = other, day = one),
        dayOf(fullYear(year), month = one, day = other)
    )
}

/** Null when there's no such day. Most dates are one only one way round, and throwing is slow. */
private fun dayOf(year: Int, month: Int, day: Int): LocalDate? {
    if (month !in 1..LAST_MONTH) return null
    return YearMonth.of(year, month).takeIf { it.isValidDay(day) }?.atDay(day)
}

/**
 * Israeli statements print the day first; month first takes a date that can't be otherwise. When
 * all of [dates] may be either, it's [otherwise].
 */
internal fun dateOrder(dates: List<String>, otherwise: DateOrder = DateOrder.DayFirst): DateOrder {
    val printed = dates.mapNotNull { printedDate(it) ?: inYear(it, LEAP_YEAR) }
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
        ?: return parseDate(text)
    return when (order) {
        DateOrder.DayFirst -> printed.dayFirst

        DateOrder.MonthFirst -> printed.monthFirst

        DateOrder.Unclear ->
            listOfNotNull(printed.dayFirst, printed.monthFirst).distinct().singleOrNull()
    }
}

private val DAY_AND_MONTH = Regex("\\d{1,2}[/.]\\d{1,2}")

/** Has every day there is. */
private const val LEAP_YEAR = 2024

private fun inYear(text: String, year: Int): PrintedDate? =
    text.visible().takeIf(DAY_AND_MONTH::matches)?.let { printedDate("$it/$year") }

/** The first and last of the dates over a statement's table. */
internal data class StatementDays(val first: LocalDate, val last: LocalDate)

/** A statement's only date may be the first of its days, so one so soon after may be as well. */
private const val MONTHS_AFTER = 3L

/**
 * The day in [text], which has no year: one of the statement's own [days], else the last such day
 * before them. Null when it may as well be one soon after.
 */
internal fun readDayAndMonth(text: String, days: StatementDays, order: DateOrder): LocalDate? =
    dayWithin(text, days.first, days.last, order)
        ?: dayWithin(
            text,
            days.last.minusYears(1).plusDays(1),
            days.last.plusMonths(MONTHS_AFTER),
            order
        )

/** The only day from [from] to [to] that [text], which has no year, may be. */
internal fun dayWithin(text: String, from: LocalDate, to: LocalDate, order: DateOrder): LocalDate? =
    (from.year..to.year).mapNotNull { inYear(text, it) }
        .flatMap { printed ->
            listOfNotNull(
                printed.dayFirst.takeIf { order != DateOrder.MonthFirst },
                printed.monthFirst.takeIf { order != DateOrder.DayFirst }
            )
        }
        .filter { it in from..to }.distinct().singleOrNull()

/**
 * The days a statement is of, going by the dates over its table, for transactions without a year.
 * Null when there are none, or they're so far apart that the year could be another. Its last day
 * may be still to come, but years ahead is something else, such as when a card expires. When they
 * don't tell their own order, it's [order], that of the transactions; null if that's unclear too.
 */
internal fun statementDays(
    preface: List<String>,
    today: LocalDate,
    order: DateOrder
): StatementDays? {
    val dates = preface.flatMap { DATE_IN_TEXT.findAll(it.visible()) }.map { it.value }
        .filter { date ->
            anyDate(date)?.let { it.year in STATEMENT_YEARS && !it.isAfter(today.plusYears(1)) }
                ?: false
        }
    if (dates.isEmpty()) return null
    val own = dateOrder(dates, otherwise = order)
    val days = dates.map { readDate(it, own) ?: return null }
    return StatementDays(days.min(), days.max())
        .takeIf { it.first.isAfter(it.last.minusYears(1)) }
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

/** Of a loan's payments, which may be long over or go on for decades. */
private val LOAN_YEARS = 1970..2099

/** The days that [texts] print, for the order all of a loan's paper is in. */
internal fun datesIn(texts: List<String>): List<String> =
    texts.flatMap { DATE_IN_TEXT.findAll(it.visible()) }.map { it.value }
        .filter { anyDate(it)?.year in LOAN_YEARS }

/** [text] with [change] made to what's between the days, months and years in it. */
internal fun changedBetweenDates(text: String, change: (String) -> String): String = buildString {
    val days = DATE_IN_TEXT.findAll(text).filter { anyDate(it.value)?.year in STATEMENT_YEARS }
    var at = 0
    (days + MONTH_IN_TEXT.findAll(text)).map { it.range }.sortedBy { it.first }.forEach { date ->
        if (date.first < at) return@forEach
        append(change(text.substring(at, date.first)))
        append(text, date.first, date.last + 1)
        at = date.last + 1
    }
    append(change(text.substring(at)))
}

/** [text] with a line break for every day, month and year, whose digits are no account's. */
internal fun withoutDates(text: String): String = text.replace('\n', ' ')
    .replace(DATE_IN_TEXT) { if (anyDate(it.value)?.year in STATEMENT_YEARS) "\n" else it.value }
    .replace(MONTH_IN_TEXT, "\n")
