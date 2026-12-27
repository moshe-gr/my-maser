package com.example.mymaser.finance.domain

import com.example.mymaser.finance.data.Account
import com.example.mymaser.finance.data.BalancePoint
import com.example.mymaser.finance.data.Holding
import com.example.mymaser.finance.data.Statement
import com.example.mymaser.finance.statement.StatementKind
import com.example.mymaser.finance.statement.minorToAmount
import com.example.mymaser.history.MonthTotal
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs

/** What something came to on a day, negative when it's owed. */
data class WorthPoint(
    val day: LocalDate,
    val amount: Long,
    /** By a loan's payment schedule, and not something the user or a bank said. */
    val isPlanned: Boolean = false
)

/** A part of the net worth: a bank account, or something the user typed in. */
data class Worth(
    val account: Account? = null,
    val holding: Holding? = null,
    val currency: String,
    /** At least one, oldest first. */
    val points: List<WorthPoint>
) {
    val latest: WorthPoint get() = points.last()

    /** What the user or a paper said it came to, without what a schedule makes of it. */
    val known: List<BalancePoint>
        get() = points.filterNot { it.isPlanned }
            .map { BalancePoint(holding?.id ?: 0, it.day, abs(it.amount)) }

    /**
     * Before the first day it's known for it counts as it was then, or adding what the user always
     * had would look like a gain.
     */
    fun on(day: LocalDate): Long = (points.lastOrNull { it.day <= day } ?: points.first()).amount
}

/**
 * Bank accounts by the balances of their statements, then what the user typed in. A loan with one
 * of the [schedules] goes down by it, up to [today].
 */
fun worthOf(
    accounts: List<Account>,
    statements: List<Statement>,
    holdings: List<Holding>,
    balances: List<BalancePoint>,
    today: LocalDate,
    schedules: List<LoanSchedule> = emptyList()
): List<Worth> {
    val statementsOf = statements.groupBy { it.accountId }
    val balancesOf = balances.groupBy { it.holdingId }
    val scheduleOf = schedules.associateBy { it.plan.holdingId }
    val inBank = accounts.filter { it.kind == StatementKind.Bank }.mapNotNull { account ->
        val points = statementsOf[account.id].orEmpty()
            .filter { it.closingCurrency == null || it.closingCurrency == account.currency }
            // Of two that end on one day, the later import is the fuller one.
            .sortedWith(compareBy({ it.lastDay }, { it.id }))
            .mapNotNull { one -> one.closingBalance?.let { WorthPoint(one.lastDay, it) } }
            .associateBy { it.day }.values.toList()
        if (points.isEmpty()) return@mapNotNull null
        Worth(account = account, currency = account.currency, points = points)
    }
    val typed = holdings.mapNotNull { holding ->
        val known = balancesOf[holding.id].orEmpty()
        val planned = scheduleOf[holding.id]?.pointsUntil(today, known).orEmpty()
        val points = (known.map { it to false } + planned.map { it to true })
            // What was found out on a day counts more than what was planned for it.
            .distinctBy { it.first.day }.sortedBy { it.first.day }
            .map { [point, isPlanned] ->
                val amount = if (holding.kind.isOwed) -point.amount else point.amount
                WorthPoint(point.day, amount, isPlanned)
            }
        if (points.isEmpty()) return@mapNotNull null
        Worth(holding = holding, currency = holding.currency, points = points)
    }
    return inBank + typed
}

/** [unconverted] are left out of the sums, as there's no exchange rate for them. */
data class NetWorth(val owned: Long, val owed: Long, val unconverted: Int) {
    val total: Long get() = owned - owed
}

/** [convert] gives an amount of a currency on a day in the one of the sums, or null. */
fun netWorth(
    parts: List<Worth>,
    day: LocalDate,
    convert: (amount: Long, from: String, day: LocalDate) -> Long?
): NetWorth {
    val amounts = parts.map { convert(it.on(day), it.currency, day) }
    val known = amounts.filterNotNull()
    return NetWorth(
        // An overdraft is owed too.
        owned = known.filter { it > 0 }.sum(),
        owed = -known.filter { it < 0 }.sum(),
        unconverted = amounts.count { it == null }
    )
}

/** By the last balances. One may be of a day to come, as a statement may list what's ahead. */
fun netWorthNow(
    parts: List<Worth>,
    today: LocalDate,
    convert: (amount: Long, from: String, day: LocalDate) -> Long?
): NetWorth = netWorth(parts, parts.maxOfOrNull { it.latest.day }.orLater(today), convert)

private fun LocalDate?.orLater(day: LocalDate) = if (this == null || this < day) day else this

private const val TREND_MONTHS = 12L

internal fun firstTrendMonth(today: LocalDate): YearMonth =
    YearMonth.from(today).minusMonths(TREND_MONTHS - 1)

/**
 * The net worth at the end of each of the last months, and today for this one. Empty while a single
 * month is known, or when an amount can't be converted, as its rate coming later isn't a gain.
 */
fun worthTrend(
    parts: List<Worth>,
    today: LocalDate,
    convert: (amount: Long, from: String, day: LocalDate) -> Long?
): List<MonthTotal> {
    val firstDay = parts.minOfOrNull { it.points.first().day } ?: return emptyList()
    val last = YearMonth.from(today)
    val first = maxOf(YearMonth.from(firstDay), firstTrendMonth(today))
    val worths = generateSequence(first) { it.plusMonths(1) }.takeWhile { it <= last }
        .map { month ->
            month to if (month == last) {
                netWorthNow(parts, today, convert)
            } else {
                netWorth(parts, month.atEndOfMonth(), convert)
            }
        }.toList()
    if (worths.size < 2 || worths.any { it.second.unconverted > 0 }) return emptyList()
    return worths.map { [month, worth] -> MonthTotal(month, minorToAmount(worth.total)) }
}

/** What's typed in is easily forgotten, and funds report about this often. */
private const val OLD_AFTER_MONTHS = 3L

fun isOldBalance(day: LocalDate, today: LocalDate): Boolean =
    day < today.minusMonths(OLD_AFTER_MONTHS)
