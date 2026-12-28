package com.example.mymaser.ai.query

import com.example.mymaser.ai.review.ChatProposal
import com.example.mymaser.ai.review.EntryPatch
import com.example.mymaser.history.HistoryQuery
import com.example.mymaser.history.NextStep
import com.example.mymaser.history.Prefill
import com.example.mymaser.history.TimeFilter
import com.example.mymaser.history.TypeFilter
import com.example.mymaser.history.expectedEntries
import com.example.mymaser.history.filterHistory
import com.example.mymaser.history.nameKey
import java.time.DayOfWeek
import java.time.YearMonth

/** What a button under an answer says it does. */
enum class AnswerButton { AddDonation, TakeCare, Remind, AddMissing, ShowWithoutReceipt }

data class AnswerAction(val button: AnswerButton, val action: AppAction, val count: Int = 1)

private const val MAX_ACTIONS = 3
private const val MIN_OWED = 0.5

/** As many as can sensibly be marked at once; a longer list is better narrowed down first. */
private const val MAX_MARKED = 50

/** What the user may want to do next about [answer], most useful first. */
fun actionsFor(answer: QueryAnswer, data: ChatData): List<AnswerAction> = when (answer) {
    is QueryAnswer.Known -> known(answer.answer, data)
    is QueryAnswer.Records -> records(answer, data)
    is QueryAnswer.Recurring -> listOfNotNull(missing(answer, data))
    is QueryAnswer.UnknownName, is QueryAnswer.Changes, is QueryAnswer.Unchanged -> emptyList()
}.take(MAX_ACTIONS)

private fun known(answer: LocalAnswer, data: ChatData): List<AnswerAction> = when (answer) {
    is LocalAnswer.MaserLeft -> if (answer.balance > MIN_OWED) {
        val donation = Prefill("", amount = null, currency = null, isDonation = true)
        listOf(AnswerAction(AnswerButton.AddDonation, AppAction.OpenForm(donation)))
    } else {
        emptyList()
    }

    is LocalAnswer.TaxCredit -> {
        val query = HistoryQuery(
            type = TypeFilter.NoReceipt,
            time = TimeFilter.SpecificYear,
            year = answer.current.year
        )
        val count = filterHistory(data.entries, query, data.now, DayOfWeek.SUNDAY).size
        if (count == 0) {
            emptyList()
        } else {
            val show = AppAction.ShowHistory(query)
            listOf(AnswerAction(AnswerButton.ShowWithoutReceipt, show, count))
        }
    }

    is LocalAnswer.GivenThisYear, is LocalAnswer.BestMonth -> emptyList()
}

/** Only for a list of entries: those a total is made of aren't all there to see. */
private fun records(answer: QueryAnswer.Records, data: ChatData): List<AnswerAction> {
    if (answer.query.measure != QueryMeasure.Entries) return emptyList()
    val entries = answer.entryIds.mapNotNull { data.storedById[it] }
    val single = entries.singleOrNull()
    if (single != null) {
        return listOf(AnswerAction(AnswerButton.Remind, AppAction.Remind(single.id)))
    }
    val unmarked = entries.filterNot { it.followUp }
    if (unmarked.size !in 1..MAX_MARKED) return emptyList()
    val proposal = data.marking(unmarked.map { it.id }, EntryPatch(followUp = true))
    return listOf(
        AnswerAction(AnswerButton.TakeCare, AppAction.Review(proposal), unmarked.size)
    )
}

/** The changes that make [patch] to each entry in [ids]. */
internal fun ChatData.marking(ids: List<Int>, patch: EntryPatch) =
    ChatProposal(edits = ids.associateWith { patch }, knownIds = storedById.keys.toSet())

/** What should have come by today, this month or the one before, and isn't logged. */
private fun missing(answer: QueryAnswer.Recurring, data: ChatData): AnswerAction? {
    val asked = answer.sources.map { it.isDonation to nameKey(it.name) }.toSet()
    val today = data.now.toLocalDate()
    val month = YearMonth.from(today)
    val expected = expectedEntries(
        data.stored,
        data.dismissedPredictions,
        data.now,
        listOf(month.minusMonths(1), month)
    ).filter {
        (it.isDonation to nameKey(it.name)) in asked && !it.expectedDate.isAfter(today)
    }
    if (expected.isEmpty()) return null
    val proposal = ChatProposal(
        adds = expected.map { data.toReview(it) },
        knownIds = data.storedById.keys.toSet()
    )
    return AnswerAction(AnswerButton.AddMissing, AppAction.Review(proposal), expected.size)
}

/** What the button on a Home card does. */
internal fun NextStep.action(data: ChatData): AppAction = when (this) {
    is NextStep.GiveMaser -> AppAction.Review(
        ChatProposal(
            adds = usual.map { data.toReview(it) },
            knownIds = data.storedById.keys.toSet()
        )
    )

    is NextStep.Missed -> AppAction.Review(
        ChatProposal(
            adds = listOf(data.toReview(prediction)),
            knownIds = data.storedById.keys.toSet()
        )
    )

    is NextStep.AmountChanged -> AppAction.ShowHistory(
        HistoryQuery(
            text = entry.name.trim(),
            nameOnly = true,
            type = if (entry.isDonation) TypeFilter.Donations else TypeFilter.Income
        )
    )

    is NextStep.ReceiptsMissing ->
        AppAction.ShowHistory(HistoryQuery(type = TypeFilter.NoReceipt))
}
