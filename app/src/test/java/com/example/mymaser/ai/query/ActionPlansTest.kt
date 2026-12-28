package com.example.mymaser.ai.query

import com.example.mymaser.ai.review.AppliedChanges
import com.example.mymaser.ai.review.ChosenChanges
import com.example.mymaser.ai.review.EntryPatch
import com.example.mymaser.ai.review.editsToUndo
import com.example.mymaser.ai.review.reviewChanges
import com.example.mymaser.gui.viewmodels.ChatMessage
import com.example.mymaser.gui.viewmodels.withSaved
import com.example.mymaser.gui.viewmodels.withUndone
import com.example.mymaser.history.History
import com.example.mymaser.history.expectedEntries
import com.example.mymaser.history.followUpDay
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionPlansTest {

    private val zone = ZoneId.of("Asia/Jerusalem")
    private val now = ZonedDateTime.of(2026, 11, 12, 10, 0, 0, 0, zone)
    private var nextId = 1

    private fun entry(day: String, name: String, amount: Int, donation: Boolean = true) = History(
        id = nextId++,
        timeStamp = LocalDate.parse(day).atTime(12, 0).atZone(zone).toInstant().toEpochMilli(),
        name = name,
        amount = amount.toDouble(),
        isDonation = donation,
        maserPercentage = 10F
    )

    private fun dataOf(vararg entries: History) = ChatData(
        entries.toList(),
        "ILS",
        balance = 1200.0,
        forecast = null,
        now = now,
        shekelEntries = entries.toList()
    )

    /** 1-3 Yad Eliezer, 4 Shul, 5 Acme. */
    private val data = dataOf(
        entry("2026-08-05", "Yad Eliezer", 180),
        entry("2026-09-05", "Yad Eliezer", 180),
        entry("2026-10-05", "Yad Eliezer", 180),
        entry("2026-11-11", "Shul", 600).copy(isTaxOnly = true, taxCredit = true),
        entry("2026-11-10", "Acme", 12_000, donation = false)
    )

    private val donations = RecordQuery(QueryMeasure.Entries, QuerySubject.Donations)
    private val mark = EntryPatch(followUp = true)

    private fun proposal(
        action: RecordAction,
        data: ChatData = this.data,
        last: QueryAnswer? = null
    ) = (prepareAction(action, data, last) as QueryAnswer.Changes).proposal

    private fun matching(query: RecordQuery, every: Boolean = false) =
        ActionTarget.Matching(query, every)

    @Test
    fun `an added entry takes after the last one of its name`() {
        val add = proposal(
            RecordAction.Add("shul", 50.0, date = LocalDate.of(2026, 11, 11), note = "Kiddush")
        ).adds.single()
        assertEquals("Shul", add.entry.name)
        assertTrue(add.entry.isDonation && add.isTaxOnly && add.entry.taxCredit)
        assertEquals("ILS", add.entry.currency)
        assertEquals("Kiddush", add.note)
        assertNull(add.loggedAs)
        // Said outright, it isn't.
        val maser = RecordAction.Add("Shul", 50.0, QuerySubject.MaserDonations)
        assertFalse(proposal(maser).adds.single().isTaxOnly)
    }

    @Test
    fun `a large amount is added exactly`() {
        val add = proposal(RecordAction.Add("Shul", 1_234_567.89)).adds.single()
        assertEquals(1_234_567.89, add.entry.amount, 0.0)
    }

    @Test
    fun `an entry that looks logged already says so`() {
        val action =
            RecordAction.Add(
                "Shul",
                600.0,
                QuerySubject.Donations,
                date = LocalDate.of(2026, 11, 11)
            )
        assertEquals(4, proposal(action).adds.single().loggedAs?.id)
    }

    @Test
    fun `a new name needs the kind to be said, and a day to be reminded marks it`() {
        assertNull(prepareAction(RecordAction.Add("New Fund", 50.0), data))
        val day = LocalDate.of(2026, 11, 15)
        val add = proposal(
            RecordAction.Add("New Fund", 50.0, QuerySubject.Donations, remindOn = day)
        ).adds.single()
        assertEquals("New Fund", add.entry.name)
        assertEquals(now.toLocalDate(), add.entry.date)
        assertTrue(add.followUp)
        assertEquals(day, add.remindOn)
    }

    @Test
    fun `the usual entries are this month's due by now or soon, never dated later than today`() {
        val usual = dataOf(
            *data.entries.toTypedArray(),
            entry("2026-08-17", "Ezer Mizion", 360),
            entry("2026-09-17", "Ezer Mizion", 360),
            entry("2026-10-17", "Ezer Mizion", 360),
            entry("2026-08-25", "Kollel", 90),
            entry("2026-09-25", "Kollel", 90),
            entry("2026-10-25", "Kollel", 90),
            entry("2026-08-02", "Vaad", 70),
            entry("2026-09-02", "Vaad", 70),
            entry("2026-10-02", "Vaad", 70),
            entry("2026-11-02", "Vaad", 70)
        )
        val adds = proposal(RecordAction.AddUsual(QuerySubject.Donations), usual).adds
        assertEquals(
            listOf(
                Triple("Yad Eliezer", 180.0, LocalDate.of(2026, 11, 5)),
                Triple("Ezer Mizion", 360.0, LocalDate.of(2026, 11, 12))
            ),
            adds.map { Triple(it.entry.name, it.entry.amount, it.entry.date) }
        )
        // Once saved they count as this month's, so they aren't offered again.
        val saved = usual.stored + adds.map {
            entry(it.entry.date.toString(), it.entry.name, it.entry.amount.toInt())
        }
        val left = expectedEntries(saved, emptySet(), now, listOf(YearMonth.from(now)))
        assertEquals(listOf("Kollel"), left.map { it.name })
        val one = RecordAction.AddUsual(QuerySubject.Everything, "ezer mizion")
        assertEquals(
            QueryAnswer.Unchanged(UnchangedReason.UsualAhead),
            prepareAction(one.copy(name = "Kollel"), usual)
        )
        assertEquals("Ezer Mizion", proposal(one, usual).adds.single().entry.name)
        assertNull(prepareAction(one.copy(name = "Nobody"), usual))
        assertEquals(
            QueryAnswer.Unchanged(UnchangedReason.UsualLogged),
            prepareAction(one.copy(name = "Vaad"), usual)
        )
        assertEquals(
            QueryAnswer.Unchanged(UnchangedReason.UsualLogged),
            prepareAction(RecordAction.AddUsual(QuerySubject.Income), usual)
        )
    }

    @Test
    fun `the last one is changed, and only it`() {
        val last = matching(donations.copy(sort = QuerySort.Newest, limit = 1))
        val proposal = proposal(RecordAction.Change(last, EntryPatch(amount = 200.0)))
        assertEquals(mapOf(4 to EntryPatch(amount = 200.0)), proposal.edits)
        assertFalse(proposal.chooseFrom)
        assertEquals(data.entries.map { it.id }.toSet(), proposal.knownIds)
    }

    @Test
    fun `when several match and one was meant, none is chosen for the user`() {
        val one = matching(donations.copy(name = "yad eliezer"))
        val change = proposal(RecordAction.Change(one, mark))
        assertEquals(setOf(1, 2, 3), change.edits.keys)
        assertTrue(change.chooseFrom)
        val delete = proposal(RecordAction.Delete(one))
        assertEquals(setOf(1, 2, 3), delete.deletes)
        assertTrue(reviewChanges(delete, data.stored, emptyMap(), now).chooseFrom)
        // Every one of them is there to choose, and a receipt is only for one.
        val many = dataOf(*List(120) { entry("2026-10-01", "Shul", 50) }.toTypedArray())
        val shul = matching(donations.copy(name = "Shul"))
        assertEquals(120, proposal(RecordAction.Delete(shul), many).deletes.size)
        val receipt = proposal(RecordAction.Change(one, EntryPatch(receipt = "77")))
        assertTrue(reviewChanges(receipt, data.stored, emptyMap(), now).pickOne)
        assertFalse(reviewChanges(change, data.stored, emptyMap(), now).pickOne)
        val given = data.stored.map { if (it.id == 2) it.copy(receipt = "77") else it }
        assertTrue(reviewChanges(receipt, given, emptyMap(), now).isEmpty)
        // One that had the receipt before, but not the rest of the change, isn't the one chosen.
        val both = RecordAction.Change(one, EntryPatch(receipt = "77", followUp = true))
        val had = dataOf(*given.toTypedArray())
        val offered = proposal(both, had)
        assertEquals(3, reviewChanges(offered, given, emptyMap(), now).edits.size)
        val saved = given.map { if (it.id == 2) it.copy(followUp = true) else it }
        assertTrue(reviewChanges(offered, saved, emptyMap(), now).isEmpty)
        // Saved from this answer, and then the mark was cleared.
        assertTrue(reviewChanges(offered, given, emptyMap(), now, savedEdits = setOf(2)).isEmpty)
        // The receipt was taken off since, so it can go on another.
        val without = given.map { if (it.id == 2) it.copy(receipt = "") else it }
        assertEquals(
            3,
            reviewChanges(offered, without, emptyMap(), now, savedEdits = setOf(2)).edits.size
        )
        val marked = data.stored.map { if (it.id == 2) it.copy(followUp = true) else it }
        assertEquals(2, reviewChanges(change, marked, emptyMap(), now).edits.size)
        // All of them were meant, or there's only one.
        assertFalse(proposal(RecordAction.Change(one.copy(every = true), mark)).chooseFrom)
        assertFalse(
            proposal(RecordAction.Delete(matching(donations.copy(name = "Shul")))).chooseFrom
        )
    }

    @Test
    fun `a receipt number stays with its donation when undo leaves that alone`() {
        val one = matching(donations.copy(name = "yad eliezer"))
        val proposal =
            proposal(RecordAction.Change(one, EntryPatch(receipt = "77", followUp = true)))

        fun offered(answer: ChatMessage.Answer, stored: List<History>) = reviewChanges(
            proposal,
            stored,
            emptyMap(),
            now,
            answer.savedAdds,
            answer.savedEdits
        ).edits.map { it.before.id }.toSet()

        fun List<History>.with(entry: History) = map { if (it.id == entry.id) entry else it }
        val before = ChatMessage.Answer("Text", proposal)
        assertEquals(setOf(1, 2, 3), offered(before, data.stored))
        val edit = reviewChanges(proposal, data.stored, emptyMap(), now).edits
            .single { it.before.id == 2 }
        val applied =
            AppliedChanges(emptyList(), listOf(edit), emptyList(), emptyMap(), emptyMap())
        val saved = before.withSaved(ChosenChanges(edits = listOf(edit)), applied)
        val stored = data.stored.with(edit.after)

        fun undone(stored: List<History>): Set<Int> {
            val back = editsToUndo(applied, stored)
            val answer = saved.withUndone(before, back.map { it.id }.toSet())
            return offered(answer, back.fold(stored) { all, entry -> all.with(entry) })
        }
        assertEquals(emptySet<Int>(), offered(saved, stored))
        assertEquals(setOf(1, 2, 3), undone(stored))
        // Its mark was cleared before the undo, which then doesn't touch it.
        assertEquals(emptySet<Int>(), undone(stored.with(edit.after.copy(followUp = false))))
    }

    @Test
    fun `this and these are what the last answer was about`() {
        val answer = runQuery(donations.copy(name = "Yad Eliezer"), data)
        val day = LocalDate.of(2026, 11, 15)
        val remind = RecordAction.Change(ActionTarget.LastAnswer(), EntryPatch(remindOn = day))
        val proposal = proposal(remind, last = answer)
        assertEquals(setOf(1, 2, 3), proposal.edits.keys)
        assertFalse(proposal.chooseFrom)
        val after = reviewChanges(proposal, data.stored, emptyMap(), now).edits.first().after
        assertTrue(after.followUp)
        assertEquals(day, after.followUpDay)
        // "Delete this" about several is too easily misheard to start chosen.
        val delete = RecordAction.Delete(ActionTarget.LastAnswer())
        assertTrue(proposal(delete, last = answer).chooseFrom)
        assertNull(prepareAction(delete, data, null))
        // "The tax-only one of these".
        val taxOnly = ActionTarget.LastAnswer(QuerySubject.TaxOnlyDonations)
        val everything = runQuery(RecordQuery(QueryMeasure.Entries), data)
        assertEquals(setOf(4), proposal(RecordAction.Delete(taxOnly), last = everything).deletes)
        assertNull(prepareAction(RecordAction.Delete(taxOnly), data, answer))
        assertNull(prepareAction(delete, data, QueryAnswer.Unchanged(UnchangedReason.AlreadySo)))
    }

    @Test
    fun `a request for all of them means every one, or none when there are too many`() {
        fun marking(count: Int): QueryAnswer? {
            val many = List(count) { entry("2026-10-01", "Shul", it + 1) }
            val all = matching(donations.copy(name = "Shul"), every = true)
            return prepareAction(RecordAction.Change(all, mark), dataOf(*many.toTypedArray()))
        }
        assertEquals(150, (marking(150) as QueryAnswer.Changes).proposal.edits.size)
        assertNull(marking(301))
    }

    @Test
    fun `these are only the entries of the rows shown`() {
        val most = RecordQuery(
            QueryMeasure.Total,
            QuerySubject.Donations,
            groupBy = QueryGrouping.Name,
            limit = 1
        )
        val answer = runQuery(most, data) as QueryAnswer.Records
        assertEquals(RowLabel.Name("Shul"), answer.rows.single().label)
        assertEquals(listOf(4), answer.entryIds)
        val change = RecordAction.Change(ActionTarget.LastAnswer(), mark)
        assertEquals(setOf(4), proposal(change, last = answer).edits.keys)
    }

    @Test
    fun `an answer's table and what this means are the same entries`() {
        val biggest = donations.copy(sort = QuerySort.Largest, limit = 2)
        val answer = runQuery(biggest, data) as QueryAnswer.Records
        assertEquals(2, answer.rows.size)
        assertEquals(4, answer.entryIds.first())
        assertEquals(2, answer.entryIds.size)
        val total = runQuery(RecordQuery(QueryMeasure.Total, QuerySubject.Donations), data)
        assertEquals(setOf(1, 2, 3, 4), (total as QueryAnswer.Records).entryIds.toSet())
    }

    @Test
    fun `what can't be done to an entry isn't prepared`() {
        val income = matching(RecordQuery(QueryMeasure.Entries, QuerySubject.Income))
        assertNull(prepareAction(RecordAction.Change(income, EntryPatch(receipt = "12")), data))
        val dollars = RecordAction.Change(income, EntryPatch(amount = 5.0), currency = "USD")
        assertNull(prepareAction(dollars, data))
        val everyone = matching(donations, every = true)
        assertNull(prepareAction(RecordAction.Change(everyone, EntryPatch(receipt = "12")), data))
    }

    @Test
    fun `nothing found, nothing to change and an unknown name each say so`() {
        val none = matching(donations.copy(min = 5000.0))
        val empty = prepareAction(RecordAction.Delete(none), data) as QueryAnswer.Records
        assertEquals(0, empty.count)
        val shul = matching(donations.copy(name = "Shul"))
        assertEquals(
            QueryAnswer.Unchanged(UnchangedReason.AlreadySo),
            prepareAction(RecordAction.Change(shul, EntryPatch(isTaxOnly = true)), data)
        )
        val delete = RecordAction.Delete(matching(donations.copy(name = "יד אליעזר")))
        val unknown = prepareAction(delete, data) as QueryAnswer.UnknownName
        assertEquals(listOf("Yad Eliezer"), unknown.suggestions)
        assertEquals(delete, unknown.action)
        assertEquals(
            setOf(1, 2, 3),
            proposal(delete.about("Yad Eliezer")).deletes
        )
        assertNull(
            prepareAction(RecordAction.Delete(matching(donations.copy(name = "Qwerty"))), data)
        )
    }
}
