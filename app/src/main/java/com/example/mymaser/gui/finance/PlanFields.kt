package com.example.mymaser.gui.finance

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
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
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.mymaser.R
import com.example.mymaser.currency.SupportedCurrency
import com.example.mymaser.finance.data.HoldingKind
import com.example.mymaser.finance.domain.TermsInput
import com.example.mymaser.finance.domain.isAmountTyping
import com.example.mymaser.finance.domain.typedToMinor
import com.example.mymaser.finance.domain.typedToRate
import com.example.mymaser.gui.components.ControlRow
import com.example.mymaser.gui.components.CurrencyPicker
import com.example.mymaser.gui.components.DayPicker
import com.example.mymaser.gui.components.Note
import java.time.LocalDate

/** Before anything the date picker shows. */
internal val FIRST_DAY: LocalDate = LocalDate.of(1900, 1, 1)

/**
 * An amount, with how it's read under it, as a digit too many is hard to see in a long one, or the
 * [problem] with it. The currency can be changed only with [onCurrency].
 */
@Composable
internal fun MoneyField(
    text: String,
    onChange: (String) -> Unit,
    label: String,
    currency: String,
    onCurrency: ((String) -> Unit)? = null,
    problem: String? = null,
    canBeMinus: Boolean = false
) {
    val amount = typedToMinor(text)
    val isUnclear = amount == null && text.isNotEmpty()
    OutlinedTextField(
        value = text,
        onValueChange = {
            if (isAmountTyping(if (canBeMinus) it.removePrefix("-") else it)) onChange(it)
        },
        label = { Text(label) },
        suffix = if (onCurrency == null) {
            { Text(SupportedCurrency.symbolFor(currency)) }
        } else {
            null
        },
        trailingIcon = onCurrency?.let { { CurrencyPicker(currency, it) } },
        supportingText = {
            Text(
                when {
                    isUnclear -> stringResource(R.string.finance_amount_unclear)
                    problem != null -> problem
                    amount != null -> formatMinor(amount, currency)
                    else -> ""
                }
            )
        },
        isError = isUnclear || problem != null,
        singleLine = true,
        shape = MaterialTheme.shapes.small,
        textStyle = if (canBeMinus) signedStyle() else LocalTextStyle.current,
        keyboardOptions = KeyboardOptions(
            // Some keyboards have no minus among the digits.
            keyboardType = if (canBeMinus) KeyboardType.Text else KeyboardType.Decimal
        ),
        modifier = Modifier.fillMaxWidth()
    )
}

/** Keeps a minus before its number in Hebrew too, on the side of the field it's always on. */
@Composable
private fun signedStyle() = LocalTextStyle.current.copy(
    textDirection = TextDirection.Ltr,
    textAlign = if (LocalLayoutDirection.current == LayoutDirection.Rtl) {
        TextAlign.Right
    } else {
        TextAlign.Left
    }
)

@Composable
internal fun NameField(value: String, supporting: String? = null, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(stringResource(R.string.name_label)) },
        supportingText = supporting?.let { { Text(it) } },
        singleLine = true,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.fillMaxWidth()
    )
}

/**
 * A day with a button to change it, no later than [until] and no earlier than [from]. The calendar
 * opens at [start] while there's none.
 */
@Composable
internal fun DayRow(
    day: LocalDate?,
    title: String,
    from: LocalDate,
    until: LocalDate,
    start: LocalDate = from,
    /** For one that may stay empty. */
    onClear: (() -> Unit)? = null,
    onPick: (LocalDate) -> Unit
) {
    var isPicking by rememberSaveable { mutableStateOf(false) }
    ControlRow(title = title, subtitle = day?.shortLabel()) {
        if (day != null && onClear != null) {
            IconButton(onClick = onClear) {
                Icon(Icons.Outlined.Close, stringResource(R.string.finance_day_clear, title))
            }
        }
        TextButton(onClick = { isPicking = true }) {
            Text(
                stringResource(if (day == null) R.string.finance_choose else R.string.finance_edit)
            )
        }
    }
    if (isPicking) {
        DayPicker(
            day ?: start,
            from,
            until,
            onPick = {
                isPicking = false
                onPick(it)
            },
            onDismiss = { isPicking = false }
        )
    }
}

@Composable
internal fun BalanceFields(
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

@Composable
internal fun TermsFields(
    payment: String,
    onPayment: (String) -> Unit,
    rate: String,
    onRate: (String) -> Unit,
    currency: String,
    /** Whether one is marked as missing when only the other is there. */
    areBothNeeded: Boolean = true
) {
    val input = TermsInput(payment, rate)
    Note(stringResource(R.string.finance_loan_terms_hint))
    MoneyField(
        payment,
        onPayment,
        stringResource(R.string.finance_loan_payment),
        currency,
        problem = if (areBothNeeded && input.needsPayment) {
            stringResource(R.string.finance_loan_payment_missing)
        } else {
            null
        }
    )
    RateField(
        rate,
        onRate,
        problem = if (areBothNeeded && input.needsRate) {
            stringResource(R.string.finance_loan_rate_missing)
        } else {
            null
        }
    )
}

/** A yearly interest in percent. */
@Composable
internal fun RateField(rate: String, onRate: (String) -> Unit, problem: String? = null) {
    OutlinedTextField(
        value = rate,
        onValueChange = { if (it.isEmpty() || typedToRate(it) != null) onRate(it) },
        label = { Text(stringResource(R.string.finance_loan_rate)) },
        suffix = { Text("%") },
        supportingText = { Text(problem.orEmpty()) },
        isError = problem != null,
        singleLine = true,
        shape = MaterialTheme.shapes.small,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier.fillMaxWidth()
    )
}

/**
 * A few fields with Save under them, and [onDelete] for what's there already. [onSave] has to close
 * it, and runs only once: a second tap may come before it's gone, and would add the same again.
 */
@Composable
internal fun FieldsDialog(
    title: String,
    canSave: Boolean,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
    onDelete: (() -> Unit)? = null,
    fields: @Composable ColumnScope.() -> Unit
) {
    var isSaved by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                fields()
                onDelete?.let {
                    TextButton(onClick = it) { Text(stringResource(R.string.delete)) }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (!isSaved) {
                        isSaved = true
                        onSave()
                    }
                },
                enabled = canSave
            ) { Text(stringResource(R.string.save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        }
    )
}
