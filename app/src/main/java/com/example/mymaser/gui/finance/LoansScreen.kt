package com.example.mymaser.gui.finance

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.unit.dp
import com.example.mymaser.R
import com.example.mymaser.finance.data.BalancePoint
import com.example.mymaser.finance.data.Holding
import com.example.mymaser.finance.data.HoldingKind
import com.example.mymaser.finance.data.LoanDetails
import com.example.mymaser.finance.data.LoanTerms
import com.example.mymaser.finance.domain.LoanOutlook
import com.example.mymaser.finance.domain.LoansTotal
import com.example.mymaser.finance.domain.Money
import com.example.mymaser.finance.domain.Plans
import com.example.mymaser.finance.domain.loanOutlook
import com.example.mymaser.finance.domain.loanOutlooks
import com.example.mymaser.finance.domain.totalOf
import com.example.mymaser.finance.domain.worthTrend
import com.example.mymaser.gui.components.LabelValueRow
import com.example.mymaser.gui.components.MonthlyBarChart
import com.example.mymaser.gui.components.Note
import com.example.mymaser.gui.components.ScreenColumn
import com.example.mymaser.gui.components.SectionHeader
import com.example.mymaser.gui.components.monthYearLabel
import com.example.mymaser.gui.components.rememberToday
import com.example.mymaser.gui.components.surfaceCardColors
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews
import com.example.mymaser.gui.theme.tabular
import java.time.LocalDate

/** In the order they're shown, so the tracks of a mortgage are together. */
private val OWED_KINDS = listOf(HoldingKind.Mortgage, HoldingKind.Loan, HoldingKind.OtherOwed)

/** All that's owed but overdrafts: what's left of it, what it costs, and each loan. */
@Composable
internal fun LoansScreen(
    money: Money,
    plans: Plans,
    onOpen: (Long) -> Unit,
    onOpenPayments: () -> Unit,
    onImport: (List<Uri>) -> Unit,
    onScan: (Uri) -> Unit,
    onAdd: (Holding, BalancePoint, LoanTerms?) -> Unit
) {
    var isAdding by rememberSaveable { mutableStateOf(false) }
    val today = rememberToday()
    val loans = remember(plans, today) { loanOutlooks(plans, today) }
    val total = remember(money, loans, today) { totalOf(loans, today, money::convert) }
    val trend = remember(money, loans, today) {
        worthTrend(loans.map { it.worth }, today, money::convert)
            .map { it.copy(total = if (it.total == 0.0) 0.0 else -it.total) }
    }
    ScreenColumn {
        if (loans.isEmpty()) {
            Note(stringResource(R.string.finance_loans_empty))
        } else {
            LoansSum(total, money.currency)
        }
        if (loans.any { it.hasPayments }) {
            AllPaymentsButton(stringResource(R.string.finance_payments_all), onOpenPayments)
        }
        OWED_KINDS.forEach { kind ->
            LoanGroup(kind, loans.filter { it.holding.kind == kind }, money, today, onOpen)
        }
        if (trend.any { it.total != 0.0 }) {
            Card(colors = surfaceCardColors(), modifier = Modifier.fillMaxWidth()) {
                MonthlyBarChart(
                    months = trend,
                    color = MaterialTheme.colorScheme.primary,
                    title = stringResource(R.string.finance_loans_trend),
                    valueText = { signed(it, money.currency) },
                    modifier = Modifier.padding(16.dp)
                )
            }
            Note(stringResource(R.string.finance_worth_trend_note))
        }
        ImportStatementButton(
            onImport,
            onScan,
            stringResource(R.string.finance_loans_import),
            stringResource(R.string.finance_loans_import_hint)
        )
        OutlinedButton(onClick = { isAdding = true }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.finance_loans_add))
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
            kinds = OWED_KINDS
        )
    }
}

@Composable
private fun LoansSum(total: LoansTotal, currency: String) {
    Card(colors = surfaceCardColors(), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            LabelValueRow(
                stringResource(R.string.finance_loans_owed),
                formatMinor(total.owed, currency),
                MaterialTheme.typography.titleLarge.tabular
            )
            val style = MaterialTheme.typography.titleMedium.tabular
            if (total.monthly > 0) {
                LabelValueRow(
                    stringResource(R.string.finance_loans_monthly),
                    formatMinor(total.monthly, currency),
                    style
                )
                LabelValueRow(
                    stringResource(R.string.finance_schedule_interest),
                    formatMinor(total.interestLeft, currency),
                    style
                )
            }
            // A loan it isn't known of may end later.
            total.lastMonth?.takeIf { total.withoutPayments == 0 }?.let {
                LabelValueRow(
                    stringResource(R.string.finance_schedule_last),
                    it.monthYearLabel(),
                    style
                )
            }
            if (total.linked > 0) {
                LabelValueRow(
                    stringResource(R.string.finance_loans_linked),
                    formatMinor(total.linked, currency),
                    style
                )
            }
            if (total.isEstimate) Note(stringResource(R.string.finance_loans_estimate))
            if (total.monthly > 0 && total.withoutPayments > 0) {
                Note(
                    pluralStringResource(
                        R.plurals.finance_loans_without_payments,
                        total.withoutPayments,
                        total.withoutPayments
                    )
                )
            }
            if (total.unconverted > 0) {
                Note(
                    pluralStringResource(
                        R.plurals.finance_worth_unconverted,
                        total.unconverted,
                        total.unconverted
                    )
                )
            }
        }
    }
}

@Composable
private fun LoanGroup(
    kind: HoldingKind,
    loans: List<LoanOutlook>,
    money: Money,
    today: LocalDate,
    onOpen: (Long) -> Unit
) {
    if (loans.isEmpty()) return
    val owed = remember(money, loans, today) { totalOf(loans, today, money::convert) }
    SectionHeader(stringResource(kind.labelRes())) {
        // Of one it's in its own row.
        if (loans.size > 1 && owed.unconverted == 0) {
            Text(
                formatMinor(owed.owed, money.currency),
                style = MaterialTheme.typography.titleSmall.tabular
            )
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
        loans.forEachIndexed { index, loan ->
            WorthItem(loan.worth, today, index, loans.size, about = loan.about()) {
                onOpen(loan.holding.id)
            }
        }
    }
}

/** What tells it from the others, and what's paid next. */
@Composable
private fun LoanOutlook.about(): List<String> {
    val next = next
    val payment = next?.payment?.let { formatMinor(it, holding.currency) }
    return listOfNotNull(
        yearlyRate?.let { stringResource(R.string.finance_loan_rate_short, rateText(it)) },
        when {
            next == null || payment == null -> null

            isNextDated -> stringResource(
                R.string.finance_loan_next_short,
                next.day.shortLabel(),
                payment
            )

            else -> stringResource(R.string.finance_loan_monthly_short, payment)
        }
    )
}

internal fun sampleOutlook(details: LoanDetails? = null): LoanOutlook {
    val today = LocalDate.of(2026, 12, 1)
    val loan = sampleWorth.last()
    return loanOutlook(
        checkNotNull(loan.holding),
        loan.copy(points = listOf(loan.latest.copy(amount = -sampleSchedule.balanceOn(today)))),
        LoanTerms(2, 195_000, 4_250),
        sampleSchedule,
        details,
        today
    )
}

@ScreenPreviews
@Composable
private fun LoansPreview() {
    val loan = sampleWorth.last()
    val track = loan.holding?.copy(id = 3, kind = HoldingKind.Mortgage, name = "קבועה לא צמודה")
    MaserPreview {
        LoansScreen(
            sampleMoney,
            Plans(
                worth = listOf(
                    loan,
                    loan.copy(holding = track),
                    loan.copy(holding = track?.copy(id = 4, name = "פריים"))
                ),
                loanTerms = listOf(LoanTerms(2, 95_000, 4_250), LoanTerms(3, 215_000, 4_750)),
                loanDetails = listOf(LoanDetails(4, isLinked = true))
            ),
            {},
            {},
            {},
            {},
            { _, _, _ -> }
        )
    }
}

@ScreenPreviews
@Composable
private fun NoLoansPreview() {
    MaserPreview { LoansScreen(sampleMoney, Plans(), {}, {}, {}, {}, { _, _, _ -> }) }
}
