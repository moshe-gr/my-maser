package com.example.mymaser.finance

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.example.mymaser.ai.MAX_FILE_BYTES
import com.example.mymaser.ai.deleteOldScans
import com.example.mymaser.ai.displayName
import com.example.mymaser.ai.fromOtherApp
import com.example.mymaser.ai.isDocumentShare
import com.example.mymaser.ai.isShareableUri
import com.example.mymaser.ai.readAtMost
import com.example.mymaser.ai.sharedUris
import com.example.mymaser.finance.scan.MAX_SCAN_PAGES
import com.example.mymaser.finance.scan.ScanPage
import com.example.mymaser.finance.scan.shrunk
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A file to import, held in memory only; or photos chosen together, one for each page. */
class StatementFile(val parts: List<ByteArray>, val name: String?) {
    constructor(bytes: ByteArray, name: String?) : this(listOf(bytes), name)

    val bytes: ByteArray get() = parts.first()
}

/** For one photo or a whole scan, which are far smaller from most phones, and shrunk once read. */
private const val MAX_PICTURE_BYTES = 40 * 1024 * 1024

/** What banks and other apps call Excel files and lists of values. */
val SPREADSHEET_TYPES = setOf(
    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    "application/vnd.ms-excel",
    "text/csv",
    "text/comma-separated-values",
    "application/csv"
)

/**
 * Whether a share is for Finances: nothing else here reads spreadsheets. Files of different kinds
 * come together under one [type] with a star in it, so then [fileTypes] tells what they are.
 */
internal fun isForFinances(type: String?, fileTypes: () -> List<String?>): Boolean {
    val isWide = type == null || type.endsWith("/*")
    return type in SPREADSHEET_TYPES || (isWide && fileTypes().any { it in SPREADSHEET_TYPES })
}

/** Off the main thread, as it asks the app that shared them. */
suspend fun Intent.isSpreadsheetShare(context: Context): Boolean {
    if (!isDocumentShare()) return false
    return withContext(Dispatchers.IO) {
        isForFinances(type) {
            shareableUris(context).map { uri ->
                typeOf(context, uri)
            }
        }
    }
}

private fun typeOf(context: Context, uri: Uri): String? = try {
    context.contentResolver.getType(uri)
} catch (_: RuntimeException) {
    // Other apps' providers may throw anything.
    null
}

private fun Intent.shareableUris(context: Context): List<Uri> =
    sharedUris().filter { isShareableUri(it.scheme, it.authority, context.packageName) }

/**
 * How to read each file another app shared, null for one that may not be. Its access to them lasts
 * only as long as the screen it opened.
 */
internal fun sharedStatements(
    context: Context,
    intent: Intent
): List<suspend () -> StatementFile?> {
    val shareable = intent.shareableUris(context).toSet()
    return intent.sharedUris().map { uri ->
        { if (uri in shareable) readStatement(context, uri) else null }
    }
}

/**
 * How to read each file the user picked. Photos picked together are taken for the pages of one
 * statement.
 */
internal suspend fun pickedStatements(
    context: Context,
    uris: List<Uri>
): List<suspend () -> StatementFile?> {
    val [photos, others] = withContext(Dispatchers.IO) {
        uris.partition { typeOf(context, it)?.startsWith("image/") == true }
    }
    val files = others.map<Uri, suspend () -> StatementFile?> { { readStatement(context, it) } }
    return if (photos.isEmpty()) files else files + suspend { readPhotos(context, photos) }
}

/** Null when it can't be read or is far too large. */
suspend fun readStatement(context: Context, uri: Uri): StatementFile? {
    if (uri.scheme != ContentResolver.SCHEME_CONTENT) return null
    val bytes = readBytes(context, uri, MAX_FILE_BYTES) ?: return null
    return StatementFile(bytes, displayName(context, uri))
}

/** Null when any of them can't be read, as the statement would miss a page. */
private suspend fun readPhotos(context: Context, uris: List<Uri>): StatementFile? {
    // One more than may be read is enough to tell there are too many.
    val pages = uris.take(MAX_SCAN_PAGES + 1).map { uri ->
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return null
        val bytes = readBytes(context, uri, MAX_PICTURE_BYTES) ?: return null
        withContext(Dispatchers.Default) { ScanPage(bytes).shrunk() }?.picture ?: return null
    }
    return StatementFile(pages, name = null)
}

private suspend fun readBytes(context: Context, uri: Uri, limit: Int): ByteArray? =
    withContext(Dispatchers.IO) {
        try {
            fromOtherApp {
                context.contentResolver.openInputStream(uri)?.use { readAtMost(it, limit) }
            }
        } catch (_: IOException) {
            null
        }
    }

/**
 * Reads what Google's scanner left in this app's cache, and deletes it from there. Only the scanner
 * may give such a path: one that came from another app would be read with this app's own access.
 */
internal suspend fun readScan(context: Context, uri: Uri): StatementFile? =
    withContext(Dispatchers.IO) {
        val scan = uri.path?.takeIf { uri.scheme == ContentResolver.SCHEME_FILE }?.let(::File)
        try {
            if (scan == null || !scan.canonicalFile.startsWith(context.cacheDir.canonicalFile)) {
                return@withContext null
            }
            try {
                scan.inputStream().use { readAtMost(it, MAX_PICTURE_BYTES) }
                    ?.let { StatementFile(it, name = null) }
            } finally {
                scan.delete()
                deleteOldScans(context)
            }
        } catch (_: IOException) {
            null
        }
    }
