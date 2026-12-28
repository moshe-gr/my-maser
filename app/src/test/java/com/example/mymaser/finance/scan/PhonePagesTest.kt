package com.example.mymaser.finance.scan

import com.example.mymaser.document.PdfGlyph
import com.example.mymaser.document.ocr.GrayImage
import com.example.mymaser.document.ocr.LineScores
import com.example.mymaser.document.ocr.TextMap
import com.example.mymaser.document.ocr.TextModels
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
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

class PhonePagesTest {
    private val page = GrayImage(64, 64, FloatArray(64 * 64) { 255f })
    private val failures = mutableListOf<Throwable>()

    private fun read(
        models: NoText,
        pages: List<GrayImage?> = listOf(page),
        onPage: suspend (Int) -> Unit = {}
    ) = runBlocking { glyphsIn({ models }, pages, { it }, onPage) { failures += it } }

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
    fun `each page is told as it comes`() {
        val told = mutableListOf<Int>()
        val models = NoText()
        assertEquals(emptyList<PdfGlyph>(), read(models, List(3) { page }) { told += it })
        assertEquals(listOf(0, 1, 2), told)
        assertTrue(models.isClosed && failures.isEmpty())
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
