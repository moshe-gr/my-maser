package com.example.mymaser.document.ocr

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Text that runs along one line of a picture, in its pixels: a rectangle around its center, turned
 * by [angle] radians, clockwise on the page.
 */
internal data class TextPiece(
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val angle: Float,
    /** On curled paper, how far down the text goes off by the square of how far from the center. */
    val bend: Float = 0f
) {
    /** How far down the text is off its straight line, [along] it from the center. */
    fun offset(along: Float): Float {
        val within = along.coerceIn(-width / 2, width / 2)
        return bend * within * within
    }
}

/** The same text once the [page] it's on is upside down. */
internal fun TextPiece.upsideDown(page: GrayImage): TextPiece =
    copy(x = page.width - x, y = page.height - y, bend = -bend)

/** How likely each pixel is to be part of a text, row after row. */
internal class TextMap(val width: Int, val height: Int, val likelihoods: FloatArray)

/** The size a page is shown to the finder of text at, on its longer side. */
private const val FINDER_SIDE = 1_440

/** Both sides have to be a multiple of this. */
private const val FINDER_STEP = 32

/** A pixel is text from this likelihood on, and a piece when its pixels have this one together. */
private const val TEXT_PIXEL = 0.3f
private const val TEXT_PIECE = 0.6f

/** Anything thinner, in the finder's own pixels, is no text. */
private const val MIN_PIECE_SIDE = 3f

/** The finder marks text thinner than it is, by this times its area to its outline. */
private const val GROWTH = 1.5f

/** From this many times as long as high, a piece tells whether the paper is curled. */
private const val LONG_PIECE = 4f

/** Less of a bend than this much of the text's height doesn't get in the way of reading it. */
private const val LEAST_BEND = 0.15f

/** The ends of a line, whose letters may be higher or lower than most. */
private const val ENDS = 0.04f

/** Room left around a piece when it's read, in its own height. */
private const val MARGIN_ENDS = 0.15f
private const val MARGIN_SIDES = 0.1f

/** What a page is shown to the finder as. */
internal fun GrayImage.forFinder(): GrayImage {
    val scale = FINDER_SIDE.toFloat() / maxOf(width, height)

    fun side(length: Int) =
        maxOf((length * scale / FINDER_STEP).roundToInt() * FINDER_STEP, FINDER_STEP)
    return resized(side(width), side(height))
}

/** The pieces of text in a [map] of a page that is [pageWidth] by [pageHeight] pixels. */
internal fun textPieces(map: TextMap, pageWidth: Int, pageHeight: Int): List<TextPiece> {
    val across = pageWidth.toFloat() / map.width
    val down = pageHeight.toFloat() / map.height
    return map.groups().mapNotNull { group ->
        if (group.likelihood < TEXT_PIECE) return@mapNotNull null
        val outline = outlineOf(group.ends)
        val tight = tightest(outline)
        if (minOf(tight.width, tight.height) < MIN_PIECE_SIDE) return@mapNotNull null
        val length = outline.indices.sumOf { index ->
            val next = outline[(index + 1) % outline.size]
            hypot((next.x - outline[index].x).toDouble(), (next.y - outline[index].y).toDouble())
        }.toFloat()
        val growth = 2 * GROWTH * maxOf(1f, group.count - length / 2 - 1) / length
        tight.copy(width = tight.width + growth, height = tight.height + growth)
            .level().bentLike(group).scaled(across, down)
    }
}

private class Point(val x: Int, val y: Int)

/** Pixels of text that touch: the first and the last of them in each row, and how many they are. */
private class Group(
    val ends: List<Point>,
    val count: Int,
    val likelihood: Float,
    /** From the highest to the lowest pixel at each place across. */
    val columns: Map<Int, IntRange>
)

private fun TextMap.groups(): List<Group> {
    val isSeen = BooleanArray(likelihoods.size) { likelihoods[it] <= TEXT_PIXEL }
    val queue = IntArray(likelihoods.size)
    return buildList {
        for (start in likelihoods.indices) {
            if (isSeen[start]) continue
            isSeen[start] = true
            queue[0] = start
            var count = 1
            var at = 0
            var total = 0f
            val rows = mutableMapOf<Int, IntRange>()
            val columns = mutableMapOf<Int, IntRange>()
            while (at < count) {
                val pixel = queue[at++]
                val x = pixel % width
                val y = pixel / width
                total += likelihoods[pixel]
                rows[y] = rows[y].with(x)
                columns[x] = columns[x].with(y)
                for (nextY in maxOf(y - 1, 0)..minOf(y + 1, height - 1)) {
                    for (nextX in maxOf(x - 1, 0)..minOf(x + 1, width - 1)) {
                        val next = nextY * width + nextX
                        if (isSeen[next]) continue
                        isSeen[next] = true
                        queue[count++] = next
                    }
                }
            }
            val ends = rows.flatMap { [y, xs] -> listOf(Point(xs.first, y), Point(xs.last, y)) }
            add(Group(ends, count, total / count, columns))
        }
    }
}

private fun IntRange?.with(place: Int): IntRange =
    if (this == null) place..place else minOf(first, place)..maxOf(last, place)

/** The corners of the smallest shape without dents that holds all [points], in order. */
private fun outlineOf(points: List<Point>): List<Point> {
    val sorted = points.distinctBy { it.x to it.y }.sortedWith(compareBy({ it.x }, { it.y }))
    if (sorted.size < 3) return sorted

    fun half(points: List<Point>): List<Point> {
        val corners = mutableListOf<Point>()
        points.forEach { point ->
            while (corners.size > 1 && !isTurn(corners[corners.size - 2], corners.last(), point)) {
                corners.removeAt(corners.lastIndex)
            }
            corners += point
        }
        return corners.dropLast(1)
    }
    return half(sorted) + half(sorted.asReversed())
}

private fun isTurn(from: Point, over: Point, to: Point): Boolean =
    (over.x - from.x) * (to.y - from.y) > (over.y - from.y) * (to.x - from.x)

/** The smallest rectangle around an [outline]; one of its sides always lies along the outline. */
private fun tightest(outline: List<Point>): TextPiece = outline.indices.map { index ->
    val next = outline[(index + 1) % outline.size]
    val turn = atan2(
        (next.y - outline[index].y).toFloat(),
        (next.x - outline[index].x).toFloat()
    ).mod(QUARTER)
    val along = outline.map { it.x * cos(turn) + it.y * sin(turn) }
    val across = outline.map { it.y * cos(turn) - it.x * sin(turn) }
    val middle = (along.max() + along.min()) / 2
    val center = (across.max() + across.min()) / 2
    TextPiece(
        x = middle * cos(turn) - center * sin(turn),
        y = middle * sin(turn) + center * cos(turn),
        width = along.max() - along.min(),
        height = across.max() - across.min(),
        angle = turn
    )
}.minBy { it.width * it.height }

private const val QUARTER = (PI / 2).toFloat()

/** Text runs along the side that is nearer to level. */
private fun TextPiece.level(): TextPiece =
    if (angle > QUARTER / 2) copy(width = height, height = width, angle = angle - QUARTER) else this

/**
 * The piece along its own text, and along its bend if it has one. The rectangle around a short text
 * lies along whichever two of its pixels stand out, which is off by as much as a page is tilted. A
 * rectangle around a bent line is higher than the line, so its height is that of the text alone then.
 */
private fun TextPiece.bentLike(group: Group): TextPiece {
    if (width < LONG_PIECE * height / 2) return this
    val right = cos(angle)
    val below = sin(angle)
    val middles = group.columns.map { [column, rows] ->
        val x = column - this.x
        val y = (rows.first + rows.last) / 2f - this.y
        x * right + y * below to y * right - x * below
    }.sortedBy { it.first }
    val inner = middles.drop((middles.size * ENDS).toInt()).dropLast((middles.size * ENDS).toInt())
    val curve = curveOf(inner)
    val heights = group.columns.values.map { it.last - it.first + 1f }.sorted()
    val text = heights[heights.size / 2]
    if (width < LONG_PIECE * text || abs(curve.bend) * width * width / 4 < LEAST_BEND * text) {
        return copy(angle = angle + atan(slopeOf(inner)).toFloat())
    }
    // How far off the center itself is, and then the text is level where the curve is.
    val down = inner.map { [x, y] -> y - curve.at(x) }.average().toFloat()
    return TextPiece(
        x = x - below * down,
        y = y + right * down,
        width = width,
        height = minOf(height, text * (1 + GROWTH)),
        angle = angle + atan(curve.slope).toFloat(),
        bend = curve.bend.toFloat()
    )
}

private fun TextPiece.scaled(across: Float, down: Float): TextPiece {
    val right = cos(angle) * across
    val below = sin(angle) * down
    return TextPiece(
        x = x * across,
        y = y * down,
        width = width * hypot(right, below),
        height = height * hypot(sin(angle) * across, cos(angle) * down),
        angle = atan2(below, right),
        bend = bend * down / (across * across)
    )
}

/** A piece cut out of its page and turned level, to be read. */
internal class PieceCut(val image: GrayImage, private val piece: TextPiece) {
    /** Where on the page a place along the cut is, [share] of the way from its left end. */
    fun onPage(share: Float): Pair<Float, Float> {
        val along = (share - 0.5f) * image.width
        val across = piece.offset(along)
        return piece.x + cos(piece.angle) * along - sin(piece.angle) * across to
            piece.y + sin(piece.angle) * along + cos(piece.angle) * across
    }
}

internal fun GrayImage.cut(piece: TextPiece): PieceCut {
    val toWidth = maxOf((piece.width + 2 * MARGIN_ENDS * piece.height).roundToInt(), 1)
    val toHeight = maxOf((piece.height + 2 * MARGIN_SIDES * piece.height).roundToInt(), 1)
    val right = cos(piece.angle)
    val down = sin(piece.angle)
    val shades = FloatArray(toWidth * toHeight)
    for (row in 0 until toHeight) {
        for (column in 0 until toWidth) {
            val along = column + 0.5f - toWidth / 2f
            val across = row + 0.5f - toHeight / 2f + piece.offset(along)
            shades[row * toWidth + column] = at(
                piece.x + right * along - down * across - 0.5f,
                piece.y + down * along + right * across - 0.5f
            )
        }
    }
    return PieceCut(GrayImage(toWidth, toHeight, shades), piece)
}
