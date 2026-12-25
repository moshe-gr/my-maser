package com.example.mymaser.finance

import com.example.mymaser.finance.data.FinanceDao
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChangeKeeperTest {

    private val tried = mutableListOf<suspend (FinanceDao) -> Boolean>()
    private var result: Boolean? = null
    private var version = 0
    private var saved = 0

    private val keeper = ChangeKeeper(
        run = { runBlocking { it() } },
        save = {
            tried += it
            result
        },
        dataVersion = { version }
    )

    private val first: suspend (FinanceDao) -> Boolean = { true }
    private val second: suspend (FinanceDao) -> Boolean = { true }

    private val unsaved get() = keeper.unsaved.value

    private fun keep(change: suspend (FinanceDao) -> Boolean = first) =
        keeper.keep(change) { saved++ }

    @Test
    fun `a change that couldn't be saved is told and can be tried again as it was`() {
        keep()
        assertEquals(listOf(first), unsaved.map { it.change })
        assertEquals(0, saved)

        result = true
        keeper.retry(unsaved)
        assertEquals(listOf(first, first), tried)
        assertEquals(1, saved)
        assertTrue(unsaved.isEmpty())
    }

    @Test
    fun `another that fails doesn't take its place, and both are tried again in order`() {
        keep(first)
        keep(second)
        assertEquals(listOf(first, second), unsaved.map { it.change })

        keeper.retry(unsaved)
        assertEquals(listOf(first, second), unsaved.map { it.change })

        result = true
        keeper.retry(unsaved)
        assertEquals(listOf(first, second), tried.takeLast(2))
        assertEquals(2, saved)
        assertTrue(unsaved.isEmpty())
    }

    @Test
    fun `one that fails again at once isn't the same as before, so it's told again`() {
        keep()
        val told = unsaved
        keeper.retry(told)
        assertEquals(1, unsaved.size)
        assertNotEquals(told, unsaved)
    }

    @Test
    fun `giving up what was told leaves one that failed since`() {
        keep(first)
        val told = unsaved
        keep(second)
        keeper.giveUp(told)
        assertEquals(listOf(second), unsaved.map { it.change })
    }

    @Test
    fun `nothing to change isn't a failure`() {
        result = false
        keep()
        assertTrue(unsaved.isEmpty())
        assertEquals(0, saved)
    }

    @Test
    fun `it isn't tried again on data that replaced what it was for`() {
        keep()
        version++
        result = true
        keeper.retry(unsaved)
        assertEquals(1, tried.size)
        assertEquals(0, saved)
        assertTrue(unsaved.isEmpty())
    }
}
