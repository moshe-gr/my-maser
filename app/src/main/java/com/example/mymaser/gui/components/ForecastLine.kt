package com.example.mymaser.gui.components

import android.content.res.Resources
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import com.example.mymaser.R
import com.example.mymaser.currency.formatCurrency
import com.example.mymaser.currency.formatPercent
import com.example.mymaser.gui.LocalDisplayCurrency
import com.example.mymaser.gui.formatCurrency
import com.example.mymaser.gui.theme.maserColors
import com.example.mymaser.history.MonthProjection
import com.example.mymaser.history.MonthTotal
import com.example.mymaser.history.YearEndForecast
import com.example.mymaser.history.YearPace
import kotlin.math.abs

private const val CLEAR_TOLERANCE = 0.5
private const val PACE_DIGITS = 1

@Composable
fun forecastText(forecast: YearEndForecast): String =
    forecastText(forecast, LocalResources.current, LocalDisplayCurrency.current)

fun forecastText(forecast: YearEndForecast, resources: Resources, currency: String): String = when {
    forecast.balance > CLEAR_TOLERANCE -> resources.getString(
        R.string.forecast_owed,
        formatCurrency(forecast.balance, trimWholeDecimals = true, currency),
        formatCurrency(forecast.monthlyToClear, trimWholeDecimals = true, currency)
    )

    forecast.balance < -CLEAR_TOLERANCE -> resources.getString(
        R.string.forecast_ahead,
        formatCurrency(-forecast.balance, trimWholeDecimals = true, currency)
    )

    else -> resources.getString(R.string.forecast_clear)
}

/** A maser balance in words: owed, given ahead, or all given. */
@Composable
fun balanceText(balance: Double): String = when {
    balance > CLEAR_TOLERANCE ->
        stringResource(
            R.string.forecast_state_owed,
            formatCurrency(balance, trimWholeDecimals = true)
        )

    balance < -CLEAR_TOLERANCE ->
        stringResource(
            R.string.forecast_state_ahead,
            formatCurrency(-balance, trimWholeDecimals = true)
        )

    else -> stringResource(R.string.forecast_state_clear)
}

/** For a chart, in which what's called clear is zero. Empty when nothing is owed in any month. */
internal fun balancesToDraw(months: List<MonthProjection>): List<MonthTotal> {
    if (months.none { it.balance > CLEAR_TOLERANCE }) return emptyList()
    return months.map { [month, balance] ->
        MonthTotal(month, if (abs(balance) <= CLEAR_TOLERANCE) 0.0 else balance)
    }
}

@Composable
fun paceText(pace: YearPace): String = stringResource(
    R.string.forecast_pace,
    formatPercent(pace.givenShare, maxFractionDigits = PACE_DIGITS),
    formatPercent(pace.targetShare, maxFractionDigits = PACE_DIGITS)
)

/** Given against owed this year, full at the target. */
@Composable
fun PaceBar(
    pace: YearPace,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.maserColors.target,
    trackColor: Color = MaterialTheme.colorScheme.surfaceContainerHighest
) {
    TargetBar(pace.givenShare / pace.targetShare, modifier, color, trackColor)
}
