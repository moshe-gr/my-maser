package com.example.mymaser.finance.paper

import com.example.mymaser.ai.reading.LABELS_PROMPT
import com.example.mymaser.finance.data.DepositKind
import com.example.mymaser.finance.statement.StatementTable
import com.example.mymaser.finance.statement.withoutLongNumbers
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val PAYSLIP = arrayOf(
    "תלוש שכר לחודש: | נובמבר 2026",
    "שם המעסיק | מפעלי דוגמה, חיפה",
    "סך-כל התשלומים | 10,000.00",
    "מס הכנסה | 1,000.00",
    "ביטוח לאומי | 300.00",
    "מס בריאות | 200.00",
    "ניכויי חובה-מסים | 1,500.00",
    "קופות גמל בהסכם | 850.00",
    "ניכויים אישיים | 0.00",
    "נטו לתשלום | 7,650.00",
    "שם קופה | שכר מבוטח | ניכוי עובד | הפרשת מעסיק | פיצויים",
    "פנסיה לדוגמה | 10,000.00 | 600.00 | 650.00 | 833.00",
    "קרן השתלמות לדוגמה | 10,000.00 | 250.00 | 750.00 |",
    "סה\"כ | | 850.00 | 1,400.00 | 833.00"
)

class PayPaperTest {

    @Test
    fun `a payslip gives the pay, the taxes and each fund, printed or in a table`() {
        listOf(table(*PAYSLIP), printed(*PAYSLIP)).forEach { paper ->
            assertTrue(isPayslip(paper))
            val read = readPayslip(paper)!!
            assertEquals("מפעלי דוגמה", read.employer)
            assertEquals(YearMonth.of(2026, 11), read.month)
            assertEquals(1_000_000L to 765_000L, read.gross to read.net)
            assertEquals(
                listOf(100_000L, 30_000L, 20_000L),
                listOf(read.incomeTax, read.nationalInsurance, read.healthTax)
            )
            assertEquals(
                listOf(
                    ReadDeposit(DepositKind.Pension, "פנסיה לדוגמה", 60_000, 65_000, 83_300),
                    ReadDeposit(DepositKind.StudyFund, "קרן השתלמות לדוגמה", 25_000, 75_000, null)
                ),
                read.deposits
            )
            assertEquals(PayTotals(235_000, 150_000, 85_000), read.totals)
            assertFalse(read.hasMore)
        }
    }

    @Test
    fun `what Gemini is told to call a payslip's amounts is what's understood`() {
        val names = listOf("שכר ברוטו", "נטו לתשלום", "מס הכנסה", "ביטוח לאומי", "מס בריאות")
        val told = LABELS_PROMPT.replace(Regex("\\s+"), " ")
        names.forEach { assertTrue(it, it in told) }
        val rows = names.mapIndexed { index, name -> "$name | ${9 - index},000.00" }
        val read = readPayslip(pictured("תלוש שכר", *rows.toTypedArray()))!!
        assertEquals(
            listOf(900_000L, 800_000L, 700_000L, 600_000L, 500_000L),
            with(read) { listOf(gross, net, incomeTax, nationalInsurance, healthTax) }
        )
    }

    @Test
    fun `an English payslip that lists each part of a fund by itself`() {
        val read = readPayslip(
            table(
                "Payslip | 11/2026",
                "Employer | Example Works",
                "Gross pay | 5,000.00 | Income tax | -400.00",
                "National insurance | -100.00 | Health tax | -50.00",
                "Employee pension | 300.00 | Employer pension | 325.00 | Severance | 416.00",
                "Total deductions | 850.00 | Net pay | 4,150.00"
            )
        )!!
        assertEquals("Example Works" to YearMonth.of(2026, 11), read.employer to read.month)
        assertEquals(
            listOf(40_000L, 10_000L, 5_000L),
            listOf(read.incomeTax, read.nationalInsurance, read.healthTax)
        )
        assertEquals(
            listOf(ReadDeposit(DepositKind.Pension, "", 30_000, 32_500, 41_600)),
            read.deposits
        )
        assertEquals(PayTotals(deductions = 85_000), read.totals)
    }

    @Test
    fun `a tax paid back stays below zero, and what isn't printed is unknown`() {
        val read = readPayslip(
            table("תלוש משכורת", "ברוטו | 5,000.00", "מס הכנסה | -40.00", "ביטוח לאומי | 20.00")
        )!!
        assertEquals(-4_000L to 2_000L, read.incomeTax to read.nationalInsurance)
        assertEquals(
            listOf(null, null, null, null),
            with(read) { listOf(net, healthTax, employer, month) }
        )
        assertTrue(read.deposits.isEmpty())
        assertEquals(PayTotals(), read.totals)
    }

    @Test
    fun `the titles of a fund table aren't an employer`() {
        val rows = PAYSLIP.filterNot { it.startsWith("שם המעסיק") }.map {
            it.replace("ניכוי עובד | הפרשת מעסיק", "עובד | מעסיק")
        }.toTypedArray()
        val read = readPayslip(table(*rows))!!
        assertNull(read.employer)
        assertEquals(2, read.deposits.size)
    }

    @Test
    fun `a percent under the same title as the amount isn't the amount`() {
        val paper = Paper(
            listOf(
                listOf(
                    PaperCell("הפרשת מעסיק", 100f, 180f),
                    PaperCell("ניכוי עובד", 200f, 280f),
                    PaperCell("קופה", 300f, 400f)
                ),
                listOf(
                    PaperCell("650.00", 100f, 130f),
                    PaperCell("6.50", 150f, 175f),
                    PaperCell("600.00", 200f, 230f),
                    PaperCell("6.00%", 250f, 275f),
                    PaperCell("פנסיה", 350f, 400f)
                ),
                listOf(PaperCell("7,000.00", 100f, 150f), PaperCell("נטו לתשלום", 300f, 400f))
            ),
            isPrinted = true
        )
        val deposit = readPayslip(paper)!!.deposits.single()
        assertEquals(60_000L to 65_000L, deposit.employee to deposit.employer)
    }

    @Test
    fun `which is the amount and which the percent isn't guessed`() {
        fun deposit(employer: String) = readPayslip(
            table("נטו לתשלום | 700.00", titles, "פנסיה | 100.00 | 60.00 | $employer | 8.33")
        )!!.deposits.single()
        assertEquals(65_000L to false, deposit("650.00 6.50").let { it.employer to it.isUnclear })
        assertEquals(65_000L to false, deposit("6.50 650.00").let { it.employer to it.isUnclear })
        listOf("2.00 6.50", "2.00 30.00", "10,000.00 650.00 6.50").forEach { cell ->
            assertEquals(cell, null to true, deposit(cell).let { it.employer to it.isUnclear })
        }
        // The other one may be the amount.
        assertEquals(null to true, deposit("6.50 ?").let { it.employer to it.isUnclear })
    }

    @Test
    fun `a fund with an amount that isn't clear stays, and so do those after it`() {
        val first = "מגדל | 10,000.00 | 600.00 | 650.00 | 833.00"
        val last = "הראל | 1,000.00 | 60.00 | 65.00 | 83.00"

        fun check(paper: (Array<String>) -> Paper, row: String, unclear: ReadDeposit) =
            assertEquals(
                row,
                listOf(
                    ReadDeposit(DepositKind.Pension, "מגדל", 60_000, 65_000, 83_300),
                    unclear.copy(isUnclear = true),
                    ReadDeposit(DepositKind.Pension, "הראל", 6_000, 6_500, 8_300)
                ),
                deposits(paper, first, row, last)
            )
        val unclear = ReadDeposit(DepositKind.Pension, "כלל", 600, null, 833)
        listOf(
            "2.00 30.00",
            "2.00 30.00 ILS",
            "6.50 6?0.00 ILS",
            "? ILS",
            // Only the percent was printed or read.
            "6.50%",
            "6.50 %",
            "?%"
        ).forEach { cell ->
            listOf(::table, ::pictured).forEach { paper ->
                check(paper, "כלל | 100.00 | 6.00 | $cell | 8.33", unclear)
            }
        }
        // It isn't their total, though what was read of it comes to the same.
        val same = ReadDeposit(DepositKind.Pension, "", 60_000, null, 83_300)
        check(::pictured, "? | 10,000.00 | 600.00 | 6.50 ? | 833.00", same)
        // Moved by the empty cells that were left out.
        val moved = ReadDeposit(DepositKind.Pension, "כלל", null, null, null)
        check(::pictured, "כלל | 6.00 ILS | 2.00 30.00 ILS | 8.33", moved)
        check(::pictured, "כלל | 2.00 30.00 ILS | 8.33", moved)
        check(::pictured, "? | כלל | 6.00 | 8.33", moved)
        check(::pictured, "כלל | 6.50 % | 650.00", moved)
    }

    @Test
    fun `what may be the total of funds that weren't all read is left to the user`() {
        val last = "הראל | 1,000.00 | 60.00 | 65.00 | 83.00"

        fun funds(first: String, unnamed: String) = listOf(::table, ::pictured).map { paper ->
            deposits(paper, first, unnamed, last).map { it.fund to it.isUnclear }
        }
        val asked = List(2) { listOf("מגדל" to true, "" to true, "הראל" to false) }
        val unread = "מגדל | 10,000.00 | ? | 650.00 | 833.00"
        assertEquals(asked, funds(unread, "| | 0.00 | 650.00 | 833.00"))
        assertEquals(asked, funds(unread, "| | 600.00 | 650.00 | 833.00"))
        // The total of what was all read ends the table.
        val read = "מגדל | 10,000.00 | 600.00 | 650.00 | 833.00"
        assertEquals(
            List(2) { listOf("מגדל" to false) },
            funds(read, "| | 600.00 | 650.00 | 833.00")
        )
    }

    @Test
    fun `an amount beside its label that isn't clear is told, and words aren't one`() {
        fun employer(vararg cells: String) = readPayslip(
            table("Payslip", "Gross | 5,000.00", "Employer pension | ${cells.joinToString(" | ")}")
        )!!.deposits.map { it.employer to it.isUnclear }
        assertEquals(listOf(null to true), employer("2.00 30.00"))
        assertEquals(listOf(null to true), employer("2.00 30.00 ILS"))
        assertEquals(listOf(null to true), employer("6.50 6?0.00 ILS"))
        assertEquals(listOf(null to true), employer("? ILS"))
        assertEquals(listOf(65_000L to false), employer("6.50% 650.00"))
        assertEquals(listOf(65_000L to false), employer("2 months", "650.00"))
        listOf("6.50%", "6.50 %", "% 6.50").forEach { percent ->
            assertEquals(percent, listOf(65_000L to false), employer(percent, "650.00"))
        }
        assertEquals(listOf(null to true), employer("?%", "650.00"))
    }

    @Test
    fun `a fund table goes on under the titles of the next page, and another table isn't its`() {
        val first = "פנסיה א | 10,000.00 | 600.00 | 650.00 | 833.00"
        val second = "פנסיה ב | 1,000.00 | | 65.00 | 83.00"

        fun funds(vararg rows: String) = listOf(::table, ::printed).map { paper ->
            readPayslip(paper(arrayOf("נטו לתשלום | 7,000.00", *rows)))!!.deposits.map { it.fund }
        }
        val both = List(2) { listOf("פנסיה א", "פנסיה ב") }
        assertEquals(both, funds(titles, first, titles, second))
        assertEquals(both, funds(titles, first, "תלוש שכר 11/2026", titles, second))
        assertEquals(
            List(2) { listOf("פנסיה א") },
            funds(titles, first, "נתונים מצטברים", titles, second)
        )
    }

    @Test
    fun `only the first of several months is read, and the user is told`() {
        val second = PAYSLIP.map { it.replace("נובמבר", "דצמבר").replace("7,650.00", "1.00") }
        val read = readPayslip(table(*PAYSLIP, *second.toTypedArray()))!!
        assertTrue(read.hasMore)
        assertEquals(YearMonth.of(2026, 11) to 765_000L, read.month to read.net)
        assertEquals(2, read.deposits.size)
        // Its own next page names the same month.
        assertFalse(readPayslip(table(*PAYSLIP, PAYSLIP.first()))!!.hasMore)

        // A label under the title names the month too.
        fun months(vararg months: String) = readPayslip(
            table(
                *months.flatMap {
                    listOf("Payslip", "Employer | Example Works", "Month | $it", "Net | 1.00")
                }.toTypedArray()
            )
        )!!
        val two = months("11/2026", "12/2026")
        assertEquals(true to YearMonth.of(2026, 11), two.hasMore to two.month)
        assertFalse(months("11/2026", "11/2026").hasMore)
    }

    @Test
    fun `papers are told apart, also when a payslip has a loan or a bank lists a salary`() {
        fun kind(vararg rows: String) = paperKindOf(
            StatementTable(rows.map { row -> row.split("|").map { it.trim() } })
        )
        assertEquals(PaperKind.Payslip, kind(*PAYSLIP))
        assertEquals(PaperKind.Payslip, kind(*PAYSLIP, "יתרת הלוואה | 5,000.00", "ריבית | 3%"))
        assertEquals(
            PaperKind.Statement,
            kind(
                "תאריך | תיאור | חובה | זכות | יתרה",
                "01/12/2026 | תלוש שכר | | 7,650.00 | 8,000.00",
                "נטו | 7,650.00"
            )
        )
        assertEquals(PaperKind.Statement, kind("מכתב | על משהו", "סכום | 5.00"))
    }

    @Test
    fun `a payslip that isn't understood is described without its details`() {
        val described = table("תלוש שכר | ישראל ישראלי", "מס הכנסה | 1,234.00").describe()
        assertEquals("תלוש שכר | xxxxx xxxxxx\nמס הכנסה | 9,999.99", described)
    }

    private val titles = "שם קופה | שכר מבוטח | ניכוי עובד | הפרשת מעסיק | פיצויים"

    private fun deposits(paper: (Array<String>) -> Paper, vararg rows: String) =
        readPayslip(paper(arrayOf("תלוש שכר", "ברוטו | 10,000.00", titles, *rows)))!!.deposits

    @Test
    fun `a wrapped name, an empty fund or one without a name doesn't end the table`() {
        val rows = arrayOf(
            "מגדל מקפת | 10,000.00 | 600.00 | 650.00 | 833.00",
            "אישית | | | |",
            "קופה ישנה | 0.00 | 0.00 | 0.00 | 0.00",
            "| 2,000.00 | 100.00 | 120.00 |",
            "קרן השתלמות | 10,000.00 | 250.00 | 750.00 |"
        )
        listOf<(Array<String>) -> Paper>({ table(*it) }, { printed(*it) }).forEach { paper ->
            val expected = listOf(
                ReadDeposit(DepositKind.Pension, "מגדל מקפת", 60_000, 65_000, 83_300),
                ReadDeposit(DepositKind.Pension, "", 10_000, 12_000, null),
                ReadDeposit(DepositKind.StudyFund, "קרן השתלמות", 25_000, 75_000, null)
            )
            assertEquals(expected, deposits(paper, *rows))
            // What's under the table isn't of it.
            val after = listOf(
                arrayOf("| | 950.00 | 1,520.00 | 833.00"),
                arrayOf("נטו לתשלום | 7,000.00 | 5.00 | 6.00 |"),
                arrayOf("נתונים | קודם | ניצול | יתרה |", "חופשה | 1.00 | 2.00 | 3.00 |"),
                arrayOf("הערות | | | |", "נוספות | | | |", "חופשה | 1.00 | 2.00 | 3.00 |")
            )
            after.forEach { assertEquals(expected, deposits(paper, *rows, *it)) }
        }
    }

    @Test
    fun `a part of a fund that couldn't be read is told`() {
        val read = deposits(
            { pictured(*it) },
            "מגדל | 10,000.00 | 600.00 | ? | 833.00",
            "? | ? | ? | ? | ?",
            // The insured pay was left out.
            "כלל | 100.00 | 120.00 | 130.00",
            "קרן השתלמות | 10,000.00 | 250.00 | 750.00 | ",
            "חופשה | 5.00 | מחלה | 7.00"
        )
        assertEquals(
            listOf(
                ReadDeposit(DepositKind.Pension, "מגדל", 60_000, null, 83_300, isUnclear = true),
                ReadDeposit(DepositKind.Pension, "", null, null, null, isUnclear = true),
                ReadDeposit(DepositKind.Pension, "כלל", null, null, null, isUnclear = true),
                ReadDeposit(DepositKind.StudyFund, "קרן השתלמות", 25_000, 75_000, null)
            ),
            read
        )
        val byLabels = readPayslip(
            table(
                "Payslip",
                "Gross | 5,000.00",
                "Employee pension | 300.00",
                "Employer pension | ?"
            )
        )!!.deposits.single()
        assertEquals(30_000L to null, byLabels.employee to byLabels.employer)
        assertTrue(byLabels.isUnclear)
    }

    @Test
    fun `an amount without a title isn't another column's`() {
        val paper = table(
            "ברוטו | 5,000.00",
            "קופה | עובד | מעסיק |",
            "פנסיה | 600.00 | 650.00 | 1,250.00"
        )
        val deposit = readPayslip(paper)!!.deposits.single()
        assertEquals(60_000L to 65_000L, deposit.employee to deposit.employer)
    }

    @Test
    fun `a tax that can't be read isn't the year's beside it`() {
        val read = readPayslip(pictured("ברוטו | 5,000.00", "מס הכנסה | ? | 15,000.00"))!!
        assertNull(read.incomeTax)
    }

    @Test
    fun `a minus in the label's own cell is kept, and a dash between them isn't one`() {
        fun tax(line: String) =
            readPayslip(table("ברוטו | 5,000.00", line, "ביטוח לאומי | 20.00"))!!.incomeTax
        listOf("מס הכנסה: -40.00", "מס הכנסה -40.00", "מס הכנסה - -40.00", "מס הכנסה: 40.00-")
            .forEach { assertEquals(it, -4_000L, tax(it)) }
        listOf("מס הכנסה - 40.00", "מס הכנסה-40.00", "מס הכנסה: 40.00", "מס הכנסה – 40.00")
            .forEach { assertEquals(it, 4_000L, tax(it)) }
    }

    @Test
    fun `money back stays below zero unless every deduction has a minus`() {
        fun read(vararg rows: String) = readPayslip(table("ברוטו | 5,000.00", *rows))!!
        val refund = read(
            "מס הכנסה | -300.00",
            "ביטוח לאומי | 0.00",
            "מס בריאות | 0.00",
            "סה\"כ מסים | -300.00",
            "נטו | 5,300.00"
        )
        assertEquals(-30_000L to -30_000L, refund.incomeTax to refund.totals.taxes)
        val some = read("מס הכנסה | -400.00", "ביטוח לאומי | 20.00", "סה\"כ מסים | -380.00")
        assertEquals(-40_000L to -38_000L, some.incomeTax to some.totals.taxes)
        val byTotal = read("מס הכנסה | -300.00", "סה\"כ ניכויים | -300.00", "נטו | 4,700.00")
        assertEquals(30_000L to 30_000L, byTotal.incomeTax to byTotal.totals.deductions)
        val byTaxes = read("מס הכנסה | -300.00", "סה\"כ מסים | 300.00")
        assertEquals(30_000L, byTaxes.incomeTax)
        // More was taken than given back, by a tax that wasn't found.
        val byMore = read("מס הכנסה | -50.00", "סה\"כ מסים | 100.00")
        assertEquals(-5_000L, byMore.incomeTax)
        val both = read("מס הכנסה | -300.00", "ביטוח לאומי | -20.00", "נטו | 5,320.00")
        assertEquals(-30_000L to -2_000L, both.incomeTax to both.nationalInsurance)
    }

    @Test
    fun `only the last digits of a number are kept in a name`() {
        val read = readPayslip(
            printed(
                "שם המעסיק | דוגמה ח.פ. 512345678",
                "ברוטו | 10,000.00",
                titles,
                "מגדל מקפת 123456789 | 10,000.00 | 600.00 | 650.00 | 833.00"
            )
        )!!
        assertEquals("דוגמה ח.פ. •••5678", read.employer)
        assertEquals("מגדל מקפת •••6789", read.deposits.single().fund)
        // Also in groups beside a day, which is left as it is.
        mapOf(
            "Example 123 456 789 01/01/2026" to "Example •••6789 01/01/2026",
            "Example 01.01.2026 123 456 789" to "Example 01.01.2026 •••6789",
            "Example 123-456 11/2026 1234 5678" to "Example •••3456 11/2026 •••5678",
            "Example 1234 01/01/2026" to "Example 1234 01/01/2026"
        ).forEach { [name, kept] -> assertEquals(kept, withoutLongNumbers(name)) }
    }
}
