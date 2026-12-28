package com.example.mymaser.document.ocr

import com.example.mymaser.document.PdfGlyph
import com.example.mymaser.document.UNREADABLE_CELL
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** A piece of text that was read; the characters' places are on the page, in its pixels. */
internal class ReadPiece(val piece: TextPiece, val characters: List<PlacedCharacter>)

internal data class PlacedCharacter(val text: Char, val x: Float, val y: Float, val sureness: Float)

/**
 * From one letter or digit to the next in small print, in points, which is what the readers of PDFs
 * measure in. How large the paper is can't be told from a photo, so its usual print is taken for
 * that.
 */
private const val LETTER_POINTS = 5.5f

/** Only the longer pieces, by this many times their height, tell how the page is tilted. */
private const val LONG_PIECE = 4f

/** In points: pieces no farther up or down from each other than this are on one line. */
private const val SAME_LINE = 4f

/** In points: a space that parts two words and not two cells, as the readers of PDFs see it. */
private const val SPACE = 2f

/** In points: what's between two words of one text may come out as wide as this. */
private const val WIDEST_SPACE = 8f

/** A digit the reader is less sure of than this isn't taken for read. */
private const val SURE_DIGIT = 0.6f

/** Vowel points, which no statement needs. */
private val POINTS = '\u0591'..'\u05C7'
private const val HYPHEN = '\u05BE'

/** What was read on a page, each character where it would be in a PDF. */
internal fun glyphsOf(page: Int, read: List<ReadPiece>): List<PdfGlyph> {
    val pieces = read.filter { it.characters.isNotEmpty() }
    if (pieces.isEmpty()) return emptyList()
    val tilt = pieces.filter { it.piece.width > LONG_PIECE * it.piece.height }
        .map { it.piece.angle }.sorted().let { it.getOrElse(it.size / 2) { 0f } }

    /** How far right, and how far down, a place is once the page is level. */
    fun right(x: Float, y: Float) = x * cos(tilt) + y * sin(tilt)

    fun down(x: Float, y: Float) = y * cos(tilt) - x * sin(tilt)

    val placed = pieces.map { piece ->
        PlacedPiece(
            y = down(piece.piece.x, piece.piece.y),
            glyphs = piece.characters.filter { it.text !in POINTS || it.text == HYPHEN }
                .map { it.copy(x = right(it.x, it.y)) }.sortedBy { it.x }
        )
    }.filter { it.glyphs.isNotEmpty() }
    val steps = placed.flatMap { it.glyphs.steps() }.sorted()
    val scale = LETTER_POINTS / steps.getOrElse(steps.size / 2) { return emptyList() }
    return linesOf(placed.map { it.scaled(scale) }).flatMap { line ->
        // Each a little higher or lower than the next, though they're on one line.
        val y = line.map { it.y }.average().toFloat()
        line.flatMap { it.glyphs.toGlyphs(page, y) }
    }
}

private class PlacedPiece(val y: Float, val glyphs: List<PlacedCharacter>) {
    val left = glyphs.first().x
    val right = glyphs.last().x

    fun scaled(scale: Float) = PlacedPiece(y * scale, glyphs.map { it.copy(x = it.x * scale) })
}

/** From each character to the next one in the same word. */
private fun List<PlacedCharacter>.steps(): List<Float> = zipWithNext()
    .filter { [one, next] -> !one.text.isWhitespace() && !next.text.isWhitespace() }
    .map { [one, next] -> next.x - one.x }

private fun linesOf(pieces: List<PlacedPiece>): List<List<PlacedPiece>> {
    val lines = mutableListOf<MutableList<PlacedPiece>>()
    pieces.sortedBy { it.y }.forEach { piece ->
        val line = lines.filter { line ->
            abs(line.map { it.y }.average() - piece.y) < SAME_LINE &&
                line.none { it.left <= piece.right && piece.left <= it.right }
        }.minByOrNull { line -> abs(line.map { it.y }.average() - piece.y) }
        if (line == null) lines += mutableListOf(piece) else line += piece
    }
    return lines
}

/**
 * The reader tells only where the middle of each character is, so it's as wide as what's between
 * those beside it in the same word.
 */
private fun List<PlacedCharacter>.toGlyphs(page: Int, y: Float): List<PdfGlyph> {
    val steps = steps().sorted()
    val half = steps.getOrElse(steps.size / 2) { LETTER_POINTS } / 2
    val shown = filterNot { it.text.isWhitespace() }
    val hasSpaceAfter = zipWithNext().filter { [_, next] -> next.text.isWhitespace() }
        .map { [one, _] -> one }.toSet()

    /** Where [one] ends and [next] begins. */
    fun between(one: PlacedCharacter, next: PlacedCharacter): Pair<Float, Float> {
        val middle = (one.x + next.x) / 2
        return when {
            one !in hasSpaceAfter -> middle to middle

            next.x - one.x - 2 * half < WIDEST_SPACE ->
                middle - SPACE / 2 to middle + SPACE / 2

            else -> one.x + half to next.x - half
        }
    }

    val gaps = shown.zipWithNext(::between)
    return shown.mapIndexed { index, character ->
        val left = gaps.getOrNull(index - 1)?.second ?: (character.x - half)
        val right = gaps.getOrNull(index)?.first ?: (character.x + half)
        PdfGlyph(page, left, y, right - left, character.shown())
    }
}

/** A digit that may be another one is worse than none: the parsers know what "?" stands for. */
private fun PlacedCharacter.shown(): String =
    if (text.isDigit() && sureness < SURE_DIGIT) UNREADABLE_CELL else text.toString()
