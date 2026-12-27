package com.example.mymaser.history

import com.example.mymaser.core.toExact
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NextStepsTest {

    private val zone = ZoneId.of("Asia/Jerusalem")
    private val now = ZonedDateTime.of(2026, 11, 20, 10, 0, 0, 0, zone)
    private var nextId = 1

    private fun entry(day: String, name: String, amount: Int, donation: Boolean = true) = History(
        id = nextId++,
        timeStamp = LocalDate.parse(day).atTime(12, 0).atZone(zone).toInstant().toEpochMilli(),
        name = name,
        amount = amount.toDouble(),
        isDonation = donation,
        maserPercentage = 10F
    )

    /** Without a regular day, so nothing is ever due or missed. */
    private fun irregular(name: String, amount: Int) = listOf(
        entry("2026-06-02", name, amount),
        entry("2026-07-13", name, amount),
        entry("2026-08-24", name, amount)
    )

    private fun monthly(name: String, amount: Int, day: Int, months: IntRange) =
        months.map { entry(LocalDate.of(2026, it, day).toString(), name, amount) }

    private fun input(
        stored: List<History>,
        balance: Double = 0.0,
        dismissed: Set<String> = emptySet()
    ) = NextStepInput(
        stored = stored,
        balance = balance,
        currency = "ILS",
        balanceKnown = true,
        dismissedPredictions = dismissed,
        dismissedSteps = dismissed,
        now = now
    )

    @Test
    fun `income and maser owed suggest the usual donations, never for more than is owed`() {
        val stored = irregular("Yad Eliezer", 180) + irregular("Big Fund", 5000) +
            irregular("Ezer Mizion", 360) + irregular("Shul", 700) +
            entry("2026-11-18", "Acme", 9000, donation = false)
        val step = nextSteps(input(stored, balance = 900.0)).single() as NextStep.GiveMaser
        assertEquals(900.0, step.owed, 0.0)
        assertTrue(step.usual.sumOf { it.amount ?: 0.0 } <= 900.0)
        assertTrue(step.usual.none { it.name == "Big Fund" })
        assertTrue(step.usual.isNotEmpty() && step.usual.all { it.isDonation && !it.isTaxOnly })
        assertTrue(nextSteps(input(stored, 900.0, setOf(step.key))).isEmpty())
        assertTrue(nextSteps(input(stored, 900.0).copy(balanceKnown = false)).isEmpty())
        assertTrue(nextSteps(input(stored, balance = -50.0)).isEmpty())
    }

    @Test
    fun `a donation of just what is owed is suggested, however the sum came out`() {
        val stored = irregular("Yad Eliezer", 180) +
            entry("2026-11-18", "Acme", 1800, donation = false)
        val step = nextSteps(input(stored, balance = 180 - 1e-9)).single() as NextStep.GiveMaser
        assertEquals(listOf("Yad Eliezer"), step.usual.map { it.name })
        assertTrue(nextSteps(input(stored, balance = 179.99)).isEmpty())
    }

    @Test
    fun `a shekel owed is enough for a suggestion, however the sum came out`() {
        val stored = irregular("Shul", 1) + entry("2026-11-18", "Acme", 10, donation = false)
        val step = nextSteps(input(stored, balance = 1 - 1e-9)).single() as NextStep.GiveMaser
        assertEquals(listOf("Shul"), step.usual.map { it.name })
        assertTrue(nextSteps(input(stored, balance = 0.99)).isEmpty())
    }

    @Test
    fun `no usual donation is suggested without new income, or when it was given this month`() {
        val income = entry("2026-11-18", "Acme", 9000, donation = false)
        val usual = irregular("Yad Eliezer", 180)
        assertTrue(nextSteps(input(usual, balance = 900.0)).isEmpty())
        val old = entry("2026-11-01", "Acme", 9000, donation = false)
        assertTrue(nextSteps(input(usual + old, balance = 900.0)).isEmpty())
        val given = usual + income + entry("2026-11-19", "yad eliezer", 180)
        assertTrue(nextSteps(input(given, balance = 900.0)).isEmpty())
        val taxOnly = usual.map { it.copy(isTaxOnly = true) } + income
        assertTrue(nextSteps(input(taxOnly, balance = 900.0)).isEmpty())
        // Its day is still to come this month, so given today it would be expected again.
        val ahead = monthly("Vaad", 70, day = 28, months = 7..10) + income
        assertTrue(nextSteps(input(ahead, balance = 900.0)).isEmpty())
        val dollars = usual.map { it.copy(currency = "USD") } + income
        assertTrue(nextSteps(input(dollars, balance = 900.0)).isEmpty())
    }

    @Test
    fun `a regular entry is missed once its due card is gone, and never doubles it`() {
        val vaad = monthly("Vaad", 70, day = 5, months = 7..10)
        val step = nextSteps(input(vaad)).single() as NextStep.Missed
        assertEquals(LocalDate.of(2026, 11, 5), step.prediction.expectedDate)
        assertTrue(nextSteps(input(vaad, dismissed = setOf(step.prediction.key))).isEmpty())
        assertTrue(nextSteps(input(vaad + entry("2026-11-19", "Vaad", 70))).isEmpty())

        val due = input(vaad).copy(now = now.withDayOfMonth(12))
        assertEquals(1, predictDueEntries(vaad, emptySet(), due.now).size)
        assertTrue(nextSteps(due).isEmpty())
        // The month before was missed too, but the source has a due card already.
        val twice = input(monthly("Vaad", 70, day = 12, months = 6..9))
            .copy(now = now.withDayOfMonth(12))
        assertEquals(1, predictDueEntries(twice.stored, emptySet(), twice.now).size)
        assertTrue(nextSteps(twice).isEmpty())
    }

    @Test
    fun `a regular amount that changed is worth a look, until it's the new usual one`() {
        val before = monthly("Vaad", 70, day = 15, months = 8..10)
        val changed = entry("2026-11-15", "Vaad", 700)
        val step = nextSteps(input(before + changed)).single()
        assertEquals(NextStep.AmountChanged(changed, 70.0), step)
        assertTrue(nextSteps(input(before + changed, dismissed = setOf(step.key))).isEmpty())
        assertTrue(nextSteps(input(before + changed.copy(amount = 70.0))).isEmpty())
        assertTrue(nextSteps(input(before + changed.copy(currency = "USD"))).isEmpty())
        // Pay that differs every month has no usual amount.
        val varies = before.mapIndexed { index, entry -> entry.copy(amount = 70.0 + index) }
        assertTrue(nextSteps(input(varies + changed)).isEmpty())
    }

    @Test
    fun `the same amount saved exactly since the update isn't a changed one`() {
        val before = monthly("Vaad", 0, day = 15, months = 8..10)
            .map { it.copy(amount = 250_000.57f.toExact()) }
        val exact = entry("2026-11-15", "Vaad", 0).copy(amount = 250_000.57)
        assertTrue(nextSteps(input(before + exact)).isEmpty())
        // One of the three before it may be exact already, and they're still one usual amount.
        val mixed = before.dropLast(1) + before.last().copy(amount = 250_000.57)
        val changed = exact.copy(amount = 300_000.0)
        assertEquals(
            NextStep.AmountChanged(changed, 250_000.57),
            nextSteps(input(mixed + changed)).single()
        )
    }

    @Test
    fun `an extra donation beside the regular one isn't a changed amount`() {
        val regular = monthly("Vaad", 700, day = 15, months = 7..11)
        for (day in listOf("2026-11-16", "2026-11-19")) {
            val extra = entry(day, "Vaad", 50)
            assertTrue(day, nextSteps(input(regular + extra)).isEmpty())
            // Without this month's regular one, it may be that one with another amount.
            val step = nextSteps(input(regular.dropLast(1) + extra)).single()
            assertEquals(NextStep.AmountChanged(extra, 700.0), step)
        }
    }

    @Test
    fun `missing receipt numbers matter to someone who saves them`() {
        val donations = irregular("Yad Eliezer", 180).map { it.copy(taxCredit = true) }
        assertTrue(nextSteps(input(donations)).isEmpty())
        val some = donations.mapIndexed { index, entry ->
            if (index == 0) entry.copy(receipt = "12") else entry
        }
        val step = nextSteps(input(some)).single()
        assertEquals(NextStep.ReceiptsMissing(donations.last().id), step)
        assertTrue(nextSteps(input(some, dismissed = setOf(step.key))).isEmpty())
        assertTrue(nextSteps(input(donations.map { it.copy(receipt = "12") })).isEmpty())
        val recent = some.take(1) + entry("2026-11-15", "Shul", 50).copy(taxCredit = true)
        assertTrue(nextSteps(input(recent)).isEmpty())
    }

    @Test
    fun `at most two at once, the most useful first`() {
        val stored = irregular("Yad Eliezer", 180).map { it.copy(taxCredit = true) } +
            entry("2026-05-01", "Shul", 10).copy(receipt = "7") +
            monthly("Vaad", 70, day = 5, months = 7..10) +
            entry("2026-11-18", "Acme", 9000, donation = false)
        val steps = nextSteps(input(stored, balance = 900.0))
        assertEquals(2, steps.size)
        assertTrue(steps[0] is NextStep.GiveMaser)
        assertTrue(steps[1] is NextStep.Missed)
    }

    @Test
    fun `only the latest dismissals are kept, and always the one just made`() {
        val keys = (1..50).map { "amount|$it" }.toSet()
        // Filling in the latest receipt leaves an older donation the one to ask about.
        val kept = dismissing(keys, "receipts|7")
        assertEquals(31, kept.size)
        assertTrue("amount|50" in kept && "amount|20" !in kept && "receipts|7" in kept)
        assertTrue("receipts|7" in dismissing(kept, "amount|51"))
        assertTrue("amount|3" in dismissing(keys, "amount|3"))
        val receipts =
            (2..50).fold(setOf("receipts|1")) { all, id -> dismissing(all, "receipts|$id") }
        assertTrue("receipts|1" in dismissing(receipts, "amount|1"))
    }
}
