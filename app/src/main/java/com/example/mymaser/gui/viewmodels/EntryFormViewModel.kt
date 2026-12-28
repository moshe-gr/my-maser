package com.example.mymaser.gui.viewmodels

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.mymaser.ai.quickadd.learning
import com.example.mymaser.ai.quickadd.updateNotePatterns
import com.example.mymaser.core.WhileShown
import com.example.mymaser.core.runChange
import com.example.mymaser.history.AmountSuggestion
import com.example.mymaser.history.EntryWarning
import com.example.mymaser.history.NewEntry
import com.example.mymaser.history.nameKey
import com.example.mymaser.history.rankSuggestedNames
import com.example.mymaser.history.suggestAmount
import com.example.mymaser.records.Notice
import com.example.mymaser.records.Notices
import com.example.mymaser.records.RecordChanges
import com.example.mymaser.records.RecordsSource
import com.example.mymaser.records.save
import java.time.ZonedDateTime
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** What the add form suggests from the records, and saving what's typed in it. */
class EntryFormViewModel(private val app: Application) : AndroidViewModel(app) {

    private val source = RecordsSource.getInstance(app)
    private val changes = RecordChanges.getInstance(app)
    private val notices = Notices.instance

    private val stored get() = source.current.value?.stored

    val incomeNames: StateFlow<List<String>> = rankedNames(isDonation = false)

    val donationNames: StateFlow<List<String>> = rankedNames(isDonation = true)

    private fun rankedNames(isDonation: Boolean): StateFlow<List<String>> = source.current
        .filterNotNull()
        .map { all ->
            rankSuggestedNames(
                all.stored.filter { it.isDonation == isDonation },
                ZonedDateTime.now()
            )
        }
        .stateIn(viewModelScope, WhileShown, emptyList())

    fun suggestedAmount(name: String, isDonation: Boolean): AmountSuggestion? =
        stored?.let { suggestAmount(it, name, isDonation, ZonedDateTime.now()) }

    /** Whether the latest donation under [name] counted for the tax credit; false for a new name. */
    fun lastTaxCredit(name: String): Boolean {
        val key = nameKey(name)
        val last = stored?.firstOrNull { it.isDonation && nameKey(it.name) == key }
        return last?.taxCredit == true
    }

    fun check(entry: NewEntry): EntryWarning? = source.check(entry)

    /** The wording [entry] was typed as in quick add, if it was, means it from now on. */
    fun save(entry: NewEntry) {
        changes.save(listOf(entry), notices, Notice.EntrySaved)
        if (entry.typedAs != null) runChange { app.updateNotePatterns { it.learning(entry) } }
    }
}
