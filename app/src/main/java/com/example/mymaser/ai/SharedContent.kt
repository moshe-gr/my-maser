package com.example.mymaser.ai

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.IntentCompat
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Caps all files sent together. Gemini accepts up to 20 MB inline per request, and files grow by a
 * third when encoded for it; the rest is room for the text sent with them.
 */
const val MAX_FILE_BYTES = 14 * 1024 * 1024

/** How much text fits in a request beside [MAX_FILE_BYTES] of files, with some room to spare. */
const val TEXT_ROOM_BYTES = 256 * 1024

/**
 * What could be read from a share or a picker, and how many items were left out. [entries] were
 * already read from documents on the phone, and [page] is as in [Unlocked].
 */
data class ReadDocuments(
    val inputs: List<AiInput>,
    val skipped: Int,
    val entries: List<DocumentEntry> = emptyList(),
    val page: List<PdfCell>? = null
)

fun isSupportedMimeType(mimeType: String?): Boolean =
    mimeType != null && (mimeType.startsWith("image/") || mimeType == MIME_PDF)

const val MIME_PDF = "application/pdf"

fun Intent.isDocumentShare(): Boolean =
    action == Intent.ACTION_SEND || action == Intent.ACTION_SEND_MULTIPLE

/**
 * Whether a shared file may be read: only content another app offers. A `file://` or this app's
 * own content would be read with this app's access, so a share could send its private files on.
 */
fun isShareableUri(scheme: String?, authority: String?, ownPackage: String): Boolean =
    scheme == ContentResolver.SCHEME_CONTENT && authority != null &&
        authority != ownPackage && !authority.startsWith("$ownPackage.")

internal fun Intent.sharedUris(): List<Uri> = if (action == Intent.ACTION_SEND_MULTIPLE) {
    IntentCompat.getParcelableArrayListExtra(this, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
} else {
    listOfNotNull(IntentCompat.getParcelableExtra(this, Intent.EXTRA_STREAM, Uri::class.java))
}

/** The text and files another app shared, read off the main thread. */
suspend fun readShare(context: Context, intent: Intent): ReadDocuments {
    val text = listOfNotNull(
        intent.getStringExtra(Intent.EXTRA_SUBJECT),
        intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
    ).filter { it.isNotBlank() }.joinToString("\n")
    val [shareable, refused] = intent.sharedUris().partition {
        isShareableUri(it.scheme, it.authority, context.packageName)
    }
    val files = readFiles(context, shareable, fallbackMimeType = intent.type)
    val textInput = text.takeIf { it.isNotEmpty() }?.let { AiInput.Text(it) }
    return ReadDocuments(listOfNotNull(textInput) + files.inputs, files.skipped + refused.size)
}

/** Reads picked or scanned files; unsupported ones, and any past [limit] in total, are skipped. */
suspend fun readFiles(
    context: Context,
    uris: List<Uri>,
    fallbackMimeType: String? = null,
    limit: Int = MAX_FILE_BYTES
): ReadDocuments = withContext(Dispatchers.IO) {
    val resolver = context.contentResolver
    var budget = limit
    val inputs = uris.mapNotNull { uri ->
        val mimeType = resolver.getType(uri) ?: fallbackMimeType ?: scannedMimeType(uri.scheme)
        if (mimeType == null || !isSupportedMimeType(mimeType)) return@mapNotNull null
        val bytes = try {
            fromOtherApp { resolver.openInputStream(uri)?.use { readAtMost(it, budget) } }
        } catch (_: IOException) {
            null
        } ?: return@mapNotNull null
        budget -= bytes.size
        AiInput.File(bytes, mimeType)
    }
    ReadDocuments(inputs, skipped = uris.size - inputs.size)
}

/**
 * The document scanner hands over its PDF as a `file://`, which Android gives no type for. Nothing
 * else does: pickers give `content://`, and [isShareableUri] refuses files from shares.
 */
internal fun scannedMimeType(scheme: String?): String? =
    MIME_PDF.takeIf { scheme == ContentResolver.SCHEME_FILE }

/** Where Google's scanner puts what it scanned, in this app's cache. It never deletes it itself. */
private const val SCANS_FOLDER = "mlkit_docscan_ui_client"

/** Any scan is read well before this, unless the app was closed first. */
private const val SCAN_READ_WITHIN_MS = 10 * 60_000L

/** Deletes scans of before; one that just came may still be read. */
fun deleteOldScans(context: Context, now: Long = System.currentTimeMillis()) {
    File(context.cacheDir, SCANS_FOLDER).walkBottomUp()
        .filter { it.isFile && now - it.lastModified() !in 0 until SCAN_READ_WITHIN_MS }
        .forEach { it.delete() }
}

/**
 * Opens or copies a file of another app with [use]. Its provider may throw anything, which is made
 * an [IOException], as that file failing is no reason for this app to crash.
 */
internal inline fun <T> fromOtherApp(use: () -> T): T = try {
    use()
} catch (e: RuntimeException) {
    throw IOException(e)
}

/** The name a picked file is shown by, or null when its app doesn't give one, as for scans. */
suspend fun displayName(context: Context, uri: Uri): String? = withContext(Dispatchers.IO) {
    try {
        context.contentResolver
            .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
            ?.takeIf { it.isNotBlank() }
    } catch (_: RuntimeException) {
        // Other apps' providers may throw anything; the name is only for show.
        null
    }
}

/** The stream's bytes, or null when it holds more than [limit]. */
fun readAtMost(stream: InputStream, limit: Int): ByteArray? {
    val out = ByteArrayOutputStream()
    return if (copyAtMost(stream, out, limit)) out.toByteArray() else null
}

/** Copies up to [limit] bytes of [from]. Returns whether that was all of it. */
fun copyAtMost(from: InputStream, to: OutputStream, limit: Int): Boolean {
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var copied = 0
    while (true) {
        val read = from.read(buffer)
        if (read < 0) return true
        if (read > limit - copied) return false
        to.write(buffer, 0, read)
        copied += read
    }
}
