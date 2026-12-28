package com.example.mymaser.finance

import com.example.mymaser.finance.statement.StatementRead
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KeptWorkTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
    private val kept = KeptWork<String>(scope)
    private var times = 0
    private val pages = CompletableDeferred<String>()

    /** Shows what was read of the file, whose name stands for its hash as well. */
    private val queue = StatementQueue(scope) { file ->
        val read = kept.of(file.name.orEmpty()) {
            times++
            pages.await()
        }
        StatementImport.Failed(StatementRead.Reason.Locked, read)
    }

    @After
    fun stop() = scope.cancel()

    private fun add(name: String) = queue.add(listOf({ StatementFile(ByteArray(0), name) }))

    private val shown get() = (queue.state.value as? StatementImport.Failed)?.layout

    @Test
    fun `a reading goes on when other data changes, and isn't begun again`() {
        add("a")
        repeat(3) { assertTrue(queue.startOver()) }
        assertEquals(1, times)
        pages.complete("pages")
        assertEquals("pages" to 1, shown to times)
    }

    @Test
    fun `another document is read by itself, also after the one before it was left`() {
        pages.complete("pages")
        add("a")
        add("b")
        queue.next()
        assertEquals("pages" to 2, shown to times)
        // The same file once more, after it was let go of.
        kept.forget()
        add("b")
        queue.next()
        assertEquals(3, times)
    }

    @Test
    fun `a reading that isn't needed any more is stopped`() {
        var isStopped = false
        queue.run {
            KeptWork<Unit>(scope).also { reading = it }.of("a") {
                try {
                    awaitCancellation()
                } finally {
                    isStopped = true
                }
            }
            StatementImport.Idle
        }
        reading?.forget()
        assertTrue(isStopped)
    }

    private var reading: KeptWork<Unit>? = null
}
