package com.example.mymaser.finance.scan

import ai.onnxruntime.OrtException
import android.content.res.AssetManager
import android.graphics.Bitmap
import android.util.Log
import com.example.mymaser.document.ocr.GrayImage
import com.example.mymaser.document.ocr.OnnxTextModels
import com.example.mymaser.document.ocr.glyphsOn
import com.example.mymaser.finance.statement.StatementTable
import com.example.mymaser.finance.statement.pictureTable
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private const val TAG = "MyMaserFinance"

/** Where `:app:fetchOcrModels` puts the models; without it the app is built without them. */
private const val MODELS = "ocr"
private const val FINDER = "ppocrv5_mobile_det.onnx"
private const val READER = "heocr_lines_modern.onnx"

/** Whether the app was built with what it takes to read a picture on the phone. */
internal fun hasTextModels(assets: AssetManager): Boolean =
    assets.list(MODELS).orEmpty().toList().containsAll(listOf(FINDER, READER))

/** The table in [pages], read on the phone alone; null when there's none it can read. */
internal suspend fun readPages(assets: AssetManager, pages: List<ScanPage>): StatementTable? =
    withContext(Dispatchers.Default) {
        try {
            // Opened for each reading, as they'd take a lot of memory for as long as they're open.
            OnnxTextModels(assets.bytes(FINDER), assets.bytes(READER)).use { models ->
                val glyphs = pages.flatMapIndexed { index, page ->
                    ensureActive()
                    val picture = page.toBitmap()?.toGray() ?: return@withContext null
                    models.glyphsOn(picture, index) { ensureActive() }
                }
                pictureTable(glyphs, pages.size)
            }
        } catch (e: IOException) {
            Log.w(TAG, "The models can't be opened", e)
            null
        } catch (e: OrtException) {
            Log.w(TAG, "The models can't be run", e)
            null
        }
    }

private fun AssetManager.bytes(name: String): ByteArray =
    open("$MODELS/$name").use { it.readBytes() }

/** How much each color counts in how light something looks. */
private const val RED_SHARE = 0.299f
private const val GREEN_SHARE = 0.587f
private const val BLUE_SHARE = 0.114f

private fun Bitmap.toGray(): GrayImage {
    val colors = IntArray(width * height)
    getPixels(colors, 0, width, 0, 0, width, height)
    val shades = FloatArray(colors.size) {
        val color = colors[it]
        RED_SHARE * (color shr 16 and 0xFF) + GREEN_SHARE * (color shr 8 and 0xFF) +
            BLUE_SHARE * (color and 0xFF)
    }
    return GrayImage(width, height, shades)
}
