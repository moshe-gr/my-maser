package com.example.mymaser.gui.viewmodels

import android.app.Application
import androidx.datastore.preferences.core.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.mymaser.ai.query.AppAction
import com.example.mymaser.ai.query.action
import com.example.mymaser.core.WhileShown
import com.example.mymaser.core.dataStore
import com.example.mymaser.core.runChange
import com.example.mymaser.data.CurrencyRepository
import com.example.mymaser.data.RateStatus
import com.example.mymaser.data.migrateToMultiCurrency
import com.example.mymaser.history.NextStep
import com.example.mymaser.history.NextStepInput
import com.example.mymaser.history.Prediction
import com.example.mymaser.history.YearEndForecast
import com.example.mymaser.history.YearPace
import com.example.mymaser.history.dismissPrediction
import com.example.mymaser.history.dismissStep
import com.example.mymaser.history.dismissedStepsFlow
import com.example.mymaser.history.nextSteps
import com.example.mymaser.history.predictDueEntries
import com.example.mymaser.history.recurringSourceNames
import com.example.mymaser.history.toNewEntry
import com.example.mymaser.history.yearPace
import com.example.mymaser.mailbox.Mailbox
import com.example.mymaser.preferences.SettingsKeys
import com.example.mymaser.preferences.setPreference
import com.example.mymaser.records.Notice
import com.example.mymaser.records.Notices
import com.example.mymaser.records.RecordChanges
import com.example.mymaser.records.Records
import com.example.mymaser.records.RecordsSource
import com.example.mymaser.records.entriesInZone
import com.example.mymaser.records.save
import com.example.mymaser.reminders.ReminderScheduler
import com.example.mymaser.reminders.reminderSettingsFlow
import java.time.ZonedDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** The balance, what's ahead and what needs attention. */
class HomeViewModel(private val app: Application) : AndroidViewModel(app) {

    private val source = RecordsSource.getInstance(app)
    private val changes = RecordChanges.getInstance(app)
    private val notices = Notices.instance
    private val currencyRepository = CurrencyRepository.getInstance(app)

    private val records: Flow<Records> = source.current.filterNotNull()

    /** Null until the first load finishes. */
    val totalMaser: StateFlow<Double?> = records.map { it.balance }
        .stateIn(viewModelScope, SharingStarted.Eagerly, source.current.value?.balance)

    /** The value Home last settled on, so it can count up to changes made on other tabs. */
    var lastShownTotal: Double? = null

    /** How many entries are still waiting for an exchange rate and left out of totals. */
    val unconvertedCount: StateFlow<Int> = records.map { it.shown.unconverted }
        .stateIn(viewModelScope, SharingStarted.Eagerly, 0)

    val rateStatus: StateFlow<RateStatus> = currencyRepository.status

    /** Projected year-end balance from recurring sources, or null when nothing recurs. */
    val forecast: StateFlow<YearEndForecast?> = records.map { it.forecast(ZonedDateTime.now()) }
        .stateIn(viewModelScope, WhileShown, null)

    /** This year's giving against the maser percentage, or null without income this year. */
    val pace: StateFlow<YearPace?> = records.entriesInZone { it.countable }
        .map { yearPace(it, ZonedDateTime.now()) }
        .stateIn(viewModelScope, WhileShown, null)

    /** Recurring entries due around today and not logged yet. */
    val predictions: StateFlow<List<Prediction>> = records
        .map { predictDueEntries(it.stored, it.dismissedPredictions, ZonedDateTime.now()) }
        .stateIn(viewModelScope, WhileShown, emptyList())

    /** What's worth doing now, besides what's due. */
    val nextSteps: StateFlow<List<NextStep>> =
        combine(records, app.dismissedStepsFlow()) { records, steps ->
            val balance = records.balance ?: return@combine emptyList()
            nextSteps(
                NextStepInput(
                    stored = records.stored,
                    balance = balance,
                    currency = records.currency,
                    balanceKnown = records.shown.unconverted == 0,
                    dismissedPredictions = records.dismissedPredictions,
                    dismissedSteps = steps,
                    now = ZonedDateTime.now()
                )
            )
        }.flowOn(Dispatchers.Default).stateIn(viewModelScope, WhileShown, emptyList())

    /** How many things that Muse sent wait to be reviewed. What they are, only Finances shows. */
    val fromMuse: StateFlow<Int> = Mailbox.getInstance(app).items.map { it.orEmpty().size }
        .stateIn(viewModelScope, WhileShown, 0)

    /** How many entries the user marked to take care of. */
    val followUps: StateFlow<Int> = records.map { all -> all.stored.count { it.followUp } }
        .stateIn(viewModelScope, WhileShown, 0)

    /** About marked entries. True until known, so Home doesn't offer what the user already has. */
    val followUpRemindersOn: StateFlow<Boolean> = app.reminderSettingsFlow()
        .map { it.enabled && it.followUps }
        .stateIn(viewModelScope, WhileShown, true)

    /**
     * A recurring source to mention when inviting the user to turn on reminders, or null when the
     * invitation shouldn't show (already on, dismissed, or nothing recurs yet).
     */
    val reminderPrompt: StateFlow<String?> = combine(
        records.map { it.stored }.distinctUntilChanged(),
        app.reminderSettingsFlow(),
        app.dataStore.data.map { it[SettingsKeys.REMINDER_PROMPT_DISMISSED] == true }
    ) { stored, settings, dismissed ->
        if (settings.enabled || dismissed) {
            null
        } else {
            recurringSourceNames(stored, ZonedDateTime.now()).firstOrNull()
        }
    }.stateIn(viewModelScope, WhileShown, null)

    init {
        viewModelScope.launch {
            migrateToMultiCurrency(app)
            // An older entry needs older rates, even in a currency already in use.
            records.map { all ->
                (all.stored.map { it.currency }.toSet() + all.currency) to
                    all.stored.minOfOrNull { it.timeStamp }
            }
                .distinctUntilChanged()
                .collect { currencyRepository.ensureRates() }
        }
    }

    fun retryRates() {
        viewModelScope.launch { currencyRepository.ensureRates() }
    }

    /** Logs an entry that's due as it was expected. */
    fun log(prediction: Prediction) =
        changes.save(listOf(prediction.toNewEntry()), notices, Notice.EntrySaved)

    /** What the button of [step] does, or null until everything has loaded. */
    fun actionOf(step: NextStep): AppAction? = source.chatData()?.let { step.action(it) }

    fun enableReminders() = runChange {
        app.setPreference(SettingsKeys.REMINDERS_ENABLED, true)
        ReminderScheduler.sync(app)
    }

    /** Turns on the reminder about marked entries too, which may have been turned off on its own. */
    fun enableFollowUpReminders() = runChange {
        app.dataStore.edit {
            it[SettingsKeys.REMINDERS_ENABLED] = true
            it[SettingsKeys.REMINDER_FOLLOW_UPS] = true
        }
        ReminderScheduler.sync(app)
    }

    fun dismissReminderPrompt() = runChange {
        app.setPreference(SettingsKeys.REMINDER_PROMPT_DISMISSED, true)
    }

    fun dismissPrediction(prediction: Prediction) =
        runChange { app.dismissPrediction(prediction.key) }

    /** A regular entry that didn't come is skipped like one that's due, everywhere it's expected. */
    fun dismissStep(step: NextStep) = runChange {
        if (step is NextStep.Missed) {
            app.dismissPrediction(step.prediction.key)
        } else {
            app.dismissStep(step.key)
        }
    }
}
