package com.example.mymaser.gui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.TrendingUp
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mymaser.R
import com.example.mymaser.core.roundedToCents
import com.example.mymaser.gui.formatCurrency
import com.example.mymaser.gui.theme.MaserMotion
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews
import com.example.mymaser.gui.theme.maserColors
import com.example.mymaser.gui.theme.tabular
import com.example.mymaser.history.YearEndForecast
import com.example.mymaser.history.YearPace
import kotlin.math.abs

/** How much lighter than the card the forecast at its foot is. */
private const val FOOTER_ALPHA = 0.1f

/**
 * The maser balance, counting up or down from [countFrom], with this year's pace and where the
 * balance is heading by December 31, which opens the breakdown.
 */
@Composable
fun BalanceCard(
    total: Double,
    countFrom: Double,
    onShown: (Double) -> Unit,
    forecast: YearEndForecast?,
    pace: YearPace?,
    onForecast: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.maserColors
    val shownPace = pace?.takeIf { it.targetShare > 0 }
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = colors.hero,
        contentColor = colors.onHero
    ) {
        Column(
            modifier = Modifier
                .background(Brush.linearGradient(listOf(colors.hero, colors.heroEnd)))
                .padding(8.dp)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Balance(total, countFrom, onShown)
                shownPace?.let {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        PaceBar(it, color = colors.heroAccent, trackColor = colors.heroTrack)
                        Text(paceText(it), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            if (forecast != null || shownPace != null) ForecastFooter(forecast, onForecast)
        }
    }
}

@Composable
private fun Balance(total: Double, countFrom: Double, onShown: (Double) -> Unit) {
    val counted = remember { Animatable(countFrom.toFloat()) }
    LaunchedEffect(total) {
        counted.animateTo(total.toFloat(), MaserMotion.totalCount)
        onShown(total)
    }

    // An animation counts in Floats, too coarse for the amount it ends at.
    val shown = if (counted.value == total.toFloat()) total else counted.value.toDouble()
    val sign = total.roundedToCents().signum()
    val owes = sign > 0
    val label = stringResource(
        when {
            owes -> R.string.maser_to_give
            sign < 0 -> R.string.maser_given_ahead
            else -> R.string.maser_all_given
        }
    )
    val finalAmount = formatCurrency(abs(total), trimWholeDecimals = true)
    val amountStyle = MaterialTheme.typography.displayLarge

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clearAndSetSemantics { contentDescription = "$label $finalAmount" }
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (!owes) {
                Icon(
                    Icons.Filled.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.maserColors.heroAccent,
                    modifier = Modifier.size(20.dp)
                )
            }
            Text(label, style = MaterialTheme.typography.titleMedium)
        }
        BasicText(
            text = formatCurrency(abs(shown), trimWholeDecimals = true),
            modifier = Modifier.fillMaxWidth(),
            style = amountStyle.tabular.copy(color = LocalContentColor.current),
            maxLines = 1,
            autoSize = TextAutoSize.StepBased(
                minFontSize = 28.sp,
                maxFontSize = amountStyle.fontSize,
                stepSize = 2.sp
            )
        )
    }
}

@Composable
private fun ForecastFooter(forecast: YearEndForecast?, onClick: () -> Unit) {
    val content = LocalContentColor.current
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = content.copy(alpha = FOOTER_ALPHA),
        contentColor = content
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 48.dp)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                Icons.AutoMirrored.Outlined.TrendingUp,
                contentDescription = null,
                modifier = Modifier.size(20.dp)
            )
            val details = stringResource(R.string.forecast_details)
            Text(
                text = forecast?.let { forecastText(it) } ?: details,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f)
            )
            Icon(
                Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                contentDescription = details.takeIf { forecast != null }
            )
        }
    }
}

@ScreenPreviews
@Composable
private fun BalanceCardPreview() {
    MaserPreview {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            BalanceCard(
                total = 1234567.5,
                countFrom = 1234567.5,
                onShown = {},
                forecast = YearEndForecast(start = 1234.0, balance = 900.0, monthlyToClear = 300.0),
                pace = YearPace(income = 90000.0, given = 6480.0, owed = 9000.0),
                onForecast = {}
            )
            BalanceCard(
                total = 0.0,
                countFrom = 0.0,
                onShown = {},
                forecast = null,
                pace = null,
                onForecast = {}
            )
        }
    }
}
