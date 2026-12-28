package com.example.mymaser.finance.statement

import com.example.mymaser.ai.reading.Page
import com.example.mymaser.document.cellsOf
import java.time.LocalDate
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

private val TODAY = LocalDate.of(2026, 12, 20)

/** Ways in which banks print the same statement differently, in every combination of them. */
private data class Layout(
    /** Titles the app has never seen. */
    val isUnknown: Boolean,
    val hasYear: Boolean,
    val isDayPrintedOnce: Boolean,
    val isNewestFirst: Boolean,
    val isLeftToRight: Boolean,
    val isOneAmount: Boolean,
    val isBalanceOffLine: Boolean,
    val isNameBesideDay: Boolean
)

private const val LAYOUT_FLAGS = 8

private val LAYOUTS = List(1 shl LAYOUT_FLAGS) { bits ->
    fun flag(at: Int) = bits shr at and 1 == 1
    Layout(flag(0), flag(1), flag(2), flag(3), flag(4), flag(5), flag(6), flag(7))
}

private class Printed(val day: LocalDate, val name: String, val amount: Long, val balance: Long)

private val TRANSACTIONS = listOf(
    Triple(1, "משכורת", 900_000L),
    Triple(1, "חשמל", -40_050L),
    Triple(3, "מכולת השכונה", -12_345L),
    Triple(3, "העברה", 50_000L),
    Triple(7, "מים", -8_000L),
    Triple(12, "ביטוח", -31_990L)
).let { all ->
    var balance = 100_000L
    all.map { [day, name, amount] ->
        balance += amount
        Printed(LocalDate.of(2026, 12, day), name, amount, balance)
    }
}

private fun money(minor: Long): String {
    val size = kotlin.math.abs(minor)
    val whole = "%,d.%02d".format(Locale.ROOT, size / 100, size % 100)
    return if (minor < 0) "$whole-" else whole
}

private fun Layout.print() = Page().apply {
    val titles = if (isUnknown) {
        listOf("מתי", "מה קרה", "יצא", "נכנס", "נשאר")
    } else {
        listOf("תאריך", "תיאור", "חובה", "זכות", "יתרה")
    }
    // The name reaches almost to the day beside it.
    val places = if (isNameBesideDay) {
        listOf(560f, if (hasYear) 507.5f else 532.5f, 340f, 240f, 140f)
    } else {
        listOf(560f, 460f, 340f, 240f, 140f)
    }

    fun put(y: Float, column: Int, text: String) {
        if (text.isEmpty()) return
        if (isLeftToRight) {
            left(1, y, 600f - places[column], text)
        } else {
            right(1, y, places[column], text)
        }
    }
    right(1, 40f, 560f, "תאריך הפקה: 15/12/2026")
    titles.forEachIndexed { index, title ->
        if (!isOneAmount || index != 3) {
            put(80f, index, if (isOneAmount && index == 2 && !isUnknown) "סכום" else title)
        }
    }
    var above: LocalDate? = null
    (if (isNewestFirst) TRANSACTIONS.asReversed() else TRANSACTIONS).forEachIndexed { index, it ->
        val y = 100f + index * 15f
        val day = "%02d/%02d".format(Locale.ROOT, it.day.dayOfMonth, it.day.monthValue) +
            if (hasYear) "/2026" else ""
        put(y, 0, if (isDayPrintedOnce && it.day == above) "" else day)
        above = it.day
        put(y, 1, it.name)
        if (isOneAmount) {
            put(y, 2, money(it.amount))
        } else {
            put(y, if (it.amount < 0) 2 else 3, money(kotlin.math.abs(it.amount)))
        }
        put(if (isBalanceOffLine) y - 2.4f else y, 4, money(it.balance))
    }
}

class StatementVariationsTest {
    private fun read(table: StatementTable): Pair<ColumnChoice, ParsedStatement?> {
        val choice = chooseColumns(table, TODAY, "ILS")
        return choice to parseStatement(table, TODAY, "ILS", choice.kind, choice.columns)
    }

    @Test
    fun anAccountIsReadHoweverItsBankPrintsIt() {
        val wrong = LAYOUTS.mapNotNull { layout ->
            val cells = cellsOf(layout.print().glyphs)
            if (!layout.isUnknown) assertTrue("$layout", looksLikeStatement(cells))
            val [choice, read] = read(pdfTable(cells))
            val expected = TRANSACTIONS.map { Triple(it.day, it.name, it.amount) }.toSet()
            val found = read?.rows.orEmpty().map { Triple(it.day, it.description, it.amount) }
            val isRight = !choice.isAsking && found.size == expected.size &&
                found.toSet() == expected && read?.sums == SumCheck.AddsUp
            if (isRight) null else "$layout: ${choice.isAsking} $found ${read?.unread}"
        }
        assertTrue(
            "${wrong.size} of ${LAYOUTS.size}\n" + wrong.take(6).joinToString("\n"),
            wrong.isEmpty()
        )
    }

    private fun table(vararg rows: String) =
        StatementTable(rows.map { row -> row.split("|").map { it.trim() } })

    private val account = arrayOf(
        "01/12/2026 | חשמל | 100.00 | | 900.00",
        "02/12/2026 | משכורת | | 500.00 | 1,400.00",
        "03/12/2026 | מים | 30.00 | | 1,370.00",
        "04/12/2026 | גז | 70.00 | | 1,300.00",
        "05/12/2026 | החזר | | 45.00 | 1,345.00"
    )

    @Test
    fun columnsTheNumbersDoNotProveAreAsked() {
        val title = "מתי | מה | יצא | נכנס | נשאר"
        assertFalse(chooseColumns(table(title, *account), TODAY, "ILS").isAsking)
        val broken = account.copyOf().also { it[2] = "03/12/2026 | מים | 30.00 | | 1,371.00" }
        listOf(broken, account.sliceArray(0..2)).forEach { rows ->
            val asked = chooseColumns(table(title, *rows), TODAY, "ILS")
            assertTrue(asked.isAsking)
            // The user goes on from what's plain to see, and says what the amounts are.
            assertEquals(
                mapOf(0 to StatementColumn.Date, 1 to StatementColumn.Description),
                asked.columns
            )
        }
    }

    @Test
    fun lookingForTheColumnsStopsWhenNobodyWaits() {
        class Left : RuntimeException()
        assertThrows(Left::class.java) {
            chooseColumns(
                table("מתי | מה | יצא | נכנס | נשאר", *account),
                TODAY,
                "ILS",
                checkActive = { throw Left() }
            )
        }
    }

    @Test
    fun aCardsColumnsAreProvenByItsTotal() {
        fun choice(total: String) = chooseColumns(
            table(
                "מתי | איפה | מחיר | ירד",
                "01/12/2026 | מכולת | 50.00 | 50.00",
                "02/12/2026 | רהיטים | 1,200.00 | 100.00",
                "03/12/2026 | קפה | 15.00 | 15.00",
                "04/12/2026 | דלק | 200.00 | 200.00",
                "סה\"כ | | | $total"
            ),
            TODAY,
            "ILS"
        )
        val proven = choice("365.00")
        assertEquals(StatementKind.Card, proven.kind)
        assertEquals(StatementColumn.Charged, proven.columns?.get(3))
        assertTrue(choice("364.00").isAsking)
    }

    @Test
    fun aCardsMinusIsAskedAboutRatherThanTakenForMoneyBack() {
        val purchases = arrayOf(
            "01/12/2026 | מכולת | -50.00",
            "02/12/2026 | קפה | -15.00",
            "03/12/2026 | דלק | -200.00",
            "04/12/2026 | ספרים | -30.00"
        )
        val refund = "05/12/2026 | החזר | 20.00"
        val card = read(
            table("מתי | בית העסק | ירד", *purchases, refund, "סה\"כ | | -275.00")
        ).second!!
        assertEquals(StatementKind.Card, card.kind)
        assertEquals(listOf(-5000L, -1500L, -20000L, -3000L, 2000L), card.rows.map { it.amount })
        assertEquals(card.rows.first(), card.signExample)
        val sameWay = read(table("מתי | מה | ירד", *purchases, "סה\"כ | | -295.00")).second!!
        assertEquals(listOf(-5000L, -1500L, -20000L, -3000L), sameWay.rows.map { it.amount })
        // An account may have a total too, of what went in and out.
        val either = table("מתי | מה | זז", *purchases, refund, "סה\"כ | | -275.00")
        assertTrue(chooseColumns(either, TODAY, "ILS").isAsking)
    }

    @Test
    fun aCardsTotalsOfTwoColumnsProveNeither() {
        val choice = chooseColumns(
            table(
                "מתי | איפה | מחיר | ירד",
                "01/12/2026 | מכולת | 50.00 | 50.00",
                "02/12/2026 | רהיטים | 1,200.00 | 100.00",
                "03/12/2026 | קפה | 15.00 | 15.00",
                "04/12/2026 | דלק | 200.00 | 200.00",
                "סה\"כ | | 1,465.00 | 365.00"
            ),
            TODAY,
            "ILS"
        )
        assertTrue(choice.isAsking)
    }

    @Test
    fun aCardsTotalsProveNeitherAlsoWhenNothingWasChargedForOne() {
        val choice = chooseColumns(
            table(
                "מתי | איפה | מחיר | ירד",
                "01/12/2026 | מכולת | 10.00 | 10.00",
                "02/12/2026 | רהיטים | 20.00 | 0.00",
                "03/12/2026 | קפה | 30.00 | 30.00",
                "04/12/2026 | דלק | 40.00 | 40.00",
                "05/12/2026 | ספרים | 50.00 | 50.00",
                "סה\"כ | | 150.00 | 130.00"
            ),
            TODAY,
            "ILS"
        )
        assertTrue(choice.isAsking)
    }

    @Test
    fun anAccountsOnlyDepositMayBeItsLast() {
        val choice = chooseColumns(
            table(
                "מתי | מה | יצא | נכנס | נשאר",
                "01/12/2026 | חשמל | 100.00 | 0.00 | 900.00",
                "02/12/2026 | מים | 30.00 | 0.00 | 870.00",
                "03/12/2026 | גז | 70.00 | 0.00 | 800.00",
                "04/12/2026 | ביטוח | 50.00 | 0.00 | 750.00",
                "05/12/2026 | משכורת | 0.00 | 500.00 | 1,250.00"
            ),
            TODAY,
            "ILS"
        )
        assertFalse(choice.isAsking)
        assertEquals(StatementColumn.Debit, choice.columns?.get(2))
        assertEquals(StatementColumn.Credit, choice.columns?.get(3))
    }

    /** [account] with another day in front of each, [later] by so many. */
    private fun twoDays(title: String, later: Int) = table(
        "$title | מתי | מה | יצא | נכנס | נשאר",
        *Array(account.size) { "%02d/12/2026 | ".format(Locale.ROOT, it + 1 + later) + account[it] }
    )

    @Test
    fun theDayIsNeverTakenFromAnotherDaysColumn() {
        val named = chooseColumns(twoDays("תאריך חיוב", later = 3), TODAY, "ILS")
        assertEquals(StatementColumn.Date, named.columns?.get(1))
        assertEquals(StatementColumn.ChargeDate, named.columns?.get(0))
        val unsure = chooseColumns(twoDays("מתי עוד", later = 3), TODAY, "ILS")
        assertTrue(unsure.isAsking)
        assertFalse(StatementColumn.Date in unsure.columns.orEmpty().values)
        assertFalse(chooseColumns(twoDays("מתי עוד", later = 0), TODAY, "ILS").isAsking)
    }

    @Test
    fun knownTitlesThatDoNotAddUpAreLeftForTheReview() {
        val debits = Array(12) { index ->
            val day = "%02d/12/2026".format(Locale.ROOT, index + 1)
            "$day | חשמל | 10.00 | | ${890 - index * 10}.00"
        }
        val off = table(
            "תאריך | תיאור | חובה | זכות | יתרה",
            *debits,
            "13/12/2026 | החזר | | 45.00 | 800.00",
            "סה\"כ | | 120.00 | |"
        )
        assertTrue(parseStatement(off, TODAY, "ILS")?.sums is SumCheck.Off)
        assertEquals(ColumnChoice(null, null), chooseColumns(off, TODAY, "ILS"))
    }

    @Test
    fun aColumnOfCurrenciesIsNotPassedOver() {
        val account = table(
            "מתי | מה | זז | סוג | נשאר",
            "01/12/2026 | Shop | -10.00 | USD | 90.00",
            "02/12/2026 | Cafe | -20.00 | USD | 70.00",
            "03/12/2026 | Refund | 5.00 | USD | 75.00",
            "04/12/2026 | Books | -15.00 | USD | 60.00"
        )
        assertEquals(setOf("USD"), read(account).second?.rows?.map { it.currency }?.toSet())
        // It may be of the price rather than of what was charged.
        val card = table(
            "מתי | איפה | מחיר | סוג | ירד",
            "01/12/2026 | Shop | 10.00 | USD | 37.00",
            "02/12/2026 | Cafe | 20.00 | USD | 74.00",
            "03/12/2026 | Books | 5.00 | USD | 18.50",
            "04/12/2026 | Hotel | 15.00 | USD | 55.50",
            "סה\"כ | | | | 185.00"
        )
        assertTrue(chooseColumns(card, TODAY, "ILS").isAsking)
    }

    @Test
    fun aWrongChoiceRememberedIsPutRight() {
        val wrong = mapOf(
            0 to StatementColumn.Date,
            1 to StatementColumn.Description,
            3 to StatementColumn.Debit,
            2 to StatementColumn.Credit,
            4 to StatementColumn.Balance
        )
        val choice = chooseColumns(
            table("מתי | מה | יצא | נכנס | נשאר", *account),
            TODAY,
            "ILS",
            wrong,
            StatementKind.Bank
        )
        assertEquals(StatementColumn.Debit, choice.columns?.get(2))
        assertEquals(StatementColumn.Credit, choice.columns?.get(3))
    }

    @Test
    fun aStatementMostlyUnreadIsNoticed() {
        val rows = List(5) { "יום ${it + 1} | מים | 10.00" }.toTypedArray()
        val read = read(table("תאריך | תיאור | חובה", "01/12/2026 | גז | 5.00", *rows)).second!!
        assertTrue(read.isMostlyUnread)
    }
}
