package com.example.mymaser.gui.finance

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.DialogProperties
import com.example.mymaser.R
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews

/**
 * Asks what to do about changes that couldn't be saved. It has to be answered: until then the
 * screens show what was before them, and the user would type them again or go on from old values.
 */
@Composable
internal fun UnsavedDialog(onRetry: () -> Unit, onGiveUp: () -> Unit) = AlertDialog(
    onDismissRequest = {},
    properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
    title = { Text(stringResource(R.string.finance_unsaved_title)) },
    text = {
        Text(
            stringResource(R.string.finance_unsaved_text),
            Modifier.verticalScroll(rememberScrollState())
        )
    },
    confirmButton = { TextButton(onClick = onRetry) { Text(stringResource(R.string.retry)) } },
    dismissButton = {
        TextButton(onClick = onGiveUp) { Text(stringResource(R.string.finance_unsaved_give_up)) }
    }
)

@ScreenPreviews
@Composable
private fun UnsavedDialogPreview() {
    MaserPreview { UnsavedDialog({}, {}) }
}
