package com.example.mymaser.finance.statement

import com.example.mymaser.ai.UNREADABLE_CELL
import com.example.mymaser.ai.normalizeCurrency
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
    val opening: Long? = null,
    val closing: Long? = null,
    /** Of [opening] and [closing]. */
    val balanceCurrency: String? = null,
    /** The last digits of the account or card, when the statement names just one. */
    val lastDigits: String? = null,
    val institution: String? = null,
    /** See [layoutKey]; null when there's no title row to know the next one by. */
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
private val NUMBERS = Regex("\\d[\\d/.: -]*")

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
        .flatten().map { it.visible() }.filter { it.isNotEmpty() }
    val cards by lazy { cardsIn(preface) }
    val account by lazy { accountIn(preface) }
    val institution by lazy { institutionIn(preface) }
    val layout by lazy { titles.takeIf { it.isNotEmpty() }?.let(::layoutKey) }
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
            if (columns != null && index < from) return@mapIndexedNotNull null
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
        statementDays(preface, today, dates)
    )
    table.rows.forEachIndexed { index, row ->
        val isTitles = headers[index] != null || (columns != null && index == titlesAt)
        if (index == from && columns != null && !isTitles) reader.useColumns(emptyList())
        if (isTitles) reader.startTable(row, headers[index].orEmpty()) else reader.read(row)
    }
    val rows = reader.rows
    val balances = checkBalances(rows)
    return ParsedStatement(
        kind = shownKind,
        rows = rows,
        sums = balances?.check?.takeIf { it != SumCheck.None } ?: reader.totals(),
        unread = reader.unread,
        pending = reader.pending,
        opening = balances?.opening,
        closing = balances?.closing,
        balanceCurrency = balances?.currency,
        lastDigits = if (shownKind == StatementKind.Card) {
            reader.cards.ifEmpty { cards + reader.sectionCards }.singleOrNull()
        } else {
            reader.cards.ifEmpty { setOfNotNull(account) }.singleOrNull()
        },
        institution = institution,
        layout = layout,
        hasMinusForOut = isOutMinus,
        signExample = reader.signExample.takeIf { shownKind == StatementKind.Card }
    )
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
    private val statementDays: StatementDays?
) {
    val rows = mutableListOf<StatementRow>()
    val unread = mutableListOf<String>()

    /** From a column that says which card each purchase was made with. */
    val cards = mutableSetOf<String>()

    /** From the names of sections, each a card's own. */
    val sectionCards = mutableSetOf<String>()
    var pending = 0
        private set

    /** Those whose column doesn't say which way they went. */
    private val signed = mutableListOf<StatementRow>()

    /** One with a name is easier to tell. Null when all of them went the same way. */
    val signExample: StatementRow?
        get() = signed.takeIf { rows -> rows.distinctBy { it.amount > 0 }.size > 1 }
            ?.let { rows -> rows.firstOrNull { it.description.isNotBlank() } ?: rows.first() }

    private var titles = emptyList<String>()
    private var columns: ColumnMap = emptyMap()

    /** Where the title of a column says what its amounts are in. */
    private var currencies = emptyMap<StatementColumn, String>()
    private var moneyColumns = emptyList<StatementColumn>()
    private var sectionStart = 0
    private var isPending = false

    /** The last one printed, whatever its line was; null when that one can't be read. */
    private var dayPrinted: LocalDate? = null

    /** The short lines just over this one, which name a section if a title row comes next. */
    private val above = mutableListOf<List<String>>()
    private var totalsSeen = 0
    private var firstOff: SumCheck.Off? = null

    fun totals(): SumCheck = firstOff ?: if (totalsSeen > 0) SumCheck.AddsUp else SumCheck.None

    /** The user's own choice of columns goes before the ones [header] names. */
    fun startTable(row: List<String>, header: ColumnMap) {
        val shown = row.map { it.visible() }
        val near = above.takeLast(SECTION_LINES)
        val names = near.mapNotNull { it.singleOrNull() }.filterNot(PAGE_NUMBER::matches)
        // The same titles are those of a table that goes on over the page, unless it's named anew.
        val isContinued = rows.size > sectionStart && names.any(CONTINUED::containsMatchIn)
        if (shown != titles || (names.isNotEmpty() && !isContinued)) {
            isPending = names.any(PENDING::containsMatchIn)
            sectionStart = rows.size
        }
        if (kind == StatementKind.Card) sectionCards += cardsIn(near.flatten())
        above.clear()
        useColumns(shown, given ?: header)
    }

    fun useColumns(shown: List<String>, map: ColumnMap = given.orEmpty()) {
        titles = shown
        columns = map
        currencies = map.entries.mapNotNull { [index, column] ->
            shown.getOrNull(index)?.let(::currencyIn)?.let { column to it }
        }.toMap()
        moneyColumns =
            MOVED.filter { it in map.values }.ifEmpty { listOf(StatementColumn.Original) }
    }

    fun read(row: List<String>) {
        val filled = row.map { it.visible() }.filter { it.isNotEmpty() }
        if (filled.isEmpty()) return
        val text = filled.joinToString(" ")
        val cells = columns.entries.associate { [index, column] ->
            column to row.getOrNull(index).orEmpty().visible()
        }
        val day = cells[StatementColumn.Date]?.let { date ->
            readDay(date) ?: dayAbove(date, cells).takeUnless { TOTAL.containsMatchIn(text) }
        }
        if (day == null) {
            // Words alone, such as those of a balance brought over the page, aren't a day.
            val date = cells[StatementColumn.Date].orEmpty()
            if (date.any(Char::isDigit) && !PAGE_NUMBER.matches(date)) dayPrinted = null
            readOther(cells, filled, text, isPlaced = row.size > 1)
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
        val above = rows.lastOrNull() ?: return null
        val before = above.balance ?: return null
        val after = cells[StatementColumn.Balance]?.let(::parseBalance)?.minor ?: return null
        val amount = amountOf(cells)?.money?.minor ?: return null
        val isNext = before + amount == after || after + above.amount == before
        return dayPrinted.takeIf { isNext }
    }

    /** With [isPlaced], the line's cells are in columns, so a whole number in one is an amount. */
    private fun readOther(
        cells: Map<StatementColumn, String>,
        filled: List<String>,
        text: String,
        isPlaced: Boolean
    ) {
        val hasMoved = (isPlaced || isPrintedAmount(text)) &&
            moneyColumns.any { column ->
                val cell = cells[column]
                // An amount is there, though it couldn't be read off the picture.
                cell == UNREADABLE_CELL || cell?.let(::parseMoney)?.let { it.minor != 0L } == true
            }
        // A shop may be called that too, and its line has a day even when it can't be read.
        val day = cells[StatementColumn.Date].orEmpty()
        val hasDay = NUMBERS.matches(day) || looksLikeDate(day)
        if (!hasDay && TOTAL.containsMatchIn(text)) {
            above.clear()
            if (isPending) return
            // Something else where the day should be: a total only if it adds up.
            val isMaybeShop = hasMoved && day.isNotEmpty() && !TOTAL.containsMatchIn(day)
            val isTotal = checkTotal(cells, filled, isSure = !isMaybeShop)
            if (isMaybeShop && !isTotal) unread += text
            return
        }
        if (hasMoved || filled.size > SECTION_CELLS || filled.any(::isPrintedAmount)) {
            above.clear()
            if (hasMoved) unread += text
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
            if (isUncharged) pending++ else unread += text
            return
        }
        val isPrice = moved.column == StatementColumn.Original
        val printedCurrency =
            listOfNotNull(
                StatementColumn.OriginalCurrency.takeIf { isPrice },
                StatementColumn.Currency
            ).firstNotNullOfOrNull { column -> cells[column]?.takeIf { it.isNotEmpty() } }
        val ownCurrency = moved.money.currency ?: normalizeCurrency(printedCurrency)
        if (ownCurrency == null && printedCurrency != null) {
            unread += text
            return
        }
        val amount = moved.money.minor
        if (amount == 0L) return
        val currency = ownCurrency ?: currencies[moved.column] ?: currency
        val original = money(StatementColumn.Original).takeUnless { isPrice }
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
            description = withoutOwners(cells[StatementColumn.Description].orEmpty()),
            chargeDay = cells[StatementColumn.ChargeDate]?.let { readChargeDay(it, day) },
            originalAmount = original?.minor?.let(::abs)?.takeIf { isOther },
            originalCurrency = (originalCurrency ?: currency).takeIf { isOther },
            details = withoutOwners(cells[StatementColumn.Details].orEmpty()),
            reference = withoutOwners(cells[StatementColumn.Reference].orEmpty()),
            installment = installmentIn(row),
            balance = cells[StatementColumn.Balance]?.let(::parseBalance)?.minor
        )
        if (moved.column == StatementColumn.Amount) signed += rows.last()
    }

    /** Each cell by itself: a date after "payment" isn't a payment's number. */
    private fun installmentIn(row: List<String>): Installment? =
        row.filterIndexed { index, _ -> columns[index] in WORDS }.firstNotNullOfOrNull { cell ->
            val [_, number, of] =
                INSTALLMENT.find(cell.visible())?.groupValues ?: return@firstNotNullOfOrNull null
            Installment(number.toInt(), of.toInt()).takeIf { it.number in 1..it.of }
        }

    private class Moved(val money: StatementMoney, val column: StatementColumn)

    /** What moved, negative when money went out; null when it isn't clear. */
    private fun amountOf(cells: Map<StatementColumn, String>): Moved? {
        val [debit, credit] = listOf(StatementColumn.Debit, StatementColumn.Credit).map { column ->
            val text = cells[column].orEmpty()
            val money = parseMoney(text)
            val isUnclear = text == UNREADABLE_CELL || text.any(Char::isDigit)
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
        val section = rows.drop(sectionStart).filter { it.currency == unit }
        if (section.isEmpty()) return false
        // One of purchases with a minus may have it too, or say what's owed without.
        val totals = listOf(printed.minor, -printed.minor).take(if (hasMinusForOut) 2 else 1)
        val sums = listOf(section, rows.filter { it.currency == unit })
            .map { part -> -part.sumOf { it.amount } }
        val isTotal = totals.any { it in sums }
        if (isTotal) {
            totalsSeen++
        } else if (isSure && firstOff == null) {
            firstOff = SumCheck.Off(totals.minOf { abs(it - sums.first()) }, around = null)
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

        /** Where an installment may be told of; null is a column whose title isn't known. */
        val WORDS = setOf(StatementColumn.Description, StatementColumn.Details, null)
    }
}
