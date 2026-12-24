package com.example.mymaser.gui.components

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.example.mymaser.R
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews
import com.example.mymaser.reminders.needsNotificationPermission

/**
 * Turns reminders on with [onEnable], first asking for the notification permission if needed;
 * [onDenied] is also called when Android refuses without asking the user again.
 */
@Composable
internal fun rememberEnableReminders(onEnable: () -> Unit, onDenied: () -> Unit = {}): () -> Unit {
    val context = LocalContext.current
    val permission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> if (granted) onEnable() else onDenied() }
    return {
        if (needsNotificationPermission(context)) {
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            onEnable()
        }
    }
}

/**
 * Invites the user to turn on reminders once a recurring source exists, asking for the
 * notification permission only when they accept.
 */
@Composable
fun ReminderPromptCard(sourceName: String, onEnable: () -> Unit, onDismiss: () -> Unit) {
    val enable = rememberEnableReminders(onEnable)

    ActionCard(
        icon = Icons.Outlined.NotificationsActive,
        title = stringResource(R.string.reminder_prompt_title, sourceName),
        text = stringResource(R.string.reminder_prompt_body)
    ) {
        TextButton(onClick = onDismiss) { Text(stringResource(R.string.not_now)) }
        FilledTonalButton(onClick = enable) { Text(stringResource(R.string.turn_on)) }
    }
}

@ScreenPreviews
@Composable
private fun ReminderPromptCardPreview() {
    MaserPreview { ReminderPromptCard("Yad Eliezer", onEnable = {}, onDismiss = {}) }
}
