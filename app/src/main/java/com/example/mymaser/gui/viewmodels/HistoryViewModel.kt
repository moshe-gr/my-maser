package com.example.mymaser.gui.viewmodels

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.mymaser.history.EntryEdit
import com.example.mymaser.history.History
import com.example.mymaser.history.followUpDay
import com.example.mymaser.history.nameKey
import com.example.mymaser.preferences.DEFAULT_MASER_PERCENTAGE
import com.example.mymaser.preferences.maserPercentageFlow
import com.example.mymaser.records.Notice
import com.example.mymaser.records.Notices
import com.example.mymaser.records.RecordChanges
import com.example.mymaser.records.RecordsSource
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** The entries as shown, and changing those already stored. */
class HistoryViewModel(private val app: Application) : AndroidViewModel(app) {

    private val source = RecordsSource.getInstance(app)
    private val changes = RecordChanges.getInstance(app)
    private val notices = Notices.instance

    /** Entries converted to the display currency. Null until the first load finishes. */
    val history: StateFlow<List<History>?> = source.current.map { it?.shown?.entries }
        .stateIn(viewModelScope, SharingStarted.Eagerly, source.current.value?.shown?.entries)

    val maserPercentage: StateFlow<Float> = app.maserPercentageFlow()
        .stateIn(viewModelScope, SharingStarted.Eagerly, DEFAULT_MASER_PERCENTAGE)

    /** The stored entry behind a converted one shown on screen. */
    fun original(entry: History): History = source.original(entry)

    fun editEntry(entry: History, edit: EntryEdit) {
        val stored = original(entry)
        changes.start {
            editEntry(stored, edit)
            if (edit.remindOn != null && edit.remindOn != stored.followUpDay) {
                notices.checkReminders(app)
            }
        }
    }

    /** Sets the tax-credit flag on every donation stored under [name]. */
    fun setTaxCreditForName(name: String, taxCredit: Boolean) {
        val key = nameKey(name)
        val ids = source.current.value?.stored.orEmpty()
            .filter { it.isDonation && nameKey(it.name) == key }
            .map { it.id }
        if (ids.isNotEmpty()) changes.start { setTaxCredit(ids, taxCredit) }
    }

    /** The stored entry is kept for the undo, so it can be restored exactly. */
    fun deleteEntry(entry: History) {
        val stored = original(entry)
        changes.start {
            deleteEntry(stored)
            notices.post(Notice.EntryDeleted) { start { restoreEntry(stored) } }
        }
    }
}
