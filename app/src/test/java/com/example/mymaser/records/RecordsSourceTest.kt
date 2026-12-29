package com.example.mymaser.records

import com.example.mymaser.currency.ExchangeRate
import com.example.mymaser.currency.RateTable
import com.example.mymaser.history.BalanceAdjustment
import com.example.mymaser.history.BalanceSetup
import com.example.mymaser.history.EntryWarning
import com.example.mymaser.history.History
import com.example.mymaser.history.NewEntry
import com.example.mymaser.history.predictionKey
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val DAY = LocalDate.of(2026, 12, 1)
private val NOW = DAY.atTime(12, 0).atZone(ZoneId.of("Asia/Jerusalem"))
private val MOMENT = NOW.toInstant().toEpochMilli()
private val RATES = RateTable(
    listOf(
        ExchangeRate(DAY.toEpochDay(), "ILS", 4.0),
        ExchangeRate(DAY.toEpochDay(), "USD", 1.0)
    )
)

class RecordsSourceTest {
    private val shekels = History(1, MOMENT, "Work", 1_000.0)
    private val dollars = History(2, MOMENT, "Abroad", 100.0, currency = "USD")

    private val stored = MutableStateFlow(listOf(shekels, dollars))
    private val currency = MutableStateFlow("ILS")
    private val rates = MutableStateFlow(RATES)
    private val setup = MutableStateFlow<BalanceSetup?>(BalanceSetup(null))
    private val dismissed = MutableStateFlow(emptySet<String>())
    private val zone = MutableStateFlow<ZoneId>(NOW.zone)
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val source =
        RecordsSource(stored, currency, rates, setup, dismissed, zone, scope) { NOW }

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun `everything is shown in the chosen currency, with the balance`() {
        val inShekels = source.current.value!!
        assertEquals(listOf(1_000.0, 400.0), inShekels.shown.entries.map { it.amount })
        assertEquals(140.0, inShekels.balance!!, 1e-9)

        currency.value = "USD"
        val inDollars = source.current.value!!
        assertEquals("USD", inDollars.currency)
        assertEquals(listOf(250.0, 100.0), inDollars.shown.entries.map { it.amount })
        assertEquals(35.0, inDollars.balance!!, 1e-9)
        assertEquals(1_400.0, inDollars.shownIn("ILS").entries.sumOf { it.amount }, 1e-9)
    }

    @Test
    fun `an entry without a rate is left out of the balance until it comes`() {
        rates.value = RateTable.EMPTY
        val waiting = source.current.value!!
        assertEquals(1, waiting.shown.unconverted)
        assertEquals(listOf(shekels), waiting.countable)
        assertEquals(100.0, waiting.balance!!, 1e-9)

        rates.value = RATES
        assertEquals(140.0, source.current.value!!.balance!!, 1e-9)
    }

    @Test
    fun `the opening adjustment counts, and there's no balance before the upgrade has run`() {
        setup.value = null
        assertNull(source.current.value!!.balance)
        assertEquals(2, source.current.value!!.shown.entries.size)

        setup.value = BalanceSetup(BalanceAdjustment(5.0, "ILS", DAY.toEpochDay()))
        assertEquals(145.0, source.current.value!!.balance!!, 1e-9)
    }

    @Test
    fun `the chat gets the records as soon as there's a balance`() {
        val late = MutableSharedFlow<Set<String>>(replay = 1)
        val loading = RecordsSource(stored, currency, rates, setup, late, zone, scope) { NOW }
        assertNull(loading.current.value)
        assertNull(loading.chatData())
        late.tryEmit(setOf("key"))
        assertNotNull(loading.current.value!!.balance)
        assertNotNull(loading.chatData())
        assertEquals(setOf("key"), loading.current.value!!.dismissedPredictions)

        val data = source.chatData()!!
        assertEquals(listOf(shekels, dollars), data.stored)
        assertEquals(140.0, data.balance, 1e-9)
        assertEquals("ILS", data.currency)
        assertEquals(0, data.waitingForRates)
        assertEquals(2, data.shekelEntries.size)
        assertEquals(NOW, data.now)

        setup.value = null
        assertNull(source.chatData())
    }

    @Test
    fun `the chat gets shekels too when another currency is shown`() {
        currency.value = "USD"
        val data = source.chatData()!!
        assertEquals(listOf(250.0, 100.0), data.entries.map { it.amount })
        assertEquals(listOf(1_000.0, 400.0), data.shekelEntries.map { it.amount })
        assertEquals(listOf(shekels, dollars), data.stored)
    }

    @Test
    fun `the chat is told apart what waits for a rate to each currency`() {
        stored.value = listOf(shekels, shekels.copy(id = 3), dollars)
        currency.value = "USD"
        rates.value = RateTable.EMPTY
        val data = source.chatData()!!
        assertEquals(2, data.waitingForRates)
        assertEquals(1, data.shekelsWaitingForRates)
    }

    @Test
    fun `the forecast goes on from the balance with what recurs`() {
        val salaries = (9..11).map { month ->
            val time = NOW.withMonth(month).withDayOfMonth(10).toInstant().toEpochMilli()
            History(month, time, "Job", 1_000.0)
        }
        // Not known in shekels yet, so it's in neither.
        val waiting = salaries.map { it.copy(id = 10 + it.id, name = "Abroad", currency = "EUR") }
        stored.value = salaries + waiting
        setup.value = BalanceSetup(BalanceAdjustment(5.0, "ILS", DAY.toEpochDay()))
        val forecast = source.current.value!!.forecast(NOW)!!
        assertEquals(305.0, forecast.start, 1e-9)
        assertEquals(405.0, forecast.balance, 1e-9)
        assertEquals(forecast, source.chatData()!!.forecast)

        dismissed.value = setOf(predictionKey("Job", isDonation = false, YearMonth.from(DAY)))
        assertEquals(305.0, source.current.value!!.forecast(NOW)!!.balance, 1e-9)

        setup.value = null
        assertNull(source.current.value!!.forecast(NOW))
    }

    @Test
    fun `a rate is that of the entry's day where the user is`() {
        val before = DAY.minusDays(1)
        rates.value = RateTable(
            listOf(
                ExchangeRate(before.toEpochDay(), "ILS", 3.0),
                ExchangeRate(before.toEpochDay(), "USD", 1.0),
                ExchangeRate(DAY.toEpochDay(), "ILS", 4.0),
                ExchangeRate(DAY.toEpochDay(), "USD", 1.0)
            )
        )
        // The first is still on the day before in Greenwich, the second already on DAY in Auckland.
        val atOne = NOW.withHour(1).toInstant().toEpochMilli()
        val atEleven = NOW.minusDays(1).withHour(23).toInstant().toEpochMilli()
        stored.value = listOf(dollars.copy(timeStamp = atOne), dollars.copy(timeStamp = atEleven))
        assertEquals(
            listOf(400.0, 300.0),
            source.current.value!!.shown.entries.map { it.amount }
        )
    }

    @Test
    fun `when the time zone changes, entries take the rate of their day there`() {
        rates.value = RateTable(
            listOf(
                ExchangeRate(DAY.minusDays(1).toEpochDay(), "ILS", 3.0),
                ExchangeRate(DAY.minusDays(1).toEpochDay(), "USD", 1.0),
                ExchangeRate(DAY.toEpochDay(), "ILS", 4.0),
                ExchangeRate(DAY.toEpochDay(), "USD", 1.0)
            )
        )
        // One in the morning at home is still the day before in New York.
        stored.value = listOf(dollars.copy(timeStamp = NOW.withHour(1).toInstant().toEpochMilli()))
        val home = source.current.value!!
        assertEquals(40.0, home.balance!!, 1e-9)

        zone.value = ZoneId.of("America/New_York")
        val away = source.current.value!!
        assertEquals(30.0, away.balance!!, 1e-9)
        assertEquals(300.0, away.shownIn("ILS").entries.single().amount, 1e-9)
        val data = source.chatData()!!
        assertEquals(300.0, data.shekelEntries.single().amount, 1e-9)
        assertEquals(zone.value, data.now.zone)
        assertEquals(NOW.toInstant(), data.now.toInstant())
        // What was already read keeps to one zone.
        assertEquals(400.0, home.shownIn("ILS").entries.single().amount, 1e-9)
    }

    @Test
    fun `entries come again when only the time zone changed, and not when nothing did`() {
        val seen = mutableListOf<List<History>>()
        scope.launch {
            source.current.filterNotNull().entriesInZone { it.countable }.collect { seen += it }
        }
        val countable = source.current.value!!.countable
        dismissed.value = setOf("key")
        assertEquals(listOf(countable), seen)

        zone.value = ZoneId.of("America/New_York")
        assertEquals(listOf(countable, countable), seen)

        stored.value = listOf(shekels)
        assertEquals(listOf(countable, countable, listOf(shekels)), seen)
    }

    @Test
    fun `a change goes to the entry as stored, not as shown`() {
        val shown = source.current.value!!.shown.entries.last()
        assertEquals("ILS", shown.currency)
        assertEquals(dollars, source.original(shown))
    }

    @Test
    fun `a new entry is checked against those stored`() {
        val again = NewEntry("abroad", 100.0, "USD", isDonation = false, timeStamp = MOMENT)
        assertEquals(EntryWarning.Duplicate(dollars), source.check(again))
        assertNull(source.check(again.copy(name = "Another")))
        stored.value = listOf(shekels)
        assertNull(source.check(again))
        assertNotNull(source.current.value)
        assertTrue(source.current.value!!.stored.size == 1)
    }
}
