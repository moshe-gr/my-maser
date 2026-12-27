package com.example.mymaser.document

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.IntentCompat
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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
