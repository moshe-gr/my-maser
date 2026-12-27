package com.example.mymaser.gui.components

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.History
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.mymaser.R
import com.example.mymaser.core.formatAmountInput
import com.example.mymaser.core.isUsableAmount
import com.example.mymaser.core.sanitizeAmountInput
import com.example.mymaser.core.toExact
import com.example.mymaser.currency.formatCurrency
import com.example.mymaser.gui.LocalDisplayCurrency
import com.example.mymaser.gui.theme.MaserMotion
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews
import com.example.mymaser.gui.theme.tabular
import com.example.mymaser.history.AmountSuggestion
import com.example.mymaser.history.EntryWarning
import com.example.mymaser.history.History
import com.example.mymaser.history.NewEntry
import com.example.mymaser.history.Prefill
import com.example.mymaser.history.QuickNote
import com.example.mymaser.history.maserDelta
import com.example.mymaser.history.matchSuggestions
import com.example.mymaser.history.nameKey
import com.example.mymaser.preferences.DEFAULT_MASER_PERCENTAGE

private const val MAX_SUGGESTIONS = 5

/** The likeliest names, offered before anything is typed. */
private const val MAX_QUICK_NAMES = 6

/** Below this, as in landscape or over the keyboard, a pinned Save would leave no room to type. */
private val MIN_HEIGHT_TO_PIN_SAVE = 280.dp

/**
 * The typed amount, its currency and the note they came from, held outside the form so they outlive
 * a change of entry type.
 */
@Stable
class AmountInput(
    text: String = "",
    currency: String? = null,
    autoFilled: String? = null,
    note: QuickNote? = null,
    currencyChosen: Boolean = false,
    filledFor: String? = null
) {
    var text by mutableStateOf(text)

    /** Null for the display currency. */
    var currency by mutableStateOf(currency)
        private set

    /** The amount last suggested for a name, replaced freely unless the user changed it. */
    var autoFilled by mutableStateOf(autoFilled)

    /** The quick-add note the form was filled in from, to learn its wording once it's saved. */
    var note by mutableStateOf(note)

    /** Whether the user said the currency, rather than it coming with a name. */
    private var currencyChosen by mutableStateOf(currencyChosen)

    /** Whose amount and currency these are; the form's name may have been edited since. */
    private var filledFor by mutableStateOf(filledFor)

    fun clear() {
        set("", null)
        filledFor = null
        note = null
    }

    fun choose(currency: String) {
        this.currency = currency
        currencyChosen = true
    }

    /** Starts over from [prefill]; an amount the user stated counts as typed. */
    fun fill(prefill: Prefill) {
        set(
            text = prefill.amount?.takeIf { it > 0 }?.let(::formatAmountInput).orEmpty(),
            currency = prefill.currency
        )
        if (prefill.isStated) autoFilled = null
        currencyChosen = prefill.isCurrencyStated
        filledFor = sourceOf(prefill.name, prefill.isDonation)
        note = prefill.note
    }

    /**
     * Takes over what's [usual] for [name], just picked, but never replaces what the user typed or
     * chose. The amount is typed before the name, so without a chosen currency it's in the name's.
     * Picking the name these came from again only fills in what's missing.
     */
    fun follow(name: String, isDonation: Boolean, usual: AmountSuggestion?) {
        val source = sourceOf(name, isDonation)
        val isNewName = source != filledFor
        filledFor = source
        val amountIsOurs = text.isEmpty() || (isNewName && text == autoFilled)
        val currencyIsOurs = currency == null || (isNewName && !currencyChosen)
        if (amountIsOurs) {
            text = usual?.takeIf { currencyIsOurs || it.currency == currency }
                ?.let { formatAmountInput(it.amount) }.orEmpty()
            autoFilled = text
        }
        if (currencyIsOurs) currency = usual?.currency
    }

    private fun set(text: String, currency: String?) {
        this.text = text
        this.currency = currency
        autoFilled = text
        currencyChosen = false
    }

    /** With the type, as someone can be both a source of income and given to. */
    private fun sourceOf(name: String, isDonation: Boolean) = "$isDonation:${nameKey(name)}"

    companion object {
        val Saver = listSaver<AmountInput, Any?>(
            save = {
                listOf(it.text, it.currency, it.autoFilled, it.currencyChosen, it.filledFor) +
                    it.note.toSaved()
            },
            restore = { saved ->
                AmountInput(
                    text = saved[0] as String,
                    currency = saved[1] as String?,
                    autoFilled = saved[2] as String?,
                    note = noteFrom(saved.drop(5)),
                    currencyChosen = saved[3] as Boolean,
                    filledFor = saved[4] as String?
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
        amount = (saved[1] as? Float)?.toExact() ?: saved[1] as Double,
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
    val amountFocus = remember { FocusRequester() }
    val nameFocus = remember { FocusRequester() }

    val currency = amountInput.currency ?: displayCurrency
    val rate = chosenRate ?: maserPercentage
    val amount = amountInput.text.toDoubleOrNull() ?: 0.0
    val canSave = isUsableAmount(amount) && name.isNotBlank()
    val suggestions = remember(names, name) { matchSuggestions(names, name, MAX_SUGGESTIONS) }

    fun followName(newName: String) {
        if (isDonation && !taxCreditChosen) taxCredit = isTaxOnly || taxCreditFor(newName)
    }

    fun pick(suggestion: String) {
        name = suggestion
        followName(suggestion)
        menuOpen = false
        val usual = onSuggestionPicked(suggestion)?.takeIf { it.amount > 0 }
        amountInput.follow(suggestion, isDonation, usual)
        if (amountInput.text.isEmpty()) amountFocus.requestFocus() else focusManager.clearFocus()
    }

    LaunchedEffect(prefill) {
        if (prefill == null || prefill.isDonation != isDonation) return@LaunchedEffect
        name = prefill.name
        amountInput.fill(prefill)
        isTaxOnly = prefill.isTaxOnly
        taxCredit = prefill.taxCredit || (isDonation && taxCreditFor(prefill.name))
        taxCreditChosen = false
        chosenRate = null
        menuOpen = false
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
            amount = formatCurrency(amount, currencyCode = currency),
            onSaveAnyway = {
                warning = null
                save()
            },
            onFix = { warning = null }
        )
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val pinned = maxHeight >= MIN_HEIGHT_TO_PIN_SAVE
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            ScreenColumn(
                modifier = Modifier
                    .weight(1f)
                    .pointerInput(Unit) {
                        detectTapGestures(onTap = { focusManager.clearFocus() })
                    }
            ) {
                header()
                AmountField(
                    value = amountInput.text,
                    onChange = { amountInput.text = it },
                    label = stringResource(
                        if (isDonation) R.string.type_donation else R.string.type_income
                    ),
                    supporting = when {
                        !isDonation && amount > 0 -> stringResource(
                            R.string.adds_to_maser,
                            formatCurrency(
                                maserDelta(amount, false, rate),
                                currencyCode = currency
                            )
                        )

                        isDonation && isTaxOnly -> stringResource(R.string.tax_only_hint)

                        else -> null
                    },
                    currency = currency,
                    onCurrencyChange = amountInput::choose,
                    onNext = { nameFocus.requestFocus() },
                    focusRequester = amountFocus
                )
                NameField(
                    value = name,
                    onChange = {
                        name = it
                        followName(it)
                        menuOpen = true
                    },
                    label = stringResource(
                        if (isDonation) R.string.donate_to else R.string.source_of_income
                    ),
                    suggestions = suggestions,
                    menuOpen = menuOpen && name.isNotBlank() && suggestions.isNotEmpty(),
                    onMenuChange = { menuOpen = it },
                    onPick = ::pick,
                    onDone = {
                        menuOpen = false
                        focusManager.clearFocus()
                        submit()
                    },
                    focusRequester = nameFocus
                )
                if (names.isNotEmpty()) {
                    ChipRow {
                        names.take(MAX_QUICK_NAMES).forEach { option ->
                            FilterChip(
                                selected = nameKey(option) == nameKey(name),
                                onClick = { pick(option) },
                                label = { Text(option) }
                            )
                        }
                    }
                }
                Card(modifier = Modifier.fillMaxWidth(), colors = surfaceCardColors()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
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
                        } else {
                            IncomeRateSelector(
                                rate = rate,
                                usualRate = maserPercentage,
                                onChange = { chosenRate = it }
                            )
                        }
                    }
                }
                if (!pinned) SaveButton(canSave, ::submit)
                LastEntryRow(isDonation, lastEntry)
            }
            if (pinned) {
                SaveButton(
                    enabled = canSave,
                    onClick = ::submit,
                    modifier = Modifier.padding(16.dp).widthIn(max = ContentMaxWidth)
                )
            }
        }
    }
}

@Composable
private fun SaveButton(enabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp),
        shape = MaterialTheme.shapes.large
    ) {
        Text(stringResource(R.string.save), style = MaterialTheme.typography.titleMedium)
    }
}

/** The amount, the one thing every entry is about, so it's the largest on the form. */
@Composable
private fun AmountField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    supporting: String?,
    currency: String,
    onCurrencyChange: (String) -> Unit,
    onNext: () -> Unit,
    focusRequester: FocusRequester
) {
    val clear = Color.Transparent
    Card(modifier = Modifier.fillMaxWidth(), colors = surfaceCardColors()) {
        TextField(
            value = value,
            onValueChange = { input -> sanitizeAmountInput(input)?.let(onChange) },
            label = { Text(label) },
            supportingText = supporting?.let { { Text(it) } },
            trailingIcon = { CurrencyPicker(selected = currency, onSelect = onCurrencyChange) },
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp)
                .animateContentSize(MaserMotion.contentSize)
                .focusRequester(focusRequester),
            singleLine = true,
            textStyle = with(MaterialTheme.typography) {
                if (isLargeText()) headlineSmall else displaySmall
            }.tabular,
            colors = TextFieldDefaults.colors(
                focusedContainerColor = clear,
                unfocusedContainerColor = clear,
                focusedIndicatorColor = clear,
                unfocusedIndicatorColor = clear
            ),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Decimal,
                imeAction = ImeAction.Next
            ),
            keyboardActions = KeyboardActions(onNext = { onNext() })
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NameField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    suggestions: List<String>,
    menuOpen: Boolean,
    onMenuChange: (Boolean) -> Unit,
    onPick: (String) -> Unit,
    onDone: () -> Unit,
    focusRequester: FocusRequester
) {
    ExposedDropdownMenuBox(expanded = menuOpen, onExpandedChange = onMenuChange) {
        OutlinedTextField(
            value = value,
            onValueChange = onChange,
            label = { Text(label) },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryEditable)
                .focusRequester(focusRequester)
                .onFocusChanged { onMenuChange(it.isFocused) },
            singleLine = true,
            shape = MaterialTheme.shapes.medium,
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surface,
                unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
            ),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onDone() })
        )
        ExposedDropdownMenu(expanded = menuOpen, onDismissRequest = { onMenuChange(false) }) {
            suggestions.forEach { suggestion ->
                DropdownMenuItem(
                    text = { Text(suggestion, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding,
                    onClick = { onPick(suggestion) }
                )
            }
        }
    }
}

@Composable
private fun LastEntryRow(isDonation: Boolean, lastEntry: History?) {
    val details = lastEntry?.let {
        stringResource(
            R.string.last_income_donation_info,
            it.name,
            formatCurrency(it.amount, currencyCode = it.currency)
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
            lastEntry = History(name = "Salary", amount = 12000.0),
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
            names = listOf("Yad Eliezer", "עזר מציון", "Local charity"),
            lastEntry = null,
            onSuggestionPicked = { null },
            onSave = {}
        )
    }
}
