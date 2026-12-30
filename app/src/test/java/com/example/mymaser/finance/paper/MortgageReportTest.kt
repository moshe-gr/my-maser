package com.example.mymaser.finance.paper

import com.example.mymaser.finance.statement.StatementTable
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale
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
            Locale.ROOT,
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

    private fun <T> List<T>.orders(): List<List<T>> =
        if (isEmpty()) listOf(this) else flatMap { one -> (this - one).orders().map { it + one } }

    private fun rowsOf(tables: List<Array<String>>) = tables.flatMap { it.toList() }.toTypedArray()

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
        // Its last letter is another one than in what's of several.
        read(
            "דוח יתרות משכנתא",
            "מספר הלוואה | יתרה לסילוק | ריבית",
            "11-222333 | 400,000.00 | 4.25%",
            "שולם בשנת 2026",
            "מספר הלוואה | קרן | הפרשי קרן | ריבית | הפרשי ריבית | סה\"כ",
            "11-222333 | 12,000.00 | 0.00 | 17,000.00 | 0.00 | 29,000.00"
        ) { read ->
            assertEquals(listOf(400_000L) to false, read.balances() to read.hasOtherBalances)
        }
        listOf("שולם בשנת 2026", "סך הכל שולם").forEach { heading ->
            val paper = table(
                "דוח יתרות משכנתא",
                heading,
                "מספר הלוואה | קרן | הפרשי קרן | ריבית | הפרשי ריבית | סה\"כ",
                "11-222333 | 12,000.00 | 0.00 | 17,000.00 | 0.00 | 29,000.00"
            )
            assertNull(heading, readLoans(paper))
        }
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
    fun `balances beside each other are held against those in rows`() {
        fun beside(fixed: String, prime: String, day: String) = arrayOf(
            "יתרות ליום $day",
            "מסלול | קבועה לא צמודה | פריים",
            "יתרה לסילוק | $fixed | $prime",
            "ריבית | 4.25% | 5.5%",
            "תשלום חודשי | 2,500.00 | 1,300.00"
        )
        val now = arrayOf("יתרות ליום 31/12/2026", *summary.drop(2).toTypedArray())
        val before = beside("420,000.00", "210,000.00", "31/12/2025")
        listOf(arrayOf(*now, *before), arrayOf(*before, *now)).forEach { rows ->
            read("דוח יתרות משכנתא", *rows) { read ->
                assertEquals(listOf(400_000L, 200_000L), read.balances())
                assertEquals(LocalDate.of(2026, 12, 31), read.day)
                assertTrue(read.hasOtherBalances)
                assertNull(read.total)
            }
        }
        // One in rows ends where they begin beside each other, also without a total.
        read("דוח יתרות משכנתא", *now.dropLast(1).toTypedArray(), *before) { read ->
            assertEquals(listOf(400_000L, 200_000L), read.balances())
            assertTrue(read.hasOtherBalances)
        }
        // The same ones printed both ways are no others.
        val same = beside("400,000.00", "200,000.00", "31/12/2026")
        read("דוח יתרות משכנתא", *now, *same) { read ->
            assertEquals(listOf(400_000L, 200_000L), read.balances())
            assertEquals(60_000_000L to false, read.total to read.hasOtherBalances)
        }
    }

    private val twoBeside = arrayOf(
        "מסלול | קבועה | פריים",
        "יתרה לסילוק | 400,000.00 | 200,000.00",
        "ריבית | 4.25% | 5.5%"
    )

    @Test
    fun `tables of tracks beside each other are all read, right under one another`() {
        val three = arrayOf(
            "מסלול | משתנה | קבועה צמודה | זכאות",
            "יתרה לסילוק | 100,000.00 | 90,000.00 | 80,000.00",
            "ריבית | 5% | 3% | 2%"
        )
        val narrow = three.map { it.substringBeforeLast(" |") }.toTypedArray()
        val inRows = arrayOf(
            "מסלול | יתרה לסילוק | ריבית",
            "משתנה | 100,000.00 | 5%",
            "קבועה צמודה | 90,000.00 | 3%"
        )
        val two = listOf(400_000L to 4_250, 200_000L to 5_500)
        val others = listOf(100_000L to 5_000, 90_000L to 3_000, 80_000L to 2_000)
        listOf(
            twoBeside + three to two + others,
            three + twoBeside to others + two,
            twoBeside + narrow to two + others.take(2),
            twoBeside + inRows to two + others.take(2),
            inRows + twoBeside to others.take(2) + two
        ).forEach { [tables, all] ->
            read("דוח יתרות משכנתא", *tables) { read ->
                assertEquals(all, read.balances().zip(read.loans.map { it.yearlyRate }))
                assertFalse(read.hasOtherBalances)
            }
        }
        val numbered = arrayOf(
            "מספר הלוואה | מסלול | יתרה לסילוק",
            "11-223333 | משתנה | 100,000.00",
            "11-224444 | זכאות | 80,000.00"
        )
        read("דוח יתרות משכנתא", *twoBeside, *numbered) { read ->
            assertEquals(listOf(400_000L, 200_000L, 100_000L, 80_000L), read.balances())
            assertEquals(listOf(null, null, "3333", "4444"), read.loans.map { it.lastDigits })
        }
    }

    @Test
    fun `another table of tracks beside each other may name them by another label`() {
        val rest = arrayOf("יתרה לסילוק | 100,000.00 | 80,000.00", "ריבית | 5% | 2%")
        val names = "משתנה | זכאות"
        val numbers = "מספר הלוואה | 11-223333 | 11-224444"
        val all = listOf(400_000L, 200_000L, 100_000L, 80_000L)
        listOf(
            arrayOf(*twoBeside, "שם מסלול | $names", *rest) to listOf(null, null, null, null),
            arrayOf(*twoBeside, numbers, "שם מסלול | $names", *rest) to
                listOf(null, null, "3333", "4444"),
            arrayOf(*twoBeside, numbers, *rest) to listOf(null, null, "3333", "4444"),
            arrayOf("מספר הלוואה | 11-221111 | 11-222222", *twoBeside, "מסלול | $names", *rest) to
                listOf("1111", "2222", null, null),
            arrayOf(
                *twoBeside,
                "שם מסלול | $names",
                "יתרת הלוואה | 100,000.00 | 80,000.00",
                "ריבית | 5% | 2%"
            ) to listOf(null, null, null, null)
        ).forEach { [tables, digits] ->
            read("דוח יתרות משכנתא", *tables) { read ->
                assertEquals(all, read.balances())
                assertEquals(listOf(4_250, 5_500, 5_000, 2_000), read.loans.map { it.yearlyRate })
                assertEquals(digits, read.loans.map { it.lastDigits })
                assertFalse(read.hasOtherBalances)
            }
        }
    }

    @Test
    fun `other loans by their numbers alone are told by what they owe`() {
        val byNumber = arrayOf(
            "מספר הלוואה | 11-223333 | 11-224444",
            "יתרת קרן | 100,000.00 | 80,000.00",
            "שיעור ריבית | 5% | 2%"
        )
        listOf(twoBeside + byNumber, byNumber + twoBeside).forEach { tables ->
            read("דוח יתרות משכנתא", *tables) { read ->
                assertEquals(
                    setOf(
                        Triple(400_000L, 4_250, null),
                        Triple(200_000L, 5_500, null),
                        Triple(100_000L, 5_000, "3333"),
                        Triple(80_000L, 2_000, "4444")
                    ),
                    read.balances().zip(read.loans) { balance, loan ->
                        Triple(balance, loan.yearlyRate, loan.lastDigits)
                    }.toSet()
                )
                assertEquals(4, read.loans.size)
                assertFalse(read.hasOtherBalances)
            }
        }
    }

    @Test
    fun `a total beside loans doesn't make the same ones others`() {
        val named = arrayOf(
            "מסלול | קבועה | פריים | סה\"כ",
            "יתרה לסילוק | 400,000.00 | 200,000.00 | 600,000.00",
            "ריבית | 4.25% | 5.5% |"
        )
        val byNumber = arrayOf(
            "מספר הלוואה | 11-221111 | 11-222222",
            "יתרת קרן | 390,000.00 | 195,000.00",
            "ריבית | 4.25% | 5.5%"
        )
        listOf(named + byNumber, byNumber + named).forEach { tables ->
            read("דוח יתרות משכנתא", *tables) { read ->
                assertEquals(listOf(400_000L, 200_000L), read.balances())
                assertEquals(listOf("1111", "2222"), read.loans.map { it.lastDigits })
                assertEquals(60_000_000L to false, read.total to read.hasOtherBalances)
            }
        }
    }

    @Test
    fun `loans of the same principal that owe something else are others`() {
        val principal = "יתרת קרן | 390,000.00 | 195,000.00"
        val named = arrayOf("מסלול | קבועה | פריים", principal, twoBeside[1], twoBeside[2])
        val numbers = "מספר הלוואה | 11-223333 | 11-224444"
        val all = listOf(400_000L, 200_000L, 600_000L, 400_000L)
        val byNumber = arrayOf(numbers, principal, "יתרה לסילוק | 600,000.00 | 400,000.00")
        read("דוח יתרות משכנתא", *named, *byNumber) { read ->
            assertEquals(all, read.balances())
            assertEquals(listOf(null, null, "3333", "4444"), read.loans.map { it.lastDigits })
        }
        // About as much isn't enough when their interest isn't the same.
        val others = arrayOf(numbers, "יתרת קרן | 380,000.00 | 190,000.00", "ריבית | 3% | 2%")
        read("דוח יתרות משכנתא", *twoBeside, *others) { read ->
            assertEquals(listOf(400_000L, 200_000L, 380_000L, 190_000L), read.balances())
        }
    }

    @Test
    fun `what an index added to the principal counts wherever it's printed`() {
        val principal = "יתרת קרן | 400,000.00 | 200,000.00"
        val added = "הפרשי הצמדה | 30,000.00 | 0.00"
        val named = arrayOf("מסלול | קבועה צמודה | פריים", principal)
        val byNumber = arrayOf("מספר הלוואה | 11-221111 | 11-222222", principal)
        val rates = "ריבית | 4.25% | 5.5%"
        listOf(
            arrayOf(*named, added, rates, *byNumber, rates),
            arrayOf(*byNumber, rates, *named, added, rates),
            arrayOf(*named, rates, *byNumber, added, rates),
            arrayOf(*byNumber, added, rates, *named, rates)
        ).forEach { tables ->
            read("דוח יתרות משכנתא", *tables) { read ->
                assertEquals(listOf(430_000L, 200_000L), read.balances())
                assertEquals(listOf("1111", "2222"), read.loans.map { it.lastDigits })
                assertFalse(read.hasOtherBalances)
            }
        }
    }

    @Test
    fun `beside a balance of all that's owed, the principal alone isn't it`() {
        val principal = "יתרת קרן | 400,000.00 | 200,000.00"
        val all = "יתרה | 430,000.00 | 200,000.00"
        val rates = "ריבית | 4.25% | 5.5%"
        val byName = "מסלול | קבועה צמודה | פריים"
        val byNumber = "מספר הלוואה | 11-221111 | 11-222222"
        listOf(
            arrayOf(byName, all, rates, byNumber, principal, rates),
            arrayOf(byName, principal, rates, byNumber, all, rates),
            arrayOf(byName, principal, all, rates),
            arrayOf(
                "מסלול | יתרת קרן | יתרה | ריבית",
                "קבועה צמודה | 400,000.00 | 430,000.00 | 4.25%",
                "פריים | 200,000.00 | 200,000.00 | 5.5%"
            )
        ).forEach { tables ->
            read("דוח יתרות משכנתא", *tables) { read ->
                assertEquals(listOf(430_000L, 200_000L), read.balances())
                assertFalse(read.hasOtherBalances)
            }
        }

        fun list(balance: String) = arrayOf(
            "דוח יתרות משכנתא",
            "יתרה | $balance",
            "יתרת קרן | 400,000.00",
            "שיעור ריבית | 4%"
        )
        read(*list("430,000.00")) { assertEquals(listOf(430_000L), it.balances()) }
        // It may be of the account that the loan is paid from.
        read(*list("5,000.00")) { assertEquals(listOf(400_000L), it.balances()) }
    }

    @Test
    fun `what an index added keeps the sign of its own table`() {
        val byName = arrayOf("מסלול | קבועה צמודה | פריים", "ריבית | 4.25% | 5.5%")
        val byNumber = arrayOf("מספר הלוואה | 11-221111 | 11-222222", "ריבית | 4.25% | 5.5%")
        val plus = "יתרת קרן | 400,000.00 | 200,000.00"
        val minus = "יתרת קרן | -400,000.00 | -200,000.00"
        listOf(
            arrayOf(*byName, minus, *byNumber, plus, "הפרשי הצמדה | 30,000.00 | 0.00"),
            arrayOf(*byName, plus, "הפרשי הצמדה | 30,000.00 | 0.00", *byNumber, minus),
            arrayOf(*byName, plus, *byNumber, minus, "הפרשי הצמדה | -30,000.00 | 0.00"),
            arrayOf(*byName, minus, "הפרשי הצמדה | -30,000.00 | 0.00", *byNumber, plus)
        ).forEach { tables ->
            read("דוח יתרות משכנתא", *tables) { read ->
                assertEquals(listOf(430_000L, 200_000L), read.balances())
                assertFalse(read.hasOtherBalances)
            }
        }
        // For a balance that can't be read, the others of its table tell.
        val unread = "יתרת קרן | -4?0,000.00 | -200,000.00"
        val added = "הפרשי הצמדה | -30,000.00 | 0.00"
        listOf(
            arrayOf(*byName, minus, *byNumber, unread, added),
            arrayOf(*byName, plus, *byNumber, unread, added),
            arrayOf(*byNumber, unread, added, *byName, plus)
        ).forEach { tables ->
            val read = readLoans(table("דוח יתרות משכנתא", *tables))!!
            assertEquals(listOf(430_000L, 200_000L), read.balances())
        }

        // Nothing doesn't tell, and then only a plus is surely owed too.
        fun besideNothing(vararg more: String) = readLoans(
            table(
                "דוח יתרות משכנתא",
                *byName,
                "יתרת קרן | 400,000.00 | 0.00",
                *byNumber,
                "יתרת קרן | 4?0,000.00 | 0.00",
                *more
            )
        )!!.balances()
        assertEquals(listOf(null, 0L), besideNothing(added))
        assertEquals(listOf(430_000L, 0L), besideNothing("הפרשי הצמדה | 30,000.00 | 0.00"))
        // A total does too.
        listOf(
            arrayOf(added, "סה\"כ | -430,000.00 | 0.00") to 430_000L,
            arrayOf(added, "סה\"כ | 370,000.00 | 0.00") to 370_000L,
            arrayOf("עמלת פירעון מוקדם | -500.00 | 0.00", "סה\"כ | -400,500.00 | 0.00") to 400_500L,
            arrayOf("עמלת פירעון מוקדם | -500.00 | 0.00", "סה\"כ | 399,500.00 | 0.00") to 399_500L
        ).forEach { [more, owed] ->
            assertEquals(listOf(owed, 0L), besideNothing(*more))
        }
    }

    @Test
    fun `a balance that can't be read doesn't make loans of other rates the same`() {
        fun byNumber(rate: String) = arrayOf(
            "מספר הלוואה | 11-221111 | 11-222222",
            "יתרה לסילוק | 400,000.00 | 2??,000.00",
            "ריבית | 4.25% | $rate"
        )
        val others = readLoans(table("דוח יתרות משכנתא", *twoBeside, *byNumber("2%")))!!
        assertEquals(listOf(400_000L, 200_000L, 400_000L, null), others.balances())
        assertEquals(listOf(4_250, 5_500, 4_250, 2_000), others.loans.map { it.yearlyRate })
        val same = readLoans(table("דוח יתרות משכנתא", *twoBeside, *byNumber("5.5%")))!!
        assertEquals(listOf(400_000L, 200_000L), same.balances())
        assertEquals(listOf("1111", "2222"), same.loans.map { it.lastDigits })
    }

    @Test
    fun `two lines under another table are one too`() {
        val more = arrayOf("מסלול | משתנה | זכאות", "יתרה לסילוק | 100,000.00 | 80,000.00")
        read("דוח יתרות משכנתא", *twoBeside, *more) { read ->
            assertEquals(listOf(400_000L, 200_000L, 100_000L, 80_000L), read.balances())
            assertFalse(read.hasOtherBalances)
        }
    }

    @Test
    fun `loans with their numbers and what they owe once more aren't others`() {
        val names = "מסלול | קבועה | פריים"
        val numbers = "מספר הלוואה | 11-221111 | 11-222222"
        val principal = "יתרת קרן | 390,000.00 | 195,000.00"
        val owed = "יתרה לסילוק | 400,000.00 | 200,000.00"
        val rates = "ריבית | 4.25% | 5.5%"
        listOf(
            arrayOf(names, principal, numbers, owed, rates),
            arrayOf(names, principal, rates, numbers, owed, rates),
            arrayOf(numbers, owed, rates, names, principal, rates),
            arrayOf(names, owed, rates, numbers, owed, rates)
        ).forEach { table ->
            read("דוח יתרות משכנתא", *table) { read ->
                assertEquals(listOf(400_000L, 200_000L), read.balances())
                assertEquals(listOf("1111", "2222"), read.loans.map { it.lastDigits })
                assertEquals(listOf(4_250, 5_500), read.loans.map { it.yearlyRate })
                assertFalse(read.hasOtherBalances)
            }
        }
    }

    @Test
    fun `tracks beside each other go on under their names on the next page`() {
        val more = arrayOf("מסלול | קבועה | פריים", "תשלום חודשי | 2,500.00 | 1,300.00")
        read("דוח יתרות משכנתא", *twoBeside, *more) { read ->
            assertEquals(listOf(400_000L, 200_000L), read.balances())
            assertEquals(listOf(250_000L, 130_000L), read.loans.map { it.payment })
            assertFalse(read.hasOtherBalances)
        }
    }

    @Test
    fun `tracks beside each other have the number of the loan that's over them`() {
        val second = arrayOf(
            "מסלול | קבועה | פריים",
            "יתרה לסילוק | 300,000.00 | 100,000.00",
            "ריבית | 4.25% | 5.5%"
        )
        // In a cell with its label, or in the one beside it.
        listOf(":", " |").forEach { by ->
            read(
                "דוח יתרות משכנתא",
                "מספר הלוואה$by 11-221111",
                *twoBeside,
                "מספר הלוואה$by 11-222222",
                *second
            ) { read ->
                assertEquals(listOf(400_000L, 200_000L, 300_000L, 100_000L), read.balances())
                assertEquals(
                    listOf("1111", "1111", "2222", "2222"),
                    read.loans.map { it.lastDigits }
                )
                assertEquals(false to 0, read.hasOtherBalances to read.missing)
            }
        }
        // Without numbers they may be the same ones, and that's said.
        read("דוח יתרות משכנתא", *twoBeside, *second) { read ->
            assertEquals(listOf(400_000L, 200_000L), read.balances())
            assertTrue(read.hasOtherBalances)
        }
    }

    @Test
    fun `a track that's also there by another name is said to have other balances`() {
        val again = arrayOf(
            "מסלול | קל\"צ | פריים",
            "יתרה לסילוק | 400,000.00 | 200,000.00",
            "ריבית | 4.25% | 5.5%"
        )
        read(*summary, *again) { read ->
            assertEquals(listOf(400_000L, 200_000L, 400_000L), read.balances())
            assertTrue(read.hasOtherBalances)
            assertNull(read.total)
        }
        // A total of all of them tells that they're two.
        read(*summary, *again, "סה\"כ | 1,000,000.00") { read ->
            assertEquals(100_000_000L to false, read.total to read.hasOtherBalances)
        }
    }

    @Test
    fun `two loans of one name and balance aren't both taken for one before them`() {
        val titles = "מסלול | יתרה לסילוק | ריבית"
        read(
            "דוח יתרות משכנתא",
            titles,
            "פריים | 200,000.00 |",
            "קבועה | 400,000.00 | 4.25%",
            "יתרות ליום 31/12/2026",
            titles,
            "פריים | 200,000.00 | 4%",
            "פריים | 200,000.00 | 5%"
        ) { read ->
            assertEquals(
                listOf(200_000L to null, 400_000L to 4_250, 200_000L to 4_000, 200_000L to 5_000),
                read.balances().zip(read.loans.map { it.yearlyRate })
            )
            assertTrue(read.hasOtherBalances)
        }
        // With its rate the first is told from the other, so there are two and nothing is at odds.
        read(
            "דוח יתרות משכנתא",
            titles,
            "פריים | 200,000.00 | 4%",
            "קבועה | 400,000.00 | 4.25%",
            "יתרות ליום 31/12/2026",
            titles,
            "פריים | 200,000.00 | 4%",
            "פריים | 200,000.00 | 5%"
        ) { read ->
            assertEquals(
                listOf(200_000L to 4_000, 400_000L to 4_250, 200_000L to 5_000),
                read.balances().zip(read.loans.map { it.yearlyRate })
            )
            assertFalse(read.hasOtherBalances)
        }
    }

    @Test
    fun `two numbered loans aren't both taken for one that has no number`() {
        read(
            "דוח יתרות משכנתא",
            "מסלול | יתרה לסילוק | ריבית",
            "קבועה | 100,000.00 | 4%",
            "יתרות ליום 31/12/2026",
            "מספר הלוואה | מסלול | יתרה לסילוק | ריבית",
            "11-221111 | קבועה | 100,000.00 | 4%",
            "11-222222 | קבועה | 100,000.00 | 4%"
        ) { read ->
            assertEquals(listOf(null, "1111", "2222"), read.loans.map { it.lastDigits })
            assertEquals(List(3) { 100_000L }, read.balances())
            assertTrue(read.hasOtherBalances)
            assertNull(read.total)
        }
    }

    @Test
    fun `details at another rate are another track's`() {
        fun report(rate: String) = arrayOf(
            "דוח יתרות משכנתא",
            "מסלול | יתרה לסילוק | ריבית",
            "קבועה | 100,000.00 | 4%",
            "פריים | 200,000.00 | 5.5%",
            "פרטים",
            "מסלול | סכום מקורי | מועד תשלום אחרון | ריבית",
            "קבועה | 150,000.00 | 10/11/2045 | $rate",
            "פריים | 250,000.00 | 10/11/2040 | 5.5%"
        )
        read(*report("4%")) { read ->
            assertEquals(listOf(15_000_000L, 25_000_000L), read.loans.map { it.borrowed })
            assertEquals(0, read.missing)
        }
        read(*report("5%")) { read ->
            assertEquals(listOf(null, 25_000_000L), read.loans.map { it.borrowed })
            assertNull(read.loans.first().lastDay)
            assertEquals(1, read.missing)
        }
    }

    /** What's owed on two tracks, which doesn't say their interest. */
    private val owedWithoutRates = arrayOf(
        "יתרות ליום 31/12/2026",
        "מסלול | יתרה לסילוק | תשלום חודשי",
        "פריים | 200,000.00 | 1,300.00",
        "קבועה | 400,000.00 | 2,500.00"
    )

    private fun detailsOf(day: String?, rate: String, last: String) = arrayOf(
        listOfNotNull("פרטי המסלולים", day).joinToString(" ליום "),
        "מסלול | סכום מקורי | מועד תשלום אחרון | ריבית",
        "פריים | 250,000.00 | $last | $rate",
        "קבועה | 500,000.00 | 10/11/2045 | 4.25%"
    )

    @Test
    fun `a rate that's of another day doesn't keep away the details of this one`() {
        val older = detailsOf("31/12/2025", "4%", "10/11/2039")
        val newer = detailsOf("31/12/2026", "5%", "10/11/2040")
        listOf(older + newer, newer + older).forEach { both ->
            read("דוח משכנתא", *owedWithoutRates, *both) { read ->
                assertEquals(listOf(200_000L, 400_000L), read.balances())
                assertEquals(listOf(5_000, 4_250), read.loans.map { it.yearlyRate })
                assertEquals(LocalDate.of(2040, 11, 10), read.loans.first().lastDay)
                assertEquals(0, read.missing)
            }
        }
        // Two rates of one day are still those of two tracks.
        val other = detailsOf("31/12/2025", "3%", "10/11/2035")
        read("דוח משכנתא", *owedWithoutRates, *older, *other) { read ->
            assertEquals(listOf(4_000, 4_250), read.loans.map { it.yearlyRate })
            assertEquals(LocalDate.of(2039, 11, 10), read.loans.first().lastDay)
            assertEquals(1, read.missing)
        }
    }

    @Test
    fun `a rate out of older balances doesn't keep away the details of the newer`() {
        read(
            "דוח משכנתא",
            "יתרות ליום 31/12/2025",
            "מסלול | יתרה לסילוק | ריבית",
            "פריים | 210,000.00 | 4%",
            "קבועה | 410,000.00 | 4.25%",
            *owedWithoutRates,
            *detailsOf("31/12/2026", "5%", "10/11/2040")
        ) { read ->
            assertEquals(listOf(200_000L, 400_000L), read.balances())
            assertEquals(listOf(5_000, 4_250), read.loans.map { it.yearlyRate })
            assertEquals(LocalDate.of(2040, 11, 10), read.loans.first().lastDay)
            assertEquals(0, read.missing)
        }
    }

    private fun owedOn(day: String?, prime: String, fixed: String) = arrayOf(
        listOfNotNull("יתרות", day).joinToString(" ליום "),
        "מסלול | יתרה לסילוק | ריבית",
        "פריים | $prime",
        "קבועה | $fixed | 4.25%"
    )

    @Test
    fun `a table without a day tells how it is now, in any order`() {
        val older = owedOn("31/12/2025", "210,000.00 | 4%", "410,000.00")
        val newer = owedOn("31/12/2026", "200,000.00 | 5%", "400,000.00")
        val undated = owedOn(null, "200,000.00 | 5%", "400,000.00")
        val details = detailsOf(null, "5%", "10/11/2040")

        fun check(read: ReadLoans) {
            assertEquals(listOf(200_000L, 400_000L), read.balances())
            assertEquals(listOf(5_000, 4_250), read.loans.map { it.yearlyRate })
            assertEquals(LocalDate.of(2026, 12, 31), read.day)
            assertTrue(read.hasOtherBalances)
        }
        listOf(older, newer, undated).orders().forEach { tables ->
            read("דוח משכנתא", *rowsOf(tables), check = ::check)
        }
        listOf(listOf(older, newer, details), listOf(older, newer, undated, details))
            .flatMap { it.orders() }.forEach { tables ->
                read("דוח משכנתא", *rowsOf(tables)) { read ->
                    check(read)
                    assertEquals(listOf(25_000_000L, 50_000_000L), read.loans.map { it.borrowed })
                    assertEquals(LocalDate.of(2040, 11, 10), read.loans.first().lastDay)
                    assertEquals(0, read.missing)
                }
            }
        // At another rate than that day's they're still another track's.
        read("דוח משכנתא", *newer, *detailsOf(null, "4%", "10/11/2040")) { read ->
            assertNull(read.loans.first().borrowed)
            assertEquals(1, read.missing)
        }
    }

    @Test
    fun `details without a day go before older ones, in any order`() {
        val tables = listOf(
            owedWithoutRates,
            detailsOf(null, "5%", "10/11/2040"),
            detailsOf("31/12/2025", "4%", "10/11/2039")
        )
        tables.orders().forEach { rows ->
            read("דוח משכנתא", *rowsOf(rows)) { read ->
                assertEquals(listOf(5_000, 4_250), read.loans.map { it.yearlyRate })
                assertEquals(LocalDate.of(2040, 11, 10), read.loans.first().lastDay)
                assertEquals(0, read.missing)
            }
        }
    }

    @Test
    fun `balances without a day are of the only day there is`() {
        val prime =
            arrayOf("יתרות", "מסלול | יתרה לסילוק | ריבית", "פריים | 200,000.00 | 5%")
        val fixed = arrayOf(
            "יתרות ליום 31/12/2026",
            "מסלול | יתרה לסילוק | ריבית",
            "קבועה | 400,000.00 | 4.25%"
        )
        val details = detailsOf("31/12/2025", "4%", "10/11/2039")
        listOf(prime, fixed, details).orders().forEach { tables ->
            read("דוח משכנתא", *rowsOf(tables)) { read ->
                val borrowed = read.loans.associate { it.name to it.borrowed }
                assertEquals(mapOf("פריים" to 25_000_000L, "קבועה" to 50_000_000L), borrowed)
                assertEquals(0, read.missing)
            }
        }
    }

    @Test
    fun `a balance that can't be read isn't taken from an older table`() {
        val tables = listOf(
            owedOn("31/12/2026", "2?0,000.00 | 5%", "400,000.00"),
            owedOn("31/12/2025", "210,000.00 | 5%", "410,000.00")
        )
        tables.orders().forEach { [one, other] ->
            val read = readLoans(pictured("דוח משכנתא", *one, *other))!!
            assertEquals(listOf(null, 400_000L), read.balances())
            assertTrue(read.hasOtherBalances)
        }
    }

    @Test
    fun `newer details don't change the interest of the day of the balances`() {
        val tables = listOf(
            owedOn("31/12/2026", "200,000.00 | 5%", "400,000.00"),
            detailsOf("31/03/2027", "6%", "10/11/2040")
        )
        tables.orders().forEach { [one, other] ->
            read("דוח משכנתא", *one, *other) { read ->
                assertEquals(listOf(5_000, 4_250), read.loans.map { it.yearlyRate })
                assertEquals(listOf(25_000_000L, 50_000_000L), read.loans.map { it.borrowed })
            }
        }
    }

    @Test
    fun `what the newest balances don't say is told by the newest that do, in any order`() {
        fun owed(day: String, prime: String, fixed: String) = arrayOf(
            "יתרות ליום $day",
            "מסלול | יתרה לסילוק | ריבית | תשלום חודשי",
            "פריים | $prime",
            "קבועה | $fixed"
        )
        val oldest =
            owed("31/12/2024", "220,000.00 | 4% | 1,200.00", "420,000.00 | 4.25% | 2,500.00")
        val older =
            owed("31/12/2025", "210,000.00 | 5% | 1,300.00", "410,000.00 | 4.25% | 2,500.00")
        val newest = owed("31/12/2026", "200,000.00 | |", "400,000.00 | 4.25% | 2,500.00")
        listOf(
            newest + oldest + older,
            newest + older + oldest,
            older + newest + oldest,
            older + oldest + newest,
            oldest + newest + older,
            oldest + older + newest
        ).forEach { tables ->
            read("דוח משכנתא", *tables) { read ->
                assertEquals(listOf(200_000L, 400_000L), read.balances())
                assertEquals(listOf(5_000, 4_250), read.loans.map { it.yearlyRate })
                assertEquals(listOf(130_000L, 250_000L), read.loans.map { it.payment })
                assertEquals(LocalDate.of(2026, 12, 31), read.day)
            }
        }
    }

    @Test
    fun `no total makes balances of two days into two loans`() {
        fun owed(day: String, amount: String) = arrayOf(
            "יתרות ליום $day",
            "מסלול | יתרה לסילוק | ריבית",
            "קבועה | $amount | 4%"
        )
        read(
            "דוח משכנתא",
            *owed("31/12/2026", "200,000.00"),
            *owed("31/12/2025", "400,000.00"),
            "סה\"כ | 600,000.00"
        ) { read ->
            assertEquals(listOf(200_000L), read.balances())
            assertTrue(read.hasOtherBalances)
            assertNull(read.total)
        }
    }

    @Test
    fun `of several schedules only those that are linked are said to be`() {
        read(
            "לוחות סילוקין למשכנתא",
            "שם המסלול: קבועה צמודה",
            titles,
            *schedule(24, 1000),
            "שם המסלול: קבועה לא צמודה",
            titles,
            *schedule(36, 500)
        ) { read ->
            assertEquals(listOf(24, 36), read.loans.map { it.schedule?.payments?.size })
            assertEquals(listOf(true, false), read.loans.map { it.isLinked })
        }
    }

    @Test
    fun `a schedule is linked by what an index added to its payments`() {
        val columns = "תאריך | תשלום | קרן | ריבית | הצמדה | יתרה"
        val linked = arrayOf(
            "מספר הלוואה: 11-222333",
            columns,
            "10/01/2027 | 112.00 | 100.00 | 10.00 | 2.00 | 905.00",
            "10/02/2027 | 112.00 | 100.00 | 9.00 | 3.00 | 810.00",
            "10/03/2027 | 112.00 | 100.00 | 8.00 | 4.00 | 715.00"
        )
        val other = arrayOf(
            "מספר הלוואה: 11-222444",
            columns,
            "10/01/2027 | 110.00 | 100.00 | 10.00 | 0.00 | 900.00",
            "10/02/2027 | 109.00 | 100.00 | 9.00 | 0.00 | 800.00",
            "10/03/2027 | 108.00 | 100.00 | 8.00 | 0.00 | 700.00"
        )
        val balances = arrayOf(
            "דוח יתרות משכנתא",
            "מספר הלוואה | יתרה לסילוק | ריבית",
            "11-222333 | 1,005.00 | 4%",
            "11-222444 | 1,000.00 | 5%"
        )

        fun check(vararg rows: String, payments: List<Int?>, isLinked: List<Boolean>) =
            read(*rows) { read ->
                assertEquals(payments, read.loans.map { it.schedule?.payments?.size })
                assertEquals(isLinked, read.loans.map { it.isLinked })
            }
        val both = linked + other
        check(
            "לוחות סילוקין למשכנתא",
            *both,
            payments = listOf(3, 3),
            isLinked = listOf(true, false)
        )
        check(
            *balances,
            "לוחות סילוקין",
            *both,
            payments = listOf(3, 3),
            isLinked = listOf(true, false)
        )
        // One alone, by its column or by its heading.
        check(
            *balances,
            "לוח סילוקין",
            *linked,
            payments = listOf(3, null),
            isLinked = listOf(true, false)
        )
        check(
            *balances,
            "לוח סילוקין",
            *other,
            payments = listOf(null, 3),
            isLinked = listOf(false, false)
        )
        check(
            *balances,
            "לוח סילוקין להלוואה צמודה",
            *other,
            payments = listOf(null, 3),
            isLinked = listOf(false, true)
        )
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

    @Test
    fun `tracks after a subtotal are read too, up to the total of all`() {
        val tables = arrayOf(
            "דוח יתרות משכנתא",
            "מסלול | יתרה לסילוק | ריבית",
            "קבועה לא צמודה | 400,000.00 | 4.25%",
            "סה\"כ הלוואה 1 | 400,000.00 |",
            "פריים | 150,000.00 | 5.5%",
            "משתנה | 50,000.00 | 5%",
            "סה\"כ הלוואה 2 | 200,000.00 |"
        )
        read(*tables, "סה\"כ | 600,000.00 |") { read ->
            assertEquals(listOf(400_000L, 150_000L, 50_000L), read.balances())
            assertEquals(listOf(4_250, 5_500, 5_000), read.loans.map { it.yearlyRate })
            assertEquals(60_000_000L, read.total)
            assertFalse(read.hasOtherBalances)
        }
        // The totals of its parts come to all of them too.
        read(*tables) { assertEquals(60_000_000L, it.total) }
        // One that isn't what they come to is still shown.
        read(*tables, "סה\"כ | 700,000.00 |") { assertEquals(70_000_000L, it.total) }
        // Each part may have a heading of its own, and a page ends in between.
        read(
            *tables.take(4).toTypedArray(),
            "עמוד 1 מתוך 2",
            "הלוואה 2",
            *tables.drop(4)
                .toTypedArray()
        ) { read ->
            assertEquals(listOf(400_000L, 150_000L, 50_000L), read.balances())
            assertEquals(60_000_000L, read.total)
        }
    }

    @Test
    fun `a total before the last track says nothing of all of them`() {
        read(
            "דוח יתרות משכנתא",
            "מסלול | יתרה לסילוק | ריבית",
            "קבועה לא צמודה | 400,000.00 | 4.25%",
            "סה\"כ | 400,000.00 |",
            "פריים | 200,000.00 | 5.5%"
        ) { read ->
            assertEquals(listOf(400_000L, 200_000L), read.balances())
            assertNull(read.total)
        }
    }

    @Test
    fun `what's under the total and is no track isn't a loan`() {
        read(
            *summary,
            "עמלת פירעון מוקדם | 1,200.00 | |",
            "ליום הדוח | 30/11/2026",
            "שער הדולר | 3.65",
            "המדד הידוע | 105.20 | 0.3% |"
        ) { read ->
            assertEquals(listOf(400_000L, 200_000L), read.balances())
            assertEquals(60_000_000L, read.total)
        }
        // A fee may be added after the tracks, and then the total isn't of them alone.
        read(
            "דוח יתרות משכנתא",
            "מסלול | יתרה לסילוק | ריבית",
            "קבועה לא צמודה | 400,000.00 | 4.25%",
            "פריים | 200,000.00 | 5.5%",
            "סה\"כ | 600,000.00 |",
            "עמלת פירעון מוקדם | 1,200.00 |",
            "סה\"כ לסילוק | 601,200.00 |"
        ) { read ->
            assertEquals(listOf(400_000L, 200_000L), read.balances())
            assertEquals(60_000_000L, read.total)
        }
    }

    @Test
    fun `loans under the same titles are each told by what's over them`() {
        val titles = "מסלול | יתרה לסילוק | ריבית"
        val loans = arrayOf(
            "דוח יתרות משכנתא",
            "מספר הלוואה: 11-222333",
            titles,
            "קבועה | 400,000.00 | 4.25%",
            "פריים | 200,000.00 | 5.5%",
            "סה\"כ | 600,000.00 |",
            "מספר הלוואה: 11-222444",
            "קבועה | 100,000.00 | 4.25%",
            "פריים | 50,000.00 | 5.5%",
            "סה\"כ | 150,000.00 |"
        )
        listOf(loans, loans + "סה\"כ כולל | 750,000.00 |").forEach { rows ->
            read(*rows) { read ->
                assertEquals(listOf(400_000L, 200_000L, 100_000L, 50_000L), read.balances())
                assertEquals(
                    listOf("2333", "2333", "2444", "2444"),
                    read.loans.map { it.lastDigits }
                )
                assertEquals(75_000_000L, read.total)
                assertFalse(read.hasOtherBalances)
            }
        }
        // Another day is no other loan.
        read(
            "דוח משכנתא",
            "יתרות ליום 31/12/2026",
            titles,
            "קבועה | 400,000.00 | 4.25%",
            "סה\"כ | 400,000.00 |",
            "יתרות ליום 31/12/2025",
            "קבועה | 420,000.00 | 4.25%",
            "סה\"כ | 420,000.00 |"
        ) { read ->
            assertEquals(listOf(400_000L), read.balances())
            assertTrue(read.hasOtherBalances)
            assertNull(read.total)
        }
    }

    @Test
    fun `a row that isn't surely a track is told by the total after it`() {
        read(
            "דוח יתרות משכנתא",
            "מסלול | יתרה לסילוק | ריבית",
            "קבועה | 400,000.00 | 4.25%",
            "סה\"כ | 400,000.00 |",
            "מענק מותנה | 200,000.00 |",
            "סה\"כ | 600,000.00 |"
        ) { read ->
            assertEquals(listOf(400_000L), read.balances())
            assertEquals(60_000_000L, read.total)
        }
        // What was paid isn't owed, though it's under the same titles.
        read(
            *summary,
            "ששולם בשנת 2026",
            "קבועה לא צמודה | 12,000.00 | 4.25% | 1,000.00",
            "סה\"כ | 12,000.00 | | 1,000.00"
        ) { read ->
            assertEquals(listOf(400_000L, 200_000L), read.balances())
            assertEquals(60_000_000L, read.total)
        }
    }

    /** What was owed of [tracks] on [day], by their names alone. */
    private fun owedOn(day: String, vararg tracks: String, total: String) = arrayOf(
        "יתרות ליום $day",
        "מסלול | יתרה לסילוק | ריבית",
        *tracks,
        "סה\"כ | $total |"
    )

    @Test
    fun `tracks without numbers in tables of two days are the same ones`() {
        val now = owedOn(
            "31/12/2026",
            "קבועה לא צמודה | 400,000.00 | 4.25%",
            "פריים | 200,000.00 | 5.5%",
            total = "600,000.00"
        )
        val before = owedOn(
            "31/12/2025",
            "קבועה לא צמודה | 420,000.00 | 4.25%",
            "פריים | 210,000.00 | 6%",
            total = "630,000.00"
        )
        // The newer one counts, wherever it is.
        listOf(now + before, before + now).forEach { tables ->
            read("דוח משכנתא", *tables) { read ->
                assertEquals(listOf(400_000L, 200_000L), read.balances())
                assertEquals(listOf(4_250, 5_500), read.loans.map { it.yearlyRate })
                assertEquals(LocalDate.of(2026, 12, 31), read.day)
                assertTrue(read.hasOtherBalances)
                assertNull(read.total)
            }
        }

        // Without days, and without totals.
        fun rows(vararg amounts: String) = arrayOf(
            "מסלול | יתרה לסילוק | ריבית",
            "קבועה לא צמודה | ${amounts[0]} | 4.25%",
            "פריים | ${amounts[1]} | 5.5%"
        )
        read(
            "דוח משכנתא",
            *rows("400,000.00", "200,000.00"),
            *rows("420,000.00", "210,000.00")
        ) { read ->
            assertEquals(listOf(400_000L, 200_000L), read.balances())
            assertTrue(read.hasOtherBalances)
            assertNull(read.total)
        }
        // The same amounts are only printed once more.
        read("דוח משכנתא", *now, *now) { read ->
            assertEquals(listOf(400_000L, 200_000L), read.balances())
            assertFalse(read.hasOtherBalances)
        }
    }

    @Test
    fun `two loans with tracks of the same names add up only when it's sure`() {
        fun loan(number: Int, fixed: String, prime: String, total: String) = arrayOf(
            "הלוואה $number",
            "מסלול | יתרה לסילוק | ריבית",
            "קבועה | $fixed | 4.25%",
            "פריים | $prime | 5.5%",
            "סה\"כ הלוואה $number | $total |"
        )
        val first = loan(1, "400,000.00", "200,000.00", "600,000.00")
        val second = loan(2, "100,000.00", "50,000.00", "150,000.00")
        // Only what all of it comes to tells that they're two.
        read("דוח משכנתא", *first, *second, "סך הכל | 750,000.00 |") { read ->
            assertEquals(listOf(400_000L, 200_000L, 100_000L, 50_000L), read.balances())
            assertEquals(75_000_000L, read.total)
            assertFalse(read.hasOtherBalances)
        }
        read("דוח משכנתא", *first, *second) { read ->
            assertTrue(read.hasOtherBalances)
            assertNull(read.total)
        }
        // At another rate, or with only some of the names, it's surely not all the same.
        val other = arrayOf(
            "הלוואה 2",
            "מסלול | יתרה לסילוק | ריבית",
            "פריים | 50,000.00 | 5.9%",
            "סה\"כ הלוואה 2 | 50,000.00 |"
        )
        read("דוח משכנתא", *first, *other) { read ->
            assertEquals(listOf(400_000L, 200_000L, 50_000L), read.balances())
            assertTrue(read.hasOtherBalances)
            assertNull(read.total)
        }
    }

    @Test
    fun `what an index took off isn't owed`() {
        read(
            "דוח יתרות משכנתא",
            "מסלול | יתרת קרן | הפרשי הצמדה | ריבית | סה\"כ",
            "קבועה צמודה | 400,000.00 | -1,200.00 | 4.25% | 398,800.00",
            "סה\"כ | 400,000.00 | -1,200.00 | | 398,800.00"
        ) { read ->
            assertEquals(listOf(398_800L), read.balances())
            assertEquals(39_880_000L, read.total)
        }
        // Without what the row comes to, and with every debt printed as a minus.
        read(
            "דוח יתרות משכנתא",
            "מסלול | יתרת קרן | הפרשי הצמדה | ריבית",
            "קבועה צמודה | 100,000.00 | -350.00 | 3%",
            "סה\"כ | 100,000.00 | -350.00 |"
        ) { read ->
            assertEquals(listOf(99_650L), read.balances())
            assertEquals(9_965_000L, read.total)
        }
        read(
            "דוח יתרות משכנתא",
            "מסלול | יתרת קרן | הפרשי הצמדה | ריבית",
            "קבועה צמודה | -100,000.00 | 350.00 | 3%",
            "קבועה צמודה 2 | -100,000.00 | -500.00 | 3%"
        ) { assertEquals(listOf(99_650L, 100_500L), it.balances()) }
        read(
            "דוח שנתי למשכנתא",
            "יתרות ליום 31/12/2026",
            "מספר הלוואה | קרן | הפרשי קרן | ריבית | הפרשי ריבית | סה\"כ",
            "11-222333 | 400,000.00 | -1,200.00 | 12.50 | 0.00 | 398,812.50",
            "11-222444 | 200,000.00 | 0.00 | 9.00 | 0.00 | 200,009.00"
        ) { read ->
            assertEquals(listOf(39_881_250L, 20_000_900L), read.loans.map { it.balance })
        }
    }

    @Test
    fun `what an index added is owed too, also beside each other and by labels`() {
        read(
            "דוח יתרות משכנתא",
            "מסלול | קבועה צמודה | פריים | סה\"כ",
            "יתרת קרן | 400,000.00 | 200,000.00 | 600,000.00",
            "הפרשי הצמדה | 30,000.00 | 0.00 | 30,000.00",
            "ריבית | 4.25% | 5.5% |"
        ) { read ->
            assertEquals(listOf(430_000L, 200_000L), read.balances())
            assertEquals(63_000_000L, read.total)
        }
        read(
            "דוח יתרות משכנתא",
            "יתרת קרן | 100,000.00",
            "הפרשי הצמדה | 3,000.00",
            "שיעור ריבית | 4%"
        ) { assertEquals(listOf(103_000L), it.balances()) }
        // It's in the amount to pay it off already.
        read(
            "דוח יתרות משכנתא",
            "יתרת קרן | 100,000.00",
            "הפרשי הצמדה | 3,000.00",
            "יתרה לסילוק | 103,000.00",
            "שיעור ריבית | 4%"
        ) { assertEquals(listOf(103_000L), it.balances()) }
    }

    @Test
    fun `what an index added and can't be read leaves the balance to the user`() {
        val read = readLoans(
            pictured(
                "דוח יתרות משכנתא",
                "מסלול | יתרת קרן | הפרשי הצמדה | ריבית",
                "קבועה צמודה | 400,000.00 | 3?,000.00 | 4.25%",
                "פריים | 200,000.00 | 0.00 | 5.5%"
            )
        )!!
        assertEquals(listOf(null, 200_000L), read.balances())
    }

    @Test
    fun `an unusual rate doesn't make amounts of the others`() {
        read(
            "דוח יתרות משכנתא",
            "מסלול | יתרה לסילוק | ריבית",
            "קבועה לא צמודה | 400,000.00 | 4.2534",
            "פריים | 200,000.00 | 5.5",
            "משתנה | 100,000.00 | 3.9",
            "סה\"כ | 700,000.00 | 4.6667"
        ) { assertEquals(listOf(4_253, 5_500, 3_900), it.loans.map { one -> one.yearlyRate }) }
        read(
            "דוח יתרות משכנתא",
            "מסלול | יתרה לסילוק | ריבית",
            "קבועה לא צמודה | 400,000.00 | 1,250.00",
            "פריים | 200,000.00 | 5.50"
        ) { assertEquals(listOf(null, null), it.loans.map { one -> one.yearlyRate }) }
    }

    @Test
    fun `the number of the whole mortgage isn't another loan`() {
        val tables = arrayOf(
            "דוח יתרות משכנתא",
            "מספר משכנתא: 99-888777",
            "מספר תיק: 55-666000",
            "מספר הלוואה | יתרה לסילוק | ריבית",
            "11-222333 | 400,000.00 | 4.25%",
            "11-222444 | 200,000.00 | 5.5%"
        )
        read(*tables) { assertEquals(0, it.missing) }
        read(*tables, "סה\"כ | 600,000.00 |") { assertEquals(0, it.missing) }
    }

    @Test
    fun `a track whose parts don't come to its total is still there`() {
        val details = arrayOf(
            "מספר הלוואה | סכום מקורי | מועד תשלום אחרון",
            "11-222333 | 500,000.00 | 10/11/2045",
            "11-222444 | 250,000.00 | 10/11/2040"
        )
        val titles = "מספר הלוואה | קרן | הפרשי קרן | ריבית | הפרשי ריבית | ביטוח | סה\"כ"
        val first = "11-222333 | 400,000.00 | 0.00 | 10.00 | 0.00 | 0.00 | 400,010.00"
        read(
            "דוח שנתי למשכנתא",
            *details,
            "יתרות ליום 31/12/2026",
            titles,
            first,
            "11-222444 | 200,000.00 | 0.00 | 9.00 | 0.00 | 85.00 | 200,094.00"
        ) { read ->
            assertEquals(listOf("2333", "2444"), read.loans.map { it.lastDigits })
            assertEquals(listOf(400_010L, null), read.balances())
        }
        // One that's only in the table of details may be paid off, but that isn't said.
        read("דוח שנתי למשכנתא", *details, "יתרות ליום 31/12/2026", titles, first) { read ->
            assertEquals(listOf(400_010L), read.balances())
            assertEquals(1, read.missing)
        }
    }

    @Test
    fun `a sentence with an example in it isn't a heading of one`() {
        read(
            "דוח יתרות משכנתא",
            "לדוגמה, במסלול פריים הריבית משתנה עם הפריים",
            *summary.drop(2).toTypedArray()
        ) { assertEquals(listOf(400_000L, 200_000L), it.balances()) }
        read(
            "דוח יתרות משכנתא",
            "בדוגמה שלהלן מוצג חישוב הריבית לפי ימים",
            *summary.drop(2).toTypedArray()
        ) { assertEquals(listOf(400_000L, 200_000L), it.balances()) }
    }

    @Test
    fun `an example in English isn't anyone's loan`() {
        fun loan(vararg over: String) = readLoans(
            table("Mortgage statement", *over, "Loan amount | 100,000.00", "Interest rate | 3%")
        )
        listOf(
            "Example:",
            "Example",
            "For example:",
            "Example: a loan of 100,000 for 20 years",
            "Example calculation",
            "Examples of a loan"
        ).forEach { assertNull(it, loan(it)) }
        assertEquals(10_000_000L, loan("Exemplary service since 1950")!!.loans.single().borrowed)
        assertEquals(10_000_000L, loan()!!.loans.single().borrowed)
    }

    @Test
    fun `an example ends with its page`() {
        listOf("דוגמה לחישוב:", "For example:").forEach { heading ->
            val paper = printed(
                heading,
                "סכום ההלוואה | 100,000.00",
                "יתרה לסילוק | 400,000.00"
            )

            fun left(vararg pages: Int) = paper.copy(pages = pages.toList()).real.texts
            assertEquals(heading, listOf(paper.texts.last()), left(1, 1, 2))
            assertEquals(heading, emptyList<String>(), left(1, 1, 1))
        }
    }

    @Test
    fun `an example that Gemini copied doesn't take the loan after it along`() {
        val loan = readLoans(
            pictured(
                "דוגמה לחישוב:",
                "סכום ההלוואה | 100,000.00",
                "תשלום חודשי | 700.00",
                "סכום ההלוואה | 500,000.00",
                "יתרה לסילוק | 412,345.00",
                "שיעור ריבית | 4.25%"
            )
        )!!.loans.single()
        assertEquals(
            listOf(50_000_000L, 41_234_500L, null),
            listOf(loan.borrowed, loan.balance, loan.payment)
        )
        assertEquals(4_250, loan.yearlyRate)
    }

    @Test
    fun `a schedule goes to the track that's named over it, by its whole name`() {
        read(
            "דוח יתרות משכנתא",
            "מסלול | יתרה לסילוק | ריבית",
            "קבועה | 400,000.00 | 4.25%",
            "קבועה צמודה | 200,000.00 | 3.5%",
            "לוח סילוקין - קבועה צמודה",
            titles,
            *schedule(24, 1000)
        ) { read ->
            // It begins at neither of what's owed, so only the name tells.
            assertEquals(listOf(null, 24), read.loans.map { it.schedule?.payments?.size })
            assertFalse(read.hasOtherSchedule)
        }
    }

    @Test
    fun `tracks of one name don't get each other's details`() {
        read(
            "דוח יתרות משכנתא",
            "מסלול | יתרה לסילוק | ריבית",
            "פריים | 200,000.00 | 5.5%",
            "פריים | 100,000.00 | 5%",
            "פרטים",
            "מסלול | סכום מקורי | מועד תשלום אחרון",
            "פריים | 250,000.00 | 10/11/2045",
            "פריים | 150,000.00 | 10/11/2040"
        ) { read ->
            assertEquals(listOf(200_000L, 100_000L), read.balances())
            assertTrue(read.loans.all { it.borrowed == null && it.lastDay == null })
            assertEquals(0, read.missing)
        }
        // Nor does one row go to both.
        read(
            "דוח יתרות משכנתא",
            "מסלול | יתרה לסילוק | ריבית",
            "פריים | 200,000.00 | 5.5%",
            "פריים | 100,000.00 | 5%",
            "פרטים",
            "מסלול | סכום מקורי | מועד תשלום אחרון",
            "פריים | 250,000.00 | 10/11/2045"
        ) { read -> assertTrue(read.loans.all { it.borrowed == null && it.lastDay == null }) }
        // Two rates in one table are of two tracks, and only one of them is here.
        read(
            "דוח יתרות משכנתא",
            *owedWithoutRates,
            "פרטים",
            "מסלול | סכום מקורי | מועד תשלום אחרון | ריבית",
            "פריים | 250,000.00 | 10/11/2040 | 5%",
            "פריים | 150,000.00 | 10/11/2035 | 6%",
            "קבועה | 500,000.00 | 10/11/2045 | 4.25%"
        ) { read ->
            assertNull(read.loans.first().borrowed)
            assertEquals(1, read.missing)
        }
    }

    @Test
    fun `a cell left out of tracks beside each other gives its value to none`() {
        val read = readLoans(
            pictured(
                "דוח יתרות משכנתא",
                "מסלול | קבועה לא צמודה | פריים",
                "יתרה לסילוק | 400,000.00 | 200,000.00",
                "ריבית | 5.5%",
                "תשלום חודשי | 2,500.00 | 1,300.00"
            )
        )!!
        assertEquals(listOf(400_000L, 200_000L), read.balances())
        assertEquals(listOf(null, null), read.loans.map { it.yearlyRate })
    }

    @Test
    fun `a track beside others whose balance can't be read is still there`() {
        val read = readLoans(
            pictured(
                "דוח יתרות משכנתא",
                "מסלול | קבועה לא צמודה | פריים",
                "יתרה לסילוק | 4?0,000.00 | 200,000.00",
                "ריבית | 4.25% | 5.5%",
                "תשלום חודשי | 2,500.00 | 1,300.00"
            )
        )!!
        assertEquals(listOf(null, 200_000L), read.balances())
    }

    @Test
    fun `a schedule that goes on under its loan's number again is one`() {
        val first = schedule(24, 1000)

        fun rows(second: Array<String>) = arrayOf(
            "לוחות סילוקין למשכנתא",
            "מספר הלוואה: 11-222333",
            titles,
            *first.copyOfRange(0, 12),
            "מספר הלוואה: 11-222333",
            titles,
            *first.copyOfRange(12, 24),
            "מספר הלוואה: 11-222444",
            titles,
            *second
        )
        read(*rows(schedule(36, 500))) { read ->
            assertEquals(listOf("2333", "2444"), read.loans.map { it.lastDigits })
            assertEquals(listOf(24, 36), read.loans.map { it.schedule?.payments?.size })
            assertTrue(read.loans.all { it.schedule?.check == ScheduleCheck.AddsUp })
        }
        // Payments that don't add up may be another loan's.
        val off = schedule(36, 500).also { it[20] = it[20].replace("7500.00", "7400.00") }
        val paper = table(*rows(off))
        assertTrue("7400.00" in paper.texts.joinToString())
        assertTrue(readLoans(paper)?.loans.orEmpty().all { it.schedule == null })
    }

    @Test
    fun `a long list of payments is still a loan's, however many tracks it looks like`() {
        val pages = List(25) { page ->
            listOf("מסלול | תשלום חודשי | יתרה") +
                List(40) { row -> "פריים | 1,000.00 | ${200_000 - (page * 40 + row) * 100}.00" }
        }.flatten()
        val paper = table("היסטוריית תשלומים להלוואה", *pages.toTypedArray())
        assertEquals(1_000, paper.findLoans()!!.loans.size)
        assertNull(readLoans(paper))
    }
}
