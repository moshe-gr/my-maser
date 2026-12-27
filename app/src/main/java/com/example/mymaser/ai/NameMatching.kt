package com.example.mymaser.ai

import com.example.mymaser.core.isSameAmount
import com.example.mymaser.history.History
import com.example.mymaser.history.NewEntry
import com.example.mymaser.history.Prefill
import com.example.mymaser.history.atDayClamped
import com.example.mymaser.history.circularDayDistance
import com.example.mymaser.history.detectRecurrences
import com.example.mymaser.history.localDate
import com.example.mymaser.history.nameKey
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/**
 * An imported entry as the review shows it. [entry] carries the name to save, the user's own when
 * one matched; [documentName] is how the document wrote it, null when it's from the user's own words.
 */
data class ReviewEntry(
    val entry: ExtractedEntry,
    val documentName: String?,
    /** A stored entry this one most likely already is. */
    val loggedAs: History? = null,
    /** The same entry appears earlier in this review. */
    val repeat: Boolean = false,
    /** Start out as kept only for tax receipts. */
    val isTaxOnly: Boolean = false,
    val note: String = "",
    val followUp: Boolean = false,
    val remindOn: LocalDate? = null,
    /**
     * The stored entry that was logged for this one too. Its amount is lowered as this is added, so
     * only one of the two would change how much was given.
     */
    val splitOf: Int? = null,
    /** The user's names that sound like the document's, to ask about when none was found. */
    val suggestions: List<NameSuggestion> = emptyList(),
    /** Nothing says it really is income or a donation, so it starts out unchosen. */
    val isUnsure: Boolean = false,
    /** What it's made from, for whoever opened the review to know which ones were saved. */
    val sourceId: Long? = null
)

/** One of the user's names, with whether its donations count for the tax credit. */
data class NameSuggestion(val name: String, val taxCredit: Boolean)

private const val LOGGED_WINDOW_DAYS = 3
private const val RECEIPT_WINDOW_DAYS = 180
private const val PATTERN_DAY_TOLERANCE = 3
private const val PATTERN_RECENT_AMOUNTS = 3
private const val MIN_MATCHED_CHARS = 3

/** Legal-form words that say nothing about who the payer or organization is. */
private val NOISE_WORDS = setOf("ער", "בעמ", "ltd", "inc", "llc", "עמותת")

/** Key under which a rename the user made in the review is remembered, per kind. */
fun aliasKey(isDonation: Boolean, documentName: String): String =
    (if (isDonation) "d:" else "i:") + nameKey(documentName)

/**
 * Renames to remember from the entries a review saved. Keeping the document's own name is only
 * remembered over an [existing] rename, so an earlier rename can be undone.
 */
fun aliasesFrom(saved: List<NewEntry>, existing: Map<String, String>): Map<String, String> =
    saved.mapNotNull { entry ->
        val documentName = entry.documentName ?: return@mapNotNull null
        val key = aliasKey(entry.isDonation, documentName)
        val keptDocumentName = nameKey(documentName) == nameKey(entry.name)
        if (keptDocumentName && key !in existing) null else key to entry.name
    }.toMap()

/**
 * Prepares extracted entries for review: each gets the user's name for its source when one can be
 * found, an estimated date moves to that source's usual day, it's checked against what's already
 * stored, and repeats within [entries] are marked.
 */
fun prepareReview(
    entries: List<ExtractedEntry>,
    history: List<History>,
    aliases: Map<String, String>,
    now: ZonedDateTime
): List<ReviewEntry> {
    val seen = mutableSetOf<List<Any?>>()
    return entries.map { entry ->
        val sameKind = history.filter { it.isDonation == entry.isDonation }
        val name = resolveName(entry, sameKind, aliases, now)
        val lastTaxCredit = entry.isDonation && sameKind.lastTaxCredit(name)
        val date =
            if (entry.dateEstimated) usualDate(entry.date, name, sameKind, now) else entry.date
        val resolved =
            entry.copy(name = name, taxCredit = entry.taxCredit || lastTaxCredit, date = date)
        // The document's own date: a guess moved to the usual day mustn't make two receipts one.
        val identity =
            listOf(entry.isDonation, nameKey(name), entry.amount, entry.currency, entry.date)
        ReviewEntry(
            entry = resolved,
            documentName = entry.name,
            loggedAs = findLogged(resolved, sameKind, now),
            repeat = !seen.add(identity),
            suggestions = suggestionsFor(entry.name, name, sameKind)
        )
    }
}

/**
 * What a quick-add [entry] read by Gemini starts the form with: under the user's own name for it,
 * and with that source's tax credit, as in the review. Null when it belongs in the review: the form
 * saves entries as of now and without a receipt number.
 */
internal fun formPrefill(
    entry: ExtractedEntry,
    history: List<History>,
    aliases: Map<String, String>,
    now: ZonedDateTime
): Prefill? {
    val resolved = prepareReview(listOf(entry), history, aliases, now).single().entry
    val isToday = resolved.date == null || resolved.date == now.toLocalDate()
    if (!isToday || resolved.receipt != null) return null
    return Prefill(
        resolved.name,
        resolved.amount,
        resolved.currency,
        resolved.isDonation,
        taxCredit = resolved.taxCredit
    )
}

private fun List<History>.lastTaxCredit(name: String): Boolean =
    filter { nameKey(it.name) == nameKey(name) }.maxByOrNull { it.timeStamp }?.taxCredit == true

/** Names to ask about when [name] is only the document's own, and new to the user. */
private fun suggestionsFor(
    documentName: String,
    name: String,
    sameKind: List<History>
): List<NameSuggestion> {
    val key = nameKey(name)
    if (key != nameKey(documentName) || sameKind.any { nameKey(it.name) == key }) return emptyList()
    val names = sameKind.sortedByDescending { it.timeStamp }.map { it.name.trim() }
        .distinctBy(::nameKey)
    return alikeNames(documentName, names).map { NameSuggestion(it, sameKind.lastTaxCredit(it)) }
}

/** The names the user gave to entries of one kind, most recently used first. */
internal fun List<History>.names(isDonation: Boolean): List<String> =
    sortedByDescending { it.timeStamp }.filter { it.isDonation == isDonation }
        .map { it.name.trim() }.distinct()

/**
 * The user's name for [entry]'s source, tried in order: a rename they made before, the same name,
 * one name containing the other, a monthly entry with this amount around this day, then a name
 * that sounds the same in the other alphabet. Falls back to the document's name.
 */
internal fun resolveName(
    entry: ExtractedEntry,
    sameKind: List<History>,
    aliases: Map<String, String>,
    now: ZonedDateTime
): String {
    val names = sameKind.map { it.name.trim() }.distinct()
    knownNameFor(entry.name, entry.isDonation, names, aliases)?.let { return it }
    byPattern(entry, sameKind, now)?.let { return it }
    entry.knownName?.let(::nameKey)?.let { pick -> names.firstOrNull { nameKey(it) == pick } }
        ?.let { return it }
    return sameSound(entry.name, names) ?: entry.name.trim()
}

/** The user's name for [documentName] going by the name alone; null when none of [names] fits. */
internal fun knownNameFor(
    documentName: String,
    isDonation: Boolean,
    names: List<String>,
    aliases: Map<String, String>
): String? {
    val key = nameKey(documentName)
    return aliases[aliasKey(isDonation, documentName)]
        ?: names.firstOrNull { nameKey(it) == key }
        ?: byContainment(documentName, names)
}

/**
 * Whether [documentName] and [recordName] are the same payer or organisation: the same name, a
 * rename the user made before, or one name's words all appearing in the other.
 */
internal fun sameSource(
    documentName: String,
    recordName: String,
    isDonation: Boolean,
    aliases: Map<String, String>
): Boolean {
    val key = nameKey(recordName)
    if (nameKey(documentName) == key) return true
    if (aliases[aliasKey(isDonation, documentName)]?.let(::nameKey) == key) return true
    return byContainment(documentName, listOf(recordName)) != null
}

/** The known name whose words all appear in [name] or the other way round; null when unclear. */
internal fun byContainment(name: String, names: List<String>): String? {
    val words = name.words()
    if (words.isEmpty()) return null
    val matches = names.mapNotNull { known ->
        val knownWords = known.words()
        if (knownWords.isEmpty()) return@mapNotNull null
        val shared = when {
            words.containsAll(knownWords) -> knownWords
            knownWords.containsAll(words) -> words
            else -> return@mapNotNull null
        }
        if (shared.sumOf { it.length } < MIN_MATCHED_CHARS) null else known to shared.size
    }
    val best = matches.maxOfOrNull { it.second } ?: return null
    return matches.filter { it.second == best }.map { it.first }.singleOrNull()
}

/** The one recurring source that recently had exactly this amount, due around the entry's day. */
private fun byPattern(entry: ExtractedEntry, sameKind: List<History>, now: ZonedDateTime): String? {
    val day = entry.date?.dayOfMonth ?: return null
    return sameKind.groupBy { it.name.trim() }.filter { [_, list] ->
        val recent = list.filter { it.currency == entry.currency }
            .sortedByDescending { it.timeStamp }
            .take(PATTERN_RECENT_AMOUNTS)
        recent.any { isSameAmount(it.amount, entry.amount) } && detectRecurrences(list, now).any {
            circularDayDistance(it.typicalDay, day) <= PATTERN_DAY_TOLERANCE
        }
    }.keys.singleOrNull()
}

/**
 * For a date not printed on the document but guessed ([estimate]), the day [name] usually comes
 * nearest to the guess, when its past entries show a monthly day; otherwise the guess. Never after
 * today.
 */
internal fun usualDate(
    estimate: LocalDate?,
    name: String,
    sameKind: List<History>,
    now: ZonedDateTime
): LocalDate? {
    estimate ?: return null
    val key = nameKey(name)
    val days =
        detectRecurrences(sameKind.filter { nameKey(it.name) == key }, now).map { it.typicalDay }
    val month = YearMonth.from(estimate)
    val nearest = days.flatMap { day -> (-1L..1L).map { month.plusMonths(it).atDayClamped(day) } }
        .minByOrNull { abs(ChronoUnit.DAYS.between(estimate, it)) }
        ?: return estimate
    return minOf(nearest, now.toLocalDate())
}

internal fun findLogged(
    entry: ExtractedEntry,
    sameKind: List<History>,
    now: ZonedDateTime
): History? {
    val date = entry.date ?: return null
    val key = nameKey(entry.name)
    // A tax report rounds amounts, so the receipt's number says more than its amount.
    val receipt = entry.receipt?.let(::receiptKey)
    sameKind.firstOrNull { record ->
        receipt != null && receiptKey(record.receipt) == receipt &&
            nameKey(record.name) == key && record.currency == entry.currency &&
            abs(record.amount - entry.amount) < 1 &&
            // Some start their receipts from 1 again every year.
            abs(ChronoUnit.DAYS.between(record.localDate(now.zone), date)) <= RECEIPT_WINDOW_DAYS
    }?.let { return it }
    return sameKind
        .filter {
            nameKey(it.name) == key && it.currency == entry.currency &&
                isSameAmount(it.amount, entry.amount)
        }
        .map { it to abs(ChronoUnit.DAYS.between(it.localDate(now.zone), date)) }
        .filter { it.second <= LOGGED_WINDOW_DAYS }
        .minByOrNull { it.second }
        ?.first
}

/**
 * [text] when it can be a receipt number. A locked PDF's long numbers are sent as •••, which the
 * model may copy.
 */
internal fun receiptNumber(text: String?): String? =
    text?.takeIf { '•' !in it && receiptKey(it).isNotEmpty() }

/** The same for one receipt number written with or without separators or leading zeros. */
internal fun receiptKey(receipt: String): String =
    receipt.lowercase().replace(PUNCTUATION, "").trimStart('0')

private val QUOTES = Regex("[\"'`״׳]")
private val PUNCTUATION = Regex("[^\\p{L}\\p{N}]+")

/** [nameKey] without quote marks, for searching: ״ and " are typed for the same name. */
internal fun searchKey(name: String): String = nameKey(name).replace(QUOTES, "")

/** The same for spellings that differ only in punctuation, word order or legal-form words. */
internal fun spellingKey(name: String): String =
    name.words().ifEmpty { setOf(searchKey(name)) }.sorted().joinToString(" ")

/** Lower-case words without punctuation or legal-form words; ע"ר and בע"מ become one word. */
private fun String.words(): Set<String> =
    lowercase().replace(QUOTES, "").split(PUNCTUATION).filter {
        it.isNotEmpty() && it !in NOISE_WORDS
    }.toSet()
