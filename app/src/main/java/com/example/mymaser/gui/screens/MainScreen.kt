package com.example.mymaser.gui.screens

import android.content.Intent
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.animation.AnimatedContentTransitionScope.SlideDirection
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.mymaser.R
import com.example.mymaser.ai.AiInput
import com.example.mymaser.ai.AppAction
import com.example.mymaser.ai.ChosenChanges
import com.example.mymaser.ai.QueryAnswer
import com.example.mymaser.ai.action
import com.example.mymaser.finance.ImportSaved
import com.example.mymaser.finance.StatementFile
import com.example.mymaser.finance.data.SavedLoans
import com.example.mymaser.finance.data.SavedPayslip
import com.example.mymaser.finance.data.SavedStatement
import com.example.mymaser.gui.LocalDisplayCurrency
import com.example.mymaser.gui.ScreenTypes
import com.example.mymaser.gui.components.AnimatedPresence
import com.example.mymaser.gui.components.ChangeReviewSheet
import com.example.mymaser.gui.components.DueCards
import com.example.mymaser.gui.components.EmailImportCard
import com.example.mymaser.gui.components.EntryForm
import com.example.mymaser.gui.components.EntryTypeSelector
import com.example.mymaser.gui.components.FollowUpCard
import com.example.mymaser.gui.components.ForecastSheet
import com.example.mymaser.gui.components.ImportButton
import com.example.mymaser.gui.components.ImportReviewSheet
import com.example.mymaser.gui.components.NextStepCard
import com.example.mymaser.gui.components.QuickAddField
import com.example.mymaser.gui.components.RatesNotice
import com.example.mymaser.gui.components.ReminderPromptCard
import com.example.mymaser.gui.components.RemindersOffDialog
import com.example.mymaser.gui.components.SectionHeader
import com.example.mymaser.gui.components.rememberAmountInput
import com.example.mymaser.gui.finance.FinanceViewModel
import com.example.mymaser.gui.finance.MaserLinks
import com.example.mymaser.gui.finance.SecureWindow
import com.example.mymaser.gui.finance.UnsavedDialog
import com.example.mymaser.gui.finance.financeGraph
import com.example.mymaser.gui.finance.financePageTitle
import com.example.mymaser.gui.finance.openStatementImport
import com.example.mymaser.gui.theme.MaserMotion
import com.example.mymaser.gui.viewmodels.ChatViewModel
import com.example.mymaser.gui.viewmodels.HistoryViewModel
import com.example.mymaser.gui.viewmodels.ImportViewModel
import com.example.mymaser.gui.viewmodels.TaxCreditViewModel
import com.example.mymaser.gui.words
import com.example.mymaser.history.History
import com.example.mymaser.history.HistoryQuery
import com.example.mymaser.history.NewEntry
import com.example.mymaser.history.NextStep
import com.example.mymaser.history.TypeFilter
import com.example.mymaser.history.followUpDay
import com.example.mymaser.history.toNewEntry
import com.example.mymaser.history.toPrefill
import com.example.mymaser.reminders.AppDestination
import com.example.mymaser.reminders.canPostNotifications
import com.example.mymaser.settings.SettingsActivity
import kotlinx.coroutines.launch

/** The add form is pushed over a tab rather than being a tab itself. */
private const val ADD_ROUTE = "add"
private const val FORM_SLIDE_MS = 300

private fun NavDestination?.isOn(screen: ScreenTypes) =
    this?.hierarchy?.any { it.route == screen.route } == true

private fun NavHostController.openTab(screen: ScreenTypes) {
    navigate(screen.route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

@Composable
fun MainScreen(
    navigationViewModel: NavigationViewModel = viewModel(),
    importViewModel: ImportViewModel = viewModel(),
    financeViewModel: FinanceViewModel = viewModel(),
    viewModel: HistoryViewModel = viewModel(),
    taxViewModel: TaxCreditViewModel = viewModel(),
    chatViewModel: ChatViewModel = viewModel()
) {
    val navController = rememberNavController()
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val haptics = LocalHapticFeedback.current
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
    var addingDonation by rememberSaveable { mutableStateOf(true) }

    val history by viewModel.history.collectAsStateWithLifecycle()
    // Collected here, not on Home, so the chat always has a current forecast.
    val forecast by viewModel.forecast.collectAsStateWithLifecycle()
    val maserPercentage by viewModel.maserPercentage.collectAsStateWithLifecycle()
    val aiEnabled by importViewModel.aiEnabled.collectAsStateWithLifecycle()
    val importState by importViewModel.state.collectAsStateWithLifecycle()
    val payslipOffer by importViewModel.payslipOffer.collectAsStateWithLifecycle()
    var remindersOff by rememberSaveable { mutableStateOf(false) }

    val undoLabel = stringResource(R.string.undo)
    val savedMessage = stringResource(R.string.information_saved_successfully)
    val deletedMessage = stringResource(R.string.entry_deleted)
    val namesNotSaved = stringResource(R.string.names_not_saved)
    val statementNotSaved = stringResource(R.string.finance_not_saved)
    val payslipSaved = stringResource(R.string.finance_pay_saved)
    val statementChanged = stringResource(R.string.finance_changed_meanwhile)
    val notSuggested = stringResource(R.string.finance_gap_ignored)
    val backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher

    fun openSettings() = context.startActivity(Intent(context, SettingsActivity::class.java))

    fun openForm(isDonation: Boolean) {
        addingDonation = isDonation
        navController.navigate(ADD_ROUTE) { launchSingleTop = true }
    }

    fun offerUndo(message: String, undo: () -> Unit) {
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            val result = snackbarHostState.showSnackbar(
                message = message,
                actionLabel = undoLabel,
                duration = SnackbarDuration.Short
            )
            if (result == SnackbarResult.ActionPerformed) undo()
        }
    }

    fun save(entries: List<NewEntry>, message: String, emailIds: List<String> = emptyList()) {
        viewModel.addEntries(entries, emailIds) { saved ->
            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
            offerUndo(message) { viewModel.undoSave(saved, emailIds) }
        }
    }

    fun saveEntry(entry: NewEntry) = save(listOf(entry), savedMessage)

    /** To be opened there once the review of what they give the maser records is closed. */
    fun openInFinances(files: List<AiInput.File>) =
        financeViewModel.importFiles(files.map { StatementFile(it.bytes, name = null) })

    fun closeImport() {
        val payslips = importViewModel.takePayslips()
        importViewModel.dismiss()
        openInFinances(payslips)
    }

    fun saveImported(entries: List<NewEntry>) {
        val payslips = importViewModel.takePayslips()
        val emailIds = importViewModel.finishReview(entries)
        save(
            entries,
            resources.getQuantityString(R.plurals.import_saved, entries.size, entries.size),
            emailIds
        )
        openInFinances(payslips)
    }

    fun statementSaved(result: ImportSaved) {
        val saved = when (result) {
            is ImportSaved.Done -> result.saved

            ImportSaved.Changed, ImportSaved.Failed -> {
                val message =
                    if (result == ImportSaved.Changed) statementChanged else statementNotSaved
                scope.launch { snackbarHostState.showSnackbar(message) }
                return
            }
        }
        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
        val message = when (saved) {
            is SavedStatement ->
                resources.getQuantityString(R.plurals.finance_saved, saved.txns, saved.txns)

            is SavedLoans ->
                resources.getQuantityString(R.plurals.finance_loans_saved, saved.count, saved.count)

            is SavedPayslip -> payslipSaved
        }
        offerUndo(message) { financeViewModel.undoImport(saved) }
    }

    fun addFromFinances(entries: List<NewEntry>) {
        val reviewed = financeViewModel.finishMaserReview()
        viewModel.addEntries(entries) { saved ->
            financeViewModel.rememberMaser(reviewed, entries.zip(saved))
            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
            val message =
                resources.getQuantityString(R.plurals.import_saved, entries.size, entries.size)
            offerUndo(message) {
                viewModel.undoSave(saved, emptyList())
                financeViewModel.undoMaser(reviewed)
            }
        }
    }

    /** Says so when a day to be reminded on was saved and no reminder would come. */
    fun checkReminders(wasSet: Boolean) {
        if (!wasSet) return
        remindersOff = !viewModel.remindersOn.value || !canPostNotifications(context)
    }

    /** [answer] is the place in the conversation of the answer that suggested them, if one did. */
    fun saveChanges(answer: Int?, chosen: ChosenChanges) {
        if (!chatViewModel.finishReview()) return
        viewModel.applyChanges(chosen) { applied ->
            val before = answer?.let { chatViewModel.markSaved(it, chosen, applied) }
            val count = applied.size
            if (count == 0) {
                scope.launch { snackbarHostState.showSnackbar(namesNotSaved) }
                return@applyChanges
            }
            val changesSaved = resources.getQuantityString(R.plurals.changes_saved, count, count)
            val message = if (applied.links == chosen.links.size) {
                changesSaved
            } else {
                resources.getString(R.string.two_sentences, changesSaved, namesNotSaved)
            }
            checkReminders(
                applied.added.any { it.followUpOn != null } ||
                    applied.edits.any { [before, after] ->
                        after.followUpOn != null && after.followUpOn != before.followUpOn
                    }
            )
            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
            offerUndo(message) {
                viewModel.undoChanges(applied) { undone ->
                    if (answer != null && before != null) {
                        chatViewModel.undoSaved(answer, before, undone)
                    }
                }
            }
        }
    }

    fun deleteEntry(entry: History) {
        val removed = viewModel.deleteEntry(entry)
        offerUndo(deletedMessage) { viewModel.restoreEntry(removed) }
    }

    fun run(action: AppAction) = when (action) {
        is AppAction.OpenForm -> navigationViewModel.requestPrefill(action.prefill)

        is AppAction.Review -> chatViewModel.openReview(action.proposal, viewModel.chatData())

        is AppAction.ShowHistory -> navigationViewModel.requestHistory(action.query)

        // Needs a day first, which the button asks for.
        is AppAction.Remind -> Unit
    }

    NavigationRequests(
        navigationViewModel = navigationViewModel,
        importViewModel = importViewModel,
        onOpenForm = ::openForm,
        onOpenTab = {
            // Otherwise History would come back with the form it had open still on top.
            if (it == ScreenTypes.History) navController.popBackStack(ADD_ROUTE, inclusive = true)
            navController.openTab(it)
        }
    )

    val openStatement by financeViewModel.importer.openImport.collectAsStateWithLifecycle()
    LaunchedEffect(openStatement) {
        if (!openStatement) return@LaunchedEffect
        navController.openTab(ScreenTypes.Finances)
        navController.openStatementImport()
        financeViewModel.importer.opened()
    }

    ImportReviewSheet(
        state = importState,
        onCheck = viewModel::checkNewEntry,
        onConfirm = ::saveImported,
        onRetry = importViewModel::retry,
        onReadWithGemini = importViewModel::readWithGemini,
        onOpenSettings = {
            importViewModel.dismiss()
            openSettings()
        },
        onOpenInFinances = { openInFinances(importViewModel.takeStatements()) },
        onReadStatements = importViewModel::readStatementsAnyway,
        onSendUnchecked = importViewModel::sendUnchecked,
        onSkipUnchecked = importViewModel::skipUnchecked,
        payslips = payslipOffer,
        onKeepPayslips = importViewModel::keepPayslips,
        onDismiss = ::closeImport
    )

    val openReview by chatViewModel.review.collectAsStateWithLifecycle()
    openReview?.let { open ->
        ChangeReviewSheet(
            review = open.review,
            onCheck = viewModel::checkNewEntry,
            onConfirm = { saveChanges(open.message, it) },
            onDismiss = chatViewModel::closeReview
        )
    }

    if (remindersOff) {
        RemindersOffDialog(
            onEnable = viewModel::enableReminders,
            onDismiss = { remindersOff = false }
        )
    }

    val ratesNotice: @Composable () -> Unit = {
        val unconverted by viewModel.unconvertedCount.collectAsStateWithLifecycle()
        val status by viewModel.rateStatus.collectAsStateWithLifecycle()
        RatesNotice(unconverted = unconverted, status = status, onRetry = viewModel::retryRates)
    }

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
                        onForm -> if (addingDonation) R.string.add_donation else R.string.add_income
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
                onOpenSettings = ::openSettings
            )
        },
        bottomBar = {
            MainBottomBar(
                visible = !onForm && financeTitle == null,
                current = current,
                onSelect = navController::openTab
            )
        },
        floatingActionButton = {
            AddEntryButton(
                visible = !onForm && current == ScreenTypes.History,
                onClick = { openForm(isDonation = true) }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        NavHost(
            navController = navController,
            startDestination = ScreenTypes.Home.route,
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding)
                .imePadding(),
            enterTransition = { MaserMotion.tabEnter },
            exitTransition = {
                if (targetState.destination.route == ADD_ROUTE) {
                    ExitTransition.KeepUntilTransitionsFinished
                } else {
                    MaserMotion.tabExit
                }
            },
            popEnterTransition = {
                if (initialState.destination.route ==
                    ADD_ROUTE
                ) {
                    EnterTransition.None
                } else {
                    MaserMotion.tabEnter
                }
            },
            popExitTransition = { MaserMotion.tabExit }
        ) {
            composable(ScreenTypes.Home.route) {
                val totalMaser by viewModel.totalMaser.collectAsStateWithLifecycle()
                val pace by viewModel.pace.collectAsStateWithLifecycle()
                val taxProjection by taxViewModel.projection.collectAsStateWithLifecycle()
                var showForecast by rememberSaveable { mutableStateOf(false) }
                HomeScreen(
                    history = history,
                    totalMaser = totalMaser,
                    lastShownTotal = viewModel.lastShownTotal,
                    onTotalShown = { viewModel.lastShownTotal = it },
                    onAddIncome = { openForm(isDonation = false) },
                    onAddDonation = { openForm(isDonation = true) },
                    onOpenEntry = { navigationViewModel.requestEntry(it.id) },
                    onSeeAll = { navigationViewModel.requestHistory(HistoryQuery()) },
                    onForecast = { showForecast = true },
                    forecast = forecast,
                    pace = pace,
                    originalOf = viewModel::original,
                    maserPercentage = maserPercentage,
                    notice = ratesNotice,
                    actions = {
                        HomeActions(
                            viewModel,
                            importViewModel,
                            navigationViewModel,
                            onSave = ::saveEntry,
                            onStep = { step ->
                                viewModel.chatData()?.let { run(step.action(it)) }
                            }
                        )
                    }
                )
                // Until the balance is worked out the sheet would say there's nothing to forecast.
                if (showForecast && history != null && totalMaser != null) {
                    ForecastSheet(
                        forecast = forecast,
                        pace = pace,
                        taxCredit = taxProjection,
                        onDismiss = { showForecast = false }
                    )
                }
            }
            composable(ScreenTypes.History.route) {
                val taxYears by taxViewModel.years.collectAsStateWithLifecycle()
                val requested by navigationViewModel.historyFilter.collectAsStateWithLifecycle()
                val requestedEntry by navigationViewModel.entry.collectAsStateWithLifecycle()
                val claimedTaxYears by taxViewModel.claimedYears.collectAsStateWithLifecycle()
                HistoryScreen(
                    history = history,
                    onEdit = { entry, edit ->
                        val before = viewModel.original(entry).followUpDay
                        viewModel.editEntry(entry, edit)
                        checkReminders(edit.remindOn != null && edit.remindOn != before)
                    },
                    onDelete = ::deleteEntry,
                    onAddEntry = { openForm(isDonation = false) },
                    onTaxCreditForName = viewModel::setTaxCreditForName,
                    taxYears = taxYears,
                    claimedTaxYears = claimedTaxYears,
                    onTaxYearClaimed = taxViewModel::setClaimed,
                    originalOf = viewModel::original,
                    maserPercentage = maserPercentage,
                    requested = requested,
                    onRequestedShown = navigationViewModel::consumeHistoryFilter,
                    requestedEntry = requestedEntry,
                    onRequestedEntryShown = navigationViewModel::consumeEntry,
                    notice = ratesNotice
                )
            }
            financeGraph(
                navController,
                financeViewModel,
                MaserLinks(
                    onCheck = viewModel::checkNewEntry,
                    onAdd = ::addFromFinances,
                    onIgnored = { ids ->
                        offerUndo(notSuggested) { financeViewModel.undoMaser(ids) }
                    }
                ),
                onSaved = ::statementSaved,
                onOpenSettings = ::openSettings
            )
            composable(ScreenTypes.Ask.route) {
                val messages by chatViewModel.messages.collectAsStateWithLifecycle()
                val thinking by chatViewModel.thinking.collectAsStateWithLifecycle()
                val draft by chatViewModel.draft.collectAsStateWithLifecycle()
                val mostAsked by chatViewModel.mostAsked.collectAsStateWithLifecycle()
                val totalMaser by viewModel.totalMaser.collectAsStateWithLifecycle()
                // Until the balance is worked out there's no data to go by.
                LaunchedEffect(history, messages.isEmpty(), totalMaser != null) {
                    if (messages.isEmpty()) chatViewModel.loadMostAsked(viewModel.chatData())
                }

                val currency = LocalDisplayCurrency.current

                fun describe(answer: QueryAnswer) = answer.words(resources, currency).text
                ChatScreen(
                    messages = messages,
                    thinking = thinking,
                    draft = draft,
                    onAttach = chatViewModel::attach,
                    onRemoveAttachment = chatViewModel::removeAttachment,
                    onStatements = chatViewModel::decideStatements,
                    onUnchecked = chatViewModel::decideUnchecked,
                    onAsk = { chatViewModel.ask(it, viewModel::chatData, ::describe) },
                    onAskSuggested = { question, text ->
                        chatViewModel.askSuggested(question, text, viewModel::chatData, ::describe)
                    },
                    onRetry = { chatViewModel.retry(viewModel::chatData, ::describe) },
                    onReview = { chatViewModel.openReview(it, viewModel.chatData()) },
                    onOpenSettings = ::openSettings,
                    onOpenHistory = navigationViewModel::requestHistory,
                    onPickName = {
                        chatViewModel.askAbout(it, viewModel::chatData, ::describe)
                    },
                    onAction = {
                        if (it is AppAction.Review) {
                            chatViewModel.openFromAnswer(it.proposal, viewModel.chatData())
                        } else {
                            run(it)
                        }
                    },
                    onRemind = { id, day ->
                        chatViewModel.remind(id, day, viewModel.chatData())
                    },
                    onNotMeant = { chatViewModel.askInstead(viewModel::chatData) },
                    enabled = aiEnabled,
                    mostAsked = mostAsked
                )
            }
            composable(
                ADD_ROUTE,
                enterTransition = {
                    slideIntoContainer(
                        SlideDirection.Up,
                        tween(FORM_SLIDE_MS, easing = FastOutSlowInEasing)
                    ) +
                        fadeIn(tween(FORM_SLIDE_MS))
                },
                popExitTransition = {
                    slideOutOfContainer(
                        SlideDirection.Down,
                        tween(FORM_SLIDE_MS, easing = FastOutSlowInEasing)
                    ) +
                        fadeOut(tween(FORM_SLIDE_MS))
                }
            ) {
                AddEntryScreen(
                    isDonation = addingDonation,
                    onTypeChange = { addingDonation = it },
                    viewModel = viewModel,
                    navigationViewModel = navigationViewModel,
                    maserPercentage = maserPercentage,
                    lastEntry = history?.firstOrNull { it.isDonation == addingDonation },
                    onSave = {
                        saveEntry(it)
                        importViewModel.learnNote(it)
                        navController.popBackStack()
                    },
                    importButton = {
                        if (aiEnabled) ImportButton(onDocuments = importViewModel::readUris)
                    }
                )
            }
        }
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

/** Opens what a notification, card or quick add asked for. */
@Composable
private fun NavigationRequests(
    navigationViewModel: NavigationViewModel,
    importViewModel: ImportViewModel,
    onOpenForm: (isDonation: Boolean) -> Unit,
    onOpenTab: (ScreenTypes) -> Unit
) {
    val prefill by navigationViewModel.prefill.collectAsStateWithLifecycle()
    val requested by navigationViewModel.destinationRequest.collectAsStateWithLifecycle()

    LaunchedEffect(prefill) {
        prefill?.let { onOpenForm(it.isDonation) }
    }

    LaunchedEffect(requested) {
        when (requested) {
            AppDestination.Home -> onOpenTab(ScreenTypes.Home)
            AppDestination.History, AppDestination.FollowUps -> onOpenTab(ScreenTypes.History)
            AppDestination.Donation -> onOpenForm(true)
            null -> return@LaunchedEffect
        }
        navigationViewModel.consumeDestination()
    }

    LaunchedEffect(Unit) {
        importViewModel.prefills.collect(navigationViewModel::requestPrefill)
    }
}

/** Quick add, what needs attention, entries due around now and the invitation to turn on reminders. */
@Composable
private fun HomeActions(
    viewModel: HistoryViewModel,
    importViewModel: ImportViewModel,
    navigationViewModel: NavigationViewModel,
    onSave: (NewEntry) -> Unit,
    onStep: (NextStep) -> Unit
) {
    val nextSteps by viewModel.nextSteps.collectAsStateWithLifecycle()
    val pendingEmails by importViewModel.pendingEmails.collectAsStateWithLifecycle()
    val followUps by viewModel.followUps.collectAsStateWithLifecycle()
    val followUpRemindersOn by viewModel.followUpRemindersOn.collectAsStateWithLifecycle()
    val predictions by viewModel.predictions.collectAsStateWithLifecycle()
    val reminderPrompt by viewModel.reminderPrompt.collectAsStateWithLifecycle()

    QuickAddField(onSubmit = importViewModel::quickAdd)
    val needsAttention = pendingEmails.isNotEmpty() || followUps > 0 || nextSteps.isNotEmpty()
    AnimatedPresence(Unit.takeIf { needsAttention }) {
        SectionHeader(stringResource(R.string.home_attention))
    }
    AnimatedPresence(pendingEmails.size.takeIf { it > 0 }) { count ->
        EmailImportCard(
            emails = count,
            onReview = importViewModel::reviewEmails,
            onDismiss = importViewModel::dismissEmails
        )
    }
    AnimatedPresence(followUps.takeIf { it > 0 }) { count ->
        FollowUpCard(
            entries = count,
            onShow = {
                navigationViewModel.requestHistory(HistoryQuery(type = TypeFilter.FollowUp))
            },
            onRemind = if (followUpRemindersOn) null else viewModel::enableFollowUpReminders
        )
    }
    nextSteps.forEach { step ->
        key(step.key) {
            NextStepCard(
                step = step,
                onAction = { onStep(step) },
                onDismiss = { viewModel.dismissStep(step) }
            )
        }
    }
    DueCards(
        predictions = predictions,
        onLog = { onSave(it.toNewEntry()) },
        onOpen = { navigationViewModel.requestPrefill(it.toPrefill()) },
        onSkip = viewModel::dismissPrediction
    )
    AnimatedPresence(reminderPrompt) { source ->
        ReminderPromptCard(
            sourceName = source,
            onEnable = viewModel::enableReminders,
            onDismiss = viewModel::dismissReminderPrompt
        )
    }
}

/** The add form. Switching between income and donation keeps the amount; names differ, so those start over. */
@Composable
private fun AddEntryScreen(
    isDonation: Boolean,
    onTypeChange: (Boolean) -> Unit,
    viewModel: HistoryViewModel,
    navigationViewModel: NavigationViewModel,
    maserPercentage: Float,
    lastEntry: History?,
    onSave: (NewEntry) -> Unit,
    importButton: @Composable () -> Unit
) {
    val prefill by navigationViewModel.prefill.collectAsStateWithLifecycle()
    val namesFlow = if (isDonation) viewModel.donationNames else viewModel.incomeNames
    val names by namesFlow.collectAsStateWithLifecycle()
    val amountInput = rememberAmountInput()

    key(isDonation) {
        EntryForm(
            isDonation = isDonation,
            names = names,
            lastEntry = lastEntry,
            onSuggestionPicked = { viewModel.suggestedAmount(it, isDonation) },
            onSave = onSave,
            amountInput = amountInput,
            maserPercentage = maserPercentage,
            taxCreditFor = viewModel::lastTaxCredit,
            prefill = prefill,
            onPrefillConsumed = navigationViewModel::consumePrefill,
            onCheck = viewModel::checkNewEntry,
            header = {
                EntryTypeSelector(isDonation = isDonation, onChange = onTypeChange)
                importButton()
            }
        )
    }
}
