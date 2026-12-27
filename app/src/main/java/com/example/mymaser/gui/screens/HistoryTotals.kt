package com.example.mymaser.gui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.mymaser.R
import com.example.mymaser.currency.SupportedCurrency
import com.example.mymaser.currency.formatCurrency
import com.example.mymaser.currency.formatPercent
import com.example.mymaser.gui.LocalDisplayCurrency
import com.example.mymaser.gui.components.isLargeText
import com.example.mymaser.gui.formatCurrency
import com.example.mymaser.gui.formatSignedCurrency
import com.example.mymaser.gui.theme.maserColors
import com.example.mymaser.gui.theme.tabular
import com.example.mymaser.history.History
import com.example.mymaser.history.SummaryPeriod
import com.example.mymaser.history.TaxYearCredit
import com.example.mymaser.history.countable
import com.example.mymaser.history.periodTotals
import com.example.mymaser.history.taxYearDonations
import java.time.ZonedDateTime

/**
 * Income and donation totals of [entries] in the display currency; those awaiting a rate are left
 * out. With a weight in a [FlowRow], they move below the label rather than being cut off beside it.
 */
@Composable
internal fun EntryTotals(entries: List<History>, modifier: Modifier = Modifier) {
    val currency = LocalDisplayCurrency.current
    val [donations, incomes] = remember(entries, currency) {
        entries.countable(currency).partition { it.isDonation }
            .let { [donations, incomes] -> donations.total() to incomes.total() }
    }
    AmountTotals(incomes, donations, modifier)
}

private fun List<History>.total() = sumOf { it.amount.toDouble() }

@Composable
private fun AmountTotals(
    incomeTotal: Double,
    donationTotal: Double,
    modifier: Modifier = Modifier
) {
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)
    ) {
        if (incomeTotal > 0) {
            Text(
                text = formatSignedCurrency(incomeTotal, isNegative = false),
                style = MaterialTheme.typography.labelMedium.tabular,
                color = MaterialTheme.maserColors.income
            )
        }
        if (donationTotal > 0) {
            Text(
                text = formatSignedCurrency(donationTotal, isNegative = true),
                style = MaterialTheme.typography.labelMedium.tabular,
                color = MaterialTheme.maserColors.donation
            )
        }
    }
}

/** How many entries match the filters and what they add up to. */
@Composable
internal fun ResultsSummary(entries: List<History>, onClear: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 4.dp)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        FlowRow(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            itemVerticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = pluralStringResource(R.plurals.results_count, entries.size, entries.size),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            EntryTotals(entries, Modifier.weight(1f))
        }
        TextButton(onClick = onClear) {
            Text(stringResource(R.string.clear_filters))
        }
    }
}

/** This tax year's donations, including tax-only ones, for filing receipts. */
@Composable
internal fun TaxYearDonationsLine(
    history: List<History>,
    now: ZonedDateTime,
    modifier: Modifier = Modifier
) {
    val currency = LocalDisplayCurrency.current
    val donations =
        remember(history, now, currency) { taxYearDonations(history.countable(currency), now) }
    if (donations.total <= 0) return
    val total = formatCurrency(donations.total)
    Text(
        text = if (donations.taxOnly > 0) {
            stringResource(
                R.string.tax_year_total_with_tax_only,
                donations.year,
                total,
                formatCurrency(donations.taxOnly)
            )
        } else {
            stringResource(R.string.tax_year_total, donations.year, total)
        },
        style = MaterialTheme.typography.labelMedium.tabular,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier
    )
}

/** This year at a glance, with this tax year's donations, opening the overview and tax-credit sheets. */
@Composable
internal fun OverviewCard(
    history: List<History>,
    now: ZonedDateTime,
    taxYear: TaxYearCredit?,
    onOverview: () -> Unit,
    onTaxCredit: () -> Unit
) {
    val currency = LocalDisplayCurrency.current
    val totals = remember(history, currency, now) {
        periodTotals(history.countable(currency), SummaryPeriod.ThisYear, now)
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer
        )
    ) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp)) {
            FlowRow(
                itemVerticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    stringResource(R.string.overview_this_year, now.year),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.semantics { heading() }
                )
                AmountTotals(
                    totals.income,
                    totals.donations,
                    if (isLargeText()) Modifier else Modifier.weight(1f)
                )
                totals.givenShare?.let {
                    Text(
                        formatPercent(it, maxFractionDigits = 1),
                        style = MaterialTheme.typography.labelMedium.tabular,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            TaxYearDonationsLine(history, now, Modifier.padding(top = 4.dp))
            taxYear?.takeIf { it.credit > 0 }?.let {
                Text(
                    stringResource(
                        R.string.tax_year_credit_line,
                        it.year,
                        formatCurrency(
                            it.credit,
                            trimWholeDecimals = true,
                            currencyCode = SupportedCurrency.ILS.code
                        )
                    ),
                    style = MaterialTheme.typography.labelMedium.tabular,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Row(Modifier.align(Alignment.End)) {
                TextButton(onClick = onOverview) { Text(stringResource(R.string.overview_title)) }
                TextButton(onClick = onTaxCredit) {
                    Text(stringResource(R.string.tax_credit_title))
                }
            }
        }
    }
}
