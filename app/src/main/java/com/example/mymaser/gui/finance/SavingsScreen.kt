package com.example.mymaser.gui.finance

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.mymaser.R
import com.example.mymaser.currency.formatSignedCurrency
import com.example.mymaser.finance.data.BalancePoint
import com.example.mymaser.finance.data.DepositKind
import com.example.mymaser.finance.data.Holding
import com.example.mymaser.finance.data.HoldingKind
import com.example.mymaser.finance.data.LoanTerms
import com.example.mymaser.finance.data.PayslipWithDeposits
import com.example.mymaser.finance.domain.Change
import com.example.mymaser.finance.domain.DivideBy
import com.example.mymaser.finance.domain.Division
import com.example.mymaser.finance.domain.Money
import com.example.mymaser.finance.domain.Plans
import com.example.mymaser.finance.domain.SAVED_KINDS
import com.example.mymaser.finance.domain.SavingOrder
import com.example.mymaser.finance.domain.SavingOutlook
import com.example.mymaser.finance.domain.deposited
import com.example.mymaser.finance.domain.depositedInYear
import com.example.mymaser.finance.domain.depositsByEmployer
import com.example.mymaser.finance.domain.divide
import com.example.mymaser.finance.domain.inOrder
import com.example.mymaser.finance.domain.netWorthNow
import com.example.mymaser.finance.domain.savingOutlooks
import com.example.mymaser.finance.domain.worthTrend
import com.example.mymaser.finance.statement.minorToAmount
import com.example.mymaser.gui.components.LabelValueRow
import com.example.mymaser.gui.components.MonthlyBarChart
import com.example.mymaser.gui.components.Note
import com.example.mymaser.gui.components.ScreenColumn
import com.example.mymaser.gui.components.SectionHeader
import com.example.mymaser.gui.components.rememberToday
import com.example.mymaser.gui.components.surfaceCardColors
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews
import com.example.mymaser.gui.theme.tabular
import java.time.LocalDate
import kotlin.math.abs

/** What's put aside: each fund and saving by its kind, and what the payslips put into them. */
@Composable
internal fun SavingsScreen(
    money: Money,
    plans: Plans,
    onOpen: (Long) -> Unit,
    onOpenDeposits: () -> Unit,
    onAdd: (Holding, BalancePoint, LoanTerms?) -> Unit
) {
    var isAdding by rememberSaveable { mutableStateOf(false) }
    var by by rememberSaveable { mutableStateOf<DivideBy?>(null) }
    var order by rememberSaveable { mutableStateOf(SavingOrder.Amount) }
    val today = rememberToday()
    val savings = remember(plans, today) { savingOutlooks(plans.worth, today) }
    val parts = remember(savings) { savings.map { it.worth } }
    val total = remember(money, parts, today) { netWorthNow(parts, today, money::convert) }
    val trend = remember(money, parts, today) { worthTrend(parts, today, money::convert) }
    ScreenColumn {
        if (savings.isEmpty()) {
            Note(stringResource(R.string.finance_savings_empty))
        } else {
            Card(colors = surfaceCardColors(), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LabelValueRow(
                        stringResource(R.string.finance_savings_total),
                        formatMinor(total.total, money.currency),
                        MaterialTheme.typography.titleLarge.tabular
                    )
                    unconvertedText(total)?.let { Note(it) }
                }
            }
        }
        // Only the deposits are of an employer, as several may put into one fund.
        val employers = remember(money, plans.payslips, today) {
            depositsByEmployer(plans.payslips, today, money::convert)
        }
        val options = listOfNotNull(
            DivideBy.Owner.takeIf { savings.size > 1 },
            DivideBy.Institution.takeIf { savings.size > 1 },
            DivideBy.Employer.takeIf { employers.size > 1 }
        )
        val shown = by?.takeIf { it in options }
        if (options.isNotEmpty()) {
            DivideRow(options, shown, { by = it }) {
                if (savings.size > 1 && shown != DivideBy.Employer) {
                    val names = SavingOrder.entries.associateWith { stringResource(it.labelRes()) }
                    OrderChip(names, order) { order = it }
                }
            }
        }
        if (shown == DivideBy.Employer) {
            EmployerDeposits(employers, money.currency, onOpenDeposits)
        } else {
            val sorted = remember(money, savings, order, today) {
                savings.inOrder(order) { one, amount ->
                    money.convert(amount, one.holding.currency, today)
                }
            }
            savingDivisions(sorted, shown, money, today).forEach {
                SavingGroup(it, shown, money.currency, today, onOpen)
            }
            if (shown == DivideBy.Owner && savings.any { it.holding.owner == null }) {
                Note(stringResource(R.string.finance_divide_owner_hint))
            }
        }
        if (trend.any { it.total != 0.0 }) {
            Card(colors = surfaceCardColors(), modifier = Modifier.fillMaxWidth()) {
                MonthlyBarChart(
                    months = trend,
                    color = MaterialTheme.colorScheme.primary,
                    title = stringResource(R.string.finance_worth_trend),
                    valueText = { signed(it, money.currency) },
                    modifier = Modifier.padding(16.dp)
                )
            }
            Note(stringResource(R.string.finance_worth_trend_note))
        }
        if (shown != DivideBy.Employer) PayslipDeposits(plans, today, onOpenDeposits)
        Button(onClick = { isAdding = true }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.finance_savings_add))
        }
    }
    if (isAdding) {
        NewHoldingDialog(
            currency = money.currency,
            today = today,
            onAdd = { holding, balance, terms ->
                isAdding = false
                onAdd(holding, balance, terms)
            },
            onDismiss = { isAdding = false },
            kinds = SAVED_KINDS
        )
    }
}

private fun SavingOrder.labelRes(): Int = when (this) {
    SavingOrder.Amount -> R.string.finance_order_largest
    SavingOrder.Change -> R.string.finance_order_change
}

/** By their kinds when [by] is null. */
internal fun savingDivisions(
    savings: List<SavingOutlook>,
    by: DivideBy?,
    money: Money,
    today: LocalDate
): List<Division<SavingOutlook>> = divide(
    if (by == null) savings.sortedBy { SAVED_KINDS.indexOf(it.holding.kind) } else savings,
    {
        when (by) {
            DivideBy.Owner -> it.holding.owner
            DivideBy.Institution -> it.holding.institution
            else -> it.holding.kind.name
        }
    },
    isInOrder = by == null
) { money.convert(it.worth.latest.amount, it.holding.currency, today) }

@Composable
private fun SavingGroup(
    division: Division<SavingOutlook>,
    by: DivideBy?,
    currency: String,
    today: LocalDate,
    onOpen: (Long) -> Unit
) {
    val savings = division.items
    val title = if (by == null) {
        stringResource(savings.first().holding.kind.labelRes())
    } else {
        division.title(by)
    }
    DivisionHeader(title, division, currency)
    Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
        savings.forEachIndexed { index, one ->
            WorthItem(one.worth, today, index, savings.size, about = one.about(by)) {
                onOpen(one.holding.id)
            }
        }
    }
}

/** What each employer's payslips of the last 12 months put into the funds. */
@Composable
private fun EmployerDeposits(
    employers: List<Division<PayslipWithDeposits>>,
    currency: String,
    onOpenAll: () -> Unit
) {
    Note(stringResource(R.string.finance_savings_deposits))
    employers.forEach { one ->
        DivisionHeader(one.title(DivideBy.Employer), one, currency)
        one.items.groupBy { it.payslip.currency }.forEach { [unit, payslips] ->
            DepositKind.entries.forEach { kind ->
                payslips.deposited(kind)?.let { DepositsCard(kind, it, unit) }
            }
        }
    }
    Note(stringResource(R.string.finance_savings_deposits_note))
    AllPaymentsButton(stringResource(R.string.finance_deposits_all), onOpenAll)
}

@Composable
private fun PayslipDeposits(plans: Plans, today: LocalDate, onOpenAll: () -> Unit) {
    val deposits = remember(plans.payslips, today) {
        DepositKind.entries.flatMap { kind ->
            depositedInYear(plans.payslips, kind, today).map { Triple(kind, it.key, it.value) }
        }
    }
    if (deposits.isNotEmpty()) {
        SectionHeader(stringResource(R.string.finance_savings_deposits))
        deposits.forEach { [kind, currency, deposited] -> DepositsCard(kind, deposited, currency) }
        Note(stringResource(R.string.finance_savings_deposits_note))
    }
    // There may be older ones too.
    if (plans.payslips.any { it.deposits.isNotEmpty() }) {
        AllPaymentsButton(stringResource(R.string.finance_deposits_all), onOpenAll)
    }
}

@Composable
private fun SavingOutlook.about(by: DivideBy?): List<String> =
    holding.about(by) + changes().map { changeText(it, holding.currency) }

@Composable
internal fun changeText(change: Change, currency: String): String = stringResource(
    R.string.finance_changed_since,
    formatSignedCurrency(minorToAmount(abs(change.amount)), change.amount < 0, currency),
    change.since.shortLabel()
)

@ScreenPreviews
@Composable
private fun SavingsPreview() {
    val fund = sampleWorth[1]
    MaserPreview {
        SavingsScreen(
            sampleMoney,
            Plans(
                worth = listOf(
                    fund,
                    fund.copy(
                        holding = fund.holding?.copy(id = 5, HoldingKind.StudyFund, "קרן לדוגמה")
                    )
                ),
                payslips = samplePayslips
            ),
            {},
            {},
            { _, _, _ -> }
        )
    }
}

@ScreenPreviews
@Composable
private fun NoSavingsPreview() {
    MaserPreview { SavingsScreen(sampleMoney, Plans(), {}, {}, { _, _, _ -> }) }
}
