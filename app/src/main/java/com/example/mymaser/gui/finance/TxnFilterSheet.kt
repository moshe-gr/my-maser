package com.example.mymaser.gui.finance

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.mymaser.R
import com.example.mymaser.finance.data.Account
import com.example.mymaser.finance.domain.Category
import com.example.mymaser.finance.domain.CategoryFlow
import com.example.mymaser.finance.domain.PeriodKind
import com.example.mymaser.finance.domain.TxnFilter
import com.example.mymaser.finance.domain.TxnOrder
import com.example.mymaser.finance.domain.TxnPeriod
import com.example.mymaser.finance.domain.minorToTyped
import com.example.mymaser.finance.domain.typedToMinor
import com.example.mymaser.gui.components.ChipRow
import com.example.mymaser.gui.components.SectionHeader
import com.example.mymaser.gui.components.SheetTitle
import com.example.mymaser.gui.components.SwitchRow
import com.example.mymaser.gui.components.isLargeText
import com.example.mymaser.gui.components.monthYearLabel
import com.example.mymaser.gui.components.rememberSheetState
import com.example.mymaser.gui.components.rememberToday
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews
import java.time.LocalDate
import java.time.YearMonth

/** What there is to choose from. */
internal class FilterOptions(
    /** Null has none. Only those that something is in. */
    val categories: List<Category?>,
    /** Empty when there's nothing to choose between. */
    val accounts: List<Account>,
    /** Latest first. */
    val months: List<YearMonth>,
    val currency: String
)

@StringRes
private fun PeriodKind.labelRes(): Int = when (this) {
    PeriodKind.All -> R.string.filter_all_time
    PeriodKind.ThisMonth -> R.string.this_month
    PeriodKind.LastMonth -> R.string.finance_filter_last_month
    PeriodKind.ThisYear -> R.string.this_year
    PeriodKind.LastYear -> R.string.filter_last_year
    PeriodKind.Month -> R.string.filter_specific_month
    PeriodKind.Days -> R.string.finance_filter_days
}

@StringRes
private fun TxnOrder.labelRes(): Int = when (this) {
    TxnOrder.Newest -> R.string.finance_order_newest
    TxnOrder.Oldest -> R.string.finance_order_oldest
    TxnOrder.Largest -> R.string.finance_order_largest
}

@Composable
private fun rangeText(from: String?, until: String?): String? = when {
    from != null && until != null -> stringResource(R.string.finance_filter_between, from, until)
    from != null -> stringResource(R.string.finance_filter_from, from)
    until != null -> stringResource(R.string.finance_filter_until, until)
    else -> null
}

@Composable
private fun TxnPeriod.label(): String = when (kind) {
    PeriodKind.Month -> month?.monthYearLabel()
    PeriodKind.Days -> rangeText(from?.shortLabel(), until?.shortLabel())
    else -> null
} ?: stringResource(kind.labelRes())

/** A way the list is narrowed down, and the filter [without] it. */
private class Active(val label: String, val without: TxnFilter)

@Composable
private fun TxnFilter.active(options: FilterOptions): List<Active> = buildList {
    if (period.kind != PeriodKind.All) add(Active(period.label(), copy(period = TxnPeriod())))
    flows.forEach { add(Active(stringResource(it.labelRes()), copy(flows = flows - it))) }
    categories.forEach { add(Active(it.label(), copy(categories = categories - it))) }
    options.accounts.filter { it.id in accounts }.forEach {
        add(Active(it.label(), copy(accounts = accounts - it.id)))
    }
    rangeText(
        atLeast?.let { formatMinor(it, options.currency) },
        atMost?.let { formatMinor(it, options.currency) }
    )?.let { add(Active(it, copy(atLeast = null, atMost = null))) }
    if (isInstallments) {
        val label = stringResource(R.string.finance_installment_label)
        add(Active(label, copy(isInstallments = false)))
    }
    if (order != TxnOrder.Newest) {
        add(Active(stringResource(order.labelRes()), copy(order = TxnOrder.Newest)))
    }
}

/** The way into the filters, and each one that's on, to take off. */
@Composable
internal fun FilterChips(
    filter: TxnFilter,
    options: FilterOptions,
    onOpen: () -> Unit,
    onChange: (TxnFilter) -> Unit,
    modifier: Modifier = Modifier
) {
    ChipRow(modifier) {
        AssistChip(
            onClick = onOpen,
            label = { Text(stringResource(R.string.finance_filters)) },
            leadingIcon = { ChipIcon(Icons.Outlined.FilterList) }
        )
        filter.active(options).forEach { active ->
            InputChip(
                selected = true,
                onClick = { onChange(active.without) },
                label = { Text(active.label) },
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

/** Changes the list as it's used; [found] is how many transactions fit. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TxnFilterSheet(
    filter: TxnFilter,
    options: FilterOptions,
    found: Int,
    onChange: (TxnFilter) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberSheetState()) {
        FilterContent(filter, options, found, onChange, onClear, onDismiss)
    }
}

@Composable
private fun FilterContent(
    filter: TxnFilter,
    options: FilterOptions,
    found: Int,
    onChange: (TxnFilter) -> Unit,
    onClear: () -> Unit,
    onDone: () -> Unit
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
            PeriodPart(filter.period, options.months) { onChange(filter.copy(period = it)) }
            Choices(
                stringResource(R.string.finance_filter_type),
                CategoryFlow.entries,
                filter.flows,
                label = { stringResource(it.labelRes()) }
            ) { onChange(filter.copy(flows = it)) }
            Choices(
                stringResource(R.string.finance_category),
                options.categories,
                filter.categories,
                label = { it.label() },
                icon = { it.icon() }
            ) { onChange(filter.copy(categories = it)) }
            if (options.accounts.isNotEmpty()) {
                Choices(
                    stringResource(R.string.finance_accounts),
                    options.accounts,
                    options.accounts.filter { it.id in filter.accounts }.toSet(),
                    label = { it.label() }
                ) { chosen -> onChange(filter.copy(accounts = chosen.map { it.id }.toSet())) }
            }
            // An amount that can't be read is in the field alone, so clearing takes a new one.
            key(clears) { AmountPart(filter, options.currency, onChange) }
            SwitchRow(
                title = stringResource(R.string.finance_filter_installments),
                checked = filter.isInstallments,
                onCheckedChange = { onChange(filter.copy(isInstallments = it)) }
            )
            SectionHeader(stringResource(R.string.finance_order))
            Chips {
                TxnOrder.entries.forEach { order ->
                    FilterChip(
                        selected = filter.order == order,
                        onClick = { onChange(filter.copy(order = order)) },
                        label = { Text(stringResource(order.labelRes())) }
                    )
                }
            }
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
            ) {
                Text(
                    pluralStringResource(R.plurals.finance_filter_show, found, found),
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
private fun Chips(content: @Composable () -> Unit) =
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }

/** Any number of [options], where none is the same as all. */
@Composable
private fun <T> Choices(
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

@Composable
private fun PeriodPart(period: TxnPeriod, months: List<YearMonth>, onChange: (TxnPeriod) -> Unit) {
    SectionHeader(stringResource(R.string.finance_filter_period))
    Chips {
        PeriodKind.entries.forEach { kind ->
            if (kind == PeriodKind.Month) {
                MonthChip(period, months) { onChange(TxnPeriod(it)) }
            } else {
                FilterChip(
                    selected = period.kind == kind,
                    onClick = { if (period.kind != kind) onChange(TxnPeriod(kind)) },
                    label = { Text(stringResource(kind.labelRes())) }
                )
            }
        }
    }
    if (period.kind != PeriodKind.Days) return
    val today = rememberToday()
    // An installment may be charged after today.
    val last = today.plusYears(1)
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

@Composable
private fun MonthChip(period: TxnPeriod, months: List<YearMonth>, onChoose: (YearMonth) -> Unit) {
    var isOpen by remember { mutableStateOf(false) }
    val chosen = period.month.takeIf { period.kind == PeriodKind.Month }
    Box {
        FilterChip(
            selected = chosen != null,
            onClick = { isOpen = true },
            label = {
                Text(chosen?.monthYearLabel() ?: stringResource(PeriodKind.Month.labelRes()))
            },
            trailingIcon = { ChipIcon(Icons.Filled.ArrowDropDown) }
        )
        DropdownMenu(expanded = isOpen, onDismissRequest = { isOpen = false }) {
            months.forEach { month ->
                DropdownMenuItem(
                    text = { Text(month.monthYearLabel()) },
                    onClick = {
                        isOpen = false
                        onChoose(month)
                    }
                )
            }
        }
    }
}

@Composable
private fun AmountPart(filter: TxnFilter, currency: String, onChange: (TxnFilter) -> Unit) {
    SectionHeader(stringResource(R.string.finance_filter_amount))
    LimitField(filter.atLeast, stringResource(R.string.finance_filter_at_least), currency) {
        onChange(filter.copy(atLeast = it))
    }
    LimitField(filter.atMost, stringResource(R.string.finance_filter_at_most), currency) {
        onChange(filter.copy(atMost = it))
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

private const val SEPARATOR = ","

/** Keeps a filter as texts, which is what a screen's state may hold. */
internal val TxnFilterSaver: Saver<TxnFilter, Any> = listSaver(
    save = { filter ->
        listOf(
            filter.text,
            filter.period.kind.name,
            filter.period.month?.toString(),
            filter.period.from?.toString(),
            filter.period.until?.toString(),
            filter.flows.joinToString(SEPARATOR) { it.name },
            // One with no category is there too, as an empty name.
            filter.categories.joinToString("") { it?.name.orEmpty() + SEPARATOR },
            filter.accounts.joinToString(SEPARATOR),
            filter.atLeast?.toString(),
            filter.atMost?.toString(),
            filter.isInstallments.toString(),
            filter.order.name
        )
    },
    restore = { saved ->
        fun part(index: Int) = saved[index].orEmpty().split(SEPARATOR)
        TxnFilter(
            text = saved[0].orEmpty(),
            period = TxnPeriod(
                PeriodKind.valueOf(saved[1].orEmpty()),
                saved[2]?.let(YearMonth::parse),
                saved[3]?.let(LocalDate::parse),
                saved[4]?.let(LocalDate::parse)
            ),
            flows = part(5).filter { it.isNotEmpty() }.map(CategoryFlow::valueOf).toSet(),
            categories = part(6).dropLast(1).map(Category::fromName).toSet(),
            accounts = part(7).mapNotNull { it.toLongOrNull() }.toSet(),
            atLeast = saved[8]?.toLong(),
            atMost = saved[9]?.toLong(),
            isInstallments = saved[10].toBoolean(),
            order = TxnOrder.valueOf(saved[11].orEmpty())
        )
    }
)

@ScreenPreviews
@Composable
private fun FiltersPreview() {
    val options = FilterOptions(
        categories = listOf(null, Category.Home, Category.Groceries, Category.Car),
        accounts = sampleAccounts,
        months = listOf(YearMonth.of(2026, 12), YearMonth.of(2026, 11)),
        currency = "ILS"
    )
    val filter = TxnFilter(
        period = TxnPeriod(YearMonth.of(2026, 12)),
        flows = setOf(CategoryFlow.Out),
        categories = setOf(null),
        atLeast = 10_000
    )
    MaserPreview {
        Column {
            FilterChips(filter, options, {}, {}, Modifier.padding(16.dp))
            FilterContent(filter, options, 12, {}, {}, {})
        }
    }
}
