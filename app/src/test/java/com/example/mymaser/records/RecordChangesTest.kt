package com.example.mymaser.records

import com.example.mymaser.ai.ChosenChanges
import com.example.mymaser.ai.EntryChange
import com.example.mymaser.ai.NameLink
import com.example.mymaser.history.History
import com.example.mymaser.history.NewEntry
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

private fun donation(name: String, amount: Double) =
    NewEntry(name, amount, "ILS", isDonation = true, timeStamp = 1_000)

class RecordChangesTest {
    private val fake = FakeRecords()
    private val changes = fake.changes(CoroutineScope(Dispatchers.Unconfined))

    private suspend fun stored(name: String, amount: Double): History =
        changes.addEntries(listOf(donation(name, amount))).single()

    @Test
    fun `entries are saved with their ids and the usual percentage, and undone`() = runBlocking {
        val kept = stored("Kept", 1.0)
        val saved = changes.addEntries(listOf(donation("A", 5.0), donation("B", 6.0)))
        assertEquals(listOf(kept) + saved, fake.entries)
        assertEquals(listOf(10f, 10f), saved.map { it.maserPercentage })

        changes.undoSave(saved)
        assertEquals(listOf(kept), fake.entries)
    }

    @Test
    fun `emails are settled together with their entries, and offered again on undo`() =
        runBlocking {
            val saved = changes.addEntries(listOf(donation("A", 5.0)), listOf("mail"))
            assertEquals(setOf("mail"), fake.settledEmails.value)
            assertTrue(fake.writes.all { it })

            changes.undoSave(saved, listOf("mail"))
            assertEquals(emptySet<String>(), fake.settledEmails.value)
            assertEquals(emptyList<History>(), fake.entries)
            assertTrue(fake.writes.all { it })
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
        fake.names["old"] = "Old"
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
        assertEquals(4, applied.size)
        assertTrue("Edited" in fake.names.values)
        assertTrue(fake.writes.all { it })

        assertEquals(setOf(edited.id), changes.undoChanges(applied))
        assertEquals(setOf(edited, deleted), fake.entries.toSet())
        assertEquals(namesBefore, fake.names)
        assertTrue(fake.writes.all { it })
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
