package com.example.mymaser.finance

import com.example.mymaser.finance.data.FinanceDao
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A change that couldn't be saved. It has all that was typed, so [retry] asks for nothing again. */
class UnsavedChange internal constructor(val retry: () -> Unit)

/**
 * Saves what the user changes, and keeps the last change that couldn't be, as the dialog it was
 * typed in is closed by then.
 */
internal class ChangeKeeper(
    private val run: (suspend () -> Unit) -> Unit,
    /** Null when it couldn't be saved. */
    private val save: suspend (suspend (FinanceDao) -> Boolean) -> Boolean?,
    private val dataVersion: () -> Int
) {
    private val _unsaved = MutableStateFlow<UnsavedChange?>(null)
    val unsaved: StateFlow<UnsavedChange?> = _unsaved.asStateFlow()

    /** The user saw [change]; one that failed after it stays. */
    fun seen(change: UnsavedChange) {
        _unsaved.compareAndSet(change, null)
    }

    /** A [change] says whether there was anything to change, and [onSaved] runs only if so. */
    fun keep(change: suspend (FinanceDao) -> Boolean, onSaved: suspend () -> Unit) {
        val version = dataVersion()
        run {
            when (save(change)) {
                true -> onSaved()

                false -> Unit

                null -> _unsaved.value = UnsavedChange {
                    // Once all the data was replaced, the same ids are others'.
                    if (dataVersion() == version) keep(change, onSaved)
                }
            }
        }
    }
}
