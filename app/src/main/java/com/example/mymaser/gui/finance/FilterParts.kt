package com.example.mymaser.gui.finance

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.mymaser.R
import com.example.mymaser.finance.domain.PeriodKind
import com.example.mymaser.finance.domain.TxnOrder
import com.example.mymaser.finance.domain.TxnPeriod
import com.example.mymaser.finance.domain.minorToTyped
import com.example.mymaser.finance.domain.typedToMinor
import com.example.mymaser.gui.components.ChipRow
import com.example.mymaser.gui.components.SectionHeader
import com.example.mymaser.gui.components.SheetTitle
import com.example.mymaser.gui.components.isLargeText
import com.example.mymaser.gui.components.monthYearLabel
import com.example.mymaser.gui.components.rememberToday
import java.time.LocalDate
import java.time.YearMonth

@StringRes
private fun PeriodKind.labelRes(): Int = when (this) {
    PeriodKind.All -> R.string.filter_all_time
    PeriodKind.ThisMonth -> R.string.this_month
    PeriodKind.LastMonth -> R.string.finance_filter_last_month
    PeriodKind.NextMonth -> R.string.finance_filter_next_month
    PeriodKind.ThisYear -> R.string.this_year
    PeriodKind.LastYear -> R.string.filter_last_year
    PeriodKind.NextYear -> R.string.finance_filter_next_year
    PeriodKind.Month -> R.string.filter_specific_month
    PeriodKind.Year -> R.string.filter_specific_year
    PeriodKind.Days -> R.string.finance_filter_days
}

@StringRes
internal fun TxnOrder.labelRes(): Int = when (this) {
    TxnOrder.Newest -> R.string.finance_order_newest
    TxnOrder.Oldest -> R.string.finance_order_oldest
    TxnOrder.Largest -> R.string.finance_order_largest
}

@Composable
internal fun rangeText(from: String?, until: String?): String? = when {
    from != null && until != null -> stringResource(R.string.finance_filter_between, from, until)
    from != null -> stringResource(R.string.finance_filter_from, from)
    until != null -> stringResource(R.string.finance_filter_until, until)
    else -> null
}

@Composable
internal fun TxnPeriod.label(): String = when (kind) {
    PeriodKind.Month -> month?.monthYearLabel()
    PeriodKind.Year -> year?.toString()
    PeriodKind.Days -> rangeText(from?.shortLabel(), until?.shortLabel())
    else -> null
} ?: stringResource(kind.labelRes())

/** A way a list is narrowed down, and the filter [without] it. */
internal class Active<F>(val label: String, val without: F)

/** The way into the filters, and each one that's on, to take off. */
@Composable
internal fun <F> ActiveChips(
    active: List<Active<F>>,
    onOpen: () -> Unit,
    onChange: (F) -> Unit,
    modifier: Modifier = Modifier
) {
    ChipRow(modifier) {
        AssistChip(
            onClick = onOpen,
            label = { Text(stringResource(R.string.finance_filters)) },
            leadingIcon = { ChipIcon(Icons.Outlined.FilterList) }
        )
        active.forEach {
            InputChip(
                selected = true,
                onClick = { onChange(it.without) },
                label = { Text(it.label) },
                trailingIcon = {
                    ChipIcon(Icons.Filled.Close, stringResource(R.string.finance_filter_remove))
                }
            )
        }
    }
}

@Composable
private fun ChipIcon(icon: ImageVector, description: String? = null) =
    Icon(icon, contentDescription = description, Modifier.size(FilterChipDefaults.IconSize))

/** The [parts] of a filter over its buttons, of which [done] says how much is found. */
@Composable
internal fun FilterScaffold(
    done: String,
    onClear: () -> Unit,
    onDone: () -> Unit,
    parts: @Composable ColumnScope.() -> Unit
) {
    var clears by rememberSaveable { mutableIntStateOf(0) }
    Column(Modifier.padding(horizontal = 24.dp)) {
        Column(
            modifier = Modifier
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SheetTitle(stringResource(R.string.finance_filters))
            // An amount that can't be read is in its field alone, so clearing takes new ones.
            key(clears) { parts() }
        }
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            TextButton(
                onClick = {
                    clears++
                    onClear()
                }
            ) { Text(stringResource(R.string.clear_filters)) }
            Button(
                onClick = onDone,
                // On a line of its own, as beside the other it's squeezed.
                modifier = if (isLargeText()) Modifier.fillMaxWidth() else Modifier.weight(1f)
            ) { Text(done, textAlign = TextAlign.Center) }
        }
    }
}

@Composable
internal fun Chips(content: @Composable () -> Unit) =
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }

/** Any number of [options], where none is the same as all. */
@Composable
internal fun <T> Choices(
    title: String,
    options: List<T>,
    chosen: Set<T>,
    label: @Composable (T) -> String,
    icon: ((T) -> ImageVector)? = null,
    onChange: (Set<T>) -> Unit
) {
    SectionHeader(title)
    Chips {
        options.forEach { option ->
            val isChosen = option in chosen
            FilterChip(
                selected = isChosen,
                onClick = { onChange(if (isChosen) chosen - option else chosen + option) },
                label = { Text(label(option)) },
                leadingIcon = icon?.let { { ChipIcon(it(option)) } }
            )
        }
    }
}

/** One of [kinds], of which a month is one of [months] and a year one of [years]. */
@Composable
internal fun PeriodPart(
    period: TxnPeriod,
    kinds: List<PeriodKind>,
    /** The last day there may be anything on. */
    until: LocalDate,
    months: List<YearMonth> = emptyList(),
    years: List<Int> = emptyList(),
    onChange: (TxnPeriod) -> Unit
) {
    SectionHeader(stringResource(R.string.finance_filter_period))
    Chips {
        kinds.forEach { kind ->
            when (kind) {
                PeriodKind.Month -> MenuChip(
                    period.month.takeIf { period.kind == kind },
                    months,
                    stringResource(kind.labelRes()),
                    label = { it.monthYearLabel() }
                ) { onChange(TxnPeriod(it)) }

                PeriodKind.Year -> MenuChip(
                    period.year.takeIf { period.kind == kind },
                    years,
                    stringResource(kind.labelRes()),
                    label = { it.toString() }
                ) { onChange(TxnPeriod(kind, year = it)) }

                else -> FilterChip(
                    selected = period.kind == kind,
                    onClick = { if (period.kind != kind) onChange(TxnPeriod(kind)) },
                    label = { Text(stringResource(kind.labelRes())) }
                )
            }
        }
    }
    if (period.kind != PeriodKind.Days) return
    val today = rememberToday()
    // What was chosen may be later, as when the loan it was for is gone since.
    val last = maxOf(until, period.from ?: until)
    DayRow(
        period.from,
        stringResource(R.string.finance_filter_day_from),
        from = FIRST_DAY,
        until = period.until ?: last,
        start = minOf(period.until ?: today, today)
    ) { onChange(period.copy(from = it)) }
    DayRow(
        period.until,
        stringResource(R.string.finance_filter_day_until),
        from = period.from ?: FIRST_DAY,
        until = last,
        start = maxOf(period.from ?: today, today)
    ) { onChange(period.copy(until = it)) }
}

/** Opens a list of [options], and has the chosen one in place of its [title]. */
@Composable
internal fun <T : Any> MenuChip(
    chosen: T?,
    options: List<T>,
    title: String,
    label: (T) -> String,
    onChoose: (T) -> Unit
) {
    var isOpen by remember { mutableStateOf(false) }
    Box {
        FilterChip(
            selected = chosen != null,
            onClick = { isOpen = true },
            label = { Text(chosen?.let(label) ?: title) },
            trailingIcon = { ChipIcon(Icons.Filled.ArrowDropDown) }
        )
        DropdownMenu(expanded = isOpen, onDismissRequest = { isOpen = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(label(option)) },
                    onClick = {
                        isOpen = false
                        onChoose(option)
                    }
                )
            }
        }
    }
}

@Composable
internal fun AmountPart(
    atLeast: Long?,
    atMost: Long?,
    currency: String,
    onChange: (atLeast: Long?, atMost: Long?) -> Unit
) {
    SectionHeader(stringResource(R.string.finance_filter_amount))
    LimitField(atLeast, stringResource(R.string.finance_filter_at_least), currency) {
        onChange(it, atMost)
    }
    LimitField(atMost, stringResource(R.string.finance_filter_at_most), currency) {
        onChange(atLeast, it)
    }
}

@Composable
private fun LimitField(limit: Long?, label: String, currency: String, onChange: (Long?) -> Unit) {
    var typed by rememberSaveable { mutableStateOf("") }
    // What's typed stays as it is, unless the limit was changed from elsewhere.
    val shown = if (typedToMinor(typed) == limit) typed else limit?.let(::minorToTyped).orEmpty()
    MoneyField(
        shown,
        onChange = {
            typed = it
            onChange(typedToMinor(it))
        },
        label = label,
        currency = currency
    )
}

@Composable
internal fun OrderPart(order: TxnOrder, onChange: (TxnOrder) -> Unit) {
    SectionHeader(stringResource(R.string.finance_order))
    Chips {
        TxnOrder.entries.forEach {
            FilterChip(
                selected = order == it,
                onClick = { onChange(it) },
                label = { Text(stringResource(it.labelRes())) }
            )
        }
    }
}

/** How many texts [toSaved] gives. */
internal const val PERIOD_PARTS = 5

/** As texts, which is what a screen's state may hold. */
internal fun TxnPeriod.toSaved(): List<String?> = listOf(
    kind.name,
    month?.toString(),
    from?.toString(),
    until?.toString(),
    year?.toString()
)

/** What [toSaved] gave. */
internal fun savedPeriod(saved: List<String?>): TxnPeriod = TxnPeriod(
    PeriodKind.valueOf(saved[0].orEmpty()),
    saved[1]?.let(YearMonth::parse),
    saved[2]?.let(LocalDate::parse),
    saved[3]?.let(LocalDate::parse),
    saved[4]?.toInt()
)
