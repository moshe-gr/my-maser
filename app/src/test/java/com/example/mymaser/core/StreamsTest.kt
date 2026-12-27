package com.example.mymaser.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamsTest {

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
}
