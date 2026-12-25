package com.example.mymaser.finance

import com.example.mymaser.finance.statement.StatementRead
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * Each may take all of `MAX_FILE_BYTES`, or be a statement's photos, so this bounds what waiting
 * files take together. A scan may take more, and is already read when it comes, as it's deleted then.
 */
internal const val MAX_FILES_HELD = 4

/**
 * Files to import, one at a time and in the order they were given. What's on screen stays there
 * until [next]; the state is Idle only when no file waits or is on its way. [read] turns a file
 * into what to show for it. To be used from one thread.
 */
internal class StatementQueue(
    private val scope: CoroutineScope,
    private val read: suspend (StatementFile) -> StatementImport
) {
    /** [file] is null when it couldn't be read; [holding] keeps its place until it's cancelled. */
    private class Waiting(val file: CompletableDeferred<StatementFile?>, val holding: Job)

    private val _state = MutableStateFlow<StatementImport>(StatementImport.Idle)
    val state: StateFlow<StatementImport> = _state.asStateFlow()

    private val waiting = ArrayDeque<Waiting>()
    private val room = Semaphore(MAX_FILES_HELD)

    /** The place of the file on screen, whose [Waiting] would keep the whole file in memory. */
    private var current: Job? = null
    private var job: Job? = null

    /** What's going on, which may hold a file or its pages, so it's let go of once it's done. */
    private var work: (suspend () -> StatementImport)? = null

    /** The first few are loaded at once, as another app's access to them may not last. */
    fun add(loads: List<suspend () -> StatementFile?>) {
        waiting += loads.map(::load)
        if (_state.value == StatementImport.Idle) next()
    }

    private fun load(load: suspend () -> StatementFile?): Waiting {
        val file = CompletableDeferred<StatementFile?>()
        // The semaphore is fair, so the file whose turn it is always has its place.
        val holding = scope.launch {
            room.withPermit {
                file.complete(load())
                awaitCancellation()
            }
        }
        return Waiting(file, holding)
    }

    /** Leaves what's on screen, whatever stage it's at, for the next file if there is one. */
    fun next() {
        job?.cancel()
        current?.cancel()
        val turn = waiting.removeFirstOrNull()
        current = turn?.holding
        if (turn == null) {
            work = null
            _state.value = StatementImport.Idle
            return
        }
        run {
            val shown = turn.file.await()?.let { read(it) }
                ?: StatementImport.Failed(StatementRead.Reason.Unknown)
            turn.holding.cancel()
            shown
        }
    }

    /** Shows [meanwhile] until [work] says what's next, in place of any work still going on. */
    fun run(
        meanwhile: StatementImport = StatementImport.Reading,
        work: suspend () -> StatementImport
    ) {
        job?.cancel()
        this.work = work
        _state.value = meanwhile
        job = scope.launch {
            val shown = work()
            ensureActive()
            this@StatementQueue.work = null
            _state.value = shown
        }
    }

    /**
     * The same for something that mustn't be done twice, such as sending pages the user agreed to
     * send once: [startOver] leaves [ask] alone, and repeats only what [then] makes of its answer.
     */
    fun <T> runOnce(
        meanwhile: StatementImport,
        ask: suspend () -> T,
        then: suspend (T) -> StatementImport
    ) {
        job?.cancel()
        work = null
        _state.value = meanwhile
        job = scope.launch {
            val answer = ask()
            ensureActive()
            run(meanwhile) { then(answer) }
        }
    }

    /**
     * Does the work still going on from its beginning, as what it goes by has changed, and [then]
     * goes on with what it gave. Returns whether there was any.
     */
    fun startOver(then: suspend (StatementImport) -> StatementImport = { it }): Boolean {
        val going = work?.takeIf { job?.isActive == true } ?: return false
        run(_state.value) { then(going()) }
        return true
    }

    fun update(change: (StatementImport) -> StatementImport) = _state.update(change)

    /** Drops everything. */
    fun clear() {
        waiting.forEach { it.holding.cancel() }
        waiting.clear()
        next()
    }
}
