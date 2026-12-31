package com.example.mymaser.gui.finance

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.mymaser.R
import com.example.mymaser.finance.data.Account
import com.example.mymaser.finance.domain.Category
import com.example.mymaser.finance.domain.CategoryFlow
import com.example.mymaser.finance.domain.PeriodKind
import com.example.mymaser.finance.domain.TxnFilter
import com.example.mymaser.finance.domain.TxnOrder
import com.example.mymaser.finance.domain.TxnPeriod
import com.example.mymaser.gui.components.SwitchRow
import com.example.mymaser.gui.components.rememberSheetState
import com.example.mymaser.gui.components.rememberToday
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews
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

@Composable
private fun TxnFilter.active(options: FilterOptions): List<Active<TxnFilter>> = buildList {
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
) = ActiveChips(filter.active(options), onOpen, onChange, modifier)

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
    FilterScaffold(
        pluralStringResource(R.plurals.finance_filter_show, found, found),
        onClear,
        onDone
    ) {
        // An installment may be charged after today.
        PeriodPart(
            filter.period,
            TXN_PERIODS,
            until = rememberToday().plusYears(1),
            months = options.months
        ) { onChange(filter.copy(period = it)) }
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
        AmountPart(filter.atLeast, filter.atMost, options.currency) { atLeast, atMost ->
            onChange(filter.copy(atLeast = atLeast, atMost = atMost))
        }
        SwitchRow(
            title = stringResource(R.string.finance_filter_installments),
            checked = filter.isInstallments,
            onCheckedChange = { onChange(filter.copy(isInstallments = it)) }
        )
        OrderPart(filter.order) { onChange(filter.copy(order = it)) }
    }
}

/** Hardly anything in a statement is of the months ahead. */
private val TXN_PERIODS = listOf(
    PeriodKind.All,
    PeriodKind.ThisMonth,
    PeriodKind.LastMonth,
    PeriodKind.ThisYear,
    PeriodKind.LastYear,
    PeriodKind.Month,
    PeriodKind.Days
)

private const val SEPARATOR = ","

/** Keeps a filter as texts, which is what a screen's state may hold. */
internal val TxnFilterSaver: Saver<TxnFilter, Any> = listSaver(
    save = { filter ->
        filter.period.toSaved() + listOf(
            filter.text,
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
    restore = { all ->
        val [period, saved] = all.take(PERIOD_PARTS) to all.drop(PERIOD_PARTS)

        fun part(index: Int) = saved[index].orEmpty().split(SEPARATOR)
        TxnFilter(
            text = saved[0].orEmpty(),
            period = savedPeriod(period),
            flows = part(1).filter { it.isNotEmpty() }.map(CategoryFlow::valueOf).toSet(),
            categories = part(2).dropLast(1).map(Category::fromName).toSet(),
            accounts = part(3).mapNotNull { it.toLongOrNull() }.toSet(),
            atLeast = saved[4]?.toLong(),
            atMost = saved[5]?.toLong(),
            isInstallments = saved[6].toBoolean(),
            order = TxnOrder.valueOf(saved[7].orEmpty())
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
