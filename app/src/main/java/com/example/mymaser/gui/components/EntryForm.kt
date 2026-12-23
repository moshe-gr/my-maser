package com.example.mymaser.gui.components

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.History
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.mymaser.R
import com.example.mymaser.ai.QuickNote
import com.example.mymaser.gui.LocalDisplayCurrency
import com.example.mymaser.gui.formatCurrency
import com.example.mymaser.gui.theme.MaserMotion
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews
import com.example.mymaser.history.AmountSuggestion
import com.example.mymaser.history.EntryWarning
import com.example.mymaser.history.History
import com.example.mymaser.history.NewEntry
import com.example.mymaser.history.Prefill
import com.example.mymaser.history.formatAmountInput
import com.example.mymaser.history.maserDelta
import com.example.mymaser.history.matchSuggestions
import com.example.mymaser.history.sanitizeAmountInput
import com.example.mymaser.settings.DEFAULT_MASER_PERCENTAGE

private const val MAX_SUGGESTIONS = 5

/**
 * The typed amount, its currency and the note they came from, held outside the form so they outlive
 * a change of entry type.
 */
@Stable
class AmountInput(
    text: String = "",
    currency: String? = null,
    autoFilled: String? = null,
    note: QuickNote? = null
) {
    var text by mutableStateOf(text)

    /** Null for the display currency. */
    var currency by mutableStateOf(currency)

    /** The amount last suggested for a name, replaced freely unless the user changed it. */
    var autoFilled by mutableStateOf(autoFilled)

    /** The quick-add note the form was filled in from, to learn its wording once it's saved. */
    var note by mutableStateOf(note)

    fun clear() {
        set("", null)
        note = null
    }

    fun set(text: String, currency: String?) {
        this.text = text
        this.currency = currency
        autoFilled = text
    }

    companion object {
        val Saver = listSaver<AmountInput, Any?>(
            save = { listOf(it.text, it.currency, it.autoFilled) + it.note.toSaved() },
            restore = { saved ->
                AmountInput(
                    text = saved[0] as String,
                    currency = saved[1] as String?,
                    autoFilled = saved[2] as String?,
                    note = noteFrom(saved.drop(3))
                )
            }
        )
    }
}

/** Of what the app makes of the note by itself, only what learning its wording needs. */
private fun QuickNote?.toSaved(): List<Any?> = if (this == null) {
    emptyList()
} else {
    listOf(template, amount, currency, namesCurrency, readAs?.name, readAs?.isDonation)
}

private fun noteFrom(saved: List<Any?>): QuickNote? = if (saved.isEmpty()) {
    null
} else {
    QuickNote(
        template = saved[0] as String,
        amount = saved[1] as Float,
        currency = saved[2] as String?,
        namesCurrency = saved[3] as Boolean,
        readAs = (saved[4] as String?)?.let { Prefill(it, null, null, saved[5] as Boolean) }
    )
}

@Composable
fun rememberAmountInput(): AmountInput =
    rememberSaveable(saver = AmountInput.Saver) { AmountInput() }

@Composable
fun EntryForm(
    isDonation: Boolean,
    names: List<String>,
    lastEntry: History?,
    onSuggestionPicked: (String) -> AmountSuggestion?,
    onSave: (NewEntry) -> Unit,
    amountInput: AmountInput = rememberAmountInput(),
    maserPercentage: Float = DEFAULT_MASER_PERCENTAGE,
    taxCreditFor: (String) -> Boolean = { false },
    prefill: Prefill? = null,
    onPrefillConsumed: () -> Unit = {},
    onCheck: (NewEntry) -> EntryWarning? = { null },
    header: @Composable () -> Unit = {}
) {
    val displayCurrency = LocalDisplayCurrency.current
    var warning by remember { mutableStateOf<EntryWarning?>(null) }
    var name by rememberSaveable { mutableStateOf("") }
    var isTaxOnly by rememberSaveable { mutableStateOf(false) }
    var taxCredit by rememberSaveable { mutableStateOf(false) }
    var taxCreditChosen by rememberSaveable { mutableStateOf(false) }
    var chosenRate by rememberSaveable { mutableStateOf<Float?>(null) }
    var menuOpen by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current

    val currency = amountInput.currency ?: displayCurrency
    val rate = chosenRate ?: maserPercentage
    val amount = amountInput.text.toFloatOrNull() ?: 0F
    val canSave = amount > 0F && name.isNotBlank()
    val suggestions = remember(names, name) { matchSuggestions(names, name, MAX_SUGGESTIONS) }

    fun followName(newName: String) {
        if (isDonation && !taxCreditChosen) taxCredit = isTaxOnly || taxCreditFor(newName)
    }

    fun pick(suggestion: String) {
        name = suggestion
        followName(suggestion)
        menuOpen = false
        focusManager.moveFocus(FocusDirection.Down)
        val amountIsOurs = amountInput.text.isEmpty() || amountInput.text == amountInput.autoFilled
        if (amountIsOurs) {
            val suggested = onSuggestionPicked(suggestion)?.takeIf { it.amount > 0F }
            amountInput.set(
                text = suggested?.amount?.let(::formatAmountInput).orEmpty(),
                currency = suggested?.currency ?: amountInput.currency
            )
        }
    }

    LaunchedEffect(prefill) {
        if (prefill == null || prefill.isDonation != isDonation) return@LaunchedEffect
        name = prefill.name
        amountInput.set(
            text = prefill.amount?.takeIf { it > 0F }?.let(::formatAmountInput).orEmpty(),
            currency = prefill.currency
        )
        isTaxOnly = prefill.isTaxOnly
        taxCredit = prefill.taxCredit || (isDonation && taxCreditFor(prefill.name))
        taxCreditChosen = false
        chosenRate = null
        menuOpen = false
        amountInput.note = prefill.note
        onPrefillConsumed()
    }

    fun newEntry() = NewEntry(
        name = name.trim(),
        amount = amount,
        currency = currency,
        isDonation = isDonation,
        isTaxOnly = isDonation && isTaxOnly,
        taxCredit = isDonation && taxCredit,
        rate = chosenRate.takeIf { !isDonation },
        typedAs = amountInput.note
    )

    fun save() {
        focusManager.clearFocus()
        onSave(newEntry())
        name = ""
        amountInput.clear()
        isTaxOnly = false
        taxCredit = false
        taxCreditChosen = false
        chosenRate = null
    }

    fun submit() {
        if (!canSave) return
        warning = onCheck(newEntry())
        if (warning == null) save()
    }

    warning?.let { current ->
        EntryWarningDialog(
            warning = current,
            name = name.trim(),
            amount = formatCurrency(amount.toDouble(), currencyCode = currency),
            onSaveAnyway = {
                warning = null
                save()
            },
            onFix = { warning = null }
        )
    }

    ScreenColumn(
        modifier = Modifier.pointerInput(Unit) {
            detectTapGestures(onTap = { focusManager.clearFocus() })
        }
    ) {
        header()
        ExposedDropdownMenuBox(
            expanded = menuOpen && suggestions.isNotEmpty(),
            onExpandedChange = { menuOpen = it }
        ) {
            OutlinedTextField(
                value = name,
                onValueChange = {
                    name = it
                    followName(it)
                    menuOpen = true
                },
                label = {
                    Text(
                        stringResource(
                            if (isDonation) R.string.donate_to else R.string.source_of_income
                        )
                    )
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryEditable)
                    .onFocusChanged { menuOpen = it.isFocused },
                singleLine = true,
                shape = MaterialTheme.shapes.small,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                keyboardActions = KeyboardActions(onNext = {
                    menuOpen = false
                    focusManager.moveFocus(FocusDirection.Down)
                })
            )
            ExposedDropdownMenu(
                expanded = menuOpen && suggestions.isNotEmpty(),
                onDismissRequest = { menuOpen = false }
            ) {
                suggestions.forEach { suggestion ->
                    DropdownMenuItem(
                        text = {
                            Text(suggestion, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        },
                        contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding,
                        onClick = { pick(suggestion) }
                    )
                }
            }
        }

        OutlinedTextField(
            value = amountInput.text,
            onValueChange = { input -> sanitizeAmountInput(input)?.let { amountInput.text = it } },
            label = {
                Text(
                    stringResource(if (isDonation) R.string.type_donation else R.string.type_income)
                )
            },
            supportingText = when {
                !isDonation && amount > 0F -> {
                    {
                        Text(
                            stringResource(
                                R.string.adds_to_maser,
                                formatCurrency(
                                    maserDelta(amount, false, rate).toDouble(),
                                    currencyCode = currency
                                )
                            )
                        )
                    }
                }

                isDonation && isTaxOnly -> {
                    { Text(stringResource(R.string.tax_only_hint)) }
                }

                else -> null
            },
            trailingIcon = {
                CurrencyPicker(selected = currency, onSelect = { amountInput.currency = it })
            },
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize(MaserMotion.contentSize),
            singleLine = true,
            shape = MaterialTheme.shapes.small,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Decimal,
                imeAction = ImeAction.Done
            ),
            keyboardActions = KeyboardActions(onDone = {
                focusManager.clearFocus()
                submit()
            })
        )

        if (!isDonation) {
            IncomeRateSelector(
                rate = rate,
                usualRate = maserPercentage,
                onChange = { chosenRate = it }
            )
        }

        if (isDonation) {
            DonationTypeSelector(
                isTaxOnly = isTaxOnly,
                onChange = {
                    isTaxOnly = it
                    if (it) taxCredit = true else followName(name)
                }
            )
            TaxCreditSwitch(
                checked = taxCredit,
                onChange = {
                    taxCredit = it
                    taxCreditChosen = true
                }
            )
        }

        Button(
            onClick = ::submit,
            enabled = canSave,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp),
            shape = MaterialTheme.shapes.small
        ) {
            Text(stringResource(R.string.save))
        }

        LastEntryRow(isDonation, lastEntry)
    }
}

@Composable
private fun LastEntryRow(isDonation: Boolean, lastEntry: History?) {
    val details = lastEntry?.let {
        stringResource(
            R.string.last_income_donation_info,
            it.name,
            formatCurrency(it.amount.toDouble(), currencyCode = it.currency)
        )
    } ?: stringResource(R.string.no_information_yet)

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = MaterialTheme.shapes.small
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Outlined.History,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(12.dp))
            Text(
                text = stringResource(
                    if (isDonation) R.string.last_donation_info else R.string.last_income_info,
                    details
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@ScreenPreviews
@Composable
private fun IncomeFormPreview() {
    MaserPreview {
        EntryForm(
            isDonation = false,
            names = emptyList(),
            lastEntry = History(name = "Salary", amount = 12000F),
            onSuggestionPicked = { null },
            onSave = {}
        )
    }
}

@ScreenPreviews
@Composable
private fun DonationFormPreview() {
    MaserPreview {
        EntryForm(
            isDonation = true,
            names = emptyList(),
            lastEntry = null,
            onSuggestionPicked = { null },
            onSave = {}
        )
    }
}
