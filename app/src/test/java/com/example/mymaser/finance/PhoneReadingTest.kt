package com.example.mymaser.finance

import com.example.mymaser.document.ocr.GrayImage
import com.example.mymaser.document.ocr.OnnxTextModels
import com.example.mymaser.document.ocr.glyphsOn
import com.example.mymaser.finance.statement.StatementKind
import com.example.mymaser.finance.statement.SumCheck
import com.example.mymaser.finance.statement.parseStatement
import com.example.mymaser.finance.statement.pictureTable
import java.awt.Color
import java.awt.Font
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.font.TextLayout
import java.awt.image.BufferedImage
import java.io.File
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

private val MODELS = File("src/main/assets/ocr")
private val FINDER = File(MODELS, "ppocrv5_mobile_det.onnx")
private val READER = File(MODELS, "heocr_lines_modern.onnx")

/** A sheet of paper at 200 pixels to an inch, and print of 10 points on it. */
private const val WIDTH = 1_654
private const val HEIGHT = 2_339
private const val PRINT = 28f
private const val LINE = 60f

/** Where each column's right edge is, as Hebrew is printed. */
private val EDGES = listOf(1_540f, 1_300f, 840f, 640f, 420f)
private val TITLES = listOf("תאריך", "תיאור", "חובה", "זכות", "יתרה")

private class Line(val day: Int, val name: String, val out: Long, val income: Long)

private val LINES = listOf(
    Line(1, "משכורת", 0, 1_487_235),
    Line(2, "שופרסל דיל", 41_890, 0),
    Line(3, "העברה לבנק אחר", 125_000, 0),
    Line(5, "ועד בית", 32_000, 0),
    Line(8, "חברת החשמל", 60_743, 0),
    Line(9, "זיכוי מס הכנסה", 0, 81_780),
    Line(12, "קופת חולים", 9_156, 0),
    Line(15, "תרומה", 18_000, 0)
)
private const val OPENING = 1_000_000L

private fun amount(minor: Long) =
    if (minor == 0L) "" else "%,d.%02d".format(minor / 100, minor % 100)

/**
 * The models themselves, on a drawn statement of nobody. They aren't in git, so this is skipped
 * unless `:app:fetchOcrModels` was run.
 */
class PhoneReadingTest {

    private fun page(draw: Graphics2D.() -> Unit): GrayImage {
        val image = BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_BYTE_GRAY)
        image.createGraphics().apply {
            color = Color.WHITE
            fillRect(0, 0, WIDTH, HEIGHT)
            color = Color.BLACK
            font = Font.createFont(Font.TRUETYPE_FONT, File("src/main/res/font/heebo.ttf"))
                .deriveFont(PRINT)
            setRenderingHint(
                RenderingHints.KEY_TEXT_ANTIALIASING,
                RenderingHints.VALUE_TEXT_ANTIALIAS_ON
            )
            draw()
            dispose()
        }
        val shades = image.raster.getSamples(0, 0, WIDTH, HEIGHT, 0, null as FloatArray?)
        return GrayImage(WIDTH, HEIGHT, shades)
    }

    private fun Graphics2D.print(text: String, right: Float, y: Float) {
        if (text.isEmpty()) return
        val layout = TextLayout(text, font, fontRenderContext)
        layout.draw(this, right - layout.advance, y)
    }

    private fun <T> withModels(use: (OnnxTextModels) -> T): T {
        assumeTrue(FINDER.exists() && READER.exists())
        return OnnxTextModels(FINDER.readBytes(), READER.readBytes()).use(use)
    }

    @Test
    fun `a printed Hebrew statement is read whole, and adds up`() {
        val balances = LINES.runningFold(OPENING) { sum, line -> sum + line.income - line.out }
        val page = page {
            print("תנועות בחשבון", EDGES.first(), 200f)
            TITLES.zip(EDGES).forEach { [title, right] -> print(title, right, 320f) }
            LINES.forEachIndexed { index, line ->
                listOf(
                    "%02d/11/2026".format(line.day),
                    line.name,
                    amount(line.out),
                    amount(line.income),
                    amount(balances[index + 1])
                ).zip(EDGES).forEach { [text, right] ->
                    print(text, right, 320f + (index + 1) * LINE)
                }
            }
        }
        val table = withModels { pictureTable(it.glyphsOn(page, 0), pages = 1) }!!
        assertTrue(table.isFromPictures)
        val parsed = parseStatement(table, LocalDate.of(2026, 12, 25), "ILS")!!
        assertEquals(StatementKind.Bank, parsed.kind)
        assertEquals(LINES.map { it.name }, parsed.rows.map { it.description })
        assertEquals(LINES.map { it.income - it.out }, parsed.rows.map { it.amount })
        assertEquals(LINES.map { LocalDate.of(2026, 11, it.day) }, parsed.rows.map { it.day })
        assertEquals(balances.drop(1), parsed.rows.map { it.balance })
        assertEquals(SumCheck.AddsUp, parsed.sums)
        assertEquals(emptyList<String>(), parsed.unread)
    }

    /** Newer versions of ONNX Runtime do, and nothing about reading a statement may be sent. */
    @Test
    fun `what runs the models reports to nobody`() {
        assertThrows(ClassNotFoundException::class.java) {
            Class.forName("ai.onnxruntime.TelemetryInitializer")
        }
    }

    @Test
    fun `there's no table on an empty page`() {
        assertNull(withModels { pictureTable(it.glyphsOn(page {}, 0), pages = 1) })
    }
}
