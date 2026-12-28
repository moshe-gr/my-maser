package com.example.mymaser.ai.chat

import com.example.mymaser.ai.query.ChatData
import com.example.mymaser.ai.review.ChatProposal
import java.time.DateTimeException
import java.time.LocalDate
import kotlinx.serialization.json.JsonElement

/** What was read from each compared document, by its name, for follow-up questions. */
typealias DocumentReads = Map<String, Map<String, JsonElement>>

/** What the chat can do with the records, by the names Gemini calls its tools. */
object ChatTools {
    const val TOTALS = "get_totals"
    const val GROUPED = "get_grouped_totals"
    const val FIND = "find_entries"
    const val COMPARE = "compare_document"
    const val PROPOSE = "propose_changes"
    const val BALANCE = "get_balance"
    const val MONTHLY = "get_monthly"
    const val RECURRING = "get_recurring"
    const val TAX_CREDIT = "get_tax_credit"
    const val SETTINGS = "get_settings"

    /**
     * The question as sent, with today's date, the language to answer in and its number of [files].
     * With [codes], the user's saved names are hidden in it and will be in the tools' results.
     */
    fun framedQuestion(
        question: String,
        today: LocalDate,
        files: Int = 0,
        codes: NameCodes? = null
    ): String {
        val language = if (question.any { it in '֐'..'׿' }) "Hebrew" else "English"
        val attached = if (files > 0) " Files attached to this question: $files." else ""
        val start = "Today is $today. Answer in $language.$attached"
        if (codes == null) return "$start\n\n$question"
        val hidden = codes.hide(question)
        val note =
            "Names are written as codes such as N1. Use the codes as they are, in calls and " +
                "in your answer, without mentioning that they're codes. ${codes.partsNote(hidden)}"
        return "$start ${note.trim()}\n\n$hidden"
    }

    /**
     * Markdown the model sometimes adds anyway, removed so it doesn't show as symbols. Each field
     * of a "date · name · amount" line is isolated, so a Hebrew name doesn't reorder an English
     * line's fields or the other way round.
     */
    fun cleanAnswer(text: String): String = text.lines().joinToString("\n") { line ->
        line.replace("**", "").replace("__", "")
            .replace(Regex("^\\s*#{1,6}\\s+"), "")
            .replace(Regex("^(\\s*)[*-]\\s+"), "$1• ")
            .isolateFields()
    }.trim()

    private const val FIELD_SEPARATOR = " · "

    private fun String.isolateFields(): String {
        if (FIELD_SEPARATOR !in this) return this
        val bullet = Regex("^\\s*• ").find(this)?.value.orEmpty()
        return removePrefix(bullet).split(FIELD_SEPARATOR)
            .joinToString(FIELD_SEPARATOR, prefix = bullet) { "\u2068$it\u2069" }
    }

    /** Runs [name] over [data]; unknown tools and bad arguments come back as an error field. */
    fun run(name: String, args: Map<String, JsonElement>, data: ChatData): Map<String, Any?> =
        guarded(::failed) {
            when (name) {
                TOTALS -> RecordTools.totals(args, data)
                GROUPED -> RecordTools.grouped(args, data)
                FIND -> RecordTools.find(args, data)
                COMPARE -> DocumentComparison.compare(args, data)
                BALANCE -> RecordTools.balance(data)
                MONTHLY -> RecordTools.monthly(args, data)
                RECURRING -> RecordTools.recurring(data)
                TAX_CREDIT -> RecordTools.taxCredit(args, data)
                SETTINGS -> RecordTools.settings(data)
                else -> failed("Unknown tool $name")
            }
        }

    /**
     * Prepares the changes [args] ask for, with what was [read] from the documents compared before.
     * The second part is null when there's nothing to review, e.g. when the arguments were wrong.
     */
    fun propose(
        args: Map<String, JsonElement>,
        data: ChatData,
        read: DocumentReads,
        files: Int
    ): Pair<Map<String, Any?>, ChatProposal?> = guarded({ failed(it) to null }) {
        ChangeProposals.prepareChanges(args, data, read, files)
    }

    private fun failed(reason: String?): Map<String, Any?> = mapOf("error" to reason)

    private inline fun <T> guarded(failed: (String?) -> T, block: () -> T): T = try {
        block()
    } catch (e: IllegalArgumentException) {
        failed(e.message)
    } catch (_: DateTimeException) {
        failed("A date is out of range")
    } catch (_: ArithmeticException) {
        failed("A date or number is out of range")
    }

    /** [args] completed with what was [read] before, see [DocumentComparison.withDocument]. */
    fun withDocument(
        args: Map<String, JsonElement>,
        read: DocumentReads,
        files: Int
    ): Map<String, JsonElement> = DocumentComparison.withDocument(args, read, files)

    /** [read] with the document just compared, see [DocumentComparison.remember]. */
    fun remember(args: Map<String, JsonElement>, read: DocumentReads): DocumentReads =
        DocumentComparison.remember(args, read)
}
