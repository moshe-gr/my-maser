package com.example.mymaser.gui.screens

import android.content.res.Resources
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.example.mymaser.R
import com.example.mymaser.records.Notice
import com.example.mymaser.records.Notices

/**
 * Shows the latest of [notices] with its undo. It's shown again if the phone was turned or the app
 * left meanwhile, as nobody saw it out.
 */
@Composable
internal fun ShowNotices(notices: Notices, hostState: SnackbarHostState) {
    val current by notices.current.collectAsStateWithLifecycle()
    val resources = LocalResources.current
    val haptics = LocalHapticFeedback.current
    val undoLabel = stringResource(R.string.undo)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(current, lifecycle) {
        val posted = current ?: return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            if (!notices.isWorthShowing(posted)) return@repeatOnLifecycle
            if (notices.isFirstShown(posted) && posted.notice is Notice.Saved) {
                haptics.performHapticFeedback(HapticFeedbackType.Confirm)
            }
            val result = hostState.showSnackbar(
                message = posted.notice.words(resources),
                actionLabel = undoLabel.takeIf { posted.canUndo },
                duration = SnackbarDuration.Short
            )
            if (result == SnackbarResult.ActionPerformed) {
                notices.undo(posted)
            } else {
                notices.close(posted)
            }
        }
    }
}

private fun Notice.words(resources: Resources): String = when (this) {
    Notice.EntrySaved -> resources.getString(R.string.information_saved_successfully)

    is Notice.EntriesSaved -> resources.getQuantityString(R.plurals.import_saved, count, count)

    is Notice.ChangesSaved -> {
        val saved = resources.getQuantityString(R.plurals.changes_saved, count, count)
        if (withNames) {
            saved
        } else {
            val notSaved = resources.getString(R.string.names_not_saved)
            resources.getString(R.string.two_sentences, saved, notSaved)
        }
    }

    is Notice.StatementSaved -> resources.getQuantityString(R.plurals.finance_saved, txns, txns)

    is Notice.LoansSaved -> resources.getQuantityString(R.plurals.finance_loans_saved, count, count)

    Notice.PayslipSaved -> resources.getString(R.string.finance_pay_saved)

    Notice.SavingSaved -> resources.getString(R.string.inbox_saving_saved)

    is Notice.BatchSaved -> {
        val all = resources.getQuantityString(R.plurals.inbox_saved, saved, saved)
        if (left == 0) {
            all
        } else {
            val rest = resources.getQuantityString(R.plurals.inbox_saved_left, left, left)
            resources.getString(R.string.two_sentences, all, rest)
        }
    }

    is Notice.Dismissed ->
        resources.getQuantityString(R.plurals.inbox_dismissed, count, count)

    is Notice.EditedKept -> resources.getQuantityString(R.plurals.undo_kept, count, count)

    Notice.EntryDeleted -> resources.getString(R.string.entry_deleted)

    Notice.NotForMaser -> resources.getString(R.string.finance_gap_ignored)

    Notice.NamesNotSaved -> resources.getString(R.string.names_not_saved)

    Notice.StatementNotSaved -> resources.getString(R.string.finance_not_saved)

    Notice.StatementChanged -> resources.getString(R.string.finance_changed_meanwhile)

    Notice.NoLongerWaiting -> resources.getString(R.string.inbox_no_longer_waiting)
}
