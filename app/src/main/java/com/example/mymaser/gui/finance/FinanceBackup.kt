package com.example.mymaser.gui.finance

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.mymaser.R
import com.example.mymaser.finance.data.BackupRead
import com.example.mymaser.finance.domain.MIN_BACKUP_PASSWORD_LENGTH
import com.example.mymaser.finance.domain.PasswordProblem
import com.example.mymaser.finance.domain.checkBackupPassword
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews
import java.time.LocalDate

internal enum class BackupStep { Export, Restore }

/**
 * Backing up and restoring: the password, the file, and what came of it. The password is only in
 * [draft], never in the screen's saved state, so it's asked again if Android closed the app
 * meanwhile.
 */
@Composable
internal fun BackupDialogs(
    isUnlocked: Boolean,
    step: BackupStep?,
    draft: BackupDraft,
    work: BackupWork,
    onStepDone: () -> Unit,
    onExport: (Uri, String) -> Unit,
    onRead: (Uri, String) -> Unit,
    onRestore: (BackupRead.Read) -> Unit,
    onDone: () -> Unit
) {
    fun finish() {
        draft.clear()
        onStepDone()
    }

    val creator = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { target ->
        // Without the password, lost if Android closed the app meanwhile, it fails and says so.
        if (target != null) onExport(target, draft.password)
        finish()
    }
    val opener = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        if (it == null) finish() else draft.source = it
    }
    // The launchers above still get their file if it locked while the user was choosing one.
    if (!isUnlocked) return
    when (step) {
        null -> Unit

        BackupStep.Export -> if (draft.password.isEmpty()) {
            NewPasswordDialog(
                onPassword = {
                    draft.password = it
                    creator.launch("my-maser-finances-${LocalDate.now()}.mymaser")
                },
                onDismiss = ::finish
            )
        }

        BackupStep.Restore -> {
            val file = draft.source
            if (file == null) {
                MessageDialog(
                    title = stringResource(R.string.finance_restore),
                    text = stringResource(R.string.finance_restore_text),
                    confirm = stringResource(R.string.finance_choose_backup),
                    onConfirm = { opener.launch(arrayOf("*/*")) },
                    onDismiss = ::finish
                )
            } else {
                PasswordDialog(
                    onPassword = {
                        onRead(file, it)
                        finish()
                    },
                    onDismiss = ::finish
                )
            }
        }
    }
    BackupResult(work, onRestore, onDone)
}

@Composable
private fun BackupResult(
    work: BackupWork,
    onRestore: (BackupRead.Read) -> Unit,
    onDone: () -> Unit
) = when (work) {
    BackupWork.Idle -> Unit

    BackupWork.Working -> AlertDialog(
        onDismissRequest = {},
        confirmButton = {},
        text = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                CircularProgressIndicator(Modifier.size(24.dp))
                Text(stringResource(R.string.finance_backup_working))
            }
        }
    )

    is BackupWork.Exported -> MessageDialog(
        title = stringResource(R.string.finance_back_up),
        text = stringResource(
            if (work.isDone) R.string.finance_backup_saved else R.string.finance_backup_failed
        ),
        confirm = stringResource(R.string.close),
        onConfirm = onDone,
        onDismiss = onDone,
        canCancel = false
    )

    is BackupWork.ReadyToRestore -> {
        val snapshot = work.backup.snapshot
        MessageDialog(
            title = stringResource(R.string.finance_replace_title),
            text = if (snapshot.accounts.isEmpty() && snapshot.hasPlans) {
                stringResource(R.string.finance_replace_only_plans)
            } else {
                listOfNotNull(
                    stringResource(
                        R.string.finance_replace_text,
                        pluralStringResource(
                            R.plurals.finance_accounts_count,
                            snapshot.accounts.size,
                            snapshot.accounts.size
                        ),
                        pluralStringResource(
                            R.plurals.finance_txns_count,
                            snapshot.txns.size,
                            snapshot.txns.size
                        )
                    ),
                    stringResource(R.string.finance_replace_plans).takeIf { snapshot.hasPlans }
                ).joinToString(" ")
            },
            confirm = stringResource(R.string.finance_replace),
            onConfirm = { onRestore(work.backup) },
            onDismiss = onDone
        )
    }

    is BackupWork.Refused -> MessageDialog(
        title = stringResource(R.string.finance_restore),
        text = stringResource(
            when (work.reason) {
                BackupRead.Refused -> R.string.finance_backup_refused
                BackupRead.Unsupported -> R.string.finance_backup_unsupported
                else -> R.string.finance_backup_unreadable
            }
        ),
        confirm = stringResource(R.string.close),
        onConfirm = onDone,
        onDismiss = onDone,
        canCancel = false
    )

    is BackupWork.Restored -> MessageDialog(
        title = stringResource(R.string.finance_restore),
        text = stringResource(
            if (work.isDone) R.string.finance_restored else R.string.finance_restore_failed
        ),
        confirm = stringResource(R.string.close),
        onConfirm = onDone,
        onDismiss = onDone,
        canCancel = false
    )
}

@Composable
internal fun DeleteAllDialog(onDelete: () -> Unit, onDismiss: () -> Unit) = MessageDialog(
    title = stringResource(R.string.finance_delete_all_title),
    text = stringResource(R.string.finance_delete_all_text),
    confirm = stringResource(R.string.delete),
    onConfirm = {
        onDismiss()
        onDelete()
    },
    onDismiss = onDismiss
)

@Composable
internal fun MessageDialog(
    title: String,
    text: String,
    confirm: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    canCancel: Boolean = true,
    /** Another thing to do, in place of cancelling, which a tap beside it does as well. */
    other: String? = null,
    onOther: () -> Unit = {}
) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title) },
    text = { Text(text, Modifier.verticalScroll(rememberScrollState())) },
    confirmButton = { TextButton(onClick = onConfirm) { Text(confirm) } },
    dismissButton = when {
        other != null -> {
            { TextButton(onClick = onOther) { Text(other) } }
        }

        canCancel -> {
            { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } }
        }

        else -> null
    }
)

@Composable
private fun NewPasswordDialog(onPassword: (String) -> Unit, onDismiss: () -> Unit) {
    var password by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    val problem = checkBackupPassword(password, again)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.finance_back_up)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(stringResource(R.string.finance_backup_text))
                PasswordField(
                    password,
                    { password = it },
                    stringResource(R.string.finance_password),
                    hint = pluralStringResource(
                        R.plurals.finance_password_too_short,
                        MIN_BACKUP_PASSWORD_LENGTH,
                        MIN_BACKUP_PASSWORD_LENGTH
                    ),
                    isWrong = password.isNotEmpty() && problem == PasswordProblem.TooShort
                )
                val isDifferent = again.isNotEmpty() && problem == PasswordProblem.Different
                PasswordField(
                    again,
                    { again = it },
                    stringResource(R.string.finance_password_again),
                    hint = if (isDifferent) {
                        stringResource(R.string.finance_password_different)
                    } else {
                        null
                    },
                    isWrong = isDifferent
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onPassword(password) }, enabled = problem == null) {
                Text(stringResource(R.string.finance_choose_place))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        }
    )
}

@Composable
private fun PasswordDialog(onPassword: (String) -> Unit, onDismiss: () -> Unit) {
    var password by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.finance_restore)) },
        text = {
            PasswordField(
                password,
                { password = it },
                stringResource(R.string.finance_password_of_backup)
            )
        },
        confirmButton = {
            TextButton(onClick = { onPassword(password) }, enabled = password.isNotEmpty()) {
                Text(stringResource(R.string.finance_open_backup))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        }
    )
}

@Composable
private fun PasswordField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    hint: String? = null,
    isWrong: Boolean = false
) {
    var isShown by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        supportingText = hint?.let { { Text(it) } },
        isError = isWrong,
        singleLine = true,
        visualTransformation =
            if (isShown) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        trailingIcon = {
            IconButton(onClick = { isShown = !isShown }) {
                Icon(
                    if (isShown) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                    contentDescription = stringResource(
                        if (isShown) {
                            R.string.finance_hide_password
                        } else {
                            R.string.finance_show_password
                        }
                    )
                )
            }
        },
        modifier = Modifier.fillMaxWidth()
    )
}

@ScreenPreviews
@Composable
private fun NewPasswordDialogPreview() {
    MaserPreview { NewPasswordDialog({}, {}) }
}
