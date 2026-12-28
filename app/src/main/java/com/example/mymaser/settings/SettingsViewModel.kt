package com.example.mymaser.settings

import android.app.Application
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.mymaser.core.dataStore
import com.example.mymaser.data.CurrencyRepository
import com.example.mymaser.data.RateStatus
import com.example.mymaser.gmail.GmailProgress
import com.example.mymaser.gmail.GmailScheduler
import com.example.mymaser.gmail.GmailSettings
import com.example.mymaser.gmail.gmailSettings
import com.example.mymaser.preferences.MaserBasis
import com.example.mymaser.preferences.SettingsKeys
import com.example.mymaser.preferences.ThemeMode
import com.example.mymaser.preferences.aiEnabled
import com.example.mymaser.preferences.forgetLearned
import com.example.mymaser.preferences.hasLearned
import com.example.mymaser.preferences.maserBasis
import com.example.mymaser.preferences.maserPercentage
import com.example.mymaser.preferences.removePdfPassword
import com.example.mymaser.preferences.savePdfPassword
import com.example.mymaser.preferences.setPreference
import com.example.mymaser.reminders.ReminderScheduler
import com.example.mymaser.reminders.ReminderSettings
import com.example.mymaser.reminders.reminderMinuteOfDay
import com.example.mymaser.reminders.reminderSettings
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class ReminderToggle { Master, Expected, Balance, FollowUps, Review }

/** Every stored value the settings screen shows, read from one preferences snapshot. */
data class SettingsState(
    val themeMode: ThemeMode,
    val maserPercentage: Float,
    val aiEnabled: Boolean,
    val maserBasis: MaserBasis,
    val hasPdfPassword: Boolean,
    /** Something was learned from use that can be forgotten. */
    val hasLearned: Boolean,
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
                hasLearned = prefs.hasLearned(),
                gmail = prefs.gmailSettings(System.currentTimeMillis()),
                reminders = prefs.reminderSettings(),
                reminderMinuteOfDay = prefs.reminderMinuteOfDay()
            )
        }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private fun <T> set(key: Preferences.Key<T>, value: T, then: suspend () -> Unit = {}) =
        runChange {
            app.setPreference(key, value)
            then()
        }

    /** Runs past ViewModel teardown, so leaving Settings right away still saves and reschedules. */
    private fun runChange(change: suspend () -> Unit) {
        viewModelScope.launch { withContext(NonCancellable) { change() } }
    }

    fun setThemeMode(mode: ThemeMode) = set(SettingsKeys.THEME_MODE, mode.key)

    fun setMaserPercentage(percentage: Float) = set(SettingsKeys.MASER_PERCENTAGE, percentage)

    fun setMaserBasis(basis: MaserBasis) = set(SettingsKeys.MASER_BASIS, basis.key)

    val rateStatus: StateFlow<RateStatus> = currencyRepository.status

    val gmailProgress: StateFlow<GmailProgress> = GmailScheduler.progress(app)
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            GmailProgress.Idle
        )

    /** Switches what everything is shown in, then fetches any exchange rates that requires. */
    fun setDisplayCurrency(code: String) =
        set(SettingsKeys.DISPLAY_CURRENCY, code) { currencyRepository.ensureRates() }

    fun retryRates() {
        viewModelScope.launch { currencyRepository.ensureRates() }
    }

    fun setAiEnabled(on: Boolean) = set(SettingsKeys.AI_ENABLED, on) { GmailScheduler.sync(app) }

    fun gmailConnected() = runChange {
        app.dataStore.edit {
            it[SettingsKeys.GMAIL_CONNECTED] = true
            it[SettingsKeys.GMAIL_NEEDS_RECONNECT] = false
        }
        GmailScheduler.sync(app)
        GmailScheduler.runNow(app)
    }

    fun disconnectGmail() = set(SettingsKeys.GMAIL_CONNECTED, false) { GmailScheduler.sync(app) }

    fun setGmailKeywords(keywords: String) = set(SettingsKeys.GMAIL_KEYWORDS, keywords.trim())

    /** Saves the password, then rechecks Gmail so emails waiting on it are read. */
    fun savePdfPassword(password: String) {
        if (password.isEmpty()) return
        runChange {
            app.savePdfPassword(password)
            if (state.value?.gmail?.connected ==
                true
            ) {
                GmailScheduler.runNow(app, afterCurrent = true)
            }
        }
    }

    fun removePdfPassword() = runChange { app.removePdfPassword() }

    fun forgetLearned() = runChange { app.forgetLearned() }

    fun checkGmailNow() = GmailScheduler.runNow(app)

    fun setReminder(toggle: ReminderToggle, on: Boolean) {
        val key = when (toggle) {
            ReminderToggle.Master -> SettingsKeys.REMINDERS_ENABLED
            ReminderToggle.Expected -> SettingsKeys.REMINDER_EXPECTED
            ReminderToggle.Balance -> SettingsKeys.REMINDER_BALANCE
            ReminderToggle.FollowUps -> SettingsKeys.REMINDER_FOLLOW_UPS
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
