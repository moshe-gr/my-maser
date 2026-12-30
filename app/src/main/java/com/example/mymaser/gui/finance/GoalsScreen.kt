package com.example.mymaser.gui.finance

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Savings
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import com.example.mymaser.R
import com.example.mymaser.currency.formatPercent
import com.example.mymaser.finance.data.Goal
import com.example.mymaser.finance.domain.GoalState
import com.example.mymaser.finance.domain.goalState
import com.example.mymaser.finance.domain.minorToTyped
import com.example.mymaser.finance.domain.typedToMinor
import com.example.mymaser.gui.components.EmptyState
import com.example.mymaser.gui.components.LabelValueRow
import com.example.mymaser.gui.components.Note
import com.example.mymaser.gui.components.ScreenColumn
import com.example.mymaser.gui.components.TargetBar
import com.example.mymaser.gui.components.isolated
import com.example.mymaser.gui.components.rememberToday
import com.example.mymaser.gui.components.surfaceCardColors
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews
import com.example.mymaser.gui.theme.tabular
import java.time.LocalDate

internal class GoalActions(
    val onSave: (Goal) -> Unit,
    val onAdd: (Goal, Long) -> Unit,
    val onDelete: (Goal) -> Unit
)

private const val NEW = 0L
private const val NONE = -1L

/** What the user saves for, and how far along each is. [currency] is a new one's at first. */
@Composable
internal fun GoalsScreen(goals: List<Goal>, currency: String, actions: GoalActions) {
    var editing by rememberSaveable { mutableLongStateOf(NONE) }
    var adding by rememberSaveable { mutableLongStateOf(NONE) }
    var deleting by rememberSaveable { mutableLongStateOf(NONE) }
    val today = rememberToday()
    ScreenColumn {
        if (goals.isEmpty()) {
            EmptyState(
                Icons.Outlined.Savings,
                stringResource(R.string.finance_goals_empty),
                Modifier.fillMaxWidth()
            )
        }
        goals.forEach { goal ->
            GoalCard(goal, today, onEdit = { editing = goal.id }, onAdd = { adding = goal.id })
        }
        Button(onClick = { editing = NEW }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.finance_goal_new))
        }
        if (goals.isNotEmpty()) Note(stringResource(R.string.finance_goals_note))
    }
    val edited = goals.firstOrNull { it.id == editing }
    if (editing == NEW || edited != null) {
        GoalDialog(
            goal = edited,
            currency = edited?.currency ?: currency,
            today = today,
            onSave = {
                editing = NONE
                actions.onSave(it)
            },
            onDelete = {
                // A second tap comes when there's nothing being edited.
                edited?.let { deleting = it.id }
                editing = NONE
            },
            onDismiss = { editing = NONE }
        )
    }
    goals.firstOrNull { it.id == adding }?.let { goal ->
        AddDialog(
            goal,
            onAdd = {
                adding = NONE
                actions.onAdd(goal, it)
            },
            onDismiss = { adding = NONE }
        )
    }
    goals.firstOrNull { it.id == deleting }?.let { goal ->
        MessageDialog(
            title = stringResource(R.string.finance_delete_account_title, isolated(goal.name)),
            text = stringResource(R.string.finance_goal_delete_text),
            confirm = stringResource(R.string.delete),
            onConfirm = {
                deleting = NONE
                actions.onDelete(goal)
            },
            onDismiss = { deleting = NONE }
        )
    }
}

@Composable
private fun GoalCard(goal: Goal, today: LocalDate, onEdit: () -> Unit, onAdd: () -> Unit) {
    val state = goalState(goal, today)
    val fraction = goal.saved.toDouble() / goal.target
    Card(colors = surfaceCardColors(), modifier = Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            LabelValueRow(
                isolated(goal.name),
                almostPercent(fraction),
                MaterialTheme.typography.titleMedium.tabular
            )
            TargetBar(fraction, Modifier.clearAndSetSemantics {})
            Text(
                stringResource(
                    R.string.finance_saved_of,
                    formatMinor(goal.saved, goal.currency),
                    formatMinor(goal.target, goal.currency)
                ),
                style = MaterialTheme.typography.bodyMedium
            )
            Note(state.text(goal))
            FlowRow(
                modifier = Modifier.align(Alignment.End),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
            ) {
                TextButton(onClick = onEdit) { Text(stringResource(R.string.finance_edit)) }
                if (state != GoalState.Reached) {
                    FilledTonalButton(onClick = onAdd) {
                        Text(stringResource(R.string.finance_goal_add))
                    }
                }
            }
        }
    }
}

private const val ALMOST = 0.99

/** Rounded up it would say it's all of it before it is. */
internal fun almostPercent(fraction: Double): String =
    formatPercent(if (fraction < 1) minOf(fraction, ALMOST) else 1.0)

@Composable
private fun GoalState.text(goal: Goal): String {
    fun money(amount: Long) = formatMinor(amount, goal.currency)
    return when (this) {
        GoalState.Reached -> stringResource(R.string.finance_goal_reached)

        is GoalState.Open -> stringResource(R.string.finance_goal_left, money(left))

        is GoalState.Late -> stringResource(
            R.string.finance_goal_late,
            goal.byDay?.shortLabel().orEmpty(),
            money(left)
        )

        is GoalState.OnTheWay -> stringResource(
            R.string.finance_goal_monthly,
            money(monthly),
            goal.byDay?.shortLabel().orEmpty()
        )
    }
}

@Composable
private fun GoalDialog(
    goal: Goal?,
    currency: String,
    today: LocalDate,
    onSave: (Goal) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit
) {
    var name by rememberSaveable { mutableStateOf(goal?.name.orEmpty()) }
    var target by rememberSaveable { mutableStateOf(goal?.let { minorToTyped(it.target) } ?: "") }
    var saved by rememberSaveable { mutableStateOf(goal?.let { minorToTyped(it.saved) } ?: "") }
    var unit by rememberSaveable { mutableStateOf(currency) }
    var byDay by rememberSaveable { mutableStateOf(goal?.byDay) }
    val targetAmount = typedToMinor(target)?.takeIf { it > 0 }
    val savedAmount = if (saved.isBlank()) 0 else typedToMinor(saved)
    FieldsDialog(
        title = stringResource(
            if (goal == null) R.string.finance_goal_new else R.string.finance_goal
        ),
        canSave = name.isNotBlank() && targetAmount != null && savedAmount != null,
        onSave = {
            if (targetAmount == null || savedAmount == null) return@FieldsDialog
            onSave(Goal(goal?.id ?: NEW, name.trim(), targetAmount, savedAmount, unit, byDay))
        },
        onDismiss = onDismiss,
        onDelete = onDelete.takeIf { goal != null }
    ) {
        NameField(name) { name = it }
        MoneyField(
            target,
            { target = it },
            stringResource(R.string.finance_goal_target),
            unit,
            onCurrency = { unit = it }
        )
        MoneyField(saved, { saved = it }, stringResource(R.string.finance_goal_saved), unit)
        DayRow(
            byDay,
            stringResource(R.string.finance_goal_by),
            from = today.plusDays(1),
            until = LocalDate.MAX,
            onPick = { byDay = it }
        )
        if (byDay != null) {
            TextButton(onClick = { byDay = null }) {
                Text(stringResource(R.string.finance_goal_no_day))
            }
        }
    }
}

@Composable
private fun AddDialog(goal: Goal, onAdd: (Long) -> Unit, onDismiss: () -> Unit) {
    var typed by rememberSaveable { mutableStateOf("") }
    val amount = typedToMinor(typed)?.takeIf { it > 0 }
    FieldsDialog(
        title = isolated(goal.name),
        canSave = amount != null,
        onSave = { amount?.let(onAdd) },
        onDismiss = onDismiss
    ) {
        MoneyField(
            typed,
            { typed = it },
            stringResource(R.string.finance_goal_added),
            goal.currency
        )
    }
}

@ScreenPreviews
@Composable
private fun GoalsPreview() {
    MaserPreview {
        GoalsScreen(
            listOf(
                Goal(1, "חתונה", 5_000_000, 1_250_000, "ILS", LocalDate.now().plusMonths(18)),
                Goal(2, "A new oven", 320_000, 320_000, "ILS")
            ),
            "ILS",
            GoalActions({}, { _, _ -> }, {})
        )
    }
}
