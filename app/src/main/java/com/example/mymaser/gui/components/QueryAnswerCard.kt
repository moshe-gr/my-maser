package com.example.mymaser.gui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.mymaser.R
import com.example.mymaser.ai.query.AnswerRow
import com.example.mymaser.ai.query.DayRange
import com.example.mymaser.ai.query.QueryAnswer
import com.example.mymaser.ai.query.QueryMeasure
import com.example.mymaser.ai.query.QueryPeriod
import com.example.mymaser.ai.query.QuerySubject
import com.example.mymaser.ai.query.RecordQuery
import com.example.mymaser.ai.query.RowLabel
import com.example.mymaser.currency.formatCurrency
import com.example.mymaser.gui.LocalDisplayCurrency
import com.example.mymaser.gui.cutNote
import com.example.mymaser.gui.date
import com.example.mymaser.gui.details
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews
import com.example.mymaser.gui.theme.maserColors
import com.example.mymaser.gui.theme.tabular
import com.example.mymaser.gui.title
import com.example.mymaser.gui.value
import com.example.mymaser.gui.words
import com.example.mymaser.history.HistoryQuery
import java.time.YearMonth

/** Rows shown before "Show all". */
private const val FIRST_ROWS = 6
private val BarShape = RoundedCornerShape(topEnd = 4.dp, bottomEnd = 4.dp)

/** A line of the table; [share] of the longest bar, or null for a line without one. */
private class TableRow(
    val title: String,
    val value: String,
    val details: String? = null,
    val share: Float? = null,
    val color: Color = Color.Unspecified,
    val open: HistoryQuery? = null
)

/**
 * An answer the phone worked out: how the question was understood, the figure, and what it's made
 * of as a table whose bars make the lines easy to compare. The buttons that change the answer are
 * only on the last one ([isLast]), as they replace it.
 */
@Composable
fun QueryAnswerCard(
    answer: QueryAnswer,
    isLast: Boolean,
    onOpenHistory: (HistoryQuery) -> Unit,
    onPickName: (String) -> Unit,
    onNotMeant: () -> Unit,
    modifier: Modifier = Modifier
) {
    val resources = LocalResources.current
    val words = answer.words(resources, LocalDisplayCurrency.current)
    Column(modifier = modifier.widthIn(max = 480.dp)) {
        Surface(
            color = MaterialTheme.colorScheme.surface,
            shape = MaterialTheme.shapes.large,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(vertical = 12.dp)) {
                SelectionContainer(Modifier.padding(horizontal = 12.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        words.asked?.let {
                            Text(
                                it,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        words.figure?.let {
                            Text(it, style = MaterialTheme.typography.headlineSmall)
                        }
                        words.details.forEach {
                            Text(it, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
                answer.onlyRow()?.open?.let { query ->
                    TextButton(onClick = { onOpenHistory(query) }) {
                        Text(stringResource(R.string.query_show_in_history))
                    }
                }
                Table(answer.tableRows(), answer.cutNote(resources), onOpenHistory)
            }
        }
        if (isLast && answer is QueryAnswer.UnknownName) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                answer.suggestions.forEach { name ->
                    SuggestionChip(onClick = { onPickName(name) }, label = { Text(isolated(name)) })
                }
            }
        }
        if (isLast) {
            TextButton(onClick = onNotMeant) {
                Text(stringResource(R.string.query_not_what_i_meant))
            }
        }
    }
}

/** The one row a question like "which month" asks for, which is already the figure. */
private fun QueryAnswer.onlyRow(): AnswerRow? =
    (this as? QueryAnswer.Records)?.takeIf { it.query.limit == 1 }?.rows?.singleOrNull()

@Composable
private fun QueryAnswer.tableRows(): Sequence<TableRow> {
    val resources = LocalResources.current
    return when (this) {
        is QueryAnswer.Known,
        is QueryAnswer.UnknownName,
        is QueryAnswer.Changes,
        is QueryAnswer.Unchanged -> emptySequence()

        is QueryAnswer.Recurring -> sources.asSequence().map {
            TableRow(
                title = isolated(it.name),
                value = formatCurrency(it.lastAmount, true, currency),
                details = it.details(resources)
            )
        }

        is QueryAnswer.Records -> {
            if (onlyRow() != null) return emptySequence()
            val figures = rows.map { row ->
                when (query.measure) {
                    QueryMeasure.Count -> row.count.toDouble()
                    QueryMeasure.Average -> row.average
                    else -> row.total
                }
            }
            val longest = figures.maxOrNull()?.takeIf { it > 0 } ?: 1.0
            val color = with(MaterialTheme.maserColors) {
                when (query.of) {
                    QuerySubject.Income, QuerySubject.MaserFromIncome -> income
                    QuerySubject.Everything -> MaterialTheme.colorScheme.primary
                    else -> donation
                }
            }
            rows.asSequence().zip(figures.asSequence()) { row, figure ->
                TableRow(
                    title = row.label.title(resources),
                    value = row.value(query.measure, currency, resources),
                    details = row.label.date(),
                    share = if (row.label is RowLabel.Entry) {
                        null
                    } else {
                        (figure / longest).toFloat().coerceIn(0f, 1f)
                    },
                    color = color,
                    open = row.open
                )
            }
        }
    }
}

/**
 * [cutNote] says under all of [rows] that there are more. They're a sequence, as formatting those
 * that aren't shown would slow down scrolling past them.
 */
@Composable
private fun Table(
    rows: Sequence<TableRow>,
    cutNote: String?,
    onOpenHistory: (HistoryQuery) -> Unit
) {
    var showAll by rememberSaveable { mutableStateOf(false) }
    val needed = (if (showAll) rows else rows.take(FIRST_ROWS + 1)).toList()
    if (needed.isEmpty()) return
    Column(Modifier.padding(top = 8.dp)) {
        needed.take(if (showAll) needed.size else FIRST_ROWS).forEach { row ->
            TableLine(row, onOpenHistory)
        }
        if (showAll && cutNote != null) {
            Text(
                cutNote,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
            )
        }
        if (needed.size > FIRST_ROWS) {
            TextButton(onClick = { showAll = !showAll }) {
                Text(
                    stringResource(
                        if (showAll) R.string.query_show_less else R.string.query_show_all
                    )
                )
            }
        }
    }
}

@Composable
private fun TableLine(row: TableRow, onOpenHistory: (HistoryQuery) -> Unit) {
    val action = if (row.open == null) {
        Modifier.semantics(mergeDescendants = true) {}
    } else {
        Modifier.heightIn(min = 48.dp)
            .clickable(
                onClickLabel = stringResource(R.string.follow_up_show),
                role = Role.Button
            ) { onOpenHistory(row.open) }
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(action)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(row.title, style = MaterialTheme.typography.bodyMedium)
                row.details?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Text(
                row.value,
                style = MaterialTheme.typography.bodyMedium.tabular,
                softWrap = false
            )
        }
        row.share?.let { share ->
            Box(Modifier.fillMaxWidth().height(8.dp)) {
                Box(
                    Modifier
                        .fillMaxWidth(share)
                        .height(8.dp)
                        .background(row.color, BarShape)
                )
            }
        }
    }
}

@ScreenPreviews
@Composable
private fun QueryAnswerCardPreview() {
    val amounts = listOf(180.0, 180.0, 360.0, 0.0, 180.0, 540.0, 180.0)
    val query = RecordQuery(
        QueryMeasure.Total,
        QuerySubject.Donations,
        name = "Yad Eliezer",
        period = QueryPeriod.ThisYear
    )
    MaserPreview {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            QueryAnswerCard(
                answer = QueryAnswer.Records(
                    query = query,
                    range = DayRange.ofYear(2026),
                    names = listOf("Yad Eliezer"),
                    total = amounts.sum(),
                    count = 9,
                    rows = amounts.mapIndexed { index, amount ->
                        AnswerRow(
                            RowLabel.Month(YearMonth.of(2026, index + 1)),
                            amount,
                            1,
                            HistoryQuery().takeIf { amount > 0 }
                        )
                    },
                    rowCount = amounts.size,
                    currency = "ILS"
                ),
                isLast = false,
                onOpenHistory = {},
                onPickName = {},
                onNotMeant = {}
            )
            QueryAnswerCard(
                answer = QueryAnswer.UnknownName(query, "Yad Eliezer", listOf("יד אליעזר")),
                isLast = true,
                onOpenHistory = {},
                onPickName = {},
                onNotMeant = {}
            )
        }
    }
}
