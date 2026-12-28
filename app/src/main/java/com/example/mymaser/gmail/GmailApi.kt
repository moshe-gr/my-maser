package com.example.mymaser.gmail

import android.net.Uri
import android.util.Base64
import com.example.mymaser.ai.gemini.MAX_FILE_BYTES
import com.example.mymaser.ai.reading.objects
import com.example.mymaser.document.MIME_PDF
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** The access token was rejected; the user has to connect Gmail again. */
class GmailUnauthorizedException : IOException("Gmail rejected the access token")

/** A message's subject and readable text, plus where its PDF attachments are and when it arrived. */
data class GmailMessage(
    val id: String,
    val subject: String,
    val text: String,
    val pdfs: List<PdfRef>,
    val receivedMillis: Long? = null
) {
    /** [data] when the PDF came inline, otherwise fetched with [attachmentId]. */
    data class PdfRef(val attachmentId: String?, val data: String?, val size: Int)
}

/**
 * Words searched for by default; the user can change them in Settings. The two phrases catch
 * donation platforms' charge confirmations (e.g. נדרים פלוס standing orders), which carry no
 * receipt and never say תרומה.
 */
const val DEFAULT_GMAIL_KEYWORDS =
    "תלוש, קבלה, תרומה, אישור ביצוע תשלום, הוראת קבע, payslip, receipt, donation"

private const val SEARCH_WINDOW = "newer_than:35d"
private const val MAX_TEXT_CHARS = 20_000

/** A Gmail search for recent mail containing any of the comma-separated [keywords]. */
fun buildGmailQuery(keywords: String): String {
    val words = keywords.split(',').map { it.trim().replace("\"", "") }.filter { it.isNotEmpty() }
        .ifEmpty { DEFAULT_GMAIL_KEYWORDS.split(',').map { it.trim() } }
    val any = words.joinToString(" OR ") { if (' ' in it) "\"$it\"" else it }
    return "$SEARCH_WINDOW ($any)"
}

fun parseMessageIds(json: String): List<String> {
    val messages = JSONObject(json).optJSONArray("messages") ?: return emptyList()
    return (0 until messages.length()).mapNotNull { messages.optJSONObject(it)?.optString("id") }
        .filter { it.isNotEmpty() }
}

/** Reads a `format=full` message: the subject, the plain text (or HTML as text), PDF parts and arrival time. */
fun parseMessage(json: String, decode: (String) -> String): GmailMessage {
    val root = JSONObject(json)
    val payload = root.optJSONObject("payload") ?: JSONObject()
    val subject = payload.optJSONArray("headers").objects()
        .firstOrNull { it.optString("name").equals("Subject", ignoreCase = true) }
        ?.optString("value").orEmpty()

    val parts = mutableListOf<JSONObject>()

    fun collect(part: JSONObject) {
        parts += part
        part.optJSONArray("parts").objects().forEach(::collect)
    }
    collect(payload)

    fun bodyOf(mimeType: String) = parts
        .filter { it.optString("mimeType") == mimeType && it.optString("filename").isEmpty() }
        .mapNotNull { it.optJSONObject("body")?.optString("data")?.takeIf(String::isNotEmpty) }
        .joinToString("\n") { decode(it) }

    val text = bodyOf("text/plain").ifBlank { htmlToText(bodyOf("text/html")) }
    val pdfs = parts.filter { part ->
        part.optString("mimeType") == MIME_PDF ||
            part.optString("filename").endsWith(".pdf", ignoreCase = true)
    }.mapNotNull { part ->
        val body = part.optJSONObject("body") ?: return@mapNotNull null
        GmailMessage.PdfRef(
            attachmentId = body.optString("attachmentId").takeIf { it.isNotEmpty() },
            data = body.optString("data").takeIf { it.isNotEmpty() },
            size = body.optInt("size")
        )
    }
    // Gmail sends internalDate, epoch milliseconds, as a string.
    val received = root.optString("internalDate").toLongOrNull()?.takeIf { it > 0 }
    return GmailMessage(root.optString("id"), subject, text.take(MAX_TEXT_CHARS), pdfs, received)
}

/** `&#8362;` or `&#x20AA;`; some senders write ₪, or all their Hebrew, this way. */
private val NUMBERED_ENTITY = Regex("&#(?:[xX]([0-9a-fA-F]{1,6})|(\\d{1,7}));")

private const val NO_BREAK_SPACE = 0xA0

private fun MatchResult.decoded(): String {
    val [hex, decimal] = destructured
    val code = if (hex.isEmpty()) decimal.toInt() else hex.toInt(radix = 16)
    return when {
        code == NO_BREAK_SPACE -> " "
        Character.isValidCodePoint(code) -> String(Character.toChars(code))
        else -> value
    }
}

/** HTML mail as plain text: drops style/script blocks and tags, decodes a few entities. */
fun htmlToText(html: String): String = html
    .replace(Regex("(?is)<(style|script)[^>]*>.*?</\\1>"), " ")
    .replace(Regex("(?i)<br\\s*/?>|</p>|</div>|</tr>"), "\n")
    .replace(Regex("<[^>]+>"), " ")
    .replace(NUMBERED_ENTITY) { it.decoded() }
    .replace("&euro;", "€").replace("&pound;", "£")
    .replace("&nbsp;", " ").replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'")
    .replace("&lt;", "<").replace("&gt;", ">")
    .lines()
    .map { it.replace(Regex("\\s+"), " ").trim() }
    .filter { it.isNotEmpty() }
    .joinToString("\n")

/** Gmail's REST API, read-only, over plain HTTPS like the exchange-rate download. */
class GmailApi(private val token: String) : GmailSource {

    override suspend fun search(query: String): List<String> =
        parseMessageIds(get("messages?maxResults=$MAX_RESULTS&q=${Uri.encode(query)}"))

    override suspend fun message(id: String): GmailMessage =
        parseMessage(get("messages/$id?format=full")) {
            String(decodeBase64Url(it), Charsets.UTF_8)
        }

    /** The PDF's bytes, or null when it's bigger than the AI can take. */
    override suspend fun pdf(messageId: String, ref: GmailMessage.PdfRef): ByteArray? {
        if (ref.size > MAX_FILE_BYTES) return null
        val data = ref.data ?: ref.attachmentId?.let { attachmentId ->
            JSONObject(get("messages/$messageId/attachments/$attachmentId")).optString("data")
        } ?: return null
        return decodeBase64Url(data).takeIf { it.size <= MAX_FILE_BYTES }
    }

    private suspend fun get(path: String): String = withContext(Dispatchers.IO) {
        val connection = URL("$BASE_URL$path").openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.setRequestProperty("Authorization", "Bearer $token")
            when (val code = connection.responseCode) {
                HttpURLConnection.HTTP_OK -> connection.inputStream.bufferedReader().use {
                    it.readText()
                }

                HttpURLConnection.HTTP_UNAUTHORIZED -> throw GmailUnauthorizedException()

                else -> {
                    val reason = connection.errorStream
                        ?.bufferedReader()
                        ?.use { it.readText() }
                        ?.take(ERROR_BODY_CHARS)
                    throw IOException("Gmail answered $code: $reason")
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val BASE_URL = "https://gmail.googleapis.com/gmail/v1/users/me/"

        /** Ids are cheap; a wide window lets a backlog drain over a few daily runs. */
        const val MAX_RESULTS = 100
        const val TIMEOUT_MS = 20_000
        const val ERROR_BODY_CHARS = 300

        fun decodeBase64Url(data: String): ByteArray = Base64.decode(data, Base64.URL_SAFE)
    }
}
