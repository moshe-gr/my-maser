package com.example.mymaser.core

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Not dropped while the screen only turns. */
internal val WhileShown = SharingStarted.WhileSubscribed(5_000)

/** Runs past ViewModel teardown so a started change always lands. */
internal fun ViewModel.runChange(change: suspend () -> Unit) {
    viewModelScope.launch { withContext(NonCancellable) { change() } }
}
