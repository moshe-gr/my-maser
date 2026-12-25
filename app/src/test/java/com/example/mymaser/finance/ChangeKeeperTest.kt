package com.example.mymaser.finance

import com.example.mymaser.finance.data.FinanceDao
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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

    private val change: suspend (FinanceDao) -> Boolean = { true }

    private fun keep() = keeper.keep(change) { saved++ }

    @Test
    fun `a change that couldn't be saved is told and can be tried again as it was`() {
        keep()
        val unsaved = keeper.unsaved.value!!
        assertEquals(0, saved)

        keeper.seen(unsaved)
        assertNull(keeper.unsaved.value)

        result = true
        unsaved.retry()
        assertEquals(listOf(change, change), tried)
        assertEquals(1, saved)
        assertNull(keeper.unsaved.value)
    }

    @Test
    fun `one that fails again is told again`() {
        keep()
        val first = keeper.unsaved.value!!
        keeper.seen(first)
        first.retry()
        assertNotNull(keeper.unsaved.value)
        // The one seen before isn't this one.
        keeper.seen(first)
        assertNotNull(keeper.unsaved.value)
    }

    @Test
    fun `nothing to change isn't a failure`() {
        result = false
        keep()
        assertNull(keeper.unsaved.value)
        assertEquals(0, saved)
    }

    @Test
    fun `it isn't tried again on data that replaced what it was for`() {
        keep()
        val unsaved = keeper.unsaved.value!!
        version++
        result = true
        unsaved.retry()
        assertEquals(1, tried.size)
        assertEquals(0, saved)
    }
}
