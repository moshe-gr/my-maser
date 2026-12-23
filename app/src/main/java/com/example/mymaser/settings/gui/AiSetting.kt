package com.example.mymaser.settings.gui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.example.mymaser.R
import com.example.mymaser.gui.components.ControlRow
import com.example.mymaser.gui.components.Note
import com.example.mymaser.gui.components.SegmentedChoice
import com.example.mymaser.gui.components.SwitchRow
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews
import com.example.mymaser.settings.MaserBasis

@Composable
fun AiSetting(
    enabled: Boolean,
    basis: MaserBasis,
    onEnabledChange: (Boolean) -> Unit,
    onBasisChange: (MaserBasis) -> Unit
) {
    SwitchRow(
        title = stringResource(R.string.ai_enabled),
        subtitle = stringResource(R.string.ai_privacy_note),
        checked = enabled,
        onCheckedChange = onEnabledChange
    )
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
private fun LearnedSettingPreview() {
    MaserPreview { LearnedSetting(onForget = {}) }
}
