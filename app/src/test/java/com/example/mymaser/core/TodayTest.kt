package com.example.mymaser.core

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test

private val JERUSALEM = ZoneId.of("Asia/Jerusalem")
private val DAY = LocalDate.of(2026, 12, 1)

class TodayTest {

    /** A clock that says [start] when it's first read, and goes on from there. */
    private fun clockFrom(start: ZonedDateTime): () -> Instant {
        val shift by lazy { Duration.between(Instant.now(), start.toInstant()) }
        return { Instant.now() + shift }
    }

    @Test
    fun `the day moves on at midnight by itself`() = runBlocking {
        val clock = clockFrom(DAY.atTime(23, 59, 59, 800_000_000).atZone(JERUSALEM))
        val days = withTimeout(10_000) { todayFlow(flowOf(JERUSALEM), clock).take(2).toList() }
        assertEquals(listOf(DAY, DAY.plusDays(1)), days)
    }

    @Test
    fun `the day follows the time zone`() = runBlocking {
        val zones = MutableStateFlow(JERUSALEM)
        val clock = clockFrom(DAY.atTime(20, 0).atZone(JERUSALEM))
        val days = withTimeout(10_000) {
            todayFlow(zones, clock)
                .onEach { zones.value = ZoneId.of("Asia/Tokyo") }
                .take(2).toList()
        }
        assertEquals(listOf(DAY, DAY.plusDays(1)), days)
    }

    @Test
    fun `the day is the one of the zone, not of the clock in London`() = runBlocking {
        val clock = clockFrom(DAY.atTime(1, 0).atZone(JERUSALEM))
        assertEquals(DAY, todayFlow(flowOf(JERUSALEM), clock).first())
    }
}
