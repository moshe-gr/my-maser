package com.example.mymaser.finance

import com.example.mymaser.ai.gemini.AiError
import com.example.mymaser.ai.gemini.AiInput
import com.example.mymaser.ai.gemini.AiResult
import com.example.mymaser.ai.gemini.MAX_FILE_BYTES
import com.example.mymaser.finance.scan.PageCover
import com.example.mymaser.finance.scan.PagePoint
import com.example.mymaser.finance.scan.ScanPage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private val TABLE = listOf(listOf("Date", "Amount"), listOf("01/12/2026", "4.00"))

private fun cover(at: Float) = PageCover(listOf(PagePoint(at, at)), 0.1f)

class SendPagesTest {
    private val sent = mutableListOf<List<AiInput.File>>()

    /** Three pages, each a byte of its own, with one, no and two covers. */
    private val asked = StatementImport.Covering(List(3) { ScanPage(byteArrayOf(it.toByte())) }, "")
        .covering(0, cover(1f)).covering(2, cover(2f)).covering(2, cover(3f))

    private fun read(
        asked: StatementImport.Covering = this.asked,
        isAiOn: () -> Boolean = { true },
        reply: AiResult<List<List<String>>> = AiResult.Success(TABLE),
        cover: (ScanPage, List<PageCover>, Int) -> ByteArray? = { page, covers, _ ->
            byteArrayOf(100, page.picture.single(), covers.size.toByte())
        }
    ) = runBlocking {
        readCovered(asked, { isAiOn() }, cover) {
            sent += it
            reply
        }
    }

    @Test
    fun `nothing is covered or sent while AI is off`() {
        val result = read(isAiOn = { false }) { _, _, _ -> error("Not asked") }
        assertEquals(AiResult.Error(AiError.Disabled), result)
        assertTrue(sent.isEmpty())
    }

    @Test
    fun `nothing is sent when AI is turned off while the pages are made`() {
        var isOn = true
        val result = read(isAiOn = { isOn }) { page, _, _ ->
            isOn = false
            page.picture
        }
        assertEquals(AiResult.Error(AiError.Disabled), result)
        assertTrue(sent.isEmpty())
    }

    @Test
    fun `a page that can't be covered stops all of them`() {
        val result = read { page, _, _ -> page.picture.takeIf { it.single() != 1.toByte() } }
        assertEquals(AiResult.Error(AiError.Failed), result)
        assertTrue(sent.isEmpty())
    }

    @Test
    fun `each page is sent once with its own covers, in order, and only as it was covered`() {
        val limits = mutableListOf<Int>()
        val covers = mutableListOf<List<PageCover>>()
        read { page, on, limit ->
            covers += on
            limits += limit
            byteArrayOf(100, page.picture.single())
        }
        assertEquals(asked.covers, covers)
        assertEquals(List(3) { MAX_FILE_BYTES / 3 }, limits)
        val files = sent.single()
        assertEquals(List(3) { listOf<Byte>(100, it.toByte()) }, files.map { it.bytes.toList() })
        assertEquals(setOf("image/jpeg"), files.map { it.mimeType }.toSet())
    }

    @Test
    fun `nothing is made of a page that's left out, however it's covered`() {
        val covered = mutableListOf<Int>()
        val limits = mutableSetOf<Int>()
        val part = asked.copy(pagesInAll = 12).skipping(0, isSkipped = true)
        val table = read(part) { page, _, limit ->
            covered += page.picture.single().toInt()
            limits += limit
            byteArrayOf(100, page.picture.single())
        }
        assertEquals(listOf(1, 2), covered)
        assertEquals(setOf(MAX_FILE_BYTES / 2), limits)
        assertEquals(listOf<Byte>(1, 2), sent.single().map { it.bytes.last() })
        // The review says how many of the document's pages it lacks.
        val some = (table as AiResult.Success).value
        assertEquals(10 to true, some.leftOut to some.mayOverlap)
        val one = (read(asked.keepingOnly(1)) as AiResult.Success).value
        assertEquals(2 to false, one.leftOut to one.mayOverlap)
        assertEquals(0, (read() as AiResult.Success).value.leftOut)
    }

    @Test
    fun `nothing is sent when all of the pages are left out`() {
        val none = (0..2).fold(asked) { left, page -> left.skipping(page, isSkipped = true) }
        assertEquals(AiResult.Error(AiError.Failed), read(none) { _, _, _ -> error("Not sent") })
        assertTrue(sent.isEmpty())
    }

    @Test
    fun `a table is known to be of pictures, and a reply without one is a failure`() {
        val table = (read() as AiResult.Success).value
        assertEquals(TABLE to true, table.rows to table.isFromPictures)
        val busy = AiResult.Error(AiError.Busy)
        assertEquals(busy, read(reply = busy))
        listOf(emptyList(), listOf(listOf("Receipt", ""))).forEach {
            assertEquals(AiResult.Error(AiError.Failed), read(reply = AiResult.Success(it)))
        }
    }
}
