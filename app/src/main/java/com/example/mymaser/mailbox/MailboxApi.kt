package com.example.mymaser.mailbox

import com.example.mymaser.core.readAtMost
import com.example.mymaser.document.depthOf
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URISyntaxException
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

private const val TIMEOUT_MS = 20_000
private const val MAX_ANSWER_BYTES = 256 * 1024
private const val MAX_ERROR_BYTES = 1024

/** A request's types are the deepest, in 4. */
private const val MAX_ANSWER_DEPTH = 8
private const val MAX_ADDRESS = 200

/** The mailbox answered, but not with what was asked. [code] is its own word for why, if it's one. */
class MailboxRefusal(val status: Int, val code: String?) :
    IOException("The mailbox answered $status")

/**
 * The mailbox's address out of what the user typed or pasted, which may be the address of one of its
 * pages. Null when it isn't one that a mailbox can have: only encrypted ones are.
 */
fun mailboxAddress(typed: String): String? {
    val text = typed.trim()
    if (text.length > MAX_ADDRESS) return null
    val uri = try {
        URI(if ("://" in text) text else "https://$text")
    } catch (_: URISyntaxException) {
        return null
    }
    val host = uri.host?.lowercase() ?: return null
    val isRight = uri.scheme.equals("https", ignoreCase = true) && uri.userInfo == null &&
        uri.port == -1 && HOST.matches(host)
    return "https://$host".takeIf { isRight }
}

/** A name with a dot and letters at its end, so neither this phone nor a bare number. */
private val HOST = Regex("(?:[a-z0-9](?:[a-z0-9-]*[a-z0-9])?\\.)+[a-z][a-z0-9-]*[a-z0-9]")

/** What the app asks of the mailbox. A refusal, or no answer, is thrown as an [IOException]. */
internal interface MailboxCalls {
    /** Makes the mailbox this phone's, for the setup code in [connection]. */
    suspend fun claim(connection: Connection, museKey: String)

    suspend fun replaceMuseKey(museKey: String)

    /** What waits, and what became of the app's requests. What isn't right in it is left out. */
    suspend fun waiting(): Waiting

    suspend fun download(item: WaitingItem): ByteArray

    suspend fun delete(id: String)

    /** Asking again with the same [id] doesn't ask twice. */
    suspend fun ask(id: String, question: MuseQuestion)

    suspend fun cancel(id: String)

    /** Deletes all that's in the mailbox, and it's nobody's afterwards. */
    suspend fun disconnect()
}

/** The app's side of the mailbox, over plain HTTPS as for exchange rates. See mailbox/README.md. */
internal class MailboxApi(private val address: String, private val appKey: String) : MailboxCalls {

    override suspend fun claim(connection: Connection, museKey: String) {
        val body = JSONObject()
            .put("setupCode", connection.setupCode)
            .put("publicKey", connection.keys.publicKey.toBase64())
            .put("appKeyHash", hashOf(connection.appKey))
            .put("museKeyHash", hashOf(museKey))
        // Until it's known whose address it is, it isn't shown the key.
        val answer = call("POST", "claim", body, hasKey = false)
        if (!isClaimed(answer)) throw MailboxRefusal(HttpURLConnection.HTTP_OK, code = null)
    }

    override suspend fun replaceMuseKey(museKey: String) {
        call("PUT", "muse-key", JSONObject().put("museKeyHash", hashOf(museKey)))
    }

    override suspend fun waiting(): Waiting {
        val answer = call("GET", "waiting")
        return waitingIn(answer) ?: throw MailboxRefusal(HttpURLConnection.HTTP_OK, code = null)
    }

    override suspend fun download(item: WaitingItem): ByteArray =
        call("GET", "items/${item.id}", limit = item.bytes, expected = item.bytes)

    override suspend fun delete(id: String) {
        call("DELETE", "items/$id")
    }

    override suspend fun ask(id: String, question: MuseQuestion) {
        call("PUT", "requests/$id", question.toJson())
    }

    override suspend fun cancel(id: String) {
        call("DELETE", "requests/$id")
    }

    override suspend fun disconnect() {
        call("DELETE", "claim")
    }

    private suspend fun call(
        method: String,
        path: String,
        body: JSONObject? = null,
        limit: Int = MAX_ANSWER_BYTES,
        expected: Int = 0,
        hasKey: Boolean = true
    ): ByteArray = withContext(Dispatchers.IO) {
        val connection = URL("$address/app/$path").openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            // The key would go along to wherever it leads.
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            if (hasKey) connection.setRequestProperty("Authorization", "Bearer $appKey")
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body.toString().encodeToByteArray()) }
            }
            val status = connection.responseCode
            if (status != HttpURLConnection.HTTP_OK) {
                val error = connection.errorStream?.use { readAtMost(it, MAX_ERROR_BYTES) }
                throw MailboxRefusal(status, error?.let(::errorCode))
            }
            connection.inputStream.use { readAtMost(it, limit, expected) }
                ?: throw MailboxRefusal(status, "too-big")
        } finally {
            connection.disconnect()
        }
    }
}

internal class Waiting(val items: List<WaitingItem>, val requests: List<MuseRequest>)

/** Whether it's a mailbox that answered the claim: many servers say yes to anything. */
private fun isClaimed(answer: ByteArray): Boolean =
    jsonIn(answer)?.optString("claimed") == "my-maser"

/**
 * An answer that's strictly JSON and no deeper than the mailbox's are, or null. The phone's own
 * reader takes other things too, and one that's too deep would end the app rather than fail.
 */
private fun jsonIn(answer: ByteArray): JSONObject? {
    val text = answer.decodeToString()
    if (depthOf(text) > MAX_ANSWER_DEPTH) return null
    return try {
        Json.parseToJsonElement(text)
        JSONObject(text)
    } catch (_: SerializationException) {
        null
    } catch (_: JSONException) {
        null
    }
}

/** Null when it isn't the mailbox's answer. */
internal fun waitingIn(answer: ByteArray): Waiting? = try {
    val root = jsonIn(answer) ?: throw JSONException("Not an answer")

    fun JSONArray.objects() = List(length()) { optJSONObject(it) }.filterNotNull()
    Waiting(
        root.getJSONArray("items").objects().mapNotNull { it.toWaitingItem() },
        root.getJSONArray("requests").objects().mapNotNull { it.toRequest() }
    )
} catch (_: JSONException) {
    null
}

private val ERROR_CODE = Regex("[a-z-]{1,40}")

/** Nothing but a code of the mailbox's own: another server could answer with anything. */
internal fun errorCode(answer: ByteArray): String? =
    jsonIn(answer)?.optString("error")?.takeIf { ERROR_CODE.matches(it) }
