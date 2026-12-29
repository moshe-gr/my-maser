package com.example.mymaser.finance

import com.example.mymaser.document.cellsOf
import com.example.mymaser.document.ocr.GrayImage
import com.example.mymaser.document.ocr.OnnxTextModels
import com.example.mymaser.document.ocr.glyphsOn
import com.example.mymaser.document.ocr.turned
import com.example.mymaser.document.ocr.upsideDown
import com.example.mymaser.finance.paper.PaperKind
import com.example.mymaser.finance.paper.PayTotals
import com.example.mymaser.finance.paper.ScheduleCheck
import com.example.mymaser.finance.paper.paperKindOf
import com.example.mymaser.finance.paper.readLoans
import com.example.mymaser.finance.paper.readPayslip
import com.example.mymaser.finance.statement.ParsedStatement
import com.example.mymaser.finance.statement.StatementKind
import com.example.mymaser.finance.statement.StatementTable
import com.example.mymaser.finance.statement.SumCheck
import com.example.mymaser.finance.statement.looksLikeStatement
import com.example.mymaser.finance.statement.parseStatement
import com.example.mymaser.finance.statement.pictureTable
import java.awt.Color
import java.awt.Font
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.font.TextLayout
import java.awt.geom.Line2D
import java.awt.image.BufferedImage
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.runBlocking
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** A sheet of paper at 200 pixels to an inch, and print of 10 points on it. */
private const val WIDTH = 1_654
private const val HEIGHT = 2_339
private const val PRINT = 28f
private const val LINE = 60f

/** Where each column's right edge is, as Hebrew is printed. */
private val EDGES = listOf(1_540f, 1_300f, 840f, 640f, 420f)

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
private val BALANCES = LINES.runningFold(OPENING) { sum, line -> sum + line.income - line.out }

private fun amount(minor: Long) =
    if (minor == 0L) "" else "%,d.%02d".format(Locale.ROOT, minor / 100, minor % 100)

private val STATEMENT = listOf(listOf("תאריך", "תיאור", "חובה", "זכות", "יתרה")) +
    LINES.mapIndexed { index, line ->
        listOf(
            "%02d/11/2026".format(Locale.ROOT, line.day),
            line.name,
            amount(line.out),
            amount(line.income),
            amount(BALANCES[index + 1])
        )
    }

private val CARD = listOf(
    listOf("תאריך עסקה", "שם בית העסק", "סכום עסקה", "סכום חיוב"),
    listOf("03/11/26", "סופר פארם", "84.90", "84.90"),
    listOf("07/11/26", "פז תחנת דלק", "250.00", "250.00"),
    listOf("11/11/26", "AMAZON", "131.45", "131.45"),
    listOf("19/11/26", "מאפיית הכפר", "36.50", "36.50"),
    listOf("23/11/26", "קרן לדוגמה", "180.00", "180.00")
)

private val PAYSLIP = listOf(
    listOf("תלוש שכר לחודש: נובמבר 2026"),
    listOf("סך-כל התשלומים", "10,000.00"),
    listOf("מס הכנסה", "1,000.00"),
    listOf("ביטוח לאומי", "300.00"),
    listOf("מס בריאות", "200.00"),
    listOf("ניכויי חובה-מסים", "1,500.00"),
    listOf("קופות גמל בהסכם", "850.00"),
    listOf("ניכויים אישיים", "0.00"),
    listOf("נטו לתשלום", "7,650.00")
)

private val SCHEDULE = listOf(
    listOf("לוח סילוקין להלוואה"),
    listOf("מס' תשלום", "תאריך", "תשלום", "קרן", "ריבית", "יתרה"),
    listOf("1", "10/01/2026", "1,010.00", "1,000.00", "10.00", "2,000.00"),
    listOf("2", "10/02/2026", "1,006.67", "1,000.00", "6.67", "1,000.00"),
    listOf("3", "10/03/2026", "1,003.33", "1,000.00", "3.33", "0.00")
)

/** The models themselves, on drawn papers of nobody. */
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

    private fun Graphics2D.print(
        rows: List<List<String>>,
        edges: List<Float> = EDGES,
        apart: Float = LINE
    ) = rows.forEachIndexed { index, row ->
        row.zip(edges).filter { it.first.isNotEmpty() }.forEach { [text, right] ->
            val layout = TextLayout(text, font, fontRenderContext)
            layout.draw(this, right - layout.advance, 320f + index * apart)
        }
    }

    /** Each place of the page is taken from [down] below it. */
    private fun GrayImage.moved(down: (x: Int) -> Float) = GrayImage(
        width,
        height,
        FloatArray(shades.size) {
            val from = it / width + down(it % width)
            val row = from.toInt().coerceIn(0, height - 2)
            val part = (from - row).coerceIn(0f, 1f)
            shades[row * width + it % width] * (1 - part) +
                shades[(row + 1) * width + it % width] * part
        }
    )

    /**
     * The page as a camera sees it that isn't right over it: what's on the right gets smaller by
     * [aside] of its size than in the middle, and what's at the bottom by [below]. It's from a
     * little farther away, so that nothing of the page is out of the picture.
     */
    private fun GrayImage.seen(aside: Float, below: Float = 0f): GrayImage = GrayImage(
        width,
        height,
        FloatArray(shades.size) {
            val x = it % width - width / 2f
            val y = it / width - height / 2f
            val far = 1.2f / (1 - aside * x / (width / 2f) - below * y / (height / 2f))
            at(x * far + width / 2f, y * far + height / 2f)
        }
    )

    private fun glyphsOn(page: GrayImage, index: Int = 0) =
        runBlocking { models.glyphsOn(page, index) }

    private fun table(vararg pages: GrayImage): StatementTable? = pictureTable(
        pages.flatMapIndexed { index, page -> glyphsOn(page, index) },
        pages.size
    )

    private fun parsed(table: StatementTable?): ParsedStatement =
        parseStatement(table!!, LocalDate.of(2026, 12, 25), "ILS")!!

    private fun assertWhole(parsed: ParsedStatement) {
        assertEquals(StatementKind.Bank, parsed.kind)
        assertEquals(LINES.map { it.name }, parsed.rows.map { it.description })
        assertEquals(LINES.map { it.income - it.out }, parsed.rows.map { it.amount })
        assertEquals(LINES.map { LocalDate.of(2026, 11, it.day) }, parsed.rows.map { it.day })
        assertEquals(BALANCES.drop(1), parsed.rows.map { it.balance })
        assertEquals(SumCheck.AddsUp, parsed.sums)
        assertEquals(emptyList<String>(), parsed.unread)
    }

    @Test
    fun `a printed Hebrew statement is read whole, and adds up`() {
        val table = table(page { print(STATEMENT) })!!
        assertTrue(table.isFromPictures && table.isReadOnPhone)
        assertEquals(PaperKind.Statement, paperKindOf(table))
        assertWhole(parsed(table))
    }

    @Test
    fun `pictures of statements and loans are told from receipts and payslips`() {
        val letter = listOf(
            listOf("העמדת הלוואה"),
            listOf("סכום ההלוואה", "5,000.00"),
            listOf("שיעור ריבית", "4.25%"),
            listOf("מספר תשלומים", "12")
        )
        val receipt = listOf(
            listOf("קבלה על תרומה מספר 1234"),
            listOf("תאריך", "10/01/2026"),
            listOf("סכום התרומה", "180.00")
        )

        fun isStatement(rows: List<List<String>>) =
            looksLikeStatement(cellsOf(glyphsOn(page { print(rows) })))

        listOf(STATEMENT, CARD, SCHEDULE, letter).forEach { assertTrue("$it", isStatement(it)) }
        listOf(PAYSLIP, receipt).forEach { assertFalse("$it", isStatement(it)) }
    }

    @Test
    fun `a page is read whichever way around it is`() {
        val page = page { print(STATEMENT) }
        listOf(page.turned(), page.upsideDown(), page.turned().upsideDown()).forEach {
            assertWhole(parsed(table(it)))
        }
    }

    @Test
    fun `a page photographed at a tilt keeps its rows`() {
        val page = page { print(STATEMENT) }
        listOf(-0.05f, 0.05f).forEach { tilt ->
            assertWhole(parsed(table(page.moved { x -> (x - WIDTH / 2) * tilt })))
        }
    }

    @Test
    fun `a page photographed from the side keeps its rows`() {
        // All the way down the page, where its lines run up at the top and down at the bottom.
        val rows = List(34) {
            listOf("%02d/11/2026".format(Locale.ROOT, it % 30 + 1), "${100 + it}.50")
        }
        val page = page { print(rows, listOf(1_540f, 420f), apart = 55f) }
        val seen = listOf(-0.15f to 0f, -0.05f to 0.1f, 0.05f to -0.1f, 0.15f to 0f)
        seen.forEach { [aside, below] ->
            assertEquals(
                "$aside, $below",
                rows.map { it.reversed() },
                table(page.seen(aside, below))!!.rows
            )
        }
    }

    @Test
    fun `a statement photographed from the side is read whole`() {
        val page = page { print(STATEMENT) }
        listOf(-0.1f to 0.1f, 0.1f to 0.1f, 0f to -0.1f).forEach { [aside, below] ->
            assertWhole(parsed(table(page.seen(aside, below))))
        }
    }

    @Test
    fun `a whole page photographed from below keeps its columns`() {
        // From one end of the page to the other, the columns get closer by more than half of one.
        var balance = OPENING
        val rows = List(30) {
            val moved = 10_000L + 1_357 * it
            val isIn = it % 5 == 2
            balance += if (isIn) moved else -moved
            listOf(
                "%02d/11/2026".format(Locale.ROOT, it % 28 + 1),
                "חנות",
                if (isIn) "" else amount(moved),
                if (isIn) amount(moved) else "",
                amount(balance)
            )
        }
        val page = page { print(listOf(STATEMENT.first()) + rows, apart = 58f) }
        listOf(0f to 0.13f, 0f to -0.13f, 0.1f to 0.1f).forEach { [aside, below] ->
            assertEquals(
                "$aside, $below",
                (listOf(STATEMENT.first()) + rows).map { it.reversed() },
                table(page.seen(aside, below))!!.rows
            )
        }
    }

    @Test
    fun `a curled page keeps its rows`() {
        val page = page { print(STATEMENT) }
        // Most of what's between two lines.
        listOf(-50f, -35f, 35f, 50f).forEach { curl ->
            assertWhole(parsed(table(page.moved { curl * sin(it * PI.toFloat() / WIDTH) })))
        }
    }

    @Test
    fun `a crowded page keeps its rows, though it's bent and at a tilt`() {
        val rows =
            List(45) { listOf("%02d/11/2026".format(Locale.ROOT, it % 30 + 1), "${100 + it}.50") }
        val page = page { print(rows, listOf(1_540f, 420f), apart = 42f) }
        listOf(-30f to 0.03f, 30f to 0.03f, 30f to -0.03f, 0f to 0f).forEach { [curl, tilt] ->
            val moved = page.moved { curl * sin(it * PI.toFloat() / WIDTH) + it * tilt }
            assertEquals(rows.map { it.reversed() }, table(moved)!!.rows)
        }
    }

    @Test
    fun `long lines on a curled page are read along their bend`() {
        val text = "התרומה מוכרת לענין זיכוי ממס לפי סעיף 46 לפקודת מס הכנסה"
        val rows = listOf(1, 2, 3).map { listOf("$it. $text") }
        val page = page { print(rows) }.moved { 60 * sin(it * PI.toFloat() / WIDTH) }
        val read = glyphsOn(page)
        val letters = text.count { !it.isWhitespace() } + 2
        assertEquals(List(3) { letters }, read.groupBy { it.y }.map { it.value.size })
    }

    @Test
    fun `a statement goes on over two pages`() {
        val pages = STATEMENT.drop(1).chunked(4).map { rows ->
            page { print(listOf(STATEMENT.first()) + rows) }
        }
        assertWhole(parsed(table(*pages.toTypedArray())))
    }

    /** The statement on two pages, with titles only on the first and [draw] placing the second. */
    private fun goingOn(rows: Int = 4, draw: Graphics2D.(List<List<String>>) -> Unit) = table(
        page { print(STATEMENT.take(1 + rows)) },
        page { draw(STATEMENT.drop(1 + rows)) }
    )!!

    @Test
    fun `a page that goes on without titles is read by its columns, wherever it is in its photo`() {
        assertWhole(parsed(goingOn { print(it, EDGES.map { edge -> edge - 85 }) }))
        assertWhole(parsed(goingOn { print(it, EDGES.map { edge -> edge + 85 }) }))
        // From closer, and from farther away.
        assertWhole(
            parsed(
                goingOn {
                    scale(1.06, 1.06)
                    print(it, EDGES.map { edge -> edge - 90 })
                }
            )
        )
        assertWhole(
            parsed(
                goingOn {
                    scale(0.88, 0.88)
                    print(it)
                }
            )
        )
        // Nothing came in on the first page, so its column of that is empty.
        val table = goingOn(rows = 5) { print(it, EDGES.map { edge -> edge - 85 }) }
        assertWhole(parsed(table))
        assertEquals(emptyList<Int>() to emptyList<Int>(), table.pagesApart to table.emptyPages)
    }

    @Test
    fun `a page whose columns are elsewhere isn't read under the titles of the one before`() {
        // Each amount is where another one's column is on the first page.
        val edges = listOf(1_540f, 1_300f, 740f, 530f, 250f)
        val table = goingOn { print(it, edges) }
        assertEquals(listOf(2), table.pagesApart)
        val parsed = parsed(table)
        assertEquals(LINES.take(4).map { it.name }, parsed.rows.map { it.description })
        assertEquals(4, parsed.unread.size)
        // The rest adds up, and says nothing of the whole.
        assertEquals(SumCheck.None to null, parsed.sums to parsed.closing)
    }

    @Test
    fun `a page with nothing on it is told of`() {
        val table = table(page { print(STATEMENT) }, page {})!!
        assertEquals(listOf(2), table.emptyPages)
        val parsed = parsed(table)
        assertEquals(LINES.size, parsed.rows.size)
        assertEquals(SumCheck.None, parsed.sums)
    }

    @Test
    fun `a card's purchases are read out of a table with lines around its cells`() {
        val edges = listOf(1_540f, 1_250f, 760f, 460f)
        val table = table(
            page {
                print(CARD, edges)
                for (row in 0..CARD.size) {
                    val y = 320f + (row - 0.65f) * LINE
                    draw(Line2D.Float(200f, y, 1_560f, y))
                }
                (edges.map { it + 20 } + 200f).forEach { x ->
                    draw(Line2D.Float(x, 320f - 0.65f * LINE, x, 320f + (CARD.size - 0.65f) * LINE))
                }
            }
        )
        val parsed = parsed(table)
        assertEquals(StatementKind.Card, parsed.kind)
        assertEquals(CARD.drop(1).map { it[1] }, parsed.rows.map { it.description })
        assertEquals(
            listOf(-8_490L, -25_000L, -13_145L, -3_650L, -18_000L),
            parsed.rows.map { it.amount }
        )
        assertEquals(emptyList<String>(), parsed.unread)
    }

    @Test
    fun `a payslip is taken for one, and gives the pay and the taxes`() {
        val table = table(page { print(PAYSLIP, listOf(1_540f, 700f)) })!!
        assertEquals(PaperKind.Payslip, paperKindOf(table))
        val read = readPayslip(table.paper)!!
        assertEquals(YearMonth.of(2026, 11), read.month)
        assertEquals(1_000_000L to 765_000L, read.gross to read.net)
        assertEquals(
            listOf(100_000L, 30_000L, 20_000L),
            listOf(read.incomeTax, read.nationalInsurance, read.healthTax)
        )
        assertEquals(PayTotals(235_000, 150_000, 85_000), read.totals)
    }

    @Test
    fun `a loan's payments are read, and add up`() {
        val edges = listOf(1_540f, 1_300f, 1_050f, 850f, 650f, 450f)
        val table = table(page { print(SCHEDULE, edges) })!!
        assertEquals(PaperKind.Loan, paperKindOf(table))
        val schedule = readLoans(table.paper)!!.loans.single().schedule!!
        assertEquals(300_000L, schedule.opening)
        assertEquals(3 to 0, schedule.payments.size to schedule.unread)
        assertEquals(ScheduleCheck.AddsUp, schedule.check)
    }

    @Test
    fun `a loan's payments go on over a page without titles only by their columns`() {
        val edges = listOf(1_540f, 1_300f, 1_050f, 850f, 650f, 450f)

        fun schedule(moved: List<Float>) = readLoans(
            table(
                page { print(SCHEDULE.take(4), edges) },
                page { print(SCHEDULE.drop(4), moved) }
            )!!.paper
        )!!.loans.single().schedule!!
        val near = schedule(edges.map { it - 100 })
        assertEquals(3 to 0, near.payments.size to near.unread)
        assertEquals(ScheduleCheck.AddsUp, near.check)
        val other = schedule(listOf(1_540f, 1_300f, 1_140f, 940f, 740f, 540f))
        assertEquals(2 to 1, other.payments.size to other.unread)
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
        assertNull(table(page {}))
    }

    companion object {
        private val models by lazy {
            val folder = File(System.getProperty("ocrModels")!!)
            OnnxTextModels.open(
                File(folder, "ppocrv5_mobile_det.onnx").readBytes(),
                File(folder, "heocr_lines_modern.onnx").readBytes()
            )
        }

        @JvmStatic
        @AfterClass
        fun close() = models.close()
    }
}
