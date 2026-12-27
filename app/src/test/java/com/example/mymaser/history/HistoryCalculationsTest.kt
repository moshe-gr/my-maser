package com.example.mymaser.history

import com.example.mymaser.core.formatAmountInput
import com.example.mymaser.core.sanitizeAmountInput
import java.time.DayOfWeek
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryCalculationsTest {

    private val zone = ZoneId.of("Asia/Jerusalem")
    private val now = ZonedDateTime.of(2026, 11, 10, 15, 30, 0, 0, zone)

    private fun at(year: Int, month: Int, day: Int, hour: Int = 12) =
        ZonedDateTime.of(year, month, day, hour, 0, 0, 0, zone).toInstant().toEpochMilli()

    private fun donation(time: Long, amount: Double = 10.0) =
        History(timeStamp = time, amount = amount, isDonation = true)

    @Test
    fun `month range covers whole days and excludes next month`() {
        val range = monthRange(now)
        assertTrue(at(2026, 11, 1, 0) in range)
        assertTrue(at(2026, 11, 30, 23) in range)
        assertFalse(at(2026, 10, 31, 23) in range)
        assertFalse(at(2026, 12, 1, 0) in range)
    }

    @Test
    fun `year and previous year ranges meet without overlap`() {
        assertEquals(previousYearRange(now).endExclusive, yearRange(now).start)
        assertTrue(at(2026, 1, 1, 0) in yearRange(now))
        assertFalse(at(2026, 1, 1, 0) in previousYearRange(now))
        assertTrue(at(2025, 12, 31, 23) in previousYearRange(now))
    }

    @Test
    fun `month stats stay on current month when computed repeatedly`() {
        val history = listOf(donation(at(2026, 11, 2), 30.0), donation(at(2026, 12, 2), 99.0))
        val first = computeHomeStats(history, now)
        val second = computeHomeStats(history, now)
        assertEquals(30.0, first.donatedThisMonth, 0.001)
        assertEquals(first, second)
    }

    @Test
    fun `stats count only donations`() {
        val history = listOf(
            donation(at(2026, 11, 2), 30.0),
            History(timeStamp = at(2026, 11, 3), amount = 500.0, isDonation = false),
            donation(at(2024, 5, 2), 20.0)
        )
        val stats = computeHomeStats(history, now)
        assertEquals(30.0, stats.donatedThisMonth, 0.001)
        assertEquals(30.0, stats.donatedThisYear, 0.001)
        assertEquals(50.0, stats.donatedTotal, 0.001)
    }

    @Test
    fun `tax-only donations have no maser effect`() {
        assertEquals(0.0, maserDelta(50.0, isDonation = true, isTaxOnly = true), 0.001)
        assertEquals(0.0, donation(at(2026, 11, 2), 50.0).copy(isTaxOnly = true).maserDelta, 0.001)
    }

    @Test
    fun `home stats leave out tax-only donations`() {
        val history = listOf(
            donation(at(2026, 11, 2), 30.0),
            donation(at(2026, 11, 3), 70.0).copy(isTaxOnly = true)
        )
        val stats = computeHomeStats(history, now)
        assertEquals(30.0, stats.donatedThisMonth, 0.001)
        assertEquals(30.0, stats.donatedThisYear, 0.001)
        assertEquals(30.0, stats.donatedTotal, 0.001)
    }

    @Test
    fun `tax-only filter shows only tax-only donations`() {
        val maser = donation(at(2026, 11, 2), 30.0)
        val taxOnly = donation(at(2026, 11, 3), 70.0).copy(isTaxOnly = true)
        val income = History(timeStamp = at(2026, 11, 4), amount = 500.0)
        val result = filterHistory(
            listOf(maser, taxOnly, income),
            HistoryQuery(type = TypeFilter.TaxOnly),
            now,
            DayOfWeek.SUNDAY
        )
        assertEquals(listOf(taxOnly), result)
    }

    @Test
    fun `tax year donations cover this calendar year and split out tax-only`() {
        val history = listOf(
            donation(at(2026, 1, 1, 0), 30.0),
            donation(at(2026, 11, 3), 70.0).copy(isTaxOnly = true),
            donation(at(2025, 12, 31, 23), 999.0),
            History(timeStamp = at(2026, 5, 1), amount = 5000.0)
        )
        assertEquals(TaxYearDonations(2026, 100.0, 70.0), taxYearDonations(history, now))
    }

    @Test
    fun `empty history has no donations`() {
        assertEquals(HomeStats(), computeHomeStats(emptyList(), now))
    }

    @Test
    fun `income adds a tenth and donation subtracts full amount`() {
        assertEquals(100.0, maserDelta(1000.0, isDonation = false), 0.001)
        assertEquals(-50.0, maserDelta(50.0, isDonation = true), 0.001)
    }

    @Test
    fun `delete after add restores the original total`() {
        val total = 200.0
        val added = total + maserDelta(1000.0, false)
        assertEquals(total, added - maserDelta(1000.0, false), 0.001)
    }

    @Test
    fun `restore after delete returns the deleted amount`() {
        val total = 200.0
        val deleted = total - maserDelta(70.0, true)
        assertEquals(270.0, deleted, 0.001)
        assertEquals(total, deleted + maserDelta(70.0, true), 0.001)
    }

    @Test
    fun `an entry uses the percentage it was saved with`() {
        val savedAtTwenty = History(amount = 1000.0, isDonation = false, maserPercentage = 20F)
        assertEquals(200.0, savedAtTwenty.maserDelta, 0.001)
    }

    @Test
    fun `large amounts and rates with a fraction count to the agora`() {
        assertEquals(25_000.055, maserDelta(250_000.55, isDonation = false), 1e-9)
        assertEquals(1_234_567.89, -maserDelta(1_234_567.89, isDonation = true), 0.0)
        assertEquals(333_000.0, maserDelta(1_000_000.0, isDonation = false, 33.3F), 1e-9)
    }

    @Test
    fun `entries default to ten percent`() {
        assertEquals(100.0, History(amount = 1000.0).maserDelta, 0.001)
    }

    private val filterSample = listOf(
        History(id = 1, timeStamp = at(2026, 11, 10), name = "Salary", amount = 1.0),
        History(
            id = 2,
            timeStamp = at(2026, 11, 2),
            name = "Local charity",
            amount = 1.0,
            isDonation = true
        ),
        History(
            id = 3,
            timeStamp = at(2025, 6, 1),
            name = "Charity fund",
            amount = 1.0,
            isDonation = true
        ),
        History(id = 4, timeStamp = at(2024, 3, 1), name = "Bonus", amount = 1.0)
    )

    private fun ids(query: HistoryQuery) =
        filterHistory(filterSample, query, now, DayOfWeek.SUNDAY).map { it.id }

    @Test
    fun `empty query keeps everything and is inactive`() {
        assertEquals(listOf(1, 2, 3, 4), ids(HistoryQuery()))
        assertFalse(HistoryQuery().isActive)
    }

    @Test
    fun `search matches names case-insensitively and ignores surrounding spaces`() {
        assertEquals(listOf(2, 3), ids(HistoryQuery(text = "  CHARITY ")))
    }

    @Test
    fun `entries to take care of can be listed, and found by note or receipt number`() {
        val [salary, charity] = filterSample
        val marked = charity.copy(receipt = "10234", note = "Not in the report", followUp = true)

        fun found(query: HistoryQuery) =
            filterHistory(listOf(salary, marked), query, now, DayOfWeek.SUNDAY).map { it.id }
        assertEquals(listOf(2), found(HistoryQuery(type = TypeFilter.FollowUp)))
        assertEquals(listOf(2), found(HistoryQuery(text = "the REPORT")))
        assertEquals(listOf(2), found(HistoryQuery(text = "1023")))
        // One name's entries, not what others say about it.
        assertEquals(emptyList<Int>(), found(HistoryQuery(text = "the REPORT", nameOnly = true)))
        assertEquals(listOf(2), found(HistoryQuery(text = charity.name, nameOnly = true)))
    }

    @Test
    fun `type and time filters combine`() {
        assertEquals(listOf(2, 3), ids(HistoryQuery(type = TypeFilter.Donations)))
        assertEquals(
            listOf(2),
            ids(HistoryQuery(type = TypeFilter.Donations, time = TimeFilter.ThisYear))
        )
    }

    @Test
    fun `time filters use calendar boundaries`() {
        assertEquals(listOf(1), ids(HistoryQuery(time = TimeFilter.Today)))
        assertEquals(listOf(1, 2), ids(HistoryQuery(time = TimeFilter.ThisMonth)))
        assertEquals(listOf(3), ids(HistoryQuery(time = TimeFilter.LastYear)))
        assertEquals(listOf(4), ids(HistoryQuery(time = TimeFilter.SpecificYear, year = 2024)))
        assertEquals(
            listOf(3),
            ids(HistoryQuery(time = TimeFilter.SpecificMonth, month = YearMonth.of(2025, 6)))
        )
    }

    @Test
    fun `entries group into periods in input order`() {
        val history = listOf(
            donation(at(2026, 11, 10)),
            donation(at(2026, 11, 9)),
            donation(at(2026, 11, 3)),
            donation(at(2026, 10, 15))
        )
        val periods = groupByPeriod(history, now, DayOfWeek.SUNDAY).map { it.first }
        assertEquals(
            listOf(
                HistoryPeriod.Today,
                HistoryPeriod.ThisWeek,
                HistoryPeriod.ThisMonth,
                HistoryPeriod.Month(YearMonth.of(2026, 10))
            ),
            periods
        )
    }

    @Test
    fun `whole amounts are filled without a decimal point`() {
        assertEquals("1000", formatAmountInput(1000.0))
        assertEquals("12.5", formatAmountInput(12.5))
    }

    @Test
    fun `amount input accepts comma and rejects invalid text`() {
        assertEquals("12.5", sanitizeAmountInput("12,5"))
        assertEquals("", sanitizeAmountInput(""))
        assertNull(sanitizeAmountInput("12.5.1"))
        assertNull(sanitizeAmountInput("abc"))
    }
}
