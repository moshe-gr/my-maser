package com.example.mymaser.gui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MarkEmailUnread
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.example.mymaser.R
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews

/** Shown on Home when the daily Gmail check found payslips or receipts to review. */
@Composable
fun EmailImportCard(emails: Int, onReview: () -> Unit, onDismiss: () -> Unit) {
    ActionCard(
        icon = Icons.Outlined.MarkEmailUnread,
        title = pluralStringResource(R.plurals.email_found_title, emails, emails)
    ) {
        TextButton(onClick = onDismiss) { Text(stringResource(R.string.email_found_dismiss)) }
        FilledTonalButton(onClick = onReview) { Text(stringResource(R.string.email_found_review)) }
    }
}

@ScreenPreviews
@Composable
private fun EmailImportCardPreview() {
    MaserPreview { EmailImportCard(emails = 2, onReview = {}, onDismiss = {}) }
}
