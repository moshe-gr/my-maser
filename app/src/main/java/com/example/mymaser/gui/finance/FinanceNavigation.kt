package com.example.mymaser.gui.finance

import android.os.Bundle
import androidx.activity.compose.LocalActivity
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.compose.navigation
import androidx.navigation.navArgument
import com.example.mymaser.R
import com.example.mymaser.finance.FinanceLock
import com.example.mymaser.finance.StatementImport
import com.example.mymaser.finance.data.DocumentDetail
import com.example.mymaser.finance.data.FinanceDao
import com.example.mymaser.finance.domain.Category
import com.example.mymaser.finance.domain.CategoryFlow
import com.example.mymaser.finance.domain.Money
import com.example.mymaser.finance.domain.MonthPart
import com.example.mymaser.finance.domain.Payment
import com.example.mymaser.finance.domain.PaymentFilter
import com.example.mymaser.finance.domain.PaymentTime
import com.example.mymaser.finance.domain.Plans
import com.example.mymaser.finance.domain.SortedTxn
import com.example.mymaser.finance.domain.alikeOf
import com.example.mymaser.finance.domain.missingPayslips
import com.example.mymaser.finance.domain.missingStatements
import com.example.mymaser.gui.ScreenTypes
import com.example.mymaser.gui.components.EntriesReviewSheet
import com.example.mymaser.gui.components.rememberToday
import com.example.mymaser.mailbox.MailboxStatus
import com.example.mymaser.preferences.MaserBasis
import java.time.YearMonth
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

private const val OVERVIEW = "finance/overview"
private const val IMPORT = "finance/import"
private const val ACCOUNT = "account"
private const val MONTH = "month"
private const val FLOW = "flow"
private const val CATEGORY = "category"
private const val TXNS =
    "finance/transactions?$ACCOUNT={$ACCOUNT}&$MONTH={$MONTH}&$FLOW={$FLOW}&$CATEGORY={$CATEGORY}"
private const val ALL_ACCOUNTS = -1L
private const val UNSORTED = "finance/unsorted"
private const val BUDGETS = "finance/budgets"
private const val GOALS = "finance/goals"
private const val NET_WORTH = "finance/worth"
private const val HOLDING = "$NET_WORTH/{$ACCOUNT}"
private const val LOAN_PAYMENTS = "$HOLDING/payments"
private const val LOANS = "finance/loans"
private const val WRONG = "wrong"
private const val LOANS_PAYMENTS = "$LOANS/payments?$WRONG={$WRONG}"
private const val SAVINGS = "finance/savings"
private const val DEPOSITS = "$SAVINGS/deposits"
private const val PAY = "finance/pay"
private const val PAYSLIP = "$PAY/{$ACCOUNT}"
private const val INBOX = "finance/inbox"
private const val ASK = "finance/ask"

/** The title of a page opened over the Finances tab, or null for any other screen. */
@StringRes
internal fun financePageTitle(route: String?): Int? = when (route) {
    IMPORT -> R.string.finance_import_title
    TXNS -> R.string.finance_transactions
    UNSORTED -> R.string.finance_unsorted_title
    BUDGETS -> R.string.finance_budgets
    GOALS -> R.string.finance_goals
    NET_WORTH, HOLDING -> R.string.finance_net_worth
    LOANS -> R.string.finance_loans
    LOAN_PAYMENTS, LOANS_PAYMENTS -> R.string.finance_payments_title
    SAVINGS -> R.string.finance_savings
    DEPOSITS -> R.string.finance_deposits_title
    PAY, PAYSLIP -> R.string.finance_pay_title
    INBOX -> R.string.inbox_title
    ASK -> R.string.inbox_ask
    else -> null
}

/** Opens the tab at the statement being imported. */
internal fun NavHostController.openStatementImport() = openOnce(IMPORT)

/** Opens the tab at what Muse sent. */
internal fun NavHostController.openInbox() = openOnce(INBOX)

/** Where the loans are that were just saved. Not when the user went elsewhere. */
internal fun NavHostController.showLoans() {
    val route = currentDestination?.route
    if (route != IMPORT && route != OVERVIEW) return
    popBackStack(IMPORT, inclusive = true)
    openOnce(LOANS)
}

/** A second tap before the page is there doesn't open it twice. */
private fun NavHostController.openOnce(route: String) = navigate(route) { launchSingleTop = true }

/** An empty category is what has none, and without one it's all of them. */
private fun MonthPart.route() = "finance/transactions?$MONTH=$month&$FLOW=${flow.name}" +
    categories.joinToString("") { "&$CATEGORY=${it?.name.orEmpty()}" }

private fun Bundle.monthPart(): MonthPart? {
    val month = getString(MONTH) ?: return null
    val flow = getString(FLOW) ?: return null
    return MonthPart(
        YearMonth.parse(month),
        CategoryFlow.valueOf(flow),
        setOfNotNull(getString(CATEGORY)).map(Category::fromName).toSet()
    )
}

/** The Finances tab and its pages, each behind the lock. */
internal fun NavGraphBuilder.financeGraph(
    navController: NavHostController,
    viewModel: FinanceViewModel,
    onOpenSettings: () -> Unit,
    /** Looks for income and donations in the file that Muse sent by this id. */
    onReadForRecords: (String) -> Unit
) = navigation(startDestination = OVERVIEW, route = ScreenTypes.Finances.route) {
    composable(OVERVIEW) {
        Gated(viewModel) { backup ->
            val accounts by viewModel.accounts.collectAsStateWithLifecycle()
            val money by viewModel.money.collectAsStateWithLifecycle()
            val plans by viewModel.plans.collectAsStateWithLifecycle()
            val gaps by viewModel.maserGaps.collectAsStateWithLifecycle()
            val suggestBackup by viewModel.suggestBackup.collectAsStateWithLifecycle()
            val import by viewModel.importer.state.collectAsStateWithLifecycle()
            val mailbox by viewModel.inbox.status.collectAsStateWithLifecycle()
            val waiting by viewModel.inbox.waiting.collectAsStateWithLifecycle()
            LoadRates(viewModel, money, plans)
            MaserReview(viewModel)
            FinanceOverview(
                accounts = accounts,
                money = money,
                plans = plans,
                gaps = gaps,
                suggestBackup = suggestBackup,
                isImporting = import != StatementImport.Idle,
                fromMuse = waiting.orEmpty().size
                    .takeIf { it > 0 || mailbox is MailboxStatus.Connected },
                onContinueImport = navController::openStatementImport,
                onImport = viewModel::importUris,
                onScan = viewModel::importScan,
                onOpenAccount = { navController.openOnce("finance/transactions?$ACCOUNT=$it") },
                onOpenAll = { navController.openOnce("finance/transactions") },
                onOpenPart = { navController.openOnce(it.route()) },
                onOpenUnsorted = { navController.openOnce(UNSORTED) },
                cards = OverviewCards(
                    onReviewMissing = { viewModel.reviewForMaser(gaps?.missing.orEmpty()) },
                    onIgnoreMissing = { viewModel.ignoreForMaser(gaps?.missing.orEmpty()) },
                    onIgnoreSalaries = { viewModel.ignoreForMaser(gaps?.salaries.orEmpty()) },
                    onBackUp = backup.onExport,
                    onOpenInbox = navController::openInbox
                ),
                planLinks = PlanLinks(
                    onOpenBudgets = { navController.openOnce(BUDGETS) },
                    onOpenGoals = { navController.openOnce(GOALS) },
                    onOpenNetWorth = { navController.openOnce(NET_WORTH) },
                    onOpenPay = { navController.openOnce(PAY) },
                    onOpenLoans = { navController.openOnce(LOANS) },
                    onOpenSavings = { navController.openOnce(SAVINGS) }
                ),
                onRestore = backup.onRestore,
                onDeleteAll = viewModel::deleteAll
            )
        }
    }
    composable(IMPORT) {
        val importer = viewModel.importer
        val state by importer.state.collectAsStateWithLifecycle()
        val progress by importer.progress.collectAsStateWithLifecycle()
        val isAiOn by viewModel.isAiOn.collectAsStateWithLifecycle()
        val plans by viewModel.plans.collectAsStateWithLifecycle()
        LaunchedEffect(state == StatementImport.Idle) {
            if (state == StatementImport.Idle) navController.popBackStack(IMPORT, inclusive = true)
        }
        Gated(viewModel) {
            StatementImportScreen(
                state = state,
                progress = progress,
                isAiOn = isAiOn,
                onSkip = importer::skip,
                choose = ChooseActions(
                    onChoose = importer::choosePage,
                    onDone = importer::useChosen,
                    onBack = importer::backToPhone
                ),
                cover = CoverActions(
                    onChooseKind = importer::choosePageKind,
                    onCover = importer::cover,
                    onUncover = importer::uncover,
                    onShow = importer::showPage,
                    onLeaveOut = importer::leaveOut,
                    onLeaveOutOthers = importer::leaveOutOthers,
                    onChooseAgain = importer::chooseAgain,
                    onSend = importer::sendPages,
                    onOpenSettings = onOpenSettings,
                    onBackToPhone = importer::backToPhone
                ),
                onChooseColumns = importer::chooseColumns,
                onUseColumns = importer::useColumns,
                onFixColumns = importer::fixColumns,
                onSetSigns = importer::setSigns,
                onChooseAccount = importer::chooseAccount,
                onNameAccount = importer::nameAccount,
                onSetAdded = importer::setAdded,
                onSave = { importer.save(it, viewModel::importSaved) },
                holdings = plans?.worth?.mapNotNull { it.holding },
                loans = LoanActions(
                    onChoosePaper = importer::chooseLoanPaper,
                    onChange = importer::changeLoan,
                    onAdd = importer::addLoan,
                    onSave = { importer.saveLoans(viewModel::importSaved) }
                ),
                payslips = plans?.payslips,
                payslip = PayslipActions(
                    onChange = importer::changePayslip,
                    onReplace = importer::replacePayslip,
                    onSave = { importer.savePayslip(viewModel::importSaved) }
                ),
                saving = SavingActions(
                    onChange = importer::changeSaving,
                    onSave = { importer.saveSaving(viewModel::importSaved) }
                ),
                again = ReadAgainActions(importer::readAs, importer::useGemini)
            )
        }
    }
    composable(
        TXNS,
        arguments = listOf(
            navArgument(ACCOUNT) {
                type = NavType.LongType
                defaultValue = ALL_ACCOUNTS
            },
            navArgument(MONTH) { nullable = true },
            navArgument(FLOW) { nullable = true },
            navArgument(CATEGORY) { nullable = true }
        )
    ) { entry ->
        val accountId = entry.arguments?.getLong(ACCOUNT)?.takeIf { it != ALL_ACCOUNTS }
        val part = remember(entry) { entry.arguments?.monthPart() }
        Gated(viewModel) {
            val gaps by viewModel.maserGaps.collectAsStateWithLifecycle()
            val basis by viewModel.maserBasis.collectAsStateWithLifecycle()
            MaserReview(viewModel)
            val accounts by viewModel.accounts.collectAsStateWithLifecycle()
            val txns by viewModel.txns.collectAsStateWithLifecycle()
            val money by viewModel.money.collectAsStateWithLifecycle()
            val paid by viewModel.paidLoans.collectAsStateWithLifecycle()
            TransactionsScreen(
                txns = txns,
                money = money,
                accounts = accounts?.map { it.account },
                onlyAccount = accountId,
                part = part,
                recorded = gaps?.recorded.orEmpty(),
                paid = paid.orEmpty(),
                basis = basis,
                actions = viewModel.txnActions(),
                more = rememberMore(viewModel, accountId) { observeMoreOfAccount(it) },
                onRename = viewModel::renameAccount,
                onDelete = {
                    // By name, so a second tap doesn't close the screen under it too.
                    navController.popBackStack(TXNS, inclusive = true)
                    viewModel.deleteAccount(it)
                }
            )
        }
    }
    composable(UNSORTED) {
        Gated(viewModel) {
            val money by viewModel.money.collectAsStateWithLifecycle()
            UnsortedScreen(money, viewModel::setCategory)
        }
    }
    planPages(navController, viewModel)
    payPages(navController, viewModel)
    musePages(navController, viewModel, onOpenSettings, onReadForRecords)
}

private fun FinanceViewModel.txnActions() = TxnActions(
    onSetNote = ::setNote,
    onSetCategory = ::setCategory,
    onLetAppDecide = ::letAppDecide,
    onAddToMaser = { reviewForMaser(listOf(it)) },
    moreOfTxn = { id -> more { it.observeMoreOfTxn(id) } }
)

/** What Muse sent, and what it's asked for. */
private fun NavGraphBuilder.musePages(
    navController: NavHostController,
    viewModel: FinanceViewModel,
    onOpenSettings: () -> Unit,
    onReadForRecords: (String) -> Unit
) {
    val inbox = viewModel.inbox
    composable(INBOX) {
        Gated(viewModel) {
            val state by inbox.state.collectAsStateWithLifecycle()
            val status by inbox.status.collectAsStateWithLifecycle()
            val requests by inbox.requests.collectAsStateWithLifecycle()
            val check by inbox.check.collectAsStateWithLifecycle()
            val isChecking by inbox.isChecking.collectAsStateWithLifecycle()
            val isSaving by inbox.isSaving.collectAsStateWithLifecycle()
            val activity = LocalActivity.current
            LifecycleStartEffect(inbox) {
                onStopOrDispose { if (activity?.isChangingConfigurations != true) inbox.closed() }
            }
            val openSettings by rememberUpdatedState(onOpenSettings)
            val readForRecords by rememberUpdatedState(onReadForRecords)
            // The same ones each time, or every line would be drawn anew with whatever changes.
            val actions = remember(inbox, navController) {
                InboxActions(
                    onCheck = inbox::checkNow,
                    onAsk = {
                        inbox.askAnew()
                        navController.openOnce(ASK)
                    },
                    onCancelRequest = inbox::cancel,
                    onReviewEntries = inbox::reviewEntries,
                    onReview = inbox::review,
                    onReadForRecords = { readForRecords(it) },
                    onDismiss = inbox::dismiss,
                    onSaveReady = inbox::saveReady,
                    onOpenSettings = { openSettings() }
                )
            }
            EntriesOfMuse(viewModel)
            InboxScreen(
                state,
                MailboxView(
                    status,
                    requests.orEmpty(),
                    check,
                    isChecking,
                    isSaving
                ),
                actions
            )
        }
    }
    composable(ASK) {
        Planned(viewModel) { money, plans ->
            val work by inbox.asking.collectAsStateWithLifecycle()
            LaunchedEffect(work.isSent) {
                if (!work.isSent) return@LaunchedEffect
                navController.popBackStack(ASK, inclusive = true)
                inbox.askAnew()
            }
            val today = rememberToday()
            val missing = remember(money, plans.payslips, today) {
                missingPayslips(plans.payslips, today) +
                    missingStatements(money.accounts, money.statements, today)
            }
            AskMuseScreen(missing, work, inbox::ask)
        }
    }
}

/** Income and donations that Muse sent, none of which is added without the user. */
@Composable
private fun EntriesOfMuse(viewModel: FinanceViewModel) {
    val entries by viewModel.inbox.entriesReview.collectAsStateWithLifecycle()
    EntriesReviewSheet(
        entries = entries ?: return,
        note = stringResource(R.string.inbox_entries_note),
        onCheck = viewModel::check,
        onConfirm = viewModel.inbox::saveEntries,
        onDismiss = viewModel.inbox::closeEntries
    )
}

/** The pages for planning ahead, each reached from the overview. */
private fun NavGraphBuilder.planPages(
    navController: NavHostController,
    viewModel: FinanceViewModel
) {
    val planner = viewModel.planner
    composable(BUDGETS) {
        Planned(viewModel) { money, plans ->
            BudgetsScreen(
                money,
                plans.budgets,
                BudgetActions(onSet = planner::setBudget, onRemove = planner::removeBudget)
            )
        }
    }
    composable(GOALS) {
        Planned(viewModel) { money, plans ->
            GoalsScreen(
                plans.goals,
                money.currency,
                GoalActions(
                    onSave = planner::saveGoal,
                    onAdd = planner::addToGoal,
                    onDelete = planner::deleteGoal
                )
            )
        }
    }
    composable(NET_WORTH) {
        Planned(viewModel) { money, plans ->
            NetWorthScreen(
                money,
                plans.worth,
                onOpenAccount = { navController.openOnce("finance/transactions?$ACCOUNT=$it") },
                onOpenHolding = { navController.openOnce("$NET_WORTH/$it") },
                onAdd = planner::addHolding
            )
        }
    }
    composable(LOANS) {
        Planned(viewModel) { money, plans ->
            val payments by viewModel.payments.collectAsStateWithLifecycle()
            LoansScreen(
                money,
                plans,
                remember(payments) { payments.orEmpty().map { it.payment } },
                onOpen = { navController.openOnce("$NET_WORTH/$it") },
                onOpenPayments = { navController.openOnce("$LOANS/payments?$WRONG=$it") },
                onImport = viewModel::importUris,
                onScan = viewModel::importScan,
                onAdd = planner::addHolding
            )
        }
    }
    composable(SAVINGS) {
        Planned(viewModel) { money, plans ->
            SavingsScreen(
                money,
                plans,
                onOpen = { navController.openOnce("$NET_WORTH/$it") },
                onOpenDeposits = { navController.openOnce(DEPOSITS) },
                onAdd = planner::addHolding
            )
        }
    }
    composable(
        HOLDING,
        arguments = listOf(navArgument(ACCOUNT) { type = NavType.LongType })
    ) { entry ->
        val id = entry.arguments?.getLong(ACCOUNT)
        Planned(viewModel) { _, plans ->
            val worth = plans.worth.firstOrNull { it.holding?.id == id }
            val holding = worth?.holding
            if (holding == null) {
                // Deleted since, as with all the data, or on the same page opened twice.
                LaunchedEffect(Unit) { navController.popBackStack(HOLDING, inclusive = true) }
                return@Planned
            }
            val payments by viewModel.payments.collectAsStateWithLifecycle()
            HoldingScreen(
                holding,
                worth,
                plans.loanTerms.firstOrNull { it.holdingId == id },
                plans.schedules.firstOrNull { it.plan.holdingId == id },
                plans.loanDetails.firstOrNull { it.holdingId == id },
                rememberMore(viewModel, id) { observeMoreOfHolding(it) },
                plans,
                HoldingActions(
                    onSetBalance = planner::setBalance,
                    onDeleteBalance = { planner.deleteBalance(holding, it) },
                    onRemoveSchedule = { planner.deleteLoanPlan(holding) },
                    onChange = { name, terms, details ->
                        planner.changeHolding(holding, name, terms, details)
                    },
                    onDescribe = { typed, others ->
                        planner.describeHolding(holding, typed, others)
                    },
                    onLink = planner::linkFund,
                    onDelete = {
                        navController.popBackStack(HOLDING, inclusive = true)
                        planner.deleteHolding(holding)
                    }
                ),
                hasPayments = remember(payments, id) {
                    payments.orEmpty().any { it.payment.holdingId == id }
                },
                onOpenPayments = { navController.openOnce("$NET_WORTH/${holding.id}/payments") }
            )
        }
    }
    paymentPages(navController, viewModel)
}

/** All the payments of one loan, of all loans, and into the funds. */
private fun NavGraphBuilder.paymentPages(
    navController: NavHostController,
    viewModel: FinanceViewModel
) {
    composable(
        LOAN_PAYMENTS,
        arguments = listOf(navArgument(ACCOUNT) { type = NavType.LongType })
    ) { entry ->
        val id = entry.arguments?.getLong(ACCOUNT) ?: return@composable
        // It's opened from the loan's page, which is all there would be to open of it.
        Payments(viewModel, PaymentsOf.Loan(id), onOpen = null)
    }
    composable(
        LOANS_PAYMENTS,
        arguments = listOf(
            navArgument(WRONG) {
                type = NavType.BoolType
                defaultValue = false
            }
        )
    ) { entry ->
        val first = LOOK_INTO.takeIf { entry.arguments?.getBoolean(WRONG) == true }
        Payments(viewModel, PaymentsOf.Loans, first) { payment ->
            payment.holdingId?.let { navController.openOnce("$NET_WORTH/$it") }
        }
    }
    composable(DEPOSITS) {
        Payments(viewModel, PaymentsOf.Deposits) { payment ->
            payment.payslipId?.let { navController.openOnce("$PAY/$it") }
        }
    }
}

@Composable
private fun Payments(
    viewModel: FinanceViewModel,
    of: PaymentsOf,
    first: PaymentFilter? = null,
    onOpen: ((Payment) -> Unit)?
) = Planned(viewModel) { money, plans ->
    val payments by viewModel.payments.collectAsStateWithLifecycle()
    var txnId by rememberSaveable { mutableStateOf<Long?>(null) }
    PaymentsScreen(
        of,
        payments,
        money,
        plans,
        onOpen,
        onOpenTxn = { txnId = it },
        first = first ?: PaymentFilter(time = PaymentTime.Ahead)
    )
    // Kept open when its category is changed, though it may have paid nothing then.
    val sorted = remember(money, txnId) { money.sorted.firstOrNull { it.txn.id == txnId } }
    sorted?.let { PaidBy(viewModel, money, it) { txnId = null } }
    MaserReview(viewModel)
}

/** The transaction that paid a loan, over the page it's opened from. */
@Composable
private fun PaidBy(
    viewModel: FinanceViewModel,
    money: Money,
    sorted: SortedTxn,
    onDismiss: () -> Unit
) {
    val gaps by viewModel.maserGaps.collectAsStateWithLifecycle()
    val basis by viewModel.maserBasis.collectAsStateWithLifecycle()
    val paid by viewModel.paidLoans.collectAsStateWithLifecycle()
    TxnSheet(
        sorted = sorted,
        account = money.accounts.firstOrNull { it.id == sorted.txn.accountId },
        isRecorded = sorted.txn.id in gaps?.recorded.orEmpty(),
        paid = paid?.get(sorted.txn.id).orEmpty(),
        basis = basis,
        actions = viewModel.txnActions(),
        onDismiss = onDismiss
    )
}

/** The pay of each year, and a payslip of it. */
private fun NavGraphBuilder.payPages(
    navController: NavHostController,
    viewModel: FinanceViewModel
) {
    val planner = viewModel.planner
    composable(PAY) {
        Planned(viewModel) { _, plans ->
            PayScreen(
                plans.payslips,
                onOpen = { navController.openOnce("$PAY/$it") },
                onOpenDeposits = { navController.openOnce(DEPOSITS) }
            )
        }
    }
    composable(
        PAYSLIP,
        arguments = listOf(navArgument(ACCOUNT) { type = NavType.LongType })
    ) { entry ->
        val id = entry.arguments?.getLong(ACCOUNT)
        Planned(viewModel) { _, plans ->
            val payslip = plans.payslips.firstOrNull { it.payslip.id == id }
            if (payslip == null) {
                LaunchedEffect(Unit) { navController.popBackStack(PAYSLIP, inclusive = true) }
                return@Planned
            }
            val others = remember(plans, payslip) { alikeOf(payslip.payslip, plans.payslips) }
            PayslipScreen(
                payslip,
                rememberMore(viewModel, id) { observeMoreOfPayslip(it) },
                plans.people,
                others.size,
                onSetOwner = { owner, onlyThis ->
                    planner.setPayslipOwner(payslip.payslip, owner, others, onlyThis)
                },
                onSave = {
                    navController.popBackStack(PAYSLIP, inclusive = true)
                    planner.changePayslip(payslip.payslip.id, it)
                },
                onDelete = {
                    navController.popBackStack(PAYSLIP, inclusive = true)
                    planner.deletePayslip(payslip.payslip.id)
                }
            )
        }
    }
}

/** What else a document said of the thing with this [id], if it's of one. */
@Composable
private fun rememberMore(
    viewModel: FinanceViewModel,
    id: Long?,
    query: FinanceDao.(Long) -> Flow<List<DocumentDetail>>
): List<DocumentDetail> {
    val more by remember(id) {
        if (id == null) emptyFlow() else viewModel.more { it.query(id) }
    }.collectAsStateWithLifecycle(emptyList())
    return more
}

/** Behind the lock, once what's planned was read. */
@Composable
private fun Planned(viewModel: FinanceViewModel, content: @Composable (Money, Plans) -> Unit) =
    Gated(viewModel) {
        val money by viewModel.money.collectAsStateWithLifecycle()
        val plans by viewModel.plans.collectAsStateWithLifecycle()
        LoadRates(viewModel, money, plans)
        content(money ?: return@Gated, plans ?: return@Gated)
    }

@Composable
private fun LoadRates(viewModel: FinanceViewModel, money: Money?, plans: Plans?) {
    val used = money?.currencies.orEmpty() + plans?.currencies.orEmpty() +
        setOfNotNull(money?.currency)
    val today = rememberToday()
    val since = listOfNotNull(money?.firstDay, plans?.ratesFrom(today)).minOrNull()
    LaunchedEffect(used, since) { viewModel.loadRates(used, since ?: return@LaunchedEffect) }
}

/** Behind the lock with the rest, as it shows what the statements say. */
@Composable
private fun MaserReview(viewModel: FinanceViewModel) {
    val entries by viewModel.maserReview.collectAsStateWithLifecycle()
    val basis by viewModel.maserBasis.collectAsStateWithLifecycle()
    EntriesReviewSheet(
        entries = entries ?: return,
        note = listOfNotNull(
            stringResource(R.string.finance_gap_note),
            stringResource(R.string.finance_gap_gross).takeIf { basis == MaserBasis.Gross }
        ).joinToString(" "),
        onCheck = viewModel::check,
        onConfirm = viewModel::saveMaserReview,
        onDismiss = viewModel::closeMaserReview
    )
}

/** The ways into the backup dialogs. */
internal class BackupActions(val onExport: () -> Unit, val onRestore: () -> Unit)

@Composable
private fun Gated(viewModel: FinanceViewModel, content: @Composable (BackupActions) -> Unit) {
    val access by viewModel.access.collectAsStateWithLifecycle()
    val work by viewModel.backup.collectAsStateWithLifecycle()
    var step by rememberSaveable { mutableStateOf<BackupStep?>(null) }
    FinanceGate(
        access = access,
        onOpen = viewModel::open,
        onRestore = { step = BackupStep.Restore },
        onDeleteAll = viewModel::deleteAll
    ) {
        content(
            BackupActions(
                onExport = { step = BackupStep.Export },
                onRestore = { step = BackupStep.Restore }
            )
        )
    }
    BackupDialogs(
        isUnlocked = FinanceLock.instance.isUnlocked,
        step = step,
        draft = viewModel.backupDraft,
        work = work,
        onStepDone = { step = null },
        onExport = viewModel::export,
        onRead = viewModel::readBackup,
        onRestore = viewModel::restore,
        onDone = viewModel::backupDone
    )
}
