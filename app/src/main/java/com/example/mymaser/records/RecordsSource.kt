package com.example.mymaser.records

import android.content.Context
import com.example.mymaser.ai.query.ChatData
import com.example.mymaser.core.timeZoneFlow
import com.example.mymaser.currency.RateTable
import com.example.mymaser.currency.SupportedCurrency
import com.example.mymaser.data.CurrencyRepository
import com.example.mymaser.data.HistoryDb
import com.example.mymaser.data.HistoryRepository
import com.example.mymaser.history.BalanceSetup
import com.example.mymaser.history.DisplayHistory
import com.example.mymaser.history.EntryWarning
import com.example.mymaser.history.History
import com.example.mymaser.history.NewEntry
import com.example.mymaser.history.YearEndForecast
import com.example.mymaser.history.balanceSetupFlow
import com.example.mymaser.history.checkEntry
import com.example.mymaser.history.dismissedPredictionsFlow
import com.example.mymaser.history.forecastYearEnd
import com.example.mymaser.history.maserBalance
import com.example.mymaser.history.toDisplay
import com.example.mymaser.preferences.displayCurrencyFlow
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** The records at one moment, so that all that's worked out from them agrees. */
class Records(
    /** Each in its own currency, which is what changes apply to. */
    val stored: List<History>,
    /** The one everything is shown in. */
    val currency: String,
    private val rates: RateTable,
    setup: BalanceSetup?,
    /** The regular entries that were said not to come, by their keys. */
    val dismissedPredictions: Set<String>,
    /** Where the user is, which tells the day an entry's rate is of. */
    val zone: ZoneId
) {
    /** The entries converted to [currency]. */
    val shown: DisplayHistory = convert(currency)

    /** Those of [shown] that count in totals. */
    val countable: List<History> = shown.countable(currency)

    /** Null until the multi-currency upgrade has run. */
    val balance: Double? = setup?.let { maserBalance(shown, it.adjustment, currency, rates) }

    fun shownIn(other: String): DisplayHistory = if (other == currency) shown else convert(other)

    /** The year-end balance from what recurs, or null when nothing does. */
    fun forecast(now: ZonedDateTime): YearEndForecast? =
        balance?.let { forecastYearEnd(countable, it, now, dismissedPredictions) }

    private fun convert(to: String) = toDisplay(stored, to, rates, zone)
}

/**
 * Their [entries] whenever those change, and after the time zone did, which may move one to another
 * day or year.
 */
internal fun Flow<Records>.entriesInZone(entries: (Records) -> List<History>): Flow<List<History>> =
    map { it.zone to entries(it) }.distinctUntilChanged().map { it.second }

/** The records as they are now, the same for every screen and the chat. */
class RecordsSource internal constructor(
    stored: Flow<List<History>>,
    currency: Flow<String>,
    rates: Flow<RateTable>,
    setup: Flow<BalanceSetup?>,
    dismissedPredictions: Flow<Set<String>>,
    zone: Flow<ZoneId>,
    scope: CoroutineScope,
    private val now: () -> ZonedDateTime = ZonedDateTime::now
) {
    /** Null until all of it was read. */
    val current: StateFlow<Records?> =
        combine(
            stored.distinctUntilChanged(),
            combine(currency, zone, ::Pair),
            rates,
            setup,
            dismissedPredictions
        ) { stored, [currency, zone], rates, setup, dismissed ->
            Records(stored, currency, rates, setup, dismissed, zone)
        }.stateIn(scope, SharingStarted.Eagerly, null)

    /** The stored entry behind a converted one shown on screen. */
    fun original(entry: History): History =
        current.value?.stored?.firstOrNull { it.id == entry.id } ?: entry

    /** A likely mistake in a new entry, checked against what's stored. */
    fun check(entry: NewEntry): EntryWarning? = current.value?.let {
        checkEntry(
            it.stored,
            entry.name,
            entry.amount,
            entry.currency,
            entry.isDonation,
            entry.timeStamp
        )
    }

    /** What the chat may look at right now, or null until everything has loaded. */
    fun chatData(): ChatData? {
        val records = current.value ?: return null
        val balance = records.balance ?: return null
        val now = now().withZoneSameInstant(records.zone)
        val shekels = SupportedCurrency.ILS.code
        val inShekels = records.shownIn(shekels)
        return ChatData(
            records.countable,
            records.currency,
            balance,
            records.forecast(now),
            now,
            shekelEntries = inShekels.countable(shekels),
            stored = records.stored,
            inCurrency = records::shownIn,
            waitingForRates = records.shown.unconverted,
            shekelsWaitingForRates = inShekels.unconverted
        )
    }

    companion object {
        @Volatile
        private var instance: RecordsSource? = null

        fun getInstance(context: Context): RecordsSource = instance ?: synchronized(this) {
            instance ?: create(context.applicationContext).also { instance = it }
        }

        private fun create(appContext: Context) = RecordsSource(
            HistoryRepository(HistoryDb.getInstance(appContext).getHistoryDao()).observeHistory(),
            appContext.displayCurrencyFlow(),
            CurrencyRepository.getInstance(appContext).rates,
            appContext.balanceSetupFlow(),
            appContext.dismissedPredictionsFlow(),
            appContext.timeZoneFlow(),
            CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        )
    }
}
