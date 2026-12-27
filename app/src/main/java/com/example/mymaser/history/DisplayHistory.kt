package com.example.mymaser.history

import com.example.mymaser.currency.RateTable
import java.time.ZoneId
import kotlin.math.abs

fun History.epochDay(zone: ZoneId): Long = localDate(zone).toEpochDay()

/** Entries already in [displayCurrency]; the rest are still waiting for a rate. */
fun List<History>.countable(displayCurrency: String) = filter { it.currency == displayCurrency }

/**
 * Entries as shown in [displayCurrency]. Entries that can't be converted yet keep their original
 * amount and currency and are counted in [unconverted], so totals can leave them out.
 */
data class DisplayHistory(val entries: List<History>, val unconverted: Int) {
    fun countable(displayCurrency: String) = entries.countable(displayCurrency)
}

fun toDisplay(
    entries: List<History>,
    displayCurrency: String,
    rates: RateTable,
    zone: ZoneId
): DisplayHistory {
    var unconverted = 0
    val shown = entries.map { entry ->
        if (entry.currency == displayCurrency) {
            entry
        } else {
            rates.convert(
                entry.amount.toDouble(),
                entry.currency,
                displayCurrency,
                entry.epochDay(zone)
            )
                ?.let { entry.copy(amount = it.toFloat(), currency = displayCurrency) }
                ?: entry.also { unconverted++ }
        }
    }
    return DisplayHistory(shown, unconverted)
}

/** A one-off correction carried over from the old stored running total. */
data class BalanceAdjustment(val amount: Double, val currency: String, val epochDay: Long)

/** The old running total minus what the entries add up to, or null when they already agree. */
fun openingAdjustment(storedTotal: Float?, entries: List<History>): Double? {
    val stored = storedTotal ?: return null
    val difference = stored - entries.sumOf { it.maserDelta.toDouble() }
    return difference.takeIf { abs(it) >= 0.01 }
}

/** Maser still owed, in [displayCurrency]; entries without a rate yet are left out. */
fun maserBalance(
    display: DisplayHistory,
    adjustment: BalanceAdjustment?,
    displayCurrency: String,
    rates: RateTable
): Double {
    val fromEntries = display.countable(displayCurrency).sumOf { it.maserDelta.toDouble() }
    val fromAdjustment = adjustment?.let {
        rates.convert(it.amount, it.currency, displayCurrency, it.epochDay)
    } ?: 0.0
    return fromEntries + fromAdjustment
}
