package com.example.mymaser.finance

import com.example.mymaser.finance.statement.ColumnMap
import com.example.mymaser.finance.statement.RowState
import com.example.mymaser.finance.statement.StatementColumn
import com.example.mymaser.finance.statement.StatementTable
import com.example.mymaser.finance.statement.SumCheck
import com.example.mymaser.finance.statement.chooseColumns
import com.example.mymaser.finance.statement.mergeStatement
import com.example.mymaser.finance.statement.parseStatement
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val TODAY = LocalDate.of(2026, 12, 25)
private const val BANK = "Date|Description|Debit|Credit|Balance"
private const val CARD = "Date|Merchant|Original amount|Charge amount|Details"

private fun table(vararg rows: String) =
    StatementTable(rows.map { it.split("|") }, isFromPictures = true)

private fun read(vararg rows: String, columns: ColumnMap? = null) =
    parseStatement(table(*rows), TODAY, "ILS", columns = columns)!!

/** Tables as Gemini copies them out of pictures: with "?" for what can't be read, and with slips. */
class PictureStatementTest {

    @Test
    fun `a price isn't taken for the charge whose title couldn't be read`() {
        listOf("40.00", "40", "4?.00", "?").forEach { charge ->
            val read = read(
                "Date|Merchant|Original amount|?|Details",
                "01/12/2026|Shop|100.00|$charge|",
                "02/12/2026|Market|60.00||"
            )
            assertEquals(charge, listOf(-6_000L), read.rows.map { it.amount })
            assertEquals(listOf("01/12/2026 Shop 100.00 $charge"), read.unread)
        }
    }

    @Test
    fun `words the phone couldn't read over the titles aren't a page out of place`() {
        val rows = listOf("?|?", BANK, "01/12/2026|Shop|100.00||9,900.00").map { it.split("|") }
        listOf(true, false).forEach { isReadOnPhone ->
            val table =
                StatementTable(rows, isFromPictures = true, isReadOnPhone = isReadOnPhone)
            val parsed = parseStatement(table, TODAY, "ILS")!!
            assertEquals(!isReadOnPhone, parsed.hasPageBefore)
        }
    }

    @Test
    fun `an amount alone isn't put on the day of the line above`() {
        val read = read(
            BANK,
            "01/12/2026|Shop|100.00||9,900.00",
            "|Market|100.00||9,800.00",
            "||50.00||9,750.00"
        )
        assertEquals(listOf(-10_000L, -10_000L), read.rows.map { it.amount })
        assertEquals(listOf("50.00 9,750.00"), read.unread)
    }

    private val firstPage = arrayOf(
        BANK,
        "01/12/2026|Shop|100.00||9,900.00",
        "02/12/2026|Market|150.00||9,750.00"
    )

    @Test
    fun `a page that came before the one with the titles is said to be missing`() {
        val secondPage = arrayOf(
            "|Bakery|50.00||9,700.00",
            "05/12/2026|Salary||9,000.00|18,700.00",
            "?|Gift|300.00||18,400.00",
            "06/12/2026|Donation|?||?"
        )
        val lost = secondPage.map { row -> row.split("|").filter { it.isNotEmpty() } }
            .map { it.joinToString(" ") }
        val bank = mapOf(
            0 to StatementColumn.Date,
            1 to StatementColumn.Description,
            2 to StatementColumn.Debit,
            3 to StatementColumn.Credit,
            4 to StatementColumn.Balance
        )
        listOf(null, bank).forEach { columns ->
            val parsed = read(*secondPage, *firstPage, columns = columns)
            assertEquals(listOf(-10_000L, -15_000L), parsed.rows.map { it.amount })
            assertEquals(lost, parsed.unread)
            assertEquals(SumCheck.None, parsed.sums)
            assertTrue(parsed.hasPageBefore)
            // The account stands where the lost page left it.
            assertNull(parsed.closing)
        }
    }

    @Test
    fun `what's over the titles of the first page isn't a page out of place`() {
        val parsed = read(
            "Example Bank",
            "Statement period|01/12/2026|15/12/2026",
            "Opening balance||||10,000.00",
            *firstPage
        )
        assertEquals(emptyList<String>(), parsed.unread)
        assertEquals(SumCheck.AddsUp, parsed.sums)
        assertEquals(false to 975_000L, parsed.hasPageBefore to parsed.closing)
        // A total over the table isn't a page, though it's safer to list it.
        val card =
            read("Total|10/12/2026|40.00", CARD, "01/12/2026|Shop|40.00|40.00|", "Total|40.00")
        assertFalse(card.hasPageBefore)
        assertEquals(1 to SumCheck.AddsUp, card.unread.size to card.sums)
    }

    @Test
    fun `an ordinary file's lines over the titles are left out as before`() {
        val rows = listOf("01/12/2026|Limit|5,000.00||", *firstPage).map { it.split("|") }
        val parsed = parseStatement(StatementTable(rows), TODAY, "ILS")!!
        assertEquals(emptyList<String>() to SumCheck.AddsUp, parsed.unread to parsed.sums)
        assertFalse(parsed.hasPageBefore)
    }

    @Test
    fun `a reference Gemini couldn't read doesn't make a saved transaction new`() {
        val title = "Date|Description|Reference|Debit|Credit|Balance"

        fun rows(reference: String) = read(title, "01/12/2026|Shop|$reference|40.00||960.00").rows

        fun merged(now: String, before: String): RowState {
            val stored = mergeStatement(rows(before), emptyList())
                .map { it.toTxn().copy(id = 1).toKnown() }
            return mergeStatement(rows(now), stored).single().state
        }
        listOf("?", "12?45").forEach {
            assertEquals("", rows(it).single().reference)
            assertEquals(RowState.Known, merged(now = it, before = "12345"))
            assertEquals(RowState.Known, merged(now = "12345", before = it))
        }
        assertEquals(RowState.New, merged(now = "12346", before = "12345"))
    }

    @Test
    fun `two names that couldn't be read or were covered aren't taken for one`() {
        fun state(vararg rows: String): RowState {
            val shown = read(*rows).rows
            val stored =
                mergeStatement(shown, emptyList()).map { it.toTxn().copy(id = 1).toKnown() }
            return mergeStatement(shown, stored).single().state
        }
        assertEquals(RowState.Unsure, state(BANK, "01/12/2026|?|40.00||960.00"))
        assertEquals(RowState.Unsure, state(BANK, "01/12/2026||40.00||960.00"))
        // Its number still tells.
        val title = "Date|Description|Reference|Debit|Credit|Balance"
        assertEquals(RowState.Known, state(title, "01/12/2026||12345|40.00||960.00"))
    }

    @Test
    fun `a price in a currency that couldn't be read isn't guessed`() {
        val title = "Date|Merchant|Original amount|Original currency|Charge amount|Details"
        val row = read(title, "02/12/2026|Shop|40.00|?|40.00|?").rows.single()
        assertEquals(-4_000L to "ILS", row.amount to row.currency)
        assertEquals(null to null, row.originalAmount to row.originalCurrency)
        assertEquals("", row.details)
        // The price is all there is, so without its currency it says nothing.
        val alone = read(
            "Date|Merchant|Original amount|Original currency",
            "02/12/2026|Shop|40.00|?"
        )
        assertEquals(0 to 1, alone.rows.size to alone.unread.size)
    }

    @Test
    fun `a line that lost a cell isn't read under the wrong titles`() {
        val salary = read(
            "Date|Description|Debit|Credit",
            "01/12/2026|Shop|40.00|",
            "02/12/2026|Salary|5,000.00"
        )
        assertEquals(listOf(-4_000L), salary.rows.map { it.amount })
        assertEquals(listOf("02/12/2026 Salary 5,000.00"), salary.unread)
        // The reference was covered, and its cells left out.
        val covered = read(
            "Date|Reference|Description|Debit|Credit|Balance",
            "01/12/2026|Shop|100.00||9,900.00",
            "02/12/2026|Market|150.00||9,750.00",
            "03/12/2026|Salary||9,000.00|18,750.00"
        )
        assertEquals(0 to 3, covered.rows.size to covered.unread.size)
        // Not one that isn't charged yet, either.
        val card = read(CARD, "01/12/2026|Shop|40.00")
        assertEquals(listOf(0, 1, 0), listOf(card.rows.size, card.unread.size, card.pending))
    }

    @Test
    fun `a line with a cell too many isn't read under the wrong titles`() {
        val parsed = read(
            "Date|Description|Debit|Credit",
            "01/12/2026|Shop||40.00|",
            "02/12/2026|Market|60.00|"
        )
        assertEquals(listOf("Market"), parsed.rows.map { it.description })
        assertEquals(1, parsed.unread.size)
    }

    @Test
    fun `balances tell the columns of lines with a cell more than the titles`() {
        val table = table(
            "When|What|Out|In|Left",
            "|01/12/2026|Shop|100.00||9,900.00",
            "|02/12/2026|Market|150.00||9,750.00",
            "|03/12/2026|Salary||9,000.00|18,750.00",
            "|04/12/2026|Bakery|50.00||18,700.00"
        )
        val [columns, kind, isAsking] = chooseColumns(table, TODAY, "ILS")
        assertFalse(isAsking)
        val parsed = parseStatement(table, TODAY, "ILS", kind, columns)!!
        assertEquals(
            listOf(-10_000L, -15_000L, 900_000L, -5_000L),
            parsed.rows.map { it.amount }
        )
    }

    @Test
    fun `lines that two photos both show are asked about, and none is left out`() {
        val lines = arrayOf(
            "01/12/2026|Shop||40.00|",
            "02/12/2026|Charity||180.00|",
            "03/12/2026|Market||60.00|"
        )
        val parsed = read(CARD, *lines, *lines.drop(1).toTypedArray(), "04/12/2026|Books||5.00|")
        assertEquals(6 to 2, parsed.rows.size to parsed.linesTwice)
        assertEquals(0, read(CARD, *lines).linesTwice)
        // The total shows that both were bought.
        val both = read(CARD, lines[1], lines[1], "Total||||360.00")
        assertEquals(SumCheck.AddsUp to 0, both.sums to both.linesTwice)
        // Their balances show they're two.
        val bank = read(
            BANK,
            "01/12/2026|Coffee|10.00||90.00",
            "01/12/2026|Coffee|10.00||80.00",
            "02/12/2026|Shop|10.00||60.00"
        )
        assertEquals(0, bank.linesTwice)
    }

    @Test
    fun `only a total or balances of the lines themselves show that none is there twice`() {
        val shop = "01/12/2026|Shop||40.00|"
        val market = "02/12/2026|Market||60.00|"
        val after = read(CARD, shop, "Total||||40.00", market, market)
        assertEquals(SumCheck.AddsUp to 1, after.sums to after.linesTwice)
        val before = read(CARD, market, market, "Total||||120.00", shop)
        assertEquals(0, before.linesTwice)
        // One of them is in the total, and the other isn't.
        assertEquals(1, read(CARD, shop, market, "Total||||100.00", market).linesTwice)
        // Nor is the third one in it.
        assertEquals(1, read(CARD, market, market, "Total||||120.00", market).linesTwice)
        // The rest may be on the page that's missing.
        val partly = read("05/12/2026|Books||5.00|", CARD, market, market, "Total||||120.00")
        assertEquals(SumCheck.None to 1, partly.sums to partly.linesTwice)
        // A purchase and its refund agree with any total.
        val back = "02/12/2026|Market||-60.00|"
        val refunded = read(CARD, shop, market, back, market, back, "Total||||40.00")
        assertEquals(SumCheck.AddsUp to 2, refunded.sums to refunded.linesTwice)
        // Also inside of more lines that a total shows to be right.
        val more = arrayOf(shop, market, back, market, back)
        assertEquals(4, read(CARD, *more, *more, "Total||||80.00").linesTwice)
    }

    @Test
    fun `balances show it only of the lines between them`() {
        val coffee = "02/12/2026|Coffee|10.00||"
        val between = read(
            BANK,
            "01/12/2026|Shop|10.00||90.00",
            coffee,
            coffee,
            "03/12/2026|Market|10.00||60.00"
        )
        assertEquals(SumCheck.AddsUp to 0, between.sums to between.linesTwice)
        val rows = listOf(
            "03/12/2026|Shop|10.00||70.00",
            "04/12/2026|Market|10.00||60.00"
        )
        val first = read(BANK, coffee, coffee, *rows.toTypedArray())
        assertEquals(SumCheck.AddsUp to 1, first.sums to first.linesTwice)
        // Newest first, the ones before any balance are the last.
        val newest = read(BANK, *rows.reversed().toTypedArray(), coffee, coffee)
        assertEquals(SumCheck.AddsUp to 1, newest.sums to newest.linesTwice)
    }

    @Test
    fun `a line without the empty cells at its end is read when nothing else can be missing`() {
        val parsed = read(
            CARD,
            "01/12/2026|Shop|10.00|38.00|Food",
            "02/12/2026|Market|40.00|40.00",
            // Empty, or the last of the ones after it.
            "03/12/2026|Books|60.00|",
            "Total|78.00"
        )
        assertEquals(listOf(-3_800L, -4_000L), parsed.rows.map { it.amount })
        assertEquals(listOf("03/12/2026 Books 60.00"), parsed.unread)
        assertEquals(SumCheck.AddsUp, parsed.sums)
    }

    @Test
    fun `the balance before a line that can't be read isn't the last one`() {
        val shop = "01/12/2026|Shop|10.00||90.00"
        val market = "02/12/2026|Market|10.00||80.00"
        val whole = read(BANK, shop, market)
        assertEquals(SumCheck.AddsUp to 8_000L, whole.sums to whole.closing)
        val cut = read(BANK, shop, market, "03/12/2026|Books|1?.00||6?.00")
        assertEquals(1, cut.unread.size)
        assertEquals(SumCheck.None to null, cut.sums to cut.closing)
    }

    @Test
    fun `days without a year are read by the statement's own days`() {
        val rows = arrayOf("01/12|Shop|40.00||960.00", "02/12|Salary||500.00|1,460.00")
        val parsed = read("Statement period 01/12/2026 - 15/12/2026", BANK, *rows)
        assertEquals(
            listOf(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 2)),
            parsed.rows.map { it.day }
        )
        assertEquals(SumCheck.AddsUp, parsed.sums)
        assertEquals(2, read(BANK, *rows).unread.size)
    }

    @Test
    fun `a covered day isn't taken from the line above`() {
        val parsed = read(
            BANK,
            "03/12/2026|Shop|40.00||960.00",
            "?|Gift|200.00||760.00",
            // Nor is that of the line before it, whose day isn't the last one printed.
            "|Market|40.00||920.00"
        )
        assertEquals(listOf("Shop"), parsed.rows.map { it.description })
        assertEquals(2, parsed.unread.size)
    }

    @Test
    fun `a digit that couldn't be read is enough to list the line`() {
        val parsed = read(
            "Date|Merchant|Details|Charge amount",
            "01/12/2026|Shop|Food|40.00",
            "0?/12/2026|Market|Food|1?0.00",
            "?|Bakery|Food|1?0.00",
            "02/12/2026|Kiosk|Food|1?0.00"
        )
        assertEquals(listOf("Shop"), parsed.rows.map { it.description })
        assertEquals(3, parsed.unread.size)
        val bank = read(BANK, "01/12/2026|Shop|1?0.00|50.00|")
        assertEquals(0 to 1, bank.rows.size to bank.unread.size)
    }

    @Test
    fun `a well copied statement adds up`() {
        val parsed = read(
            BANK,
            "01/12/2026|Shop|40.00||960.00",
            "02/12/2026|Salary||500.00|1,460.00",
            "03/12/2026|Market|60.00||1,400.00"
        )
        assertEquals(listOf(-4_000L, 50_000L, -6_000L), parsed.rows.map { it.amount })
        assertEquals(emptyList<String>(), parsed.unread)
        assertEquals(SumCheck.AddsUp, parsed.sums)
    }

    @Test
    fun `what is printed over the table isn't taken for a page out of its place`() {
        val balance = read("יתרה ליום|30/11/2026|10,000.00", *firstPage)
        assertFalse(balance.hasPageBefore)
        assertEquals(SumCheck.AddsUp, balance.sums)
        // It isn't hidden either, as it may be a transaction after all.
        assertEquals(1, balance.unread.size)
        listOf(
            "מועד חיוב|02/12/2026|סכום לחיוב|40.00",
            "Charged on 02/12/2026: 40.00|Balance due|40.00",
            "Total|40.00|Balance due|40.00"
        ).forEach {
            val card = read(it, CARD, "01/12/2026|Shop|40.00|40.00|Food")
            assertFalse(it, card.hasPageBefore)
        }
    }

    @Test
    fun `a page before the titles is told of whatever its transactions are called`() {
        listOf(
            "05/12/2026|חיוב כרטיס אשראי|50.00||9,700.00",
            "|חיוב כרטיס אשראי|50.00||9,700.00",
            "?|Total Shop|50.00||9,700.00",
            // The day and the name in one cell, or the other way around.
            "05/12/2026 חיוב כרטיס אשראי|50.00||9,700.00",
            "?5/12/2026 Total Shop|50.00||9,700.00",
            "חיוב כרטיס אשראי|05/12/2026|50.00||9,700.00"
        ).forEach {
            val parsed = read(it, *firstPage)
            assertTrue(it, parsed.hasPageBefore)
            assertEquals(SumCheck.None to null, parsed.sums to parsed.closing)
        }
    }

    @Test
    fun `a shop called a total isn't one when its day couldn't be read`() {
        val shop = "01/12/2026|Shop||40.00|"
        val parsed = read(CARD, shop, "?|Total Shop||40.00|")
        assertEquals(listOf("? Total Shop 40.00"), parsed.unread)
        assertEquals(SumCheck.None, parsed.sums)
        assertEquals(SumCheck.AddsUp, read(CARD, shop, "Total?|||40.00|").sums)
    }

    @Test
    fun `two equal purchases in one picture are nothing to ask about`() {
        val rows = listOf(CARD, "01/12/2026|Bus|5.90|5.90|", "01/12/2026|Bus|5.90|5.90|")
            .map { it.split("|") }
        val [one, several] = listOf(false, true).map { mayOverlap ->
            parseStatement(StatementTable(rows, true, mayOverlap), TODAY, "ILS")!!
        }
        assertEquals(listOf(-590L, -590L), one.rows.map { it.amount })
        assertEquals(listOf(0, 1), listOf(one.linesTwice, several.linesTwice))
    }

    @Test
    fun `the user is asked which column is which when one has no title`() {
        val rows = arrayOf(
            "Date|Merchant|Charge amount",
            "01/12/2026|Bus|Travel|5.90",
            "02/12/2026|Shop|Food|40.00"
        )
        assertTrue(chooseColumns(table(*rows), TODAY, "ILS").isAsking)
        val told = mapOf(
            0 to StatementColumn.Date,
            1 to StatementColumn.Description,
            3 to StatementColumn.Charged
        )
        val parsed = read(*rows, columns = told)
        assertEquals(listOf(-590L, -4_000L), parsed.rows.map { it.amount })
        // Another statement with these titles may have them all in their places.
        assertNull(parsed.layout)
        // One line that lost a cell doesn't make the others wrong.
        val lost = read(*rows.dropLast(1).toTypedArray(), "02/12/2026|Shop|40.00", columns = told)
        assertEquals(listOf(-590L), lost.rows.map { it.amount })
        assertEquals(listOf("02/12/2026 Shop 40.00"), lost.unread)
    }
}
