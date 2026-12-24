package com.example.mymaser.settings.gui

import android.Manifest
import android.app.Activity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.PluralsRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Mail
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.mymaser.R
import com.example.mymaser.awaitOrNull
import com.example.mymaser.gmail.GmailProgress
import com.example.mymaser.gmail.gmailAuthorizationRequest
import com.example.mymaser.gui.components.Note
import com.example.mymaser.gui.components.SmallTag
import com.example.mymaser.gui.theme.MaserMotion
import com.example.mymaser.reminders.needsNotificationPermission
import com.example.mymaser.settings.GmailLastCheck
import com.example.mymaser.settings.GmailOutcome
import com.example.mymaser.settings.GmailSettings
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class GmailState { NeedsAi, Disconnected, Reconnect, Connected }

/** Connect Gmail so payslips and receipts are found daily; read-only, always reviewed first. */
@Composable
fun GmailSetting(
    settings: GmailSettings,
    progress: GmailProgress,
    aiEnabled: Boolean,
    onConnected: () -> Unit,
    onDisconnect: () -> Unit,
    onKeywordsChange: (String) -> Unit,
    onCheckNow: () -> Unit
) {
    val activity = LocalActivity.current
    val scope = rememberCoroutineScope()
    var failed by rememberSaveable { mutableStateOf(false) }
    var keywords by rememberSaveable(settings.keywords) { mutableStateOf(settings.keywords) }

    // Emails waiting for review are announced with a notification; importing works without it.
    val notifications =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}

    fun connected() {
        onConnected()
        if (activity != null && needsNotificationPermission(activity)) {
            notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val consent =
        rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
            val result = it
            val granted = result.resultCode == Activity.RESULT_OK && activity != null && try {
                Identity.getAuthorizationClient(activity).getAuthorizationResultFromIntent(
                    result.data
                )
                true
            } catch (_: ApiException) {
                false
            }
            failed = !granted
            if (granted) connected()
        }

    fun connect() {
        val host = activity ?: return
        failed = false
        scope.launch {
            val result = Identity
                .getAuthorizationClient(host)
                .authorize(gmailAuthorizationRequest())
                .awaitOrNull()
            val pending = result?.pendingIntent
            when {
                result == null -> failed = true

                result.hasResolution() && pending != null ->
                    consent.launch(IntentSenderRequest.Builder(pending.intentSender).build())

                else -> connected()
            }
        }
    }

    val state = when {
        !aiEnabled -> GmailState.NeedsAi
        !settings.connected -> GmailState.Disconnected
        settings.needsReconnect -> GmailState.Reconnect
        else -> GmailState.Connected
    }

    GmailHeader(state)
    Note(stringResource(R.string.gmail_description))

    AnimatedContent(
        targetState = state,
        transitionSpec = { MaserMotion.swapIn togetherWith MaserMotion.swapOut },
        label = "gmail_state"
    ) { current ->
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (current) {
                GmailState.NeedsAi -> Note(stringResource(R.string.gmail_needs_ai))

                GmailState.Disconnected -> Button(onClick = ::connect) {
                    Text(stringResource(R.string.gmail_connect))
                }

                GmailState.Reconnect, GmailState.Connected -> {
                    if (current == GmailState.Reconnect) {
                        Note(
                            stringResource(R.string.gmail_reconnect_needed),
                            color = MaterialTheme.colorScheme.error
                        )
                        Button(onClick = ::connect) { Text(stringResource(R.string.gmail_connect)) }
                    }
                    OutlinedTextField(
                        value = keywords,
                        onValueChange = { keywords = it },
                        label = { Text(stringResource(R.string.gmail_keywords)) },
                        supportingText = { Text(stringResource(R.string.gmail_keywords_hint)) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.small
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        AnimatedVisibility(
                            visible = keywords != settings.keywords,
                            enter = MaserMotion.swapIn,
                            exit = MaserMotion.swapOut
                        ) {
                            Button(onClick = { onKeywordsChange(keywords) }) {
                                Text(stringResource(R.string.save))
                            }
                        }
                        OutlinedButton(
                            onClick = onCheckNow,
                            enabled = progress == GmailProgress.Idle
                        ) {
                            Text(stringResource(R.string.gmail_check_now))
                        }
                        TextButton(onClick = onDisconnect) {
                            Text(stringResource(R.string.gmail_disconnect))
                        }
                    }
                    if (current == GmailState.Connected) CheckStatus(progress, settings.lastCheck)
                    LeftOut(R.plurals.gmail_statements, settings.statements)
                    LeftOut(R.plurals.gmail_unchecked, settings.unchecked)
                }
            }
        }
    }

    AnimatedVisibility(visible = failed, enter = MaserMotion.expand, exit = MaserMotion.collapse) {
        Note(
            stringResource(R.string.gmail_connect_failed),
            color = MaterialTheme.colorScheme.error
        )
    }
}

/** Emails that weren't sent to be read, so the user can see to them. */
@Composable
private fun LeftOut(@PluralsRes text: Int, count: Int) {
    if (count > 0) Note(pluralStringResource(text, count, count))
}

/** What a running check is doing, or how the last one went and when. */
@Composable
private fun CheckStatus(progress: GmailProgress, lastCheck: GmailLastCheck?) {
    val colors = MaterialTheme.colorScheme
    val now by produceState(System.currentTimeMillis(), lastCheck) {
        while (true) {
            value = System.currentTimeMillis()
            delay(MINUTE_MILLIS.milliseconds)
        }
    }
    val status = when (progress) {
        GmailProgress.Running ->
            Status(
                stringResource(R.string.gmail_checking),
                colors.onSurfaceVariant,
                progress,
                busy = true
            )

        GmailProgress.Waiting ->
            Status(
                stringResource(R.string.gmail_waiting),
                colors.onSurfaceVariant,
                progress,
                busy = true
            )

        GmailProgress.Retrying ->
            Status(
                stringResource(R.string.gmail_retrying),
                colors.onSurfaceVariant,
                progress,
                busy = true
            )

        GmailProgress.Idle -> lastCheck?.let { check ->
            val ago = timeAgo(now - check.atMillis)
            val kind = check.outcome
            when (check.outcome) {
                GmailOutcome.Found -> Status(
                    pluralStringResource(R.plurals.gmail_last_found, check.found, check.found, ago),
                    colors.primary,
                    kind
                )

                GmailOutcome.NothingNew ->
                    Status(
                        stringResource(R.string.gmail_last_nothing, ago),
                        colors.onSurfaceVariant,
                        kind
                    )

                GmailOutcome.Locked -> Status(
                    stringResource(R.string.gmail_last_locked, ago),
                    colors.error,
                    kind
                )

                GmailOutcome.AiUnavailable ->
                    Status(
                        stringResource(R.string.gmail_last_ai_unavailable, ago),
                        colors.onSurfaceVariant,
                        kind
                    )

                GmailOutcome.Failed -> Status(
                    stringResource(R.string.gmail_last_failed, ago),
                    colors.error,
                    kind
                )
            }
        }
    }
    // Only a check starting or ending is announced, not the "minutes ago" ticking over.
    val justFinished = lastCheck != null && now - lastCheck.atMillis < MINUTE_MILLIS
    AnimatedContent(
        targetState = status,
        transitionSpec = { MaserMotion.swapIn togetherWith MaserMotion.swapOut },
        contentKey = { it?.kind },
        label = "gmail_check_status"
    ) { shown ->
        if (shown == null) return@AnimatedContent
        val announce = shown.busy || justFinished
        Row(
            modifier = Modifier.semantics(mergeDescendants = true) {
                if (announce) liveRegion = LiveRegionMode.Polite
            },
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (shown.busy) {
                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
            }
            Note(shown.text, color = shown.color)
        }
    }
}

@Composable
private fun timeAgo(elapsedMillis: Long): String {
    val minutes = (elapsedMillis.coerceAtLeast(0) / MINUTE_MILLIS).toInt()
    val hours = minutes / 60
    val days = hours / 24
    return when {
        minutes < 1 -> stringResource(R.string.gmail_checked_just_now)
        hours < 1 -> pluralStringResource(R.plurals.gmail_minutes_ago, minutes, minutes)
        days < 1 -> pluralStringResource(R.plurals.gmail_hours_ago, hours, hours)
        else -> pluralStringResource(R.plurals.gmail_days_ago, days, days)
    }
}

private const val MINUTE_MILLIS = 60_000L

/** [kind] is the progress or outcome shown, so a status only changing its time isn't a new one. */
private data class Status(
    val text: String,
    val color: Color,
    val kind: Any,
    val busy: Boolean = false
)

@Composable
private fun GmailHeader(state: GmailState) {
    val colors = MaterialTheme.colorScheme
    val [label, container, content] = when (state) {
        GmailState.Connected -> Triple(
            R.string.gmail_connected,
            colors.primaryContainer,
            colors.onPrimaryContainer
        )

        GmailState.Reconnect -> Triple(
            R.string.gmail_status_reconnect,
            colors.errorContainer,
            colors.onErrorContainer
        )

        GmailState.Disconnected ->
            Triple(
                R.string.gmail_status_not_connected,
                colors.surfaceContainerHigh,
                colors.onSurfaceVariant
            )

        GmailState.NeedsAi -> Triple(
            R.string.gmail_status_off,
            colors.surfaceContainerHigh,
            colors.onSurfaceVariant
        )
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            Icons.Outlined.Mail,
            contentDescription = null,
            tint = colors.onSurfaceVariant,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(12.dp))
        Text(
            stringResource(R.string.gmail_title),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1f)
        )
        SmallTag(text = stringResource(label), containerColor = container, contentColor = content)
    }
}
