package com.example.mymaser.finance

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.example.mymaser.ai.gemini.MAX_FILE_BYTES
import com.example.mymaser.core.fromOtherApp
import com.example.mymaser.core.readAtMost
import com.example.mymaser.document.BotDocumentRead
import com.example.mymaser.document.SentToGemini
import com.example.mymaser.document.deleteOldScans
import com.example.mymaser.document.displayName
import com.example.mymaser.document.isDocumentShare
import com.example.mymaser.document.isShareableUri
import com.example.mymaser.document.sharedUris
import com.example.mymaser.finance.scan.MAX_SCAN_PAGES
import com.example.mymaser.finance.scan.ScanPage
import com.example.mymaser.finance.scan.shrunk
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A file to import, held in memory only; or photos chosen together, one for each page. */
class StatementFile(
    val parts: List<ByteArray>,
    val name: String?,
    /**
     * How many photos were chosen together, which are already made smaller; 0 for any other file.
     * [parts] has only the first when they're too many to be read.
     */
    val photos: Int = 0,
    /** What the import it was handed over from sent of it. */
    val sent: SentToGemini = SentToGemini.Nothing,
    /** What Muse sent this as, to be settled there once it's saved. */
    val itemId: String? = null,
    /** What it says, when it's no file but data. [parts] is then what that was written in. */
    val document: BotDocumentRead.Read? = null
) {
    constructor(
        bytes: ByteArray,
        name: String?,
        sent: SentToGemini = SentToGemini.Nothing
    ) : this(listOf(bytes), name, sent = sent)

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
 * statement, in the order of their names: a picker may give them in any order, and a camera names
 * them by when they were taken.
 */
internal suspend fun pickedStatements(
    context: Context,
    uris: List<Uri>
): List<suspend () -> StatementFile?> {
    val [photos, others] = withContext(Dispatchers.IO) {
        uris.partition { typeOf(context, it)?.startsWith("image/") == true }
    }
    val files = others.map<Uri, suspend () -> StatementFile?> { { readStatement(context, it) } }
    if (photos.isEmpty()) return files
    return files + suspend {
        val inOrder = inOrderOfNames(photos.map { it to displayName(context, it) })
        photosAsPages(inOrder) { readPhoto(context, it) }
    }
}

private val NAME_PARTS = Regex("\\d+|\\D+")

/** As people order names: `page 2` comes before `page 10`. */
private val BY_NAME = Comparator<String> { one, other ->
    val [parts, others] = listOf(one, other).map { name ->
        NAME_PARTS.findAll(name.substringBeforeLast('.').lowercase()).map { it.value }.toList()
    }
    parts.zip(others).map { [mine, theirs] ->
        if (mine.first().isDigit() && theirs.first().isDigit()) {
            mine.toBigInteger().compareTo(theirs.toBigInteger())
        } else {
            mine.compareTo(theirs)
        }
    }.firstOrNull { it != 0 } ?: parts.size.compareTo(others.size)
}

/** Each of [files] comes with its name. They stay in the order given when one has none. */
internal fun <T> inOrderOfNames(files: List<Pair<T, String?>>): List<T> {
    val named = files.mapNotNull { [file, name] -> name?.let { file to it } }
    if (named.size < files.size) return files.map { it.first }
    return named.sortedWith(compareBy(BY_NAME) { it.second }).map { it.first }
}

/** Null when it can't be read or is far too large. */
suspend fun readStatement(context: Context, uri: Uri): StatementFile? {
    if (uri.scheme != ContentResolver.SCHEME_CONTENT) return null
    val bytes = readBytes(context, uri, MAX_FILE_BYTES) ?: return null
    return StatementFile(bytes, displayName(context, uri))
}

/** Null when any of them can't be read, as the statement would miss a page. */
internal suspend fun <T> photosAsPages(
    photos: List<T>,
    read: suspend (T) -> ByteArray?
): StatementFile? {
    // When there are too many, one is enough to tell what they are.
    val needed = if (photos.size > MAX_SCAN_PAGES) photos.take(1) else photos
    val pages = needed.map { read(it) ?: return null }
    return StatementFile(pages, name = null, photos = photos.size)
}

private suspend fun readPhoto(context: Context, uri: Uri): ByteArray? {
    if (uri.scheme != ContentResolver.SCHEME_CONTENT) return null
    val bytes = readBytes(context, uri, MAX_PICTURE_BYTES) ?: return null
    return withContext(Dispatchers.Default) { ScanPage(bytes).shrunk() }?.picture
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
