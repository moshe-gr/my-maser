package com.example.mymaser.gui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.example.mymaser.R
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews

/** Says only how many things from Muse wait. What they are is behind the lock of Finances. */
@Composable
fun MailboxCard(items: Int, onReview: () -> Unit) {
    ActionCard(
        icon = Icons.Outlined.Inbox,
        title = pluralStringResource(R.plurals.mailbox_found_title, items, items)
    ) {
        FilledTonalButton(onClick = onReview) { Text(stringResource(R.string.email_found_review)) }
    }
}

@ScreenPreviews
@Composable
private fun MailboxCardPreview() {
    MaserPreview { MailboxCard(items = 8, onReview = {}) }
}
