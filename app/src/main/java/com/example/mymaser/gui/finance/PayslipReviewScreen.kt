package com.example.mymaser.gui.finance

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.ReportProblem
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import com.example.mymaser.finance.DepositDraft
import com.example.mymaser.finance.PayCheck
import com.example.mymaser.finance.PayslipDraft
import com.example.mymaser.finance.StatementImport
import com.example.mymaser.finance.data.DepositKind
import com.example.mymaser.finance.data.PayslipWithDeposits
import com.example.mymaser.finance.isData
import com.example.mymaser.finance.paper.PayTotals
import com.example.mymaser.finance.statement.StatementTable
import com.example.mymaser.gui.components.ChipRow
import com.example.mymaser.gui.components.ControlRow
import com.example.mymaser.gui.components.DayPicker
import com.example.mymaser.gui.components.Note
import com.example.mymaser.gui.components.ScreenColumn
import com.example.mymaser.gui.components.SectionHeader
import com.example.mymaser.gui.components.SegmentedChoice
import com.example.mymaser.gui.components.SheetTitle
import com.example.mymaser.gui.components.monthYearLabel
import com.example.mymaser.gui.components.rememberToday
import com.example.mymaser.gui.components.surfaceCardColors
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews
import java.time.YearMonth

/** What the user does with a payslip that was read. */
internal class PayslipActions(
    val onChange: ((PayslipDraft) -> PayslipDraft) -> Unit,
    /** Null is to keep it beside the ones of the same month. */
    val onReplace: (Long?) -> Unit,
    val onSave: () -> Unit
)

/** What a payslip says, for the user to check, correct and fill in. */
@Composable
internal fun PayslipReviewScreen(
    state: StatementImport.PayslipReview,
    kept: List<PayslipWithDeposits>,
    actions: PayslipActions,
    again: ReadAgainActions
) {
    val toSave = remember(state, kept) { state.toSave(kept) }
    ScreenColumn {
        SheetTitle(stringResource(R.string.finance_pay_review_title))
        PayslipFindings(state)
        PayslipFields(state.draft, actions.onChange)
        SamePayslips(state, state.draft.sameAmong(kept), actions.onReplace)
        DocumentDetails(state.more, state.draft.currency)
        Button(
            onClick = actions.onSave,
            enabled = toSave != null && !state.isSaving,
            modifier = Modifier.fillMaxWidth()
        ) { Text(stringResource(R.string.finance_pay_save)) }
        if (toSave == null) Note(stringResource(R.string.finance_loan_incomplete))
        OtherKinds(state, again)
        state.layout?.takeIf { it.isNotEmpty() }?.let { LayoutReport(it) }
    }
}

/** How well it was read, and whether what's in the fields agrees with its own totals. */
@Composable
private fun PayslipFindings(state: StatementImport.PayslipReview) {
    if (state.layout != null) {
        Finding(Icons.Outlined.Info, stringResource(R.string.finance_loan_unread))
        MissingPages(state.table, isTable = false)
        return
    }
    if (state.table.isFromPictures) {
        PictureFindings(state.table, isTable = false)
    } else {
        Note(
            stringResource(
                if (state.isData) R.string.inbox_compare else R.string.finance_loan_compare
            )
        )
    }
    if (state.hasMore) {
        Finding(
            Icons.Outlined.ReportProblem,
            stringResource(R.string.finance_pay_more),
            isProblem = true
        )
    }
    val unread = state.draft.deposits.count { it.isUnread }
    if (unread > 0) {
        Finding(
            Icons.Outlined.ReportProblem,
            pluralStringResource(
                R.plurals.finance_pay_unclear_deposits,
                unread,
                unread
            ),
            isProblem = true
        )
    }
    val checks = remember(state.draft, state.totals) { state.draft.checkedBy(state.totals) }
    val off = checks.filterValues { it != 0L }
    off.forEach { [check, by] ->
        val text = when (check) {
            PayCheck.Net -> R.string.finance_pay_off_net
            PayCheck.Taxes -> R.string.finance_pay_off_taxes
            PayCheck.Funds -> R.string.finance_pay_off_funds
        }
        Finding(
            Icons.Outlined.ReportProblem,
            stringResource(text, formatMinor(by, state.draft.currency)),
            isProblem = true
        )
    }
    when {
        off.isNotEmpty() -> Unit

        checks.size == PayCheck.entries.size ->
            Finding(Icons.Outlined.CheckCircle, stringResource(R.string.finance_pay_adds_up))

        else -> Finding(Icons.Outlined.Info, stringResource(R.string.finance_pay_unchecked))
    }
    val missing = with(state.draft) {
        listOf(
            incomeTax to R.string.finance_pay_income_tax,
            nationalInsurance to R.string.finance_pay_national_insurance,
            healthTax to R.string.finance_pay_health_tax,
            (if (deposits.isEmpty()) "" else "-") to R.string.finance_pay_deposits
        )
    }.filter { it.first.isBlank() }.map { stringResource(it.second) }
    if (missing.isNotEmpty()) {
        Finding(
            Icons.Outlined.Info,
            stringResource(R.string.finance_pay_not_found, missing.joinToString(", "))
        )
    }
}

/** Two payslips of a month may be real, or the same one twice, which only the user can tell. */
@Composable
private fun SamePayslips(
    state: StatementImport.PayslipReview,
    same: List<PayslipWithDeposits>,
    onReplace: (Long?) -> Unit
) {
    if (same.isEmpty()) return
    Finding(
        Icons.Outlined.ReportProblem,
        stringResource(R.string.finance_pay_same),
        isProblem = true
    )
    ChipRow {
        same.forEach { [payslip] ->
            FilterChip(
                selected = state.replaces == payslip.id,
                onClick = { onReplace(payslip.id) },
                label = {
                    Text(
                        if (same.size == 1) {
                            stringResource(R.string.finance_pay_replace)
                        } else {
                            stringResource(
                                R.string.finance_pay_replace_net,
                                formatMinor(payslip.net, payslip.currency)
                            )
                        }
                    )
                }
            )
        }
        FilterChip(
            selected = state.isAnother,
            onClick = { onReplace(null) },
            label = { Text(stringResource(R.string.finance_pay_another)) }
        )
    }
}

/** All that's kept of a payslip, to be typed or corrected. */
@Composable
internal fun ColumnScope.PayslipFields(
    draft: PayslipDraft,
    onChange: ((PayslipDraft) -> PayslipDraft) -> Unit
) {
    PayCard {
        OutlinedTextField(
            value = draft.employer,
            onValueChange = { employer -> onChange { it.copy(employer = employer) } },
            label = { Text(stringResource(R.string.finance_pay_employer)) },
            supportingText = { Text(needed(draft.employer).orEmpty()) },
            isError = draft.employer.isBlank(),
            singleLine = true,
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth()
        )
        MonthRow(draft.month) { month -> onChange { it.copy(month = month) } }
        if (draft.month == null) NeededNote()
        MoneyField(
            draft.gross,
            { gross -> onChange { it.copy(gross = gross) } },
            stringResource(R.string.finance_pay_gross),
            draft.currency,
            onCurrency = { currency -> onChange { it.copy(currency = currency) } },
            problem = needed(draft.gross)
        )
        MoneyField(
            draft.net,
            { net -> onChange { it.copy(net = net) } },
            stringResource(R.string.finance_pay_net),
            draft.currency,
            problem = needed(draft.net)
        )
    }
    SectionHeader(stringResource(R.string.finance_pay_taxes))
    PayCard {
        TaxField(draft.incomeTax, R.string.finance_pay_income_tax, draft.currency) { typed ->
            onChange { it.copy(incomeTax = typed) }
        }
        TaxField(
            draft.nationalInsurance,
            R.string.finance_pay_national_insurance,
            draft.currency
        ) { typed -> onChange { it.copy(nationalInsurance = typed) } }
        TaxField(draft.healthTax, R.string.finance_pay_health_tax, draft.currency) { typed ->
            onChange { it.copy(healthTax = typed) }
        }
    }
    SectionHeader(stringResource(R.string.finance_pay_deposits))
    draft.deposits.forEachIndexed { index, deposit ->
        DepositCard(
            deposit,
            draft.currency,
            onChange = { changed ->
                onChange { it.changingDeposit(index) { changed } }
            },
            onRemove = {
                onChange { it.copy(deposits = it.deposits.filterIndexed { i, _ -> i != index }) }
            }
        )
    }
    OutlinedButton(onClick = { onChange { it.copy(deposits = it.deposits + DepositDraft()) } }) {
        Text(stringResource(R.string.finance_pay_add_deposit))
    }
}

private fun PayslipDraft.changingDeposit(index: Int, change: (DepositDraft) -> DepositDraft) =
    copy(deposits = deposits.mapIndexed { i, one -> if (i == index) change(one) else one })

@Composable
private fun PayCard(content: @Composable ColumnScope.() -> Unit) =
    Card(colors = surfaceCardColors(), modifier = Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            content = content
        )
    }

/** Money back is a tax below zero. */
@Composable
private fun TaxField(typed: String, label: Int, currency: String, onType: (String) -> Unit) =
    MoneyField(typed, onType, stringResource(label), currency, canBeMinus = true)

/** Any day of the month chooses it. */
@Composable
private fun MonthRow(month: YearMonth?, onPick: (YearMonth) -> Unit) {
    val today = rememberToday()
    var isPicking by rememberSaveable { mutableStateOf(false) }
    ControlRow(
        title = stringResource(R.string.finance_pay_month),
        subtitle = month?.monthYearLabel() ?: stringResource(R.string.finance_pay_month_hint)
    ) {
        TextButton(onClick = { isPicking = true }) {
            Text(
                stringResource(
                    if (month == null) R.string.finance_choose else R.string.finance_edit
                )
            )
        }
    }
    if (isPicking) {
        DayPicker(
            month?.atDay(1) ?: today,
            FIRST_DAY,
            // This month's payslip may come before the month is over.
            YearMonth.from(today).atEndOfMonth(),
            onPick = {
                isPicking = false
                onPick(YearMonth.from(it))
            },
            onDismiss = { isPicking = false }
        )
    }
}

@Composable
private fun DepositCard(
    deposit: DepositDraft,
    currency: String,
    onChange: (DepositDraft) -> Unit,
    onRemove: () -> Unit
) = PayCard {
    if (deposit.isUnread) {
        Finding(
            Icons.Outlined.ReportProblem,
            stringResource(R.string.finance_deposit_unread),
            isProblem = true
        )
    }
    SegmentedChoice(
        options = DepositKind.entries.map { it to stringResource(it.labelRes()) },
        selected = deposit.kind,
        onSelect = { onChange(deposit.copy(kind = it)) },
        maxLines = 2
    )
    NameField(deposit.fund) { onChange(deposit.copy(fund = it)) }
    MoneyField(
        deposit.employee,
        { onChange(deposit.copy(employee = it)) },
        stringResource(R.string.finance_deposit_employee),
        currency
    )
    MoneyField(
        deposit.employer,
        { onChange(deposit.copy(employer = it)) },
        stringResource(R.string.finance_deposit_employer),
        currency
    )
    // Only a pension has it, unless the payslip says otherwise. It stays while it's typed again.
    val hadSeverance = rememberSaveable(deposit.kind) {
        deposit.kind == DepositKind.Pension || deposit.severance.isNotEmpty() || deposit.isUnread
    }
    if (hadSeverance || deposit.severance.isNotEmpty()) {
        MoneyField(
            deposit.severance,
            { onChange(deposit.copy(severance = it)) },
            stringResource(R.string.finance_deposit_severance),
            currency
        )
    }
    if (deposit.isUnread) {
        OutlinedButton(onClick = { onChange(deposit.copy(isUnread = false)) }) {
            Text(stringResource(R.string.finance_deposit_checked))
        }
    }
    TextButton(onClick = onRemove) { Text(stringResource(R.string.finance_pay_remove_deposit)) }
}

internal fun DepositKind.labelRes(): Int = when (this) {
    DepositKind.Pension -> R.string.finance_deposit_pension
    DepositKind.StudyFund -> R.string.finance_deposit_study_fund
}

internal val sampleDraft = PayslipDraft(
    employer = "מפעלי דוגמה",
    month = YearMonth.of(2026, 11),
    currency = "ILS",
    gross = "15000",
    net = "11200.50",
    incomeTax = "1450",
    nationalInsurance = "650",
    healthTax = "549.50",
    deposits = listOf(
        DepositDraft(DepositKind.Pension, "קרן לדוגמה", "900", "975", "1249.50"),
        DepositDraft(DepositKind.StudyFund, "השתלמות לדוגמה", "250", "750")
    )
)

@Composable
private fun PayslipReviewSample(
    draft: PayslipDraft,
    totals: PayTotals = PayTotals(),
    kept: List<PayslipWithDeposits> = emptyList(),
    layout: String? = null
) = MaserPreview {
    PayslipReviewScreen(
        StatementImport.PayslipReview(
            StatementTable(emptyList()),
            "",
            draft,
            totals,
            layout = layout
        ),
        kept,
        PayslipActions({}, {}, {}),
        ReadAgainActions({}, {})
    )
}

@ScreenPreviews
@Composable
private fun PayslipReviewPreview() = PayslipReviewSample(
    sampleDraft,
    PayTotals(deductions = 379_950, taxes = 264_950, funds = 115_000)
)

@ScreenPreviews
@Composable
private fun PayslipOffPreview() = PayslipReviewSample(
    sampleDraft.copy(
        incomeTax = "-120.50",
        healthTax = "",
        deposits = listOf(DepositDraft(DepositKind.StudyFund, "", "250", isUnread = true))
    ),
    PayTotals(deductions = 380_000, funds = 115_000),
    kept = listOfNotNull(sampleDraft.toPayslip())
)

@ScreenPreviews
@Composable
private fun PayslipUnreadPreview() =
    PayslipReviewSample(PayslipDraft(currency = "ILS"), layout = "תלוש | 9,999")
