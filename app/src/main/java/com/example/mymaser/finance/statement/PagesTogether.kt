package com.example.mymaser.finance.statement

import com.example.mymaser.document.PdfCell
import com.example.mymaser.document.UNREADABLE_CELL
import com.example.mymaser.document.cellOf
import com.example.mymaser.document.words
import kotlin.math.abs

/**
 * Photos of pages, whose columns are where they are on the first page of their frame. Titles are
 * only over the rows of their own frame.
 */
internal class PagesTogether(
    val cells: List<PdfCell>,
    /** For each page, the first of those whose columns are surely where its own are. */
    val frames: Map<Int, Int>
)

/** The columns of a page or of a whole frame, by what's in its rows with a day. */
private class PageColumns(
    /** Of a row with as many days as most have. */
    val days: List<ValueColumn>,
    /** How wide a day is, by how many characters it's printed with. */
    val dayWidths: Map<Int, Float>,
    val values: List<ValueColumn>,
    /** Where titles may be: words beside each other in rows without a day. */
    val titles: List<ValueColumn>
)

/** A row of titles has at least so many. */
private const val MIN_TITLES = 3

/** Where the values of a column begin and end, as most of them do. */
private class ValueColumn(val left: Float, val right: Float) {
    fun moved(move: Move) = ValueColumn(move.of(left), move.of(right))

    /** Values may be in line at either end. */
    fun distanceTo(other: ValueColumn): Float =
        minOf(abs(left - other.left), abs(right - other.right))

    fun isOver(other: ValueColumn) = left <= other.right && other.left <= right
}

/** What takes a place across one page to the same place on another. */
private class Move(val scale: Float, val shift: Float) {
    fun of(place: Float) = place * scale + shift
}

/** In points: how far off a column may be, and by how much more for each point from the days. */
private const val COLUMN_OFF = 4f
private const val OFF_BY_DISTANCE = 0.04f

/** The same print can't look larger or smaller than this on another page. */
private val SCALES = 0.8f..1.25f

/**
 * [cells] of photos, with each page moved to where the columns of an earlier one are. Nothing else
 * tells where a page is within its photo, and each is taken from another distance. The days and at
 * least one column of values have to agree, or the page is by itself.
 */
internal fun together(cells: List<PdfCell>): PagesTogether {
    // What's on the pages of each frame, those that go on last at the end.
    val seen = mutableListOf<Pair<Int, List<PdfCell>>>()
    val frames = mutableMapOf<Int, Int>()
    val moved = cells.groupBy { it.page }.toSortedMap().flatMap { [page, own] ->
        val columns = columnsOf(own)
        val [before, move] = seen.asReversed().firstNotNullOfOrNull { frame ->
            columns.moveTo(columnsOf(frame.second))?.let { frame to it }
        } ?: (null to null)
        val there = if (move == null) own else own.map { it.moved(move) }
        val first = before?.first ?: page
        frames[page] = first
        seen -= setOfNotNull(before)
        seen += first to before?.second.orEmpty() + there
        there
    }
    return PagesTogether(moved, frames)
}

private fun PdfCell.moved(move: Move) = copy(
    left = move.of(left),
    right = move.of(right),
    glyphs = glyphs.map { it.copy(x = move.of(it.x), width = it.width * move.scale) }
)

private fun columnsOf(cells: List<PdfCell>): PageColumns {
    val [lines, others] = printedLines(cells).map { line ->
        line to line.flatMap { it.words().map(::cellOf) }.filter { isDay(it.text) }
    }.partition { [_, days] -> days.isNotEmpty() }
    val usual = lines.groupingBy { it.second.size }.eachCount().maxByOrNull { it.value }?.key ?: 0
    val days = lines.map { it.second }.filter { it.size == usual }
    val values = lines.flatMap { [line, _] -> line.filter { it.isValueAlone() } }
    return PageColumns(
        days = List(usual) { index -> columnOf(days.map { it[index] }) },
        dayWidths = days.flatten().groupBy { it.text.length }
            .mapValues { [_, same] -> same.map { it.right - it.left }.median() },
        values = apart(values).map(::columnOf),
        titles = others.map { it.first }.filter { it.size >= MIN_TITLES }.flatten()
            .filter { cell -> cell.text.none(Char::isDigit) }.map { columnOf(listOf(it)) }
    )
}

private fun PdfCell.isValueAlone(): Boolean = !isDay(text) &&
    text.none(Char::isLetter) && text.any { it.isDigit() || it in UNREADABLE_CELL }

/** Cells with others over or under them, a group for each column. */
internal fun apart(cells: List<PdfCell>, gap: Float = 0f): List<List<PdfCell>> {
    val groups = mutableListOf<MutableList<PdfCell>>()
    var end = Float.NEGATIVE_INFINITY
    cells.sortedBy { it.left }.forEach { cell ->
        if (cell.left > end + gap) groups += mutableListOf<PdfCell>()
        groups.last() += cell
        end = maxOf(end, cell.right)
    }
    return groups
}

private fun columnOf(cells: List<PdfCell>) =
    ValueColumn(cells.map { it.left }.median(), cells.map { it.right }.median())

private fun List<Float>.median(): Float = sorted()[size / 2]

/** What takes this page's columns to those of [before]; null when that isn't sure. */
private fun PageColumns.moveTo(before: PageColumns): Move? {
    if (days.isEmpty() || days.size != before.days.size) return null
    val length = dayWidths.keys.filter { it in before.dayWidths }.maxOrNull() ?: return null
    val scale = before.dayWidths.getValue(length) / dayWidths.getValue(length)
    if (scale !in SCALES) return null
    val anchor = days.last().right
    val there = before.days.last().right
    val rough = Move(scale, there - anchor * scale)

    fun mostOff(column: ValueColumn) = COLUMN_OFF + OFF_BY_DISTANCE * abs(column.right - there)

    /** Which columns are the same once this page is moved; null when that isn't sure. */
    fun matches(move: Move): List<Pair<ValueColumn, ValueColumn?>>? {
        val areDaysOff = days.zip(before.days).dropLast(1).any { [own, other] ->
            val column = own.moved(move)
            other.distanceTo(column) > mostOff(column)
        }
        if (areDaysOff) return null
        val pairs = values.map { own ->
            val column = own.moved(move)
            val near = before.values.filter { it.distanceTo(column) <= 2 * mostOff(column) }
            // Two that it may be, or one that's neither near nor far.
            if (near.size > 1 || near.any { it.distanceTo(column) > mostOff(column) }) return null
            // It may be a column with nothing in it before, and then there's a title for it.
            if (near.isEmpty() && before.titles.none { it.isOver(column) }) return null
            own to near.singleOrNull()
        }
        // Two columns can't both be the same one.
        val found = pairs.mapNotNull { it.second }
        return pairs.takeIf { found.distinct().size == found.size }
    }
    val pairs = matches(rough) ?: return null
    val same = pairs.filter { it.second != null }
    if (same.isEmpty()) return null
    // The farther it is from the days, the better a column tells how much larger the page is.
    val [own, other] = same.maxBy { abs(it.first.right - anchor) }
    val exact = other?.let {
        listOf(ValueColumn::left, ValueColumn::right)
            .map { side -> (side(it) - there) / (side(own) - anchor) }
            .minBy { abs(it - scale) }
    } ?: scale
    // By one column alone, others may be farther off than they were, or near another one.
    return Move(exact, there - anchor * exact).takeIf { exact in SCALES && matches(it) == pairs }
}
