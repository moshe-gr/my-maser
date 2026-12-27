package com.example.mymaser.finance.statement

import com.example.mymaser.document.normalizeCurrency
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs

/** An amount as a statement prints it, in the currency's smallest unit, such as agorot. */
data class StatementMoney(val minor: Long, val currency: String?)

/** Marks that steer the direction of text, and never belong to a value. */
private val INVISIBLE = Regex("[\u200B-\u200F\u202A-\u202E\u2066-\u2069\uFEFF]")

internal fun String.visible(): String = replace(INVISIBLE, "").replace('\u00A0', ' ').trim()

private val CURRENCY_MARK = Regex(
    "[₪$€£]|ש[\"״'׳]{1,2}ח|(?<!\\p{L})(?:שח|NIS|ILS|USD|EUR|GBP)(?!\\p{L})",
    RegexOption.IGNORE_CASE
)

/** The one currency [title] names for its column, as in `סכום חיוב (₪)`. */
internal fun currencyIn(title: String): String? =
    CURRENCY_MARK.findAll(title.visible()).mapNotNull { normalizeCurrency(it.value) }
        .distinct().singleOrNull()

private val NUMBER = Regex("(?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d+)?|\\.\\d+")
private const val MINUS = "[-−–]"
private val SIGNED =
    Regex("($MINUS|\\+)? ?(${NUMBER.pattern}) ?($MINUS)?|\\((${NUMBER.pattern})\\)")

/** A longer number is a reference or an account, not an amount. */
private const val MAX_WHOLE_DIGITS = 10

/** Decimal digits of every currency the app supports. */
internal const val MINOR_DIGITS = 2

/**
 * The amount in a cell that holds nothing else, or null. `1,234` is a thousand, as Israeli
 * statements print it, and `12,34` is no amount at all, rather than a guess at one.
 */
fun parseMoney(text: String): StatementMoney? {
    val visible = text.visible()
    val marks = CURRENCY_MARK.findAll(visible).mapNotNull { normalizeCurrency(it.value) }.toSet()
    if (marks.size > 1) return null
    val match = SIGNED.matchEntire(visible.replace(CURRENCY_MARK, "").trim()) ?: return null
    val [_, before, plain, after, bracketed] = match.groupValues
    val number = BigDecimal(plain.ifEmpty { bracketed }.replace(",", ""))
    if (number.precision() - number.scale() > MAX_WHOLE_DIGITS) return null
    val isNegative = bracketed.isNotEmpty() || after.isNotEmpty() ||
        (before.isNotEmpty() && before != "+")
    // A spreadsheet may hold more digits than it shows.
    val minor = number.setScale(MINOR_DIGITS, RoundingMode.HALF_UP).unscaledValue().toLong()
    return StatementMoney(if (isNegative) -minor else minor, marks.singleOrNull())
}

private val MARKED_BALANCE = Regex("(.*\\d) ?(?:(ח(?: ?חובה)?|חובה)|ז(?: ?זכות)?|זכות)")

/** A balance, where a word or its first letter may tell that it's owed instead of a minus. */
internal fun parseBalance(text: String): StatementMoney? {
    val [_, amount, owed] =
        MARKED_BALANCE.matchEntire(text.visible())?.groupValues ?: return parseMoney(text)
    val money = parseMoney(amount) ?: return null
    return if (owed.isEmpty()) money else money.copy(minor = -abs(money.minor))
}

/** See [isPrintedAmount]; a balance may have a word beside it. */
internal fun isPrintedBalance(text: String): Boolean =
    isPrintedAmount(MARKED_BALANCE.matchEntire(text.visible())?.groupValues?.get(1) ?: text)

/** An amount in the smallest unit as the number people write, for display and the maser records. */
fun minorToAmount(minor: Long): Double = BigDecimal.valueOf(minor, MINOR_DIGITS).toDouble()
