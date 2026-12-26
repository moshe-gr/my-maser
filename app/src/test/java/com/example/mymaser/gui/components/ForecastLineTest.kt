package com.example.mymaser.gui.components

import com.example.mymaser.history.MonthProjection
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Test

class ForecastLineTest {

    private fun drawn(vararg balances: Double): List<Double> {
        val months = balances.mapIndexed { index, balance ->
            MonthProjection(YearMonth.of(2026, index + 1), balance)
        }
        return balancesToDraw(months).map { it.total }
    }

    @Test
    fun `a balance called clear is drawn as zero on either side of it`() {
        assertEquals(
            listOf(-0.51, 0.0, 0.0, 0.0, 0.51),
            drawn(-0.51, -0.5, 0.3, 0.5, 0.51)
        )
    }

    @Test
    fun `there's nothing to draw while nothing is called owed`() {
        assertEquals(emptyList<Double>(), drawn(-200.0, 0.3, 0.5))
    }
}
