package com.example.mymaser.mailbox

import com.example.mymaser.document.BotDocumentType
import java.time.LocalDate
import java.time.format.DateTimeParseException
import org.json.JSONArray
import org.json.JSONObject

/** What the mailbox takes, in letters. */
const val MAX_REQUEST_NAME = 100

/** How Muse says that it's finished with a request. */
enum class RequestOutcome(val key: String) {
    Done("done"),
    OnlySome("only-some"),
    NotFound("not-found"),
    NoAccess("no-access")
}

/** What the user asks Muse for: only this is sent, and never what the app knows. */
data class MuseQuestion(
    val types: Set<BotDocumentType>,
    val from: LocalDate? = null,
    val to: LocalDate? = null,
    /** Of a bank, an employer or another payer. */
    val name: String = "",
    /** The original file rather than what it says. */
    val isForFile: Boolean = false
) {
    val canBeSent: Boolean
        get() = types.isNotEmpty() && name.trim().length <= MAX_REQUEST_NAME &&
            (from == null || to == null || from <= to)

    internal fun toJson(): JSONObject {
        val json = JSONObject()
            .put("types", JSONArray(BotDocumentType.entries.filter { it in types }.map { it.key }))
            .put("isForFile", isForFile)
        from?.let { json.put("from", it.toString()) }
        to?.let { json.put("to", it.toString()) }
        name.trim().takeIf { it.isNotEmpty() }?.let { json.put("name", it) }
        return json
    }
}

/** A question in the mailbox, and what came of it so far. */
data class MuseRequest(
    val id: String,
    val question: MuseQuestion,
    val at: Long,
    /** How many documents and files came for it. */
    val received: Int = 0,
    /** Null while Muse may still send more. */
    val outcome: RequestOutcome? = null
)

/** Null unless it's one this app could have made. */
internal fun JSONObject.toRequest(): MuseRequest? {
    fun day(name: String): LocalDate? = try {
        if (isNull(name)) null else LocalDate.parse(getString(name))
    } catch (_: DateTimeParseException) {
        null
    }
    val asked = optJSONArray("types") ?: return null
    val keys = List(asked.length()) { asked.optString(it) }
    val question = MuseQuestion(
        types = BotDocumentType.entries.filter { it.key in keys }.toSet(),
        from = day("from"),
        to = day("to"),
        name = if (isNull("name")) "" else optString("name").take(MAX_REQUEST_NAME),
        isForFile = optBoolean("isForFile")
    )
    return MuseRequest(
        id = idOrNull("id") ?: return null,
        question = question.takeIf { it.types.isNotEmpty() } ?: return null,
        at = optLong("at"),
        received = maxOf(optInt("received"), 0),
        outcome = RequestOutcome.entries.firstOrNull { it.key == optString("outcome") }
    )
}
