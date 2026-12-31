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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.mymaser.R
import com.example.mymaser.currency.formatSignedCurrency
import com.example.mymaser.finance.data.Account
import com.example.mymaser.finance.data.DocumentDetail
import com.example.mymaser.finance.data.Txn
import com.example.mymaser.finance.domain.Category
import com.example.mymaser.finance.domain.Money
import com.example.mymaser.finance.domain.MonthPart
import com.example.mymaser.finance.domain.Payment
import com.example.mymaser.finance.domain.SearchableTxn
import com.example.mymaser.finance.domain.SortedTxn
import com.example.mymaser.finance.domain.TxnFilter
import com.example.mymaser.finance.domain.filterTxns
import com.example.mymaser.finance.domain.withoutRate
import com.example.mymaser.finance.isForMaser
import com.example.mymaser.finance.statement.MASK
import com.example.mymaser.finance.statement.StatementKind
import com.example.mymaser.finance.statement.minorToAmount
import com.example.mymaser.gui.components.ContentMaxWidth
import com.example.mymaser.gui.components.ControlRow
import com.example.mymaser.gui.components.LabelValueRow
import com.example.mymaser.gui.components.Note
import com.example.mymaser.gui.components.SectionHeader
import com.example.mymaser.gui.components.SheetTitle
import com.example.mymaser.gui.components.isLargeText
import com.example.mymaser.gui.components.isolated
import com.example.mymaser.gui.components.rememberSheetState
import com.example.mymaser.gui.components.rememberToday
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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

internal fun LocalDate.shortLabel(): String =
    format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))

private const val NONE = 0L

/** Which transactions are in the maser records, and the ways to change one. */
internal class TxnActions(
    val onSetNote: (Txn, String) -> Unit,
    val onSetCategory: (SortedTxn, Category, always: Boolean) -> Unit,
    val onLetAppDecide: (SortedTxn) -> Unit,
    val onAddToMaser: (SortedTxn) -> Unit,
    val moreOfTxn: (Long) -> Flow<List<DocumentDetail>> = { emptyFlow() }
)

/** Transactions by day, of [onlyAccount] or at first of [part] when it's given. */
@Composable
internal fun TransactionsScreen(
    txns: List<SearchableTxn>?,
    money: Money?,
    accounts: List<Account>?,
    onlyAccount: Long?,
    part: MonthPart?,
    recorded: Set<Long>,
    /** What loans each transaction paid, by its id. */
    paid: Map<Long, List<Payment>>,
    basis: MaserBasis?,
    actions: TxnActions,
    /** Of the latest statement of [onlyAccount]. */
    more: List<DocumentDetail>,
    onRename: (Account, String) -> Unit,
    onDelete: (Account) -> Unit
) {
    if (txns == null || money == null || accounts == null) return
    val all = TxnFilter(accounts = setOfNotNull(onlyAccount))
    var filter by rememberSaveable(stateSaver = TxnFilterSaver) {
        mutableStateOf(part?.filter ?: all)
    }
    var isFiltering by rememberSaveable { mutableStateOf(false) }
    var openId by rememberSaveable { mutableLongStateOf(NONE) }
    val today = rememberToday()
    val days = remember(txns, filter, today) { filterTxns(txns, filter, today) }
    val found = remember(days) { days.flatMap { it.txns } }
    val options = remember(txns, money, accounts, onlyAccount) {
        filterOptions(txns, money, accounts.takeIf { onlyAccount == null && it.size > 1 })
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
                    DocumentDetails(more, account.currency)
                }
            }
            item(key = "search") {
                SearchField(filter.text, stringResource(R.string.finance_search_hint)) {
                    filter = filter.copy(text = it)
                }
            }
            item(key = "filters") {
                FilterChips(
                    filter,
                    options,
                    onOpen = { isFiltering = true },
                    onChange = { filter = it },
                    Modifier.padding(vertical = 8.dp)
                )
            }
            if (found.isEmpty()) {
                item(key = "none") {
                    Note(
                        stringResource(R.string.finance_no_transactions),
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                    )
                }
            } else {
                item(key = "totals") { FoundTotals(found, money, filter.comparesAmounts) }
            }
            days.forEach { [day, onDay] ->
                day?.let {
                    item(key = "day ${it.toEpochDay()}") {
                        SectionHeader(it.shortLabel(), Modifier.padding(top = 12.dp))
                    }
                }
                itemsIndexed(onDay, key = { _, sorted -> sorted.txn.id }) { index, sorted ->
                    TxnItem(
                        sorted = sorted,
                        account = accounts.firstOrNull { it.id == sorted.txn.accountId }
                            ?.takeIf { filter.accounts.size != 1 && accounts.size > 1 },
                        // Under no heading of its day it has to say it.
                        showsDay = day == null,
                        index = index,
                        count = onDay.size,
                        onClick = { openId = sorted.txn.id }
                    )
                }
            }
        }
    }
    if (isFiltering) {
        TxnFilterSheet(
            filter,
            options,
            found.size,
            onChange = { filter = it },
            onClear = { filter = all.copy(text = filter.text) },
            onDismiss = { isFiltering = false }
        )
    }
    txns.firstOrNull { it.txn.id == openId }?.sorted?.let { sorted ->
        TxnSheet(
            sorted = sorted,
            account = accounts.firstOrNull { it.id == sorted.txn.accountId },
            isRecorded = sorted.txn.id in recorded,
            paid = paid[sorted.txn.id].orEmpty(),
            basis = basis,
            actions = actions,
            onDismiss = { openId = NONE }
        )
    }
}

private fun filterOptions(txns: List<SearchableTxn>, money: Money, accounts: List<Account>?) =
    FilterOptions(
        categories = txns.map { it.sorted.category }.distinct()
            .sortedWith(nullsFirst(naturalOrder())),
        accounts = accounts.orEmpty(),
        months = money.months?.let { all ->
            generateSequence(all.endInclusive) { it.minusMonths(1) }
                .takeWhile { it >= all.start }.toList()
        }.orEmpty(),
        currency = money.currency
    )

/** How many there are and what they come to, by the same rules as a month's totals. */
@Composable
private fun FoundTotals(found: List<SortedTxn>, money: Money, comparesAmounts: Boolean) {
    val totals = remember(found, money) { money.totals(found) }
    val uncompared = remember(found, money, comparesAmounts) {
        if (comparesAmounts) money.withoutRate(found) else 0
    }
    val amounts = listOf(
        R.string.finance_money_in to totals.moneyIn,
        R.string.finance_money_out to totals.moneyOut,
        R.string.finance_moved to totals.moved
    ).filter { it.second != 0L }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            pluralStringResource(R.plurals.finance_txns_count, found.size, found.size),
            style = MaterialTheme.typography.labelLarge
        )
        amounts.forEach { [label, amount] ->
            LabelValueRow(
                stringResource(label),
                formatMinor(amount, money.currency),
                MaterialTheme.typography.titleSmall.tabular,
                inButton = true
            )
        }
        if (uncompared > 0) {
            // These include all that the totals leave out.
            Note(pluralStringResource(R.plurals.finance_uncompared, uncompared, uncompared))
        } else {
            unconvertedTxnsText(totals.unconverted)?.let { Note(it) }
        }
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
    showsDay: Boolean,
    index: Int,
    count: Int,
    onClick: () -> Unit
) {
    val txn = sorted.txn
    val isStacked = isLargeText()
    val lines = listOfNotNull(
        if (showsDay) txn.day.shortLabel() else null,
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
internal fun TxnSheet(
    sorted: SortedTxn,
    account: Account?,
    isRecorded: Boolean,
    paid: List<Payment>,
    basis: MaserBasis?,
    actions: TxnActions,
    onDismiss: () -> Unit
) {
    val txnId = sorted.txn.id
    val more by remember(txnId) { actions.moreOfTxn(txnId) }
        .collectAsStateWithLifecycle(emptyList())
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberSheetState()) {
        TxnDetails(
            sorted,
            more,
            account,
            isRecorded,
            paid,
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
    more: List<DocumentDetail>,
    account: Account?,
    isRecorded: Boolean,
    paid: List<Payment>,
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
        if (paid.isNotEmpty()) {
            LabelValueRow(
                stringResource(R.string.finance_bank_pays),
                paid.map { it.title() }.joinToString("\n"),
                style,
                wraps = true
            )
        }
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
        DocumentDetails(more, txn.currency)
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
private fun SortedTxn.whyNotInTotals(): Int? = when (category) {
    Category.CardPayment -> R.string.finance_card_not_here
    Category.Transfer -> R.string.finance_counted_own
    Category.OtherTransfer -> R.string.finance_counted_transfer
    Category.LoanReceived -> R.string.finance_counted_loan
    Category.Savings -> R.string.finance_counted_savings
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
internal val sampleAccounts =
    listOf(sampleAccount, Account(2, StatementKind.Bank, "Example bank", "1234", "ILS"))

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
            money = sampleMoney,
            accounts = sampleAccounts,
            onlyAccount = 1,
            part = null,
            recorded = emptySet(),
            paid = emptyMap(),
            basis = MaserBasis.Net,
            actions = TxnActions({ _, _ -> }, { _, _, _ -> }, {}, {}),
            more = emptyList(),
            onRename = { _, _ -> },
            onDelete = {}
        )
    }
}

@ScreenPreviews
@Composable
private fun TxnDetailsPreview() {
    MaserPreview {
        TxnDetails(
            sampleSorted,
            emptyList(),
            sampleAccount,
            false,
            sampleInBank().take(1),
            MaserBasis.Net,
            {},
            { _, _ -> },
            {},
            {}
        )
    }
}
