package com.example.mymaser.finance.statement

import android.content.res.AssetManager
import com.example.mymaser.document.PdfGlyph
import com.example.mymaser.document.ReadShare
import com.example.mymaser.document.cellsOf
import com.example.mymaser.finance.scan.ScannedPages
import com.example.mymaser.finance.scan.glyphsOfEach
import com.example.mymaser.finance.scan.scanPages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * The same for each of [files], pictures or PDFs without text, by what the phone reads off it. Null
 * for one that it can't read, or has no time for: nobody knows what's on it. [onRead] is told how
 * far it is.
 */
internal suspend fun looksLikeStatement(
    assets: AssetManager,
    files: List<ByteArray>,
    onRead: (ReadShare) -> Unit = {}
): List<Boolean?> = withContext(Dispatchers.Default) {
    glyphsOfEach(assets, files, onRead) { file ->
        (scanPages(listOf(file), areShrunk = true) { ensureActive() } as? ScannedPages.Pages)?.pages
    }.map { pages ->
        ensureActive()
        pages?.let(::isStatementOn)
    }
}

/**
 * Whether [pages], as they were read off a picture, are a statement. Null when there's nothing to
 * tell it by on one of them: it may be blank, or too dark or blurred to read.
 */
internal fun isStatementOn(pages: List<List<PdfGlyph>>): Boolean? = when {
    looksLikeStatement(cellsOf(pages.flatten()), isPictured = true) -> true
    pages.any { page -> page.none { it.text.any(Char::isLetterOrDigit) } } -> null
    else -> false
}
