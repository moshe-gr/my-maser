package com.example.mymaser.gui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.mymaser.R
import com.example.mymaser.ai.gemini.AiError
import com.example.mymaser.ai.reading.ExtractedEntry
import com.example.mymaser.ai.reading.documentTimeStamp
import com.example.mymaser.ai.review.NameSuggestion
import com.example.mymaser.ai.review.ReviewEntry
import com.example.mymaser.core.formatAmountInput
import com.example.mymaser.core.isUsableAmount
import com.example.mymaser.core.sanitizeAmountInput
import com.example.mymaser.currency.SupportedCurrency
import com.example.mymaser.currency.formatCurrency
import com.example.mymaser.document.LayoutLesson
import com.example.mymaser.document.ReadingProgress
import com.example.mymaser.gui.label
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews
import com.example.mymaser.gui.viewmodels.ImportState
import com.example.mymaser.gui.viewmodels.PayslipOffer
import com.example.mymaser.gui.viewmodels.canRetry
import com.example.mymaser.history.EntryWarning
import com.example.mymaser.history.NewEntry
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Date

/** An entry to add as the user has it now, starting from what was read or suggested. */
internal data class ReviewRow(
    val item: ReviewEntry,
    val selected: Boolean = item.loggedAs == null && !item.repeat && !item.isUnsure,
    val name: String = item.entry.name,
    val amountText: String = formatAmountInput(item.entry.amount),
    val isTaxOnly: Boolean = item.isTaxOnly,
    val taxCredit: Boolean = item.entry.taxCredit,
    val receipt: String = item.entry.receipt.orEmpty()
) {
    val entry: ExtractedEntry get() = item.entry

    fun toNewEntry(nowMillis: Long): NewEntry? {
        val amount = amountText.toDoubleOrNull()?.takeIf(::isUsableAmount) ?: return null
        val trimmed = name.trim().takeIf { it.isNotEmpty() } ?: return null
        return NewEntry(
            name = trimmed,
            amount = amount,
            currency = entry.currency,
            isDonation = entry.isDonation,
            timeStamp = documentTimeStamp(entry.date, ZoneId.systemDefault(), nowMillis),
            isTaxOnly = entry.isDonation && isTaxOnly,
            documentName = item.documentName,
            taxCredit = entry.isDonation && taxCredit,
            receipt = receipt,
            note = item.note,
            followUp = item.followUp,
            remindOn = item.remindOn,
            lesson = entry.layout?.let {
                LayoutLesson(it, wasRight = isAsRead(amount), wasOnPhone = entry.onPhone)
            },
            sourceId = item.sourceId,
            emailId = item.emailId
        )
    }

    /** As if the phone had found the name itself. */
    fun named(suggestion: NameSuggestion) = copy(
        name = suggestion.name,
        taxCredit = taxCredit || (entry.isDonation && suggestion.taxCredit)
    )

    /**
     * The name is the user's to choose, but another amount or receipt number was a misreading. So
     * is a tax credit the document doesn't give, though one it doesn't mention may be added.
     */
    private fun isAsRead(amount: Double) =
        formatAmountInput(amount) == formatAmountInput(entry.amount) &&
            receipt.trim() == entry.receipt.orEmpty().trim() &&
            (taxCredit || entry.layout?.taxCredit != true)
}

/** The user's changes to a row, in a form that outlives the screen, and which entry they're to. */
internal fun ReviewRow.toSaved(): List<Any> =
    listOf(item.hashCode(), selected, name, amountText, isTaxOnly, taxCredit, receipt)

/** The row with the changes [saved] for it, or null when they're to another entry. */
private fun ReviewEntry.withChanges(saved: List<Any>): ReviewRow? {
    if (saved[0] != hashCode()) return null
    return ReviewRow(
        item = this,
        selected = saved[1] as Boolean,
        name = saved[2] as String,
        amountText = saved[3] as String,
        isTaxOnly = saved[4] as Boolean,
        taxCredit = saved[5] as Boolean,
        receipt = saved[6] as String
    )
}

/**
 * Keeps the user's changes when the screen is rebuilt, e.g. on rotation; [items] come from the state
 * again, and what was saved for other ones is dropped.
 */
internal fun reviewRowsSaver(items: List<ReviewEntry>) =
    listSaver<SnapshotStateList<ReviewRow>, List<Any>>(
        save = { rows -> rows.map { it.toSaved() } },
        restore = { saved ->
            items.zip(saved) { item, changes -> item.withChanges(changes) }.filterNotNull()
                .takeIf { it.size == items.size && it.size == saved.size }?.toMutableStateList()
        }
    )

/** A row for each of [entries], with the user's [corrected] ones when it's the same entry again. */
internal fun reviewRows(entries: List<ReviewEntry>, corrected: List<List<Any>>): List<ReviewRow> =
    entries.mapIndexed { index, entry ->
        corrected.getOrNull(index)?.let(entry::withChanges) ?: ReviewRow(entry)
    }

/** Shows what's happening with a document import, and lets the user confirm what to save. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportReviewSheet(
    state: ImportState,
    progress: ReadingProgress?,
    onCheck: (NewEntry) -> EntryWarning?,
    onConfirm: (List<NewEntry>) -> Unit,
    onRetry: () -> Unit,
    onReadWithGemini: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenInFinances: () -> Unit,
    onReadStatements: () -> Unit,
    onSendUnchecked: () -> Unit,
    onSkipUnchecked: () -> Unit,
    payslips: PayslipOffer?,
    onKeepPayslips: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    if (state == ImportState.Idle) return
    // What the user corrected before asking to read again, as that can bring the same entries back.
    var corrected by rememberSaveable { mutableStateOf(emptyList<List<Any>>()) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberSheetState()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            when (state) {
                ImportState.Idle -> Unit

                // With large letters it's longer than a small screen, and Stop comes last.
                ImportState.Reading -> progress?.let {
                    ReadingSteps(
                        it,
                        onStop = onDismiss,
                        modifier = Modifier.verticalScroll(rememberScrollState())
                    )
                }

                is ImportState.Empty -> Message(
                    text = stringResource(R.string.import_nothing_found).takeIf {
                        state.locked == 0
                    },
                    skipped = state.skipped,
                    locked = state.locked,
                    onDismiss = onDismiss
                )

                is ImportState.Statement ->
                    StatementFound(state.count, onOpenInFinances, onReadStatements)

                is ImportState.Unchecked ->
                    UncheckedFound(state.count, onSendUnchecked, onSkipUnchecked)

                is ImportState.Failed -> Failure(state.error, onRetry, onOpenSettings, onDismiss)

                is ImportState.Review -> Review(
                    state,
                    corrected,
                    onCorrected = { corrected = it },
                    onCheck,
                    onConfirm,
                    onRetry,
                    onReadWithGemini,
                    onDismiss,
                    payslips = payslips,
                    onKeepPayslips = onKeepPayslips
                )
            }
        }
    }
}

/** The same review for entries the app has already, with a [note] over them about what's next. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EntriesReviewSheet(
    entries: List<ReviewEntry>,
    note: String,
    onCheck: (NewEntry) -> EntryWarning?,
    onConfirm: (List<NewEntry>) -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberSheetState()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Review(
                state = remember(entries) { ImportState.Review(entries, skipped = 0) },
                corrected = emptyList(),
                onCorrected = {},
                onCheck = onCheck,
                onConfirm = onConfirm,
                onRetry = {},
                onReadWithGemini = {},
                onDismiss = onDismiss,
                note = note
            )
        }
    }
}

/** Nothing was sent yet: a statement belongs in Finances, which reads it on the phone. */
@Composable
private fun StatementFound(count: Int, onOpenInFinances: () -> Unit, onReadAnyway: () -> Unit) {
    SheetTitle(stringResource(R.string.statement_found_title))
    Text(
        pluralStringResource(R.plurals.statement_found_text, count, count),
        style = MaterialTheme.typography.bodyLarge
    )
    Button(onClick = onOpenInFinances, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.statement_open_in_finances))
    }
    TextButton(onClick = onReadAnyway, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.statement_read_anyway))
    }
}

/** Nothing was sent yet: the phone couldn't take personal details out of these, nor tell what they are. */
@Composable
private fun UncheckedFound(count: Int, onSend: () -> Unit, onSkip: () -> Unit) {
    SheetTitle(stringResource(R.string.pdf_unchecked_title))
    Text(
        pluralStringResource(R.plurals.pdf_unchecked_text, count, count),
        style = MaterialTheme.typography.bodyLarge
    )
    Button(onClick = onSend, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.pdf_unchecked_send))
    }
    TextButton(onClick = onSkip, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.pdf_unchecked_skip))
    }
}

@Composable
private fun ColumnScope.Message(text: String?, skipped: Int, locked: Int, onDismiss: () -> Unit) {
    if (text != null) Text(text, style = MaterialTheme.typography.bodyLarge)
    LockedNote(locked, prominent = text == null)
    SkippedNote(skipped)
    TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) {
        Text(stringResource(R.string.close))
    }
}

@Composable
fun LockedNote(locked: Int, prominent: Boolean = false) {
    if (locked > 0) {
        Text(
            pluralStringResource(R.plurals.import_locked, locked, locked),
            style = with(MaterialTheme.typography) { if (prominent) bodyLarge else bodySmall },
            color = with(MaterialTheme.colorScheme) { if (prominent) onSurface else error }
        )
    }
}

@Composable
fun SkippedNote(skipped: Int) {
    if (skipped > 0) {
        Text(
            pluralStringResource(R.plurals.import_skipped, skipped, skipped),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun ColumnScope.Failure(
    error: AiError,
    onRetry: () -> Unit,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit
) {
    Text(
        stringResource(error.messageRes(R.string.import_error_failed)),
        style = MaterialTheme.typography.bodyLarge
    )
    Row(modifier = Modifier.align(Alignment.End)) {
        TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
        when {
            error == AiError.Disabled ->
                Button(onClick = onOpenSettings) { Text(stringResource(R.string.open_settings)) }

            error.canRetry ->
                Button(onClick = onRetry) { Text(stringResource(R.string.retry)) }
        }
    }
}

@Composable
private fun ColumnScope.Review(
    state: ImportState.Review,
    corrected: List<List<Any>>,
    onCorrected: (List<List<Any>>) -> Unit,
    onCheck: (NewEntry) -> EntryWarning?,
    onConfirm: (List<NewEntry>) -> Unit,
    onRetry: () -> Unit,
    onReadWithGemini: () -> Unit,
    onDismiss: () -> Unit,
    note: String? = null,
    payslips: PayslipOffer? = null,
    onKeepPayslips: (Boolean) -> Unit = {}
) {
    val rows = rememberSaveable(state, saver = reviewRowsSaver(state.entries)) {
        reviewRows(state.entries, corrected).toMutableStateList()
    }

    fun readAgain(read: () -> Unit) {
        onCorrected(rows.map { it.toSaved() })
        read()
    }
    val nowMillis = remember(state) { System.currentTimeMillis() }
    val entries = rows.map { it.toNewEntry(nowMillis) }
    val chosen = rows.indices.filter { rows[it].selected }.map { entries[it] }
    val allChosenValid = chosen.none { it == null }

    SheetTitle(stringResource(R.string.import_review_title))
    note?.let { Note(it) }
    ReadOnPhone(state, onReadWithGemini = { readAgain(onReadWithGemini) })
    state.failure?.let { Unfinished(it, onRetry = { readAgain(onRetry) }) }
    LockedNote(state.locked)
    SkippedNote(state.skipped)
    // Lazy, as Finances may bring a year's.
    LazyColumn(
        modifier = Modifier.weight(1f, fill = false),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        itemsIndexed(rows) { index, row ->
            ReviewRowCard(
                row = row,
                warning = remember(entries[index]) {
                    entries[index]?.takeIf { row.item.loggedAs == null }?.let(onCheck)
                },
                onChange = { rows[index] = it }
            )
        }
        // In the list, as beside it on a small screen it would leave the entries no room.
        payslips?.let { offer -> item { KeepPayslips(offer, onKeepPayslips) } }
    }
    Row(modifier = Modifier.align(Alignment.End)) {
        TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        Button(
            onClick = { onConfirm(chosen.filterNotNull()) },
            enabled = chosen.isNotEmpty() && allChosenValid
        ) {
            Text(stringResource(R.string.import_add_selected))
        }
    }
}

/** Only the pay itself is for the maser records; Finances reads the rest, on the phone. */
@Composable
private fun KeepPayslips(offer: PayslipOffer, onChange: (Boolean) -> Unit) = SwitchRow(
    title = stringResource(R.string.import_keep_payslips),
    subtitle = stringResource(R.string.import_keep_payslips_hint),
    checked = offer.isWanted,
    onCheckedChange = onChange
)

/** Says when Gemini didn't read a document, and lets the user have it read there instead. */
@Composable
private fun ColumnScope.ReadOnPhone(state: ImportState.Review, onReadWithGemini: () -> Unit) {
    val onPhone = state.entries.count { it.entry.onPhone }
    if (onPhone == 0) return
    Text(
        stringResource(
            if (onPhone == state.entries.size) {
                R.string.import_read_on_phone
            } else {
                R.string.import_partly_on_phone
            }
        ),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    if (state.canUseGemini) {
        TextButton(onClick = onReadWithGemini, modifier = Modifier.align(Alignment.Start)) {
            Text(stringResource(R.string.import_read_with_gemini))
        }
    }
}

/** Says that Gemini didn't read everything and why, as entries may be missing from the review. */
@Composable
internal fun ColumnScope.Unfinished(error: AiError, onRetry: () -> Unit) {
    val reason = error.messageRes(R.string.import_unfinished)
    listOf(R.string.import_unfinished, reason).distinct().forEach {
        Text(
            stringResource(it),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error
        )
    }
    if (error.canRetry) {
        TextButton(onClick = onRetry, modifier = Modifier.align(Alignment.Start)) {
            Text(stringResource(R.string.retry))
        }
    }
}

@ScreenPreviews
@Composable
private fun StatementFoundPreview() {
    MaserPreview { Column { StatementFound(count = 1, {}, {}) } }
}

@ScreenPreviews
@Composable
private fun UncheckedFoundPreview() {
    MaserPreview { Column { UncheckedFound(count = 1, {}, {}) } }
}

@ScreenPreviews
@Composable
private fun KeepPayslipsPreview() {
    MaserPreview { Column { KeepPayslips(PayslipOffer(1, isWanted = true)) {} } }
}

@ScreenPreviews
@Composable
private fun UnfinishedPreview() {
    MaserPreview { Column { Unfinished(AiError.Network, onRetry = {}) } }
}

@ScreenPreviews
@Composable
private fun ReadOnPhonePreview() {
    val entry = ExtractedEntry(
        isDonation = true,
        name = "Yad Eliezer",
        amount = 180.0,
        currency = "ILS",
        date = null,
        onPhone = true
    )
    MaserPreview {
        Column {
            ReadOnPhone(
                ImportState.Review(
                    entries = listOf(ReviewEntry(entry, documentName = null)),
                    skipped = 0,
                    canUseGemini = true
                ),
                onReadWithGemini = {}
            )
        }
    }
}

@ScreenPreviews
@Composable
private fun ReviewRowSuggestionPreview() {
    val entry = ExtractedEntry(
        isDonation = true,
        name = "יד שרה",
        amount = 180.0,
        currency = "ILS",
        date = LocalDate.of(2026, 9, 14)
    )
    MaserPreview {
        ReviewRowCard(
            row = ReviewRow(
                ReviewEntry(
                    entry,
                    documentName = entry.name,
                    suggestions = listOf(NameSuggestion("Yad Sarah", taxCredit = true))
                )
            ),
            warning = null,
            onChange = {}
        )
    }
}

@Composable
internal fun ReviewRowCard(row: ReviewRow, warning: EntryWarning?, onChange: (ReviewRow) -> Unit) {
    val dateText = row.entry.date
        ?.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
        ?.let {
            if (row.entry.dateEstimated) stringResource(R.string.import_date_estimated, it) else it
        }
    val kind = stringResource(if (row.entry.isDonation) R.string.donation else R.string.income)
    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.padding(8.dp), verticalAlignment = Alignment.Top) {
            Checkbox(
                checked = row.selected,
                onCheckedChange = { onChange(row.copy(selected = it)) }
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    listOfNotNull(kind, dateText).joinToString(" · "),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
                OutlinedTextField(
                    value = row.name,
                    onValueChange = { onChange(row.copy(name = it)) },
                    label = {
                        Text(
                            stringResource(
                                if (row.entry.isDonation) {
                                    R.string.donate_to
                                } else {
                                    R.string.source_of_income
                                }
                            )
                        )
                    },
                    enabled = row.selected,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (row.selected && row.name.trim() == row.item.documentName?.trim()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.item.suggestions.forEach { suggestion ->
                            SuggestionChip(
                                onClick = { onChange(row.named(suggestion)) },
                                label = {
                                    Text(
                                        stringResource(
                                            R.string.import_is_this,
                                            isolated(suggestion.name)
                                        )
                                    )
                                }
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = row.amountText,
                    onValueChange = { input ->
                        sanitizeAmountInput(input)?.let { onChange(row.copy(amountText = it)) }
                    },
                    label = { Text(stringResource(R.string.amount)) },
                    suffix = { Text(SupportedCurrency.symbolFor(row.entry.currency)) },
                    enabled = row.selected,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth()
                )
                if (row.entry.isDonation && row.selected) {
                    DonationTypeSelector(
                        isTaxOnly = row.isTaxOnly,
                        onChange = {
                            onChange(
                                row.copy(isTaxOnly = it, taxCredit = it || row.entry.taxCredit)
                            )
                        }
                    )
                    TaxCreditSwitch(
                        checked = row.taxCredit,
                        onChange = { onChange(row.copy(taxCredit = it)) }
                    )
                    // Only when one was read, to check it: a yearly report can bring dozens of rows.
                    if (row.entry.receipt != null) {
                        OutlinedTextField(
                            value = row.receipt,
                            onValueChange = { onChange(row.copy(receipt = it)) },
                            label = { Text(stringResource(R.string.receipt_number)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
                if (row.item.note.isNotBlank()) {
                    Text(
                        stringResource(
                            R.string.labelled_value,
                            stringResource(R.string.note_label),
                            isolated(row.item.note)
                        ),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
                if (row.item.followUp) {
                    Text(
                        stringResource(R.string.change_follow_up),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
                row.item.remindOn?.let {
                    Text(
                        stringResource(R.string.change_remind_on, it.label()),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
                row.item.documentName?.takeIf { it.trim() != row.name.trim() }?.let {
                    Note(stringResource(R.string.import_document_name, isolated(it)))
                }
                row.item.loggedAs?.let { logged ->
                    Note(
                        stringResource(
                            R.string.import_already_logged,
                            rememberDateFormat().format(Date(logged.timeStamp)),
                            logged.name
                        )
                    )
                }
                if (row.item.splitOf != null) Note(stringResource(R.string.change_split))
                if (row.item.isUnsure) Note(stringResource(R.string.import_unsure))
                if (row.item.repeat) Note(stringResource(R.string.import_repeat))
                if (row.selected && warning != null) WarningText(warning)
            }
        }
    }
}

@Composable
private fun WarningText(warning: EntryWarning) {
    val dateFormat = rememberDateFormat()
    val text = when (warning) {
        is EntryWarning.Duplicate -> stringResource(
            R.string.import_warning_duplicate,
            dateFormat.format(Date(warning.existing.timeStamp))
        )

        is EntryWarning.UnusualAmount -> stringResource(
            R.string.import_warning_unusual,
            formatCurrency(warning.usual, currencyCode = warning.currency)
        )
    }
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
}
