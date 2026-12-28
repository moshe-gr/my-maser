package com.example.mymaser.finance

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.mymaser.R
import com.example.mymaser.finance.scan.ScanPage
import com.example.mymaser.finance.scan.readPages
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

private val ROWS = listOf(
    listOf("תאריך", "תיאור", "חובה", "יתרה"),
    listOf("02/11/2026", "חברת החשמל", "418.90", "9,581.10"),
    listOf("05/11/2026", "ועד בית", "320.00", "9,261.10"),
    listOf("09/11/2026", "קופת חולים", "91.56", "9,169.54")
)

/** The models that come with the app, run by the phone's own part of ONNX Runtime. */
@RunWith(AndroidJUnit4::class)
class ReadPagesTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val assets = context.assets

    private fun page(rows: List<List<String>>): ScanPage {
        val bitmap = Bitmap.createBitmap(1_654, 2_339, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.WHITE)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 28f
            textAlign = Paint.Align.RIGHT
            // The same on every phone, whichever fonts it has.
            typeface = context.resources.getFont(R.font.heebo)
        }
        val canvas = Canvas(bitmap)
        rows.forEachIndexed { row, cells ->
            cells.forEachIndexed { column, text ->
                canvas.drawText(text, 1_540f - column * 320, 320f + row * 60, paint)
            }
        }
        val picture = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 90, picture)
        return ScanPage(picture.toByteArray())
    }

    @Test
    fun aPictureIsReadOnThePhone() = runBlocking {
        val table = readPages(assets, listOf(page(ROWS)))!!
        assertTrue(table.isReadOnPhone)
        assertEquals(ROWS.map { it.reversed() }, table.rows)
    }

    @Test
    fun anEmptyPictureHasNoTable() = runBlocking {
        assertNull(readPages(assets, listOf(page(emptyList()))))
    }
}
