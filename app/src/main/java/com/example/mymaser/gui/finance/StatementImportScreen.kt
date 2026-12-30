package com.example.mymaser.gui.finance

import android.content.ClipData
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.ReportProblem
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.mymaser.R
import com.example.mymaser.document.ReadingProgress
import com.example.mymaser.document.ReadingStep
import com.example.mymaser.finance.PaperSource
import com.example.mymaser.finance.StatementImport
import com.example.mymaser.finance.canBeCovered
import com.example.mymaser.finance.data.Account
import com.example.mymaser.finance.data.Holding
import com.example.mymaser.finance.data.PayslipWithDeposits
import com.example.mymaser.finance.isBeingSaved
import com.example.mymaser.finance.isData
import com.example.mymaser.finance.isEdited
import com.example.mymaser.finance.minusForOutIf
import com.example.mymaser.finance.paper.PaperKind
import com.example.mymaser.finance.paperKind
import com.example.mymaser.finance.scan.MAX_SCAN_PAGES
import com.example.mymaser.finance.source
import com.example.mymaser.finance.statement.ColumnMap
import com.example.mymaser.finance.statement.KnownRow
import com.example.mymaser.finance.statement.MergedRow
import com.example.mymaser.finance.statement.ParsedStatement
import com.example.mymaser.finance.statement.RowState
import com.example.mymaser.finance.statement.StatementColumn
import com.example.mymaser.finance.statement.StatementKind
import com.example.mymaser.finance.statement.StatementRead
import com.example.mymaser.finance.statement.StatementRow
import com.example.mymaser.finance.statement.StatementTable
import com.example.mymaser.finance.statement.SumCheck
import com.example.mymaser.finance.statement.isEnough
import com.example.mymaser.finance.statement.isMostlyUnread
import com.example.mymaser.gui.components.ChipRow
import com.example.mymaser.gui.components.ContentMaxWidth
import com.example.mymaser.gui.components.Note
import com.example.mymaser.gui.components.ReadingSteps
import com.example.mymaser.gui.components.ScreenColumn
import com.example.mymaser.gui.components.SectionHeader
import com.example.mymaser.gui.components.SegmentedChoice
import com.example.mymaser.gui.components.SheetTitle
import com.example.mymaser.gui.components.isLargeText
import com.example.mymaser.gui.components.isolated
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews
import java.time.LocalDate
import kotlin.math.abs
import kotlinx.coroutines.launch

/** Everything between choosing a statement and saving it. Nothing is saved before the user says so. */
@Composable
internal fun StatementImportScreen(
    state: StatementImport,
    progress: ReadingProgress?,
    isAiOn: Boolean?,
    onSkip: () -> Unit,
    choose: ChooseActions,
    cover: CoverActions,
    onChooseColumns: (ColumnMap, StatementKind) -> Unit,
    onUseColumns: () -> Unit,
    onFixColumns: () -> Unit,
    onSetSigns: (hasMinusForOut: Boolean) -> Unit,
    onChooseAccount: (Account?) -> Unit,
    onNameAccount: (String) -> Unit,
    onSetAdded: (Int, Boolean) -> Unit,
    onSave: (accountName: String) -> Unit,
    /** Null until they're known, like [payslips]. */
    holdings: List<Holding>?,
    loans: LoanActions,
    payslips: List<PayslipWithDeposits>?,
    payslip: PayslipActions,
    saving: SavingActions,
    again: ReadAgainActions
) {
    var isLeaving by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = state != StatementImport.Idle) {
        when {
            state is StatementImport.Failed -> onSkip()

            // It's over in a moment, and can be undone.
            state.isBeingSaved -> Unit

            (state as? StatementImport.Covering)?.before != null -> cover.onBackToPhone()

            (state as? StatementImport.Choosing)?.canGoBack == true -> choose.onBack()

            else -> isLeaving = true
        }
    }
    when (state) {
        StatementImport.Idle -> Unit

        StatementImport.Reading, StatementImport.ReadingPictures ->
            Working(progress, onStop = { isLeaving = true })

        is StatementImport.Choosing -> ChooseScreen(state, choose)

        is StatementImport.Covering -> CoverScreen(state, isAiOn, cover)

        is StatementImport.Failed -> Failure(state, again, onSkip)

        is StatementImport.Columns -> ColumnChoice(
            state,
            onChooseColumns,
            again,
            onUseColumns
        )

        is StatementImport.Review -> Review(
            state,
            onFixColumns,
            onSetSigns,
            onChooseAccount,
            onNameAccount,
            onSetAdded,
            again,
            onSave
        )

        // Without those there are already, one of them would look like a new one.
        is StatementImport.LoanReview -> if (holdings == null) {
            Working(progress?.at(ReadingStep.Compare), onStop = { isLeaving = true })
        } else {
            LoanReviewScreen(state, holdings, loans, again)
        }

        is StatementImport.PayslipReview -> if (payslips == null) {
            Working(progress?.at(ReadingStep.Compare), onStop = { isLeaving = true })
        } else {
            PayslipReviewScreen(state, payslips, payslip, again)
        }

        is StatementImport.SavingReview -> if (holdings == null) {
            Working(progress?.at(ReadingStep.Compare), onStop = { isLeaving = true })
        } else {
            SavingReviewScreen(state, holdings, saving)
        }
    }
    if (isLeaving) {
        MessageDialog(
            title = stringResource(R.string.finance_discard_title),
            text = stringResource(
                if (state.isData) R.string.inbox_leave_text else R.string.finance_discard_text
            ),
            confirm = stringResource(R.string.finance_discard),
            onConfirm = {
                isLeaving = false
                onSkip()
            },
            onDismiss = { isLeaving = false }
        )
    }
}

@Composable
private fun Working(progress: ReadingProgress?, onStop: () -> Unit) = ScreenColumn {
    if (progress != null) ReadingSteps(progress, onStop)
}

@StringRes
private fun StatementRead.Reason.text(): Int = when (this) {
    StatementRead.Reason.Locked -> R.string.finance_failed_locked
    StatementRead.Reason.OldExcel -> R.string.finance_failed_old_excel
    StatementRead.Reason.Picture -> R.string.finance_failed_picture
    StatementRead.Reason.LockedPicture -> R.string.finance_failed_locked_picture
    StatementRead.Reason.TooManyPages -> R.string.finance_failed_too_many_pages
    StatementRead.Reason.TooLarge -> R.string.finance_failed_too_large
    StatementRead.Reason.Unknown -> R.string.finance_failed_unknown
}

/** How a table that couldn't be read is built, for the user to report. */
@Composable
internal fun LayoutReport(layout: String) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionHeader(stringResource(R.string.finance_layout_title))
        Note(stringResource(R.string.finance_layout_text))
        // Each cell by itself, so that all rows show their columns in the same order.
        val shown = remember(layout) {
            layout.lines().joinToString("\n") { row ->
                row.split(" | ").joinToString(" | ", transform = ::isolated)
            }
        }
        Text(shown, style = MaterialTheme.typography.bodySmall)
        OutlinedButton(
            onClick = {
                scope.launch {
                    clipboard.setClipEntry(ClipData.newPlainText("", layout).toClipEntry())
                }
            }
        ) { Text(stringResource(R.string.finance_copy)) }
    }
}

/** What the user does about something that was read as what it isn't, or badly. */
internal class ReadAgainActions(val onReadAs: (PaperKind) -> Unit, val onUseGemini: () -> Unit)

/**
 * For the user to say what it is when it was taken for something else, or to have Gemini read a
 * picture that the phone read. As something else it's read from the start, so when they corrected
 * something they're asked first. From Gemini they can still come back to it as it is.
 */
@Composable
internal fun OtherKinds(state: StatementImport, again: ReadAgainActions) {
    if (state.isData) return
    // What they chose, until they agree to lose what they corrected.
    var asked by rememberSaveable { mutableStateOf<PaperKind?>(null) }
    Column {
        if (state.source?.table?.canBeCovered == true) {
            Note(stringResource(R.string.finance_gemini_instead_text))
            TextButton(onClick = again.onUseGemini) {
                Text(stringResource(R.string.import_read_with_gemini))
            }
        }
        Note(stringResource(R.string.finance_paper_other))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PaperKind.entries.filter { it != state.paperKind }.forEach { kind ->
                TextButton(
                    onClick = { if (state.isEdited) asked = kind else again.onReadAs(kind) }
                ) {
                    Text(stringResource(kind.labelRes()))
                }
            }
        }
    }
    asked?.let { kind ->
        MessageDialog(
            title = stringResource(R.string.finance_read_again_title),
            text = stringResource(R.string.finance_read_again_text),
            confirm = stringResource(R.string.finance_read_again),
            onConfirm = {
                asked = null
                again.onReadAs(kind)
            },
            onDismiss = { asked = null }
        )
    }
}

@Composable
private fun Failure(state: StatementImport.Failed, again: ReadAgainActions, onClose: () -> Unit) {
    ScreenColumn {
        SheetTitle(stringResource(R.string.finance_failed_title))
        Text(
            // Only one of them says how many pages.
            stringResource(state.reason.text(), MAX_SCAN_PAGES),
            style = MaterialTheme.typography.bodyLarge
        )
        if (state.source != null) OtherKinds(state, again)
        state.layout?.takeIf { it.isNotEmpty() }?.let { LayoutReport(it) }
        Button(onClick = onClose, modifier = Modifier.align(Alignment.End)) {
            Text(stringResource(R.string.close))
        }
    }
}

@StringRes
private fun StatementColumn?.label(): Int = when (this) {
    null -> R.string.finance_column_none
    StatementColumn.Date -> R.string.finance_column_date
    StatementColumn.ChargeDate -> R.string.finance_column_charge_date
    StatementColumn.Description -> R.string.finance_column_description
    StatementColumn.Details -> R.string.finance_column_details
    StatementColumn.Reference -> R.string.finance_reference
    StatementColumn.Debit -> R.string.finance_column_debit
    StatementColumn.Credit -> R.string.finance_column_credit
    StatementColumn.Amount -> R.string.finance_column_amount
    StatementColumn.Charged -> R.string.finance_column_charged
    StatementColumn.Original -> R.string.finance_original
    StatementColumn.Currency -> R.string.finance_column_currency
    StatementColumn.OriginalCurrency -> R.string.finance_column_original_currency
    StatementColumn.Balance -> R.string.finance_balance_after
    StatementColumn.Card -> R.string.finance_column_card
}

/** The user says which column is which; it's remembered for statements laid out the same. */
@Composable
private fun ColumnChoice(
    state: StatementImport.Columns,
    onChoose: (ColumnMap, StatementKind) -> Unit,
    again: ReadAgainActions,
    onDone: () -> Unit
) {
    val columns = state.columns
    ScreenColumn {
        SheetTitle(stringResource(R.string.finance_columns_title))
        Text(stringResource(R.string.finance_columns_text))
        OtherKinds(state, again)
        SegmentedChoice(
            options = listOf(
                StatementKind.Bank to stringResource(R.string.finance_kind_bank),
                StatementKind.Card to stringResource(R.string.finance_kind_card)
            ),
            selected = state.kind,
            onSelect = { onChoose(columns, it) }
        )
        repeat(state.table.width) { index ->
            val values =
                state.samples.mapNotNull { it.getOrNull(index)?.takeIf(String::isNotBlank) }
            val title = state.titles.getOrNull(index).orEmpty()
            if (title.isNotBlank() || values.isNotEmpty()) {
                ColumnRow(
                    title = title.ifBlank {
                        stringResource(R.string.finance_column_number, index + 1)
                    },
                    values = values,
                    column = columns[index],
                    onChange = { chosen ->
                        // Each is one column at most, so choosing it again moves it here.
                        val others = columns.filter { it.key != index && it.value != chosen }
                        onChoose(others + listOfNotNull(chosen?.let { index to it }), state.kind)
                    }
                )
            }
        }
        if (!columns.isEnough) Note(stringResource(R.string.finance_columns_needed))
        Button(
            onClick = onDone,
            enabled = columns.isEnough,
            modifier = Modifier.align(Alignment.End)
        ) { Text(stringResource(R.string.finance_continue)) }
    }
}

@Composable
private fun ColumnRow(
    title: String,
    values: List<String>,
    column: StatementColumn?,
    onChange: (StatementColumn?) -> Unit
) {
    var isOpen by remember { mutableStateOf(false) }
    val choice = stringResource(column.label())
    // Which column the button is of is in the title over it, which a screen reader reads apart.
    val described = "$title, $choice"
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(isolated(title), style = MaterialTheme.typography.titleMedium)
        if (values.isNotEmpty()) Note(values.joinToString(" · ") { isolated(it) })
        Box {
            OutlinedButton(
                onClick = { isOpen = true },
                modifier = Modifier.semantics { contentDescription = described }
            ) {
                Text(choice, Modifier.clearAndSetSemantics {})
                Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
            }
            DropdownMenu(expanded = isOpen, onDismissRequest = { isOpen = false }) {
                (listOf(null) + StatementColumn.entries).forEach { option ->
                    DropdownMenuItem(
                        modifier = Modifier.semantics { selected = option == column },
                        text = { Text(stringResource(option.label())) },
                        onClick = {
                            isOpen = false
                            onChange(option)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun Review(
    state: StatementImport.Review,
    onFixColumns: () -> Unit,
    onSetSigns: (hasMinusForOut: Boolean) -> Unit,
    onChooseAccount: (Account?) -> Unit,
    onNameAccount: (String) -> Unit,
    onSetAdded: (Int, Boolean) -> Unit,
    again: ReadAgainActions,
    onSave: (String) -> Unit
) {
    var showsNew by rememberSaveable { mutableStateOf(false) }
    var showsKnown by rememberSaveable { mutableStateOf(false) }
    val indexed = remember(state.rows) { state.rows.withIndex().groupBy { it.value.state } }
    val defaultName = stringResource(state.parsed.kind.defaultName())
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .widthIn(max = ContentMaxWidth)
                .fillMaxWidth(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item { AccountChoice(state, defaultName, onChooseAccount, onNameAccount) }
            item { Findings(state, onFixColumns, onSetSigns) }
            state.layout?.takeIf { it.isNotEmpty() }?.let { item { LayoutReport(it) } }
            if (state.parsed.unread.isNotEmpty()) {
                item { SectionHeader(stringResource(R.string.finance_unread_title)) }
                items(state.parsed.unread) { Note(isolated(it)) }
            }
            val unsure = indexed[RowState.Unsure].orEmpty()
            if (unsure.isNotEmpty()) {
                item {
                    SectionHeader(stringResource(R.string.finance_unsure_title))
                    Note(stringResource(R.string.finance_unsure_text))
                }
                items(unsure, key = { it.index }) { [index, row] ->
                    UnsureRow(row, index in state.added) { onSetAdded(index, it) }
                }
            }
            folded(
                indexed[RowState.New].orEmpty().map { it.value },
                showsNew,
                R.string.finance_show_new
            ) { showsNew = !showsNew }
            folded(
                indexed[RowState.Known].orEmpty().map { it.value },
                showsKnown,
                R.string.finance_show_known
            ) { showsKnown = !showsKnown }
            if (!state.isSaving) item { OtherKinds(state, again) }
        }
        val count = state.chosen.size
        Button(
            onClick = { onSave(state.account.name.trim().ifEmpty { defaultName }) },
            enabled = state.canSave,
            modifier = Modifier
                .widthIn(max = ContentMaxWidth)
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Text(
                when {
                    state.isAskingOfSigns -> stringResource(R.string.finance_signs_first)
                    count == 0 -> stringResource(R.string.finance_save_none)
                    else -> pluralStringResource(R.plurals.finance_save, count, count)
                }
            )
        }
    }
}

@StringRes
private fun StatementKind.defaultName(): Int = when (this) {
    StatementKind.Bank -> R.string.finance_kind_bank
    StatementKind.Card -> R.string.finance_kind_card
}

private fun LazyListScope.folded(
    rows: List<MergedRow>,
    isShown: Boolean,
    @StringRes label: Int,
    onToggle: () -> Unit
) {
    if (rows.isEmpty()) return
    item {
        TextButton(onClick = onToggle) {
            Text(
                if (isShown) {
                    stringResource(R.string.finance_hide)
                } else {
                    stringResource(label, rows.size)
                }
            )
        }
    }
    if (isShown) items(rows) { RowLine(it.row, Modifier.fillMaxWidth()) }
}

/** Which account it's added to, as mixing two up is hard to take apart later. */
@Composable
private fun AccountChoice(
    state: StatementImport.Review,
    defaultName: String,
    onChoose: (Account?) -> Unit,
    onName: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionHeader(stringResource(R.string.finance_add_to))
        if (state.accounts.isNotEmpty()) {
            ChipRow {
                state.accounts.forEach { account ->
                    FilterChip(
                        selected = state.account.id == account.id,
                        onClick = { onChoose(account) },
                        label = { Text(account.label()) }
                    )
                }
                FilterChip(
                    selected = state.isNewAccount,
                    onClick = { onChoose(null) },
                    label = { Text(stringResource(R.string.finance_new_account)) }
                )
            }
        }
        if (state.isNewAccount) {
            OutlinedTextField(
                value = state.account.name,
                onValueChange = onName,
                label = { Text(stringResource(R.string.finance_account_name)) },
                placeholder = { Text(defaultName) },
                supportingText = state.account.lastDigits?.let {
                    { Text(stringResource(R.string.finance_ends_in, it)) }
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        } else {
            val digits = state.parsed.lastDigits
            val isOther = digits != null && state.account.lastDigits != null &&
                digits != state.account.lastDigits
            if (isOther || state.parsed.kind != state.account.kind) {
                Finding(
                    Icons.Outlined.ReportProblem,
                    stringResource(R.string.finance_other_account),
                    isProblem = true
                )
            }
        }
    }
}

/** What was found, and whether it agrees with the statement's own balances or total. */
@Composable
private fun Findings(
    state: StatementImport.Review,
    onFixColumns: () -> Unit,
    onSetSigns: (hasMinusForOut: Boolean) -> Unit
) {
    val parsed = state.parsed
    val [first, last] = remember(parsed) {
        parsed.rows.minOf { it.day } to parsed.rows.maxOf { it.day }
    }
    val counted = remember(state.rows) { state.rows.groupingBy { it.state }.eachCount() }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(
                R.string.finance_period,
                first.shortLabel(),
                last.shortLabel()
            ),
            style = MaterialTheme.typography.titleMedium
        )
        val counts = listOf(
            RowState.New to R.plurals.finance_count_new,
            RowState.Known to R.plurals.finance_count_known,
            RowState.Unsure to R.plurals.finance_count_unsure
        ).filter { it.first in counted }
        Text(
            counts.map { [kind, label] ->
                val count = counted.getValue(kind)
                pluralStringResource(label, count, count)
            }.joinToString(" · ")
        )
        if (parsed.hasPageBefore) {
            Finding(
                Icons.Outlined.ReportProblem,
                stringResource(R.string.finance_page_before),
                isProblem = true
            )
        } else if (parsed.isMostlyUnread) {
            Finding(
                Icons.Outlined.ReportProblem,
                stringResource(
                    if (state.columns == null) {
                        R.string.finance_mostly_unread
                    } else {
                        R.string.finance_mostly_unread_columns
                    }
                ),
                isProblem = true
            )
        }
        PictureFindings(state.table)
        val off = parsed.sums as? SumCheck.Off
        when (parsed.sums) {
            SumCheck.AddsUp -> Finding(
                Icons.Outlined.CheckCircle,
                stringResource(R.string.finance_adds_up)
            )

            // There may be one, but it isn't for the lines that were read alone.
            SumCheck.None -> if (!parsed.hasPageBefore) {
                Finding(Icons.Outlined.Info, stringResource(R.string.finance_cannot_check))
            }

            is SumCheck.Off -> Unit
        }
        if (off != null) {
            val by = formatMinor(off.by, parsed.balanceCurrency ?: parsed.rows.first().currency)
            Finding(
                Icons.Outlined.ReportProblem,
                off.around?.let {
                    stringResource(R.string.finance_off_around, by, it.shortLabel())
                } ?: stringResource(R.string.finance_off, by),
                isProblem = true
            )
        }
        if (parsed.linesTwice > 0) {
            Finding(
                Icons.Outlined.ReportProblem,
                pluralStringResource(
                    R.plurals.finance_lines_twice,
                    parsed.linesTwice,
                    parsed.linesTwice
                ),
                isProblem = true
            )
        }
        state.importedBefore?.let {
            Finding(
                Icons.Outlined.Info,
                stringResource(R.string.finance_imported_before, it.shortLabel())
            )
        }
        if (parsed.pending > 0) {
            Finding(
                Icons.Outlined.Info,
                pluralStringResource(R.plurals.finance_pending, parsed.pending, parsed.pending)
            )
        }
        parsed.signExample?.let { SignChoice(state, it, onSetSigns) }
        if (state.isData) {
            Note(stringResource(R.string.inbox_compare))
            val currency = state.account.currency
            DocumentDetails(state.extras?.moreIn(currency).orEmpty(), currency)
        } else {
            TextButton(onClick = onFixColumns, enabled = !state.isSaving && !state.isComparing) {
                Text(stringResource(R.string.finance_fix_columns))
            }
        }
    }
}

/** Asks about one of the statement's own lines, which is easier to tell than what a minus means. */
@Composable
private fun SignChoice(
    state: StatementImport.Review,
    example: StatementRow,
    onSetSigns: (Boolean) -> Unit
) {
    val isPurchase = example.amount < 0
    Finding(Icons.Outlined.Info, stringResource(R.string.finance_signs_unsure))
    Text(
        listOf(
            statementText(example.description),
            example.day.shortLabel(),
            formatMinor(abs(example.amount), example.currency)
        ).filter { it.isNotBlank() }.joinToString(" · "),
        style = MaterialTheme.typography.titleSmall
    )
    SegmentedChoice(
        options = listOf(
            true to stringResource(R.string.finance_purchase),
            false to stringResource(R.string.finance_refund)
        ),
        selected = isPurchase.takeUnless { state.isAskingOfSigns },
        onSelect = { onSetSigns(state.parsed.minusForOutIf(isPurchase = it)) }
    )
}

/**
 * What to look out for in what was copied off pictures, and which of their pages are missing. Which
 * column is which matters only to a table, so [isTable] is false for other papers.
 */
@Composable
internal fun PictureFindings(table: StatementTable, isTable: Boolean = true) {
    if (table.isFromPictures) {
        Finding(Icons.Outlined.Info, stringResource(R.string.finance_from_pictures))
    }
    MissingPages(table, isTable)
}

/** The pages of pictures that nothing, or no table, could be read on, and those left out. */
@Composable
internal fun MissingPages(table: StatementTable, isTable: Boolean) {
    if (table.leftOut > 0) {
        // A list may lack transactions, while most of a loan's report is only explanations.
        Finding(
            if (isTable) Icons.Outlined.ReportProblem else Icons.Outlined.Info,
            pluralStringResource(R.plurals.finance_left_out, table.leftOut, table.leftOut),
            isProblem = isTable
        )
    }
    listOf(
        table.emptyPages to if (table.isFromPictures) {
            R.plurals.finance_empty_pages
        } else {
            R.plurals.finance_unread_pages
        },
        table.pagesApart.filter { isTable } to R.plurals.finance_pages_apart
    ).filter { [pages, _] -> pages.isNotEmpty() }.forEach { [pages, text] ->
        Finding(
            Icons.Outlined.ReportProblem,
            pluralStringResource(text, pages.size, pages.joinToString()),
            isProblem = true
        )
    }
}

@Composable
internal fun Finding(icon: ImageVector, text: String, isProblem: Boolean = false) {
    val color = with(MaterialTheme.colorScheme) { if (isProblem) error else onSurfaceVariant }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(icon, contentDescription = null, tint = color)
        Text(text, color = color, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun UnsureRow(row: MergedRow, isAdded: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(isAdded, role = Role.Checkbox, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(checked = isAdded, onCheckedChange = null, modifier = Modifier.padding(12.dp))
        Column(Modifier.weight(1f)) {
            RowLine(row.row)
            row.known?.let {
                Note(stringResource(R.string.finance_already_as, statementText(it.description)))
            }
        }
    }
}

@Composable
private fun RowLine(row: StatementRow, modifier: Modifier = Modifier) {
    if (isLargeText()) {
        Column(modifier) {
            Text(statementText(row.description))
            Note(row.day.shortLabel())
            SignedAmount(row.amount, row.currency)
        }
        return
    }
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(statementText(row.description))
            Note(row.day.shortLabel())
        }
        SignedAmount(row.amount, row.currency)
    }
}

private val sampleRow = StatementRow(LocalDate.of(2026, 12, 1), -4_050, "ILS", "חנות לדוגמה")

@Composable
private fun ReviewSample(unread: List<String>, sums: SumCheck, layout: String? = null) {
    val rows = listOf(
        MergedRow(sampleRow, RowState.New),
        MergedRow(
            sampleRow,
            RowState.Unsure,
            KnownRow(1, sampleRow.day, sampleRow.amount, "ILS", "Example shop")
        )
    )
    MaserPreview {
        StatementImportScreen(
            StatementImport.Review(
                table = StatementTable(
                    emptyList(),
                    isFromPictures = layout != null,
                    isReadOnPhone = layout != null,
                    emptyPages = if (layout == null) emptyList() else listOf(2),
                    pagesApart = if (layout == null) emptyList() else listOf(3, 4)
                ),
                documentHash = "",
                parsed = ParsedStatement(
                    StatementKind.Bank,
                    rows.map { it.row },
                    sums,
                    unread = unread,
                    pending = 2,
                    lastDigits = "1234",
                    signExample = sampleRow
                ),
                rows = rows,
                accounts = listOf(Account(1, StatementKind.Card, "Example card", "4321", "ILS")),
                dataVersion = 0,
                account = Account(0, StatementKind.Bank, "", "1234", "ILS"),
                columns = null,
                importedBefore = null,
                layout = layout
            ),
            null,
            true,
            {},
            ChooseActions({ _, _ -> }, {}, {}),
            CoverActions({}, { _, _ -> }, {}, {}, { _, _ -> }, {}, {}, {}, {}, {}),
            { _, _ -> },
            {},
            {},
            {},
            {},
            {},
            { _, _ -> },
            {},
            emptyList(),
            LoanActions({}, { _, _ -> }, {}, {}),
            emptyList(),
            PayslipActions({}, {}, {}),
            SavingActions({}, {}),
            ReadAgainActions({}, {})
        )
    }
}

@ScreenPreviews
@Composable
private fun ReviewPreview() =
    ReviewSample(listOf("01/12/2026 ??? 40.5O"), SumCheck.Off(4_050, sampleRow.day))

@ScreenPreviews
@Composable
private fun MostlyUnreadPreview() = ReviewSample(
    unread = List(3) { "0${it + 1}/12 חנות לדוגמה 40.50" },
    sums = SumCheck.None,
    layout = "תאריך | תיאור | סכום\n99/99 | xxxx xxxxxx | 99.99"
)

@ScreenPreviews
@Composable
private fun ColumnChoicePreview() {
    MaserPreview {
        ColumnChoice(
            StatementImport.Columns(
                StatementTable(listOf(listOf("א", "ב", "ג"), listOf("01/12/2026", "Shop", "4.00"))),
                "",
                mapOf(0 to StatementColumn.Date),
                StatementKind.Bank,
                titles = listOf("א", "ב", "ג"),
                samples = listOf(listOf("01/12/2026", "Shop", "4.00"))
            ),
            { _, _ -> },
            ReadAgainActions({}, {})
        ) {}
    }
}

@ScreenPreviews
@Composable
private fun FailurePreview() {
    MaserPreview {
        Failure(
            StatementImport.Failed(
                StatementRead.Reason.Unknown,
                "תאריך | סכום",
                PaperSource(StatementTable(emptyList()), "")
            ),
            ReadAgainActions({}, {})
        ) {}
    }
}
