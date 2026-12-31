package com.example.mymaser.gui.finance

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.mymaser.R
import com.example.mymaser.currency.formatPercent
import com.example.mymaser.finance.data.LoanDetails
import com.example.mymaser.finance.domain.LoanOutlook
import com.example.mymaser.finance.domain.LoanYear
import com.example.mymaser.finance.domain.typedToMinor
import com.example.mymaser.gui.components.LabelValueRow
import com.example.mymaser.gui.components.Note
import com.example.mymaser.gui.components.TargetBar
import com.example.mymaser.gui.components.monthYearLabel
import com.example.mymaser.gui.components.surfaceCardColors
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews
import com.example.mymaser.gui.theme.tabular
import java.time.LocalDate
import java.time.YearMonth

/** Thousandths of a percent in the whole. */
private const val RATE_PARTS = 100_000.0

internal fun rateText(yearlyRate: Int): String =
    formatPercent(yearlyRate / RATE_PARTS, maxFractionDigits = 3)

/** How much of what was borrowed is paid off. */
@Composable
internal fun PaidOff(loan: LoanOutlook) {
    val paid = loan.paidOff ?: return
    val borrowed = loan.borrowed ?: return
    val fraction = paid.toDouble() / borrowed
    val style = MaterialTheme.typography.titleMedium.tabular
    LabelValueRow(
        stringResource(R.string.finance_loan_paid_off),
        almostPercent(fraction),
        style
    )
    TargetBar(fraction, Modifier.clearAndSetSemantics {})
    Note(
        stringResource(
            R.string.finance_saved_of,
            formatMinor(paid, loan.holding.currency),
            formatMinor(borrowed, loan.holding.currency)
        )
    )
}

/** What's paid next and what's left to pay, as far as it's known. */
@Composable
internal fun LoanAhead(loan: LoanOutlook) {
    val currency = loan.holding.currency
    val next = loan.next
    val hasAny = next != null || loan.yearlyRate != null || loan.lastDay != null ||
        loan.nextRateDay != null || loan.isLinked || loan.borrowed != null
    if (!hasAny) return
    Card(colors = surfaceCardColors(), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            PaidOff(loan)
            if (next != null) {
                AheadRow(
                    if (loan.isNextDated) {
                        stringResource(R.string.finance_schedule_next, next.day.shortLabel())
                    } else {
                        // Only a schedule knows the day of it.
                        stringResource(R.string.finance_loan_payment)
                    },
                    formatMinor(next.payment, currency)
                )
                val principal = loan.nextPrincipal ?: 0L
                Note(
                    splitText(
                        principal,
                        next.interest,
                        next.payment - principal - next.interest,
                        currency
                    )
                )
            }
            loan.yearlyRate?.let {
                AheadRow(stringResource(R.string.finance_loan_rate), rateText(it))
            }
            if (loan.isWhole) {
                AheadRow(
                    stringResource(R.string.finance_loan_payments_left),
                    loan.ahead.size.toString()
                )
            }
            loan.lastDay?.let {
                AheadRow(
                    stringResource(R.string.finance_schedule_last),
                    YearMonth.from(it).monthYearLabel()
                )
            }
            loan.interestThisYear?.let {
                AheadRow(
                    stringResource(R.string.finance_loan_interest_year),
                    formatMinor(it, currency)
                )
            }
            loan.interestLeft?.let {
                AheadRow(
                    stringResource(R.string.finance_schedule_interest),
                    formatMinor(it, currency)
                )
            }
            loan.nextRateDay?.let {
                AheadRow(stringResource(R.string.finance_loan_next_rate), it.shortLabel())
            }
            if (loan.borrowed != null && loan.paidOff == null) {
                AheadRow(
                    stringResource(R.string.finance_loan_borrowed),
                    formatMinor(loan.borrowed, currency)
                )
            }
            if (loan.isLinked) Note(stringResource(R.string.finance_loan_linked))
            if (next != null && loan.isEstimate) {
                Note(stringResource(R.string.finance_loan_estimate))
            }
        }
    }
}

@Composable
private fun AheadRow(label: String, value: String) =
    LabelValueRow(label, value, MaterialTheme.typography.titleMedium.tabular)

@Composable
internal fun splitText(principal: Long, interest: Long, other: Long, currency: String): String {
    val [off, paid, rest] = listOf(principal, interest, other).map { formatMinor(it, currency) }
    return if (other > 0) {
        stringResource(R.string.finance_loan_split_other, off, paid, rest)
    } else {
        stringResource(R.string.finance_loan_split, off, paid)
    }
}

/** Before the rest is asked for. */
private const val YEARS_SHOWN = 5

/** What's paid in each year ahead, and what's still owed at the end of it. */
@Composable
internal fun LoanYears(years: List<LoanYear>, currency: String) {
    var isOpen by rememberSaveable { mutableStateOf(false) }
    val shown = if (isOpen) years else years.take(YEARS_SHOWN)
    Card(colors = surfaceCardColors(), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            shown.forEach { year ->
                Column(Modifier.semantics(mergeDescendants = true) {}) {
                    LabelValueRow(
                        year.year.toString(),
                        stringResource(
                            R.string.finance_loan_year_left,
                            formatMinor(year.balance, currency)
                        ),
                        MaterialTheme.typography.bodyLarge.tabular,
                        inButton = true
                    )
                    Note(splitText(year.principal, year.interest, year.other, currency))
                }
            }
            if (years.size > YEARS_SHOWN) {
                TextButton(onClick = { isOpen = !isOpen }, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        stringResource(
                            if (isOpen) R.string.query_show_less else R.string.query_show_all
                        )
                    )
                }
            }
        }
    }
}

/** What paying more each time may save. Nothing of it is kept. */
@Composable
internal fun PayingMore(loan: LoanOutlook) {
    var typed by rememberSaveable { mutableStateOf("") }
    val more = typedToMinor(typed)?.takeIf { it > 0 }
    val faster = remember(loan, more) { more?.let(loan::payingMore) }
    val currency = loan.holding.currency
    Card(colors = surfaceCardColors(), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            MoneyField(
                typed,
                { typed = it },
                stringResource(
                    if (loan.isMonthly) {
                        R.string.finance_loan_more
                    } else {
                        R.string.finance_loan_more_payment
                    }
                ),
                currency
            )
            if (faster != null) {
                AheadRow(
                    stringResource(R.string.finance_loan_ends),
                    YearMonth.from(faster.lastDay).monthYearLabel()
                )
                AheadRow(
                    stringResource(R.string.finance_loan_more_sooner),
                    pluralStringResource(
                        R.plurals.finance_months_count,
                        faster.monthsSaved,
                        faster.monthsSaved
                    )
                )
                AheadRow(
                    stringResource(R.string.finance_loan_more_saved),
                    formatMinor(faster.interestSaved, currency)
                )
            }
            Note(stringResource(R.string.finance_loan_more_note))
        }
    }
}

/** What was borrowed and the days of a loan, all of which may stay empty. */
@Composable
internal fun DetailsFields(
    borrowed: String,
    onBorrowed: (String) -> Unit,
    lastDay: LocalDate?,
    /** Null when it's known from the payments. */
    onLastDay: ((LocalDate?) -> Unit)?,
    nextRateDay: LocalDate?,
    onNextRateDay: (LocalDate?) -> Unit,
    currency: String,
    today: LocalDate,
    hasBorrowed: Boolean = true
) {
    val until = today.plusYears(LONGEST_LOAN_YEARS)
    if (hasBorrowed) {
        MoneyField(
            borrowed,
            onBorrowed,
            stringResource(R.string.finance_loan_borrowed),
            currency
        )
    }
    onLastDay?.let { onPick ->
        DayRow(
            lastDay,
            stringResource(R.string.finance_schedule_last),
            from = FIRST_DAY,
            until = until,
            start = today,
            onClear = { onPick(null) },
            onPick = onPick
        )
    }
    DayRow(
        nextRateDay,
        stringResource(R.string.finance_loan_next_rate),
        from = FIRST_DAY,
        until = until,
        start = today,
        onClear = { onNextRateDay(null) },
        onPick = onNextRateDay
    )
}

private const val LONGEST_LOAN_YEARS = 50L

@ScreenPreviews
@Composable
private fun LoanCardsPreview() {
    MaserPreview {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val loan = sampleOutlook(LoanDetails(2, nextRateDay = LocalDate.of(2027, 6, 1)))
            LoanAhead(loan)
            LoanYears(loan.years(), "ILS")
            PayingMore(loan)
        }
    }
}
