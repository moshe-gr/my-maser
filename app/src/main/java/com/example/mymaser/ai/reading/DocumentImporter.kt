package com.example.mymaser.ai.reading

import com.example.mymaser.ai.gemini.AiError
import com.example.mymaser.ai.gemini.AiInput
import com.example.mymaser.ai.gemini.AiResult
import com.example.mymaser.document.PdfCell
import com.example.mymaser.preferences.MaserBasis
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Reads documents into entries for the user to review; nothing is saved here. Only the documents
 * are sent: which of the user's names each entry is, the phone finds out, see `prepareReview`.
 */
class DocumentImporter(private val client: AiClient, private val isEnabled: suspend () -> Boolean) {

    /**
     * [sentOn] is the day the documents arrived, e.g. an email's, used for entries they leave
     * undated. [page] is the PDF among [inputs] when there's just one.
     */
    suspend fun read(
        inputs: List<AiInput>,
        basis: MaserBasis,
        fallbackCurrency: String,
        today: LocalDate = LocalDate.now(),
        sentOn: LocalDate? = null,
        page: List<PdfCell>? = null
    ): AiResult<List<ExtractedEntry>> {
        if (!isEnabled()) return AiResult.Error(AiError.Disabled)
        return when (val reply = client.extract(inputs)) {
            is AiResult.Error -> reply

            // Finding the entry's layout on the page takes a while.
            is AiResult.Success -> withContext(Dispatchers.Default) {
                parseExtraction(reply.value, basis, fallbackCurrency, today, sentOn, page)
            }
                ?.let { AiResult.Success(it) }
                ?: AiResult.Error(AiError.Failed)
        }
    }
}

/** A quick-add [note] with the day it was written, so the model can date "yesterday" or "December 1". */
internal fun noteForModel(note: String, today: LocalDate): String =
    "A note the user wrote today, $today. Set date only if the note itself mentions a day:\n$note"
