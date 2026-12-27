package com.example.mymaser.finance.paper

import com.example.mymaser.finance.data.DepositKind
import com.example.mymaser.finance.statement.StatementTable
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
    fun `only the first of several months is read, and the user is told`() {
        val second = PAYSLIP.map { it.replace("נובמבר", "דצמבר").replace("7,650.00", "1.00") }
        val read = readPayslip(table(*PAYSLIP, *second.toTypedArray()))!!
        assertTrue(read.hasMore)
        assertEquals(YearMonth.of(2026, 11) to 765_000L, read.month to read.net)
        assertEquals(2, read.deposits.size)
        // Its own next page names the same month.
        assertFalse(readPayslip(table(*PAYSLIP, PAYSLIP.first()))!!.hasMore)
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
}
