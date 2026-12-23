package com.example.mymaser.gui.components

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.example.mymaser.R
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews
import com.example.mymaser.reminders.canPostNotifications
import com.example.mymaser.reminders.needsNotificationPermission
import com.example.mymaser.reminders.openNotificationSettings

/** Shown when the user saves a day to be reminded on while the app can't remind them of anything. */
@Composable
fun RemindersOffDialog(onEnable: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var blocked by rememberSaveable { mutableStateOf(false) }
    val enable = rememberEnableReminders(
        onEnable = {
            onEnable()
            onDismiss()
        },
        onDenied = { blocked = true }
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.reminders_off_title)) },
        text = {
            Text(
                stringResource(
                    if (blocked) R.string.notifications_blocked else R.string.reminders_off_text
                )
            )
        },
        confirmButton = {
            TextButton(
                onClick = {
                    when {
                        blocked -> {
                            // They work as soon as Android allows notifications.
                            onEnable()
                            openNotificationSettings(context)
                            onDismiss()
                        }

                        // Before Android 13 there's no permission to ask for, only the settings.
                        canPostNotifications(context) || needsNotificationPermission(context) ->
                            enable()

                        else -> blocked = true
                    }
                }
            ) {
                Text(stringResource(if (blocked) R.string.open_settings else R.string.turn_on))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.not_now)) }
        }
    )
}

@ScreenPreviews
@Composable
private fun RemindersOffDialogPreview() {
    MaserPreview { RemindersOffDialog(onEnable = {}, onDismiss = {}) }
}
