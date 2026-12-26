package com.example.mymaser.finance.domain

import com.example.mymaser.finance.data.LoanTerms

/** The payment and rate of a loan as they're typed. Both or none are needed. */
class TermsInput(payment: String, rate: String) {
    private val isEmpty = payment.isBlank() && rate.isBlank()
    private val amount = typedToMinor(payment)?.takeIf { it > 0 }
    private val yearlyRate = typedToRate(rate)

    val needsPayment = !isEmpty && amount == null
    val needsRate = !isEmpty && yearlyRate == null
    val isValid = !needsPayment && !needsRate

    /** Of no holding yet. */
    val terms: LoanTerms? = if (amount != null && yearlyRate != null) {
        LoanTerms(holdingId = 0, payment = amount, yearlyRate = yearlyRate)
    } else {
        null
    }
}
