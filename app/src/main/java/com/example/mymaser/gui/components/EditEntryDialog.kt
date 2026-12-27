package com.example.mymaser.gui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.mymaser.R
import com.example.mymaser.core.formatAmountInput
import com.example.mymaser.core.isUsableAmount
import com.example.mymaser.core.sanitizeAmountInput
import com.example.mymaser.currency.SupportedCurrency
import com.example.mymaser.currency.formatCurrency
import com.example.mymaser.history.EntryEdit
import com.example.mymaser.history.History
import com.example.mymaser.history.followUpDay
import com.example.mymaser.history.maserDelta

@Composable
fun EditEntryDialog(
    entry: History,
    usualRate: Float,
    onConfirm: (EntryEdit) -> Unit,
    onDismiss: () -> Unit
) {
    var name by rememberSaveable(entry.id) { mutableStateOf(entry.name) }
    var amountText by rememberSaveable(entry.id) {
        mutableStateOf(formatAmountInput(entry.amount))
    }
    var isTaxOnly by rememberSaveable(entry.id) { mutableStateOf(entry.isTaxOnly) }
    var taxCredit by rememberSaveable(entry.id) { mutableStateOf(entry.taxCredit) }
    var rate by rememberSaveable(entry.id) { mutableFloatStateOf(entry.maserPercentage) }
    var receipt by rememberSaveable(entry.id) { mutableStateOf(entry.receipt) }
    var note by rememberSaveable(entry.id) { mutableStateOf(entry.note) }
    var followUp by rememberSaveable(entry.id) { mutableStateOf(entry.followUp) }
    var remindOn by rememberSaveable(entry.id) { mutableStateOf(entry.followUpDay) }
    val amount = amountText.toDoubleOrNull() ?: 0.0
    val isValid = isUsableAmount(amount) && name.isNotBlank()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.edit_entry_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.name_label)) },
                    singleLine = true,
                    shape = MaterialTheme.shapes.small
                )
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { input ->
                        sanitizeAmountInput(input)?.let { amountText = it }
                    },
                    label = { Text(stringResource(R.string.amount)) },
                    suffix = { Text(SupportedCurrency.symbolFor(entry.currency)) },
                    singleLine = true,
                    shape = MaterialTheme.shapes.small,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    supportingText = if (entry.isDonation || amount <= 0) {
                        null
                    } else {
                        {
                            Text(
                                stringResource(
                                    R.string.adds_to_maser,
                                    formatCurrency(
                                        maserDelta(amount, false, rate),
                                        currencyCode = entry.currency
                                    )
                                )
                            )
                        }
                    }
                )
                if (!entry.isDonation) {
                    IncomeRateSelector(rate = rate, usualRate = usualRate, onChange = { rate = it })
                }
                if (entry.isDonation) {
                    DonationTypeSelector(
                        isTaxOnly = isTaxOnly,
                        onChange = {
                            isTaxOnly = it
                            if (it) taxCredit = true
                        }
                    )
                    TaxCreditSwitch(checked = taxCredit, onChange = { taxCredit = it })
                    OutlinedTextField(
                        value = receipt,
                        onValueChange = { receipt = it },
                        label = { Text(stringResource(R.string.receipt_number)) },
                        singleLine = true,
                        shape = MaterialTheme.shapes.small
                    )
                }
                NoteField(note, onChange = { note = it }, Modifier.fillMaxWidth())
                FollowUpSwitch(followUp, onChange = { followUp = it })
                if (followUp) ReminderDayRow(remindOn, onChange = { remindOn = it })
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onConfirm(
                        EntryEdit(
                            name = name.trim(),
                            amount = amount,
                            isTaxOnly = isTaxOnly,
                            taxCredit = taxCredit,
                            rate = rate,
                            receipt = receipt,
                            note = note,
                            followUp = followUp,
                            remindOn = remindOn.takeIf { followUp }
                        )
                    )
                },
                enabled = isValid
            ) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        }
    )
}
