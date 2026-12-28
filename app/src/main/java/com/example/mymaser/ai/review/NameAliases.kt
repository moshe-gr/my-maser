package com.example.mymaser.ai.review

import android.content.Context
import androidx.datastore.preferences.core.edit
import com.example.mymaser.core.dataStore
import com.example.mymaser.preferences.SettingsKeys
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONException
import org.json.JSONObject

/** Names as documents write them mapped to the user's own, see [com.example.mymaser.ai.review.aliasKey]. */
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
