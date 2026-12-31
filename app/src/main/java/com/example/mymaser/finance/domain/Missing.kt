package com.example.mymaser.finance.domain

import com.example.mymaser.finance.data.Account
import com.example.mymaser.finance.data.PayslipWithDeposits
import com.example.mymaser.finance.data.Statement
import com.example.mymaser.finance.paper.labelKey
import java.time.LocalDate
import java.time.YearMonth

/** How far back a missing one is still worth asking for. */
private const val MONTHS_BACK = 12L

/** Days after which a statement's end that's been is likely to have a next one. */
private const val STATEMENT_DAYS = 31L

/** Something that seems to be missing, to ask for: the days it's of, and whose it is. */
sealed interface Missing {
    val from: LocalDate
    val to: LocalDate
    val name: String

    data class Payslips(
        override val name: String,
        override val from: LocalDate,
        override val to: LocalDate
    ) : Missing

    data class Statements(
        override val name: String,
        override val from: LocalDate,
        override val to: LocalDate
    ) : Missing
}

/**
 * Months of each person's latest employer without a payslip, between the first one there is and the
 * last month that's over. A pay comes after its month, so the one before this only counts from its
 * middle on. Payslips of several months in a row are one thing to ask for.
 */
fun missingPayslips(payslips: List<PayslipWithDeposits>, today: LocalDate): List<Missing.Payslips> {
    val latest = payslips.maxOfOrNull { it.payslip.month }
    return payslips.groupBy { labelKey(it.payslip.owner.orEmpty()) }
        // Older ones of nobody may be from where one of the others worked before.
        .filter { [owner, own] -> owner.isNotEmpty() || own.any { it.payslip.month == latest } }
        .values.flatMap { missingOfOne(it, today) }.distinct()
}

private fun missingOfOne(
    payslips: List<PayslipWithDeposits>,
    today: LocalDate
): List<Missing.Payslips> {
    val latest = payslips.maxByOrNull { it.payslip.month }?.payslip ?: return emptyList()
    val employer = labelKey(latest.employer)
    val have = payslips.map { it.payslip }.filter { labelKey(it.employer) == employer }
        .map { YearMonth.from(it.month) }.toSet()
    val thisMonth = YearMonth.from(today)
    val last = thisMonth.minusMonths(if (today.dayOfMonth > MID_MONTH) 1 else 2)
    val first = maxOf(have.min(), thisMonth.minusMonths(MONTHS_BACK))
    val lacking = generateSequence(first) { it.plusMonths(1) }.takeWhile { it <= last }
        .filter { it !in have }.toList()
    val runs = lacking.fold(emptyList<List<YearMonth>>()) { runs, month ->
        if (runs.lastOrNull()?.last() == month.minusMonths(1)) {
            runs.dropLast(1) + listOf(runs.last() + month)
        } else {
            runs + listOf(listOf(month))
        }
    }
    return runs.map {
        Missing.Payslips(latest.employer, it.first().atDay(1), it.last().atEndOfMonth())
    }
}

private const val MID_MONTH = 15

/** Accounts whose last statement ended long enough ago for another one to be out. */
fun missingStatements(
    accounts: List<Account>,
    statements: List<Statement>,
    today: LocalDate
): List<Missing.Statements> = accounts.mapNotNull { account ->
    val last = statements.filter { it.accountId == account.id }.maxOfOrNull { it.lastDay }
        ?: return@mapNotNull null
    Missing.Statements(account.name, last.plusDays(1), today)
        .takeIf { last.plusDays(STATEMENT_DAYS) < today }
}
