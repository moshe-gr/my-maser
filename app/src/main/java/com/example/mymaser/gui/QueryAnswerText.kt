package com.example.mymaser.gui

import android.content.res.Resources
import androidx.core.text.BidiFormatter
import com.example.mymaser.R
import com.example.mymaser.ai.query.AnswerRow
import com.example.mymaser.ai.query.DayRange
import com.example.mymaser.ai.query.QueryAnswer
import com.example.mymaser.ai.query.QueryMeasure
import com.example.mymaser.ai.query.QuerySubject
import com.example.mymaser.ai.query.RecordQuery
import com.example.mymaser.ai.query.RecurringSource
import com.example.mymaser.ai.query.RowLabel
import com.example.mymaser.ai.query.UnchangedReason
import com.example.mymaser.gui.components.monthYearLabel
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.abs

/** Names listed when several match, before "and 3 more". */
private const val NAMES_LISTED = 4

private const val SEPARATOR = " · "
private const val SAME = 0.005

/**
 * An answer in words. [asked] says how the question was understood, so a misunderstanding shows;
 * [figure] is the answer itself and [details] what belongs to it.
 */
data class AnswerWords(
    val asked: String? = null,
    val figure: String? = null,
    val details: List<String> = emptyList()
) {
    val text: String get() = (listOfNotNull(asked, figure) + details).joinToString("\n")
}

/** [currency] is only for a figure that doesn't carry its own. */
fun QueryAnswer.words(resources: Resources, currency: String): AnswerWords = when (this) {
    is QueryAnswer.Known -> AnswerWords(details = listOf(answer.text(resources, currency)))

    is QueryAnswer.UnknownName ->
        AnswerWords(details = listOf(resources.getString(R.string.query_unknown_name, name.wrap())))

    is QueryAnswer.Records -> words(resources)

    is QueryAnswer.Changes -> AnswerWords(
        details = listOf(
            resources.getQuantityString(
                if (proposal.chooseFrom) R.plurals.action_choose else R.plurals.action_ready,
                proposal.size,
                proposal.size
            )
        )
    )

    is QueryAnswer.Unchanged -> AnswerWords(
        details = listOf(
            resources.getString(
                when (reason) {
                    UnchangedReason.AlreadySo -> R.string.action_already_so
                    UnchangedReason.UsualLogged -> R.string.action_usual_logged
                    UnchangedReason.UsualAhead -> R.string.action_usual_ahead
                }
            )
        )
    )

    is QueryAnswer.Recurring -> AnswerWords(
        asked = listOf(
            resources.getString(R.string.query_recurring),
            subject(query, names, resources)
        ).joinToString(SEPARATOR),
        details = listOf(
            if (sources.isEmpty()) {
                resources.getString(R.string.query_recurring_none)
            } else {
                resources.getQuantityString(
                    R.plurals.query_recurring_count,
                    sources.size,
                    sources.size
                )
            }
        )
    )
}

/** A name in either direction, so it doesn't reorder the words around it. */
private fun String.wrap(): String = BidiFormatter.getInstance().unicodeWrap(this)

private fun QueryAnswer.Records.words(resources: Resources): AnswerWords {
    val asked = listOfNotNull(
        subject(query, names, resources),
        range.label(resources),
        query.min?.let { resources.getString(R.string.query_at_least, money(it, currency)) },
        query.max?.let { resources.getString(R.string.query_at_most, money(it, currency)) }
    ).joinToString(SEPARATOR)
    val notes = listOfNotNull(
        counted(names, resources),
        waitingForRates.takeIf { it > 0 }
            ?.let { resources.getQuantityString(R.plurals.rates_pending, it, it) }
    )
    if (count == 0 && before == null) {
        return AnswerWords(asked, null, listOf(resources.getString(R.string.query_none)) + notes)
    }
    val entries = resources.getQuantityString(R.plurals.query_entries, count, count)
    val sum = if (query.of == QuerySubject.Everything) null else money(total, currency)
    val only = rows.singleOrNull()?.takeIf { query.limit == 1 }
    val words = when {
        // "Which month" or "my last donation": the row is the answer.
        only != null -> AnswerWords(
            asked,
            only.label.title(resources),
            listOfNotNull(only.value(query.measure, currency, resources), only.label.date())
        )

        query.measure == QueryMeasure.Entries && query.limit != null && rowCount < count ->
            AnswerWords(
                asked,
                null,
                listOf(resources.getString(R.string.query_shown, rowCount, count))
            )

        query.measure == QueryMeasure.Count || query.measure == QueryMeasure.Entries ->
            AnswerWords(
                asked,
                entries,
                listOfNotNull(sum?.let { resources.getString(R.string.query_in_total, it) })
            )

        query.measure == QueryMeasure.Average -> AnswerWords(
            asked,
            money(average, currency),
            listOf(resources.getQuantityString(R.plurals.query_average, count, count))
        )

        query.measure == QueryMeasure.MonthlyAverage -> AnswerWords(
            asked,
            money(monthlyAverage, currency),
            listOf(
                resources.getQuantityString(R.plurals.query_monthly_average, months, months),
                resources.getString(R.string.query_in_total, money(total, currency))
            )
        )

        else -> AnswerWords(asked, sum, listOf(entries))
    }
    return words.copy(details = words.details + listOfNotNull(compared(resources)) + notes)
}

/** How many rows are shown when there are more than an answer holds. */
internal fun QueryAnswer.cutNote(resources: Resources): String? =
    (this as? QueryAnswer.Records)?.takeIf { it.isCut }
        ?.let { resources.getString(R.string.query_shown, it.rows.size, it.rowCount) }

/** How much more or less it is than in the period it's compared with. */
private fun QueryAnswer.Records.compared(resources: Resources): String? {
    val before = before ?: return null
    val difference = when (query.measure) {
        QueryMeasure.Count -> (count - before.count).toDouble()
        QueryMeasure.Average -> average - before.average
        else -> total - before.total
    }
    val amount = if (query.measure == QueryMeasure.Count) {
        abs(count - before.count).toString()
    } else {
        money(abs(difference), currency)
    }
    val days = before.range.label(resources)
    return when {
        difference > SAME -> resources.getString(R.string.query_more, amount, days)
        difference < -SAME -> resources.getString(R.string.query_less, amount, days)
        else -> resources.getString(R.string.query_same, days)
    }
}

/** What was counted when the name asked about is part of several. */
private fun counted(names: List<String>, resources: Resources): String? {
    if (names.size < 2) return null
    val listed = names.take(NAMES_LISTED).joinToString(", ") { it.wrap() }
    val more = names.size - NAMES_LISTED
    val all = if (more > 0) {
        "$listed ${resources.getQuantityString(R.plurals.query_more_names, more, more)}"
    } else {
        listed
    }
    return resources.getString(R.string.query_names, all)
}

private fun subject(query: RecordQuery, names: List<String>, resources: Resources): String {
    val name = query.name?.let { (names.singleOrNull() ?: "“$it”").wrap() }
    val of = when (query.of) {
        QuerySubject.Everything -> R.string.query_everything

        QuerySubject.Income -> if (name == null) R.string.incomes else R.string.query_income_from

        QuerySubject.Donations ->
            if (name == null) R.string.donations else R.string.query_donations_to

        QuerySubject.MaserDonations -> R.string.query_maser_donations

        QuerySubject.TaxOnlyDonations -> R.string.query_tax_only

        QuerySubject.TaxCreditDonations -> R.string.query_tax_credit

        QuerySubject.MaserFromIncome -> R.string.query_maser_from_income
    }
    if (name == null) return resources.getString(of)
    return when (of) {
        R.string.query_income_from, R.string.query_donations_to -> resources.getString(of, name)
        else -> resources.getString(of) + SEPARATOR + name
    }
}

internal fun LocalDate.label(): String =
    format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))

fun DayRange.label(resources: Resources): String {
    val [from, to] = this
    if (from == null || to == null) return resources.getString(R.string.filter_all_time)
    val start = YearMonth.from(from)
    val end = YearMonth.from(to)
    val wholeMonths = from == start.atDay(1) && to == end.atEndOfMonth()
    return when {
        from == to -> from.label()

        this == DayRange.ofYear(from.year) -> from.year.toString()

        wholeMonths && start == end -> start.monthYearLabel()

        wholeMonths -> resources.getString(
            R.string.query_days,
            start.monthYearLabel(),
            end.monthYearLabel()
        )

        else -> resources.getString(R.string.query_days, from.label(), to.label())
    }
}

fun RowLabel.title(resources: Resources): String = when (this) {
    is RowLabel.Month -> month.monthYearLabel()
    is RowLabel.Year -> year.toString()
    is RowLabel.Name -> name.wrap()
    is RowLabel.Period -> range.label(resources)
    is RowLabel.Entry -> name.wrap()
}

fun RowLabel.date(): String? = (this as? RowLabel.Entry)?.date?.label()

/** The row's figure for what the question measures. */
fun AnswerRow.value(measure: QueryMeasure, currency: String, resources: Resources): String =
    when (measure) {
        QueryMeasure.Count -> if (label is RowLabel.Entry) {
            money(total, currency)
        } else {
            resources.getQuantityString(R.plurals.query_entries, count, count)
        }

        QueryMeasure.Average -> money(average, currency)

        else -> money(total, currency)
    }

fun RecurringSource.details(resources: Resources): String = resources.getString(
    R.string.summary_recurring,
    typicalDay.toString(),
    nextExpected.label()
)
