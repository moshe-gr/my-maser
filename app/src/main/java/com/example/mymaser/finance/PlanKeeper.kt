package com.example.mymaser.finance

import com.example.mymaser.finance.data.BalancePoint
import com.example.mymaser.finance.data.Budget
import com.example.mymaser.finance.data.FinanceDao
import com.example.mymaser.finance.data.FinanceStore
import com.example.mymaser.finance.data.Goal
import com.example.mymaser.finance.data.Holding
import com.example.mymaser.finance.data.LoanTerms
import com.example.mymaser.finance.domain.Category
import com.example.mymaser.finance.domain.Money
import com.example.mymaser.finance.domain.Plans
import com.example.mymaser.finance.domain.worthOf
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/** The budgets, goals and net worth, all typed in by the user but for the bank's balances. */
class PlanKeeper internal constructor(
    store: FinanceStore,
    money: Flow<Money?>,
    private val change: (suspend (FinanceDao) -> Unit) -> Unit
) {
    private val worth = combine(
        money,
        store.observe { it.observeHoldings() },
        store.observe { it.observeBalances() }
    ) { money, holdings, balances ->
        if (money == null || holdings == null || balances == null) return@combine null
        worthOf(money.accounts, money.statements, holdings, balances)
    }

    /** Null until read. */
    internal val plans: Flow<Plans?> = combine(
        store.observe { it.observeBudgets() },
        store.observe { it.observeGoals() },
        worth,
        store.observe { it.observeLoanTerms() }
    ) { budgets, goals, worth, terms ->
        if (budgets == null || goals == null || worth == null || terms == null) {
            null
        } else {
            Plans(budgets, goals, worth, terms)
        }
    }

    fun setBudget(category: Category, amount: Long, currency: String) =
        change { it.saveBudgets(listOf(Budget(category.name, amount, currency))) }

    fun removeBudget(category: Category) = change { it.deleteBudget(category.name) }

    /** A new one has no id yet. */
    fun saveGoal(goal: Goal) = change { it.saveGoals(listOf(goal)) }

    fun addToGoal(goal: Goal, amount: Long) = change { it.addToGoal(goal.id, amount) }

    fun deleteGoal(goal: Goal) = change { it.deleteGoal(goal.id) }

    fun addHolding(holding: Holding, balance: BalancePoint, terms: LoanTerms?) =
        change { it.addHolding(holding, balance, terms) }

    fun changeHolding(holding: Holding, name: String, terms: LoanTerms?) =
        change { it.changeHolding(holding.id, name, terms?.copy(holdingId = holding.id)) }

    fun deleteHolding(holding: Holding) = change { it.deleteHolding(holding.id) }

    fun setBalance(balance: BalancePoint) = change { it.saveBalances(listOf(balance)) }

    fun deleteBalance(holding: Holding, day: LocalDate) =
        change { it.deleteBalance(holding.id, day) }
}
