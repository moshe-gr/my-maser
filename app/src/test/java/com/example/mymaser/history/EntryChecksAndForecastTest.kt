package com.example.mymaser.history

import com.example.mymaser.core.toExact
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EntryChecksAndForecastTest {

    private val zone = ZoneId.of("Asia/Jerusalem")
    private val now = ZonedDateTime.of(2026, 11, 10, 15, 0, 0, 0, zone)
    private val nowMillis = now.toInstant().toEpochMilli()

    private fun at(year: Int, month: Int, day: Int, hour: Int = 12) =
        ZonedDateTime.of(year, month, day, hour, 0, 0, 0, zone).toInstant().toEpochMilli()

    private val charity = listOf(
        History(timeStamp = at(2026, 8, 1), name = "Charity", amount = 100.0, isDonation = true),
        History(timeStamp = at(2026, 9, 1), name = "Charity", amount = 120.0, isDonation = true),
        History(timeStamp = at(2026, 10, 1), name = "Charity", amount = 100.0, isDonation = true)
    )

    @Test
    fun `same amount for the same source within a day is a likely duplicate`() {
        val earlier =
            History(
                timeStamp = nowMillis - 3_600_000,
                name = "Charity ",
                amount = 180.0,
                isDonation = true
            )
        val warning = checkEntry(listOf(earlier), "charity", 180.0, "ILS", true, nowMillis)
        assertEquals(EntryWarning.Duplicate(earlier), warning)
    }

    @Test
    fun `an imported entry dated before an existing one is still a duplicate`() {
        val logged = History(timeStamp = nowMillis, name = "Acme", amount = 9000.0)
        val docTime = nowMillis - 3 * 3_600_000
        assertEquals(
            EntryWarning.Duplicate(logged),
            checkEntry(listOf(logged), "Acme", 9000.0, "ILS", false, docTime)
        )
        assertNull(
            checkEntry(listOf(logged), "Acme", 9000.0, "ILS", false, nowMillis - 48 * 3_600_000)
        )
    }

    @Test
    fun `different amount, currency or type is not a duplicate`() {
        val earlier =
            History(
                timeStamp = nowMillis - 3_600_000,
                name = "Charity",
                amount = 180.0,
                isDonation = true
            )
        assertNull(checkEntry(listOf(earlier), "Charity", 181.0, "ILS", true, nowMillis))
        assertNull(checkEntry(listOf(earlier), "Charity", 180.0, "USD", true, nowMillis))
        assertNull(checkEntry(listOf(earlier), "Charity", 180.0, "ILS", false, nowMillis))
    }

    @Test
    fun `an entry saved when amounts were Floats is still a duplicate`() {
        val logged = History(timeStamp = nowMillis, name = "Acme", amount = 250_000.57f.toExact())
        assertEquals(
            EntryWarning.Duplicate(logged),
            checkEntry(listOf(logged), "Acme", 250_000.57, "ILS", false, nowMillis)
        )
        assertNull(checkEntry(listOf(logged), "Acme", 250_000.67, "ILS", false, nowMillis))
    }

    @Test
    fun `an extra zero is flagged against the usual amount`() {
        val warning = checkEntry(charity, "Charity", 1000.0, "ILS", true, nowMillis)
        assertEquals(EntryWarning.UnusualAmount(100.0, "ILS"), warning)
        assertTrue(
            checkEntry(charity, "Charity", 10.0, "ILS", true, nowMillis) is
                EntryWarning.UnusualAmount
        )
    }

    @Test
    fun `normal amounts and short histories are not flagged`() {
        assertNull(checkEntry(charity, "Charity", 300.0, "ILS", true, nowMillis))
        assertNull(checkEntry(charity.take(2), "Charity", 5000.0, "ILS", true, nowMillis))
    }

    private val salary = (6..10).map {
        History(timeStamp = at(2026, it, 20), name = "Salary", amount = 10000.0)
    }

    @Test
    fun `forecast adds the maser share of the remaining salaries`() {
        val forecast = forecastYearEnd(salary, currentBalance = 500.0, now = now)!!
        assertEquals(500.0 + 2 * 1000.0, forecast.balance, 0.001)
        assertEquals(2500.0 / 2, forecast.monthlyToClear, 0.001)
    }

    @Test
    fun `recurring donations reduce the forecast`() {
        val pledge = (6..10).map {
            History(
                timeStamp = at(2026, it, 25),
                name = "Pledge",
                amount = 300.0,
                isDonation = true
            )
        }
        val forecast = forecastYearEnd(salary + pledge, currentBalance = 0.0, now = now)!!
        assertEquals(2 * 1000.0 - 2 * 300.0, forecast.balance, 0.001)
    }

    @Test
    fun `a salary paid early this month is not counted again`() {
        val paidEarly =
            salary + History(timeStamp = at(2026, 11, 17), name = "Salary", amount = 10000.0)
        val nov18 = ZonedDateTime.of(2026, 11, 18, 15, 0, 0, 0, zone)
        val forecast = forecastYearEnd(paidEarly, 0.0, nov18)!!
        assertEquals(1000.0, forecast.balance, 0.001)
    }

    @Test
    fun `a late salary not logged yet still counts this month`() {
        val onThe5th =
            (6..10).map { History(timeStamp = at(2026, it, 5), name = "Salary", amount = 10000.0) }
        val forecast = forecastYearEnd(onThe5th, 0.0, now)!!
        assertEquals(2 * 1000.0, forecast.balance, 0.001)
    }

    @Test
    fun `a salary logged late this month is not counted again`() {
        val onThe1st =
            (6..10).map { History(timeStamp = at(2026, it, 1), name = "Salary", amount = 10000.0) }
        val loggedLate =
            onThe1st + History(timeStamp = at(2026, 11, 8), name = "Salary", amount = 10000.0)
        val forecast = forecastYearEnd(loggedLate, 0.0, now)!!
        assertEquals(1000.0, forecast.balance, 0.001)
    }

    @Test
    fun `recurring tax-only donations don't reduce the forecast`() {
        val taxOnly = (6..10).map {
            History(
                timeStamp = at(2026, it, 25),
                name = "Pledge",
                amount = 300.0,
                isDonation = true,
                isTaxOnly = true
            )
        }
        val forecast = forecastYearEnd(salary + taxOnly, 0.0, now)!!
        assertEquals(2 * 1000.0, forecast.balance, 0.001)
    }

    @Test
    fun `a skipped occurrence is left out`() {
        val skipped = setOf(predictionKey("Salary", false, YearMonth.of(2026, 11)))
        val forecast = forecastYearEnd(salary, 0.0, now, skipped)!!
        assertEquals(1000.0, forecast.balance, 0.001)
    }

    @Test
    fun `a one-off on today's day of the month doesn't set the amount`() {
        val bonus = History(timeStamp = at(2026, 7, 10), name = "Salary", amount = 30000.0)
        val forecast = forecastYearEnd(salary + bonus, 0.0, now)!!
        assertEquals(2 * 1000.0, forecast.balance, 0.001)
    }

    @Test
    fun `twice-monthly donations reduce the forecast twice, despite a tax-only one-off`() {
        val fund = (1..10).flatMap {
            listOf(
                History(
                    timeStamp = at(2026, it, 10),
                    name = "Fund",
                    amount = 200.0,
                    isDonation = true
                ),
                History(
                    timeStamp = at(2026, it, 21),
                    name = "Fund",
                    amount = 500.0,
                    isDonation = true
                )
            )
        } +
            History(
                timeStamp = at(2026, 10, 14),
                name = "Fund",
                amount = 50.0,
                isDonation = true,
                isTaxOnly = true
            )
        val forecast = forecastYearEnd(salary + fund, 0.0, now)!!
        assertEquals(2 * 1000.0 - 2 * 200.0 - 2 * 500.0, forecast.balance, 0.001)
        assertEquals(
            listOf(200.0, 500.0),
            forecast.sources.filter { it.isDonation }.map { it.amount }.sorted()
        )
    }

    @Test
    fun `nothing to forecast without recurring income`() {
        assertNull(forecastYearEnd(charity, 100.0, now))
    }

    @Test
    fun `no monthly amount needed when the year will end clear`() {
        val forecast = forecastYearEnd(salary, currentBalance = -5000.0, now = now)!!
        assertEquals(0.0, forecast.monthlyToClear, 0.001)
    }
}
