package com.example.mymaser.finance.scan

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.system.ErrnoException
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Enough to tell a page by, with a few of them beside each other. */
private const val THUMBNAIL_SIDE = 700

/**
 * The pages of [pdf] in small, to choose from. Each is drawn only when it's asked for, as there may
 * be hundreds, and one at a time, as Android has only one page open.
 */
internal class PdfThumbnails(private val pdf: ByteArray) {
    private val turn = Mutex()
    private val opened = MutableStateFlow<Opened>(Opened.NotYet)

    private sealed interface Opened {
        data object NotYet : Opened

        data object Never : Opened

        class Pages(val renderer: PdfRenderer) : Opened
    }

    /** Keeps the PDF open until it's cancelled, or returns when it can't be opened. */
    suspend fun keepOpen() = withContext(Dispatchers.Default) {
        try {
            inMemoryFile(pdf) { file ->
                PdfRenderer(file).use { renderer ->
                    opened.value = Opened.Pages(renderer)
                    try {
                        awaitCancellation()
                    } finally {
                        // Not while a page of it is being drawn.
                        withContext(NonCancellable) {
                            turn.withLock { opened.value = Opened.NotYet }
                        }
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            // The pages can still be chosen by their numbers.
        } catch (_: ErrnoException) {
            // The same.
        } catch (_: RuntimeException) {
            // Damaged files make it throw several of these.
        }
        opened.value = Opened.Never
    }

    /** The page with this [number], from 1 on, once it's open; null when it can't be drawn. */
    suspend fun draw(number: Int): Bitmap? {
        opened.first { it != Opened.NotYet }
        return withContext(Dispatchers.Default) {
            turn.withLock {
                (opened.value as? Opened.Pages)?.let { drawn(it.renderer, number) }
            }
        }
    }

    private fun drawn(renderer: PdfRenderer, number: Int): Bitmap? = try {
        renderer.openPage(number - 1).use { it.toBitmap(THUMBNAIL_SIDE) }
    } catch (_: RuntimeException) {
        null
    } catch (_: OutOfMemoryError) {
        null
    }
}
