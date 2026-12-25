package com.example.mymaser.finance

import com.example.mymaser.finance.data.FinanceDao
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** A change that couldn't be saved, with all that was typed for it. */
class UnsavedChange internal constructor(
    internal val change: suspend (FinanceDao) -> Boolean,
    internal val onSaved: suspend () -> Unit,
    internal val dataVersion: Int
)

/**
 * Saves what the user changes, and keeps each change that couldn't be until they try it again or
 * give it up, as the dialog it was typed in is closed by then.
 */
internal class ChangeKeeper(
    private val run: (suspend () -> Unit) -> Unit,
    /** Null when it couldn't be saved. */
    private val save: suspend (suspend (FinanceDao) -> Boolean) -> Boolean?,
    private val dataVersion: () -> Int
) {
    private val _unsaved = MutableStateFlow<List<UnsavedChange>>(emptyList())

    /** In the order they were made. */
    val unsaved: StateFlow<List<UnsavedChange>> = _unsaved.asStateFlow()

    /** A [change] says whether there was anything to change, and [onSaved] runs only if so. */
    fun keep(change: suspend (FinanceDao) -> Boolean, onSaved: suspend () -> Unit) {
        val made = UnsavedChange(change, onSaved, dataVersion())
        run { save(made) }
    }

    /** One after the other, so that of two changes to the same thing the later one stays. */
    fun retry(changes: List<UnsavedChange>) {
        giveUp(changes)
        run { changes.forEach { save(it) } }
    }

    fun giveUp(changes: List<UnsavedChange>) = _unsaved.update { it - changes.toSet() }

    private suspend fun save(made: UnsavedChange) {
        // Once all the data was replaced, the same ids are others'.
        if (dataVersion() != made.dataVersion) return
        when (save(made.change)) {
            true -> made.onSaved()

            false -> Unit

            // A new one each time, or a retry that fails at once would look as if nothing happened.
            null -> _unsaved.update {
                it + UnsavedChange(made.change, made.onSaved, made.dataVersion)
            }
        }
    }
}
