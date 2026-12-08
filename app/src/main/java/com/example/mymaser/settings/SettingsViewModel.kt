package com.example.mymaser.settings

import android.app.Application
import androidx.datastore.preferences.core.Preferences
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.mymaser.currency.CurrencyRepository
import com.example.mymaser.currency.RateStatus
import com.example.mymaser.dataStore
import com.example.mymaser.gmail.GmailProgress
import com.example.mymaser.gmail.GmailScheduler
import com.example.mymaser.reminders.ReminderScheduler
import com.example.mymaser.reminders.ReminderSettings
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class ReminderToggle { Master, Expected, Balance, Review }

/** Every stored value the settings screen shows, read from one preferences snapshot. */
data class SettingsState(
    val themeMode: ThemeMode,
    val maserPercentage: Float,
    val aiEnabled: Boolean,
    val maserBasis: MaserBasis,
    val hasPdfPassword: Boolean,
    val gmail: GmailSettings,
    val reminders: ReminderSettings,
    val reminderMinuteOfDay: Int
)

class SettingsViewModel(private val app: Application) : AndroidViewModel(app) {

    private val currencyRepository = CurrencyRepository.getInstance(app)

    /** Null until the stored values load, so the screen never shows defaults first. */
    val state: StateFlow<SettingsState?> = app.dataStore.data
        .map { prefs ->
            SettingsState(
                themeMode = ThemeMode.fromKey(prefs[SettingsKeys.THEME_MODE]),
                maserPercentage = prefs.maserPercentage(),
                aiEnabled = prefs.aiEnabled(),
                maserBasis = prefs.maserBasis(),
                hasPdfPassword = prefs[SettingsKeys.PDF_PASSWORD] != null,
                gmail = prefs.gmailSettings(),
                reminders = prefs.reminderSettings(),
                reminderMinuteOfDay = prefs.reminderMinuteOfDay()
            )
        }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private fun <T> set(key: Preferences.Key<T>, value: T, then: suspend () -> Unit = {}) {
        viewModelScope.launch {
            app.setPreference(key, value)
            then()
        }
    }

    fun setThemeMode(mode: ThemeMode) = set(SettingsKeys.THEME_MODE, mode.key)

    fun setMaserPercentage(percentage: Float) = set(SettingsKeys.MASER_PERCENTAGE, percentage)

    fun setMaserBasis(basis: MaserBasis) = set(SettingsKeys.MASER_BASIS, basis.key)

    val rateStatus: StateFlow<RateStatus> = currencyRepository.status

    val gmailProgress: StateFlow<GmailProgress> = GmailScheduler.progress(app)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), GmailProgress.Idle)

    /** Switches what everything is shown in, then fetches any exchange rates that requires. */
    fun setDisplayCurrency(code: String) =
        set(SettingsKeys.DISPLAY_CURRENCY, code) { currencyRepository.ensureRates() }

    fun retryRates() {
        viewModelScope.launch { currencyRepository.ensureRates() }
    }

    fun setAiEnabled(on: Boolean) = set(SettingsKeys.AI_ENABLED, on) { GmailScheduler.sync(app) }

    fun gmailConnected() {
        viewModelScope.launch {
            app.setPreference(SettingsKeys.GMAIL_CONNECTED, true)
            app.setPreference(SettingsKeys.GMAIL_NEEDS_RECONNECT, false)
            GmailScheduler.sync(app)
            GmailScheduler.runNow(app)
        }
    }

    fun disconnectGmail() = set(SettingsKeys.GMAIL_CONNECTED, false) { GmailScheduler.sync(app) }

    fun setGmailKeywords(keywords: String) = set(SettingsKeys.GMAIL_KEYWORDS, keywords.trim())

    /** Saves the password, then rechecks Gmail so emails waiting on it are read. */
    fun savePdfPassword(password: String) {
        if (password.isEmpty()) return
        viewModelScope.launch {
            app.savePdfPassword(password)
            if (state.value?.gmail?.connected == true) GmailScheduler.runNow(app)
        }
    }

    fun removePdfPassword() {
        viewModelScope.launch { app.removePdfPassword() }
    }

    fun checkGmailNow() = GmailScheduler.runNow(app)

    fun setReminder(toggle: ReminderToggle, on: Boolean) {
        val key = when (toggle) {
            ReminderToggle.Master -> SettingsKeys.REMINDERS_ENABLED
            ReminderToggle.Expected -> SettingsKeys.REMINDER_EXPECTED
            ReminderToggle.Balance -> SettingsKeys.REMINDER_BALANCE
            ReminderToggle.Review -> SettingsKeys.REMINDER_REVIEW
        }
        set(key, on) { if (toggle == ReminderToggle.Master) ReminderScheduler.sync(app) }
    }

    fun setReminderTime(minuteOfDay: Int) = set(SettingsKeys.REMINDER_MINUTE_OF_DAY, minuteOfDay) {
        ReminderScheduler.sync(app, rescheduleTime = true)
    }

    fun runRemindersNow() = ReminderScheduler.runNow(app)

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
