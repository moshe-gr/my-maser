package com.example.mymaser.finance.statement

/** Not in the middle of an amount or of a longer number. */
private const val ENDS_HERE = "(?!\\d|[.,-]\\d)"
private val CARD_DIGITS = Regex(
    "(?:כרטיס|המסתיים ב|\\bcard|ending)[^\\d\n]{0,40}(?:[\\d*xX]{4}[ -]?){0,3}?(\\d{4})" +
        "(?![ -]?[*xX]{2}| \\d{4} \\d{4})$ENDS_HERE",
    RegexOption.IGNORE_CASE
)

/** The company's own short number, such as *1234, isn't a card's. */
private val PHONE_LINE = Regex("חייג|טלפון|מוקד|\\b(?:call|phone)\\b", RegexOption.IGNORE_CASE)
private val ACCOUNT_DIGITS = Regex(
    "(?:חשבון|\\baccount)[^\\d\n]{0,20}[\\d/ -]*?(\\d{4})(?!/)$ENDS_HERE",
    RegexOption.IGNORE_CASE
)

/** The last digits of every card [lines] name. A date's year isn't one of them. */
internal fun cardsIn(lines: List<String>): Set<String> =
    lines.filterNot(PHONE_LINE::containsMatchIn).digitsAfter(CARD_DIGITS).toSet()

/** Only the last four digits: enough to tell accounts apart, and of no use to anyone else. */
internal fun accountIn(lines: List<String>): String? =
    lines.digitsAfter(ACCOUNT_DIGITS).firstOrNull()

private fun List<String>.digitsAfter(label: Regex): Sequence<String> =
    // The label may be in a cell of its own, with the number in the next.
    windowed(2, partialWindows = true) { withoutDates(it.joinToString(" ")) }.asSequence()
        .flatMap { label.findAll(it) }.map { it.groupValues[1] }

private const val DAY_COMES = "(?! \\d{1,2}[/.-]\\d{1,2}[/.-]\\d{2,4}(?!\\d))"
private const val MARKS = "[\\s:.#\\-־–]"
private const val NUMBER_WORD = "(?:(?:מס['׳]?|מספר|no|number)$MARKS{0,3})?"
private const val ACCOUNT_WORD = "(?:חשבון|ח(?:[-־–]|[\"״”'׳]{1,2})ן|\\bacc(?:oun)?t)"

/**
 * A number that's an account's by the word before it. A bill is called the same in Hebrew. Without
 * a limit on its digits, a cell of nothing else would overflow the stack.
 */
private val ACCOUNT_NUMBER = Regex(
    "($ACCOUNT_WORD$MARKS{0,3}$NUMBER_WORD)" +
        "(\\d(?:$DAY_COMES[ /\\-־–]?\\d){4,40})(?!\\d|[.,][\\d.,]*\\d)",
    RegexOption.IGNORE_CASE
)

/** What may be an IBAN of any country, and maybe the start of a word after it. */
private val IBAN_LIKE = Regex("\\b[A-Za-z]{2}\\d{2}(?:[ -]?[A-Za-z\\d]){11,30}")
private const val IBAN_START = 4
private const val SHORTEST_IBAN = 15

/** How many letters and digits the IBANs of each country have, by SWIFT's registry. */
private val IBAN_LENGTHS: Map<String, Int> = (
    "AD24 AE23 AL28 AT20 AZ28 BA20 BE16 BG22 BH22 BI27 BR29 BY28 CH21 CR22 CY28 CZ24 DE22 " +
        "DJ27 DK18 DO28 EE20 EG29 ES24 FI18 FK18 FO18 FR27 GB22 GE22 GI23 GL18 GR27 GT28 HN28 " +
        "HR21 HU28 IE22 IL23 IQ23 IS26 IT27 JO30 KW30 KZ20 LB28 LC32 LI21 LT20 LU20 LV21 LY25 " +
        "MC27 MD24 ME22 MK19 MN20 MR27 MT31 MU30 NI28 NL18 NO15 OM23 PK24 PL28 PS29 PT25 QA29 " +
        "RO24 RS22 RU33 SA24 SC31 SD18 SE24 SI19 SK24 SM27 SO23 ST25 SV28 TL23 TN24 TR26 UA29 " +
        "VA22 VG24 XK20 YE30"
    ).split(" ").associate { it.take(2) to it.drop(2).toInt() }

private val CARD_NUMBER = Regex(
    "(?<![\\d.,-])(?:[3-6]\\d{3}|2[2-7]\\d{2})([ -]?)(?:\\d{4}\\1\\d{4}\\1\\d{4}|\\d{6}\\1\\d{5})(?![\\d.,-]*\\d)"
)
private const val KEPT_DIGITS = 4

/** Stands for the digits left out of a number. */
internal const val MASK = "•••"

private fun lastDigitsOf(number: String) = MASK + number.filter(Char::isDigit).takeLast(KEPT_DIGITS)

/** The check every card number passes, and few others do. */
private fun isCardNumber(number: String): Boolean =
    number.filter(Char::isDigit).reversed().mapIndexed { index, digit ->
        val value = digit.digitToInt() * (1 + index % 2)
        value / 10 + value % 10
    }.sum() % 10 == 0

/** The check every IBAN passes: as a number, with its start put last, it's 1 over a multiple of 97. */
private fun isIban(printed: String): Boolean {
    val shown = printed.filter(Char::isLetterOrDigit)
    if (shown.length < SHORTEST_IBAN) return false
    val left = (shown.drop(IBAN_START) + shown.take(IBAN_START)).fold(0) { left, char ->
        val value = char.digitToInt(radix = 36)
        (left * (if (value < 10) 10 else 100) + value) % 97
    }
    return left == 1
}

private fun withoutIbans(text: String): String = buildString {
    var at = 0
    while (true) {
        val start = IBAN_LIKE.find(text, at)?.range ?: break
        val length = IBAN_LENGTHS[text.substring(start.first, start.first + 2).uppercase()]
        // Printed in groups, only its length tells where it ends and the next word starts. The
        // check does too where that isn't known, but one of 97 other places passes it as well.
        val end = (start.last + 1 downTo start.first + SHORTEST_IBAN).firstOrNull {
            val printed = text.substring(start.first, it)
            text.getOrNull(it)?.isLetterOrDigit() != true && printed.last().isLetterOrDigit() &&
                (length == null || printed.count(Char::isLetterOrDigit) == length) &&
                isIban(printed)
        }
        append(text, at, start.first)
        if (end == null) {
            append(text, start.first, start.first + IBAN_START)
        } else {
            append(lastDigitsOf(text.substring(start.first, end)))
        }
        at = end ?: (start.first + IBAN_START)
    }
    append(text, at, text.length)
}

/** [text] with no more than the last digits of any account or card it names. */
internal fun withoutOwners(text: String): String = withoutIbans(text)
    .replace(CARD_NUMBER) { if (isCardNumber(it.value)) lastDigitsOf(it.value) else it.value }
    .replace(ACCOUNT_NUMBER) {
        val [_, label, number] = it.groupValues
        if ('\n' in withoutDates(number)) it.value else label + lastDigitsOf(number)
    }

private val LONG_NUMBER = Regex("\\d(?:[ /\\-־–]?\\d){4,}")

/**
 * [text] with no more than the last digits of any long number in it but a day. For the name of a
 * loan, an employer or a fund, which may have a number with nothing to say whose it is.
 */
internal fun withoutLongNumbers(text: String): String =
    withoutOwners(text).replace(LONG_NUMBER) { number ->
        if ('\n' !in withoutDates(number.value)) return@replace lastDigitsOf(number.value)
        // A day may be printed right beside one.
        number.value.split(' ').joinToString(" ") { part ->
            if (part.length <= KEPT_DIGITS || '\n' in withoutDates(part)) {
                part
            } else {
                lastDigitsOf(part)
            }
        }
    }

private val INSTITUTIONS: List<Regex> = listOf(
    "לאומי|\\bleumi\\b",
    "הפועלים|\\bhapoalim\\b",
    "מזרחי(?: טפחות)?|\\bmizrahi(?: tefahot)?\\b",
    "דיסקונט|\\bdiscount bank\\b",
    "הבינלאומי|\\bfibi\\b",
    "בנק יהב|\\byahav\\b",
    "מרכנתיל|\\bmercantile\\b",
    "ישראכרט|\\bisracard\\b",
    "אמריקן אקספרס|\\bamerican express\\b",
    "(?<!\\p{L})מקס(?!\\p{L})|\\bmax\\b",
    "(?<!\\p{L})כאל(?!\\p{L})|\\bcal\\b"
).map { Regex(it, RegexOption.IGNORE_CASE) }

/** The bank or card company as the statement writes it, so in the statement's own language. */
internal fun institutionIn(lines: List<String>): String? =
    INSTITUTIONS.firstNotNullOfOrNull { words ->
        lines.firstNotNullOfOrNull { words.find(it)?.value }
    }
