package com.example.mymaser.history

import android.content.Context
import androidx.datastore.preferences.core.edit
import com.example.mymaser.core.dataStore
import com.example.mymaser.currency.BalanceAdjustment
import com.example.mymaser.preferences.SettingsKeys
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

data class BalanceSetup(val adjustment: BalanceAdjustment?)

/** Null until the multi-currency upgrade has run, so the balance is never shown half-migrated. */
fun Context.balanceSetupFlow(): Flow<BalanceSetup?> = dataStore.data
    .map { prefs ->
        if (prefs[SettingsKeys.MULTI_CURRENCY_MIGRATED] != true) return@map null
        val amount = prefs[SettingsKeys.BALANCE_ADJUSTMENT]
        val currency = prefs[SettingsKeys.BALANCE_ADJUSTMENT_CURRENCY]
        val day = prefs[SettingsKeys.BALANCE_ADJUSTMENT_DAY]
        BalanceSetup(
            if (amount != null && currency != null && day != null) {
                BalanceAdjustment(amount, currency, day)
            } else {
                null
            }
        )
    }
    .distinctUntilChanged()

fun Context.dismissedPredictionsFlow(): Flow<Set<String>> = dataStore.data
    .map { it[SettingsKeys.DISMISSED_PREDICTIONS].orEmpty() }
    .distinctUntilChanged()

/** Hides a due prediction (by its key) until its month has passed. */
suspend fun Context.dismissPrediction(key: String) {
    dataStore.edit {
        val current = it[SettingsKeys.DISMISSED_PREDICTIONS].orEmpty()
        it[SettingsKeys.DISMISSED_PREDICTIONS] = pruneDismissed(current + key, LocalDate.now())
    }
}

fun Context.dismissedStepsFlow(): Flow<Set<String>> = dataStore.data
    .map { it[SettingsKeys.DISMISSED_STEPS].orEmpty() }
    .distinctUntilChanged()

/** Puts a next step away (by its key) until there's something new to say. */
suspend fun Context.dismissStep(key: String) {
    dataStore.edit {
        val current = it[SettingsKeys.DISMISSED_STEPS].orEmpty()
        it[SettingsKeys.DISMISSED_STEPS] = dismissing(current, key)
    }
}

/** Tax years the user marked as already claimed. */
fun Context.claimedTaxYearsFlow(): Flow<Set<Int>> = dataStore.data.map { prefs ->
    prefs[SettingsKeys.TAX_CLAIMED_YEARS].orEmpty().mapNotNull { it.toIntOrNull() }.toSet()
}

suspend fun Context.setTaxYearClaimed(year: Int, claimed: Boolean) {
    dataStore.edit {
        val current = it[SettingsKeys.TAX_CLAIMED_YEARS].orEmpty()
        it[SettingsKeys.TAX_CLAIMED_YEARS] =
            if (claimed) current + year.toString() else current - year.toString()
    }
}
