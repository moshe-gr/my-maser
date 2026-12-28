package com.example.mymaser.finance.statement

import android.content.res.AssetManager
import com.example.mymaser.document.cellsOf
import com.example.mymaser.finance.scan.ScannedPages
import com.example.mymaser.finance.scan.glyphsIn
import com.example.mymaser.finance.scan.scanPages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * The same for [file], a picture or a PDF without text, by what the phone reads off it. Null when it
 * has too many pages for that. One that can't be read is taken for something else.
 */
internal suspend fun looksLikeStatement(assets: AssetManager, file: ByteArray): Boolean? {
    val scanned = withContext(Dispatchers.Default) { scanPages(listOf(file)) { ensureActive() } }
    val pages = when (scanned) {
        is ScannedPages.Pages -> scanned.pages
        ScannedPages.TooMany -> return null
        ScannedPages.Unreadable -> return false
    }
    val glyphs = glyphsIn(assets, pages).orEmpty()
    return withContext(Dispatchers.Default) { looksLikeStatement(cellsOf(glyphs)) }
}
