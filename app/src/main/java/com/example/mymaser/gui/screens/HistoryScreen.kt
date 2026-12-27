package com.example.mymaser.gui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.SearchOff
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.mymaser.R
import com.example.mymaser.gui.components.ChipRow
import com.example.mymaser.gui.components.ContentMaxWidth
import com.example.mymaser.gui.components.EditEntryDialog
import com.example.mymaser.gui.components.EmptyState
import com.example.mymaser.gui.components.HistoryItem
import com.example.mymaser.gui.components.HistorySummarySheet
import com.example.mymaser.gui.components.OverviewSheet
import com.example.mymaser.gui.components.TaxCreditSheet
import com.example.mymaser.gui.components.monthYearLabel
import com.example.mymaser.gui.components.rememberToday
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews
import com.example.mymaser.history.EntryEdit
import com.example.mymaser.history.History
import com.example.mymaser.history.HistoryPeriod
import com.example.mymaser.history.HistoryQuery
import com.example.mymaser.history.SummaryPeriod
import com.example.mymaser.history.TaxYearCredit
import com.example.mymaser.history.TimeFilter
import com.example.mymaser.history.TypeFilter
import com.example.mymaser.history.filterHistory
import com.example.mymaser.history.groupByPeriod
import com.example.mymaser.history.isMissingReceipt
import com.example.mymaser.history.localDate
import com.example.mymaser.history.toEdit
import com.example.mymaser.preferences.DEFAULT_MASER_PERCENTAGE
import java.time.YearMonth
import java.time.ZonedDateTime
import java.time.temporal.WeekFields
import java.util.Locale

/** Room below the last row so the Add button never covers its amount. */
private val FAB_CLEARANCE = 88.dp

private const val OVERVIEW_KEY = "overview"
private const val HEADER_TYPE = "header"

/** Last 12 months has no matching History filter, so it widens to all time. */
private fun SummaryPeriod.toTimeFilter() = when (this) {
    SummaryPeriod.ThisMonth -> TimeFilter.ThisMonth
    SummaryPeriod.ThisYear -> TimeFilter.ThisYear
    SummaryPeriod.LastYear -> TimeFilter.LastYear
    SummaryPeriod.Last12Months, SummaryPeriod.AllTime -> TimeFilter.AllTime
}

@Composable
fun HistoryScreen(
    history: List<History>?,
    onEdit: (History, EntryEdit) -> Unit,
    onDelete: (History) -> Unit,
    onAddEntry: () -> Unit,
    onTaxCreditForName: (name: String, taxCredit: Boolean) -> Unit = { _, _ -> },
    taxYears: List<TaxYearCredit> = emptyList(),
    claimedTaxYears: Set<Int> = emptySet(),
    onTaxYearClaimed: (year: Int, claimed: Boolean) -> Unit = { _, _ -> },
    originalOf: (History) -> History = { it },
    maserPercentage: Float = DEFAULT_MASER_PERCENTAGE,
    requested: HistoryQuery? = null,
    onRequestedShown: () -> Unit = {},
    requestedEntry: Int? = null,
    onRequestedEntryShown: () -> Unit = {},
    notice: @Composable () -> Unit = {}
) {
    if (history == null) return

    var searchText by rememberSaveable { mutableStateOf("") }
    var nameOnly by rememberSaveable { mutableStateOf(false) }
    var typeFilter by rememberSaveable { mutableStateOf(TypeFilter.All) }
    var timeFilter by rememberSaveable { mutableStateOf(TimeFilter.AllTime) }
    var monthText by rememberSaveable { mutableStateOf<String?>(null) }
    var year by rememberSaveable { mutableStateOf<Int?>(null) }

    var selectedId by rememberSaveable { mutableStateOf<Int?>(null) }
    var editingId by rememberSaveable { mutableStateOf<Int?>(null) }
    var showOverview by rememberSaveable { mutableStateOf(false) }
    var showTaxCredit by rememberSaveable { mutableStateOf(false) }
    val selected = history.firstOrNull { it.id == selectedId }
    val editing = history.firstOrNull { it.id == editingId }

    val listState = rememberLazyListState()

    val query = HistoryQuery(
        text = searchText,
        nameOnly = nameOnly,
        type = typeFilter,
        time = timeFilter,
        month = monthText?.let(YearMonth::parse),
        year = year
    )

    fun clearFilters() {
        searchText = ""
        nameOnly = false
        typeFilter = TypeFilter.All
        timeFilter = TimeFilter.AllTime
        monthText = null
        year = null
    }

    // Waits for an open edit, as closing it would lose what was typed.
    LaunchedEffect(requested, editing == null) {
        if (requested == null || editing != null) return@LaunchedEffect
        clearFilters()
        selectedId = null
        showOverview = false
        showTaxCredit = false
        searchText = requested.text
        nameOnly = requested.nameOnly
        typeFilter = requested.type
        timeFilter = requested.time
        monthText = requested.month?.toString()
        year = requested.year
        listState.requestScrollToItem(0)
        onRequestedShown()
    }

    // The overview is back at the top, but the list would stay on the row it was on.
    var wasFiltered by rememberSaveable { mutableStateOf(query.isActive) }
    LaunchedEffect(query.isActive) {
        if (wasFiltered && !query.isActive) listState.requestScrollToItem(0)
        wasFiltered = query.isActive
    }

    LaunchedEffect(requestedEntry, editing == null) {
        if (requestedEntry == null || editing != null) return@LaunchedEffect
        showOverview = false
        showTaxCredit = false
        selectedId = requestedEntry
        onRequestedEntryShown()
    }

    val now = remember(history, rememberToday()) { ZonedDateTime.now() }
    val firstDayOfWeek = remember { WeekFields.of(Locale.getDefault()).firstDayOfWeek }
    val filtered = remember(history, query, now) {
        filterHistory(history, query, now, firstDayOfWeek)
    }
    val groups = remember(filtered, now) { groupByPeriod(filtered, now, firstDayOfWeek) }
    val availableMonths = remember(history) {
        history.map { YearMonth.from(it.localDate(now.zone)) }
            .distinct()
            .sortedDescending()
    }
    val availableYears = remember(availableMonths) {
        availableMonths.map { it.year }.distinct()
    }

    if (history.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            EmptyState(
                icon = Icons.Outlined.History,
                message = stringResource(R.string.no_history_found)
            ) {
                FilledTonalButton(onClick = onAddEntry) {
                    Text(stringResource(R.string.add_income))
                }
            }
        }
        return
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier
                .widthIn(max = ContentMaxWidth)
                .fillMaxWidth()
        ) {
            SearchField(
                value = searchText,
                onValueChange = {
                    searchText = it
                    nameOnly = false
                }
            )
            Box(Modifier.padding(horizontal = 16.dp)) { notice() }

            ChipRow(contentPadding = 16.dp) {
                TimeFilterChip(
                    query = query,
                    availableMonths = availableMonths,
                    availableYears = availableYears,
                    onSelect = { time, month, selectedYear ->
                        timeFilter = time
                        monthText = month?.toString()
                        year = selectedYear
                    }
                )
                val hasFollowUps = remember(history) { history.any { it.followUp } }
                val hasNoReceipt = remember(history) { history.any { it.isMissingReceipt } }
                TypeFilter.entries.filter {
                    when (it) {
                        TypeFilter.FollowUp -> hasFollowUps || typeFilter == it
                        TypeFilter.NoReceipt -> hasNoReceipt || typeFilter == it
                        else -> true
                    }
                }.forEach { option ->
                    FilterChip(
                        selected = typeFilter == option,
                        onClick = { typeFilter = option },
                        label = { Text(stringResource(option.labelRes())) }
                    )
                }
            }

            if (query.isActive) {
                ResultsSummary(entries = filtered, onClear = ::clearFilters)
                TaxYearDonationsLine(
                    history,
                    now,
                    Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                )
            }

            if (groups.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    EmptyState(
                        icon = Icons.Outlined.SearchOff,
                        message = stringResource(R.string.no_matching_entries)
                    ) {
                        TextButton(onClick = ::clearFilters) {
                            Text(stringResource(R.string.clear_filters))
                        }
                    }
                }
            } else {
                HistoryList(
                    groups = groups,
                    state = listState,
                    onClick = { selectedId = it.id },
                    originalOf = originalOf,
                    overview = if (query.isActive) {
                        null
                    } else {
                        {
                            OverviewCard(
                                history = history,
                                now = now,
                                taxYear = taxYears.firstOrNull(),
                                onOverview = { showOverview = true },
                                onTaxCredit = { showTaxCredit = true }
                            )
                        }
                    }
                )
            }
        }
    }

    if (showOverview) {
        OverviewSheet(
            history = history,
            onOpenEntry = {
                showOverview = false
                selectedId = it
            },
            onDismiss = { showOverview = false }
        )
    }

    if (showTaxCredit) {
        TaxCreditSheet(
            years = taxYears,
            claimed = claimedTaxYears,
            onClaimedChange = onTaxYearClaimed,
            onDismiss = { showTaxCredit = false }
        )
    }

    selected?.let { entry ->
        HistorySummarySheet(
            history = entry,
            allHistory = history,
            originalOf = originalOf,
            onEdit = { editingId = entry.id },
            onTaxCreditForName = { onTaxCreditForName(entry.name, it) },
            onFollowedUp = { onEdit(entry, originalOf(entry).toEdit().copy(followUp = false)) },
            onDelete = {
                selectedId = null
                onDelete(entry)
            },
            onShowAll = { period ->
                selectedId = null
                clearFilters()
                searchText = entry.name.trim()
                nameOnly = true
                typeFilter = if (entry.isDonation) TypeFilter.Donations else TypeFilter.Income
                timeFilter = period.toTimeFilter()
            },
            onDismiss = { selectedId = null }
        )
    }

    editing?.let { entry ->
        EditEntryDialog(
            entry = originalOf(entry),
            usualRate = maserPercentage,
            onConfirm = { edit ->
                onEdit(entry, edit)
                editingId = null
            },
            onDismiss = { editingId = null }
        )
    }
}

@Composable
private fun HistoryList(
    groups: List<Pair<HistoryPeriod, List<History>>>,
    state: LazyListState,
    onClick: (History) -> Unit,
    originalOf: (History) -> History,
    overview: (@Composable () -> Unit)?
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        state = state,
        contentPadding = PaddingValues(bottom = FAB_CLEARANCE)
    ) {
        overview?.let { item(key = OVERVIEW_KEY, contentType = OVERVIEW_KEY) { it() } }
        groups.forEach { [period, entries] ->
            stickyHeader(key = "header-$period", contentType = HEADER_TYPE) {
                PeriodHeader(period, entries)
            }
            itemsIndexed(entries, key = { _, entry -> entry.id }) { index, entry ->
                HistoryItem(
                    history = entry,
                    onClick = { onClick(entry) },
                    modifier = Modifier
                        .animateItem()
                        .padding(horizontal = 16.dp)
                        .padding(bottom = ListItemDefaults.SegmentedGap),
                    original = originalOf(entry),
                    index = index,
                    count = entries.size,
                    showsTime = period == HistoryPeriod.Today
                )
            }
        }
    }
}

@Composable
private fun PeriodHeader(period: HistoryPeriod, entries: List<History>) {
    Surface(color = MaterialTheme.colorScheme.background) {
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 32.dp, top = 16.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            itemVerticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = periodLabel(period),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.semantics { heading() }
            )
            EntryTotals(entries, Modifier.weight(1f))
        }
    }
}

@Composable
private fun periodLabel(period: HistoryPeriod): String = when (period) {
    HistoryPeriod.Today -> stringResource(R.string.today)
    HistoryPeriod.ThisWeek -> stringResource(R.string.this_week)
    HistoryPeriod.ThisMonth -> stringResource(R.string.this_month)
    is HistoryPeriod.Month -> remember(period) { period.month.monthYearLabel() }
}

private val sampleHistory = listOf(
    History(1, System.currentTimeMillis(), "Salary", 12000.0, false),
    History(
        id = 2,
        timeStamp = System.currentTimeMillis(),
        name = "Local charity",
        amount = 180.0,
        isDonation = true,
        note = "Not in the 2026 tax report",
        followUp = true
    ),
    History(
        id = 3,
        timeStamp = System.currentTimeMillis(),
        name = "Hospital fund",
        amount = 250.0,
        isDonation = true,
        isTaxOnly = true,
        taxCredit = true,
        followUp = true
    )
)

@ScreenPreviews
@Composable
private fun HistoryPreview() {
    MaserPreview {
        HistoryScreen(
            history = sampleHistory,
            onEdit = { _, _ -> },
            onDelete = {},
            onAddEntry = {}
        )
    }
}

/** An earlier month, whose name leaves the least room for its totals. */
@ScreenPreviews
@Composable
private fun FilteredHistoryPreview() {
    val lastMonth = ZonedDateTime.now().minusMonths(1).withDayOfMonth(1).toInstant().toEpochMilli()
    MaserPreview {
        HistoryScreen(
            history = sampleHistory +
                sampleHistory.map { it.copy(id = it.id + 10, timeStamp = lastMonth) },
            onEdit = { _, _ -> },
            onDelete = {},
            onAddEntry = {},
            requested = HistoryQuery(text = "a")
        )
    }
}
