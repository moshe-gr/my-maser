package com.example.mymaser.ai

import com.example.mymaser.history.History
import com.example.mymaser.settings.MaserBasis
import java.time.LocalDate

/** The user's existing names, offered to the model so it can say which one a document is from. */
data class KnownNames(val incomes: List<String>, val donations: List<String>) {
    companion object {
        /** For a note the user typed, whose names are matched on the phone alone. */
        val NONE = KnownNames(emptyList(), emptyList())
    }
}

/** Each kind's names, most recently used first. */
fun knownNamesOf(history: List<History>): KnownNames {
    val recentFirst = history.sortedByDescending { it.timeStamp }

    fun names(isDonation: Boolean) =
        recentFirst.filter { it.isDonation == isDonation }.map { it.name.trim() }.distinct()
    return KnownNames(incomes = names(false), donations = names(true))
}

private const val MAX_KNOWN_NAMES = 60

/** Reads documents into entries for the user to review; nothing is saved here. */
class DocumentImporter(private val client: AiClient, private val isEnabled: suspend () -> Boolean) {

    /**
     * [sentOn] is the day the documents arrived, e.g. an email's, used for entries they leave
     * undated. [page] is the PDF among [inputs] when there's just one.
     */
    suspend fun read(
        inputs: List<AiInput>,
        basis: MaserBasis,
        fallbackCurrency: String,
        knownNames: KnownNames,
        today: LocalDate = LocalDate.now(),
        sentOn: LocalDate? = null,
        page: List<PdfCell>? = null
    ): AiResult<List<ExtractedEntry>> {
        if (!isEnabled()) return AiResult.Error(AiError.Disabled)
        val request = listOfNotNull(knownNamesHint(knownNames)?.let { AiInput.Text(it) }) + inputs
        return when (val reply = client.extract(request)) {
            is AiResult.Error -> reply

            is AiResult.Success -> parseExtraction(
                reply.value,
                basis,
                fallbackCurrency,
                today,
                sentOn,
                page
            )
                ?.let { AiResult.Success(it) }
                ?: AiResult.Error(AiError.Failed)
        }
    }
}

/** A quick-add [note] with the day it was written, so the model can date "yesterday" or "December 1". */
internal fun noteForModel(note: String, today: LocalDate): String =
    "A note the user wrote today, $today. Set date only if the note itself mentions a day:\n$note"

/** Names go in before the document, labeled so the model doesn't read them as its content. */
internal fun knownNamesHint(names: KnownNames): String? {
    val incomes = names.incomes.take(MAX_KNOWN_NAMES)
    val donations = names.donations.take(MAX_KNOWN_NAMES)
    if (incomes.isEmpty() && donations.isEmpty()) return null
    return buildString {
        appendLine("The user's existing names, for knownName only (not part of the document):")
        if (incomes.isNotEmpty()) appendLine("Income: ${incomes.joinToString(" | ")}")
        if (donations.isNotEmpty()) appendLine("Donations: ${donations.joinToString(" | ")}")
    }.trim()
}
