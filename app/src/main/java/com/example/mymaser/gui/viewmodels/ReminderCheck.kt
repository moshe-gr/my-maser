package com.example.mymaser.gui.viewmodels

import android.content.Context
import com.example.mymaser.records.Notices
import com.example.mymaser.reminders.canPostNotifications
import com.example.mymaser.reminders.reminderSettingsFlow
import kotlinx.coroutines.flow.first

/** To be called once a day to be reminded on was saved. */
internal suspend fun Notices.checkReminders(context: Context) {
    val areOn = context.reminderSettingsFlow().first().enabled
    if (!areOn || !canPostNotifications(context)) sayRemindersOff()
}
