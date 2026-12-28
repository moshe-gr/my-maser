package com.example.mymaser.ai.query

import com.example.mymaser.ai.reading.ExtractedEntry
import com.example.mymaser.ai.review.EntryPatch
import com.example.mymaser.history.History
import com.example.mymaser.history.HistoryQuery
import com.example.mymaser.history.NextStep
import com.example.mymaser.history.Prefill
import com.example.mymaser.history.TimeFilter
import com.example.mymaser.history.TypeFilter
import com.example.mymaser.history.expectedEntries
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AnswerActionsTest {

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

    /** Vaad misses its November, Shul its October and November, and Kollel comes later. */
    private val entries = listOf(
        entry("2026-08-02", "Vaad", 70),
        entry("2026-09-02", "Vaad", 70),
        entry("2026-10-02", "Vaad", 70),
        entry("2026-07-10", "Shul", 50),
        entry("2026-08-10", "Shul", 50),
        entry("2026-09-12", "Shul", 50),
        entry("2026-08-25", "Kollel", 90),
        entry("2026-09-25", "Kollel", 90),
        entry("2026-10-25", "Kollel", 90)
    )

    private fun dataOf(entries: List<History>, balance: Double = 1200.0) = ChatData(
        entries,
        "ILS",
        balance = balance,
        forecast = null,
        now = now,
        shekelEntries = entries
    )

    private val data = dataOf(entries)

    private fun actions(query: RecordQuery, data: ChatData = this.data) =
        actionsFor(runQuery(query, data)!!, data)

    private val list = RecordQuery(QueryMeasure.Entries, QuerySubject.Donations)

    @Test
    fun `maser still owed offers to add a donation, and maser given ahead doesn't`() {
        val action = actions(RecordQuery(QueryMeasure.MaserLeft)).single()
        assertEquals(AnswerButton.AddDonation, action.button)
        assertTrue((action.action as AppAction.OpenForm).prefill.isDonation)
        val ahead = dataOf(entries, balance = -20.0)
        assertTrue(actions(RecordQuery(QueryMeasure.MaserLeft), ahead).isEmpty())
    }

    @Test
    fun `a list can be marked, without those that are, and a single entry reminded about`() {
        val marked = entries.map { if (it.id == 1) it.copy(followUp = true) else it }
        val action = actions(list.copy(name = "Vaad"), dataOf(marked)).single()
        assertEquals(AnswerButton.TakeCare to 2, action.button to action.count)
        val proposal = (action.action as AppAction.Review).proposal
        assertEquals(setOf(2, 3), proposal.edits.keys)
        assertEquals(setOf(EntryPatch(followUp = true)), proposal.edits.values.toSet())

        val last = actions(list.copy(sort = QuerySort.Newest, limit = 1)).single()
        assertEquals(AnswerAction(AnswerButton.Remind, AppAction.Remind(9)), last)
        val done = entries.map { it.copy(followUp = true) }
        assertTrue(actions(list, dataOf(done)).isEmpty())
        assertTrue(actions(list.copy(min = 5000.0)).isEmpty())
        assertTrue(actions(list.copy(measure = QueryMeasure.Total)).isEmpty())
    }

    @Test
    fun `what should have come by now can be added on its own days`() {
        val action = actions(RecordQuery(QueryMeasure.Recurring, QuerySubject.Donations)).single()
        assertEquals(AnswerButton.AddMissing to 3, action.button to action.count)
        val adds = (action.action as AppAction.Review).proposal.adds
        assertEquals(
            listOf(
                "Shul" to LocalDate.of(2026, 10, 10),
                "Vaad" to LocalDate.of(2026, 11, 2),
                "Shul" to LocalDate.of(2026, 11, 10)
            ),
            adds.map { it.entry.name to it.entry.date }
        )
        val kollel =
            RecordQuery(QueryMeasure.Recurring, QuerySubject.Donations, name = "Kollel")
        assertTrue(actions(kollel).isEmpty())
    }

    @Test
    fun `a next step's button prepares just what its card says`() {
        val shul = Prefill("Shul", 50.0, "USD", isDonation = true, taxCredit = true)
        val give = NextStep.GiveMaser(900.0, "ILS", listOf(shul), incomeId = 1).action(data)
        val given = (give as AppAction.Review).proposal
        val gift = given.adds.single()
        assertEquals(
            ExtractedEntry(true, "Shul", 50.0, "USD", now.toLocalDate(), taxCredit = true),
            gift.entry
        )
        assertFalse(gift.isTaxOnly)
        assertEquals(entries.map { it.id }.toSet(), given.knownIds)

        val vaad = expectedEntries(entries, emptySet(), now, listOf(YearMonth.of(2026, 11)))
            .first { it.name == "Vaad" }
        val missed = NextStep.Missed(vaad).action(data) as AppAction.Review
        val entry = missed.proposal.adds.single().entry
        assertEquals("Vaad" to LocalDate.of(2026, 11, 2), entry.name to entry.date)

        assertEquals(
            AppAction.ShowHistory(
                HistoryQuery(text = "Vaad", nameOnly = true, type = TypeFilter.Donations)
            ),
            NextStep.AmountChanged(entries.first(), 60.0).action(data)
        )
        assertEquals(
            AppAction.ShowHistory(HistoryQuery(type = TypeFilter.NoReceipt)),
            NextStep.ReceiptsMissing(1).action(data)
        )
    }

    @Test
    fun `a tax credit answer shows that year's donations without a receipt number`() {
        val credited = entries.map { it.copy(taxCredit = it.id < 4, receipt = "7".take(it.id - 1)) }
        val answer = RecordQuery(QueryMeasure.TaxCredit, period = QueryPeriod.ThisYear)
        val action = actions(answer, dataOf(credited)).single()
        assertEquals(AnswerButton.ShowWithoutReceipt to 1, action.button to action.count)
        assertEquals(
            HistoryQuery(
                type = TypeFilter.NoReceipt,
                time = TimeFilter.SpecificYear,
                year = 2026
            ),
            (action.action as AppAction.ShowHistory).query
        )
        assertTrue(actions(answer).isEmpty())
    }
}
