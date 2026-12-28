package com.example.mymaser.document.ocr

import com.example.mymaser.document.PdfGlyph
import com.example.mymaser.document.UNREAD_GLYPH
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.tan

/** A piece of text that was read; the characters' places are on the page, in its pixels. */
internal data class ReadPiece(
    val piece: TextPiece,
    val characters: List<PlacedCharacter>,
    /** There's something here, and nothing of it can be trusted. */
    val isUnread: Boolean = false,
    /** Not even one character was seen, so that it may have been of digits too. */
    val isBlank: Boolean = false
)

internal data class PlacedCharacter(val text: Char, val x: Float, val y: Float, val sureness: Float)

/**
 * From one letter or digit to the next in small print, in points, which is what the readers of PDFs
 * measure in. How large the paper is can't be told from a photo, so its usual print is taken for
 * that.
 */
private const val LETTER_POINTS = 5.5f

/** In points: pieces no farther up or down from each other than this are on one line. */
private const val SAME_LINE = 4f

/** In points: pieces no farther than this are surely on one, whatever else is near. */
private const val SURE_LINE = 1.5f

/** Two pieces have to be so many times nearer to one line than to the next row. */
private const val TIMES_NEARER = 3f

/** In points: how near texts have to be to tell of the slope at a place, and how surely they do. */
private const val NEAR = 60.0
private const val NEAR_ASIDE = 100.0
private const val USUAL_WIDTH = 40.0

/** In points: lines closer than this would be taken for one by the readers of PDFs. */
private const val LINES_APART = 3.2f

/** In points: a space that parts two words and not two cells, as the readers of PDFs see it. */
private const val SPACE = 2f

/** In points: what's between two words of one text may come out as wide as this. */
private const val WIDEST_SPACE = 8f

/**
 * From this many letters' room on between two characters: if one is a digit, something was missed
 * between them; letters are of two words; and both are in two cells.
 */
private const val MISSED = 1.55f
private const val TWO_WORDS = 2f
private const val TWO_CELLS = 4f

/**
 * Fewer steps between letters than [MIN_STEPS] don't tell how wide a piece's letters are, and out
 * of fewer than [MANY_STEPS] a wide one may be where something was missed. No letters are more than
 * [WIDE_LETTER] times as wide as they usually are at their height.
 */
private const val MIN_STEPS = 3
private const val MANY_STEPS = 8
private const val WIDE_LETTER = 1.25f

/** A digit the reader is less sure of than this isn't taken for read, nor a mark beside one. */
private const val SURE_DIGIT = 0.6f

/** Print as wide as this much of what's on the page may be a row whose cells are close together. */
private const val ROW_SHARE = 0.5f

/** What makes another amount or day of the digits beside it, or one in another currency. */
private const val NUMBER_MARKS = ".,+-−–/()₪$€£"

/** What tells beside a balance whether it's owed. */
private val BALANCE_WORDS = setOf("ח", "חובה", "חחובה", "ז", "זכות", "זזכות")

/** Vowel points, which no statement needs. */
private val POINTS = '\u0591'..'\u05C7'
private const val HYPHEN = '\u05BE'

/** Curly quotes, as those who read statements know only straight ones and the Hebrew ones. */
private val QUOTES =
    mapOf('“' to '"', '”' to '"', '„' to '"', '‘' to '\'', '’' to '\'', '‚' to '\'')

/** What was read on a page, each character where it would be in a PDF. */
internal fun glyphsOf(page: Int, read: List<ReadPiece>): List<PdfGlyph> {
    val pieces = read.mapNotNull { it.cleaned() }
    val known = pieces.filterNot { it.isUnread }
    val steps = known.flatMap { it.characters.steps() }.sorted()
    val scale = LETTER_POINTS / steps.getOrElse(steps.size / 2) { return emptyList() }
    val height = known.map { it.piece.height }.sorted()[known.size / 2]
    val middle = known.middleOf { it.x } * scale
    val center = known.middleOf { it.y } * scale

    fun slanted(piece: TextPiece) = Slanted(
        piece.x * scale - middle,
        piece.y * scale - center,
        piece.width * scale,
        tan(piece.angle)
    )
    val level = levelOf(known.map { slanted(it.piece) })
    val tilt = atan(level.curve.slope).toFloat()

    /** Once the page's lines are level: how far right a place is, and how far down. */
    fun right(x: Float, y: Float) = (x * cos(tilt) + y * sin(tilt)) * scale - middle

    fun down(x: Float, y: Float) = (y * cos(tilt) - x * sin(tilt)) * scale - center
    val columns = columnsOf(
        known.filter { one -> one.characters.any { it.text.isDigit() } }.mapNotNull { one ->
            val places = one.characters.map { right(it.x, it.y) }
            PlacedNumber(
                places.first(),
                places.last(),
                down(one.piece.x, one.piece.y),
                character = (places.last() - places.first()) / maxOf(places.size - 1, 1)
            ).takeIf { places.size >= MIN_STEPS }
        }
    )

    /** The same once its columns are too. */
    fun across(x: Float, y: Float) = columns.heightOf(down(x, y), right(x, y)) + middle

    val placed = pieces.map { one ->
        val [x, y, width, slope] = slanted(one.piece)
        val below = level.heightOf(x, y)
        val at = across(one.piece.x, one.piece.y)
        val size = 1 + columns.twist.toFloat() * down(one.piece.x, one.piece.y)
        val characters = one.characters.map { it.copy(x = across(it.x, it.y)) }
        PlacedPiece(
            y = below * cos(tilt) + center,
            left = characters.firstOrNull()?.x ?: (at - width / size / 2),
            right = characters.lastOrNull()?.x ?: (at + width / size / 2),
            lean = slope - level.slopeAt(x, below),
            step = LETTER_POINTS * one.piece.height / height / size,
            characters = characters,
            isBlank = one.isBlank
        )
    }
    val pageWidth = placed.maxOf { it.right } - placed.minOf { it.left }
    // A stain by itself is no text, but what may be a whole row that couldn't be read is told of.
    val lines = linesOf(placed)
        .filter { line -> line.size > 1 || line.any { !it.isUnread || it.isRow(pageWidth) } }
        .map { line -> line.sortedBy { it.left } }
    var above = Float.NEGATIVE_INFINITY
    // Each piece is a little higher or lower than the next, though they're on one line.
    return lines.map { line -> line to line.map { it.y }.average().toFloat() }
        .sortedBy { it.second }
        .flatMap { [line, down] ->
            val y = maxOf(down, above + LINES_APART).also { above = it }
            val others = lines.filter { it !== line }.flatten()
            val isSure = line.zipWithNext().all { [one, next] -> areOnOneLine(one, next, others) }
            line.flatMap {
                when {
                    !it.isUnread -> it.glyphs(page, y, isSure)
                    line.size == 1 -> it.unreadEnds(page, y)
                    else -> listOf(it.unread(page, y))
                }
            }
        }
}

private fun List<ReadPiece>.middleOf(place: (TextPiece) -> Float): Float =
    map { place(it.piece) }.let { (it.min() + it.max()) / 2 }

/** From left to right without vowel points; null when nothing is left. */
private fun ReadPiece.cleaned(): ReadPiece? {
    if (isUnread) return copy(characters = emptyList())
    return characters.filter { it.text !in POINTS || it.text == HYPHEN }.sortedBy { it.x }
        .map { it.copy(text = QUOTES[it.text] ?: it.text) }
        .takeIf { it.isNotEmpty() }?.let { copy(characters = it) }
}

/** A piece of text on a level page, in points. */
private class PlacedPiece(
    val y: Float,
    val left: Float,
    val right: Float,
    /** How far down for each point across it still runs, though it should be level. */
    val lean: Double,
    /** From one letter to the next in print as high as this. */
    val step: Float,
    /** Empty when it couldn't be read. */
    val characters: List<PlacedCharacter>,
    val isBlank: Boolean
) {
    val isUnread get() = characters.isEmpty()
    val center get() = (left + right) / 2

    fun apartFrom(other: PlacedPiece) = maxOf(left - other.right, other.left - right)

    fun isOver(other: PlacedPiece) = other.left <= right && left <= other.right
}

/** From each character to the next one in the same word. */
private fun List<PlacedCharacter>.steps(): List<Float> = zipWithNext()
    .filter { [one, next] -> !one.text.isWhitespace() && !next.text.isWhitespace() }
    .map { [one, next] -> next.x - one.x }

/** A piece goes with the one nearest beside it, as a line may be far off by its other end. */
private fun linesOf(pieces: List<PlacedPiece>): List<List<PlacedPiece>> {
    val lines = mutableListOf<MutableList<PlacedPiece>>()
    pieces.sortedBy { it.y }.forEach { piece ->
        val [line, off] = lines
            .filter { line -> line.none { it.isOver(piece) } }
            .map { line -> line to abs(line.minBy { it.apartFrom(piece) }.y - piece.y) }
            .minByOrNull { it.second } ?: (null to 0f)
        if (line == null || off >= SAME_LINE) {
            lines += mutableListOf(piece)
        } else {
            line += piece
        }
    }
    return lines
}

/**
 * Whether [one] and [next], beside each other on a line, are surely on one. Across a wide gap a page
 * that isn't quite level puts a name beside the amount of another row. The slope of the texts around
 * them tells how far off that may be, and the nearest of the [others] in either's column how far is
 * too far.
 */
private fun areOnOneLine(one: PlacedPiece, next: PlacedPiece, others: List<PlacedPiece>): Boolean {
    val y = (one.y + next.y) / 2
    val middle = (one.center + next.center) / 2
    val around = others + one + next
    // Both sides count the same: where one has longer texts, a bend would seem a tilt.
    val sides = around.partition { it.center < middle }.toList()
    // Tilted all along the line, or bent so that it runs differently at each end.
    val leans = listOf(
        sides.map { leanAt(y, it) }.average(),
        listOf(one, next).map { leanAt(y, around, it.center) }.average()
    )
    val down = next.y - one.y
    val off =
        leans.maxOf { maxOf(abs(down), abs(down - it * (next.center - one.center)).toFloat()) }
    if (off < SURE_LINE) return true
    val row = others.mapNotNull { other ->
        when {
            other.isOver(one) -> abs(other.y - one.y)
            other.isOver(next) -> abs(other.y - next.y)
            else -> null
        }
    }.minOrNull() ?: return true
    return off * TIMES_NEARER <= row
}

/**
 * How far down for each point across the texts around [y], and [x] if given, still run; the longest
 * tell it best.
 */
private fun leanAt(y: Float, pieces: List<PlacedPiece>, x: Float? = null): Double {
    // Few and short ones say little, so they count as if there was a level one with them.
    var total = USUAL_WIDTH * USUAL_WIDTH
    var lean = 0.0
    pieces.filterNot { it.isUnread }.forEach { piece ->
        val down = (piece.y - y) / NEAR
        val aside = if (x == null) 0.0 else (piece.center - x) / NEAR_ASIDE
        val width = (piece.right - piece.left).toDouble()
        val weight = width * width * exp(-down * down - aside * aside)
        total += weight
        lean += weight * piece.lean
    }
    return lean / total
}

/** Something that couldn't be read keeps its place, or what's under it would seem to have none. */
private fun PlacedPiece.unread(page: Int, y: Float) =
    PdfGlyph(page, left, y, right - left, UNREAD_GLYPH)

/** What may be a row by itself, on a page whose print is [pageWidth] wide. */
private fun PlacedPiece.isRow(pageWidth: Float) = isBlank && right - left >= ROW_SHARE * pageWidth

/** A row in one piece has more than one cell, so something is unread at both of its ends. */
private fun PlacedPiece.unreadEnds(page: Int, y: Float) = listOf(left, right - LETTER_POINTS)
    .map { PdfGlyph(page, it, y, LETTER_POINTS, UNREAD_GLYPH) }

/**
 * The reader tells only where the middle of each character is, so it's as wide as what's between
 * those beside it in the same word. When the piece may be of another line, unlike [isSure], its
 * digits aren't taken for read.
 */
private fun PlacedPiece.glyphs(page: Int, y: Float, isSure: Boolean): List<PdfGlyph> {
    val steps = characters.steps().sorted()
    val isTelling = steps.size >= MIN_STEPS
    val half = (if (isTelling) steps[steps.size / 2] else step) / 2
    // Points and commas are narrower than letters and digits, and there may be many of them.
    val letter = when {
        !isTelling -> step
        steps.size < MANY_STEPS -> minOf(steps[steps.size * 3 / 4], step * WIDE_LETTER)
        else -> steps[steps.size * 3 / 4]
    }
    val shown = characters.filterNot { it.text.isWhitespace() }
    val hasSpaceAfter = characters.zipWithNext()
        .filter { [_, next] -> next.text.isWhitespace() }.map { [one, _] -> one }.toSet()

    fun isMissed(one: PlacedCharacter, next: PlacedCharacter) = one !in hasSpaceAfter &&
        (next.x - one.x) / letter in MISSED..<TWO_CELLS &&
        (one.text.isDigit() || next.text.isDigit())

    /** Where [one] ends and [next] begins. */
    fun between(one: PlacedCharacter, next: PlacedCharacter): Pair<Float, Float> {
        val middle = (one.x + next.x) / 2
        val room = (next.x - one.x) / letter
        val ends = one.x + half to next.x - half
        val space = middle - SPACE / 2 to middle + SPACE / 2
        return when {
            one in hasSpaceAfter ->
                if (next.x - one.x - 2 * half < WIDEST_SPACE) space else ends

            isMissed(one, next) || room >= TWO_CELLS -> ends

            room >= TWO_WORDS -> space

            else -> middle to middle
        }
    }

    /** Whether a digit comes next, or right after other marks, as in `-₪5`. */
    fun isDigitFrom(places: IntProgression) = places.asSequence().map { shown[it].text }
        .firstOrNull { it !in NUMBER_MARKS }?.isDigit() == true

    val gaps = shown.zipWithNext(::between)
    val ofBalance = characters.ofBalance()
    return shown.flatMapIndexed { index, character ->
        val left = gaps.getOrNull(index - 1)?.second ?: (character.x - half)
        val right = gaps.getOrNull(index)?.first ?: (character.x + half)
        val next = shown.getOrNull(index + 1)
        val isBesideDigit =
            isDigitFrom(index - 1 downTo 0) || isDigitFrom(index + 1..shown.lastIndex)
        val isOfNumber = character.text.isDigit() || character in ofBalance ||
            (isBesideDigit && character.text in NUMBER_MARKS)
        listOfNotNull(
            PdfGlyph(page, left, y, right - left, character.shown(isOfNumber, isSure)),
            // The two may be all that was read of a longer number.
            next?.takeIf { isMissed(character, it) }
                ?.let { PdfGlyph(page, right, y, it.x - half - right, UNREAD_GLYPH) }
        )
    }
}

/**
 * A digit that may be another one is worse than none: the parsers know what "?" stands for. So is
 * a point that may be a comma, or a minus that may be nothing.
 */
private fun PlacedCharacter.shown(isOfNumber: Boolean, isSure: Boolean): String {
    val isRead = isSure && sureness >= SURE_DIGIT
    return if (isOfNumber && !isRead) UNREAD_GLYPH else text.toString()
}

/**
 * The letters of [BALANCE_WORDS] right beside a number, on either side of it. At an end, the number
 * may be the next piece.
 */
private fun List<PlacedCharacter>.ofBalance(): Set<PlacedCharacter> {
    fun mayBeNumberFrom(places: IntProgression) = places.map { this[it].text }
        .firstOrNull { !it.isWhitespace() && it !in NUMBER_MARKS }?.isDigit() != false
    val found = mutableSetOf<PlacedCharacter>()
    var start = 0
    while (start < size) {
        var end = start
        while (end < size && this[end].text.isLetter()) end++
        val word = subList(start, end)
        val text = word.joinToString("") { it.text.toString() }
        // As it's printed, a Hebrew word is from right to left.
        val isOfBalance = (text in BALANCE_WORDS || text.reversed() in BALANCE_WORDS) &&
            (mayBeNumberFrom(start - 1 downTo 0) || mayBeNumberFrom(end..lastIndex))
        if (isOfBalance) found += word
        start = maxOf(end, start + 1)
    }
    return found
}
