package com.example.mymaser

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class OnOneThreadTest {
    @Test
    fun `a test fails when the work it started does`() {
        assertThrows(IllegalStateException::class.java) {
            onOneThread { scope -> scope.launch { error("Failed") }.join() }
        }
    }

    @Test
    fun `work that's left is stopped, also when the test fails`() {
        listOf(false, true).forEach { fails ->
            var isStopped = false
            runCatching {
                onOneThread { scope ->
                    scope.launch {
                        try {
                            awaitCancellation()
                        } catch (e: CancellationException) {
                            isStopped = true
                            throw e
                        }
                    }
                    yield()
                    if (fails) throw AssertionError("Failed")
                }
            }
            assertTrue(isStopped)
        }
    }
}
