package com.example.mymaser.document

import com.example.mymaser.currency.SupportedCurrency
import java.time.DateTimeException
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeParseException

/** Month names as typed, in English also shortened, to their number. */
internal val MONTH_NAMES: Map<String, Int> = buildMap {
    listOf(
        "january", "february", "march", "april", "may", "june", "july", "august", "september",
        "october", "november", "december"
    ).forEachIndexed { index, name ->
        put(name, index + 1)
        put(name.take(3), index + 1)
    }
    put("sept", 9)
    listOf(
        "ינואר", "פברואר", "מרץ", "אפריל", "מאי", "יוני", "יולי", "אוגוסט", "ספטמבר", "אוקטובר",
        "נובמבר", "דצמבר"
    ).forEachIndexed { index, name -> put(name, index + 1) }
    put("מרס", 3)
}

/** `08/12/2026`, `8.12.26` or `08-12-2026`: day first, as Israeli documents print dates. */
private val DAY_FIRST = Regex("(\\d{1,2})[/.-](\\d{1,2})[/.-](\\d{4}|\\d{2})")

/** `2026-11`, or `11/2026` and `11.26` as a payslip prints its month. */
private val YEAR_MONTH = Regex("(\\d{4})-(\\d{1,2})|(\\d{1,2})[/.-](\\d{4}|\\d{2})")

/**
 * The model is asked for YYYY-MM-DD but sometimes copies a date as the document prints it; those
 * are read day first. A time after the date is ignored.
 */
internal fun parseDate(text: String): LocalDate? {
    val dateOnly = text.trim().substringBefore('T').substringBefore(' ')
    try {
        return LocalDate.parse(dateOnly)
    } catch (_: DateTimeParseException) {
        // Not ISO; maybe printed day first.
    }
    val (day, month, year) = DAY_FIRST.matchEntire(dateOnly)?.destructured ?: return null
    return try {
        LocalDate.of(fullYear(year), month.toInt(), day.toInt())
    } catch (_: DateTimeException) {
        null
    }
}

internal fun parseYearMonth(text: String): YearMonth? {
    val (isoYear, isoMonth, month, year) = YEAR_MONTH.matchEntire(text.trim())?.destructured
        ?: return null
    return try {
        if (isoYear.isNotEmpty()) {
            YearMonth.of(isoYear.toInt(), isoMonth.toInt())
        } else {
            YearMonth.of(fullYear(year), month.toInt())
        }
    } catch (_: DateTimeException) {
        null
    }
}

internal fun fullYear(year: String): Int =
    if (year.length == 2) 2000 + year.toInt() else year.toInt()

/** With any mark in the middle, or none: files often hold two apostrophes for the quote. */
private val SHEKEL = Regex("ש[\"״'׳]{0,2}ח")

/** ISO code, symbol or a common local spelling, mapped to a supported currency code. */
fun normalizeCurrency(raw: String?): String? {
    val text = raw?.trim()?.uppercase().orEmpty()
    if (text.isEmpty()) return null
    SupportedCurrency.fromCode(text)?.let { return it.code }
    SupportedCurrency.fromSymbol(text)?.let { return it.code }
    if (SHEKEL.matches(text)) return SupportedCurrency.ILS.code
    return when (text) {
        "NIS", "שקל", "שקלים" -> SupportedCurrency.ILS.code
        else -> null
    }
}

/** Stands for what couldn't be read for certain: a whole cell, or one character of it. */
const val UNREADABLE_CELL = "?"
