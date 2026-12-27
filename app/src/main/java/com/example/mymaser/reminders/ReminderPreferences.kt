package com.example.mymaser.reminders

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import com.example.mymaser.core.dataStore
import com.example.mymaser.preferences.SettingsKeys
import java.time.LocalTime
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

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
