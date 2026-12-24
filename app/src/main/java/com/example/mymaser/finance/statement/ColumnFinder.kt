package com.example.mymaser.finance.statement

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

/**
 * How to read [table]: by the columns the user pointed out before, [known], or by its titles. When
 * neither works out, its own numbers may tell: only the right columns make every balance follow
 * from the one before, or add up to the printed total. So a bank the app never saw can be read.
 */
fun chooseColumns(
    table: StatementTable,
    today: LocalDate,
    currency: String,
    known: ColumnMap? = null,
    knownKind: StatementKind? = null
): ColumnChoice {
    val usual = parseStatement(table, today, currency, knownKind, known)
    val isRight = usual != null && usual.rows.isNotEmpty() && !usual.isMostlyUnread &&
        usual.sums !is SumCheck.Off
    if (isRight) return ColumnChoice(known, knownKind)
    val finder = ColumnFinder(table.copy(rows = table.rows.take(TRIED_ROWS)))
    return finder.proven(today, currency)
        ?: if (usual != null) ColumnChoice(known, knownKind) else finder.likely()
}

private class ColumnFinder(private val table: StatementTable) {
    private class Column(val index: Int, cells: List<String>) {
        private val filled = cells.map { it.visible() }.filter { it.isNotEmpty() }
        val days = filled.count(::isDay)
        val letters = filled.sumOf { it.count(Char::isLetter) }
        val decimals = filled.count { !isDay(it) && isPrintedBalance(it) }
        val isOfDays = days > 0 && isMost(days)
        val isOfMoney = filled.isNotEmpty() && !isOfDays &&
            isMost(filled.count { !isDay(it) && parseBalance(it) != null })

        private fun isMost(count: Int) = count * MOST_OF >= filled.size * MOST
    }

    private val titles = table.titles().orEmpty()

    /** What the titles do say, though it isn't enough. */
    private val named: ColumnMap = buildMap {
        titles.forEachIndexed { index, title ->
            columnOf(title)?.takeIf { it !in values }?.let { put(index, it) }
        }
    }
    private val columns = run {
        val rows = table.rows.drop(maxOf(table.firstDatedRow(), 0))
            .filter { row -> row.any { isPrintedAmount(it) || isDay(it) } }
        List(table.width) { index -> Column(index, rows.map { it.getOrNull(index).orEmpty() }) }
    }
    private val day = columns.filter { it.isOfDays }.bestFor(StatementColumn.Date) { it.days }
    private val name = columns.filter { !it.isOfDays && !it.isOfMoney && it.letters > 0 }
        .bestFor(StatementColumn.Description) { it.letters }
    private val money = columns.filter { it.isOfMoney }.sortedByDescending { it.decimals }
        .take(MAX_MONEY_COLUMNS).map { it.index }

    private fun List<Column>.bestFor(column: StatementColumn, count: (Column) -> Int): Int? =
        firstOrNull { named[it.index] == column }?.index ?: maxByOrNull(count)?.index

    fun likely(): ColumnChoice {
        val found = listOfNotNull(
            day?.let { it to StatementColumn.Date },
            name?.let { it to StatementColumn.Description }
        )
        return ColumnChoice(withNamed(found.toMap()), StatementKind.Bank, isAsking = true)
    }

    fun proven(today: LocalDate, currency: String): ColumnChoice? {
        if (day == null || name == null) return null
        val base = mapOf(day to StatementColumn.Date, name to StatementColumn.Description)
        val tried = accounts().map { it to StatementKind.Bank } +
            cards().map { it to StatementKind.Card }
        return tried
            .mapNotNull { [found, kind] ->
                val parsed = parseStatement(table, today, currency, kind, base + found)
                parsed?.takeIf { it.isProven() }?.let { Triple(found, kind, it) }
            }
            .maxWithOrNull(
                compareBy(
                    { [_, _, parsed] -> parsed.rows.size - parsed.unread.size },
                    { [found, _, _] -> found.count { named[it.key] == it.value } },
                    { [found, _, _] -> -found.size }
                )
            )
            ?.let { [found, kind, _] -> ColumnChoice(withNamed(base + found), kind) }
    }

    private fun ParsedStatement.isProven(): Boolean {
        val compared = if (kind == StatementKind.Bank) {
            rows.count { it.balance != null }
        } else {
            rows.size
        }
        return sums == SumCheck.AddsUp && compared >= MIN_PROVEN_ROWS &&
            unread.size * ROWS_PER_UNREAD <= rows.size
    }

    private fun accounts(): List<ColumnMap> = money.flatMap { balance ->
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

    private fun cards(): List<ColumnMap> = money.map { mapOf(it to StatementColumn.Charged) }

    /** Adds what titles say of the other columns, except what may contradict the numbers. */
    private fun withNamed(found: ColumnMap): ColumnMap = found + named.filter { [index, column] ->
        index !in found && column !in found.values &&
            (column !in MONEY_COLUMNS || found.values.none { it in MONEY_COLUMNS })
    }
}
