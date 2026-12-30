package com.example.mymaser.finance.scan

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Path
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import androidx.core.graphics.createBitmap
import com.example.mymaser.finance.statement.isPdf
import java.io.ByteArrayOutputStream
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.roundToInt

/** A page of a statement as a picture, held in memory only. */
class ScanPage(val picture: ByteArray)

/** Few enough to look over one by one, and for Gemini to copy in one reply. */
const val MAX_SCAN_PAGES = 10

/** Small print is still sharp at this many pixels, about 200 to an inch of a sheet of paper. */
private const val LONGEST_SIDE = 2_400
private const val QUALITY = 90
private const val LOWEST_QUALITY = 40
private const val QUALITY_STEP = 10

/** What became of a scan or photos. */
internal sealed interface ScannedPages {
    class Pages(val pages: List<ScanPage>) : ScannedPages

    /** A PDF with more than [MAX_SCAN_PAGES], which has so many [pages]. */
    data class TooMany(val pages: Int) : ScannedPages

    /** At least one of them can't be opened. */
    data object Unreadable : ScannedPages
}

/**
 * The pages of a PDF without text, or of photos of one page each, which may be shrunk already.
 * With [numbers] they're only the pages of the PDF at those places, from 1 on. [checkActive] is
 * called before each, to throw when they aren't needed any more.
 */
internal fun scanPages(
    parts: List<ByteArray>,
    areShrunk: Boolean = false,
    numbers: List<Int>? = null,
    checkActive: () -> Unit = {}
): ScannedPages = try {
    when {
        isPdf(parts.first()) -> pdfPages(parts.first(), numbers, checkActive)
        areShrunk -> ScannedPages.Pages(parts.map(::ScanPage))
        else -> photoPages(parts, checkActive)
    }
} catch (_: OutOfMemoryError) {
    // A page is by far the largest thing in memory, and nothing of it is kept.
    ScannedPages.Unreadable
}

private fun photoPages(photos: List<ByteArray>, checkActive: () -> Unit): ScannedPages {
    val pages = photos.map {
        checkActive()
        ScanPage(it).shrunk() ?: return ScannedPages.Unreadable
    }
    return ScannedPages.Pages(pages)
}

private fun pdfPages(pdf: ByteArray, numbers: List<Int>?, checkActive: () -> Unit): ScannedPages =
    try {
        inMemoryFile(pdf) { file ->
            PdfRenderer(file).use { renderer ->
                val all = 1..renderer.pageCount
                val wanted = numbers ?: all.toList()
                when {
                    wanted.isEmpty() || wanted.any { it !in all } -> ScannedPages.Unreadable

                    wanted.size > MAX_SCAN_PAGES -> ScannedPages.TooMany(renderer.pageCount)

                    else -> ScannedPages.Pages(
                        wanted.map { number ->
                            checkActive()
                            renderer.openPage(number - 1).use { ScanPage(it.toBitmap().toJpeg()) }
                        }
                    )
                }
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: IOException) {
        ScannedPages.Unreadable
    } catch (_: ErrnoException) {
        ScannedPages.Unreadable
    } catch (_: RuntimeException) {
        // Damaged files make it throw several of these, and locked ones a SecurityException.
        ScannedPages.Unreadable
    }

/** Android draws PDFs only out of a file, and this one is never on the phone's storage. */
internal inline fun <T> inMemoryFile(bytes: ByteArray, read: (ParcelFileDescriptor) -> T): T {
    val memory: FileDescriptor = Os.memfd_create("statement", 0)
    return try {
        // Not closed, as that would close the memory itself before it's read.
        FileOutputStream(memory).write(bytes)
        // Closed here too, as what can't be opened as a PDF isn't closed by its reader.
        ParcelFileDescriptor.dup(memory).use(read)
    } finally {
        Os.close(memory)
    }
}

internal fun PdfRenderer.Page.toBitmap(longestSide: Int = LONGEST_SIDE): Bitmap {
    val scale = longestSide.toFloat() / maxOf(width, height)
    val bitmap = emptyPage((width * scale).roundToInt(), (height * scale).roundToInt())
    render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
    return bitmap
}

private fun emptyPage(width: Int, height: Int): Bitmap =
    createBitmap(maxOf(width, 1), maxOf(height, 1))
        .apply { eraseColor(Color.WHITE) }

/** The page upright and no larger than needed, or null when it's no picture Android knows. */
internal fun ScanPage.toBitmap(): Bitmap? = try {
    val source = ImageDecoder.createSource(ByteBuffer.wrap(picture))
    ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val longest = maxOf(info.size.width, info.size.height)
        if (longest > LONGEST_SIDE) {
            val scale = LONGEST_SIDE.toFloat() / longest
            decoder.setTargetSize(
                maxOf((info.size.width * scale).roundToInt(), 1),
                maxOf((info.size.height * scale).roundToInt(), 1)
            )
        }
    }
} catch (_: IOException) {
    null
}

/** A photo as a picture of its page alone, much smaller; null when it can't be opened. */
internal fun ScanPage.shrunk(): ScanPage? =
    toBitmap()?.let { ScanPage(it.copied(emptyList()).toJpeg()) }

/**
 * The page as it may be sent: [covers] are part of the picture, with nothing left under them, and
 * where and when the photo was taken isn't in it. At most [limit] bytes; null when it can't be.
 */
internal fun ScanPage.covered(covers: List<PageCover>, limit: Int): ByteArray? {
    val page = toBitmap()?.copied(covers) ?: return null
    return (QUALITY downTo LOWEST_QUALITY step QUALITY_STEP).firstNotNullOfOrNull { quality ->
        page.toJpeg(quality).takeIf { it.size <= limit }
    }
}

/**
 * Always onto a new bitmap: that of a photo may carry a second, brighter copy of it (its gain map),
 * which would be written along with what's under the covers.
 */
private fun Bitmap.copied(covers: List<PageCover>): Bitmap {
    val copy = emptyPage(width, height)
    val canvas = Canvas(copy)
    canvas.drawBitmap(this, 0f, 0f, null)
    covers.forEach { canvas.drawCover(it, width.toFloat()) }
    return copy
}

private fun Canvas.drawCover(cover: PageCover, pageWidth: Float) {
    val paint = Paint().apply {
        color = Color.BLACK
        style = Paint.Style.STROKE
        strokeWidth = cover.width * pageWidth
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    val path = Path()
    cover.points.forEachIndexed { index, point ->
        val x = point.x * pageWidth
        val y = point.y * pageWidth
        if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    drawPath(path, paint)
}

private fun Bitmap.toJpeg(quality: Int = QUALITY): ByteArray = ByteArrayOutputStream()
    .also { compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()
