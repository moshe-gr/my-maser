package com.example.mymaser.settings.gui

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.example.mymaser.R
import com.example.mymaser.gui.components.ControlRow
import com.example.mymaser.gui.components.Note
import com.example.mymaser.gui.components.SegmentedChoice
import com.example.mymaser.gui.components.SwitchRow
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews
import com.example.mymaser.preferences.MaserBasis

@Composable
fun AiSetting(
    enabled: Boolean,
    basis: MaserBasis,
    onEnabledChange: (Boolean) -> Unit,
    onBasisChange: (MaserBasis) -> Unit
) {
    var showDetails by rememberSaveable { mutableStateOf(false) }
    SwitchRow(
        title = stringResource(R.string.ai_enabled),
        subtitle = stringResource(R.string.ai_privacy_note),
        checked = enabled,
        onCheckedChange = onEnabledChange
    )
    TextButton(onClick = { showDetails = true }) { Text(stringResource(R.string.ai_privacy_title)) }
    SettingsDivider()
    Text(
        text = stringResource(R.string.maser_basis_title),
        style = MaterialTheme.typography.titleSmall
    )
    SegmentedChoice(
        options = listOf(
            MaserBasis.Net to stringResource(R.string.maser_basis_net),
            MaserBasis.Gross to stringResource(R.string.maser_basis_gross)
        ),
        selected = basis,
        onSelect = onBasisChange
    )
    Note(stringResource(R.string.maser_basis_hint))

    if (showDetails) AiPrivacyDialog(onDismiss = { showDetails = false })
}

/** Everything the app may send to Gemini, which is too long to read next to the switch. */
@Composable
internal fun AiPrivacyDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.ai_privacy_title)) },
        text = {
            Text(
                text = stringResource(R.string.ai_privacy_details),
                modifier = Modifier.verticalScroll(rememberScrollState())
            )
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
        }
    )
}

/** What the app recognizes by itself after seeing it before; shown only once there is any. */
@Composable
fun LearnedSetting(onForget: () -> Unit) {
    ControlRow(
        title = stringResource(R.string.learned_title),
        subtitle = stringResource(R.string.learned_summary)
    ) {
        TextButton(onClick = onForget) { Text(stringResource(R.string.learned_forget)) }
    }
}

@ScreenPreviews
@Composable
private fun AiPrivacyDialogPreview() {
    MaserPreview { AiPrivacyDialog(onDismiss = {}) }
}

@ScreenPreviews
@Composable
private fun LearnedSettingPreview() {
    MaserPreview { LearnedSetting(onForget = {}) }
}
