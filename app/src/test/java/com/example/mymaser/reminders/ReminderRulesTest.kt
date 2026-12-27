package com.example.mymaser.reminders

import com.example.mymaser.history.DueStatus
import com.example.mymaser.history.History
import com.example.mymaser.history.Prediction
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReminderRulesTest {

    private val zone = ZoneId.of("Asia/Jerusalem")

    private fun now(year: Int, month: Int, day: Int) =
        ZonedDateTime.of(year, month, day, 19, 0, 0, 0, zone)

    private fun at(year: Int, month: Int, day: Int) =
        ZonedDateTime.of(year, month, day, 12, 0, 0, 0, zone).toInstant().toEpochMilli()

    private val on = ReminderSettings(enabled = true)

    private fun input(
        now: ZonedDateTime,
        history: List<History> = emptyList(),
        balance: Double = 0.0,
        predictions: List<Prediction> = emptyList(),
        settings: ReminderSettings = on,
        sent: Set<String> = emptySet()
    ) = ReminderInput(history, balance, "ILS", predictions, settings, sent, now)

    private fun prediction(status: DueStatus) = Prediction(
        name = "Salary",
        isDonation = false,
        expectedDate = LocalDate.of(2026, 11, 10),
        amount = 12000.0,
        currency = "ILS",
        status = status
    )

    @Test
    fun `nothing when reminders are off`() {
        val result = computeReminders(
            input(now(2026, 11, 3), balance = 500.0, settings = ReminderSettings(enabled = false))
        )
        assertTrue(result.isEmpty())
    }

    @Test
    fun `only overdue predictions become reminders`() {
        val result = computeReminders(
            input(
                now(2026, 11, 15),
                predictions = listOf(prediction(DueStatus.DueNow), prediction(DueStatus.Overdue))
            )
        )
        assertEquals(listOf(Reminder.ExpectedEntry(prediction(DueStatus.Overdue))), result)
    }

    @Test
    fun `monthly balance reminder early in the month when no recent donation`() {
        val old = History(timeStamp = at(2026, 9, 1), amount = 10.0, isDonation = true)
        val result = computeReminders(input(now(2026, 11, 3), listOf(old), balance = 500.0))
        assertEquals(listOf("balance|2026-11"), result.map { it.key })
    }

    @Test
    fun `no monthly balance reminder after a recent donation or late in the month`() {
        val recent = History(timeStamp = at(2026, 10, 25), amount = 10.0, isDonation = true)
        assertTrue(
            computeReminders(input(now(2026, 11, 3), listOf(recent), balance = 500.0)).isEmpty()
        )
        assertTrue(computeReminders(input(now(2026, 11, 20), balance = 500.0)).isEmpty())
    }

    @Test
    fun `a recent tax-only donation doesn't hold back the monthly balance reminder`() {
        val taxOnly =
            History(
                timeStamp = at(2026, 10, 25),
                amount = 10.0,
                isDonation = true,
                isTaxOnly = true
            )
        val result = computeReminders(input(now(2026, 11, 3), listOf(taxOnly), balance = 500.0))
        assertEquals(listOf("balance|2026-11"), result.map { it.key })
    }

    @Test
    fun `year-end balance reminder in the second half of December`() {
        val result = computeReminders(input(now(2026, 12, 16), balance = 300.0))
        val balance = result.single() as Reminder.Balance
        assertTrue(balance.yearEnd)
        assertEquals("balance-year|2026", balance.key)
    }

    @Test
    fun `no balance reminder when nothing is owed`() {
        assertTrue(computeReminders(input(now(2026, 12, 16), balance = 0.0)).isEmpty())
    }

    @Test
    fun `year in review in early January`() {
        val history = listOf(
            History(timeStamp = at(2026, 6, 1), amount = 300.0, isDonation = true),
            History(timeStamp = at(2025, 6, 1), amount = 200.0, isDonation = true),
            History(timeStamp = at(2026, 6, 1), amount = 9000.0)
        )
        val result = computeReminders(input(now(2027, 1, 3), history))
        assertEquals(listOf(Reminder.YearInReview(2026, 300.0, 200.0, "ILS")), result)
    }

    @Test
    fun `already sent reminders are not repeated`() {
        val result =
            computeReminders(
                input(now(2026, 12, 16), balance = 300.0, sent = setOf("balance-year|2026"))
            )
        assertTrue(result.isEmpty())
    }

    @Test
    fun `disabled types are skipped`() {
        val settings = on.copy(balance = false)
        assertTrue(
            computeReminders(input(now(2026, 12, 16), balance = 300.0, settings = settings))
                .isEmpty()
        )
    }

    @Test
    fun `old sent keys are pruned`() {
        val keys =
            setOf("balance|2024-05", "balance|2025-11", "review|2026", "expected|i|salary|2026-11")
        assertEquals(
            setOf("balance|2025-11", "review|2026", "expected|i|salary|2026-11"),
            pruneSentKeys(keys, LocalDate.of(2026, 11, 10))
        )
    }

    @Test
    fun `no balance reminder while some entries wait for an exchange rate`() {
        val waiting = input(now(2026, 12, 16), balance = 300.0).copy(unconverted = 1)
        assertTrue(computeReminders(waiting).isEmpty())
    }

    @Test
    fun `entries to take care of are brought up once at the start of each month`() {
        val marked = input(now(2027, 1, 3)).copy(followUps = 2)
        val reminder = computeReminders(marked).single()
        assertEquals(Reminder.FollowUps(2, YearMonth.of(2027, 1)), reminder)

        // Not again this month, even when their number changes, but again the next.
        val sent = setOf(reminder.key)
        assertTrue(computeReminders(marked.copy(followUps = 3, alreadySent = sent)).isEmpty())
        val next = marked.copy(now = now(2027, 2, 1), alreadySent = sent)
        assertEquals(listOf("follow-up|2027-02"), computeReminders(next).map { it.key })
    }

    @Test
    fun `no reminder of entries to take care of when there are none, late in the month or off`() {
        val marked = input(now(2027, 2, 3)).copy(followUps = 2)
        assertTrue(computeReminders(marked.copy(followUps = 0)).isEmpty())
        assertTrue(computeReminders(marked.copy(now = now(2027, 2, 8))).isEmpty())
        assertTrue(
            computeReminders(marked.copy(settings = on.copy(followUps = false))).isEmpty()
        )
    }

    @Test
    fun `a chosen day is reminded once, on the day or soon after when it was missed`() {
        fun marked(id: Int, day: LocalDate) = History(
            id = id,
            name = "Fund $id",
            amount = 50.0,
            isDonation = true,
            followUp = true,
            followUpOn = day.toEpochDay()
        )
        val day = LocalDate.of(2026, 11, 15)
        val first = marked(1, day)
        val second = marked(2, day)
        val later = marked(3, day.plusDays(5))
        // Asked for one by one, so the setting about all of them doesn't matter.
        val asked = input(now(2026, 11, 14), settings = on.copy(followUps = false))
            .copy(followUpDays = listOf(first, second, later))
        assertTrue(computeReminders(asked).isEmpty())
        val reminder = Reminder.FollowUpDay(listOf(first, second), day)
        assertEquals(listOf(reminder), computeReminders(asked.copy(now = now(2026, 11, 15))))
        val missed = asked.copy(now = now(2026, 11, 17))
        assertEquals(listOf(reminder), computeReminders(missed))
        val sent = missed.copy(alreadySent = reminder.sentKeys.toSet())
        assertTrue(computeReminders(sent).isEmpty())
        assertEquals(sent.alreadySent, pruneSentKeys(sent.alreadySent, day))
        // Another one set for the same day, after it was sent.
        val added = marked(2026, day)
        assertEquals(
            listOf(Reminder.FollowUpDay(listOf(added), day)),
            computeReminders(sent.copy(followUpDays = listOf(first, second, added)))
        )
        assertTrue(computeReminders(asked.copy(now = now(2027, 2, 1))).isEmpty())
        val done = asked.copy(
            now = now(2026, 11, 15),
            followUpDays = listOf(first.copy(followUp = false))
        )
        assertTrue(computeReminders(done).isEmpty())
    }
}
