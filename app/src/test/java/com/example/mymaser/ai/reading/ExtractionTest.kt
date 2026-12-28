package com.example.mymaser.ai.reading

import com.example.mymaser.document.normalizeCurrency
import com.example.mymaser.document.parseDate
import com.example.mymaser.document.parseYearMonth
import com.example.mymaser.preferences.MaserBasis
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExtractionTest {

    private val today = LocalDate.of(2026, 11, 12)

    private fun parse(json: String, basis: MaserBasis = MaserBasis.Net) =
        parseExtraction(json, basis, "ILS", today)!!

    private val payslip = """
        {"entries":[{"kind":"income","name":"Acme Ltd","amount":12000,
          "grossAmount":15000,"netAmount":12000,"currency":"ILS","date":"2026-10-31"}]}
    """

    @Test
    fun `payslip uses net or gross per the chosen basis`() {
        assertEquals(12000.0, parse(payslip, MaserBasis.Net).single().amount, 0.0)
        assertEquals(15000.0, parse(payslip, MaserBasis.Gross).single().amount, 0.0)
    }

    @Test
    fun `income without the chosen figure falls back to amount`() {
        val json = """{"entries":[{"kind":"income","name":"Acme","amount":900,"netAmount":900}]}"""
        assertEquals(900.0, parse(json, MaserBasis.Gross).single().amount, 0.0)
    }

    @Test
    fun `donation reads amount, currency and date`() {
        val json = """{"entries":[{"kind":"donation","name":" Yad Eliezer ","amount":180,
            "currency":"usd","date":"2026-11-01"}]}"""
        val entry = parse(json).single()
        assertTrue(entry.isDonation)
        assertEquals("Yad Eliezer", entry.name)
        assertEquals("USD", entry.currency)
        assertEquals(LocalDate.of(2026, 11, 1), entry.date)
    }

    @Test
    fun `tax credit is read for donations only and survives storage`() {
        val json = """{"entries":[{"kind":"donation","name":"X","amount":5,"taxCredit":true},
            {"kind":"income","name":"Y","amount":5,"taxCredit":true},
            {"kind":"donation","name":"Z","amount":5}]}"""
        val entries = parse(json)
        assertEquals(listOf(true, false, false), entries.map { it.taxCredit })
        assertEquals(entries, entriesFromJson(entriesToJson(entries)))
    }

    @Test
    fun `an email found before amounts were exact is offered with what it said`() {
        val [stored] = entriesFromJson(
            """[{"isDonation":true,"name":"X","amount":19.989999771118164,"currency":"ILS"}]"""
        )
        assertEquals(19.99, stored.amount, 0.0)
        val exact = stored.copy(amount = 1_234_567.89)
        assertEquals(listOf(exact), entriesFromJson(entriesToJson(listOf(exact))))
    }

    @Test
    fun `a receipt number is read for donations only and survives storage`() {
        val json =
            """{"entries":[{"kind":"donation","name":"X","amount":5,"receiptNumber":"0012/26"},
            {"kind":"donation","name":"X","amount":5,"receiptNumber":4567},
            {"kind":"donation","name":"X","amount":5,"receiptNumber":"•••"},
            {"kind":"income","name":"Y","amount":5,"receiptNumber":"9"}]}"""
        val entries = parse(json)
        assertEquals(listOf("0012/26", "4567", null, null), entries.map { it.receipt })
        assertEquals(entries, entriesFromJson(entriesToJson(entries)))
    }

    @Test
    fun `unsupported or missing currency falls back`() {
        val json = """{"entries":[{"kind":"donation","name":"X","amount":5,"currency":"JPY"},
            {"kind":"donation","name":"Y","amount":5}]}"""
        assertEquals(listOf("ILS", "ILS"), parse(json).map { it.currency })
    }

    @Test
    fun `future dates become today and malformed dates are dropped`() {
        val json = """{"entries":[{"kind":"income","name":"X","amount":5,"date":"2026-11-30"},
            {"kind":"donation","name":"Y","amount":5,"date":"October 31"}]}"""
        assertEquals(listOf(today, null), parse(json).map { it.date })
    }

    @Test
    fun `dates copied as printed are read day first`() {
        val expected = LocalDate.of(2026, 11, 8)
        val printed = listOf(
            "08/11/2026",
            "8.11.2026",
            "08-11-26",
            "2026-11-08T00:00:00Z",
            " 2026-11-08 ",
            "08/11/2026T00:00:00",
            "8.11.2026 10:30"
        )
        printed.forEach { assertEquals(it, expected, parseDate(it)) }
        listOf("31/02/2026", "11/2026", "08/11/202", "").forEach { assertNull(it, parseDate(it)) }
    }

    private fun payslipWith(fields: String) =
        """{"entries":[{"kind":"income","name":"Acme","amount":9000$fields}]}"""

    private fun payslipDate(fields: String, sentOn: LocalDate?) =
        parseExtraction(payslipWith(fields), MaserBasis.Net, "ILS", today, sentOn)!!.single().date

    @Test
    fun `a printed payment date wins over when the payslip was sent`() {
        val sent = LocalDate.of(2026, 11, 10)
        assertEquals(
            LocalDate.of(2026, 11, 8),
            payslipDate(""","payMonth":"2026-10","date":"08/11/2026"""", sent)
        )
    }

    @Test
    fun `a payslip with no payment date printed is dated the day it was sent`() {
        val sent = LocalDate.of(2026, 11, 9)
        assertEquals(sent, payslipDate(""","payMonth":"2026-10"""", sent))
        assertEquals(sent, payslipDate("", sent))
    }

    @Test
    fun `a payslip sent long after its pay month, or not sent, takes the pay month's last day`() {
        assertEquals(
            LocalDate.of(2026, 10, 31),
            payslipDate(""","payMonth":"2026-10"""", sentOn = null)
        )
        // Forwarded in November, two months after an August payslip.
        assertEquals(
            LocalDate.of(2026, 8, 31),
            payslipDate(""","payMonth":"2026-08"""", LocalDate.of(2026, 11, 10))
        )
        // Sent before the month it pays for even began.
        assertEquals(
            LocalDate.of(2026, 10, 31),
            payslipDate(""","payMonth":"2026-10"""", LocalDate.of(2026, 9, 30))
        )
    }

    @Test
    fun `only a date that wasn't printed is marked estimated, and the mark survives storage`() {
        val sent = LocalDate.of(2026, 11, 9)
        val json = """{"entries":[{"kind":"income","name":"A","amount":5,"payMonth":"2026-10"},
            {"kind":"income","name":"B","amount":5,"date":"2026-11-08"},
            {"kind":"donation","name":"C","amount":5}]}"""
        val sentEntries = parseExtraction(json, MaserBasis.Net, "ILS", today, sent)!!
        assertEquals(listOf(true, false, true), sentEntries.map { it.dateEstimated })
        assertEquals(sentEntries, entriesFromJson(entriesToJson(sentEntries)))
        // An undated donation with nothing to estimate from stays undated, not estimated.
        assertEquals(listOf(true, false, false), parse(json).map { it.dateEstimated })
    }

    @Test
    fun `an undated receipt is dated the day it was sent`() {
        val json = """{"entries":[{"kind":"donation","name":"Yad","amount":180}]}"""
        val sent = LocalDate.of(2026, 11, 3)
        assertEquals(
            sent,
            parseExtraction(json, MaserBasis.Net, "ILS", today, sent)!!.single().date
        )
    }

    @Test
    fun `pay month this month is clamped to today, and donations ignore it`() {
        val json = """{"entries":[{"kind":"income","name":"X","amount":5,"payMonth":"2026-11"},
            {"kind":"donation","name":"Y","amount":5,"payMonth":"2026-10"}]}"""
        assertEquals(listOf(today, null), parse(json).map { it.date })
    }

    @Test
    fun `pay month spellings`() {
        assertEquals(YearMonth.of(2026, 11), parseYearMonth("2026-11"))
        assertEquals(YearMonth.of(2026, 11), parseYearMonth("11/2026"))
        assertEquals(YearMonth.of(2026, 1), parseYearMonth("1.26"))
        assertNull(parseYearMonth("2026-13"))
        assertNull(parseYearMonth("November"))
    }

    @Test
    fun `json null fields count as missing`() {
        val json = """{"entries":[{"kind":"donation","name":null,"amount":5},
            {"kind":"donation","name":"X","amount":5,"currency":null,"date":null}]}"""
        val entry = parse(json).single()
        assertEquals("ILS", entry.currency)
        assertNull(entry.date)
    }

    @Test
    fun `entries without name, positive amount or known kind are dropped`() {
        val json = """{"entries":[{"kind":"donation","name":"","amount":5},
            {"kind":"donation","name":"X","amount":0},
            {"kind":"refund","name":"X","amount":5},
            {"kind":"income","name":"OK","amount":5}]}"""
        assertEquals(listOf("OK"), parse(json).map { it.name })
    }

    @Test
    fun `an amount is kept exactly, and one that can't be saved counts as missing`() {
        fun amountOf(amount: String) =
            parse("""{"entries":[{"kind":"income","name":"X","amount":$amount}]}""")
                .singleOrNull()?.amount
        assertEquals(1_234_567.89, amountOf("1234567.89")!!, 0.0)
        assertEquals(999_999_999_999.99, amountOf("999999999999.99")!!, 0.0)
        assertEquals(300.3, amountOf("300.29999999999995")!!, 0.0)
        listOf("1e12", "1e300", "0.000009", "0", "-5").forEach { assertNull(it, amountOf(it)) }
    }

    @Test
    fun `unreadable replies are null, an empty list is not`() {
        assertNull(parseExtraction("not json", MaserBasis.Net, "ILS", today))
        assertNull(parseExtraction("""{"entries":[{"kind":"""", MaserBasis.Net, "ILS", today))
        assertNull(parseExtraction("{}", MaserBasis.Net, "ILS", today))
        assertTrue(parse("""{"entries":[]}""").isEmpty())
    }

    @Test
    fun `fenced json with or without a language tag`() {
        val body = "{\"entries\":[{\"kind\":\"income\",\"name\":\"A\",\"amount\":1}]}"
        assertEquals(1, parse("```json\n$body\n```").size)
        assertEquals(1, parse("```\n$body\n```").size)
    }

    @Test
    fun `local currency spellings`() {
        assertEquals("ILS", normalizeCurrency("₪"))
        assertEquals("ILS", normalizeCurrency("ש\"ח"))
        assertEquals("ILS", normalizeCurrency("ש''ח"))
        assertEquals("ILS", normalizeCurrency("nis"))
        assertEquals("GBP", normalizeCurrency("£"))
        assertNull(normalizeCurrency("JPY"))
    }

    @Test
    fun `known names keep their stored spelling`() {
        assertEquals("Yad Eliezer", matchKnownName("yad  eliezer ", listOf("Acme", "Yad Eliezer")))
        assertEquals("New Org", matchKnownName(" New Org", listOf("Acme")))
    }
}
