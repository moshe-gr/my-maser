package com.example.mymaser.ai.reading

import com.example.mymaser.ai.gemini.AiInput
import com.example.mymaser.document.LayoutLesson
import com.example.mymaser.document.LearnedLayout
import com.example.mymaser.document.MIME_PDF
import com.example.mymaser.document.PdfCell
import com.example.mymaser.document.PdfGlyph
import com.example.mymaser.document.PdfOpen
import com.example.mymaser.document.PdfUnlocker
import com.example.mymaser.document.after
import com.example.mymaser.document.cellsOf
import com.example.mymaser.preferences.MaserBasis
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val CHARITY = "Example Fund"

/** A line of cells, each at its own x. */
private fun line(y: Float, vararg cells: Pair<Float, String>) = cells.map { [x, text] ->
    PdfCell(page = 1, left = x, right = x + text.length * 5, y = y, text = text)
}

private fun receiptPage(
    amount: String,
    date: String,
    number: String,
    name: String = CHARITY,
    paid: String = amount,
    extra: List<PdfCell> = emptyList()
) = line(20f, 20f to name, 300f to "Thank you for your gift") +
    line(40f, 20f to "Receipt no. $number of $date") +
    line(80f, 20f to "Method", 150f to "Paid on", 300f to "Paid") +
    line(95f, 20f to "Card", 150f to date, 300f to "₪$paid") +
    line(140f, 20f to "Total", 300f to "₪$amount") + extra

private fun donation(
    amount: Double,
    date: LocalDate,
    receipt: String?,
    name: String = CHARITY,
    currency: String = "ILS"
) = DocumentEntry(
    isDonation = true,
    name = name,
    amount = amount,
    currency = currency,
    date = date,
    receipt = receipt
)

private val FIRST = receiptPage("180.00", "05/03/2026", "4101")
private val FIRST_ENTRY = donation(180.0, LocalDate.of(2026, 3, 5), "4101")
private val SECOND = receiptPage("1,250.00", "17/04/2026", "4377")
private val SECOND_ENTRY = donation(1250.0, LocalDate.of(2026, 4, 17), "4377")
private val THIRD = receiptPage("75.50", "02/06/2026", "5012")

class LearnedLayoutsTest {

    private fun seen(
        page: List<PdfCell>,
        entry: DocumentEntry,
        basis: MaserBasis = MaserBasis.Net
    ) = layoutOf(page, entry, basis)!!

    private fun learned(vararg seen: LearnedLayout): List<LearnedLayout> =
        emptyList<LearnedLayout>()
            .after(seen.map { LayoutLesson(it, wasRight = true, wasOnPhone = false) })

    private val trusted = learned(seen(FIRST, FIRST_ENTRY), seen(SECOND, SECOND_ENTRY))

    private fun read(page: List<PdfCell>, layouts: List<LearnedLayout> = trusted) =
        readLearnedDocument(page, layouts)?.copy(layout = null)

    @Test
    fun `the third document of a kind is read on the phone`() {
        assertNull(read(SECOND, learned(seen(FIRST, FIRST_ENTRY))))
        assertEquals(donation(75.5, LocalDate.of(2026, 6, 2), "5012"), read(THIRD))
    }

    @Test
    fun `the same document twice doesn't count as two`() {
        val layouts = learned(seen(FIRST, FIRST_ENTRY), seen(FIRST, FIRST_ENTRY))
        assertFalse(layouts.single().isTrusted)
    }

    @Test
    fun `another organisation, currency or kind of document is left to Gemini`() {
        assertNull(read(receiptPage("75.50", "02/06/2026", "5012", name = "Another Fund")))
        assertNull(read(THIRD.map { it.copy(text = it.text.replace('₪', '$')) }))
        assertNull(read(THIRD.filterNot { it.text == "Method" }))
        assertNull(read(THIRD + line(200f, 20f to "This receipt was cancelled")))
        assertNull(read(emptyList()))
    }

    @Test
    fun `money given back isn't read as a donation`() {
        listOf("-75.50", "75.50-", "(75.50)", "−75.50").forEach {
            assertNull(it, read(receiptPage(it, "02/06/2026", "5012")))
        }
        listOf("₪75-", "(₪75)", "75 ₪-").forEach {
            assertNull(it, read(THIRD + line(200f, 20f to it)))
        }
        listOf("₪75", "75 ₪").forEach {
            assertNotNull(it, read(THIRD + line(200f, 20f to it)))
        }
        val refund = FIRST + line(200f, 20f to "-₪20")
        assertNull(layoutOf(refund, FIRST_ENTRY, MaserBasis.Net))
        // Dashes that aren't a minus.
        val dashes = line(200f, 20f to "2026-06-02", 200f to "03-1234567", 300f to "Total - 75.50")
        assertNotNull(read(THIRD + dashes))
    }

    @Test
    fun `a long statement isn't looked through`() {
        val long = THIRD + List(2_000) { line(300f + it, 20f to "Row") }.flatten()
        assertNull(read(long))
        assertNull(layoutOf(long, FIRST_ENTRY, MaserBasis.Net))
    }

    @Test
    fun `a layout in use stays when others make it full`() {
        val used = readLearnedDocument(THIRD, trusted)!!.layout!!
        val others = (1..50).map { used.copy(name = "other $it", confirmations = 1) }
        val right = LayoutLesson(used, wasRight = true, wasOnPhone = true)
        val full = (trusted + others.take(49)).after(listOf(right))
        assertEquals(used, full.last())
        val seen = LayoutLesson(others.last(), wasRight = true, wasOnPhone = false)
        assertTrue(used in full.after(listOf(seen)))
        assertEquals(50, full.after(listOf(seen)).size)
    }

    @Test
    fun `places that agreed so far but don't now leave the document to Gemini`() {
        assertNull(read(receiptPage("75.50", "02/06/2026", "5012", paid = "60.00")))
        val twoTotals = line(160f, 20f to "Total", 300f to "₪75.50")
        assertNull(read(receiptPage("75.50", "02/06/2026", "5012", extra = twoTotals)))
        val twoPayments = line(110f, 150f to "03/06/2026", 300f to "₪20.00")
        assertNull(read(receiptPage("75.50", "02/06/2026", "5012", extra = twoPayments)))
    }

    @Test
    fun `a place that only happened to match is dropped by the next document`() {
        val part = receiptPage("300.00", "17/04/2026", "4377", paid = "100.00")
        val layouts = learned(
            seen(FIRST, FIRST_ENTRY),
            seen(part, donation(300.0, LocalDate.of(2026, 4, 17), "4377"))
        )
        val next = receiptPage("500.00", "02/06/2026", "5012", paid = "250.00")
        assertEquals(500.0, read(next, layouts)?.amount)
    }

    @Test
    fun `a document that doesn't agree starts a layout of its own`() {
        val changed = line(20f, 20f to CHARITY) + line(60f, 20f to "Sum", 90f to "₪90") +
            line(80f, 20f to "Day", 90f to "01/05/2026") + line(100f, 20f to "Number", 90f to "77")
        val layouts = trusted + learned(
            seen(changed, donation(90.0, LocalDate.of(2026, 5, 1), "77"))
        )
        assertEquals(2, layouts.size)
        assertNull(read(changed, layouts))
        assertNotNull(read(THIRD, layouts))
    }

    @Test
    fun `a misreading isn't learned, and one by the phone is unlearned`() {
        val layout = seen(FIRST, FIRST_ENTRY)
        val byGemini = LayoutLesson(layout, wasRight = false, wasOnPhone = false)
        assertEquals(emptyList<LearnedLayout>(), emptyList<LearnedLayout>().after(listOf(byGemini)))
        assertEquals(trusted, trusted.after(listOf(byGemini)))

        val used = readLearnedDocument(THIRD, trusted)!!.layout!!
        val right = LayoutLesson(used, wasRight = true, wasOnPhone = true)
        assertEquals(trusted, trusted.after(listOf(right)))
        assertEquals(
            emptyList<LearnedLayout>(),
            trusted.after(listOf(right.copy(wasRight = false)))
        )
    }

    @Test
    fun `nothing is learned when something Gemini found isn't on the page, or it may be dues`() {
        val date = LocalDate.of(2026, 3, 5)
        assertNull(layoutOf(FIRST, donation(181.0, date, "4101"), MaserBasis.Net))
        assertNull(layoutOf(FIRST, donation(180.0, date.plusDays(1), "4101"), MaserBasis.Net))
        assertNull(layoutOf(FIRST, donation(180.0, date, "9999"), MaserBasis.Net))
        assertNull(layoutOf(FIRST, donation(180.0, date, "4101", "Someone Else"), MaserBasis.Net))
        assertNull(layoutOf(FIRST, FIRST_ENTRY.copy(date = null), MaserBasis.Net))
        val dues = FIRST + line(200f, 20f to "שכר לימוד")
        assertNull(layoutOf(dues, FIRST_ENTRY, MaserBasis.Net))
    }

    private fun payslip(gross: String, net: String, month: String) =
        line(20f, 400f to "חברת הדוגמה בע\"מ") + line(40f, 300f to "תלוש שכר לחודש $month") +
            line(80f, 300f to gross, 400f to "סה\"כ ברוטו") +
            line(100f, 300f to net, 400f to "נטו לתשלום")

    private fun pay(gross: Double, net: Double, month: YearMonth) = DocumentEntry(
        isDonation = false,
        name = "חברת הדוגמה בע\"מ",
        amount = net,
        gross = gross,
        net = net,
        currency = "ILS",
        payMonth = month
    )

    private fun payLayouts(basis: MaserBasis) = learned(
        seen(
            payslip("10,000.00", "7,900.00", "ינואר 2026"),
            pay(10_000.0, 7_900.0, YearMonth.of(2026, 1)),
            basis
        ),
        seen(
            payslip("10,400.00", "8,100.00", "פברואר 2026"),
            pay(10_400.0, 8_100.0, YearMonth.of(2026, 2)),
            basis
        )
    )

    @Test
    fun `a payslip gives only the pay that was confirmed, and its month`() {
        val march = payslip("11,000.00", "8,500.00", "מרץ 2026")
        val net = read(march, payLayouts(MaserBasis.Net))!!
        assertEquals(8_500.0, net.net)
        assertNull(net.gross)
        assertEquals(YearMonth.of(2026, 3), net.payMonth)
        assertEquals("חברת הדוגמה בע\"מ", net.name)
        assertEquals(11_000.0, read(march, payLayouts(MaserBasis.Gross))?.gross)
        assertTrue(payLayouts(MaserBasis.Net).none { it.suits(MaserBasis.Gross) })
    }

    @Test
    fun `layouts survive storage, without any of the document's words or values`() {
        val json = layoutsToJson(trusted)
        assertEquals(trusted, layoutsFromJson(json))
        listOf(CHARITY, "Total", "1250", "1,250", "4377", "2026").forEach {
            assertFalse(it, it in json)
        }
        listOf(null, "", "not json", "{}", """{"version":9,"layouts":[]}""").forEach {
            assertEquals(emptyList<LearnedLayout>(), layoutsFromJson(it))
        }
        assertEquals(
            emptyList<LearnedLayout>(),
            layoutsFromJson("""{"version":1,"layouts":[{}]}""")
        )
    }

    @Test
    fun `an entry waiting for review keeps what can be learned from it`() {
        val reply = """{"entries":[{"kind":"donation","name":"$CHARITY","amount":180,
            "currency":"ILS","date":"2026-03-05","receiptNumber":"4101"}]}"""
        val today = LocalDate.of(2026, 7, 1)
        val entries = parseExtraction(reply, MaserBasis.Net, "ILS", today, page = FIRST)!!
        assertEquals(seen(FIRST, FIRST_ENTRY), entries.single().layout)
        assertEquals(entries, entriesFromJson(entriesToJson(entries)))
        assertNull(parseExtraction(reply, MaserBasis.Net, "ILS", today)!!.single().layout)
    }

    private fun glyphs(cells: List<PdfCell>) = cells.flatMap { cell ->
        cell.text.mapIndexed { index, char ->
            PdfGlyph(cell.page, cell.left + index * 5, cell.y, 5f, char.toString())
        }
    }

    @Test
    fun `a learned document doesn't speak for a statement put with it`() {
        val statement = Page().apply {
            left(2, 40f, 100f, "Account statement")
            listOf("01/12/2026", "02/12/2026", "03/12/2026").forEachIndexed { index, day ->
                left(2, 60f + index * 15, 100f, day)
                left(2, 60f + index * 15, 300f, "50.00")
            }
        }.glyphs
        val both = glyphs(THIRD) + statement
        assertEquals(setOf(1), knownPages(cellsOf(both), trusted))
        val unlocker = object : PdfUnlocker {
            override fun open(bytes: ByteArray, passwords: List<String>) = PdfOpen.NotLocked()

            override fun read(bytes: ByteArray) = PdfOpen.Text("Total: 75.50", both)
        }
        val file = AiInput.File(byteArrayOf(1), MIME_PDF)
        val held =
            unlockPdfs(listOf(file), unlocker, emptyList(), redactAll = true, layouts = trusted)
        assertEquals(listOf(file), held.statements)
        assertTrue(held.inputs.isEmpty() && held.entries.isEmpty())
    }

    @Test
    fun `a learned document isn't sent, unless the user wants Gemini to read it`() {
        val unlocker = object : PdfUnlocker {
            override fun open(bytes: ByteArray, passwords: List<String>) = PdfOpen.NotLocked()

            override fun read(bytes: ByteArray) =
                PdfOpen.Text(THIRD.joinToString("\n") { it.text }, glyphs(THIRD))
        }
        val file = AiInput.File(byteArrayOf(1), MIME_PDF)

        fun open(readHere: Boolean, layouts: List<LearnedLayout>) = unlockPdfs(
            listOf(file),
            unlocker,
            emptyList(),
            redactAll = true,
            readHere = readHere,
            layouts = layouts
        )

        val here = open(readHere = true, layouts = trusted)
        assertEquals(emptyList<AiInput>(), here.inputs)
        assertEquals(75.5, here.entries.single().amount)

        val withGemini = open(readHere = false, layouts = trusted)
        assertEquals(1, withGemini.inputs.size)
        assertEquals(emptyList<DocumentEntry>(), withGemini.entries)
        assertEquals(
            cellsOf(glyphs(THIRD)).map { it.copy(glyphs = emptyList()) },
            withGemini.page
        )
        assertEquals(1, open(readHere = true, layouts = emptyList()).inputs.size)
    }
}
