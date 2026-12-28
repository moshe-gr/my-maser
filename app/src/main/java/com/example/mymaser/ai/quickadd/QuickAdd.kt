package com.example.mymaser.ai.quickadd

import com.example.mymaser.ai.reading.matchKnownName
import com.example.mymaser.core.usableAmount
import com.example.mymaser.currency.SupportedCurrency
import com.example.mymaser.document.MONTH_NAMES
import com.example.mymaser.history.Prefill
import java.time.LocalDate

/** What a typed or spoken note like "180 to Yad Eliezer" turned into. */
sealed interface QuickAdd {
    /** [date] is the past day the note gives, or null for today. */
    data class Parsed(val prefill: Prefill, val date: LocalDate? = null) : QuickAdd

    /** Too free-form to read locally; worth asking the model. */
    data object NeedsAi : QuickAdd
}

/**
 * An amount: `1,400.50`, `180.5`, or `180,50` with a decimal comma. Not followed by more digits, so
 * a mistyped 1,2000 is left to the model rather than read as 1.
 */
internal val NUMBER = Regex(
    """(?<![\d.,])(?:(\d{1,3}(?:,\d{3})+)(?:\.(\d+))?|(\d+)(?:\.(\d+)|,(\d{2}))?)(?![.,]?\d)"""
)

internal fun MatchResult.toAmount(): Double? {
    val [grouped, groupedPart, plain, plainPart, commaPart] = groupValues.drop(1)
    val whole = grouped.replace(",", "") + plain
    val part = (groupedPart + plainPart + commaPart).ifEmpty { "0" }
    return "$whole.$part".toDoubleOrNull()?.let(::usableAmount)
}

internal const val CURRENCY_SYMBOLS = "₪$€£"

internal fun currencyOf(symbol: Char): String? =
    SupportedCurrency.fromSymbol(symbol.toString())?.code

private val DONATION_WORDS = setOf(
    "gave", "give", "donated", "donate", "donation", "tzedakah", "תרמתי", "תרומה", "נתתי", "צדקה"
)
private val INCOME_WORDS =
    setOf("got", "received", "earned", "income", "קיבלתי", "הכנסה", "הרווחתי")

/** Income words that can also be the entry's name when nothing else is given. */
private val INCOME_NOUNS =
    setOf("salary", "paycheck", "wage", "wages", "bonus", "משכורת", "שכר", "בונוס")

/** Times [findDay] doesn't work out, the months in Hebrew also with "in", "from" or "to" joined. */
private val UNCLEAR_TIME_WORDS = setOf(
    "last", "ago", "week", "month", "morning", "evening", "night", "tomorrow", "sunday", "monday",
    "tuesday", "wednesday", "thursday", "friday", "saturday", "לפני", "שעבר", "שעברה", "שבוע",
    "חודש", "בחודש", "בבוקר", "בערב", "בלילה", "בצהריים", "מחר", "השבוע", "החודש", "בשבת"
) + MONTH_NAMES.keys.flatMap { listOf(it, "ב$it", "מ$it", "ל$it") }

/** Weekdays only after a word for "day", as names have words like ראשון and שני in them. */
private val HEBREW_DAY = setOf("יום", "ביום", "מיום")
private val HEBREW_WEEKDAYS = setOf(
    "ראשון", "שני", "שלישי", "רביעי", "חמישי", "שישי", "שבת", "א", "ב", "ג", "ד", "ה", "ו"
)

/** Whether [words] of a note say a time only the model can work out. */
internal fun sayUnclearTime(words: List<String>): Boolean =
    words.any { it in UNCLEAR_TIME_WORDS } || words.zipWithNext().any { [day, which] ->
        day in HEBREW_DAY && which.trim('\'', '׳') in HEBREW_WEEKDAYS
    }

internal val FILLER_WORDS =
    setOf("to", "for", "from", "the", "a", "an", "of", "on", "ל", "עבור", "של", "מ", "ב", "-")

/** Words before a date, dropped only when the note has one. */
private val DATE_WORDS = setOf("date", "תאריך", "בתאריך", "ביום")

internal val CURRENCY_WORDS = mapOf(
    "ils" to "ILS", "nis" to "ILS", "shekel" to "ILS", "shekels" to "ILS", "ש\"ח" to "ILS",
    "ש״ח" to "ILS", "שח" to "ILS", "שקל" to "ILS", "שקלים" to "ILS",
    "usd" to "USD", "dollar" to "USD", "dollars" to "USD", "דולר" to "USD", "דולרים" to "USD",
    "eur" to "EUR", "euro" to "EUR", "euros" to "EUR", "יורו" to "EUR",
    "gbp" to "GBP", "pound" to "GBP", "pounds" to "GBP", "פאונד" to "GBP"
)

/**
 * Reads a short note offline: an amount, an optional currency and day, a name, and whether it's
 * income or a donation from keywords or from the names the user already has. Anything unclear is
 * left to the model, including notes with both kinds of keyword, or with another number, such as a
 * second amount, that isn't part of a known name.
 */
fun parseQuickAdd(
    text: String,
    incomeNames: List<String>,
    donationNames: List<String>,
    today: LocalDate
): QuickAdd {
    val [undated, date] = when (val day = findDay(text, today, incomeNames + donationNames)) {
        NoteDay.None -> text to null
        NoteDay.Unclear -> return QuickAdd.NeedsAi
        is NoteDay.Found -> text.replaceRange(day.range, " ") to day.date
    }
    val match = NUMBER.find(undated) ?: return QuickAdd.NeedsAi
    val amount = match.toAmount() ?: return QuickAdd.NeedsAi

    var currency: String? = null
    val rest = undated.removeRange(match.range).map { char ->
        if (char in CURRENCY_SYMBOLS) {
            currency = currencyOf(char)
            ' '
        } else {
            char
        }
    }.joinToString("")

    val kinds = mutableSetOf<Boolean>()
    var incomeNoun: String? = null
    val nameWords = rest.split(Regex("\\s+")).filter { it.isNotBlank() }.filter { word ->
        val key = word.lowercase().trim(',', '.', '!', '?')
        when {
            key in CURRENCY_WORDS -> {
                currency = CURRENCY_WORDS.getValue(key)
                false
            }

            key in DONATION_WORDS -> {
                kinds += true
                false
            }

            key in INCOME_WORDS -> {
                kinds += false
                false
            }

            key in INCOME_NOUNS -> {
                kinds += false
                incomeNoun = word
                false
            }

            key in FILLER_WORDS -> false

            key in DATE_WORDS -> date == null

            else -> true
        }
    }
    if (kinds.size > 1) return QuickAdd.NeedsAi
    val typed = nameWords.joinToString(" ").trim(',', '.', ' ')

    val [name, kind] = resolveName(typed, kinds.singleOrNull(), incomeNames, donationNames)
        ?: return QuickAdd.NeedsAi
    val isKnown = name in (if (kind) donationNames else incomeNames)
    if (!isKnown) {
        // Any digit left: a date such as 5/12 or 1,2000 isn't a number by itself.
        if (rest.any { it.isDigit() }) return QuickAdd.NeedsAi
        val words = rest.split(Regex("\\s+")).map { it.lowercase().trim(',', '.', '!', '?') }
        if (sayUnclearTime(words)) return QuickAdd.NeedsAi
    }
    val finalName = name.ifEmpty { incomeNoun.orEmpty() }
    if (finalName.isEmpty()) return QuickAdd.NeedsAi
    return QuickAdd.Parsed(
        Prefill(finalName, amount, currency, kind),
        date?.takeIf { it != today }
    )
}

/**
 * The name and kind, matching the user's existing names when possible. A Hebrew "ל" (to) or "מ"
 * (from) stuck to the name is dropped when it fits the kind.
 */
private fun resolveName(
    typed: String,
    isDonation: Boolean?,
    incomeNames: List<String>,
    donationNames: List<String>
): Pair<String, Boolean>? {
    fun known(name: String, donation: Boolean): String? {
        val names = if (donation) donationNames else incomeNames
        return matchKnownName(name, names).takeIf { match -> names.any { it == match } }
    }
    val withoutPrefix = typed.takeIf { it.length > 2 }?.drop(1)
    val candidates = buildList {
        add(typed to null)
        if (typed.startsWith("ל") && withoutPrefix != null) add(withoutPrefix to true)
        if (typed.startsWith("מ") && withoutPrefix != null) add(withoutPrefix to false)
    }
    val kinds = isDonation?.let { listOf(it) } ?: listOf(true, false)
    for ([candidate, prefixKind] in candidates) {
        for (kind in kinds) {
            if (prefixKind != null && prefixKind != kind) continue
            known(candidate, kind)?.let { return it to kind }
        }
    }
    val kind = isDonation ?: return null
    val prefix = if (kind) "ל" else "מ"
    val name = if (withoutPrefix != null && typed.startsWith(prefix)) withoutPrefix else typed
    return name to kind
}
