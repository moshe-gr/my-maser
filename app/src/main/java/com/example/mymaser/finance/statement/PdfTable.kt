package com.example.mymaser.finance.statement

import com.example.mymaser.ai.PdfCell
import kotlin.math.abs

/** Lines of a PDF, each its cells from left to right. */
private fun linesOf(cells: List<PdfCell>): List<List<PdfCell>> {
    val lines = mutableListOf<MutableList<PdfCell>>()
    cells.forEach { cell ->
        val line = lines.lastOrNull()?.takeIf { it.first().isOnLineOf(cell) }
        if (line == null) lines += mutableListOf(cell) else line += cell
    }
    return lines
}

private fun List<PdfCell>.texts(): List<String> = map { it.text }

/**
 * The rows of a PDF with every value under its own title. A PDF has no columns, only text at places,
 * and leaves nothing where a cell is empty, so each value goes to the title it's printed under.
 */
internal fun pdfTable(cells: List<PdfCell>): StatementTable {
    val lines = linesOf(cells)
    val texts = StatementTable(lines.map { it.texts() })
    val likely =
        texts.likelyTitles().takeIf { lines.none { line -> headerIn(line.texts()) != null } }
    var titles: List<PdfCell>? = null
    val rows = lines.take(MAX_ROWS + 1).map { line ->
        val own = line.texts()
        val isTitles = headerIn(own) != null || (likely != null && own == likely)
        if (isTitles) titles = line
        val under = titles
        if (isTitles || under == null) own else line.placedUnder(under)
    }
    return StatementTable(rows)
}

private fun List<PdfCell>.placedUnder(titles: List<PdfCell>): List<String> {
    // A section's name or a remark across the page belongs to no column.
    if (size == 1 && !isPrintedAmount(single().text)) return texts()
    val row = MutableList(titles.size) { "" }
    forEach { cell ->
        val index = titles.indices.minWith(
            compareBy({ titles[it].distanceTo(cell) }, { abs(titles[it].center - cell.center) })
        )
        // Cells come left to right, and Hebrew is read the other way.
        val parts = listOf(row[index], cell.text).filter { it.isNotEmpty() }
        val isHebrew = parts.any { part -> part.any { it in 'א'..'ת' } }
        row[index] = (if (isHebrew) parts.asReversed() else parts).joinToString(" ")
    }
    return row
}

/** How far apart the two are printed across the page; 0 when one is over the other. */
private fun PdfCell.distanceTo(other: PdfCell): Float =
    maxOf(0f, other.left - right, left - other.right)
