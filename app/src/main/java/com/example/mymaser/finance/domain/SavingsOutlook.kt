package com.example.mymaser.finance.domain

import com.example.mymaser.finance.data.DepositKind
import com.example.mymaser.finance.data.Holding
import com.example.mymaser.finance.data.HoldingKind
import com.example.mymaser.finance.data.PayDeposit
import com.example.mymaser.finance.data.PayslipWithDeposits
import java.time.LocalDate
import kotlin.math.abs

/** What's put aside for later, in the order it's shown. */
val SAVED_KINDS = listOf(
    HoldingKind.Pension,
    HoldingKind.StudyFund,
    HoldingKind.Savings,
    HoldingKind.Investment
)

/** How much more it came to since [since], or less when negative. */
data class Change(val amount: Long, val since: LocalDate)

/** What one fund or saving came to last, and how that changed. */
data class SavingOutlook(
    val holding: Holding,
    val worth: Worth,
    /** Since the balance before the last one. */
    val sinceLast: Change?,
    /** Since the last balance that was a year older, or null while none is so old. */
    val sinceYear: Change?,
    val isOld: Boolean
) {
    val amount: Long get() = abs(worth.latest.amount)

    /** Only one of them when they're since the same day. */
    fun changes(): List<Change> =
        listOfNotNull(sinceLast, sinceYear).distinct().filter { it.amount != 0L }
}

fun savingOutlooks(worth: List<Worth>, today: LocalDate): List<SavingOutlook> =
    worth.filter { it.holding?.kind in SAVED_KINDS }.mapNotNull { one ->
        val latest = one.latest

        fun since(point: WorthPoint) = Change(latest.amount - point.amount, point.day)
        val before = one.points.dropLast(1)
        val yearAgo = latest.day.minusYears(1)
        SavingOutlook(
            holding = one.holding ?: return@mapNotNull null,
            worth = one,
            sinceLast = before.lastOrNull()?.let(::since),
            sinceYear = before.lastOrNull { it.day <= yearAgo }?.let(::since),
            isOld = isOldBalance(latest.day, today)
        )
    }.sortedBy { SAVED_KINDS.indexOf(it.holding.kind) }

/** The kind of a payslip's deposits that go to funds of this kind. */
val HoldingKind.deposits: DepositKind?
    get() = when (this) {
        HoldingKind.Pension -> DepositKind.Pension
        HoldingKind.StudyFund -> DepositKind.StudyFund
        else -> null
    }

private const val DEPOSIT_MONTHS = 12L

/**
 * What the payslips of the last twelve months say went into funds of this [kind], in each currency.
 * It's only told of, as a fund's balance has it already.
 */
fun depositedInYear(
    payslips: List<PayslipWithDeposits>,
    kind: DepositKind,
    today: LocalDate
): Map<String, Deposited> = payslips.ofLastYear(today)
    .groupBy { it.payslip.currency }
    .mapValues { [_, all] -> all.flatMap { it.deposits }.filter { it.kind == kind } }
    .filterValues { it.isNotEmpty() }
    .mapValues { [_, all] -> all.deposited() }

private fun List<PayslipWithDeposits>.ofLastYear(today: LocalDate): List<PayslipWithDeposits> {
    val from = today.withDayOfMonth(1).minusMonths(DEPOSIT_MONTHS - 1)
    return filter { it.payslip.month in from..today }
}

/**
 * The payslips that [depositedInYear] is of, by their employer: a balance can't be divided so, as
 * several may put into one fund. [convert] gives an amount in one currency, or null.
 */
fun depositsByEmployer(
    payslips: List<PayslipWithDeposits>,
    today: LocalDate,
    convert: (amount: Long, from: String, day: LocalDate) -> Long?
): List<Division<PayslipWithDeposits>> = divide(
    payslips.ofLastYear(today).filter { it.deposits.isNotEmpty() },
    { it.payslip.employer }
) { [payslip, deposits] -> convert(deposits.deposited().total, payslip.currency, today) }

internal fun List<PayDeposit>.deposited() =
    Deposited(sumOf { it.employee }, sumOf { it.employer }, sumOf { it.severance })
