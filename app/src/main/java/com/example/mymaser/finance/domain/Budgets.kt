package com.example.mymaser.finance.domain

import com.example.mymaser.finance.data.Budget
import java.time.LocalDate
import java.time.YearMonth

/** What a category may be budgeted for: all that's spent, but a card's bill that hides on what. */
val BUDGET_CATEGORIES: List<Category> =
    Category.entries.filter { it.flow == CategoryFlow.Out && it != Category.CardPayment }

/** What was part of a category before it had one of its own. */
private val SPLIT_OFF: Map<Category, List<Category>> = mapOf(
    Category.Home to listOf(Category.Mortgage, Category.HomeGoods),
    Category.Bills to listOf(Category.Communication),
    Category.Transport to listOf(Category.Car),
    Category.Children to listOf(Category.Education),
    Category.Shopping to listOf(Category.Judaica)
)

/**
 * What else a budget for [category] is for: what was split off from it, unless that has one of its
 * own in [budgets]. So a budget from before the split still covers all it was set for.
 */
fun alsoCovered(category: Category, budgets: List<Budget>): List<Category> =
    SPLIT_OFF[category].orEmpty().filter { part -> budgets.none { it.category == part.name } }

/** How much of a month's budget for [category] is used, in the currency of the totals. */
data class BudgetUse(
    val category: Category,
    val limit: Long,
    val spent: Long,
    val alsoCovers: List<Category> = emptyList()
) {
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
        limit?.let {
            val others = alsoCovered(category, budgets)
            val total = (others + category).sumOf { each -> spent[each] ?: 0 }
            BudgetUse(category, it.coerceAtLeast(1), total, others)
        }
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
