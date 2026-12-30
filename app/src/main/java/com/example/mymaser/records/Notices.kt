package com.example.mymaser.records

import android.os.SystemClock
import com.example.mymaser.history.History
import com.example.mymaser.history.NewEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.withLock

/** Undoing what was done longer ago, after the app was closed, isn't expected any more. */
internal const val NOTICE_KEPT_MS = 60_000L

/** What was done, or couldn't be, for the screen to put into words. */
sealed interface Notice {
    /** Of what the user saved, which is felt as well. */
    sealed interface Saved : Notice

    data object EntrySaved : Saved

    data class EntriesSaved(val count: Int) : Saved

    data class ChangesSaved(val count: Int, val withNames: Boolean) : Saved

    data class StatementSaved(val txns: Int) : Saved

    data class LoansSaved(val count: Int) : Saved

    data object PayslipSaved : Saved

    data object SavingSaved : Saved

    /** Of what Muse sent: [saved] together, while [left] weren't, and wait still. */
    data class BatchSaved(val saved: Int, val left: Int) : Saved

    /** Of what Muse sent, [count] that the user doesn't want. */
    data class Dismissed(val count: Int) : Notice

    /** An undo left [count] entries, as the user edited them since. */
    data class EditedKept(val count: Int) : Notice

    data object EntryDeleted : Notice

    data object NotForMaser : Notice

    data object NamesNotSaved : Notice

    data object StatementNotSaved : Notice

    data object StatementChanged : Notice

    /** What Muse sent was saved or dismissed elsewhere, so it wasn't saved a second time. */
    data object NoLongerWaiting : Notice
}

/** A [notice] with the way to take back what it's about, if there is one. */
class PostedNotice internal constructor(
    val notice: Notice,
    internal val undo: (() -> Unit)?,
    internal val postedAt: Long
) {
    val canUndo: Boolean get() = undo != null

    /** Kept here, as what [Notices] held on to would keep a closed screen's ViewModel. */
    internal var wasShown = false
}

/**
 * The latest notice, held outside the screens, so it's still there after the phone is turned. An
 * undo may run once the ViewModel that offered it is gone, so what it saves must not depend on that.
 */
class Notices internal constructor(private val now: () -> Long) {

    private val _current = MutableStateFlow<PostedNotice?>(null)
    val current: StateFlow<PostedNotice?> = _current.asStateFlow()

    private val _remindersOff = MutableStateFlow(false)

    /** A day to be reminded on was saved, and no reminder would come. For a screen to take over. */
    val remindersOff: StateFlow<Boolean> = _remindersOff.asStateFlow()

    /** Takes the place of the one before it. */
    fun post(notice: Notice, undo: (() -> Unit)? = null) {
        _current.value = PostedNotice(notice, undo, now())
    }

    /**
     * Whether [posted] is still worth showing. If not, it's dropped. What couldn't be done is still
     * said however late, unless it was shown already.
     */
    fun isWorthShowing(posted: PostedNotice): Boolean {
        val growsOld = posted.canUndo || posted.wasShown
        if (growsOld && now() - posted.postedAt >= NOTICE_KEPT_MS) close(posted)
        return _current.value === posted
    }

    /** Whether [posted] is shown for the first time, rather than again on a new screen. */
    fun isFirstShown(posted: PostedNotice): Boolean {
        val isFirst = !posted.wasShown
        posted.wasShown = true
        return isFirst
    }

    /** The user has seen it. */
    fun close(posted: PostedNotice) {
        _current.compareAndSet(posted, null)
    }

    /** Once only, even if it's shown in two windows. */
    fun undo(posted: PostedNotice) {
        if (_current.compareAndSet(posted, null)) posted.undo?.invoke()
    }

    fun sayRemindersOff() {
        _remindersOff.value = true
    }

    fun consumeRemindersOff() {
        _remindersOff.value = false
    }

    companion object {
        /** One for all ViewModels. */
        val instance = Notices(SystemClock::elapsedRealtime)
    }
}

/** Who gave what was saved, to be told of it. None of these may hold on to a screen. */
class SaveOrigin(
    /** Not once it was saved or dismissed, as it may be open in two windows. */
    val isWaiting: () -> Boolean,
    val onSaved: suspend () -> Unit,
    val onUndone: suspend () -> Unit
)

/**
 * Saves [entries], says so with [notice], and offers to undo it. Nothing is saved when its [origin]
 * doesn't wait any more. See [RecordChanges.addEntries].
 */
internal fun RecordChanges.save(
    entries: List<NewEntry>,
    notices: Notices,
    notice: Notice,
    emailIds: List<String> = emptyList(),
    origin: SaveOrigin? = null
) = start {
    val saved = if (origin == null) {
        addEntries(entries, emailIds)
    } else {
        settling.withLock {
            if (origin.isWaiting()) {
                addEntries(entries, emailIds).also { origin.onSaved() }
            } else {
                null
            }
        }
    }
    if (saved == null) {
        notices.post(Notice.NoLongerWaiting)
        return@start
    }
    notices.post(notice) {
        start {
            val kept = undoSave(saved, emailIds, entries)
            // With one of them kept, it would come a second time.
            if (kept.isEmpty()) origin?.onUndone()
            notices.sayKept(kept)
        }
    }
}

/** Says that an undo left the [kept] entries, if any. */
internal fun Notices.sayKept(kept: List<History>) {
    if (kept.isNotEmpty()) post(Notice.EditedKept(kept.size))
}
