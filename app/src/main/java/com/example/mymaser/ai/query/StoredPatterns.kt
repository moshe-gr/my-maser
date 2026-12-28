package com.example.mymaser.ai.query

import android.content.Context
import androidx.datastore.preferences.core.edit
import com.example.mymaser.core.dataStore
import com.example.mymaser.preferences.SettingsKeys
import com.example.mymaser.preferences.setLearned
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** Ask's learned questions as they change. */
fun Context.questionPatternsFlow(): Flow<List<QuestionPattern>> = dataStore.data
    .map { it[SettingsKeys.QUESTION_PATTERNS] }
    .distinctUntilChanged()
    .map { patternsFromJson(it, LocalDate.now()) }

/** Ask's learned questions, in the phone's own storage. */
class StoredPatterns(private val context: Context) : PatternStore {

    override suspend fun load(): List<QuestionPattern> = context.questionPatternsFlow().first()

    override suspend fun update(change: (List<QuestionPattern>) -> List<QuestionPattern>) {
        context.dataStore.edit {
            val before = patternsFromJson(it[SettingsKeys.QUESTION_PATTERNS], LocalDate.now())
            it.setLearned(
                SettingsKeys.QUESTION_PATTERNS,
                before,
                change(before),
                ::patternsToJson
            )
        }
    }
}
