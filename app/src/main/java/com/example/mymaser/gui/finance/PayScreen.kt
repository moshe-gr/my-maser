package com.example.mymaser.gui.finance

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.mymaser.R
import com.example.mymaser.finance.DepositDraft
import com.example.mymaser.finance.PayslipDraft
import com.example.mymaser.finance.data.DepositKind
import com.example.mymaser.finance.data.DocumentDetail
import com.example.mymaser.finance.data.PayslipWithDeposits
import com.example.mymaser.finance.domain.Deposited
import com.example.mymaser.finance.domain.PayYear
import com.example.mymaser.finance.domain.payYears
import com.example.mymaser.finance.toDraft
import com.example.mymaser.gui.components.ChipRow
import com.example.mymaser.gui.components.LabelValueRow
import com.example.mymaser.gui.components.Note
import com.example.mymaser.gui.components.ScreenColumn
import com.example.mymaser.gui.components.SectionHeader
import com.example.mymaser.gui.components.SheetTitle
import com.example.mymaser.gui.components.isolated
import com.example.mymaser.gui.components.monthYearLabel
import com.example.mymaser.gui.components.surfaceCardColors
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews
import com.example.mymaser.gui.theme.tabular
import java.time.YearMonth

/** What the payslips of a year come to: the pay, the taxes, and what went into the funds. */
@Composable
internal fun PayScreen(
    payslips: List<PayslipWithDeposits>,
    onOpen: (Long) -> Unit,
    onOpenDeposits: () -> Unit
) {
    val years = remember(payslips) { payYears(payslips) }
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    ScreenColumn {
        if (years.isEmpty()) {
            SheetTitle(stringResource(R.string.finance_pay_title))
            Text(stringResource(R.string.finance_pay_empty))
            return@ScreenColumn
        }
        val shown = years.firstOrNull { it.key == chosen } ?: years.first()
        if (years.size > 1) {
            ChipRow {
                years.forEach { year ->
                    FilterChip(
                        selected = year == shown,
                        onClick = { chosen = year.key },
                        label = { Text(year.label(years)) }
                    )
                }
            }
        } else {
            SheetTitle(shown.label(years))
        }
        PayOf(shown)
        DepositKind.entries.forEach { kind ->
            shown.deposited(kind)?.let { DepositsCard(kind, it, shown.currency) }
        }
        Note(stringResource(R.string.finance_pay_note))
        if (payslips.any { it.deposits.isNotEmpty() }) {
            AllPaymentsButton(stringResource(R.string.finance_deposits_all), onOpenDeposits)
        }
        SectionHeader(stringResource(R.string.finance_pay_months))
        Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
            shown.payslips.forEachIndexed { index, one ->
                PayslipItem(one, index, shown.payslips.size) { onOpen(one.payslip.id) }
            }
        }
    }
}

private val PayYear.key get() = "$year $currency"

/** With its currency only when the year has pay in another one too. */
private fun PayYear.label(all: List<PayYear>): String =
    if (all.count { it.year == year } > 1) "$year · $currency" else "$year"

@Composable
private fun PayOf(year: PayYear) =
    Card(colors = surfaceCardColors(), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf(
                R.string.finance_pay_gross to year.gross,
                R.string.finance_pay_income_tax to year.incomeTax,
                R.string.finance_pay_national_insurance to year.nationalInsurance,
                R.string.finance_pay_health_tax to year.healthTax,
                R.string.finance_pay_net to year.net
            ).forEach { [label, amount] -> AmountRow(label, amount, year.currency) }
            if (year.hasMissingTaxes) Note(stringResource(R.string.finance_pay_taxes_partial))
        }
    }

@Composable
private fun AmountRow(label: Int, amount: Long?, currency: String) {
    if (amount == null) return
    LabelValueRow(
        stringResource(label),
        formatMinor(amount, currency),
        MaterialTheme.typography.titleMedium.tabular
    )
}

@Composable
internal fun DepositsCard(kind: DepositKind, deposited: Deposited, currency: String) =
    Card(colors = surfaceCardColors(), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            LabelValueRow(
                stringResource(kind.labelRes()),
                formatMinor(deposited.total, currency),
                MaterialTheme.typography.titleLarge.tabular
            )
            listOf(
                R.string.finance_deposit_employee to deposited.employee,
                R.string.finance_deposit_employer to deposited.employer,
                R.string.finance_deposit_severance to deposited.severance
            ).forEach { [label, amount] ->
                AmountRow(label, amount.takeIf { it != 0L }, currency)
            }
        }
    }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PayslipItem(one: PayslipWithDeposits, index: Int, count: Int, onClick: () -> Unit) {
    val payslip = one.payslip
    SegmentedListItem(
        onClick = onClick,
        shapes = ListItemDefaults.segmentedShapes(index, count),
        colors = ListItemDefaults.segmentedColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        supportingContent = {
            Column {
                Text(isolated(payslip.employer))
                Text(
                    stringResource(
                        R.string.finance_pay_gross_and_net,
                        formatMinor(payslip.gross, payslip.currency),
                        formatMinor(payslip.net, payslip.currency)
                    )
                )
            }
        }
    ) {
        Text(
            YearMonth.from(payslip.month).monthYearLabel(),
            style = MaterialTheme.typography.titleMedium
        )
    }
}

/** What was typed so far, in a form that outlives the screen. */
internal val PayslipDraftSaver: Saver<PayslipDraft, Any> = listSaver(
    save = { draft ->
        listOf(
            draft.employer,
            draft.month?.toString().orEmpty(),
            draft.currency,
            draft.gross,
            draft.net,
            draft.incomeTax,
            draft.nationalInsurance,
            draft.healthTax
        ) + draft.deposits.flatMap {
            listOf(it.kind.name, it.fund, it.employee, it.employer, it.severance)
        }
    },
    restore = { saved ->
        val pay = saved.take(PAY_FIELDS)
        PayslipDraft(
            employer = pay[0],
            month = pay[1].takeIf { it.isNotEmpty() }?.let(YearMonth::parse),
            currency = pay[2],
            gross = pay[3],
            net = pay[4],
            incomeTax = pay[5],
            nationalInsurance = pay[6],
            healthTax = pay[7],
            deposits = saved.drop(PAY_FIELDS).chunked(DEPOSIT_FIELDS) {
                DepositDraft(DepositKind.valueOf(it[0]), it[1], it[2], it[3], it[4])
            }
        )
    }
)
private const val PAY_FIELDS = 8
private const val DEPOSIT_FIELDS = 5

/** What was typed so far over the payslip that was saved as [from]. */
internal data class PayslipEdit(val from: PayslipDraft, val draft: PayslipDraft) {
    /**
     * What was typed, while [saved] is what it was typed over. Once a backup was restored, the same
     * page may be another payslip's.
     */
    fun over(saved: PayslipDraft): PayslipDraft = if (from == saved) draft else saved
}

/** A state that's kept comes back whatever its inputs are by then, so what it's of is kept too. */
internal val PayslipEditSaver: Saver<PayslipEdit, Any> = listSaver(
    save = { edit ->
        listOf(edit.from, edit.draft).map { with(PayslipDraftSaver) { save(it) } }
    },
    restore = { [from, draft] ->
        PayslipDraftSaver.restore(from!!)?.let { saved ->
            PayslipDraftSaver.restore(draft!!)?.let { PayslipEdit(saved, it) }
        }
    }
)

/** One payslip, to look at, correct or delete. */
@Composable
internal fun PayslipScreen(
    payslip: PayslipWithDeposits,
    /** What else a document said of it. */
    more: List<DocumentDetail>,
    onSave: (PayslipWithDeposits) -> Unit,
    onDelete: () -> Unit
) {
    val saved = remember(payslip) { payslip.toDraft() }
    var edit by rememberSaveable(stateSaver = PayslipEditSaver) {
        mutableStateOf(PayslipEdit(saved, saved))
    }
    val draft = edit.over(saved)
    var isDeleting by rememberSaveable { mutableStateOf(false) }
    val changed = draft.toPayslip()
    ScreenColumn {
        SheetTitle(isolated(payslip.payslip.employer))
        PayslipFields(draft) { change -> edit = PayslipEdit(saved, change(edit.over(saved))) }
        DocumentDetails(more, draft.currency)
        Button(
            onClick = { changed?.let(onSave) },
            enabled = changed != null && draft != saved,
            modifier = Modifier.fillMaxWidth()
        ) { Text(stringResource(R.string.save)) }
        if (changed == null) Note(stringResource(R.string.finance_loan_incomplete))
        TextButton(onClick = { isDeleting = true }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.delete))
        }
    }
    if (isDeleting) {
        MessageDialog(
            title = stringResource(R.string.finance_pay_delete_title),
            text = stringResource(R.string.finance_pay_delete_text),
            confirm = stringResource(R.string.delete),
            onConfirm = {
                isDeleting = false
                onDelete()
            },
            onDismiss = { isDeleting = false }
        )
    }
}

internal val samplePayslips: List<PayslipWithDeposits> = listOfNotNull(
    sampleDraft.toPayslip(),
    sampleDraft.copy(month = YearMonth.of(2026, 10), healthTax = "").toPayslip(),
    sampleDraft.copy(month = YearMonth.of(2025, 12)).toPayslip()
)

@ScreenPreviews
@Composable
private fun PayPreview() {
    MaserPreview { PayScreen(samplePayslips, {}, {}) }
}

@ScreenPreviews
@Composable
private fun NoPayPreview() {
    MaserPreview { PayScreen(emptyList(), {}, {}) }
}

@ScreenPreviews
@Composable
private fun PayslipPreview() {
    MaserPreview { PayslipScreen(samplePayslips.first(), emptyList(), {}, {}) }
}
