package com.example.mymaser.document.ocr

import kotlin.math.exp

/** What the reader of lines says of each narrow strip of a line, from left to right. */
internal class LineScores(
    val strips: Int,
    /** For every strip, one score for "nothing new here" and one for each letter of the alphabet. */
    val scores: FloatArray
) {
    val choices: Int get() = if (strips == 0) 0 else scores.size / strips
}

/** One character of a line as it's printed, [place] of the way from the line's left end. */
internal data class LineCharacter(val text: Char, val place: Float, val sureness: Float)

/** The height a line is shown to the reader at. */
internal const val LINE_HEIGHT = 48

/** The reader looks at strips this wide, and at no more than [MAX_LINE_WIDTH] of a line. */
private const val STRIP_WIDTH = 4
private const val MAX_LINE_WIDTH = 2_048

/** A line as the reader wants it. */
internal fun GrayImage.forReader(): GrayImage {
    val scaled = (width * LINE_HEIGHT + height - 1) / height
    val whole = (scaled + STRIP_WIDTH - 1) / STRIP_WIDTH * STRIP_WIDTH
    return resized(whole.coerceIn(STRIP_WIDTH, MAX_LINE_WIDTH), LINE_HEIGHT)
}

/**
 * The characters in [line]. The reader says the same letter for as long as it sees it, and nothing
 * in between, so a letter counts once until something else comes.
 */
internal fun charactersOf(line: LineScores, alphabet: String): List<LineCharacter> {
    val characters = mutableListOf<LineCharacter>()
    var before = 0
    for (strip in 0 until line.strips) {
        val from = strip * line.choices
        var best = 0
        for (choice in 1 until line.choices) {
            if (line.scores[from + choice] > line.scores[from + best]) best = choice
        }
        if (best != 0) {
            val sureness = line.surenessOf(from, best)
            val seen = LineCharacter(alphabet[best - 1], line.placeOf(strip, best), sureness)
            if (best != before) {
                characters += seen
            } else if (sureness > characters.last().sureness) {
                characters[characters.lastIndex] = seen
            }
        }
        before = best
    }
    return characters
}

/**
 * How far along the line the letter [seen] surest at [strip] is. One between two strips is seen a
 * little in both, and digits may only be a few strips wide.
 */
private fun LineScores.placeOf(strip: Int, seen: Int): Float {
    val near = maxOf(strip - 1, 0)..minOf(strip + 1, strips - 1)
    val shares = near.map { surenessOf(it * choices, seen) }
    val middle = near.zip(shares) { at, share -> (at + 0.5f) * share }.sum() / shares.sum()
    return middle / strips
}

private fun LineScores.surenessOf(from: Int, seen: Int): Float {
    val own = scores[from + seen]
    var total = 0f
    for (choice in 0 until choices) total += exp(scores[from + choice] - own)
    return 1 / total
}
