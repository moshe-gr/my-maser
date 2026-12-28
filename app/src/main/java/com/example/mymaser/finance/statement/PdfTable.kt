package com.example.mymaser.finance.statement

import com.example.mymaser.document.PdfCell
import com.example.mymaser.document.cellOf
import com.example.mymaser.document.words
import kotlin.math.abs

/** Lines of a PDF, each its cells from left to right. */
internal fun printedLines(cells: List<PdfCell>): List<List<PdfCell>> {
    val lines = mutableListOf<MutableList<PdfCell>>()
    cells.forEach { cell ->
        val line = lines.lastOrNull()?.takeIf { it.first().isOnLineOf(cell) }
        if (line == null) lines += mutableListOf(cell) else line += cell
    }
    return lines
}

private fun linesOf(cells: List<PdfCell>): List<List<PdfCell>> =
    printedLines(cells).fold(mutableListOf()) { joined, line ->
        val before = joined.lastOrNull()?.takeIf { it.isSameRowAs(line) }
        if (before != null) joined.removeAt(joined.lastIndex)
        joined += if (before == null) line else (before + line).sortedBy { it.left }
        joined
    }

/** Some software prints one column in smaller letters, a little off the line of the others. */
private const val SAME_ROW = 3f

private fun List<PdfCell>.isSameRowAs(other: List<PdfCell>): Boolean =
    isNear(other, SAME_ROW) && none { cell -> other.any { it.distanceTo(cell) == 0f } }

private fun List<PdfCell>.texts(): List<String> = map { it.text }

private class PdfLine(
    val cells: List<PdfCell>,
    val isTitles: Boolean = false,
    /** Not printed here, see [withTitlesAgain]. */
    val isAgain: Boolean = false
)

/** Farthest a line may be from the one its cells go on from, in points. */
private const val TITLE_PITCH = 18f
private const val NAME_PITCH = 14f
private const val MAX_TITLE_LINES = 3
private const val MAX_NAME_LINES = 4

/** Closer than this, the line above and the one below are equally far. */
private const val SAME_PITCH = 1f

private val NAME_COLUMNS = setOf(StatementColumn.Description, StatementColumn.Details)

/**
 * The rows of a PDF with every value under its own title. A PDF has no columns, only text at places,
 * and leaves nothing where a cell is empty, so each value goes to the title it's printed under.
 *
 * For photos, [frames] tells which pages have their columns at the same places, see [together].
 * Rows that can't be told to be under their own titles stay as they're printed.
 */
internal fun pdfTable(cells: List<PdfCell>, frames: Map<Int, Int>? = null): StatementTable {
    val printed = linesOf(cells)
    // Joining lines must not make a file that's too large look like a whole one.
    if (printed.size > MAX_ROWS) {
        return StatementTable(printed.take(MAX_ROWS + 1).map { it.texts() })
    }
    val titled =
        withTitlesAgain(withLikelyTitles(withJoinedTitles(withSplitTitles(printed))), frames)
    val lines = withJoinedNames(withSplitCells(titled, frames), frames)
    val titles = lines.titles(frames)
    val first = lines.indexOfFirst { it.isTitles }
    val unplaced = if (frames == null || first < 0) {
        emptySet()
    } else {
        val apart = lines.indices.filter { it > first && titles[it] == null }
        apart.toSet() + besideTitles(lines, titles)
    }
    val rows = lines.mapIndexed { index, line ->
        val under = titles[index]
        if (line.isTitles || under == null || index in unplaced) {
            line.cells.texts()
        } else {
            line.cells.placedUnder(under)
        }
    }
    // What's under a table, such as its terms, needs no titles.
    val apart = unplaced.filter { titles[it] == null && mayBeTransaction(rows[it]) }
    return StatementTable(
        rows,
        unplaced = unplaced,
        titlesAgain = titlesAgain(lines, frames),
        pagesApart = apart.map { lines[it].cells.first().page + 1 }.distinct()
    )
}

/**
 * With the titles of a frame once more where it goes on after another one's, as if they were printed
 * there too.
 */
private fun withTitlesAgain(lines: List<PdfLine>, frames: Map<Int, Int>?): List<PdfLine> {
    if (frames == null) return lines
    val titles = mutableMapOf<Int, PdfLine>()
    var shown: Int? = null
    return lines.flatMap { line ->
        val frame = frames.getValue(line.cells.first().page)
        val again = titles[frame].takeIf { frame != shown && !line.isTitles }
        if (line.isTitles) titles[frame] = line
        if (line.isTitles || again != null) shown = frame
        listOfNotNull(again?.let { PdfLine(it.cells, isTitles = true, isAgain = true) }, line)
    }
}

/** For each row of titles that isn't printed there, the place of the one that is. */
private fun titlesAgain(lines: List<PdfLine>, frames: Map<Int, Int>?): Map<Int, Int> {
    val printed = mutableMapOf<Int?, Int>()
    return buildMap {
        lines.forEachIndexed { index, line ->
            val frame = frames?.get(line.cells.first().page)
            if (line.isAgain) put(index, printed.getValue(frame))
            if (line.isTitles && !line.isAgain) printed[frame] = index
        }
    }
}

/** The titles that each line is under; null before any, and where they're of another frame. */
private fun List<PdfLine>.titles(frames: Map<Int, Int>?): List<List<PdfCell>?> {
    fun frameOf(cells: List<PdfCell>) = frames?.get(cells.first().page)

    var titles: List<PdfCell>? = null
    return map { line ->
        if (line.isTitles) titles = line.cells
        titles?.takeIf { frameOf(it) == frameOf(line.cells) }
    }
}

/** In points: amounts this far from each other, or from a title, are of another column. */
private const val COLUMNS_APART = 12f

/**
 * Places of the transactions with an amount that isn't under the title nearest to it: that of its
 * own column may not have been found in the photo, and then it would be taken for another's.
 */
private fun besideTitles(lines: List<PdfLine>, titles: List<List<PdfCell>?>): Set<Int> {
    val amounts = lines.indices
        .filter { !lines[it].isTitles && lines[it].cells.any(PdfCell::isDay) }
        .flatMap { at ->
            val under = titles[at] ?: return@flatMap emptyList()
            lines[at].cells.filter { isPrintedBalance(it.text) }
                .map { Triple(at, it, under[it.titleAmong(under)]) }
        }
    return amounts.groupBy { it.third }.flatMap { [title, own] ->
        val columns = headerIn(titles[own.first().first].orEmpty().texts()).orEmpty()
        val column = columns[titles[own.first().first].orEmpty().indexOf(title)]
        if (column !in AMOUNT_COLUMNS) return@flatMap emptyList()
        val places = own.groupBy({ it.second }, { it.first })
        apart(places.keys.toList(), COLUMNS_APART)
            .filter { cells -> cells.minOf { it.distanceTo(title) } > COLUMNS_APART }
            .flatMap { cells -> cells.flatMap(places::getValue) }
    }.toSet()
}

private fun withLikelyTitles(lines: List<PdfLine>): List<PdfLine> {
    if (lines.any { it.isTitles }) return lines
    // A day right beside a name counts as one too; only lines above the first are looked at.
    val texts = lines.map { line ->
        line.cells.flatMap { cell ->
            val words = cell.words().map(::cellOf)
            if (words.any(PdfCell::isDayAlone)) words.texts() else listOf(cell.text)
        }
    }
    val likely = StatementTable(texts).likelyTitles() ?: return lines
    return lines.map { PdfLine(it.cells, isTitles = it.cells.texts() == likely) }
}

/** A title row is at most so far over the first transaction, and names at least so many columns. */
private const val TITLE_LINES = 4
private const val MIN_TITLE_CELLS = 3

/**
 * Where names are printed right beside the days, so may their titles be. The days tell where one
 * title ends and the other begins.
 */
private fun withSplitTitles(lines: List<List<PdfCell>>): List<List<PdfCell>> {
    val daysOf = lines.map { line ->
        line.flatMap { cell -> cell.words().map { it to cell } }
            .firstNotNullOfOrNull { [word, cell] ->
                cellOf(word).takeIf { it.isDayAlone() }?.let { it to cell }
            }
    }
    val days = daysOf.filterNotNull()
    val glued = days.filter { [day, cell] -> day.text != cell.text }.map { [day, _] -> day }
    if (glued.size * 2 <= days.size) return lines
    val middle = glued.map { it.center }.sorted()[glued.size / 2]
    val column = glued.first { it.center == middle }
    val first = daysOf.indexOfFirst { it != null && it.first.distanceTo(column) == 0f }
    return lines.mapIndexed { index, line ->
        val mayBeTitles = index in first - TITLE_LINES until first &&
            line.size >= MIN_TITLE_CELLS && line.none(PdfCell::isValue)
        if (mayBeTitles) line.flatMap { it.splitAround(column) } else line
    }
}

/** This title apart from the one over [column], when it holds both. */
private fun PdfCell.splitAround(column: PdfCell): List<PdfCell> {
    if (columnOf(text) != null) return listOf(this)
    val words = words()
    val isOver = words.map { cellOf(it).distanceTo(column) == 0f }
    val from = isOver.indexOf(true)
    if (from < 0) return listOf(this)
    val to = isOver.lastIndexOf(true) + 1
    return listOf(words.take(from), words.subList(from, to), words.drop(to))
        .filter { it.isNotEmpty() }.map { cellOf(it.flatten()) }
}

/** The day and the name of a transaction may be printed too close to tell they're two cells. */
private fun withSplitCells(lines: List<PdfLine>, frames: Map<Int, Int>?): List<PdfLine> {
    val titles = lines.titles(frames)
    var columns: ColumnMap = emptyMap()
    return lines.mapIndexed { index, line ->
        val under = titles[index].orEmpty()
        if (line.isTitles) columns = headerIn(under.texts()).orEmpty()
        if (line.isTitles || under.isEmpty()) {
            line
        } else {
            PdfLine(line.cells.flatMap { it.split(under, columns) })
        }
    }
}

private val DATE_COLUMNS = setOf(StatementColumn.Date, StatementColumn.ChargeDate)

/** An amount may have its currency apart from it. */
private const val MAX_VALUE_WORDS = 2

/** A mark beside the day, such as the number of a remark. */
private val MARK = Regex("\\d{1,2}")

/** Takes a day or an amount out of a longer text when it's under a title of its own. */
private fun PdfCell.split(titles: List<PdfCell>, columns: ColumnMap): List<PdfCell> {
    if (text.none(Char::isDigit)) return listOf(this)
    val words = words()
    if (words.size < 2 || isValue()) return listOf(this)
    for (count in MAX_VALUE_WORDS downTo 1) {
        for (from in 0..words.size - count) {
            val value = cellOf(words.subList(from, from + count).flatten())
            val index = value.titleAmong(titles)
            val column = columns[index]
            // Without known titles, it's enough that the two are under different ones.
            val isDay = (columns.isEmpty() || column in DATE_COLUMNS) && value.isDayAlone()
            val isAmount = column !in DATE_COLUMNS && column !in NAME_COLUMNS &&
                isPrintedAmount(value.text)
            if (!isDay && !isAmount) continue
            val rest = listOf(words.take(from), words.drop(from + count))
                .filter { it.isNotEmpty() }.map { cellOf(it.flatten()) }
                .filterNot { isDay && MARK.matches(it.text) }
            if (rest.any { it.titleAmong(titles) == index }) continue
            return (rest.flatMap { it.split(titles, columns) } + value).sortedBy { it.left }
        }
    }
    return listOf(this)
}

/** Title rows as one line each, also when narrow columns break their titles over a few. */
private fun withJoinedTitles(lines: List<List<PdfCell>>): List<PdfLine> = buildList {
    var at = 0
    while (at < lines.size) {
        val count = titleLinesAt(lines, at)
        val titles = lines.subList(at, at + maxOf(count, 1))
        add(PdfLine(if (count > 1) joinedTitles(titles) else titles.single(), count > 0))
        at += titles.size
    }
}

/** How many lines from [at] on make up a title row, 0 when it doesn't start there. */
private fun titleLinesAt(lines: List<List<PdfCell>>, at: Int): Int {
    fun columns(from: Int, count: Int) =
        headerIn(joinedTitles(lines.subList(from, from + count)).texts())?.values?.toSet().orEmpty()

    var most = 1
    while (most < MAX_TITLE_LINES && at + most < lines.size &&
        lines[at + most].isNear(lines[at + most - 1], TITLE_PITCH) &&
        listOf(lines[at + most - 1], lines[at + most]).none { line -> line.any(PdfCell::isValue) }
    ) {
        most++
    }
    // Joined only when that tells more than any part of it, as a section's name may be over them.
    val joined = (most downTo 2).firstOrNull { count ->
        val all = columns(at, count)
        all.isNotEmpty() && (1 until count).all { size ->
            (0..count - size).all { skipped ->
                val part = columns(at + skipped, size)
                all.size > part.size || (all.size == part.size && all != part)
            }
        }
    }
    return joined ?: if (columns(at, 1).isNotEmpty()) 1 else 0
}

/** Each title with what's printed right below it. */
private fun joinedTitles(lines: List<List<PdfCell>>): List<PdfCell> =
    lines.drop(1).fold(lines.first()) { titles, line ->
        line.fold(titles) { joined, cell ->
            val over = joined.filter { it.distanceTo(cell) == 0f }
            joined - over.toSet() + over.fold(cell) { below, title -> title.joinedWith(below) }
        }
    }.sortedBy { it.left }

/** Some banks leave the day out when it's the one above, so what moved tells a transaction too. */
private fun PdfLine.isTransaction(titles: List<PdfCell>): Boolean {
    if (cells.any(PdfCell::isDay)) return true
    val amounts = cells.filter { isPrintedAmount(it.text) }
    if (amounts.isEmpty() || cells.any { isSectionText(it.text) }) return false
    val columns = headerIn(titles.texts()) ?: return true
    return amounts.any { columns[it.titleAmong(titles)] in MONEY_COLUMNS }
}

/** Every transaction with the lines its name takes above and below the one its day is on. */
private fun withJoinedNames(lines: List<PdfLine>, frames: Map<Int, Int>?): List<PdfLine> {
    val under = lines.titles(frames)

    val isTransaction = lines.mapIndexed { at, line ->
        val shown = under[at]
        shown != null && !line.isTitles && line.isTransaction(shown)
    }
    val isPartOfName = lines.mapIndexed { at, line ->
        under[at] != null && !line.isTitles && !isTransaction[at] &&
            lines.getOrNull(at + 1)?.isTitles != true &&
            line.cells.none { it.isValue() || isSectionText(it.text) }
    }

    /** How far the next line is; null when the two can't be of the same transaction. */
    fun gapAfter(at: Int): Float? {
        val both = listOf(at, at + 1)
        if (both.any { it !in lines.indices }) return null
        if (both.any { !isTransaction[it] && !isPartOfName[it] }) return null
        val [line, next] = both.map { lines[it].cells }
        return abs(line.first().y - next.first().y).takeIf { line.isNear(next, NAME_PITCH) }
    }

    val parts = mutableMapOf<Int, List<Int>>()

    /** A transaction's name takes a few lines, so more than that are something else. */
    fun addParts(transaction: Int, own: List<Int>) {
        if (own.size <= MAX_NAME_LINES) parts[transaction] = parts[transaction].orEmpty() + own
    }

    // Lines one after another between two transactions are parted where the space is widest.
    var start = 0
    while (start < lines.size) {
        var end = start + 1
        if (isPartOfName[start]) {
            while (end < lines.size && isPartOfName[end] && gapAfter(end - 1) != null) end++
            val run = (start until end).toList()
            val gaps = (start - 1 until end).map(::gapAfter)
            val widest = gaps.maxOf { it ?: 0f }
            val isUnderOne = gaps.first() != null
            val isOverOne = gaps.last() != null
            val above = when {
                !isUnderOne -> 0
                !isOverOne -> run.size
                else -> gaps.indexOfLast { it != null && it >= widest - SAME_PITCH }
            }
            if (isUnderOne) addParts(start - 1, run.take(above))
            if (isOverOne) addParts(end, run.drop(above))
        }
        start = end
    }
    val joined = mutableSetOf<Int>()
    val whole = lines.mapIndexed { index, line ->
        val shown = under[index]
        val own = parts[index]
        if (shown == null || own == null) return@mapIndexed line
        val [above, below] = own.partition { it < index }
        var cells = line.cells
        // From the closest line outward; past one that doesn't fit, the others don't either.
        listOf(above.asReversed(), below).forEach { side ->
            side.asSequence()
                .map { part ->
                    part to cells.withPartOfName(lines[part].cells, shown, isAbove = part < index)
                }
                .takeWhile { [_, more] -> more != null }
                .forEach { [part, more] ->
                    cells = more.orEmpty()
                    joined += part
                }
        }
        PdfLine(cells)
    }
    return whole.filterIndexed { index, _ -> index !in joined }
}

/** This transaction with [part] of its name, null when some of it is under another column. */
private fun List<PdfCell>.withPartOfName(
    part: List<PdfCell>,
    titles: List<PdfCell>,
    isAbove: Boolean
): List<PdfCell>? {
    val columns = headerIn(titles.texts())
    val cells = part.groupBy { it.titleAmong(titles) }
        .map { [index, beside] -> index to beside.inOneCell() }
    return cells.fold(this) { row, [index, cell] ->
        val column = columns?.get(index)
        val beside = row.filter { it.titleAmong(titles) == index }
        val isName = column in NAME_COLUMNS ||
            (column == null && beside.isNotEmpty() && beside.none(PdfCell::isValue))
        if (!isName) return null
        if (beside.isEmpty()) return@fold row + cell
        val own = beside.inOneCell()
        val lines = if (isAbove) listOf(cell, own) else listOf(own, cell)
        row - beside.toSet() + own.copy(text = lines.texts().joinToString(" "))
    }.sortedBy { it.left }
}

/**
 * Cells of one line, from left to right, under the same title. It takes the place of one of them, as
 * a wider one may be closer to another title.
 */
private fun List<PdfCell>.inOneCell(): PdfCell =
    first().copy(text = texts().reduce(::inReadingOrder))

/** The text of a cell that starts with a day may go on with a name. */
private fun PdfCell.isDay(): Boolean = isDay(text)

private fun PdfCell.isDayAlone(): Boolean = ' ' !in text && isDay()

private fun PdfCell.isValue(): Boolean = isDayAlone() || isPrintedAmount(text)

private fun PdfCell.joinedWith(below: PdfCell): PdfCell = copy(
    left = minOf(left, below.left),
    right = maxOf(right, below.right),
    text = "$text ${below.text}"
)

private fun List<PdfCell>.isNear(other: List<PdfCell>, pitch: Float): Boolean =
    first().page == other.first().page && abs(first().y - other.first().y) <= pitch

private fun List<PdfCell>.placedUnder(titles: List<PdfCell>): List<String> {
    // A section's name or a remark across the page belongs to no column.
    if (size == 1 && !isPrintedAmount(single().text)) return texts()
    val row = MutableList(titles.size) { "" }
    forEach { cell ->
        val index = cell.titleAmong(titles)
        row[index] = if (row[index].isEmpty()) cell.text else inReadingOrder(row[index], cell.text)
    }
    return row
}

/** Cells come left to right, and Hebrew is read the other way. */
private fun inReadingOrder(left: String, right: String): String {
    val isHebrew = (left + right).any { it in 'א'..'ת' }
    return if (isHebrew) "$right $left" else "$left $right"
}

/** Which of [titles] this is printed under. */
private fun PdfCell.titleAmong(titles: List<PdfCell>): Int = titles.indices.minWith(
    compareBy(
        { titles[it].distanceTo(this) },
        { titles[it].misalignmentWith(this) },
        { abs(titles[it].center - center) }
    )
)

/** A long name reaches under the next title too, but starts, ends or is centered with its own. */
private fun PdfCell.misalignmentWith(other: PdfCell): Float =
    minOf(abs(left - other.left), abs(right - other.right), abs(center - other.center))

/** How far apart the two are printed across the page; 0 when one is over the other. */
private fun PdfCell.distanceTo(other: PdfCell): Float =
    maxOf(0f, other.left - right, left - other.right)
