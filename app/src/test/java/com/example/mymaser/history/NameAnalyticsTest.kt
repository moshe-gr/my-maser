package com.example.mymaser.history

import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NameAnalyticsTest {

    private val zone = ZoneId.of("Asia/Jerusalem")
    private val now = ZonedDateTime.of(2026, 11, 10, 15, 30, 0, 0, zone)

    private fun at(year: Int, month: Int, day: Int) =
        ZonedDateTime.of(year, month, day, 12, 0, 0, 0, zone).toInstant().toEpochMilli()

    private fun donation(name: String, time: Long, amount: Double) =
        History(timeStamp = time, name = name, amount = amount, isDonation = true)

    private fun income(name: String, time: Long, amount: Double, percentage: Float = 10F) =
        History(timeStamp = time, name = name, amount = amount, maserPercentage = percentage)

    private val charity = listOf(
        donation("Charity", at(2026, 11, 2), 100.0),
        donation("charity ", at(2026, 6, 1), 300.0),
        donation("Charity", at(2025, 11, 5), 50.0),
        donation("Charity", at(2025, 3, 1), 150.0),
        donation("Other", at(2026, 11, 3), 100.0),
        income("Charity", at(2026, 11, 4), 9999.0)
    )

    private fun analytics(period: SummaryPeriod, history: List<History> = charity) =
        computeNameAnalytics(history, history.first(), period, now)

    @Test
    fun `this year totals merge name spellings and ignore other types`() {
        val result = analytics(SummaryPeriod.ThisYear)
        assertEquals(400.0, result.total, 0.001)
        assertEquals(2, result.count)
        assertEquals(200.0, result.average, 0.001)
        assertEquals(300.0, result.highest!!, 0.001)
        assertEquals(100.0, result.lowest!!, 0.001)
        assertEquals(at(2026, 6, 1), result.firstTime)
        assertEquals(at(2026, 11, 2), result.lastTime)
    }

    @Test
    fun `this year compares with last year up to the same date`() {
        val result = analytics(SummaryPeriod.ThisYear)
        assertEquals(200.0, result.previousTotal!!, 0.001)
        assertEquals(1.0, result.change!!, 0.001)
    }

    @Test
    fun `share is against all entries of the same type`() {
        assertEquals(0.8, analytics(SummaryPeriod.ThisYear).shareOfType!!, 0.001)
    }

    @Test
    fun `this month and last year use calendar boundaries`() {
        assertEquals(100.0, analytics(SummaryPeriod.ThisMonth).total, 0.001)
        assertEquals(200.0, analytics(SummaryPeriod.LastYear).total, 0.001)
    }

    @Test
    fun `all time has no comparison`() {
        val result = analytics(SummaryPeriod.AllTime)
        assertEquals(600.0, result.total, 0.001)
        assertNull(result.previousTotal)
        assertNull(result.change)
    }

    @Test
    fun `no previous amount means no change figure`() {
        val history = listOf(donation("New", at(2026, 11, 1), 10.0))
        assertNull(analytics(SummaryPeriod.ThisYear, history).change)
    }

    @Test
    fun `the month in progress isn't compared with a whole one`() {
        val history = (0..1).map { donation("Fund", at(2026, 11 - it, 1), 10.0) }
        assertNull(analytics(SummaryPeriod.ThisMonth, history).change)
    }

    @Test
    fun `an empty period has zero totals and no extremes`() {
        val history = listOf(donation("Old", at(2020, 1, 1), 10.0))
        val result = analytics(SummaryPeriod.ThisYear, history)
        assertEquals(0, result.count)
        assertEquals(0.0, result.average, 0.001)
        assertNull(result.highest)
        assertNull(result.shareOfType)
    }

    @Test
    fun `last 12 months ends with the current month`() {
        val monthly = analytics(SummaryPeriod.ThisYear).monthly
        assertEquals(12, monthly.size)
        assertEquals(YearMonth.of(2025, 12), monthly.first().month)
        assertEquals(YearMonth.of(2026, 11), monthly.last().month)
        assertEquals(100.0, monthly.last().total, 0.001)
        assertEquals(300.0, monthly.first { it.month == YearMonth.of(2026, 6) }.total, 0.001)
    }

    @Test
    fun `last 12 months period compares with the 12 months before`() {
        val result = analytics(SummaryPeriod.Last12Months)
        assertEquals(400.0, result.total, 0.001)
        assertEquals(200.0, result.previousTotal!!, 0.001)
    }

    @Test
    fun `maser effect uses each entry's own percentage`() {
        val history = listOf(
            income("Salary", at(2026, 10, 10), 1000.0, percentage = 10F),
            income("Salary", at(2026, 9, 10), 1000.0, percentage = 20F)
        )
        assertEquals(300.0, analytics(SummaryPeriod.ThisYear, history).maserEffect, 0.001)
    }

    @Test
    fun `monthly entries on the same day are recurring`() {
        val history = (1..5).map { income("Salary", at(2026, 11 - it, 9 + it % 2), 1000.0) }
        val recurrence = detectRecurrences(history, now).single()
        assertTrue(recurrence.typicalDay in 9..10)
        assertEquals(LocalDate.of(2026, 11, recurrence.typicalDay), recurrence.nextExpected)
    }

    @Test
    fun `once paid this month the next expected date is next month`() {
        val history = (0..3).map { income("Salary", at(2026, 11 - it, 1), 1000.0) }
        assertEquals(
            LocalDate.of(2026, 12, 1),
            detectRecurrences(history, now).single().nextExpected
        )
    }

    @Test
    fun `a payment across the month boundary counts for the occurrence it belongs to`() {
        val paidEarly =
            (6..10).map { income("Rent", at(2026, it, 1), 1.0) } +
                income("Rent", at(2026, 10, 31), 1.0)
        assertEquals(
            LocalDate.of(2026, 12, 1),
            detectRecurrences(paidEarly, now).single().nextExpected
        )

        val paidLate =
            (6..9).map { income("Rent", at(2026, it, 30), 1.0) } +
                income("Rent", at(2026, 11, 1), 1.0)
        assertEquals(
            LocalDate.of(2026, 11, 30),
            detectRecurrences(paidLate, now).single().nextExpected
        )
    }

    @Test
    fun `month-end payments wrap around and clamp to short months`() {
        val history = listOf(
            income("Rent", at(2026, 8, 31), 1.0),
            income("Rent", at(2026, 9, 30), 1.0),
            income("Rent", at(2026, 10, 1), 1.0)
        )
        val recurrence = detectRecurrences(history, now).single()
        assertTrue(recurrence.typicalDay in listOf(30, 31, 1))
    }

    @Test
    fun `scattered or rare entries are not recurring`() {
        val scattered = listOf(
            income("Gig", at(2026, 10, 2), 1.0),
            income("Gig", at(2026, 9, 15), 1.0),
            income("Gig", at(2026, 8, 25), 1.0)
        )
        assertTrue(detectRecurrences(scattered, now).isEmpty())
        assertTrue(detectRecurrences(scattered.take(2), now).isEmpty())
    }

    @Test
    fun `a source that stopped months ago is no longer recurring`() {
        val stopped = (1..4).map { income("Salary", at(2026, it, 10), 1000.0) }
        assertTrue(detectRecurrences(stopped, now).isEmpty())
    }

    @Test
    fun `one missed month still counts as recurring`() {
        val history = (7..9).map { income("Salary", at(2026, it, 10), 1000.0) }
        assertEquals(1, detectRecurrences(history, now).size)
    }

    private val twiceMonthly = (1..10).flatMap {
        listOf(
            donation("Fund", at(2026, it, 10), 200.0),
            donation("Fund", at(2026, it, 21 + it % 3), 500.0)
        )
    }

    @Test
    fun `a source paid twice a month recurs on both days`() {
        val recurrences = detectRecurrences(twiceMonthly, now)
        assertEquals(listOf(10, 22), recurrences.map { it.typicalDay })
        assertEquals(LocalDate.of(2026, 11, 10), recurrences[0].nextExpected)
        assertEquals(LocalDate.of(2026, 11, 22), recurrences[1].nextExpected)
        assertTrue(recurrences[0].entries.all { it.amount == 200.0 })
        assertTrue(recurrences[1].entries.all { it.amount == 500.0 })
    }

    @Test
    fun `a second day that stopped is dropped`() {
        val stoppedSecond =
            twiceMonthly.filter { it.amount == 200.0 || it.timeStamp < at(2026, 6, 1) }
        val recurrence = detectRecurrences(stoppedSecond, now).single()
        assertEquals(10, recurrence.typicalDay)
        assertTrue(recurrence.entries.all { it.amount == 200.0 })
    }

    @Test
    fun `weekly entries are not monthly occurrences`() {
        val weekly = (0..40).map { income("Gig", at(2026, 1, 4) + it * 7 * 86_400_000L, 1.0) }
        assertTrue(detectRecurrences(weekly, now).isEmpty())
    }

    @Test
    fun `csv has a header, oldest first rows and escaped names`() {
        val csv = entriesToCsv(
            listOf(
                donation("Fund \"A\", Inc", at(2026, 11, 2), 12.5),
                income("=SUM(A1)", at(2026, 10, 1), 1000.0, percentage = 20F)
            ),
            zone
        ).lines()
        assertEquals(
            "date,name,type,amount,currency,original_amount,original_currency," +
                "maser_percentage,maser_effect,tax_only,tax_credit,receipt_number,note,to_take_care_of,remind_on",
            csv[0]
        )
        assertEquals(
            "2026-10-01 12:00,\"'=SUM(A1)\",income,1000.00,ILS,1000.00,ILS,20.00,200.00,false,false,\"\",\"\",false,",
            csv[1]
        )
        assertEquals(
            "2026-11-02 12:00,\"Fund \"\"A\"\", Inc\",donation,12.50,ILS,12.50,ILS,10.00,-12.50,false,false,\"\",\"\",false,",
            csv[2]
        )
    }

    @Test
    fun `csv lists the stored amount next to the converted one`() {
        val stored = income("Salary", at(2026, 10, 1), 1000.0).copy(id = 7, currency = "USD")
        val shown = stored.copy(amount = 3700.0, currency = "ILS")
        val csv = entriesToCsv(listOf(shown), zone) { stored }.lines()
        assertEquals(
            "2026-10-01 12:00,\"Salary\",income,3700.00,ILS,1000.00,USD,10.00,370.00,false,false,\"\",\"\",false,",
            csv[1]
        )
    }

    @Test
    fun `csv has the tax flags, receipt number and note`() {
        val entry =
            donation("Hospital", at(2026, 11, 2), 100.0).copy(
                isTaxOnly = true,
                taxCredit = true,
                receipt = "10234",
                note = "=ask",
                followUp = true,
                followUpOn = LocalDate.of(2026, 11, 15).toEpochDay()
            )
        val csv = entriesToCsv(listOf(entry), zone).lines()
        assertEquals(
            "2026-11-02 12:00,\"Hospital\",donation,100.00,ILS,100.00,ILS,10.00,0.00,true,true,\"10234\",\"'=ask\",true,2026-11-15",
            csv[1]
        )
    }
}
