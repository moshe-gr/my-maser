package com.example.mymaser.finance.paper

import com.example.mymaser.finance.data.HoldingKind
import com.example.mymaser.finance.statement.StatementTable
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Rows as a spreadsheet has them, or as Gemini copies them out of a picture. */
internal fun table(vararg rows: String): Paper =
    paperOf(StatementTable(rows.map { row -> row.split("|").map { it.trim() } }))

/** The same as printed in Hebrew: the first column is the one on the right. */
internal fun printed(vararg rows: String): Paper = Paper(
    rows.map { row ->
        val cells = row.split("|").map { it.trim() }
        cells.mapIndexedNotNull { index, text ->
            val right = 560f - index * 100
            if (text.isEmpty()) null else PaperCell(text, right - 60, right)
        }.asReversed()
    },
    isPrinted = true
)

class LoanPaperTest {

    @Test
    fun `a schedule gives every payment, printed or in a spreadsheet`() {
        val rows = arrayOf(
            "לוח סילוקין להלוואה",
            "מספר הלוואה: 12-345-678901",
            "מס' תשלום | תאריך | תשלום | קרן | ריבית | יתרה",
            "1 | 10/01/2026 | 1,010.00 | 1,000.00 | 10.00 | 2,000.00",
            "2 | 10/02/2026 | 1,006.67 | 1,000.00 | 6.67 | 1,000.00",
            "3 | 10/03/2026 | 1,003.33 | 1,000.00 | 3.33 | 0.00",
            "סה\"כ | | 3,020.00 | 3,000.00 | 20.00 |"
        )
        listOf(table(*rows), printed(*rows)).forEach { paper ->
            val read = readLoans(paper)!!
            assertEquals(LoanPaperKind.Schedule, read.kind)
            assertEquals(HoldingKind.Loan, read.holding)
            val loan = read.loans.single()
            assertEquals("8901", loan.lastDigits)
            val schedule = loan.schedule!!
            assertEquals(300_000L, schedule.opening)
            assertEquals(ScheduleCheck.AddsUp, schedule.check)
            assertEquals(
                PrintedPayment(LocalDate.of(2026, 2, 10), 100_667, 667, 100_000),
                schedule.payments[1]
            )
            assertEquals(3 to 0, schedule.payments.size to schedule.unread)
        }
    }

    @Test
    fun `an English schedule without a payment column, from the day the loan was given`() {
        val schedule = readLoans(
            table(
                "Amortization schedule",
                "No. | Payment date | Principal | Interest | Balance",
                "0 | 2026-01-01 | 0 | 0 | 2,000.00",
                "1 | 2026-02-01 | 1,000.00 | 10.00 | 1,000.00",
                "2 | 2026-03-01 | 1,000.00 | 5.00 | 0"
            )
        )!!.loans.single().schedule!!
        assertEquals(200_000L, schedule.opening)
        assertEquals(listOf(101_000L, 100_500L), schedule.payments.map { it.payment })
        assertEquals(ScheduleCheck.AddsUp, schedule.check)
    }

    @Test
    fun `a schedule that doesn't add up says where, and what couldn't be read`() {
        val schedule = readLoans(
            table(
                "תאריך | תשלום | קרן | ריבית | יתרה",
                "10/01/2026 | 110.00 | 100.00 | 10.00 | 900.00",
                "10/02/2026 | 109.00 | 100.00 | 9.00 | 850.00",
                "10/03/2026 | 108.00 | 100.00 | ? | ?",
                "10/04/2026 | 107.00 | 100.00 | 7.00 | 650.00"
            )
        )!!.loans.single().schedule!!
        assertEquals(ScheduleCheck.Off(2, 2), schedule.check)
        assertEquals(1, schedule.unread)
    }

    @Test
    fun `an indexed schedule can't be checked by what's left`() {
        val schedule = readLoans(
            table(
                "תאריך | תשלום | קרן | ריבית | הצמדה | יתרה",
                "10/01/2026 | 112.00 | 100.00 | 10.00 | 2.00 | 905.00",
                "10/02/2026 | 112.00 | 100.00 | 9.00 | 3.00 | 810.00"
            )
        )!!.loans.single().schedule!!
        assertEquals(ScheduleCheck.None, schedule.check)
        assertEquals(listOf(1_000L, 900L), schedule.payments.map { it.interest })
    }

    @Test
    fun `titles printed again on the next page, and over two lines, are the same table`() {
        fun line(y: Int, vararg cells: Pair<String, Int>) =
            y to cells.map { [text, left] -> PaperCell(text, left.toFloat(), left + 50f) }
        val paper = Paper(
            listOf(
                line(1, "יתרת" to 40, "ריבית" to 140, "קרן" to 240, "תאריך" to 340),
                line(2, "הלוואה" to 45, "תשלום" to 345),
                line(3, "900.00" to 40, "10.00" to 140, "100.00" to 240, "10/01/2026" to 340),
                line(4, "עמוד 1" to 200),
                line(5, "יתרת הלוואה" to 60, "ריבית" to 160, "קרן" to 260, "תאריך" to 360),
                line(6, "800.00" to 60, "9.00" to 160, "100.00" to 260, "10/02/2026" to 360)
            ).map { it.second },
            isPrinted = true
        )
        val schedule = readLoans(paper)!!.loans.single().schedule!!
        assertEquals(listOf(90_000L, 80_000L), schedule.payments.map { it.balance })
        assertEquals(ScheduleCheck.AddsUp, schedule.check)
    }

    @Test
    fun `a balance report has a loan for each track, checked by its total`() {
        val rows = arrayOf(
            "דוח יתרות משכנתא",
            "נכון ליום: 30/11/2026",
            "מסלול | יתרה לסילוק | ריבית | תשלום חודשי",
            "קבועה לא צמודה | 400,000.00 | 4.25% | 2,500.00",
            "פריים | 200,000.00 | פריים + 0.5% | 1,300.00",
            "סה\"כ | 600,000.00 | | 3,800.00"
        )
        listOf(table(*rows), printed(*rows)).forEach { paper ->
            val read = readLoans(paper)!!
            assertEquals(LoanPaperKind.Balance to HoldingKind.Mortgage, read.kind to read.holding)
            assertEquals(LocalDate.of(2026, 11, 30), read.day)
            assertEquals(0L, read.offBy)
            val [fixed, prime] = read.loans
            assertEquals(
                ReadLoan("קבועה לא צמודה", null, 40_000_000, 4_250, 250_000, isLinked = false),
                fixed
            )
            assertEquals(20_000_000L to 130_000L, prime.balance to prime.payment)
            assertTrue(prime.isLinked && prime.yearlyRate == null)
        }
    }

    @Test
    fun `a report of labels gives the amount to pay it off, not the principal beside it`() {
        val rows = arrayOf(
            "אישור יתרה לסילוק הלוואה",
            "מספר הלוואה | 55-1234567",
            "יתרת קרן | 48,000.00 ₪",
            "יתרה לסילוק | 48,350.20 ₪",
            "ריבית | 5.5%",
            "ליום | 01/12/2026"
        )
        listOf(table(*rows), printed(*rows)).forEach { paper ->
            val read = readLoans(paper)!!
            val loan = read.loans.single()
            assertEquals(4_835_020L to 5_500, loan.balance to loan.yearlyRate)
            assertEquals("4567", loan.lastDigits)
            assertEquals("ILS" to LocalDate.of(2026, 12, 1), read.currency to read.day)
        }
    }

    @Test
    fun `loans one under the other are told apart by their labels coming again`() {
        val read = readLoans(
            table(
                "Loans summary as of 30/11/2026",
                "Loan number: 111-2222",
                "Outstanding balance: 1,000.00",
                "Interest rate: 3%",
                "Loan number: 111-3333",
                "Outstanding balance: 2,000.00",
                "Interest rate: 4%"
            )
        )!!
        assertEquals(LocalDate.of(2026, 11, 30), read.day)
        assertEquals(
            listOf("2222" to 100_000L, "3333" to 200_000L),
            read.loans.map { it.lastDigits to it.balance }
        )
        assertEquals(listOf(3_000, 4_000), read.loans.map { it.yearlyRate })
    }

    @Test
    fun `a paper with the total, the number of payments and the interest`() {
        val rows = arrayOf(
            "תנאי ההלוואה",
            "סכום ההלוואה | 60,000.00",
            "מספר תשלומים | 48",
            "ריבית שנתית | 6.00%",
            "תאריך תשלום ראשון | 10/01/2026"
        )
        listOf(table(*rows), printed(*rows)).forEach { paper ->
            val read = readLoans(paper)!!
            assertEquals(LoanPaperKind.Terms, read.kind)
            assertEquals(
                ReadLoan(
                    yearlyRate = 6_000,
                    borrowed = 6_000_000,
                    count = 48,
                    firstDay = LocalDate.of(2026, 1, 10)
                ),
                read.loans.single()
            )
        }
        val unclear = readLoans(
            table("Loan agreement", "Total: 5,000.00", "Term: 3 years", "Rate: 5%")
        )!!.loans.single()
        assertEquals(500_000L to 36, unclear.total to unclear.count)
        assertNull(unclear.borrowed)
    }

    @Test
    fun `two labels on a printed line each have their own value`() {
        // From left to right on the page: a value, then its label on its right.
        val line = listOf("4.5%", "ריבית", "80,000.00", "יתרת הלוואה")
            .mapIndexed { index, text -> PaperCell(text, index * 100f, index * 100f + 60) }
        val loan = readLoans(Paper(listOf(line), isPrinted = true))!!.loans.single()
        assertEquals(8_000_000L to 4_500, loan.balance to loan.yearlyRate)
    }

    @Test
    fun `other papers are no loan's`() {
        listOf(
            table(
                "דף חשבון",
                "תאריך | תיאור | חובה | זכות | יתרה",
                "01/12/2026 | החזר הלוואה | 950.00 | | 4,000.00",
                "02/12/2026 | משכורת | | 9,000.00 | 13,000.00"
            ),
            table("קבלה על תרומה מספר 12", "סה\"כ: 180.00", "תאריך | 01/12/2026"),
            table("תלוש שכר לחודש 11/2026", "נטו לתשלום | 9,000.00", "החזר הלוואה | 200.00")
        ).forEach { assertNull(readLoans(it)) }
    }

    @Test
    fun `a rate is read only when it's surely one`() {
        assertEquals(
            listOf(4_250, 4_250, 3_000, 1_125),
            listOf("4.25%", "%4.25", "3", "1.1250%").map(::rateIn)
        )
        listOf("P + 1%", "פריים 1.5%", "2,500.00", "450", "").forEach { assertNull(it, rateIn(it)) }
    }

    @Test
    fun `the report of a layout tells no names or numbers`() {
        val layout = table("שם: ישראל ישראלי | 123456789", "יתרת הלוואה | 48,000.50").describe()
        assertEquals("שם: xxxxx xxxxxx | 999999999\nיתרת הלוואה | 99,999.99", layout)
        assertFalse("ישראל" in layout)
    }
}
