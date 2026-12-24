package com.example.mymaser.finance.statement

import com.example.mymaser.ai.Page
import com.example.mymaser.ai.cellsOf
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val TODAY = LocalDate.of(2026, 12, 20)

private fun table(vararg rows: String) =
    StatementTable(rows.map { row -> row.split("|").map { it.trim() } })

private fun parse(table: StatementTable) = parseStatement(table, TODAY, "ILS")!!

class StatementMoneyTest {
    @Test
    fun readsAmountsAsPrinted() {
        assertEquals(123456L, parseMoney("1,234.56")?.minor)
        assertEquals(-123456L, parseMoney("1,234.56-")?.minor)
        assertEquals(-5000L, parseMoney("(50.00)")?.minor)
        assertEquals(StatementMoney(-1990, "ILS"), parseMoney("\u200E-₪ 19.90"))
        assertEquals(StatementMoney(1000, "USD"), parseMoney("10 $"))
        assertEquals(StatementMoney(1000, "ILS"), parseMoney("10.00 ש\"ח"))
        assertEquals(50L, parseMoney(".5")?.minor)
    }

    @Test
    fun refusesWhatIsNoAmount() {
        listOf("", "12,34", "12/05/2026", "5 of 6", "₪5 $", "12345678901", "שלום 5").forEach {
            assertNull(it, parseMoney(it))
        }
    }

    @Test
    fun roundsWhatASpreadsheetHidesAndConvertsBack() {
        assertEquals(1010L, parseMoney("10.0999999")?.minor)
        assertEquals(10.1, minorToAmount(1010), 0.0)
    }
}

class StatementColumnsTest {
    @Test
    fun findsTitlesWithCurrencyAndQuotes() {
        assertEquals(StatementColumn.Charged, columnOf("סכום חיוב בש\"ח"))
        assertEquals(StatementColumn.Debit, columnOf("₪ חובה"))
        assertEquals(StatementColumn.Balance, columnOf("יתרה (ש״ח)"))
        assertEquals(StatementColumn.Reference, columnOf("מס' אסמכתא"))
        assertNull(columnOf("קרן בניין"))
    }

    @Test
    fun aRowWithoutADateOrAnAmountTitleIsNoHeader() {
        assertNull(headerIn(listOf("תיאור", "חובה")))
        assertNull(headerIn(listOf("תאריך", "תיאור")))
        assertNotNull(headerIn(listOf("תאריך", "תיאור", "חובה")))
    }
}

class StatementParserTest {
    private val bank = table(
        "בנק לאומי",
        "חשבון | 12-345-678901",
        "תאריך | תאריך ערך | תיאור | אסמכתא | חובה | זכות | יתרה",
        "01/12/2026 | 01/12/2026 | משכורת | 111 |  | 9,000.00 | 10,000.00",
        "03/12/2026 | 03/12/2026 | חשמל | 222 | 400.50 |  | 9,599.50",
        "10/12/2026 | 10/12/2026 | ישראכרט | 333 | 2,000.00 | | 7,599.50"
    )

    @Test
    fun readsABankStatementAndItsBalances() {
        val read = parse(bank)
        assertEquals(StatementKind.Bank, read.kind)
        assertEquals(listOf(900000L, -40050L, -200000L), read.rows.map { it.amount })
        assertEquals(SumCheck.AddsUp, read.sums)
        assertEquals(100000L, read.opening)
        assertEquals(759950L, read.closing)
        assertEquals("8901", read.lastDigits)
        assertEquals("לאומי", read.institution)
        assertTrue(read.unread.isEmpty())
    }

    @Test
    fun newestFirstAddsUpToo() {
        val reversed = StatementTable(bank.rows.take(3) + bank.rows.drop(3).reversed())
        val read = parse(reversed)
        assertEquals(SumCheck.AddsUp, read.sums)
        assertEquals(759950L, read.closing)
    }

    @Test
    fun aMissingRowIsNoticed() {
        val cut = StatementTable(bank.rows.filterNot { "חשמל" in it })
        assertEquals(SumCheck.Off(40050, LocalDate.of(2026, 12, 10)), parse(cut).sums)
    }

    @Test
    fun anUnreadableAmountIsListedNotGuessed() {
        val read = parse(
            table(
                "תאריך | תיאור | חובה | זכות",
                "01/12/2026 | חשמל | 4O0.50 |",
                "02/12/2026 | מים | 50.00 | 50.00",
                "03/12/2026 | גז | 30.00 |"
            )
        )
        assertEquals(1, read.rows.size)
        assertEquals(2, read.unread.size)
        assertEquals(SumCheck.None, read.sums)
    }

    private val card = table(
        "פירוט חיובים לכרטיס ויזה המסתיים ב-4321",
        "תאריך עסקה | שם בית עסק | סכום עסקה | סכום חיוב | הערות",
        "01/11/2026 | מכולת | 50.00 ₪ | 50.00 ₪ |",
        "01/11/2026 | מכולת | 50.00 ₪ | 50.00 ₪ |",
        "05/11/2026 | רהיטים | 1,200.00 ₪ | 100.00 ₪ | תשלום 2 מתוך 12",
        "07/11/2026 | Shop | $ 10.00 | 37.00 ₪ |",
        "08/11/2026 | החזר | -20.00 ₪ | -20.00 ₪ |",
        "סה\"כ לחיוב | | | 217.00 ₪ |"
    )

    @Test
    fun readsACardStatementWithInstallmentsRefundsAndForeignPrices() {
        val read = parse(card)
        assertEquals(StatementKind.Card, read.kind)
        assertEquals("4321", read.lastDigits)
        assertEquals(listOf(-5000L, -5000L, -10000L, -3700L, 2000L), read.rows.map { it.amount })
        assertEquals(Installment(2, 12), read.rows[2].installment)
        assertEquals(120000L, read.rows[2].originalAmount)
        assertEquals("USD", read.rows[3].originalCurrency)
        assertNull(read.rows[0].originalAmount)
        assertEquals(SumCheck.AddsUp, read.sums)
    }

    @Test
    fun aCardTotalThatDiffersIsNoticed() {
        val cut = StatementTable(card.rows.filterNot { "רהיטים" in it })
        assertEquals(SumCheck.Off(10000, null), parse(cut).sums)
    }

    @Test
    fun pendingRowsAreLeftForLater() {
        val read = parse(
            table(
                "תאריך | בית עסק | סכום עסקה | סכום חיוב",
                "01/12/2026 | מכולת | 50.00 | 50.00",
                "02/12/2026 | קפה | 15.00 |",
                "עסקאות שטרם נקלטו",
                "תאריך | בית עסק | סכום עסקה | סכום חיוב",
                "19/12/2026 | דלק | 200.00 | 200.00"
            )
        )
        assertEquals(1, read.rows.size)
        assertEquals(2, read.pending)
    }

    @Test
    fun columnsTheUserPointedOutAreUsed() {
        val odd = table("א | ב | ג", "01/12/2026 | חשמל | -40.00", "02/12/2026 | זיכוי | 5.00")
        assertNull(parseStatement(odd, TODAY, "ILS"))
        val columns = mapOf(
            0 to StatementColumn.Date,
            1 to StatementColumn.Description,
            2 to StatementColumn.Amount
        )
        val read = parseStatement(odd, TODAY, "ILS", StatementKind.Bank, columns)!!
        assertEquals(listOf(-4000L, 500L), read.rows.map { it.amount })
        assertEquals(layoutKey(odd.likelyTitles()!!), read.layout)
    }

    @Test
    fun aPdfsValuesGoUnderTheirOwnTitles() {
        val page = Page().apply {
            right(1, 40f, 560f, "דף חשבון")

            fun line(y: Float, vararg cells: String) = cells.forEachIndexed { index, text ->
                if (text.isNotEmpty()) right(1, y, 100f + index * 110f, text)
            }
            line(80f, "יתרה", "זכות", "חובה", "תיאור", "תאריך")
            line(95f, "1,500.00", "500.00", "", "הפקדה", "01/12/2026")
            line(110f, "1,400.00", "", "100.00", "חשמל לבית", "02/12/2026")
        }
        val cells = cellsOf(page.glyphs)
        val read = parse(pdfTable(cells))
        assertEquals(listOf(50000L, -10000L), read.rows.map { it.amount })
        assertEquals("חשמל לבית", read.rows[1].description)
        assertEquals(SumCheck.AddsUp, read.sums)
        assertTrue(looksLikeStatement(cells))
    }

    @Test
    fun aLayoutIsDescribedWithoutWhatItSays() {
        val described = bank.describeLayout()
        assertTrue("תאריך" in described)
        listOf("משכורת", "9,000", "לאומי", "678901", "111").forEach {
            assertTrue(it, it !in described)
        }
    }
}
