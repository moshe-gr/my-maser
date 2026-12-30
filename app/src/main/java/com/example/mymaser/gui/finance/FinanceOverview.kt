package com.example.mymaser.gui.finance

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountBalance
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Payments
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.PieChart
import androidx.compose.material.icons.outlined.RequestQuote
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Savings
import androidx.compose.material.icons.outlined.VolunteerActivism
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import com.example.mymaser.currency.formatCurrency
import com.example.mymaser.currency.formatSignedCurrency
import com.example.mymaser.finance.MaserGaps
import com.example.mymaser.finance.data.Account
import com.example.mymaser.finance.domain.AccountSummary
import com.example.mymaser.finance.domain.LoanOutlook
import com.example.mymaser.finance.domain.Money
import com.example.mymaser.finance.domain.MonthPart
import com.example.mymaser.finance.domain.Plans
import com.example.mymaser.finance.domain.SAVED_KINDS
import com.example.mymaser.finance.domain.SavingOutlook
import com.example.mymaser.finance.domain.loanOutlooks
import com.example.mymaser.finance.domain.monthBudgets
import com.example.mymaser.finance.domain.netWorthNow
import com.example.mymaser.finance.domain.nextPayment
import com.example.mymaser.finance.domain.savingOutlooks
import com.example.mymaser.finance.domain.totalOf
import com.example.mymaser.finance.statement.StatementKind
import com.example.mymaser.finance.statement.minorToAmount
import com.example.mymaser.gui.components.ActionCard
import com.example.mymaser.gui.components.ControlRow
import com.example.mymaser.gui.components.DocumentMenu
import com.example.mymaser.gui.components.IconBadge
import com.example.mymaser.gui.components.MailboxCard
import com.example.mymaser.gui.components.Note
import com.example.mymaser.gui.components.ScreenColumn
import com.example.mymaser.gui.components.SectionHeader
import com.example.mymaser.gui.components.SheetTitle
import com.example.mymaser.gui.components.isLargeText
import com.example.mymaser.gui.components.isolated
import com.example.mymaser.gui.components.monthYearLabel
import com.example.mymaser.gui.components.rememberToday
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews
import com.example.mymaser.gui.theme.tabular
import java.time.LocalDate

/** What the cards over the month lead to. */
internal class OverviewCards(
    val onReviewMissing: () -> Unit,
    val onIgnoreMissing: () -> Unit,
    val onIgnoreSalaries: () -> Unit,
    val onBackUp: () -> Unit,
    val onOpenInbox: () -> Unit = {}
)

/** The pages for planning ahead. */
internal class PlanLinks(
    val onOpenBudgets: () -> Unit,
    val onOpenGoals: () -> Unit,
    val onOpenNetWorth: () -> Unit,
    val onOpenPay: () -> Unit,
    val onOpenLoans: () -> Unit,
    val onOpenSavings: () -> Unit
)

/** A month's money, and the accounts as their last statements left them. Null isn't read yet. */
@Composable
internal fun FinanceOverview(
    accounts: List<AccountSummary>?,
    money: Money?,
    plans: Plans?,
    gaps: MaserGaps?,
    suggestBackup: Boolean,
    isImporting: Boolean,
    /** How many things from Muse wait. Null when it isn't connected. */
    fromMuse: Int?,
    onContinueImport: () -> Unit,
    onImport: (List<Uri>) -> Unit,
    onScan: (Uri) -> Unit,
    onOpenAccount: (Long) -> Unit,
    onOpenAll: () -> Unit,
    onOpenPart: (MonthPart) -> Unit,
    onOpenUnsorted: () -> Unit,
    cards: OverviewCards,
    planLinks: PlanLinks,
    onRestore: () -> Unit,
    onDeleteAll: () -> Unit
) {
    // What the user typed in may be all there is.
    if (accounts == null || (accounts.isEmpty() && plans == null)) return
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
        if (fromMuse != null && fromMuse > 0) MailboxCard(fromMuse, cards.onOpenInbox)
        if (accounts.isEmpty() && plans?.hasAny != true) {
            Introduction(onImport, onScan, planLinks.onOpenNetWorth, onRestore)
            if (fromMuse == 0) InboxButton(cards.onOpenInbox)
            return@ScreenColumn
        }
        ToReview(gaps ?: MaserGaps(), suggestBackup, cards)
        if (money != null && plans != null) LoansAndSavings(money, plans, planLinks)
        money?.let { MonthSection(it, onOpenPart, onOpenUnsorted) }
        if (money != null && plans != null) Planning(money, plans, planLinks)
        if (accounts.isNotEmpty()) {
            SectionHeader(stringResource(R.string.finance_accounts)) {
                TextButton(onClick = onOpenAll) {
                    Text(stringResource(R.string.finance_all_transactions))
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
            accounts.forEachIndexed { index, summary ->
                AccountItem(summary, index, accounts.size) { onOpenAccount(summary.account.id) }
            }
        }
        ImportStatementButton(onImport, onScan)
        if (fromMuse == 0) InboxButton(cards.onOpenInbox)
        SectionHeader(stringResource(R.string.finance_your_data))
        YourData(cards.onBackUp, onRestore, onDeleteAll)
    }
}

/** Where Muse is asked for more, while nothing from it waits. */
@Composable
private fun InboxButton(onOpen: () -> Unit) =
    OutlinedButton(onClick = onOpen, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.inbox_title))
    }

@Composable
private fun ToReview(gaps: MaserGaps, suggestBackup: Boolean, cards: OverviewCards) {
    val hasMissing = gaps.missing.isNotEmpty()
    val hasSalaries = gaps.salaries.isNotEmpty()
    if (hasMissing) MissingCard(gaps, cards.onReviewMissing, cards.onIgnoreMissing)
    if (hasSalaries) PayslipsCard(gaps.salaries.size, cards.onIgnoreSalaries)
    // At most two at once, so the month isn't pushed off the screen.
    if (suggestBackup && !(hasMissing && hasSalaries)) BackupCard(cards.onBackUp)
}

/** Income and donations the maser records may be missing. None is added without the user. */
@Composable
private fun MissingCard(gaps: MaserGaps, onReview: () -> Unit, onIgnore: () -> Unit) {
    val counts = listOfNotNull(
        gaps.incomes.takeIf { it > 0 }?.let { R.plurals.finance_gap_incomes to it },
        gaps.donations.takeIf { it > 0 }?.let { R.plurals.finance_gap_donations to it }
    ).map { [text, count] -> pluralStringResource(text, count, count) }
    ActionCard(
        icon = Icons.Outlined.VolunteerActivism,
        title = stringResource(R.string.finance_gap_title),
        text = counts.joinToString(" · ")
    ) {
        TextButton(onClick = onIgnore) { Text(stringResource(R.string.finance_gap_ignore)) }
        FilledTonalButton(onClick = onReview) {
            Text(stringResource(R.string.finance_gap_review))
        }
    }
}

@Composable
private fun PayslipsCard(count: Int, onIgnore: () -> Unit) {
    ActionCard(
        icon = Icons.Outlined.Payments,
        title = pluralStringResource(R.plurals.finance_payslips_title, count, count),
        text = stringResource(R.string.finance_payslips_text)
    ) {
        TextButton(onClick = onIgnore) { Text(stringResource(R.string.finance_payslips_done)) }
    }
}

@Composable
private fun BackupCard(onBackUp: () -> Unit) {
    ActionCard(
        icon = Icons.Outlined.Save,
        title = stringResource(R.string.finance_backup_due_title),
        text = stringResource(R.string.finance_backup_due_text)
    ) {
        TextButton(onClick = onBackUp) { Text(stringResource(R.string.finance_back_up)) }
    }
}

/** Those there are, near the top, as they're what's looked for the most beside the month. */
@Composable
private fun LoansAndSavings(money: Money, plans: Plans, links: PlanLinks) {
    val today = rememberToday()
    val loans = remember(plans, today) { loanOutlooks(plans, today) }
    val savings = remember(plans, today) { savingOutlooks(plans.worth, today) }
    val rows = listOfNotNull<@Composable (index: Int, count: Int) -> Unit>(
        if (loans.isEmpty()) {
            null
        } else {
            { index, count ->
                PlanItem(
                    index,
                    Icons.Outlined.RequestQuote,
                    stringResource(R.string.finance_loans),
                    loansText(loans, money, today),
                    links.onOpenLoans,
                    count
                )
            }
        },
        if (savings.isEmpty()) {
            null
        } else {
            { index, count ->
                PlanItem(
                    index,
                    Icons.Outlined.Savings,
                    stringResource(R.string.finance_savings),
                    savingsText(savings, money, today),
                    links.onOpenSavings,
                    count
                )
            }
        }
    )
    if (rows.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
        rows.forEachIndexed { index, row -> row(index, rows.size) }
    }
}

/** What's owed, and what's paid next when that's known. */
@Composable
private fun loansText(loans: List<LoanOutlook>, money: Money, today: LocalDate): String {
    val total = remember(loans, money, today) { totalOf(loans, today, money::convert) }
    val next = remember(loans, money, today) { nextPayment(loans, today, money::convert) }
    return listOfNotNull(
        stringResource(R.string.finance_loans_owed_short, formatMinor(total.owed, money.currency)),
        withoutRateText(total.unconverted),
        next?.let {
            stringResource(
                R.string.finance_loan_next_short,
                it.day.shortLabel(),
                formatMinor(it.amount, money.currency)
            )
        }
    ).joinToString(" · ")
}

/** What there is, and how recent that is. */
@Composable
private fun savingsText(savings: List<SavingOutlook>, money: Money, today: LocalDate): String {
    val total = remember(savings, money, today) {
        netWorthNow(savings.map { it.worth }, today, money::convert)
    }
    return listOfNotNull(
        formatMinor(total.total, money.currency),
        withoutRateText(total.unconverted),
        if (savings.any { it.isOld }) {
            stringResource(R.string.finance_savings_old)
        } else {
            // The oldest, as not all of it is of a later day.
            stringResource(
                R.string.finance_as_of,
                savings.minOf { it.worth.latest.day }.shortLabel()
            )
        }
    ).joinToString(" · ")
}

@Composable
private fun Planning(money: Money, plans: Plans, links: PlanLinks) {
    val today = rememberToday()
    val month = money.shownMonth(null, today)
    val used = remember(money, plans.budgets, month) {
        plans.budgets.takeIf { it.isNotEmpty() }
            ?.let { monthBudgets(it, money.month(month), money::convert) }
    }
    val worth = remember(money, plans.worth, today) {
        netWorthNow(plans.worth, today, money::convert)
    }
    // Those there are have rows of their own near the top.
    val hasLoans = plans.worth.any { it.holding?.kind?.isOwed == true }
    val hasSavings = plans.worth.any { it.holding?.kind in SAVED_KINDS }
    val count = PLAN_ITEMS + listOf(hasLoans, hasSavings).count { !it }
    SectionHeader(stringResource(R.string.finance_planning))
    Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
        PlanItem(
            index = 0,
            icon = Icons.Outlined.PieChart,
            title = stringResource(R.string.finance_budgets),
            text = if (used == null) {
                stringResource(R.string.finance_budgets_hint)
            } else {
                stringResource(
                    R.string.finance_budgets_in_month,
                    month.monthYearLabel(),
                    budgetsText(used)
                )
            },
            onClick = links.onOpenBudgets,
            count = count
        )
        val goals = plans.goals.size
        PlanItem(
            index = 1,
            icon = Icons.Outlined.Flag,
            title = stringResource(R.string.finance_goals),
            text = if (goals == 0) {
                stringResource(R.string.finance_goals_hint)
            } else {
                pluralStringResource(R.plurals.finance_goals_count, goals, goals)
            },
            onClick = links.onOpenGoals,
            count = count
        )
        PlanItem(
            index = 2,
            icon = Icons.Outlined.AccountBalanceWallet,
            title = stringResource(R.string.finance_net_worth),
            text = if (plans.worth.isEmpty()) {
                stringResource(R.string.finance_net_worth_hint)
            } else {
                listOfNotNull(
                    formatMinor(worth.total, money.currency),
                    withoutRateText(worth.unconverted)
                ).joinToString(" · ")
            },
            onClick = links.onOpenNetWorth,
            count = count
        )
        val payslips = plans.payslips.size
        PlanItem(
            index = 3,
            icon = Icons.Outlined.Payments,
            title = stringResource(R.string.finance_pay_title),
            text = if (payslips == 0) {
                stringResource(R.string.finance_pay_hint)
            } else {
                pluralStringResource(R.plurals.finance_pay_count, payslips, payslips)
            },
            onClick = links.onOpenPay,
            count = count
        )
        if (!hasLoans) {
            PlanItem(
                index = PLAN_ITEMS,
                icon = Icons.Outlined.RequestQuote,
                title = stringResource(R.string.finance_loans),
                text = stringResource(R.string.finance_loans_hint),
                onClick = links.onOpenLoans,
                count = count
            )
        }
        if (!hasSavings) {
            PlanItem(
                index = count - 1,
                icon = Icons.Outlined.Savings,
                title = stringResource(R.string.finance_savings),
                text = stringResource(R.string.finance_savings_hint),
                onClick = links.onOpenSavings,
                count = count
            )
        }
    }
}

/** A few words of why a total isn't all there is; the page it leads to says more. */
@Composable
internal fun withoutRateText(count: Int): String? = count.takeIf { it > 0 }
    ?.let { pluralStringResource(R.plurals.finance_without_rate, it, it) }

/** Those that are always there. */
private const val PLAN_ITEMS = 4

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PlanItem(
    index: Int,
    icon: ImageVector,
    title: String,
    text: String,
    onClick: () -> Unit,
    count: Int
) = SegmentedListItem(
    onClick = onClick,
    shapes = ListItemDefaults.segmentedShapes(index, count),
    colors = ListItemDefaults.segmentedColors(containerColor = MaterialTheme.colorScheme.surface),
    leadingContent = { Icon(icon, contentDescription = null) },
    supportingContent = { Text(text) }
) { Text(title, style = MaterialTheme.typography.titleMedium) }

@Composable
internal fun ImportStatementButton(
    onImport: (List<Uri>) -> Unit,
    onScan: (Uri) -> Unit,
    label: String = stringResource(R.string.finance_import),
    hint: String = stringResource(R.string.finance_import_hint)
) {
    var isOpen by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box {
            Button(onClick = { isOpen = true }, modifier = Modifier.fillMaxWidth()) {
                Text(label)
            }
            DocumentMenu(
                expanded = isOpen,
                onDismiss = { isOpen = false },
                onDocuments = onImport,
                onScan = onScan,
                // As many apps give a bank's file no proper type. What it is goes by its content.
                types = listOf("*/*"),
                chooseLabel = R.string.finance_choose_file
            )
        }
        Note(hint)
    }
}

@Composable
private fun Introduction(
    onImport: (List<Uri>) -> Unit,
    onScan: (Uri) -> Unit,
    onOpenNetWorth: () -> Unit,
    onRestore: () -> Unit
) {
    SheetTitle(stringResource(R.string.finance_intro_title))
    IntroductionLine(Icons.Outlined.PhoneAndroid, stringResource(R.string.finance_intro_phone))
    IntroductionLine(Icons.Outlined.Lock, stringResource(R.string.finance_intro_locked))
    IntroductionLine(Icons.Outlined.Save, stringResource(R.string.finance_intro_backup))
    ImportStatementButton(onImport, onScan)
    TextButton(onClick = onOpenNetWorth, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.finance_holding_add))
    }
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
            money = sampleMoney,
            plans = Plans(worth = sampleWorth),
            gaps = MaserGaps(missing = listOf(sampleSorted, sampleSorted)),
            suggestBackup = true,
            isImporting = false,
            fromMuse = 2,
            {}, {}, {}, {}, {}, {}, {},
            OverviewCards({}, {}, {}, {}), PlanLinks({}, {}, {}, {}, {}, {}), {}, {}
        )
    }
}

@ScreenPreviews
@Composable
private fun FinanceIntroductionPreview() {
    MaserPreview {
        FinanceOverview(
            emptyList(), null, Plans(), null, false, false,
            2, {}, {}, {}, {}, {}, {}, {},
            OverviewCards({}, {}, {}, {}), PlanLinks({}, {}, {}, {}, {}, {}), {}, {}
        )
    }
}
