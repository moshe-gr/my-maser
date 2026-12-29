package com.example.mymaser.finance

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Gainmap
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.example.mymaser.ai.gemini.MAX_FILE_BYTES
import com.example.mymaser.document.deleteOldScans
import com.example.mymaser.finance.scan.MAX_SCAN_PAGES
import com.example.mymaser.finance.scan.PageCover
import com.example.mymaser.finance.scan.PagePoint
import com.example.mymaser.finance.scan.PdfThumbnails
import com.example.mymaser.finance.scan.ScanPage
import com.example.mymaser.finance.scan.ScannedPages
import com.example.mymaser.finance.scan.covered
import com.example.mymaser.finance.scan.scanPages
import com.example.mymaser.finance.scan.shrunk
import com.example.mymaser.finance.scan.toBitmap
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

private const val SECRET = "SECRET-PLACE"

/** Pictures are read and written by Android itself, so only a phone can check them. */
@RunWith(AndroidJUnit4::class)
class ScanPagesTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    /** Red on top and blue below. */
    private fun twoColors(width: Int, height: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.BLUE)
        val paint = Paint().apply { color = Color.RED }
        Canvas(bitmap).drawRect(0f, 0f, width.toFloat(), height / 2f, paint)
        return bitmap
    }

    private fun jpeg(bitmap: Bitmap): ByteArray = ByteArrayOutputStream()
        .also { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }.toByteArray()

    /** As a phone held sideways takes it, with where it was. */
    private fun photo(): ByteArray {
        val file = File(context.cacheDir, "photo-test.jpg")
        try {
            file.writeBytes(jpeg(twoColors(400, 200)))
            ExifInterface(file.path).apply {
                setAttribute(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_ROTATE_90.toString()
                )
                setAttribute(ExifInterface.TAG_MAKE, SECRET)
                setAttribute(ExifInterface.TAG_GPS_LATITUDE, "31/1,46/1,0/1")
                setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, "N")
                saveAttributes()
            }
            return file.readBytes()
        } finally {
            file.delete()
        }
    }

    private fun assertColor(expected: Int, bitmap: Bitmap, x: Int, y: Int) {
        val found = bitmap.getPixel(x, y)
        val isClose = listOf(Color::red, Color::green, Color::blue)
            .all { channel -> kotlin.math.abs(channel(found) - channel(expected)) < 12 }
        assertTrue("${Integer.toHexString(found)} at $x,$y", isClose)
    }

    private fun pages(parts: List<ByteArray>) = (scanPages(parts) as ScannedPages.Pages).pages

    @Test
    fun whatIsCoveredIsBlackInWhatIsSent() {
        val cover = PageCover(listOf(PagePoint(0.25f, 0.1f), PagePoint(0.75f, 0.1f)), 0.1f)
        val page = ScanPage(jpeg(twoColors(1_000, 1_400)))
        val sent = checkNotNull(page.covered(listOf(cover), MAX_FILE_BYTES))
        val bitmap = BitmapFactory.decodeByteArray(sent, 0, sent.size)
        assertEquals(1_000 to 1_400, bitmap.width to bitmap.height)
        // The line's middle, both its ends, and its edges.
        for (x in 250..750 step 25) {
            for (y in 60..140 step 10) {
                assertColor(
                    Color.BLACK,
                    bitmap,
                    x,
                    y
                )
            }
        }
        assertColor(Color.RED, bitmap, 500, 30)
        assertColor(Color.RED, bitmap, 500, 170)
        assertColor(Color.BLUE, bitmap, 500, 1_300)
    }

    /** Its gain map, which would show what's under the covers. */
    @Test
    @SdkSuppress(minSdkVersion = Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    fun aPhotosBrighterCopyOfItselfIsNotSent() {
        val bright = twoColors(400, 200).apply { gainmap = Gainmap(twoColors(400, 200)) }
        val photo = jpeg(bright)
        // The photo has one to begin with, or this would show nothing.
        assertTrue(checkNotNull(ScanPage(photo).toBitmap()).hasGainmap())
        val cover = PageCover(listOf(PagePoint(0f, 0.25f), PagePoint(1f, 0.25f)), 0.5f)
        val sent = checkNotNull(ScanPage(photo).covered(listOf(cover), MAX_FILE_BYTES))
        val shrunk = checkNotNull(ScanPage(photo).shrunk()).picture
        listOf(sent, shrunk).forEach {
            assertFalse(BitmapFactory.decodeByteArray(it, 0, it.size).hasGainmap())
        }
        assertColor(Color.BLACK, BitmapFactory.decodeByteArray(sent, 0, sent.size), 200, 100)
    }

    @Test
    fun whereAPhotoWasTakenIsNotSent() {
        val photo = photo()
        assertTrue(SECRET in String(photo, Charsets.ISO_8859_1))
        val sent = checkNotNull(ScanPage(photo).covered(emptyList(), MAX_FILE_BYTES))
        val text = String(sent, Charsets.ISO_8859_1)
        assertFalse(SECRET in text || "Exif" in text)
        assertNull(
            ExifInterface(ByteArrayInputStream(sent)).getAttribute(ExifInterface.TAG_GPS_LATITUDE)
        )
        // It's upright, so the top of the camera's picture is on the right.
        val bitmap = BitmapFactory.decodeByteArray(sent, 0, sent.size)
        assertEquals(200 to 400, bitmap.width to bitmap.height)
        assertColor(Color.RED, bitmap, 180, 200)
        assertColor(Color.BLUE, bitmap, 20, 200)
    }

    @Test
    fun aLargePhotoIsMadeSmallerAndFitsWhatMayBeSent() {
        val page = pages(listOf(jpeg(twoColors(6_000, 3_000)))).single()
        val bitmap = checkNotNull(page.toBitmap())
        assertEquals(2_400 to 1_200, bitmap.width to bitmap.height)
        assertNull(page.covered(emptyList(), limit = 100))
    }

    @Test
    fun photosMadeSmallerAlreadyAreTakenAsTheyAre() {
        val photos = List(2) { jpeg(twoColors(20, 20 + it)) }
        val taken = scanPages(photos, areShrunk = true) as ScannedPages.Pages
        assertEquals(photos, taken.pages.map { it.picture })
    }

    private fun pdf(pages: Int): ByteArray {
        val pdf = PdfDocument()
        repeat(pages) { index ->
            val page = pdf.startPage(PdfDocument.PageInfo.Builder(595, 842, index + 1).create())
            page.canvas.drawBitmap(twoColors(595, 842), 0f, 0f, null)
            pdf.finishPage(page)
        }
        val bytes = ByteArrayOutputStream().also(pdf::writeTo).toByteArray()
        pdf.close()
        return bytes
    }

    @Test
    fun aPdfOfPicturesIsReadPageByPage() {
        val pages = pages(listOf(pdf(MAX_SCAN_PAGES)))
        assertEquals(MAX_SCAN_PAGES, pages.size)
        val bitmap = checkNotNull(pages.first().toBitmap())
        assertEquals(2_400, bitmap.height)
        assertColor(Color.RED, bitmap, 800, 300)
        assertColor(Color.BLUE, bitmap, 800, 2_300)
    }

    @Test
    fun aPdfOfTooManyPagesIsSaidSoBeforeAnyIsDrawn() {
        val read = scanPages(listOf(pdf(MAX_SCAN_PAGES + 1))) { error("Drawn") }
        assertEquals(ScannedPages.TooMany(MAX_SCAN_PAGES + 1), read)
    }

    /** With a page of its own color at each place, for telling which were drawn. */
    private fun coloredPdf(colors: List<Int>): ByteArray {
        val pdf = PdfDocument()
        colors.forEachIndexed { index, color ->
            val page = pdf.startPage(PdfDocument.PageInfo.Builder(595, 842, index + 1).create())
            page.canvas.drawColor(color)
            pdf.finishPage(page)
        }
        val bytes = ByteArrayOutputStream().also(pdf::writeTo).toByteArray()
        pdf.close()
        return bytes
    }

    private val longPdf by lazy {
        coloredPdf(
            List(MAX_SCAN_PAGES + 2) {
                when (it) {
                    1 -> Color.RED
                    MAX_SCAN_PAGES + 1 -> Color.BLUE
                    else -> Color.WHITE
                }
            }
        )
    }

    @Test
    fun onlyTheChosenPagesOfALongPdfAreDrawn() {
        var drawn = 0
        val read = scanPages(listOf(longPdf), numbers = listOf(2, MAX_SCAN_PAGES + 2)) { drawn++ }
        assertEquals(2, drawn)
        val [red, blue] = (read as ScannedPages.Pages).pages
        assertColor(Color.RED, checkNotNull(red.toBitmap()), 800, 1_200)
        assertColor(Color.BLUE, checkNotNull(blue.toBitmap()), 800, 1_200)
        listOf(emptyList(), listOf(0), listOf(MAX_SCAN_PAGES + 3)).forEach {
            assertEquals(ScannedPages.Unreadable, scanPages(listOf(longPdf), numbers = it))
        }
        val tooMany = scanPages(listOf(longPdf), numbers = (1..MAX_SCAN_PAGES + 1).toList())
        assertEquals(ScannedPages.TooMany(MAX_SCAN_PAGES + 2), tooMany)
    }

    @Test
    fun theUserChoosesPagesByAPictureOfEach() = runBlocking {
        val thumbnails = PdfThumbnails(longPdf)
        val open = launch { thumbnails.keepOpen() }
        val [first, second, last] = listOf(1, 2, MAX_SCAN_PAGES + 2).map {
            async { checkNotNull(thumbnails.draw(it)) }
        }.awaitAll()
        assertEquals(700, second.height)
        assertColor(Color.WHITE, first, 200, 300)
        assertColor(Color.RED, second, 200, 300)
        assertColor(Color.BLUE, last, 200, 300)
        assertNull(thumbnails.draw(MAX_SCAN_PAGES + 3))
        open.cancelAndJoin()
        // One that can't be opened leaves the pages without pictures.
        val damaged = PdfThumbnails("%PDF-1.4 damaged".toByteArray())
        val asked = async { damaged.draw(1) }
        damaged.keepOpen()
        assertNull(asked.await())
    }

    @Test
    fun aStatementGivenUpIsNotDrawnToItsEnd() {
        var asked = 0
        assertThrows(CancellationException::class.java) {
            scanPages(listOf(pdf(3))) { if (++asked == 2) throw CancellationException() }
        }
        assertEquals(2, asked)
    }

    @Test
    fun whatCannotBeOpenedIsNoPage() {
        listOf(
            listOf("%PDF-1.4 damaged".toByteArray()),
            listOf(jpeg(twoColors(20, 20)).copyOf(200)),
            listOf(jpeg(twoColors(20, 20)), ByteArray(40))
        ).forEach { assertEquals(ScannedPages.Unreadable, scanPages(it)) }
    }

    @Test
    fun aScanWhoseResultNeverCameIsDeletedLater() {
        val folder = File(context.cacheDir, "mlkit_docscan_ui_client").apply { mkdirs() }
        val [old, fresh] = listOf("old.pdf", "fresh.pdf").map { File(folder, it) }
        old.writeText("old")
        old.setLastModified(System.currentTimeMillis() - 3_600_000)
        fresh.writeText("fresh")
        deleteOldScans(context)
        assertFalse(old.exists())
        // Its result may still be on its way.
        assertTrue(fresh.delete())
    }

    @Test
    fun aScanIsDeletedOnceItIsRead() = runBlocking {
        val folder = File(context.cacheDir, "mlkit_docscan_ui_client").apply { mkdirs() }
        val scan = File(folder, "1.pdf").apply { writeText("scan") }
        val older = File(folder, "0.pdf").apply {
            writeText("older")
            setLastModified(System.currentTimeMillis() - 3_600_000)
        }
        // Another scan that came just now, and is still to be read.
        val next = File(folder, "2.pdf").apply { writeText("next") }
        val read = checkNotNull(readScan(context, Uri.fromFile(scan)))
        assertArrayEquals("scan".toByteArray(), read.bytes)
        assertFalse(scan.exists() || older.exists())
        assertTrue(next.delete())
    }

    @Test
    fun onlyTheScannersOwnFilesAreReadAsScans() = runBlocking {
        val other = File(context.filesDir, "scan-test.txt").apply { writeText("private") }
        try {
            val around = Uri.parse("file://${context.cacheDir.path}/../files/${other.name}")
            assertNull(readScan(context, Uri.fromFile(other)))
            assertNull(readScan(context, around))
            assertNotNull(other.takeIf { it.exists() })
        } finally {
            other.delete()
        }
        Unit
    }
}
