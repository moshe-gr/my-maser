package com.example.mymaser.gui

import android.content.res.Resources
import com.example.mymaser.R
import com.example.mymaser.ai.LocalAnswer
import com.example.mymaser.ai.SuggestedQuestion
import com.example.mymaser.currency.SupportedCurrency
import com.example.mymaser.currency.formatCurrency
import com.example.mymaser.gui.components.forecastText
import com.example.mymaser.gui.components.monthYearLabel
import kotlin.math.abs

/** Below this the balance counts as zero, as on Home. */
private const val ZERO_TOLERANCE = 0.005

/** A projected credit that's higher by less than this isn't worth mentioning. */
private const val NOTICEABLE = 0.5

val SuggestedQuestion.textRes: Int
    get() = when (this) {
        SuggestedQuestion.GivenThisYear -> R.string.chat_suggestion_year
        SuggestedQuestion.MaserLeft -> R.string.chat_suggestion_balance
        SuggestedQuestion.TaxCredit -> R.string.chat_suggestion_tax
        SuggestedQuestion.BestMonth -> R.string.chat_suggestion_month
    }

/** The answer in words, with amounts in [currency] except the tax credit's, which are in shekels. */
fun LocalAnswer.text(resources: Resources, currency: String): String {
    val lines = when (this) {
        is LocalAnswer.GivenThisYear -> lines(resources, currency)
        is LocalAnswer.MaserLeft -> lines(resources, currency)
        is LocalAnswer.TaxCredit -> lines(resources)
        is LocalAnswer.BestMonth -> listOf(line(resources, currency))
    }
    val waiting = waitingForRates.takeIf { it > 0 }
        ?.let { resources.getQuantityString(R.plurals.rates_pending, it, it) }
    return (lines + listOfNotNull(waiting)).joinToString("\n")
}

internal fun money(amount: Double, currency: String) =
    formatCurrency(amount, trimWholeDecimals = true, currencyCode = currency)

private fun LocalAnswer.GivenThisYear.lines(resources: Resources, currency: String) =
    if (count == 0) {
        listOf(resources.getString(R.string.answer_year_none, year))
    } else {
        listOfNotNull(
            resources.getQuantityString(
                R.plurals.answer_year_total,
                count,
                count,
                money(total, currency),
                year
            ),
            if (taxOnly > 0) {
                resources.getString(R.string.answer_year_tax_only, money(taxOnly, currency))
            } else {
                null
            }
        )
    }

private fun LocalAnswer.MaserLeft.lines(resources: Resources, currency: String): List<String> {
    val amount = money(abs(balance), currency)
    val now = when {
        balance > ZERO_TOLERANCE -> resources.getString(R.string.answer_balance_owed, amount)
        balance < -ZERO_TOLERANCE -> resources.getString(R.string.answer_balance_ahead, amount)
        else -> resources.getString(R.string.answer_balance_clear)
    }
    return listOfNotNull(now, forecast?.let { forecastText(it, resources, currency) })
}

private fun LocalAnswer.TaxCredit.lines(resources: Resources): List<String> {
    fun shekels(amount: Double) = money(amount, SupportedCurrency.ILS.code)

    if (current.eligible <= 0) return listOf(resources.getString(R.string.tax_credit_none))
    return listOfNotNull(
        when {
            current.reachedMinimum -> resources.getString(
                if (isOver) R.string.answer_tax_year else R.string.answer_tax_so_far,
                shekels(current.credit),
                current.year,
                shekels(current.eligible)
            )

            isOver -> resources.getString(
                R.string.tax_credit_year_below_minimum,
                shekels(current.eligible)
            )

            else -> resources.getString(
                R.string.tax_credit_min_progress,
                shekels(current.eligible),
                shekels(current.minimum)
            )
        },
        if (current.overCap > 0) {
            resources.getString(R.string.tax_credit_over_cap, shekels(current.overCap))
        } else {
            null
        },
        if (projected.credit > current.credit + NOTICEABLE) {
            resources.getString(R.string.answer_tax_projected, shekels(projected.credit))
        } else {
            null
        },
        resources.getString(R.string.tax_credit_estimate_note)
    )
}

private fun LocalAnswer.BestMonth.line(resources: Resources, currency: String): String =
    if (month == null) {
        resources.getString(R.string.answer_month_none)
    } else {
        resources.getQuantityString(
            R.plurals.answer_month,
            count,
            count,
            month.monthYearLabel(),
            money(total, currency)
        )
    }
