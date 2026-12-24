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
