package com.example.mymaser.document.ocr

import kotlin.math.abs
import kotlin.math.exp

/** How far off a straight line something is at each place: [bend] times its square, and [slope]. */
internal data class Curve(val bend: Double, val slope: Double) {
    fun at(x: Float): Float = ((bend * x + slope) * x).toFloat()
}

/** Below this, the places say nothing of a bend: they're all at two distances, or at one. */
private const val LEAST_SPREAD = 1e-6

/** The curve that best fits a [line]: places along it, and how far down it is at each. */
internal fun curveOf(line: List<Pair<Float, Float>>): Curve {
    val place = line.map { it.first.toDouble() }.average()
    val square = line.map { it.first.toDouble() * it.first }.average()
    val down = line.map { it.second.toDouble() }.average()
    var squares = 0.0
    var both = 0.0
    var places = 0.0
    var squareDown = 0.0
    var placeDown = 0.0
    line.forEach { [x, y] ->
        val s = x.toDouble() * x - square
        val p = x - place
        squares += s * s
        both += s * p
        places += p * p
        squareDown += s * (y - down)
        placeDown += p * (y - down)
    }
    if (places == 0.0) return Curve(0.0, 0.0)
    val spread = squares * places - both * both
    if (spread <= LEAST_SPREAD * squares * places) return Curve(0.0, placeDown / places)
    return Curve(
        bend = (squareDown * places - placeDown * both) / spread,
        slope = (placeDown * squares - squareDown * both) / spread
    )
}

/** Text somewhere on a page, in points, which runs down by [slope] of what it runs across. */
internal data class Slanted(val x: Float, val y: Float, val width: Float, val slope: Float)

/** In points: half of a usual page's width, where what a bend does to it is measured. */
private const val HALF_PAGE = 300.0

/** How far from the slope that the texts tell to look for the page's own, and in what steps. */
private const val SLOPE_REACH = 0.025
private const val SLOPE_STEP = 0.0025

/** The same for how far down the page's edges are bent, in points. */
private const val EDGE_REACH = 12.0
private const val EDGE_STEP = 1.0

/** In points: text this far off each other's line is hardly on one. */
private const val OFF_LINE = 1.5

/** How much less the farthest of these counts, as there each row may fall in line with the next. */
private const val FAR_SHARE = 0.4

/** A page bent by more than this at its edges, in points, is no page. */
private const val MOST_BENT = 60.0

/**
 * How a page is tilted and bent, around [middle] of its width. The slopes of its texts tell that
 * roughly, and near that, it's taken for what puts the most of them on lines with each other.
 */
internal fun levelOf(texts: List<Slanted>, middle: Float): Curve {
    val told = toldBySlopes(texts, middle)
    val slopes = (SLOPE_REACH / SLOPE_STEP).toInt()
    val edges = (EDGE_REACH / EDGE_STEP).toInt()
    return (-slopes..slopes).flatMap { slope ->
        (-edges..edges).map { edge ->
            val far = maxOf(abs(slope) / slopes.toDouble(), abs(edge) / edges.toDouble())
            val curve = Curve(
                bend = told.bend + edge * EDGE_STEP / (HALF_PAGE * HALF_PAGE),
                slope = told.slope + slope * SLOPE_STEP
            )
            curve to texts.alignment(curve, middle) * (1 - FAR_SHARE * far * far)
        }
    }.maxBy { it.second }.first
}

/** The slope of a bent page changes evenly across it. A long text's own slope is the surest. */
private fun toldBySlopes(texts: List<Slanted>, middle: Float): Curve {
    val weights = texts.map { it.width.toDouble() * it.width }
    val total = weights.sum()
    if (total == 0.0) return Curve(0.0, 0.0)

    fun mean(of: (Slanted) -> Double) = texts.zip(weights) { text, weight ->
        weight * of(text)
    }.sum() / total

    val place = mean { (it.x - middle).toDouble() }
    val slope = mean { it.slope.toDouble() }
    val spread = mean { (it.x - middle - place) * (it.x - middle - place) }
    val change = mean { (it.x - middle - place) * (it.slope - slope) }
    // Text in one place says nothing of a bend, so the less it's spread the less it's believed.
    val bend = change / (spread + HALF_PAGE * HALF_PAGE / 10) / 2
    val most = MOST_BENT / (HALF_PAGE * HALF_PAGE)
    val within = bend.coerceIn(-most, most)
    return Curve(within, slope - 2 * within * place)
}

/** How many of the texts are on a line with others once the page is level. */
private fun List<Slanted>.alignment(curve: Curve, middle: Float): Double {
    val heights = DoubleArray(size) { (this[it].y - curve.at(this[it].x - middle)).toDouble() }
    heights.sort()
    var total = 0.0
    for (one in heights.indices) {
        for (other in one + 1 until heights.size) {
            val off = (heights[other] - heights[one]) / OFF_LINE
            if (off > 3) break
            total += exp(-off * off)
        }
    }
    return total
}
