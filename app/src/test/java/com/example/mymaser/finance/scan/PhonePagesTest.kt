package com.example.mymaser.finance.scan

import com.example.mymaser.ai.reading.Page
import com.example.mymaser.document.PdfGlyph
import com.example.mymaser.document.ReadShare
import com.example.mymaser.document.UNREAD_GLYPH
import com.example.mymaser.document.ocr.GrayImage
import com.example.mymaser.document.ocr.LineScores
import com.example.mymaser.document.ocr.TextMap
import com.example.mymaser.document.ocr.TextModels
import com.example.mymaser.finance.statement.isStatementOn
import java.io.IOException
import java.util.Collections
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Finds no text on any page. [onFind] may fail instead. */
private class NoText(private val onFind: () -> Unit = {}) :
    TextModels,
    AutoCloseable {
    var isClosed = false
    override val alphabet = ""

    override fun find(page: GrayImage): TextMap {
        onFind()
        return TextMap(page.width, page.height, FloatArray(page.width * page.height))
    }

    override fun read(line: GrayImage): LineScores = error("There's no text to read")

    override fun close() {
        isClosed = true
    }
}

private fun GrayImage(width: Int, height: Int) =
    GrayImage(width, height, FloatArray(width * height) { 255f })

/** Finds [count] lines on every page, and nothing in any of them. */
private class BlankLines(private val count: Int) :
    TextModels,
    AutoCloseable {
    override val alphabet = ""

    override fun find(page: GrayImage): TextMap {
        val space = page.height / count
        val likelihoods = FloatArray(page.width * page.height) { index ->
            val [x, y] = index % page.width to index / page.width
            val isText = y % space in space / 3..space * 2 / 3 && x in 40..page.width - 40
            if (isText) 1f else 0f
        }
        return TextMap(page.width, page.height, likelihoods)
    }

    override fun read(line: GrayImage) = LineScores(1, floatArrayOf(1f))

    override fun close() = Unit
}

class PhonePagesTest {
    private val page = GrayImage(64, 64, FloatArray(64 * 64) { 255f })
    private val failures = mutableListOf<Throwable>()

    private fun read(
        models: NoText,
        pages: List<GrayImage?> = listOf(page),
        onRead: (ReadShare) -> Unit = {}
    ) = runBlocking { glyphsIn({ models }, pages, { it }, onRead) { failures += it } }

    @Test
    fun `a page too large for the phone is said to be unread, and nothing stays open`() {
        listOf(OutOfMemoryError(), IOException(), UnsatisfiedLinkError()).forEach { problem ->
            val models = NoText { throw problem }
            assertNull(read(models))
            assertTrue(models.isClosed)
            assertEquals(problem, failures.last())
        }
        // Also when the models themselves don't fit.
        val none = runBlocking {
            glyphsIn<NoText, GrayImage>({ throw OutOfMemoryError() }, listOf(page), { it })
        }
        assertNull(none)
    }

    @Test
    fun `a file that can't be read leaves the others read, by models opened once`() {
        val opened = mutableListOf<NoText>()

        fun each(vararg pages: Int, fail: (Int) -> Unit = {}): List<Boolean> = runBlocking {
            glyphsOfEach(
                open = { NoText().also { opened += it } },
                files = pages.toList(),
                pagesOf = { count ->
                    fail(count)
                    List(count) { page }.ifEmpty { null }
                },
                toGray = { it },
                onFailure = { failures += it }
            )
        }.map { it != null }

        assertEquals(listOf(true, false, true), each(1, 0, 2))
        assertTrue(opened.single().isClosed)
        assertEquals(
            listOf(true, false, true),
            each(1, 3, 2) { if (it == 3) throw OutOfMemoryError() }
        )
        assertEquals(1, failures.size)
        // Those past what the phone has time for, together and not each.
        assertEquals(
            listOf(true, false, true, false),
            each(MAX_SCAN_PAGES - 1, 2, 1, 1)
        )
        assertEquals(
            listOf(null, null),
            runBlocking {
                glyphsOfEach<NoText, Int, GrayImage>(
                    { throw OutOfMemoryError() },
                    listOf(1, 1),
                    { listOf(page) },
                    { it }
                )
            }
        )
    }

    @Test
    fun `a file with a page that nothing was read on isn't said to be no statement`() {
        fun print(vararg lines: String) = Page().apply {
            lines.forEachIndexed { row, line ->
                line.split("|").forEachIndexed { column, text ->
                    left(0, 50f + 30 * row, 50f + 200 * column, text.trim())
                }
            }
        }.glyphs
        val receipt = print("Donation receipt", "Amount | 180.00")
        val statement = print(
            "Date | Description | Debit | Balance",
            "01/12/2026 | Shop | 40.00 | 960.00",
            "02/12/2026 | Shop | 60.00 | 900.00",
            "03/12/2026 | Shop | 50.00 | 850.00"
        )
        assertEquals(false, isStatementOn(listOf(receipt)))
        assertEquals(null, isStatementOn(listOf(emptyList())))
        assertEquals(null, isStatementOn(listOf(receipt, emptyList())))
        assertEquals(true, isStatementOn(listOf(statement, emptyList())))
        // There is something on the page, and nobody can tell what.
        val unread = print(UNREAD_GLYPH, UNREAD_GLYPH)
        assertEquals(null, isStatementOn(listOf(unread)))
        assertEquals(null, isStatementOn(listOf(receipt, unread)))
    }

    @Test
    fun `each page is told as it comes`() {
        val told = mutableListOf<Int>()
        val models = NoText()
        assertEquals(emptyList<PdfGlyph>(), read(models, List(3) { page }) { told += it.part })
        assertEquals(listOf(0, 1, 2), told)
        assertTrue(models.isClosed && failures.isEmpty())
    }

    /** Lines are read side by side, so the last to be told isn't always the furthest. */
    private fun List<ReadShare>.highest() = mapNotNull { it.ofAll }.max()

    @Test
    fun `each line that was read is told, up to all of them`() {
        val told = Collections.synchronizedList(mutableListOf<ReadShare>())
        assertNotNull(
            runBlocking {
                glyphsIn({ BlankLines(10) }, List(2) { GrayImage(640, 640) }, { it }, told::add)
            }
        )
        assertEquals(setOf(2), told.map { it.parts }.toSet())
        repeat(2) { page ->
            val shares = told.filter { it.part == page }.map { it.read }
            assertNull(shares.first())
            // The longest lines are read first, to tell which way up the page is.
            assertEquals((6..10).map { it / 10f }, shares.drop(1).map { it!! }.sorted())
        }
        assertEquals(1f, told.highest())
    }

    @Test
    fun `of several files it's told how far it is with them all`() {
        val told = Collections.synchronizedList(mutableListOf<ReadShare>())

        fun read(vararg pages: Int) = runBlocking {
            told.clear()
            glyphsOfEach(
                { BlankLines(10) },
                pages.toList(),
                { count -> List(count) { GrayImage(640, 640) }.ifEmpty { null } },
                { it },
                told::add
            )
        }

        read(1, 0, 2)
        assertEquals(setOf(3), told.map { it.parts }.toSet())
        assertEquals(listOf(0, 1, 2), told.map { it.part }.distinct())
        assertEquals(1f, told.highest())
        // Of a single one, how far it is with its pages.
        read(2)
        assertEquals(setOf(2), told.map { it.parts }.toSet())
    }

    @Test
    fun `a page that can't be shown leaves all of them to Gemini`() {
        val models = NoText()
        assertNull(read(models, listOf(page, null)))
        assertTrue(models.isClosed)
    }

    @Test
    fun `a reading that was left isn't taken for one that failed`() {
        val models = NoText()
        assertThrows(CancellationException::class.java) {
            read(models) { throw CancellationException() }
        }
        assertTrue(models.isClosed && failures.isEmpty())
    }
}
