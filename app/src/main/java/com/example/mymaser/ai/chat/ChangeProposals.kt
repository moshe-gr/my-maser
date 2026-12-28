package com.example.mymaser.ai.chat

import com.example.mymaser.ai.chat.ChatTools.COMPARE
import com.example.mymaser.ai.chat.ChatTools.FIND
import com.example.mymaser.ai.chat.DocumentComparison.comparison
import com.example.mymaser.ai.chat.DocumentComparison.documentIn
import com.example.mymaser.ai.chat.DocumentComparison.readingWarning
import com.example.mymaser.ai.chat.ToolSpecs.ACTIONS
import com.example.mymaser.ai.chat.ToolSpecs.ADD
import com.example.mymaser.ai.chat.ToolSpecs.CATEGORY_MASER
import com.example.mymaser.ai.chat.ToolSpecs.CATEGORY_TAX_ONLY
import com.example.mymaser.ai.chat.ToolSpecs.CHANGES
import com.example.mymaser.ai.chat.ToolSpecs.COUNTS_FOR_CREDIT
import com.example.mymaser.ai.chat.ToolSpecs.DELETE
import com.example.mymaser.ai.chat.ToolSpecs.DOCUMENT
import com.example.mymaser.ai.chat.ToolSpecs.DOCUMENT_FIXES
import com.example.mymaser.ai.chat.ToolSpecs.DONATION_TYPE
import com.example.mymaser.ai.chat.ToolSpecs.DONATION_TYPES
import com.example.mymaser.ai.chat.ToolSpecs.FIXES
import com.example.mymaser.ai.chat.ToolSpecs.FIX_ADD
import com.example.mymaser.ai.chat.ToolSpecs.FIX_AMOUNTS
import com.example.mymaser.ai.chat.ToolSpecs.FIX_CREDIT
import com.example.mymaser.ai.chat.ToolSpecs.FIX_DATES
import com.example.mymaser.ai.chat.ToolSpecs.FIX_NAMES
import com.example.mymaser.ai.chat.ToolSpecs.FIX_RECEIPTS
import com.example.mymaser.ai.chat.ToolSpecs.FOLLOW_UP
import com.example.mymaser.ai.chat.ToolSpecs.FOLLOW_UP_MISSING
import com.example.mymaser.ai.chat.ToolSpecs.FOLLOW_UP_NOTE
import com.example.mymaser.ai.chat.ToolSpecs.KINDS
import com.example.mymaser.ai.chat.ToolSpecs.KIND_DONATION
import com.example.mymaser.ai.chat.ToolSpecs.MAX_ROWS
import com.example.mymaser.ai.chat.ToolSpecs.NAME_IN_DOCUMENT
import com.example.mymaser.ai.chat.ToolSpecs.NOTE
import com.example.mymaser.ai.chat.ToolSpecs.RECEIPT_NUMBER
import com.example.mymaser.ai.chat.ToolSpecs.REMEMBER_NAME
import com.example.mymaser.ai.chat.ToolSpecs.STATED_TOTAL
import com.example.mymaser.ai.chat.ToolSpecs.YES
import com.example.mymaser.ai.chat.ToolSpecs.YES_NO
import com.example.mymaser.ai.query.ChatData
import com.example.mymaser.ai.reading.ExtractedEntry
import com.example.mymaser.ai.reading.receiptNumber
import com.example.mymaser.ai.review.ChatProposal
import com.example.mymaser.ai.review.EntryPatch
import com.example.mymaser.ai.review.NameLink
import com.example.mymaser.ai.review.ReviewEntry
import com.example.mymaser.ai.review.aliasKey
import com.example.mymaser.ai.review.findLogged
import com.example.mymaser.ai.review.knownNameFor
import com.example.mymaser.ai.review.patched
import com.example.mymaser.ai.review.sameSource
import com.example.mymaser.core.usableAmount
import com.example.mymaser.document.normalizeCurrency
import com.example.mymaser.document.parseDate
import com.example.mymaser.history.History
import com.example.mymaser.history.localDate
import com.example.mymaser.history.nameKey
import java.time.LocalDate
import kotlinx.serialization.json.JsonElement

/** More than this is likelier a mistake than something to go over in one review. */
private const val MAX_CHANGES = 300

private const val FUTURE_DATE = "it's dated after today"
private const val NO_INCOME_RECEIPT = "only a donation has a receipt number"

private const val PROPOSED_NOTE =
    "Nothing is saved yet: the user reviews these under your answer, and only what they " +
        "confirm there is saved. Say briefly what's waiting for review; never say it was done."

/** Prepares changes to the records for the user to review. */
internal object ChangeProposals {
    fun prepareChanges(
        args: Map<String, JsonElement>,
        data: ChatData,
        read: DocumentReads,
        files: Int
    ): Pair<Map<String, Any?>, ChatProposal?> {
        val fixes = args.choices(FIXES, DOCUMENT_FIXES)
        val single = args.items(CHANGES)
        require(fixes.isNotEmpty() || single.isNotEmpty()) { "pass $FIXES, $CHANGES or both" }
        val draft = ProposalDraft(data)
        var warning: String? = null
        var waiting = 0
        if (fixes.isNotEmpty()) {
            val document = args.documentIn(read, files)
            requireNotNull(document) {
                "call $COMPARE for this document first" +
                    if (read.isEmpty()) "" else ", or pass the exact $DOCUMENT it was compared by"
            }
            val comparison = comparison(document, data)
            warning = readingWarning(comparison.given, document.number(STATED_TOTAL))
            waiting = comparison.compared.waiting
            draft.fix(
                comparison,
                fixes,
                args.choice(DONATION_TYPE, DONATION_TYPES),
                args.text(FOLLOW_UP_NOTE)
            )
        }
        single.forEach { change ->
            try {
                draft.change(change)
            } catch (e: IllegalArgumentException) {
                draft.refuse(change.text("name"), change.text("amount"), e.message)
            }
        }
        val proposal = draft.build()
        require(proposal.size <= MAX_CHANGES) {
            "${proposal.size} changes are too many to review at once, propose at most $MAX_CHANGES"
        }
        val result = buildMap {
            put("waiting_for_review", proposal.size)
            put("add_count", proposal.adds.size)
            val toMaser = proposal.adds.filter { it.entry.isDonation && !it.isTaxOnly }
            put("added_donations_counting_toward_maser_count", toMaser.size)
            put(
                "added_donations_counting_toward_maser_totals",
                toMaser.groupBy { it.entry.currency }
                    .mapValues { [_, adds] -> round(adds.sumOf { it.entry.amount }) }
            )
            put("possibly_already_logged_count", proposal.adds.count { it.loggedAs != null })
            put("edit_count", proposal.edits.size)
            put(
                "receipt_numbers_to_save_count",
                proposal.edits.values.count { !it.receipt.isNullOrEmpty() } +
                    proposal.adds.count { it.entry.receipt != null }
            )
            put(
                "marked_to_take_care_of_count",
                proposal.edits.values.count { it.followUp == true } +
                    proposal.adds.count { it.followUp }
            )
            put("delete_count", proposal.deletes.size)
            put("remember_name_count", proposal.links.size)
            put("not_proposed_count", draft.refused.size)
            put("not_proposed", draft.refused.take(MAX_ROWS))
            warning?.let { put("reading_warning", it) }
            putAll(waitingNote(waiting))
            put(
                "note",
                if (proposal.size > 0) PROPOSED_NOTE else "Nothing to change, so nothing to review."
            )
        }
        return result to proposal.takeIf { it.size > 0 }
    }
}

/** Gathers the changes of one proposal, all against the entries as stored. */
private class ProposalDraft(private val data: ChatData) {
    private class Added(val review: ReviewEntry, val reference: String?)

    /** The stored entries of one kind, looked through once however many are added. */
    private class Known(val entries: List<History>) {
        val names = entries.map { it.name.trim() }.distinct()
        val latest = entries.groupBy { nameKey(it.name) }
            .mapValues { [_, sameName] -> sameName.maxBy { it.timeStamp } }
    }

    private val known = mutableMapOf<Boolean, Known>()

    private val today = data.now.toLocalDate()
    private val adds = mutableListOf<Added>()
    private val edits = mutableMapOf<Int, EntryPatch>()
    private val deletes = mutableSetOf<Int>()
    private val links = mutableListOf<NameLink>()
    val refused = mutableListOf<Map<String, Any?>>()

    fun refuse(name: String?, amount: Any?, reason: String?) {
        refused += mapOf("name" to name, "amount" to amount, "reason" to reason)
    }

    fun fix(
        comparison: Comparison,
        fixes: List<String>,
        donationType: String?,
        followUpNote: String?
    ) = with(comparison.result) {
        val isDonation = comparison.set != RecordSet.Income
        val split = comparison.splitMoney(data)

        fun splitOf(item: DocumentItem) =
            split[item]?.takeUnless { canSplit(it, comparison, fixes) }

        if (FIX_ADD in fixes) addMissing(comparison, split, ::splitOf, donationType)
        if (FIX_CREDIT in fixes) {
            notMarkedTaxCredit.forEach { edit(it, EntryPatch(taxCredit = true)) }
        }
        if (FIX_DATES in fixes) {
            // Paired by receipt number, one can differ in more than what it's listed under.
            (dateDiffers + amountDiffers + notMarkedTaxCredit)
                .filter { datesDiffer(it, data.now.zone) }
                .forEach { fixDate(it, splitOf(it.item)) }
        }
        if (FIX_AMOUNTS in fixes) {
            (amountDiffers + notMarkedTaxCredit.filter { it.amountsDiffer })
                .forEach { fixAmount(it, splitOf(it.item), comparison.compared.currency) }
        }
        if (FIX_NAMES in fixes) link(nameDiffers + notMarkedTaxCredit, isDonation)
        if (FIX_RECEIPTS in fixes) {
            if (comparison.hasReceiptNumbers) {
                saveReceipts(pairs)
            } else {
                // Not an error, which would drop the other fixes asked for with it.
                refuse(null, null, "only a tax report or receipts have receipt numbers")
            }
        }
        if (FOLLOW_UP_MISSING in fixes) {
            require(from != null || to != null) {
                "$FOLLOW_UP_MISSING needs the period the document covers: call $COMPARE " +
                    "again with from and to"
            }
            onlyInRecords.forEach { followUp(it, followUpNote) }
        }
    }

    private fun addMissing(
        comparison: Comparison,
        split: Map<DocumentItem, SplitMoney>,
        splitOf: (DocumentItem) -> SplitMoney?,
        donationType: String?
    ) = with(comparison.result) {
        onlyInDocument.forEach { item ->
            // The user's name for it, also when only its amounts and dates gave it away.
            val group = byName.first { group -> group.items.any { it === item } }.name
            val logged = splitOf(item)
            val reason = when {
                mayBeWaiting(item, group, comparison) ->
                    "may already be logged: an entry under this name in another currency is " +
                        "still waiting for its exchange rate"

                comparison.isComplete -> logged?.reason()

                else -> null
            }
            if (reason != null) {
                refuse(item.name, round(item.amount), reason)
                return@forEach
            }
            add(
                entry = ExtractedEntry(
                    isDonation = comparison.set != RecordSet.Income,
                    name = group,
                    amount = item.amount,
                    currency = item.currency ?: comparison.compared.currency,
                    date = item.date,
                    taxCredit = comparison.set == RecordSet.TaxCredit,
                    receipt = item.reference?.takeIf { comparison.hasReceiptNumbers }
                ),
                documentName = item.name,
                donationType = donationType
                    ?: CATEGORY_MASER.takeIf { comparison.set == RecordSet.MaserDonations },
                reference = item.reference,
                // Compared one to one already, so one like it is another donation.
                checkLogged = false,
                // Separate receipts don't say what else was given, so the user decides.
                maybeLoggedAs = logged?.records?.last(),
                // Only when it's being split, or it was refused or left to the user above.
                splitOf = split[item]?.takeIf { logged == null }?.records?.single()?.id,
                estimatedDate = to?.takeIf { it.isBefore(today) } ?: today
            )
        }
        otherCurrency.forEach {
            refuse(
                it.name,
                round(it.amount),
                "it's in ${it.currency}, so it wasn't compared; if it isn't logged, add it " +
                    "with $CHANGES"
            )
        }
        outsidePeriod.forEach {
            refuse(
                it.name,
                round(it.amount),
                "it's dated ${it.date}, outside the period compared"
            )
        }
        comparison.unusable.forEach {
            refuse(it["name"] as? String, it["amount"], it["reason"] as? String)
        }
    }

    /** Whether [item] may be one of the entries left out until their exchange rates arrive. */
    private fun mayBeWaiting(item: DocumentItem, name: String, comparison: Comparison): Boolean {
        if (comparison.compared.waiting == 0) return false
        val isDonation = comparison.set != RecordSet.Income
        val compared = comparison.compared.entries.map { it.id }.toSet()
        return data.stored.any { entry ->
            entry.isDonation == isDonation && entry.id !in compared &&
                entry.isWithin(MATCH_DAYS, item.date) &&
                listOf(item.name, name).any {
                    sameSource(it, entry.name, isDonation, data.aliases)
                }
        }
    }

    private fun History.isWithin(days: Long, date: LocalDate?): Boolean {
        val day = localDate(data.now.zone)
        return date == null || day in date.minusDays(days)..date.plusDays(days)
    }

    /**
     * Whether an entry logged for several items becomes one for each, which takes both lowering
     * it to its own item and adding the others.
     */
    private fun canSplit(split: SplitMoney, comparison: Comparison, fixes: List<String>): Boolean {
        val record = split.records.singleOrNull() ?: return false
        return FIX_ADD in fixes && FIX_AMOUNTS in fixes &&
            comparison.result.pairs.any { it.record.id == record.id } &&
            data.storedById[record.id]?.currency == comparison.compared.currency &&
            split.items.none {
                isAfterToday(it.date) || mayBeWaiting(it, record.name, comparison)
            }
    }

    private fun SplitMoney.reason(): String {
        val total = round(records.sumOf { it.amount })
        return if (records.size > 1) {
            "the app already has ${records.size} entries for this, $total together, so it " +
                "would count twice; if it's something else, use $CHANGES"
        } else {
            "the app already has one entry of $total for ${items.size} items of the " +
                "document, so it would count twice; to split it, edit that entry and add the " +
                "rest with $CHANGES"
        }
    }

    private fun fixDate(match: ItemMatch, split: SplitMoney?) {
        val reason = when {
            split != null -> split.reason()
            match.item.date == null -> "the document gives no date for it"
            else -> return edit(match, EntryPatch(date = match.item.date))
        }
        refuse(match.record.name, round(match.item.amount), reason)
    }

    private fun fixAmount(match: ItemMatch, split: SplitMoney?, currency: String) {
        val reason = when {
            split != null -> split.reason()

            data.storedById[match.record.id]?.currency != currency ->
                "logged in another currency than the document's"

            else -> return edit(match, EntryPatch(amount = match.item.amount))
        }
        refuse(match.record.name, round(match.item.amount), reason)
    }

    /** A number the user already has isn't replaced; they may have copied it from the receipt. */
    private fun saveReceipts(pairs: List<ItemMatch>) = pairs.forEach { match ->
        match.newReceipt?.let { edit(match, EntryPatch(receipt = it)) }
        if (match.receiptDiffers) {
            refuse(
                match.record.name,
                round(match.item.amount),
                "already has the receipt number ${match.record.receipt}, but the document " +
                    "says ${match.item.reference}"
            )
        }
    }

    /** Adds [note] to what the user already wrote on the entry, unless it's there. */
    private fun followUp(record: History, note: String?) {
        val new = note?.takeIf { it !in record.note }
        if (record.followUp && new == null) return
        edit(
            record.id,
            EntryPatch(
                note = new?.let { listOf(record.note, it).filter(String::isNotBlank) }
                    ?.joinToString("\n"),
                followUp = true
            )
        )
    }

    private fun edit(match: ItemMatch, patch: EntryPatch) {
        if (isAfterToday(patch.date)) {
            refuse(match.record.name, round(match.item.amount), FUTURE_DATE)
            return
        }
        edit(match.record.id, patch.copy(documentName = match.item.name))
    }

    private fun edit(id: Int, patch: EntryPatch) {
        edits[id] = edits[id]?.with(patch) ?: patch
    }

    /** One name of the user's for each of the document's: the one most of its items are under. */
    private fun link(matches: List<ItemMatch>, isDonation: Boolean) {
        matches.filterNot {
            sameSource(it.item.name, it.record.name, isDonation, data.aliases)
        }.groupBy { nameKey(it.item.name) }.values.forEach { alike ->
            val byRecord = alike.groupBy { nameKey(it.record.name) }.values
            val most = byRecord.maxOf { it.size }
            val chosen = byRecord.singleOrNull { it.size == most }?.first()
            if (chosen == null) {
                refuse(alike.first().item.name, null, "matches several names equally")
            } else {
                links += NameLink(
                    chosen.item.name.trim(),
                    chosen.record.name.trim(),
                    isDonation
                )
            }
        }
    }

    fun change(args: Map<String, JsonElement>) {
        val action = args.choice("action", ACTIONS)
        requireNotNull(action) { "action must be one of $ACTIONS" }
        val amount = args.number("amount")?.let {
            requireNotNull(usableAmount(it)) {
                "amount must be positive, and not too large or small to save"
            }
        }
        val date = args.text("date")?.let { inRange(parseDate(it) ?: date(it)) }
        require(!isAfterToday(date)) { FUTURE_DATE }
        val donationType = args.choice(DONATION_TYPE, DONATION_TYPES)
        val taxCredit = args.choice(COUNTS_FOR_CREDIT, YES_NO)?.let { it == YES }
        val receipt = receiptNumber(args.text(RECEIPT_NUMBER))
        val unreadable = args.text(RECEIPT_NUMBER)?.takeIf { receipt == null }
            ?.let { "$it isn't a readable receipt number, so it wasn't saved" }
        val note = args.text(NOTE)
        val followUp = args.choice(FOLLOW_UP, YES_NO)?.let { it == YES }
        val currency = args.text("currency")?.let {
            requireNotNull(normalizeCurrency(it)) { "the app doesn't support the currency $it" }
        }
        if (action == ADD) {
            val kind = args.choice("kind", KINDS)
            val name = args.text("name")
            requireNotNull(kind) { "an added entry needs a kind" }
            requireNotNull(name) { "an added entry needs a name" }
            requireNotNull(amount) { "an added entry needs an amount" }
            require(kind == KIND_DONATION || receipt == null) { NO_INCOME_RECEIPT }
            add(
                entry = ExtractedEntry(
                    isDonation = kind == KIND_DONATION,
                    name = name,
                    amount = amount,
                    currency = currency ?: data.currency,
                    date = date,
                    receipt = receipt
                ),
                // The user's own words, so correcting the name isn't a rename to remember.
                documentName = null,
                donationType = donationType,
                taxCredit = taxCredit,
                note = note.orEmpty(),
                followUp = followUp == true
            )
            unreadable?.let { refuse(name, round(amount), it) }
            return
        }
        if (action == REMEMBER_NAME) {
            rememberName(args)
            return
        }
        val stored = args.wholeNumber("id")?.let { data.storedById[it] }
        requireNotNull(stored) { "no entry has this id; get it from $FIND or $COMPARE" }
        if (action == DELETE) {
            deletes += stored.id
            return
        }
        require(currency == null || currency == stored.currency) {
            "the entry is in ${stored.currency}; its currency can't be changed"
        }
        require(stored.isDonation || (donationType == null && taxCredit == null)) {
            "an income can't be tax-only or count for the tax credit"
        }
        require(stored.isDonation || receipt == null) { NO_INCOME_RECEIPT }
        val patch = EntryPatch(
            name = args.text("name"),
            amount = amount,
            date = date,
            isTaxOnly = donationType?.let { it == CATEGORY_TAX_ONLY },
            taxCredit = taxCredit,
            receipt = receipt
                ?: "".takeIf { stored.isDonation && args.isBlank(RECEIPT_NUMBER) },
            note = note ?: "".takeIf { args.isBlank(NOTE) },
            followUp = followUp
        )
        // Over what's already suggested for it, which this may take back.
        val pending = edits[stored.id]
        val merged = pending?.with(patch) ?: patch

        fun after(change: EntryPatch?) = change?.let { stored.patched(it, data.now.zone) } ?: stored
        require(after(patch) != stored || after(merged) != after(pending)) {
            unreadable ?: "the entry is already so"
        }
        if (after(merged) == stored) edits -= stored.id else edits[stored.id] = merged
        unreadable?.let { refuse(stored.name, round(stored.amount), it) }
    }

    private fun rememberName(args: Map<String, JsonElement>) {
        val kind = args.choice("kind", KINDS)
        val name = args.text("name")
        val documentName = args.text(NAME_IN_DOCUMENT)
        requireNotNull(kind) { "remembering a name needs a kind" }
        require(name != null && documentName != null) {
            "remembering a name needs name and $NAME_IN_DOCUMENT"
        }
        val isDonation = kind == KIND_DONATION
        val own = data.stored.filter { it.isDonation == isDonation }
            .firstOrNull { nameKey(it.name) == nameKey(name) }?.name?.trim()
        requireNotNull(own) { "no $kind is logged under $name" }
        require(!sameSource(documentName, own, isDonation, data.aliases)) {
            "$documentName is already matched with $own"
        }
        links += NameLink(documentName, own, isDonation)
    }

    private fun add(
        entry: ExtractedEntry,
        documentName: String?,
        donationType: String?,
        taxCredit: Boolean? = null,
        note: String = "",
        followUp: Boolean = false,
        reference: String? = null,
        checkLogged: Boolean = true,
        maybeLoggedAs: History? = null,
        splitOf: Int? = null,
        /** For an entry without a date. */
        estimatedDate: LocalDate = today
    ) {
        if (isAfterToday(entry.date)) {
            refuse(documentName ?: entry.name, round(entry.amount), FUTURE_DATE)
            return
        }
        val sameKind = known.getOrPut(entry.isDonation) {
            Known(data.stored.filter { it.isDonation == entry.isDonation })
        }
        val name = knownNameFor(
            entry.name,
            entry.isDonation,
            sameKind.names,
            data.aliases
        ) ?: entry.name.trim()
        val last = sameKind.latest[nameKey(name)]
        val isTaxOnly = entry.isDonation &&
            (donationType?.let { it == CATEGORY_TAX_ONLY } ?: (last?.isTaxOnly == true))
        val resolved = entry.copy(
            name = name,
            date = entry.date ?: estimatedDate,
            dateEstimated = entry.date == null,
            taxCredit = entry.isDonation &&
                (taxCredit ?: (entry.taxCredit || isTaxOnly || last?.taxCredit == true))
        )
        adds += Added(
            ReviewEntry(
                entry = resolved,
                documentName = documentName,
                loggedAs = if (checkLogged) {
                    findLogged(resolved, sameKind.entries, data.now)
                } else {
                    maybeLoggedAs?.let { data.storedById[it.id] }
                },
                isTaxOnly = isTaxOnly,
                note = note,
                followUp = followUp,
                splitOf = splitOf
            ),
            reference ?: entry.receipt
        )
    }

    private fun isAfterToday(date: LocalDate?) = date != null && date.isAfter(today)

    fun build(): ChatProposal {
        val seen = mutableSetOf<List<Any?>>()
        return ChatProposal(
            adds = adds.map { added ->
                val identity = with(added.review.entry) {
                    listOf(isDonation, nameKey(name), amount, currency, date, added.reference)
                }
                // Each part of a split is money of its own, even when two are alike.
                val repeat = !seen.add(identity) && added.review.splitOf == null
                added.review.copy(repeat = repeat)
            },
            edits = edits.filterKeys { it !in deletes },
            deletes = deletes.toSet(),
            links = links.associateBy { aliasKey(it.isDonation, it.documentName) }
                .values.toList(),
            knownIds = data.storedById.keys.toSet()
        )
    }
}
