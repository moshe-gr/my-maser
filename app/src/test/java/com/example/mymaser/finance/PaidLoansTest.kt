package com.example.mymaser.finance

import com.example.mymaser.currency.RateTable
import com.example.mymaser.finance.data.Account
import com.example.mymaser.finance.data.BalancePoint
import com.example.mymaser.finance.data.Holding
import com.example.mymaser.finance.data.HoldingKind
import com.example.mymaser.finance.data.LoanPayment
import com.example.mymaser.finance.data.LoanPlan
import com.example.mymaser.finance.data.LoanTerms
import com.example.mymaser.finance.data.Statement
import com.example.mymaser.finance.data.Txn
import com.example.mymaser.finance.domain.BankSign
import com.example.mymaser.finance.domain.BankSign.Different
import com.example.mymaser.finance.domain.BankSign.Found
import com.example.mymaser.finance.domain.BankSign.Missing
import com.example.mymaser.finance.domain.BankSign.NoStatement
import com.example.mymaser.finance.domain.Category
import com.example.mymaser.finance.domain.LoanSchedule
import com.example.mymaser.finance.domain.Money
import com.example.mymaser.finance.domain.Payment
import com.example.mymaser.finance.domain.PaymentFilter
import com.example.mymaser.finance.domain.PaymentTime
import com.example.mymaser.finance.domain.Plans
import com.example.mymaser.finance.domain.SearchablePayment
import com.example.mymaser.finance.domain.SortedTxn
import com.example.mymaser.finance.domain.filterPayments
import com.example.mymaser.finance.domain.inBank
import com.example.mymaser.finance.domain.paymentsOf
import com.example.mymaser.finance.domain.toLookInto
import com.example.mymaser.finance.domain.worthOf
import com.example.mymaser.finance.statement.StatementKind
import java.time.LocalDate
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val TODAY = LocalDate.of(2026, 12, 15)
private const val BANK = 1L
private const val OTHER_BANK = 2L

/** All of it invented. */
class PaidLoansTest {
    private var lastId = 0L

    /** Out of the bank on [day] of this year, as `09-10`. */
    private fun line(
        day: String,
        amount: Long,
        category: Category? = Category.Loans,
        account: Long = BANK,
        currency: String = "ILS",
        kind: StatementKind = StatementKind.Bank
    ) = SortedTxn(
        Txn(
            id = ++lastId,
            accountId = account,
            statementId = account,
            day = LocalDate.parse("2026-$day"),
            amount = -amount,
            currency = currency,
            description = "Line"
        ),
        kind,
        category
    )

    private fun statement(from: String, until: String, account: Long = BANK) = Statement(
        id = ++lastId,
        accountId = account,
        firstDay = LocalDate.parse("2026-$from"),
        lastDay = LocalDate.parse("2026-$until"),
        documentHash = "",
        importedOn = TODAY
    )

    private val wholeYear = listOf(statement("01-01", "12-15"))

    private fun money(lines: List<SortedTxn>, statements: List<Statement> = wholeYear) = Money(
        lines,
        listOf(BANK, OTHER_BANK).map { Account(it, StatementKind.Bank, "Bank $it", null, "ILS") },
        statements,
        "ILS",
        RateTable.EMPTY
    )

    /** Without interest, paid once a month from [from] on until next year. */
    private fun schedule(
        id: Long,
        payment: Long,
        from: String = "09-10",
        isLinked: Boolean = false
    ): LoanSchedule {
        val first = LocalDate.parse("2026-$from")
        return LoanSchedule(
            LoanPlan(id, payment * 12, isCalculated = false, isLinked = isLinked),
            List(12) {
                LoanPayment(id, first.plusMonths(it.toLong()), payment, 0, payment * (11 - it))
            }
        )
    }

    private fun plans(
        schedules: List<LoanSchedule>,
        mortgage: String? = null,
        terms: List<LoanTerms> = emptyList(),
        balances: List<BalancePoint> = emptyList()
    ): Plans {
        val ids = schedules.map { it.plan.holdingId } + terms.map { it.holdingId }
        val holdings = ids.distinct()
            .map { Holding(it, HoldingKind.Loan, "Loan $it", "ILS", partOf = mortgage) }
        val known = schedules.map {
            BalancePoint(it.plan.holdingId, TODAY, it.balanceOn(TODAY))
        }.filter { one -> balances.none { it.holdingId == one.holdingId } } + balances
        return Plans(
            worth = worthOf(emptyList(), emptyList(), holdings, known, TODAY, schedules),
            loanTerms = terms,
            schedules = schedules
        )
    }

    /** The loans with these [ids] are the tracks of one mortgage. */
    private fun Plans.withMortgage(name: String, vararg ids: Long) = copy(
        worth = worth.map { one ->
            val holding = one.holding
            if (holding?.id in ids.toList()) {
                one.copy(holding = holding?.copy(partOf = name))
            } else {
                one
            }
        }
    )

    private fun Money.past(plans: Plans): List<Payment> =
        inBank(paymentsOf(plans, TODAY), plans, TODAY).filter { !it.isAhead }

    /** What's said of each past payment of the loan. */
    private fun List<Payment>.signs(loan: Long = 1): List<BankSign?> =
        filter { it.holdingId == loan }.map { it.inBank?.sign }

    private fun signs(
        vararg lines: SortedTxn,
        statements: List<Statement> = wholeYear,
        schedule: LoanSchedule = schedule(1, 100_000)
    ) = money(lines.toList(), statements).past(plans(listOf(schedule))).signs()

    @Test
    fun `a payment is found some days later too, but not weeks`() {
        val lines = arrayOf(
            line("09-10", 100_000),
            // Over a weekend, and a little early.
            line("10-13", 100_000),
            line("11-08", 100_000)
        )
        assertEquals(listOf(Found, Found, Found, Missing), signs(*lines))
        val late = line("12-01", 100_000)
        assertEquals(listOf(Found, Found, Found, Missing), signs(*lines, late))
    }

    @Test
    fun `each opens the line it was paid by, and what's ahead says nothing`() {
        val lines = listOf(line("09-10", 100_000), line("10-10", 100_000))
        val plans = plans(listOf(schedule(1, 100_000)))
        val all = money(lines).inBank(paymentsOf(plans, TODAY), plans, TODAY)
        assertEquals(12, all.size)
        assertEquals(lines.map { it.txn }, all.mapNotNull { it.inBank?.txn })
        assertTrue(all.filter { it.isAhead }.all { it.inBank == null })
    }

    @Test
    fun `one line pays all the tracks of a mortgage`() {
        val tracks = plans(
            listOf(schedule(1, 100_000), schedule(2, 50_000), schedule(3, 20_000)),
            mortgage = "Home"
        )
        val past = money(
            listOf(
                line("09-10", 170_000, Category.Mortgage),
                // Here each by itself.
                line("10-10", 100_000),
                line("10-10", 50_000),
                line("10-10", 20_000),
                line("11-10", 171_500)
            )
        ).past(tracks)
        listOf(1L, 2L, 3L).forEach {
            assertEquals(listOf(Found, Found, Different, Missing), past.signs(it))
        }
        val together = past.map { it.day.monthValue to it.inBank?.isTogether }.distinct()
        assertEquals(listOf(9 to true, 10 to false, 11 to true, 12 to false), together)
        // Loans that aren't of one mortgage aren't paid together.
        val apart = tracks.copy(
            worth = tracks.worth.map { one ->
                one.copy(holding = one.holding?.copy(partOf = null))
            }
        )
        assertNull(money(listOf(line("09-10", 170_000))).past(apart).signs(1).first())
    }

    @Test
    fun `a line that's a little off for a mortgage isn't of its largest track alone`() {
        val tracks = plans(listOf(schedule(1, 300_000), schedule(2, 4_000)), mortgage = "Home")
        // Nearer to the first track than to both together.
        val past = money(listOf(line("09-10", 301_000))).past(tracks)
        listOf(1L, 2L).forEach { assertEquals(Different, past.signs(it).first()) }
    }

    @Test
    fun `one line that may have paid either of two loans pays neither`() {
        val two = plans(listOf(schedule(1, 100_000), schedule(2, 100_000)))
        val one = money(listOf(line("09-10", 100_000))).past(two)
        assertEquals(List(4) { null }, one.signs(1))
        assertEquals(List(4) { null }, one.signs(2))
        // Both were paid when there are two, whichever is whose.
        val both = money(
            listOf(line("09-10", 100_000), line("09-11", 100_000), line("10-10", 100_000))
        ).past(two)
        listOf(1L, 2L).forEach {
            assertEquals(listOf(Found, null, Missing, Missing), both.signs(it))
        }
        assertEquals(2, both.mapNotNull { it.inBank?.txn }.distinct().size)
    }

    @Test
    fun `the nearest day tells two equal loans apart`() {
        val two = plans(listOf(schedule(1, 100_000), schedule(2, 100_000, from = "09-12")))
        val past = money(listOf(line("09-12", 100_000))).past(two)
        assertNull(past.signs(1).first())
        assertEquals(Found, past.signs(2).first())
    }

    @Test
    fun `a different amount counts only when it's nearly the same and of a loan`() {
        assertEquals(Different, signs(line("09-10", 104_000)).first())
        assertEquals(Different, signs(line("09-10", 96_000)).first())
        assertNull(signs(line("09-10", 106_000)).first())
        assertNull(signs(line("09-10", 104_000, category = null)).first())
        // The bank rounds otherwise.
        assertEquals(Found, signs(line("09-10", 100_040)).first())
        assertNull(signs(line("09-10", 100_040, category = null)).first())
    }

    @Test
    fun `a nearly equal amount that fits two loans is of neither`() {
        val two = plans(listOf(schedule(1, 100_000), schedule(2, 103_000)))
        val past = money(listOf(line("09-10", 101_000))).past(two)
        assertNull(past.signs(1).first())
        assertNull(past.signs(2).first())
    }

    @Test
    fun `only a bank's line that's of a loan or of nothing known pays one`() {
        assertEquals(Found, signs(line("09-10", 100_000, category = null)).first())
        assertEquals(Found, signs(line("09-10", 100_000, Category.Mortgage)).first())
        assertNull(signs(line("09-10", 100_000, Category.Home)).first())
        assertNull(signs(line("09-10", 100_000, currency = "USD")).first())
        assertNull(signs(line("09-10", 100_000, kind = StatementKind.Card)).first())
        assertNull(signs(line("09-10", -100_000)).first())
    }

    @Test
    fun `one that says it's of a loan goes before a nearer one that doesn't`() {
        val loan = line("09-13", 100_000)
        val past = money(listOf(line("09-10", 100_000, category = null), loan))
            .past(plans(listOf(schedule(1, 100_000))))
        assertEquals(loan.txn, past.first().inBank?.txn)
    }

    @Test
    fun `without a statement for the time it isn't said to be missing`() {
        val lines = arrayOf(line("09-10", 100_000), line("11-10", 100_000))
        val apart = listOf(statement("09-01", "09-30"), statement("11-01", "12-12"))
        // It may still come after the last day there is.
        assertEquals(
            listOf(Found, NoStatement, Found, NoStatement),
            signs(*lines, statements = apart)
        )
        // Another account's tells nothing of the one that pays the loan.
        val other = statement("01-01", "12-15", OTHER_BANK)
        assertEquals(
            listOf(Found, NoStatement, Found, NoStatement),
            signs(*lines, statements = apart + other)
        )
        // Some quiet days between two aren't a gap.
        val following = listOf(statement("09-01", "10-08"), statement("10-12", "12-15"))
        assertEquals(Missing, signs(*lines, statements = following)[1])
    }

    @Test
    fun `nothing is said to be missing before the first that was found`() {
        assertEquals(listOf(null, null, Found, Missing), signs(line("11-10", 100_000)))
        assertEquals(List(4) { null }, signs(line("11-20", 5_000)))
        assertEquals(List(4) { null }, signs())
        val later = listOf(statement("11-01", "12-15"))
        assertEquals(
            listOf(NoStatement, NoStatement, Found, Missing),
            signs(line("11-10", 100_000), statements = later)
        )
    }

    @Test
    fun `an estimate isn't missing when a loan was paid then with another amount`() {
        val linked = schedule(1, 100_000, isLinked = true)
        val lines = arrayOf(line("09-10", 100_000), line("10-10", 120_000))
        assertEquals(listOf(Found, null, Missing, Missing), signs(*lines, schedule = linked))
        assertEquals(listOf(Found, Missing, Missing, Missing), signs(*lines))
    }

    @Test
    fun `by its terms a loan has the past payments that the bank tells of`() {
        val balance = listOf(BalancePoint(1, TODAY, 1_000_000), BalancePoint(2, TODAY, 1_000_000))
        val terms = listOf(LoanTerms(1, 100_000, 0), LoanTerms(2, 200_000, 0))
        val lines = listOf(
            line("08-10", 98_000),
            line("09-10", 100_000),
            line("09-10", 200_000, Category.Mortgage),
            // Nothing tells that these are of a loan, or of these two.
            line("10-10", 100_000, category = null),
            line("10-10", 150_000)
        )
        val past = money(lines).past(plans(emptyList(), terms = terms, balances = balance))
        assertEquals(
            listOf(98_000L, 100_000L),
            past.filter { it.holdingId == 1L }.map { it.amount }
        )
        assertEquals(listOf(200_000L), past.filter { it.holdingId == 2L }.map { it.amount })
        assertTrue(past.all { it.isDayKnown && !it.isEstimate && it.parts.isEmpty() })
        assertTrue(past.all { it.inBank?.isOnlySource == true && it.inBank?.sign == Found })
        // Two of the same payment can't be told apart.
        val same = terms.map { it.copy(payment = 100_000) }
        val none = money(lines).past(plans(emptyList(), terms = same, balances = balance))
        assertTrue(none.isEmpty())
    }

    @Test
    fun `since a loan left its schedule the bank tells what was paid`() {
        val left = listOf(
            BalancePoint(1, LocalDate.of(2026, 9, 15), 1_100_000),
            BalancePoint(1, LocalDate.of(2026, 10, 1), 500_000)
        )
        val plans = plans(
            listOf(schedule(1, 100_000)),
            terms = listOf(LoanTerms(1, 80_000, 0)),
            balances = left
        )
        val lines = listOf(line("09-10", 100_000), line("09-20", 80_000), line("10-10", 80_000))
        val past = money(lines).past(plans)
        assertEquals(listOf(100_000L, 80_000L), past.map { it.amount })
        assertEquals(listOf(false, true), past.map { it.inBank?.isOnlySource })
        // One that's followed knows its own days.
        val followed = plans(listOf(schedule(1, 100_000)), terms = listOf(LoanTerms(1, 80_000, 0)))
        assertEquals(4, money(lines).past(followed).size)
    }

    @Test
    fun `only what's lately wrong is to look into, and no estimate that differs`() {
        val lines = listOf(line("09-10", 100_000), line("10-10", 101_000), line("11-10", 100_000))

        fun days(isLinked: Boolean, today: LocalDate = TODAY) = toLookInto(
            money(lines).past(plans(listOf(schedule(1, 100_000, isLinked = isLinked)))),
            today
        ).map { it.day.monthValue }
        assertEquals(listOf(10, 12), days(isLinked = false))
        assertEquals(listOf(12), days(isLinked = true))
        assertEquals(listOf(12), days(isLinked = false, today = TODAY.plusMonths(1)))
    }

    @Test
    fun `a nearer line is left to the loan that has no other`() {
        fun past(second: String, vararg days: String) = money(
            listOf(line("09-10", 100_000), line("09-$second", 100_000)) +
                days.map { line(it, 100_000) }
        ).past(plans(listOf(schedule(1, 100_000), schedule(2, 100_000, from = "09-$second"))))
        // The 12th is as near to both, and then the 11th is nearer to the first.
        listOf(past("14", "10-05", "10-12"), past("14", "10-06", "10-11")).forEach { past ->
            assertEquals(Found, past.signs(1)[1])
            assertEquals(Found, past.signs(2)[1])
            val [first, second] = listOf(1L, 2L).map { id ->
                past.filter { it.holdingId == id }[1].inBank?.txn?.day ?: LocalDate.MIN
            }
            assertTrue(first < second)
        }
    }

    @Test
    fun `a line that may be of a loan without a schedule isn't surely of one with it`() {
        val plans = plans(
            listOf(schedule(1, 100_000)),
            terms = listOf(LoanTerms(2, 100_000, 0)),
            balances = listOf(BalancePoint(2, TODAY, 1_000_000))
        )
        val one = money(listOf(line("09-10", 100_000))).past(plans)
        assertNull(one.signs(1).first())
        assertEquals(emptyList<BankSign?>(), one.signs(2))
        // Two lines pay both, the one of the day being of the schedule.
        val both = money(listOf(line("09-10", 100_000), line("09-20", 100_000))).past(plans)
        assertEquals(Found, both.signs(1).first())
        assertEquals(listOf(Found), both.signs(2))
        // What's exactly one loan's isn't nearly the other's.
        val nearly = plans.copy(loanTerms = listOf(LoanTerms(2, 103_000, 0)))
        val exact = money(listOf(line("09-10", 103_000))).past(nearly)
        assertNull(exact.signs(1).first())
        assertEquals(listOf(Found), exact.signs(2))
    }

    @Test
    fun `nothing is paid for a loan after it was paid off`() {
        fun days(vararg balances: Pair<String, Long>) = money(
            listOf("08-10", "10-01", "11-10").map { line(it, 100_000) }
        ).past(
            plans(
                emptyList(),
                terms = listOf(LoanTerms(1, 100_000, 0)),
                balances = balances.map { [day, owed] ->
                    BalancePoint(1, LocalDate.parse("2026-$day"), owed)
                }
            )
        ).map { it.day.monthValue }
        assertEquals(listOf(8, 10), days("10-01" to 0L))
        assertEquals(listOf(8, 10, 11), days("10-01" to 0L, "11-01" to 500_000L))
    }

    @Test
    fun `it isn't missing when it may have been paid before the statement begins`() {
        val statements = listOf(statement("09-01", "09-30"), statement("11-01", "12-15"))

        fun november(day: String) = signs(
            line(day, 100_000),
            statements = statements,
            schedule = schedule(1, 100_000, from = day)
        )[2]
        assertEquals(NoStatement, november("09-02"))
        assertEquals(Missing, november("09-08"))
    }

    @Test
    fun `the page of payments to check has those that were counted`() {
        val lines = listOf(line("08-10", 100_000), line("11-10", 101_000))
        val linked = schedule(1, 100_000, from = "08-10", isLinked = true)
        val other = schedule(2, 300_000, from = "08-10")
        val past = money(lines + line("08-10", 300_000)).past(plans(listOf(linked, other)))
        val filter = PaymentFilter(time = PaymentTime.Past, isToCheck = true)
        val shown = filterPayments(past.map(::SearchablePayment), filter, TODAY)
        assertEquals(toLookInto(past, TODAY).toSet(), shown.toSet())
        assertTrue(shown.isNotEmpty() && shown.size < past.count { it.inBank?.sign != Found })
        assertFalse(filter.at(PaymentTime.Ahead).isToCheck)
    }

    @Test
    fun `a month with nothing to pay isn't missing`() {
        val whole = schedule(1, 100_000)
        val grace = whole.payments[1].copy(payment = 0, balance = whole.payments[0].balance)
        val schedule =
            whole.copy(payments = whole.payments.map { if (it.day == grace.day) grace else it })
        assertEquals(
            listOf(Found, null, Missing, Missing),
            signs(line("09-10", 100_000), schedule = schedule)
        )
    }

    @Test
    fun `three equal loans that are each paid late are all found`() {
        val three = plans(
            listOf("09-10", "09-15", "09-20").mapIndexed { index, day ->
                schedule(index + 1L, 100_000, from = day)
            }
        )
        val lines = listOf("09-13", "09-18", "09-23", "10-13", "10-18", "10-23")
        val past = money(lines.map { line(it, 100_000) }).past(three)
        listOf(1L, 2L, 3L).forEach {
            assertEquals(listOf(Found, Found), past.signs(it).take(2))
        }
    }

    @Test
    fun `one line that may have paid any of three loans pays none`() {
        val three = plans(List(3) { schedule(it + 1L, 100_000) })
        val lines = List(3) { line("09-10", 100_000) } + line("10-10", 100_000)
        val past = money(lines).past(three)
        listOf(1L, 2L, 3L).forEach {
            assertEquals(listOf(Found, null, Missing), past.signs(it).take(3))
        }
    }

    @Test
    fun `which of two equal loans was paid isn't known when a third has the other line`() {
        val three = plans(
            listOf(
                schedule(1, 100_000),
                schedule(2, 100_000),
                schedule(3, 100_000, from = "09-14")
            )
        )
        val lines = listOf("09-10", "09-10", "09-14", "10-10", "10-14")
        val past = money(lines.map { line(it, 100_000) }).past(three)
        listOf(1L, 2L).forEach { assertEquals(listOf(Found, null), past.signs(it).take(2)) }
        assertEquals(listOf(Found, Found), past.signs(3).take(2))
    }

    @Test
    fun `a line that's for a loan as large as a track leaves the mortgage its own`() {
        val home = plans(
            listOf(schedule(1, 100_000), schedule(2, 50_000), schedule(3, 100_000))
        ).withMortgage("Home", 1, 2)

        fun check(plans: Plans, day: String, amount: Long, sign: BankSign): List<Payment> {
            val past = money(listOf(line("09-10", 100_000), line(day, amount))).past(plans)
            listOf(1L, 2L).forEach { assertEquals(sign, past.signs(it).first()) }
            assertTrue(past.filter { it.holdingId != 3L }.take(2).all { it.inBank!!.isTogether })
            return past
        }
        assertEquals(Found, check(home, "09-11", 150_000, Found).signs(3).first())
        assertEquals(Found, check(home, "09-10", 151_500, Different).signs(3).first())
        // It has only terms, or isn't known at all.
        val tracks = listOf(schedule(1, 100_000), schedule(2, 50_000))
        val byTerms = plans(
            tracks,
            terms = listOf(LoanTerms(3, 100_000, 0)),
            balances = listOf(BalancePoint(3, TODAY, 1_000_000))
        ).withMortgage("Home", 1, 2)
        assertEquals(listOf(Found), check(byTerms, "09-11", 150_000, Found).signs(3))
        check(plans(tracks, mortgage = "Home"), "09-11", 150_000, Found)
    }

    @Test
    fun `tracks that each have a line of their own leave the sum of them to another loan`() {
        val home = plans(
            listOf(schedule(1, 100_000), schedule(2, 50_000), schedule(3, 150_000))
        ).withMortgage("Home", 1, 2)
        val past = money(
            listOf(100_000L, 50_000L, 150_000L).map { line("09-10", it) }
        ).past(home)
        listOf(1L, 2L, 3L).forEach { assertEquals(Found, past.signs(it).first()) }
        assertTrue(past.none { it.inBank?.isTogether == true && it.day.monthValue == 9 })
    }

    @Test
    fun `when another loan has the line for all the tracks each looks for its own`() {
        val home = plans(
            listOf(
                schedule(1, 100_000),
                schedule(2, 50_000),
                schedule(3, 150_000, from = "09-12")
            )
        ).withMortgage("Home", 1, 2)
        val each = listOf(line("09-10", 100_000), line("09-10", 50_000), line("09-12", 150_000))
        val past = money(each + line("10-10", 100_000) + line("10-12", 150_000)).past(home)
        assertEquals(listOf(Found, Found), past.signs(1).take(2))
        assertEquals(listOf(Found, Missing), past.signs(2).take(2))
        assertEquals(listOf(Found, Found), past.signs(3).take(2))
        // It's as near to the mortgage, so any of them may have been paid.
        val near = money(each + line("10-10", 100_000) + line("10-11", 150_000)).past(home)
        listOf(1L, 2L, 3L).forEach { assertNull(near.signs(it)[1]) }
    }

    @Test
    fun `a line for one track isn't a little less than the whole mortgage`() {
        val tracks = plans(listOf(schedule(1, 100_000), schedule(2, 3_000)), mortgage = "Home")
        val past = money(
            listOf(line("09-10", 103_000), line("10-10", 100_000))
        ).past(tracks)
        assertEquals(listOf(Found, Found), past.signs(1).take(2))
        assertEquals(listOf(Found, Missing), past.signs(2).take(2))
    }

    @Test
    fun `after a schedule that was cut short the bank tells what was paid`() {
        val whole = schedule(1, 100_000, from = "06-10")
        val cut = whole.copy(payments = whole.payments.take(3))
        val terms = LoanTerms(1, 100_000, 0)
        val plans = plans(listOf(cut), terms = listOf(terms))
        val days = listOf("06-10", "07-10", "08-10", "08-14", "09-10", "10-10", "11-10")
        val lines = days.map { line(it, 100_000) }
        val past = money(lines).past(plans)
        assertEquals(listOf(6, 7, 8, 9, 10, 11), past.map { it.day.monthValue })
        assertEquals(List(3) { false } + List(3) { true }, past.map { it.inBank?.isOnlySource })
        // They may be of either of two that go by the same terms.
        val two = plans(
            listOf(cut),
            terms = listOf(terms, terms.copy(holdingId = 2)),
            balances = listOf(BalancePoint(2, TODAY, 1_000_000))
        )
        assertTrue(money(lines.drop(4)).past(two).none { it.inBank != null })
        // While there's more of the schedule ahead, only that tells what's paid.
        val ahead = whole.copy(payments = whole.payments.take(8))
        val known = plans(listOf(ahead), terms = listOf(terms))
        assertTrue(money(lines).past(known).none { it.inBank?.isOnlySource == true })
        // Paid every three months, it doesn't go on by what the terms say of a month.
        val seldom = whole.copy(
            payments = whole.payments.take(3).mapIndexed { index, one ->
                one.copy(day = LocalDate.of(2026, 1, 10).plusMonths(index * 3L))
            }
        )
        val quarterly = plans(listOf(seldom), terms = listOf(terms))
        assertTrue(money(lines).past(quarterly).none { it.inBank?.isOnlySource == true })
    }

    @Test
    fun `when it isn't known which loans were paid, no line is surely the third's`() {
        val plans = plans(
            listOf(schedule(1, 100_000), schedule(2, 100_000)),
            terms = listOf(LoanTerms(3, 100_000, 0)),
            balances = listOf(BalancePoint(3, TODAY, 1_000_000))
        )
        val past = money(listOf(line("09-10", 100_000), line("09-12", 100_000))).past(plans)
        assertTrue(past.none { it.inBank != null })
        assertEquals(emptyList<BankSign?>(), past.signs(3))
    }

    /** The line that pays [payments] some days before or after it's due. */
    private fun Random.lineFor(vararg payments: Payment) = line(
        "${payments.first().day.plusDays(nextLong(-5, 6))}".drop(5),
        payments.sumOf { it.amount },
        category = if (nextInt(4) == 0) null else Category.Loans
    )

    @Test
    fun `of loans that were all paid within some days none is missing`() {
        val random = Random(1)
        repeat(1_000) { round ->
            val loans = List(random.nextInt(2, 5)) {
                schedule(it + 1L, 100_000, from = "09-%02d".format(random.nextInt(6, 26)))
            }
            val plans = plans(loans)
            val [first, later] = paymentsOf(plans, TODAY).filter { !it.isAhead }
                .partition { it.day.monthValue == 9 }
            val paid = (first + later).map { random.lineFor(it) }
            val signs = money(paid).past(plans).map { it.inBank?.sign }
            assertEquals("Round $round", setOf(Found), signs.toSet())
            // Were they not paid, it would be said.
            assertTrue(Missing in money(paid.take(first.size)).past(plans).map { it.inBank?.sign })
        }
    }

    @Test
    fun `beside mortgages paid in one line or in several all are found too`() {
        val random = Random(2)

        fun day() = "09-%02d".format(random.nextInt(6, 26))
        repeat(1_000) { round ->
            val [home, flat] = listOf(day(), day())
            val tracks = listOf(schedule(1, 100_000, home), schedule(2, 50_000, home)) +
                listOf(schedule(3, 100_000, flat), schedule(4, 50_000, flat))
            // Each is as much as a track or as a whole mortgage.
            val loans = List(random.nextInt(4)) {
                schedule(it + 5L, listOf(50_000L, 100_000L, 150_000L).random(random), day())
            }
            val plans = plans(tracks + loans).withMortgage("Home", 1, 2).withMortgage("Flat", 3, 4)
            val paid = paymentsOf(plans, TODAY).filter { !it.isAhead }
                .groupBy { it.day to (it.mortgage ?: it.source) }.values.flatMap { all ->
                    if (random.nextBoolean()) {
                        listOf(random.lineFor(*all.toTypedArray()))
                    } else {
                        all.map { random.lineFor(it) }
                    }
                }
            val signs = money(paid).past(plans).map { it.inBank?.sign }
            assertEquals("Round $round", setOf(Found), signs.toSet())
        }
    }

    @Test
    fun `what was paid on its day isn't missing because others weren't paid`() {
        val random = Random(3)
        repeat(1_000) { round ->
            // Often of the same day.
            val loans = List(4) {
                schedule(it + 1L, 100_000, from = listOf("09-10", "09-12", "09-14").random(random))
            }
            val plans = plans(loans)
            val [paid, unpaid] = paymentsOf(plans, TODAY).filter { !it.isAhead }
                .partition { it.day.monthValue == 9 || random.nextInt(3) > 0 }
            val past = money(paid.map { line("${it.day}".drop(5), it.amount) }).past(plans)
            val missing = past.filter { it.inBank?.sign == Missing }
                .map { it.holdingId to it.day }
            assertTrue("Round $round", unpaid.map { it.holdingId to it.day }.containsAll(missing))
        }
    }

    @Test
    fun `without the bank nothing changes`() {
        val plans = plans(listOf(schedule(1, 100_000)))
        val all = paymentsOf(plans, TODAY)
        assertEquals(all, money(emptyList()).inBank(all, plans, TODAY))
        assertFalse(all.any { it.inBank != null })
    }
}
