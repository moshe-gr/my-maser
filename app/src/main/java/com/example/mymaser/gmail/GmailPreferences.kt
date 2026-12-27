package com.example.mymaser.gmail

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import com.example.mymaser.core.dataStore
import com.example.mymaser.preferences.SettingsKeys
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

enum class GmailOutcome {
    Found,
    NothingNew,

    /** Emails with PDFs no saved password opens were left for later. */
    Locked,

    /** Gemini was busy or out of quota; what's left is read on a later run. */
    AiUnavailable,

    /** Gmail or Gemini couldn't be reached; WorkManager retries. */
    Failed
}

/** The last check that finished; [found] emails are waiting for review after it. */
data class GmailLastCheck(val atMillis: Long, val outcome: GmailOutcome, val found: Int)

data class GmailSettings(
    val connected: Boolean = false,
    val needsReconnect: Boolean = false,
    val keywords: String = DEFAULT_GMAIL_KEYWORDS,
    val lastCheck: GmailLastCheck? = null,
    /** Emails recently left unread because they seem to hold a bank or card statement. */
    val statements: Int = 0,
    /** The same for those with a PDF that's too big or couldn't be checked. */
    val unchecked: Int = 0
)

/** Only a check of Gmail drops the old ones, and there may have been none since. */
private fun Preferences.countLeftOut(key: Preferences.Key<Set<String>>, nowMillis: Long): Int =
    this[key].orEmpty().foundSince(nowMillis - KEEP_LEFT_OUT_MILLIS).size

fun Preferences.gmailSettings(nowMillis: Long): GmailSettings = GmailSettings(
    connected = this[SettingsKeys.GMAIL_CONNECTED] ?: false,
    needsReconnect = this[SettingsKeys.GMAIL_NEEDS_RECONNECT] ?: false,
    keywords = this[SettingsKeys.GMAIL_KEYWORDS] ?: DEFAULT_GMAIL_KEYWORDS,
    lastCheck = gmailLastCheck(),
    statements = countLeftOut(SettingsKeys.GMAIL_STATEMENT_EMAILS, nowMillis),
    unchecked = countLeftOut(SettingsKeys.GMAIL_UNCHECKED_EMAILS, nowMillis)
)

private fun Preferences.gmailLastCheck(): GmailLastCheck? {
    val at = this[SettingsKeys.GMAIL_LAST_CHECK_AT] ?: return null
    val outcome =
        GmailOutcome.entries.firstOrNull { it.name == this[SettingsKeys.GMAIL_LAST_OUTCOME] }
            ?: return null
    return GmailLastCheck(at, outcome, this[SettingsKeys.GMAIL_LAST_FOUND] ?: 0)
}

fun Context.gmailSettingsFlow(): Flow<GmailSettings> = dataStore.data
    .map { it.gmailSettings(System.currentTimeMillis()) }
    .distinctUntilChanged()
