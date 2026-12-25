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
    internal val dataVersion: Int,
    /** The same however often it's told. */
    internal val key: Any = Any()
) {
    /** A new one, or failing again at once would look as if nothing happened. */
    internal fun toldAgain() = UnsavedChange(change, onSaved, dataVersion, key)
}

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

    fun giveUp(changes: List<UnsavedChange>) {
        val keys = changes.map { it.key }.toSet()
        _unsaved.update { waiting -> waiting.filterNot { it.key in keys } }
    }

    /** What waits and then [made], up to the first that can't be saved. */
    private suspend fun saveInOrder(made: UnsavedChange? = null) = mutex.withLock {
        // Any of them may be given up while another is being saved.
        for (next in _unsaved.value) {
            if (next !in _unsaved.value) continue
            val isSaved = save(next.dataVersion, next.change)
            if (isSaved == null && next in _unsaved.value) {
                _unsaved.update { waiting ->
                    (waiting + listOfNotNull(made)).map { it.toldAgain() }
                }
                return@withLock
            }
            giveUp(listOf(next))
            if (isSaved == true) next.onSaved()
        }
        if (made == null) return@withLock
        when (save(made.dataVersion, made.change)) {
            true -> made.onSaved()
            false -> Unit
            null -> _unsaved.update { it + made }
        }
    }
}
