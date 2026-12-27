package com.example.mymaser.document

import com.example.mymaser.ai.MAX_FILE_BYTES
import com.example.mymaser.ai.TEXT_ROOM_BYTES
import com.example.mymaser.ai.documentTimeStamp
import com.example.mymaser.core.copyAtMost
import com.example.mymaser.core.readAtMost
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedFilesTest {

    @Test
    fun `photos and pdfs are supported, other files are not`() {
        assertTrue(isSupportedMimeType("image/jpeg"))
        assertTrue(isSupportedMimeType("application/pdf"))
        assertFalse(isSupportedMimeType("text/plain"))
        assertFalse(isSupportedMimeType("application/zip"))
        assertFalse(isSupportedMimeType(null))
    }

    @Test
    fun `reads up to the limit and rejects anything larger`() {
        val data = ByteArray(10_000) { it.toByte() }
        assertArrayEquals(data, readAtMost(ByteArrayInputStream(data), 10_000))
        assertNull(readAtMost(ByteArrayInputStream(data), 9_999))
        assertEquals(0, readAtMost(ByteArrayInputStream(ByteArray(0)), 10)!!.size)
    }

    @Test
    fun `a copy stops before it passes the limit`() {
        val data = ByteArray(20_000) { it.toByte() }
        val whole = ByteArrayOutputStream()
        assertTrue(copyAtMost(ByteArrayInputStream(data), whole, 20_000))
        assertArrayEquals(data, whole.toByteArray())
        val cut = ByteArrayOutputStream()
        assertFalse(copyAtMost(ByteArrayInputStream(data), cut, 19_999))
        assertTrue(cut.size() <= 19_999)
    }

    @Test
    fun `document dates land at local noon, undated ones at now`() {
        val zone = ZoneId.of("Asia/Jerusalem")
        val expected = ZonedDateTime.of(2026, 10, 31, 12, 0, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals(expected, documentTimeStamp(LocalDate.of(2026, 10, 31), zone, nowMillis = 5))
        assertEquals(5L, documentTimeStamp(null, zone, nowMillis = 5))
    }

    @Test
    fun `only content another app offers may be read from a share`() {
        val own = "com.example.mymaser"
        assertTrue(isShareableUri("content", "com.android.providers.media.documents", own))
        assertFalse(isShareableUri("file", null, own))
        assertFalse(isShareableUri("content", own, own))
        assertFalse(isShareableUri("content", "$own.fileprovider", own))
        assertFalse(isShareableUri("content", null, own))
    }

    @Test
    fun `a scan has no type of its own and is read as a pdf`() {
        assertEquals("application/pdf", scannedMimeType("file"))
        assertNull(scannedMimeType("content"))
        assertNull(scannedMimeType(null))
    }

    @Test
    fun `the most files allowed still fit Gemini's request limit once encoded`() {
        val encoded = (MAX_FILE_BYTES + 2) / 3 * 4
        assertTrue("$encoded", encoded + TEXT_ROOM_BYTES <= 20_000_000)
    }
}
