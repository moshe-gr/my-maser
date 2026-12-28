package com.example.mymaser.ai.query

import com.example.mymaser.ai.reading.ExtractedEntry
import com.example.mymaser.ai.review.ChatProposal
import com.example.mymaser.ai.review.EntryPatch
import com.example.mymaser.ai.review.ReviewEntry
import com.example.mymaser.ai.review.findLogged
import com.example.mymaser.ai.review.knownNameFor
import com.example.mymaser.ai.review.patched
import com.example.mymaser.history.EARLY_LOG_DAYS
import com.example.mymaser.history.History
import com.example.mymaser.history.Prediction
import com.example.mymaser.history.Prefill
import com.example.mymaser.history.expectedEntries
import com.example.mymaser.history.nameKey
import java.time.YearMonth

/** The review sheet shows every change, so more than this can't really be gone over. */
private const val MAX_PREPARED = 300

/**
 * What [action] would change, for the user to review. [last] is the answer "this" refers to. Null
 * when it can't be told what's meant, or when the form can't do it.
 */
internal fun prepareAction(
    action: RecordAction,
    data: ChatData,
    last: QueryAnswer? = null
): QueryAnswer? = when (action) {
    is RecordAction.Add -> data.adding(action)

    is RecordAction.AddUsual -> data.addingUsual(action)

    is RecordAction.Change -> data.onTarget(action.target, action, last) { chosen, choose ->
        changing(chosen, choose, action)
    }

    is RecordAction.Delete -> data.onTarget(action.target, action, last) { chosen, choose ->
        QueryAnswer.Changes(
            proposal(deletes = chosen.map { it.id }.toSet(), chooseFrom = choose)
        )
    }
}

private fun ChatData.proposal(
    adds: List<ReviewEntry> = emptyList(),
    edits: Map<Int, EntryPatch> = emptyMap(),
    deletes: Set<Int> = emptySet(),
    chooseFrom: Boolean = false
) = ChatProposal(
    adds = adds,
    edits = edits,
    deletes = deletes,
    knownIds = storedById.keys.toSet(),
    chooseFrom = chooseFrom
)

private fun ChatData.onTarget(
    target: ActionTarget,
    action: RecordAction,
    last: QueryAnswer?,
    prepare: ChatData.(entries: List<History>, chooseFrom: Boolean) -> QueryAnswer?
): QueryAnswer? {
    val answer = when (target) {
        is ActionTarget.LastAnswer -> last as? QueryAnswer.Records ?: return null
        is ActionTarget.Matching -> runQuery(target.query, this) ?: return null
    }
    if (answer is QueryAnswer.UnknownName) return answer.copy(action = action)
    if (answer !is QueryAnswer.Records) return null
    // An empty answer says what was looked for, and that there's none.
    if (answer.entryIds.isEmpty()) return answer.takeIf { target is ActionTarget.Matching }
    val chosen = answer.entryIds.mapNotNull { storedById[it] }
        .filter { target !is ActionTarget.LastAnswer || target.of.includes(it) }
    val meantAll = when (target) {
        is ActionTarget.LastAnswer -> action !is RecordAction.Delete
        is ActionTarget.Matching -> target.every || target.query.limit != null
    }
    val chooseFrom = !meantAll && chosen.size > 1
    if (chosen.size !in 1..MAX_PREPARED) return null
    return prepare(chosen, chooseFrom)
}

private fun ChatData.changing(
    entries: List<History>,
    chooseFrom: Boolean,
    action: RecordAction.Change
): QueryAnswer? {
    val patch = action.patch
    val onlyDonations = patch.isTaxOnly != null || patch.taxCredit != null || patch.receipt != null
    val able = entries.filter {
        (it.isDonation || !onlyDonations) &&
            (action.currency == null || action.currency == it.currency)
    }
    if (able.isEmpty()) return null
    // One receipt is for one donation.
    if (patch.receipt != null && able.size > 1 && !chooseFrom) return null
    val edits = able.filter { it.patched(patch, now.zone) != it }.associate { it.id to patch }
    if (edits.isEmpty()) return QueryAnswer.Unchanged(UnchangedReason.AlreadySo)
    return QueryAnswer.Changes(
        proposal(edits = edits, chooseFrom = chooseFrom && edits.size > 1)
    )
}

private fun ChatData.adding(action: RecordAction.Add): QueryAnswer? {
    val isDonation = when (action.of) {
        null -> kindOf(action.name) ?: return null
        QuerySubject.Income -> false
        else -> true
    }
    val last = lastUnder(action.name, isDonation)
    val isTaxOnly = isDonation && when (action.of) {
        QuerySubject.TaxOnlyDonations -> true
        QuerySubject.MaserDonations -> false
        else -> last?.isTaxOnly == true
    }
    val taxCredit = isDonation &&
        (action.of == QuerySubject.TaxCreditDonations || isTaxOnly || last?.taxCredit == true)
    val entry = ExtractedEntry(
        isDonation = isDonation,
        name = last?.name?.trim() ?: action.name.trim(),
        amount = action.amount,
        currency = action.currency ?: currency,
        date = action.date ?: now.toLocalDate(),
        taxCredit = taxCredit
    )
    return QueryAnswer.Changes(
        proposal(
            adds = listOf(
                toReview(entry, isTaxOnly).copy(
                    note = action.note,
                    followUp = action.followUp || action.remindOn != null,
                    remindOn = action.remindOn
                )
            )
        )
    )
}

/** As the user has it already, when the name alone tells whether it's income or a donation. */
private fun ChatData.kindOf(name: String): Boolean? =
    listOf(true, false).filter { lastUnder(name, it) != null }.singleOrNull()

/** The latest entry from the source the user calls [name]. */
private fun ChatData.lastUnder(name: String, isDonation: Boolean): History? {
    val sameKind = stored.filter { it.isDonation == isDonation }
    val names = sameKind.map { it.name.trim() }.distinct()
    val known = knownNameFor(name, isDonation, names, aliases)?.let(::nameKey) ?: return null
    return sameKind.filter { nameKey(it.name) == known }.maxByOrNull { it.timeStamp }
}

private fun ChatData.toReview(entry: ExtractedEntry, isTaxOnly: Boolean) = ReviewEntry(
    entry = entry,
    // The user's own words, so correcting the name isn't a rename to remember.
    documentName = null,
    loggedAs = findLogged(entry, stored.filter { it.isDonation == entry.isDonation }, now),
    isTaxOnly = isTaxOnly
)

private fun ChatData.addingUsual(action: RecordAction.AddUsual): QueryAnswer? {
    val asked = action.name?.let { name ->
        listOf(true, false).mapNotNull { lastUnder(name, it) }.map { nameKey(it.name) }
            .ifEmpty { return null }
    }
    // One logged earlier than that wouldn't count as this month's, and would be expected again.
    val [expected, ahead] = expectedEntries(
        stored,
        dismissedPredictions,
        now,
        listOf(YearMonth.from(now))
    ).filter {
        (asked == null || nameKey(it.name) in asked) && when (action.of) {
            QuerySubject.Income -> !it.isDonation
            QuerySubject.Donations -> it.isDonation
            else -> true
        }
    }.partition { it.daysUntil(now.toLocalDate()) <= EARLY_LOG_DAYS }
    if (expected.isEmpty()) {
        return QueryAnswer.Unchanged(
            if (ahead.isEmpty()) UnchangedReason.UsualLogged else UnchangedReason.UsualAhead
        )
    }
    return QueryAnswer.Changes(proposal(adds = expected.map { toReview(it) }))
}

/** One the user says they gave today. */
internal fun ChatData.toReview(usual: Prefill): ReviewEntry = toReview(
    ExtractedEntry(
        isDonation = usual.isDonation,
        name = usual.name,
        amount = usual.amount ?: 0.0,
        currency = usual.currency ?: currency,
        date = now.toLocalDate(),
        taxCredit = usual.taxCredit
    ),
    usual.isTaxOnly
)

/** One the user says already happened, so it can't be dated later than today. */
internal fun ChatData.toReview(expected: Prediction): ReviewEntry = toReview(
    ExtractedEntry(
        isDonation = expected.isDonation,
        name = expected.name,
        amount = expected.amount,
        currency = expected.currency,
        date = minOf(expected.expectedDate, now.toLocalDate()),
        taxCredit = expected.taxCredit
    ),
    expected.isTaxOnly
)
