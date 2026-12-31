package com.example.mymaser.gui.finance

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Card
import androidx.compose.material3.ListItemDefaults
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
import com.example.mymaser.finance.domain.BankSign
import com.example.mymaser.finance.domain.DivideBy
import com.example.mymaser.finance.domain.Division
import com.example.mymaser.finance.domain.LoanOrder
import com.example.mymaser.finance.domain.LoanOutlook
import com.example.mymaser.finance.domain.LoansTotal
import com.example.mymaser.finance.domain.Money
import com.example.mymaser.finance.domain.Payment
import com.example.mymaser.finance.domain.Plans
import com.example.mymaser.finance.domain.divide
import com.example.mymaser.finance.domain.inOrder
import com.example.mymaser.finance.domain.loanOutlook
import com.example.mymaser.finance.domain.loanOutlooks
import com.example.mymaser.finance.domain.mortgage
import com.example.mymaser.finance.domain.toLookInto
import com.example.mymaser.finance.domain.totalOf
import com.example.mymaser.finance.domain.worthTrend
import com.example.mymaser.gui.components.LabelValueRow
import com.example.mymaser.gui.components.MonthlyBarChart
import com.example.mymaser.gui.components.Note
import com.example.mymaser.gui.components.ScreenColumn
import com.example.mymaser.gui.components.isolated
import com.example.mymaser.gui.components.monthYearLabel
import com.example.mymaser.gui.components.rememberToday
import com.example.mymaser.gui.components.surfaceCardColors
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews
import com.example.mymaser.gui.theme.tabular
import java.time.LocalDate

/** In the order they're shown, so the tracks of a mortgage are together. */
private val OWED_KINDS = listOf(HoldingKind.Mortgage, HoldingKind.Loan, HoldingKind.OtherOwed)

private val LOANS_BY = listOf(DivideBy.Owner, DivideBy.Institution, DivideBy.Mortgage)

/** All that's owed but overdrafts: what's left of it, what it costs, and each loan. */
@Composable
internal fun LoansScreen(
    money: Money,
    plans: Plans,
    /** All that are known, also of the funds. */
    payments: List<Payment>,
    onOpen: (Long) -> Unit,
    /** Of all of them, or only of those to look into. */
    onOpenPayments: (onlyWrong: Boolean) -> Unit,
    onImport: (List<Uri>) -> Unit,
    onScan: (Uri) -> Unit,
    onAdd: (Holding, BalancePoint, LoanTerms?) -> Unit
) {
    var isAdding by rememberSaveable { mutableStateOf(false) }
    var chosen by rememberSaveable { mutableStateOf<DivideBy?>(null) }
    var order by rememberSaveable { mutableStateOf(LoanOrder.Amount) }
    val today = rememberToday()
    val loans = remember(plans, today) { loanOutlooks(plans, today) }
    val total = remember(money, loans, today) { totalOf(loans, today, money::convert) }
    val trend = remember(money, loans, today) {
        worthTrend(loans.map { it.worth }, today, money::convert)
            .map { it.copy(total = if (it.total == 0.0) 0.0 else -it.total) }
    }
    // One that's left alone has nothing to choose by.
    val by = chosen.takeIf { loans.size > 1 }
    ScreenColumn {
        if (loans.isEmpty()) {
            Note(stringResource(R.string.finance_loans_empty))
        } else {
            LoansSum(total, money.currency)
        }
        if (loans.any { it.hasPayments } || payments.any { it.kind.isLoan }) {
            LookInto(payments, today) { onOpenPayments(true) }
            AllPaymentsButton(stringResource(R.string.finance_payments_all)) {
                onOpenPayments(false)
            }
        }
        if (loans.size > 1) {
            DivideRow(LOANS_BY, by, { chosen = it }) {
                val names = LoanOrder.entries.associateWith { stringResource(it.labelRes()) }
                OrderChip(names, order) { order = it }
            }
        }
        val sorted = remember(money, loans, order, today) {
            loans.inOrder(order) { money.convert(it.owed, it.holding.currency, today) }
        }
        loanDivisions(sorted, by, money, today).forEach {
            LoanGroup(it, by, money.currency, today, onOpen)
        }
        if (by == DivideBy.Owner && loans.any { it.holding.owner == null }) {
            Note(stringResource(R.string.finance_divide_owner_hint))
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

/** Tells of late payments that the bank's statements don't have, or have for another amount. */
@Composable
private fun LookInto(payments: List<Payment>, today: LocalDate, onOpen: () -> Unit) {
    val wrong = remember(payments, today) { toLookInto(payments, today) }
    if (wrong.isEmpty()) return
    val [missing, different] = wrong.partition { it.inBank?.sign == BankSign.Missing }
    Card(colors = surfaceCardColors(), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.finance_bank_look_title),
                style = MaterialTheme.typography.titleMedium
            )
            if (missing.isNotEmpty()) {
                Finding(
                    Icons.Outlined.ErrorOutline,
                    pluralStringResource(
                        R.plurals.finance_bank_look_missing,
                        missing.size,
                        missing.size
                    ),
                    isProblem = true
                )
            }
            if (different.isNotEmpty()) {
                Finding(
                    Icons.Outlined.Info,
                    pluralStringResource(
                        R.plurals.finance_bank_look_different,
                        different.size,
                        different.size
                    )
                )
            }
            Note(stringResource(R.string.finance_bank_look_note))
            TextButton(onClick = onOpen) { Text(stringResource(R.string.finance_bank_look_open)) }
        }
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

/** By their kinds when [by] is null. Those that are paid off come to nothing in any currency. */
internal fun loanDivisions(
    loans: List<LoanOutlook>,
    by: DivideBy?,
    money: Money,
    today: LocalDate
): List<Division<LoanOutlook>> = divide(
    if (by == null) loans.sortedBy { OWED_KINDS.indexOf(it.holding.kind) } else loans,
    {
        when (by) {
            DivideBy.Owner -> it.holding.owner
            DivideBy.Institution -> it.holding.institution
            DivideBy.Mortgage -> it.holding.mortgage
            else -> it.holding.kind.name
        }
    },
    isInOrder = by == null
) { if (it.owed > 0) money.convert(it.owed, it.holding.currency, today) else 0 }

private fun LoanOrder.labelRes(): Int = when (this) {
    LoanOrder.Amount -> R.string.finance_order_largest
    LoanOrder.Interest -> R.string.finance_order_rate
    LoanOrder.LastDay -> R.string.finance_order_last_day
    LoanOrder.NextPayment -> R.string.finance_order_next
}

@Composable
private fun LoanGroup(
    division: Division<LoanOutlook>,
    by: DivideBy?,
    currency: String,
    today: LocalDate,
    onOpen: (Long) -> Unit
) {
    val loans = division.items
    val title = if (by == null) {
        stringResource(loans.first().holding.kind.labelRes())
    } else {
        division.title(by)
    }
    DivisionHeader(title, division, currency)
    Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
        loans.forEachIndexed { index, loan ->
            WorthItem(loan.worth, today, index, loans.size, about = loan.about(by)) {
                onOpen(loan.holding.id)
            }
        }
    }
}

/** Its kind and whose it is, unless the title over it says so. */
@Composable
internal fun Holding.about(by: DivideBy?): List<String> = listOfNotNull(
    by?.let { stringResource(kind.labelRes()) },
    owner?.takeIf { by != DivideBy.Owner }?.let(::isolated)
)

/** What tells it from the others, and what's paid next. */
@Composable
private fun LoanOutlook.about(by: DivideBy?): List<String> {
    val next = next
    val payment = next?.payment?.let { formatMinor(it, holding.currency) }
    return holding.about(by) + listOfNotNull(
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
            sampleInBank().map { it.copy(day = rememberToday()) },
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
    MaserPreview { LoansScreen(sampleMoney, Plans(), emptyList(), {}, {}, {}, {}, { _, _, _ -> }) }
}
