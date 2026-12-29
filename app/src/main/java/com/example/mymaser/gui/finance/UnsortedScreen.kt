package com.example.mymaser.gui.finance

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.mymaser.R
import com.example.mymaser.finance.domain.Category
import com.example.mymaser.finance.domain.Money
import com.example.mymaser.finance.domain.SortedTxn
import com.example.mymaser.finance.domain.Unsorted
import com.example.mymaser.finance.domain.unsorted
import com.example.mymaser.finance.statement.StatementKind
import com.example.mymaser.gui.components.ContentMaxWidth
import com.example.mymaser.gui.components.Note
import com.example.mymaser.gui.components.SectionHeader
import com.example.mymaser.gui.components.isLargeText
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews

private const val NONE = 0L

/** What has no category in any month, to choose one for a whole name at a time. */
@Composable
internal fun UnsortedScreen(
    money: Money?,
    onSetCategory: (SortedTxn, Category, always: Boolean) -> Unit
) {
    if (money == null) return
    val unsorted = remember(money) { money.unsorted() }
    var openId by rememberSaveable { mutableLongStateOf(NONE) }
    UnsortedList(unsorted, money.currency) { openId = it.latest.txn.id }
    unsorted.firstOrNull { it.latest.txn.id == openId }?.let { open ->
        CategoryDialog(
            open.latest,
            onChoose = { category, always ->
                openId = NONE
                onSetCategory(open.latest, category, always)
            },
            // Only for what the user decided about, and none of these is.
            onLetAppDecide = {},
            onDismiss = { openId = NONE }
        )
    }
}

@Composable
private fun UnsortedList(unsorted: List<Unsorted>, currency: String, onOpen: (Unsorted) -> Unit) {
    val [named, others] = unsorted.partition { it.isNamed }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier
                .widthIn(max = ContentMaxWidth)
                .fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)
        ) {
            if (unsorted.isEmpty()) {
                item(key = "none") { Note(stringResource(R.string.finance_unsorted_none)) }
            }
            part(R.string.finance_unsorted_names, R.string.finance_unsorted_names_note, named) {
                    index,
                    each
                ->
                UnsortedItem(each, currency, index, named.size) { onOpen(each) }
            }
            part(R.string.finance_unsorted_each, R.string.finance_unsorted_each_note, others) {
                    index,
                    each
                ->
                UnsortedItem(each, currency, index, others.size) { onOpen(each) }
            }
        }
    }
}

private fun LazyListScope.part(
    title: Int,
    note: Int,
    unsorted: List<Unsorted>,
    row: @Composable (Int, Unsorted) -> Unit
) {
    if (unsorted.isEmpty()) return
    item(key = title) {
        Column(Modifier.padding(top = 12.dp, bottom = 8.dp)) {
            SectionHeader(stringResource(title))
            Note(stringResource(note), Modifier.padding(horizontal = 4.dp))
        }
    }
    itemsIndexed(unsorted, key = { _, each -> "txn ${each.latest.txn.id}" }) { index, each ->
        row(index, each)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun UnsortedItem(
    unsorted: Unsorted,
    currency: String,
    index: Int,
    count: Int,
    onClick: () -> Unit
) {
    val txn = unsorted.latest.txn
    val isStacked = isLargeText()
    val total: @Composable () -> Unit = {
        unsorted.total?.let { SignedAmount(it, currency) }
            ?: unsorted.ownTotal?.let { SignedAmount(it, txn.currency) }
    }
    val lines = listOfNotNull(
        if (unsorted.txns.size > 1) {
            val size = unsorted.txns.size
            pluralStringResource(R.plurals.finance_txns_count, size, size)
        } else {
            txn.day.shortLabel()
        },
        txn.details.takeIf { it.isNotEmpty() }?.let(::statementText)
    )
    SegmentedListItem(
        onClick = onClick,
        shapes = ListItemDefaults.segmentedShapes(index, count),
        colors = ListItemDefaults.segmentedColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        trailingContent = total.takeIf { !isStacked },
        supportingContent = {
            Column {
                if (isStacked) total()
                lines.forEach { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
    ) {
        Text(statementText(txn.description), maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@ScreenPreviews
@Composable
private fun UnsortedPreview() {
    fun unsorted(id: Long, description: String, count: Int, total: Long, isNamed: Boolean) =
        Unsorted(
            List(count) {
                sampleSorted.copy(
                    txn = sampleSorted.txn.copy(id = id + it, description = description),
                    kind = StatementKind.Bank,
                    category = null
                )
            },
            total,
            isNamed
        )
    MaserPreview {
        UnsortedList(
            listOf(
                unsorted(10, "חנות לדוגמה", 4, -300_200, isNamed = true),
                unsorted(20, "Example shop", 1, -7_200, isNamed = true),
                unsorted(30, "הוראת קבע", 1, -186_000, isNamed = false)
            ),
            "ILS"
        ) {}
    }
}
