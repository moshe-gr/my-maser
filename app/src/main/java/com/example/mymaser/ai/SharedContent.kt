package com.example.mymaser.ai

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.example.mymaser.core.fromOtherApp
import com.example.mymaser.core.readAtMost
import com.example.mymaser.document.PdfCell
import com.example.mymaser.document.isShareableUri
import com.example.mymaser.document.isSupportedMimeType
import com.example.mymaser.document.scannedMimeType
import com.example.mymaser.document.sharedUris
import java.io.File
import java.io.IOException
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
