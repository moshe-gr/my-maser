package com.example.mymaser.finance

import com.example.mymaser.currency.ExchangeRate
import com.example.mymaser.currency.RateTable
import com.example.mymaser.finance.data.Account
import com.example.mymaser.finance.data.BalancePoint
import com.example.mymaser.finance.data.Budget
import com.example.mymaser.finance.data.Goal
import com.example.mymaser.finance.data.Holding
import com.example.mymaser.finance.data.HoldingKind
import com.example.mymaser.finance.data.LoanPayment
import com.example.mymaser.finance.data.LoanPlan
import com.example.mymaser.finance.data.LoanTerms
import com.example.mymaser.finance.data.Statement
import com.example.mymaser.finance.data.Txn
import com.example.mymaser.finance.domain.BUDGET_CATEGORIES
import com.example.mymaser.finance.domain.BudgetUse
import com.example.mymaser.finance.domain.Category
import com.example.mymaser.finance.domain.GoalState
import com.example.mymaser.finance.domain.LoanForecast
import com.example.mymaser.finance.domain.LoanSchedule
import com.example.mymaser.finance.domain.Money
import com.example.mymaser.finance.domain.Plans
import com.example.mymaser.finance.domain.SortedTxn
import com.example.mymaser.finance.domain.TermsInput
import com.example.mymaser.finance.domain.forecastLoan
import com.example.mymaser.finance.domain.goalState
import com.example.mymaser.finance.domain.isAmountTyping
import com.example.mymaser.finance.domain.isOldBalance
import com.example.mymaser.finance.domain.minorToTyped
import com.example.mymaser.finance.domain.monthBudgets
import com.example.mymaser.finance.domain.netWorth
import com.example.mymaser.finance.domain.netWorthNow
import com.example.mymaser.finance.domain.rateToTyped
import com.example.mymaser.finance.domain.shouldSuggestBackup
import com.example.mymaser.finance.domain.typedToMinor
import com.example.mymaser.finance.domain.typedToRate
import com.example.mymaser.finance.domain.usualSpending
import com.example.mymaser.finance.domain.worthOf
import com.example.mymaser.finance.domain.worthTrend
import com.example.mymaser.finance.statement.StatementKind
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val TODAY = LocalDate.of(2026, 12, 25)
private val BANK = Account(1, StatementKind.Bank, "Bank", "1234", "ILS")
private val CARD = Account(2, StatementKind.Card, "Card", "4321", "ILS")

/** Two dollars or four shekels to the euro, so a dollar is two shekels. */
private val RATES = RateTable(
    listOf(ExchangeRate(0, "USD", 2.0), ExchangeRate(0, "ILS", 4.0))
)

/** The same until December, when a dollar became three shekels. */
private val CHANGED_RATES = RateTable(
    listOf(
        ExchangeRate(0, "USD", 2.0),
        ExchangeRate(0, "ILS", 4.0),
        ExchangeRate(LocalDate.of(2026, 12, 1).toEpochDay(), "ILS", 6.0)
    )
)

private fun statement(
    id: Long,
    lastDay: LocalDate,
    closing: Long?,
    currency: String? = "ILS",
    accountId: Long = 1
) = Statement(id, accountId, lastDay.withDayOfMonth(1), lastDay, closing, currency, "$id", lastDay)

private fun spent(id: Long, day: LocalDate, amount: Long, category: Category?) = SortedTxn(
    Txn(id, 1, 1, day, amount = -amount, currency = "ILS", description = "Shop"),
    StatementKind.Bank,
    category
)

private fun money(
    vararg sorted: SortedTxn,
    statements: List<Statement> = emptyList(),
    rates: RateTable = RATES
) = Money(sorted.toList(), listOf(BANK), statements, "ILS", rates)

private fun holding(id: Long, kind: HoldingKind, currency: String = "ILS") =
    Holding(id, kind, "Holding $id", currency)

class PlansTest {

    @Test
    fun `a budget tells what's left of it, the nearest to its limit first`() {
        val money = money(
            spent(1, TODAY, 40_000, Category.Groceries),
            spent(2, TODAY, 5_000, Category.Groceries),
            spent(3, TODAY, 1_000, Category.Leisure),
            spent(4, TODAY.minusMonths(1), 90_000, Category.Leisure)
        )
        val budgets = listOf(
            Budget("Leisure", 20_000, "ILS"),
            Budget("Groceries", 42_000, "ILS"),
            Budget("Bills", 10_000, "ILS"),
            Budget("Unheard", 10_000, "ILS")
        )
        val used = monthBudgets(budgets, money.month(YearMonth.of(2026, 12)), money::convert)
        assertEquals(
            listOf(Category.Groceries to -3_000L, Category.Leisure to 19_000L),
            used.uses.take(2).map { it.category to it.left }
        )
        assertEquals(listOf(true, false, false), used.uses.map { it.isOver })
        assertEquals(listOf(1, 0), listOf(used.over, used.unconverted.size))
        assertEquals(72_000L to 46_000L, used.limit to used.spent)
    }

    @Test
    fun `a budget covers what was split off from its category, until that has its own`() {
        val money = money(
            spent(1, TODAY, 80_000, Category.Home),
            spent(2, TODAY, 550_000, Category.Mortgage),
            spent(3, TODAY, 10_000, Category.HomeGoods),
            spent(4, TODAY, 7_000, Category.Car)
        )

        fun uses(vararg budgets: Budget) =
            monthBudgets(budgets.toList(), money.month(YearMonth.of(2026, 12)), money::convert)
                .uses.associateBy { it.category }
        val home = Budget("Home", 600_000, "ILS")
        val alone = uses(home).getValue(Category.Home)
        assertEquals(640_000, alone.spent)
        assertTrue(alone.isOver)
        assertEquals(listOf(Category.Mortgage, Category.HomeGoods), alone.alsoCovers)
        // Nothing is in two budgets, nor in one of the part for all of it.
        val both = uses(home, Budget("Mortgage", 560_000, "ILS"))
        assertEquals(
            listOf(90_000L, 550_000L),
            listOf(Category.Home, Category.Mortgage).map { both.getValue(it).spent }
        )
        assertEquals(listOf(Category.HomeGoods), both.getValue(Category.Home).alsoCovers)
        assertEquals(emptyList<Category>(), both.getValue(Category.Mortgage).alsoCovers)
    }

    @Test
    fun `a budget in another currency is converted, or left out without a rate`() {
        val month = YearMonth.of(2026, 12)
        val budgets = listOf(Budget("Groceries", 10_000, "USD"))
        val known = money(spent(1, TODAY, 15_000, Category.Groceries))
        assertEquals(
            5_000L,
            monthBudgets(budgets, known.month(month), known::convert).uses.single().left
        )
        val unknown = money(rates = RateTable.EMPTY)
        val used = monthBudgets(budgets, unknown.month(month), unknown::convert)
        assertEquals(emptyList<BudgetUse>() to budgets, used.uses to used.unconverted)
        // By the rate of its own month, whatever it's now.
        val changed = money(rates = CHANGED_RATES)
        assertEquals(
            listOf(20_000L, 30_000L),
            listOf(11, 12).map {
                val overview = changed.month(YearMonth.of(2026, it))
                monthBudgets(budgets, overview, changed::convert).limit
            }
        )
    }

    @Test
    fun `all is within budget only when each budget was compared`() {
        fun isWithin(rates: RateTable, vararg budgets: Budget): Boolean {
            val money = money(spent(1, TODAY, 15_000, Category.Groceries), rates = rates)
            val month = money.month(YearMonth.of(2026, 12))
            return monthBudgets(budgets.toList(), month, money::convert).isWithin
        }
        val inShekels = Budget("Groceries", 15_000, "ILS")
        val inDollars = Budget("Bills", 10_000, "USD")
        assertTrue(isWithin(RATES, inShekels, inDollars))
        assertFalse(isWithin(RateTable.EMPTY, inShekels, inDollars))
        assertFalse(isWithin(RATES, inShekels.copy(amount = 14_999)))
    }

    @Test
    fun `all isn't within budget while something spent has no rate`() {
        val txn = spent(1, TODAY, 1_000, Category.Groceries)
        val inDollars = txn.copy(txn = txn.txn.copy(currency = "USD"))
        val budgets = listOf(Budget("Groceries", 90_000, "ILS"))
        val used = listOf(RATES, RateTable.EMPTY).map { rates ->
            val money = money(inDollars, rates = rates)
            monthBudgets(budgets, money.month(YearMonth.of(2026, 12)), money::convert)
        }
        assertEquals(listOf(true, false), used.map { it.isWithin })
        assertEquals(listOf(0, 1), used.map { it.unconvertedTxns })
    }

    @Test
    fun `a budget worth next to nothing in the other currency is still there`() {
        val money = Money(emptyList(), emptyList(), emptyList(), "USD", RATES)
        val budgets = listOf(Budget("Bills", 1, "JPY"))
        val used = monthBudgets(budgets, money.month(YearMonth.of(2026, 12))) { _, _, _ -> 0 }
        assertEquals(1L to 0.0, used.uses.single().let { it.limit to it.fraction })
    }

    @Test
    fun `the month shown is the chosen one while there's anything in it`() {
        assertEquals(YearMonth.of(2026, 12), money().shownMonth("2020-01", TODAY))
        val money = money(
            spent(1, LocalDate.of(2026, 8, 3), 100, null),
            spent(2, LocalDate.of(2026, 10, 3), 100, null)
        )
        assertEquals(
            listOf(10, 9, 8, 10),
            listOf(null, "2026-09", "2026-01", "2026-12")
                .map { money.shownMonth(it, TODAY).monthValue }
        )
    }

    @Test
    fun `the bank's latest month is shown first, though a card has purchases of a later one`() {
        val inNovember = spent(1, LocalDate.of(2026, 11, 20), 100, null)
        val onCard = spent(2, LocalDate.of(2026, 12, 2), 100, null)
            .let { it.copy(txn = it.txn.copy(accountId = 2), kind = StatementKind.Card) }
        assertEquals(YearMonth.of(2026, 11), money(inNovember, onCard).shownMonth(null, TODAY))
        assertEquals(YearMonth.of(2026, 12), money(onCard).shownMonth(null, TODAY))
    }

    @Test
    fun `a card's bill can't be budgeted for, as it hides what it was spent on`() {
        assertFalse(Category.CardPayment in BUDGET_CATEGORIES)
        assertFalse(Category.Salary in BUDGET_CATEGORIES)
        assertTrue(Category.Donations in BUDGET_CATEGORIES)
    }

    @Test
    fun `what's usual is the average of the last whole months, without this one`() {
        val october = LocalDate.of(2026, 10, 15)
        val txns = arrayOf(
            spent(1, october.minusMonths(4), 900_000, Category.Groceries),
            spent(2, october, 30_000, Category.Groceries),
            spent(3, october.plusMonths(1), 10_000, Category.Groceries),
            spent(4, october.plusMonths(1), 5_000, Category.Leisure),
            spent(5, TODAY, 700_000, Category.Groceries)
        )
        val covered = listOf(
            Statement(1, 1, LocalDate.of(2026, 10, 1), TODAY, null, null, "", TODAY)
        )
        assertEquals(
            mapOf<Category?, Long>(Category.Groceries to 20_000, Category.Leisure to 2_500),
            usualSpending(money(*txns, statements = covered), YearMonth.of(2026, 12))
        )
        // June is covered too, but no more than three months count: September had nothing.
        val longer = covered.map { it.copy(firstDay = LocalDate.of(2026, 6, 1)) }
        assertEquals(
            mapOf<Category?, Long>(Category.Groceries to 13_333, Category.Leisure to 1_666),
            usualSpending(money(*txns, statements = longer), YearMonth.of(2026, 12))
        )
        // Nor does a month with a purchase that has no rate, as there was more to it.
        val abroad = spent(6, october.plusMonths(1), 8_000, Category.Groceries)
            .let { it.copy(txn = it.txn.copy(currency = "USD")) }
        val without = money(*txns, abroad, statements = covered, rates = RateTable.EMPTY)
        assertEquals(
            mapOf<Category?, Long>(Category.Groceries to 30_000),
            usualSpending(without, YearMonth.of(2026, 12))
        )
        // Statements that don't cover the months would make it look like less.
        assertTrue(usualSpending(money(*txns), YearMonth.of(2026, 12)).isEmpty())
        assertTrue(usualSpending(money(), YearMonth.of(2026, 12)).isEmpty())
    }

    @Test
    fun `a goal asks for enough each month to get there in time`() {
        val goal = Goal(1, "Wedding", target = 100_000, saved = 10_001, currency = "ILS")
        assertEquals(GoalState.Open(89_999), goalState(goal, TODAY))
        assertEquals(
            GoalState.OnTheWay(89_999, monthly = 30_000),
            goalState(goal.copy(byDay = TODAY.plusMonths(4).minusDays(1)), TODAY)
        )
        listOf(TODAY, TODAY.plusDays(20)).forEach {
            assertEquals(
                GoalState.OnTheWay(89_999, monthly = 89_999),
                goalState(goal.copy(byDay = it), TODAY)
            )
        }
        val yesterday = TODAY.minusDays(1)
        assertEquals(GoalState.Late(89_999), goalState(goal.copy(byDay = yesterday), TODAY))
        assertEquals(
            GoalState.Reached,
            goalState(goal.copy(saved = 100_000, byDay = yesterday), TODAY)
        )
    }

    @Test
    fun `a loan ends when its payments cover it and the interest`() {
        fun forecast(balance: Long, payment: Long, rate: Int) =
            forecastLoan(balance, TODAY, LoanTerms(1, payment, rate))
        assertEquals(
            LoanForecast.Ends(YearMonth.of(2027, 10), 0),
            forecast(100_000, 10_000, rate = 0)
        )
        // The last payment is a smaller one.
        assertEquals(
            LoanForecast.Ends(YearMonth.of(2027, 11), 0),
            forecast(100_001, 10_000, rate = 0)
        )
        // 100,000 at 12% a year is 1% a month: the common formula gives 8,884.88 for a year.
        assertEquals(
            LoanForecast.Ends(YearMonth.of(2027, 12), 661_853),
            forecast(10_000_000, 888_488, rate = 12_000)
        )
        assertEquals(LoanForecast.Never, forecast(10_000_000, 100_000, rate = 12_000))
        // Hardly anything over the interest, or a tiny payment, would take over a century.
        assertEquals(LoanForecast.Never, forecast(10_000_000, 41_700, rate = 5_000))
        assertEquals(LoanForecast.Never, forecast(1_000_000_000, 10_000, rate = 0))
        assertEquals(LoanForecast.Ends(YearMonth.of(2026, 12), 0), forecast(0, 10_000, 0))
    }

    @Test
    fun `the net worth is the bank's last balances and what was typed in, less what's owed`() {
        val statements = listOf(
            statement(1, LocalDate.of(2026, 10, 31), 100_000),
            statement(2, LocalDate.of(2026, 11, 30), 150_000),
            // Of the same day, the later import is the fuller one.
            statement(3, LocalDate.of(2026, 11, 30), 160_000),
            // Neither says where the account stands.
            statement(4, LocalDate.of(2026, 12, 10), null),
            statement(5, LocalDate.of(2026, 12, 11), 999_999, "USD"),
            statement(6, LocalDate.of(2026, 12, 11), -70_000, accountId = 2)
        )
        val holdings = listOf(
            holding(1, HoldingKind.Pension, "USD"),
            holding(2, HoldingKind.Mortgage),
            holding(3, HoldingKind.Savings)
        )
        val balances = listOf(
            BalancePoint(1, TODAY, 500_000),
            BalancePoint(2, TODAY, 400_000),
            BalancePoint(2, TODAY.minusYears(1), 450_000)
        )
        val parts = worthOf(listOf(BANK, CARD), statements, holdings, balances, TODAY)
        assertEquals(listOf(160_000L, 500_000L, -400_000L), parts.map { it.latest.amount })
        assertEquals(LocalDate.of(2026, 11, 30), parts[0].latest.day)
        val worth = netWorth(parts, TODAY, money()::convert)
        assertEquals(1_160_000L to 400_000L, worth.owned to worth.owed)
        assertEquals(760_000L to 0, worth.total to worth.unconverted)

        val withoutRates = netWorth(parts, TODAY, money(rates = RateTable.EMPTY)::convert)
        assertEquals(-240_000L to 1, withoutRates.total to withoutRates.unconverted)
    }

    @Test
    fun `the last balance counts today even if its statement ends later`() {
        val statements =
            listOf(statement(1, TODAY.minusMonths(1), 100), statement(2, TODAY.plusDays(3), 900))
        val parts = worthOf(listOf(BANK), statements, emptyList(), emptyList(), TODAY)
        assertEquals(900L, netWorthNow(parts, TODAY, money()::convert).total)
        assertEquals(
            listOf(1.0, 9.0),
            worthTrend(parts, TODAY, money()::convert).map { it.total }
        )
    }

    @Test
    fun `a loan goes down by its schedule up to today, until a balance says otherwise`() {
        val loan = holding(1, HoldingKind.Loan)
        val day = TODAY.minusMonths(2)
        val schedule = LoanSchedule(
            LoanPlan(1, 40_000, isCalculated = false, isLinked = false),
            List(4) {
                LoanPayment(1, day.plusMonths(it.toLong()), 10_000, 0, 30_000L - it * 10_000)
            }
        )

        fun worth(vararg known: BalancePoint) =
            worthOf(emptyList(), emptyList(), listOf(loan), known.toList(), TODAY, listOf(schedule))
                .single()
        val planned = worth(BalancePoint(1, day, 30_000))
        // The payment of next month doesn't count yet.
        assertEquals(listOf(-30_000L, -20_000L, -10_000L), planned.points.map { it.amount })
        assertEquals(listOf(false, true, true), planned.points.map { it.isPlanned })
        assertEquals(TODAY to -10_000L, planned.latest.day to planned.latest.amount)
        assertEquals(listOf(BalancePoint(1, day, 30_000)), planned.known)

        val found = BalancePoint(1, day.plusDays(3), 35_000)
        val left = worth(BalancePoint(1, day, 30_000), found)
        assertEquals(listOf(-30_000L, -35_000L), left.points.map { it.amount })
        assertFalse(schedule.isFollowed(left.known))
    }

    @Test
    fun `an overdraft is owed`() {
        val parts =
            worthOf(
                listOf(BANK),
                listOf(statement(1, TODAY, -30_000)),
                emptyList(),
                emptyList(),
                TODAY
            )
        val worth = netWorth(parts, TODAY, money()::convert)
        assertEquals(listOf(0L, 30_000L, -30_000L), listOf(worth.owned, worth.owed, worth.total))
    }

    @Test
    fun `adding what was always there doesn't look like a gain`() {
        val holdings = listOf(holding(1, HoldingKind.Savings), holding(2, HoldingKind.Pension))
        val savings = listOf(
            BalancePoint(1, LocalDate.of(2026, 10, 5), 100_000),
            BalancePoint(1, LocalDate.of(2026, 12, 20), 130_000)
        )
        val pension = BalancePoint(2, TODAY, 1_000_000)
        val parts = worthOf(emptyList(), emptyList(), holdings, savings + pension, TODAY)
        val trend = worthTrend(parts, TODAY, money()::convert)
        assertEquals(
            listOf(10 to 11_000.0, 11 to 11_000.0, 12 to 11_300.0),
            trend.map { it.month.monthValue to it.total }
        )
        // One month has nothing to compare with, and a missing rate would look like a loss.
        assertTrue(worthTrend(parts.drop(1), TODAY, money()::convert).isEmpty())
        val dollars = parts.map { it.copy(currency = "USD") }
        assertTrue(
            worthTrend(dollars, TODAY, money(rates = RateTable.EMPTY)::convert).isEmpty()
        )
        // Each month by its own rate.
        assertEquals(
            listOf(22_000.0, 22_000.0, 33_900.0),
            worthTrend(dollars, TODAY, money(rates = CHANGED_RATES)::convert).map { it.total }
        )
        val old = parts.map { part ->
            part.copy(points = part.points.map { it.copy(day = it.day.minusYears(3)) })
        }
        assertEquals(12, worthTrend(old, TODAY, money()::convert).size)
    }

    @Test
    fun `an amount is read as it's written, with thousands or with decimals`() {
        assertEquals(25_000_000L, typedToMinor("250,000"))
        assertEquals(25_000_000L, typedToMinor("250000"))
        assertEquals(125_050L, typedToMinor("1,250.50"))
        assertEquals(1_250L, typedToMinor("12,5"))
        assertEquals(1_200L, typedToMinor("12."))
        assertEquals(0L, typedToMinor("0"))
        listOf("", ".", "1,25,0", "1.2.3").forEach { assertNull(it, typedToMinor(it)) }
        listOf("250000", "1250.50", "0").forEach {
            assertEquals(it, minorToTyped(typedToMinor(it) ?: -1))
        }
        assertTrue(isAmountTyping("1,250."))
        assertFalse(isAmountTyping("-5"))
    }

    @Test
    fun `a rate keeps its three decimals`() {
        assertEquals(4_250, typedToRate("4.25"))
        assertEquals(4_000, typedToRate("4."))
        assertEquals(3_025, typedToRate("3,025"))
        listOf("", ".5", "123", "4.2555").forEach { assertNull(it, typedToRate(it)) }
        assertEquals(listOf("4.25", "10", "0"), listOf(4_250, 10_000, 0).map(::rateToTyped))
    }

    @Test
    fun `a loan needs both its payment and its interest, or neither`() {
        fun needs(payment: String, rate: String) =
            TermsInput(payment, rate).let { it.needsPayment to it.needsRate }
        assertEquals(false to true, needs("950", ""))
        assertEquals(true to false, needs("", "4.25"))
        assertEquals(true to false, needs("0", "4.25"))
        assertEquals(false to false, needs("950", "0"))
        assertEquals(false to false, needs("", ""))
        assertEquals(LoanTerms(0, 95_000, 4_250), TermsInput("950", "4.25").terms)
        val none = TermsInput("", "")
        assertTrue(none.isValid && none.terms == null)
        assertFalse(TermsInput("950", "").isValid || TermsInput("", "0").isValid)
    }

    @Test
    fun `rates are needed only for the days something is converted on`() {
        fun since(vararg days: LocalDate, budgets: List<Budget> = emptyList()): LocalDate? {
            val holdings = days.indices.map { holding(it + 1L, HoldingKind.Savings, "USD") }
            val balances = days.mapIndexed { index, day -> BalancePoint(index + 1L, day, 100) }
            val worth = worthOf(emptyList(), emptyList(), holdings, balances, TODAY)
            return Plans(budgets = budgets, worth = worth).ratesFrom(TODAY)
        }
        val budgets = listOf(Budget("Bills", 100, "EUR"))
        assertNull(since())
        assertEquals(LocalDate.of(2026, 1, 1), since(LocalDate.of(1900, 1, 1), TODAY))
        assertEquals(LocalDate.of(2026, 5, 7), since(TODAY, LocalDate.of(2026, 5, 7)))
        assertEquals(TODAY, since(TODAY.plusDays(20)))
        assertEquals(LocalDate.of(2026, 12, 1), since(TODAY, budgets = budgets))
        assertEquals(LocalDate.of(2026, 12, 1), since(budgets = budgets))
        val five = listOf(statement(1, TODAY, 5))
        val inBank = worthOf(listOf(BANK), five, emptyList(), emptyList(), TODAY)
        val goals = listOf(Goal(1, "Goal", 100, currency = "GBP"))
        assertEquals(setOf("EUR", "ILS"), Plans(budgets, goals, inBank).currencies)
        assertNull(Plans(goals = goals).ratesFrom(TODAY))
    }

    @Test
    fun `what's typed in is worth a backup too, and grows old`() {
        assertFalse(shouldSuggestBackup(emptyList(), TODAY, null, TODAY))
        assertTrue(shouldSuggestBackup(emptyList(), TODAY, null, TODAY, hasPlans = true))
        val before = TODAY.minusDays(40)
        assertTrue(shouldSuggestBackup(emptyList(), TODAY, before, TODAY, hasPlans = true))
        assertFalse(shouldSuggestBackup(emptyList(), null, before, TODAY, hasPlans = true))
        assertFalse(isOldBalance(TODAY.minusMonths(3), TODAY))
        assertTrue(isOldBalance(TODAY.minusMonths(3).minusDays(1), TODAY))
        val five = listOf(statement(1, TODAY, 5))
        val inBank = worthOf(listOf(BANK), five, emptyList(), emptyList(), TODAY)
        assertFalse(Plans(worth = inBank).hasAny)
        assertTrue(Plans(budgets = listOf(Budget("Bills", 1, "ILS"))).hasAny)
        assertTrue(Plans(goals = listOf(Goal(1, "Goal", 100, currency = "ILS"))).hasAny)
        val typed = worthOf(
            emptyList(),
            emptyList(),
            listOf(holding(1, HoldingKind.Savings)),
            listOf(BalancePoint(1, TODAY, 0)),
            TODAY
        )
        assertTrue(Plans(worth = typed).hasAny)
    }
}
