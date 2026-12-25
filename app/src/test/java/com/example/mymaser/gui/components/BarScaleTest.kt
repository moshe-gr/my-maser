package com.example.mymaser.gui.components

import org.junit.Assert.assertEquals
import org.junit.Test

private const val EXACT = 0f

class BarScaleTest {

    private fun shares(vararg amounts: Double) =
        BarScale(amounts.toList()).let { scale -> scale.above to amounts.map(scale::share) }

    @Test
    fun `with nothing below zero the bars have the whole height`() {
        assertEquals(1f to listOf(0.25f, 0f, 1f), shares(50.0, 0.0, 200.0))
        assertEquals(1f to listOf(0f, 0f), shares(0.0, 0.0))
    }

    @Test
    fun `with nothing above zero they go down from the top`() {
        assertEquals(0f to listOf(1f, 0.5f, 0f), shares(-200.0, -100.0, 0.0))
    }

    @Test
    fun `an amount is as tall on either side of zero`() {
        val scale = BarScale(listOf(300.0, 100.0, -100.0))
        assertEquals(0.75f, scale.above, EXACT)
        assertEquals(0.25f, scale.share(100.0) * scale.above, 0.0001f)
        assertEquals(0.25f, scale.share(-100.0) * (1 - scale.above), 0.0001f)
    }

    @Test
    fun `a little on one side still has room to show`() {
        assertEquals(0.98f, BarScale(listOf(1_000_000.0, -1.0)).above, 0.0001f)
        assertEquals(0.02f, BarScale(listOf(-1_000_000.0, 1.0)).above, 0.0001f)
    }
}
