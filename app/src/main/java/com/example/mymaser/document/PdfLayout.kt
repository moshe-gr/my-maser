package com.example.mymaser.document

import kotlin.math.abs

/** One character of a PDF and where it's printed, in points from the top left of its [page]. */
data class PdfGlyph(val page: Int, val x: Float, val y: Float, val width: Float, val text: String)

/** Text printed together on one line, with a clear gap on both sides, such as a table's cell. */
data class PdfCell(
    val page: Int,
    val left: Float,
    val right: Float,
    val y: Float,
    val text: String,
    val glyphs: List<PdfGlyph> = emptyList()
) {
    val center get() = (left + right) / 2

    fun isOnLineOf(other: PdfCell) = page == other.page && abs(y - other.y) < SAME_LINE
}

private const val SAME_LINE = 1.5f

/** Wider than a space in small print, narrower than what's between two columns. */
private const val CELL_GAP = 5f
private const val WORD_GAP = 1f

/**
 * The cells of a PDF, top to bottom and left to right on each page. A table's own text order mixes
 * up its columns, so documents whose layout is known are read by where things are printed.
 */
internal fun cellsOf(glyphs: List<PdfGlyph>): List<PdfCell> = glyphs
    .filter { glyph -> glyph.text.any { !it.isWhitespace() && it.category != CharCategory.FORMAT } }
    .groupBy { it.page }.toSortedMap().values
    .flatMap { page -> page.lines().flatMap { it.cells() } }

private fun List<PdfGlyph>.lines(): List<List<PdfGlyph>> {
    val lines = mutableListOf<MutableList<PdfGlyph>>()
    sortedBy { it.y }.forEach { glyph ->
        val line = lines.lastOrNull()?.takeIf { glyph.y - it.first().y < SAME_LINE }
        if (line == null) lines += mutableListOf(glyph) else line += glyph
    }
    return lines
}

private fun List<PdfGlyph>.cells(): List<PdfCell> {
    val cells = mutableListOf<MutableList<PdfGlyph>>()
    sortedBy { it.x }.forEach { glyph ->
        val last = cells.lastOrNull()?.last()
        when {
            // In large print a space is wider, though still narrower than a letter.
            last == null ||
                glyph.x - (last.x + last.width) > maxOf(CELL_GAP, last.letter, glyph.letter) ->
                cells += mutableListOf(glyph)

            // Some software prints a letter twice to make it bold.
            last.text == glyph.text && glyph.x - last.x < last.width * 0.3f -> Unit

            else -> cells.last() += glyph
        }
    }
    return cells.map(::cellOf)
}

/** The cell that [glyphs], from left to right, print together. */
internal fun cellOf(glyphs: List<PdfGlyph>) = PdfCell(
    page = glyphs.first().page,
    left = glyphs.first().x,
    right = glyphs.last().x + glyphs.last().width,
    y = glyphs.first().y,
    text = glyphs.asRead(),
    glyphs = glyphs
)

/** The glyphs of each word in the cell, from left to right. */
internal fun PdfCell.words(): List<List<PdfGlyph>> {
    val words = mutableListOf<MutableList<PdfGlyph>>()
    glyphs.forEach { glyph ->
        val last = words.lastOrNull()?.last()
        if (last == null || glyph.isApartFrom(last)) {
            words += mutableListOf(glyph)
        } else {
            words.last() += glyph
        }
    }
    return words
}

/** What couldn't be read may be a whole name, whose width says nothing of how large the print is. */
private val PdfGlyph.letter: Float get() = if (text == UNREAD_GLYPH) 0f else width

private fun PdfGlyph.isApartFrom(before: PdfGlyph) = x - (before.x + before.width) > WORD_GAP

private fun List<PdfGlyph>.asRead(): String {
    val printed = buildString {
        this@asRead.forEachIndexed { index, glyph ->
            val before = this@asRead.getOrNull(index - 1)
            if (before != null && glyph.isApartFrom(before)) append(' ')
            append(glyph.text)
        }
    }
    return (if (printed.any { it in 'א'..'ת' }) printed.rightToLeft() else printed)
        .replace(UNREAD_GLYPH, UNREADABLE_CELL)
}

/**
 * The text of a glyph that's there and couldn't be read off a picture. It shows as [UNREADABLE_CELL],
 * but only once its cell is in reading order: until then it has to go along with the number it's
 * in, which a question mark doesn't. No PDF prints it, as it stands for no character.
 */
internal const val UNREAD_GLYPH = "\uFDD0"

/** Numbers and Latin words, which read left to right inside a Hebrew line too. */
private val LEFT_TO_RIGHT =
    Regex("[0-9A-Za-z$UNREAD_GLYPH]+(?:[.,/:@%'-][0-9A-Za-z$UNREAD_GLYPH]+)*")
private const val BRACKETS = "()[]{}<>"

private fun String.rightToLeft(): String = reversed()
    .map { char ->
        val bracket = BRACKETS.indexOf(char)
        if (bracket < 0) char else BRACKETS[bracket xor 1]
    }
    .joinToString("")
    .replace(LEFT_TO_RIGHT) { it.value.reversed() }
