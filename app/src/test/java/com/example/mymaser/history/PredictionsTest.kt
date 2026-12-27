package com.example.mymaser.history

import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PredictionsTest {

    private val zone = ZoneId.of("Asia/Jerusalem")

    private fun now(month: Int, day: Int) = ZonedDateTime.of(2026, month, day, 15, 0, 0, 0, zone)

    private fun at(year: Int, month: Int, day: Int) =
        ZonedDateTime.of(year, month, day, 12, 0, 0, 0, zone).toInstant().toEpochMilli()

    /** Salary on the 10th of Jul–Oct 2026. */
    private val salary = (7..10).map {
        History(timeStamp = at(2026, it, 10), name = "Salary", amount = 12000.0)
    }

    @Test
    fun `due on the expected day`() {
        val due = predictDueEntries(salary, emptySet(), now(11, 10)).single()
        assertEquals(DueStatus.DueNow, due.status)
        assertEquals(LocalDate.of(2026, 11, 10), due.expectedDate)
        assertEquals(12000.0, due.amount, 0.0)
        assertEquals("ILS", due.currency)
        assertEquals(false, due.isDonation)
        assertEquals(false, due.isTaxOnly)
    }

    @Test
    fun `a tax-only recurring donation is predicted as tax only`() {
        val fund = (7..10).map {
            History(
                timeStamp = at(2026, it, 10),
                name = "Fund",
                amount = 100.0,
                isDonation = true,
                isTaxOnly = true
            )
        }
        val due = predictDueEntries(fund, emptySet(), now(11, 10)).single()
        assertEquals(true, due.isTaxOnly)
        assertEquals(true, due.toPrefill().isTaxOnly)
    }

    @Test
    fun `upcoming three days before and overdue a few days after`() {
        assertEquals(
            DueStatus.Upcoming,
            predictDueEntries(salary, emptySet(), now(11, 7)).single().status
        )
        assertEquals(
            DueStatus.DueNow,
            predictDueEntries(salary, emptySet(), now(11, 12)).single().status
        )
        assertEquals(
            DueStatus.Overdue,
            predictDueEntries(salary, emptySet(), now(11, 15)).single().status
        )
    }

    @Test
    fun `nothing far from the expected day`() {
        assertTrue(predictDueEntries(salary, emptySet(), now(11, 1)).isEmpty())
        assertTrue(predictDueEntries(salary, emptySet(), now(11, 25)).isEmpty())
    }

    @Test
    fun `already logged this month means nothing is due`() {
        val logged =
            salary + History(timeStamp = at(2026, 11, 9), name = "salary", amount = 12000.0)
        assertTrue(predictDueEntries(logged, emptySet(), now(11, 12)).isEmpty())
    }

    @Test
    fun `logging an overdue entry clears it up to the last day it's offered`() {
        (13..20).forEach { day ->
            val due = predictDueEntries(salary, emptySet(), now(11, day)).single()
            val logged =
                salary + due.toNewEntry().copy(timeStamp = at(2026, 11, day)).toHistory(10F)
            assertTrue(
                "logged on the $day",
                predictDueEntries(logged, emptySet(), now(11, day)).isEmpty()
            )
        }
    }

    @Test
    fun `logging late into the next month clears it too`() {
        val rent =
            (7..10).map {
                History(
                    timeStamp = at(2026, it, 28),
                    name = "Rent",
                    amount = 1.0,
                    isDonation = true
                )
            }
        assertEquals(
            LocalDate.of(2026, 11, 28),
            predictDueEntries(rent, emptySet(), now(12, 5)).single().expectedDate
        )
        val logged =
            rent +
                History(timeStamp = at(2026, 12, 5), name = "Rent", amount = 1.0, isDonation = true)
        assertTrue(predictDueEntries(logged, emptySet(), now(12, 5)).isEmpty())
    }

    @Test
    fun `a one-off on today's day doesn't set an overdue amount`() {
        val bonus = History(timeStamp = at(2026, 8, 19), name = "Salary", amount = 2000.0)
        assertEquals(
            12000.0,
            predictDueEntries(salary + bonus, emptySet(), now(11, 19)).single().amount,
            0.0
        )
    }

    @Test
    fun `dismissed for this month is skipped`() {
        val key = predictionKey("Salary", false, YearMonth.of(2026, 11))
        assertTrue(predictDueEntries(salary, setOf(key), now(11, 10)).isEmpty())
    }

    @Test
    fun `month-end sources are found across the month boundary`() {
        val rent = listOf(
            History(timeStamp = at(2026, 8, 31), name = "Rent", amount = 1.0, isDonation = true),
            History(timeStamp = at(2026, 9, 30), name = "Rent", amount = 1.0, isDonation = true),
            History(timeStamp = at(2026, 10, 31), name = "Rent", amount = 1.0, isDonation = true)
        )
        val due = predictDueEntries(rent, emptySet(), now(11, 29)).single()
        assertEquals(LocalDate.of(2026, 11, 30), due.expectedDate)
        assertEquals(true, due.isDonation)
    }

    @Test
    fun `non-recurring sources are never predicted`() {
        val oneOff = listOf(History(timeStamp = at(2026, 10, 10), name = "Bonus", amount = 5.0))
        assertTrue(predictDueEntries(oneOff, emptySet(), now(11, 10)).isEmpty())
    }

    private val fund = (1..10).flatMap {
        listOf(
            History(timeStamp = at(2026, it, 10), name = "Fund", amount = 200.0, isDonation = true),
            History(timeStamp = at(2026, it, 21), name = "Fund", amount = 500.0, isDonation = true)
        )
    }

    @Test
    fun `each occurrence of a twice-monthly source is predicted with its own amount`() {
        val first = predictDueEntries(fund, emptySet(), now(11, 10)).single()
        assertEquals(200.0, first.amount, 0.0)
        val second = predictDueEntries(fund, emptySet(), now(11, 21)).single()
        assertEquals(LocalDate.of(2026, 11, 21), second.expectedDate)
        assertEquals(500.0, second.amount, 0.0)
    }

    @Test
    fun `skipping one occurrence keeps the other`() {
        val loggedFirst =
            fund +
                History(
                    timeStamp = at(2026, 11, 10),
                    name = "Fund",
                    amount = 200.0,
                    isDonation = true
                )
        val second = predictDueEntries(loggedFirst, emptySet(), now(11, 20)).single()
        assertTrue(predictDueEntries(loggedFirst, setOf(second.key), now(11, 20)).isEmpty())
        val first = predictDueEntries(fund, emptySet(), now(11, 10)).single()
        assertTrue(first.key != second.key)
        assertEquals(first, predictDueEntries(fund, setOf(second.key), now(11, 10)).single())
    }

    @Test
    fun `pruning keeps only nearby months`() {
        val keys = setOf(
            predictionKey("A", false, YearMonth.of(2026, 10)),
            predictionKey("A", false, YearMonth.of(2026, 11)),
            predictionKey("A", false, YearMonth.of(2026, 5))
        )
        assertEquals(2, pruneDismissed(keys, LocalDate.of(2026, 11, 10)).size)
    }
}
