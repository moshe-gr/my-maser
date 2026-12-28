package com.example.mymaser.gui.viewmodels

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.mymaser.core.WhileShown
import com.example.mymaser.currency.SupportedCurrency
import com.example.mymaser.history.TaxYearCredit
import com.example.mymaser.history.claimedTaxYearsFlow
import com.example.mymaser.history.dismissedPredictionsFlow
import com.example.mymaser.history.forecastYearEnd
import com.example.mymaser.history.projectedTaxCredit
import com.example.mymaser.history.setTaxYearClaimed
import com.example.mymaser.history.taxCreditYears
import com.example.mymaser.records.RecordsSource
import java.time.ZonedDateTime
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Section 46 tax-credit estimates and which past years were already claimed. */
class TaxCreditViewModel(private val app: Application) : AndroidViewModel(app) {

    /** Entries in shekels, the currency section 46 amounts are set in; unconvertible ones are left out. */
    private val shekelHistory = RecordsSource.getInstance(app).current.filterNotNull()
        .map { it.shownIn(SupportedCurrency.ILS.code).countable(SupportedCurrency.ILS.code) }
        .distinctUntilChanged()
        .shareIn(viewModelScope, WhileShown, replay = 1)

    /** This year's tax credit if the recurring entries still expected come in. */
    val projection: StateFlow<TaxYearCredit?> =
        combine(shekelHistory, app.dismissedPredictionsFlow()) { list, dismissed ->
            val now = ZonedDateTime.now()
            projectedTaxCredit(
                list,
                forecastYearEnd(list, 0.0, now, dismissed, requireRecurringIncome = false),
                now
            )
        }.stateIn(viewModelScope, WhileShown, null)

    /** This year and the years a refund can still be claimed for, newest first. */
    val years: StateFlow<List<TaxYearCredit>> = shekelHistory
        .map { taxCreditYears(it, ZonedDateTime.now()) }
        .stateIn(viewModelScope, WhileShown, emptyList())

    val claimedYears: StateFlow<Set<Int>> = app.claimedTaxYearsFlow()
        .stateIn(viewModelScope, WhileShown, emptySet())

    fun setClaimed(year: Int, claimed: Boolean) {
        viewModelScope.launch { app.setTaxYearClaimed(year, claimed) }
    }
}
