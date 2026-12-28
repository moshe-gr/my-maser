package com.example.mymaser.document.ocr

import com.example.mymaser.document.UNREAD_GLYPH
import com.example.mymaser.document.cellsOf
import com.example.mymaser.finance.statement.parseBalance
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.tan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val ALPHABET = " 0123456789.אבגד"

/** In a picture's pixels. */
private const val STEP = 12f
private const val HEIGHT = 30f

/** A page turned by [tilt], [around] a place, on which [text] is printed from [left] on. */
private fun printed(
    text: String,
    left: Float,
    top: Float,
    tilt: Float = 0f,
    around: Float? = null,
    sureness: (Int) -> Float = { 1f }
): ReadPiece {
    fun x(along: Float) = if (around == null) along * cos(tilt) - top * sin(tilt) else along

    fun y(along: Float) = if (around == null) {
        along * sin(tilt) + top * cos(tilt)
    } else {
        top + (along - around) * tilt
    }
    val middle = left + text.length * STEP / 2
    return ReadPiece(
        TextPiece(x(middle), y(middle), text.length * STEP, HEIGHT, tilt),
        text.mapIndexed { index, letter ->
            val at = left + (index + 0.5f) * STEP
            PlacedCharacter(letter, x(at), y(at), sureness(index))
        }
    )
}

/** The same, though it seems to run down by so many radians. */
private fun ReadPiece.leaning(angle: Float) = copy(piece = piece.copy(angle = angle))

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
        // In the middle of where it's seen.
        assertEquals(1f / 6, read.first().place, 0.001f)
        assertTrue(read.all { it.sureness > 0.99f })
    }

    @Test
    fun `a letter between two strips is placed between them`() {
        val one = ALPHABET.indexOf('1') + 1
        // Surest in the second strip, and a third as likely as nothing in the one after it.
        val line = scores(0 to 20f, one to 20f, 0 to 20f)
        line.scores[2 * line.choices + one] = 20f - ln(3f)
        val read = charactersOf(line, ALPHABET).single()
        assertEquals((1.5f + 2.5f * 0.25f) / 1.25f / 3, read.place, 0.001f)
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
    fun `a page photographed from the side keeps its lines`() {
        // The rows run up at the top of the page and down at its bottom, by more than one of them.
        val pieces = List(30) { row ->
            val middle = 100f + row * 40f
            val slope = (row - 15) * 0.006f
            listOf(
                printed("${10 + row}.00", 0f, middle, slope, around = 480f),
                printed("אבגד אבגד", 900f, middle, slope, around = 480f)
            )
        }.flatten()
        assertEquals(
            List(30) { listOf("${10 + it}.00", "דגבא דגבא") },
            lines(*pieces.toTypedArray())
        )
    }

    @Test
    fun `an amount that may be of the next row is shown as unread`() {
        // The names are almost half a row lower, though nothing on the page is tilted.
        val pieces = List(12) { row ->
            val top = 100f + row * 24f
            listOf(printed("${10 + row}.00", 0f, top), printed("אבגד אבגד", 900f, top + 11f))
        }.flatten()
        assertEquals(
            List(12) { listOf("?????", "דגבא דגבא") },
            lines(*pieces.toTypedArray())
        )
    }

    @Test
    fun `long names beside short amounts on a bent page don't make them unsure`() {
        // Each side runs its own way, as on a page bent in the middle, and the rows are level.
        val pieces = List(12) { row ->
            val top = 100f + row * 24f
            listOf(
                printed("${10 + row}.00", 0f, top).leaning(-0.1f),
                printed("אבגד אבגד", 900f, top).leaning(0.1f)
            )
        }.flatten()
        assertEquals(
            List(12) { listOf("${10 + it}.00", "דגבא דגבא") },
            lines(*pieces.toTypedArray())
        )
    }

    @Test
    fun `characters far apart aren't joined into one number`() {
        fun read(vararg parts: Pair<String, Float>): List<String> {
            val pieces = parts.map { [text, left] -> printed(text, left, 50f) }
            val whole = printed("0".repeat(20), 0f, 50f)
            return lines(whole.copy(characters = pieces.flatMap { it.characters })).single()
        }
        // Something between them was missed, or they're in two cells.
        assertEquals(listOf("3?150.00"), read("3" to 0f, "150.00" to 2.6f * STEP))
        assertEquals(listOf("3", "150.00"), read("3" to 0f, "150.00" to 5f * STEP))
        assertEquals(listOf("418.90", "9581.10"), read("418.90" to 0f, "9581.10" to 14f * STEP))
        assertEquals(listOf("418.90", "9581.10"), read("418.90 " to 0f, " 9581.10" to 14f * STEP))
        assertEquals(listOf("3?150"), read("3" to 0f, "150" to 2f * STEP))
        assertEquals(listOf("3150.00"), read("3" to 0f, "150.00" to 1.3f * STEP))
        // Words are apart anyway.
        assertEquals(listOf("בא דג"), read("גד" to 0f, "אב" to 4f * STEP))
        // Too short to tell how wide its letters are.
        assertEquals(
            listOf(listOf("4", "7"), listOf("אבגד")),
            run {
                val short = printed("47", 0f, 50f)
                val apart = short.characters.zip(listOf(6f, 90f)) { one, x -> one.copy(x = x) }
                lines(short.copy(characters = apart), printed("דגבא", 0f, 150f))
            }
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
    fun `a mark of a number that may be another is shown as one that can't be read`() {
        fun read(text: String, unsure: Int) =
            lines(printed(text, 0f, 50f) { if (it == unsure) 0.5f else 1f }).single().single()
        assertEquals("1?234", read("1.234", 1))
        assertEquals("1?234.50", read("1,234.50", 1))
        assertEquals("?150.00", read("-150.00", 0))
        assertEquals("?150.00", read("+150.00", 0))
        assertEquals("01?12", read("01/12", 2))
        "$€£₪".forEach { assertEquals("?150.00", read("${it}150.00", 0)) }
        assertEquals("$150.00", read("$150.00", -1))
        assertEquals("?$150.00", read("-$150.00", 0))
        // Not beside a digit, it's no more than a mark in a text.
        assertEquals("א.ב", read("ב.א", 1))
    }

    @Test
    fun `an unread digit keeps its place in a Hebrew cell`() {
        fun read(text: String, unsure: Int) =
            lines(printed(text, 0f, 50f) { if (it == unsure) 0.5f else 1f }).single().single()
        assertEquals("אב ?1/12/2026", read("01/12/2026 בא", 0))
        assertEquals("אב 3?/12/2026", read("31/12/2026 בא", 1))
        assertEquals("אב 1?0.00", read("150.00 בא", 1))
    }

    @Test
    fun `text that couldn't be read keeps its place, and a stain has none`() {
        val name = printed("אבגד", 400f, 50f)
        val amount = printed("150.00", 0f, 50f)
        val title = printed("אבגד", 200f, 50f).copy(characters = emptyList(), isUnread = true)
        val stain = printed("אבגד", 200f, 200f).copy(characters = emptyList(), isUnread = true)
        assertEquals(listOf(listOf("150.00", "?", "דגבא")), lines(amount, title, name, stain))
        val glyph = glyphsOf(0, listOf(amount, title, name)).single { it.text == UNREAD_GLYPH }
        // As wide as the text there, at 5.5 points for each letter.
        assertEquals(4 * 5.5f, glyph.width, 0.1f)
        assertEquals(emptyList<List<String>>(), lines(stain))
    }

    @Test
    fun `what tells that a balance is owed isn't taken for read when it isn't sure`() {
        fun read(text: String, vararg unsure: Int) =
            lines(printed(text, 0f, 50f) { if (it in unsure) 0.5f else 1f }).single()
                .joinToString(" ").let { it to parseBalance(it)?.minor }
        assertEquals(-10_000_000L, read("ח 100000.00").second)
        assertEquals(10_000_000L, read("ז 100000.00").second)
        listOf("ח 100000.00" to 0, "ז 100000.00" to 0, "100000.00 ח" to 10, "הבוח 100000.00" to 3)
            .forEach { [text, unsure] ->
                val [shown, balance] = read(text, unsure)
                assertNull(shown, balance)
                assertTrue(shown, '?' in shown)
            }
        assertNull(read("הבוחח 1000000.00", 3, 4).second)
        // Other words may have a letter that isn't sure, beside a number too.
        assertFalse('?' in read("דגבא 12", 1).first)
        assertFalse('?' in read("דג ח בא", 3).first)
        // It's in one piece with the column beside it, and its number is in another one.
        val name = "דגבא" + " ".repeat(8)

        fun apart(sureness: Float) = lines(
            printed(name + "ח", 0f, 50f) { if (it == name.length) sureness else 1f },
            printed("100.00", (name.length + 2) * STEP, 50f)
        ).single()
        assertEquals(-10_000L, apart(1f).firstNotNullOf(::parseBalance).minor)
        assertEquals(emptyList<Any>(), apart(0.5f).mapNotNull(::parseBalance))
    }

    @Test
    fun `a row that nothing could be read of is there all the same`() {
        fun under(vararg row: ReadPiece): List<List<String>> =
            lines(printed("150.00", 0f, 50f), printed("אבגד", 400f, 50f), *row).drop(1)

        fun unread(left: Float, letters: Int = 4) =
            printed("0".repeat(letters), left, 200f).copy(characters = emptyList(), isUnread = true)
        assertEquals(listOf(listOf("?", "?", "?")), under(unread(0f), unread(200f), unread(400f)))
        assertEquals(listOf(listOf("?", "?")), under(unread(0f, 20), unread(400f)))
        // However wide it is, what's beside it is another cell.
        val amount = printed("150.00", 400f, 200f)
        assertEquals(listOf(listOf("?", "150.00")), under(unread(0f, 20), amount))
        // All of its cells in one piece.
        val whole = unread(0f, 36)
        assertEquals(listOf(listOf("?", "?")), under(whole.copy(isBlank = true)))
        // There were words without a digit, or it's too short.
        assertEquals(emptyList<List<String>>(), under(whole))
        assertEquals(emptyList<List<String>>(), under(unread(0f).copy(isBlank = true)))
    }

    @Test
    fun `vowel points and curly quotes are written as statements are searched for`() {
        // From left to right, as they're printed.
        assertEquals(listOf(listOf("אב")), lines(printed("ב\u05B7א", 0f, 50f)))
        assertEquals(listOf(listOf("א־ב")), lines(printed("ב־א", 0f, 50f)))
        assertEquals(listOf(listOf("א\"ב ג'")), lines(printed("’ג ב”א", 0f, 50f)))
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
    fun `short text is as tilted as all of it is, whatever stands out`() {
        val tilt = 0.03f
        // Digits, with a higher one at one end and a comma below the line at the other.
        val map = TextMap(
            120,
            60,
            FloatArray(120 * 60) {
                val x = it % 120
                val y = it / 120 - 25 - tilt * x
                val top = if (x in 78..79) -2 else 0
                val bottom = if (x in 40..41) 14 else 12
                if (x in 30..80 && y >= top && y < bottom) 0.9f else 0f
            }
        )
        assertEquals(tilt, tan(textPieces(map, 120, 60).single().angle), 0.01f)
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
