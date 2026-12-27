package com.example.mymaser.ai

import android.content.Context
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.example.mymaser.core.dataStore
import com.example.mymaser.document.LearnedLayout
import com.example.mymaser.preferences.SettingsKeys
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONException
import org.json.JSONObject

/** Names as documents write them mapped to the user's own, see [com.example.mymaser.ai.aliasKey]. */
fun Context.nameAliasesFlow(): Flow<Map<String, String>> = dataStore.data
    .map { decodeAliases(it[SettingsKeys.NAME_ALIASES]) }
    .distinctUntilChanged()

/** Remembers [aliases], and returns what [restoreNameAliases] needs to undo it. */
suspend fun Context.rememberNameAliases(aliases: Map<String, String>): Map<String, String> {
    if (aliases.isEmpty()) return emptyMap()
    var previous = emptyMap<String, String>()
    dataStore.edit {
        val before = decodeAliases(it[SettingsKeys.NAME_ALIASES])
        val after = aliasesWith(before, aliases)
        previous = aliasesToRestore(before, aliases, after)
        it[SettingsKeys.NAME_ALIASES] = JSONObject(after).toString()
    }
    return previous
}

/** Forgets the [added] aliases and puts back the [previous] ones from before they were remembered. */
suspend fun Context.restoreNameAliases(added: Map<String, String>, previous: Map<String, String>) {
    if (added.isEmpty()) return
    dataStore.edit {
        val restored = aliasesWithout(decodeAliases(it[SettingsKeys.NAME_ALIASES]), added, previous)
        it[SettingsKeys.NAME_ALIASES] = JSONObject(restored).toString()
    }
}

internal const val MAX_ALIASES = 300

/** [stored] with [added] as the newest; past [MAX_ALIASES] the oldest are dropped. */
internal fun aliasesWith(
    stored: Map<String, String>,
    added: Map<String, String>
): Map<String, String> = (stored - added.keys + added).newest()

/** What [before] held under the keys of [added], even when it's the same, and what they pushed out. */
internal fun aliasesToRestore(
    before: Map<String, String>,
    added: Map<String, String>,
    after: Map<String, String>
): Map<String, String> = before.filterKeys { it in added || it !in after }

/**
 * [stored] without [added] and with [previous] back, except for names remembered anew since. Those
 * pushed out were the oldest, so they go first again.
 */
internal fun aliasesWithout(
    stored: Map<String, String>,
    added: Map<String, String>,
    previous: Map<String, String>
): Map<String, String> {
    val undone = added.filter { [key, name] -> stored.getOrDefault(key, name) == name }.keys
    val pushedOut = previous - added.keys - stored.keys
    return (pushedOut + (stored - undone) + previous.filterKeys { it in undone }).newest()
}

private fun Map<String, String>.newest(): Map<String, String> =
    entries.toList().takeLast(MAX_ALIASES).associate { it.toPair() }

private fun decodeAliases(json: String?): Map<String, String> {
    if (json.isNullOrEmpty()) return emptyMap()
    return try {
        val obj = JSONObject(json)
        obj.keys().asSequence().associateWith { obj.getString(it) }
    } catch (_: JSONException) {
        emptyMap()
    }
}

/** Leaves the key out when nothing is learned, as [hasLearned] goes by it. */
private fun <T> MutablePreferences.setLearned(
    key: Preferences.Key<String>,
    before: List<T>,
    after: List<T>,
    toJson: (List<T>) -> String
) {
    if (after == before) return
    if (after.isEmpty()) remove(key) else this[key] = toJson(after)
}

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

/** The document layouts learned from what the user confirmed. */
suspend fun Context.learnedLayouts(): List<LearnedLayout> =
    layoutsFromJson(dataStore.data.first()[SettingsKeys.LEARNED_LAYOUTS])

suspend fun Context.updateLearnedLayouts(change: (List<LearnedLayout>) -> List<LearnedLayout>) {
    dataStore.edit {
        val before = layoutsFromJson(it[SettingsKeys.LEARNED_LAYOUTS])
        it.setLearned(SettingsKeys.LEARNED_LAYOUTS, before, change(before), ::layoutsToJson)
    }
}

/** The quick-add wordings learned from what the user saved. */
suspend fun Context.notePatterns(): List<NotePattern> =
    notesFromJson(dataStore.data.first()[SettingsKeys.NOTE_PATTERNS])

suspend fun Context.updateNotePatterns(change: (List<NotePattern>) -> List<NotePattern>) {
    dataStore.edit {
        val before = notesFromJson(it[SettingsKeys.NOTE_PATTERNS])
        it.setLearned(SettingsKeys.NOTE_PATTERNS, before, change(before), ::notesToJson)
    }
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
