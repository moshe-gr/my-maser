package com.example.mymaser.gui.screens

import androidx.compose.animation.AnimatedContentTransitionScope.SlideDirection
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import com.example.mymaser.ai.query.AppAction
import com.example.mymaser.ai.query.QueryAnswer
import com.example.mymaser.gui.LocalDisplayCurrency
import com.example.mymaser.gui.ScreenTypes
import com.example.mymaser.gui.components.ForecastSheet
import com.example.mymaser.gui.components.ImportButton
import com.example.mymaser.gui.components.RatesNotice
import com.example.mymaser.gui.theme.MaserMotion
import com.example.mymaser.gui.viewmodels.HomeViewModel
import com.example.mymaser.gui.words
import com.example.mymaser.history.HistoryQuery

private const val FORM_SLIDE_MS = 300

/**
 * The app's screens. [finances] adds the graph of that tab. It and what's given here has to stay
 * the same object, or all of it would be built anew, so what changes is read inside each screen.
 */
@Composable
internal fun MainNavigation(
    models: MainModels,
    navigator: MainNavigator,
    finances: NavGraphBuilder.() -> Unit,
    modifier: Modifier = Modifier
) {
    NavHost(
        navController = navigator.controller,
        startDestination = ScreenTypes.Home.route,
        modifier = modifier,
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
        composable(ScreenTypes.Home.route) { Home(models, navigator) }
        composable(ScreenTypes.History.route) { History(models, navigator) }
        finances()
        composable(ScreenTypes.Ask.route) { Ask(models, navigator) }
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
        ) { AddEntry(models, navigator) }
    }
}

@Composable
private fun Home(models: MainModels, navigator: MainNavigator) {
    val viewModel = models.home
    val history by models.history.history.collectAsStateWithLifecycle()
    val maserPercentage by models.history.maserPercentage.collectAsStateWithLifecycle()
    val totalMaser by viewModel.totalMaser.collectAsStateWithLifecycle()
    val forecast by viewModel.forecast.collectAsStateWithLifecycle()
    val pace by viewModel.pace.collectAsStateWithLifecycle()
    val taxProjection by models.tax.projection.collectAsStateWithLifecycle()
    var showForecast by rememberSaveable { mutableStateOf(false) }
    HomeScreen(
        history = history,
        totalMaser = totalMaser,
        lastShownTotal = viewModel.lastShownTotal,
        onTotalShown = { viewModel.lastShownTotal = it },
        onAddIncome = { navigator.openForm(isDonation = false) },
        onAddDonation = { navigator.openForm(isDonation = true) },
        onOpenEntry = { models.navigation.requestEntry(it.id) },
        onSeeAll = { models.navigation.requestHistory(HistoryQuery()) },
        onForecast = { showForecast = true },
        forecast = forecast,
        pace = pace,
        originalOf = models.history::original,
        maserPercentage = maserPercentage,
        notice = { Rates(viewModel) },
        actions = {
            HomeActions(
                viewModel,
                models.import,
                models.navigation,
                onStep = { step -> viewModel.actionOf(step)?.let(navigator::run) }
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

@Composable
private fun Rates(viewModel: HomeViewModel) {
    val unconverted by viewModel.unconvertedCount.collectAsStateWithLifecycle()
    val status by viewModel.rateStatus.collectAsStateWithLifecycle()
    RatesNotice(unconverted = unconverted, status = status, onRetry = viewModel::retryRates)
}

@Composable
private fun History(models: MainModels, navigator: MainNavigator) {
    val viewModel = models.history
    val history by viewModel.history.collectAsStateWithLifecycle()
    val maserPercentage by viewModel.maserPercentage.collectAsStateWithLifecycle()
    val taxYears by models.tax.years.collectAsStateWithLifecycle()
    val claimedTaxYears by models.tax.claimedYears.collectAsStateWithLifecycle()
    val requested by models.navigation.historyFilter.collectAsStateWithLifecycle()
    val requestedEntry by models.navigation.entry.collectAsStateWithLifecycle()
    HistoryScreen(
        history = history,
        onEdit = viewModel::editEntry,
        onDelete = viewModel::deleteEntry,
        onAddEntry = { navigator.openForm(isDonation = false) },
        onTaxCreditForName = viewModel::setTaxCreditForName,
        taxYears = taxYears,
        claimedTaxYears = claimedTaxYears,
        onTaxYearClaimed = models.tax::setClaimed,
        originalOf = viewModel::original,
        maserPercentage = maserPercentage,
        requested = requested,
        onRequestedShown = models.navigation::consumeHistoryFilter,
        requestedEntry = requestedEntry,
        onRequestedEntryShown = models.navigation::consumeEntry,
        notice = { Rates(models.home) }
    )
}

@Composable
private fun Ask(models: MainModels, navigator: MainNavigator) {
    val viewModel = models.chat
    val history by models.history.history.collectAsStateWithLifecycle()
    val totalMaser by models.home.totalMaser.collectAsStateWithLifecycle()
    val aiEnabled by models.import.aiEnabled.collectAsStateWithLifecycle()
    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val thinking by viewModel.thinking.collectAsStateWithLifecycle()
    val draft by viewModel.draft.collectAsStateWithLifecycle()
    val attachProgress by viewModel.attachProgress.collectAsStateWithLifecycle()
    val mostAsked by viewModel.mostAsked.collectAsStateWithLifecycle()
    // Until the balance is worked out there's no data to go by.
    LaunchedEffect(history, messages.isEmpty(), totalMaser != null) {
        if (messages.isEmpty()) viewModel.loadMostAsked()
    }

    val resources = LocalResources.current
    val currency = LocalDisplayCurrency.current

    fun describe(answer: QueryAnswer) = answer.words(resources, currency).text
    ChatScreen(
        messages = messages,
        thinking = thinking,
        draft = draft,
        attachProgress = attachProgress,
        onAttach = viewModel::attach,
        onStopAttaching = viewModel::stopAttaching,
        onRemoveAttachment = viewModel::removeAttachment,
        onStatements = viewModel::decideStatements,
        onUnchecked = viewModel::decideUnchecked,
        onAsk = { viewModel.ask(it, ::describe) },
        onAskSuggested = { question, text -> viewModel.askSuggested(question, text, ::describe) },
        onRetry = { viewModel.retry(::describe) },
        onReview = { viewModel.openReview(it) },
        onOpenSettings = navigator::openSettings,
        onOpenHistory = models.navigation::requestHistory,
        onPickName = { viewModel.askAbout(it, ::describe) },
        onAction = {
            if (it is AppAction.Review) {
                viewModel.openFromAnswer(it.proposal)
            } else {
                navigator.run(it)
            }
        },
        onRemind = viewModel::remind,
        onNotMeant = viewModel::askInstead,
        enabled = aiEnabled,
        mostAsked = mostAsked
    )
}

@Composable
private fun AddEntry(models: MainModels, navigator: MainNavigator) {
    val history by models.history.history.collectAsStateWithLifecycle()
    val maserPercentage by models.history.maserPercentage.collectAsStateWithLifecycle()
    val aiEnabled by models.import.aiEnabled.collectAsStateWithLifecycle()
    val isDonation = navigator.isAddingDonation
    AddEntryScreen(
        isDonation = isDonation,
        onTypeChange = { navigator.isAddingDonation = it },
        viewModel = models.form,
        navigationViewModel = models.navigation,
        maserPercentage = maserPercentage,
        lastEntry = history?.firstOrNull { it.isDonation == isDonation },
        onSaved = { navigator.controller.popBackStack() },
        importButton = { if (aiEnabled) ImportButton(onDocuments = models.import::readUris) }
    )
}
