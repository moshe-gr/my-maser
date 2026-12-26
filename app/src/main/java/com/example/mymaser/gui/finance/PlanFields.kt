package com.example.mymaser.gui.finance

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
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
import com.example.mymaser.currency.SupportedCurrency
import com.example.mymaser.finance.domain.isAmountTyping
import com.example.mymaser.finance.domain.typedToMinor
import com.example.mymaser.gui.components.ControlRow
import com.example.mymaser.gui.components.CurrencyPicker
import com.example.mymaser.gui.components.DayPicker
import java.time.LocalDate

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
    problem: String? = null
) {
    val amount = typedToMinor(text)
    val isUnclear = amount == null && text.isNotEmpty()
    OutlinedTextField(
        value = text,
        onValueChange = { if (isAmountTyping(it)) onChange(it) },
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
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
internal fun NameField(value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(stringResource(R.string.name_label)) },
        singleLine = true,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.fillMaxWidth()
    )
}

/** A day with a button to change it, no later than [until] and no earlier than [from]. */
@Composable
internal fun DayRow(
    day: LocalDate?,
    title: String,
    from: LocalDate,
    until: LocalDate,
    onPick: (LocalDate) -> Unit
) {
    var isPicking by rememberSaveable { mutableStateOf(false) }
    ControlRow(title = title, subtitle = day?.shortLabel()) {
        TextButton(onClick = { isPicking = true }) {
            Text(
                stringResource(if (day == null) R.string.finance_choose else R.string.finance_edit)
            )
        }
    }
    if (isPicking) {
        DayPicker(
            day,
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
