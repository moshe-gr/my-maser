package com.example.mymaser.gui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.mymaser.R
import com.example.mymaser.currency.formatCurrency
import com.example.mymaser.currency.formatSignedCurrency
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews
import com.example.mymaser.gui.theme.maserColors
import com.example.mymaser.gui.theme.tabular
import com.example.mymaser.history.History
import java.util.Date

/**
 * One entry of a group drawn as a single block; [index] of [count] rounds the group's outer
 * corners. [showsTime] shows only the time, for a group that's all one day.
 */
@Composable
fun HistoryItem(
    history: History,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    original: History? = null,
    index: Int = 0,
    count: Int = 1,
    showsTime: Boolean = false
) {
    val largeText = isLargeText()
    val format = if (showsTime) rememberTimeFormat() else rememberDateFormat()

    SegmentedListItem(
        onClick = onClick,
        shapes = ListItemDefaults.segmentedShapes(index, count),
        modifier = modifier.fillMaxWidth(),
        colors = ListItemDefaults.segmentedColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        verticalAlignment = Alignment.CenterVertically,
        leadingContent = { EntryTypeBadge(history.isDonation) },
        trailingContent = if (largeText) null else ({ EntryAmount(history, original) }),
        supportingContent = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (largeText) EntryAmount(history, original, Alignment.Start)
                Text(
                    text = format.format(Date(history.timeStamp)),
                    style = MaterialTheme.typography.bodySmall
                )
                EntryTags(history)
                if (history.note.isNotBlank()) {
                    Text(
                        text = history.note,
                        style = MaterialTheme.typography.bodySmall
                            .copy(textDirection = TextDirection.Content),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    ) {
        Text(
            text = history.name,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun EntryAmount(
    history: History,
    original: History?,
    alignment: Alignment.Horizontal = Alignment.End
) {
    Column(horizontalAlignment = alignment) {
        Text(
            text = formatSignedCurrency(
                history.amount.toDouble(),
                history.isDonation,
                history.currency
            ),
            style = MaterialTheme.typography.titleMedium.tabular,
            color = with(MaterialTheme.maserColors) { if (history.isDonation) donation else income }
        )
        if (original != null && original.currency != history.currency) {
            Text(
                text = stringResource(
                    R.string.originally_amount,
                    formatCurrency(original.amount.toDouble(), currencyCode = original.currency)
                ),
                style = MaterialTheme.typography.bodySmall.tabular,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@ScreenPreviews
@Composable
private fun HistoryItemPreview() {
    val salary = History(1, 1_794_000_000_000, "Salary from a company with a long name", 128000F)
    MaserPreview {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)
        ) {
            HistoryItem(
                history = salary,
                onClick = {},
                original = salary.copy(amount = 35000F, currency = "USD"),
                index = 0,
                count = 2
            )
            HistoryItem(
                history = History(
                    id = 2,
                    timeStamp = 1_794_000_000_000,
                    name = "עזר מציון",
                    amount = 180F,
                    isDonation = true,
                    taxCredit = true,
                    note = "Ask for a receipt"
                ),
                onClick = {},
                index = 1,
                count = 2,
                showsTime = true
            )
        }
    }
}
