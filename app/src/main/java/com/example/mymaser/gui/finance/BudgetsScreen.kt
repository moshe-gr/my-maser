package com.example.mymaser.gui.finance

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PieChart
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import com.example.mymaser.R
import com.example.mymaser.finance.data.Budget
import com.example.mymaser.finance.domain.BUDGET_CATEGORIES
import com.example.mymaser.finance.domain.BudgetUse
import com.example.mymaser.finance.domain.Category
import com.example.mymaser.finance.domain.Money
import com.example.mymaser.finance.domain.minorToTyped
import com.example.mymaser.finance.domain.monthBudgets
import com.example.mymaser.finance.domain.typedToMinor
import com.example.mymaser.finance.domain.usualSpending
import com.example.mymaser.gui.components.EmptyState
import com.example.mymaser.gui.components.LabelValueRow
import com.example.mymaser.gui.components.Note
import com.example.mymaser.gui.components.ScreenColumn
import com.example.mymaser.gui.components.SectionHeader
import com.example.mymaser.gui.components.TargetBar
import com.example.mymaser.gui.components.surfaceCardColors
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews
import com.example.mymaser.gui.theme.tabular
import java.time.YearMonth

internal class BudgetActions(
    val onSet: (Category, amount: Long, currency: String) -> Unit,
    val onRemove: (Category) -> Unit
)

/** The limits the user set, and how much of each a month used. */
@Composable
internal fun BudgetsScreen(money: Money, budgets: List<Budget>, actions: BudgetActions) {
    var editing by rememberSaveable { mutableStateOf<Category?>(null) }
    val months = money.months
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    val month = money.shownMonth(chosen)
    val overview = remember(money, month) { money.month(month) }
    val used = remember(money, budgets, overview) {
        monthBudgets(budgets, overview, money::convert)
    }
    val usual = remember(money, month) { usualSpending(money, month) }
    ScreenColumn {
        if (budgets.isEmpty()) {
            EmptyState(
                Icons.Outlined.PieChart,
                stringResource(R.string.finance_budgets_empty),
                Modifier.fillMaxWidth()
            )
        } else {
            months?.let { MonthSwitcher(month, it) { to -> chosen = to.toString() } }
            Card(colors = surfaceCardColors(), modifier = Modifier.fillMaxWidth()) {
                used.uses.forEach { BudgetRow(it, money.currency) { editing = it.category } }
            }
            if (used.uses.size > 1) {
                Card(colors = surfaceCardColors(), modifier = Modifier.fillMaxWidth()) {
                    Column(
                        Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        val style = MaterialTheme.typography.titleMedium.tabular
                        LabelValueRow(
                            stringResource(R.string.finance_budgets_total),
                            formatMinor(used.limit, money.currency),
                            style
                        )
                        LabelValueRow(
                            stringResource(R.string.finance_budgets_spent),
                            formatMinor(used.spent, money.currency),
                            style
                        )
                    }
                }
            }
            if (used.unconverted > 0) Note(stringResource(R.string.finance_budgets_unconverted))
            MonthNotes(overview)
        }
        val set = budgets.map { it.category }.toSet()
        val others = BUDGET_CATEGORIES.filter { it.name !in set }
            .sortedByDescending { usual[it] ?: 0 }
        if (others.isNotEmpty()) {
            SectionHeader(stringResource(R.string.finance_budgets_add))
            Card(colors = surfaceCardColors(), modifier = Modifier.fillMaxWidth()) {
                others.forEach { category ->
                    UnbudgetedRow(category, usual[category], money.currency) { editing = category }
                }
            }
        }
    }
    editing?.let { category ->
        BudgetDialog(
            category = category,
            budget = budgets.firstOrNull { it.category == category.name },
            usual = usual[category],
            currency = money.currency,
            onSet = { amount, currency ->
                editing = null
                actions.onSet(category, amount, currency)
            },
            onRemove = {
                editing = null
                actions.onRemove(category)
            },
            onDismiss = { editing = null }
        )
    }
}

/** The month the user [chose], as long as there's anything in it, or the latest. */
internal fun Money.shownMonth(chosen: String?): YearMonth {
    val all = months ?: return YearMonth.now()
    return (chosen?.let(YearMonth::parse) ?: latest ?: all.endInclusive).coerceIn(all)
}

@Composable
private fun CategoryLine(category: Category, onClick: () -> Unit, content: @Composable () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Icon(
            category.icon(),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
    }
}

@Composable
private fun BudgetRow(use: BudgetUse, currency: String, onClick: () -> Unit) {
    val color =
        if (use.isOver) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    CategoryLine(use.category, onClick) {
        LabelValueRow(
            use.category.label(),
            stringResource(
                if (use.isOver) R.string.finance_budget_over else R.string.finance_budget_left,
                formatMinor(if (use.isOver) -use.left else use.left, currency)
            ),
            MaterialTheme.typography.titleMedium.tabular,
            valueColor = if (use.isOver) color else MaterialTheme.colorScheme.onSurface
        )
        // The amounts say it already.
        TargetBar(use.fraction, Modifier.clearAndSetSemantics {}, color = color)
        Note(
            stringResource(
                R.string.finance_spent_of,
                formatMinor(use.spent, currency),
                formatMinor(use.limit, currency)
            )
        )
    }
}

@Composable
private fun UnbudgetedRow(category: Category, usual: Long?, currency: String, onClick: () -> Unit) =
    CategoryLine(category, onClick) {
        Text(category.label(), style = MaterialTheme.typography.bodyLarge)
        usual?.let { Note(stringResource(R.string.finance_usual, formatMinor(it, currency))) }
    }

@Composable
private fun BudgetDialog(
    category: Category,
    budget: Budget?,
    usual: Long?,
    currency: String,
    onSet: (Long, currency: String) -> Unit,
    onRemove: () -> Unit,
    onDismiss: () -> Unit
) {
    var typed by rememberSaveable { mutableStateOf(budget?.let { minorToTyped(it.amount) } ?: "") }
    val amount = typedToMinor(typed)?.takeIf { it > 0 }
    val of = budget?.currency ?: currency
    FieldsDialog(
        title = category.label(),
        canSave = amount != null,
        onSave = { amount?.let { onSet(it, of) } },
        onDismiss = onDismiss,
        onDelete = onRemove.takeIf { budget != null }
    ) {
        MoneyField(typed, { typed = it }, stringResource(R.string.finance_budget_limit), of)
        usual?.let { Note(stringResource(R.string.finance_usual, formatMinor(it, currency))) }
    }
}

/** How a month's budgets went, in a few words. */
@Composable
internal fun budgetsText(over: Int): String = if (over == 0) {
    stringResource(R.string.finance_budgets_within)
} else {
    pluralStringResource(R.plurals.finance_budgets_over, over, over)
}

@ScreenPreviews
@Composable
private fun BudgetsPreview() {
    MaserPreview {
        BudgetsScreen(
            sampleMoney,
            listOf(Budget("Groceries", 30_000, "ILS"), Budget("Donations", 10_000, "ILS")),
            BudgetActions({ _, _, _ -> }, {})
        )
    }
}
