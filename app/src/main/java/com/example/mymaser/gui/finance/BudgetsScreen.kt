package com.example.mymaser.gui.finance

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PieChart
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import com.example.mymaser.finance.domain.MonthBudgets
import com.example.mymaser.finance.domain.alsoCovered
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
import com.example.mymaser.gui.components.rememberToday
import com.example.mymaser.gui.components.surfaceCardColors
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews
import com.example.mymaser.gui.theme.tabular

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
    val month = money.shownMonth(chosen, rememberToday())
    val overview = remember(money, month) { money.month(month) }
    val used = remember(money, budgets, overview) {
        monthBudgets(budgets, overview, money::convert)
    }
    val usual = remember(money, month) { usualSpending(money, month) }

    // Of all that a budget for it is for.
    fun usualFor(category: Category): Long? = (alsoCovered(category, budgets) + category)
        .mapNotNull(usual::get).takeIf { it.isNotEmpty() }?.sum()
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
                used.unconverted.forEach { budget ->
                    UnconvertedRow(budget) { editing = Category.fromName(budget.category) }
                }
            }
            used.unconvertedText()?.let { Note(it) }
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
            MonthNotes(overview)
        }
        val set = budgets.map { it.category }.toSet()
        val others = BUDGET_CATEGORIES.filter { it.name !in set }
            .sortedByDescending { usualFor(it) ?: 0 }
        if (others.isNotEmpty()) {
            SectionHeader(stringResource(R.string.finance_budgets_add))
            Card(colors = surfaceCardColors(), modifier = Modifier.fillMaxWidth()) {
                others.forEach { category ->
                    UnbudgetedRow(
                        category,
                        alsoCovered(category, budgets),
                        usualFor(category),
                        money.currency
                    ) { editing = category }
                }
            }
        }
    }
    editing?.let { category ->
        BudgetDialog(
            category = category,
            budget = budgets.firstOrNull { it.category == category.name },
            alsoCovers = alsoCovered(category, budgets),
            usual = usualFor(category),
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
            valueColor = if (use.isOver) color else MaterialTheme.colorScheme.onSurface,
            inButton = true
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
        AlsoCovers(use.alsoCovers)
    }
}

/** So that it's clear why more was spent than on the category alone. */
@Composable
private fun AlsoCovers(categories: List<Category>) {
    if (categories.isEmpty()) return
    val names = categories.map { it.label() }.joinToString(", ")
    Note(stringResource(R.string.finance_budget_covers, names))
}

/** In its own currency, as it can't be compared with what was spent. */
@Composable
private fun UnconvertedRow(budget: Budget, onClick: () -> Unit) {
    val category = Category.fromName(budget.category)
    CategoryLine(category, onClick) {
        LabelValueRow(
            category.label(),
            formatMinor(budget.amount, budget.currency),
            MaterialTheme.typography.titleMedium.tabular,
            inButton = true
        )
    }
}

@Composable
private fun UnbudgetedRow(
    category: Category,
    alsoCovers: List<Category>,
    usual: Long?,
    currency: String,
    onClick: () -> Unit
) = CategoryLine(category, onClick) {
    Text(category.label(), style = MaterialTheme.typography.bodyLarge)
    usual?.let { Note(stringResource(R.string.finance_usual, formatMinor(it, currency))) }
    AlsoCovers(alsoCovers)
}

@Composable
private fun BudgetDialog(
    category: Category,
    budget: Budget?,
    alsoCovers: List<Category>,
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
        AlsoCovers(alsoCovers)
    }
}

/** How a month's budgets went, in a few words. */
@Composable
internal fun budgetsText(used: MonthBudgets): String = listOfNotNull(
    if (used.isWithin) stringResource(R.string.finance_budgets_within) else null,
    used.over.takeIf { it > 0 }
        ?.let { pluralStringResource(R.plurals.finance_budgets_over, it, it) },
    withoutRateText(used.unconverted.size + used.unconvertedTxns)
).joinToString(" · ")

@Composable
private fun MonthBudgets.unconvertedText(): String? = unconverted.size.takeIf { it > 0 }
    ?.let { pluralStringResource(R.plurals.finance_budgets_unconverted, it, it) }

@ScreenPreviews
@Composable
private fun BudgetsPreview() {
    MaserPreview {
        BudgetsScreen(
            sampleMoney,
            listOf(
                Budget("Groceries", 30_000, "ILS"),
                Budget("Donations", 10_000, "ILS"),
                Budget("Bills", 10_000, "USD")
            ),
            BudgetActions({ _, _, _ -> }, {})
        )
    }
}
