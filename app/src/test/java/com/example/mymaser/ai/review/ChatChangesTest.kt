package com.example.mymaser.ai.review

import com.example.mymaser.ai.query.ActionTarget
import com.example.mymaser.ai.query.ChatData
import com.example.mymaser.ai.query.QueryAnswer
import com.example.mymaser.ai.query.QueryMeasure
import com.example.mymaser.ai.query.QuerySubject
import com.example.mymaser.ai.query.RecordAction
import com.example.mymaser.ai.query.RecordQuery
import com.example.mymaser.ai.query.prepareAction
import com.example.mymaser.history.History
import com.example.mymaser.history.NewEntry
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatChangesTest {

    private val zone = ZoneId.of("Asia/Jerusalem")
    private val now = ZonedDateTime.of(2026, 12, 22, 10, 0, 0, 0, zone)

    private fun at(month: Int, day: Int) =
        ZonedDateTime.of(2026, month, day, 12, 0, 0, 0, zone).toInstant().toEpochMilli()

    private fun donation(
        id: Int,
        name: String,
        amount: Double,
        month: Int,
        day: Int,
        taxCredit: Boolean = true,
        isTaxOnly: Boolean = false
    ) = History(
        id = id,
        timeStamp = at(month, day),
        name = name,
        amount = amount,
        isDonation = true,
        currency = "ILS",
        isTaxOnly = isTaxOnly,
        taxCredit = taxCredit
    )

    private fun chatData(vararg stored: History) = ChatData(
        stored.toList(),
        "ILS",
        balance = 0.0,
        forecast = null,
        now = now,
        shekelEntries = stored.toList()
    )

    private fun review(proposal: ChatProposal, stored: List<History>) =
        reviewChanges(proposal, stored, emptyMap(), now)

    @Test
    fun `a request prepared from older records is checked against them as they are now`() {
        val asked = chatData(donation(1, "Vaad", 500.0, 10, 12))
        val add =
            RecordAction.Add(
                "Vaad",
                70.0,
                QuerySubject.Donations,
                date = LocalDate.of(2026, 12, 21)
            )
        val edit = RecordAction.Change(
            ActionTarget.Matching(RecordQuery(QueryMeasure.Entries, name = "Vaad"), every = true),
            EntryPatch(note = "Ask")
        )

        fun proposed(action: RecordAction) =
            (prepareAction(action, asked) as QueryAnswer.Changes).proposal
        val corrected = asked.stored.single().copy(amount = 600.0)
        val since = donation(2, "Vaad", 70.0, 12, 21)
        val now = listOf(corrected, since)
        assertEquals(since, review(proposed(add), now).adds.single().loggedAs)
        assertEquals(600.0, review(proposed(edit), now).edits.single().after.amount, 0.0)
    }

    @Test
    fun `the day to be reminded is set and cleared with the mark`() {
        val day = LocalDate.of(2027, 1, 5)
        val entry = donation(1, "Vaad", 500.0, 10, 12)
        val marked = entry.patched(EntryPatch(remindOn = day), zone)
        assertEquals(entry.copy(followUp = true, followUpOn = day.toEpochDay()), marked)
        assertEquals(entry, marked.patched(EntryPatch(followUp = false), zone))
        assertEquals(marked.copy(note = "Ask"), marked.patched(EntryPatch(note = "Ask"), zone))
        val remind = EntryPatch(remindOn = day)
        assertEquals(EntryPatch(followUp = false), remind.with(EntryPatch(followUp = false)))
        assertEquals(day, remind.with(EntryPatch(note = "Ask")).remindOn)
    }

    @Test
    fun `an entry that already is tax-only keeps its tax credit off`() {
        val entry = donation(1, "Kollel", 200.0, 9, 10, taxCredit = false, isTaxOnly = true)
        assertEquals(entry, entry.patched(EntryPatch(isTaxOnly = true), zone))
        val maser = entry.copy(isTaxOnly = false)
        assertTrue(maser.patched(EntryPatch(isTaxOnly = true), zone).taxCredit)
    }

    @Test
    fun `undo leaves an entry edited since alone`() {
        val first = donation(1, "Vaad", 500.0, 10, 12)
        val second = donation(2, "Shul", 70.0, 11, 1)
        val edits = listOf(first, second).map { EntryChange(it, it.copy(followUp = true)) }
        val applied = AppliedChanges(emptyList(), edits, emptyList(), emptyMap(), emptyMap())
        assertEquals(listOf(first, second), editsToUndo(applied, edits.map { it.after }))
        val stored = listOf(edits[0].after.copy(amount = 550.0), edits[1].after)
        assertEquals(listOf(second), editsToUndo(applied, stored))
        assertEquals(emptyList<History>(), editsToUndo(applied, emptyList()))
        // The same for added ones, which are deleted instead.
        val added = applied.copy(added = listOf(first, second), edits = emptyList())
        assertEquals(listOf(first, second), addsToUndo(added, listOf(first, second)))
        val corrected = listOf(first.copy(amount = 550.0), second)
        assertEquals(listOf(second), addsToUndo(added, corrected))
    }

    @Test
    fun `undo takes back a whole split or none of it`() {
        val before = donation(1, "Vaad", 1000.0, 3, 5)
        val source = before.copy(amount = 500.0)
        val part = donation(2, "Vaad", 500.0, 3, 20)
        val other = donation(3, "Shul", 70.0, 11, 1)
        val chosen = ChosenChanges(addSplits = listOf(1, null))
        val applied = AppliedChanges(
            added = listOf(part, other),
            edits = listOf(EntryChange(before, source)),
            deleted = emptyList(),
            aliases = emptyMap(),
            previousAliases = emptyMap(),
            splits = splitsOf(chosen, listOf(part, other))
        )

        fun undone(vararg stored: History) = editsToUndo(applied, stored.toList()) to
            addsToUndo(applied, stored.toList())
        assertEquals(listOf(before) to listOf(part, other), undone(source, part, other))
        // Either part edited since keeps both, and what's unrelated is still undone.
        val none = emptyList<History>()
        assertEquals(none to listOf(other), undone(source, part.copy(note = "Ask"), other))
        assertEquals(none to listOf(other), undone(source.copy(note = "Ask"), part, other))
    }

    @Test
    fun `names already remembered are left out, and a confirmed one wins over a rename`() {
        val link = NameLink("מעיין התלמוד", "My kollel", true)
        val proposal = ChatProposal(links = listOf(link))

        fun links(remembered: String) = reviewChanges(
            proposal,
            emptyList(),
            mapOf(aliasKey(true, link.documentName) to remembered),
            now
        ).links
        assertEquals(emptyList<NameLink>(), links("My kollel"))
        assertEquals(listOf(link), links("Other"))

        val renamed = NewEntry(
            "Kollel",
            200.0,
            "ILS",
            true,
            at(1, 1),
            documentName = link.documentName
        )
        assertEquals(
            mapOf(aliasKey(true, link.documentName) to "My kollel"),
            aliasesFrom(ChosenChanges(adds = listOf(renamed), links = listOf(link)), emptyMap())
        )
    }
}
