package com.example.mymaser.finance

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.media.ExifInterface
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.mymaser.ai.MAX_FILE_BYTES
import com.example.mymaser.finance.scan.PageCover
import com.example.mymaser.finance.scan.PagePoint
import com.example.mymaser.finance.scan.ScanPage
import com.example.mymaser.finance.scan.covered
import com.example.mymaser.finance.scan.scanPages
import com.example.mymaser.finance.scan.toBitmap
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
        val page = checkNotNull(scanPages(listOf(jpeg(twoColors(6_000, 3_000))))).single()
        val bitmap = checkNotNull(page.toBitmap())
        assertEquals(2_400 to 1_200, bitmap.width to bitmap.height)
        assertNull(page.covered(emptyList(), limit = 100))
    }

    @Test
    fun aPdfOfPicturesIsReadPageByPage() {
        val pdf = PdfDocument()
        repeat(12) { index ->
            val page = pdf.startPage(PdfDocument.PageInfo.Builder(595, 842, index + 1).create())
            page.canvas.drawBitmap(twoColors(595, 842), 0f, 0f, null)
            pdf.finishPage(page)
        }
        val bytes = ByteArrayOutputStream().also(pdf::writeTo).toByteArray()
        pdf.close()
        val pages = checkNotNull(scanPages(listOf(bytes)))
        // One more than may be sent, to tell there are too many.
        assertEquals(11, pages.size)
        val bitmap = checkNotNull(pages.first().toBitmap())
        assertEquals(2_400, bitmap.height)
        assertColor(Color.RED, bitmap, 800, 300)
        assertColor(Color.BLUE, bitmap, 800, 2_300)
    }

    @Test
    fun whatCannotBeOpenedIsNoPage() {
        assertNull(scanPages(listOf("%PDF-1.4 damaged".toByteArray())))
        assertNull(scanPages(listOf(jpeg(twoColors(20, 20)).copyOf(200))))
        assertNull(scanPages(listOf(jpeg(twoColors(20, 20)), ByteArray(40))))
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
