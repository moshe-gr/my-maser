package com.example.mymaser.records

import com.example.mymaser.ai.review.ChosenChanges
import com.example.mymaser.ai.review.EntryChange
import com.example.mymaser.ai.review.NameLink
import com.example.mymaser.ai.review.aliasKey
import com.example.mymaser.history.History
import com.example.mymaser.history.NewEntry
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

private fun donation(name: String, amount: Double, emailId: String? = null) =
    NewEntry(name, amount, "ILS", isDonation = true, timeStamp = 1_000, emailId = emailId)

class RecordChangesTest {
    private val fake = FakeRecords()
    private val changes = fake.changes(CoroutineScope(Dispatchers.Unconfined))

    private suspend fun stored(name: String, amount: Double): History =
        changes.addEntries(listOf(donation(name, amount))).single()

    /** The [count] writes since the last time are of one change, stored as a whole or not at all. */
    private fun assertStoredTogether(count: Int) {
        assertEquals(count, fake.writes.size)
        assertNotNull(fake.writes.first())
        assertEquals(1, fake.writes.toSet().size)
        fake.writes.clear()
    }

    @Test
    fun `entries are saved with their ids and the usual percentage, and undone`() = runBlocking {
        val kept = stored("Kept", 1.0)
        val saved = changes.addEntries(listOf(donation("A", 5.0), donation("B", 6.0)))
        assertEquals(listOf(kept) + saved, fake.entries)
        assertEquals(listOf(PERCENTAGE, PERCENTAGE), saved.map { it.maserPercentage })

        changes.undoSave(saved)
        assertEquals(listOf(kept), fake.entries)
    }

    @Test
    fun `emails are settled together with their entries, and offered again on undo`() =
        runBlocking {
            val saved = changes.addEntries(listOf(donation("A", 5.0)), listOf("mail"))
            assertEquals(setOf("mail"), fake.settledEmails.value)
            assertStoredTogether(2)

            changes.undoSave(saved, listOf("mail"))
            assertEquals(emptySet<String>(), fake.settledEmails.value)
            assertEquals(emptyList<History>(), fake.entries)
            assertStoredTogether(2)
        }

    @Test
    fun `an undo keeps what was edited since, and its email isn't offered again`() = runBlocking {
        val entries = listOf(donation("A", 5.0, "mail"), donation("B", 6.0, "mail"))
        val saved = changes.addEntries(entries, listOf("mail"))
        val edited = saved.first().copy(amount = 7.0)
        fake.stored.value += edited.id to edited

        assertEquals(listOf(edited), changes.undoSave(saved, listOf("mail"), entries))
        assertEquals(listOf(edited), fake.entries)
        assertEquals(setOf("mail"), fake.settledEmails.value)
    }

    @Test
    fun `an undo offers again each email that nothing was kept from`() = runBlocking {
        // Nothing from the third was chosen.
        val emails = listOf("first", "second", "third")
        val entries = listOf(donation("A", 5.0, "first"), donation("B", 6.0, "second"))
        val saved = changes.addEntries(entries, emails)
        assertEquals(emails.toSet(), fake.settledEmails.value)
        val edited = saved.first().copy(amount = 7.0)
        fake.stored.value += edited.id to edited

        assertEquals(listOf(edited), changes.undoSave(saved, emails, entries))
        assertEquals(listOf(edited), fake.entries)
        assertEquals(setOf("first"), fake.settledEmails.value)
    }

    @Test
    fun `an email whose entry was deleted since is offered again on undo`() = runBlocking {
        val saved = changes.addEntries(listOf(donation("A", 5.0)), listOf("mail"))
        changes.deleteEntry(saved.single())

        assertEquals(emptyList<History>(), changes.undoSave(saved, listOf("mail")))
        assertEquals(emptySet<String>(), fake.settledEmails.value)
    }

    @Test
    fun `no entry is saved when its email can't be settled`() {
        fake.failsOnEmails = true
        assertThrows(IOException::class.java) {
            runBlocking { changes.addEntries(listOf(donation("A", 5.0)), listOf("mail")) }
        }
        assertEquals(emptyList<History>(), fake.entries)
    }

    @Test
    fun `chosen changes are saved together, and all undone`() = runBlocking {
        val edited = stored("Edited", 1.0)
        val deleted = stored("Deleted", 2.0)
        fake.names[aliasKey(isDonation = true, "Doc Ltd")] = "Old"
        val namesBefore = fake.names.toMap()
        fake.writes.clear()

        val applied = changes.applyChanges(
            ChosenChanges(
                adds = listOf(donation("Added", 3.0)),
                edits = listOf(EntryChange(edited, edited.copy(amount = 9.0))),
                deletes = listOf(deleted),
                links = listOf(NameLink("DOC LTD", "Edited", isDonation = true))
            )
        )
        assertEquals(setOf("Edited" to 9.0, "Added" to 3.0), namesAndAmounts())
        assertEquals(PERCENTAGE, applied.added.single().maserPercentage)
        assertEquals(4, applied.size)
        assertEquals(listOf("Edited"), fake.names.values.toList())
        assertStoredTogether(3)

        assertEquals(setOf(edited.id), changes.undoChanges(applied))
        assertEquals(setOf(edited, deleted), fake.entries.toSet())
        assertEquals(namesBefore, fake.names)
        assertStoredTogether(3)
    }

    @Test
    fun `an undo leaves what the user edited since`() = runBlocking {
        val first = stored("First", 1.0)
        val second = stored("Second", 2.0)
        val applied = changes.applyChanges(
            ChosenChanges(
                adds = listOf(donation("Added", 3.0)),
                edits = listOf(first, second).map { EntryChange(it, it.copy(amount = 9.0)) }
            )
        )
        val again = first.copy(amount = 7.0)
        val added = applied.added.single().copy(note = "Mine")
        fake.stored.value += mapOf(again.id to again, added.id to added)

        assertEquals(setOf(second.id), changes.undoChanges(applied))
        assertEquals(setOf(again, second, added), fake.entries.toSet())
    }

    @Test
    fun `an undo leaves all of a split when a part of it was edited since`() = runBlocking {
        val whole = stored("Split", 10.0)
        val applied = changes.applyChanges(
            ChosenChanges(
                adds = listOf(donation("Split", 4.0), donation("Other", 3.0)),
                edits = listOf(EntryChange(whole, whole.copy(amount = 6.0))),
                addSplits = listOf(whole.id, null)
            )
        )
        val part = applied.added.first().copy(note = "Mine")
        fake.stored.value += part.id to part

        assertEquals(emptySet<Int>(), changes.undoChanges(applied))
        assertEquals(setOf(whole.copy(amount = 6.0), part), fake.entries.toSet())
    }

    @Test
    fun `entries stay saved when the names couldn't be`() = runBlocking {
        fake.failsOnNames = true
        val link = NameLink("DOC LTD", "Name", isDonation = true)
        val applied = changes.applyChanges(
            ChosenChanges(adds = listOf(donation("Added", 3.0)), links = listOf(link))
        )
        assertEquals(1, applied.size)
        assertEquals(0, applied.links)
        assertEquals(setOf("Added" to 3.0), namesAndAmounts())
        changes.undoChanges(applied)
        assertEquals(emptyList<History>(), fake.entries)
    }

    @Test
    fun `a deleted entry comes back as it was`() = runBlocking {
        val entry = stored("Deleted", 2.0)
        changes.deleteEntry(entry)
        assertNull(fake.stored.value[entry.id])
        changes.restoreEntry(entry)
        assertEquals(entry, fake.stored.value[entry.id])
    }

    @Test
    fun `one change that fails to end doesn't hold up another`() {
        val held = CompletableDeferred<Unit>()
        changes.start {
            held.await()
            addEntries(listOf(donation("Late", 1.0)))
        }
        changes.start { addEntries(listOf(donation("Now", 2.0))) }
        assertEquals(setOf("Now" to 2.0), namesAndAmounts())
        held.complete(Unit)
        assertEquals(setOf("Now" to 2.0, "Late" to 1.0), namesAndAmounts())
    }

    private fun namesAndAmounts() = fake.entries.map { it.name to it.amount }.toSet()
}
