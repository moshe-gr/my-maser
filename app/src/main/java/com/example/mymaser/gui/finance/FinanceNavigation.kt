package com.example.mymaser.gui.finance

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import com.example.mymaser.finance.StatementImport
import com.example.mymaser.finance.data.SavedStatement
import com.example.mymaser.gui.ScreenTypes

private const val OVERVIEW = "finance/overview"
private const val IMPORT = "finance/import"
private const val ACCOUNT = "account"
private const val TXNS = "finance/transactions?$ACCOUNT={$ACCOUNT}"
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

/** The Finances tab and its pages, each behind the lock. */
internal fun NavGraphBuilder.financeGraph(
    navController: NavHostController,
    viewModel: FinanceViewModel,
    onSaved: (SavedStatement?) -> Unit
) = navigation(startDestination = OVERVIEW, route = ScreenTypes.Finances.route) {
    composable(OVERVIEW) {
        Gated(viewModel) { backup ->
            val accounts by viewModel.accounts.collectAsStateWithLifecycle()
            val suggestBackup by viewModel.suggestBackup.collectAsStateWithLifecycle()
            val import by viewModel.import.collectAsStateWithLifecycle()
            val picker = rememberStatementPicker(viewModel::importUris)
            FinanceOverview(
                accounts = accounts,
                suggestBackup = suggestBackup,
                isImporting = import != StatementImport.Idle,
                onContinueImport = navController::openStatementImport,
                onImport = picker,
                onOpenAccount = { navController.navigate("finance/transactions?$ACCOUNT=$it") },
                onOpenAll = { navController.navigate("finance/transactions") },
                onBackUp = backup.onExport,
                onRestore = backup.onRestore,
                onDeleteAll = viewModel::deleteAll
            )
        }
    }
    composable(IMPORT) {
        val state by viewModel.import.collectAsStateWithLifecycle()
        LaunchedEffect(state == StatementImport.Idle) {
            if (state == StatementImport.Idle) navController.popBackStack(IMPORT, inclusive = true)
        }
        Gated(viewModel) {
            StatementImportScreen(
                state = state,
                onSkip = viewModel::skip,
                onSetColumns = viewModel::setColumns,
                onFixColumns = viewModel::fixColumns,
                onChooseAccount = viewModel::chooseAccount,
                onNameAccount = viewModel::nameAccount,
                onSetAdded = viewModel::setAdded,
                onSave = { viewModel.saveImport(it, onSaved) }
            )
        }
    }
    composable(
        TXNS,
        arguments = listOf(
            navArgument(ACCOUNT) {
                type = NavType.LongType
                defaultValue = ALL_ACCOUNTS
            }
        )
    ) { entry ->
        val accountId = entry.arguments?.getLong(ACCOUNT)?.takeIf { it != ALL_ACCOUNTS }
        Gated(viewModel) {
            val accounts by viewModel.accounts.collectAsStateWithLifecycle()
            val txns by viewModel.txns.collectAsStateWithLifecycle()
            TransactionsScreen(
                txns = txns,
                accounts = accounts?.map { it.account },
                onlyAccount = accountId,
                onSetNote = viewModel::setNote,
                onRename = viewModel::renameAccount,
                onDelete = {
                    navController.popBackStack()
                    viewModel.deleteAccount(it)
                }
            )
        }
    }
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
        work = work,
        onStepDone = { step = null },
        onExport = viewModel::export,
        onRead = viewModel::readBackup,
        onRestore = viewModel::restore,
        onDone = viewModel::backupDone
    )
}
