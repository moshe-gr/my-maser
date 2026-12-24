package com.example.mymaser.finance.statement

import com.example.mymaser.ai.normalizeCurrency
import com.example.mymaser.ai.parseDate
import java.time.LocalDate
import kotlin.math.abs

/** Which payment of how many a card purchase is on. */
data class Installment(val number: Int, val of: Int)

/** One transaction as a statement lists it. Amounts are in the smallest unit; money out is negative. */
data class StatementRow(
    val day: LocalDate,
    val amount: Long,
    val currency: String,
    val description: String,
    val chargeDay: LocalDate? = null,
    val originalAmount: Long? = null,
    val originalCurrency: String? = null,
    val details: String = "",
    val reference: String = "",
    val installment: Installment? = null,
    val balance: Long? = null
)

enum class StatementKind { Bank, Card }

/** Whether what was read agrees with the statement's own balances or totals. */
sealed interface SumCheck {
    /** The statement has nothing to check against. */
    data object None : SumCheck

    data object AddsUp : SumCheck

    /** Something is missing or misread: [by] this much, first noticed on [around]. */
    data class Off(val by: Long, val around: LocalDate?) : SumCheck
}

data class ParsedStatement(
    val kind: StatementKind,
    val rows: List<StatementRow>,
    val sums: SumCheck,
    /** Lines with an amount that couldn't be read as a transaction. */
    val unread: List<String> = emptyList(),
    /** Transactions not final yet, left for a later statement. */
    val pending: Int = 0,
    val opening: Long? = null,
    val closing: Long? = null,
    /** The last digits of the account or card, when the statement names just one. */
    val lastDigits: String? = null,
    val institution: String? = null,
    /** See [layoutKey]; null when there's no title row to know the next one by. */
    val layout: String? = null
)

private val TOTAL = Regex("סה[\"״'׳]{0,2}כ|סך הכל|\\btotal\\b", RegexOption.IGNORE_CASE)
private val PENDING = Regex(
    "טרם נקלט|שטרם נקלט|בקליטה|טרם אושר|ממתינ|עסקאות עתידיות|\\bpending\\b|not yet posted",
    RegexOption.IGNORE_CASE
)
private val INSTALLMENT = Regex(
    "(?:תשלום|payment|installment) ?(\\d{1,2}) ?(?:מתוך|מ-?|of|/) ?(\\d{1,2})(?!\\d)",
    RegexOption.IGNORE_CASE
)
private val CARD_COLUMNS =
    setOf(StatementColumn.Charged, StatementColumn.Original, StatementColumn.Card)
private val CARD_TITLE = Regex("עסק|merchant|business", RegexOption.IGNORE_CASE)

/**
 * Reads [table] into transactions, or returns null when it has no title row the app knows and no
 * [columns] the user pointed out. Nothing is guessed: a line that has an amount but can't be fully
 * read is listed as unread, and [SumCheck] tells whether the rest agrees with the statement itself.
 *
 * [kind] decides the sign of a card's amounts, printed without a minus. [currency] is for amounts
 * without one of their own.
 */
fun parseStatement(
    table: StatementTable,
    today: LocalDate,
    currency: String,
    kind: StatementKind? = null,
    columns: ColumnMap? = null
): ParsedStatement? {
    val titles = table.titles().orEmpty()
    if (columns == null && headerIn(titles) == null) return null
    val shownKind = kind ?: kindOf(columns ?: headerIn(titles).orEmpty(), titles)
    val reader = StatementReader(today, currency, shownKind, columns)
    table.rows.forEach(reader::read)
    val rows = reader.rows
    val balances = checkBalances(rows)
    val start =
        table.rows.indexOfFirst { it === titles }.takeIf { it >= 0 } ?: table.firstDatedRow()
    val preface = table.rows.take(maxOf(start, 0))
        .flatten().map { it.visible() }.filter { it.isNotEmpty() }
    return ParsedStatement(
        kind = shownKind,
        rows = rows,
        sums = balances?.check ?: reader.totals(),
        unread = reader.unread,
        pending = reader.pending,
        opening = balances?.opening,
        closing = balances?.closing,
        lastDigits = reader.cards.singleOrNull() ?: lastDigitsIn(preface, shownKind),
        institution = INSTITUTIONS.firstNotNullOfOrNull { [name, words] ->
            name.takeIf { preface.any(words::containsMatchIn) }
        },
        layout = titles.takeIf { it.isNotEmpty() }?.let(::layoutKey)
    )
}

private fun kindOf(columns: ColumnMap, titles: List<String>): StatementKind {
    val isCard =
        columns.values.any { it in CARD_COLUMNS } ||
            (StatementColumn.Balance !in columns.values && titles.any(CARD_TITLE::containsMatchIn))
    return if (isCard) StatementKind.Card else StatementKind.Bank
}

/** Goes over the rows in order, as a title row or a section's name changes how the next are read. */
private class StatementReader(
    private val today: LocalDate,
    private val currency: String,
    private val kind: StatementKind,
    private val given: ColumnMap?
) {
    val rows = mutableListOf<StatementRow>()
    val unread = mutableListOf<String>()
    val cards = mutableSetOf<String>()
    var pending = 0
        private set

    private var columns: ColumnMap? = given
    private var sectionStart = 0
    private var isPending = false
    private var hasTitleOfItsOwn = false
    private var totalsSeen = 0
    private var firstOff: SumCheck.Off? = null

    fun totals(): SumCheck = firstOff ?: if (totalsSeen > 0) SumCheck.AddsUp else SumCheck.None

    fun read(row: List<String>) {
        val filled = row.map { it.visible() }.filter { it.isNotEmpty() }
        if (filled.isEmpty()) return
        val header = if (given == null) headerIn(row) else null
        if (header != null) {
            columns = header
            sectionStart = rows.size
            if (!hasTitleOfItsOwn) isPending = false
            hasTitleOfItsOwn = false
            return
        }
        val map = columns
        val text = filled.joinToString(" ")
        val cells = map.orEmpty().entries.associate { [index, column] ->
            column to row.getOrNull(index).orEmpty().visible()
        }
        val day = cells[StatementColumn.Date]?.let(::parseDate)
        when {
            map == null || day == null -> readOther(cells, filled, text)
            isPending || PENDING.containsMatchIn(text) || day.isAfter(today) -> pending++
            else -> readTransaction(cells, day, text)
        }
    }

    private fun readOther(cells: Map<StatementColumn, String>, filled: List<String>, text: String) {
        if (TOTAL.containsMatchIn(text)) {
            if (!isPending) checkTotal(cells, filled)
            return
        }
        if (filled.size == 1 && !isPrintedAmount(text)) {
            isPending = PENDING.containsMatchIn(text)
            hasTitleOfItsOwn = true
            return
        }
        val moved = MOVED.any { column -> cells[column]?.let(::isPrintedAmount) == true }
        if (moved) unread += text
    }

    private fun readTransaction(cells: Map<StatementColumn, String>, day: LocalDate, text: String) {
        fun money(column: StatementColumn) =
            cells[column]?.takeIf { it.isNotEmpty() }?.let(::parseMoney)

        val moved = amountOf(cells)
        if (moved == null) {
            // A purchase that wasn't charged yet has its price alone.
            val isUncharged = kind == StatementKind.Card &&
                cells[StatementColumn.Charged]?.isEmpty() == true &&
                money(StatementColumn.Original) != null
            if (isUncharged) pending++ else unread += text
            return
        }
        val printedCurrency = cells[StatementColumn.Currency].orEmpty()
        val ownCurrency = moved.currency ?: normalizeCurrency(printedCurrency)
        if (ownCurrency == null && printedCurrency.isNotEmpty()) {
            unread += text
            return
        }
        if (moved.minor == 0L) return
        val original = money(StatementColumn.Original)
        val originalCurrency = original?.currency
            ?: cells[StatementColumn.OriginalCurrency]?.let { normalizeCurrency(it) ?: it }
                ?.takeIf { it.isNotEmpty() }
        val currency = ownCurrency ?: currency
        val isOther = original != null &&
            (abs(original.minor) != abs(moved.minor) || (originalCurrency ?: currency) != currency)
        cells[StatementColumn.Card]?.let { LAST_DIGITS.find(it)?.value }?.let(cards::add)
        rows += StatementRow(
            day = day,
            amount = moved.minor,
            currency = currency,
            description = cells[StatementColumn.Description].orEmpty(),
            chargeDay = cells[StatementColumn.ChargeDate]?.let(::parseDate),
            originalAmount = original?.minor?.let(::abs)?.takeIf { isOther },
            originalCurrency = (originalCurrency ?: currency).takeIf { isOther },
            details = cells[StatementColumn.Details].orEmpty(),
            reference = cells[StatementColumn.Reference].orEmpty(),
            installment = INSTALLMENT.find(text)?.let {
                Installment(it.groupValues[1].toInt(), it.groupValues[2].toInt())
            },
            balance = money(StatementColumn.Balance)?.minor
        )
    }

    /** What moved, negative when money went out; null when it isn't clear. */
    private fun amountOf(cells: Map<StatementColumn, String>): StatementMoney? {
        val [debit, credit] = listOf(StatementColumn.Debit, StatementColumn.Credit).map { column ->
            val text = cells[column].orEmpty()
            val money = parseMoney(text)
            if (text.any(Char::isDigit) && money == null) return null
            money?.takeIf { it.minor != 0L }
        }
        if (debit != null && credit != null) return null
        if (debit != null) return debit.copy(minor = -abs(debit.minor))
        if (credit != null) return credit.copy(minor = abs(credit.minor))
        val charged = cells[StatementColumn.Charged]
        val amount = cells[StatementColumn.Amount]
        val text = charged ?: amount ?: cells[StatementColumn.Original] ?: return null
        val money = parseMoney(text) ?: return null
        val isCharge = charged != null || amount == null || kind == StatementKind.Card
        return if (isCharge) money.copy(minor = -money.minor) else money
    }

    /** A total may be of its own section or of all of them so far. */
    private fun checkTotal(cells: Map<StatementColumn, String>, filled: List<String>) {
        val printed = MOVED.firstNotNullOfOrNull { cells[it]?.let(::parseMoney) }
            ?: filled.filter(::isPrintedAmount).singleOrNull()?.let(::parseMoney)
            ?: return
        val unit = printed.currency ?: currency
        val section = rows.drop(sectionStart).filter { it.currency == unit }
        // Both columns of a bank's total would each need a sum of their own; its balances do better.
        if (section.isEmpty() || kind == StatementKind.Bank) return
        val sums = listOf(section, rows.filter { it.currency == unit })
            .map { part -> -part.sumOf { it.amount } }
        if (printed.minor in sums) {
            totalsSeen++
        } else if (firstOff == null) {
            firstOff = SumCheck.Off(abs(printed.minor - sums.first()), around = null)
        }
    }

    private companion object {
        val MOVED = listOf(
            StatementColumn.Charged,
            StatementColumn.Amount,
            StatementColumn.Debit,
            StatementColumn.Credit
        )
    }
}

internal data class Balances(val check: SumCheck, val opening: Long, val closing: Long)

/**
 * Follows the running balance over [rows], which may be printed newest or oldest first; only some
 * may have one, such as the last of each day. Null when there's nothing to compare.
 */
internal fun checkBalances(rows: List<StatementRow>): Balances? {
    val main = rows.groupBy { it.currency }.maxByOrNull { it.value.size }?.value.orEmpty()
    if (main.count { it.balance != null } < 2) return null
    val [forward, backward] = listOf(main, main.asReversed()).map(::follow)
    val isForward = when {
        forward.breaks != backward.breaks -> forward.breaks < backward.breaks
        else -> !main.first().day.isAfter(main.last().day)
    }
    return (if (isForward) forward else backward).result
}

private class Followed(val breaks: Int, val result: Balances)

private fun follow(oldestFirst: List<StatementRow>): Followed {
    var known: Long? = null
    var opening = 0L
    var since = 0L
    var breaks = 0
    var off: SumCheck.Off? = null
    for (row in oldestFirst) {
        since += row.amount
        val balance = row.balance ?: continue
        val before = known
        if (before == null) {
            opening = balance - since
        } else if (before + since != balance) {
            breaks++
            if (off == null) off = SumCheck.Off(abs(balance - before - since), row.day)
        }
        known = balance
        since = 0L
    }
    val closing = (known ?: 0L) + since
    return Followed(breaks, Balances(off ?: SumCheck.AddsUp, opening, closing))
}

private val LAST_DIGITS = Regex("\\d{4}(?=\\D*$)")
private val CARD_DIGITS =
    Regex(
        "(?:כרטיס|המסתיים ב|\\bcard|ending)[^\\d]{0,40}(?:[\\d*xX]{4}[ -]?){0,3}?(\\d{4})(?!\\d)",
        RegexOption.IGNORE_CASE
    )
private val ACCOUNT_DIGITS =
    Regex("(?:חשבון|\\baccount)[^\\d]{0,20}[\\d/ -]*?(\\d{4})(?![\\d/-])", RegexOption.IGNORE_CASE)

/** Only the last four digits: enough to tell accounts apart, and of no use to anyone else. */
private fun lastDigitsIn(preface: List<String>, kind: StatementKind): String? {
    val label = if (kind == StatementKind.Card) CARD_DIGITS else ACCOUNT_DIGITS
    // The label may be in a cell of its own, with the number in the next.
    return preface.windowed(2, partialWindows = true) { it.joinToString(" ") }
        .firstNotNullOfOrNull { label.find(it)?.groupValues?.get(1) }
}

private val INSTITUTIONS: List<Pair<String, Regex>> = listOf(
    "לאומי" to "לאומי|\\bleumi\\b",
    "הפועלים" to "הפועלים|\\bhapoalim\\b",
    "מזרחי טפחות" to "מזרחי|\\bmizrahi\\b",
    "דיסקונט" to "דיסקונט|\\bdiscount bank\\b",
    "הבינלאומי" to "הבינלאומי|\\bfibi\\b",
    "יהב" to "בנק יהב|\\byahav\\b",
    "מרכנתיל" to "מרכנתיל|\\bmercantile\\b",
    "ישראכרט" to "ישראכרט|\\bisracard\\b",
    "אמריקן אקספרס" to "אמריקן אקספרס|\\bamerican express\\b",
    "מקס" to "(?<!\\p{L})מקס(?!\\p{L})|\\bmax\\b",
    "כאל" to "(?<!\\p{L})כאל(?!\\p{L})|\\bcal\\b"
).map { [name, words] -> name to Regex(words, RegexOption.IGNORE_CASE) }
