package com.example.mymaser.finance

import com.example.mymaser.finance.data.FinanceDao
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** A change that couldn't be saved, with all that was typed for it. */
class UnsavedChange internal constructor(
    internal val change: suspend (FinanceDao) -> Boolean,
    internal val onSaved: suspend () -> Unit,
    /** Of the data it was made in, as in any other the same ids are others'. */
    internal val dataVersion: Int
)

/**
 * Saves what the user changes, and keeps what couldn't be until it's tried again or given up, as
 * the dialog it was typed in is closed by then. A change never goes ahead of one that waits, which
 * would later put an older value in place of its own.
 */
internal class ChangeKeeper(
    private val run: (suspend () -> Unit) -> Unit,
    /** Saves if the data is still of that version. Null when it couldn't be saved. */
    private val save: suspend (version: Int, suspend (FinanceDao) -> Boolean) -> Boolean?,
    private val dataVersion: () -> Int
) {
    private val mutex = Mutex()
    private val _unsaved = MutableStateFlow<List<UnsavedChange>>(emptyList())

    /** In the order they were made. */
    val unsaved: StateFlow<List<UnsavedChange>> = _unsaved.asStateFlow()

    /** A [change] says whether there was anything to change, and [onSaved] runs only if so. */
    fun keep(change: suspend (FinanceDao) -> Boolean, onSaved: suspend () -> Unit) {
        val made = UnsavedChange(change, onSaved, dataVersion())
        run { saveInOrder(made) }
    }

    fun retry() = run { saveInOrder() }

    fun giveUp(changes: List<UnsavedChange>) = _unsaved.update { it - changes.toSet() }

    /** What waits and then [made], up to the first that can't be saved. */
    private suspend fun saveInOrder(made: UnsavedChange? = null) = mutex.withLock {
        val all = _unsaved.value + listOfNotNull(made)
        all.forEachIndexed { index, next ->
            val isSaved = save(next.dataVersion, next.change)
            if (isSaved == null) {
                // New ones, or failing again at once would look as if nothing happened.
                _unsaved.value = all.drop(index)
                    .map { UnsavedChange(it.change, it.onSaved, it.dataVersion) }
                return@withLock
            }
            _unsaved.update { it - next }
            if (isSaved) next.onSaved()
        }
    }
}
