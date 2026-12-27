package com.example.mymaser.gui.viewmodels

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.mymaser.currency.SupportedCurrency
import com.example.mymaser.data.CurrencyRepository
import com.example.mymaser.data.HistoryDb
import com.example.mymaser.data.HistoryRepository
import com.example.mymaser.history.TaxYearCredit
import com.example.mymaser.history.claimedTaxYearsFlow
import com.example.mymaser.history.countable
import com.example.mymaser.history.dismissedPredictionsFlow
import com.example.mymaser.history.forecastYearEnd
import com.example.mymaser.history.projectedTaxCredit
import com.example.mymaser.history.setTaxYearClaimed
import com.example.mymaser.history.taxCreditYears
import com.example.mymaser.history.toDisplay
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Section 46 tax-credit estimates and which past years were already claimed. */
class TaxCreditViewModel(private val app: Application) : AndroidViewModel(app) {

    private val whileShown = SharingStarted.WhileSubscribed(5_000)

    /** Entries in shekels, the currency section 46 amounts are set in; unconvertible ones are left out. */
    private val shekelHistory = combine(
        HistoryRepository(HistoryDb.getInstance(app).getHistoryDao()).observeHistory(),
        CurrencyRepository.getInstance(app).rates
    ) { list, table ->
        toDisplay(list, SupportedCurrency.ILS.code, table, ZoneId.systemDefault()).countable(
            SupportedCurrency.ILS.code
        )
    }.shareIn(viewModelScope, whileShown, replay = 1)

    /** This year's tax credit if the recurring entries still expected come in. */
    val projection: StateFlow<TaxYearCredit?> =
        combine(shekelHistory, app.dismissedPredictionsFlow()) { list, dismissed ->
            val now = ZonedDateTime.now()
            projectedTaxCredit(
                list,
                forecastYearEnd(list, 0.0, now, dismissed, requireRecurringIncome = false),
                now
            )
        }.stateIn(viewModelScope, whileShown, null)

    /** This year and the years a refund can still be claimed for, newest first. */
    val years: StateFlow<List<TaxYearCredit>> = shekelHistory
        .map { taxCreditYears(it, ZonedDateTime.now()) }
        .stateIn(viewModelScope, whileShown, emptyList())

    val claimedYears: StateFlow<Set<Int>> = app.claimedTaxYearsFlow()
        .stateIn(viewModelScope, whileShown, emptySet())

    fun setClaimed(year: Int, claimed: Boolean) {
        viewModelScope.launch { app.setTaxYearClaimed(year, claimed) }
    }
}
