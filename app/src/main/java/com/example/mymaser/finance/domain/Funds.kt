package com.example.mymaser.finance.domain

import com.example.mymaser.finance.data.DepositKind
import com.example.mymaser.finance.data.FundLink
import com.example.mymaser.finance.data.Holding
import com.example.mymaser.finance.data.PayDeposit
import com.example.mymaser.finance.data.Payslip
import com.example.mymaser.finance.data.PayslipWithDeposits
import com.example.mymaser.finance.paper.labelKey
import java.time.LocalDate

/** Deposits that go to one place, as they're of one fund, employer and person; see [FundLink]. */
data class DepositSource(
    val kind: DepositKind,
    val fund: String,
    val employer: String,
    val owner: String,
    val currency: String
) {
    constructor(payslip: Payslip, deposit: PayDeposit) : this(
        deposit.kind,
        labelKey(deposit.fund),
        labelKey(payslip.employer),
        labelKey(payslip.owner.orEmpty()),
        payslip.currency
    )

    /** That it goes into the fund with this id, or into none that's here. */
    fun linkedTo(holdingId: Long?) = FundLink(kind, fund, employer, owner, holdingId)
}

/** Or a name of a letter or two would be in many others. */
private const val MIN_NAME = 3

/**
 * The id of the fund each source's deposits go into, by the user's [links] or else where it's sure:
 * by the fund's name, or when there's only one they can be of. Without those it isn't known of.
 */
fun fundsOf(
    payslips: List<PayslipWithDeposits>,
    holdings: List<Holding>,
    links: List<FundLink>
): Map<DepositSource, Long> {
    val months = payslips.flatMap { [payslip, deposits] ->
        deposits.map { DepositSource(payslip, it) to payslip.month }
    }.groupBy({ it.first }, { it.second }).mapValues { it.value.toSet() }
    return months.keys.mapNotNull { source ->
        fundOf(source, months, holdings.filter { it.mayHold(source) }, links)
            ?.let { source to it }
    }.toMap()
}

private fun fundOf(
    source: DepositSource,
    months: Map<DepositSource, Set<LocalDate>>,
    funds: List<Holding>,
    links: List<FundLink>
): Long? {
    fun linkOf(owner: String) = links.firstOrNull {
        it.kind == source.kind && it.fund == source.fund && it.employer == source.employer &&
            it.owner == owner
    }
    // It may have been said before it was said whose they are.
    val link = linkOf(source.owner) ?: linkOf("")
    if (link != null) {
        if (link.holdingId == null) return null
        funds.firstOrNull { it.id == link.holdingId }?.let { return it.id }
    }
    funds.filter { it.isCalled(source.fund) }.let { called ->
        if (called.isNotEmpty()) return called.singleOrNull()?.id
    }
    val only = funds.singleOrNull() ?: return null
    val others = months.filterKeys { only.mayHold(it) }
    val names = others.keys.map { it.fund }.filter { it.isNotEmpty() }.distinct()
    // Two of the same month are likely of two funds, or of two people.
    val areInTurn = others.values.sumOf { it.size } == others.values.flatten().distinct().size
    return only.id.takeIf { names.size <= 1 && areInTurn }
}

/** Whether nothing of [source] says that it can't go into this one. */
private fun Holding.mayHold(source: DepositSource): Boolean =
    kind.deposits == source.kind && currency == source.currency &&
        (owner == null || source.owner.isEmpty() || labelKey(owner) == source.owner)

private fun Holding.isCalled(fund: String): Boolean {
    if (fund.length < MIN_NAME) return false
    val own = labelKey(name)
    val company = labelKey(institution.orEmpty())
    return fund in own || (own.length >= MIN_NAME && own in fund) ||
        (company.length >= MIN_NAME && company in fund)
}

/** A [source] as the latest of its payslips has it, to ask whether it goes into a fund. */
data class FundSource(
    val source: DepositSource,
    val fund: String,
    val employer: String,
    val owner: String?,
    val month: LocalDate,
    /** Of that payslip. */
    val amount: Long,
    /** The one it's known to go into. */
    val holding: Holding?
)

/** All that may go into [fund], the latest first. */
fun Plans.sourcesFor(fund: Holding): List<FundSource> = payslips.flatMap { [payslip, deposits] ->
    deposits.groupBy { DepositSource(payslip, it) }.filterKeys(fund::mayHold)
        .map { [source, all] ->
            FundSource(
                source,
                all.first().fund,
                payslip.employer,
                payslip.owner,
                payslip.month,
                all.sumOf { it.employee + it.employer + it.severance },
                fundOf(source)
            )
        }
}.sortedByDescending { it.month }.distinctBy { it.source }
