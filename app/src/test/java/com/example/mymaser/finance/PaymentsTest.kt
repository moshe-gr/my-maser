package com.example.mymaser.finance

import com.example.mymaser.currency.ExchangeRate
import com.example.mymaser.currency.RateTable
import com.example.mymaser.finance.data.BalancePoint
import com.example.mymaser.finance.data.DepositKind
import com.example.mymaser.finance.data.Holding
import com.example.mymaser.finance.data.HoldingKind
import com.example.mymaser.finance.data.LoanDetails
import com.example.mymaser.finance.data.LoanPayment
import com.example.mymaser.finance.data.LoanPlan
import com.example.mymaser.finance.data.LoanTerms
import com.example.mymaser.finance.data.PayDeposit
import com.example.mymaser.finance.data.Payslip
import com.example.mymaser.finance.data.PayslipWithDeposits
import com.example.mymaser.finance.domain.BankSign
import com.example.mymaser.finance.domain.InBank
import com.example.mymaser.finance.domain.LoanSchedule
import com.example.mymaser.finance.domain.Money
import com.example.mymaser.finance.domain.Payment
import com.example.mymaser.finance.domain.PaymentFilter
import com.example.mymaser.finance.domain.PaymentKind
import com.example.mymaser.finance.domain.PaymentLabel
import com.example.mymaser.finance.domain.PaymentPart
import com.example.mymaser.finance.domain.PaymentTime
import com.example.mymaser.finance.domain.PeriodKind
import com.example.mymaser.finance.domain.Plans
import com.example.mymaser.finance.domain.SearchablePayment
import com.example.mymaser.finance.domain.TxnOrder
import com.example.mymaser.finance.domain.TxnPeriod
import com.example.mymaser.finance.domain.equalPayments
import com.example.mymaser.finance.domain.filterPayments
import com.example.mymaser.finance.domain.groupPayments
import com.example.mymaser.finance.domain.loanOutlooks
import com.example.mymaser.finance.domain.paymentsOf
import com.example.mymaser.finance.domain.searchable
import com.example.mymaser.finance.domain.totalsOf
import com.example.mymaser.finance.domain.worthOf
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val TODAY = LocalDate.of(2026, 12, 15)

class PaymentsTest {

    /** 100,000 over two years at 12%, or 1% a month, on the 15th of each. */
    private fun schedule(isCalculated: Boolean = false, isLinked: Boolean = false) = LoanSchedule(
        LoanPlan(1, 10_000_000, isCalculated, isLinked),
        equalPayments(10_000_000, 24, 12_000, LocalDate.of(2026, 1, 15)).orEmpty()
            .map { it.copy(holdingId = 1) }
    )

    private fun plans(
        schedule: LoanSchedule?,
        vararg balances: BalancePoint,
        terms: LoanTerms? = null,
        borrowed: Long? = null
    ) = Plans(
        worth = worthOf(
            emptyList(),
            emptyList(),
            listOf(Holding(1, HoldingKind.Mortgage, "Track", "ILS")),
            balances.toList(),
            TODAY,
            listOfNotNull(schedule)
        ),
        loanTerms = listOfNotNull(terms),
        schedules = listOfNotNull(schedule),
        loanDetails = listOfNotNull(borrowed?.let { LoanDetails(1, it) })
    )

    private fun loan(
        schedule: LoanSchedule?,
        vararg balances: BalancePoint,
        terms: LoanTerms? = null
    ): List<Payment> = paymentsOf(plans(schedule, *balances, terms = terms), TODAY)

    private fun LoanSchedule.asOf(day: LocalDate) = BalancePoint(1, day, balanceOn(day))

    private fun payslip(
        month: LocalDate,
        vararg deposits: PayDeposit,
        employer: String = "Example Ltd",
        currency: String = "ILS"
    ) = PayslipWithDeposits(
        Payslip(
            id = month.toEpochDay(),
            employer = employer,
            month = month,
            currency = currency,
            gross = 2_000_000,
            net = 1_500_000
        ),
        deposits.toList()
    )

    private fun pension(fund: String, employee: Long = 600, employer: Long = 650) =
        PayDeposit(0, 0, DepositKind.Pension, fund, employee, employer, 833)

    private fun payment(
        day: String,
        amount: Long = 1_000,
        currency: String = "ILS",
        holding: Long = 1,
        name: String = "Loan"
    ) = LocalDate.parse(day).let {
        Payment(
            kind = PaymentKind.Loan,
            holdingId = holding,
            name = name,
            day = it,
            isDayKnown = true,
            isAhead = it > TODAY,
            amount = amount,
            currency = currency,
            parts = mapOf(PaymentPart.Principal to amount)
        )
    }

    private fun List<Payment>.found(filter: PaymentFilter) =
        filterPayments(map(::SearchablePayment), filter, TODAY)

    private fun money(rates: RateTable = RateTable.EMPTY) =
        Money(emptyList(), emptyList(), emptyList(), "ILS", rates)

    private val inDollars = money(
        RateTable(
            listOf(
                ExchangeRate(TODAY.toEpochDay(), "USD", 1.0),
                ExchangeRate(TODAY.toEpochDay(), "ILS", 3.5)
            )
        )
    )

    @Test
    fun `a schedule's payments are all there, and today's was paid already`() {
        val schedule = schedule()
        val all = loan(schedule, schedule.asOf(TODAY))
        assertEquals(schedule.payments.map { it.day }, all.map { it.day })
        assertEquals(TODAY, all.last { !it.isAhead }.day)
        assertEquals(LocalDate.of(2027, 1, 15), all.first { it.isAhead }.day)
        assertTrue(all.all { it.isDayKnown && !it.isEstimate && it.kind == PaymentKind.Mortgage })
        assertEquals(10_000_000L, all.sumOf { it.parts[PaymentPart.Principal] ?: 0L })
        assertEquals(schedule.payments.map { it.balance }, all.map { it.balance })
    }

    @Test
    fun `what was worked out or may change is an estimate, also of the past`() {
        listOf(schedule(isCalculated = true), schedule(isLinked = true)).forEach { schedule ->
            assertTrue(loan(schedule, schedule.asOf(TODAY)).all { it.isEstimate })
        }
    }

    @Test
    fun `payments of a schedule that was left are only those until then`() {
        val schedule = schedule()
        val left = LocalDate.of(2026, 6, 20)
        val followed = schedule.asOf(LocalDate.of(2026, 3, 20))
        val paidEarly = BalancePoint(1, left, 5_000_000)
        val all = loan(schedule, followed, paidEarly)
        assertEquals(6, all.size)
        assertTrue(all.all { it.day < left && !it.isAhead })
        // The rest is by its terms, from what's owed now.
        val withTerms = loan(schedule, followed, paidEarly, terms = LoanTerms(1, 470_000, 12_000))
        val ahead = withTerms.filter { it.isAhead }
        assertEquals(6, withTerms.size - ahead.size)
        assertTrue(ahead.isNotEmpty() && ahead.all { it.isEstimate && !it.isDayKnown })
        assertEquals(0L, ahead.last().balance)
    }

    @Test
    fun `by its terms alone nothing is said of the past`() {
        val old = BalancePoint(1, LocalDate.of(2026, 9, 1), 1_000_000)
        val all = loan(null, old, terms = LoanTerms(1, 100_000, 0))
        assertTrue(all.all { it.isAhead && it.day > TODAY && !it.isDayKnown && it.isEstimate })
        // Three were due since that balance, and they aren't known to have been paid.
        assertEquals(LocalDate.of(2027, 1, 1), all.first().day)
        assertTrue(loan(null, old).isEmpty())
    }

    @Test
    fun `it's known when some past payments are missing`() {
        fun isMissing(schedule: LoanSchedule?, balance: BalancePoint) =
            loanOutlooks(plans(schedule, balance), TODAY).single().hasUnknownPast
        val whole = schedule()
        assertFalse(isMissing(whole, whole.asOf(TODAY)))
        assertTrue(isMissing(null, whole.asOf(TODAY)))
        // Left in June, and stopping in October or only this month.
        val june = LocalDate.of(2026, 6, 20)
        assertTrue(isMissing(whole, BalancePoint(1, june, 5_000_000)))
        val stopped = whole.copy(payments = whole.payments.take(10))
        assertTrue(isMissing(stopped, stopped.asOf(june)))
        val lately = whole.copy(payments = whole.payments.take(12))
        assertFalse(isMissing(lately, lately.asOf(june)))
    }

    @Test
    fun `a printed schedule that begins after the loan did lacks its first payments`() {
        // Imported today, with the first payment only next month.
        val whole = schedule()
        val later = LoanSchedule(
            whole.plan.copy(opening = whole.balanceOn(TODAY)),
            whole.payments.filter { it.day > TODAY }
        )

        fun missing(schedule: LoanSchedule, borrowed: Long?) =
            loanOutlooks(plans(schedule, schedule.asOf(TODAY), borrowed = borrowed), TODAY)
                .single().let { it.hasUnknownPast to it.mayLackStart }
        assertEquals(true to false, missing(later, 10_000_000))
        // It began with what was borrowed, to within some rounding.
        assertEquals(false to false, missing(whole, 10_000_000))
        assertEquals(false to false, missing(whole, 10_000_100))
        // Nothing tells, also when an index has it owing more than was borrowed.
        assertEquals(false to true, missing(later, null))
        assertEquals(false to true, missing(later, later.plan.opening - 1_000_000))
        // One that was worked out is of the whole loan.
        assertEquals(false to false, missing(schedule(isCalculated = true), null))
    }

    @Test
    fun `a payment splits into the loan, the interest and the rest`() {
        fun one(day: String, paid: Long, interest: Long, balance: Long) =
            LoanPayment(1, LocalDate.parse(day), paid, interest, balance)
        // Paid once in three months, with a fee in the second.
        val schedule = LoanSchedule(
            LoanPlan(1, 300_000, isCalculated = false, isLinked = false),
            listOf(
                one("2026-06-01", 110_000, 10_000, 200_000),
                one("2026-09-01", 108_500, 7_000, 100_000),
                one("2027-01-01", 103_000, 3_000, 0)
            )
        )
        val [first, second, last] = loan(schedule, schedule.asOf(TODAY))
        val simple = mapOf(PaymentPart.Principal to 100_000L, PaymentPart.Interest to 10_000L)
        assertEquals(simple, first.parts)
        assertEquals(1_500L, second.parts[PaymentPart.Other])
        assertTrue(last.isAhead)
    }

    @Test
    fun `deposits are of the payslip's month and never ahead`() {
        val month = LocalDate.of(2026, 12, 1)
        val [one] = paymentsOf(Plans(payslips = listOf(payslip(month, pension("Fund")))), TODAY)
        assertEquals(PaymentKind.Pension, one.kind)
        assertEquals(month, one.day)
        assertEquals("Example Ltd", one.employer)
        assertEquals(600L + 650 + 833, one.amount)
        assertEquals(
            listOf(PaymentPart.Employee, PaymentPart.Employer, PaymentPart.Severance),
            one.parts.keys.toList()
        )
        assertFalse(one.isDayKnown || one.isAhead || one.isEstimate)
        assertNull(one.balance)
    }

    @Test
    fun `a fund is one however it's written, and two loans may share a name`() {
        val written = listOf("Fund \"A\"", "Fund A", "Fund B").mapIndexed { index, name ->
            payslip(LocalDate.of(2026, index + 1, 1), pension(name))
        }
        val funds = paymentsOf(Plans(payslips = written), TODAY).map { it.source }
        assertEquals(funds[0], funds[1])
        assertEquals(2, funds.distinct().size)
        val loans = listOf(payment("2026-01-01", holding = 1), payment("2026-01-01", holding = 2))
        assertEquals(2, loans.distinctBy { it.source }.size)
    }

    @Test
    fun `the past begins with the last one and what's ahead with the next`() {
        val days = listOf("2026-10-01", "2026-11-01", "2027-01-01", "2027-02-01")
            .map { payment(it) }

        fun found(filter: PaymentFilter) = days.found(filter).map(days::indexOf)
        assertEquals(listOf(1, 0), found(PaymentFilter(time = PaymentTime.Past)))
        assertEquals(listOf(2, 3), found(PaymentFilter(time = PaymentTime.Ahead)))
        assertEquals(listOf(0, 1, 2, 3), found(PaymentFilter()))
        assertEquals(listOf(3, 2, 1, 0), found(PaymentFilter(chosenOrder = TxnOrder.Newest)))
    }

    @Test
    fun `payments are found by name, employer and amount`() {
        val slip = payslip(LocalDate.of(2026, 11, 1), pension("Study"), employer = "Acme")
        val all = paymentsOf(Plans(payslips = listOf(slip)), TODAY) +
            payment("2026-11-02", amount = 123_450, name = "Car loan")

        fun names(text: String) = all.found(PaymentFilter(text)).map { it.name }
        assertEquals(listOf("Study"), names(" ACME "))
        assertEquals(listOf("Car loan"), names("car"))
        assertEquals(listOf("Car loan"), names("1,234.5"))
        assertEquals(emptyList<String>(), names("234"))
        assertEquals(2, names("").size)
    }

    @Test
    fun `a payment is found by what its kind is called too`() {
        val month = LocalDate.of(2026, 11, 1)
        val study = PayDeposit(0, 0, DepositKind.StudyFund, "Fund B", 100, 300, 0)
        val all = paymentsOf(Plans(payslips = listOf(payslip(month, pension(""), study))), TODAY)
            .map(::SearchablePayment)
        val names = mapOf(PaymentKind.Pension to "Pension", PaymentKind.StudyFund to "Study fund")

        fun kindsOf(text: String) =
            filterPayments(all, PaymentFilter(text = text), TODAY, names).map { it.kind }
        assertEquals(listOf(PaymentKind.Pension), kindsOf("pension"))
        assertEquals(listOf(PaymentKind.StudyFund), kindsOf("Study"))
        assertEquals(emptyList<PaymentKind>(), kindsOf("Loan"))
        assertEquals(2, kindsOf("").size)
    }

    @Test
    fun `each filter narrows the list`() {
        val slips = listOf("Acme", "Other").map {
            payslip(LocalDate.of(2026, 11, 1), pension("Fund"), employer = it)
        }
        val loan = payment("2027-01-10", amount = 50_000)
        val all = paymentsOf(Plans(payslips = slips), TODAY) + loan

        fun count(filter: PaymentFilter) = all.found(filter).size
        assertEquals(2, count(PaymentFilter(kinds = setOf(PaymentKind.Pension))))
        assertEquals(1, count(PaymentFilter(sources = setOf(loan.source))))
        val acme = PaymentFilter().with(PaymentLabel.Employer, setOf("acme"))
        assertEquals(1, count(acme))
        // Nobody's are left out of a person's.
        assertEquals(0, count(acme.with(PaymentLabel.Owner, setOf("dana"))))
        assertEquals(PaymentFilter(), acme.with(PaymentLabel.Employer, emptySet()))
        assertEquals(1, count(PaymentFilter(atLeast = 50_000)))
        assertEquals(2, count(PaymentFilter(atMost = 49_999)))
        assertEquals(1, count(PaymentFilter(period = TxnPeriod(PeriodKind.NextMonth))))
        assertEquals(1, count(PaymentFilter(period = TxnPeriod(PeriodKind.NextYear))))
        assertEquals(2, count(PaymentFilter(period = TxnPeriod(PeriodKind.Year, year = 2026))))
    }

    @Test
    fun `a period that a time has nothing in is dropped with it`() {
        val next = PaymentFilter(period = TxnPeriod(PeriodKind.NextYear))
        assertEquals(PeriodKind.NextYear, next.at(PaymentTime.Ahead).period.kind)
        assertEquals(PeriodKind.All, next.at(PaymentTime.Past).period.kind)
        assertFalse(PeriodKind.LastMonth in PaymentTime.Ahead.periods)
        assertFalse(PeriodKind.Month in PaymentTime.All.periods)
    }

    @Test
    fun `one without a rate isn't hidden by an amount, and is the last by size`() {
        val all = listOf(
            payment("2026-01-01", 900_000, "GBP"),
            payment("2026-02-01", 1_000),
            payment("2026-03-01", 1_000, "USD")
        )
        val searchable = inDollars.searchable(all, TODAY)
        assertEquals(listOf(null, 1_000L, 3_500L), searchable.map { it.size })
        val filter = PaymentFilter(atLeast = 2_000, chosenOrder = TxnOrder.Largest)
        assertTrue(filter.comparesAmounts)
        assertEquals(
            listOf("USD", "GBP"),
            filterPayments(searchable, filter, TODAY).map { it.currency }
        )
    }

    @Test
    fun `totals are in the payments' own currency when it's one`() {
        val dollars = listOf(payment("2026-01-01", 1_000, "USD"), payment("2026-02-01", 500, "USD"))
        val own = money().totalsOf(dollars, TODAY)
        assertEquals("USD" to 1_500L, own.currency to own.total)
        assertEquals(0, own.unconverted)
        assertFalse(own.isConverted)
        val mixed = dollars + payment("2026-03-01", 100) + payment("2026-04-01", 7, "GBP")
        val inMain = inDollars.totalsOf(mixed, TODAY)
        assertEquals("ILS" to 5_350L, inMain.currency to inMain.total)
        assertEquals(mapOf(PaymentPart.Principal to 5_350L), inMain.parts)
        assertEquals(1, inMain.unconverted)
        assertTrue(inMain.isConverted)
    }

    @Test
    fun `one loan is grouped by year and several by month`() {
        val one = listOf("2026-11-01", "2026-12-01", "2027-01-01").map { payment(it) }
        assertEquals(listOf(2026, 2027), groupPayments(one, byTime = true).map { it.year })
        val several = one + payment("2027-01-05", holding = 2)
        assertEquals(
            listOf(YearMonth.of(2026, 11), YearMonth.of(2026, 12), YearMonth.of(2027, 1)),
            groupPayments(several, byTime = true).map { it.month }
        )
        assertEquals(listOf(several), groupPayments(several, byTime = false).map { it.payments })
        assertTrue(groupPayments(emptyList(), byTime = false).isEmpty())
    }

    @Test
    fun `payments are found by what the bank tells of them`() {
        val missing = payment("2026-10-01").copy(inBank = InBank(BankSign.Missing))
        val all = listOf(payment("2026-09-01"), missing, payment("2027-01-01"))
        val filter = PaymentFilter(signs = setOf(BankSign.Missing))
        assertEquals(listOf(missing), all.found(filter))
        // Nothing is told of what's ahead, so it would leave nothing.
        assertEquals(1, all.found(filter.at(PaymentTime.Ahead)).size)
        assertEquals(listOf(missing), all.found(filter.at(PaymentTime.Past)))
    }
}
