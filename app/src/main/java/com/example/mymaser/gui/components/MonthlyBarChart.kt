package com.example.mymaser.gui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.mymaser.R
import com.example.mymaser.gui.formatCurrency
import com.example.mymaser.gui.theme.MaserMotion
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews
import com.example.mymaser.gui.theme.maserColors
import com.example.mymaser.gui.theme.tabular
import com.example.mymaser.history.MonthPair
import com.example.mymaser.history.MonthTotal
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val DIMMED_ALPHA = 0.45f

/** A bar never gets shorter than this, so a small amount next to a large one still shows. */
private const val MIN_BAR_FRACTION = 0.02f

private val MaxBarWidth = 24.dp
private val PlotHeight = 120.dp
private val BarShape = RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)

private fun YearMonth.shortLabel() = format(DateTimeFormatter.ofPattern("LLL", Locale.getDefault()))

/**
 * One bar per month in a single hue. Tapping a column selects it and shows its exact total
 * above the chart; each column is also announced as "month: amount" for screen readers.
 * Months at or below zero get no bar.
 */
@Composable
fun MonthlyBarChart(
    months: List<MonthTotal>,
    color: Color,
    modifier: Modifier = Modifier,
    title: String = stringResource(R.string.summary_last_12_months),
    initialSelection: Int = months.lastIndex,
    valueText: @Composable (Double) -> String = { formatCurrency(it) }
) {
    if (months.isEmpty()) return
    val max = months.maxOf { it.total }
    BarChartFrame(
        title = title,
        months = months.map { it.month },
        initialSelection = initialSelection,
        valueTexts = months.map { valueText(it.total) },
        maxText = maxText(max, valueText),
        modifier = modifier,
        headline = { StatValue(valueText(months[it].total)) }
    ) { index, selected ->
        Bar(months[index].total.shareOf(max), color, selected)
    }
}

/** Income and donations side by side for each month; the selected month's amounts name the colours. */
@Composable
fun DualBarChart(
    months: List<MonthPair>,
    title: String,
    incomeColor: Color,
    donationColor: Color,
    modifier: Modifier = Modifier
) {
    if (months.isEmpty()) return
    val max = months.maxOf { maxOf(it.income, it.donations) }
    val incomeLabel = stringResource(R.string.income)
    val donationLabel = stringResource(R.string.donations)
    BarChartFrame(
        title = title,
        months = months.map { it.month },
        initialSelection = months.lastIndex,
        valueTexts = months.map {
            "$incomeLabel ${formatCurrency(it.income)} · $donationLabel ${formatCurrency(
                it.donations
            )}"
        },
        maxText = maxText(max) { formatCurrency(it, trimWholeDecimals = true) },
        modifier = modifier,
        headline = { index ->
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                LegendValue(incomeLabel, months[index].income, incomeColor, Modifier.weight(1f))
                LegendValue(
                    donationLabel,
                    months[index].donations,
                    donationColor,
                    Modifier.weight(1f)
                )
            }
        }
    ) { index, selected ->
        Bar(months[index].income.shareOf(max), incomeColor, selected)
        Bar(months[index].donations.shareOf(max), donationColor, selected)
    }
}

private fun Double.shareOf(max: Double) = if (max > 0) this / max else 0.0

/** What the line at the top of the chart stands for; no line when there's nothing to draw. */
@Composable
private fun maxText(max: Double, format: @Composable (Double) -> String): String? =
    if (max > 0) format(max) else null

@Composable
private fun LegendValue(label: String, value: Double, color: Color, modifier: Modifier = Modifier) {
    Column(modifier) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(Modifier.size(10.dp).background(color, CircleShape))
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        StatValue(formatCurrency(value))
    }
}

@Composable
private fun RowScope.Bar(fraction: Double, color: Color, selected: Boolean) {
    val animated by animateFloatAsState(
        targetValue = fraction.toFloat().coerceIn(0f, 1f),
        animationSpec = MaserMotion.progress,
        label = "bar_height"
    )
    Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.BottomCenter) {
        if (fraction > 0) {
            Box(
                Modifier
                    .widthIn(max = MaxBarWidth)
                    .fillMaxWidth()
                    .fillMaxHeight(animated.coerceAtLeast(MIN_BAR_FRACTION))
                    .background(if (selected) color else color.copy(alpha = DIMMED_ALPHA), BarShape)
            )
        }
    }
}

@Composable
private fun BarChartFrame(
    title: String,
    months: List<YearMonth>,
    initialSelection: Int,
    valueTexts: List<String>,
    maxText: String?,
    headline: @Composable (index: Int) -> Unit,
    modifier: Modifier = Modifier,
    bars: @Composable RowScope.(index: Int, selected: Boolean) -> Unit
) {
    var selected by rememberSaveable(months.size, initialSelection) {
        mutableIntStateOf(initialSelection)
    }
    val current = selected.coerceIn(months.indices)
    val lineColor = MaterialTheme.colorScheme.outlineVariant

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.semantics { heading() }
        )
        Column {
            Text(
                text = months[current].monthYearLabel(),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            headline(current)
        }
        Column {
            if (maxText != null) {
                // Not read out, as every month already says its own amount.
                Text(
                    text = maxText,
                    style = MaterialTheme.typography.labelSmall.tabular,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .align(Alignment.End)
                        .clearAndSetSemantics {}
                )
                HorizontalDivider(color = lineColor)
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(PlotHeight),
                verticalAlignment = Alignment.Bottom
            ) {
                months.forEachIndexed { index, month ->
                    val description = stringResource(
                        R.string.summary_bar_description,
                        month.monthYearLabel(),
                        valueTexts[index]
                    )
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .selectable(
                                selected = index == current,
                                role = Role.Tab,
                                onClick = { selected = index }
                            )
                            .semantics { contentDescription = description }
                            .padding(horizontal = 3.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalAlignment = Alignment.Bottom
                    ) {
                        bars(index, index == current)
                    }
                }
            }
            HorizontalDivider(color = lineColor)
        }
        Row(Modifier.fillMaxWidth()) {
            val labelled = setOf(0, months.size / 2, months.lastIndex)
            months.forEachIndexed { index, month ->
                Text(
                    text = if (index in labelled) month.shortLabel() else "",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    // Enlarged text is wider than its bar, so the outer labels grow inwards.
                    modifier = Modifier
                        .weight(1f)
                        .wrapContentWidth(
                            align = when (index) {
                                0 -> Alignment.Start
                                months.lastIndex -> Alignment.End
                                else -> Alignment.CenterHorizontally
                            },
                            unbounded = true
                        )
                )
            }
        }
    }
}

@ScreenPreviews
@Composable
private fun MonthlyBarChartPreview() {
    val totals = List(12) { (it * 5 % 7) * 180.0 }
    val months = totals.indices.map { YearMonth.of(2026, 1).plusMonths(it.toLong()) }
    MaserPreview {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
            MonthlyBarChart(
                months.zip(totals, ::MonthTotal),
                color = MaterialTheme.maserColors.donationMark
            )
            DualBarChart(
                months = months.zip(totals) { month, total -> MonthPair(month, 1500.0, total) },
                title = "Income and donations by month",
                incomeColor = MaterialTheme.maserColors.incomeMark,
                donationColor = MaterialTheme.maserColors.donationMark
            )
        }
    }
}
