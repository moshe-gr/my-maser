package com.example.mymaser.finance.domain

import com.example.mymaser.finance.data.Budget
import java.time.LocalDate
import java.time.YearMonth

/** What a category may be budgeted for: all that's spent, but a card's bill that hides on what. */
val BUDGET_CATEGORIES: List<Category> =
    Category.entries.filter { it.flow == CategoryFlow.Out && it != Category.CardPayment }

/** How much of a month's budget for [category] is used, in the currency of the totals. */
data class BudgetUse(val category: Category, val limit: Long, val spent: Long) {
    val left: Long get() = limit - spent
    val isOver: Boolean get() = left < 0
    val fraction: Double get() = spent.toDouble() / limit
}

/** What there's no exchange rate for can't be compared. */
data class MonthBudgets(
    val uses: List<BudgetUse>,
    val unconverted: List<Budget>,
    /** Transactions of the month, any of which may have been spent from a budget. */
    val unconvertedTxns: Int
) {
    val limit: Long get() = uses.sumOf { it.limit }
    val spent: Long get() = uses.sumOf { it.spent }
    val over: Int get() = uses.count { it.isOver }

    /** Whether all are known to be kept to. */
    val isWithin: Boolean get() = over == 0 && unconverted.isEmpty() && unconvertedTxns == 0
}

/** Those nearest to their limit, or furthest over it, first. */
fun monthBudgets(
    budgets: List<Budget>,
    overview: MonthOverview,
    convert: (amount: Long, from: String, day: LocalDate) -> Long?
): MonthBudgets {
    val spent = overview.spending.associate { it.category to it.total }
    val unconverted = mutableListOf<Budget>()
    val uses = budgets.mapNotNull { budget ->
        // One a later version made up can't be shown.
        val category = Category.fromName(budget.category) ?: return@mapNotNull null
        val limit = convert(budget.amount, budget.currency, overview.month.atEndOfMonth())
        if (limit == null) unconverted += budget
        // One of a few cents may come to nothing in another currency.
        limit?.let { BudgetUse(category, it.coerceAtLeast(1), spent[category] ?: 0) }
    }
    return MonthBudgets(
        uses.sortedByDescending { it.fraction },
        unconverted,
        overview.unconverted
    )
}

/** How many months back tell what's usual. */
private const val USUAL_MONTHS = 3

/**
 * What's usually spent on each category in a month, to help choose a limit: the average of the last
 * months before [month] of which everything is known. Empty when there are none.
 */
fun usualSpending(money: Money, month: YearMonth): Map<Category?, Long> {
    val first = money.months?.start ?: return emptyMap()
    val whole = generateSequence(month.minusMonths(1)) { it.minusMonths(1) }
        .takeWhile { it >= first }.take(USUAL_MONTHS).map(money::month)
        .filter { it.incomplete.isEmpty() && it.unconverted == 0 }.toList()
    return whole.flatMap { it.spending }.groupBy { it.category }
        .mapValues { [_, totals] -> totals.sumOf { it.total } / whole.size }
        .filterValues { it > 0 }
}
