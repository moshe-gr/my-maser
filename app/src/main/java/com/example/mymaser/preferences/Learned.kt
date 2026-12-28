package com.example.mymaser.preferences

import android.content.Context
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.example.mymaser.core.dataStore

/** Leaves the key out when nothing is learned, as [hasLearned] goes by it. */
internal fun <T> MutablePreferences.setLearned(
    key: Preferences.Key<String>,
    before: List<T>,
    after: List<T>,
    toJson: (List<T>) -> String
) {
    if (after == before) return
    if (after.isEmpty()) remove(key) else this[key] = toJson(after)
}

/** What the app learned from use, which the user can have it forget. */
private val LEARNED = listOf(
    SettingsKeys.QUESTION_PATTERNS,
    SettingsKeys.LEARNED_LAYOUTS,
    SettingsKeys.NOTE_PATTERNS
)

internal fun Preferences.hasLearned(): Boolean = LEARNED.any { it in this }

suspend fun Context.forgetLearned() {
    dataStore.edit { prefs -> LEARNED.forEach { prefs.remove(it) } }
}
