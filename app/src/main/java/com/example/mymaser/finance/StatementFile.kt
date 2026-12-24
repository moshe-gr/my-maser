package com.example.mymaser.finance

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.example.mymaser.ai.MAX_FILE_BYTES
import com.example.mymaser.ai.displayName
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

/** Shared spreadsheets go to Finances alone, as nothing else here reads them. */
fun Intent.isSpreadsheetShare(): Boolean = isDocumentShare() && type in SPREADSHEET_TYPES

/** The files another app shared; its access to them lasts only as long as the screen it opened. */
suspend fun sharedStatements(context: Context, intent: Intent): List<StatementFile?> =
    intent.sharedUris().map { uri ->
        uri.takeIf { isShareableUri(it.scheme, it.authority, context.packageName) }
            ?.let { readStatement(context, it) }
    }

/** Null when it can't be read or is far too large. */
suspend fun readStatement(context: Context, uri: Uri): StatementFile? {
    if (uri.scheme != ContentResolver.SCHEME_CONTENT) return null
    val bytes = withContext(Dispatchers.IO) {
        try {
            context.contentResolver.openInputStream(uri)?.use { readAtMost(it, MAX_FILE_BYTES) }
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
    } ?: return null
    return StatementFile(bytes, displayName(context, uri))
}
