package com.example.mymaser.document.ocr

import com.example.mymaser.document.cellsOf
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val ALPHABET = " 0123456789.אבגד"

/** In a picture's pixels. */
private const val STEP = 12f
private const val HEIGHT = 30f

/** A page turned by [tilt] on which [text] is printed from [left] on, as it's seen. */
private fun printed(
    text: String,
    left: Float,
    top: Float,
    tilt: Float = 0f,
    sureness: (Int) -> Float = { 1f }
): ReadPiece {
    fun x(along: Float) = along * cos(tilt) - top * sin(tilt)

    fun y(along: Float) = along * sin(tilt) + top * cos(tilt)
    val middle = left + text.length * STEP / 2
    return ReadPiece(
        TextPiece(x(middle), y(middle), text.length * STEP, HEIGHT, tilt),
        text.mapIndexed { index, letter ->
            val at = left + (index + 0.5f) * STEP
            PlacedCharacter(letter, x(at), y(at), sureness(index))
        }
    )
}

private fun lines(vararg pieces: ReadPiece): List<List<String>> =
    cellsOf(glyphsOf(0, pieces.toList())).groupBy { it.y }.values.map { line ->
        line.map { it.text }
    }

class PageTextTest {

    /** The best choice of each strip, 0 for nothing, with how far it's ahead of the others. */
    private fun scores(vararg strips: Pair<Int, Float>) = LineScores(
        strips.size,
        FloatArray(strips.size * (ALPHABET.length + 1)) {
            val [best, lead] = strips[it / (ALPHABET.length + 1)]
            if (it % (ALPHABET.length + 1) == best) lead else 0f
        }
    )

    @Test
    fun `a letter seen for long counts once, and twice when there's something between`() {
        val one = ALPHABET.indexOf('1') + 1
        val two = ALPHABET.indexOf('2') + 1
        val line = scores(one to 9f, one to 20f, 0 to 20f, one to 20f, two to 20f, 0 to 20f)
        val read = charactersOf(line, ALPHABET)
        assertEquals("112", read.map { it.text }.joinToString(""))
        // Where it's surest.
        assertEquals(1.5f / 6, read.first().place, 0.001f)
        assertTrue(read.all { it.sureness > 0.99f })
    }

    @Test
    fun `an empty line has no characters`() {
        assertEquals(emptyList<LineCharacter>(), charactersOf(scores(0 to 9f, 0 to 9f), ALPHABET))
        val nothing = LineScores(0, FloatArray(0))
        assertEquals(emptyList<LineCharacter>(), charactersOf(nothing, ALPHABET))
        assertEquals(0, glyphsOf(0, emptyList()).size)
    }

    @Test
    fun `Hebrew is turned to reading order, with its numbers as they are`() {
        assertEquals(
            listOf(listOf("אבג דג 12.50")),
            lines(printed("12.50 גד גבא", 100f, 50f))
        )
    }

    @Test
    fun `cells apart stay apart, and the words of one stay together`() {
        val amount = printed("100.00", 100f, 50f)
        // The detector may take two words for two pieces.
        val name = printed("גבא", 400f, 52f)
        val rest = printed("דגב", 400f + 3.6f * STEP, 49f)
        assertEquals(listOf(listOf("100.00", "בגד אבג")), lines(amount, name, rest))
    }

    @Test
    fun `a tilted page keeps its lines`() {
        val tilt = 0.05f
        // At this tilt the far end of one line is as low as the start of the next.
        val pieces = List(4) { row ->
            val top = 100f + row * 40f
            listOf(
                printed("1$row.00", 0f, top, tilt),
                printed("אבגד אבגד אבגד", 900f, top, tilt)
            )
        }.flatten()
        assertEquals(
            List(4) { listOf("1$it.00", "דגבא דגבא דגבא") },
            lines(*pieces.toTypedArray())
        )
    }

    @Test
    fun `a digit that may be another is shown as one that can't be read`() {
        assertEquals(
            listOf(listOf("1?0.00")),
            lines(printed("150.00", 0f, 50f) { if (it == 1) 0.5f else 1f })
        )
    }

    @Test
    fun `a badly read line is left out, but not the place of an amount`() {
        fun line(text: String, sureness: Float) =
            text.mapIndexed { index, letter -> LineCharacter(letter, index / 10f, sureness) }
        assertEquals(line("אב", 0.95f), trusted(line("אב", 0.95f)))
        assertEquals(emptyList<LineCharacter>(), trusted(line("אב", 0.9f)))
        assertEquals(listOf(0f, 0.9f, 0f), trusted(line("1.5", 0.9f)).map { it.sureness })
    }

    @Test
    fun `text is found where it is on the page, with room around it`() {
        val map = TextMap(
            200,
            100,
            FloatArray(200 * 100) {
                val x = it % 200
                val y = it / 200
                when {
                    x in 20..119 && y in 30..39 -> 0.9f

                    // Too faint, and too thin.
                    x in 20..119 && y in 60..69 -> 0.4f

                    x in 20..119 && y == 80 -> 0.9f

                    else -> 0f
                }
            }
        )
        val piece = textPieces(map, 400, 200).single()
        assertEquals(139f, piece.x, 0.5f)
        assertEquals(69f, piece.y, 0.5f)
        assertEquals(0f, piece.angle, 0.001f)
        assertTrue("${piece.width}", piece.width in 205f..235f)
        assertTrue("${piece.height}", piece.height in 25f..50f)
    }

    @Test
    fun `tilted text is cut out level`() {
        val tilt = 0.1f
        val isInk = { x: Float, y: Float ->
            val along = (x - 150) * cos(tilt) + (y - 100) * sin(tilt)
            val across = (y - 100) * cos(tilt) - (x - 150) * sin(tilt)
            along in -80f..80f && across in -8f..8f
        }
        val ink = BooleanArray(300 * 200) { isInk(it % 300 + 0.5f, it / 300 + 0.5f) }
        val map = TextMap(300, 200, FloatArray(ink.size) { if (ink[it]) 0.9f else 0f })
        val piece = textPieces(map, 300, 200).single()
        assertEquals(tilt, piece.angle, 0.02f)
        val page = GrayImage(300, 200, FloatArray(ink.size) { if (ink[it]) 0f else WHITE })
        val cut = page.cut(piece)

        // The ink is all in the middle rows, from one end to the other.
        fun row(y: Int) = List(cut.image.width) { cut.image.shades[y * cut.image.width + it] }
        val middle = row(cut.image.height / 2)
        assertTrue(middle.count { it < WHITE / 2 } in 150..170)
        assertTrue(row(1).all { it > WHITE / 2 })
        val [x, y] = cut.onPage(0.5f)
        assertEquals(150f, x, 1f)
        assertEquals(100f, y, 1f)
    }

    @Test
    fun `thin strokes only fade when a picture gets smaller`() {
        val page = GrayImage(80, 80, FloatArray(80 * 80) { if (it % 80 % 8 == 0) 0f else WHITE })
        val small = page.resized(10, 10)
        assertEquals(100, small.shades.size)
        assertEquals(WHITE * 7 / 8, small.shades.average().toFloat(), 3f)
        assertTrue(small.shades.all { it < WHITE - 10 })
        val same = page.resized(80, 80)
        assertTrue(page.shades.indices.all { page.shades[it] == same.shades[it] })
    }
}
