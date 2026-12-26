package com.example.mymaser.finance

import com.example.mymaser.finance.data.FinanceDao
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private typealias Change = suspend (FinanceDao) -> Boolean

class ChangeKeeperTest {

    private val first: Change = { true }
    private val second: Change = { true }
    private val third: Change = { true }

    private val tried = mutableListOf<Pair<Int, Change>>()

    /** What there's no room for now, and what has nothing left to change. */
    private val refused = mutableSetOf<Change>()
    private val pointless = mutableSetOf<Change>()

    /** Holds up what's being saved until it's completed. */
    private var hold: CompletableDeferred<Unit>? = null
    private var version = 0
    private var saved = 0

    /** Runs at once, up to what's held up. */
    private val scope = CoroutineScope(Dispatchers.Unconfined)

    private val keeper = ChangeKeeper(
        scope,
        save = { version, change ->
            tried += version to change
            hold?.await()
            if (change in refused) null else change !in pointless
        },
        dataVersion = { version },
        onSaved = { saved++ },
        retryDelayMs = 0
    )

    private val asks get() = keeper.hasUnsaved.value
    private val triedChanges get() = tried.map { it.second }

    private fun keep(vararg changes: Change) =
        changes.forEach { keeper.keep(affectsImports = true, it) }

    private fun whileHeldUp(work: () -> Unit) {
        val held = CompletableDeferred<Unit>().also { hold = it }
        work()
        hold = null
        held.complete(Unit)
    }

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun `a change that couldn't be saved is asked about and can be tried again as it was`() {
        refused += first
        keep(first)
        assertTrue(asks)
        assertEquals(0, saved)

        refused.clear()
        version++
        keeper.retry()
        // Of the data it was made in, whatever there is now.
        assertEquals(listOf(0 to first, 0 to first), tried)
        assertEquals(1, saved)
        assertFalse(asks)
    }

    @Test
    fun `a later change never goes ahead of one that waits`() {
        refused += first
        keep(first, second)
        keeper.retry()
        assertTrue(asks)
        assertTrue(second !in triedChanges)

        refused.clear()
        tried.clear()
        keep(third)
        assertEquals(listOf(first, second, third), triedChanges)
        assertEquals(3, saved)
        assertFalse(asks)
    }

    @Test
    fun `only what's left after one that fails waits`() {
        refused += listOf(first, second)
        keep(first, second, third)
        refused -= first
        keeper.retry()
        assertTrue(asks)
        assertEquals(1, saved)

        refused.clear()
        tried.clear()
        keeper.retry()
        assertEquals(listOf(second, third), triedChanges)
    }

    @Test
    fun `nothing is asked while it's tried again, until it fails`() {
        refused += first
        keep(first)
        whileHeldUp {
            keeper.retry()
            assertFalse(asks)
        }
        assertTrue(asks)
    }

    @Test
    fun `a change is saved once, however often it's tried again at the same time`() {
        refused += first
        keep(first)
        refused.clear()
        tried.clear()
        whileHeldUp {
            keeper.retry()
            keeper.retry()
            keep(second)
        }
        assertEquals(listOf(first, second), triedChanges)
        assertEquals(2, saved)
        assertFalse(asks)
    }

    @Test
    fun `changes made while another is being saved are kept behind it when it fails`() {
        refused += first
        whileHeldUp { keep(first, second) }
        assertTrue(asks)
        assertTrue(second !in triedChanges)
        refused.clear()
        tried.clear()
        keeper.retry()
        assertEquals(listOf(first, second), triedChanges)
    }

    @Test
    fun `one that waits with nothing left to change makes way for those behind it`() {
        refused += first
        keep(first, second)
        refused.clear()
        pointless += first
        tried.clear()
        keeper.retry()
        assertEquals(listOf(first, second), triedChanges)
        // Only the second one changed anything.
        assertEquals(1, saved)
        assertFalse(asks)
    }

    @Test
    fun `giving up gives up all that wait, and the next is saved`() {
        refused += first
        keep(first, second)
        keeper.giveUp()
        assertFalse(asks)
        tried.clear()
        keep(third)
        assertEquals(listOf(third), triedChanges)
        assertEquals(1, saved)
    }

    @Test
    fun `an import hears only of changes it goes by, once they're saved`() {
        var heard = 0
        scope.launch { keeper.importsAffected.collect { heard++ } }
        refused += first
        keep(first)
        keeper.keep(affectsImports = false, second)
        assertEquals(0, heard)
        refused.clear()
        keeper.retry()
        assertEquals(2, saved)
        assertEquals(1, heard)
    }
}
