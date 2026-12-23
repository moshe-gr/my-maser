package com.example.mymaser.ai

import java.time.DateTimeException
import java.time.LocalDate

/** The day a quick-add note is about. */
internal sealed interface NoteDay {
    data object None : NoteDay

    /** More than one day, or one that can't be, e.g. in the future. */
    data object Unclear : NoteDay

    /** [range] is where the note says it. */
    data class Found(val date: LocalDate, val range: IntRange) : NoteDay
}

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

private const val NOT_IN_WORD = "(?<![\\p{L}\\d.,/-])"
private const val WORD_END = "(?!\\p{L})"
private const val YEAR = "(?:,? +(20\\d{2})(?!\\d))?"

/** Longest first, so "december" isn't read as "dec". */
private val MONTH = MONTH_NAMES.keys.sortedByDescending { it.length }.joinToString("|", "(", ")")

private val DAYS_AGO = listOf(
    "(?:the )?day before yesterday|שלשום" to 2L,
    "yesterday|אתמול" to 1L,
    "today|היום" to 0L
).map { [words, days] ->
    Regex("$NOT_IN_WORD(?:$words)$WORD_END", RegexOption.IGNORE_CASE) to days
}

/**
 * `5/12`, `5.12.26`: day first, as [parseDate] reads them. Two numbers with a dot are an amount
 * unless a word like "on" comes before them.
 */
private val NUMERIC_DAY = Regex(
    "$NOT_IN_WORD(on +|בתאריך +|ב-?)?(\\d{1,2})([/.])(\\d{1,2})(?:\\3(\\d{4}|\\d{2}))?" +
        "(?![\\d/-]|[.,]\\d)",
    RegexOption.IGNORE_CASE
)

/** `December 1`, `dec 1st 2026`. */
private val MONTH_THEN_DAY = Regex(
    "$NOT_IN_WORD(?:on +)?$MONTH\\.? +(\\d{1,2})(?:st|nd|rd|th)?(?![\\p{L}\\d]|[.,/]\\d)$YEAR",
    RegexOption.IGNORE_CASE
)

/** `1 December`, `1st of December 2026`, `ב-5 בדצמבר`. */
private val DAY_THEN_MONTH = Regex(
    "$NOT_IN_WORD(?:on +|ב-?|ה-?)?(?:the +)?(\\d{1,2})(?:st|nd|rd|th)? +(?:of +|[בל]-?)?" +
        "$MONTH$WORD_END$YEAR",
    RegexOption.IGNORE_CASE
)

/** The day [text] gives, unless it's part of one of the [names] it mentions, like "Torah Today". */
internal fun findDay(text: String, today: LocalDate, names: List<String>): NoteDay {
    val mentioned = names.filter { it.isNotBlank() }.flatMap { name ->
        Regex(Regex.escape(name.trim()), RegexOption.IGNORE_CASE).findAll(text).map { it.range }
    }

    fun Regex.inNote() = findAll(text).filter { match ->
        mentioned.none { match.range.first >= it.first && match.range.last <= it.last }
    }

    val relative = DAYS_AGO.flatMap { [pattern, days] ->
        pattern.inNote().map { it.range to today.minusDays(days) }
    }
    // "The day before yesterday" has "yesterday" in it.
    val daysAgo = relative.filter { [range, _] ->
        relative.none { it.first != range && range.first in it.first }
    }
    val numeric = NUMERIC_DAY.inNote().mapNotNull {
        val [prefix, day, separator, month, year] = it.groupValues.drop(1)
        if (separator == "." && prefix.isEmpty() && year.isEmpty()) return@mapNotNull null
        it.range to dayOf(day, month.toInt(), year, today)
    }
    val monthFirst = MONTH_THEN_DAY.inNote().map {
        val [month, day, year] = it.groupValues.drop(1)
        it.range to dayOf(day, MONTH_NAMES.getValue(month.lowercase()), year, today)
    }
    val dayFirst = DAY_THEN_MONTH.inNote().map {
        val [day, month, year] = it.groupValues.drop(1)
        it.range to dayOf(day, MONTH_NAMES.getValue(month.lowercase()), year, today)
    }
    val found = daysAgo + numeric + monthFirst + dayFirst
    if (found.isEmpty()) return NoteDay.None
    val [range, date] = found.singleOrNull() ?: return NoteDay.Unclear
    return if (date == null) NoteDay.Unclear else NoteDay.Found(date, range)
}

/** Without a [year], the last time that day came round. Null when there's no such past day. */
private fun dayOf(day: String, month: Int, year: String, today: LocalDate): LocalDate? = try {
    if (year.isEmpty()) {
        LocalDate.of(today.year, month, day.toInt()).let {
            if (it.isAfter(today)) it.minusYears(1) else it
        }
    } else {
        LocalDate.of(fullYear(year), month, day.toInt()).takeUnless { it.isAfter(today) }
    }
} catch (_: DateTimeException) {
    null
}
