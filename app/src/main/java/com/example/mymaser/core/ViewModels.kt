package com.example.mymaser.core

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Not dropped while the screen only turns. */
internal val WhileShown = SharingStarted.WhileSubscribed(5_000)

/** What a ViewModel's work runs in, for one that takes it so that tests can give another. */
internal fun mainScope() = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

/** Runs past ViewModel teardown so a started change always lands. */
internal fun ViewModel.runChange(change: suspend () -> Unit) {
    viewModelScope.launch { withContext(NonCancellable) { change() } }
}
