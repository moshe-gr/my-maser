package com.example.mymaser.gui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.mymaser.gui.components.ChangeReviewSheet
import com.example.mymaser.gui.components.ImportReviewSheet
import com.example.mymaser.gui.viewmodels.ChatViewModel
import com.example.mymaser.gui.viewmodels.ForFinances
import com.example.mymaser.gui.viewmodels.ImportViewModel

/** What was read from documents or emails. [onOpenInFinances] takes those that belong there. */
@Composable
internal fun ImportReview(
    viewModel: ImportViewModel,
    onOpenInFinances: (List<ForFinances>) -> Unit,
    onOpenSettings: () -> Unit
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val progress by viewModel.progress.collectAsStateWithLifecycle()
    val payslips by viewModel.payslipOffer.collectAsStateWithLifecycle()
    ImportReviewSheet(
        state = state,
        progress = progress,
        onCheck = viewModel::check,
        // Finances opens once the review is closed.
        onConfirm = { onOpenInFinances(viewModel.saveReview(it)) },
        onRetry = viewModel::retry,
        onReadWithGemini = viewModel::readWithGemini,
        onOpenSettings = {
            viewModel.dismiss()
            onOpenSettings()
        },
        onOpenInFinances = { onOpenInFinances(viewModel.takeStatements()) },
        onReadStatements = viewModel::readStatementsAnyway,
        onSendUnchecked = viewModel::sendUnchecked,
        onSkipUnchecked = viewModel::skipUnchecked,
        payslips = payslips,
        onKeepPayslips = viewModel::keepPayslips,
        onDismiss = { onOpenInFinances(viewModel.closeReview()) }
    )
}

/** Changes that the chat or a card on Home suggests. */
@Composable
internal fun ChatReview(viewModel: ChatViewModel) {
    val open by viewModel.review.collectAsStateWithLifecycle()
    ChangeReviewSheet(
        review = open?.review ?: return,
        onCheck = viewModel::check,
        onConfirm = viewModel::saveReview,
        onDismiss = viewModel::closeReview
    )
}
