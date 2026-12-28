package com.example.mymaser.gui.finance

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.mymaser.R
import com.example.mymaser.currency.RateTable
import com.example.mymaser.finance.data.Account
import com.example.mymaser.finance.domain.Category
import com.example.mymaser.finance.domain.CategoryFlow
import com.example.mymaser.finance.domain.CategoryTotal
import com.example.mymaser.finance.domain.FlowTotals
import com.example.mymaser.finance.domain.Money
import com.example.mymaser.finance.domain.MonthOverview
import com.example.mymaser.finance.domain.MonthPart
import com.example.mymaser.finance.domain.unsorted
import com.example.mymaser.finance.statement.StatementKind
import com.example.mymaser.gui.components.LabelValueRow
import com.example.mymaser.gui.components.Note
import com.example.mymaser.gui.components.SectionHeader
import com.example.mymaser.gui.components.TargetBar
import com.example.mymaser.gui.components.monthYearLabel
import com.example.mymaser.gui.components.rememberToday
import com.example.mymaser.gui.components.surfaceCardColors
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews
import com.example.mymaser.gui.theme.maserColors
import com.example.mymaser.gui.theme.tabular
import java.time.YearMonth

/** Categories past these are shown when asked for. */
private const val TOP_CATEGORIES = 6

/** One month of [money] at a time: what came in, what went out and on what. */
@Composable
internal fun MonthSection(
    money: Money,
    onOpenPart: (MonthPart) -> Unit,
    onOpenUnsorted: () -> Unit
) {
    val months = money.months ?: return
    // Kept as text, and only once the user chose one, so a new statement brings its own month.
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    val month = money.shownMonth(chosen, rememberToday())
    val overview = remember(money, month) { money.month(month) }
    MonthSwitcher(month, months) { chosen = it.toString() }
    MonthTotals(overview) { onOpenPart(MonthPart(month, it)) }
    MonthNotes(overview)
    Spending(overview) { onOpenPart(MonthPart(month, CategoryFlow.Out, setOf(it))) }
    val hasUnsorted = remember(money) { money.unsorted().isNotEmpty() }
    if (hasUnsorted) {
        OutlinedButton(onClick = onOpenUnsorted, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.finance_unsorted_open))
        }
    }
}

@Composable
internal fun MonthSwitcher(
    month: YearMonth,
    months: ClosedRange<YearMonth>,
    onChange: (YearMonth) -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        IconButton(
            onClick = { onChange(month.minusMonths(1)) },
            enabled = month > months.start
        ) {
            Icon(
                Icons.AutoMirrored.Outlined.KeyboardArrowLeft,
                contentDescription = stringResource(R.string.finance_previous_month)
            )
        }
        Text(
            month.monthYearLabel(),
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .weight(1f)
                .semantics {
                    heading()
                    liveRegion = LiveRegionMode.Polite
                }
        )
        IconButton(
            onClick = { onChange(month.plusMonths(1)) },
            enabled = month < months.endInclusive
        ) {
            Icon(
                Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                contentDescription = stringResource(R.string.finance_next_month)
            )
        }
    }
}

@Composable
private fun MonthTotals(overview: MonthOverview, onOpen: (CategoryFlow) -> Unit) {
    val totals = overview.totals
    Card(colors = surfaceCardColors(), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 4.dp)) {
            TotalRow(
                stringResource(R.string.finance_money_in),
                formatMinor(totals.moneyIn, overview.currency),
                color = MaterialTheme.maserColors.income
            ) { onOpen(CategoryFlow.In) }
            TotalRow(
                stringResource(R.string.finance_money_out),
                formatMinor(totals.moneyOut, overview.currency)
            ) { onOpen(CategoryFlow.Out) }
            if (totals.movedIn != 0L || totals.movedOut != 0L) {
                TotalRow(
                    stringResource(R.string.finance_moved),
                    formatMinor(totals.moved, overview.currency),
                    // Both ways too, as they may cancel out and still be most of the month.
                    notes = listOf(
                        stringResource(
                            R.string.finance_moved_both,
                            formatMinor(totals.movedIn, overview.currency),
                            formatMinor(totals.movedOut, overview.currency)
                        ),
                        stringResource(R.string.finance_moved_note)
                    )
                ) { onOpen(CategoryFlow.Moved) }
            }
            HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                LabelValueRow(
                    stringResource(R.string.finance_left),
                    formatMinor(overview.left, overview.currency),
                    MaterialTheme.typography.titleLarge.tabular.copy(fontWeight = FontWeight.Bold)
                )
            }
        }
    }
}

/** A total that opens the transactions it's of. */
@Composable
private fun TotalRow(
    label: String,
    amount: String,
    color: Color = Color.Unspecified,
    notes: List<String> = emptyList(),
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            LabelValueRow(
                label,
                amount,
                MaterialTheme.typography.titleMedium.tabular,
                valueColor = color,
                inButton = true
            )
            notes.forEach { Note(it) }
        }
        Icon(
            Icons.AutoMirrored.Outlined.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** Why the totals may not be all there is. */
@Composable
internal fun MonthNotes(overview: MonthOverview) {
    if (overview.incomplete.isNotEmpty()) {
        val names = overview.incomplete.map { it.label() }.joinToString()
        Note(stringResource(R.string.finance_month_incomplete, names))
    }
    unconvertedTxnsText(overview.unconverted)?.let { Note(it) }
}

@Composable
internal fun unconvertedTxnsText(count: Int): String? = count.takeIf { it > 0 }
    ?.let { pluralStringResource(R.plurals.finance_unconverted, it, it) }

@Composable
private fun Spending(overview: MonthOverview, onOpen: (Category?) -> Unit) {
    if (overview.spending.isEmpty()) return
    var showsAll by rememberSaveable { mutableStateOf(false) }
    val most = overview.spending.first().total.coerceAtLeast(1)
    val shown = if (showsAll) overview.spending else overview.spending.take(TOP_CATEGORIES)
    SectionHeader(stringResource(R.string.finance_spending)) {
        if (overview.spending.size > TOP_CATEGORIES) {
            TextButton(onClick = { showsAll = !showsAll }) {
                Text(
                    stringResource(if (showsAll) R.string.finance_show_top else R.string.see_all)
                )
            }
        }
    }
    Card(colors = surfaceCardColors(), modifier = Modifier.fillMaxWidth()) {
        shown.forEach { total ->
            CategoryRow(total, overview.currency, total.total.toDouble() / most) {
                onOpen(total.category)
            }
        }
    }
}

/** A row to tap. Texts in it are read with it, so a `LabelValueRow` has to be `inButton`. */
@Composable
internal fun CategoryLine(
    category: Category?,
    onClick: () -> Unit,
    content: @Composable () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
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
private fun CategoryRow(
    total: CategoryTotal,
    currency: String,
    fraction: Double,
    onClick: () -> Unit
) = CategoryLine(total.category, onClick) {
    LabelValueRow(
        total.category.label(),
        formatMinor(total.total, currency),
        MaterialTheme.typography.titleMedium.tabular,
        inButton = true
    )
    // The amount says it already.
    TargetBar(
        fraction,
        Modifier.clearAndSetSemantics {},
        color = MaterialTheme.colorScheme.primary
    )
}

internal val sampleMoney = Money(
    listOf(sampleSorted),
    emptyList(),
    emptyList(),
    "ILS",
    RateTable.EMPTY
)

@ScreenPreviews
@Composable
private fun MonthPreview() {
    val overview = MonthOverview(
        month = YearMonth.of(2026, 12),
        currency = "ILS",
        totals = FlowTotals(
            moneyIn = 1_450_000,
            moneyOut = 1_612_050,
            movedIn = 5_290_000,
            movedOut = 5_087_200,
            unconverted = 2
        ),
        spending = listOf(
            CategoryTotal(Category.Home, 520_000, 1),
            CategoryTotal(Category.Groceries, 341_090, 14),
            CategoryTotal(Category.CardPayment, 210_000, 1),
            CategoryTotal(null, 61_500, 5),
            CategoryTotal(Category.Clothing, -4_000, 1)
        ),
        incomplete = listOf(Account(1, StatementKind.Card, "Example card", "4321", "ILS"))
    )
    MaserPreview {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            MonthSwitcher(overview.month, YearMonth.of(2026, 1)..overview.month) {}
            MonthTotals(overview) {}
            MonthNotes(overview)
            Spending(overview) {}
        }
    }
}
