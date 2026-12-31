package com.example.mymaser.gui.screens

import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.mymaser.R
import com.example.mymaser.document.SentToGemini
import com.example.mymaser.finance.StatementFile
import com.example.mymaser.gui.ScreenTypes
import com.example.mymaser.gui.components.RemindersOffDialog
import com.example.mymaser.gui.finance.FinanceViewModel
import com.example.mymaser.gui.finance.SecureWindow
import com.example.mymaser.gui.finance.UnsavedDialog
import com.example.mymaser.gui.finance.financeGraph
import com.example.mymaser.gui.finance.financePageTitle
import com.example.mymaser.gui.finance.openInbox
import com.example.mymaser.gui.finance.openStatementImport
import com.example.mymaser.gui.finance.showLoans
import com.example.mymaser.gui.viewmodels.ChatViewModel
import com.example.mymaser.gui.viewmodels.EntryFormViewModel
import com.example.mymaser.gui.viewmodels.HistoryViewModel
import com.example.mymaser.gui.viewmodels.HomeViewModel
import com.example.mymaser.gui.viewmodels.ImportViewModel
import com.example.mymaser.gui.viewmodels.TaxCreditViewModel
import com.example.mymaser.records.Notices

private fun NavDestination?.isOn(screen: ScreenTypes) =
    this?.hierarchy?.any { it.route == screen.route } == true

/**
 * The bars, the screens between them and what opens over any of them. The only screen outside
 * Finances that knows of it.
 */
@Composable
fun MainScreen(
    navigationViewModel: NavigationViewModel = viewModel(),
    importViewModel: ImportViewModel = viewModel(factory = ImportViewModel.Factory),
    financeViewModel: FinanceViewModel = viewModel(factory = FinanceViewModel.Factory),
    homeViewModel: HomeViewModel = viewModel(),
    historyViewModel: HistoryViewModel = viewModel(),
    formViewModel: EntryFormViewModel = viewModel(),
    taxViewModel: TaxCreditViewModel = viewModel(),
    chatViewModel: ChatViewModel = viewModel()
) {
    val navController = rememberNavController()
    val context = LocalContext.current
    val addingDonation = rememberSaveable { mutableStateOf(true) }
    val models = remember {
        MainModels(
            navigationViewModel,
            importViewModel,
            homeViewModel,
            historyViewModel,
            formViewModel,
            taxViewModel,
            chatViewModel
        )
    }
    val navigator = remember(navController, context) {
        MainNavigator(navController, context, models, addingDonation)
    }
    val notices = Notices.instance
    val snackbarHostState = remember { SnackbarHostState() }
    val backStackEntry by navController.currentBackStackEntryAsState()
    val destination = backStackEntry?.destination
    val onForm = destination?.route == ADD_ROUTE
    val financeTitle = financePageTitle(destination?.route)
    val current = ScreenTypes.entries.firstOrNull { destination.isOn(it) } ?: ScreenTypes.Home
    // Until it's known which screen comes back, it may be Finances.
    val visible by navController.visibleEntries.collectAsStateWithLifecycle()
    SecureWindow(
        isSecure = destination == null || current == ScreenTypes.Finances ||
            // It's still seen while the next screen takes its place.
            visible.any { it.destination.isOn(ScreenTypes.Finances) }
    )
    val backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher

    NavigationRequests(
        navigationViewModel = navigationViewModel,
        importViewModel = importViewModel,
        onOpenForm = navigator::openForm,
        onOpenTab = navigator::openRequested
    )

    val openStatement by financeViewModel.importer.openImport.collectAsStateWithLifecycle()
    LaunchedEffect(openStatement) {
        if (!openStatement) return@LaunchedEffect
        navigator.openTab(ScreenTypes.Finances)
        navController.openStatementImport()
        financeViewModel.importer.opened()
    }
    val openLoans by financeViewModel.openLoans.collectAsStateWithLifecycle()
    val isPageKnown = destination != null
    LaunchedEffect(openLoans, isPageKnown) {
        if (!openLoans || !isPageKnown) return@LaunchedEffect
        navController.showLoans()
        financeViewModel.loansOpened()
    }

    val openInbox by navigationViewModel.inboxRequest.collectAsStateWithLifecycle()
    LaunchedEffect(openInbox) {
        if (!openInbox) return@LaunchedEffect
        navigator.openTab(ScreenTypes.Finances)
        navController.openInbox()
        navigationViewModel.consumeInbox()
    }

    ImportReview(
        importViewModel,
        onOpenInFinances = { files ->
            financeViewModel.importFiles(
                files.map {
                    val sent = if (it.wasSent) SentToGemini.Documents else SentToGemini.Nothing
                    StatementFile(
                        listOf(it.file.bytes),
                        name = null,
                        sent = sent,
                        itemId = it.museItem
                    )
                }
            )
        },
        onOpenSettings = navigator::openSettings
    )
    ChatReview(chatViewModel)

    val remindersOff by notices.remindersOff.collectAsStateWithLifecycle()
    var sayingRemindersOff by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(remindersOff) {
        if (!remindersOff) return@LaunchedEffect
        sayingRemindersOff = true
        notices.consumeRemindersOff()
    }
    if (sayingRemindersOff) {
        RemindersOffDialog(
            onEnable = homeViewModel::enableReminders,
            onDismiss = { sayingRemindersOff = false }
        )
    }
    ShowNotices(notices, snackbarHostState)

    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    LaunchedEffect(destination?.route) { scrollBehavior.state.contentOffset = 0f }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            MainTopBar(
                title = stringResource(
                    when {
                        financeTitle != null -> financeTitle
                        onForm && navigator.isAddingDonation -> R.string.add_donation
                        onForm -> R.string.add_income
                        current == ScreenTypes.Home -> R.string.app_name
                        current == ScreenTypes.Ask -> R.string.chat_title
                        else -> current.label
                    }
                ),
                onForm = onForm || financeTitle != null,
                scrollBehavior = scrollBehavior,
                onBack = {
                    // As the back gesture, so an import asks before it's given up.
                    if (financeTitle != null) {
                        backDispatcher?.onBackPressed()
                    } else {
                        navController.popBackStack()
                    }
                },
                onOpenSettings = navigator::openSettings
            )
        },
        bottomBar = {
            MainBottomBar(
                visible = !onForm && financeTitle == null,
                current = current,
                onSelect = navigator::openTab
            )
        },
        floatingActionButton = {
            AddEntryButton(
                visible = !onForm && current == ScreenTypes.History,
                onClick = { navigator.openForm(isDonation = true) }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        MainNavigation(
            models = models,
            navigator = navigator,
            finances = {
                financeGraph(
                    navController,
                    financeViewModel,
                    onOpenSettings = navigator::openSettings,
                    onReadForRecords = importViewModel::readFromMuse
                )
            },
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding)
                .imePadding()
        )
    }

    // On every screen, as the user may have left Finances by now.
    val hasUnsaved by financeViewModel.hasUnsaved.collectAsStateWithLifecycle()
    if (hasUnsaved) {
        UnsavedDialog(
            onRetry = financeViewModel::retryUnsaved,
            onGiveUp = financeViewModel::giveUpUnsaved
        )
    }
}
