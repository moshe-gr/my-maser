package com.example.mymaser.ai.query

import com.example.mymaser.ai.chat.ChatTools
import com.example.mymaser.history.History
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalAnswersTest {

    private val zone = ZoneId.of("Asia/Jerusalem")
    private val now = ZonedDateTime.of(2026, 11, 12, 10, 0, 0, 0, zone)

    private fun donation(
        year: Int,
        month: Int,
        amount: Double,
        taxOnly: Boolean = false,
        taxCredit: Boolean = false
    ) = History(
        timeStamp = ZonedDateTime.of(year, month, 1, 0, 30, 0, 0, zone).toInstant().toEpochMilli(),
        name = "Shul",
        amount = amount,
        isDonation = true,
        isTaxOnly = taxOnly,
        taxCredit = taxCredit
    )

    private fun data(vararg entries: History) = ChatData(
        entries.toList(),
        "ILS",
        balance = -50.0,
        forecast = null,
        now = now,
        shekelEntries = entries.toList(),
        waitingForRates = 2,
        shekelsWaitingForRates = 3
    )

    @Test
    fun `this year's giving counts every donation of the year, with the tax-only part`() {
        val given = answerLocally(
            SuggestedQuestion.GivenThisYear,
            data(
                donation(2025, 12, 999.0),
                donation(2026, 1, 100.0),
                donation(2026, 3, 40.0, taxOnly = true)
            )
        )
        assertEquals(LocalAnswer.GivenThisYear(2026, 140.0, 40.0, 2, waitingForRates = 2), given)
    }

    @Test
    fun `the balance is the one Home shows`() {
        assertEquals(
            LocalAnswer.MaserLeft(-50.0, null, waitingForRates = 2),
            answerLocally(SuggestedQuestion.MaserLeft, data())
        )
    }

    @Test
    fun `the tax credit is worked out in shekels, as the chat's tool gives it`() {
        val data = data(donation(2026, 1, 1000.0, taxCredit = true), donation(2026, 2, 500.0))
        val answer = answerLocally(SuggestedQuestion.TaxCredit, data) as LocalAnswer.TaxCredit
        val tool = ChatTools.run(ChatTools.TAX_CREDIT, emptyMap(), data)
        assertEquals(350.0, answer.current.credit, 0.001)
        assertEquals(tool["estimated_credit"], answer.current.credit)
        assertEquals(tool["projected_credit"], answer.projected.credit)
        assertEquals(3, answer.waitingForRates)
    }

    @Test
    fun `the best month is over all years, the latest one when several are equal`() {
        val data = data(
            donation(2025, 5, 100.0),
            donation(2025, 5, 200.0),
            donation(2026, 5, 250.0),
            donation(2026, 6, 300.0)
        )
        assertEquals(
            LocalAnswer.BestMonth(YearMonth.of(2026, 6), 300.0, 1, waitingForRates = 2),
            answerLocally(SuggestedQuestion.BestMonth, data)
        )
    }

    @Test
    fun `months with the same donations are equal, whatever order they were given in`() {
        val given = listOf(listOf(19.99, 49.90, 30.10), listOf(30.10, 49.90, 19.99))
        assertTrue(given[0].reduce(Double::plus) > given[1].reduce(Double::plus))
        val donations = given.flatMapIndexed { index, amounts ->
            amounts.map { donation(2026, 5 + index, it) }
        }
        val best = answerLocally(SuggestedQuestion.BestMonth, data(*donations.toTypedArray()))
        assertEquals(YearMonth.of(2026, 6), (best as LocalAnswer.BestMonth).month)
    }

    @Test
    fun `the best month is the one shown with more`() {
        val best = answerLocally(
            SuggestedQuestion.BestMonth,
            data(donation(2026, 5, 1.005), donation(2026, 6, 1.004))
        )
        assertEquals(YearMonth.of(2026, 5), (best as LocalAnswer.BestMonth).month)
    }

    @Test
    fun `without donations there's no best month`() {
        val best = answerLocally(SuggestedQuestion.BestMonth, data()) as LocalAnswer.BestMonth
        assertNull(best.month)
        assertTrue(best.count == 0)
    }
}
