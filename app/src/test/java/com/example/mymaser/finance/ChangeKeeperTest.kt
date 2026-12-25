package com.example.mymaser.finance

import com.example.mymaser.finance.data.FinanceDao
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private typealias Change = suspend (FinanceDao) -> Boolean

class ChangeKeeperTest {

    private val first: Change = { true }
    private val second: Change = { true }
    private val third: Change = { true }

    private val tried = mutableListOf<Pair<Int, Change>>()

    /** What there's no room for now. */
    private val refused = mutableSetOf<Change>()
    private var isAnythingChanged = true
    private var whileSaving = {}
    private var version = 0
    private var saved = 0

    private val keeper = ChangeKeeper(
        run = { runBlocking { it() } },
        save = { version, change ->
            tried += version to change
            whileSaving()
            if (change in refused) null else isAnythingChanged
        },
        dataVersion = { version }
    )

    private val unsaved get() = keeper.unsaved.value

    private fun keep(vararg changes: Change) = changes.forEach { keeper.keep(it) { saved++ } }

    @Test
    fun `a change that couldn't be saved is told and can be tried again as it was`() {
        refused += first
        keep(first)
        assertEquals(listOf(first), unsaved.map { it.change })
        assertEquals(0, saved)

        refused.clear()
        version++
        keeper.retry()
        // Of the data it was made in, whatever there is now.
        assertEquals(listOf(0 to first, 0 to first), tried)
        assertEquals(1, saved)
        assertTrue(unsaved.isEmpty())
    }

    @Test
    fun `a later change never goes ahead of one that waits`() {
        refused += first
        keep(first, second)
        assertEquals(listOf(first, second), unsaved.map { it.change })
        keeper.retry()
        assertEquals(listOf(first, second), unsaved.map { it.change })
        assertTrue(tried.none { it.second == second })

        refused.clear()
        tried.clear()
        keep(third)
        assertEquals(listOf(first, second, third), tried.map { it.second })
        assertEquals(3, saved)
        assertTrue(unsaved.isEmpty())
    }

    @Test
    fun `only what's left after one that fails waits`() {
        refused += listOf(first, second)
        keep(first, second, third)
        refused -= first
        keeper.retry()
        assertEquals(listOf(second, third), unsaved.map { it.change })
        assertEquals(1, saved)
    }

    @Test
    fun `one that fails again at once isn't the same as before, so it's told again`() {
        refused += first
        keep(first)
        val told = unsaved
        keeper.retry()
        assertEquals(1, unsaved.size)
        assertNotEquals(told, unsaved)
    }

    @Test
    fun `giving up what was told leaves the way free for the next`() {
        refused += first
        keep(first)
        keeper.giveUp(unsaved)
        keep(second)
        assertEquals(1, saved)
        assertTrue(unsaved.isEmpty())
    }

    @Test
    fun `one given up while it's being saved doesn't come back`() {
        refused += listOf(first, second)
        keep(first)
        whileSaving = { keeper.giveUp(unsaved) }
        keep(second)
        assertEquals(listOf(second), unsaved.map { it.change })
        assertEquals(listOf(first, first, second), tried.map { it.second })
    }

    @Test
    fun `one given up while another is being saved isn't saved`() {
        refused += listOf(first, second)
        keep(first, second)
        refused.clear()
        whileSaving = { keeper.giveUp(unsaved) }
        keeper.retry()
        assertEquals(1, saved)
        assertTrue(tried.none { it.second == second })
        assertTrue(unsaved.isEmpty())
    }

    @Test
    fun `giving up what was told before gives up the same change told again`() {
        refused += first
        keep(first)
        val told = unsaved
        keeper.retry()
        keeper.giveUp(told)
        assertTrue(unsaved.isEmpty())
    }

    @Test
    fun `nothing to change isn't a failure`() {
        isAnythingChanged = false
        keep(first)
        assertTrue(unsaved.isEmpty())
        assertEquals(0, saved)
    }
}
