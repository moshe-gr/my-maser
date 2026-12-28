package com.example.mymaser.ai.review

import com.example.mymaser.ai.reading.documentTimeStamp
import com.example.mymaser.history.History
import com.example.mymaser.history.NewEntry
import com.example.mymaser.history.localDate
import com.example.mymaser.history.nameKey
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/** What to change on a stored entry; null leaves a field as it is, and an empty text clears it. */
data class EntryPatch(
    val name: String? = null,
    /** In the entry's own currency. */
    val amount: Double? = null,
    val date: LocalDate? = null,
    val isTaxOnly: Boolean? = null,
    val taxCredit: Boolean? = null,
    val receipt: String? = null,
    val note: String? = null,
    val followUp: Boolean? = null,
    /** The day to be reminded about the entry, which is then one to take care of. */
    val remindOn: LocalDate? = null,
    /** How a compared document names the entry, to show beside it. */
    val documentName: String? = null
) {
    /** Both together; where they disagree, [later] wins. */
    fun with(later: EntryPatch) = EntryPatch(
        name = later.name ?: name,
        amount = later.amount ?: amount,
        date = later.date ?: date,
        isTaxOnly = later.isTaxOnly ?: isTaxOnly,
        taxCredit = later.taxCredit ?: taxCredit,
        receipt = later.receipt ?: receipt,
        note = later.note ?: note,
        followUp = later.followUp ?: followUp,
        remindOn = later.remindOn ?: remindOn.takeIf { later.followUp != false },
        documentName = later.documentName ?: documentName
    )
}

/**
 * The entry with [patch] applied. As in the edit dialog, a donation that becomes tax-only counts for
 * the tax credit unless told otherwise, and income is never either. One that already was tax-only
 * keeps its mark, as the user may have turned it off.
 */
fun History.patched(patch: EntryPatch, zone: ZoneId): History {
    val isMarked = patch.followUp ?: (followUp || patch.remindOn != null)
    return copy(
        name = patch.name ?: name,
        amount = patch.amount ?: amount,
        timeStamp = patch.date?.takeIf { it != localDate(zone) }
            ?.let { documentTimeStamp(it, zone, timeStamp) } ?: timeStamp,
        isTaxOnly = isDonation && (patch.isTaxOnly ?: isTaxOnly),
        taxCredit = isDonation &&
            (patch.taxCredit ?: (taxCredit || (patch.isTaxOnly == true && !isTaxOnly))),
        receipt = patch.receipt?.takeIf { isDonation }?.trim() ?: receipt,
        note = patch.note?.trim() ?: note,
        followUp = isMarked,
        followUpOn = (patch.remindOn?.toEpochDay() ?: followUpOn).takeIf { isMarked }
    )
}

/** A document's name for a source that's the user's [name], to use for later documents too. */
data class NameLink(val documentName: String, val name: String, val isDonation: Boolean)

/** Changes the chat suggests. Nothing is saved until the user has reviewed them. */
data class ChatProposal(
    val adds: List<ReviewEntry> = emptyList(),
    /** By entry id. */
    val edits: Map<Int, EntryPatch> = emptyMap(),
    val deletes: Set<Int> = emptySet(),
    val links: List<NameLink> = emptyList(),
    /** The entries stored when this was suggested; [adds] were already checked against them. */
    val knownIds: Set<Int> = emptySet(),
    /** The user meant only some of these, so none are chosen to begin with. */
    val chooseFrom: Boolean = false
) {
    val size: Int get() = adds.size + edits.size + deletes.size + links.size
}

data class EntryChange(val before: History, val after: History, val documentName: String? = null)

/** A [ChatProposal] against what's stored now, for the review sheet. */
data class ChangeReview(
    val adds: List<ReviewEntry>,
    val edits: List<EntryChange>,
    val deletes: List<History>,
    val links: List<NameLink>,
    val chooseFrom: Boolean = false
) {
    val isEmpty: Boolean
        get() = adds.isEmpty() && edits.isEmpty() && deletes.isEmpty() && links.isEmpty()

    /** One receipt is for one donation, so only one of [edits] can be the one meant. */
    val pickOne: Boolean
        get() = chooseFrom && edits.any { it.after.receipt != it.before.receipt }
}

/** What the user chose to save from a [ChangeReview]. */
data class ChosenChanges(
    val adds: List<NewEntry> = emptyList(),
    val edits: List<EntryChange> = emptyList(),
    val deletes: List<History> = emptyList(),
    val links: List<NameLink> = emptyList(),
    /** Which of [ChangeReview.adds] each of [adds] is, as the user may have corrected it. */
    val addIndexes: List<Int> = emptyList(),
    /** The edited entry each of [adds] is split from, null for the others. */
    val addSplits: List<Int?> = emptyList()
) {
    val size: Int get() = adds.size + edits.size + deletes.size + links.size
}

/** What saving [ChosenChanges] did, to undo it exactly. */
data class AppliedChanges(
    val added: List<History>,
    val edits: List<EntryChange>,
    val deleted: List<History>,
    /** The names remembered, by [aliasKey], and what those keys held before. */
    val aliases: Map<String, String>,
    val previousAliases: Map<String, String>,
    /** How many name links were saved: none when the names couldn't be stored. */
    val links: Int = 0,
    /** The edited entry that each part added by a split came from, by its id. */
    val splits: Map<Int, Int> = emptyMap()
) {
    val size: Int get() = added.size + edits.size + deleted.size + links
}

/** The ids that [chosen]'s added entries were stored under, by their place in the proposal. */
fun savedAdds(chosen: ChosenChanges, applied: AppliedChanges): Map<Int, Int> =
    chosen.addIndexes.zip(applied.added) { index, entry -> index to entry.id }.toMap()

/** Which entry each of the [added] parts was split from, for [AppliedChanges.splits]. */
fun splitsOf(chosen: ChosenChanges, added: List<History>): Map<Int, Int> =
    chosen.addSplits.zip(added) { source, entry -> source?.let { entry.id to it } }
        .filterNotNull().toMap()

/**
 * The split entries to leave as they are when [applied] is undone, as a part of each was changed
 * since: undoing only the other parts would change how much was given.
 */
private fun splitsToKeep(applied: AppliedChanges, byId: Map<Int, History>): Set<Int> =
    applied.edits.filter { byId[it.after.id] != it.after }.map { it.after.id }.toSet() +
        applied.added.filter { byId[it.id] != it }.mapNotNull { applied.splits[it.id] }

/**
 * The edits to take back when [applied] is undone, given what's [stored] now: an entry the user
 * changed since is left alone, so that change isn't lost.
 */
fun editsToUndo(applied: AppliedChanges, stored: List<History>): List<History> {
    val byId = stored.associateBy { it.id }
    val kept = splitsToKeep(applied, byId)
    return applied.edits.filter { byId[it.after.id] == it.after && it.after.id !in kept }
        .map { it.before }
}

/** The added entries to delete when [applied] is undone: as with edits, only unchanged ones. */
fun addsToUndo(applied: AppliedChanges, stored: List<History>): List<History> {
    val byId = stored.associateBy { it.id }
    val kept = splitsToKeep(applied, byId)
    return applied.added.filter { byId[it.id] == it && applied.splits[it.id] !in kept }
}

/**
 * Checks [proposal] against what's stored by now, as it can be opened again after some of it was
 * saved or the entries were edited: changes already made and entries since deleted are left out, as
 * are the other donations a receipt could go on once one has it. An added entry is marked as logged. [savedAdds] are the stored ids of those already saved from it,
 * which the user may have corrected on the way, and [savedEdits] the entries whose change was saved.
 */
fun reviewChanges(
    proposal: ChatProposal,
    stored: List<History>,
    aliases: Map<String, String>,
    now: ZonedDateTime,
    savedAdds: Map<Int, Int> = emptyMap(),
    savedEdits: Set<Int> = emptySet()
): ChangeReview {
    val byId = stored.associateBy { it.id }
    val saved = savedAdds.values.toSet()
    val new = stored.filter { it.id !in proposal.knownIds && it.id !in saved }.toMutableList()
    // An entry may have had the receipt before, so having it now doesn't show it's the one chosen.
    val isGiven = proposal.chooseFrom && proposal.edits.any { [id, patch] ->
        val entry = byId[id]
        !patch.receipt.isNullOrBlank() && entry?.receipt == patch.receipt.trim() &&
            (id in savedEdits || entry.patched(patch, now.zone) == entry)
    }
    val edits = proposal.edits.mapNotNull { [id, patch] ->
        val before = byId[id]?.takeUnless { isGiven && patch.receipt != null }
            ?: return@mapNotNull null
        val after = before.patched(patch, now.zone)
        EntryChange(before, after, patch.documentName).takeIf { after != before }
    }.sortedByDescending { it.before.timeStamp }
    val resized = edits.filter { it.after.amount != it.before.amount }.map { it.before.id }.toSet()
    return ChangeReview(
        adds = proposal.adds.mapIndexed { index, add ->
            val logged = savedAdds[index]?.let { byId[it] }
                ?: add.loggedAs?.let { byId[it.id] }
                // One stored entry can't be two of the added ones.
                ?: findLogged(add.entry, new.filter { it.isDonation == add.entry.isDonation }, now)
                    ?.also { new.remove(it) }
            // Once either part is done, the other stands on its own.
            val splitOf = add.splitOf?.takeIf { logged == null && it in resized }
            add.copy(loggedAs = logged, splitOf = splitOf)
        },
        edits = edits,
        deletes = proposal.deletes.mapNotNull { byId[it] }.sortedByDescending { it.timeStamp },
        links = proposal.links.filter { link ->
            aliases[aliasKey(link.isDonation, link.documentName)]?.let(::nameKey) !=
                nameKey(link.name)
        },
        chooseFrom = proposal.chooseFrom
    )
}

/** The renames to remember from [chosen]; one confirmed on its own wins over an added entry's. */
fun aliasesFrom(chosen: ChosenChanges, existing: Map<String, String>): Map<String, String> =
    aliasesFrom(chosen.adds, existing) +
        chosen.links.associate { aliasKey(it.isDonation, it.documentName) to it.name }
