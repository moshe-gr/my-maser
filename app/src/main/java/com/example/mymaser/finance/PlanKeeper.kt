package com.example.mymaser.finance

import com.example.mymaser.finance.data.BalancePoint
import com.example.mymaser.finance.data.Budget
import com.example.mymaser.finance.data.FinanceDao
import com.example.mymaser.finance.data.FinanceData
import com.example.mymaser.finance.data.Goal
import com.example.mymaser.finance.data.Holding
import com.example.mymaser.finance.data.LoanDetails
import com.example.mymaser.finance.data.LoanTerms
import com.example.mymaser.finance.data.PayslipWithDeposits
import com.example.mymaser.finance.domain.Category
import com.example.mymaser.finance.domain.Money
import com.example.mymaser.finance.domain.Plans
import com.example.mymaser.finance.domain.loanSchedules
import com.example.mymaser.finance.domain.withDeposits
import com.example.mymaser.finance.domain.worthOf
import java.time.LocalDate
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow

private const val DAY_CHECK_MS = 60_000L

/**
 * Today, and the next day once it comes. It's looked at often, as a wait until midnight would stand
 * still while the phone sleeps.
 */
internal fun days(): Flow<LocalDate> = flow {
    while (true) {
        emit(LocalDate.now())
        delay(DAY_CHECK_MS)
    }
}.distinctUntilChanged()

/**
 * The budgets, goals and net worth: the bank's balances, loans' papers and what the user typed. And
 * the payslips, which add to none of these.
 */
class PlanKeeper internal constructor(
    store: FinanceData,
    money: Flow<Money?>,
    private val change: (suspend (FinanceDao) -> Unit) -> Unit
) {
    private val schedules = combine(
        store.observe { it.observeLoanPlans() },
        store.observe { it.observeLoanPayments() }
    ) { plans, payments ->
        if (plans == null || payments == null) null else loanSchedules(plans, payments)
    }

    /** With the schedules it goes by. */
    private val worth = combine(
        money,
        store.observe { it.observeHoldings() },
        store.observe { it.observeBalances() },
        schedules,
        days()
    ) { money, holdings, balances, schedules, today ->
        if (money == null || holdings == null || balances == null || schedules == null) {
            return@combine null
        }
        worthOf(money.accounts, money.statements, holdings, balances, today, schedules) to
            schedules
    }

    private val payslips = combine(
        store.observe { it.observePayslips() },
        store.observe { it.observePayDeposits() }
    ) { payslips, deposits ->
        if (payslips == null || deposits == null) null else withDeposits(payslips, deposits)
    }

    private val loans = combine(
        store.observe { it.observeLoanTerms() },
        store.observe { it.observeLoanDetails() }
    ) { terms, details ->
        if (terms == null || details == null) null else terms to details
    }

    /** Null until read. */
    internal val plans: Flow<Plans?> = combine(
        store.observe { it.observeBudgets() },
        store.observe { it.observeGoals() },
        worth,
        loans,
        payslips
    ) { budgets, goals, worth, loans, payslips ->
        if (budgets == null || goals == null || worth == null || loans == null ||
            payslips == null
        ) {
            null
        } else {
            val [terms, details] = loans
            Plans(budgets, goals, worth.first, terms, worth.second, payslips, details)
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

    fun changeHolding(holding: Holding, name: String, terms: LoanTerms?, details: LoanDetails?) =
        change {
            it.changeHolding(
                holding.id,
                name,
                terms?.copy(holdingId = holding.id),
                details?.copy(holdingId = holding.id)
            )
        }

    /** The loan stays, and goes back to the last balance that was imported or typed in. */
    fun deleteLoanPlan(holding: Holding) = change { it.deleteLoanPlan(holding.id) }

    fun deleteHolding(holding: Holding) = change { it.deleteHolding(holding.id) }

    /** Does nothing when it was deleted since. */
    fun changePayslip(id: Long, changed: PayslipWithDeposits) = change {
        // Whether the data is still the same is checked for any change before it's made.
        it.savePayslip(changed.payslip, changed.deposits, replaces = id, 0) { 0 }
    }

    fun deletePayslip(id: Long) = change { it.deletePayslip(id) }

    fun setBalance(balance: BalancePoint) = change { it.saveBalances(listOf(balance)) }

    fun deleteBalance(holding: Holding, day: LocalDate) =
        change { it.deleteBalance(holding.id, day) }
}
