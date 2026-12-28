package com.example.mymaser.finance.statement

import com.example.mymaser.ai.reading.Page
import com.example.mymaser.document.cellsOf
import com.example.mymaser.finance.paper.readLoans
import java.time.LocalDate
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val TITLES = listOf("Balance", "Credit", "Debit", "Description", "Date")

/** Where each column ends, in points. */
private val COLUMNS = listOf(100f, 180f, 260f, 400f, 540f)

class PagesTogetherTest {
    private fun lines(
        page: Int,
        rows: List<List<String>>,
        columns: List<Float> = COLUMNS,
        titles: List<String>? = null
    ) = Page().apply {
        (listOfNotNull(titles) + rows).forEachIndexed { index, row ->
            row.zip(columns).filter { it.first.isNotEmpty() }.forEach { [text, right] ->
                right(page, 100f + index * 20f, right, text)
            }
        }
    }.glyphs

    private fun row(day: Int, out: String, income: String, balance: String, name: String = "Shop") =
        listOf(balance, income, out, name, "%02d/11/2026".format(Locale.ROOT, day))

    private val first = listOf(
        row(1, "100.00", "", "900.00"),
        row(2, "", "300.00", "1,200.00"),
        row(3, "200.00", "", "1,000.00")
    )
    private val second = listOf(
        row(4, "150.00", "", "850.00"),
        row(5, "", "400.00", "1,250.00")
    )

    private fun parsed(table: StatementTable) =
        parseStatement(table, LocalDate.of(2026, 12, 25), "ILS")!!

    private fun read(columns: List<Float>, rows: List<List<String>> = second) = parsed(
        pictureTable(lines(0, first, titles = TITLES) + lines(1, rows, columns), 2)!!
    )

    @Test
    fun `a page is moved to where the columns of the one before are`() {
        listOf(-50f, -30f, 0f, 45f, 90f).forEach { moved ->
            val parsed = read(COLUMNS.map { it + moved })
            assertEquals(
                listOf(-10_000L, 30_000L, -20_000L, -15_000L, 40_000L),
                parsed.rows.map { it.amount }
            )
            assertEquals(SumCheck.AddsUp to 0, parsed.sums to parsed.unread.size)
        }
    }

    @Test
    fun `a page is never read under titles that may not be its own`() {
        // The amounts are between two columns, all in another's, or there's no day to go by.
        val between = COLUMNS.mapIndexed { index, right -> if (index < 3) right + 40 else right }
        val inAnother = listOf(180f, 260f, 330f, 400f, 540f)
        listOf(read(between), read(inAnother)).forEach {
            assertEquals(3 to 2, it.rows.size to it.unread.size)
            assertEquals(SumCheck.None, it.sums)
        }
        val undated = read(COLUMNS, second.map { it.dropLast(1) + "" })
        assertEquals(3 to 2, undated.rows.size to undated.unread.size)
    }

    @Test
    fun `a third page goes on from the second, and another's own titles are for it alone`() {
        val moved = COLUMNS.map { it + 60 }
        val third = listOf(row(6, "50.00", "", "1,200.00"), row(7, "200.00", "", "1,000.00"))
        val whole = lines(0, first, titles = TITLES) + lines(1, second, moved) +
            lines(2, third, COLUMNS.map { it - 40 })
        assertEquals(7, parsed(pictureTable(whole, 3)!!).rows.size)
        // On the second page money in and out are the other way around.
        val titles = listOf("Balance", "Debit", "Credit", "Description", "Date")
        val turned = lines(0, first, titles = TITLES) +
            lines(1, second.map { listOf(it[0], it[2], it[1], it[3], it[4]) }, moved, titles) +
            lines(2, third.map { listOf(it[0], it[2], it[1], it[3], it[4]) }, moved.map { it + 9 })
        assertEquals(
            listOf(-10_000L, 30_000L, -20_000L, -15_000L, 40_000L, -5_000L, -20_000L),
            parsed(pictureTable(turned, 3)!!).rows.map { it.amount }
        )
    }

    @Test
    fun `the pages of a table may have another one between them`() {
        val between = COLUMNS.map { it + 60 }
        val titles = listOf("Balance", "Debit", "Credit", "Description", "Date")
        val third = listOf(row(6, "50.00", "", "1,200.00"), row(7, "", "200.00", "1,400.00"))
        // The other one's days are as far from its columns as they're from none of the first's.
        val other = second.map { listOf(it[0], it[2], it[1], it[3], it[4]) }
        val apart = between.mapIndexed { index, right -> if (index < 3) right + 40 else right }
        val table = pictureTable(
            lines(0, first, titles = TITLES) + lines(1, other, apart, titles) + lines(2, third),
            3
        )!!
        assertEquals(emptyList<Int>(), table.pagesApart)
        assertEquals(
            listOf(-10_000L, 30_000L, -20_000L, -15_000L, 40_000L, -5_000L, 20_000L),
            parsed(table).rows.map { it.amount }
        )
    }

    @Test
    fun `a table that goes on after another one is still pending if it was`() {
        val titles = listOf("Balance", "Debit", "Credit", "Description", "Date")
        val apart = COLUMNS.map { if (it < 300f) it + 100 else it + 60 }
        val other = second.map { listOf(it[0], it[2], it[1], it[3], it[4]) }
        val third = listOf(row(6, "50.00", "", "1,200.00"), row(7, "", "200.00", "1,400.00"))

        fun heading(text: String) = listOf("", "", "", text, "")

        fun counts(name: String, otherName: String, vararg rest: List<String>): Pair<Int, Int> {
            val pages = lines(0, listOf(heading(name), TITLES) + first) +
                lines(1, listOf(heading(otherName), titles) + other, apart) +
                lines(2, rest.toList() + third)
            return parsed(pictureTable(pages, 3)!!).let { it.rows.size to it.pending }
        }
        val [pending, posted] = "Pending transactions" to "Posted transactions"
        assertEquals(2 to 5, counts(pending, posted))
        assertEquals(5 to 2, counts(posted, pending))
        assertEquals(4 to 3, counts(pending, posted, heading(posted)))
    }

    @Test
    fun `a day isn't taken from another table than its own`() {
        val titles = listOf("Balance", "Debit", "Credit", "Description", "Date")
        val apart = COLUMNS.map { if (it < 300f) it + 100 else it + 60 }
        val other = listOf(row(4, "", "50.00", "1,150.00"), row(5, "", "50.00", "1,200.00"))
        // By its balance, the one without a day would be right after the other table's last.
        val undated = row(6, "100.00", "", "1,100.00").dropLast(1) + ""
        val pages = lines(0, first, titles = TITLES) +
            lines(1, other.map { listOf(it[0], it[2], it[1], it[3], it[4]) }, apart, titles) +
            lines(2, listOf(undated, row(7, "200.00", "", "900.00")))
        val table = pictureTable(pages, 3)!!
        assertEquals(emptyList<Int>(), table.pagesApart)
        assertEquals(6 to 1, parsed(table).let { it.rows.size to it.unread.size })
    }

    @Test
    fun `two columns of a page aren't both taken for the same one`() {
        val columns = listOf(100f, 180f, 300f, 400f, 540f)
        val rows = listOf(row(4, "1.00", "2.00", "850.00"), row(5, "3.00", "4.00", "851.00"))
        val pages = lines(0, first, columns, TITLES) +
            lines(1, rows, listOf(100f, 285f, 312f, 400f, 540f))
        assertEquals(listOf(2), pictureTable(pages, 2)!!.pagesApart)
    }

    @Test
    fun `a page isn't moved by one column away from the others`() {
        fun page(page: Int, columns: List<Float>, vararg rows: List<String>) =
            lines(page, rows.toList(), columns)
        // As the balances would have it, the page is larger than its other column and its days say.
        val stretched = listOf(COLUMNS[0] - 20, COLUMNS[1] + 13, COLUMNS[2] + 13) + COLUMNS.drop(3)
        val table = pictureTable(
            lines(0, first, titles = TITLES) + page(1, stretched, *second.toTypedArray()),
            2
        )!!
        val parsed = parsed(table)
        assertEquals(listOf(-10_000L, 30_000L, -20_000L), parsed.rows.map { it.amount })
        assertEquals(2, parsed.unread.size)
    }

    @Test
    fun `a page isn't moved to where a column may be either of two`() {
        // Only once it's moved by the balance is the debit near the credit too.
        val rows = listOf(row(4, "150.00", "", "850.00"), row(5, "400.00", "", "450.00"))
        val close = listOf(100f, 180f, 216f, 400f, 540f)
        val pages = lines(0, first, close, TITLES) +
            lines(1, rows, listOf(114f, 180f, 222f, 400f, 540f))
        val table = pictureTable(pages, 2)!!
        assertEquals(listOf(2), table.pagesApart)
        assertEquals(3 to 2, parsed(table).let { it.rows.size to it.unread.size })
    }

    @Test
    fun `a line without its day may be a transaction, and a page's number isn't`() {
        assertTrue(mayBeTransaction(listOf("400", "", "Shop", "")))
        assertTrue(mayBeTransaction(listOf("400", "Shop", "?")))
        assertTrue(mayBeTransaction(listOf("400", "??/11/2026")))
        assertFalse(mayBeTransaction(listOf("2", "Page")))
        assertFalse(mayBeTransaction(listOf("2")))
        assertFalse(mayBeTransaction(listOf("The terms are on our site", "Thank you")))
    }

    @Test
    fun `a loan on a page whose columns are elsewhere is there without its balance`() {
        val titles = listOf("Loan balance", "Payment", "Interest", "Loan name", "Date")

        fun loan(day: Int, balance: String, payment: String, name: String) =
            listOf(balance, payment, if (payment.isEmpty()) "" else "4.5%", name, "0$day/11/2026")
        val loans = listOf(
            loan(1, "100,000.00", "900.00", "First loan"),
            loan(2, "200,000.00", "950.00", "Second loan")
        )
        val apart = COLUMNS.mapIndexed { index, right -> if (index < 3) right + 40 else right }

        fun balances(vararg alone: String): List<Long?> {
            val rows = listOf(alone[0], "", "", alone[1], "")
            val pages = lines(0, loans, titles = titles) + lines(1, listOf(rows), apart)
            return readLoans(pictureTable(pages, 2)!!.paper)!!.loans.map { it.balance }
        }
        val read = listOf(10_000_000L, 20_000_000L)
        listOf("300,000.00", "300,000", "300000", "3??,???").forEach {
            assertEquals(it, read + null, balances(it, "Third loan"))
        }
        assertEquals(read, balances("2", "Page"))
        assertEquals(read, balances("01/11/2026", "Printed on"))
        assertEquals(read, balances("2", "01/11/2026"))
    }

    @Test
    fun `a row nothing could be read of is told of, once there are titles`() {
        val unread = List(5) { "?" }
        val rows = first + listOf(unread) + second
        assertEquals(1, parsed(pictureTable(lines(0, rows, titles = TITLES), 1)!!).unread.size)

        // The last balance may be on it, whatever those before it add up to.
        fun ending(vararg last: List<String>) =
            parsed(pictureTable(lines(0, first + last, titles = TITLES), 1)!!)
        assertEquals(SumCheck.AddsUp to 100_000L, ending().let { it.sums to it.closing })
        val partly = listOf(
            row(4, "15?.00", "", "85?.00"),
            row(4, "150.00", "", "850.00").dropLast(1) + "0?/11/2026"
        )
        (partly + listOf(unread)).forEach { last ->
            val read = ending(last)
            assertEquals("$last", 3 to 1, read.rows.size to read.unread.size)
            assertEquals("$last", SumCheck.None to null, read.sums to read.closing)
        }
        // Two pieces, wherever they are; one may be the rest of a name, or a stain.
        listOf(listOf(3, 4) to 1, listOf(0, 3) to 1, listOf(3) to 0).forEach { [at, count] ->
            val pieces = List(5) { if (it in at) "?" else "" }
            val page = lines(0, first + listOf(pieces) + second, titles = TITLES)
            val parsed = parsed(pictureTable(page, 1)!!)
            assertEquals("$at", 5 to count, parsed.rows.size to parsed.unread.size)
        }
        val over = lines(0, listOf(unread, TITLES) + first + second)
        assertEquals(0, parsed(pictureTable(over, 1)!!).unread.size)
    }

    @Test
    fun `amounts whose own title wasn't found aren't taken for another's`() {
        val titles = TITLES.map { if (it == "Credit") "" else it }
        val table = pictureTable(lines(0, first + second, titles = titles), 1)!!
        val parsed = parsed(table)
        assertEquals(listOf(-10_000L, -20_000L, -15_000L), parsed.rows.map { it.amount })
        assertEquals(2, parsed.unread.size)
        // With only the last one missing, the others add up, and yet the last balance isn't theirs.
        val last = listOf(row(1, "100.00", "", "900.00"), row(2, "200.00", "", "700.00")) +
            listOf(row(3, "50.00", "", "650.00"), row(4, "", "300.00", "950.00"))
        val ending = parsed(pictureTable(lines(0, last, titles = titles), 1)!!)
        assertEquals(3 to 1, ending.rows.size to ending.unread.size)
        assertEquals(SumCheck.None to null, ending.sums to ending.closing)
        // In a PDF every title is there, and may be far from its amounts.
        val printed = pdfTable(cellsOf(lines(0, first, titles = titles)))
        assertEquals(emptySet<Int>(), printed.unplaced)
    }

    @Test
    fun `pages with nothing on them are told of, and whether two may show the same lines`() {
        val page = lines(0, first, titles = TITLES)
        val one = pictureTable(page, 1)!!
        assertEquals(false to emptyList<Int>(), one.mayOverlap to one.emptyPages)
        val three = pictureTable(page + lines(2, second), 3)!!
        assertEquals(true to listOf(2), three.mayOverlap to three.emptyPages)
        assertEquals(SumCheck.AddsUp to SumCheck.None, parsed(one).sums to parsed(three).sums)
    }

    @Test
    fun `hardly any text is no table`() {
        fun cells(count: Int) = Page().apply {
            repeat(count) { left(0, 100f + it * 20f, 60f, "Word") }
        }.glyphs
        assertNull(pictureTable(cells(9), 1))
        assertEquals(10, pictureTable(cells(10), 1)!!.rows.size)
    }
}
