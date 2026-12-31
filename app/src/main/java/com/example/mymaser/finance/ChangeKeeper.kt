package com.example.mymaser.finance

import android.content.Context
import com.example.mymaser.core.dataStore
import com.example.mymaser.finance.data.FinanceDao
import com.example.mymaser.finance.data.FinanceStore
import com.example.mymaser.preferences.SettingsKeys
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Or a retry that fails at once would look as if nothing happened. */
private const val RETRY_DELAY_MS = 300L

private class Change(
    val make: suspend (FinanceDao) -> Boolean,
    val affectsImports: Boolean,
    /** Of the data it was made in, as in any other the same ids are others'. */
    val dataVersion: Int,
    val whenDone: () -> Unit
)

/**
 * Saves what the user changes. One that can't be saved waits, as the dialog it was typed in is
 * closed by then, and the user is asked whether to try again or give up. Those made before the
 * question is there wait behind it: saved first, they would be undone by the older one.
 */
internal class ChangeKeeper(
    /** Has to outlive the screens, and to start what's launched in it in that order. */
    private val scope: CoroutineScope,
    /** Saves if the data is still of that version. Null when it couldn't be saved. */
    private val save: suspend (version: Int, suspend (FinanceDao) -> Boolean) -> Boolean?,
    private val dataVersion: () -> Int,
    private val onSaved: suspend () -> Unit,
    private val retryDelayMs: Long = RETRY_DELAY_MS
) {
    private val mutex = Mutex()

    /** In the order they were made. Only used under [mutex]. */
    private val waiting = ArrayDeque<Change>()

    private val _hasUnsaved = MutableStateFlow(false)

    /** Whether the user has to be asked. Not while it's being tried again. */
    val hasUnsaved: StateFlow<Boolean> = _hasUnsaved.asStateFlow()

    private val _importsAffected = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Something an import goes by was changed. */
    val importsAffected: SharedFlow<Unit> = _importsAffected.asSharedFlow()

    /** [change] says whether there was anything to change. It may be held for long. */
    fun keep(affectsImports: Boolean, change: suspend (FinanceDao) -> Boolean) =
        keep(affectsImports, whenDone = {}, change)

    /** [whenDone] runs once it's saved or there was nothing to change, but not if it's given up. */
    fun keep(
        affectsImports: Boolean,
        whenDone: () -> Unit,
        change: suspend (FinanceDao) -> Boolean
    ) {
        val made = Change(change, affectsImports, dataVersion(), whenDone)
        inTurn {
            waiting += made
            saveWaiting()
        }
    }

    fun retry() = inTurn {
        if (waiting.isEmpty()) return@inTurn
        _hasUnsaved.value = false
        delay(retryDelayMs)
        saveWaiting()
    }

    /** Gives up all that wait. */
    fun giveUp() = inTurn {
        waiting.clear()
        _hasUnsaved.value = false
    }

    private fun inTurn(work: suspend () -> Unit) {
        scope.launch { mutex.withLock { work() } }
    }

    /** Up to the first that can't be saved. */
    private suspend fun saveWaiting() {
        _hasUnsaved.value = false
        while (waiting.isNotEmpty()) {
            val next = waiting.first()
            val isSaved = save(next.dataVersion, next.make)
            if (isSaved == null) {
                _hasUnsaved.value = true
                return
            }
            waiting.removeFirst()
            next.whenDone()
            if (!isSaved) continue
            onSaved()
            if (next.affectsImports) _importsAffected.tryEmit(Unit)
        }
    }

    companion object {
        @Volatile
        private var instance: ChangeKeeper? = null

        /** One for all windows, as they change the same data. */
        fun getInstance(context: Context): ChangeKeeper = instance ?: synchronized(this) {
            instance ?: create(context.applicationContext).also { instance = it }
        }

        private fun create(appContext: Context): ChangeKeeper {
            val store = FinanceStore.getInstance(appContext)
            return ChangeKeeper(
                CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
                store::saveChange,
                store::dataVersion,
                // For all but an import, whose statement has its own day.
                onSaved = {
                    appContext.dataStore.noteDays {
                        it[SettingsKeys.FINANCE_CHANGED_DAY] = LocalDate.now().toEpochDay()
                    }
                }
            )
        }
    }
}
