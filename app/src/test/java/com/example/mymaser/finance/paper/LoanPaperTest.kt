package com.example.mymaser.finance.paper

import com.example.mymaser.ai.reading.LABELS_PROMPT
import com.example.mymaser.ai.reading.Page
import com.example.mymaser.document.cellsOf
import com.example.mymaser.finance.data.HoldingKind
import com.example.mymaser.finance.statement.StatementTable
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Rows as a spreadsheet has them, or as Gemini copies them out of a picture. */
internal fun table(vararg rows: String): Paper =
    paperOf(StatementTable(rows.map { row -> row.split("|").map { it.trim() } }))

/** The same out of pictures, where a cell may be missing or `?`. */
internal fun pictured(vararg rows: String): Paper = paperOf(
    StatementTable(rows.map { row -> row.split("|").map { it.trim() } }, isFromPictures = true)
)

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
    fun `titles no farther apart than their words are told apart`() {
        fun read(titles: String): PrintedSchedule? {
            val page = Page()
            page.right(1, 50f, 560f, "לוח סילוקין")
            page.right(1, 70f, 560f, "סכום ההלוואה: 3,000.00")
            page.right(1, 90f, 560f, titles)
            listOf(
                listOf("10/01/26", "1,000.00", "10.00", "2,000.00", "1,010.00"),
                listOf("10/02/26", "1,000.00", "6.67", "1,000.00", "1,006.67"),
                listOf("10/03/26", "1,000.00", "3.33", "0.00", "1,003.33")
            ).forEachIndexed { index, row ->
                row.zip(listOf(560f, 505f, 442f, 375f, 320f)).forEach { [text, right] ->
                    page.right(1, 110f + index * 16, right, text)
                }
            }
            return readLoans(paperOf(cellsOf(page.glyphs)))?.loans?.single()?.schedule
        }

        val day = "תאריך פרעון"
        val rest = "תשלום ע\"ח קרן תשלום ע\"ח רבית יתרה לפרעון סה\"כ לתשלום"
        val schedule = read("$day $rest")!!
        assertEquals(ScheduleCheck.AddsUp, schedule.check)
        assertEquals(listOf(200_000L, 100_000L, 0L), schedule.payments.map { it.balance })
        assertEquals(listOf(1_000L, 667L, 333L), schedule.payments.map { it.interest })
        assertEquals(LocalDate.of(2026, 1, 10), schedule.payments.first().day)
        // With a word that isn't of a title, nothing tells which is which.
        assertNull(read("$day אחר $rest"))
    }

    /** Six payments of 1,000.00 with interest, in columns no title tells of. */
    private fun payments(order: List<Int>, day: (Int) -> String = { "10/%02d/2026".format(it) }) =
        (1..6).map { number ->
            val interest = 70 - number * 10
            val cells = listOf(
                "1,000.00",
                "$interest.00",
                "${1_000 + interest}.00".replace(Regex("^(\\d)(\\d{3})"), "$1,$2"),
                "${6 - number},000.00".replace("0,000.00", "0.00"),
                "4.25"
            )
            (listOf(day(number)) + order.map(cells::get)).joinToString(" | ")
        }

    @Test
    fun `payments are told by their numbers whatever the titles say`() {
        listOf(
            listOf(0, 1, 2, 3, 4),
            listOf(4, 3, 2, 1, 0),
            // Without the principal, the rest still tells.
            listOf(2, 1, 3)
        ).forEach { order ->
            val rows = listOf("עמודה | אחרת | לגמרי") + payments(order)
            listOf(table(*rows.toTypedArray()), printed(*rows.toTypedArray())).forEach { paper ->
                val loans = readLoans(paper)!!
                assertEquals(LoanPaperKind.Schedule, loans.kind)
                val schedule = loans.loans.single().schedule!!
                assertEquals(ScheduleCheck.AddsUp, schedule.check)
                assertEquals(600_000L, schedule.opening)
                assertEquals(
                    PrintedPayment(LocalDate.of(2026, 1, 10), 106_000, 6_000, 500_000),
                    schedule.payments.first()
                )
                assertEquals(6, schedule.payments.size)
                assertTrue(looksLikeLoan(paper, isPart = false))
            }
        }
    }

    @Test
    fun `an account whose numbers happen to agree isn't a loan`() {
        // Only paid out of, once a month, with a column of numbers that go with it.
        val rows = (1..4).map { month ->
            "10/%02d/2026 | Shop | 2,000.00 | 1,000.00 | %,d.00".format(month, (4 - month) * 1_000)
        }

        fun kind(titles: String) = paperKindOf(statement(table(titles, *rows.toTypedArray())))
        assertEquals(PaperKind.Statement, kind("Date | Description | Reference | Debit | Balance"))
        assertEquals(PaperKind.Loan, kind("One | Two | Three | Four | Five"))
    }

    @Test
    fun `numbers that don't agree, or aren't once a month, are no payments of a loan`() {
        val rows = payments(listOf(0, 1, 2, 3))
        assertNull(
            readLoans(table(*rows.map { it.replace("3,000.00", "3,100.00") }.toTypedArray()))
        )
        // An account that's only paid out of, with a column of what came in.
        val daily = payments(listOf(2, 1, 3)) { "%02d/01/2026".format(it) }
        assertNull(readLoans(table(*daily.toTypedArray())))
    }

    /** Payments of [principal] each, with one percent of what's owed, down from [first]. */
    private fun evenPayments(
        count: Int,
        first: Int,
        principal: Int = 1_000,
        balance: (owed: Int) -> Int = { it - principal }
    ) = (0 until count).map { index ->
        val owed = first - index * principal
        val interest = owed / 100
        val day = LocalDate.of(2026, 1, 10).plusMonths(index.toLong())
        listOf(principal, interest, principal + interest, balance(owed))
            .joinToString(" | ", "%02d/%02d/%d | ".format(10, day.monthValue, day.year)) {
                "%,d.00".format(it)
            }
    }

    private fun scheduleIn(vararg rows: String) = readLoans(table(*rows))?.loans?.single()?.schedule

    @Test
    fun `what's owed before each payment isn't taken for what's left after it`() {
        val before = evenPayments(6, first = 6_000) { it }.toTypedArray()
        val titles = "תאריך | קרן | ריבית | תשלום"
        listOf("$titles | יתרה לפני תשלום", "$titles | אחרת").forEach { header ->
            val paper = table(header, *before)
            assertNull(readLoans(paper))
            // It's a loan's all the same.
            assertEquals(PaperKind.Loan, paperKindOf(statement(paper)))
            assertTrue(looksLikeLoan(paper, isPart = false))
        }
        // Nor can it be told when the payments go on after the last one here.
        assertNull(scheduleIn(*evenPayments(6, first = 60_000).toTypedArray()))
        assertEquals(6, scheduleIn(*evenPayments(6, first = 6_000).toTypedArray())!!.payments.size)
        // With both, it's the one that ends with nothing.
        val both = evenPayments(6, first = 6_000).mapIndexed { index, row ->
            "$row | ${6 - index},000.00"
        }
        assertEquals(500_000L, scheduleIn(*both.toTypedArray())!!.payments.first().balance)
    }

    @Test
    fun `equal payments tell what's left also when the last of them isn't here`() {
        val rows = listOf(
            "10/01/2026 | 888.49 | 100.00 | 9,211.51",
            "10/02/2026 | 888.49 | 92.12 | 8,415.14",
            "10/03/2026 | 888.49 | 84.15 | 7,610.80",
            "10/04/2026 | 888.49 | 76.11 | 6,798.42",
            "10/05/2026 | 888.49 | 67.98 | 5,977.91"
        )
        val read = scheduleIn(*rows.toTypedArray())!!
        assertEquals(ScheduleCheck.AddsUp to 1_000_000L, read.check to read.opening)
    }

    @Test
    fun `a first or last payment that can't be read is said to be missing`() {
        // Without a column of the principal.
        val rows = evenPayments(12, first = 12_000).map { it.replaceFirst("| 1,000.00 ", "") }
        val whole = scheduleIn(*rows.toTypedArray())!!
        assertEquals(12 to 0, whole.payments.size to whole.unread)
        // With the same principal each time, only the last one tells the columns.
        listOf(
            rows.first().replace("10/01/2026", "1?/01/2026"),
            rows.first().replace("10/01/2026", "?"),
            rows.first().replace("120.00", "?.00"),
            rows.first().substringBeforeLast(" | ") + " | -"
        ).forEach { odd ->
            val read = scheduleIn("עמודה | אחרת | לגמרי", odd, *rows.drop(1).toTypedArray())!!
            assertEquals(odd, 11 to 1, read.payments.size to read.unread)
        }
        val equal = listOf(
            "10/01/2026 | 888.49 | 100.00 | 9,211.51",
            "10/02/2026 | 888.49 | 92.12 | 8,415.14",
            "10/03/2026 | 888.49 | 84.15 | 7,610.80",
            "10/04/2026 | 888.49 | 76.11 | 6,798.42"
        )
        listOf(
            "10/05/2026 | 888.49 | 67.98 | -",
            "10/05/2026 | 888.49 | ?.00 | 5,977.91",
            "1?/05/2026 | 888.49 | 67.98 | 5,977.91"
        ).forEach { last ->
            assertEquals(last, 1, scheduleIn(*equal.toTypedArray(), last)!!.unread)
        }
        // The day the loan was given, a total and what's under the table are no payments.
        listOf("10/12/2025 | 10,000.00", "סה\"כ | 3,553.96 | 352.38 |", "10/05/2026 | הופק")
            .forEach { assertEquals(it, 0, scheduleIn(it, *equal.toTypedArray(), it)!!.unread) }
    }

    @Test
    fun `one odd line in ten may be something else, and no more`() {
        fun read(count: Int) = scheduleIn(
            "20/06/2025 | 1.00 | 2.00 | 3.00 | 4.00 | 5.00",
            "הערה 1",
            *evenPayments(count, first = count * 1_000).toTypedArray()
        )
        assertEquals(10 to 1, read(10)!!.let { it.payments.size to it.unread })
        assertNull(read(9))
    }

    @Test
    fun `amounts may be off by their rounding and no more`() {
        fun read(balance: String) = scheduleIn(
            *evenPayments(6, first = 6_000).map { it.replace("| 3,000.00", "| $balance") }
                .toTypedArray()
        )
        assertEquals(ScheduleCheck.AddsUp, read("3,000.03")!!.check)
        assertNull(read("3,000.04"))
    }

    @Test
    fun `columns that agree in more than one way aren't guessed at`() {
        val rows = evenPayments(6, first = 6_000)
        assertEquals(6, scheduleIn(*rows.toTypedArray())!!.payments.size)
        // The balance once more.
        assertNull(
            scheduleIn(*rows.map { "$it | ${it.substringAfterLast("| ")}" }.toTypedArray())
        )
    }

    @Test
    fun `a loan linked to an index stays one when its pages are told by their numbers`() {
        val titles = listOf("תאריך", "קרן", "ריבית", "הצמדה", "תשלום", "יתרה")
        val rows = evenPayments(6, first = 6_000).map { row ->
            row.split(" | ").let { it.take(3) + "0.00" + it.drop(3) }
        }
        val page = Page()
        val first = listOf(560f, 480f, 400f, 320f, 240f, 150f)

        fun print(on: Int, y: Float, rights: List<Float>, row: List<String>) =
            row.zip(rights).forEach { [text, right] -> page.right(on, y, right, text) }
        print(1, 90f, first, titles)
        rows.take(3).forEachIndexed { index, row -> print(1, 110f + index * 16, first, row) }
        val second = first.map { it - 40f }
        rows.drop(3).forEachIndexed { index, row -> print(2, 60f + index * 16, second, row) }
        val read = readLoans(paperOf(cellsOf(page.glyphs)))!!.loans.single()
        assertEquals(6, read.schedule!!.payments.size)
        assertTrue(read.isLinked)
        assertEquals(ScheduleCheck.None, read.schedule.check)
        // Also when the titles aren't enough to read by.
        val odd = table("תאריך | הצמדה | אחרת", *evenPayments(6, first = 6_000).toTypedArray())
        assertTrue(readLoans(odd)!!.loans.single().isLinked)
    }

    @Test
    fun `titles apart from each other are never put together`() {
        val page = Page()
        val both = "תשלום ע\"ח קרן תשלום ע\"ח ריבית"
        listOf("תאריך", "תשלום", both, "הצמדה", "יתרה").zip(listOf(560f, 500f, 440f, 270f, 190f))
            .forEach { [title, right] -> page.right(1, 90f, right, title) }
        evenPayments(6, first = 6_000).forEachIndexed { index, row ->
            val [day, principal, interest, payment, balance] = row.split(" | ")
            listOf(day, payment, principal, interest, "0.00", balance)
                .zip(listOf(560f, 500f, 440f, 365f, 270f, 190f))
                .forEach { [text, right] -> page.right(1, 110f + index * 16, right, text) }
        }
        val paper = paperOf(cellsOf(page.glyphs))
        assertEquals(
            listOf("תאריך", "תשלום", "תשלום ע\"ח קרן", "תשלום ע\"ח ריבית", "הצמדה", "יתרה"),
            paper.lines.first().map { it.text }.reversed()
        )
        val read = readLoans(paper)!!.loans.single().schedule!!
        assertEquals(listOf(6, 0), listOf(read.payments.size, read.unread))
        assertEquals(106_000L to 6_000L, read.payments.first().let { it.payment to it.interest })
    }

    @Test
    fun `a title that goes on in the next cell is still one`() {
        val page = Page()
        // As narrow columns come out, and the last word is also a title by itself.
        listOf("תאריך פרעון", "תשלום ע\"ח קרן", "תשלום ע\"ח רבית יתרה", "לפרעון", "סה\"כ", "לתשלום")
            .zip(listOf(560f, 470f, 380f, 245f, 150f, 110f))
            .forEach { [title, right] -> page.right(1, 90f, right, title) }
        payments(listOf(0, 1, 3, 2)).forEachIndexed { index, row ->
            row.split(" | ").zip(listOf(560f, 470f, 380f, 270f, 150f))
                .forEach { [text, right] -> page.right(1, 110f + index * 16, right, text) }
        }
        assertEquals(
            listOf(
                "תאריך פרעון",
                "תשלום ע\"ח קרן",
                "תשלום ע\"ח רבית",
                "יתרה לפרעון",
                "סה\"כ לתשלום"
            ),
            paperOf(cellsOf(page.glyphs)).lines.first().map { it.text }.reversed()
        )
    }

    @Test
    fun `payments on a page with no titles of its own aren't left out`() {
        val page = Page()
        val titles = listOf("תאריך", "קרן", "ריבית", "תשלום", "יתרה")
        val rows = payments(listOf(0, 1, 2, 3)).map { it.split(" | ") }

        fun print(on: Int, y: Float, rights: List<Float>, row: List<String>) =
            row.zip(rights).forEach { [text, right] -> page.right(on, y, right, text) }

        val first = listOf(560f, 470f, 380f, 290f, 180f)
        print(1, 90f, first, titles)
        rows.take(4).forEachIndexed { index, row -> print(1, 110f + index * 16, first, row) }
        // A little to the side, as a page of a scan may be.
        val second = first.map { it - 45f }
        rows.drop(4).forEachIndexed { index, row -> print(2, 60f + index * 16, second, row) }
        val read = readLoans(paperOf(cellsOf(page.glyphs)))!!.loans.single().schedule!!
        assertEquals(listOf(6, 0), listOf(read.payments.size, read.unread))
        assertEquals(ScheduleCheck.AddsUp, read.check)
    }

    @Test
    fun `titles that say the wrong thing give way to the numbers`() {
        val rows = payments(listOf(0, 1, 2, 3))
        val read = readLoans(table("תאריך | ריבית | קרן | תשלום | יתרה", *rows.toTypedArray()))!!
        assertEquals(ScheduleCheck.AddsUp, read.loans.single().schedule!!.check)
        assertEquals(6_000L, read.loans.single().schedule!!.payments.first().interest)
    }

    @Test
    fun `a loan's letter is never sent unasked, though not all of it is understood`() {
        val letter = printed("העמדת הלוואה", "תנאי הפירעון והריבית יימסרו בנפרד", "סך | 5,000.00")
        assertTrue(looksLikeLoan(letter, isPart = false))
        assertEquals(PaperKind.Statement, paperKindOf(statement(letter)))
        assertEquals(PaperKind.Loan, likelyKindOf(statement(letter)))
        // A gift to a loan fund speaks of no interest, and a receipt says what it is.
        assertFalse(looksLikeLoan(printed("קרן הלוואות", "תרומה | 100.00"), isPart = false))
        assertFalse(looksLikeLoan(printed("קבלה", "הלוואה ללא ריבית | 100.00"), isPart = false))
    }

    @Test
    fun `a receipt of a fund that lends without interest is no loan's paper`() {
        listOf(
            printed(
                "גמ\"ח אהבת חסד - הלוואות ללא ריבית",
                "קבלה על תרומה מס' 1234",
                "סכום התרומה | 500.00"
            ),
            printed("תודה על תרומתך לקרן הלוואות ללא ריבית", "סך | 500.00"),
            printed(
                "Free Loan Society - interest free loans",
                "Donation receipt",
                "Amount | 500.00"
            ),
            // Whatever else the fund says of its loans.
            printed("גמ\"ח הלוואות - סילוק נוח", "קבלה על תרומה", "סכום התרומה | 500.00"),
            printed("גמ\"ח הלוואות ללא ריבית - סילוק נוח", "קבלה מס' 1234", "סכום | 500.00"),
            printed("Free Loan Society - easy payoff", "Receipt no. 1234", "Amount | 500.00")
        ).forEach { assertFalse("${it.texts}", looksLikeLoan(it, isPart = false)) }
        listOf(
            printed("הלוואה ללא ריבית", "מועד הפירעון יימסר בנפרד", "סך | 500.00"),
            printed("Interest-free loan", "Payoff by agreement", "Amount | 500.00"),
            printed("העמדת הלוואה", "הריבית תימסר בנפרד", "אין במסמך זה קבלה על תרומה"),
            printed("העמדת הלוואה", "הריבית תימסר בנפרד", "קבלה תישלח לאחר כל תשלום")
        ).forEach { assertTrue("${it.texts}", looksLikeLoan(it, isPart = false)) }
    }

    private fun statement(paper: Paper) =
        StatementTable(paper.lines.map { line -> line.map { it.text } }, printed = paper)

    @Test
    fun `what Gemini is told to call things is what's understood`() {
        fun read(vararg rows: String): ReadLoan {
            rows.flatMap { it.split(" | ") }.filter { it.any(Char::isLetter) }
                .forEach { assertTrue(it, it in LABELS_PROMPT.replace(Regex("\\s+"), " ")) }
            return readLoans(pictured(*rows))!!.loans.single()
        }

        val schedule = read(
            "תאריך תשלום | קרן | ריבית | סכום תשלום | יתרה",
            "10/01/2026 | 1,000.00 | 20.00 | 1,020.00 | 1,000.00",
            "10/02/2026 | 1,000.00 | 10.00 | 1,010.00 | 0.00"
        ).schedule!!
        assertEquals(ScheduleCheck.AddsUp, schedule.check)
        val terms = read(
            "סכום ההלוואה | 12,000.00",
            "שיעור ריבית | 6.00%",
            "מספר תשלומים | 12",
            "תשלום חודשי | 1,032.80",
            "תאריך תשלום ראשון | 15/03/2026"
        )
        assertEquals(
            ReadLoan(
                yearlyRate = 6_000,
                payment = 103_280,
                borrowed = 1_200_000,
                count = 12,
                firstDay = LocalDate.of(2026, 3, 15)
            ),
            terms
        )
        assertEquals(500_000L, read("סכום ההלוואה | 9,000.00", "יתרה לסילוק | 5,000.00").balance)
        val prompt = LABELS_PROMPT.replace(Regex("\\s+"), " ")
        assertTrue("סוג הצמדה" in prompt)
        mapOf(
            "תאריך תשלום אחרון" to LoanField.LastDay,
            "מועד שינוי ריבית הבא" to LoanField.NextRate,
            "מספר מסלולים" to LoanField.Tracks,
            "הפרשי הצמדה" to LoanField.LinkageAmount,
            "ריבית צבורה" to LoanField.InterestAmount,
            "עמלת פירעון מוקדם" to LoanField.Fee,
            "פיגורים" to LoanField.Arrears,
            "יתרת קרן" to LoanField.Balance
        ).forEach { [label, field] ->
            assertTrue(label, label in prompt)
            assertEquals(field, LOAN_LABELS.find(label)?.value)
        }
        val linked = pictured("יתרת הלוואה", "יתרה לסילוק | 5,000.00", "סוג הצמדה | מדד")
        assertTrue(readLoans(linked)!!.loans.single().isLinked)
    }

    @Test
    fun `a bank's letter on a new loan gives its terms`() {
        fun read(count: String, given: String = "12,000.00") = readLoans(
            printed(
                "הלוואה במטבע ישראלי-העמדת הלוואה/אשראי",
                "בהתאם לבקשתכם העמדנו ביום 03/02/2026 בחשבונכם הלוואה/אשראי",
                "בסך 12,000.00 | ש\"ח",
                "בתמורה להלוואה זיכינו את חשבונכם, והועמד סכום בסך $given | ש\"ח",
                "אופי | אחוז ריבית לשנה",
                "ריבית תעריפית | מתואמת",
                "----- | -------",
                "קבועה 6.0000 | 6.1678",
                "תנאי הפרעון | מספר | תדירות | מועד תשלום | מועד תשלום | סכום תשלום",
                " | תשלומים | | ראשון | אחרון | ראשון",
                "----- | ----- | ----- | ----- | ----- | -----",
                "פרעון ריבית | $count | חודשי | 15/03/2026 | 15/02/2027 | 80.00",
                "פרעון קרן | 12 | חודשי | 15/03/2026 | 15/02/2027 | 972.80",
                "תשלום קרן וריבית קבוע 1,032.80 | ש\"ח",
                "בנק לאומי"
            )
        )

        val read = read("12")!!
        assertEquals(LoanPaperKind.Terms, read.kind)
        assertEquals(
            ReadLoan(
                yearlyRate = 6_000,
                payment = 103_280,
                borrowed = 1_200_000,
                count = 12,
                firstDay = LocalDate.of(2026, 3, 15)
            ),
            read.loans.single()
        )
        // Only the interest is paid at first, so the payments aren't all equal.
        assertNull(read("24")!!.loans.single().count)
        // Two loans in one letter aren't one of either sum.
        assertNull(read("12", given = "9,000.00"))
    }

    @Test
    fun `only payments once a month are taken from a letter's terms`() {
        fun terms(often: String, last: String, principal: String = "12 | $often") = readLoans(
            printed(
                "העמדת הלוואה",
                "העמדנו לך הלוואה בסך 12,000.00",
                "שיעור ריבית | 6.00%",
                "תנאי הפרעון | מספר תשלומים | תדירות | מועד תשלום ראשון | מועד תשלום אחרון",
                "פרעון ריבית | 12 | $often | 15/03/2026 | $last",
                "פרעון קרן | $principal | 15/03/2026 | $last"
            )
        )!!.loans.single().let { it.count to it.firstDay }

        val monthly = 12 to LocalDate.of(2026, 3, 15)
        assertEquals(monthly, terms("חודשי", "15/02/2027"))
        assertEquals(monthly, terms("חודשי", "?"))
        // Put off to the first day the bank is open.
        assertEquals(monthly, terms("חודשי", "01/03/2027"))
        // The days alone tell it.
        assertEquals(monthly, terms("?", "15/02/2027"))
        // Neither is said, as it's what's usual.
        assertEquals(monthly, terms("", ""))
        listOf(
            terms("רבעוני", "15/12/2028"),
            terms("רבעוני", "?"),
            terms("דו חודשי", "?"),
            terms("?", "15/12/2028"),
            terms("רבעוני", "15/02/2027"),
            terms("", "?"),
            terms("?", ""),
            // How many payments the principal is paid in can't be read.
            terms("חודשי", "15/02/2027", principal = "? | רבעוני"),
            terms("חודשי", "15/02/2027", principal = " | חודשי")
        ).forEach { assertEquals(null to null, it) }
    }

    @Test
    fun `a letter's sum is the one that was lent, however it's printed`() {
        fun borrowed(vararg lines: String) =
            readLoans(printed("העמדת הלוואה", *lines, "שיעור ריבית | 6.00%"))
                ?.loans?.single()?.borrowed

        listOf("120,000 ש\"ח", "₪120,000.00", "120000 ש\"ח", "120,000.").forEach { sum ->
            assertEquals(sum, 12_000_000L, borrowed("העמדנו לך הלוואה בסך $sum"))
            // Not a fee, nor what's paid each month.
            assertEquals(
                sum,
                12_000_000L,
                borrowed(
                    "העמדנו לך הלוואה בסך $sum",
                    "בהחזר חודשי בסך 1,272.79 ועמלת הקמה בסך 100.00"
                )
            )
        }
        // The line before may say what it's of.
        assertNull(borrowed("קיבלת הלוואה, ונגבתה עמלה", "בסך 100.00"))
        assertNull(borrowed("קיבלת הלוואה, שתיפרע בסך 12 תשלומים"))
        // Of two sums, nothing tells which it is.
        assertNull(borrowed("קיבלת הלוואה בסך 120,000 ש\"ח ומסגרת בסך 5,000.00"))
        assertEquals(1_000_000L, borrowed("קיבלת הלוואה ללא ריבית בסך 10,000 ש\"ח"))
    }

    @Test
    fun `a rate in a letter on several loans isn't given to any of them`() {
        fun loan(number: String, balance: String, rate: String) = arrayOf(
            "הלוואה מספר | $number",
            "יתרה לסילוק | $balance",
            "אחוז ריבית לשנה",
            "קבועה $rate"
        )
        val two = readLoans(
            printed(
                "יתרות הלוואות",
                *loan("11112222", "5,000.00", "6.0000"),
                "הלוואה מספר | 33334444",
                "יתרה לסילוק | 7,000.00"
            )
        )!!.loans
        assertEquals(listOf(500_000L, 700_000L), two.map { it.balance })
        assertEquals(listOf(null, null), two.map { it.yearlyRate })
        val one = readLoans(printed("יתרת הלוואה", *loan("11112222", "5,000.00", "6.0000")))!!
        assertEquals(6_000, one.loans.single().yearlyRate)
        // Nor one of two rates to one loan.
        val both = loan("11112222", "5,000.00", "6.0000") + "קבועה 4.5000"
        assertNull(readLoans(printed("יתרת הלוואה", *both))!!.loans.single().yearlyRate)
    }

    @Test
    fun `what Gemini copies once more out of a sentence is the same loan`() {
        val loan = readLoans(
            pictured(
                "אישור יתרת הלוואה",
                "יתרה לסילוק | 50,620.00",
                "שיעור ריבית | 6.00%",
                "יתרה לסילוק | 50,620.00 ש\"ח"
            )
        )!!.loans.single()
        assertEquals(5_062_000L to 6_000, loan.balance to loan.yearlyRate)
        val two = pictured("יתרת הלוואות", "יתרה לסילוק | 50,620.00", "יתרה לסילוק | 620.00 ש\"ח")
        assertEquals(2, readLoans(two)!!.loans.size)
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
        val loan = readLoans(
            table(
                "תאריך | תשלום | קרן | ריבית | הצמדה | יתרה",
                "10/01/2026 | 112.00 | 100.00 | 10.00 | 2.00 | 905.00",
                "10/02/2026 | 112.00 | 100.00 | 9.00 | 3.00 | 810.00"
            )
        )!!.loans.single()
        assertTrue(loan.isLinked)
        val schedule = loan.schedule!!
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
            assertEquals(60_000_000L, read.total)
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
        // More digits than are kept.
        assertEquals(4_253, rateIn("4.2534"))
        assertEquals(4_667, rateIn("4.66667%"))
        // It may be a part of one, which isn't so many percent.
        assertNull(rateIn("0.04253"))
        listOf("P + 1%", "פריים 1.5%", "2,500.00", "450", "").forEach { assertNull(it, rateIn(it)) }
    }

    @Test
    fun `the report of a layout tells no names or numbers`() {
        val layout = table("שם: ישראל ישראלי | 123456789", "יתרת הלוואה | 48,000.50").describe()
        assertEquals("שם: xxxxx xxxxxx | 999999999\nיתרת הלוואה | 99,999.99", layout)
        assertFalse("ישראל" in layout)
    }

    /** A schedule's rows from [first] on, paid each month, as [number] and [day] say. */
    private fun payments(count: Int, row: (index: Int, left: Int) -> String) =
        Array(count) { row(it, count - 1 - it) }

    @Test
    fun `a schedule out of order, or of several tracks, isn't a loan for each payment`() {
        val titles = arrayOf("לוח סילוקין להלוואה", "תאריך | תשלום | קרן | ריבית | יתרה")
        val first = "10/01/2026 | 110.00 | 100.00 | 10.00 | 900.00"
        val second = "10/02/2026 | 109.00 | 100.00 | 9.00 | 800.00"
        val third = "10/03/2026 | 108.00 | 100.00 | 8.00 | 700.00"
        val track = payments(240) { index, left ->
            val month = YearMonth.of(2026, 1).plusMonths(index.toLong())
            "10/%02d/%d | 1,010.00 | 1,000.00 | 10.00 | %d.00"
                .format(month.monthValue, month.year, left * 1000)
        }
        listOf(
            table(*titles, third, first, second),
            table(*titles, first, second.replace("10/02", "10/01")),
            table(*titles, *track, *track, *track),
            printed(*titles, *track, *track, *track),
            // The track is named in each row, and what's paid may be the rate.
            table(
                "לוח סילוקין משכנתא",
                "מסלול | ${titles[1]}",
                *track.map { "קבועה | $it" }.toTypedArray(),
                *track.map { "פריים | $it" }.toTypedArray()
            ),
            table(*titles, *(track + track).map { it.replace("10.00 |", "4.25% |") }.toTypedArray())
        ).forEach { paper ->
            assertNull(readLoans(paper))
            assertTrue(looksLikeLoan(paper, isPart = false))
        }
        val table = StatementTable(
            (titles.toList() + track + track).map { row -> row.split("|").map { it.trim() } }
        )
        assertEquals(PaperKind.Loan, paperKindOf(table))
    }

    @Test
    fun `no paper gives more loans than there can be`() {
        fun report(count: Int) = table(
            "דוח יתרות הלוואות",
            "מסלול | יתרה לסילוק | ריבית",
            *Array(count) { "מסלול $it | 1,000.00 | 4%" }
        )
        assertEquals(5, readLoans(report(5))!!.loans.size)
        assertNull(readLoans(report(200)))
        assertTrue(looksLikeLoan(report(200), isPart = false))
    }

    @Test
    fun `a balance report may have the titles of a schedule`() {
        val named = table(
            "דוח יתרות משכנתא",
            "מסלול | מספר | קרן | ריבית | תשלום חודשי | יתרה לסילוק",
            "קבועה | 1 | 400,000.00 | 4.25% | 2,500.00 | 390,000.00",
            "פריים | 2 | 200,000.00 | 5.5% | 1,300.00 | 190,000.00"
        )
        val byRates = table(
            "דוח יתרות משכנתא",
            "מספר | קרן | ריבית | תשלום חודשי | יתרה לסילוק",
            "1 | 400,000.00 | 4.25% | 2,500.00 | 390,000.00",
            "2 | 210,000.00 | פריים + 0.5% | 1,300.00 | 190,000.00"
        )
        val sameDay = table(
            "דוח יתרות הלוואות",
            "מספר הלוואה | תאריך | קרן | ריבית | יתרה",
            "11-2222 | 01/12/2026 | 400,000.00 | 4.25 | 390,000.00",
            "11-3333 | 01/12/2026 | 200,000.00 | 5.5 | 190,000.00"
        )
        listOf(named, byRates, sameDay).forEach { paper ->
            val read = readLoans(paper)!!
            assertEquals(paper.texts[1], LoanPaperKind.Balance, read.kind)
            assertEquals(listOf(39_000_000L, 19_000_000L), read.loans.map { it.balance })
        }
    }

    @Test
    fun `days that may be read either way are the ones a month apart`() {
        fun days(vararg days: String) = readLoans(
            table(
                "Date | Payment | Principal | Interest | Balance",
                *Array(days.size) {
                    "${days[it]} | 11.00 | 10.00 | 1.00 | ${(days.size - it) * 10}.00"
                }
            )
        )!!.loans.single().schedule!!.payments.map { it.day.toString() }
        val year = Array(13) { "%02d/01/%d".format(it % 12 + 1, 2027 + it / 12) }
        val monthly = List(13) { LocalDate.of(2027, 1, 1).plusMonths(it.toLong()).toString() }
        assertEquals(monthly, days(*year))
        val dayFirst = Array(13) { "01/%02d/%d".format(it % 12 + 1, 2027 + it / 12) }
        assertEquals(monthly, days(*dayFirst))
        assertEquals(
            listOf("2027-01-05", "2027-04-05", "2027-07-05"),
            days("01/05/2027", "04/05/2027", "07/05/2027")
        )
    }

    @Test
    fun `labeled days are in the order of the whole paper, or left for the user`() {
        fun read(vararg rows: String) = readLoans(
            table(*rows, "Loan amount | 5,000.00", "Number of payments | 60", "Interest rate | 5%")
        )!!
        val american =
            read("Loan agreement as of 12/15/2026", "First payment date: 11/01/2026")
        assertEquals(LocalDate.of(2026, 12, 15), american.day)
        assertEquals(LocalDate.of(2026, 11, 1), american.loans.single().firstDay)
        val unclear = read("Loan agreement as of 05/05/2026", "First payment date | 11/01/2026")
        assertEquals(LocalDate.of(2026, 5, 5), unclear.day)
        assertNull(unclear.loans.single().firstDay)
        val hebrew = read("הסכם הלוואה", "תאריך תשלום ראשון | 11/01/2026")
        assertEquals(LocalDate.of(2026, 1, 11), hebrew.loans.single().firstDay)
    }

    @Test
    fun `numbered payments keep their numbers, which have to go up`() {
        val titles = arrayOf("לוח סילוקין", "מס' | תשלום | קרן | ריבית | הצמדה | יתרה")
        val rows = arrayOf(
            "13 | 110.00 | 100.00 | 10.00 | 0.00 | 300.00",
            "14 | 110.00 | 100.00 | 10.00 | 0.00 | ?",
            "15 | 110.00 | 100.00 | 10.00 | 0.00 | 100.00"
        )
        val schedule = readLoans(table(*titles, *rows))!!.loans.single().schedule!!
        assertEquals(listOf(13, 15), schedule.payments.map { it.number })
        assertEquals(1, schedule.unread)
        assertNull(readLoans(table(*titles, *rows, *rows)))
    }

    @Test
    fun `payments that can't be read are counted, and a total isn't one`() {
        fun unread(titles: String, vararg rows: String): Int = readLoans(
            table(
                titles,
                "10/01/2026 | 100.00 | 10.00 | 900.00",
                "10/02/2026 | 100.00 | 9.00 | 800.00",
                *rows
            )
        )!!.loans.single().schedule!!.unread
        val titles = "תאריך | קרן | ריבית | יתרה"
        assertEquals(1, unread(titles, "? | 100.00 | 8.00 | 700.00"))
        assertEquals(1, unread(titles, "1?/03/2026 | 100.00 | 8.00 | 700.00"))
        assertEquals(1, unread(titles, "10/03/2026 | 100.00 | ? | 700.00"))
        assertEquals(1, unread(titles, "10/03/2026 | ? | ? | ?"))
        assertEquals(0, unread(titles, "סה\"כ 1/2026 | 200.00 | 19.00 | 800.00"))
        assertEquals(0, unread(titles, "2026 | 200.00 | 19.00 | 800.00", "עמוד 1/2 | | |"))
    }

    @Test
    fun `a track whose balance can't be read is still there`() {
        val read = readLoans(
            table(
                "דוח יתרות משכנתא",
                "מסלול | יתרה לסילוק | ריבית | תשלום חודשי",
                "קבועה | 400,000.00 | 4.25% | 2,500.00",
                "פריים | ? | ? | ?",
                "משתנה | | 5% | 1,000.00",
                "הערות | | |",
                "סה\"כ | -600,000.00 | |"
            )
        )!!
        assertEquals(
            listOf("קבועה" to 40_000_000L, "פריים" to null, "משתנה" to null),
            read.loans.map { it.name to it.balance }
        )
        assertEquals(60_000_000L, read.total)
    }

    @Test
    fun `years may have a half, and are never a longer number`() {
        fun count(line: String) = readLoans(
            table("Loan agreement", "Loan amount | 5,000.00", "Interest rate | 5%", line)
        )!!.loans.single().count
        assertEquals(90, count("תקופה בשנים | 7.5"))
        assertEquals(300, count("Years | 25 years"))
        assertEquals(300, count("תקופה בשנים: 25 שנים"))
        assertEquals(30, count("Term | 2.5 years"))
        listOf("7.33", "30360", "99999999999", "357913943").forEach {
            assertNull(it, count("Years | $it"))
        }
    }

    @Test
    fun `details printed again on the next page are of the same loan`() {
        val page = arrayOf("Loan number: 55-1234567", "Outstanding balance: 48,000.00")
        val twice = readLoans(table("Payoff letter", *page, *page, "Interest rate: 4%"))!!
        assertEquals(
            ReadLoan(lastDigits = "4567", balance = 4_800_000, yearlyRate = 4_000),
            twice.loans.single()
        )
        val numberOnly = readLoans(table(*page, page[0], "Interest rate: 4%"))!!
        assertEquals(4_000, numberOnly.loans.single().yearlyRate)
        // As much is owed of both, and they're still two.
        val two = readLoans(
            table(*page, "Interest rate: 4%", page[1], "Interest rate: 5%")
        )!!
        assertEquals(listOf(4_000, 5_000), two.loans.map { it.yearlyRate })
    }

    @Test
    fun `a loan said not to be linked isn't`() {
        fun isLinked(text: String) = readLoans(
            table("הלוואה $text", "יתרה לסילוק | 5,000.00")
        )!!.loans.single().isLinked
        listOf(
            "בריבית קבועה לא צמודה למדד",
            "שאינה צמודה למדד",
            "אינו צמוד",
            "בלתי צמודה",
            "לא-צמודה",
            "ללא הצמדה למדד",
            "not linked to the CPI",
            "non-variable"
        ).forEach { assertFalse(it, isLinked(it)) }
        listOf("צמודה למדד", "בריבית פריים", "linked to CPI", "לא צמודה, בריבית משתנה")
            .forEach { assertTrue(it, isLinked(it)) }
    }

    @Test
    fun `the currency may be only in the titles`() {
        fun currency(titles: String) = readLoans(
            table(
                titles,
                "10/01/2026 | 110.00 | 100.00 | 10.00 | 900.00",
                "10/02/2026 | 109.00 | 100.00 | 9.00 | 800.00"
            )
        )!!.currency
        assertEquals("ILS", currency("תאריך | תשלום (₪) | קרן (₪) | ריבית (₪) | יתרה (₪)"))
        assertNull(currency("תאריך | תשלום ($) | קרן (₪) | ריבית | יתרה"))
        assertNull(currency("תאריך | תשלום | קרן | ריבית | יתרה"))
    }

    @Test
    fun `an amount that can't be read isn't another one on its line`() {
        val read = readLoans(
            pictured(
                "אישור יתרת הלוואה",
                "יתרה לסילוק | ? | 50,000.00",
                "יתרת קרן | 48,000.00 | ?"
            )
        )!!
        assertEquals(4_800_000L, read.loans.single().balance)
        assertNull(readLoans(pictured("הלוואה", "50,000.00 | יתרה לסילוק | ?")))
    }

    @Test
    fun `cells that Gemini left out don't move the others under wrong titles`() {
        val tracks = readLoans(
            pictured(
                "דוח יתרות משכנתא",
                "מסלול | סכום מקורי | יתרה לסילוק | ריבית",
                "קבועה | 500,000.00 | 400,000.00 | 4.25%",
                "פריים | 200,000.00 | 5%",
                "הערה | 5.00"
            )
        )!!
        assertEquals(
            listOf("קבועה" to 40_000_000L, "פריים" to null),
            tracks.loans.map { it.name to it.balance }
        )
        val schedule = readLoans(
            pictured(
                "תאריך | תשלום | קרן | ריבית | יתרה",
                "10/01/2026 | 110.00 | 100.00 | 10.00 | 900.00",
                "10/02/2026 | 109.00 | 100.00 | 9.00 | 800.00",
                "10/03/2026 | 100.00 | 8.00 | 700.00",
                "סה\"כ | 300.00 | 27.00"
            )
        )!!.loans.single().schedule!!
        assertEquals(2 to 1, schedule.payments.size to schedule.unread)
    }

    @Test
    fun `what's in a column without a title belongs to no other`() {
        val read = readLoans(
            table(
                "דוח יתרות משכנתא",
                "מסלול | ריבית | יתרה לסילוק | ",
                "קבועה | 4.25% | 400,000.00 | 12.00"
            )
        )!!
        assertEquals(40_000_000L, read.loans.single().balance)
    }

    @Test
    fun `only the last digits of a loan's number are kept, also in its name`() {
        listOf(
            "הלוואה מספר 12-345-678901",
            "הלוואה מס' 12-345-678901",
            "Loan ID 12345678901"
        ).forEach { line ->
            val loan = readLoans(table(line, "Loan balance | 5,000.00"))!!.loans.single()
            assertEquals(line, "8901", loan.lastDigits)
            assertNull(line, loan.name)
        }

        fun name(line: String) =
            readLoans(table(line, "Loan balance | 5,000.00"))!!.loans.single().name
        assertEquals("לדיור •••8901", name("הלוואה לדיור 12-345-678901"))
        assertEquals("מיום 10/01/2024 •••6789", name("הלוואה מיום 10/01/2024 123456789"))
        assertEquals("קבועה 5 שנים", name("מסלול | קבועה 5 שנים"))
    }

    @Test
    fun `a balance report that doesn't come to its total still gives both`() {
        val read = readLoans(
            table(
                "דוח יתרות משכנתא",
                "מסלול | יתרה לסילוק | ריבית",
                "קבועה | -400,000.00 | 4.25%",
                "פריים | -200,000.00 | פריים + 0.5%",
                "סה\"כ | -610,000.00 |"
            )
        )!!
        assertEquals(61_000_000L, read.total)
        assertEquals(listOf(40_000_000L, 20_000_000L), read.loans.map { it.balance })
    }

    @Test
    fun `a schedule may print only the month, or what was owed before each payment`() {
        val schedule = readLoans(
            table(
                "חודש | יתרת פתיחה | קרן | ריבית | יתרת סגירה",
                "01/2026 | 1,050.00 | 100.00 | 10.00 | 900.00",
                "02/2026 | 900.00 | 100.00 | 9.00 | 800.00"
            )
        )!!.loans.single().schedule!!
        assertEquals(
            listOf(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 2, 1)),
            schedule.payments.map { it.day }
        )
        assertEquals(105_000L, schedule.opening)
        assertEquals(ScheduleCheck.Off(1, 1), schedule.check)
    }

    @Test
    fun `the report of a layout doesn't tell which bank it is`() {
        val layout = table("בנק לאומי | ביטוח לאומי | לאומי למשכנתאות").describe()
        assertEquals("xxx xxxxx | ביטוח לאומי | xxxxx xxxxxxxxx", layout)
    }

    @Test
    fun `the report of a layout has no name that's also a word of loans, or is spelled out`() {
        mapOf(
            "שם הלווה: שולם כהן" to "שם xxxxx: xxxx xxx",
            "קבוצת עוגן" to "xxxxx xxxx",
            "ריבית עוגן" to "ריבית xxxx",
            "י | ש | ר | א | ל" to "x | x | x | x | x",
            "ישראל כהן" to "xxxxx xxx"
        ).forEach { [text, layout] -> assertEquals(layout, table(text).describe()) }
        // With its vowels, each of which would end a word.
        val pointed = "\u05D9\u05B4\u05E9\u05C2\u05B0\u05E8\u05B8\u05D0\u05B5\u05DC"
        assertEquals("x".repeat(pointed.length), table(pointed).describe())
        assertEquals("ריבית | P + 9%", table("ריבית | P + 1%").describe())
    }
}
