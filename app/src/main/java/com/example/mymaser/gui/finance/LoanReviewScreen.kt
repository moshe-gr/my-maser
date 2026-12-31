package com.example.mymaser.gui.finance

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.ReportProblem
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.mymaser.R
import com.example.mymaser.finance.LoanDraft
import com.example.mymaser.finance.LoanTotal
import com.example.mymaser.finance.StatementImport
import com.example.mymaser.finance.checkOf
import com.example.mymaser.finance.data.DocumentDetail
import com.example.mymaser.finance.data.Holding
import com.example.mymaser.finance.data.HoldingKind
import com.example.mymaser.finance.domain.MAX_LOAN_PAYMENTS
import com.example.mymaser.finance.domain.typedToMinor
import com.example.mymaser.finance.domain.typedToRate
import com.example.mymaser.finance.isData
import com.example.mymaser.finance.loansIn
import com.example.mymaser.finance.paper.LoanPaperKind
import com.example.mymaser.finance.paper.PaperKind
import com.example.mymaser.finance.paper.PrintedPayment
import com.example.mymaser.finance.paper.PrintedSchedule
import com.example.mymaser.finance.paper.ScheduleCheck
import com.example.mymaser.finance.statement.StatementTable
import com.example.mymaser.gui.components.ChipRow
import com.example.mymaser.gui.components.ControlRow
import com.example.mymaser.gui.components.CurrencyPicker
import com.example.mymaser.gui.components.LabelValueRow
import com.example.mymaser.gui.components.Note
import com.example.mymaser.gui.components.ScreenColumn
import com.example.mymaser.gui.components.SegmentedChoice
import com.example.mymaser.gui.components.SheetTitle
import com.example.mymaser.gui.components.SwitchRow
import com.example.mymaser.gui.components.isolated
import com.example.mymaser.gui.components.rememberToday
import com.example.mymaser.gui.components.surfaceCardColors
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews
import com.example.mymaser.gui.theme.tabular
import java.time.LocalDate

/** What the user does with loans that were read from a paper. */
internal class LoanActions(
    val onChoosePaper: (LoanPaperKind) -> Unit,
    val onChange: (index: Int, (LoanDraft) -> LoanDraft) -> Unit,
    val onAdd: () -> Unit,
    val onSave: () -> Unit
)

/** A first payment may be this far ahead, as of a loan that's only being taken. */
private const val YEARS_AHEAD = 10L

/** What a loan's paper says, for the user to check, correct and fill in. */
@Composable
internal fun LoanReviewScreen(
    state: StatementImport.LoanReview,
    holdings: List<Holding>,
    actions: LoanActions,
    again: ReadAgainActions
) {
    val today = rememberToday()
    val updates = remember(state, holdings, today) { state.updates(holdings, today) }
    val hasSchedule = state.loans.any { it.schedule != null }
    ScreenColumn {
        SheetTitle(stringResource(R.string.finance_loan_review_title))
        LoanFindings(state, today)
        PaperChoice(state.kind, hasSchedule, actions.onChoosePaper)
        state.loans.forEachIndexed { index, loan ->
            LoanCard(
                loan,
                loan.goesBy(state.kind),
                holdings.loansIn(loan.currency),
                state,
                isOneOfMany = state.loans.size > 1,
                isAtOdds = state.hasOtherBalances,
                today
            ) { change -> actions.onChange(index, change) }
        }
        OutlinedButton(onClick = actions.onAdd, enabled = !state.isSaving) {
            Icon(Icons.Outlined.Add, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.finance_loan_add_track))
        }
        val targets = state.loans.filter { it.isIncluded }.mapNotNull { it.target }
        if (targets.distinct().size < targets.size) {
            Finding(
                Icons.Outlined.ReportProblem,
                stringResource(R.string.finance_loan_same),
                isProblem = true
            )
        }
        val count = state.loans.count { it.isIncluded }
        Button(
            onClick = actions.onSave,
            enabled = updates != null && !state.isSaving,
            modifier = Modifier.fillMaxWidth()
        ) { Text(pluralStringResource(R.plurals.finance_loans_save, count, count)) }
        if (updates == null) Note(stringResource(R.string.finance_loan_incomplete))
        OtherKinds(state, again)
        state.layout?.takeIf { it.isNotEmpty() }?.let { LayoutReport(it) }
    }
}

/** What to go by. A schedule that was misread can't be corrected, but the rest can be typed in. */
@Composable
private fun PaperChoice(
    selected: LoanPaperKind,
    hasSchedule: Boolean,
    onSelect: (LoanPaperKind) -> Unit
) {
    val balance = LoanPaperKind.Balance to stringResource(R.string.finance_loan_paper_balance)
    val terms = LoanPaperKind.Terms to stringResource(R.string.finance_loan_paper_terms)
    if (!hasSchedule) {
        SegmentedChoice(listOf(balance, terms), selected, onSelect, maxLines = 2)
        return
    }
    val schedule = LoanPaperKind.Schedule to stringResource(R.string.finance_loan_paper_schedule)
    // Three wouldn't fit beside each other in large text.
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(schedule, balance, terms).forEach { [kind, label] ->
            FilterChip(
                selected = kind == selected,
                onClick = { onSelect(kind) },
                label = { Text(label) }
            )
        }
    }
}

/** How well the paper was read, and whether its own numbers agree. */
@Composable
private fun LoanFindings(state: StatementImport.LoanReview, today: LocalDate) {
    if (state.layout != null) {
        Finding(Icons.Outlined.Info, stringResource(R.string.finance_loan_unread))
        MissingPages(state.table, isTable = false)
        return
    }
    if (state.table.isFromPictures) {
        PictureFindings(state.table, isTable = state.kind == LoanPaperKind.Schedule)
    } else {
        Note(
            stringResource(
                if (state.isData) R.string.inbox_compare else R.string.finance_loan_compare
            )
        )
        MissingPages(state.table, isTable = false)
    }
    if (state.missing > 0) {
        Finding(
            Icons.Outlined.ReportProblem,
            pluralStringResource(R.plurals.finance_loans_missing, state.missing, state.missing),
            isProblem = true
        )
    }
    if (state.hasOtherBalances) {
        Finding(
            Icons.Outlined.ReportProblem,
            stringResource(R.string.finance_loan_other_balances),
            isProblem = true
        )
    }
    if (state.hasOtherSchedule) {
        Finding(Icons.Outlined.Info, stringResource(R.string.finance_schedule_other))
    }
    state.offBy?.let { by ->
        if (by == 0L) {
            Finding(Icons.Outlined.CheckCircle, stringResource(R.string.finance_loan_adds_up))
        } else {
            Finding(
                Icons.Outlined.ReportProblem,
                stringResource(
                    R.string.finance_loan_off,
                    formatMinor(by, state.loans.first().currency)
                ),
                isProblem = true
            )
        }
    }
    if (state.kind == LoanPaperKind.Schedule) {
        state.loans.singleOrNull()?.let {
            ScheduleFindings(it, state.table, isAtOdds = state.hasOtherBalances, today)
        }
    }
}

@Composable
private fun ScheduleFindings(
    loan: LoanDraft,
    table: StatementTable,
    isAtOdds: Boolean,
    today: LocalDate
) {
    val schedule = loan.schedule ?: return
    val hasGap = remember(loan, today) { loan.hasGap(today) }
    when (val check = remember(table, schedule) { table.checkOf(schedule) }) {
        // Its payments may add up and still not be what's owed, or all of them.
        ScheduleCheck.AddsUp -> if (!isAtOdds && !hasGap) {
            Finding(Icons.Outlined.CheckCircle, stringResource(R.string.finance_schedule_adds_up))
        }

        ScheduleCheck.None ->
            Finding(Icons.Outlined.Info, stringResource(R.string.finance_schedule_unchecked))

        is ScheduleCheck.Off -> Finding(
            Icons.Outlined.ReportProblem,
            pluralStringResource(
                R.plurals.finance_schedule_off,
                check.count,
                check.count,
                check.first
            ),
            isProblem = true
        )
    }
    if (schedule.unread > 0) {
        Finding(
            Icons.Outlined.ReportProblem,
            pluralStringResource(
                R.plurals.finance_schedule_unread,
                schedule.unread,
                schedule.unread
            ),
            isProblem = true
        )
    }
    if (hasGap) {
        Finding(
            Icons.Outlined.ReportProblem,
            stringResource(R.string.finance_schedule_gap),
            isProblem = true
        )
    }
    loan.stopsWith?.let {
        Finding(
            Icons.Outlined.Info,
            stringResource(R.string.finance_schedule_stops, formatMinor(it, loan.currency))
        )
    }
}

@Composable
private fun LoanCard(
    loan: LoanDraft,
    paper: LoanPaperKind,
    holdings: List<Holding>,
    review: StatementImport.LoanReview,
    isOneOfMany: Boolean,
    isAtOdds: Boolean,
    today: LocalDate,
    onChange: ((LoanDraft) -> LoanDraft) -> Unit
) = Card(colors = surfaceCardColors(), modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (isOneOfMany) {
            SwitchRow(
                title = isolated(loan.name.ifBlank { stringResource(loan.kind.labelRes()) }),
                checked = loan.isIncluded,
                onCheckedChange = { isIncluded -> onChange { it.copy(isIncluded = isIncluded) } }
            )
            if (!loan.isIncluded) return@Column
        }
        val target = holdings.firstOrNull { it.id == loan.target }
        LoanTarget(loan, target, holdings, onChange)
        // Of other papers, one is chosen by name among all that they tell of.
        if (review.isData && target != null) NamedOtherwise(loan.name, target)
        if (isOneOfMany && paper == LoanPaperKind.Schedule) {
            ScheduleFindings(loan, review.table, isAtOdds, today)
        }
        when (paper) {
            LoanPaperKind.Balance -> BalanceDetails(loan, target == null, today, onChange)
            LoanPaperKind.Schedule -> ScheduleDetails(loan, target == null, today, onChange)
            LoanPaperKind.Terms -> TermsDetails(loan, target == null, today, onChange)
        }
        SwitchRow(
            title = stringResource(R.string.finance_loan_linked),
            checked = loan.isLinked,
            onCheckedChange = { isLinked -> onChange { it.copy(isLinked = isLinked) } }
        )
        MoreDetails(loan, paper, today, onChange)
        if (paper != LoanPaperKind.Balance) PlanResult(loan, paper, today)
        // Above it are more details already, which can be corrected.
        DocumentDetails(loan.more, loan.currency, R.string.finance_more_list_extra)
    }
}

/** What isn't needed to save it: open when the paper says any of it, so it's checked too. */
@Composable
private fun ColumnScope.MoreDetails(
    loan: LoanDraft,
    paper: LoanPaperKind,
    today: LocalDate,
    onChange: ((LoanDraft) -> LoanDraft) -> Unit
) {
    // The terms have what was borrowed as their total.
    val hasBorrowed = paper != LoanPaperKind.Terms
    var isOpen by rememberSaveable(hasBorrowed) {
        mutableStateOf(
            loan.nextRateDay != null || loan.lastDay != null ||
                (hasBorrowed && loan.borrowed.isNotBlank())
        )
    }
    if (!isOpen) {
        TextButton(onClick = { isOpen = true }) {
            Text(stringResource(R.string.finance_loan_more_details))
        }
        return
    }
    DetailsFields(
        loan.borrowed,
        { borrowed -> onChange { it.copy(borrowed = borrowed) } },
        loan.lastDay,
        if (paper == LoanPaperKind.Balance ||
            (paper == LoanPaperKind.Schedule && loan.stopsWith != null)
        ) {
            { day -> onChange { it.copy(lastDay = day) } }
        } else {
            null
        },
        loan.nextRateDay,
        { day -> onChange { it.copy(nextRateDay = day) } },
        loan.currency,
        today,
        hasBorrowed
    )
}

/** Whether it's one that's here already, as adding it again would count it twice. */
@Composable
private fun LoanTarget(
    loan: LoanDraft,
    target: Holding?,
    holdings: List<Holding>,
    onChange: ((LoanDraft) -> LoanDraft) -> Unit
) {
    if (holdings.isNotEmpty()) {
        Note(stringResource(R.string.finance_loan_which))
        ChipRow {
            FilterChip(
                selected = target == null,
                onClick = { onChange { it.copy(target = null) } },
                label = { Text(stringResource(R.string.finance_loan_new)) }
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
    if (target != null) return
    SegmentedChoice(
        options = listOf(HoldingKind.Loan, HoldingKind.Mortgage)
            .map { it to stringResource(it.labelRes()) },
        selected = loan.kind,
        onSelect = { kind -> onChange { it.copy(kind = kind) } }
    )
    NameField(
        loan.name,
        needed(loan.name) ?: loan.lastDigits?.let { stringResource(R.string.finance_ends_in, it) }
    ) { name -> onChange { it.copy(name = name) } }
}

/** Marks what's missing, as the button under it all only says that something is. */
@Composable
internal fun needed(text: String): String? =
    if (text.isBlank()) stringResource(R.string.finance_needed) else null

/** The currency of a loan that's here already can't be another. */
private fun currencyChange(
    isNew: Boolean,
    onChange: ((LoanDraft) -> LoanDraft) -> Unit
): ((String) -> Unit)? =
    if (isNew) { currency -> onChange { it.copy(currency = currency) } } else null

@Composable
private fun ColumnScope.BalanceDetails(
    loan: LoanDraft,
    isNew: Boolean,
    today: LocalDate,
    onChange: ((LoanDraft) -> LoanDraft) -> Unit
) {
    MoneyField(
        loan.balance,
        { balance -> onChange { it.copy(balance = balance) } },
        stringResource(R.string.finance_balance_owed),
        loan.currency,
        currencyChange(isNew, onChange),
        problem = needed(loan.balance)
    )
    DayRow(
        loan.day,
        stringResource(R.string.finance_balance_day),
        from = FIRST_DAY,
        until = today,
        start = today
    ) { day -> onChange { it.copy(day = day) } }
    if (loan.day == null) NeededNote()
    TermsFields(
        loan.payment,
        { payment -> onChange { it.copy(payment = payment) } },
        loan.rate,
        { rate -> onChange { it.copy(rate = rate) } },
        loan.currency,
        areBothNeeded = false
    )
}

@Composable
internal fun NeededNote() = Text(
    stringResource(R.string.finance_needed),
    color = MaterialTheme.colorScheme.error,
    style = MaterialTheme.typography.bodySmall
)

@Composable
private fun ScheduleDetails(
    loan: LoanDraft,
    isNew: Boolean,
    today: LocalDate,
    onChange: ((LoanDraft) -> LoanDraft) -> Unit
) {
    currencyChange(isNew, onChange)?.let { onCurrency ->
        ControlRow(stringResource(R.string.finance_column_currency)) {
            CurrencyPicker(loan.currency, onCurrency)
        }
    }
    if (loan.needsFirstDay) {
        FirstDay(loan, today, onChange, R.string.finance_loan_first_day_numbered)
    }
    RateField(loan.rate, { rate -> onChange { it.copy(rate = rate) } })
}

@Composable
private fun FirstDay(
    loan: LoanDraft,
    today: LocalDate,
    onChange: ((LoanDraft) -> LoanDraft) -> Unit,
    @StringRes title: Int = R.string.finance_loan_first_day
) {
    DayRow(
        loan.firstDay,
        stringResource(title),
        from = FIRST_DAY,
        until = today.plusYears(YEARS_AHEAD),
        start = today
    ) { day -> onChange { it.copy(firstDay = day) } }
    if (loan.firstDay == null) NeededNote()
}

@Composable
private fun TermsDetails(
    loan: LoanDraft,
    isNew: Boolean,
    today: LocalDate,
    onChange: ((LoanDraft) -> LoanDraft) -> Unit
) {
    MoneyField(
        loan.total,
        { total -> onChange { it.copy(total = total) } },
        stringResource(R.string.finance_loan_total),
        loan.currency,
        currencyChange(isNew, onChange),
        problem = needed(loan.total)
    )
    Note(stringResource(R.string.finance_loan_total_question))
    SegmentedChoice(
        options = listOf(
            LoanTotal.Borrowed to stringResource(R.string.finance_loan_total_borrowed),
            LoanTotal.PaidBack to stringResource(R.string.finance_loan_total_paid_back)
        ),
        selected = loan.totalIs,
        onSelect = { totalIs -> onChange { it.copy(totalIs = totalIs) } },
        maxLines = 2
    )
    if (loan.totalIs == null) NeededNote()
    val problem = when {
        loan.count.isBlank() -> stringResource(R.string.finance_needed)

        loan.count.toIntOrNull() !in 1..MAX_LOAN_PAYMENTS ->
            stringResource(R.string.finance_loan_count_unclear)

        else -> null
    }
    OutlinedTextField(
        value = loan.count,
        onValueChange = { typed ->
            if (typed.length <= MAX_COUNT_DIGITS && typed.all(Char::isDigit)) {
                onChange { it.copy(count = typed) }
            }
        },
        label = { Text(stringResource(R.string.finance_loan_count)) },
        supportingText = { Text(problem.orEmpty()) },
        isError = problem != null,
        singleLine = true,
        shape = MaterialTheme.shapes.small,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.fillMaxWidth()
    )
    RateField(
        loan.rate,
        { rate -> onChange { it.copy(rate = rate) } },
        problem = if (typedToRate(loan.rate) == null) {
            stringResource(R.string.finance_loan_rate_missing)
        } else {
            null
        }
    )
    FirstDay(loan, today, onChange)
    MoneyField(
        loan.payment,
        { payment -> onChange { it.copy(payment = payment) } },
        stringResource(R.string.finance_loan_payment),
        loan.currency
    )
    if (loan.payment.isBlank()) Note(stringResource(R.string.finance_loan_payment_optional))
}

private const val MAX_COUNT_DIGITS = 4

/** What the payments come to, which shows at once when something was read or typed wrong. */
@Composable
private fun PlanResult(loan: LoanDraft, paper: LoanPaperKind, today: LocalDate) {
    val schedule = remember(loan, paper) { loan.plan(paper) }
    if (schedule == null) {
        if (paper == LoanPaperKind.Terms && loan.doTermsDisagree) {
            Finding(
                Icons.Outlined.ReportProblem,
                stringResource(R.string.finance_loan_disagree),
                isProblem = true
            )
        }
        return
    }
    val style = MaterialTheme.typography.titleMedium.tabular
    LabelValueRow(
        stringResource(R.string.finance_loan_total_borrowed),
        formatMinor(schedule.plan.opening, loan.currency),
        style
    )
    if (paper == LoanPaperKind.Terms && typedToMinor(loan.payment) == null) {
        LabelValueRow(
            stringResource(R.string.finance_loan_payment),
            formatMinor(schedule.payments.first().payment, loan.currency),
            style
        )
    }
    LabelValueRow(
        stringResource(R.string.finance_schedule_period),
        stringResource(
            R.string.finance_period,
            schedule.payments.first().day.shortLabel(),
            schedule.payments.last().day.shortLabel()
        ),
        style,
        wraps = true
    )
    LabelValueRow(
        stringResource(R.string.finance_schedule_today),
        formatMinor(schedule.balanceOn(today), loan.currency),
        style
    )
    // Only of the payments that are here, it would be too little.
    if (!schedule.isCutShort && !schedule.hasGapAfter(today)) {
        LabelValueRow(
            stringResource(R.string.finance_schedule_interest),
            formatMinor(schedule.interestAfter(today), loan.currency),
            style
        )
    }
    if (schedule.plan.isCalculated || schedule.plan.isLinked) {
        Note(stringResource(R.string.finance_loan_estimate))
    }
}

@StringRes
internal fun PaperKind.labelRes(): Int = when (this) {
    PaperKind.Statement -> R.string.finance_paper_statement
    PaperKind.Loan -> R.string.finance_paper_loan
    PaperKind.Payslip -> R.string.finance_paper_payslip
}

private val sampleLoan = LoanDraft(
    name = "בנק לדוגמה · קבועה לא צמודה",
    kind = HoldingKind.Mortgage,
    currency = "ILS",
    lastDigits = "4321",
    balance = "412345.67",
    day = LocalDate.of(2026, 12, 1),
    payment = "2150",
    rate = "4.25",
    more = listOf(DocumentDetail(field = "earlyRepaymentFee", value = "250.00"))
)

@Composable
private fun LoanReviewSample(
    kind: LoanPaperKind,
    vararg loans: LoanDraft,
    total: Long? = null,
    layout: String? = null
) = MaserPreview {
    LoanReviewScreen(
        StatementImport.LoanReview(
            StatementTable(emptyList()),
            "",
            kind,
            loans.toList(),
            total = total,
            layout = layout
        ),
        listOf(Holding(2, HoldingKind.Mortgage, "המשכנתה שלי", "ILS")),
        LoanActions({}, { _, _ -> }, {}, {}),
        ReadAgainActions({}, {})
    )
}

@ScreenPreviews
@Composable
private fun LoanBalancesPreview() = LoanReviewSample(
    LoanPaperKind.Balance,
    sampleLoan.copy(target = 2),
    sampleLoan.copy(name = "פריים", day = null, payment = "", rate = ""),
    sampleLoan.copy(isIncluded = false),
    total = 123_715_701
)

@ScreenPreviews
@Composable
private fun LoanTermsPreview() = LoanReviewSample(
    LoanPaperKind.Terms,
    sampleLoan.copy(
        kind = HoldingKind.Loan,
        payment = "",
        total = "50000",
        totalIs = LoanTotal.Borrowed,
        count = "36",
        firstDay = LocalDate.of(2026, 10, 1)
    )
)

@ScreenPreviews
@Composable
private fun LoanSchedulePreview() = LoanReviewSample(
    LoanPaperKind.Schedule,
    sampleLoan.copy(
        schedule = PrintedSchedule(
            opening = 300_000,
            payments = List(3) {
                PrintedPayment(null, 101_000, 1_000, 200_000L - it * 100_000, it + 1)
            },
            check = ScheduleCheck.AddsUp,
            unread = 1
        )
    )
)

@ScreenPreviews
@Composable
private fun LoanUnreadPreview() =
    LoanReviewSample(LoanPaperKind.Balance, LoanDraft(currency = "ILS"), layout = "xxxx | 9,999")
