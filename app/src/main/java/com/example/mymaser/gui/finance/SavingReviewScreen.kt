package com.example.mymaser.gui.finance

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.mymaser.R
import com.example.mymaser.finance.SavingDraft
import com.example.mymaser.finance.StatementImport
import com.example.mymaser.finance.data.BalancePoint
import com.example.mymaser.finance.data.DocumentDetail
import com.example.mymaser.finance.data.Holding
import com.example.mymaser.finance.data.HoldingKind
import com.example.mymaser.finance.savingsIn
import com.example.mymaser.gui.components.ChipRow
import com.example.mymaser.gui.components.LabelValueRow
import com.example.mymaser.gui.components.Note
import com.example.mymaser.gui.components.ScreenColumn
import com.example.mymaser.gui.components.SheetTitle
import com.example.mymaser.gui.components.isolated
import com.example.mymaser.gui.components.rememberToday
import com.example.mymaser.gui.components.surfaceCardColors
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews
import com.example.mymaser.gui.theme.tabular
import java.time.LocalDate

/** What the user does with something saved that Muse told of. */
internal class SavingActions(
    val onChange: ((SavingDraft) -> SavingDraft) -> Unit,
    val onSave: () -> Unit
)

/** What Muse says of something saved, for the user to check and correct. */
@Composable
internal fun SavingReviewScreen(
    state: StatementImport.SavingReview,
    holdings: List<Holding>,
    actions: SavingActions
) {
    val draft = state.draft
    val onChange = actions.onChange
    val today = rememberToday()
    val update = remember(draft, holdings) { draft.toUpdate(holdings) }
    ScreenColumn {
        SheetTitle(stringResource(R.string.inbox_saving_title))
        Note(stringResource(R.string.inbox_compare))
        Card(colors = surfaceCardColors(), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val target = holdings.firstOrNull { it.id == draft.target }
                SavingTarget(draft, target, holdings.savingsIn(draft.currency), onChange)
                BalanceFields(
                    target?.kind ?: draft.kind,
                    draft.balance,
                    { balance -> onChange { it.copy(balance = balance) } },
                    draft.currency,
                    draft.day ?: today,
                    today
                ) { day -> onChange { it.copy(day = day) } }
                EarlierBalances(draft)
                DocumentDetails(draft.more, draft.currency)
            }
        }
        Button(
            onClick = actions.onSave,
            enabled = update != null && !state.isSaving,
            modifier = Modifier.fillMaxWidth()
        ) { Text(stringResource(R.string.inbox_saving_save)) }
        if (update == null) Note(stringResource(R.string.finance_loan_incomplete))
    }
}

/** The balances of other days, which are saved too. */
@Composable
private fun EarlierBalances(draft: SavingDraft) {
    val days = draft.history.size
    if (days == 0) return
    var isOpen by rememberSaveable { mutableStateOf(false) }
    Note(pluralStringResource(R.plurals.inbox_saving_history, days, days))
    if (draft.target != null) Note(stringResource(R.string.inbox_saving_history_kept))
    TextButton(onClick = { isOpen = !isOpen }) {
        Text(
            stringResource(
                if (isOpen) {
                    R.string.inbox_saving_history_hide
                } else {
                    R.string.inbox_saving_history_show
                }
            )
        )
    }
    if (!isOpen) return
    InParts(draft.history) { [_, day, amount] ->
        LabelValueRow(
            day.shortLabel(),
            formatMinor(amount, draft.currency),
            MaterialTheme.typography.bodyLarge.tabular
        )
    }
}

/** What the document calls it, as only the name of the one that was chosen is shown otherwise. */
@Composable
internal fun NamedOtherwise(name: String, target: Holding) {
    if (name.isBlank() || name == target.name) return
    Finding(Icons.Outlined.Info, stringResource(R.string.inbox_named, isolated(name)))
}

/** Whether it's one that's here already, as adding it again would count it twice. */
@Composable
private fun SavingTarget(
    draft: SavingDraft,
    target: Holding?,
    holdings: List<Holding>,
    onChange: ((SavingDraft) -> SavingDraft) -> Unit
) {
    if (holdings.isNotEmpty()) {
        Note(stringResource(R.string.inbox_saving_which))
        ChipRow {
            FilterChip(
                selected = target == null,
                onClick = { onChange { it.copy(target = null) } },
                label = { Text(stringResource(R.string.inbox_saving_new)) }
            )
            holdings.forEach { holding ->
                FilterChip(
                    selected = target?.id == holding.id,
                    onClick = { onChange { it.copy(target = holding.id) } },
                    label = { Text(isolated(holding.name)) }
                )
            }
        }
    }
    if (target != null) {
        NamedOtherwise(draft.name, target)
        return
    }
    ChipRow {
        HoldingKind.entries.filter { !it.isOwed }.forEach { kind ->
            FilterChip(
                selected = draft.kind == kind,
                onClick = { onChange { it.copy(kind = kind) } },
                label = { Text(stringResource(kind.labelRes())) }
            )
        }
    }
    NameField(
        draft.name,
        needed(draft.name)
            ?: draft.lastDigits?.let { stringResource(R.string.finance_ends_in, it) }
    ) { name -> onChange { it.copy(name = name) } }
}

@ScreenPreviews
@Composable
private fun SavingReviewPreview() {
    MaserPreview {
        SavingReviewScreen(
            StatementImport.SavingReview(
                "",
                SavingDraft(
                    "Example Pension",
                    HoldingKind.Pension,
                    "ILS",
                    "1234",
                    balance = "250000",
                    day = LocalDate.of(2026, 12, 1),
                    history = listOf(BalancePoint(0, LocalDate.of(2026, 11, 1), 24_500_000)),
                    more = listOf(DocumentDetail(field = "track", value = "Shares"))
                )
            ),
            holdings = listOf(Holding(1, HoldingKind.StudyFund, "קרן השתלמות", "ILS")),
            SavingActions(onChange = {}, onSave = {})
        )
    }
}
