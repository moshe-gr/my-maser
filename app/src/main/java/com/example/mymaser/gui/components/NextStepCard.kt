package com.example.mymaser.gui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.EventRepeat
import androidx.compose.material.icons.outlined.PriceChange
import androidx.compose.material.icons.outlined.Receipt
import androidx.compose.material.icons.outlined.VolunteerActivism
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.mymaser.R
import com.example.mymaser.gui.formatCurrency
import com.example.mymaser.gui.label
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews
import com.example.mymaser.history.DueStatus
import com.example.mymaser.history.History
import com.example.mymaser.history.NextStep
import com.example.mymaser.history.Prediction
import com.example.mymaser.history.Prefill
import java.time.LocalDate

/** How a [NextStep] is put to the user. */
private class StepWords(
    val icon: ImageVector,
    val title: String,
    val text: String,
    val action: String,
    val dismiss: String,
    val note: String? = null
)

/** One thing worth doing now. [onAction] prepares it for review, and nothing is saved by itself. */
@Composable
fun NextStepCard(step: NextStep, onAction: () -> Unit, onDismiss: () -> Unit) {
    val words = step.words()
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(words.icon, contentDescription = null)
                Text(words.title, style = MaterialTheme.typography.titleSmall)
            }
            Text(words.text, style = MaterialTheme.typography.bodyMedium)
            words.note?.let { Note(it) }
            Row(
                modifier = Modifier.align(Alignment.End),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TextButton(onClick = onDismiss) { Text(words.dismiss) }
                FilledTonalButton(onClick = onAction) { Text(words.action) }
            }
        }
    }
}

@Composable
private fun NextStep.words(): StepWords = when (this) {
    is NextStep.GiveMaser -> StepWords(
        icon = Icons.Outlined.VolunteerActivism,
        title = stringResource(R.string.step_give_title, formatCurrency(owed, true, currency)),
        text = stringResource(
            R.string.step_give_text,
            usual.joinToString(", ") {
                val amount = formatCurrency((it.amount ?: 0F).toDouble(), true, currency)
                "${isolated(it.name)} ($amount)"
            }
        ),
        action = stringResource(R.string.step_give_action),
        dismiss = stringResource(R.string.not_now),
        note = stringResource(R.string.step_give_note)
    )

    is NextStep.Missed -> StepWords(
        icon = Icons.Outlined.EventRepeat,
        title = stringResource(R.string.step_missed_title, isolated(prediction.name)),
        text = stringResource(
            R.string.step_missed_text,
            formatCurrency(prediction.amount.toDouble(), currencyCode = prediction.currency),
            prediction.expectedDate.label()
        ),
        action = stringResource(R.string.step_missed_action),
        dismiss = stringResource(R.string.step_missed_dismiss)
    )

    is NextStep.AmountChanged -> StepWords(
        icon = Icons.Outlined.PriceChange,
        title = stringResource(
            R.string.step_amount_title,
            isolated(entry.name),
            formatCurrency(entry.amount.toDouble(), currencyCode = entry.currency)
        ),
        text = stringResource(
            R.string.step_amount_text,
            formatCurrency(usual.toDouble(), currencyCode = entry.currency)
        ),
        action = stringResource(R.string.step_amount_action),
        dismiss = stringResource(R.string.step_amount_dismiss)
    )

    is NextStep.ReceiptsMissing -> StepWords(
        icon = Icons.Outlined.Receipt,
        title = stringResource(R.string.step_receipts_title),
        text = stringResource(R.string.step_receipts_text),
        action = stringResource(R.string.follow_up_show),
        dismiss = stringResource(R.string.not_now)
    )
}

@ScreenPreviews
@Composable
private fun NextStepCardPreview() {
    val steps = listOf(
        NextStep.GiveMaser(
            owed = 900.0,
            currency = "ILS",
            usual = listOf(
                Prefill("Yad Eliezer", 180F, "ILS", isDonation = true),
                Prefill("עזר מציון", 360F, "ILS", isDonation = true)
            ),
            incomeId = 1
        ),
        NextStep.Missed(
            Prediction(
                name = "Yad Eliezer",
                isDonation = true,
                expectedDate = LocalDate.of(2026, 10, 5),
                amount = 180F,
                currency = "ILS",
                status = DueStatus.Overdue
            )
        ),
        NextStep.AmountChanged(
            History(name = "Yad Eliezer", amount = 1800F, isDonation = true),
            usual = 180F
        ),
        NextStep.ReceiptsMissing(1)
    )
    MaserPreview {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            steps.forEach { NextStepCard(it, onAction = {}, onDismiss = {}) }
        }
    }
}
