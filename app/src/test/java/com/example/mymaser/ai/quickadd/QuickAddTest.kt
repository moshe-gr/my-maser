package com.example.mymaser.ai.quickadd

import com.example.mymaser.history.Prefill
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class QuickAddTest {

    private val incomes = listOf("Acme Ltd", "משכורת")
    private val donations = listOf("Yad Eliezer", "יד אליעזר", "Kupat Ha'ir")

    private val today = LocalDate.of(2026, 11, 12)

    private fun parse(text: String) = parseQuickAdd(text, incomes, donations, today)

    private fun parsed(
        name: String,
        amount: Double,
        currency: String?,
        isDonation: Boolean,
        date: LocalDate? = null
    ) = QuickAdd.Parsed(Prefill(name, amount, currency, isDonation), date)

    private fun gave(date: LocalDate?) = parsed("Yad Eliezer", 180.0, null, true, date)

    @Test
    fun `english donation with keyword`() {
        assertEquals(parsed("Yad Eliezer", 180.0, null, true), parse("gave 180 to yad eliezer"))
    }

    @Test
    fun `hebrew donation with attached prefix matches the known name`() {
        assertEquals(parsed("יד אליעזר", 180.0, "ILS", true), parse("תרמתי 180 ש\"ח ליד אליעזר"))
    }

    @Test
    fun `known name alone decides the kind`() {
        assertEquals(parsed("Acme Ltd", 14200.0, null, false), parse("acme ltd 14,200"))
    }

    @Test
    fun `income noun becomes the name`() {
        assertEquals(parsed("salary", 9500.5, "USD", false), parse($$"salary $9500.50"))
    }

    @Test
    fun `new hebrew recipient drops the to-prefix`() {
        assertEquals(parsed("ישיבה", 100.0, null, true), parse("נתתי 100 לישיבה"))
    }

    @Test
    fun `several amounts or both kinds go to the model`() {
        assertEquals(QuickAdd.NeedsAi, parse("got 2000 salary and gave 200 to yad eliezer"))
        assertEquals(QuickAdd.NeedsAi, parse("gave 180 and 200 to yad eliezer"))
    }

    @Test
    fun `yesterday and today are read`() {
        val yesterday = LocalDate.of(2026, 11, 11)
        assertEquals(gave(yesterday), parse("yesterday gave 180 to yad eliezer"))
        assertEquals(
            gave(LocalDate.of(2026, 11, 10)),
            parse("gave 180 to yad eliezer the day before yesterday")
        )
        assertEquals(gave(null), parse("gave 180 to yad eliezer today"))
        assertEquals(
            parsed("יד אליעזר", 180.0, null, true, yesterday),
            parse("תרמתי 180 ליד אליעזר אתמול")
        )
        assertEquals(parsed("ישיבה", 100.0, null, true), parse("נתתי 100 לישיבה היום"))
    }

    @Test
    fun `a date is read day first, as the last time it came round`() {
        assertEquals(gave(LocalDate.of(2025, 12, 5)), parse("on 5.12 gave 180 to yad eliezer"))
        assertEquals(gave(LocalDate.of(2026, 11, 5)), parse("gave 180 to yad eliezer 5/11"))
        assertEquals(gave(LocalDate.of(2026, 3, 8)), parse("8.3.26 gave 180 to yad eliezer"))
        assertEquals(
            gave(LocalDate.of(2025, 12, 1)),
            parse("gave 180 to yad eliezer on december 1")
        )
        assertEquals(
            gave(LocalDate.of(2026, 9, 3)),
            parse("gave 180 on the 3rd of sept to yad eliezer")
        )
        assertEquals(gave(LocalDate.of(2024, 3, 2)), parse("gave 180 to yad eliezer Mar 2nd, 2024"))
        val hebrew = parsed("יד אליעזר", 180.0, "ILS", true, LocalDate.of(2026, 10, 5))
        assertEquals(hebrew, parse("ב-5.10 תרמתי 180 ש\"ח ליד אליעזר"))
        assertEquals(hebrew, parse("תרמתי 180 ש\"ח ליד אליעזר ב-5 באוקטובר"))
        assertEquals(hebrew, parse("בתאריך 5/10/2026 תרמתי 180 שקל ליד אליעזר"))
    }

    @Test
    fun `a day that isn't clear or can't be goes to the model`() {
        listOf(
            "gave 180 to yad eliezer on 31/2",
            "gave 180 to yad eliezer on 5/13",
            "gave 180 to yad eliezer on 1/12/2026",
            "gave 18 december 1 to yad eliezer",
            "gave 180 to yad eliezer yesterday 5/11",
            "gave 180 to yad eliezer last week",
            "gave 180 to yad eliezer on monday",
            "gave 180 to yad eliezer yesterday evening",
            "gave 180 to yad eliezer in october",
            "תרמתי 180 ליד אליעזר לפני שבוע",
            "תרמתי ליד אליעזר 180 באוקטובר",
            "תרמתי 180 ליד אליעזר ביום ראשון",
            "תרמתי 180 ליד אליעזר ביום ב'",
            "תרמתי 180 ליד אליעזר בשבת",
            "תרמתי 180 לישיבה השבוע",
            "gave to yad eliezer on 5.11"
        ).forEach { assertEquals(it, QuickAdd.NeedsAi, parse(it)) }
    }

    @Test
    fun `an amount with a dot isn't taken for a date, nor is a day in a known name`() {
        assertEquals(parsed("Yad Eliezer", 5.12, null, true), parse("gave 5.12 to yad eliezer"))
        // As the form fills it in, or saving it would look like a correction.
        assertEquals(
            parsed("Yad Eliezer", 12.12346, null, true),
            parse("gave 12.123456 to yad eliezer")
        )
        assertEquals(
            QuickAdd.Parsed(Prefill("Torah Today", 180.0, null, true)),
            parseQuickAdd("gave 180 to torah today", incomes, donations + "Torah Today", today)
        )
        assertEquals(
            NoteDay.Found(today.minusDays(1), 32..40),
            findDay("gave 180 to the Yesterday Fund, yesterday", today, listOf("Yesterday Fund"))
        )
    }

    @Test
    fun `a word that's also a weekday is only one after the word for day`() {
        assertEquals(parsed("ראשון לציון", 100.0, null, true), parse("נתתי 100 לראשון לציון"))
        assertEquals(
            QuickAdd.Parsed(Prefill("יום שני", 180.0, null, true)),
            parseQuickAdd("תרמתי 180 ליום שני", incomes, donations + "יום שני", today)
        )
    }

    @Test
    fun `a number inside a known name is fine`() {
        assertEquals(
            QuickAdd.Parsed(Prefill("Gan 7", 180.0, null, true)),
            parseQuickAdd("gave 180 to gan 7", incomes, donations + "Gan 7", today)
        )
    }

    @Test
    fun `unclear notes go to the model`() {
        assertEquals(QuickAdd.NeedsAi, parse("180 to someone new"))
        assertEquals(QuickAdd.NeedsAi, parse("gave some money to yad eliezer"))
        assertEquals(QuickAdd.NeedsAi, parse("gave 0 to yad eliezer"))
        assertEquals(QuickAdd.NeedsAi, parse("gave 50"))
    }

    @Test
    fun `a decimal comma is read, a mistyped thousands group goes to the model`() {
        assertEquals(parsed("Yad Eliezer", 180.5, null, true), parse("gave 180,50 to yad eliezer"))
        assertEquals(QuickAdd.NeedsAi, parse("gave 1,23,456 to yad eliezer"))
        assertEquals(QuickAdd.NeedsAi, parse("gave 1,2000 to yad eliezer"))
        assertEquals(parsed("Yad Eliezer", 180.0, null, true), parse("gave 180, to yad eliezer"))
    }

    @Test
    fun `an amount too big for a number goes to the model`() {
        assertEquals(QuickAdd.NeedsAi, parse("gave ${"9".repeat(45)} to yad eliezer"))
    }
}
