package com.example.mymaser.mailbox

import com.example.mymaser.core.readAtMost
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URISyntaxException
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

private const val TIMEOUT_MS = 20_000
private const val MAX_ANSWER_BYTES = 256 * 1024
private const val MAX_ERROR_BYTES = 1024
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

/** The app's side of the mailbox, over plain HTTPS as for exchange rates. See mailbox/README.md. */
internal class MailboxApi(private val address: String, private val appKey: String) {

    suspend fun claim(connection: Connection, museKey: String) {
        val body = JSONObject()
            .put("setupCode", connection.setupCode)
            .put("publicKey", connection.keys.publicKey.toBase64())
            .put("appKeyHash", hashOf(connection.appKey))
            .put("museKeyHash", hashOf(museKey))
        call("POST", "claim", body)
    }

    suspend fun replaceMuseKey(museKey: String) {
        call("PUT", "muse-key", JSONObject().put("museKeyHash", hashOf(museKey)))
    }

    /** What waits, and what became of the app's requests. What isn't right in it is left out. */
    suspend fun waiting(): Waiting {
        val answer = call("GET", "waiting")
        return waitingIn(answer) ?: throw MailboxRefusal(HttpURLConnection.HTTP_OK, code = null)
    }

    suspend fun download(item: WaitingItem): ByteArray =
        call("GET", "items/${item.id}", limit = item.bytes)

    suspend fun delete(id: String) {
        call("DELETE", "items/$id")
    }

    /** Asking again with the same [id] doesn't ask twice. */
    suspend fun ask(id: String, question: MuseQuestion) {
        call("PUT", "requests/$id", question.toJson())
    }

    suspend fun cancel(id: String) {
        call("DELETE", "requests/$id")
    }

    /** Deletes all that's in the mailbox, and it's nobody's afterwards. */
    suspend fun disconnect() {
        call("DELETE", "claim")
    }

    private suspend fun call(
        method: String,
        path: String,
        body: JSONObject? = null,
        limit: Int = MAX_ANSWER_BYTES
    ): ByteArray = withContext(Dispatchers.IO) {
        val connection = URL("$address/app/$path").openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            // The key would go along to wherever it leads.
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.setRequestProperty("Authorization", "Bearer $appKey")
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
            connection.inputStream.use { readAtMost(it, limit) }
                ?: throw MailboxRefusal(status, "too-big")
        } finally {
            connection.disconnect()
        }
    }
}

internal class Waiting(val items: List<WaitingItem>, val requests: List<MuseRequest>)

/** Null when it isn't the mailbox's answer. */
internal fun waitingIn(answer: ByteArray): Waiting? = try {
    val root = JSONObject(answer.decodeToString())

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
internal fun errorCode(answer: ByteArray): String? = try {
    JSONObject(answer.decodeToString()).optString("error").takeIf { ERROR_CODE.matches(it) }
} catch (_: JSONException) {
    null
}
