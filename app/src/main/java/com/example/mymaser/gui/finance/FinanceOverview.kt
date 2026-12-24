package com.example.mymaser.gui.finance

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountBalance
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.mymaser.R
import com.example.mymaser.finance.data.Account
import com.example.mymaser.finance.domain.AccountSummary
import com.example.mymaser.finance.statement.StatementKind
import com.example.mymaser.finance.statement.minorToAmount
import com.example.mymaser.gui.components.ActionCard
import com.example.mymaser.gui.components.ControlRow
import com.example.mymaser.gui.components.IconBadge
import com.example.mymaser.gui.components.Note
import com.example.mymaser.gui.components.ScreenColumn
import com.example.mymaser.gui.components.SectionHeader
import com.example.mymaser.gui.components.SheetTitle
import com.example.mymaser.gui.components.isLargeText
import com.example.mymaser.gui.components.isolated
import com.example.mymaser.gui.formatCurrency
import com.example.mymaser.gui.formatSignedCurrency
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews
import com.example.mymaser.gui.theme.tabular
import java.time.LocalDate

/** The accounts as their last statements left them. Null [accounts] aren't read yet. */
@Composable
internal fun FinanceOverview(
    accounts: List<AccountSummary>?,
    suggestBackup: Boolean,
    isImporting: Boolean,
    onContinueImport: () -> Unit,
    onImport: () -> Unit,
    onOpenAccount: (Long) -> Unit,
    onOpenAll: () -> Unit,
    onBackUp: () -> Unit,
    onRestore: () -> Unit,
    onDeleteAll: () -> Unit
) {
    if (accounts == null) return
    ScreenColumn {
        if (isImporting) {
            ActionCard(
                icon = Icons.Outlined.Description,
                title = stringResource(R.string.finance_import_waiting)
            ) {
                TextButton(onClick = onContinueImport) {
                    Text(stringResource(R.string.finance_continue))
                }
            }
        }
        if (accounts.isEmpty()) {
            Introduction(onImport, onRestore)
            return@ScreenColumn
        }
        if (suggestBackup) {
            ActionCard(
                icon = Icons.Outlined.Save,
                title = stringResource(R.string.finance_backup_due_title),
                text = stringResource(R.string.finance_backup_due_text)
            ) {
                TextButton(onClick = onBackUp) { Text(stringResource(R.string.finance_back_up)) }
            }
        }
        SectionHeader(stringResource(R.string.finance_accounts)) {
            TextButton(onClick = onOpenAll) {
                Text(stringResource(R.string.finance_all_transactions))
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
            accounts.forEachIndexed { index, summary ->
                AccountItem(summary, index, accounts.size) { onOpenAccount(summary.account.id) }
            }
        }
        ImportStatementButton(onImport)
        SectionHeader(stringResource(R.string.finance_your_data))
        YourData(onBackUp, onRestore, onDeleteAll)
    }
}

@Composable
private fun ImportStatementButton(onImport: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Button(onClick = onImport, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.finance_import))
        }
        Note(stringResource(R.string.finance_import_hint))
    }
}

@Composable
private fun Introduction(onImport: () -> Unit, onRestore: () -> Unit) {
    SheetTitle(stringResource(R.string.finance_intro_title))
    IntroductionLine(Icons.Outlined.PhoneAndroid, stringResource(R.string.finance_intro_phone))
    IntroductionLine(Icons.Outlined.Lock, stringResource(R.string.finance_intro_locked))
    IntroductionLine(Icons.Outlined.Save, stringResource(R.string.finance_intro_backup))
    ImportStatementButton(onImport)
    TextButton(onClick = onRestore, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.finance_restore))
    }
}

@Composable
private fun IntroductionLine(icon: ImageVector, text: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        IconBadge(icon)
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun YourData(onBackUp: () -> Unit, onRestore: () -> Unit, onDeleteAll: () -> Unit) {
    var isDeleting by rememberSaveable { mutableStateOf(false) }
    ControlRow(
        title = stringResource(R.string.finance_back_up),
        subtitle = stringResource(R.string.finance_back_up_hint)
    ) {
        TextButton(onClick = onBackUp) { Text(stringResource(R.string.save)) }
    }
    ControlRow(title = stringResource(R.string.finance_restore)) {
        TextButton(onClick = onRestore) { Text(stringResource(R.string.finance_choose)) }
    }
    ControlRow(
        title = stringResource(R.string.finance_delete_all),
        subtitle = stringResource(R.string.finance_delete_all_hint)
    ) {
        TextButton(onClick = { isDeleting = true }) { Text(stringResource(R.string.delete)) }
    }
    if (isDeleting) DeleteAllDialog(onDeleteAll, onDismiss = { isDeleting = false })
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AccountItem(summary: AccountSummary, index: Int, count: Int, onClick: () -> Unit) {
    val account = summary.account
    val balance: @Composable (() -> Unit)? = summary.balance?.let {
        {
            Text(
                formatMinor(it, account.currency),
                style = MaterialTheme.typography.titleMedium.tabular
            )
        }
    }
    val isStacked = isLargeText()
    SegmentedListItem(
        onClick = onClick,
        shapes = ListItemDefaults.segmentedShapes(index, count),
        colors = ListItemDefaults.segmentedColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        leadingContent = {
            Icon(
                if (account.kind == StatementKind.Card) {
                    Icons.Outlined.CreditCard
                } else {
                    Icons.Outlined.AccountBalance
                },
                contentDescription = null
            )
        },
        trailingContent = if (isStacked) null else balance,
        supportingContent = {
            Column {
                account.lastDigits?.let { Text(stringResource(R.string.finance_ends_in, it)) }
                Text(
                    pluralStringResource(R.plurals.finance_txns_count, summary.txns, summary.txns)
                )
                summary.asOf?.let {
                    Text(stringResource(R.string.finance_as_of, it.shortLabel()))
                }
                if (isStacked) balance?.invoke()
            }
        }
    ) {
        Text(
            isolated(account.name),
            style = MaterialTheme.typography.titleMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** An amount in agorot or cents, with a minus when it's an overdraft. */
internal fun formatMinor(minor: Long, currency: String): String = if (minor < 0) {
    formatSignedCurrency(minorToAmount(-minor), true, currency)
} else {
    formatCurrency(minorToAmount(minor), currencyCode = currency)
}

@ScreenPreviews
@Composable
private fun FinanceOverviewPreview() {
    MaserPreview {
        FinanceOverview(
            accounts = listOf(
                AccountSummary(
                    Account(1, StatementKind.Bank, "בנק לדוגמה", "1234", "ILS"),
                    LocalDate.of(2026, 12, 1),
                    -759_950,
                    84
                ),
                AccountSummary(
                    Account(2, StatementKind.Card, "Example card", "4321", "ILS"),
                    LocalDate.of(2026, 11, 30),
                    null,
                    31
                )
            ),
            suggestBackup = true,
            isImporting = false,
            {}, {}, {}, {}, {}, {}, {}
        )
    }
}

@ScreenPreviews
@Composable
private fun FinanceIntroductionPreview() {
    MaserPreview { FinanceOverview(emptyList(), false, false, {}, {}, {}, {}, {}, {}, {}) }
}
