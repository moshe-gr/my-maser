package com.example.mymaser.ai.reading

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.example.mymaser.ai.gemini.AiInput
import com.example.mymaser.ai.gemini.MAX_FILE_BYTES
import com.example.mymaser.core.fromOtherApp
import com.example.mymaser.core.readAtMost
import com.example.mymaser.document.PdfCell
import com.example.mymaser.document.displayName
import com.example.mymaser.document.isShareableUri
import com.example.mymaser.document.isSupportedMimeType
import com.example.mymaser.document.scannedMimeType
import com.example.mymaser.document.sharedUris
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * What could be read from a share or a picker, and how many items were left out. [entries] were
 * already read from documents on the phone, and [page] is as in [Unlocked]. [name] is that of the
 * file when it's the only one. [files] is how many there are, also once some became text.
 */
data class ReadDocuments(
    val inputs: List<AiInput>,
    val skipped: Int,
    val entries: List<DocumentEntry> = emptyList(),
    val page: List<PdfCell>? = null,
    val name: String? = null,
    val files: Int = inputs.count { it is AiInput.File }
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
    return ReadDocuments(
        listOfNotNull(textInput) + files.inputs,
        files.skipped + refused.size,
        name = files.name
    )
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
    ReadDocuments(
        inputs,
        skipped = uris.size - inputs.size,
        name = uris.singleOrNull()?.let { displayName(context, it) }
    )
}
