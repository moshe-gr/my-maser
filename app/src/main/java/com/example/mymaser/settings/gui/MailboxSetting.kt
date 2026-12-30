package com.example.mymaser.settings.gui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.os.Build
import android.os.PersistableBundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MarkunreadMailbox
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.example.mymaser.R
import com.example.mymaser.gui.components.Note
import com.example.mymaser.gui.components.SmallTag
import com.example.mymaser.gui.components.isolated
import com.example.mymaser.gui.theme.MaserMotion
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews
import com.example.mymaser.mailbox.MailboxProblem
import com.example.mymaser.mailbox.MailboxStatus
import com.example.mymaser.reminders.needsNotificationPermission
import com.example.mymaser.settings.MailboxWork
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The code is easier to copy by eye in pieces. The mailbox does without the dashes. */
private const val CODE_PIECE = 5

/** `ClipDescription.EXTRA_IS_SENSITIVE`, written out as only Android 13 and on have that. */
private const val IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"

private val COPIED_SHOWN = 2.seconds

/** What the user can do about the mailbox. */
data class MailboxActions(
    val onStart: () -> Unit = {},
    val onCancel: () -> Unit = {},
    val onConnect: (String) -> Unit = {},
    val museKey: suspend () -> String? = { null },
    val onKeyGiven: () -> Unit = {},
    val onNewKey: () -> Unit = {},
    val onDisconnect: (anyway: Boolean) -> Unit = {}
)

/** Connects Muse through a mailbox of the user's own. */
@Composable
fun MailboxSetting(status: MailboxStatus?, work: MailboxWork, actions: MailboxActions) {
    MailboxHeader(status, work.isBusy)
    Note(stringResource(R.string.mailbox_description))
    AnimatedContent(
        targetState = status,
        transitionSpec = { MaserMotion.swapIn togetherWith MaserMotion.swapOut },
        label = "mailbox_status"
    ) { current ->
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (current) {
                null -> Unit

                MailboxStatus.Unavailable -> {
                    Note(stringResource(R.string.mailbox_unavailable))
                    // It may never answer again. The mailbox can't be told without its key.
                    Note(stringResource(R.string.mailbox_not_told))
                    LeaveButton(work.isBusy) { actions.onDisconnect(true) }
                }

                MailboxStatus.Disconnected ->
                    Button(onClick = actions.onStart, enabled = !work.isBusy) {
                        Text(stringResource(R.string.mailbox_connect))
                    }

                is MailboxStatus.SettingUp -> Setup(current.setupCode, work.isBusy, actions)

                is MailboxStatus.Connected -> Connected(current, work, actions)
            }
        }
    }
    work.problem?.let {
        Note(
            stringResource(it.messageRes()),
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            color = MaterialTheme.colorScheme.error
        )
    }
    // Without the key that's all there is, and it's offered above.
    if (work.canLeaveAnyway && status != MailboxStatus.Unavailable) {
        Note(stringResource(R.string.mailbox_not_told))
        TextButton(onClick = { actions.onDisconnect(true) }) {
            Text(stringResource(R.string.mailbox_disconnect_anyway))
        }
    }
}

@Composable
private fun Setup(setupCode: String, isBusy: Boolean, actions: MailboxActions) {
    var address by rememberSaveable { mutableStateOf("") }
    val uriHandler = LocalUriHandler.current
    val deployUrl = stringResource(R.string.mailbox_deploy_url)
    val code = setupCode.chunked(CODE_PIECE).joinToString("-")

    fun connect() {
        if (address.isNotBlank() && !isBusy) actions.onConnect(address)
    }

    Text(
        stringResource(R.string.mailbox_setup_step_cloudflare),
        style = MaterialTheme.typography.bodyMedium
    )
    // Whatever keeps it in order here must not be copied with it, so it's the style that does.
    SelectionContainer {
        Text(
            code,
            style = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr),
            fontFamily = FontFamily.Monospace
        )
    }
    Buttons {
        CopyButton(R.string.mailbox_copy_code) { code }
        OutlinedButton(
            onClick = {
                try {
                    uriHandler.openUri(deployUrl)
                } catch (_: IllegalArgumentException) {
                    // No browser. The code can still be used on a computer.
                } catch (_: ActivityNotFoundException) {
                    // The same.
                }
            }
        ) { Text(stringResource(R.string.mailbox_open_cloudflare)) }
    }
    Note(stringResource(R.string.mailbox_setup_again))
    Text(
        stringResource(R.string.mailbox_setup_step_address),
        style = MaterialTheme.typography.bodyMedium
    )
    OutlinedTextField(
        value = address,
        onValueChange = { address = it },
        label = { Text(stringResource(R.string.mailbox_address)) },
        supportingText = { Text(stringResource(R.string.mailbox_address_hint)) },
        singleLine = true,
        textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr),
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Uri,
            imeAction = ImeAction.Done
        ),
        keyboardActions = KeyboardActions(onDone = { connect() }),
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.small
    )
    Buttons {
        Button(onClick = ::connect, enabled = address.isNotBlank() && !isBusy) {
            Text(stringResource(R.string.mailbox_claim))
        }
        TextButton(onClick = actions.onCancel, enabled = !isBusy) {
            Text(stringResource(R.string.cancel))
        }
    }
}

@Composable
private fun Connected(status: MailboxStatus.Connected, work: MailboxWork, actions: MailboxActions) {
    val context = LocalContext.current
    // What Muse sends is announced with a notification; collecting works without it.
    val notifications =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    if (status.isRefused) {
        Problem(R.string.mailbox_problem_not_ours)
    } else if (status.isMuseKeyUnsure) {
        Problem(R.string.mailbox_key_unsure)
    } else if (status.hasNewMuseKey) {
        val message = stringResource(R.string.mailbox_muse_message, status.address)
        Text(
            stringResource(R.string.mailbox_muse_step_message),
            style = MaterialTheme.typography.bodyMedium
        )
        CopyButton(R.string.mailbox_copy_message) { message }
        Text(
            stringResource(R.string.mailbox_muse_step_key),
            style = MaterialTheme.typography.bodyMedium
        )
        Buttons {
            CopyButton(R.string.mailbox_copy_key, isSecret = true) { actions.museKey() }
            Button(
                onClick = {
                    actions.onKeyGiven()
                    if (needsNotificationPermission(context)) {
                        notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                },
                enabled = !work.isBusy
            ) {
                Text(stringResource(R.string.mailbox_key_given))
            }
        }
    } else {
        Note(stringResource(R.string.mailbox_ready))
    }
    Note(isolated(status.address))
    Buttons {
        if (!status.hasNewMuseKey || status.isMuseKeyUnsure) {
            OutlinedButton(onClick = actions.onNewKey, enabled = !work.isBusy) {
                Text(stringResource(R.string.mailbox_new_key))
            }
        }
        LeaveButton(work.isBusy) { actions.onDisconnect(false) }
    }
}

@Composable
private fun Problem(@StringRes text: Int) =
    Note(stringResource(text), color = MaterialTheme.colorScheme.error)

/** Disconnects once the user has read what that deletes. */
@Composable
private fun LeaveButton(isBusy: Boolean, onLeave: () -> Unit) {
    var isLeaving by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = { isLeaving = true }, enabled = !isBusy) {
        Text(stringResource(R.string.gmail_disconnect))
    }
    if (isLeaving) {
        AlertDialog(
            onDismissRequest = { isLeaving = false },
            title = { Text(stringResource(R.string.mailbox_disconnect_title)) },
            text = { Text(stringResource(R.string.mailbox_disconnect_text)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        isLeaving = false
                        onLeave()
                    }
                ) { Text(stringResource(R.string.gmail_disconnect)) }
            },
            dismissButton = {
                TextButton(onClick = { isLeaving = false }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }
}

@Composable
private fun Buttons(content: @Composable () -> Unit) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) { content() }
}

/**
 * Copies [text], and says so where Android doesn't. A secret one isn't shown on the screen, by this
 * app or by the keyboard.
 */
@Composable
private fun CopyButton(
    @StringRes label: Int,
    isSecret: Boolean = false,
    text: suspend () -> String?
) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var isCopied by remember { mutableStateOf(false) }
    LaunchedEffect(isCopied) {
        if (isCopied) {
            delay(COPIED_SHOWN)
            isCopied = false
        }
    }
    OutlinedButton(
        onClick = {
            scope.launch {
                text()?.let {
                    clipboard.setClipEntry(clipOf(it, isSecret))
                    isCopied = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU
                }
            }
        }
    ) {
        Text(
            stringResource(if (isCopied) R.string.mailbox_copied else label),
            Modifier.semantics { liveRegion = LiveRegionMode.Polite }
        )
    }
}

private fun clipOf(text: String, isSecret: Boolean): ClipEntry =
    ClipData.newPlainText("", text).apply {
        if (isSecret) {
            description.extras = PersistableBundle().apply {
                putBoolean(IS_SENSITIVE, true)
            }
        }
    }.toClipEntry()

@Composable
private fun MailboxHeader(status: MailboxStatus?, isBusy: Boolean) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            Icons.Outlined.MarkunreadMailbox,
            contentDescription = null,
            tint = colors.onSurfaceVariant,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(12.dp))
        Text(
            stringResource(R.string.mailbox_title),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1f)
        )
        if (isBusy) {
            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
        }
        when (status) {
            null, MailboxStatus.Unavailable -> Unit

            is MailboxStatus.Connected -> SmallTag(
                text = stringResource(R.string.gmail_connected),
                containerColor = colors.primaryContainer,
                contentColor = colors.onPrimaryContainer
            )

            is MailboxStatus.SettingUp, MailboxStatus.Disconnected -> SmallTag(
                text = stringResource(
                    if (status is MailboxStatus.SettingUp) {
                        R.string.mailbox_status_setup
                    } else {
                        R.string.gmail_status_not_connected
                    }
                ),
                containerColor = colors.surfaceContainerHigh,
                contentColor = colors.onSurfaceVariant
            )
        }
    }
}

@StringRes
private fun MailboxProblem.messageRes(): Int = when (this) {
    MailboxProblem.BadAddress -> R.string.mailbox_problem_address

    MailboxProblem.Unreachable -> R.string.mailbox_problem_unreachable

    MailboxProblem.NotAMailbox -> R.string.mailbox_problem_not_mailbox

    MailboxProblem.NoSetupCode -> R.string.mailbox_problem_no_code

    MailboxProblem.WrongCode -> R.string.mailbox_problem_wrong_code

    MailboxProblem.UsedCode -> R.string.mailbox_problem_used_code

    MailboxProblem.NotOurs -> R.string.mailbox_problem_not_ours

    MailboxProblem.NotSaved -> R.string.mailbox_problem_not_saved

    MailboxProblem.NoKey -> R.string.mailbox_unavailable

    // Nothing is asked for or collected here.
    MailboxProblem.TooManyRequests, MailboxProblem.PhoneFull, MailboxProblem.InboxFull,
    MailboxProblem.Other -> R.string.mailbox_problem_other
}

@ScreenPreviews
@Composable
private fun MailboxSetupPreview() {
    MaserPreview {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            MailboxSetting(
                MailboxStatus.SettingUp("0123456789ABCDEFGHJKMNPQRS"),
                MailboxWork(problem = MailboxProblem.WrongCode),
                MailboxActions()
            )
        }
    }
}

@ScreenPreviews
@Composable
private fun MailboxConnectedPreview() {
    MaserPreview {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            MailboxSetting(
                MailboxStatus.Connected(
                    "https://my-maser-mailbox.name.workers.dev",
                    hasNewMuseKey = true
                ),
                MailboxWork(isBusy = true),
                MailboxActions()
            )
        }
    }
}
