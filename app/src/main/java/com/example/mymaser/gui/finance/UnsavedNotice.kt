package com.example.mymaser.gui.finance

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.res.stringResource
import com.example.mymaser.R
import com.example.mymaser.finance.UnsavedChange

/** Stays until it's answered, as making room on the phone first takes a while. */
@Composable
internal fun UnsavedNotice(
    change: UnsavedChange?,
    snackbars: SnackbarHostState,
    onSeen: (UnsavedChange) -> Unit
) {
    val message = stringResource(R.string.finance_not_saved)
    val retry = stringResource(R.string.retry)
    LaunchedEffect(change) {
        if (change == null) return@LaunchedEffect
        snackbars.currentSnackbarData?.dismiss()
        val result = snackbars.showSnackbar(
            message = message,
            actionLabel = retry,
            withDismissAction = true,
            duration = SnackbarDuration.Indefinite
        )
        onSeen(change)
        if (result == SnackbarResult.ActionPerformed) change.retry()
    }
}
