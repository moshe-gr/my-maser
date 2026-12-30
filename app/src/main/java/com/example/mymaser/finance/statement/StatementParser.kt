package com.example.mymaser.finance.statement

import com.example.mymaser.document.UNREADABLE_CELL
import com.example.mymaser.document.normalizeCurrency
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

/** Stored by name, so a rename needs a migration. */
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
    /** Whether transactions came before any titles, as when a photo of a page is out of its place. */
    val hasPageBefore: Boolean = false,
    /** Of a table from several pictures, see [linesTwiceInTurn]. */
    val linesTwice: Int = 0,
    val opening: Long? = null,
    val closing: Long? = null,
    /** Of [opening] and [closing]. */
    val balanceCurrency: String? = null,
    /** The last digits of the account or card, when the statement names just one. */
    val lastDigits: String? = null,
    val institution: String? = null,
    /** See [layoutKey]; null when there are no titles to know the next one by, or one is missing. */
    val layout: String? = null,
    /** Whether money out was read as printed with a minus, rather than money back. */
    val hasMinusForOut: Boolean = kind == StatementKind.Bank,
    /**
     * One of the amounts whose minus may as well mean the other, as a card's file has both and
     * doesn't say; null when there's no doubt.
     */
    val signExample: StatementRow? = null
)

private val TOTAL = Regex("סה[\"״'׳]{0,2}כ|סך הכו?ל|\\btotal\\b", RegexOption.IGNORE_CASE)

/** What a line over the table tells of the whole statement, often beside a day. */
private val SUMMARY = Regex("יתר[הת]|חיוב|\\b(?:balance|charged?|due)\\b", RegexOption.IGNORE_CASE)
private val PENDING = Regex(
    "טרם נקלט|שטרם נקלט|בקליטה|טרם אושר|ממתי[נן]|בהמתנה|עסקא?ות עתידיות|" +
        "\\bpending\\b|not yet posted",
    RegexOption.IGNORE_CASE
)

/** Names of sections whose transactions are final, which end one of pending transactions. */
private val POSTED = Regex(
    "נקלטו|שחויבו|עסקא?ות (?:במועד|בארץ|בחו|רגילות)|\\b(?:posted|completed)\\b",
    RegexOption.IGNORE_CASE
)

/** Beside the name of a section that goes on over the page. */
private val CONTINUED = Regex("(?<!\\p{L})המשך(?!\\p{L})|\\bcontinued\\b", RegexOption.IGNORE_CASE)
private val PAGE_NUMBER = Regex("(?:עמוד|דף|page) ?\\d.*", RegexOption.IGNORE_CASE)

/** `2/3`, and not `11/2026`, which names the month of what's under it. */
private val PAGE_OF_PAGES =
    Regex("(?:(?:עמוד|דף|page) ?)?\\d{1,3} ?(?:מתוך|of|/) ?\\d{1,3}", RegexOption.IGNORE_CASE)
private val NUMBERS = Regex("\\d[\\d/.: -]*")

/** Titles without the number of the page, which may be printed on their line. */
private fun List<String>.withoutPage(): List<String> =
    filterNot { it.isEmpty() || PAGE_OF_PAGES.matches(it) }

/** Whether a line says what the ones around it are, rather than being a part of one of them. */
internal fun isSectionText(text: String): Boolean =
    listOf(TOTAL, PENDING, POSTED, PAGE_NUMBER).any { it.containsMatchIn(text) }

private val INSTALLMENT = Regex(
    "(?:תשלום|payment|installment) ?(\\d{1,2}) ?(?:מתוך|מ-?|of|/) ?(\\d{1,2})(?!\\d|[/.-]\\d)",
    RegexOption.IGNORE_CASE
)
private val LAST_DIGITS = Regex("\\d{4}(?=\\D*$)")
private val CARD_COLUMNS =
    setOf(StatementColumn.Charged, StatementColumn.Original, StatementColumn.Card)
private val CARD_TITLE = Regex("עסק|merchant|business", RegexOption.IGNORE_CASE)

/** What reading a table by any of its columns goes by, found once however many are tried. */
internal class TableFacts(val table: StatementTable) {
    val headers = table.rows.map(::headerIn)
    private val header = headers.indexOfFirst { it != null }

    /** Recognized or likely; empty when there are none. */
    val titles = table.rows.getOrNull(header) ?: table.likelyTitles().orEmpty()
    val titlesAt = table.rows.indexOfFirst { it === titles }
    val named = headers.getOrNull(header)
    val preface = table.rows.take(maxOf(titlesAt.takeIf { it >= 0 } ?: table.firstDatedRow(), 0))
        .flatten().map {
            it.visible().let { text -> if (table.isFromPictures) text.known() else text }
        }
        .filter { it.isNotEmpty() }
    val cards by lazy { cardsIn(preface) }
    val account by lazy { accountIn(preface) }
    val institution by lazy { institutionIn(preface) }

    /** For a bank's statement only, as a card's may name the account that pays for it. */
    val ibanOwner by lazy { ibanOwnerIn(preface) }
    val layout by lazy { titles.takeIf { it.isNotEmpty() }?.let(::layoutKey) }

    /**
     * How many cells a line has when the user says what they are. A title may have been left out, but
     * lines of fewer cells than there are titles lost some of theirs.
     */
    val width by lazy {
        val sizes = table.rows.filterIndexed { index, row ->
            index > titlesAt && index !in table.unplaced && row.any(::isDay)
        }.map { it.size }
        if (titles.size in sizes) titles.size else maxOf(titles.size, sizes.maxOrNull() ?: 0)
    }
}

/** Whether [text] is an amount or a day that couldn't all be read, such as `1?0.00`. */
private fun isUnreadable(text: String): Boolean =
    UNREADABLE_CELL in text && text.none(Char::isLetter)

/** A number and what's joined to it, with "?" for digits that couldn't be read. */
private val NUMBER_OR_UNREAD = Regex("[\\d?](?:[ ,./-]?[\\d?])*")

/** The text off a picture without the numbers that couldn't all be read, as they'd seem others. */
private fun String.known(): String = replace(NUMBER_OR_UNREAD) {
    if (UNREADABLE_CELL in it.value) UNREADABLE_CELL else it.value
}

/**
 * Whether a line has what a transaction does, wherever its titles are. The phone also leaves a "?"
 * for words it couldn't read, so for what [isReadOnPhone] that alone is no amount.
 */
private fun isLikeTransaction(row: List<String>, isReadOnPhone: Boolean = false): Boolean {
    val amounts = row.count {
        isPrintedBalance(it) ||
            (isUnreadable(it) && !(isReadOnPhone && it.visible() == UNREADABLE_CELL))
    }
    return amounts > 1 || (amounts == 1 && row.any(::isDay))
}

/**
 * The same for a line whose titles can't be told, so that a whole number may be an amount too. It's
 * beside a day, or beside a name when the day is missing.
 */
internal fun mayBeTransaction(row: List<String>): Boolean = isLikeTransaction(row) || (
    row.any { !isDay(it) && parseMoney(it) != null } &&
        row.any { isDay(it) || isUnreadable(it) || isName(it) }
    )

private val PAGE_WORD = Regex("(?<!\\p{L})(?:עמוד|דף|page)(?!\\p{L})", RegexOption.IGNORE_CASE)

private fun isName(text: String): Boolean =
    text.any(Char::isLetter) && parseMoney(text) == null && !PAGE_WORD.containsMatchIn(text)

/** Whether several things are on a line of which none could be read, as it may be a transaction. */
private fun isAllUnread(text: String): Boolean =
    text.split(' ').let { words -> words.size > 1 && words.all { it == UNREADABLE_CELL } }

/**
 * Whether a line over the titles, such as `Charged on 02/12/2026: 40.00`, tells of the statement and
 * not of a page. A transaction may be called so too, but after its day, or with its balance right
 * after its amount.
 */
private fun isSummary(row: List<String>): Boolean {
    val label = row.first().visible().takeWhile { !it.isDigit() && it !in UNREADABLE_CELL }
    if (listOf(TOTAL, SUMMARY).none { it.containsMatchIn(label) }) return false
    val areAmounts = row.map { it.visible() }.filter { it.isNotEmpty() }
        .map { isPrintedBalance(it) || isUnreadable(it) }
    return areAmounts.zipWithNext().none { [one, next] -> one && next }
}

/**
 * Reads [table] into transactions, or returns null when it has no title row the app knows and no
 * [columns] the user pointed out. Nothing is guessed: a line that has an amount but can't be fully
 * read is listed as unread, and [SumCheck] tells whether the rest agrees with the statement itself.
 *
 * [kind] tells how to read amounts printed without a sign: a card's are money out. [currency] is
 * for amounts whose own currency isn't said beside them, in a column for it or in their column's
 * title. [hasMinusForOut] is what the user says a card's minus means.
 */
fun parseStatement(
    table: StatementTable,
    today: LocalDate,
    currency: String,
    kind: StatementKind? = null,
    columns: ColumnMap? = null,
    hasMinusForOut: Boolean? = null
): ParsedStatement? = TableFacts(table).parse(today, currency, kind, columns, hasMinusForOut)

/** See [parseStatement]. */
internal fun TableFacts.parse(
    today: LocalDate,
    currency: String,
    kind: StatementKind? = null,
    columns: ColumnMap? = null,
    hasMinusForOut: Boolean? = null
): ParsedStatement? {
    if (columns == null && named == null) return null
    val shownKind = kind ?: kindOf(columns ?: named.orEmpty(), titles)
    // Without titles nothing tells where the user's columns begin.
    val from = maxOf(titlesAt, 0)

    fun cells(column: StatementColumn): List<String> {
        var shown = columns
        return table.rows.mapIndexedNotNull { index, row ->
            if (columns == null) shown = headers[index] ?: shown
            val isPlaced = (columns == null || index >= from) && index !in table.unplaced
            if (!isPlaced) return@mapIndexedNotNull null
            shown?.entries?.firstOrNull { it.value == column }?.let { row.getOrNull(it.key) }
        }
    }
    // A card's file may print money out with a minus, as a bank's does. Only its amounts tell: that
    // the user says it's a card's doesn't.
    val isOutMinus = shownKind == StatementKind.Bank ||
        (hasMinusForOut ?: isMostlyNegative(cells(StatementColumn.Amount)))
    val dates = dateOrder(cells(StatementColumn.Date))
    val reader = StatementReader(
        today,
        currency,
        shownKind,
        columns,
        dates,
        dateOrder(cells(StatementColumn.ChargeDate), otherwise = dates),
        isOutMinus,
        statementDays(preface, today, dates),
        table.isFromPictures,
        table.isReadOnPhone,
        columns?.takeIf { table.isFromPictures }?.let { given ->
            maxOf(width, (given.keys.maxOrNull() ?: 0) + 1)
        }
    )
    table.rows.forEachIndexed { index, row ->
        val isTitles = headers[index] != null || (columns != null && index == titlesAt)
        if (index == from && columns != null && !isTitles) reader.useColumns(emptyList())
        when {
            isTitles ->
                reader.startTable(row, headers[index].orEmpty(), index, table.titlesAgain[index])

            index in table.unplaced -> reader.leave(row)

            else -> reader.read(row)
        }
    }
    val rows = reader.rows
    val balances = checkBalances(rows)
    // The last balance may be on a row that couldn't be read. A total is of all of them.
    val areBalancesWhole = !reader.hasUnreadRow
    val sums = balances?.check
        ?.takeIf { it != SumCheck.None && (areBalancesWhole || it != SumCheck.AddsUp) }
        ?: reader.totals()
    // Without a whole page, that the others add up says nothing, and the last balance may be on it.
    val isWhole = !reader.hasPageBefore && table.emptyPages.isEmpty() && table.leftOut == 0 &&
        table.unplaced.none { mayBeTransaction(table.rows[it]) }
    val proven = if (isWhole) reader.proven + balances?.proven.orEmpty() else emptySet()
    return ParsedStatement(
        kind = shownKind,
        rows = rows,
        sums = sums.takeIf { isWhole || it != SumCheck.AddsUp } ?: SumCheck.None,
        unread = reader.unread,
        pending = reader.pending,
        hasPageBefore = reader.hasPageBefore,
        linesTwice = if (table.mayOverlap) linesTwiceInTurn(rows, proven) else 0,
        opening = balances?.opening.takeIf { isWhole && areBalancesWhole },
        closing = balances?.closing.takeIf { isWhole && areBalancesWhole },
        balanceCurrency = balances?.currency,
        lastDigits = if (shownKind == StatementKind.Card) {
            reader.cards.ifEmpty { cards + reader.sectionCards }.singleOrNull()
        } else {
            reader.cards.ifEmpty { setOfNotNull(account ?: ibanOwner?.lastDigits) }.singleOrNull()
        },
        institution = institution
            ?: ibanOwner?.bank.takeIf { shownKind == StatementKind.Bank },
        // Columns past the titles are of a title Gemini left out, so they'd be wrong another time.
        layout = layout.takeUnless {
            table.isFromPictures && columns.orEmpty().keys.any { it >= titles.size }
        },
        hasMinusForOut = isOutMinus,
        signExample = reader.signExample.takeIf { shownKind == StatementKind.Card }
    )
}

/** More lines than two photos of one page would both show. */
private const val MAX_OVERLAP = 60

/**
 * How many lines come once more right after themselves, all of them in the same order, as where two
 * photos overlap. They may as well be equal purchases, so this only tells what to ask about: not
 * about those at places a total or balances have [proven], as it wouldn't agree with too many.
 */
internal fun linesTwiceInTurn(rows: List<StatementRow>, proven: Set<Int> = emptySet()): Int {
    // Lines that come to nothing together agree with any total, however many times they're there.
    fun areProven(from: Int, count: Int) = (from until from + 2 * count).all { it in proven } &&
        rows.subList(from, from + count).groupBy { it.currency }.values
            .none { part -> part.sumOf { it.amount } == 0L }

    var found = 0
    var from = 0
    while (from < rows.size) {
        val longest = minOf(MAX_OVERLAP, (rows.size - from) / 2)
        val twice = (longest downTo 1).firstOrNull { count ->
            (0 until count).all { rows[from + it] == rows[from + count + it] } &&
                !areProven(from, count)
        } ?: 0
        found += twice
        from += maxOf(twice * 2, 1)
    }
    return found
}

internal fun kindOf(columns: ColumnMap, titles: List<String>): StatementKind {
    val isCard =
        columns.values.any { it in CARD_COLUMNS } ||
            (StatementColumn.Balance !in columns.values && titles.any(CARD_TITLE::containsMatchIn))
    return if (isCard) StatementKind.Card else StatementKind.Bank
}

private fun isMostlyNegative(amounts: List<String>): Boolean {
    val moved = amounts.mapNotNull { parseMoney(it)?.minor }.filter { it != 0L }
    val negative = moved.count { it < 0 }
    val positive = moved.size - negative
    return negative > positive || (negative == positive && moved.sum() < 0)
}

/** Goes over the rows in order, as a title row or a section's name changes how the next are read. */
private class StatementReader(
    private val today: LocalDate,
    private val currency: String,
    private val kind: StatementKind,
    private val given: ColumnMap?,
    private val dates: DateOrder,
    private val chargeDates: DateOrder,
    private val hasMinusForOut: Boolean,
    /** For days printed without a year; null when it isn't known. */
    private val statementDays: StatementDays?,
    private val isFromPictures: Boolean,
    private val isReadOnPhone: Boolean,
    /** Of the lines, or null when each table's titles tell. */
    private val givenWidth: Int?
) {
    val rows = mutableListOf<StatementRow>()
    val unread = mutableListOf<String>()

    /** From a column that says which card each purchase was made with. */
    val cards = mutableSetOf<String>()

    /** From the names of sections, each a card's own. */
    val sectionCards = mutableSetOf<String>()
    var pending = 0
        private set
    var hasPageBefore = false
        private set

    /** Whether something of pictures that may be a transaction couldn't be read. */
    var hasUnreadRow = false
        private set

    /** Those whose column doesn't say which way they went. */
    private val signed = mutableListOf<StatementRow>()

    /** One with a name is easier to tell. Null when all of them went the same way. */
    val signExample: StatementRow?
        get() = signed.takeIf { rows -> rows.distinctBy { it.amount > 0 }.size > 1 }
            ?.let { rows -> rows.firstOrNull { it.description.isNotBlank() } ?: rows.first() }

    private var titles = emptyList<String>()
    private var columns: ColumnMap = emptyMap()
    private var width = 0

    /** Where the title of a column says what its amounts are in. */
    private var currencies = emptyMap<StatementColumn, String>()
    private var moneyColumns = emptyList<StatementColumn>()
    private var sectionStart = 0
    private var isPending = false

    /** Where the titles of this table are, and for those before it, whether they were pending. */
    private var titlesAt = -1
    private val wasPending = mutableMapOf<Int, Boolean>()

    /** The last one printed, whatever its line was; null when that one can't be read. */
    private var dayPrinted: LocalDate? = null

    /** The short lines just over this one, which name a section if a title row comes next. */
    private val above = mutableListOf<List<String>>()
    private var totalsSeen = 0

    /** The places of the rows that a total agrees with. */
    val proven = mutableSetOf<Int>()
    private var firstOff: SumCheck.Off? = null

    fun totals(): SumCheck = firstOff ?: if (totalsSeen > 0) SumCheck.AddsUp else SumCheck.None

    /**
     * The user's own choice of columns goes before the ones [header] names. The table whose titles
     * are at [again] goes on here as it was, and what's just over it is of another one.
     */
    fun startTable(row: List<String>, header: ColumnMap, at: Int, again: Int?) {
        val shown = row.map { it.visible() }
        wasPending[titlesAt] = isPending
        titlesAt = again ?: at
        if (again != null) {
            isPending = wasPending[again] == true
            dayPrinted = null
            sectionStart = rows.size
            above.clear()
            useColumns(shown, given ?: header)
            return
        }
        val near = above.takeLast(SECTION_LINES)
        val names = near.mapNotNull { it.singleOrNull() }
            .filterNot { PAGE_NUMBER.matches(it) || PAGE_OF_PAGES.matches(it) }
        // The same titles are those of a table that goes on over the page, unless it's named anew.
        val isContinued = rows.size > sectionStart && names.any(CONTINUED::containsMatchIn)
        if (shown.withoutPage() != titles.withoutPage() || (names.isNotEmpty() && !isContinued)) {
            isPending = names.any(PENDING::containsMatchIn)
            sectionStart = rows.size
        }
        if (kind == StatementKind.Card) {
            sectionCards += cardsIn(near.flatten().map { if (isFromPictures) it.known() else it })
        }
        above.clear()
        useColumns(shown, given ?: header)
    }

    fun useColumns(shown: List<String>, map: ColumnMap = given.orEmpty()) {
        titles = shown
        columns = map
        width = givenWidth ?: shown.size
        currencies = map.entries.mapNotNull { [index, column] ->
            shown.getOrNull(index)?.let(::currencyIn)?.let { column to it }
        }.toMap()
        moneyColumns =
            MOVED.filter { it in map.values }.ifEmpty { listOf(StatementColumn.Original) }
    }

    /**
     * A line that no titles can be told to be over, which is unread if it's a transaction. It may
     * also name the table whose titles come next.
     */
    fun leave(row: List<String>) {
        val filled = row.map { it.visible() }.filter { it.isNotEmpty() }
        val isTransaction = mayBeTransaction(row)
        if (isTransaction || filled.size > SECTION_CELLS) above.clear() else above += filled
        if (!isTransaction) return
        dayPrinted = null
        unread += filled.joinToString(" ")
    }

    private fun addUnread(text: String) {
        unread += text
        if (isFromPictures) hasUnreadRow = true
    }

    fun read(row: List<String>) {
        val filled = row.map { it.visible() }.filter { it.isNotEmpty() }
        if (filled.isEmpty()) return
        val text = filled.joinToString(" ")
        if (isReadOnPhone && columns.isNotEmpty() && isAllUnread(text)) {
            dayPrinted = null
            above.clear()
            addUnread(text)
            return
        }
        val isLikely = isFromPictures && isLikeTransaction(row, isReadOnPhone)
        if (isLikely && columns.isEmpty()) {
            above.clear()
            unread += text
            if (!isSummary(row)) hasPageBefore = true
            return
        }
        val cells = columns.entries.associate { [index, column] ->
            column to known(column, row.getOrNull(index).orEmpty().visible())
        }
        val day = cells[StatementColumn.Date]?.let { date ->
            readDay(date) ?: dayAbove(date, cells).takeUnless { TOTAL.containsMatchIn(text) }
        }
        if (day == null) {
            // Words alone, such as those of a balance brought over the page, aren't a day.
            val date = cells[StatementColumn.Date].orEmpty()
            val isDay = date.any(Char::isDigit) || UNREADABLE_CELL in date
            if (isDay && !PAGE_NUMBER.matches(date)) dayPrinted = null
            readOther(cells, filled, text, isPlaced = row.size > 1, isLikely)
            return
        }
        if (!isInPlace(row)) {
            dayPrinted = null
            above.clear()
            addUnread(text)
            return
        }
        dayPrinted = day
        above.clear()
        if (isPending || PENDING.containsMatchIn(text) || day.isAfter(today)) {
            pending++
        } else {
            readTransaction(row, cells, day, text)
        }
    }

    /**
     * What only tells one transaction from another is left empty when Gemini couldn't read all of it,
     * as it would make the same transaction look like another one.
     */
    private fun known(column: StatementColumn, cell: String): String {
        val isUnknown = isFromPictures && when (column) {
            StatementColumn.Reference, StatementColumn.Card, StatementColumn.ChargeDate ->
                UNREADABLE_CELL in cell

            StatementColumn.Details -> cell == UNREADABLE_CELL

            else -> false
        }
        return if (isUnknown) "" else cell
    }

    /**
     * Whether each cell is surely under its own title: Gemini may leave out an empty one, which moves
     * those after it. Only at the end may some be missing, after an amount that is in a column of
     * amounts when none of the missing ones is.
     */
    private fun isInPlace(row: List<String>): Boolean {
        if (!isFromPictures || row.size == width) return true
        return row.size < width && columns[row.lastIndex] in AMOUNT_COLUMNS &&
            isPrintedBalance(row.last()) && (row.size until width).all { columns[it] in TEXTS }
    }

    private fun readDay(text: String): LocalDate? =
        readDate(text, dates) ?: statementDays?.let { readDayAndMonth(text, it, dates) }

    /** Near the day of its transaction or after it, but no later than the next bill. */
    private fun readChargeDay(text: String, day: LocalDate): LocalDate? =
        readDate(text, chargeDates) ?: statementDays?.let {
            dayWithin(text, day.minusMonths(1), it.last.plusMonths(1), chargeDates)
        }

    /**
     * Some banks print the day only on its first transaction. The balance has to show that this
     * one comes right after or before the one above, as anything else may leave the day out too.
     */
    private fun dayAbove(date: String, cells: Map<StatementColumn, String>): LocalDate? {
        if (date.isNotEmpty() || kind != StatementKind.Bank || isPending) return null
        // In a photo, amounts alone may be of a line whose day and name weren't told to be on it.
        if (isFromPictures && cells[StatementColumn.Description].isNullOrEmpty()) return null
        val above = rows.lastOrNull() ?: return null
        val before = above.balance ?: return null
        val after = cells[StatementColumn.Balance]?.let(::parseBalance)?.minor ?: return null
        val amount = amountOf(cells)?.money?.minor ?: return null
        val isNext = before + amount == after || after + above.amount == before
        return dayPrinted.takeIf { isNext }
    }

    /**
     * With [isPlaced], the line's cells are in columns, so a whole number in one is an amount. With
     * [isLikely] it's of pictures and looks like a transaction, whatever column its amount is in.
     */
    private fun readOther(
        cells: Map<StatementColumn, String>,
        filled: List<String>,
        text: String,
        isPlaced: Boolean,
        isLikely: Boolean
    ) {
        val hasMoney = (isPlaced || isPrintedAmount(text)) &&
            moneyColumns.any { column ->
                val cell = cells[column].orEmpty()
                // An amount is there, though it couldn't be read off the picture.
                UNREADABLE_CELL in cell || parseMoney(cell)?.let { it.minor != 0L } == true
            }
        val hasMoved = isLikely || hasMoney
        // A shop may be called that too, and its line has a day even when it can't be read.
        val day = cells[StatementColumn.Date].orEmpty()
        val hasDay = NUMBERS.matches(day) || looksLikeDate(day) || isUnreadable(day)
        if (!hasDay && TOTAL.containsMatchIn(text)) {
            above.clear()
            if (isPending) return
            // Something else where the day should be: a total only if it adds up.
            val isMaybeShop = hasMoved && day.isNotEmpty() && !TOTAL.containsMatchIn(day)
            val isTotal = checkTotal(cells, filled, isSure = !isMaybeShop)
            if (isMaybeShop && !isTotal) addUnread(text)
            return
        }
        if (hasMoved || filled.size > SECTION_CELLS || filled.any(::isPrintedAmount)) {
            above.clear()
            if (hasMoved) addUnread(text)
            return
        }
        above += filled
        if (filled.size > 1) return
        // Any other line may be the rest of a long name, which ends nothing by itself.
        if (PENDING.containsMatchIn(text)) {
            isPending = true
        } else if (POSTED.containsMatchIn(text)) {
            isPending = false
        }
    }

    private fun readTransaction(
        row: List<String>,
        cells: Map<StatementColumn, String>,
        day: LocalDate,
        text: String
    ) {
        fun money(column: StatementColumn) =
            cells[column]?.takeIf { it.isNotEmpty() }?.let(::parseMoney)

        val moved = amountOf(cells)
        if (moved == null) {
            // A purchase that wasn't charged yet has its price alone.
            val isUncharged = kind == StatementKind.Card &&
                cells[StatementColumn.Charged]?.isEmpty() == true &&
                money(StatementColumn.Original) != null
            if (isUncharged) pending++ else addUnread(text)
            return
        }
        val isPrice = moved.column == StatementColumn.Original
        // What was charged may be right there, under a title that couldn't be read.
        val isMaybeOther = isPrice && isFromPictures && titles.indices.any {
            val cell = row.getOrNull(it).orEmpty()
            UNREADABLE_CELL in titles[it] && columns[it] == null &&
                (parseMoney(cell) != null || isUnreadable(cell))
        }
        if (isMaybeOther) {
            addUnread(text)
            return
        }
        val printedCurrency =
            listOfNotNull(
                StatementColumn.OriginalCurrency.takeIf { isPrice },
                StatementColumn.Currency
            ).firstNotNullOfOrNull { column -> cells[column]?.takeIf { it.isNotEmpty() } }
        val ownCurrency = moved.money.currency ?: normalizeCurrency(printedCurrency)
        if (ownCurrency == null && printedCurrency != null) {
            addUnread(text)
            return
        }
        val amount = moved.money.minor
        if (amount == 0L) return
        val currency = ownCurrency ?: currencies[moved.column] ?: currency
        val original = money(StatementColumn.Original).takeUnless { price ->
            // Without its currency a price says nothing.
            val isUnclear = price?.currency == null &&
                UNREADABLE_CELL in cells[StatementColumn.OriginalCurrency].orEmpty()
            isPrice || isUnclear
        }
        val originalCurrency = original?.currency
            ?: cells[StatementColumn.OriginalCurrency]?.takeIf { it.isNotEmpty() }
                ?.let { normalizeCurrency(it) ?: it }
            ?: currencies[StatementColumn.Original]
        val isOther = original != null &&
            (abs(original.minor) != abs(amount) || (originalCurrency ?: currency) != currency)
        cells[StatementColumn.Card]?.let { LAST_DIGITS.find(it)?.value }?.let(cards::add)
        rows += StatementRow(
            day = day,
            amount = amount,
            currency = currency,
            description = withoutOwners(
                cells[StatementColumn.Description].orEmpty(),
                isFromPictures
            ),
            chargeDay = cells[StatementColumn.ChargeDate]?.let { readChargeDay(it, day) },
            originalAmount = original?.minor?.let(::abs)?.takeIf { isOther },
            originalCurrency = (originalCurrency ?: currency).takeIf { isOther },
            // A mark alone, such as a dot that keeps the page in shape, says nothing.
            details = withoutOwners(cells[StatementColumn.Details].orEmpty(), isFromPictures)
                .takeIf { it.any(Char::isLetterOrDigit) }.orEmpty(),
            reference = withoutOwners(cells[StatementColumn.Reference].orEmpty(), isFromPictures),
            installment = installmentIn(row),
            balance = cells[StatementColumn.Balance]?.let(::parseBalance)?.minor
        )
        if (moved.column == StatementColumn.Amount) signed += rows.last()
    }

    /** Each cell by itself: a date after "payment" isn't a payment's number. */
    private fun installmentIn(row: List<String>): Installment? =
        row.filterIndexed { index, _ -> columns[index] in WORDS }.firstNotNullOfOrNull { cell ->
            val text = if (isFromPictures) cell.visible().known() else cell.visible()
            val [_, number, of] =
                INSTALLMENT.find(text)?.groupValues ?: return@firstNotNullOfOrNull null
            Installment(number.toInt(), of.toInt()).takeIf { it.number in 1..it.of }
        }

    private class Moved(val money: StatementMoney, val column: StatementColumn)

    /** What moved, negative when money went out; null when it isn't clear. */
    private fun amountOf(cells: Map<StatementColumn, String>): Moved? {
        val [debit, credit] = listOf(StatementColumn.Debit, StatementColumn.Credit).map { column ->
            val text = cells[column].orEmpty()
            val money = parseMoney(text)
            val isUnclear = UNREADABLE_CELL in text || text.any(Char::isDigit)
            if (isUnclear && money == null) return null
            money?.takeIf { it.minor != 0L }
        }
        if (debit != null && credit != null) return null
        if (debit != null) {
            return Moved(debit.copy(minor = -abs(debit.minor)), StatementColumn.Debit)
        }
        if (credit != null) {
            return Moved(credit.copy(minor = abs(credit.minor)), StatementColumn.Credit)
        }
        val column = listOf(
            StatementColumn.Charged,
            StatementColumn.Amount,
            StatementColumn.Original
        ).firstOrNull { it in cells } ?: return null
        val money = parseMoney(cells.getValue(column)) ?: return null
        val isCharge = column != StatementColumn.Amount || !hasMinusForOut
        return Moved(if (isCharge) money.copy(minor = -money.minor) else money, column)
    }

    /**
     * Whether a total is that of its own section or of all of them so far. One that [isSure] to be
     * a total and isn't means something is missing.
     */
    private fun checkTotal(
        cells: Map<StatementColumn, String>,
        filled: List<String>,
        isSure: Boolean
    ): Boolean {
        // A bank's total would need a sum for each of its columns; its balances do better.
        if (kind == StatementKind.Bank) return false
        val column = moneyColumns.firstOrNull { cells[it]?.let(::parseMoney) != null }
        val printed = column?.let { parseMoney(cells.getValue(it)) }
            ?: filled.filter(::isPrintedAmount).singleOrNull()?.let(::parseMoney)
            ?: return false
        val unit = printed.currency
            ?: normalizeCurrency(cells[StatementColumn.Currency])
            ?: currencies[column]
            ?: rows.drop(sectionStart).map { it.currency }.distinct().singleOrNull()
            ?: currency
        val all = rows.indices.filter { rows[it].currency == unit }
        val section = all.filter { it >= sectionStart }
        if (section.isEmpty()) return false
        // One of purchases with a minus may have it too, or say what's owed without.
        val totals = listOf(printed.minor, -printed.minor).take(if (hasMinusForOut) 2 else 1)
        val sums = listOf(section, all).map { part -> part to -part.sumOf { rows[it].amount } }
        val agreeing = sums.filter { [_, sum] -> sum in totals }
        val isTotal = agreeing.isNotEmpty()
        if (isTotal) {
            totalsSeen++
            agreeing.forEach { [part, _] -> proven += part }
        } else if (isSure && firstOff == null) {
            firstOff = SumCheck.Off(totals.minOf { abs(it - sums.first().second) }, around = null)
        }
        return isTotal
    }

    private companion object {
        /** A section's name takes one line, or one and a remark. */
        const val SECTION_LINES = 2

        /** A name, or a label with its value beside it. */
        const val SECTION_CELLS = 2
        val MOVED = listOf(
            StatementColumn.Charged,
            StatementColumn.Amount,
            StatementColumn.Debit,
            StatementColumn.Credit
        )

        /** Columns that never hold an amount. */
        val TEXTS = setOf(
            StatementColumn.Description,
            StatementColumn.Details,
            StatementColumn.Reference,
            StatementColumn.ChargeDate,
            StatementColumn.Card
        )

        /** Where an installment may be told of; null is a column whose title isn't known. */
        val WORDS = setOf(StatementColumn.Description, StatementColumn.Details, null)
    }
}
