package com.example.mymaser.document.ocr

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

/** A picture of a page in shades of gray, 0 for black to 255 for white, row after row. */
class GrayImage(val width: Int, val height: Int, val shades: FloatArray) {
    init {
        require(shades.size == width * height)
    }

    /** The shade between four pixels, and white past the edge. */
    internal fun at(x: Float, y: Float): Float {
        val left = floor(x).toInt()
        val top = floor(y).toInt()
        val right = x - left
        val down = y - top
        val upper = pixel(left, top) * (1 - right) + pixel(left + 1, top) * right
        val lower = pixel(left, top + 1) * (1 - right) + pixel(left + 1, top + 1) * right
        return upper * (1 - down) + lower * down
    }

    private fun pixel(x: Int, y: Int): Float =
        if (x in 0 until width && y in 0 until height) shades[y * width + x] else WHITE
}

internal const val WHITE = 255f

/** The picture turned a quarter clockwise. */
internal fun GrayImage.turned(): GrayImage {
    val turned = FloatArray(shades.size)
    for (y in 0 until height) {
        for (x in 0 until width) turned[x * height + height - 1 - y] = shades[y * width + x]
    }
    return GrayImage(height, width, turned)
}

internal fun GrayImage.upsideDown(): GrayImage = GrayImage(width, height, shades.reversedArray())

/**
 * The picture in another size. When it gets smaller every pixel counts, so thin strokes don't
 * vanish. The models learned from pictures made this way.
 */
internal fun GrayImage.resized(toWidth: Int, toHeight: Int): GrayImage {
    val across = sharesOf(width, toWidth)
    val wide = FloatArray(toWidth * height)
    for (y in 0 until height) {
        for (x in 0 until toWidth) {
            wide[y * toWidth + x] = across[x].sum { shades[y * width + it] }
        }
    }
    val down = sharesOf(height, toHeight)
    val whole = FloatArray(toWidth * toHeight)
    for (y in 0 until toHeight) {
        for (x in 0 until toWidth) {
            whole[y * toWidth + x] = down[y].sum { wide[it * toWidth + x] }
        }
    }
    return GrayImage(toWidth, toHeight, whole)
}

/** How much each pixel from [first] on counts in a new one. */
private class Shares(val first: Int, val shares: FloatArray) {
    inline fun sum(shade: (Int) -> Float): Float {
        var total = 0f
        for (index in shares.indices) total += shares[index] * shade(first + index)
        return total
    }
}

private fun sharesOf(from: Int, to: Int): List<Shares> {
    val scale = from.toFloat() / to
    val reach = maxOf(scale, 1f)
    return List(to) { index ->
        val center = (index + 0.5f) * scale
        val first = maxOf(floor(center - reach).toInt(), 0)
        val last = minOf(ceil(center + reach).toInt(), from) - 1
        val shares = FloatArray(last - first + 1) {
            maxOf(1 - abs(first + it + 0.5f - center) / reach, 0f)
        }
        val total = shares.sum()
        Shares(first, FloatArray(shares.size) { shares[it] / total })
    }
}
