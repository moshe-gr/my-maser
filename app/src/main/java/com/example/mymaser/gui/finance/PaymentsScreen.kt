package com.example.mymaser.gui.finance

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.mymaser.R
import com.example.mymaser.finance.domain.BankSign
import com.example.mymaser.finance.domain.InBank
import com.example.mymaser.finance.domain.LoanOutlook
import com.example.mymaser.finance.domain.LoanSchedule
import com.example.mymaser.finance.domain.Money
import com.example.mymaser.finance.domain.Payment
import com.example.mymaser.finance.domain.PaymentFilter
import com.example.mymaser.finance.domain.PaymentGroup
import com.example.mymaser.finance.domain.PaymentKind
import com.example.mymaser.finance.domain.PaymentPart
import com.example.mymaser.finance.domain.PaymentTime
import com.example.mymaser.finance.domain.Plans
import com.example.mymaser.finance.domain.SearchablePayment
import com.example.mymaser.finance.domain.TxnOrder
import com.example.mymaser.finance.domain.filterPayments
import com.example.mymaser.finance.domain.groupPayments
import com.example.mymaser.finance.domain.loanOutlooks
import com.example.mymaser.finance.domain.paymentsOf
import com.example.mymaser.finance.domain.searchable
import com.example.mymaser.finance.domain.totalsOf
import com.example.mymaser.gui.components.ContentMaxWidth
import com.example.mymaser.gui.components.LabelValueRow
import com.example.mymaser.gui.components.Note
import com.example.mymaser.gui.components.SectionHeader
import com.example.mymaser.gui.components.SegmentedChoice
import com.example.mymaser.gui.components.SheetTitle
import com.example.mymaser.gui.components.isLargeText
import com.example.mymaser.gui.components.isolated
import com.example.mymaser.gui.components.monthYearLabel
import com.example.mymaser.gui.components.rememberToday
import com.example.mymaser.gui.screens.SearchField
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews
import com.example.mymaser.gui.theme.tabular
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.launch

/** Which payments a page is of. */
internal sealed interface PaymentsOf {
    data object Loans : PaymentsOf

    /** Or into one fund. */
    data class Loan(val holdingId: Long) : PaymentsOf

    /** Into the funds, by the payslips. */
    data object Deposits : PaymentsOf

    fun holds(payment: Payment): Boolean = when (this) {
        Loans -> payment.kind.isLoan
        is Loan -> payment.holdingId == holdingId
        Deposits -> !payment.kind.isLoan
    }

    fun holds(holdingId: Long): Boolean = when (this) {
        Loans -> true
        is Loan -> this.holdingId == holdingId
        Deposits -> false
    }
}

/** What there is above the rows of the list. */
private const val ITEMS_ABOVE = 1

/** What isn't as it should be by the bank's statements. */
internal val LOOK_INTO = PaymentFilter(
    time = PaymentTime.Past,
    signs = setOf(BankSign.Missing, BankSign.Different)
)

/**
 * Every payment that's known, past and ahead, to search and filter. One that the bank has opens the
 * transaction it was paid by. Without [onOpen] there's nothing more to see of the others, so they
 * can't be tapped.
 */
@Composable
internal fun PaymentsScreen(
    of: PaymentsOf,
    all: List<SearchablePayment>?,
    money: Money,
    plans: Plans,
    onOpen: ((Payment) -> Unit)?,
    onOpenTxn: (Long) -> Unit,
    /** What's shown at first. */
    first: PaymentFilter = PaymentFilter(time = PaymentTime.Ahead)
) {
    val today = rememberToday()
    val payments = remember(all, of) { all?.filter { of.holds(it.payment) } } ?: return
    // Of one kind there's nothing to choose.
    val only = remember(payments) {
        val [ahead, past] = payments.partition { it.payment.isAhead }
        when {
            ahead.isEmpty() -> PaymentTime.Past
            past.isEmpty() -> PaymentTime.Ahead
            else -> null
        }
    }
    var chosen by rememberSaveable(stateSaver = PaymentFilterSaver) {
        mutableStateOf(first)
    }
    val filter = if (only == null) chosen else chosen.at(only)
    var isFiltering by rememberSaveable { mutableStateOf(false) }
    val options = remember(payments, today) { paymentOptions(payments.map { it.payment }, today) }
    val kindNames = PaymentKind.entries.associateWith { stringResource(it.holding.labelRes()) }
    val found = remember(payments, filter, today, kindNames) {
        filterPayments(payments, filter, today, kindNames)
    }
    val rows = remember(found, filter) { rowsOf(found, filter) }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier
                .widthIn(max = ContentMaxWidth)
                .fillMaxSize(),
            state = list,
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)
        ) {
            item(key = "above") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (of is PaymentsOf.Loan) {
                        plans.holdings.firstOrNull { it.id == of.holdingId }
                            ?.let { SheetTitle(isolated(it.name)) }
                    }
                    SearchField(filter.text, stringResource(R.string.finance_search_hint)) {
                        chosen = filter.copy(text = it)
                    }
                    if (only == null) {
                        TimeChoice(filter.time) { chosen = filter.at(it) }
                    }
                    ActiveChips(
                        filter.active(options, money.currency),
                        onOpen = { isFiltering = true },
                        onChange = { chosen = it }
                    )
                    PaymentTotals(found, money, filter, today)
                    PaymentNotes(
                        of,
                        found,
                        plans,
                        if (only == null) filter.time else PaymentTime.All,
                        today
                    )
                    val now = rows.indexOf(PaymentRow.Today)
                    if (now >= 0) {
                        TextButton(
                            onClick = { scope.launch { list.scrollToItem(now + ITEMS_ABOVE) } }
                        ) { Text(stringResource(R.string.finance_payments_go_today)) }
                    }
                }
            }
            items(rows, contentType = { it::class }) { row ->
                when (row) {
                    is PaymentRow.Heading -> GroupHeading(row.group, money, today)

                    PaymentRow.Today -> TodayLine()

                    is PaymentRow.One -> {
                        val txn = row.payment.inBank?.txn
                        val open = onOpen?.let { open -> { open(row.payment) } }
                        PaymentItem(row, of, if (txn == null) open else ({ onOpenTxn(txn.id) }))
                    }
                }
            }
        }
    }
    if (isFiltering) {
        PaymentFilterSheet(
            filter,
            options,
            money.currency,
            found.size,
            onChange = { chosen = it },
            onClear = { chosen = PaymentFilter(text = filter.text, time = filter.time) },
            onDismiss = { isFiltering = false }
        )
    }
}

/** What the list is made of. */
internal sealed interface PaymentRow {
    data class Heading(val group: PaymentGroup) : PaymentRow

    /** Between what was paid and what's ahead. */
    data object Today : PaymentRow

    data class One(
        val payment: Payment,
        /** Its place among the [count] that are drawn as one. */
        val index: Int,
        val count: Int,
        /** Whether the heading over it says the month it's of. */
        val isUnderMonth: Boolean,
        /** Whether it has to be said of each, as not all the others are. */
        val saysEstimate: Boolean
    ) : PaymentRow
}

/** [found] in the order it's in, under the heading of each month or year. */
internal fun rowsOf(found: List<Payment>, filter: PaymentFilter): List<PaymentRow> = buildList {
    val byTime = filter.order != TxnOrder.Largest
    val saysEstimate = found.any { it.isEstimate } && found.any { !it.isEstimate }
    var last: Payment? = null
    groupPayments(found, byTime).forEach { group ->
        val [ahead, past] = group.payments.partition { it.isAhead }
        val runs = when {
            !byTime -> listOf(group.payments)
            filter.order == TxnOrder.Newest -> listOf(ahead, past)
            else -> listOf(past, ahead)
        }.filter { it.isNotEmpty() }
        runs.forEachIndexed { at, run ->
            val isTurn = byTime && last != null && last?.isAhead != run.first().isAhead
            if (isTurn) add(PaymentRow.Today)
            if (at == 0 && group.year != null) add(PaymentRow.Heading(group))
            run.forEachIndexed { index, one ->
                add(PaymentRow.One(one, index, run.size, group.month != null, saysEstimate))
            }
            last = run.last()
        }
    }
}

/** What has to be said of a list of payments. */
internal sealed interface PaymentNote {
    data object ByPayslips : PaymentNote

    data object BySchedule : PaymentNote

    /** They were looked for in the bank's statements. */
    data object InBank : PaymentNote

    /** Only the bank tells of some, and not what each was made of. */
    data object OnlyInBank : PaymentNote

    data object PastUnknown : PaymentNote

    /** A loan may have begun before its schedule. */
    data object StartUnknown : PaymentNote

    data object Estimate : PaymentNote

    data object Gap : PaymentNote

    /** The only loan's payments ahead stop with so much still [owed]. */
    data class Stops(val owed: Long, val currency: String) : PaymentNote

    /** Those of so many [loans] stop before they're paid off. */
    data class SomeStop(val loans: Int) : PaymentNote

    data class AheadUnknown(val loans: Int) : PaymentNote
}

/** What isn't sure of the payments that are [found], and which ones of the page aren't known. */
internal fun notesOf(
    of: PaymentsOf,
    found: List<Payment>,
    loans: List<LoanOutlook>,
    schedules: List<LoanSchedule>,
    time: PaymentTime
): List<PaymentNote> = buildList {
    if (of == PaymentsOf.Deposits || found.any { !it.kind.isLoan }) {
        add(PaymentNote.ByPayslips)
        return@buildList
    }
    val own = loans.filter { of.holds(it.holding.id) }
    val past = found.filter { !it.isAhead }
    val [ofBank, ofSchedule] = past.partition { it.inBank?.isOnlySource == true }
    if (ofSchedule.isNotEmpty()) add(PaymentNote.BySchedule)
    if (past.any { it.inBank != null }) add(PaymentNote.InBank)
    if (ofBank.isNotEmpty()) add(PaymentNote.OnlyInBank)
    // Also of those paid off by now, as what was paid is still in the list.
    if (time != PaymentTime.Ahead) {
        if (own.any { it.hasUnknownPast }) {
            add(PaymentNote.PastUnknown)
        } else if (own.any { it.mayLackStart }) {
            add(PaymentNote.StartUnknown)
        }
    }
    if (found.any { it.isEstimate }) add(PaymentNote.Estimate)
    if (schedules.any { of.holds(it.plan.holdingId) && it.hasGapAfter(LocalDate.MIN) }) {
        add(PaymentNote.Gap)
    }
    if (time != PaymentTime.Past) {
        val [known, unknown] = own.filter { it.owed > 0 }.partition { it.ahead.isNotEmpty() }
        val stopping = known.filter { it.stopsShort }
        if (of is PaymentsOf.Loan) {
            stopping.firstOrNull()?.let { loan ->
                loan.stopsWith?.let { add(PaymentNote.Stops(it, loan.holding.currency)) }
            }
        } else if (stopping.isNotEmpty()) {
            add(PaymentNote.SomeStop(stopping.size))
        }
        if (unknown.isNotEmpty()) add(PaymentNote.AheadUnknown(unknown.size))
    }
}

@Composable
private fun TimeChoice(time: PaymentTime, onChoose: (PaymentTime) -> Unit) = SegmentedChoice(
    listOf(
        PaymentTime.Past to stringResource(R.string.finance_payments_past),
        PaymentTime.Ahead to stringResource(R.string.finance_payments_ahead),
        PaymentTime.All to stringResource(R.string.filter_all)
    ),
    time,
    onChoose
)

private val PaymentPart.labelRes: Int
    get() = when (this) {
        PaymentPart.Principal -> R.string.finance_payments_principal
        PaymentPart.Interest -> R.string.finance_payments_interest
        PaymentPart.Other -> R.string.finance_payments_other
        PaymentPart.Employee -> R.string.finance_deposit_employee
        PaymentPart.Employer -> R.string.finance_deposit_employer
        PaymentPart.Severance -> R.string.finance_deposit_severance
    }

/** How many there are, what they come to and what of it is interest and the like. */
@Composable
private fun PaymentTotals(
    found: List<Payment>,
    money: Money,
    filter: PaymentFilter,
    today: LocalDate
) {
    if (found.isEmpty()) {
        Note(
            stringResource(R.string.finance_payments_none),
            Modifier.semantics { liveRegion = LiveRegionMode.Polite }
        )
        return
    }
    val totals = remember(found, money, today) { money.totalsOf(found, today) }
    val uncompared = remember(found, money, filter.comparesAmounts, today) {
        if (filter.comparesAmounts) {
            found.count { money.convert(it.amount, it.currency, today) == null }
        } else {
            0
        }
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        val style = MaterialTheme.typography.titleSmall.tabular
        LabelValueRow(
            pluralStringResource(R.plurals.finance_payments_count, found.size, found.size),
            formatMinor(totals.total, totals.currency),
            style,
            inButton = true
        )
        totals.parts.forEach { [part, amount] ->
            LabelValueRow(
                stringResource(part.labelRes),
                formatMinor(amount, totals.currency),
                style,
                inButton = true
            )
        }
        if (totals.isConverted) Note(stringResource(R.string.finance_payments_converted))
        if (totals.unconverted > 0) {
            Note(
                pluralStringResource(
                    R.plurals.finance_payments_unconverted,
                    totals.unconverted,
                    totals.unconverted
                )
            )
        }
        if (uncompared > 0) {
            Note(
                pluralStringResource(
                    R.plurals.finance_payments_uncompared,
                    uncompared,
                    uncompared
                )
            )
        }
    }
}

/** Says what [notesOf] tells. */
@Composable
private fun PaymentNotes(
    of: PaymentsOf,
    found: List<Payment>,
    plans: Plans,
    time: PaymentTime,
    today: LocalDate
) {
    val loans = remember(plans, today) { loanOutlooks(plans, today) }
    val notes = remember(of, found, loans, plans, time) {
        notesOf(of, found, loans, plans.schedules, time)
    }
    notes.forEach { Note(it.text()) }
}

@Composable
private fun PaymentNote.text(): String = when (this) {
    PaymentNote.ByPayslips -> stringResource(R.string.finance_payments_by_payslips)

    PaymentNote.BySchedule -> stringResource(R.string.finance_payments_by_schedule)

    PaymentNote.InBank -> stringResource(R.string.finance_bank_note)

    PaymentNote.OnlyInBank -> stringResource(R.string.finance_bank_only_note)

    PaymentNote.PastUnknown -> stringResource(R.string.finance_payments_past_unknown)

    PaymentNote.StartUnknown -> stringResource(R.string.finance_payments_start_unknown)

    PaymentNote.Estimate -> stringResource(R.string.finance_loan_estimate)

    PaymentNote.Gap -> stringResource(R.string.finance_schedule_gap)

    is PaymentNote.Stops ->
        stringResource(R.string.finance_schedule_stops, formatMinor(owed, currency))

    is PaymentNote.SomeStop ->
        pluralStringResource(R.plurals.finance_payments_stop, loans, loans)

    is PaymentNote.AheadUnknown ->
        pluralStringResource(R.plurals.finance_payments_unknown, loans, loans)
}

/** The month or year, with what it comes to. */
@Composable
private fun GroupHeading(group: PaymentGroup, money: Money, today: LocalDate) {
    val totals = remember(group, money, today) { money.totalsOf(group.payments, today) }
    SectionHeader(
        group.month?.monthYearLabel() ?: group.year?.toString().orEmpty(),
        Modifier.padding(top = 12.dp)
    ) {
        // Of one it's in its own row, and without some it would be too little.
        if (group.payments.size > 1 && totals.unconverted == 0) {
            Text(
                formatMinor(totals.total, totals.currency),
                style = MaterialTheme.typography.titleSmall.tabular
            )
        }
    }
}

@Composable
private fun TodayLine() = Text(
    stringResource(R.string.finance_payments_today),
    modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
    style = MaterialTheme.typography.labelLarge,
    color = MaterialTheme.colorScheme.primary
)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PaymentItem(row: PaymentRow.One, of: PaymentsOf, onClick: (() -> Unit)?) {
    val payment = row.payment
    val isStacked = isLargeText()
    val amount: @Composable () -> Unit = {
        Text(
            formatMinor(payment.amount, payment.currency),
            style = MaterialTheme.typography.titleMedium.tabular
        )
    }
    val day = when {
        payment.isDayKnown -> payment.day.shortLabel()
        of !is PaymentsOf.Loan && row.isUnderMonth -> null
        else -> YearMonth.from(payment.day).monthYearLabel()
    }
    // On a loan's own page the name is over all of them.
    val title = if (of is PaymentsOf.Loan) day.orEmpty() else payment.title()
    val lines = listOfNotNull(
        day.takeIf { of !is PaymentsOf.Loan },
        stringResource(payment.kind.holding.labelRes())
            .takeIf { of == PaymentsOf.Deposits && payment.name.isNotBlank() },
        listOfNotNull(payment.employer, payment.owner).joinToString(" · ") { isolated(it) }
            .ifEmpty { null },
        partsText(payment),
        payment.balance?.let {
            stringResource(R.string.finance_loan_year_left, formatMinor(it, payment.currency))
        },
        if (row.saysEstimate && payment.isEstimate) {
            stringResource(R.string.finance_payments_estimate)
        } else {
            null
        }
    )
    val shapes = ListItemDefaults.segmentedShapes(row.index, row.count)
    val colors = ListItemDefaults.segmentedColors(
        containerColor = MaterialTheme.colorScheme.surface
    )
    val leading: @Composable (() -> Unit)? = if (of is PaymentsOf.Loan) {
        null
    } else {
        { Icon(payment.kind.holding.icon(), contentDescription = null) }
    }
    val trailing = if (isStacked) null else amount
    val supporting: @Composable () -> Unit = {
        Column {
            if (isStacked) amount()
            lines.forEach { Text(it) }
            payment.inBank?.let { BankLine(it, payment.currency) }
        }
    }
    val content: @Composable () -> Unit = {
        Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
    if (onClick == null) {
        SegmentedListItem(
            shapes = shapes,
            colors = colors,
            leadingContent = leading,
            trailingContent = trailing,
            supportingContent = supporting,
            content = content
        )
    } else {
        SegmentedListItem(
            onClick = onClick,
            shapes = shapes,
            colors = colors,
            leadingContent = leading,
            trailingContent = trailing,
            supportingContent = supporting,
            content = content
        )
    }
}

/** What the bank tells of a payment. */
@Composable
private fun BankLine(inBank: InBank, currency: String) {
    val paid = inBank.txn?.let { formatMinor(-it.amount, currency) }
    val text = when {
        paid == null -> stringResource(inBank.sign.labelRes())

        inBank.isTogether && inBank.sign == BankSign.Different ->
            stringResource(R.string.finance_bank_different_together, paid)

        inBank.isTogether -> stringResource(R.string.finance_bank_together, paid)

        inBank.sign == BankSign.Different ->
            stringResource(R.string.finance_bank_different_amount, paid)

        else -> stringResource(R.string.finance_bank_found)
    }
    val colors = MaterialTheme.colorScheme
    Text(
        text,
        color = when (inBank.sign) {
            BankSign.Found -> colors.primary
            BankSign.Missing -> colors.error
            else -> colors.onSurfaceVariant
        }
    )
}

/** Null when it's all of one part, or when they aren't known. */
@Composable
private fun partsText(payment: Payment): String? {
    val parts = payment.parts
    if (parts.size < 2) return null
    if (payment.kind.isLoan) {
        return splitText(
            parts[PaymentPart.Principal] ?: 0L,
            parts[PaymentPart.Interest] ?: 0L,
            parts[PaymentPart.Other] ?: 0L,
            payment.currency
        )
    }
    return parts.map { [part, amount] ->
        stringResource(
            R.string.finance_payments_part,
            stringResource(part.labelRes),
            formatMinor(amount, payment.currency)
        )
    }.joinToString("\n")
}

/** The way to all the payments, from a page that tells only some of them. */
@Composable
internal fun AllPaymentsButton(text: String, onClick: () -> Unit) =
    OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) { Text(text) }

/** Past payments of a loan, with each thing that the bank may tell. */
internal fun sampleInBank(): List<Payment> {
    val one = sampleOutlook().payments().first()
    val txn = sampleSorted.txn.copy(amount = -one.amount)
    return listOf(
        InBank(BankSign.NoStatement),
        InBank(BankSign.Found, txn),
        InBank(BankSign.Found, txn.copy(amount = -one.amount * 3), isTogether = true),
        InBank(BankSign.Different, txn.copy(amount = -one.amount - 1_050)),
        InBank(BankSign.Missing)
    ).mapIndexed { index, inBank ->
        one.copy(day = one.day.minusMonths(5L - index), isAhead = false, inBank = inBank)
    }
}

internal fun sampleDeposits(): List<Payment> =
    paymentsOf(Plans(payslips = samplePayslips), LocalDate.of(2026, 12, 1))

@Composable
private fun PaymentsSample(of: PaymentsOf, payments: List<Payment>) {
    MaserPreview {
        PaymentsScreen(
            of,
            sampleMoney.searchable(payments, LocalDate.of(2026, 12, 1)),
            sampleMoney,
            Plans(payslips = samplePayslips),
            onOpen = if (of is PaymentsOf.Loan) null else ({}),
            onOpenTxn = {}
        )
    }
}

@ScreenPreviews
@Composable
private fun LoanPaymentsPreview() = PaymentsSample(PaymentsOf.Loan(2), sampleOutlook().payments())

@ScreenPreviews
@Composable
private fun LoansPaymentsPreview() = PaymentsSample(PaymentsOf.Loans, sampleOutlook().payments())

@ScreenPreviews
@Composable
private fun PaymentsInBankPreview() = PaymentsSample(PaymentsOf.Loan(2), sampleInBank())

@ScreenPreviews
@Composable
private fun DepositsPreview() = PaymentsSample(PaymentsOf.Deposits, sampleDeposits())

@ScreenPreviews
@Composable
private fun NoPaymentsPreview() = PaymentsSample(PaymentsOf.Loans, emptyList())
