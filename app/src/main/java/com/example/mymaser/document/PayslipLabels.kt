package com.example.mymaser.document

import java.time.YearMonth

/** A month in words, as payslips print the one they're for. */
internal val PAY_MONTH = Regex("(\\p{L}+) (20\\d{2})")

/** The month of a [match] of [PAY_MONTH], when its word is a month's name. */
internal fun payMonth(match: MatchResult): YearMonth? {
    val [name, year] = match.destructured
    return MONTH_NAMES[name.lowercase()]?.let { YearMonth.of(year.toInt(), it) }
}

/** The employer's number at the Tax Authority, printed under its name and address. */
internal const val TAX_FILE = "תיק ניכויים"

internal val PAYSLIP_TITLE = Regex(
    "(?<!\\p{L})תלוש ה?(?:שכר|משכורת)(?!\\p{L})|\\b(?:pay ?slip|pay ?stub|salary slip)\\b",
    RegexOption.IGNORE_CASE
)
