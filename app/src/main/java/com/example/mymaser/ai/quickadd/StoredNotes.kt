package com.example.mymaser.ai.quickadd

import android.content.Context
import androidx.datastore.preferences.core.edit
import com.example.mymaser.core.dataStore
import com.example.mymaser.preferences.SettingsKeys
import com.example.mymaser.preferences.setLearned
import kotlinx.coroutines.flow.first

/** The quick-add wordings learned from what the user saved. */
suspend fun Context.notePatterns(): List<NotePattern> =
    notesFromJson(dataStore.data.first()[SettingsKeys.NOTE_PATTERNS])

suspend fun Context.updateNotePatterns(change: (List<NotePattern>) -> List<NotePattern>) {
    dataStore.edit {
        val before = notesFromJson(it[SettingsKeys.NOTE_PATTERNS])
        it.setLearned(SettingsKeys.NOTE_PATTERNS, before, change(before), ::notesToJson)
    }
}
