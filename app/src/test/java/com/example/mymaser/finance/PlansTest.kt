package com.example.mymaser.finance

import com.example.mymaser.currency.ExchangeRate
import com.example.mymaser.currency.RateTable
import com.example.mymaser.finance.data.Account
import com.example.mymaser.finance.data.BalancePoint
import com.example.mymaser.finance.data.Budget
import com.example.mymaser.finance.data.Goal
import com.example.mymaser.finance.data.Holding
import com.example.mymaser.finance.data.HoldingKind
import com.example.mymaser.finance.data.LoanTerms
import com.example.mymaser.finance.data.Statement
import com.example.mymaser.finance.data.Txn
import com.example.mymaser.finance.domain.BUDGET_CATEGORIES
import com.example.mymaser.finance.domain.Category
import com.example.mymaser.finance.domain.GoalState
import com.example.mymaser.finance.domain.LoanForecast
import com.example.mymaser.finance.domain.Money
import com.example.mymaser.finance.domain.Plans
import com.example.mymaser.finance.domain.SortedTxn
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
        assertEquals(listOf(1, 0), listOf(used.over, used.unconverted))
        assertEquals(72_000L to 46_000L, used.limit to used.spent)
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
        assertEquals(0 to 1, used.uses.size to used.unconverted)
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
        // A penny over the interest is paid for longer than anyone lends.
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
        val parts = worthOf(listOf(BANK, CARD), statements, holdings, balances)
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
        val parts = worthOf(listOf(BANK), statements, emptyList(), emptyList())
        assertEquals(900L, netWorthNow(parts, TODAY, money()::convert).total)
        assertEquals(
            listOf(1.0, 9.0),
            worthTrend(parts, TODAY, money()::convert).map { it.total }
        )
    }

    @Test
    fun `an overdraft is owed`() {
        val parts =
            worthOf(listOf(BANK), listOf(statement(1, TODAY, -30_000)), emptyList(), emptyList())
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
        val parts = worthOf(emptyList(), emptyList(), holdings, savings + pension)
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
    fun `what's typed in is worth a backup too, and grows old`() {
        assertFalse(shouldSuggestBackup(emptyList(), TODAY, null, TODAY))
        assertTrue(shouldSuggestBackup(emptyList(), TODAY, null, TODAY, hasPlans = true))
        val before = TODAY.minusDays(40)
        assertTrue(shouldSuggestBackup(emptyList(), TODAY, before, TODAY, hasPlans = true))
        assertFalse(shouldSuggestBackup(emptyList(), null, before, TODAY, hasPlans = true))
        assertFalse(isOldBalance(TODAY.minusMonths(3), TODAY))
        assertTrue(isOldBalance(TODAY.minusMonths(3).minusDays(1), TODAY))
        val inBank =
            worthOf(listOf(BANK), listOf(statement(1, TODAY, 5)), emptyList(), emptyList())
        assertFalse(Plans(worth = inBank).hasAny)
        assertTrue(Plans(budgets = listOf(Budget("Bills", 1, "ILS"))).hasAny)
    }
}
