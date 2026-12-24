package com.example.mymaser.settings

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.edit
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.example.mymaser.ai.LearnedLayout
import com.example.mymaser.ai.NotePattern
import com.example.mymaser.ai.PatternStore
import com.example.mymaser.ai.QuestionPattern
import com.example.mymaser.ai.layoutsFromJson
import com.example.mymaser.ai.layoutsToJson
import com.example.mymaser.ai.notesFromJson
import com.example.mymaser.ai.notesToJson
import com.example.mymaser.ai.patternsFromJson
import com.example.mymaser.ai.patternsToJson
import com.example.mymaser.currency.BalanceAdjustment
import com.example.mymaser.currency.DEFAULT_CURRENCY
import com.example.mymaser.currency.SupportedCurrency
import com.example.mymaser.dataStore
import com.example.mymaser.gmail.DEFAULT_GMAIL_KEYWORDS
import com.example.mymaser.gmail.KEEP_LEFT_OUT_MILLIS
import com.example.mymaser.gmail.foundSince
import com.example.mymaser.history.dismissing
import com.example.mymaser.history.formatAmountInput
import com.example.mymaser.history.pruneDismissed
import com.example.mymaser.reminders.ReminderSettings
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONException
import org.json.JSONObject

const val DEFAULT_MASER_PERCENTAGE = 10f
const val MIN_MASER_PERCENTAGE = 1f
const val MAX_MASER_PERCENTAGE = 100f
const val CHOMESH_PERCENTAGE = 20f
val PRESET_MASER_PERCENTAGES = listOf(DEFAULT_MASER_PERCENTAGE, CHOMESH_PERCENTAGE)

/** The rates one income can be counted at: the usual [rate] and chomesh, or maser when chomesh is usual. */
fun incomeRateOptions(rate: Float): List<Float> = if (rate ==
    CHOMESH_PERCENTAGE
) {
    PRESET_MASER_PERCENTAGES
} else {
    listOf(rate, CHOMESH_PERCENTAGE).sorted()
}

enum class ThemeMode(val key: String, val nightMode: Int) {
    System("system", AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM),
    Light("light", AppCompatDelegate.MODE_NIGHT_NO),
    Dark("dark", AppCompatDelegate.MODE_NIGHT_YES);

    companion object {
        fun fromKey(key: String?) = entries.firstOrNull { it.key == key } ?: System
    }
}

private const val THEME_MIRROR_PREFS = "theme_mirror"
private const val THEME_MIRROR_KEY = "theme_mode"

/**
 * Makes [mode] the app-wide night mode, so window backgrounds and system UI match it before
 * Compose draws. Also mirrors it to SharedPreferences, which, unlike DataStore, can be read
 * synchronously at start-up.
 */
fun Context.applyThemeMode(mode: ThemeMode) {
    getSharedPreferences(THEME_MIRROR_PREFS, Context.MODE_PRIVATE).edit {
        putString(THEME_MIRROR_KEY, mode.key)
    }
    AppCompatDelegate.setDefaultNightMode(mode.nightMode)
}

/** The last theme passed to [applyThemeMode], or System if it never ran. */
fun Context.mirroredThemeMode(): ThemeMode = ThemeMode.fromKey(
    getSharedPreferences(THEME_MIRROR_PREFS, Context.MODE_PRIVATE).getString(THEME_MIRROR_KEY, null)
)

/** Which payslip figure ma'aser is counted from. */
enum class MaserBasis(val key: String) {
    Net("net"),
    Gross("gross");

    companion object {
        fun fromKey(key: String?) = entries.firstOrNull { it.key == key } ?: Net
    }
}

suspend fun <T> Context.setPreference(key: Preferences.Key<T>, value: T) {
    dataStore.edit { it[key] = value }
}

data class Appearance(
    val themeMode: ThemeMode = ThemeMode.System,
    val displayCurrency: String = DEFAULT_CURRENCY
)

/** The chosen display currency, else the one the old single-currency setting implied. */
fun Preferences.displayCurrency(): String = this[SettingsKeys.DISPLAY_CURRENCY]
    ?: SupportedCurrency.fromSymbol(this[SettingsKeys.LEGACY_CURRENCY_SYMBOL])?.code
    ?: DEFAULT_CURRENCY

fun Context.appearanceFlow(): Flow<Appearance> = dataStore.data
    .map {
        Appearance(
            themeMode = ThemeMode.fromKey(it[SettingsKeys.THEME_MODE]),
            displayCurrency = it.displayCurrency()
        )
    }
    .distinctUntilChanged()

fun Context.displayCurrencyFlow(): Flow<String> = appearanceFlow()
    .map { it.displayCurrency }
    .distinctUntilChanged()

fun Preferences.maserPercentage(): Float =
    this[SettingsKeys.MASER_PERCENTAGE] ?: DEFAULT_MASER_PERCENTAGE

fun Preferences.maserBasis(): MaserBasis = MaserBasis.fromKey(this[SettingsKeys.MASER_BASIS])

fun Preferences.aiEnabled(): Boolean = this[SettingsKeys.AI_ENABLED] ?: false

fun Context.maserPercentageFlow(): Flow<Float> = dataStore.data
    .map { it.maserPercentage() }
    .distinctUntilChanged()

fun Context.maserBasisFlow(): Flow<MaserBasis> = dataStore.data
    .map { it.maserBasis() }
    .distinctUntilChanged()

fun Context.aiEnabledFlow(): Flow<Boolean> = dataStore.data
    .map { it.aiEnabled() }
    .distinctUntilChanged()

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

data class BalanceSetup(val adjustment: BalanceAdjustment?)

/** Null until the multi-currency upgrade has run, so the balance is never shown half-migrated. */
fun Context.balanceSetupFlow(): Flow<BalanceSetup?> = dataStore.data
    .map { prefs ->
        if (prefs[SettingsKeys.MULTI_CURRENCY_MIGRATED] != true) return@map null
        val amount = prefs[SettingsKeys.BALANCE_ADJUSTMENT]
        val currency = prefs[SettingsKeys.BALANCE_ADJUSTMENT_CURRENCY]
        val day = prefs[SettingsKeys.BALANCE_ADJUSTMENT_DAY]
        BalanceSetup(
            if (amount != null && currency != null && day != null) {
                BalanceAdjustment(amount, currency, day)
            } else {
                null
            }
        )
    }
    .distinctUntilChanged()

/** Reminders are posted around this time of day unless the user picks another. */
const val DEFAULT_REMINDER_MINUTE_OF_DAY = 19 * 60

fun minuteOfDayToTime(minuteOfDay: Int): LocalTime =
    LocalTime.of(minuteOfDay / 60, minuteOfDay % 60)

fun LocalTime.toMinuteOfDay(): Int = hour * 60 + minute

fun Preferences.reminderSettings(): ReminderSettings = ReminderSettings(
    enabled = this[SettingsKeys.REMINDERS_ENABLED] ?: false,
    expectedEntries = this[SettingsKeys.REMINDER_EXPECTED] ?: true,
    balance = this[SettingsKeys.REMINDER_BALANCE] ?: true,
    yearInReview = this[SettingsKeys.REMINDER_REVIEW] ?: true,
    followUps = this[SettingsKeys.REMINDER_FOLLOW_UPS] ?: true
)

fun Preferences.reminderMinuteOfDay(): Int =
    this[SettingsKeys.REMINDER_MINUTE_OF_DAY] ?: DEFAULT_REMINDER_MINUTE_OF_DAY

fun Context.reminderSettingsFlow(): Flow<ReminderSettings> = dataStore.data
    .map { it.reminderSettings() }
    .distinctUntilChanged()

fun Context.reminderMinuteOfDayFlow(): Flow<Int> = dataStore.data
    .map { it.reminderMinuteOfDay() }
    .distinctUntilChanged()

fun Context.dismissedPredictionsFlow(): Flow<Set<String>> = dataStore.data
    .map { it[SettingsKeys.DISMISSED_PREDICTIONS].orEmpty() }
    .distinctUntilChanged()

/** Hides a due prediction (by its key) until its month has passed. */
suspend fun Context.dismissPrediction(key: String) {
    dataStore.edit {
        val current = it[SettingsKeys.DISMISSED_PREDICTIONS].orEmpty()
        it[SettingsKeys.DISMISSED_PREDICTIONS] = pruneDismissed(current + key, LocalDate.now())
    }
}

fun Context.dismissedStepsFlow(): Flow<Set<String>> = dataStore.data
    .map { it[SettingsKeys.DISMISSED_STEPS].orEmpty() }
    .distinctUntilChanged()

/** Puts a next step away (by its key) until there's something new to say. */
suspend fun Context.dismissStep(key: String) {
    dataStore.edit {
        val current = it[SettingsKeys.DISMISSED_STEPS].orEmpty()
        it[SettingsKeys.DISMISSED_STEPS] = dismissing(current, key)
    }
}

/** Tax years the user marked as already claimed. */
fun Context.claimedTaxYearsFlow(): Flow<Set<Int>> = dataStore.data.map { prefs ->
    prefs[SettingsKeys.TAX_CLAIMED_YEARS].orEmpty().mapNotNull { it.toIntOrNull() }.toSet()
}

suspend fun Context.setTaxYearClaimed(year: Int, claimed: Boolean) {
    dataStore.edit {
        val current = it[SettingsKeys.TAX_CLAIMED_YEARS].orEmpty()
        it[SettingsKeys.TAX_CLAIMED_YEARS] =
            if (claimed) current + year.toString() else current - year.toString()
    }
}

fun isValidMaserPercentage(value: Float) = value in MIN_MASER_PERCENTAGE..MAX_MASER_PERCENTAGE

/** "10%" for whole values, "12.5%" otherwise. */
fun formatPercentage(value: Float): String = "${formatAmountInput(value)}%"
