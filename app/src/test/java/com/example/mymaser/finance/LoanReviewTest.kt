package com.example.mymaser.finance

import com.example.mymaser.finance.data.BalancePoint
import com.example.mymaser.finance.data.Holding
import com.example.mymaser.finance.data.HoldingKind
import com.example.mymaser.finance.data.LoanDetails
import com.example.mymaser.finance.data.LoanTerms
import com.example.mymaser.finance.paper.LoanPaperKind
import com.example.mymaser.finance.paper.PaperKind
import com.example.mymaser.finance.paper.ScheduleCheck
import com.example.mymaser.finance.paper.paperKindOf
import com.example.mymaser.finance.paper.readLoans
import com.example.mymaser.finance.statement.StatementRead
import com.example.mymaser.finance.statement.StatementTable
import com.example.mymaser.finance.statement.readCsv
import com.example.mymaser.finance.statement.readStatementFile
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val TODAY = LocalDate.of(2026, 12, 15)

private fun loan(id: Long, name: String, digits: String? = null) =
    Holding(id, HoldingKind.Loan, name, "ILS", digits)

private fun rows(vararg rows: String) =
    StatementTable(rows.map { row -> row.split("|").map { it.trim() } })

private fun drafts(table: StatementTable, holdings: List<Holding> = emptyList()) =
    readLoans(table.paper)!!.toDrafts("ILS", holdings, TODAY)

private fun review(kind: LoanPaperKind, vararg loans: LoanDraft) =
    StatementImport.LoanReview(StatementTable(emptyList()), "", kind, loans.toList())

private val SCHEDULE = rows(
    "לוח סילוקין להלוואה מספר | 12-345-678901",
    "מספר הלוואה | 12-345-678901",
    "תאריך | תשלום | קרן | ריבית | יתרה",
    "10/11/2026 | 1,010.00 | 1,000.00 | 10.00 | 2,000.00",
    "10/12/2026 | 1,006.67 | 1,000.00 | 6.67 | 1,000.00",
    "10/01/2027 | 1,003.33 | 1,000.00 | 3.33 | 0.00"
)

class LoanReviewTest {

    @Test
    fun `a paper is told from a statement, which may name a loan too`() {
        assertEquals(PaperKind.Loan, paperKindOf(SCHEDULE))
        val statement = rows(
            "פירוט תנועות בחשבון",
            "יתרת הלוואה | 5,000.00",
            "תאריך | תיאור | חובה | זכות | יתרה",
            "01/12/2026 | החזר הלוואה | 500.00 | | 1,000.00",
            "02/12/2026 | משכורת | | 900.00 | 1,900.00"
        )
        assertEquals(PaperKind.Statement, paperKindOf(statement))
        val account = rows("Date | Description | Balance", "01/12/2026 | Shop | 40.00")
        assertEquals(PaperKind.Statement, paperKindOf(account))
    }

    @Test
    fun `a letter with no table is still given to look for a loan in`() {
        val read = readStatementFile(
            "Loan statement\nOutstanding balance: 1234.50\n".toByteArray(),
            { _, _ -> error("No PDF") },
            emptyList()
        ) as StatementRead.Failed
        assertEquals(StatementRead.Reason.Unknown, read.reason)
        assertEquals(123_450L, readLoans(read.table!!.paper)!!.loans.single().balance)
        assertFalse(readCsv("Loan").hasCells)
    }

    @Test
    fun `a schedule is saved with what's owed today by it`() {
        val draft = drafts(SCHEDULE).single().copy(name = "הלוואה")
        val update = draft.toUpdate(LoanPaperKind.Schedule, emptyList(), TODAY)!!
        assertEquals("8901", update.holding.lastDigits)
        assertEquals(BalancePoint(0, TODAY, 100_000), update.balance)
        assertEquals(300_000L to 3, update.plan!!.opening to update.payments.size)
        assertFalse(update.plan.isCalculated)
        // All of it is still ahead.
        val before = LocalDate.of(2026, 1, 1)
        val early = draft.toUpdate(LoanPaperKind.Schedule, emptyList(), before)!!
        assertEquals(300_000L, early.balance.amount)
    }

    @Test
    fun `of several tracks each is saved by what the paper has of it`() {
        val table = rows(
            "דוח יתרות משכנתא ליום 30/11/2026",
            "מסלול | יתרה לסילוק | ריבית | תשלום חודשי",
            "קבועה | 400,000.00 | 4.25% | 2,500.00",
            "פריים | 2,000.00 | 5.5% | 1,010.00",
            "סה\"כ | 402,000.00 | | 3,510.00",
            "לוח סילוקין - פריים",
            *SCHEDULE.rows.drop(2).map { it.joinToString("|") }.toTypedArray()
        )
        val loans = drafts(table)
        val read = review(LoanPaperKind.Schedule, *loans.toTypedArray()).copy(total = 40_200_000)
        assertEquals(0L, read.offBy)
        val [fixed, prime] = read.updates(emptyList(), TODAY)!!
        assertEquals(40_000_000L to null, fixed.balance.amount to fixed.plan)
        assertEquals(LocalDate.of(2026, 11, 30), fixed.balance.day)
        assertEquals(100_000L to 3, prime.balance.amount to prime.payments.size)
        assertEquals(LoanTerms(0, 250_000, 4_250), fixed.terms)
        // Of its falling payments, the one that's next after today.
        assertEquals(LoanTerms(0, 100_333, 5_500), prime.terms)
        // One that wasn't read can be added, and has to be filled in.
        val more = read.adding()
        assertEquals(3 to true, more.loans.size to more.isEdited)
        assertNull(more.updates(emptyList(), TODAY))
        val last = more.changing(2) { it.copy(name = "מדד", balance = "1000") }
        assertEquals(3, last.updates(emptyList(), TODAY)!!.size)
    }

    @Test
    fun `a schedule without days needs the first one`() {
        val draft = drafts(
            rows(
                "תשלום מס' | תשלום | קרן | ריבית | יתרה",
                "1 | 110.00 | 100.00 | 10.00 | 100.00",
                "2 | 105.00 | 100.00 | 5.00 | 0.00"
            )
        ).single().copy(name = "Loan")
        assertTrue(draft.needsFirstDay)
        assertNull(draft.toUpdate(LoanPaperKind.Schedule, emptyList(), TODAY))
        val payments = draft.copy(firstDay = LocalDate.of(2027, 1, 31))
            .toUpdate(LoanPaperKind.Schedule, emptyList(), TODAY)!!.payments
        assertEquals(
            listOf(LocalDate.of(2027, 1, 31), LocalDate.of(2027, 2, 28)),
            payments.map { it.day }
        )
    }

    @Test
    fun `what else the paper says is saved with it`() {
        val changes = TODAY.plusYears(1)
        val draft = LoanDraft(
            name = "Loan",
            currency = "ILS",
            balance = "5000",
            day = TODAY,
            borrowed = "8000",
            lastDay = TODAY.plusYears(2),
            nextRateDay = changes,
            isLinked = true
        )
        val details = LoanDetails(0, 800_000, TODAY.plusYears(2), changes, isLinked = true)
        assertEquals(
            details,
            draft.toUpdate(LoanPaperKind.Balance, emptyList(), TODAY)!!.details
        )
        assertNull(
            draft.copy(borrowed = "8,0.0.0")
                .toUpdate(LoanPaperKind.Balance, emptyList(), TODAY)
        )
        val bare = LoanDraft(name = "Loan", currency = "ILS", balance = "5000", day = TODAY)
        assertNull(bare.toUpdate(LoanPaperKind.Balance, emptyList(), TODAY)!!.details)
        // Of terms it's the total, and the last day is that of the last payment.
        val terms = draft.copy(
            total = "1200",
            totalIs = LoanTotal.Borrowed,
            count = "12",
            rate = "0",
            firstDay = TODAY.plusDays(5)
        ).toUpdate(LoanPaperKind.Terms, emptyList(), TODAY)!!
        assertEquals(LoanDetails(0, 120_000, null, changes, isLinked = true), terms.details)
        assertEquals(LoanTerms(0, 10_000, 0), terms.terms)
    }

    @Test
    fun `a paper tells the bank, but never over what the user said`() {
        val draft = LoanDraft(
            name = "Bank · Loan",
            currency = "ILS",
            institution = "Bank",
            balance = "5000",
            day = TODAY
        )

        fun saved(vararg known: Holding, target: Long? = null) =
            draft.copy(target = target).toUpdate(LoanPaperKind.Balance, known.toList(), TODAY)!!
                .holding
        assertEquals("Bank", saved().institution)
        val known = Holding(1, HoldingKind.Mortgage, "Loan", "ILS", null, "Dana", null, "Home")
        assertEquals(known.copy(institution = "Bank"), saved(known, target = 1))
        val said = known.copy(institution = "Other")
        assertEquals(said, saved(said, target = 1))
        val none = known.copy(institution = "")
        assertEquals(none, saved(none, target = 1))
    }

    @Test
    fun `what isn't on the screen doesn't keep a loan from being saved`() {
        // Typed while it went by what's owed, and hidden once it goes by its terms.
        val draft = LoanDraft(
            name = "Loan",
            currency = "ILS",
            borrowed = "8,0.0.0",
            total = "1200",
            totalIs = LoanTotal.Borrowed,
            count = "12",
            rate = "0",
            firstDay = TODAY.plusDays(5)
        )
        val update = draft.toUpdate(LoanPaperKind.Terms, emptyList(), TODAY)!!
        assertEquals(120_000L, update.details?.borrowed)
    }

    /** 1% a month and 50.00 of insurance, with 1,000.00 still owed after the last row. */
    private val insured = rows(
        "לוח סילוקין",
        "תאריך | תשלום | קרן | ריבית | ביטוח | יתרה",
        "10/12/2026 | 1,080.00 | 1,000.00 | 30.00 | 50.00 | 2,000.00",
        "10/01/2027 | 1,070.00 | 1,000.00 | 20.00 | 50.00 | 1,000.00"
    )

    @Test
    fun `a schedule that stops while a balance is owed keeps the last day the paper says`() {
        val draft = drafts(insured).single()
            .copy(name = "Loan", rate = "12", lastDay = LocalDate.of(2027, 2, 10))
        val update = draft.toUpdate(LoanPaperKind.Schedule, emptyList(), TODAY)!!
        assertEquals(LocalDate.of(2027, 2, 10), update.details?.lastDay)
        // The insurance doesn't go to the loan.
        assertEquals(LoanTerms(0, 102_000, 12_000), update.terms)
        // One that goes on to its end knows the day better.
        val whole = drafts(SCHEDULE).single().copy(name = "Loan", lastDay = TODAY.plusYears(1))
        assertNull(whole.toUpdate(LoanPaperKind.Schedule, emptyList(), TODAY)!!.details)
    }

    @Test
    fun `of payments once a quarter a month's part is saved`() {
        val table = rows(
            "לוח סילוקין",
            "תאריך | תשלום | קרן | ריבית | יתרה",
            "10/12/2026 | 1,030.00 | 1,000.00 | 30.00 | 2,000.00",
            "10/03/2027 | 1,020.00 | 1,000.00 | 20.00 | 1,000.00",
            "10/06/2027 | 1,010.00 | 1,000.00 | 10.00 | 0.00"
        )
        val draft = drafts(table).single().copy(name = "Loan", rate = "4")
        val terms = draft.toUpdate(LoanPaperKind.Schedule, emptyList(), TODAY)!!.terms
        assertEquals(LoanTerms(0, 34_000, 4_000), terms)
    }

    @Test
    fun `a balance that isn't the schedule's is said, and doesn't add up`() {
        fun read(owed: String, day: String? = "15/12/2026") = readLoans(
            rows(
                "דוח יתרות משכנתא",
                *listOfNotNull(day?.let { "יתרות ליום $it" }).toTypedArray(),
                "מסלול | יתרה לסילוק | ריבית",
                "קבועה לא צמודה | $owed | 4.25%",
                "פריים | 20,000.00 | 5.5%",
                "סה\"כ | 30,000.00 |",
                "לוח סילוקין - קבועה לא צמודה",
                "תאריך | תשלום | קרן | ריבית | יתרה",
                "10/12/2026 | 1,030.00 | 1,000.00 | 30.00 | 10,000.00",
                "10/01/2027 | 1,020.00 | 1,000.00 | 20.00 | 9,000.00",
                "10/02/2027 | 1,010.00 | 1,000.00 | 10.00 | 8,000.00"
            ).paper
        )!!.also { assertEquals(3, it.loans.first().schedule?.payments?.size) }
            .comparedOn(TODAY)
        // The payment of this month may be in it or not.
        listOf("10,000.00", "11,000.00", "10,020.00").forEach { owed ->
            listOf(read(owed), read(owed, day = null)).forEach {
                assertEquals(3_000_000L to false, it.total to it.hasOtherBalances)
            }
        }
        listOf("8,000.00", "12,000.00").forEach { owed ->
            listOf(read(owed), read(owed, day = null)).forEach {
                assertEquals(null to true, it.total to it.hasOtherBalances)
            }
        }
    }

    @Test
    fun `a balance is held against the schedule on the paper's own day`() {
        fun isAtOdds(owed: String) = readLoans(
            rows(
                "דוח יתרות משכנתא",
                "יתרות ליום 15/12/2026",
                "מסלול | יתרה לסילוק | ריבית",
                "קבועה לא צמודה | $owed | 4.25%",
                "פריים | 20,000.00 | 5.5%",
                "לוח סילוקין - קבועה לא צמודה",
                "תאריך | תשלום | קרן | ריבית | יתרה",
                "10/12/2026 | 1,030.00 | 1,000.00 | 30.00 | 10,000.00",
                "10/01/2027 | 1,020.00 | 1,000.00 | 20.00 | 9,000.00",
                "10/02/2027 | 1,010.00 | 1,000.00 | 10.00 | 8,000.00",
                "10/03/2027 | 1,010.00 | 1,000.00 | 10.00 | 7,000.00",
                "10/04/2027 | 1,010.00 | 1,000.00 | 10.00 | 6,000.00"
            ).paper
        )!!.comparedOn(LocalDate.of(2027, 4, 15)).hasOtherBalances
        assertFalse(isAtOdds("10,000.00"))
        assertTrue(isAtOdds("6,000.00"))
    }

    @Test
    fun `a balance may be after any payment of a schedule without days`() {
        fun read(owed: String) = readLoans(
            rows(
                "דוח יתרות משכנתא",
                "מסלול | יתרה לסילוק | ריבית",
                "קבועה לא צמודה | $owed | 4.25%",
                "פריים | 23,000.00 | 5.5%",
                "סה\"כ | 30,000.00 |",
                "לוח סילוקין - קבועה לא צמודה",
                "מס' תשלום | תשלום | קרן | ריבית | יתרה",
                "1 | 1,030.00 | 1,000.00 | 30.00 | 10,000.00",
                "2 | 1,020.00 | 1,000.00 | 20.00 | 9,000.00",
                "3 | 1,010.00 | 1,000.00 | 10.00 | 8,000.00",
                "4 | 1,010.00 | 1,000.00 | 10.00 | 7,000.00"
            ).paper
        )!!.also { assertEquals(4, it.loans.first().schedule?.payments?.size) }
            .comparedOn(TODAY)
        assertEquals(3_000_000L to false, read("7,000.00").let { it.total to it.hasOtherBalances })
        assertEquals(null to true, read("5,000.00").let { it.total to it.hasOtherBalances })
    }

    @Test
    fun `interest and a fee for paying early aren't another balance`() {
        fun read(titles: String, fixed: String, prime: String, total: String) = readLoans(
            rows(
                "דוח יתרות משכנתא",
                "יתרות ליום 15/12/2026",
                titles,
                "קבועה לא צמודה | 4.25% | $fixed",
                "פריים | 5.5% | $prime",
                "סה\"כ | | $total",
                "לוח סילוקין - קבועה לא צמודה",
                "תאריך | תשלום | קרן | ריבית | יתרה",
                "10/12/2026 | 2,520.00 | 1,100.00 | 1,420.00 | 400,000.00",
                "10/01/2027 | 2,517.00 | 1,100.00 | 1,417.00 | 398,900.00",
                "10/02/2027 | 2,513.00 | 1,100.00 | 1,413.00 | 397,800.00"
            ).paper
        )!!.also { assertEquals(3, it.loans.first().schedule?.payments?.size) }
            .comparedOn(TODAY)
        val fee = read(
            "מסלול | ריבית | יתרת קרן | עמלת פירעון מוקדם | סה\"כ",
            "400,000.00 | 12,000.00 | 412,000.00",
            "200,000.00 | 0.00 | 200,000.00",
            "600,000.00 | 12,000.00 | 612,000.00"
        )
        // All of it is still what's owed.
        assertEquals(41_200_000L, fee.loans.first().balance)
        assertEquals(61_200_000L to false, fee.total to fee.hasOtherBalances)
        // What an index added is of the loan itself, so without it the schedule isn't right.
        val linked = read(
            "מסלול | ריבית | יתרת קרן | הפרשי הצמדה | סה\"כ",
            "400,000.00 | 12,000.00 | 412,000.00",
            "200,000.00 | 0.00 | 200,000.00",
            "600,000.00 | 12,000.00 | 612,000.00"
        )
        assertEquals(41_200_000L, linked.loans.first().balance)
        assertEquals(null to true, linked.total to linked.hasOtherBalances)
    }

    @Test
    fun `the interest of most of a quarter isn't another balance`() {
        fun isAtOdds(owed: String) = readLoans(
            rows(
                "דוח יתרות משכנתא",
                "יתרות ליום 08/12/2026",
                "מסלול | יתרה לסילוק | ריבית",
                "קבועה לא צמודה | $owed | 6%",
                "פריים | 200,000.00 | 5.5%",
                "לוח סילוקין - קבועה לא צמודה",
                "תאריך | תשלום | קרן | ריבית | יתרה",
                "10/06/2026 | 1,500.00 | 0.00 | 1,500.00 | 100,000.00",
                "10/09/2026 | 1,500.00 | 0.00 | 1,500.00 | 100,000.00",
                "10/12/2026 | 1,500.00 | 0.00 | 1,500.00 | 100,000.00",
                "10/03/2027 | 51,500.00 | 50,000.00 | 1,500.00 | 50,000.00",
                "10/06/2027 | 50,750.00 | 50,000.00 | 750.00 | 0.00"
            ).paper
        )!!.also { assertEquals(5, it.loans.first().schedule?.payments?.size) }
            .comparedOn(TODAY).hasOtherBalances
        assertFalse(isAtOdds("101,480.00"))
        assertTrue(isAtOdds("101,600.00"))
    }

    @Test
    fun `a schedule that adds up may still lack a payment of interest alone`() {
        fun draft(vararg months: Int) = drafts(
            rows(
                "לוח סילוקין להלוואה",
                "תאריך | תשלום | קרן | ריבית | יתרה",
                *months.map { "10/%02d/2027 | 10.00 | 0.00 | 10.00 | 2,000.00".format(it) }
                    .toTypedArray(),
                "10/05/2027 | 1,010.00 | 1,000.00 | 10.00 | 1,000.00",
                "10/06/2027 | 1,005.00 | 1,000.00 | 5.00 | 0.00"
            )
        ).single()
        val [whole, lacking] = listOf(draft(1, 2, 3, 4), draft(1, 2, 4))
        listOf(whole, lacking).forEach {
            assertEquals(ScheduleCheck.AddsUp, it.schedule?.check)
        }
        assertEquals(false to true, whole.hasGap(TODAY) to lacking.hasGap(TODAY))
        // What was before today changes nothing of what's ahead.
        assertFalse(lacking.hasGap(LocalDate.of(2027, 4, 15)))
    }

    @Test
    fun `terms wait until it's said what the total is`() {
        val draft = drafts(
            rows(
                "תנאי ההלוואה",
                "סכום | 12,000.00",
                "מספר תשלומים | 12",
                "ריבית שנתית | 0%",
                "תאריך תשלום ראשון | 01/01/2027"
            )
        ).single().copy(name = "Loan")
        assertEquals("12000" to "12", draft.total to draft.count)
        assertNull(draft.totalIs)
        assertNull(draft.toUpdate(LoanPaperKind.Terms, emptyList(), TODAY))
        assertFalse(draft.doTermsDisagree)
        val borrowed = draft.copy(totalIs = LoanTotal.Borrowed)
        val update = borrowed.toUpdate(LoanPaperKind.Terms, emptyList(), TODAY)!!
        assertEquals(List(12) { 100_000L }, update.payments.map { it.payment })
        assertTrue(update.plan!!.isCalculated)
        assertEquals(1_200_000L, update.balance.amount)
        // With interest, less was borrowed than is paid back.
        val paidBack = draft.copy(totalIs = LoanTotal.PaidBack, rate = "6")
            .toUpdate(LoanPaperKind.Terms, emptyList(), TODAY)!!
        assertTrue(paidBack.plan!!.opening in 1_150_000L..1_170_000L)
        assertEquals(1_200_000.0, paidBack.payments.sumOf { it.payment }.toDouble(), 20.0)

        val tooLow = borrowed.copy(payment = "100")
        assertTrue(tooLow.doTermsDisagree)
        assertNull(tooLow.toUpdate(LoanPaperKind.Terms, emptyList(), TODAY))
    }

    @Test
    fun `a balance needs its day, and the payment only with the interest`() {
        val draft = drafts(
            rows("אישור יתרת הלוואה", "יתרה לסילוק | 5,000.00", "תשלום חודשי | 250.00")
        ).single().copy(name = "Loan")
        assertNull(draft.toUpdate(LoanPaperKind.Balance, emptyList(), TODAY))
        val dated = draft.copy(day = TODAY)
        val update = dated.toUpdate(LoanPaperKind.Balance, emptyList(), TODAY)!!
        assertEquals(BalancePoint(0, TODAY, 500_000) to null, update.balance to update.terms)
        assertNull(update.plan)
        val withRate = dated.copy(rate = "3.5")
        assertEquals(
            LoanTerms(0, 25_000, 3_500),
            withRate.toUpdate(LoanPaperKind.Balance, emptyList(), TODAY)!!.terms
        )
    }

    @Test
    fun `a balance of a day ahead is left for the user to date`() {
        val table = rows("הלוואה", "יתרה לסילוק | 5,000.00", "תאריך סילוק | 01/02/2027")
        assertNull(drafts(table).single().day)
    }

    @Test
    fun `a loan is known by its number, and a track by its name too`() {
        val draft = LoanDraft(name = "Fixed", currency = "ILS", lastDigits = "1234")

        fun target(vararg holdings: Holding) =
            listOf(draft).matchedWith(holdings.toList()).single().target
        assertEquals(1L, target(loan(1, "Mine", "1234"), loan(2, "Fixed", "9999")))
        assertNull(target(loan(1, "Mine", "1234"), loan(2, "Yours", "1234")))
        assertEquals(2L, target(loan(1, "Mine", "1234"), loan(2, "Fixed", "1234")))
        assertEquals(1L, target(loan(1, "Fixed")))
        assertNull(target(loan(1, "Fixed", "5678")))
        assertNull(target(loan(1, "Mine", "1234").copy(currency = "USD")))
        assertNull(target(loan(1, "Mine", "1234").copy(kind = HoldingKind.Savings)))

        // Only one of two tracks can be the loan that's here.
        val tracks = listOf(draft, draft.copy(name = "Prime"))
        val known = listOf(loan(1, "Prime", "1234"))
        assertEquals(listOf(null, 1L), tracks.matchedWith(known).map { it.target })
        assertEquals(
            listOf(null, null),
            tracks.matchedWith(listOf(loan(1, "Mine", "1234"))).map { it.target }
        )
    }

    @Test
    fun `a loan that's here keeps the name the user gave it`() {
        val draft = LoanDraft(
            currency = "ILS",
            lastDigits = "1234",
            balance = "50",
            day = TODAY,
            target = 1
        )
        val update = draft.toUpdate(LoanPaperKind.Balance, listOf(loan(1, "Mine")), TODAY)!!
        assertEquals(loan(1, "Mine", "1234"), update.holding)
        // Once it's gone it's a new one, which has no name yet.
        assertNull(draft.toUpdate(LoanPaperKind.Balance, emptyList(), TODAY))
    }

    @Test
    fun `everything left in has to be complete, and no two the same loan`() {
        val holdings = listOf(loan(1, "Mine"))
        val whole = LoanDraft(name = "A", currency = "ILS", balance = "50", day = TODAY)

        fun updates(vararg loans: LoanDraft) =
            review(LoanPaperKind.Balance, *loans).updates(holdings, TODAY)
        assertEquals(2, updates(whole, whole.copy(target = 1))?.size)
        assertNull(updates(whole, whole.copy(balance = "")))
        assertEquals(1, updates(whole, whole.copy(balance = "", isIncluded = false))?.size)
        assertNull(updates(whole.copy(target = 1), whole.copy(target = 1)))
        assertNull(updates(whole.copy(isIncluded = false)))
    }

    @Test
    fun `what was read can be read as something else, but not while it's saved`() {
        val shown = review(LoanPaperKind.Balance)
        assertNotNull(shown.source)
        assertNull(shown.copy(isSaving = true).source)
        assertTrue(shown.copy(isSaving = true).isBeingSaved)
        assertNull(StatementImport.Failed(StatementRead.Reason.Locked).source)
        assertTrue(shown.copy(layout = "").isEmpty)
        assertFalse(shown.isEmpty)
        // Something was read, so what the app doesn't understand of it can be typed in.
        assertFalse(shown.copy(layout = "xxxx | 9").isEmpty)
    }

    @Test
    fun `numbered payments are dated by their numbers from payment number 1`() {
        val draft = drafts(
            rows(
                "לוח סילוקין",
                "מס' | תשלום | קרן | ריבית | יתרה",
                "13 | 100.00 | 100.00 | 0.00 | 300.00",
                "14 | 100.00 | 100.00 | 0.00 | 200.00",
                "15 | 100.00 | 100.00 | 0.00 | ?",
                "16 | 100.00 | 100.00 | 0.00 | 0.00"
            )
        ).single().copy(firstDay = LocalDate.of(2025, 1, 31))
        assertEquals(
            listOf("2026-01-31", "2026-02-28", "2026-04-30"),
            draft.plan(LoanPaperKind.Schedule)!!.payments.map { it.day.toString() }
        )
    }

    @Test
    fun `a schedule with a linkage column is a linked plan`() {
        val plan = drafts(
            rows(
                "תאריך | תשלום | קרן | ריבית | הצמדה | יתרה",
                "10/11/2026 | 112.00 | 100.00 | 10.00 | 2.00 | 905.00",
                "10/12/2026 | 112.00 | 100.00 | 9.00 | 3.00 | 810.00"
            )
        ).single().plan(LoanPaperKind.Schedule)!!.plan
        assertTrue(plan.isLinked)
    }

    @Test
    fun `a total named by the paper is taken for what it is`() {
        fun draft(total: String) = drafts(
            rows("תנאי ההלוואה", total, "תקופה בשנים | 1", "ריבית שנתית | 6%")
        ).single()
        val borrowed = draft("סכום ההלוואה | 12,000.00")
        assertEquals("12000" to LoanTotal.Borrowed, borrowed.total to borrowed.totalIs)
        assertEquals("12", borrowed.count)
        val paidBack = draft("סך הכל לתשלום | 12,360.00")
        assertEquals("12360" to LoanTotal.PaidBack, paidBack.total to paidBack.totalIs)
    }

    @Test
    fun `the balances are compared with the paper's total as they're corrected`() {
        val shown = review(
            LoanPaperKind.Balance,
            LoanDraft(currency = "ILS", balance = "40000"),
            LoanDraft(currency = "ILS", balance = "200000", isIncluded = false)
        ).copy(total = 60_000_000)
        assertEquals(36_000_000L, shown.offBy)
        assertEquals(0L, shown.changing(0) { it.copy(balance = "400000") }.offBy)
        assertEquals(40_000_000L, shown.changing(0) { it.copy(balance = "") }.offBy)
        // What adds up doesn't make up for a loan that wasn't read.
        val lacking = shown.copy(missing = 1)
        assertNull(lacking.changing(0) { it.copy(balance = "400000") }.offBy)
        assertEquals(36_000_000L, lacking.offBy)
        assertNull(shown.copy(total = null).offBy)
        assertNull(shown.copy(kind = LoanPaperKind.Terms).offBy)
    }

    @Test
    fun `only what the user changed is lost by reading it again`() {
        val shown = review(LoanPaperKind.Balance, LoanDraft(currency = "ILS"))
        assertFalse(shown.isEdited)
        assertTrue(shown.choosing(LoanPaperKind.Terms).isEdited)
        assertFalse(shown.choosing(shown.kind).isEdited)
        assertTrue(shown.changing(0) { it.copy(name = "Mine") }.isEdited)
    }

    @Test
    fun `a loan isn't saved on something else that has its id now`() {
        val draft = LoanDraft(name = "A", currency = "ILS", balance = "5", day = TODAY, target = 1)
        val others = listOf(
            loan(1, "Fund").copy(kind = HoldingKind.Savings),
            loan(1, "Abroad").copy(currency = "USD")
        )
        others.forEach {
            val update = draft.toUpdate(LoanPaperKind.Balance, listOf(it), TODAY)!!
            assertEquals(0L to "A", update.holding.id to update.holding.name)
        }
    }

    @Test
    fun `that the payments add up says nothing of a schedule with pages missing`() {
        val printed = readLoans(SCHEDULE.paper)!!.loans.single().schedule!!
        assertEquals(ScheduleCheck.AddsUp, SCHEDULE.checkOf(printed))
        assertEquals(ScheduleCheck.None, SCHEDULE.copy(leftOut = 2).checkOf(printed))
        assertEquals(ScheduleCheck.None, SCHEDULE.copy(emptyPages = listOf(3)).checkOf(printed))
        val off = printed.copy(check = ScheduleCheck.Off(1, 2))
        assertEquals(off.check, SCHEDULE.copy(leftOut = 2).checkOf(off))
    }
}
