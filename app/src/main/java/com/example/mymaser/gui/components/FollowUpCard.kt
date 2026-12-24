package com.example.mymaser.gui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.example.mymaser.R
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews
import com.example.mymaser.reminders.canPostNotifications
import com.example.mymaser.reminders.needsNotificationPermission
import com.example.mymaser.reminders.openNotificationSettings

/**
 * Stays on Home while entries are marked to take care of; it can't be dismissed, so none is
 * forgotten. [onRemind] turns reminders on; null when they already are.
 */
@Composable
fun FollowUpCard(entries: Int, onShow: () -> Unit, onRemind: (() -> Unit)? = null) {
    val context = LocalContext.current
    var blocked by rememberSaveable { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        // Back from the settings, where notifications may have been allowed.
        if (canPostNotifications(context)) blocked = false
        onPauseOrDispose {}
    }
    ActionCard(
        icon = Icons.Outlined.Flag,
        title = pluralStringResource(R.plurals.follow_up_card, entries, entries),
        note = if (onRemind != null && blocked) {
            stringResource(R.string.notifications_blocked)
        } else {
            null
        }
    ) {
        if (onRemind != null) {
            val remind = rememberEnableReminders(onRemind, onDenied = { blocked = true })
            if (blocked) {
                TextButton(onClick = { openNotificationSettings(context) }) {
                    Text(stringResource(R.string.open_settings))
                }
            } else {
                // Before Android 13 there's no permission to ask for, only the settings.
                val canAsk = {
                    canPostNotifications(context) || needsNotificationPermission(context)
                }
                TextButton(onClick = { if (canAsk()) remind() else blocked = true }) {
                    Text(stringResource(R.string.follow_up_remind))
                }
            }
        }
        FilledTonalButton(onClick = onShow) { Text(stringResource(R.string.follow_up_show)) }
    }
}

@ScreenPreviews
@Composable
private fun FollowUpCardPreview() {
    MaserPreview { FollowUpCard(entries = 3, onShow = {}, onRemind = {}) }
}
