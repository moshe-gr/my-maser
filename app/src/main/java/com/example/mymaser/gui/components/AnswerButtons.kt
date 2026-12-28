package com.example.mymaser.gui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.mymaser.R
import com.example.mymaser.ai.query.AnswerAction
import com.example.mymaser.ai.query.AnswerButton
import com.example.mymaser.ai.query.AppAction
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews
import com.example.mymaser.history.HistoryQuery
import java.time.LocalDate

/** What can be done next about an answer. [onRemind] gets the entry and the day the user picked. */
@Composable
fun AnswerButtons(
    actions: List<AnswerAction>,
    onAction: (AppAction) -> Unit,
    onRemind: (id: Int, day: LocalDate) -> Unit
) {
    var reminding by rememberSaveable { mutableStateOf<Int?>(null) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        actions.forEach { action ->
            FilledTonalButton(
                onClick = {
                    val chosen = action.action
                    if (chosen is AppAction.Remind) reminding = chosen.id else onAction(chosen)
                }
            ) { Text(action.label()) }
        }
    }
    // The conversation isn't saved, so this may be left from another answer that was here.
    val offered = actions.mapNotNull { (it.action as? AppAction.Remind)?.id }
    reminding?.takeIf { it in offered }?.let { id ->
        ReminderDayPicker(
            day = null,
            onPick = {
                reminding = null
                onRemind(id, it)
            },
            onDismiss = { reminding = null }
        )
    }
}

@Composable
private fun AnswerAction.label(): String = when (button) {
    AnswerButton.AddDonation -> stringResource(R.string.add_donation)

    AnswerButton.TakeCare -> stringResource(R.string.answer_take_care)

    AnswerButton.Remind -> stringResource(R.string.follow_up_remind)

    AnswerButton.AddMissing -> pluralStringResource(R.plurals.answer_add_missing, count, count)

    AnswerButton.ShowWithoutReceipt ->
        pluralStringResource(R.plurals.answer_without_receipt, count, count)
}

@ScreenPreviews
@Composable
private fun AnswerButtonsPreview() {
    MaserPreview {
        AnswerButtons(
            actions = AnswerButton.entries.map {
                AnswerAction(it, AppAction.ShowHistory(HistoryQuery()), count = 3)
            },
            onAction = {},
            onRemind = { _, _ -> }
        )
    }
}
