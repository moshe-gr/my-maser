package com.example.mymaser.finance.statement

import com.example.mymaser.document.normalizeCurrency
import java.time.LocalDate

/** Which columns to read a statement by; null [columns] are those its titles name. */
data class ColumnChoice(
    val columns: ColumnMap?,
    val kind: StatementKind?,
    /** Whether they're only a start, for the user to go on from. */
    val isAsking: Boolean = false
)

/** Fewer transactions may agree with a wrong column by chance. */
private const val MIN_PROVEN_ROWS = 4

/** One line in so many may be unread, such as a remark with an amount. */
private const val ROWS_PER_UNREAD = 10

/** Enough to tell the columns by, as each way to read them is tried. */
private const val TRIED_ROWS = 400
private const val MAX_MONEY_COLUMNS = 6

/** Most of what a column holds, out of [MOST_OF]. */
private const val MOST = 4
private const val MOST_OF = 5

/** Whether so much of the statement is missing that it's the reading that's wrong. */
val ParsedStatement.isMostlyUnread: Boolean get() = unread.size > rows.size

/** Titles only an account's list has. */
private val ACCOUNT_COLUMNS =
    setOf(StatementColumn.Balance, StatementColumn.Debit, StatementColumn.Credit)

/**
 * How to read [table]: by the columns the user pointed out before, [known], or by its titles. When
 * neither works out, its own numbers may tell: only the right columns make every balance follow
 * from the one before, or add up to the printed total. So a bank the app never saw can be read.
 * Trying them takes a while, so [checkActive] is called before each, to throw when it's not needed.
 */
fun chooseColumns(
    table: StatementTable,
    today: LocalDate,
    currency: String,
    known: ColumnMap? = null,
    knownKind: StatementKind? = null,
    checkActive: () -> Unit = {}
): ColumnChoice {
    val facts = TableFacts(table)
    val usual = facts.parse(today, currency, knownKind, known)
    val isRight = usual != null && usual.rows.isNotEmpty() && !usual.isMostlyUnread &&
        usual.sums !is SumCheck.Off
    if (isRight) return ColumnChoice(known, knownKind)
    val isLong = table.rows.size > TRIED_ROWS
    val tried = if (isLong) TableFacts(table.copy(rows = table.rows.take(TRIED_ROWS))) else facts
    val finder = ColumnFinder(tried, today, currency, knownKind, checkActive)
    val before = if (isLong) tried.parse(today, currency, knownKind, known) else usual
    // A column without a title may have been left out of the copied ones, which the user can see.
    val isTitleMissing = table.isFromPictures && usual?.rows?.isEmpty() == true &&
        facts.width > facts.titles.size
    return finder.proven(before) ?: if (usual != null && !isTitleMissing) {
        ColumnChoice(known, knownKind)
    } else {
        finder.likely()
    }
}

private class ColumnFinder(
    private val facts: TableFacts,
    private val today: LocalDate,
    private val currency: String,
    knownKind: StatementKind?,
    private val checkActive: () -> Unit
) {
    private class Column(val index: Int, val cells: List<String>) {
        private val filled = cells.filter { it.isNotEmpty() }
        val days = filled.count(::isDay)
        val letters = filled.sumOf { it.count(Char::isLetter) }
        val decimals = filled.count { !isDay(it) && isPrintedBalance(it) }
        val currencies = filled.mapNotNull(::normalizeCurrency)
        val isOfDays = days > 0 && isMost(days)
        val isOfMoney = filled.isNotEmpty() && !isOfDays &&
            isMost(filled.count { !isDay(it) && parseBalance(it) != null })
        val isOfCurrencies = currencies.isNotEmpty() && isMost(currencies.size)
        val hasMinus = isOfMoney && filled.any { (parseMoney(it)?.minor ?: 0L) < 0L }

        private fun isMost(count: Int) = count * MOST_OF >= filled.size * MOST
    }

    private class Proven(
        val found: ColumnMap,
        val kind: StatementKind,
        val parsed: ParsedStatement
    ) {
        val read = parsed.rows.size - parsed.unread.size
        val moves = parsed.rows.map { Triple(it.day, it.amount, it.currency) }
    }

    /** What the titles do say, though it isn't enough. */
    private val named: ColumnMap = buildMap {
        facts.titles.forEachIndexed { index, title ->
            columnOf(title)?.takeIf { it !in values }?.let { put(index, it) }
        }
    }
    private val isCard = knownKind == StatementKind.Card ||
        kindOf(named, facts.titles) == StatementKind.Card
    private val mayBeCard = knownKind != StatementKind.Bank &&
        named.values.none { it in ACCOUNT_COLUMNS }

    private val columns = run {
        val rows = facts.table.rows.drop(maxOf(facts.table.firstDatedRow(), 0))
            .filter { row -> row.any { isPrintedAmount(it) || isDay(it) } }
        List(facts.table.width) { index ->
            Column(index, rows.map { it.getOrNull(index).orEmpty().visible() })
        }
    }

    /** Null also when there are two and nothing tells which one it is. */
    private val day = columns
        .filter { it.isOfDays && it.mayBe(StatementColumn.Date) }
        .let { days ->
            days.firstOrNull { it.index in named }
                ?: days.firstOrNull()?.takeIf { first -> days.all { it.cells == first.cells } }
        }?.index
    private val name = columns
        .filter { !it.isOfDays && !it.isOfMoney && !it.isOfCurrencies && it.letters > 0 }
        .let { names ->
            names.firstOrNull { named[it.index] == StatementColumn.Description }
                ?: names.maxByOrNull { it.letters }
        }?.index
    private val money = columns.filter { it.isOfMoney }.sortedByDescending { it.decimals }
        .take(MAX_MONEY_COLUMNS)

    /** Columns that may say what amounts are in, other than the currency they'd get anyway. */
    private val currencies = columns
        .filter { it.isOfCurrencies && it.mayBe(StatementColumn.Currency) }
        .filter { column -> column.currencies.any { it != currency } }
        .let { all -> all.filter { it.index in named }.ifEmpty { all } }
        .map { mapOf(it.index to StatementColumn.Currency) }

    /** Its title says so, or nothing. */
    private fun Column.mayBe(column: StatementColumn) = (named[index] ?: column) == column

    fun likely(): ColumnChoice {
        val found = listOfNotNull(
            day?.let { it to StatementColumn.Date },
            name?.let { it to StatementColumn.Description }
        )
        val kind = if (isCard) StatementKind.Card else StatementKind.Bank
        return ColumnChoice(withNamed(found.toMap()), kind, isAsking = true)
    }

    /** The columns the numbers agree with, null when they agree with none or with different ones. */
    fun proven(usual: ParsedStatement?): ColumnChoice? {
        if (day == null || name == null) return null
        val base = mapOf(day to StatementColumn.Date, name to StatementColumn.Description)

        fun read(tried: List<ColumnMap>, kind: StatementKind) = tried.mapNotNull { found ->
            checkActive()
            facts.parse(today, currency, kind, base + found)
                ?.takeIf { it.isProven() && it.isNoLessThan(usual) }
                ?.let { Proven(found, kind, it) }
        }

        fun readInCurrency(tried: List<ColumnMap>, kind: StatementKind): List<Proven> {
            val marked = read(currencies.flatMap { mark -> tried.map { it + mark } }, kind)
            // Beside a card's price it may be the price's own, so both ways have to agree.
            val isClear =
                currencies.size == 1 && (kind == StatementKind.Bank || money.size == 1)
            return if (isClear && marked.isNotEmpty()) marked else marked + read(tried, kind)
        }
        // Balances prove more than a single total does.
        val proven = readInCurrency(accounts(), StatementKind.Bank)
            .ifEmpty { if (mayBeCard) readInCurrency(cards(), StatementKind.Card) else emptyList() }
        val best = proven.maxWithOrNull(
            compareBy(
                { it.read },
                { way -> way.found.count { named[it.key] == it.value } },
                { -it.found.size }
            )
        ) ?: return null
        val isSure = proven.all { it.moves == best.moves || it.isPartOf(best) }
        return ColumnChoice(withNamed(base + best.found), best.kind).takeIf { isSure }
    }

    /**
     * An account's deposits alone follow its balances too, when all else is before or after them. A
     * card's fewer amounts are another column's, such as when nothing was charged for a purchase.
     */
    private fun Proven.isPartOf(whole: Proven): Boolean =
        kind == StatementKind.Bank && read < whole.read && whole.moves.containsAll(moves)

    private fun ParsedStatement.isProven(): Boolean {
        val compared = if (kind == StatementKind.Bank) {
            rows.count { it.balance != null }
        } else {
            rows.size
        }
        // An account's list may have a total too, where a minus means the opposite.
        val isKindSure = kind == StatementKind.Bank || isCard || signExample == null
        return sums == SumCheck.AddsUp && compared >= MIN_PROVEN_ROWS && isKindSure &&
            unread.size * ROWS_PER_UNREAD <= rows.size
    }

    private fun ParsedStatement.isNoLessThan(usual: ParsedStatement?): Boolean =
        usual == null || (rows.size >= usual.rows.size && unread.size <= usual.unread.size)

    private fun accounts(): List<ColumnMap> = money.map { it.index }.let { money ->
        money.flatMap { balance ->
            val others = money - balance
            val moved = others.map { mapOf(it to StatementColumn.Amount) } +
                (others + null).flatMap { debit ->
                    (others + null).filter { it != debit }.map { credit ->
                        listOfNotNull(
                            debit?.let { it to StatementColumn.Debit },
                            credit?.let { it to StatementColumn.Credit }
                        ).toMap()
                    }
                }
            moved.map { it + (balance to StatementColumn.Balance) }
        }
    }

    /** With a minus on some, only the user can say whether it's a purchase or money back. */
    private fun cards(): List<ColumnMap> = money.map { column ->
        val isSigned = column.hasMinus && named[column.index] != StatementColumn.Charged
        mapOf(column.index to if (isSigned) StatementColumn.Amount else StatementColumn.Charged)
    }

    /** Adds what titles say of the other columns, except what may contradict the numbers. */
    private fun withNamed(found: ColumnMap): ColumnMap = found + named.filter { [index, column] ->
        index !in found && column !in found.values &&
            (column !in MONEY_COLUMNS || found.values.none { it in MONEY_COLUMNS })
    }
}
