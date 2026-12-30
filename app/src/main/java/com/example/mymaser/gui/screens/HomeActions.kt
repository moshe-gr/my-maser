package com.example.mymaser.gui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.mymaser.R
import com.example.mymaser.gui.components.AnimatedPresence
import com.example.mymaser.gui.components.DueCards
import com.example.mymaser.gui.components.EmailImportCard
import com.example.mymaser.gui.components.FollowUpCard
import com.example.mymaser.gui.components.MailboxCard
import com.example.mymaser.gui.components.NextStepCard
import com.example.mymaser.gui.components.QuickAddField
import com.example.mymaser.gui.components.ReminderPromptCard
import com.example.mymaser.gui.components.SectionHeader
import com.example.mymaser.gui.viewmodels.HomeViewModel
import com.example.mymaser.gui.viewmodels.ImportViewModel
import com.example.mymaser.history.HistoryQuery
import com.example.mymaser.history.NextStep
import com.example.mymaser.history.TypeFilter
import com.example.mymaser.history.toPrefill

/** Quick add, what needs attention, entries due around now and the invitation to turn on reminders. */
@Composable
internal fun HomeActions(
    viewModel: HomeViewModel,
    importViewModel: ImportViewModel,
    navigationViewModel: NavigationViewModel,
    onStep: (NextStep) -> Unit
) {
    val nextSteps by viewModel.nextSteps.collectAsStateWithLifecycle()
    val pendingEmails by importViewModel.pendingEmails.collectAsStateWithLifecycle()
    val fromMuse by viewModel.fromMuse.collectAsStateWithLifecycle()
    val followUps by viewModel.followUps.collectAsStateWithLifecycle()
    val followUpRemindersOn by viewModel.followUpRemindersOn.collectAsStateWithLifecycle()
    val predictions by viewModel.predictions.collectAsStateWithLifecycle()
    val reminderPrompt by viewModel.reminderPrompt.collectAsStateWithLifecycle()

    QuickAddField(onSubmit = importViewModel::quickAdd)
    val needsAttention = pendingEmails.isNotEmpty() || fromMuse > 0 || followUps > 0 ||
        nextSteps.isNotEmpty()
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
    AnimatedPresence(fromMuse.takeIf { it > 0 }) { count ->
        MailboxCard(items = count, onReview = navigationViewModel::requestInbox)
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
        onLog = viewModel::log,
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
