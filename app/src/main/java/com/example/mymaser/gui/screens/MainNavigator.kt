package com.example.mymaser.gui.screens

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import com.example.mymaser.ai.query.AppAction
import com.example.mymaser.gui.ScreenTypes
import com.example.mymaser.gui.viewmodels.ChatViewModel
import com.example.mymaser.gui.viewmodels.EntryFormViewModel
import com.example.mymaser.gui.viewmodels.HistoryViewModel
import com.example.mymaser.gui.viewmodels.HomeViewModel
import com.example.mymaser.gui.viewmodels.ImportViewModel
import com.example.mymaser.gui.viewmodels.TaxCreditViewModel
import com.example.mymaser.reminders.AppDestination
import com.example.mymaser.settings.SettingsActivity

/** The add form is pushed over a tab rather than being a tab itself. */
internal const val ADD_ROUTE = "add"

/** All but that of Finances, which the rest of the app knows nothing of. */
@Stable
internal class MainModels(
    val navigation: NavigationViewModel,
    val import: ImportViewModel,
    val home: HomeViewModel,
    val history: HistoryViewModel,
    val form: EntryFormViewModel,
    val tax: TaxCreditViewModel,
    val chat: ChatViewModel
)

/** Opens the app's screens, and what a card or an answer offers. */
@Stable
internal class MainNavigator(
    val controller: NavHostController,
    private val context: Context,
    private val models: MainModels,
    addingDonation: MutableState<Boolean>
) {
    /** Which of the two the add form is for. */
    var isAddingDonation by addingDonation

    fun openSettings() = context.startActivity(Intent(context, SettingsActivity::class.java))

    fun openForm(isDonation: Boolean) {
        isAddingDonation = isDonation
        controller.navigate(ADD_ROUTE) { launchSingleTop = true }
    }

    fun openTab(screen: ScreenTypes) = controller.navigate(screen.route) {
        popUpTo(controller.graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }

    /** For what a notification or a card asked to see there. */
    fun openRequested(screen: ScreenTypes) {
        // Otherwise History would come back with the form it had open still on top.
        if (screen == ScreenTypes.History) controller.popBackStack(ADD_ROUTE, inclusive = true)
        openTab(screen)
    }

    fun run(action: AppAction) = when (action) {
        is AppAction.OpenForm -> models.navigation.requestPrefill(action.prefill)

        is AppAction.Review -> models.chat.openReview(action.proposal)

        is AppAction.ShowHistory -> models.navigation.requestHistory(action.query)

        // Needs a day first, which the button asks for.
        is AppAction.Remind -> Unit
    }
}

/** Opens what a notification, card or quick add asked for. */
@Composable
internal fun NavigationRequests(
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
