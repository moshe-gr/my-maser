package com.example.mymaser.finance.statement

import com.example.mymaser.ai.reading.Page
import com.example.mymaser.document.cellsOf
import java.time.LocalDate
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
    fun `amounts whose own title wasn't found aren't taken for another's`() {
        val titles = TITLES.map { if (it == "Credit") "" else it }
        val table = pictureTable(lines(0, first + second, titles = titles), 1)!!
        val parsed = parsed(table)
        assertEquals(listOf(-10_000L, -20_000L, -15_000L), parsed.rows.map { it.amount })
        assertEquals(2, parsed.unread.size)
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
