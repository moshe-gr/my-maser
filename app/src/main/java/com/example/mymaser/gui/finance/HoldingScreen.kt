package com.example.mymaser.gui.finance

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.example.mymaser.finance.data.DocumentDetail
import com.example.mymaser.finance.data.FundLink
import com.example.mymaser.finance.data.Holding
import com.example.mymaser.finance.data.HoldingKind
import com.example.mymaser.finance.data.LoanDetails
import com.example.mymaser.finance.data.LoanPlan
import com.example.mymaser.finance.data.LoanTerms
import com.example.mymaser.finance.domain.HoldingAbout
import com.example.mymaser.finance.domain.LoanOutlook
import com.example.mymaser.finance.domain.LoanSchedule
import com.example.mymaser.finance.domain.Plans
import com.example.mymaser.finance.domain.TermsInput
import com.example.mymaser.finance.domain.Worth
import com.example.mymaser.finance.domain.WorthPoint
import com.example.mymaser.finance.domain.equalPayments
import com.example.mymaser.finance.domain.loanOutlook
import com.example.mymaser.finance.domain.minorToTyped
import com.example.mymaser.finance.domain.rateToTyped
import com.example.mymaser.finance.domain.savingOutlooks
import com.example.mymaser.finance.domain.typedToMinor
import com.example.mymaser.finance.statement.minorToAmount
import com.example.mymaser.gui.components.ControlRow
import com.example.mymaser.gui.components.LabelValueRow
import com.example.mymaser.gui.components.Note
import com.example.mymaser.gui.components.ScreenColumn
import com.example.mymaser.gui.components.SectionHeader
import com.example.mymaser.gui.components.SheetTitle
import com.example.mymaser.gui.components.SwitchRow
import com.example.mymaser.gui.components.isolated
import com.example.mymaser.gui.components.rememberToday
import com.example.mymaser.gui.components.surfaceCardColors
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews
import com.example.mymaser.gui.theme.tabular
import java.time.LocalDate
import kotlin.math.abs

internal class HoldingActions(
    val onSetBalance: (BalancePoint) -> Unit,
    val onDeleteBalance: (LocalDate) -> Unit,
    val onRemoveSchedule: () -> Unit,
    val onChange: (name: String, LoanTerms?, LoanDetails?) -> Unit,
    val onDescribe: (typed: HoldingAbout, others: Set<Long>) -> Unit,
    val onLink: (FundLink) -> Unit,
    val onDelete: () -> Unit
)

/** Something that's owned or owed: what it came to each time, and when a loan may end. */
@Composable
internal fun HoldingScreen(
    holding: Holding,
    worth: Worth,
    terms: LoanTerms?,
    schedule: LoanSchedule?,
    details: LoanDetails?,
    /** What else a document said of it. */
    more: List<DocumentDetail>,
    plans: Plans,
    actions: HoldingActions,
    /** Also those that only the bank tells of. */
    hasPayments: Boolean,
    onOpenPayments: () -> Unit
) {
    var isRemoving by rememberSaveable { mutableStateOf(false) }
    var isUpdating by rememberSaveable { mutableStateOf(false) }
    var isChanging by rememberSaveable { mutableStateOf(false) }
    var isDeleting by rememberSaveable { mutableStateOf(false) }
    var removed by rememberSaveable { mutableStateOf<LocalDate?>(null) }
    val today = rememberToday()
    val balance = abs(worth.latest.amount)
    val loan = remember(holding, worth, terms, schedule, details, today) {
        loanOutlook(holding, worth, terms, schedule, details, today)
            .takeIf { holding.kind.isOwed }
    }
    val isFollowed = loan?.hasSchedule == true
    ScreenColumn {
        SheetTitle(isolated(holding.name))
        Card(colors = surfaceCardColors(), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LabelValueRow(
                    stringResource(holding.kind.labelRes()),
                    formatMinor(balance, holding.currency),
                    MaterialTheme.typography.titleLarge.tabular
                )
                Note(stringResource(R.string.finance_as_of, worth.latest.day.shortLabel()))
                val goesOn = loan?.isNextDated == true
                if (goesOn) Note(stringResource(R.string.finance_schedule_followed))
                if (loan == null) SavingChanges(worth, today)
                Button(onClick = { isUpdating = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.finance_balance_update))
                }
            }
        }
        if (schedule != null && !isFollowed) {
            Finding(Icons.Outlined.Info, stringResource(R.string.finance_schedule_left))
        }
        loan?.let { LoanPart(it, hasPayments || it.hasPayments, onOpenPayments) }
        AboutCard(holding, plans, actions.onDescribe)
        FundDeposits(holding, plans, actions.onLink, onOpenPayments)
        DocumentDetails(more, holding.currency)
        SectionHeader(stringResource(R.string.finance_balances))
        Balances(worth, holding, onRemove = { removed = it })
        TextButton(onClick = { isChanging = true }, modifier = Modifier.fillMaxWidth()) {
            Text(
                stringResource(
                    if (holding.kind.hasTerms) {
                        R.string.finance_loan_edit
                    } else {
                        R.string.finance_rename
                    }
                )
            )
        }
        if (schedule != null) {
            TextButton(onClick = { isRemoving = true }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.finance_schedule_remove))
            }
        }
        TextButton(onClick = { isDeleting = true }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.delete))
        }
    }
    if (isUpdating) {
        BalanceDialog(
            holding,
            today,
            onSet = {
                isUpdating = false
                actions.onSetBalance(it)
            },
            onDismiss = { isUpdating = false }
        )
    }
    if (isChanging) {
        val hasLastDay = holding.kind.hasTerms && (!isFollowed || loan.stopsWith != null)
        ChangeDialog(
            holding,
            terms,
            details,
            today,
            // A schedule that goes on to the end knows better, and terms are of a month.
            hasTerms = hasLastDay && (!isFollowed || loan.isMonthly),
            hasLastDay = hasLastDay,
            // One that's linked by its schedule stays so with it.
            hasLinked = schedule?.plan?.isLinked != true,
            onChange = { name, changed, about ->
                isChanging = false
                actions.onChange(name, changed, about)
            },
            onDismiss = { isChanging = false }
        )
    }
    removed?.let { day ->
        MessageDialog(
            title = stringResource(R.string.finance_balance_delete_title, day.shortLabel()),
            text = stringResource(R.string.finance_balance_delete_text),
            confirm = stringResource(R.string.delete),
            onConfirm = {
                removed = null
                actions.onDeleteBalance(day)
            },
            onDismiss = { removed = null }
        )
    }
    if (isRemoving) {
        MessageDialog(
            title = stringResource(R.string.finance_schedule_remove_title),
            text = stringResource(R.string.finance_schedule_remove_text),
            confirm = stringResource(R.string.finance_schedule_remove_confirm),
            onConfirm = {
                isRemoving = false
                actions.onRemoveSchedule()
            },
            onDismiss = { isRemoving = false }
        )
    }
    if (isDeleting) {
        MessageDialog(
            title = stringResource(R.string.finance_delete_account_title, isolated(holding.name)),
            text = stringResource(R.string.finance_holding_delete_text),
            confirm = stringResource(R.string.delete),
            onConfirm = {
                isDeleting = false
                actions.onDelete()
            },
            onDismiss = { isDeleting = false }
        )
    }
}

/** Only these are paid back in payments that are known ahead. */
private val HoldingKind.hasTerms get() = this == HoldingKind.Loan || this == HoldingKind.Mortgage

/** What's ahead of a loan. */
@Composable
private fun LoanPart(loan: LoanOutlook, hasPayments: Boolean, onOpenPayments: () -> Unit) {
    LoanAhead(loan)
    if (loan.neverEnds) Note(stringResource(R.string.finance_loan_never))
    loan.stopsWith?.let {
        Note(
            stringResource(
                R.string.finance_schedule_stops,
                formatMinor(it, loan.holding.currency)
            )
        )
    }
    if (loan.hasGap) Note(stringResource(R.string.finance_schedule_gap))
    if (hasPayments) {
        AllPaymentsButton(stringResource(R.string.finance_payments_all), onOpenPayments)
    }
    if (loan.ahead.isEmpty()) return
    SectionHeader(stringResource(R.string.finance_loan_years))
    LoanYears(remember(loan) { loan.years() }, loan.holding.currency)
    if (!loan.isWhole) return
    SectionHeader(stringResource(R.string.finance_loan_more_title))
    PayingMore(loan)
}

/** How a fund or saving did, since the last balance and over a year. */
@Composable
private fun SavingChanges(worth: Worth, today: LocalDate) {
    val changes = remember(worth, today) {
        savingOutlooks(listOf(worth), today).firstOrNull()?.changes().orEmpty()
    }
    changes.forEach { Note(changeText(it, worth.currency)) }
}

/** Newest first, each with what changed since the one before. */
@Composable
private fun Balances(worth: Worth, holding: Holding, onRemove: (LocalDate) -> Unit) {
    // What the schedule says of each month would only repeat it.
    val points = worth.points.filterNot { it.isPlanned }.asReversed()
    Card(colors = surfaceCardColors(), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            points.forEachIndexed { index, point ->
                val amount = abs(point.amount)
                val change = points.getOrNull(index + 1)?.let { amount - abs(it.amount) }
                ControlRow(
                    title = formatMinor(amount, holding.currency),
                    subtitle = listOfNotNull(
                        point.day.shortLabel(),
                        change?.takeIf { it != 0L }?.let {
                            formatSignedCurrency(minorToAmount(abs(it)), it < 0, holding.currency)
                        }
                    ).joinToString(" · ")
                ) {
                    // Without any it would be gone from the net worth.
                    if (points.size > 1) {
                        IconButton(onClick = { onRemove(point.day) }) {
                            Icon(
                                Icons.Outlined.Delete,
                                stringResource(
                                    R.string.finance_balance_delete,
                                    point.day.shortLabel()
                                )
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BalanceDialog(
    holding: Holding,
    today: LocalDate,
    onSet: (BalancePoint) -> Unit,
    onDismiss: () -> Unit
) {
    var typed by rememberSaveable { mutableStateOf("") }
    var day by rememberSaveable { mutableStateOf(today) }
    val amount = typedToMinor(typed)
    FieldsDialog(
        title = stringResource(R.string.finance_balance_update),
        canSave = amount != null,
        onSave = { amount?.let { onSet(BalancePoint(holding.id, day, it)) } },
        onDismiss = onDismiss
    ) {
        BalanceFields(holding.kind, typed, { typed = it }, holding.currency, day, today) {
            day = it
        }
    }
}

@Composable
private fun ChangeDialog(
    holding: Holding,
    terms: LoanTerms?,
    details: LoanDetails?,
    today: LocalDate,
    hasTerms: Boolean,
    hasLastDay: Boolean,
    hasLinked: Boolean,
    onChange: (String, LoanTerms?, LoanDetails?) -> Unit,
    onDismiss: () -> Unit
) {
    var name by rememberSaveable { mutableStateOf(holding.name) }
    var payment by rememberSaveable {
        mutableStateOf(terms?.let { minorToTyped(it.payment) } ?: "")
    }
    var rate by rememberSaveable { mutableStateOf(terms?.let { rateToTyped(it.yearlyRate) } ?: "") }
    var borrowed by rememberSaveable {
        mutableStateOf(details?.borrowed?.let(::minorToTyped) ?: "")
    }
    var lastDay by rememberSaveable { mutableStateOf(details?.lastDay) }
    var nextRateDay by rememberSaveable { mutableStateOf(details?.nextRateDay) }
    var isLinked by rememberSaveable { mutableStateOf(details?.isLinked == true) }
    val input = TermsInput(payment, rate)
    val lent = typedToMinor(borrowed)
    FieldsDialog(
        title = isolated(holding.name),
        canSave = name.isNotBlank() && input.isValid && (borrowed.isBlank() || lent != null),
        onSave = {
            val about = LoanDetails(0, lent?.takeIf { it > 0 }, lastDay, nextRateDay, isLinked)
            onChange(name.trim(), input.terms, about.takeUnless { it.isEmpty })
        },
        onDismiss = onDismiss
    ) {
        NameField(name) { name = it }
        if (hasTerms) {
            TermsFields(payment, { payment = it }, rate, { rate = it }, holding.currency)
        }
        if (holding.kind.hasTerms) {
            DetailsFields(
                borrowed,
                { borrowed = it },
                lastDay,
                if (hasLastDay) { day -> lastDay = day } else null,
                nextRateDay,
                { nextRateDay = it },
                holding.currency,
                today
            )
            if (hasLinked) {
                SwitchRow(
                    title = stringResource(R.string.finance_loan_linked),
                    checked = isLinked,
                    onCheckedChange = { isLinked = it }
                )
            }
        }
    }
}

@Composable
internal fun NewHoldingDialog(
    currency: String,
    today: LocalDate,
    onAdd: (Holding, BalancePoint, LoanTerms?) -> Unit,
    onDismiss: () -> Unit,
    /** The first one is chosen. */
    kinds: List<HoldingKind> = HoldingKind.entries
) {
    var kind by rememberSaveable { mutableStateOf(kinds.first()) }
    var name by rememberSaveable { mutableStateOf("") }
    var typed by rememberSaveable { mutableStateOf("") }
    var unit by rememberSaveable { mutableStateOf(currency) }
    var day by rememberSaveable { mutableStateOf(today) }
    var payment by rememberSaveable { mutableStateOf("") }
    var rate by rememberSaveable { mutableStateOf("") }
    val amount = typedToMinor(typed)
    // What was typed for a loan isn't of what it was changed to.
    val input = if (kind.hasTerms) TermsInput(payment, rate) else TermsInput("", "")
    FieldsDialog(
        title = stringResource(R.string.finance_holding_add),
        canSave = name.isNotBlank() && amount != null && input.isValid,
        onSave = {
            amount?.let {
                onAdd(
                    Holding(kind = kind, name = name.trim(), currency = unit),
                    BalancePoint(holdingId = 0, day = day, amount = it),
                    input.terms
                )
            }
        },
        onDismiss = onDismiss
    ) {
        KindChoice(kinds, kind) { kind = it }
        NameField(name) { name = it }
        BalanceFields(kind, typed, { typed = it }, unit, day, today, onCurrency = { unit = it }) {
            day = it
        }
        if (kind.hasTerms) TermsFields(payment, { payment = it }, rate, { rate = it }, unit)
    }
}

@Composable
private fun KindChoice(
    all: List<HoldingKind>,
    chosen: HoldingKind,
    onChoose: (HoldingKind) -> Unit
) {
    val [owed, owned] = all.partition { it.isOwed }
    listOf(R.string.finance_owned to owned, R.string.finance_owed to owed)
        .filter { it.second.isNotEmpty() }.forEach { [title, kinds] ->
            Text(stringResource(title), style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                kinds.forEach { kind ->
                    FilterChip(
                        selected = kind == chosen,
                        onClick = { onChoose(kind) },
                        label = { Text(stringResource(kind.labelRes())) }
                    )
                }
            }
        }
}

@ScreenPreviews
@Composable
private fun HoldingPreview() {
    val loan = sampleWorth.last()
    MaserPreview {
        HoldingScreen(
            loan.holding ?: return@MaserPreview,
            loan,
            LoanTerms(2, 95_000, 4_250),
            null,
            LoanDetails(2, borrowed = 6_000_000),
            emptyList(),
            Plans(worth = listOf(loan)),
            HoldingActions({}, {}, {}, { _, _, _ -> }, { _, _ -> }, {}, {}),
            false,
            {}
        )
    }
}

/** Two years, of which the first month was paid. */
internal val sampleSchedule = LoanSchedule(
    LoanPlan(2, 4_500_000, isCalculated = true, isLinked = false),
    equalPayments(4_500_000, 24, 4_250, LocalDate.of(2026, 12, 1)).orEmpty()
)

@Composable
private fun ScheduledSample(balance: Long) {
    val loan = sampleWorth.last()
    MaserPreview {
        HoldingScreen(
            loan.holding ?: return@MaserPreview,
            loan.copy(points = listOf(WorthPoint(LocalDate.of(2026, 12, 1), -balance))),
            null,
            sampleSchedule,
            null,
            emptyList(),
            Plans(worth = listOf(loan)),
            HoldingActions({}, {}, {}, { _, _, _ -> }, { _, _ -> }, {}, {}),
            false,
            {}
        )
    }
}

@ScreenPreviews
@Composable
private fun ScheduledLoanPreview() =
    ScheduledSample(sampleSchedule.balanceOn(LocalDate.of(2026, 12, 1)))

@ScreenPreviews
@Composable
private fun LeftScheduleLoanPreview() = ScheduledSample(5_000_000)

@ScreenPreviews
@Composable
private fun NewHoldingPreview() {
    MaserPreview { NewHoldingDialog("ILS", LocalDate.of(2026, 12, 1), { _, _, _ -> }, {}) }
}
