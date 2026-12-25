package com.example.mymaser.gui.finance

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import com.example.mymaser.R
import com.example.mymaser.finance.UnsavedChange

/**
 * Says that [changes] weren't saved. It stays until it's answered, as making room on the phone
 * takes a while, and has its own host, where no other message can take its place.
 */
@Composable
internal fun UnsavedNotice(
    changes: List<UnsavedChange>,
    onRetry: (List<UnsavedChange>) -> Unit,
    onGiveUp: (List<UnsavedChange>) -> Unit
) {
    val host = remember { SnackbarHostState() }
    val message = stringResource(R.string.finance_not_saved)
    val retry = stringResource(R.string.retry)
    LaunchedEffect(changes) {
        if (changes.isEmpty()) return@LaunchedEffect
        val result = host.showSnackbar(
            message = message,
            actionLabel = retry,
            withDismissAction = true,
            duration = SnackbarDuration.Indefinite
        )
        if (result == SnackbarResult.ActionPerformed) onRetry(changes) else onGiveUp(changes)
    }
    SnackbarHost(host)
}
