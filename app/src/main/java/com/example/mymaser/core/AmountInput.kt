package com.example.mymaser.core

import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.ulp

/** The most decimals the form takes. */
private const val MAX_DECIMALS = 5

/** As typed in the form: no grouping, no exponent, and no decimals beyond those it takes. */
fun formatAmountInput(amount: Double): String =
    amount.toFormDecimals().stripTrailingZeros().toPlainString()

private fun Double.toFormDecimals(): BigDecimal =
    BigDecimal.valueOf(this).setScale(MAX_DECIMALS, RoundingMode.HALF_EVEN)

private val AMOUNT_INPUT = Regex("^\\d{0,12}\\.?\\d{0,$MAX_DECIMALS}$")

/** Returns the normalized text when [input] is a valid partial amount, otherwise null. */
fun sanitizeAmountInput(input: String): String? =
    input.replace(',', '.').takeIf { AMOUNT_INPUT.matches(it) }

/** Whether an entry can have the amount: a positive one that the form could show and take. */
fun isUsableAmount(amount: Double): Boolean = amount >= 0.00001 && amount < 1e12

/**
 * An [amount] from Gemini or a typed note as the form would take it, or null when it isn't usable.
 * One Gemini added up may come as 300.29999999999995, which is no longer the same amount as 300.3.
 */
fun usableAmount(amount: Double): Double? = amount.takeIf(::isUsableAmount)
    ?.toFormDecimals()?.toDouble()?.takeIf(::isUsableAmount)

/**
 * Whether two entries are of the same amount, as far as a `Float` could tell: 250,000.57 may have
 * been saved as 250,000.56 when amounts were `Float`s. Only for recognizing an entry. When one is
 * changed, these are two amounts.
 */
fun isSameAmount(a: Double, b: Double): Boolean = a.toFloat() == b.toFloat()

/** Beyond these decimals, what a sum or a percentage gives is noise. */
private const val EXACT_DECIMALS = 8

/**
 * As amounts are shown, with two decimals and half a cent rounded up. 15% of 4.10 comes as
 * 0.6149999999999999, which is half a cent too.
 */
fun Double.roundedToCents(): BigDecimal = BigDecimal.valueOf(this)
    .setScale(EXACT_DECIMALS, RoundingMode.HALF_EVEN).setScale(2, RoundingMode.HALF_UP)

/**
 * Amounts used to be `Float`s, so 19.99 was kept as 19.989999771118164. Gives back the amount with
 * the fewest decimals, two or more, that such a value stands for. Any other value stays as it is.
 */
fun Double.withoutFloatNoise(): Double {
    val float = toFloat()
    if (float.toDouble() != this || this % 1.0 == 0.0) return this
    val roundings = (2..MAX_DECIMALS).map { decimals ->
        val scale = 10.0.pow(decimals)
        round(this * scale) / scale
    }
    return roundings.firstOrNull { abs(it - this) <= float.ulp / 2 } ?: roundings.last()
}

/** The number that was typed, rather than the nearest one a `Float` can hold. */
fun Float.toExact(): Double = toDouble().withoutFloatNoise()
