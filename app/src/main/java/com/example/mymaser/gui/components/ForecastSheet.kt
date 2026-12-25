package com.example.mymaser.gui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.mymaser.R
import com.example.mymaser.currency.SupportedCurrency
import com.example.mymaser.gui.formatCurrency
import com.example.mymaser.gui.formatSignedCurrency
import com.example.mymaser.gui.theme.maserColors
import com.example.mymaser.gui.theme.tabular
import com.example.mymaser.history.MonthTotal
import com.example.mymaser.history.SourceProjection
import com.example.mymaser.history.TaxYearCredit
import com.example.mymaser.history.YearEndForecast
import com.example.mymaser.history.YearPace
import kotlin.math.abs

/** The forecast broken down: balance by month, the recurring sources behind it, pace and tax credit. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ForecastSheet(
    forecast: YearEndForecast?,
    pace: YearPace?,
    taxCredit: TaxYearCredit?,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberSheetState()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            SheetTitle(stringResource(R.string.forecast_title))

            if (forecast != null) {
                Text(forecastText(forecast), style = MaterialTheme.typography.bodyLarge)
                ForecastPath(forecast)
                if (forecast.months.any { it.balance > 0 }) {
                    MonthlyBarChart(
                        months = forecast.months.map { month ->
                            // What's called clear mustn't be drawn as paid ahead.
                            val isClear = month.balance in -CLEAR_TOLERANCE..0.0
                            MonthTotal(month.month, if (isClear) 0.0 else month.balance)
                        },
                        color = MaterialTheme.colorScheme.primary,
                        title = stringResource(R.string.forecast_chart_title),
                        valueText = { balanceText(it) }
                    )
                }
                val sources = forecast.sources.filter { it.total != 0.0 }
                if (sources.isNotEmpty()) {
                    SectionTitle(stringResource(R.string.forecast_sources_title))
                    sources.forEach { SourceRow(it) }
                }
            } else {
                Text(
                    stringResource(R.string.forecast_no_recurring),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            pace?.takeIf { it.targetShare > 0 }?.let {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SectionTitle(stringResource(R.string.forecast_pace_title))
                Text(paceText(it), style = MaterialTheme.typography.bodyLarge)
                PaceBar(it)
                Text(
                    stringResource(
                        R.string.forecast_pace_detail,
                        formatCurrency(it.income, trimWholeDecimals = true),
                        formatCurrency(it.owed, trimWholeDecimals = true),
                        formatCurrency(it.given, trimWholeDecimals = true)
                    ),
                    style = MaterialTheme.typography.bodyMedium.tabular,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            taxCredit?.takeIf { it.eligible > 0 }?.let { tax ->
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SectionTitle(stringResource(R.string.tax_credit_title))
                val ils = SupportedCurrency.ILS.code
                Text(
                    if (tax.reachedMinimum) {
                        stringResource(
                            R.string.forecast_tax_projection,
                            formatCurrency(
                                tax.eligible,
                                trimWholeDecimals = true,
                                currencyCode = ils
                            ),
                            formatCurrency(tax.credit, trimWholeDecimals = true, currencyCode = ils)
                        )
                    } else {
                        stringResource(
                            R.string.tax_credit_below_minimum,
                            formatCurrency(
                                tax.minimum,
                                trimWholeDecimals = true,
                                currencyCode = ils
                            )
                        )
                    },
                    style = MaterialTheme.typography.bodyLarge
                )
                Note(stringResource(R.string.tax_credit_estimate_note))
            }
        }
    }
}

/** Where the balance stands now, where it ends up, and what the expected entries add or give. */
@Composable
private fun ForecastPath(forecast: YearEndForecast) {
    val incomeAdds = forecast.sources.filter { !it.isDonation }.sumOf { it.total }
    val donationsGive = -forecast.sources.filter { it.isDonation }.sumOf { it.total }
    val changes = buildList {
        if (incomeAdds > 0) {
            add(
                stringResource(
                    R.string.forecast_income_adds,
                    formatCurrency(incomeAdds, trimWholeDecimals = true)
                )
            )
        }
        if (donationsGive > 0) {
            add(
                stringResource(
                    R.string.forecast_donations_give,
                    formatCurrency(donationsGive, trimWholeDecimals = true)
                )
            )
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            stringResource(
                R.string.forecast_path,
                balanceText(forecast.start),
                balanceText(forecast.balance)
            ),
            style = MaterialTheme.typography.bodyMedium.tabular
        )
        if (changes.isNotEmpty()) {
            Text(
                changes.joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium.tabular,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.semantics { heading() }
    )
}

@Composable
private fun SourceRow(source: SourceProjection) {
    val counts = buildList {
        if (source.remaining > 0) {
            add(
                pluralStringResource(
                    R.plurals.forecast_remaining,
                    source.remaining,
                    source.remaining
                )
            )
        }
        if (source.skipped > 0) {
            add(pluralStringResource(R.plurals.forecast_skipped, source.skipped, source.skipped))
        }
    }.joinToString(" · ")
    LabelValueRow(
        label = source.name,
        value = formatSignedCurrency(abs(source.total), isNegative = source.total < 0),
        valueStyle = MaterialTheme.typography.bodyLarge.tabular,
        valueColor = with(MaterialTheme.maserColors) { if (source.isDonation) donation else income }
    )
    Text(
        stringResource(
            R.string.forecast_source_detail,
            formatCurrency(source.amount, trimWholeDecimals = true),
            counts
        ),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}
