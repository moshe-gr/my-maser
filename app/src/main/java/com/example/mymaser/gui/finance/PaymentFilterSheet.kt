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
import com.example.mymaser.finance.data.HoldingKind
import com.example.mymaser.finance.domain.BankSign
import com.example.mymaser.finance.domain.Payment
import com.example.mymaser.finance.domain.PaymentFilter
import com.example.mymaser.finance.domain.PaymentKind
import com.example.mymaser.finance.domain.PaymentLabel
import com.example.mymaser.finance.domain.PaymentTime
import com.example.mymaser.finance.domain.PeriodKind
import com.example.mymaser.finance.domain.TxnOrder
import com.example.mymaser.finance.domain.TxnPeriod
import com.example.mymaser.gui.components.isolated
import com.example.mymaser.gui.components.rememberSheetState
import com.example.mymaser.gui.components.rememberToday
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews
import java.time.LocalDate

/** It's called and drawn as what it's of. */
internal val PaymentKind.holding: HoldingKind
    get() = when (this) {
        PaymentKind.Mortgage -> HoldingKind.Mortgage
        PaymentKind.Loan -> HoldingKind.Loan
        PaymentKind.OtherOwed -> HoldingKind.OtherOwed
        PaymentKind.Pension -> HoldingKind.Pension
        PaymentKind.StudyFund -> HoldingKind.StudyFund
    }

/** What a loan or a fund is called. */
@Composable
internal fun Payment.title(): String =
    if (name.isBlank()) stringResource(kind.holding.labelRes()) else isolated(name)

/** What there is to choose from. Each is empty when there's nothing to choose between. */
internal class PaymentOptions(
    val kinds: List<PaymentKind>,
    /** One payment of each loan and fund, by [Payment.source]. */
    val sources: Map<String, Payment>,
    /** What the bank's statements tell of some of them. */
    val signs: List<BankSign>,
    /** As the latest payment has it, by [PaymentLabel.keyOf]. Only those with something in them. */
    val labels: Map<PaymentLabel, Map<String, String>>,
    /** Latest first. */
    val years: List<Int>,
    val until: LocalDate
)

/** Of [payments], which come oldest first. */
internal fun paymentOptions(payments: List<Payment>, today: LocalDate): PaymentOptions {
    val kinds = payments.map { it.kind }.distinct().sorted()
    val sources = payments.associateBy { it.source }
    val labels = PaymentLabel.entries.associateWith { label ->
        payments.associate { label.keyOf(it) to label.of(it).orEmpty() }
    }
    return PaymentOptions(
        kinds.takeIf { it.size > 1 }.orEmpty(),
        sources.takeIf { it.size > 1 }.orEmpty(),
        payments.map { it.inBank?.sign }.distinct().takeIf { it.size > 1 }.orEmpty()
            .filterNotNull().sorted(),
        // One name is something to choose too, when some payments have none.
        labels.filterValues { it.size > 1 }.mapValues { [_, names] ->
            buildMap { names.forEach { [key, name] -> if (!key.isNullOrEmpty()) put(key, name) } }
        },
        payments.map { it.day.year }.distinct().sortedDescending(),
        until = maxOf(today, payments.lastOrNull()?.day ?: today)
    )
}

/** Each way the list is narrowed down but its time, which is chosen above it. */
@Composable
internal fun PaymentFilter.active(
    options: PaymentOptions,
    currency: String
): List<Active<PaymentFilter>> = buildList {
    if (period.kind != PeriodKind.All) add(Active(period.label(), copy(period = TxnPeriod())))
    kinds.forEach {
        add(Active(stringResource(it.holding.labelRes()), copy(kinds = kinds - it)))
    }
    // One that's gone since still narrows the list, so it has to be there to take off.
    sources.forEach {
        val label = options.sources[it]?.title() ?: stringResource(R.string.finance_payments_which)
        add(Active(label, copy(sources = sources - it)))
    }
    if (isToCheck) {
        add(Active(stringResource(R.string.finance_bank_look_title), copy(isToCheck = false)))
    }
    signs.forEach { add(Active(stringResource(it.labelRes()), copy(signs = signs - it))) }
    labels.forEach { [label, keys] ->
        keys.forEach {
            val name = isolated(options.labels[label]?.get(it) ?: it)
            add(Active(name, with(label, keys - it)))
        }
    }
    rangeText(
        atLeast?.let { formatMinor(it, currency) },
        atMost?.let { formatMinor(it, currency) }
    )?.let { add(Active(it, copy(atLeast = null, atMost = null))) }
    chosenOrder?.let { add(Active(stringResource(it.labelRes()), copy(chosenOrder = null))) }
}

internal fun BankSign.labelRes(): Int = when (this) {
    BankSign.Found -> R.string.finance_bank_found
    BankSign.Different -> R.string.finance_bank_different
    BankSign.Missing -> R.string.finance_bank_missing
    BankSign.NoStatement -> R.string.finance_bank_no_statement
}

private fun PaymentLabel.titleRes(): Int = when (this) {
    PaymentLabel.Owner -> R.string.finance_about_owner
    PaymentLabel.Employer -> R.string.finance_pay_employer
    PaymentLabel.Institution -> R.string.finance_about_institution
    PaymentLabel.Mortgage -> R.string.finance_about_mortgage
}

/** Changes the list as it's used; [found] is how many payments fit. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PaymentFilterSheet(
    filter: PaymentFilter,
    options: PaymentOptions,
    currency: String,
    found: Int,
    onChange: (PaymentFilter) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberSheetState()) {
        FilterContent(filter, options, currency, found, onChange, onClear, onDismiss)
    }
}

@Composable
private fun FilterContent(
    filter: PaymentFilter,
    options: PaymentOptions,
    currency: String,
    found: Int,
    onChange: (PaymentFilter) -> Unit,
    onClear: () -> Unit,
    onDone: () -> Unit
) {
    FilterScaffold(
        pluralStringResource(R.plurals.finance_payments_show, found, found),
        onClear,
        onDone
    ) {
        PeriodPart(
            filter.period,
            filter.time.periods,
            // A page may be left open into the next day.
            until = maxOf(options.until, rememberToday()),
            years = options.years
        ) { onChange(filter.copy(period = it)) }
        if (options.kinds.isNotEmpty()) {
            Choices(
                stringResource(R.string.finance_payments_kind),
                options.kinds,
                filter.kinds,
                label = { stringResource(it.holding.labelRes()) },
                icon = { it.holding.icon() }
            ) { onChange(filter.copy(kinds = it)) }
        }
        if (options.sources.isNotEmpty()) {
            Choices(
                stringResource(R.string.finance_payments_which),
                options.sources.keys.toList(),
                filter.sources,
                label = { options.sources.getValue(it).title() }
            ) { onChange(filter.copy(sources = it)) }
        }
        if (options.signs.isNotEmpty() && filter.time != PaymentTime.Ahead) {
            Choices(
                stringResource(R.string.finance_bank_title),
                options.signs,
                filter.signs,
                label = { stringResource(it.labelRes()) }
            ) { onChange(filter.copy(signs = it)) }
        }
        options.labels.forEach { [label, names] ->
            Choices(
                stringResource(label.titleRes()),
                names.keys.toList(),
                filter.labels[label].orEmpty(),
                label = { isolated(names.getValue(it)) }
            ) { onChange(filter.with(label, it)) }
        }
        AmountPart(filter.atLeast, filter.atMost, currency) { atLeast, atMost ->
            onChange(filter.copy(atLeast = atLeast, atMost = atMost))
        }
        OrderPart(filter.order) { onChange(filter.copy(chosenOrder = it)) }
    }
}

private const val LISTS_BEFORE_LABELS = 5

/** Keeps a filter in what a screen's state may hold. A name may have any mark in it. */
internal val PaymentFilterSaver: Saver<PaymentFilter, Any> = listSaver(
    save = { filter ->
        listOf(
            ArrayList(filter.period.toSaved()),
            arrayListOf(
                filter.text,
                filter.time.name,
                filter.atLeast?.toString(),
                filter.atMost?.toString(),
                filter.chosenOrder?.name,
                filter.isToCheck.toString()
            ),
            ArrayList(filter.kinds.map { it.name }),
            ArrayList(filter.sources),
            ArrayList(filter.signs.map { it.name }),
            *PaymentLabel.entries.map { ArrayList(filter.labels[it].orEmpty()) }.toTypedArray()
        )
    },
    restore = { saved ->
        val [period, single, kinds, sources, signs] = saved
        PaymentFilter(
            text = single[0].orEmpty(),
            time = PaymentTime.valueOf(single[1].orEmpty()),
            period = savedPeriod(period),
            kinds = kinds.filterNotNull().map(PaymentKind::valueOf).toSet(),
            sources = sources.filterNotNull().toSet(),
            signs = signs.filterNotNull().map(BankSign::valueOf).toSet(),
            labels = PaymentLabel.entries.zip(saved.drop(LISTS_BEFORE_LABELS)) { label, keys ->
                label to keys.filterNotNull().toSet()
            }.filter { it.second.isNotEmpty() }.toMap(),
            atLeast = single[2]?.toLong(),
            atMost = single[3]?.toLong(),
            chosenOrder = single[4]?.let(TxnOrder::valueOf),
            isToCheck = single[5].toBoolean()
        )
    }
)

@ScreenPreviews
@Composable
private fun PaymentFiltersPreview() {
    val today = LocalDate.of(2026, 12, 1)
    val options = paymentOptions(sampleOutlook().payments() + sampleDeposits(), today)
    val filter = PaymentFilter(
        period = TxnPeriod(PeriodKind.Year, year = 2026),
        kinds = setOf(PaymentKind.Loan),
        atLeast = 10_000
    )
    MaserPreview {
        Column {
            ActiveChips(filter.active(options, "ILS"), {}, {}, Modifier.padding(16.dp))
            FilterContent(filter, options, "ILS", 12, {}, {}, {})
        }
    }
}
