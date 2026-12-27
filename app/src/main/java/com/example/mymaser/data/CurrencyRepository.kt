package com.example.mymaser.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import com.example.mymaser.core.dataStore
import com.example.mymaser.currency.BASE_CURRENCY
import com.example.mymaser.currency.ExchangeRate
import com.example.mymaser.currency.RateTable
import com.example.mymaser.currency.SupportedCurrency
import com.example.mymaser.currency.parseRates
import com.example.mymaser.history.epochDay
import com.example.mymaser.preferences.SettingsKeys
import com.example.mymaser.preferences.displayCurrency
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.ZoneId
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class RateStatus { Idle, Loading, Failed }

/** Markets close on weekends and holidays, so a download starts early enough to hold a rate for its first day. */
private const val LEAD_DAYS = 7

/**
 * The currencies to have rates for. Tax credit figures are in shekels whatever currency is shown,
 * so with any entry they're needed too.
 */
internal fun currenciesNeeded(
    entries: Set<String>,
    display: String,
    adjustment: String?
): Set<String> = entries + display + listOfNotNull(
    adjustment,
    SupportedCurrency.ILS.code.takeIf { entries.isNotEmpty() }
)

/**
 * The first day to download rates from, or null when nothing is missing. [cached] holds the stored
 * days of each currency needed, null for one with none. Days since the last download are fetched
 * once a day, see [fetchedToday].
 */
internal fun downloadStart(
    firstNeeded: Long,
    today: Long,
    cached: List<LongRange?>,
    fetchedToday: Boolean
): Long? {
    val stored = cached.filterNotNull()
    val missingHistory = stored.size < cached.size || stored.any { it.first > firstNeeded }
    return when {
        missingHistory -> firstNeeded - LEAD_DAYS

        // The last download may have been for others only, so one that's behind is still fetched.
        fetchedToday && stored.distinctBy { it.last }.size == 1 -> null

        else -> (stored.minOf { it.last } + 1).takeIf { it <= today }
    }
}

/**
 * Downloads and caches ECB reference rates from frankfurter.dev. Only currency codes and dates
 * are sent; nothing about the user's entries leaves the device.
 */
class CurrencyRepository private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val db = HistoryDb.getInstance(appContext)
    private val rateDao = db.getExchangeRateDao()
    private val historyDao = db.getHistoryDao()
    private val mutex = Mutex()
    private val _status = MutableStateFlow(RateStatus.Idle)

    val status: StateFlow<RateStatus> = _status.asStateFlow()

    val rates: Flow<RateTable> = rateDao.observeAll().map(::RateTable)

    /**
     * Makes sure every currency in use, and shekels, has rates from the first entry's date to
     * today. Returns false if a needed download failed, so callers can offer a retry. [more]
     * currencies [since] a day are for amounts kept elsewhere.
     */
    suspend fun ensureRates(more: Set<String> = emptySet(), since: LocalDate? = null): Boolean =
        mutex.withLock {
            val prefs = appContext.dataStore.data.first()
            val entries = historyDao.getAll()
            val zone = ZoneId.systemDefault()
            val display = prefs.displayCurrency()
            val adjustmentCurrency = prefs[SettingsKeys.BALANCE_ADJUSTMENT_CURRENCY]
            val needed = currenciesNeeded(
                entries.map { it.currency }.toSet() + more,
                display,
                adjustmentCurrency
            )
            if (needed.size <= 1) return@withLock true

            val symbols = needed - BASE_CURRENCY
            val today = LocalDate.now(zone).toEpochDay()
            val firstNeeded = listOfNotNull(
                entries.minOfOrNull { it.epochDay(zone) },
                since?.toEpochDay(),
                prefs[SettingsKeys.BALANCE_ADJUSTMENT_DAY]
            ).minOrNull() ?: today

            val cached = symbols.map { currency ->
                val first = rateDao.firstDay(currency)
                val last = rateDao.lastDay(currency)
                if (first == null || last == null) null else first..last
            }
            val fetchedToday = prefs[SettingsKeys.LAST_RATES_FETCH_DAY] == today
            val from =
                downloadStart(firstNeeded, today, cached, fetchedToday) ?: return@withLock true

            _status.value = RateStatus.Loading
            try {
                val downloaded =
                    fetchRange(LocalDate.ofEpochDay(from), LocalDate.ofEpochDay(today), symbols)
                rateDao.insertAll(downloaded)
                appContext.dataStore.edit { it[SettingsKeys.LAST_RATES_FETCH_DAY] = today }
                _status.value = RateStatus.Idle
                true
            } catch (e: CancellationException) {
                _status.value = RateStatus.Idle
                throw e
            } catch (_: Exception) {
                _status.value = RateStatus.Failed
                false
            }
        }

    private suspend fun fetchRange(
        start: LocalDate,
        end: LocalDate,
        currencies: Set<String>
    ): List<ExchangeRate> = withContext(Dispatchers.IO) {
        val url = URL("$API_BASE$start..$end?symbols=${currencies.sorted().joinToString(",")}")
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.setRequestProperty("Accept", "application/json")
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                throw IOException("HTTP ${connection.responseCode}")
            }
            parseRates(connection.inputStream.bufferedReader().use { it.readText() })
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        private const val API_BASE = "https://api.frankfurter.dev/v1/"
        private const val TIMEOUT_MS = 20_000

        @Volatile
        private var instance: CurrencyRepository? = null

        fun getInstance(context: Context): CurrencyRepository = instance ?: synchronized(this) {
            instance ?: CurrencyRepository(context).also { instance = it }
        }
    }
}
