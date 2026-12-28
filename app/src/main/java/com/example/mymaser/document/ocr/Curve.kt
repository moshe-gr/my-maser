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

/** The slope of the straight line that best fits a [line], as in [curveOf]. */
internal fun slopeOf(line: List<Pair<Float, Float>>): Double {
    val place = line.map { it.first.toDouble() }.average()
    val places = line.sumOf { (it.first - place) * (it.first - place) }
    return if (places == 0.0) 0.0 else line.sumOf { (it.first - place) * it.second } / places
}

/**
 * How the lines of a page run, in points from its middle. All are tilted and bent like [curve], and
 * in a photo taken from the side each is tilted by [twist] more for every point it's farther down.
 */
internal data class Level(val curve: Curve, val twist: Double = 0.0) {
    /** How far down the middle of the page the line through this place crosses it. */
    fun heightOf(x: Float, y: Float): Float = ((y - curve.at(x)) / (1 + twist * x)).toFloat()

    /** How far down for each point across the line that crosses the middle at [height] runs at [x]. */
    fun slopeAt(x: Float, height: Float): Double = curve.slope + 2 * curve.bend * x + twist * height
}

/**
 * Text somewhere on a page, in points from its middle, which runs down by [slope] of what it runs
 * across.
 */
internal data class Slanted(val x: Float, val y: Float, val width: Float, val slope: Float)

/** In points: half of a usual page's width, where what a bend does to it is measured. */
private const val HALF_PAGE = 300.0

/** How far from the slope that the texts tell to look for the page's own, and in what steps. */
private const val SLOPE_REACH = 0.025
private const val SLOPE_STEP = 0.0025

/** The same for how far down the page's edges are bent, in points. */
private const val EDGE_REACH = 12.0
private const val EDGE_STEP = 1.0

/** The same for how far a twist moves the corners of what's printed, in points. */
private const val CORNER_REACH = 8.0
private const val CORNER_STEP = 1.0

/** With the twist, the slope and the bend are looked for once more, so many steps around. */
private const val STEPS_AGAIN = 2

/** In points: a twist says little of print no higher than this. */
private const val LEAST_HEIGHT = 100.0

/** In points: text this far off each other's line is hardly on one. */
private const val OFF_LINE = 1.5

/** How much less the farthest of these counts, as there each row may fall in line with the next. */
private const val FAR_SHARE = 0.4

/** A page bent by more than this at its edges, in points, is no page. */
private const val MOST_BENT = 60.0

/** The most that a line may be tilted more than another one for each point between them. */
private const val MOST_TWIST = 0.0015

/** The slopes tell of the twist by the lines and of the lines by the twist, so by turns. */
private const val ROUNDS = 3

/**
 * How the lines of a page run. The slopes of its texts tell that roughly, and near that, it's taken
 * for what puts the most of them on lines with each other.
 */
internal fun levelOf(texts: List<Slanted>): Level {
    val told = toldBySlopes(texts)
    val slopes = (SLOPE_REACH / SLOPE_STEP).toInt()
    val edges = (EDGE_REACH / EDGE_STEP).toInt()
    val level = (-slopes..slopes).flatMap { slope ->
        (-edges..edges).map { edge ->
            val far = maxOf(abs(slope) / slopes.toDouble(), abs(edge) / edges.toDouble())
            val moved = told.moved(slope, edge)
            moved to texts.alignment(moved) * (1 - FAR_SHARE * far * far)
        }
    }.maxBy { it.second }.first
    val height = maxOf((texts.maxOf { it.y } - texts.minOf { it.y }) / 2.0, LEAST_HEIGHT)
    val corners = (CORNER_REACH / CORNER_STEP).toInt()
    return (-corners..corners).flatMap { corner ->
        val far = corner / corners.toDouble()
        val twist = level.twist + corner * CORNER_STEP / (HALF_PAGE * height)
        (-STEPS_AGAIN..STEPS_AGAIN).flatMap { slope ->
            (-STEPS_AGAIN..STEPS_AGAIN).map { edge ->
                val moved = level.moved(slope, edge).copy(twist = twist)
                moved to texts.alignment(moved) * (1 - FAR_SHARE * far * far)
            }
        }
    }.maxBy { it.second }.first
}

/** Tilted and bent by so many steps more. */
private fun Level.moved(slope: Int, edge: Int) = copy(
    curve = Curve(
        bend = curve.bend + edge * EDGE_STEP / (HALF_PAGE * HALF_PAGE),
        slope = curve.slope + slope * SLOPE_STEP
    )
)

private fun toldBySlopes(texts: List<Slanted>): Level {
    // A long text's own slope is the surest.
    val weights = texts.map { it.width.toDouble() * it.width }
    if (weights.sum() == 0.0) return Level(Curve(0.0, 0.0))
    var told = Level(bendTold(texts, weights, texts.map { it.slope.toDouble() }))
    repeat(ROUNDS) {
        val heights = texts.map { told.heightOf(it.x, it.y).toDouble() }
        val off = texts.map { it.slope - told.curve.slope - 2 * told.curve.bend * it.x }
        val twist = changeOf(off, heights, weights, LEAST_HEIGHT * LEAST_HEIGHT / 25)
            .coerceIn(-MOST_TWIST, MOST_TWIST)
        val slopes = texts.zip(heights) { text, height -> text.slope - twist * height }
        told = Level(bendTold(texts, weights, slopes), twist)
    }
    return told
}

/** The slope of a bent page changes evenly across it. */
private fun bendTold(texts: List<Slanted>, weights: List<Double>, slopes: List<Double>): Curve {
    val places = texts.map { it.x.toDouble() }
    val bend = changeOf(slopes, places, weights, HALF_PAGE * HALF_PAGE / 10) / 2
    val most = MOST_BENT / (HALF_PAGE * HALF_PAGE)
    val within = bend.coerceIn(-most, most)
    return Curve(within, slopes.mean(weights) - 2 * within * places.mean(weights))
}

private fun List<Double>.mean(weights: List<Double>): Double =
    zip(weights) { one, weight -> one * weight }.sum() / weights.sum()

/**
 * How much [slopes] change for each point of [places]. Texts all at one place say nothing of that,
 * so the less they're spread, beside [usual], the less it's believed.
 */
private fun changeOf(
    slopes: List<Double>,
    places: List<Double>,
    weights: List<Double>,
    usual: Double
): Double {
    val slope = slopes.mean(weights)
    val place = places.mean(weights)
    val spread = places.map { (it - place) * (it - place) }.mean(weights)
    val change = slopes.zip(places) { one, at -> (one - slope) * (at - place) }.mean(weights)
    return change / (spread + usual)
}

/** How many of the texts are on a line with others once the page is level. */
private fun List<Slanted>.alignment(level: Level): Double {
    val heights = DoubleArray(size) { level.heightOf(this[it].x, this[it].y).toDouble() }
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

/**
 * A number somewhere on a page whose lines are level, in points from the page's middle, and how
 * wide its characters are.
 */
internal data class PlacedNumber(
    val left: Float,
    val right: Float,
    val y: Float,
    val character: Float
)

/** How far off a column's ends may be from what the sizes of the numbers tell, in points. */
private const val COLUMN_REACH = 12.0
private const val COLUMN_STEP = 1.0

/**
 * How the columns of a page run. In a photo taken from below or above, they get closer to each other
 * toward the far side, where print is smaller too. It's as with lines, with the page on its side.
 */
internal fun columnsOf(numbers: List<PlacedNumber>): Level {
    val level = Level(Curve(0.0, 0.0))
    if (numbers.isEmpty()) return level
    val usual = numbers.map { it.character }.average()
    val places = numbers.map { it.y.toDouble() }
    val told = changeOf(
        slopes = numbers.map { it.character / usual },
        places = places,
        weights = numbers.map { (it.right - it.left).toDouble() },
        usual = LEAST_HEIGHT * LEAST_HEIGHT
    ).coerceIn(-MOST_TWIST, MOST_TWIST)
    // Whether they're printed to the left or to the right, one of the two is in line.
    val [lefts, rights] = listOf(PlacedNumber::left, PlacedNumber::right).map { side ->
        numbers.map { Slanted(x = it.y, y = side(it), width = 0f, slope = 0f) }
    }
    val height = maxOf((places.max() - places.min()) / 2, LEAST_HEIGHT)
    val steps = (COLUMN_REACH / COLUMN_STEP).toInt()
    return (-steps..steps).flatMap { corner ->
        (-steps..steps).map { lean ->
            val far = maxOf(abs(corner), abs(lean)) / steps.toDouble()
            val moved = Level(
                Curve(bend = 0.0, slope = lean * COLUMN_STEP / height),
                twist = told + corner * COLUMN_STEP / (HALF_PAGE * height)
            )
            val aligned = lefts.alignment(moved) + rights.alignment(moved)
            moved to aligned * (1 - FAR_SHARE * far * far)
        }
    }.maxBy { it.second }.first
}
