package com.example.mymaser.finance.domain

import com.example.mymaser.finance.data.DepositKind
import com.example.mymaser.finance.data.PayDeposit
import com.example.mymaser.finance.data.Payslip
import com.example.mymaser.finance.data.PayslipWithDeposits

/** What went into the funds of one kind: from the pay, and from the employer on top of it. */
data class Deposited(val employee: Long, val employer: Long, val severance: Long) {
    val total: Long get() = employee + employer + severance
}

/** A year's payslips in one currency, the latest month first, and what they come to. */
data class PayYear(val year: Int, val currency: String, val payslips: List<PayslipWithDeposits>) {
    val gross: Long = payslips.sumOf { it.payslip.gross }
    val net: Long = payslips.sumOf { it.payslip.net }

    /** Each is null when no payslip says it. */
    val incomeTax: Long? = sumOf { it.incomeTax }
    val nationalInsurance: Long? = sumOf { it.nationalInsurance }
    val healthTax: Long? = sumOf { it.healthTax }

    /** Whether a payslip doesn't say one of them, so that the real sum may be more. */
    val hasMissingTaxes: Boolean = payslips.any { [payslip] ->
        listOf(payslip.incomeTax, payslip.nationalInsurance, payslip.healthTax).any { it == null }
    }

    private fun sumOf(tax: (Payslip) -> Long?): Long? =
        payslips.mapNotNull { tax(it.payslip) }.takeIf { it.isNotEmpty() }?.sum()

    /** Null when nothing went into a fund of that kind. */
    fun deposited(kind: DepositKind): Deposited? = payslips.deposited(kind)

    /** For each person or employer, by what [nameOf] says of a payslip. */
    fun dividedBy(nameOf: (Payslip) -> String?): List<Division<PayslipWithDeposits>> =
        divide(payslips, { nameOf(it.payslip) }) { it.payslip.gross }
}

/** Null when nothing went into a fund of that kind. */
fun List<PayslipWithDeposits>.deposited(kind: DepositKind): Deposited? =
    flatMap { it.deposits }.filter { it.kind == kind }.takeIf { it.isNotEmpty() }?.deposited()

/** Each payslip with its own of [deposits]. */
fun withDeposits(payslips: List<Payslip>, deposits: List<PayDeposit>): List<PayslipWithDeposits> {
    val ofEach = deposits.groupBy { it.payslipId }
    return payslips.map { PayslipWithDeposits(it, ofEach[it.id].orEmpty()) }
}

/** The latest year first. Another currency is apart, as its amounts can't be added to these. */
fun payYears(payslips: List<PayslipWithDeposits>): List<PayYear> = payslips
    .groupBy { it.payslip.month.year to it.payslip.currency }
    .map { [year, ones] ->
        PayYear(
            year.first,
            year.second,
            ones.sortedWith(
                compareByDescending<PayslipWithDeposits> { it.payslip.month }
                    .thenBy { it.payslip.employer }.thenBy { it.payslip.id }
            )
        )
    }.sortedWith(compareByDescending<PayYear> { it.year }.thenBy { it.currency })
