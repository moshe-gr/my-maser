package com.example.mymaser.gui.finance

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.mymaser.R
import com.example.mymaser.finance.data.BalancePoint
import com.example.mymaser.finance.data.Holding
import com.example.mymaser.finance.data.HoldingKind
import com.example.mymaser.finance.data.LoanTerms
import com.example.mymaser.finance.domain.LoanForecast
import com.example.mymaser.finance.domain.TermsInput
import com.example.mymaser.finance.domain.Worth
import com.example.mymaser.finance.domain.forecastLoan
import com.example.mymaser.finance.domain.minorToTyped
import com.example.mymaser.finance.domain.rateToTyped
import com.example.mymaser.finance.domain.typedToMinor
import com.example.mymaser.finance.domain.typedToRate
import com.example.mymaser.finance.statement.minorToAmount
import com.example.mymaser.gui.components.ControlRow
import com.example.mymaser.gui.components.LabelValueRow
import com.example.mymaser.gui.components.Note
import com.example.mymaser.gui.components.ScreenColumn
import com.example.mymaser.gui.components.SectionHeader
import com.example.mymaser.gui.components.SheetTitle
import com.example.mymaser.gui.components.isolated
import com.example.mymaser.gui.components.monthYearLabel
import com.example.mymaser.gui.components.rememberToday
import com.example.mymaser.gui.components.surfaceCardColors
import com.example.mymaser.gui.formatPercent
import com.example.mymaser.gui.formatSignedCurrency
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews
import com.example.mymaser.gui.theme.tabular
import java.time.LocalDate
import kotlin.math.abs

internal class HoldingActions(
    val onSetBalance: (BalancePoint) -> Unit,
    val onDeleteBalance: (LocalDate) -> Unit,
    val onChange: (name: String, LoanTerms?) -> Unit,
    val onDelete: () -> Unit
)

/** Something the user typed in: what it came to each time, and when a loan may end. */
@Composable
internal fun HoldingScreen(
    holding: Holding,
    worth: Worth,
    terms: LoanTerms?,
    actions: HoldingActions
) {
    var isUpdating by rememberSaveable { mutableStateOf(false) }
    var isChanging by rememberSaveable { mutableStateOf(false) }
    var isDeleting by rememberSaveable { mutableStateOf(false) }
    var removed by rememberSaveable { mutableStateOf<LocalDate?>(null) }
    val today = rememberToday()
    val balance = abs(worth.latest.amount)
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
                Button(onClick = { isUpdating = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.finance_balance_update))
                }
            }
        }
        if (terms != null && balance > 0) Payback(holding, balance, worth.latest.day, terms)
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
        ChangeDialog(
            holding,
            terms,
            onChange = { name, changed ->
                isChanging = false
                actions.onChange(name, changed)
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

@Composable
private fun Payback(holding: Holding, balance: Long, day: LocalDate, terms: LoanTerms) {
    val forecast = remember(balance, day, terms) { forecastLoan(balance, day, terms) }
    Card(colors = surfaceCardColors(), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val style = MaterialTheme.typography.titleMedium.tabular
            LabelValueRow(
                stringResource(R.string.finance_loan_payment),
                formatMinor(terms.payment, holding.currency),
                style
            )
            LabelValueRow(
                stringResource(R.string.finance_loan_rate),
                formatPercent(terms.yearlyRate / RATE_PARTS, maxFractionDigits = 3),
                style
            )
            when (forecast) {
                is LoanForecast.Ends -> {
                    LabelValueRow(
                        stringResource(R.string.finance_loan_ends),
                        forecast.month.monthYearLabel(),
                        style
                    )
                    LabelValueRow(
                        stringResource(R.string.finance_loan_interest),
                        formatMinor(forecast.interest, holding.currency),
                        style
                    )
                    Note(stringResource(R.string.finance_loan_estimate))
                }

                LoanForecast.Never -> Note(stringResource(R.string.finance_loan_never))
            }
        }
    }
}

/** Thousandths of a percent in the whole. */
private const val RATE_PARTS = 100_000.0

/** Newest first, each with what changed since the one before. */
@Composable
private fun Balances(worth: Worth, holding: Holding, onRemove: (LocalDate) -> Unit) {
    val points = worth.points.asReversed()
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
private fun BalanceFields(
    kind: HoldingKind,
    typed: String,
    onType: (String) -> Unit,
    currency: String,
    day: LocalDate,
    today: LocalDate,
    onCurrency: ((String) -> Unit)? = null,
    onDay: (LocalDate) -> Unit
) {
    MoneyField(
        typed,
        onType,
        stringResource(
            if (kind.isOwed) R.string.finance_balance_owed else R.string.finance_balance_owned
        ),
        currency,
        onCurrency
    )
    DayRow(
        day,
        stringResource(R.string.finance_balance_day),
        from = FIRST_DAY,
        until = today,
        onPick = onDay
    )
}

/** Before anything the date picker shows. */
private val FIRST_DAY = LocalDate.of(1900, 1, 1)

@Composable
private fun TermsFields(
    payment: String,
    onPayment: (String) -> Unit,
    rate: String,
    onRate: (String) -> Unit,
    currency: String
) {
    val input = TermsInput(payment, rate)
    Note(stringResource(R.string.finance_loan_terms_hint))
    MoneyField(
        payment,
        onPayment,
        stringResource(R.string.finance_loan_payment),
        currency,
        problem = if (input.needsPayment) {
            stringResource(R.string.finance_loan_payment_missing)
        } else {
            null
        }
    )
    OutlinedTextField(
        value = rate,
        onValueChange = { if (it.isEmpty() || typedToRate(it) != null) onRate(it) },
        label = { Text(stringResource(R.string.finance_loan_rate)) },
        suffix = { Text("%") },
        supportingText = {
            Text(if (input.needsRate) stringResource(R.string.finance_loan_rate_missing) else "")
        },
        isError = input.needsRate,
        singleLine = true,
        shape = MaterialTheme.shapes.small,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun ChangeDialog(
    holding: Holding,
    terms: LoanTerms?,
    onChange: (String, LoanTerms?) -> Unit,
    onDismiss: () -> Unit
) {
    var name by rememberSaveable { mutableStateOf(holding.name) }
    var payment by rememberSaveable {
        mutableStateOf(terms?.let { minorToTyped(it.payment) } ?: "")
    }
    var rate by rememberSaveable { mutableStateOf(terms?.let { rateToTyped(it.yearlyRate) } ?: "") }
    val input = TermsInput(payment, rate)
    FieldsDialog(
        title = isolated(holding.name),
        canSave = name.isNotBlank() && input.isValid,
        onSave = { onChange(name.trim(), input.terms) },
        onDismiss = onDismiss
    ) {
        NameField(name) { name = it }
        if (holding.kind.hasTerms) {
            TermsFields(payment, { payment = it }, rate, { rate = it }, holding.currency)
        }
    }
}

@Composable
internal fun NewHoldingDialog(
    currency: String,
    today: LocalDate,
    onAdd: (Holding, BalancePoint, LoanTerms?) -> Unit,
    onDismiss: () -> Unit
) {
    var kind by rememberSaveable { mutableStateOf(HoldingKind.Savings) }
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
        KindChoice(kind) { kind = it }
        NameField(name) { name = it }
        BalanceFields(kind, typed, { typed = it }, unit, day, today, onCurrency = { unit = it }) {
            day = it
        }
        if (kind.hasTerms) TermsFields(payment, { payment = it }, rate, { rate = it }, unit)
    }
}

@Composable
private fun KindChoice(chosen: HoldingKind, onChoose: (HoldingKind) -> Unit) {
    val [owed, owned] = HoldingKind.entries.partition { it.isOwed }
    listOf(R.string.finance_owned to owned, R.string.finance_owed to owed)
        .forEach { [title, kinds] ->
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
            HoldingActions({}, {}, { _, _ -> }, {})
        )
    }
}

@ScreenPreviews
@Composable
private fun NewHoldingPreview() {
    MaserPreview { NewHoldingDialog("ILS", LocalDate.of(2026, 12, 1), { _, _, _ -> }, {}) }
}
