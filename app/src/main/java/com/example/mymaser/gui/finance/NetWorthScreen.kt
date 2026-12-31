package com.example.mymaser.gui.finance

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.TrendingUp
import androidx.compose.material.icons.outlined.AccountBalance
import androidx.compose.material.icons.outlined.Elderly
import androidx.compose.material.icons.outlined.HomeWork
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Payments
import androidx.compose.material.icons.outlined.RequestQuote
import androidx.compose.material.icons.outlined.Savings
import androidx.compose.material.icons.outlined.School
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.mymaser.R
import com.example.mymaser.currency.formatCurrency
import com.example.mymaser.currency.formatSignedCurrency
import com.example.mymaser.finance.data.Account
import com.example.mymaser.finance.data.BalancePoint
import com.example.mymaser.finance.data.Holding
import com.example.mymaser.finance.data.HoldingKind
import com.example.mymaser.finance.data.LoanTerms
import com.example.mymaser.finance.domain.Money
import com.example.mymaser.finance.domain.NetWorth
import com.example.mymaser.finance.domain.Worth
import com.example.mymaser.finance.domain.WorthPoint
import com.example.mymaser.finance.domain.isOldBalance
import com.example.mymaser.finance.domain.netWorthNow
import com.example.mymaser.finance.domain.worthTrend
import com.example.mymaser.finance.statement.StatementKind
import com.example.mymaser.gui.components.LabelValueRow
import com.example.mymaser.gui.components.MonthlyBarChart
import com.example.mymaser.gui.components.Note
import com.example.mymaser.gui.components.ScreenColumn
import com.example.mymaser.gui.components.SectionHeader
import com.example.mymaser.gui.components.isLargeText
import com.example.mymaser.gui.components.isolated
import com.example.mymaser.gui.components.rememberToday
import com.example.mymaser.gui.components.surfaceCardColors
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews
import com.example.mymaser.gui.theme.tabular
import java.time.LocalDate

@StringRes
internal fun HoldingKind.labelRes(): Int = when (this) {
    HoldingKind.Savings -> R.string.finance_category_savings
    HoldingKind.StudyFund -> R.string.finance_holding_study_fund
    HoldingKind.Pension -> R.string.finance_holding_pension
    HoldingKind.Investment -> R.string.finance_holding_investment
    HoldingKind.Property -> R.string.finance_holding_property
    HoldingKind.Cash -> R.string.finance_category_cash
    HoldingKind.OtherOwned -> R.string.finance_holding_other_owned
    HoldingKind.Mortgage -> R.string.finance_holding_mortgage
    HoldingKind.Loan -> R.string.finance_holding_loan
    HoldingKind.OtherOwed -> R.string.finance_holding_other_owed
}

internal fun HoldingKind.icon(): ImageVector = when (this) {
    HoldingKind.Savings -> Icons.Outlined.Savings
    HoldingKind.StudyFund -> Icons.Outlined.School
    HoldingKind.Pension -> Icons.Outlined.Elderly
    HoldingKind.Investment -> Icons.AutoMirrored.Outlined.TrendingUp
    HoldingKind.Property, HoldingKind.Mortgage -> Icons.Outlined.HomeWork
    HoldingKind.Cash -> Icons.Outlined.Payments
    HoldingKind.Loan -> Icons.Outlined.RequestQuote
    HoldingKind.OtherOwned, HoldingKind.OtherOwed -> Icons.Outlined.MoreHoriz
}

/** What the user owns less what they owe: the bank's balances and what they typed in. */
@Composable
internal fun NetWorthScreen(
    money: Money,
    worth: List<Worth>,
    onOpenAccount: (Long) -> Unit,
    onOpenHolding: (Long) -> Unit,
    onAdd: (Holding, BalancePoint, LoanTerms?) -> Unit
) {
    var isAdding by rememberSaveable { mutableStateOf(false) }
    val today = rememberToday()
    val now = remember(money, worth, today) { netWorthNow(worth, today, money::convert) }
    val trend = remember(money, worth, today) { worthTrend(worth, today, money::convert) }
    val currency = money.currency
    ScreenColumn {
        if (worth.isNotEmpty()) {
            Card(colors = surfaceCardColors(), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    val style = MaterialTheme.typography.titleMedium.tabular
                    LabelValueRow(
                        stringResource(R.string.finance_owned),
                        formatMinor(now.owned, currency),
                        style
                    )
                    LabelValueRow(
                        stringResource(R.string.finance_owed),
                        formatMinor(now.owed, currency),
                        style
                    )
                    HorizontalDivider()
                    LabelValueRow(
                        stringResource(R.string.finance_net_worth),
                        formatMinor(now.total, currency),
                        MaterialTheme.typography.titleLarge.tabular
                            .copy(fontWeight = FontWeight.Bold)
                    )
                }
            }
        }
        WorthNotes(money, worth, now)
        if (trend.any { it.total != 0.0 }) {
            Card(colors = surfaceCardColors(), modifier = Modifier.fillMaxWidth()) {
                MonthlyBarChart(
                    months = trend,
                    color = MaterialTheme.colorScheme.primary,
                    title = stringResource(R.string.finance_worth_trend),
                    valueText = { signed(it, currency) },
                    modifier = Modifier.padding(16.dp)
                )
            }
            Note(stringResource(R.string.finance_worth_trend_note))
        }
        val [owed, owned] = worth.partition { it.isOwed }
        WorthList(R.string.finance_owned, owned, today, onOpenAccount, onOpenHolding)
        WorthList(R.string.finance_owed, owed, today, onOpenAccount, onOpenHolding)
        Button(onClick = { isAdding = true }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.finance_holding_add))
        }
        Note(stringResource(R.string.finance_worth_hint))
    }
    if (isAdding) {
        NewHoldingDialog(
            currency = currency,
            today = today,
            onAdd = { holding, balance, terms ->
                isAdding = false
                onAdd(holding, balance, terms)
            },
            onDismiss = { isAdding = false }
        )
    }
}

/** An account in overdraft is owed now, whatever it was. */
private val Worth.isOwed: Boolean get() = holding?.kind?.isOwed ?: (latest.amount < 0)

internal fun signed(amount: Double, currency: String) = if (amount < 0) {
    formatSignedCurrency(-amount, true, currency)
} else {
    formatCurrency(amount, currencyCode = currency)
}

/** Why the sums may not be all there is. */
@Composable
private fun WorthNotes(money: Money, worth: List<Worth>, now: NetWorth) {
    val known = worth.mapNotNull { it.account?.id }.toSet()
    val [banks, cards] = money.accounts.partition { it.kind == StatementKind.Bank }
    val without = banks.filter { it.id !in known }
    if (without.isNotEmpty()) {
        Note(
            stringResource(
                R.string.finance_worth_no_balance,
                without.map { it.label() }.joinToString()
            )
        )
    }
    if (cards.isNotEmpty()) Note(stringResource(R.string.finance_worth_cards))
    unconvertedText(now)?.let { Note(it) }
}

@Composable
internal fun unconvertedText(worth: NetWorth): String? = worth.unconverted.takeIf { it > 0 }
    ?.let { pluralStringResource(R.plurals.finance_worth_unconverted, it, it) }

@Composable
private fun WorthList(
    @StringRes title: Int,
    parts: List<Worth>,
    today: LocalDate,
    onOpenAccount: (Long) -> Unit,
    onOpenHolding: (Long) -> Unit
) {
    if (parts.isEmpty()) return
    SectionHeader(stringResource(title))
    Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
        parts.forEachIndexed { index, part ->
            WorthItem(part, today, index, parts.size) {
                part.account?.let { onOpenAccount(it.id) }
                part.holding?.let { onOpenHolding(it.id) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun WorthItem(
    part: Worth,
    today: LocalDate,
    index: Int,
    count: Int,
    about: List<String> =
        listOfNotNull(part.holding?.let { stringResource(it.kind.labelRes()) }),
    onClick: () -> Unit
) {
    val holding = part.holding
    val amount: @Composable () -> Unit = {
        Text(
            // The title over it says that it's owed.
            formatMinor(part.latest.amount * if (part.isOwed) -1 else 1, part.currency),
            style = MaterialTheme.typography.titleMedium.tabular
        )
    }
    val isStacked = isLargeText()
    SegmentedListItem(
        onClick = onClick,
        shapes = ListItemDefaults.segmentedShapes(index, count),
        colors = ListItemDefaults.segmentedColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        leadingContent = {
            Icon(holding?.kind?.icon() ?: Icons.Outlined.AccountBalance, contentDescription = null)
        },
        trailingContent = if (isStacked) null else amount,
        supportingContent = {
            Column {
                about.forEach { Text(it) }
                Text(stringResource(R.string.finance_as_of, part.latest.day.shortLabel()))
                if (holding != null && isOldBalance(part.latest.day, today)) {
                    Text(
                        stringResource(R.string.finance_balance_old),
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                if (isStacked) amount()
            }
        }
    ) {
        Text(
            isolated(holding?.name ?: part.account?.name.orEmpty()),
            style = MaterialTheme.typography.titleMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

internal val sampleWorth = listOf(
    Worth(
        account = Account(1, StatementKind.Bank, "בנק לדוגמה", "1234", "ILS"),
        currency = "ILS",
        points = listOf(WorthPoint(LocalDate.of(2026, 12, 1), 1_240_050))
    ),
    Worth(
        holding = Holding(1, HoldingKind.Pension, "Example fund", "ILS"),
        currency = "ILS",
        points = listOf(
            WorthPoint(LocalDate.of(2026, 3, 1), 21_500_000),
            WorthPoint(LocalDate.of(2026, 9, 1), 23_000_000)
        )
    ),
    Worth(
        holding = Holding(2, HoldingKind.Loan, "הלוואה לרכב", "ILS"),
        currency = "ILS",
        points = listOf(WorthPoint(LocalDate.of(2026, 12, 1), -4_200_000))
    )
)

@ScreenPreviews
@Composable
private fun NetWorthPreview() {
    MaserPreview { NetWorthScreen(sampleMoney, sampleWorth, {}, {}, { _, _, _ -> }) }
}
