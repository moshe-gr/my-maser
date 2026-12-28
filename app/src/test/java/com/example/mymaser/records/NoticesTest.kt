package com.example.mymaser.records

import com.example.mymaser.history.History
import com.example.mymaser.history.NewEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class NoticesTest {
    private var now = 1_000L
    private val notices = Notices { now }
    private var undone = 0

    private fun post(notice: Notice = Notice.EntrySaved): PostedNotice {
        notices.post(notice) { undone++ }
        return notices.current.value!!
    }

    @Test
    fun `a notice stays until it's closed, and is new only once`() {
        val posted = post()
        assertTrue(notices.isFirstShown(posted))
        // As when the phone was turned while it was on screen.
        assertSame(posted, notices.current.value)
        assertTrue(notices.isWorthShowing(posted))
        assertFalse(notices.isFirstShown(posted))

        notices.close(posted)
        assertNull(notices.current.value)
        assertFalse(notices.isWorthShowing(posted))
        assertTrue(notices.isFirstShown(post()))
    }

    @Test
    fun `it's undone once, though it's shown in two windows`() {
        val posted = post()
        notices.undo(posted)
        notices.undo(posted)
        assertEquals(1, undone)
        assertNull(notices.current.value)
    }

    @Test
    fun `a newer notice takes its place, and the older can't close or undo it`() {
        val older = post()
        val newer = post(Notice.EntryDeleted)
        notices.close(older)
        notices.undo(older)
        assertSame(newer, notices.current.value)
        assertEquals(0, undone)
    }

    @Test
    fun `one left from before the app was closed isn't shown long after`() {
        val posted = post()
        now += NOTICE_KEPT_MS - 1
        assertTrue(notices.isWorthShowing(posted))
        now++
        assertFalse(notices.isWorthShowing(posted))
        assertNull(notices.current.value)
    }

    @Test
    fun `what couldn't be done is said however late, but not again long after`() {
        notices.post(Notice.StatementNotSaved)
        val posted = notices.current.value!!
        now += 10 * NOTICE_KEPT_MS
        assertTrue(notices.isWorthShowing(posted))
        assertTrue(notices.isFirstShown(posted))
        assertFalse(notices.isWorthShowing(posted))
        assertNull(notices.current.value)
    }

    @Test
    fun `one without an undo says so`() {
        notices.post(Notice.NamesNotSaved)
        assertFalse(notices.current.value!!.canUndo)
        assertTrue(post().canUndo)
    }

    @Test
    fun `saving posts the notice once it's saved, and undoing it takes the entries away`() {
        val fake = FakeRecords()
        val changes = fake.changes(CoroutineScope(Dispatchers.Unconfined))
        val entry = NewEntry("A", 5.0, "ILS", isDonation = true)
        changes.save(listOf(entry), notices, Notice.EntriesSaved(1), listOf("mail"))
        val posted = notices.current.value!!
        assertEquals(Notice.EntriesSaved(1), posted.notice)
        assertEquals(listOf("A"), fake.entries.map { it.name })
        assertEquals(setOf("mail"), fake.settledEmails.value)

        notices.undo(posted)
        assertEquals(emptyList<History>(), fake.entries)
        assertEquals(emptySet<String>(), fake.settledEmails.value)
    }
}
