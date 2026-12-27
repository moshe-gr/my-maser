package com.example.mymaser.gui.screens

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.VolunteerActivism
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.mymaser.R
import com.example.mymaser.gui.LocalDisplayCurrency
import com.example.mymaser.gui.components.BalanceCard
import com.example.mymaser.gui.components.EmptyState
import com.example.mymaser.gui.components.FollowUpCard
import com.example.mymaser.gui.components.HistoryItem
import com.example.mymaser.gui.components.LabelValueRow
import com.example.mymaser.gui.components.QuickAddField
import com.example.mymaser.gui.components.ScreenColumn
import com.example.mymaser.gui.components.SectionHeader
import com.example.mymaser.gui.components.StatValue
import com.example.mymaser.gui.components.isLargeText
import com.example.mymaser.gui.components.rememberToday
import com.example.mymaser.gui.components.surfaceCardColors
import com.example.mymaser.gui.formatCurrency
import com.example.mymaser.gui.theme.MaserMotion
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews
import com.example.mymaser.gui.theme.maserColors
import com.example.mymaser.gui.theme.tabular
import com.example.mymaser.history.History
import com.example.mymaser.history.HomeStats
import com.example.mymaser.history.YearEndForecast
import com.example.mymaser.history.YearPace
import com.example.mymaser.history.computeHomeStats
import com.example.mymaser.history.countable
import com.example.mymaser.preferences.DEFAULT_MASER_PERCENTAGE
import com.example.mymaser.preferences.formatPercentage
import java.time.ZonedDateTime

/** How many of the newest entries Home shows. */
private const val RECENT_ENTRIES = 4

@Composable
fun HomeScreen(
    history: List<History>?,
    totalMaser: Double?,
    lastShownTotal: Double?,
    onTotalShown: (Double) -> Unit,
    onAddIncome: () -> Unit,
    onAddDonation: () -> Unit,
    onOpenEntry: (History) -> Unit,
    onSeeAll: () -> Unit,
    onForecast: () -> Unit,
    forecast: YearEndForecast? = null,
    pace: YearPace? = null,
    originalOf: (History) -> History = { it },
    maserPercentage: Float = DEFAULT_MASER_PERCENTAGE,
    notice: @Composable () -> Unit = {},
    actions: @Composable () -> Unit = {}
) {
    if (history == null || totalMaser == null) return
    val currency = LocalDisplayCurrency.current
    val stats = remember(history, currency, rememberToday()) {
        computeHomeStats(history.countable(currency), ZonedDateTime.now())
    }
    ScreenColumn {
        Column(
            modifier = Modifier.animateContentSize(MaserMotion.contentSize),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            BalanceCard(
                total = totalMaser,
                countFrom = lastShownTotal ?: totalMaser,
                onShown = onTotalShown,
                forecast = forecast,
                pace = pace,
                onForecast = onForecast
            )
            notice()
        }
        AddButtons(onAddIncome, onAddDonation)
        Column(
            modifier = Modifier.animateContentSize(MaserMotion.contentSize),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) { actions() }
        if (history.isEmpty()) {
            EmptyState(
                icon = Icons.Filled.VolunteerActivism,
                message = stringResource(
                    R.string.home_empty_message,
                    formatPercentage(maserPercentage)
                ),
                modifier = Modifier.fillMaxWidth()
            )
        } else {
            SectionHeader(stringResource(R.string.donated_title))
            DonatedCard(stats)
            SectionHeader(stringResource(R.string.home_recent)) {
                TextButton(onClick = onSeeAll) { Text(stringResource(R.string.see_all)) }
            }
            RecentEntries(history.take(RECENT_ENTRIES), originalOf, onOpenEntry)
        }
    }
}

@Composable
private fun AddButtons(onAddIncome: () -> Unit, onAddDonation: () -> Unit) {
    val colors = MaterialTheme.maserColors
    Row(
        modifier = Modifier.height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        val each = Modifier
            .weight(1f)
            .fillMaxHeight()
        AddButton(
            label = stringResource(R.string.add_income),
            icon = Icons.Filled.AccountBalanceWallet,
            colors = ButtonDefaults.filledTonalButtonColors(colors.incomeContainer, colors.income),
            onClick = onAddIncome,
            modifier = each
        )
        AddButton(
            label = stringResource(R.string.add_donation),
            icon = Icons.Filled.VolunteerActivism,
            colors = ButtonDefaults
                .filledTonalButtonColors(colors.donationContainer, colors.donation),
            onClick = onAddDonation,
            modifier = each
        )
    }
}

@Composable
private fun AddButton(
    label: String,
    icon: ImageVector,
    colors: ButtonColors,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    FilledTonalButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = 56.dp),
        shape = MaterialTheme.shapes.large,
        colors = colors,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
private fun DonatedCard(stats: HomeStats) {
    val amounts = listOf(
        stringResource(R.string.this_month) to stats.donatedThisMonth,
        stringResource(R.string.this_year) to stats.donatedThisYear,
        stringResource(R.string.total) to stats.donatedTotal
    )
    Card(modifier = Modifier.fillMaxWidth(), colors = surfaceCardColors()) {
        if (isLargeText()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                amounts.forEach { [label, amount] ->
                    LabelValueRow(
                        label = label,
                        value = formatCurrency(amount, trimWholeDecimals = true),
                        valueStyle = MaterialTheme.typography.titleMedium.tabular
                    )
                }
            }
        } else {
            Row(
                Modifier
                    .height(IntrinsicSize.Min)
                    .padding(vertical = 16.dp)
            ) {
                amounts.forEachIndexed { index, [label, amount] ->
                    if (index > 0) {
                        VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                    DonatedAmount(label, amount, Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun DonatedAmount(label: String, amount: Double, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .padding(horizontal = 12.dp)
            .semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        StatValue(
            formatCurrency(amount, trimWholeDecimals = true),
            style = MaterialTheme.typography.titleMedium
        )
    }
}

@Composable
private fun RecentEntries(
    entries: List<History>,
    originalOf: (History) -> History,
    onOpen: (History) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
        entries.forEachIndexed { index, entry ->
            key(entry.id) {
                HistoryItem(
                    history = entry,
                    onClick = { onOpen(entry) },
                    original = originalOf(entry),
                    index = index,
                    count = entries.size
                )
            }
        }
    }
}

@ScreenPreviews
@Composable
private fun HomePreview() {
    val now = System.currentTimeMillis()
    MaserPreview {
        HomeScreen(
            history = listOf(
                History(1, now, "Yad Eliezer", 180.0, isDonation = true, taxCredit = true),
                History(2, now, "Salary", 12000.0),
                History(3, now, "עזר מציון", 8460.5, isDonation = true)
            ),
            totalMaser = 1234.5,
            lastShownTotal = null,
            onTotalShown = {},
            onAddIncome = {},
            onAddDonation = {},
            onOpenEntry = {},
            onSeeAll = {},
            onForecast = {},
            forecast = YearEndForecast(start = 1234.5, balance = 900.0, monthlyToClear = 300.0),
            pace = YearPace(income = 90000.0, given = 6480.0, owed = 9000.0),
            actions = {
                QuickAddField(onSubmit = {})
                SectionHeader(stringResource(R.string.home_attention))
                FollowUpCard(entries = 2, onShow = {}, onRemind = {})
            }
        )
    }
}

@ScreenPreviews
@Composable
private fun HomeEmptyPreview() {
    MaserPreview {
        HomeScreen(
            history = emptyList(),
            totalMaser = 0.0,
            lastShownTotal = null,
            onTotalShown = {},
            onAddIncome = {},
            onAddDonation = {},
            onOpenEntry = {},
            onSeeAll = {},
            onForecast = {}
        )
    }
}
