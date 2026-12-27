package com.example.mymaser.preferences

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.edit
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.example.mymaser.core.dataStore
import com.example.mymaser.core.formatAmountInput
import com.example.mymaser.core.toExact
import com.example.mymaser.currency.DEFAULT_CURRENCY
import com.example.mymaser.currency.SupportedCurrency
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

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

fun isValidMaserPercentage(value: Float) = value in MIN_MASER_PERCENTAGE..MAX_MASER_PERCENTAGE

/** "10%" for whole values, "12.5%" otherwise. */
fun formatPercentage(value: Float): String = "${formatAmountInput(value.toExact())}%"
