package com.example.mymaser.gui.finance

import com.example.mymaser.finance.data.BalancePoint
import com.example.mymaser.finance.data.Holding
import com.example.mymaser.finance.data.HoldingKind
import com.example.mymaser.finance.data.LoanDetails
import com.example.mymaser.finance.data.LoanPlan
import com.example.mymaser.finance.data.LoanTerms
import com.example.mymaser.finance.domain.BankSign
import com.example.mymaser.finance.domain.InBank
import com.example.mymaser.finance.domain.LoanSchedule
import com.example.mymaser.finance.domain.Payment
import com.example.mymaser.finance.domain.PaymentTime
import com.example.mymaser.finance.domain.Plans
import com.example.mymaser.finance.domain.equalPayments
import com.example.mymaser.finance.domain.loanOutlooks
import com.example.mymaser.finance.domain.paymentsOf
import com.example.mymaser.finance.domain.worthOf
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

private val TODAY = LocalDate.of(2026, 12, 15)
private const val BORROWED = 10_000_000L

class PaymentNotesTest {

    /** Two years at 1% a month, printed from the loan's first payment on. */
    private fun schedule(id: Long) = LoanSchedule(
        LoanPlan(id, BORROWED, isCalculated = false, isLinked = false),
        equalPayments(BORROWED, 24, 12_000, LocalDate.of(2026, 1, 15)).orEmpty()
            .map { it.copy(holdingId = id) }
    )

    private fun LoanSchedule.cutShort() = copy(payments = payments.take(18))

    private fun LoanSchedule.asOf(day: LocalDate) =
        BalancePoint(plan.holdingId, day, balanceOn(day))

    private fun plans(
        balances: List<BalancePoint>,
        vararg schedules: LoanSchedule,
        terms: List<LoanTerms> = emptyList(),
        borrowed: Long? = BORROWED
    ): Plans {
        val holdings = balances.map { it.holdingId }.distinct()
            .map { Holding(it, HoldingKind.Loan, "Loan $it", "ILS") }
        return Plans(
            worth = worthOf(
                emptyList(),
                emptyList(),
                holdings,
                balances,
                TODAY,
                schedules.toList()
            ),
            loanTerms = terms,
            schedules = schedules.toList(),
            loanDetails = holdings.map { LoanDetails(it.id, borrowed) }
        )
    }

    /** As on the page [of] them, with nothing searched for. */
    private fun Plans.notes(
        of: PaymentsOf = PaymentsOf.Loans,
        time: PaymentTime = PaymentTime.All
    ): List<PaymentNote> {
        val found = paymentsOf(this, TODAY).filter {
            of.holds(it) && (time == PaymentTime.All || it.isAhead == (time == PaymentTime.Ahead))
        }
        return notesOf(of, found, loanOutlooks(this, TODAY), schedules, time)
    }

    @Test
    fun `a loan whose schedule stops is said to on its page and on that of all`() {
        val whole = schedule(1)
        val short = schedule(2).cutShort()
        val plans = plans(listOf(whole.asOf(TODAY), short.asOf(TODAY)), whole, short)
        assertEquals(listOf(PaymentNote.SomeStop(1)), plans.notes(time = PaymentTime.Ahead))
        val left = short.payments.last().balance
        assertEquals(
            listOf(PaymentNote.Stops(left, "ILS")),
            plans.notes(PaymentsOf.Loan(2), PaymentTime.Ahead)
        )
        assertEquals(emptyList<PaymentNote>(), plans.notes(PaymentsOf.Loan(1), PaymentTime.Ahead))
        assertEquals(listOf(PaymentNote.BySchedule), plans.notes(time = PaymentTime.Past))
    }

    @Test
    fun `terms that go on from where a schedule stops leave nothing out`() {
        val short = schedule(1).cutShort()
        val plans = plans(
            listOf(short.asOf(TODAY)),
            short,
            terms = listOf(LoanTerms(1, 470_000, 12_000))
        )
        listOf(PaymentsOf.Loans, PaymentsOf.Loan(1)).forEach {
            assertEquals(listOf(PaymentNote.Estimate), plans.notes(it, PaymentTime.Ahead))
        }
    }

    @Test
    fun `a loan that's paid off still lacks what was paid off its schedule`() {
        val schedule = schedule(1)
        val paidOff = BalancePoint(1, LocalDate.of(2026, 6, 20), 0)
        val plans = plans(listOf(schedule.asOf(LocalDate.of(2026, 3, 20)), paidOff), schedule)
        listOf(PaymentsOf.Loans, PaymentsOf.Loan(1)).forEach {
            // Nothing is left to pay, so nothing ahead is unknown.
            assertEquals(listOf(PaymentNote.BySchedule, PaymentNote.PastUnknown), plans.notes(it))
        }
        assertEquals(emptyList<PaymentNote>(), plans.notes(time = PaymentTime.Ahead))
    }

    @Test
    fun `what isn't known is said only of the time that's shown`() {
        val plans = plans(listOf(BalancePoint(1, TODAY, 1_000_000)))
        assertEquals(listOf(PaymentNote.PastUnknown), plans.notes(time = PaymentTime.Past))
        assertEquals(listOf(PaymentNote.AheadUnknown(1)), plans.notes(time = PaymentTime.Ahead))
    }

    @Test
    fun `a loan may have begun before its schedule when what was borrowed isn't known`() {
        val schedule = schedule(1)
        val balance = listOf(schedule.asOf(TODAY))
        val plans = plans(balance, schedule, borrowed = null)
        assertEquals(listOf(PaymentNote.BySchedule, PaymentNote.StartUnknown), plans.notes())
        assertEquals(emptyList<PaymentNote>(), plans.notes(time = PaymentTime.Ahead))
        assertEquals(listOf(PaymentNote.BySchedule), plans(balance, schedule).notes())
        // That some are missing for sure says it already.
        val other = BalancePoint(2, TODAY, 1_000_000)
        assertEquals(
            listOf(PaymentNote.BySchedule, PaymentNote.PastUnknown, PaymentNote.AheadUnknown(1)),
            plans(balance + other, schedule, borrowed = null).notes()
        )
    }

    @Test
    fun `a page of one loan says nothing of the others, and deposits are by the payslips`() {
        val whole = schedule(1)
        val gap = schedule(2).let { it.copy(payments = it.payments - it.payments[14]) }
        val plans = plans(listOf(whole.asOf(TODAY), gap.asOf(TODAY)), whole, gap)
        assertEquals(listOf(PaymentNote.BySchedule, PaymentNote.Gap), plans.notes())
        assertEquals(listOf(PaymentNote.BySchedule), plans.notes(PaymentsOf.Loan(1)))
        assertEquals(listOf(PaymentNote.ByPayslips), plans.notes(PaymentsOf.Deposits))
    }

    @Test
    fun `a payment only the bank tells of isn't by a schedule`() {
        val schedule = schedule(1)
        val plans = plans(listOf(schedule.asOf(TODAY)), schedule)
        val loans = loanOutlooks(plans, TODAY)
        val planned = loans.flatMap { it.payments() }.filter { !it.isAhead }

        fun notes(found: List<Payment>) =
            notesOf(PaymentsOf.Loans, found, loans, plans.schedules, PaymentTime.Past)
        val checked = planned.map { it.copy(inBank = InBank(BankSign.Missing)) }
        assertEquals(listOf(PaymentNote.BySchedule, PaymentNote.InBank), notes(checked))
        val only = planned.map { it.copy(inBank = InBank(BankSign.Found, isOnlySource = true)) }
        assertEquals(listOf(PaymentNote.InBank, PaymentNote.OnlyInBank), notes(only))
        assertEquals(listOf(PaymentNote.BySchedule), notes(planned))
    }
}
