package com.example.mymaser.ai.reading

import com.example.mymaser.ai.gemini.MAX_FILE_BYTES
import com.example.mymaser.ai.gemini.TEXT_ROOM_BYTES
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedContentTest {

    @Test
    fun `document dates land at local noon, undated ones at now`() {
        val zone = ZoneId.of("Asia/Jerusalem")
        val expected = ZonedDateTime.of(2026, 10, 31, 12, 0, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals(expected, documentTimeStamp(LocalDate.of(2026, 10, 31), zone, nowMillis = 5))
        assertEquals(5L, documentTimeStamp(null, zone, nowMillis = 5))
    }

    @Test
    fun `the most files allowed still fit Gemini's request limit once encoded`() {
        val encoded = (MAX_FILE_BYTES + 2) / 3 * 4
        assertTrue("$encoded", encoded + TEXT_ROOM_BYTES <= 20_000_000)
    }
}
