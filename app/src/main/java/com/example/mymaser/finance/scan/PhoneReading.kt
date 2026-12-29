package com.example.mymaser.finance.scan

import ai.onnxruntime.OrtException
import android.content.res.AssetManager
import android.graphics.Bitmap
import android.util.Log
import com.example.mymaser.document.PdfGlyph
import com.example.mymaser.document.ReadShare
import com.example.mymaser.document.ocr.GrayImage
import com.example.mymaser.document.ocr.OnnxTextModels
import com.example.mymaser.document.ocr.TextModels
import com.example.mymaser.document.ocr.glyphsOn
import com.example.mymaser.finance.statement.StatementTable
import com.example.mymaser.finance.statement.pictureTable
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val TAG = "MyMaserFinance"

/** Where `:app:extractOcrModels` puts the models. */
private const val MODELS = "ocr"
private const val FINDER = "ppocrv5_mobile_det.onnx"
private const val READER = "heocr_lines_modern.onnx"

/** One at a time, as two would take twice the memory and get no sooner to the end. */
private val reading = Mutex()

/**
 * The table in [pages], read on the phone alone; null when there's none it can read. [onRead] is
 * told how far it is.
 */
internal suspend fun readPages(
    assets: AssetManager,
    pages: List<ScanPage>,
    onRead: (ReadShare) -> Unit = {}
): StatementTable? = glyphsIn(assets, pages, onRead)?.let {
    withContext(Dispatchers.Default) {
        unlessFailed(::logUnread) { pictureTable(it, pages.size) }
    }
}

private fun logUnread(problem: Throwable) {
    Log.w(TAG, "The phone can't read the pages", problem)
}

/** What's printed on [pages], read on the phone alone; null when they can't be read. */
internal suspend fun glyphsIn(
    assets: AssetManager,
    pages: List<ScanPage>,
    onRead: (ReadShare) -> Unit = {}
): List<PdfGlyph>? = reading.withLock {
    glyphsIn(
        // Opened for each reading, as they'd take a lot of memory for as long as they're open.
        open = { OnnxTextModels.open(assets.bytes(FINDER), assets.bytes(READER)) },
        pages = pages,
        toGray = { it.toBitmap()?.toGray() },
        onRead = onRead,
        onFailure = ::logUnread
    )
}

/**
 * What's printed on [pages] of any kind, which [toGray] shows to the models that [open] opens; null
 * when they can't be read.
 */
internal suspend fun <M, P> glyphsIn(
    open: () -> M,
    pages: List<P>,
    toGray: (P) -> GrayImage?,
    onRead: (ReadShare) -> Unit = {},
    onFailure: (Throwable) -> Unit = {}
): List<PdfGlyph>? where M : TextModels, M : AutoCloseable = withContext(Dispatchers.Default) {
    unlessFailed(onFailure) { open().use { it.glyphsOnEach(pages, toGray, onRead)?.flatten() } }
}

/**
 * What's printed on each page of each of [files], with the models opened once for all of them; null
 * for one that can't be read. [pagesOf] gives a file's pages when it's its turn, as all of them at once would
 * take a lot of memory.
 */
internal suspend fun glyphsOfEach(
    assets: AssetManager,
    files: List<ByteArray>,
    onRead: (ReadShare) -> Unit = {},
    pagesOf: (ByteArray) -> List<ScanPage>?
): List<List<List<PdfGlyph>>?> = reading.withLock {
    glyphsOfEach(
        open = { OnnxTextModels.open(assets.bytes(FINDER), assets.bytes(READER)) },
        files = files,
        pagesOf = pagesOf,
        toGray = { it.toBitmap()?.toGray() },
        onRead = onRead,
        onFailure = { Log.w(TAG, "The phone can't check a file", it) }
    )
}

/**
 * The same with any models and pages. Files past [MAX_SCAN_PAGES] pages in all aren't read. [onRead]
 * is told how far it is with the pages of a single file, or else with the files.
 */
internal suspend fun <M, F, P> glyphsOfEach(
    open: () -> M,
    files: List<F>,
    pagesOf: (F) -> List<P>?,
    toGray: (P) -> GrayImage?,
    onRead: (ReadShare) -> Unit = {},
    onFailure: (Throwable) -> Unit = {}
): List<List<List<PdfGlyph>>?> where M : TextModels, M : AutoCloseable =
    withContext(Dispatchers.Default) {
        var pagesLeft = MAX_SCAN_PAGES

        suspend fun read(models: TextModels, index: Int): List<List<PdfGlyph>>? {
            val file = files[index]
            if (files.size > 1) onRead(ReadShare(index, files.size))
            if (pagesLeft == 0) return null
            val pages = pagesOf(file)?.takeIf { it.size <= pagesLeft } ?: return null
            pagesLeft -= pages.size
            return models.glyphsOnEach(pages, toGray) {
                onRead(if (files.size > 1) ReadShare(index, files.size, it.ofAll) else it)
            }
        }
        unlessFailed(onFailure) {
            open().use { models ->
                files.indices.map { unlessFailed(onFailure) { read(models, it) } }
            }
        } ?: files.map { null }
    }

private suspend fun <P> TextModels.glyphsOnEach(
    pages: List<P>,
    toGray: (P) -> GrayImage?,
    onRead: (ReadShare) -> Unit = {}
): List<List<PdfGlyph>>? = pages.mapIndexed { index, page ->
    currentCoroutineContext().ensureActive()
    onRead(ReadShare(index, pages.size))
    glyphsOn(toGray(page) ?: return null, index) { onRead(ReadShare(index, pages.size, it)) }
}

/** Null after what may go wrong with the models, or with a page. */
private inline fun <T> unlessFailed(onFailure: (Throwable) -> Unit, read: () -> T): T? = try {
    read()
} catch (e: IOException) {
    onFailure(e)
    null
} catch (e: OrtException) {
    onFailure(e)
    null
} catch (e: LinkageError) {
    // A phone the native code wasn't made for; Gemini can still read it.
    onFailure(e)
    null
} catch (e: OutOfMemoryError) {
    // A page is by far the largest thing in memory, and nothing of it is kept.
    onFailure(e)
    null
}

private fun AssetManager.bytes(name: String): ByteArray =
    open("$MODELS/$name").use { it.readBytes() }

/** How much each color counts in how light something looks. */
private const val RED_SHARE = 0.299f
private const val GREEN_SHARE = 0.587f
private const val BLUE_SHARE = 0.114f

/** Row by row, so its colors aren't all in memory once more, and nothing needs it after this. */
private fun Bitmap.toGray(): GrayImage {
    val width = width
    val height = height
    val row = IntArray(width)
    val shades = FloatArray(width * height)
    for (y in 0 until height) {
        getPixels(row, 0, width, 0, y, width, 1)
        for (x in 0 until width) {
            val color = row[x]
            shades[y * width + x] = RED_SHARE * (color shr 16 and 0xFF) +
                GREEN_SHARE * (color shr 8 and 0xFF) + BLUE_SHARE * (color and 0xFF)
        }
    }
    recycle()
    return GrayImage(width, height, shades)
}
