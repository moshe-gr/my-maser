package com.example.mymaser.finance

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.example.mymaser.ai.MAX_FILE_BYTES
import com.example.mymaser.ai.displayName
import com.example.mymaser.ai.fromOtherApp
import com.example.mymaser.ai.isDocumentShare
import com.example.mymaser.ai.isShareableUri
import com.example.mymaser.ai.readAtMost
import com.example.mymaser.ai.sharedUris
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A file to import, held in memory only. */
class StatementFile(val bytes: ByteArray, val name: String?)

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
                try {
                    context.contentResolver.getType(uri)
                } catch (_: RuntimeException) {
                    // Other apps' providers may throw anything.
                    null
                }
            }
        }
    }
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

/** Null when it can't be read or is far too large. */
suspend fun readStatement(context: Context, uri: Uri): StatementFile? {
    if (uri.scheme != ContentResolver.SCHEME_CONTENT) return null
    val bytes = withContext(Dispatchers.IO) {
        try {
            fromOtherApp {
                context.contentResolver.openInputStream(uri)
                    ?.use { readAtMost(it, MAX_FILE_BYTES) }
            }
        } catch (_: IOException) {
            null
        }
    } ?: return null
    return StatementFile(bytes, displayName(context, uri))
}
