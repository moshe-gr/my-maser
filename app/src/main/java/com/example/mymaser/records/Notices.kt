package com.example.mymaser.records

import android.os.SystemClock
import com.example.mymaser.history.NewEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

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

    data object EntryDeleted : Notice

    data object NotForMaser : Notice

    data object NamesNotSaved : Notice

    data object StatementNotSaved : Notice

    data object StatementChanged : Notice
}

/** A [notice] with the way to take back what it's about, if there is one. */
class PostedNotice internal constructor(
    val notice: Notice,
    internal val undo: (() -> Unit)?,
    internal val postedAt: Long
) {
    val canUndo: Boolean get() = undo != null
}

/**
 * The latest notice, held outside the screens, so it's still there after the phone is turned. An
 * undo may run once the ViewModel that offered it is gone, so what it saves must not depend on that.
 */
class Notices internal constructor(private val now: () -> Long) {

    private val _current = MutableStateFlow<PostedNotice?>(null)
    val current: StateFlow<PostedNotice?> = _current.asStateFlow()

    private val _remindersOff = MutableStateFlow(false)

    /** A day to be reminded on was saved, and no reminder would come. */
    val remindersOff: StateFlow<Boolean> = _remindersOff.asStateFlow()

    /** The last one that was shown, which isn't new when it's shown again. */
    private var shown: PostedNotice? = null

    /** Takes the place of the one before it. */
    fun post(notice: Notice, undo: (() -> Unit)? = null) {
        _current.value = PostedNotice(notice, undo, now())
    }

    /** Whether [posted] is still worth showing. If not, it's dropped. */
    fun isWorthShowing(posted: PostedNotice): Boolean {
        val isRecent = now() - posted.postedAt < NOTICE_KEPT_MS
        if (!isRecent) close(posted)
        return isRecent
    }

    /** Whether [posted] is shown for the first time, rather than again on a new screen. */
    fun isFirstShown(posted: PostedNotice): Boolean {
        val isFirst = shown !== posted
        shown = posted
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

    fun closeRemindersOff() {
        _remindersOff.value = false
    }

    companion object {
        /** One for all ViewModels. */
        val instance = Notices(SystemClock::elapsedRealtime)
    }
}

/** Saves [entries], says so with [notice], and offers to undo it. See [RecordChanges.addEntries]. */
internal fun RecordChanges.save(
    entries: List<NewEntry>,
    notices: Notices,
    notice: Notice,
    emailIds: List<String> = emptyList()
) = start {
    val saved = addEntries(entries, emailIds)
    notices.post(notice) { start { undoSave(saved, emailIds) } }
}
