package com.example.mymaser.ai

private const val MIN_PASSWORD_LENGTH_TO_REDACT = 4

/**
 * The same in text the password doesn't open. Most passwords are ID numbers; a shorter one may be
 * the same as an amount or a year there.
 */
internal const val MIN_OTHER_PASSWORD_LENGTH = 6
private const val HIDDEN = "•••"

/** Labels as written and as PDF text reverses them. */
private fun hebrewLabels(vararg labels: String): String =
    labels.flatMap { listOf(it, it.reversed()) }.joinToString("|", transform = Regex::escape)

/** Labels of lines that hold the employee's ID or address. */
private val SENSITIVE_LABEL = Regex(
    hebrewLabels("ת.ז", "ת\"ז", "ת״ז", "תעודת זהות", "מספר זהות", "כתובת") +
        "|\\b(?:address|id no|id number)\\b",
    RegexOption.IGNORE_CASE
)

/** Hebrew currencies as PDF text reverses them, which also puts them before the amount. */
private const val REVERSED_CURRENCY = "(?:ח[\"״'׳]{1,2}ש|" +
    "(?<!\\p{L})(?:חש|לקש|םילקש|רלוד|םירלוד|ורוי|דנואפ)(?!\\p{L}))"

/** A currency as printed beside an amount. */
private const val CURRENCY =
    "(?:[₪$€£]|ש[\"״'׳]{1,2}ח|(?:שח|שקל|שקלים|דולר|דולרים|יורו|פאונד)(?!\\p{L})|" +
        "(?:NIS|ILS|USD|EUR|GBP|shekels?|dollars?|euros?|pounds?)(?!\\p{L})|$REVERSED_CURRENCY)"

/** Numbers printed as an amount: with decimals or thousands separators, or beside a currency. */
private val PRINTED_AMOUNT = run {
    val alone = "(?<![\\d.,/-])"
    val end = "(?![.,/-]?\\d)"
    Regex(
        "$alone(?:\\d{1,3}(?:,\\d{3})+(?:\\.\\d{1,2})?|\\d+\\.\\d{2})$end|" +
            "$CURRENCY ?\\d+$end|$alone\\d+ ?$CURRENCY",
        RegexOption.IGNORE_CASE
    )
}

/** Words an amount follows, or comes before, without a currency. */
private const val AMOUNT_WORDS = "(?:סכום|סך|סה[\"״'׳]{0,2}כ|תשלום|שולם|שילמ|תרמ|תרומ|" +
    "total|amount|sum|paid|payment|donat|gave)"

/** The Hebrew ones as PDF text reverses them, where the amount comes before the word. */
private const val REVERSED_AMOUNT_WORDS = "(?:םוכס|ךס|כ[\"״'׳]{0,2}הס|םולשת|םלוש|" +
    "המורת|ךתמורת|תמרת|תמליש|יתמרת|יתמליש)"
private val WORDED_AMOUNT = run {
    val words = "(?:$AMOUNT_WORDS|$REVERSED_AMOUNT_WORDS)"
    Regex(
        "$words\\D{0,40}\\d{1,6}(?!\\d)|(?<!\\d)\\d{1,6}\\D{0,20}$words",
        RegexOption.IGNORE_CASE
    )
}

/** Pay, which a payslip may state as a whole number with no currency: `Net pay: 12500`. */
private val PAY_AMOUNT = Regex(
    "(?:(?<!\\p{L})(?:נטו|ברוטו|ה?משכורת|ה?שכר)(?: (?:לתשלום|לבנק|חודשי|החודש))?|" +
        "\\b(?:gross|net|salary|wages?|pay))[\\s:=-]{1,6}(?!20\\d{2}(?!\\d))" +
        "\\d{3,6}(?![\\d%]|[.,/:-]\\d)",
    RegexOption.IGNORE_CASE
)
private val ANY_CURRENCY = Regex(CURRENCY, RegexOption.IGNORE_CASE)

/**
 * Whether [text] could state an amount. Errs on the side of yes, as what's said to hold none is
 * never read.
 */
internal fun mayHoldAmount(text: String): Boolean = text.any { it.isDigit() } &&
    (
        ANY_CURRENCY.containsMatchIn(text) || PRINTED_AMOUNT.containsMatchIn(text) ||
            WORDED_AMOUNT.containsMatchIn(text) || PAY_AMOUNT.containsMatchIn(text)
        )

/** The amounts [text] clearly prints as such. */
internal fun printedAmounts(text: String): List<Double> = PRINTED_AMOUNT.findAll(text)
    .mapNotNull { DIGITS.find(it.value)?.value?.replace(",", "")?.toDoubleOrNull() }.toList()

private val DIGITS = Regex("\\d[\\d,]*(?:\\.\\d+)?")

/** A whole number standing alone: not part of a date, a time, a phone number or a percentage. */
private val LONE_NUMBER = Regex("(?<![\\d.,/:-])\\d{1,6}(?![\\d%])(?![.,/:-]\\d)")
private val AMOUNT_WORD_BEFORE = Regex("$AMOUNT_WORDS\\D{0,15}$", RegexOption.IGNORE_CASE)
private val AMOUNT_WORD_AFTER = Regex("^\\D{0,10}$AMOUNT_WORDS", RegexOption.IGNORE_CASE)
private val SECTION_BEFORE = Regex("(?:סעיף|\\bsection) *$", RegexOption.IGNORE_CASE)
private const val AMOUNT_MARK_CHARS = 40

/**
 * Whole numbers [text] seems to state as amounts by a word alone, like "gave 500". Some may be
 * other numbers, but a year and the tax credit's section 46 are left out.
 */
internal fun wordedAmounts(text: String): List<Double> = LONE_NUMBER.findAll(text).filter {
    val before = text.substring(0, it.range.first).takeLast(AMOUNT_MARK_CHARS)
    val after = text.substring(it.range.last + 1).take(AMOUNT_MARK_CHARS)
    val isWorded =
        AMOUNT_WORD_BEFORE.containsMatchIn(before) || AMOUNT_WORD_AFTER.containsMatchIn(after)
    isWorded && it.value.toInt() !in 2001..2099 && !SECTION_BEFORE.containsMatchIn(before)
}.map { it.value.toDouble() }.toList()

/**
 * The user's own words for a payment, "I donated" or `נתתי`, or for one more, "also gave" or "another
 * 180". An organisation writes "you donated" and `תרמת`.
 */
private val OWN_PAYMENT = run {
    val gave = "(?:gave|donated|paid|sent|transferred)"
    Regex(
        "\\bI\\b[^.\\n]{0,25}\\b$gave\\b|\\bwe\\b[^.\\n]{0,25}\\b(?:gave|donated)\\b|" +
            "\\b(?:also|separately|additionally|in addition)\\b[^.\\n]{0,25}\\b$gave\\b|" +
            "\\b$gave\\b[^.\\n]{0,60}\\b(?:too|also|as well|separately)\\b|" +
            "\\b(?:another|plus) (?:$CURRENCY ?)?\\d|" +
            "(?<!\\p{L})ו?(?:תרמתי|נתתי|שילמתי|העברתי|שלחתי|תרמנו|נתנו)(?!\\p{L})|" +
            "(?<!\\p{L})ו?עוד (?:$CURRENCY ?)?\\d",
        RegexOption.IGNORE_CASE
    )
}

/** What an organisation writes to its donor: "you", "thank", `תודה`, `תרומתך`. */
private val TO_THE_READER = Regex(
    "\\b(?:you|your|thanks?)\\b|(?<!\\p{L})[ובלמהשכ]{0,2}(?:תודה|תודתנו|מודים|תרמת|תרמתם|" +
        "תרומתך|תרומתכם|תרומותיך|תשלומך|קבלתך)(?!\\p{L})",
    RegexOption.IGNORE_CASE
)

/** Words that say no more about an amount than that it's one. */
private val PLAIN_WORDS = (
    "a an the of for to in on by is was total amount sum paid payment donation receipt number no " +
        "date סכום הסכום סך הכל סהכ תרומה התרומה תשלום לתשלום שולם קבלה הקבלה מספר מס תאריך על של"
    ).split(' ').toSet()

private val SENTENCE_END = Regex("[!?;\\n]+|\\.(?!\\d)")
private val WORDS = Regex("\\p{L}+")
private val QUOTES_IN_WORDS = Regex("(?<=\\p{L})[\"״'׳](?=\\p{L})")

/**
 * Whether [text] is surely about the documents it came with, whose entries have these [names] and
 * [receipts]. The same amount doesn't show that, as another payment may be as much. So one with an
 * amount has to be written to the donor, not by them, and say nothing beside the amount that isn't
 * in the documents, like someone else's name.
 */
internal fun isAboutTheirs(text: String, names: List<String>, receipts: List<Double>): Boolean {
    val numbers = LONE_NUMBER.findAll(text).map { it.value.toDouble() }
        .filter { it !in receipts && it !in 2001.0..2099.0 }
    if (numbers.none() && printedAmounts(text).isEmpty()) return true
    if (OWN_PAYMENT.containsMatchIn(text) || !TO_THE_READER.containsMatchIn(text)) return false
    val known = PLAIN_WORDS + names.flatMap(::plainWords)
    return text.split(SENTENCE_END)
        .filter { printedAmounts(it).isNotEmpty() || wordedAmounts(it).isNotEmpty() }
        .all { sentence ->
            TO_THE_READER.containsMatchIn(sentence) ||
                // Hebrew joins "to" and "from" to the name.
                plainWords(sentence).all { it in known || it.drop(1) in known }
        }
}

private fun plainWords(text: String): List<String> =
    WORDS.findAll(ANY_CURRENCY.replace(text, " ").replace(QUOTES_IN_WORDS, ""))
        .map { it.value.lowercase() }.toList()

/**
 * Bank, branch and account numbers beside their labels, on either side since PDF text may be
 * reversed. Amounts with a currency, decimals or thousands separators, or after a word such as
 * "total", and dates like 10/2026, don't match. Neither does a bank transfer, which has no number
 * of its own; what's beside it is the amount.
 */
private val BANK_DETAILS = run {
    val bank = "בנק(?!אי)|(?<!יא)קנב|\\bbank(?! transfer)\\b"
    val label = "(?:$bank|" + hebrewLabels("סניף", "חשבון") + "|\\b(?:branch|account)\\b)"
    val number = "(?<![\\d.,/])(?<!\\d-)(?<![₪$€£] ?)\\d+(?:-\\d+)*(?:/\\d{2,3})?" +
        "(?![.,/-]?\\d)(?! {0,2}$CURRENCY)"
    val numbers = "$number(?: {1,3}$number){0,2}"
    val gap = "(?:(?!$AMOUNT_WORDS)\\D){0,15}"
    Regex("($label$gap)$numbers|$numbers(?=\\D{0,3}$label)", RegexOption.IGNORE_CASE)
}

/** A payslip's table of bank details has its labels on one line and the numbers on the next. */
private val BANK_TABLE = run {
    val labels = hebrewLabels("בנק", "סניף", "מספר חשבון", "מס' חשבון", "חשבון")
    Regex("\\s*(?:(?:$labels)\\s*){2,}")
}
private val ONLY_NUMBERS = Regex("[\\d\\s/-]+")

private fun List<String>.withoutBankTables(): List<String> = mapIndexed { index, line ->
    val isBankTable = index > 0 && BANK_TABLE.matches(this[index - 1]) && ONLY_NUMBERS.matches(line)
    if (isBankTable) HIDDEN else line
}

/** What marks a number that comes right after it as an amount, whatever it's beside. */
private val CURRENCY_BEFORE =
    Regex("(?:$REVERSED_CURRENCY|\\b(?:NIS|ILS|USD|EUR|GBP)) ?$", RegexOption.IGNORE_CASE)
private val REVERSED_AMOUNT_WORD_AFTER = Regex("^\\D{0,3}$REVERSED_AMOUNT_WORDS")

private fun String.withoutBankDetails(): String = replace(BANK_DETAILS) {
    val label = it.groupValues[1]
    val number = it.value.removePrefix(label)
    val end = it.range.last + 1
    val before = substring(0, end - number.length).takeLast(AMOUNT_MARK_CHARS)
    // In "payment to account 123" the word before is about the account's label.
    val isAmount = number.all(Char::isDigit) &&
        (
            CURRENCY_BEFORE.containsMatchIn(before) ||
                (label.isEmpty() && AMOUNT_WORD_BEFORE.containsMatchIn(before)) ||
                REVERSED_AMOUNT_WORD_AFTER.containsMatchIn(
                    substring(end).take(AMOUNT_MARK_CHARS)
                )
            )
    if (isAmount) it.value else label + HIDDEN
}

/** Seven or more digits, maybe dash-separated: ID, bank account and phone numbers, never amounts. */
private val LONG_NUMBER = Regex("\\d(?:-?\\d){6,}")

/**
 * Mobile numbers printed with spaces, `052 123 4567` or `+972 52 123 4567`, standing alone so a row
 * of amounts isn't taken for one.
 */
private val SPACED_MOBILE =
    Regex("(?<!\\d[ .,/-]?)(?:\\+972[ -]?|0)5\\d[ -]?\\d{3}[ -]?\\d{4}(?![ .,/-]?\\d)")

/** The same in a Hebrew line, where PDF text has a number's groups last to first: `4567 123 052`. */
private val SPACED_MOBILE_REVERSED = Regex(
    "(?<!\\d[ .,/-]?)\\d{4} (?:\\d{3} (?:05\\d|5\\d \\+?972\\+?)|05\\d-?\\d{3})(?![ .,/-]?\\d)"
)

/** Card numbers as printed, `4580 1234 5678 9012` or `3782 822463 10005`, then last group first. */
private val SPACED_CARDS = listOf(
    "(?:[3-6]\\d{3}|2[2-7]\\d{2})(?: \\d{4}){3}|3[47]\\d{2} \\d{6} \\d{5}",
    "(?:\\d{4} ){3}(?:[3-6]\\d{3}|2[2-7]\\d{2})|\\d{5} \\d{6} 3[47]\\d{2}"
).map { Regex("(?<!\\d)(?<!\\d[.,/-])(?:$it)(?!\\d)(?![.,/-]\\d)") }

private fun String.withoutCards(): String {
    val [printed, reversed] = SPACED_CARDS
    return replace(printed) { if (isCard(it.value.split(' '))) HIDDEN else it.value }
        .replace(reversed) {
            if (isCard(it.value.split(' ').asReversed())) HIDDEN else it.value
        }
}

/** Tells a card from a row of amounts: its check digit fits, and amounts are mostly round. */
private fun isCard(groups: List<String>): Boolean {
    val sum = groups.joinToString("").reversed().mapIndexed { index, digit ->
        val value = digit.digitToInt() * (1 + index % 2)
        if (value > 9) value - 9 else value
    }.sum()
    return sum % 10 == 0 && groups.any { !it.endsWith('0') }
}

/** Labels a number may have beside "receipt" that make it something other than the receipt's own. */
private const val OTHER_NUMBER = "ת\\.?ז|זהות|טל|נייד|פקס|חשבון|עסקה|כרטיס|אשראי|עמות|ע\"ר|ע״ר|" +
    "ח\\.?פ|הקצאה|תאגיד|phone|tel|mobile|account|card|\\bid\\b|transaction"

/** What a receipt's own number comes right after: `קבלה מס' `, `Receipt No. `. */
private val RECEIPT_LABEL = Regex(
    "(?:קבלה|receipt)(?:(?:(?!$OTHER_NUMBER)[^\\d\\n]){0,25}(?:מס['׳]?|מספר|\\bno\\.?|number|#))?" +
        "[\\s:.#'׳-]{0,4}$",
    RegexOption.IGNORE_CASE
)

/** The same as PDF text reverses it, after the number: ` 'סמ הלבק`. */
private val RECEIPT_LABEL_REVERSED = run {
    val number = "(?:${"מס".reversed()}|${"מספר".reversed()})"
    Regex("^[\\s:.#'׳-]{0,4}(?:$number[^\\d\\n]{0,25})?${"קבלה".reversed()}")
}
private const val RECEIPT_LABEL_CHARS = 60

/** Receipt numbers stay: they're saved with donations, and say nothing about the person. */
private fun String.withoutLongNumbers(): String = LONG_NUMBER.replace(this) {
    val before = substring(0, it.range.first).takeLast(RECEIPT_LABEL_CHARS)
    val after = substring(it.range.last + 1).take(RECEIPT_LABEL_CHARS)
    val isReceipt = RECEIPT_LABEL.containsMatchIn(before) ||
        RECEIPT_LABEL_REVERSED.containsMatchIn(after)
    if (isReceipt || DASHED_DATE.matches(it.value)) it.value else HIDDEN
}

/** `05-11-2026` or `2026-11-05`; one of the last century is no payment's. */
private val DASHED_DATE = run {
    val day = "(?:0?[1-9]|[12]\\d|3[01])"
    val month = "(?:0?[1-9]|1[0-2])"
    Regex("$day-$month-20\\d{2}|20\\d{2}-$month-$day")
}

/** A date beside a label that makes it a date of birth, after it where PDF text is reversed. */
private val BIRTH_DATE = run {
    val date = "(?<!\\d)(?:\\d{1,4}([./-])\\d{1,2}\\1\\d{2,4}|" +
        "\\d{1,2} \\p{L}{3,9}\\.?,? \\d{4}|\\d{4} \\p{L}{3,9} \\d{1,2})(?!\\d)"
    listOf(
        "(?<=(?:לידה|\\bbirth|\\bbirth ?da(?:y|te)|\\bborn|\\bdob|\\bd\\.o\\.b\\.?)" +
            "[^\\d\\n]{0,15})$date",
        "$date(?=[^\\d\\n]{0,5}הדיל)"
    ).map { Regex(it, RegexOption.IGNORE_CASE) }
}

private fun String.withoutBirthDates(): String =
    BIRTH_DATE.fold(this) { text, date -> text.replace(date, HIDDEN) }

/** Street and house number before a town, e.g. `הרצל 5, ירושלים`; often on the employer's line, with no label. */
private val STREET_AND_NUMBER = Regex("[\\p{L}\"'׳״.-]+ +\\d{1,3}(?=, *\\p{L})")

/** The same as PDF text reverses it: `םילשורי ,5 לצרה`. */
private val STREET_AND_NUMBER_REVERSED = Regex("(?<=\\p{L} {0,3},)\\d{1,3} +[\\p{L}\"'׳״.-]+")

/** Street, number and town before a postal code already redacted, with no comma: `הרצל 5 ירושלים •••`. */
private val STREET_BEFORE_POSTCODE =
    Regex("[\\p{L}\"'׳״.-]+ +\\d{1,3} +\\p{L}+(?: \\p{L}+)? +(?=•••)")

/** Words beside a small number that make it an amount or a day rather than a house number. */
private val NOT_A_STREET = Regex(
    ".*$AMOUNT_WORDS.*|:?$REVERSED_AMOUNT_WORDS|$CURRENCY|" +
        "[לב]?(?:תשלום|סך|נטו|ברוטו)|net|gross|of|" +
        "טל|טלפון|נייד|פקס|phone|tel|mobile|fax|קבלה|receipt|אסמכתא|" +
        "ב?(?:${MONTH_NAMES.keys.joinToString("|")})",
    RegexOption.IGNORE_CASE
)

/** Only a number's own two neighbours count: a town may be followed by a phone label. */
private fun String.withoutStreets(street: Regex, replacement: String): String = replace(street) {
    val words = it.value.trim().split(Regex(" +"))
    val number = words.indexOfFirst { word -> word.all(Char::isDigit) }
    val beside = listOfNotNull(words.getOrNull(number - 1), words.getOrNull(number + 1))
    if (beside.any(NOT_A_STREET::matches)) it.value else replacement
}

private val EMAIL = Regex("[\\w.+-]+@[\\w-]+(?:\\.[\\w-]+)+")

/** IBANs, also grouped by spaces as printed: `IL62 0108 0000 0009 9999 999`. */
private val IBAN = Regex("\\b[A-Z]{2}\\d{2}(?: ?[A-Z\\d]{4}){2,7}(?: ?[A-Z\\d]{1,4})?\\b")

private fun String.withoutPasswords(passwords: List<String>, minLength: Int): String =
    passwords.filter { it.length >= minLength }.fold(this) { text, it -> text.replace(it, HIDDEN) }

/** Emails, IBANs, dates of birth, card, phone, bank and other long numbers. */
private fun String.withoutNumbers(): String =
    replace(EMAIL, HIDDEN).replace(IBAN, HIDDEN).withoutBirthDates().withoutCards()
        .replace(SPACED_MOBILE, HIDDEN).replace(SPACED_MOBILE_REVERSED, HIDDEN)
        .withoutBankDetails()
        .withoutLongNumbers()

private val DIRECTION_MARKS = Regex("[\u200E\u200F\u202A-\u202E\u2066-\u2069]")

/** The patterns here expect plain spaces, and nothing invisible inside a number. */
private fun String.normalized(): String = replace(DIRECTION_MARKS, "").replace('\u00A0', ' ')

/** Links often carry a personal token that opens the receipt. */
private val LINK = Regex("(?:https?://|www\\.)\\S+", RegexOption.IGNORE_CASE)
private const val LINK_REMOVED = "(link)"

private const val STREET_WORD = "[\\p{L}\"'׳״.-]+"
private val LABELED_STREET = Regex(
    "(?<!\\p{L})(?:רחוב|רח['׳]|שדרות|שד['׳]) *(?:$STREET_WORD +){1,3}" +
        "\\d{1,3}(?![.,]?\\d)(?! ?$CURRENCY)"
)

/** The same as PDF text reverses it: `5 לצרה בוחר`. */
private val LABELED_STREET_REVERSED = Regex(
    "(?<![\\d.,/-])\\d{1,3} +(?:$STREET_WORD +){1,3}" +
        "(?:בוחר|['׳]חר|תורדש|['׳]דש)(?!\\p{L})"
)

private val ADDRESS_LABEL_ALONE = Regex(
    ":?[^:\\d]{0,20}(?:כתובת|תבותכ|\\baddress)[^:\\d]{0,15}:?\\s*",
    RegexOption.IGNORE_CASE
)

/** Hides an address printed alone after its label, maybe with a blank line between them. */
private fun List<String>.withoutAddressLines(): List<String> {
    var afterLabel = false
    return map { line ->
        val isAddress = afterLabel && line.isNotBlank() && !mayHoldAmount(line)
        afterLabel = ADDRESS_LABEL_ALONE.matches(line) || (afterLabel && line.isBlank())
        if (isAddress) HIDDEN else line
    }
}

/**
 * A PDF's text with what identifies the person removed: the password itself, links, emails, IBANs,
 * card and other long numbers, bank details, street addresses, and lines labeled as ID or address,
 * of which only amounts are kept.
 */
fun redactPdfText(
    text: String,
    passwords: List<String>,
    maxChars: Int = MAX_PDF_TEXT_CHARS
): String {
    val redacted = text.normalized()
        .withoutPasswords(passwords, MIN_PASSWORD_LENGTH_TO_REDACT).lines()
        .withoutBankTables()
        .withoutAddressLines()
        .mapNotNull { if (SENSITIVE_LABEL.containsMatchIn(it)) it.onlyAmounts() else it }
        .joinToString("\n") { line ->
            line.replace(LINK, LINK_REMOVED)
                .withoutStreets(LABELED_STREET, HIDDEN)
                .withoutStreets(LABELED_STREET_REVERSED, HIDDEN)
                .withoutNumbers()
                .withoutStreets(STREET_AND_NUMBER, HIDDEN)
                .withoutStreets(STREET_AND_NUMBER_REVERSED, HIDDEN)
                .withoutStreets(STREET_BEFORE_POSTCODE, "$HIDDEN ")
        }
    if (redacted.length <= maxChars) return redacted
    // Whole lines only: a cut amount would read as a different one.
    return redacted.take(maxChars).substringBeforeLast('\n', "") + PDF_TEXT_CUT
}

/** A whole number right after its label, `סכום: 180`, or before it where the line is reversed. */
private val LABELED_TOTAL = run {
    val number = "\\d{1,6}(?![\\d.,/-]*\\d)"
    Regex(
        "$AMOUNT_WORDS\\p{L}{0,3}[ :]{1,4}$number(?! ?$CURRENCY)|" +
            "(?<![\\d.,/-])$number[ :]{1,4}$REVERSED_AMOUNT_WORDS(?!\\p{L})",
        RegexOption.IGNORE_CASE
    )
}

/** A receipt may print the donor's address on the line of its total. */
private fun String.onlyAmounts(): String? {
    val printed = PRINTED_AMOUNT.findAll(this).toList()
    val labeled = LABELED_TOTAL.findAll(this).filter { total ->
        printed.none { it.range.first <= total.range.last && total.range.first <= it.range.last }
    }
    return (printed + labeled).sortedBy { it.range.first }
        .joinToString(" ") { it.value }
        .takeIf { it.isNotEmpty() }
        ?.let { "$HIDDEN $it" }
}

private val ID_BESIDE_LABEL = Regex(
    "((?:ת\\.ז\\.?|ת[\"״]ז|תעודת זהות|מספר זהות|\\bid (?:no\\.?|number))\\D{0,10})\\d[\\d-]*",
    RegexOption.IGNORE_CASE
)

/** An address up to the next label, amount or sentence, as a whole email can be one line. */
private val ADDRESS = Regex(
    "((?:כתובת|\\baddress)\\p{L}*+:?+).{1,60}?" +
        "(?=$|[.!?;](?: |$)| [^\\s:]+:| ?[₪$€£]| \\d[\\d.,]* ?$CURRENCY| $AMOUNT_WORDS)",
    RegexOption.IGNORE_CASE
)

/** Seven digits after a town, with no other label between them, are a postal code. */
private val STREET_BEFORE_SEVEN_DIGITS =
    Regex("[\\p{L}\"'׳״.-]+ +\\d{1,3},? +\\p{L}+(?: \\p{L}+)?,? +(?=\\d{7}(?![\\d-]))")

/**
 * An email or other message with what identifies the person removed. Unlike [redactPdfText] it
 * takes out only the details themselves, not their whole line, which can be the whole message, and
 * a street only where something marks it as one, since `תרמת 180, תודה` looks just like an address.
 */
fun redactMessage(text: String, passwords: List<String>): String = text.normalized()
    .withoutPasswords(passwords, MIN_OTHER_PASSWORD_LENGTH)
    .lines()
    .withoutAddressLines()
    .joinToString("\n") { line ->
        line.replace(LINK, LINK_REMOVED)
            .replace(ADDRESS) { it.groupValues[1] + " $HIDDEN" }
            .replace(ID_BESIDE_LABEL) { it.groupValues[1] + HIDDEN }
            .withoutStreets(LABELED_STREET, HIDDEN)
            .withoutStreets(STREET_BEFORE_SEVEN_DIGITS, "$HIDDEN ")
            .withoutNumbers()
    }
