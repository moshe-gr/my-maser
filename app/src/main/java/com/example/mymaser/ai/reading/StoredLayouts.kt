package com.example.mymaser.ai.reading

import android.content.Context
import androidx.datastore.preferences.core.edit
import com.example.mymaser.core.dataStore
import com.example.mymaser.document.LearnedLayout
import com.example.mymaser.preferences.SettingsKeys
import com.example.mymaser.preferences.setLearned
import kotlinx.coroutines.flow.first

/** The document layouts learned from what the user confirmed. */
suspend fun Context.learnedLayouts(): List<LearnedLayout> =
    layoutsFromJson(dataStore.data.first()[SettingsKeys.LEARNED_LAYOUTS])

suspend fun Context.updateLearnedLayouts(change: (List<LearnedLayout>) -> List<LearnedLayout>) {
    dataStore.edit {
        val before = layoutsFromJson(it[SettingsKeys.LEARNED_LAYOUTS])
        it.setLearned(SettingsKeys.LEARNED_LAYOUTS, before, change(before), ::layoutsToJson)
    }
}
