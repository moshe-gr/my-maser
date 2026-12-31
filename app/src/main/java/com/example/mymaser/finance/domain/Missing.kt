package com.example.mymaser.finance.domain

import com.example.mymaser.finance.data.Account
import com.example.mymaser.finance.data.Payslip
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

/** Those of one person, or of nobody when [owner] is empty, at the employer they have now. */
private class PaidBy(val owner: String, val employer: String, val months: Set<YearMonth>)

/**
 * Months of each person's latest employer without a payslip, between the first one there is and the
 * last month that's over. A pay comes after its month, so the one before this only counts from its
 * middle on. Payslips of several months in a row are one thing to ask for.
 */
fun missingPayslips(payslips: List<PayslipWithDeposits>, today: LocalDate): List<Missing.Payslips> {
    val all = payslips.map { it.payslip }
    val latest = all.maxOfOrNull { it.month }
    return all.groupBy { labelKey(it.owner.orEmpty()) }
        // Older ones of nobody may be from where one of the others worked before.
        .filter { [owner, own] -> owner.isNotEmpty() || own.any { it.month == latest } }
        .map { [owner, own] ->
            val employer = own.maxBy { it.month }.employer
            PaidBy(owner, employer, own.filter { it.isFrom(employer) }.months().toSet())
        }
        .groupBy { labelKey(it.employer) }.values.flatMap { people ->
            val lacks = lackingAt(all.filter { it.isFrom(people.first().employer) }, people)
            people.flatMap { gapsOf(it, today, lacks) }
        }.distinct()
}

private fun Payslip.isFrom(employer: String) = labelKey(this.employer) == labelKey(employer)

private fun List<Payslip>.months() = map { YearMonth.from(it.month) }

/**
 * Tells whether the payslip of a month that one of [people] doesn't have is missing from [payslips],
 * which are all of one employer. It may be there without it being said whose it is, or be the only
 * one whose person was said.
 */
private fun lackingAt(
    payslips: List<Payslip>,
    people: List<PaidBy>
): (PaidBy, YearMonth) -> Boolean {
    val byOwner = payslips.groupBy { labelKey(it.owner.orEmpty()) }.mapValues { it.value.months() }
    val nobodys = byOwner[""].orEmpty()
    val named = people.filter { it.owner.isNotEmpty() }.map { it.months }
    val any = byOwner.values.flatten().toSet()
    // In a month in which each of the others has their own, nobody's is of one more person. Those
    // who work elsewhere by now have none to compare with.
    val isOneMore = named.isNotEmpty() && nobodys.any { month -> named.all { month in it } }
    return { one, month ->
        if (one.owner.isEmpty()) {
            isOneMore || month !in any
        } else {
            val without = people.count {
                it.owner.isNotEmpty() && it.months.min() <= month && month !in it.months
            }
            nobodys.count { it == month } < without + if (isOneMore) 1 else 0
        }
    }
}

private fun gapsOf(
    one: PaidBy,
    today: LocalDate,
    lacks: (PaidBy, YearMonth) -> Boolean
): List<Missing.Payslips> {
    val thisMonth = YearMonth.from(today)
    val last = thisMonth.minusMonths(if (today.dayOfMonth > MID_MONTH) 1 else 2)
    val first = maxOf(one.months.min(), thisMonth.minusMonths(MONTHS_BACK))
    val lacking = generateSequence(first) { it.plusMonths(1) }.takeWhile { it <= last }
        .filter { it !in one.months && lacks(one, it) }.toList()
    val runs = lacking.fold(emptyList<List<YearMonth>>()) { runs, month ->
        if (runs.lastOrNull()?.last() == month.minusMonths(1)) {
            runs.dropLast(1) + listOf(runs.last() + month)
        } else {
            runs + listOf(listOf(month))
        }
    }
    return runs.map {
        Missing.Payslips(one.employer, it.first().atDay(1), it.last().atEndOfMonth())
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
