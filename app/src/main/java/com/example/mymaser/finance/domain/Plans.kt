package com.example.mymaser.finance.domain

import com.example.mymaser.finance.data.Budget
import com.example.mymaser.finance.data.FundLink
import com.example.mymaser.finance.data.Goal
import com.example.mymaser.finance.data.Holding
import com.example.mymaser.finance.data.LoanDetails
import com.example.mymaser.finance.data.LoanTerms
import com.example.mymaser.finance.data.PayslipWithDeposits
import com.example.mymaser.finance.statement.MINOR_DIGITS
import com.example.mymaser.finance.statement.parseMoney
import java.math.BigDecimal
import java.time.LocalDate

/** What the user plans, what they own and owe, and their payslips. */
data class Plans(
    val budgets: List<Budget> = emptyList(),
    val goals: List<Goal> = emptyList(),
    val worth: List<Worth> = emptyList(),
    val loanTerms: List<LoanTerms> = emptyList(),
    val schedules: List<LoanSchedule> = emptyList(),
    val payslips: List<PayslipWithDeposits> = emptyList(),
    val loanDetails: List<LoanDetails> = emptyList(),
    val fundLinks: List<FundLink> = emptyList()
) {
    /** All that's typed in or imported, with what's known of each; see [described]. */
    val holdings: List<Holding> = worth.mapNotNull { it.holding }

    private val funds: Map<DepositSource, Long> by lazy { fundsOf(payslips, holdings, fundLinks) }

    /** Null when it isn't known where they go. */
    fun fundOf(source: DepositSource): Holding? =
        funds[source]?.let { id -> holdings.firstOrNull { it.id == id } }

    /** The names that are used already. */
    val people: List<String>
        get() = namesOf(holdings.map { it.owner } + payslips.map { it.payslip.owner })
    val institutions: List<String> get() = namesOf(holdings.map { it.institution })
    val mortgages: List<String> get() = namesOf(holdings.map { it.partOf })

    /** Whether there's anything beside the accounts. */
    val hasAny: Boolean
        get() = budgets.isNotEmpty() || goals.isNotEmpty() || payslips.isNotEmpty() ||
            worth.any { it.holding != null }

    /** What exchange rates are needed for; goals are never converted. */
    val currencies: Set<String>
        get() = (
            budgets.map { it.currency } + worth.map { it.currency } +
                payslips.map { it.payslip.currency }
            ).toSet()

    /**
     * The first day they're needed for, or null with nothing to convert. A balance may be decades
     * old, but it's only converted on the days the trend shows.
     */
    fun ratesFrom(today: LocalDate): LocalDate? = listOfNotNull(
        worth.minOfOrNull { it.points.first().day }
            ?.coerceIn(firstTrendMonth(today).atDay(1), today),
        today.withDayOfMonth(1).takeIf { budgets.isNotEmpty() || payslips.isNotEmpty() }
    ).minOrNull()
}

private val TYPED_AMOUNT = Regex("[\\d.,]{0,16}")

/** Whether an amount being typed can still become one. */
fun isAmountTyping(text: String): Boolean = TYPED_AMOUNT.matches(text)

private val DECIMAL_COMMA = Regex("^(\\d+),(\\d{1,2})$")

/**
 * A typed amount in the smallest unit, or null. `250,000` is a quarter of a million, and not 250 as
 * where a comma always starts the decimals; `12,5` can only be those.
 */
fun typedToMinor(text: String): Long? =
    parseMoney(text.trim().replace(DECIMAL_COMMA, "$1.$2").removeSuffix("."))?.minor

/** For a field, without decimals that say nothing. */
fun minorToTyped(minor: Long): String {
    val amount = BigDecimal.valueOf(minor, MINOR_DIGITS)
    return if (minor % MINOR_PER_UNIT == 0L) {
        amount.toBigInteger().toString()
    } else {
        amount.toPlainString()
    }
}

private const val RATE_DIGITS = 3
private val TYPED_RATE = Regex("(\\d{1,2})(?:[.,](\\d{0,$RATE_DIGITS}))?")

/** A yearly percentage as `LoanTerms` keeps it, or null for what's no rate. */
fun typedToRate(text: String): Int? {
    val [_, whole, decimals] = TYPED_RATE.matchEntire(text.trim())?.groupValues ?: return null
    return (whole + decimals.padEnd(RATE_DIGITS, '0')).toInt()
}

fun rateToTyped(rate: Int): String =
    BigDecimal.valueOf(rate.toLong(), RATE_DIGITS).stripTrailingZeros().toPlainString()
