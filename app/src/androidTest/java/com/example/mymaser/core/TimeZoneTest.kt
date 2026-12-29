package com.example.mymaser.core

import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.time.ZoneId
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TimeZoneTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private fun setTimeZone(zone: ZoneId) {
        val output = instrumentation.uiAutomation
            .executeShellCommand("cmd alarm set-timezone ${zone.id}")
        ParcelFileDescriptor.AutoCloseInputStream(output).use {
            while (it.read() != -1) {
                // It's done once its output ends.
            }
        }
    }

    @Test
    fun theTimeZoneFollowsThePhone() = runBlocking<Unit> {
        val before = ZoneId.systemDefault()
        val other = listOf("Asia/Tokyo", "America/New_York").map(ZoneId::of).first { it != before }
        val zones = Channel<ZoneId>(Channel.UNLIMITED)
        val listening = launch {
            instrumentation.targetContext.timeZoneFlow().collect { zones.send(it) }
        }
        try {
            assertEquals(before, withTimeout(10_000) { zones.receive() })
            setTimeZone(other)
            assertEquals(other, withTimeout(10_000) { zones.receive() })
        } finally {
            listening.cancel()
            setTimeZone(before)
            // This process hears of it only later, and the next test must not start before that.
            awaitTimeZone(before)
        }
    }

    private suspend fun awaitTimeZone(zone: ZoneId) = withTimeout(10_000) {
        while (ZoneId.systemDefault() != zone) delay(20)
    }
}
