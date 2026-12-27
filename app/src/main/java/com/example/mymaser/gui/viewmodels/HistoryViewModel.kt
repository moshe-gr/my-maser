package com.example.mymaser.gui.viewmodels

import android.app.Application
import android.util.Log
import androidx.datastore.preferences.core.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room3.withWriteTransaction
import com.example.mymaser.ai.AppliedChanges
import com.example.mymaser.ai.ChatData
import com.example.mymaser.ai.ChosenChanges
import com.example.mymaser.ai.addsToUndo
import com.example.mymaser.ai.aliasesFrom
import com.example.mymaser.ai.editsToUndo
import com.example.mymaser.ai.nameAliasesFlow
import com.example.mymaser.ai.rememberNameAliases
import com.example.mymaser.ai.restoreNameAliases
import com.example.mymaser.ai.splitsOf
import com.example.mymaser.core.dataStore
import com.example.mymaser.currency.DEFAULT_CURRENCY
import com.example.mymaser.currency.RateTable
import com.example.mymaser.currency.SupportedCurrency
import com.example.mymaser.data.CurrencyRepository
import com.example.mymaser.data.HistoryDb
import com.example.mymaser.data.HistoryRepository
import com.example.mymaser.data.RateStatus
import com.example.mymaser.data.migrateToMultiCurrency
import com.example.mymaser.history.AmountSuggestion
import com.example.mymaser.history.DisplayHistory
import com.example.mymaser.history.EntryEdit
import com.example.mymaser.history.EntryWarning
import com.example.mymaser.history.History
import com.example.mymaser.history.NewEntry
import com.example.mymaser.history.NextStep
import com.example.mymaser.history.NextStepInput
import com.example.mymaser.history.Prediction
import com.example.mymaser.history.YearEndForecast
import com.example.mymaser.history.YearPace
import com.example.mymaser.history.applyEdit
import com.example.mymaser.history.balanceSetupFlow
import com.example.mymaser.history.checkEntry
import com.example.mymaser.history.countable
import com.example.mymaser.history.dismissPrediction
import com.example.mymaser.history.dismissStep
import com.example.mymaser.history.dismissedPredictionsFlow
import com.example.mymaser.history.dismissedStepsFlow
import com.example.mymaser.history.forecastYearEnd
import com.example.mymaser.history.maserBalance
import com.example.mymaser.history.nameKey
import com.example.mymaser.history.nextSteps
import com.example.mymaser.history.predictDueEntries
import com.example.mymaser.history.rankSuggestedNames
import com.example.mymaser.history.recurringSourceNames
import com.example.mymaser.history.suggestAmount
import com.example.mymaser.history.toDisplay
import com.example.mymaser.history.toHistory
import com.example.mymaser.history.yearPace
import com.example.mymaser.preferences.DEFAULT_MASER_PERCENTAGE
import com.example.mymaser.preferences.SettingsKeys
import com.example.mymaser.preferences.displayCurrencyFlow
import com.example.mymaser.preferences.maserPercentageFlow
import com.example.mymaser.preferences.setPreference
import com.example.mymaser.reminders.ReminderScheduler
import com.example.mymaser.reminders.reminderSettingsFlow
import java.io.IOException
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class HistoryViewModel(private val app: Application) : AndroidViewModel(app) {

    private val db = HistoryDb.getInstance(app)
    private val repository = HistoryRepository(db.getHistoryDao())
    private val pendingImports = db.getPendingImportDao()
    private val currencyRepository = CurrencyRepository.getInstance(app)
    private val percentageFlow = app.maserPercentageFlow()
    private val dismissedFlow = app.dismissedPredictionsFlow()

    /** Entries as stored, each in its own currency. Null until the first load finishes. */
    private val originals: StateFlow<List<History>?> = repository.observeHistory()
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val displayCurrency: StateFlow<String> = app.displayCurrencyFlow()
        .stateIn(viewModelScope, SharingStarted.Eagerly, DEFAULT_CURRENCY)

    private val rates: StateFlow<RateTable> = currencyRepository.rates
        .stateIn(viewModelScope, SharingStarted.Eagerly, RateTable.EMPTY)

    private val display: StateFlow<DisplayHistory?> =
        combine(originals.filterNotNull(), displayCurrency, rates) { list, currency, table ->
            toDisplay(list, currency, table, ZoneId.systemDefault())
        }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Entries converted to the display currency. Null until the first load finishes. */
    val history: StateFlow<List<History>?> = display
        .map { it?.entries }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** How many entries are still waiting for an exchange rate and left out of totals. */
    val unconvertedCount: StateFlow<Int> = display
        .map { it?.unconverted ?: 0 }
        .stateIn(viewModelScope, SharingStarted.Eagerly, 0)

    val rateStatus: StateFlow<RateStatus> = currencyRepository.status

    /** Null until the first load finishes. */
    val totalMaser: StateFlow<Float?> = combine(
        display,
        app.balanceSetupFlow(),
        displayCurrency,
        rates
    ) { shown, setup, currency, table ->
        if (shown == null || setup == null) {
            null
        } else {
            maserBalance(shown, setup.adjustment, currency, table).toFloat()
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** The value Home last settled on, so it can count up to changes made on other tabs. */
    var lastShownTotal: Float? = null

    /** Projected year-end balance from recurring sources, or null when nothing recurs. */
    val forecast: StateFlow<YearEndForecast?> =
        combine(display, displayCurrency, totalMaser, dismissedFlow) {
                shown,
                currency,
                total,
                dismissed
            ->
            if (shown == null || total == null) {
                null
            } else {
                forecastYearEnd(
                    shown.countable(currency),
                    total.toDouble(),
                    ZonedDateTime.now(),
                    dismissed
                )
            }
        }.stateIn(viewModelScope, WhileShown, null)

    /** This year's giving against the maser percentage, or null without income this year. */
    val pace: StateFlow<YearPace?> = combine(display, displayCurrency) { shown, currency ->
        shown?.let { yearPace(it.countable(currency), ZonedDateTime.now()) }
    }.stateIn(viewModelScope, WhileShown, null)

    val maserPercentage: StateFlow<Float> = percentageFlow
        .stateIn(viewModelScope, WhileShown, DEFAULT_MASER_PERCENTAGE)

    val incomeNames: StateFlow<List<String>> = rankedNames(isDonation = false)

    val donationNames: StateFlow<List<String>> = rankedNames(isDonation = true)

    private fun rankedNames(isDonation: Boolean): StateFlow<List<String>> = originals
        .filterNotNull()
        .map { all ->
            rankSuggestedNames(all.filter { it.isDonation == isDonation }, ZonedDateTime.now())
        }
        .stateIn(viewModelScope, WhileShown, emptyList())

    /** Recurring entries due around today and not logged yet. */
    val predictions: StateFlow<List<Prediction>> =
        combine(originals.filterNotNull(), dismissedFlow) { list, dismissed ->
            predictDueEntries(list, dismissed, ZonedDateTime.now())
        }.stateIn(viewModelScope, WhileShown, emptyList())

    /** What's worth doing now, besides what's due. */
    val nextSteps: StateFlow<List<NextStep>> = combine(
        originals.filterNotNull(),
        display.filterNotNull(),
        displayCurrency,
        totalMaser.filterNotNull(),
        combine(dismissedFlow, app.dismissedStepsFlow(), ::Pair)
    ) { list, shown, currency, balance, [predictions, steps] ->
        nextSteps(
            NextStepInput(
                stored = list,
                balance = balance.toDouble(),
                currency = currency,
                balanceKnown = shown.unconverted == 0,
                dismissedPredictions = predictions,
                dismissedSteps = steps,
                now = ZonedDateTime.now()
            )
        )
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, WhileShown, emptyList())

    /** How many entries the user marked to take care of. */
    val followUps: StateFlow<Int> = originals.filterNotNull()
        .map { all -> all.count { it.followUp } }
        .stateIn(viewModelScope, WhileShown, 0)

    /** About marked entries. True until known, so Home doesn't offer what the user already has. */
    val followUpRemindersOn: StateFlow<Boolean> = app.reminderSettingsFlow()
        .map { it.enabled && it.followUps }
        .stateIn(viewModelScope, WhileShown, true)

    val remindersOn: StateFlow<Boolean> = app.reminderSettingsFlow()
        .map { it.enabled }
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    /**
     * A recurring source to mention when inviting the user to turn on reminders, or null when the
     * invitation shouldn't show (already on, dismissed, or nothing recurs yet).
     */
    val reminderPrompt: StateFlow<String?> = combine(
        originals.filterNotNull(),
        app.reminderSettingsFlow(),
        app.dataStore.data.map { it[SettingsKeys.REMINDER_PROMPT_DISMISSED] == true }
    ) { list, settings, dismissed ->
        if (settings.enabled || dismissed) {
            null
        } else {
            recurringSourceNames(list, ZonedDateTime.now()).firstOrNull()
        }
    }.stateIn(viewModelScope, WhileShown, null)

    init {
        viewModelScope.launch {
            migrateToMultiCurrency(app)
            // An older entry needs older rates, even in a currency already in use.
            combine(displayCurrency, originals.filterNotNull()) { currency, list ->
                (list.map { it.currency }.toSet() + currency) to list.minOfOrNull { it.timeStamp }
            }
                .distinctUntilChanged()
                .collect { currencyRepository.ensureRates() }
        }
    }

    fun retryRates() {
        viewModelScope.launch { currencyRepository.ensureRates() }
    }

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

    /** What the chat may look at right now, or null until everything has loaded. */
    fun chatData(): ChatData? {
        val stored = originals.value ?: return null
        val shown = display.value ?: return null
        val balance = totalMaser.value?.toDouble() ?: return null
        val currency = displayCurrency.value
        val shekels = SupportedCurrency.ILS.code
        val table = rates.value
        val zone = ZoneId.systemDefault()
        val inShekels = toDisplay(stored, shekels, table, zone)
        return ChatData(
            shown.countable(currency),
            currency,
            balance,
            forecast.value,
            ZonedDateTime.now(),
            shekelEntries = inShekels.countable(shekels),
            stored = stored,
            inCurrency = { toDisplay(stored, it, table, zone) },
            waitingForRates = shown.unconverted,
            shekelsWaitingForRates = inShekels.unconverted
        )
    }

    /** A likely mistake in a new entry, checked against what's stored. */
    fun checkNewEntry(entry: NewEntry): EntryWarning? = originals.value?.let {
        checkEntry(it, entry.name, entry.amount, entry.currency, entry.isDonation, entry.timeStamp)
    }

    fun suggestedAmount(name: String, isDonation: Boolean): AmountSuggestion? =
        originals.value?.let { suggestAmount(it, name, isDonation, ZonedDateTime.now()) }

    /** Whether the latest donation under [name] counted for the tax credit; false for a new name. */
    fun lastTaxCredit(name: String): Boolean {
        val key = nameKey(name)
        val last = originals.value?.firstOrNull { it.isDonation && nameKey(it.name) == key }
        return last?.taxCredit == true
    }

    /** The stored entry behind a converted one shown on screen. */
    fun original(entry: History): History =
        originals.value?.firstOrNull { it.id == entry.id } ?: entry

    /**
     * Saves [entries] together, so an import is never half stored. The [emailIds] they were read
     * from are marked reviewed in the same transaction, so an email is never settled without its entries.
     */
    fun addEntries(
        entries: List<NewEntry>,
        emailIds: List<String> = emptyList(),
        onSaved: (List<History>) -> Unit
    ) = runChange {
        val percentage = percentageFlow.first()
        val added = entries.map { it.toHistory(percentage) }
        val ids = db.withWriteTransaction {
            repository.insertAll(added).also {
                if (emailIds.isNotEmpty()) pendingImports.markDone(emailIds)
            }
        }
        onSaved(added.zip(ids) { entry, id -> entry.copy(id = id) })
    }

    /** Undoes [addEntries]: removes the [saved] entries and offers their [emailIds] for review again. */
    fun undoSave(saved: List<History>, emailIds: List<String>) = runChange {
        db.withWriteTransaction {
            repository.deleteAll(saved)
            if (emailIds.isNotEmpty()) pendingImports.markPending(emailIds)
        }
    }

    /** Saves the changes the user chose from a chat answer, all of them or none. */
    fun applyChanges(chosen: ChosenChanges, onSaved: (AppliedChanges) -> Unit) = runChange {
        val percentage = percentageFlow.first()
        val added = chosen.adds.map { it.toHistory(percentage) }
        val ids = db.withWriteTransaction {
            repository.updateAll(chosen.edits.map { it.after })
            repository.deleteAll(chosen.deletes)
            repository.insertAll(added)
        }
        var aliases = emptyMap<String, String>()
        var previousAliases = emptyMap<String, String>()
        var links = 0
        try {
            val renames = aliasesFrom(chosen, app.nameAliasesFlow().first())
            previousAliases = app.rememberNameAliases(renames)
            aliases = renames
            links = chosen.links.size
        } catch (e: IOException) {
            // The entries are saved by now, so the user still gets to see that and undo it.
            Log.w(TAG, "Couldn't remember the names of saved changes", e)
        }
        val saved = added.zip(ids) { entry, id -> entry.copy(id = id) }
        onSaved(
            AppliedChanges(
                added = saved,
                edits = chosen.edits,
                deleted = chosen.deletes,
                aliases = aliases,
                previousAliases = previousAliases,
                links = links,
                splits = splitsOf(chosen, saved)
            )
        )
    }

    /**
     * Undoes [applyChanges], putting every entry and remembered name back as it was, except an entry
     * the user edited again since, along with the rest of a split it's part of. [onUndone] gets the
     * ids of the edited entries that were put back.
     */
    fun undoChanges(applied: AppliedChanges, onUndone: (Set<Int>) -> Unit) = runChange {
        val edits = db.withWriteTransaction {
            val stored = repository.getAll()
            val edits = editsToUndo(applied, stored)
            repository.updateAll(edits)
            repository.deleteAll(addsToUndo(applied, stored))
            repository.insertAll(applied.deleted)
            edits
        }
        onUndone(edits.map { it.id }.toSet())
        app.restoreNameAliases(applied.aliases, applied.previousAliases)
    }

    fun editEntry(entry: History, edit: EntryEdit) {
        val stored = original(entry)
        runChange { repository.update(stored.applyEdit(edit)) }
    }

    /** Sets the tax-credit flag on every donation stored under [name]. */
    fun setTaxCreditForName(name: String, taxCredit: Boolean) {
        val key = nameKey(name)
        val ids = originals.value.orEmpty()
            .filter { it.isDonation && nameKey(it.name) == key }
            .map { it.id }
        if (ids.isNotEmpty()) runChange { repository.setTaxCredit(ids, taxCredit) }
    }

    /** Deletes the stored entry and returns it, so it can be restored exactly. */
    fun deleteEntry(entry: History): History {
        val stored = original(entry)
        runChange { repository.delete(stored) }
        return stored
    }

    fun restoreEntry(entry: History) = runChange { repository.insertAll(listOf(entry)) }

    /** Runs past ViewModel teardown so a started change always reaches the database. */
    private fun runChange(change: suspend () -> Unit) {
        viewModelScope.launch { withContext(NonCancellable) { change() } }
    }

    private companion object {
        const val TAG = "MyMaserHistory"
        val WhileShown = SharingStarted.WhileSubscribed(5_000)
    }
}
