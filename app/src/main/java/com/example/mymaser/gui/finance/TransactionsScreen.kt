package com.example.mymaser.gui.finance

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.mymaser.R
import com.example.mymaser.currency.formatSignedCurrency
import com.example.mymaser.finance.data.Account
import com.example.mymaser.finance.data.Txn
import com.example.mymaser.finance.domain.Category
import com.example.mymaser.finance.domain.MonthPart
import com.example.mymaser.finance.domain.SearchableTxn
import com.example.mymaser.finance.domain.SortedTxn
import com.example.mymaser.finance.domain.TxnDirection
import com.example.mymaser.finance.domain.TxnFilter
import com.example.mymaser.finance.domain.filterTxns
import com.example.mymaser.finance.isForMaser
import com.example.mymaser.finance.statement.MASK
import com.example.mymaser.finance.statement.StatementKind
import com.example.mymaser.finance.statement.minorToAmount
import com.example.mymaser.gui.components.ChipRow
import com.example.mymaser.gui.components.ContentMaxWidth
import com.example.mymaser.gui.components.ControlRow
import com.example.mymaser.gui.components.LabelValueRow
import com.example.mymaser.gui.components.Note
import com.example.mymaser.gui.components.SectionHeader
import com.example.mymaser.gui.components.SheetTitle
import com.example.mymaser.gui.components.isLargeText
import com.example.mymaser.gui.components.isolated
import com.example.mymaser.gui.components.monthYearLabel
import com.example.mymaser.gui.components.rememberSheetState
import com.example.mymaser.gui.screens.SearchField
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews
import com.example.mymaser.gui.theme.maserColors
import com.example.mymaser.gui.theme.tabular
import com.example.mymaser.preferences.MaserBasis
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.abs

internal fun LocalDate.shortLabel(): String =
    format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))

private const val NONE = 0L

/** Which transactions are in the maser records, and the ways to change one. */
internal class TxnActions(
    val onSetNote: (Txn, String) -> Unit,
    val onSetCategory: (SortedTxn, Category, always: Boolean) -> Unit,
    val onLetAppDecide: (SortedTxn) -> Unit,
    val onAddToMaser: (SortedTxn) -> Unit
)

/** Transactions by day, of [onlyAccount] or [onlyPart] when it's given. */
@Composable
internal fun TransactionsScreen(
    txns: List<SearchableTxn>?,
    accounts: List<Account>?,
    onlyAccount: Long?,
    onlyPart: MonthPart?,
    recorded: Set<Long>,
    basis: MaserBasis?,
    actions: TxnActions,
    onRename: (Account, String) -> Unit,
    onDelete: (Account) -> Unit
) {
    if (txns == null || accounts == null) return
    var text by rememberSaveable { mutableStateOf("") }
    var direction by rememberSaveable { mutableStateOf(TxnDirection.All) }
    var accountId by rememberSaveable { mutableStateOf(onlyAccount) }
    var openId by rememberSaveable { mutableLongStateOf(NONE) }
    val days = remember(txns, text, direction, accountId, onlyPart) {
        filterTxns(txns, TxnFilter(accountId, direction, text, onlyPart))
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier
                .widthIn(max = ContentMaxWidth)
                .fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)
        ) {
            accounts.firstOrNull { it.id == onlyAccount }?.let { account ->
                item(key = "account") {
                    AccountHeader(account, { onRename(account, it) }, { onDelete(account) })
                }
            }
            onlyPart?.let { part ->
                item(key = "part") {
                    SheetTitle(
                        stringResource(
                            R.string.finance_part_title,
                            part.category.label(),
                            part.month.monthYearLabel()
                        ),
                        Modifier.padding(bottom = 8.dp)
                    )
                }
            }
            item(key = "search") {
                SearchField(text, stringResource(R.string.finance_search_hint)) { text = it }
            }
            item(key = "filters") {
                ChipRow(Modifier.padding(vertical = 8.dp)) {
                    TxnDirection.entries.drop(1).forEach { option ->
                        FilterChip(
                            selected = direction == option,
                            onClick = {
                                direction = if (direction == option) TxnDirection.All else option
                            },
                            label = {
                                Text(
                                    stringResource(
                                        if (option == TxnDirection.In) {
                                            R.string.finance_money_in
                                        } else {
                                            R.string.finance_money_out
                                        }
                                    )
                                )
                            }
                        )
                    }
                    if (onlyAccount == null && accounts.size > 1) {
                        accounts.forEach { account ->
                            FilterChip(
                                selected = accountId == account.id,
                                onClick = {
                                    accountId = account.id.takeIf { it != accountId }
                                },
                                label = { Text(account.label()) }
                            )
                        }
                    }
                }
            }
            if (days.isEmpty()) {
                item(key = "none") { Note(stringResource(R.string.finance_no_transactions)) }
            }
            days.forEach { [day, onDay] ->
                item(key = "day ${day.toEpochDay()}") {
                    SectionHeader(day.shortLabel(), Modifier.padding(top = 12.dp))
                }
                itemsIndexed(onDay, key = { _, sorted -> sorted.txn.id }) { index, sorted ->
                    TxnItem(
                        sorted = sorted,
                        account = accounts.firstOrNull { it.id == sorted.txn.accountId }
                            ?.takeIf { accountId == null && accounts.size > 1 },
                        index = index,
                        count = onDay.size,
                        onClick = { openId = sorted.txn.id }
                    )
                }
            }
        }
    }
    txns.firstOrNull { it.txn.id == openId }?.sorted?.let { sorted ->
        TxnSheet(
            sorted = sorted,
            account = accounts.firstOrNull { it.id == sorted.txn.accountId },
            isRecorded = sorted.txn.id in recorded,
            basis = basis,
            actions = actions,
            onDismiss = { openId = NONE }
        )
    }
}

private val MASKED = Regex("$MASK\\d*")

/**
 * What a statement says, for the screen. A number cut short keeps its dots before its digits, or in
 * Hebrew they'd come after them, as if the first digits were kept.
 */
internal fun statementText(text: String): String =
    isolated(text.replace(MASKED) { "\u2066${it.value}\u2069" })

/** Only the name is isolated: Android misplaces digits isolated with it at the end of a line. */
@Composable
internal fun Account.label(): String = isolated(name).let { name ->
    lastDigits?.let { stringResource(R.string.finance_account_label, name, it) } ?: name
}

@Composable
private fun AccountHeader(account: Account, onRename: (String) -> Unit, onDelete: () -> Unit) {
    var isRenaming by rememberSaveable { mutableStateOf(false) }
    var isDeleting by rememberSaveable { mutableStateOf(false) }
    Column {
        SheetTitle(account.label())
        Row {
            TextButton(onClick = { isRenaming = true }) {
                Text(stringResource(R.string.finance_rename))
            }
            TextButton(onClick = { isDeleting = true }) { Text(stringResource(R.string.delete)) }
        }
    }
    if (isRenaming) {
        RenameDialog(account.name, onRename = {
            isRenaming = false
            onRename(it)
        }, onDismiss = { isRenaming = false })
    }
    if (isDeleting) {
        MessageDialog(
            title = stringResource(R.string.finance_delete_account_title, account.label()),
            text = stringResource(R.string.finance_delete_account_text),
            confirm = stringResource(R.string.delete),
            onConfirm = {
                isDeleting = false
                onDelete()
            },
            onDismiss = { isDeleting = false }
        )
    }
}

@Composable
private fun RenameDialog(name: String, onRename: (String) -> Unit, onDismiss: () -> Unit) {
    var typed by rememberSaveable { mutableStateOf(name) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.finance_rename)) },
        text = {
            OutlinedTextField(
                value = typed,
                onValueChange = { typed = it },
                label = { Text(stringResource(R.string.finance_account_name)) },
                singleLine = true
            )
        },
        confirmButton = {
            TextButton(onClick = { onRename(typed.trim()) }, enabled = typed.isNotBlank()) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        }
    )
}

@Composable
internal fun SignedAmount(amount: Long, currency: String) {
    Text(
        formatSignedCurrency(minorToAmount(abs(amount)), amount < 0, currency),
        style = MaterialTheme.typography.titleMedium.tabular,
        color = if (amount > 0) {
            MaterialTheme.maserColors.income
        } else {
            MaterialTheme.colorScheme.onSurface
        }
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun TxnItem(
    sorted: SortedTxn,
    account: Account?,
    index: Int,
    count: Int,
    onClick: () -> Unit
) {
    val txn = sorted.txn
    val isStacked = isLargeText()
    val lines = listOfNotNull(
        sorted.category.label(),
        account?.label(),
        txn.installment?.let {
            stringResource(R.string.finance_installment, it, txn.installments ?: it)
        },
        txn.note.takeIf { it.isNotEmpty() }?.let(::isolated)
    )
    SegmentedListItem(
        onClick = onClick,
        shapes = ListItemDefaults.segmentedShapes(index, count),
        colors = ListItemDefaults.segmentedColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        leadingContent = { Icon(sorted.category.icon(), contentDescription = null) },
        trailingContent = if (isStacked) {
            null
        } else {
            { SignedAmount(txn.amount, txn.currency) }
        },
        supportingContent = {
            Column {
                if (isStacked) SignedAmount(txn.amount, txn.currency)
                lines.forEach { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
    ) {
        Text(statementText(txn.description), maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TxnSheet(
    sorted: SortedTxn,
    account: Account?,
    isRecorded: Boolean,
    basis: MaserBasis?,
    actions: TxnActions,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberSheetState()) {
        TxnDetails(
            sorted,
            account,
            isRecorded,
            basis,
            onSetNote = {
                actions.onSetNote(sorted.txn, it)
                onDismiss()
            },
            onSetCategory = { category, always ->
                actions.onSetCategory(sorted, category, always)
            },
            onLetAppDecide = { actions.onLetAppDecide(sorted) },
            onAddToMaser = {
                onDismiss()
                actions.onAddToMaser(sorted)
            }
        )
    }
}

@Composable
private fun TxnDetails(
    sorted: SortedTxn,
    account: Account?,
    isRecorded: Boolean,
    basis: MaserBasis?,
    onSetNote: (String) -> Unit,
    onSetCategory: (Category, always: Boolean) -> Unit,
    onLetAppDecide: () -> Unit,
    onAddToMaser: () -> Unit
) {
    val txn = sorted.txn
    var note by rememberSaveable(txn.id) { mutableStateOf(txn.note) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp)
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        SheetTitle(statementText(txn.description))
        SignedAmount(txn.amount, txn.currency)
        CategoryOf(sorted, onSetCategory, onLetAppDecide)
        // Until the basis is known, a salary mustn't be offered as its net.
        if (sorted.isForMaser && basis != null) {
            InMaser(isRecorded, basis == MaserBasis.Gross && sorted.category == Category.Salary) {
                onAddToMaser()
            }
        }
        val style = MaterialTheme.typography.bodyLarge
        LabelValueRow(stringResource(R.string.finance_day), txn.day.shortLabel(), style)
        account?.let {
            LabelValueRow(
                stringResource(R.string.finance_account),
                it.label(),
                style,
                wraps = true
            )
        }
        txn.chargeDay?.takeIf { it != txn.day }?.let {
            val label = if (account?.kind == StatementKind.Card) {
                R.string.finance_charge_day
            } else {
                R.string.finance_value_day
            }
            LabelValueRow(stringResource(label), it.shortLabel(), style)
        }
        txn.originalAmount?.let {
            LabelValueRow(
                stringResource(R.string.finance_original),
                formatMinor(it, txn.originalCurrency ?: txn.currency),
                style
            )
        }
        if (txn.installment != null) {
            LabelValueRow(
                stringResource(R.string.finance_installment_label),
                stringResource(
                    R.string.finance_installment,
                    txn.installment,
                    txn.installments ?: txn.installment
                ),
                style,
                wraps = true
            )
        }
        txn.balance?.let {
            LabelValueRow(
                stringResource(R.string.finance_balance_after),
                formatMinor(it, txn.currency),
                style
            )
        }
        if (txn.reference.isNotEmpty()) {
            LabelValueRow(
                stringResource(R.string.finance_reference),
                statementText(txn.reference),
                style,
                wraps = true
            )
        }
        if (txn.details.isNotEmpty()) Text(statementText(txn.details), style = style)
        OutlinedTextField(
            value = note,
            onValueChange = { note = it },
            label = { Text(stringResource(R.string.finance_note)) },
            modifier = Modifier.fillMaxWidth()
        )
        Button(
            onClick = { onSetNote(note) },
            enabled = note.trim() != txn.note,
            modifier = Modifier.align(Alignment.End)
        ) { Text(stringResource(R.string.save)) }
    }
}

@Composable
private fun CategoryOf(
    sorted: SortedTxn,
    onSet: (Category, always: Boolean) -> Unit,
    onLetAppDecide: () -> Unit
) {
    var isChoosing by rememberSaveable { mutableStateOf(false) }
    ControlRow(
        title = sorted.category.label(),
        subtitle = stringResource(R.string.finance_category)
    ) {
        TextButton(onClick = { isChoosing = true }) { Text(stringResource(R.string.change)) }
    }
    val isCardPayment = sorted.category == Category.CardPayment
    // What a card company pays in may be refunds, and never settles purchases.
    val isMoneyBack = sorted.txn.amount > 0
    val howCounted = when (sorted.counted) {
        sorted.txn.amount -> sorted.whyNotInTotals()?.let { stringResource(it) }

        0L -> stringResource(
            when {
                !isCardPayment -> R.string.finance_on_card_too
                isMoneyBack -> R.string.finance_refunds_here
                else -> R.string.finance_card_broken_down
            }
        )

        else -> stringResource(
            if (isMoneyBack) R.string.finance_refunds_partly else R.string.finance_card_partly,
            formatMinor(abs(sorted.counted), sorted.txn.currency)
        )
    }
    howCounted?.let { Note(it) }
    if (isChoosing) {
        CategoryDialog(
            sorted,
            onChoose = { category, always ->
                isChoosing = false
                onSet(category, always)
            },
            onLetAppDecide = {
                isChoosing = false
                onLetAppDecide()
            },
            onDismiss = { isChoosing = false }
        )
    }
}

/** What a month's totals make of it, when it isn't plainly earned or spent. */
@StringRes
private fun SortedTxn.whyNotInTotals(): Int? = when {
    isBetweenOwn -> R.string.finance_counted_own
    category == Category.CardPayment -> R.string.finance_card_not_here
    category == Category.Transfer -> R.string.finance_counted_transfer
    category == Category.LoanReceived -> R.string.finance_counted_loan
    category == Category.Savings -> R.string.finance_counted_savings
    else -> null
}

@Composable
private fun InMaser(isRecorded: Boolean, needsPayslip: Boolean, onAdd: () -> Unit) {
    when {
        isRecorded -> Note(stringResource(R.string.finance_in_maser))

        needsPayslip -> Note(stringResource(R.string.finance_payslips_text))

        else -> OutlinedButton(onClick = onAdd, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.finance_add_to_maser))
        }
    }
}

private val sample = Txn(
    id = 1,
    accountId = 1,
    statementId = 1,
    day = LocalDate.of(2026, 12, 1),
    amount = -12_050,
    currency = "ILS",
    originalAmount = 3_300,
    originalCurrency = "USD",
    description = "חנות לדוגמה",
    installment = 2,
    installments = 12,
    note = "A gift"
)
internal val sampleSorted = SortedTxn(sample, StatementKind.Card, Category.Donations)
private val sampleAccount = Account(1, StatementKind.Card, "Example card", "4321", "ILS")

@ScreenPreviews
@Composable
private fun TransactionsPreview() {
    MaserPreview {
        TransactionsScreen(
            txns = listOf(
                sampleSorted,
                SortedTxn(
                    sample.copy(id = 2, amount = 900_000, description = "Salary"),
                    StatementKind.Bank,
                    Category.Salary
                )
            ).map(::SearchableTxn),
            accounts = listOf(sampleAccount),
            onlyAccount = 1,
            onlyPart = null,
            recorded = emptySet(),
            basis = MaserBasis.Net,
            actions = TxnActions({ _, _ -> }, { _, _, _ -> }, {}, {}),
            onRename = { _, _ -> },
            onDelete = {}
        )
    }
}

@ScreenPreviews
@Composable
private fun TxnDetailsPreview() {
    MaserPreview {
        TxnDetails(sampleSorted, sampleAccount, false, MaserBasis.Net, {}, { _, _ -> }, {}, {})
    }
}
