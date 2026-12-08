package com.example.mymaser.currency

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadStartTest {

    private val today = 1000L

    private fun start(firstNeeded: Long, vararg cached: LongRange?, fetchedToday: Boolean = true) =
        downloadStart(firstNeeded, today, cached.toList(), fetchedToday)

    @Test
    fun `an entry even one day older than the first rate fetches older rates`() {
        assertTrue(start(firstNeeded = 899, 900L..today)!! < 899)
        assertTrue(start(firstNeeded = 500, 900L..today)!! < 500)
    }

    @Test
    fun `a currency with no rates yet is fetched from the start`() {
        assertTrue(start(firstNeeded = 900, 900L..today, null)!! < 900)
    }

    @Test
    fun `covered history only adds the days since, once a day`() {
        assertNull(start(firstNeeded = 900, 895L..990L))
        assertEquals(986L, start(firstNeeded = 900, 895L..990L, 895L..985L, fetchedToday = false))
        assertNull(start(firstNeeded = 900, 895L..today, fetchedToday = false))
    }
}
