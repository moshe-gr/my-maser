package com.example.mymaser.finance.paper

import com.example.mymaser.finance.statement.StatementTable
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reports on a mortgage, of many pages and tables. All of them are made up. */
class MortgageReportTest {

    private val titles = "תאריך | תשלום | קרן | ריבית | יתרה"
    private val summary = arrayOf(
        "דוח יתרות משכנתא",
        "נכון ליום: 30/11/2026",
        "מסלול | יתרה לסילוק | ריבית | תשלום חודשי",
        "קבועה לא צמודה | 400,000.00 | 4.25% | 2,500.00",
        "פריים | 200,000.00 | 5.5% | 1,300.00",
        "סה\"כ | 600,000.00 | | 3,800.00"
    )

    /** The rows of a loan paid off by [principal] each month. */
    private fun schedule(count: Int, principal: Int) = Array(count) { index ->
        val month = YearMonth.of(2026, 12).plusMonths(index.toLong())
        val left = (count - 1 - index) * principal
        val interest = (left + principal) / 400.0
        "10/%02d/%d | %.2f | %d.00 | %.2f | %d.00".format(
            month.monthValue,
            month.year,
            principal + interest,
            principal,
            interest,
            left
        )
    }

    /** Checks what's read as a table and as printed in Hebrew. */
    private fun read(vararg rows: String, check: (ReadLoans) -> Unit) =
        listOf(table(*rows), printed(*rows)).forEach { check(readLoans(it)!!) }

    private fun ReadLoans.balances() = loans.map { it.balance?.div(100) }

    @Test
    fun `the schedule of one track doesn't hide the others`() {
        read(*summary, "לוח סילוקין - פריים", titles, *schedule(200, 1000)) { read ->
            assertEquals(listOf(400_000L, 200_000L), read.balances())
            assertEquals(60_000_000L, read.total)
            assertEquals(listOf(null, 200), read.loans.map { it.schedule?.payments?.size })
            assertEquals(LoanPaperKind.Schedule, read.kind)
            assertFalse(read.hasOtherSchedule)
        }
        // By what's owed, when nothing over it says whose it is.
        read(*summary, "לוח סילוקין", titles, *schedule(400, 1000)) { read ->
            assertEquals(listOf(400, null), read.loans.map { it.schedule?.payments?.size })
        }
    }

    @Test
    fun `a schedule that's of none of the tracks for sure isn't given to one`() {
        read(*summary, "לוח סילוקין", titles, *schedule(24, 1000)) { read ->
            assertEquals(LoanPaperKind.Balance, read.kind)
            assertEquals(listOf(400_000L, 200_000L), read.balances())
            assertTrue(read.loans.all { it.schedule == null })
            assertTrue(read.hasOtherSchedule)
        }
    }

    @Test
    fun `a schedule for each track is one of its own`() {
        val schedules = arrayOf(
            "מספר הלוואה: 11-222333",
            titles,
            *schedule(24, 1000),
            "מספר הלוואה: 11-222444",
            titles,
            *schedule(36, 500)
        )
        read("לוחות סילוקין למשכנתא", *schedules) { read ->
            assertEquals(LoanPaperKind.Schedule, read.kind)
            assertEquals(listOf("2333", "2444"), read.loans.map { it.lastDigits })
            assertEquals(
                listOf(2_400_000L to 24, 1_800_000L to 36),
                read.loans.map { it.schedule!!.opening to it.schedule.payments.size }
            )
            assertTrue(read.loans.all { it.schedule?.check == ScheduleCheck.AddsUp })
        }
        val numbered = arrayOf(
            "דוח יתרות משכנתא",
            "מספר הלוואה | מסלול | יתרה לסילוק | ריבית",
            "11-222444 | פריים | 18,000.00 | 5.5%",
            "11-222333 | קבועה | 24,000.00 | 4.25%"
        )
        read(*numbered, *schedules) { read ->
            assertEquals(listOf(36, 24), read.loans.map { it.schedule?.payments?.size })
            assertEquals(listOf("פריים", "קבועה"), read.loans.map { it.name })
        }
    }

    @Test
    fun `schedules that can't be read leave what's owed`() {
        // Nothing tells the two apart.
        val payments = schedule(24, 1000)
        read(*summary, "לוחות סילוקין", titles, *payments, titles, *payments) { read ->
            assertEquals(LoanPaperKind.Balance, read.kind)
            assertEquals(listOf(400_000L, 200_000L), read.balances())
            assertTrue(read.hasOtherSchedule)
        }
    }

    @Test
    fun `an example isn't anyone's mortgage`() {
        val example = arrayOf(
            "דוגמה לחישוב:",
            "מסלול | יתרה לסילוק | ריבית | תשלום חודשי",
            "קבועה | 100,000.00 | 3% | 700.00"
        )
        read(*example, *summary) { assertEquals(listOf(400_000L, 200_000L), it.balances()) }
        read(*summary, *example) { assertEquals(listOf(400_000L, 200_000L), it.balances()) }
        // The real table may come right after it.
        read("דוח משכנתא", *example, *summary.drop(2).toTypedArray()) {
            assertEquals(listOf(400_000L, 200_000L), it.balances())
        }
        assertNull(readLoans(table("דוח משכנתא", *example)))
        val schedule = arrayOf("דוגמא ללוח סילוקין", titles, *schedule(24, 1000))
        read(*schedule, *summary) {
            assertEquals(LoanPaperKind.Balance to false, it.kind to it.hasOtherSchedule)
        }
    }

    @Test
    fun `a table for each track gives all of them`() {
        val fixed = arrayOf(
            "מסלול | יתרה לסילוק | ריבית",
            "קבועה לא צמודה | 400,000.00 | 4.25%",
            "סה\"כ | 400,000.00 |"
        )
        val prime = arrayOf("מסלול | יתרה לסילוק | ריבית", "פריים | 200,000.00 | 5.5%")
        read("דוח יתרות משכנתא", *fixed, *prime, "סה\"כ | 200,000.00 |") { read ->
            assertEquals(listOf(400_000L, 200_000L), read.balances())
            assertEquals(60_000_000L, read.total)
        }
        // The total of the first says nothing of the second.
        read("דוח יתרות משכנתא", *fixed, *prime) { read ->
            assertEquals(listOf(400_000L, 200_000L), read.balances())
            assertNull(read.total)
        }
        read("דוח יתרות משכנתא", *fixed, *prime, "סה\"כ | 700,000.00 |") { read ->
            assertEquals(110_000_000L, read.total)
        }
    }

    @Test
    fun `tables that tell more of the same loans are put together by their numbers`() {
        read(
            "דוח שנתי למשכנתא",
            "מספר הלוואה | מסלול | סכום מקורי | מועד תשלום אחרון | מועד שינוי ריבית",
            "11-222333 | קבועה לא צמודה | 500,000.00 | 10/11/2045 |",
            "11-222444 | משתנה | 250,000.00 | 10/11/2040 | 10/11/2030",
            "תשלומים ששולמו בשנת 2026",
            "מספר הלוואה | קרן | הפרשי קרן | ריבית | הפרשי ריבית | סה\"כ",
            "11-222333 | 12,000.00 | 0.00 | 17,000.00 | 0.00 | 29,000.00",
            "11-222444 | 6,000.00 | 0.00 | 9,000.00 | 0.00 | 15,000.00",
            "יתרות ליום 31/12/2026",
            "מספר הלוואה | קרן | הפרשי קרן | ריבית | הפרשי ריבית | סה\"כ",
            "11-222333 | 400,000.00 | 30,000.00 | 12.50 | 1.50 | 430,014.00",
            "11-222444 | 200,000.00 | 0.00 | 9.00 | 0.00 | 200,009.00",
            "סה\"כ | 600,000.00 | 30,000.00 | 21.50 | 1.50 | 630,023.00"
        ) { read ->
            assertEquals(listOf(430_014L, 200_009L), read.balances())
            assertEquals(63_002_300L, read.total)
            assertEquals(LocalDate.of(2026, 12, 31), read.day)
            val [fixed, variable] = read.loans
            assertEquals("קבועה לא צמודה" to 50_000_000L, fixed.name to fixed.borrowed)
            assertEquals(LocalDate.of(2045, 11, 10), fixed.lastDay)
            assertEquals(LocalDate.of(2030, 11, 10), variable.nextRateDay)
            // Interest that's owed is no rate, however small.
            assertTrue(read.loans.all { it.yearlyRate == null })
        }
    }

    @Test
    fun `a loan with two balances is said to have them, and isn't counted twice`() {
        fun balances(day: String, amount: String) = arrayOf(
            "יתרות ליום $day",
            "מספר הלוואה | יתרה לסילוק | ריבית",
            "11-222333 | $amount | 4.25%"
        )
        val now = balances("31/12/2026", "400,000.00")
        read("דוח משכנתא", *now, *balances("31/12/2025", "420,000.00")) { read ->
            assertEquals(listOf(400_000L), read.balances())
            assertTrue(read.hasOtherBalances)
        }
        // Only printed once more.
        read("דוח משכנתא", *now, *now) { read ->
            assertEquals(listOf(400_000L) to false, read.balances() to read.hasOtherBalances)
        }
    }

    @Test
    fun `what was paid in the year isn't what's owed`() {
        assertNull(
            readLoans(
                table(
                    "דוח שנתי למשכנתא",
                    "תשלומים ששולמו בשנת 2026",
                    "מספר הלוואה | קרן | הפרשי קרן | ריבית | הפרשי ריבית | סה\"כ",
                    "11-222333 | 12,000.00 | 0.00 | 17,000.00 | 0.00 | 29,000.00"
                )
            )
        )
    }

    @Test
    fun `tracks beside each other are each a loan`() {
        val rows = arrayOf(
            "מסלול | קבועה לא צמודה | פריים | סה\"כ",
            "יתרה לסילוק | 400,000.00 | 200,000.00 | 600,000.00",
            "ריבית | 4.25% | 5.5% |",
            "תשלום חודשי | 2,500.00 | 1,300.00 | 3,800.00"
        )
        read("דוח יתרות משכנתא", *rows) { read ->
            assertEquals(listOf(400_000L, 200_000L), read.balances())
            assertEquals(listOf("קבועה לא צמודה", "פריים"), read.loans.map { it.name })
            assertEquals(listOf(4_250, 5_500), read.loans.map { it.yearlyRate })
            assertEquals(60_000_000L, read.total)
        }
        read("דוח יתרות משכנתא", *rows.map { it.substringBeforeLast(" |") }.toTypedArray()) {
            assertEquals(listOf(400_000L, 200_000L), it.balances())
            assertNull(it.total)
        }
    }

    @Test
    fun `what an index added is owed too`() {
        read(
            "דוח יתרות משכנתא",
            "מסלול | יתרת קרן | הפרשי הצמדה | עמלת פירעון מוקדם | סה\"כ לסילוק | ריבית",
            "קבועה צמודה | 400,000.00 | 30,000.00 | 5,000.00 | 435,000.00 | 4.25%",
            "פריים | 200,000.00 | 0.00 | 60.00 | 200,060.00 | 5.5%"
        ) { assertEquals(listOf(435_000L, 200_060L), it.balances()) }
        read(
            "דוח יתרות משכנתא",
            "מסלול | יתרת קרן | הפרשי הצמדה | ריבית",
            "קבועה צמודה | 400,000.00 | 30,000.00 | 4.25%",
            "פריים | 200,000.00 | 0.00 | 5.5%",
            "סה\"כ | 600,000.00 | 30,000.00 |"
        ) { read ->
            assertEquals(listOf(430_000L, 200_000L), read.balances())
            assertEquals(63_000_000L, read.total)
            assertEquals(listOf(4_250, 5_500), read.loans.map { it.yearlyRate })
        }
    }

    @Test
    fun `other wording is understood, and never taken for a bank statement`() {
        val rows = arrayOf(
            "דוח פרטי משכנתא",
            "מסלול | יתרה לתשלום | שיעורי ריבית | גובה ההחזר החודשי | מועד התשלום האחרון",
            "קבועה לא צמודה | 400,000.00 | 4.25% | 2,500.00 | 10/11/2045",
            "פריים | 200,000.00 | 5.5% | 1,300.00 | 10/11/2045",
            "סה\"כ | 600,000.00 | | 3,800.00 |"
        )
        read(*rows) { read ->
            assertEquals(listOf(400_000L, 200_000L), read.balances())
            assertEquals(listOf(250_000L, 130_000L), read.loans.map { it.payment })
            assertEquals(LocalDate.of(2045, 11, 10), read.loans.first().lastDay)
        }
        val statement = StatementTable(rows.map { row -> row.split("|").map { it.trim() } })
        assertEquals(PaperKind.Loan, paperKindOf(statement))
    }

    @Test
    fun `loans the paper speaks of and that weren't read are counted`() {
        read("מספר מסלולים: 3", *summary) { assertEquals(1, it.missing) }
        read("מספר מסלולים: 2", *summary) { assertEquals(0, it.missing) }
        read(
            "דוח יתרות משכנתא",
            "מספר הלוואה: 11-222555",
            "אין נתונים להצגה",
            "מספר הלוואה | יתרה לסילוק | ריבית",
            "11-222333 | 400,000.00 | 4.25%",
            "11-222444 | 200,000.00 | 5.5%"
        ) { assertEquals(1, it.missing) }
    }

    /** As a yearly report begins: what each word in it means, in numbered notes. */
    private val notes = arrayOf(
        "להלן פירוט הדוח השנתי של ההלוואה לדיור לשנת 2026",
        "איך לקרוא את הדוח?",
        "בחלק הראשון מופיעים נתונים של כל ההלוואות (סעיפים א'-ו') | ·",
        "קרן - סכום ששולם על חשבון יתרת קרן ההלוואה במהלך השנה. | ·",
        "הפרשי קרן - סכום ששולם בגין עליית המדד או השער על הקרן. | ·",
        "ריבית - סה\"כ סכום ששולם על חשבון הריבית במהלך השנה. | ·",
        "ביטוח נכס - סה\"כ סכומי הפרמיה ששולמו עבור ביטוח הדירה. | ·",
        "ליום | נכון | הסכומים אינם כוללים | את התשלום האחרון | פיגורים משנים קודמות - סכום | ·",
        ".31.12.2026",
        "יתרה לסילוק מלא | אינה כוללת עמלות פירעון מוקדם ליום 31.12.2026. | ד.",
        "שיעור הריבית הנקוב בהלוואה. | ·"
    )

    @Test
    fun `pages of explanations change nothing`() {
        read(*notes, *notes, *summary, *notes) { read ->
            assertEquals(listOf(400_000L, 200_000L), read.balances())
            assertEquals(60_000_000L to 0, read.total to read.missing)
        }
        assertNull(readLoans(table(*notes)))
    }

    @Test
    fun `the report of a layout gets past the explanations to the tables`() {
        val paper = table(*List(20) { notes.toList() }.flatten().toTypedArray(), *summary)
        val layout = paper.describe().lines()
        assertTrue("מסלול | יתרה לסילוק | ריבית | תשלום חודשי" in layout)
        assertTrue("קבועה לא צמודה | 999,999.99 | 9.99% | 9,999.99" in layout)
        val rows = table("לוח סילוקין", titles, *schedule(300, 1000)).describe().lines()
        assertEquals(6, rows.size)
        assertEquals("(297 …)", rows.last())
    }
}
