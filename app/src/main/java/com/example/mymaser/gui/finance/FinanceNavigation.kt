package com.example.mymaser.gui.finance

import android.net.Uri
import android.os.Bundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.compose.navigation
import androidx.navigation.navArgument
import com.example.mymaser.R
import com.example.mymaser.finance.FinanceLock
import com.example.mymaser.finance.FinanceViewModel
import com.example.mymaser.finance.ImportSaved
import com.example.mymaser.finance.StatementImport
import com.example.mymaser.finance.data.DecidedTxns
import com.example.mymaser.finance.domain.Category
import com.example.mymaser.finance.domain.MonthPart
import com.example.mymaser.gui.ScreenTypes
import com.example.mymaser.gui.components.EntriesReviewSheet
import com.example.mymaser.history.EntryWarning
import com.example.mymaser.history.NewEntry
import com.example.mymaser.settings.MaserBasis
import java.time.YearMonth

private const val OVERVIEW = "finance/overview"
private const val IMPORT = "finance/import"
private const val ACCOUNT = "account"
private const val MONTH = "month"
private const val CATEGORY = "category"
private const val TXNS =
    "finance/transactions?$ACCOUNT={$ACCOUNT}&$MONTH={$MONTH}&$CATEGORY={$CATEGORY}"
private const val ALL_ACCOUNTS = -1L

/** The title of a page opened over the Finances tab, or null for any other screen. */
@StringRes
internal fun financePageTitle(route: String?): Int? = when (route) {
    IMPORT -> R.string.finance_import_title
    TXNS -> R.string.finance_transactions
    else -> null
}

/** Opens the tab at the statement being imported. */
internal fun NavHostController.openStatementImport() {
    navigate(IMPORT) { launchSingleTop = true }
}

private fun MonthPart.route() =
    "finance/transactions?$MONTH=$month&$CATEGORY=${category?.name.orEmpty()}"

private fun Bundle.monthPart(): MonthPart? = getString(MONTH)?.let {
    MonthPart(YearMonth.parse(it), Category.fromName(getString(CATEGORY)))
}

/** The ways from Finances into the maser records, which live outside it. */
internal class MaserLinks(
    val onCheck: (NewEntry) -> EntryWarning?,
    val onAdd: (List<NewEntry>) -> Unit,
    /** The user said that these transactions aren't for maser. */
    val onIgnored: (DecidedTxns) -> Unit
)

/** The Finances tab and its pages, each behind the lock. */
internal fun NavGraphBuilder.financeGraph(
    navController: NavHostController,
    viewModel: FinanceViewModel,
    maser: MaserLinks,
    onSaved: (ImportSaved) -> Unit
) = navigation(startDestination = OVERVIEW, route = ScreenTypes.Finances.route) {
    composable(OVERVIEW) {
        Gated(viewModel) { backup ->
            val accounts by viewModel.accounts.collectAsStateWithLifecycle()
            val money by viewModel.money.collectAsStateWithLifecycle()
            val gaps by viewModel.maserGaps.collectAsStateWithLifecycle()
            val suggestBackup by viewModel.suggestBackup.collectAsStateWithLifecycle()
            val import by viewModel.importer.state.collectAsStateWithLifecycle()
            val picker = rememberStatementPicker(viewModel::importUris)
            LaunchedEffect(money?.currencies, money?.firstDay) {
                money?.let { viewModel.loadRates(it.currencies, it.firstDay ?: return@let) }
            }
            MaserReview(viewModel, maser)
            FinanceOverview(
                accounts = accounts,
                money = money,
                gaps = gaps,
                suggestBackup = suggestBackup,
                isImporting = import != StatementImport.Idle,
                onContinueImport = navController::openStatementImport,
                onImport = picker,
                onOpenAccount = { navController.navigate("finance/transactions?$ACCOUNT=$it") },
                onOpenAll = { navController.navigate("finance/transactions") },
                onOpenPart = { navController.navigate(it.route()) },
                cards = OverviewCards(
                    onReviewMissing = { viewModel.reviewForMaser(gaps?.missing.orEmpty()) },
                    onIgnoreMissing = {
                        maser.onIgnored(viewModel.ignoreForMaser(gaps?.missing.orEmpty()))
                    },
                    onIgnoreSalaries = {
                        maser.onIgnored(viewModel.ignoreForMaser(gaps?.salaries.orEmpty()))
                    },
                    onBackUp = backup.onExport
                ),
                onRestore = backup.onRestore,
                onDeleteAll = viewModel::deleteAll
            )
        }
    }
    composable(IMPORT) {
        val importer = viewModel.importer
        val state by importer.state.collectAsStateWithLifecycle()
        LaunchedEffect(state == StatementImport.Idle) {
            if (state == StatementImport.Idle) navController.popBackStack(IMPORT, inclusive = true)
        }
        Gated(viewModel) {
            StatementImportScreen(
                state = state,
                onSkip = importer::skip,
                onChooseColumns = importer::chooseColumns,
                onUseColumns = importer::useColumns,
                onFixColumns = importer::fixColumns,
                onSetSigns = importer::setSigns,
                onChooseAccount = importer::chooseAccount,
                onNameAccount = importer::nameAccount,
                onSetAdded = importer::setAdded,
                onSave = { importer.save(it, onSaved) }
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
            navArgument(CATEGORY) { nullable = true }
        )
    ) { entry ->
        val accountId = entry.arguments?.getLong(ACCOUNT)?.takeIf { it != ALL_ACCOUNTS }
        val part = remember(entry) { entry.arguments?.monthPart() }
        Gated(viewModel) {
            val gaps by viewModel.maserGaps.collectAsStateWithLifecycle()
            val basis by viewModel.maserBasis.collectAsStateWithLifecycle()
            MaserReview(viewModel, maser)
            val accounts by viewModel.accounts.collectAsStateWithLifecycle()
            val txns by viewModel.txns.collectAsStateWithLifecycle()
            TransactionsScreen(
                txns = txns,
                accounts = accounts?.map { it.account },
                onlyAccount = accountId,
                onlyPart = part,
                recorded = gaps?.recorded.orEmpty(),
                basis = basis,
                actions = TxnActions(
                    onSetNote = viewModel::setNote,
                    onSetCategory = viewModel::setCategory,
                    onLetAppDecide = viewModel::letAppDecide,
                    onAddToMaser = { viewModel.reviewForMaser(listOf(it)) }
                ),
                onRename = viewModel::renameAccount,
                onDelete = {
                    // By name, so a second tap doesn't close the screen under it too.
                    navController.popBackStack(TXNS, inclusive = true)
                    viewModel.deleteAccount(it)
                }
            )
        }
    }
}

/** Behind the lock with the rest, as it shows what the statements say. */
@Composable
private fun MaserReview(viewModel: FinanceViewModel, maser: MaserLinks) {
    val entries by viewModel.maserReview.collectAsStateWithLifecycle()
    val basis by viewModel.maserBasis.collectAsStateWithLifecycle()
    EntriesReviewSheet(
        entries = entries ?: return,
        note = listOfNotNull(
            stringResource(R.string.finance_gap_note),
            stringResource(R.string.finance_gap_gross).takeIf { basis == MaserBasis.Gross }
        ).joinToString(" "),
        onCheck = maser.onCheck,
        onConfirm = maser.onAdd,
        onDismiss = viewModel::closeMaserReview
    )
}

@Composable
private fun rememberStatementPicker(onPicked: (List<Uri>) -> Unit): () -> Unit {
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
            onPicked(it)
        }
    // Any kind, as many apps give a bank's file no proper type. What it is goes by its content.
    return { launcher.launch(arrayOf("*/*")) }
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
