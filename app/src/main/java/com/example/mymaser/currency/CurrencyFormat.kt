package com.example.mymaser.currency

import androidx.core.text.BidiFormatter
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs

/** Adding up the same amounts in another order leaves a total off by less than this part of it. */
private const val NO_CHANGE = 1e-12

fun formatCurrency(
    amount: Double,
    trimWholeDecimals: Boolean = false,
    currencyCode: String
): String {
    val symbol = SupportedCurrency.symbolFor(currencyCode)
    val number = formatNumber(amount, trimWholeDecimals)
    return BidiFormatter.getInstance().unicodeWrap("$symbol$number")
}

/**
 * [amount] with two decimals in the user's locale. Half a cent is rounded up, as in the CSV: 10% of
 * 100.25 is 10.03, where Android by itself makes it 10.02.
 */
internal fun formatNumber(amount: Double, trimWholeDecimals: Boolean): String {
    val format = NumberFormat.getNumberInstance(Locale.getDefault())
    if (!amount.isFinite()) return format.format(amount)
    val rounded = BigDecimal.valueOf(amount).setScale(2, RoundingMode.HALF_UP)
    val isWhole = rounded.stripTrailingZeros().scale() <= 0
    val fractionDigits = if (trimWholeDecimals && isWhole) 0 else 2
    return format.apply {
        minimumFractionDigits = fractionDigits
        maximumFractionDigits = fractionDigits
    }.format(rounded)
}

fun formatSignedCurrency(amount: Double, isNegative: Boolean, currencyCode: String): String {
    val sign = if (isNegative) "−" else "+"
    return BidiFormatter.getInstance()
        .unicodeWrap(sign + formatCurrency(abs(amount), false, currencyCode))
}

/** A [fraction] as a locale percentage; [signed] adds + or − except when nothing changed. */
fun formatPercent(fraction: Double, signed: Boolean = false, maxFractionDigits: Int = 0): String {
    val text = NumberFormat.getPercentInstance(Locale.getDefault())
        .apply { maximumFractionDigits = maxFractionDigits }
        .format(abs(fraction))
    return when {
        !signed -> text
        fraction > NO_CHANGE -> "+$text"
        fraction < -NO_CHANGE -> "−$text"
        else -> text
    }
}
