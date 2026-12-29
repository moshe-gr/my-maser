package com.example.mymaser.finance.statement

import android.content.res.AssetManager
import com.example.mymaser.document.cellsOf
import com.example.mymaser.finance.scan.ScannedPages
import com.example.mymaser.finance.scan.glyphsOfEach
import com.example.mymaser.finance.scan.scanPages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * The same for each of [files], pictures or PDFs without text, by what the phone reads off it. Null
 * for one that it can't read, or has no time for: nobody knows what's on it.
 */
internal suspend fun looksLikeStatement(
    assets: AssetManager,
    files: List<ByteArray>
): List<Boolean?> = withContext(Dispatchers.Default) {
    glyphsOfEach(assets, files) { file ->
        (scanPages(listOf(file), areShrunk = true) { ensureActive() } as? ScannedPages.Pages)?.pages
    }.map { glyphs ->
        ensureActive()
        glyphs?.let { looksLikeStatement(cellsOf(it), isPictured = true) }
    }
}
