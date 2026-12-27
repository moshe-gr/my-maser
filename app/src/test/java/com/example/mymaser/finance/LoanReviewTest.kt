package com.example.mymaser.finance

import com.example.mymaser.finance.data.BalancePoint
import com.example.mymaser.finance.data.Holding
import com.example.mymaser.finance.data.HoldingKind
import com.example.mymaser.finance.data.LoanTerms
import com.example.mymaser.finance.paper.LoanPaperKind
import com.example.mymaser.finance.paper.PaperKind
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
    }
}
