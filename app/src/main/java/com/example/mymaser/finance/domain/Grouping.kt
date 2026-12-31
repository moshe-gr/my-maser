package com.example.mymaser.finance.domain

import com.example.mymaser.finance.data.DocumentDetail
import com.example.mymaser.finance.data.Holding
import com.example.mymaser.finance.data.HoldingKind
import com.example.mymaser.finance.data.Payslip
import com.example.mymaser.finance.data.PayslipWithDeposits
import com.example.mymaser.finance.paper.labelKey
import com.example.mymaser.finance.statement.institutionIn

/** What a page may be divided by instead of by kind. */
enum class DivideBy { Owner, Institution, Mortgage, Employer }

/** Some of a page's things that have a [name] in common, or that have none. */
data class Division<T>(
    /** As the first of them writes it. */
    val name: String?,
    val items: List<T>,
    /** What they come to, without those that are [unconverted]. */
    val amount: Long,
    /** How many have no exchange rate. */
    val unconverted: Int,
    /** Its part of all, or null when that isn't known or it's all there is. */
    val share: Double?
)

/**
 * [items] by what [nameOf] says each is of, in the order they're in. One name may be written a
 * little differently each time. The largest comes first, unless [isInOrder], and those without a
 * name come last. [amountOf] is null for what has no exchange rate.
 */
fun <T> divide(
    items: List<T>,
    nameOf: (T) -> String?,
    isInOrder: Boolean = false,
    amountOf: (T) -> Long?
): List<Division<T>> {
    val groups = items.groupBy { nameOf(it)?.let(::labelKey).orEmpty() }
    val amounts = groups.mapValues { [_, all] -> all.map(amountOf) }
    val total = amounts.values.flatten().takeIf { all -> all.all { it != null && it >= 0 } }
        ?.sumOf { it ?: 0L }?.takeIf { it > 0 && groups.size > 1 }
    val divisions = groups.map { [key, all] ->
        val known = amounts.getValue(key).filterNotNull()
        Division(
            name = if (key.isEmpty()) null else nameOf(all.first())?.trim(),
            items = all,
            amount = known.sum(),
            unconverted = all.size - known.size,
            share = total?.let { known.sum().toDouble() / it }
        )
    }
    val sorted = if (isInOrder) divisions else divisions.sortedByDescending { it.amount }
    return sorted.sortedBy { it.name == null }
}

/** Each of [names] once, as it's written first, to choose from instead of typing it again. */
fun namesOf(names: List<String?>): List<String> =
    names.filterNotNull().map { it.trim() }.filter { labelKey(it).isNotEmpty() }
        .distinctBy(::labelKey).sorted()

/** What a track or a loan is one of. Without a name the tracks of one bank are together. */
val Holding.mortgage: String?
    get() = partOf ?: institution.takeIf { kind == HoldingKind.Mortgage }

/** What the user changed of whose something is and what it's one of. Empty is none. */
data class HoldingAbout(
    val owner: String? = null,
    val institution: String? = null,
    val partOf: String? = null
)

/** The other tracks of the mortgage that [holding] is of. */
fun Plans.besides(holding: Holding): List<Holding> {
    val key = holding.mortgage?.let(::labelKey) ?: return emptyList()
    return holdings.filter {
        it.id != holding.id && it.kind.isOwed && it.mortgage?.let(::labelKey) == key
    }
}

/**
 * What to store of [holding] by what the user left in its form as [typed], and of [others], each by
 * its id. What wasn't changed isn't the user's word, so a later paper may still tell it. But a
 * person is never told by a paper, so those of [others] that nothing was said of get this one's.
 * They have to be as they're stored, as [described] doesn't tell that from what the user cleared.
 */
fun aboutChanges(
    holding: Holding,
    typed: HoldingAbout,
    others: List<Holding>
): Map<Long, HoldingAbout> {
    fun changed(to: String?, from: String?) =
        to.orEmpty().trim().takeIf { it != from.orEmpty().trim() }
    val about = HoldingAbout(
        changed(typed.owner, holding.owner),
        changed(typed.institution, holding.institution),
        changed(typed.partOf, holding.partOf)
    )
    val ofOthers = others.associate { other ->
        val lacking = holding.owner.takeIf { other.owner == null }
        other.id to about.copy(owner = about.owner ?: lacking)
    }
    return (ofOthers + (holding.id to about)).filterValues { it != HoldingAbout() }
}

/** Between the bank and the loan in a name that an import gave. */
private const val AFTER_INSTITUTION = " · "

private fun institutionOf(name: String): String? =
    name.substringBefore(AFTER_INSTITUTION, "").trim().ifEmpty { null }
        ?: institutionIn(listOf(name))

/**
 * These with what's known of them that the user didn't say: the bank by the name it was imported
 * with, and the mortgage by [mortgages], which are what documents say. It's only to be shown: saved,
 * a later document couldn't correct it. What the user says is none is null here too.
 */
fun List<Holding>.described(mortgages: List<DocumentDetail>): List<Holding> {
    val mortgageOf = mortgages.associate { it.holdingId to it.value }
    return map { holding ->
        holding.copy(
            owner = holding.owner?.ifBlank { null },
            institution = (holding.institution ?: institutionOf(holding.name))?.ifBlank { null },
            partOf = (holding.partOf ?: mortgageOf[holding.id])?.ifBlank { null }
        )
    }
}

/**
 * These with whose they are where the user said it only of others from the same employer. Not when
 * two people work there, as then it may be either's. It's only to be shown, as in [described].
 */
fun withOwners(payslips: List<Payslip>): List<Payslip> {
    val ownerAt = payslips.filter { it.owner != null }.groupBy { labelKey(it.employer) }
        .mapValues { [_, all] -> all.mapNotNull { it.owner }.distinctBy(::labelKey).singleOrNull() }
    return payslips.map {
        it.copy(owner = (it.owner ?: ownerAt[labelKey(it.employer)])?.ifBlank { null })
    }
}

/** The other payslips from the same employer as [payslip] that are of the same person. */
fun alikeOf(payslip: Payslip, payslips: List<PayslipWithDeposits>): Set<Long> =
    payslips.map { it.payslip }.filter {
        it.id != payslip.id && labelKey(it.employer) == labelKey(payslip.employer) &&
            labelKey(it.owner.orEmpty()) == labelKey(payslip.owner.orEmpty())
    }.map { it.id }.toSet()

/** What loans may be sorted by. What isn't known of a loan has it come last. */
enum class LoanOrder { Amount, Interest, LastDay, NextPayment }

/** [sizeOf] is what's owed, in one currency. */
fun List<LoanOutlook>.inOrder(order: LoanOrder, sizeOf: (LoanOutlook) -> Long?): List<LoanOutlook> =
    when (order) {
        LoanOrder.Amount -> sortedWith(largestFirst(sizeOf))
        LoanOrder.Interest -> sortedWith(largestFirst { it.yearlyRate })
        LoanOrder.LastDay -> sortedWith(compareBy(nullsLast()) { it.lastDay })
        LoanOrder.NextPayment -> sortedWith(compareBy(nullsLast()) { it.next?.day })
    }

enum class SavingOrder { Amount, Change }

/** [convert] gives an amount of one of them in one currency, or null. */
fun List<SavingOutlook>.inOrder(
    order: SavingOrder,
    convert: (SavingOutlook, Long) -> Long?
): List<SavingOutlook> = when (order) {
    SavingOrder.Amount -> sortedWith(largestFirst { convert(it, it.amount) })

    SavingOrder.Change -> sortedWith(
        largestFirst { one -> (one.sinceYear ?: one.sinceLast)?.let { convert(one, it.amount) } }
    )
}

private fun <T, C : Comparable<C>> largestFirst(of: (T) -> C?): Comparator<T> =
    compareBy(nullsLast(reverseOrder()), of)
