package com.example.mymaser.finance.domain

import com.example.mymaser.finance.data.LoanTerms
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.roundToLong

/** An estimate, as if the rate and the payment never change and nothing is linked to an index. */
sealed interface LoanForecast {
    data class Ends(val month: YearMonth, val interest: Long) : LoanForecast

    /** The payment doesn't cover the interest, or it would take longer than any loan is for. */
    data object Never : LoanForecast
}

/** Thousandths of a percent in the whole, for each month of a year. */
private const val MONTHLY_RATE_PARTS = 100_000.0 * 12

/** No loan is for longer. */
private const val MAX_LOAN_MONTHS = 100 * 12

/** From a [balance] owed on [day], paid once a month from the next month on. */
fun forecastLoan(balance: Long, day: LocalDate, terms: LoanTerms): LoanForecast {
    var left = balance
    var interest = 0L
    repeat(MAX_LOAN_MONTHS) { month ->
        if (left <= 0) {
            return LoanForecast.Ends(YearMonth.from(day).plusMonths(month.toLong()), interest)
        }
        val added = (left * (terms.yearlyRate / MONTHLY_RATE_PARTS)).roundToLong()
        if (terms.payment <= added) return LoanForecast.Never
        interest += added
        left += added - terms.payment
    }
    return LoanForecast.Never
}
