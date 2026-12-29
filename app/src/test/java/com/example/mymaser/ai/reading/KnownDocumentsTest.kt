package com.example.mymaser.ai.reading

import com.example.mymaser.ai.gemini.AiInput
import com.example.mymaser.document.MIME_PDF
import com.example.mymaser.document.PdfGlyph
import com.example.mymaser.document.PdfOpen
import com.example.mymaser.document.PdfUnlocker
import com.example.mymaser.document.UNREAD_GLYPH
import com.example.mymaser.document.cellsOf
import com.example.mymaser.finance.paper.PayTotals
import com.example.mymaser.finance.paper.paperOf
import com.example.mymaser.finance.paper.readPayslip
import com.example.mymaser.finance.statement.looksLikeStatement
import com.example.mymaser.preferences.MaserBasis
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun receipt(
    total: String = "₪180.00",
    payments: List<String> = listOf("₪180.00"),
    purpose: String = "קרן בניין",
    legal: String? = "למוסד אישור מס הכנסה לענין תרומות לפי סעיף 46 לפקודה"
) = Page().apply {
    right(1, 30f, 580f, "בית חסד לדוגמה (ע\"ר)")
    right(1, 44f, 580f, "עמותה רשומה: 580000001")
    right(1, 56f, 580f, "הדקל 5, חיפה")
    right(1, 134f, 580f, "לכבוד: ישראלי ישראל")
    left(1, 134f, 15f, "[מקור]")
    left(1, 149f, 15f, "תאריך: 03/02/2026")
    center(1, 218f, 300f, "קבלה על תרומה מספר 1234567")
    center(1, 234f, 300f, purpose)
    left(1, 268f, 44f, "סכום")
    left(1, 268f, 452f, "אמצעי תשלום")
    left(1, 268f, 536f, "תאריך")
    payments.forEachIndexed { index, amount ->
        left(1, 287f + index * 5, 44f, amount)
        left(1, 287f + index * 5, 463f, "כרטיס אשראי")
        left(1, 287f + index * 5, 526f, "02/02/2026")
    }
    left(1, 306f, 44f, "סה\"כ: $total")
    legal?.let { right(1, 392f, 580f, it) }
}.glyphs

private fun payslip(net: String = "7,700.50", employer: String = "מפעלי דוגמה") = Page().apply {
    left(1, 53f, 330f, "מפעלי דוגמה , ת.ד.12 חיפה")
    // Right-aligned with the employer above it.
    right(1, 65f, glyphs.maxOf { it.x + it.width }, "תיק ניכויים: 900000001")
    left(1, 55f, 29f, "ריכוז הנתונים בתלוש שכר זה")
    right(1, 88f, 540f, "תלוש שכר לחודש:")
    right(1, 88f, 450f, "נובמבר 2026")
    listOf(
        "10,000.00" to "סך-כל התשלומים",
        "1,500.00" to "ניכויי חובה-מסים",
        "600.00" to "קופות גמל בהסכם",
        "7,900.00" to "שכר נטו",
        "199.50" to "ניכויים אישיים",
        net to "נטו לתשלום"
    ).forEachIndexed { index, [amount, label] ->
        right(1, 80f + index * 10, 90f, amount)
        right(1, 80f + index * 10, 215f, label)
    }
    right(2, 60f, 580f, employer)
}.glyphs

private class Row(
    val y: Float,
    val amount: String,
    val name: List<String>,
    val receipt: List<String>,
    val type: String = "תרומה"
)

private fun taxReport(
    total: String = "₪ 1,834",
    cancelled: String = "₪ 0",
    type: String = "תרומה"
) = Page().apply {
    center(1, 72f, 300f, "ריכוז תרומות לשנת מס 2026")
    center(1, 115f, 350f, "מספר זהות")
    center(1, 133f, 350f, "123456782")
    listOf(300f to total, 440f to cancelled, 555f to total).forEach { [x, amount] ->
        center(1, 238f, x, amount)
    }
    center(1, 470f, 85f, "סכום")
    center(1, 470f, 172f, "סוג")
    center(1, 474f, 216f, "קבלה")
    center(1, 474f, 261f, "הקצאה")
    center(1, 470f, 434f, "שם העמותה")
    center(1, 474f, 493f, "הקצאה")
    center(1, 474f, 553f, "תרומה")

    fun table(page: Int, rows: List<Row>) = rows.forEach { row ->
        center(page, row.y, 85f, row.amount)
        center(page, row.y, 172f, row.type)
        row.receipt.forEachIndexed { index, line ->
            center(page, row.y + (index - (row.receipt.size - 1) / 2f) * 10, 216f, line)
        }
        center(page, row.y, 261f, "77")
        center(page, row.y, 316f, "ישראל")
        row.name.forEachIndexed { index, line ->
            center(page, row.y + (index - (row.name.size - 1) / 2f) * 10, 434f, line)
        }
        center(page, row.y, 493f, "11/02/2026")
        center(page, row.y, 553f, "10/02/2026")
    }
    table(
        1,
        listOf(
            Row(500f, "1,000", listOf("בית חסד", "לדוגמה", "(ע\"ר)"), listOf("5000001")),
            Row(525f, "180", listOf("קופת", "צדקה"), listOf("RC26", "0201"), type),
            Row(545f, "50", listOf("ישיבת", "דוגמה"), listOf("77"))
        )
    )
    // The rest of the last page's name comes before this page's first row.
    center(2, 60f, 434f, "לצעירים")
    center(2, 70f, 434f, "ולמתמיד")
    center(2, 80f, 434f, "ים בארץ י")
    table(2, listOf(Row(100f, "603", listOf("קרן", "אור"), listOf("78"))))
}.glyphs

class KnownDocumentsTest {

    private fun read(glyphs: List<PdfGlyph>) = readKnownDocument(cellsOf(glyphs))

    @Test
    fun `cells keep Hebrew, numbers and brackets the right way round`() {
        val page = Page().apply {
            right(1, 10f, 500f, "קרן (אור) 12/2026 סך 1,180.50")
            left(1, 10f, 20f, "₪50.00")
        }
        assertEquals(
            listOf("₪50.00", "קרן (אור) 12/2026 סך 1,180.50"),
            cellsOf(page.glyphs).map { it.text }
        )
    }

    @Test
    fun `a donation receipt is read`() {
        assertEquals(
            DocumentEntry(
                isDonation = true,
                name = "בית חסד לדוגמה (ע\"ר)",
                amount = 180.0,
                currency = "ILS",
                date = LocalDate.of(2026, 2, 2),
                taxCredit = true,
                receipt = "1234567"
            ),
            read(receipt())?.single()
        )
        assertFalse(read(receipt(legal = null))!!.single().taxCredit)
    }

    @Test
    fun `a receipt that's in any way unclear is left to the model`() {
        assertNull(read(receipt(total = "₪360.00")))
        assertNull(read(receipt(total = "₪360.00", payments = listOf("₪180.00", "₪180.00"))))
        assertNull(read(receipt(purpose = "שכר לימוד")))
        assertNull(read(receipt(purpose = "מבוטל")))
        assertNull(read(receipt(purpose = "Cancelled")))
        assertNull(read(receipt(legal = "למוסד אין אישור לפי סעיף 46")))
        assertNull(read(emptyList()))
        assertNull(read(Page().apply { left(1, 10f, 10f, "Total 180.00") }.glyphs))
    }

    @Test
    fun `a payslip gives the pay the user counts, dated by its month`() {
        val entries = read(payslip()).orEmpty()
        val entry = entries.single()
        assertEquals("מפעלי דוגמה", entry.name)
        assertEquals(YearMonth.of(2026, 11), entry.payMonth)

        fun amount(basis: MaserBasis) =
            entries.toExtracted(basis, "USD", LocalDate.of(2026, 12, 23)).single()
        assertEquals(7_700.50, amount(MaserBasis.Net).amount, 0.0)
        assertEquals(10_000.0, amount(MaserBasis.Gross).amount, 0.0)
        assertEquals("ILS", amount(MaserBasis.Net).currency)
        assertEquals(LocalDate.of(2026, 11, 30), amount(MaserBasis.Net).date)
        assertTrue(amount(MaserBasis.Net).dateEstimated)
    }

    @Test
    fun `a payslip that doesn't add up, or whose employer isn't sure, is left to the model`() {
        assertNull(read(payslip(net = "7,900.50")))
        assertNull(read(payslip(employer = "מפעל אחר")))
    }

    @Test
    fun `several payslips in one file are left to the model`() {
        val second = payslip().filter { it.page == 1 }.map { it.copy(page = 3) }
        assertNull(read(payslip() + second))
    }

    @Test
    fun `the tax authority's report is read row by row`() {
        val donations = readTaxReport(cellsOf(taxReport()))!!.donations
        assertEquals(listOf(1000.0, 180.0, 50.0, 603.0), donations.map { it.amount })
        assertEquals(listOf("5000001", "RC260201", "77", "78"), donations.map { it.receipt })
        assertEquals(
            // The last word of a long name may be cut, so it's left out.
            listOf(
                "בית חסד לדוגמה (ע\"ר)",
                "קופת צדקה",
                "ישיבת דוגמה לצעירים ולמתמיד ים בארץ",
                "קרן אור"
            ),
            donations.map { it.name }
        )
        assertTrue(donations.all { it.taxCredit && it.date == LocalDate.of(2026, 2, 10) })
    }

    @Test
    fun `a report with cancelled donations or another total is left to the model`() {
        assertNull(read(taxReport(total = "₪ 2,834")))
        assertNull(read(taxReport(cancelled = "₪ 180")))
        assertNull(read(taxReport(type = "ביטול")))
    }

    private class FakeUnlocker(private val contents: Map<Byte, List<PdfGlyph>>) : PdfUnlocker {
        override fun open(bytes: ByteArray, passwords: List<String>) = PdfOpen.NotLocked()

        override fun read(bytes: ByteArray) =
            PdfOpen.Text("Total: 77.00", contents[bytes.single()].orEmpty())
    }

    private val unlocker = FakeUnlocker(mapOf(1.toByte() to receipt(), 2.toByte() to taxReport()))
    private val receiptPdf = AiInput.File(byteArrayOf(1), MIME_PDF)
    private val reportPdf = AiInput.File(byteArrayOf(2), MIME_PDF)
    private val otherPdf = AiInput.File(byteArrayOf(3), MIME_PDF)

    private fun prepare(vararg inputs: AiInput, redactAll: Boolean = true) =
        unlockPdfs(inputs.toList(), unlocker, emptyList(), redactAll = redactAll)

    @Test
    fun `documents read on the phone aren't sent, the others are`() {
        val prepared = prepare(receiptPdf, otherPdf)
        assertEquals(listOf(180.0), prepared.entries.map { it.amount })
        assertTrue((prepared.inputs.single() as AiInput.Text).text.contains("77.00"))
    }

    @Test
    fun `a message goes with its documents, unless it states an amount`() {
        listOf(
            "Receipt attached",
            "קבלה מספר 1234567 מצורפת",
            "Thank you for your donation!\nDate: 5.3.2026",
            "תודה על תרומתך, קבלה על תרומה מספר 1234567, לפי סעיף 46 בשנת 2026",
            "Your receipt for the year 2026 is attached. © 2026",
            "Receipt attached. Sent on 2026-03-05 at 10:30, tel. 03-1234567, 35% back"
        ).forEach {
            val covered = prepare(AiInput.Text(it), receiptPdf)
            assertTrue(it, covered.inputs.isEmpty())
            assertEquals(it, 1, covered.entries.size)
        }
        // Even the receipt's own amount, ₪180: another donation may be as much.
        listOf(
            "₪180 and also ₪50",
            "Receipt attached. Also gave 500 to Ezer Mizion",
            "מצורפת קבלה. תרמתי גם 500 לעזר מציון",
            "Receipt attached. Gave 180 to Fund B too",
            "Receipt attached. Gave 180.5 to Fund B",
            "Receipt attached. Fund B got a hundred shekels",
            "קבלה מצורפת. נתתי 180 לקרן אחרת",
            "Receipt for Fund A attached. Thank you for your donation to Fund B: ₪180.",
            "Thank you for your donation of ₪180 on 5/3/2026. " +
                "Thank you for your donation of ₪180 on 6/3/2026.",
            "תודה על תרומתך ₪180, הקבלה מצורפת",
            // It may be a year or an amount.
            "Receipt attached. I also donated 2026 to Fund B.",
            "Receipt attached. I donated:500 to Fund B.",
            "Receipt attached. I donated:180.5 to Fund B.",
            "Receipt attached. Fund B-500",
            "Receipt attached. Fund B and Fund C got 100/200"
        ).forEach {
            val sent = prepare(AiInput.Text(it), receiptPdf)
            assertTrue(it, sent.entries.isEmpty())
            assertEquals(it, 2, sent.inputs.size)
        }
        assertTrue(statesNoAmount("Receipt no. 77 attached", listOf(77.0)))
        assertFalse(statesNoAmount("Receipt no. 78 attached", listOf(77.0)))
        assertFalse(statesNoAmount("Receipt attached. Gave 77 to Fund B", listOf(77.0)))
        // Nor when one of the documents wasn't read.
        val unread = prepare(AiInput.Text("Receipts attached"), receiptPdf, otherPdf)
        assertTrue(unread.entries.isEmpty())
        assertEquals(3, unread.inputs.size)
    }

    @Test
    fun `a question gets the report's table without who it's for, and other PDFs as files`() {
        val prepared = prepare(reportPdf, receiptPdf, redactAll = false)
        assertTrue(prepared.entries.isEmpty())
        val text = (prepared.inputs[0] as AiInput.Text).text
        assertTrue(text.contains("2026-02-10 | בית חסד לדוגמה (ע\"ר) | 5000001 | 1000.0"))
        assertFalse(text.contains("123456782"))
        assertFalse(text.contains("ישראל |"))
        assertEquals(receiptPdf, prepared.inputs[1])
    }

    private fun statement() = Page().apply {
        right(1, 40f, 560f, "חשבון 12-345-678901")

        fun line(y: Float, vararg cells: String) = cells.forEachIndexed { index, text ->
            if (text.isNotEmpty()) right(1, y, 100f + index * 110f, text)
        }
        line(80f, "יתרה", "זכות", "חובה", "תיאור", "תאריך")
        line(95f, "1,500.00", "500.00", "", "הפקדה", "01/12/2026")
        line(110f, "1,400.00", "", "100.00", "חשמל", "02/12/2026")
        line(125f, "1,350.00", "", "50.00", "תרומה לישיבה", "03/12/2026")
    }.glyphs

    @Test
    fun `only a statement looks like one`() {
        assertTrue(looksLikeStatement(cellsOf(statement())))
        listOf(receipt(), payslip(), taxReport()).forEach {
            assertFalse(looksLikeStatement(cellsOf(it)))
        }
    }

    /** A title, a day and an amount for each of [rows] under no column names, and a last line. */
    private fun listing(title: String, last: String, vararg rows: String) = cellsOf(
        Page().apply {
            right(1, 40f, 560f, title)
            rows.forEachIndexed { index, day ->
                val y = 80f + index * 15f
                right(1, y, 500f, day)
                right(1, y, 350f, "Shop")
                right(1, y, 200f, "45.00")
            }
            right(1, 780f, 560f, last)
        }.glyphs
    )

    @Test
    fun `a loan's paper is kept on the phone like a statement`() {
        fun page(vararg rows: List<String>) = Page().apply {
            rows.forEachIndexed { line, cells ->
                cells.forEachIndexed { index, text ->
                    right(1, 40f + line * 15f, 550f - index * 130f, text)
                }
            }
        }.let { cellsOf(it.glyphs) }
        val balance = page(
            listOf("אישור יתרה לסילוק הלוואה"),
            listOf("יתרה לסילוק:", "12,345.67"),
            listOf("נכון ליום", "01/12/2026")
        )
        val terms = page(
            listOf("תנאי ההלוואה"),
            listOf("סכום ההלוואה", "50,000.00"),
            listOf("מספר תשלומים", "36"),
            listOf("ריבית שנתית", "5.5%")
        )
        listOf(balance, terms).forEach { assertTrue(looksLikeStatement(it)) }
        // Without the rate too.
        listOf(
            listOf("Loan amount", "10,000.00"),
            listOf("Total repayment", "11,500.00")
        ).forEach { amount ->
            val short = page(listOf("Loan terms"), amount, listOf("Number of payments", "24"))
            assertTrue("$amount", looksLikeStatement(short))
        }
        // One that speaks of a receipt or a payslip is a loan's all the same.
        listOf(
            "אין לראות במסמך זה קבלה על תשלום",
            "מסמך זה אינו קבלה",
            "Interest accrues daily until receipt of payment.",
            "Receipt of this letter is not required",
            "יש לצרף תלוש שכר"
        ).forEach { line ->
            val letter = page(
                listOf("אישור יתרה לסילוק הלוואה"),
                listOf("יתרה לסילוק:", "48,350.20"),
                listOf(line)
            )
            assertTrue(line, looksLikeStatement(letter))
        }
        val upon = page(
            listOf("Upon receipt of payment we send a letter"),
            listOf("Loan balance", "1,000.00")
        )
        assertTrue(looksLikeStatement(upon))
        // These only name a loan.
        val receipt = page(
            listOf("קבלה על החזר הלוואה"),
            listOf("יתרת הלוואה", "1,000.00"),
            listOf("סה\"כ", "500.00")
        )
        val slip = page(
            listOf("תלוש שכר לחודש 11/2026"),
            listOf("ניכוי הלוואה", "500.00"),
            listOf("יתרת הלוואה", "4,000.00"),
            listOf("נטו לתשלום", "9,000.00")
        )
        val donation = page(
            listOf("תודה על תרומתך לקרן ההלוואות"),
            listOf("סכום", "500.00"),
            listOf("תשלומים", "1")
        )
        listOf(receipt, slip, donation).forEach { assertFalse(looksLikeStatement(it)) }
        assertTrue(looksLikeStatement(page(listOf("דוח יתרות הלוואה")), isPart = true))
    }

    @Test
    fun `a list without known titles is a statement when it's long enough`() {
        val days = Array(8) { "0${it + 1}/12/2026" }
        assertTrue(looksLikeStatement(listing("הבנק", "יתרה", *days)))
        assertFalse(looksLikeStatement(listing("הבנק", "יתרה", *days.copyOf(7).requireNoNulls())))
        assertFalse(looksLikeStatement(listing("החנות", "תודה", *days)))
    }

    @Test
    fun `a day or an amount on a picture counts though a digit of it isn't read`() {
        fun list(title: String, vararg days: String) = Page().apply {
            right(1, 40f, 560f, title)
            days.forEachIndexed { index, day ->
                val y = 80f + index * 15f
                right(1, y, 500f, day)
                right(1, y, 350f, "Shop")
                right(1, y, 200f, "4#.00")
            }
        }.glyphs.map { if (it.text == "#") it.copy(text = UNREAD_GLYPH) else it }
            .let(::cellsOf)

        val statement = list("Account statement", "0#/12/2026", "1#/12/2026", "2#/1#/2026")
        assertTrue(looksLikeStatement(statement, isPictured = true))
        // In a PDF's own text a question mark is one.
        assertFalse(looksLikeStatement(statement))
        val receipt = list("Donation receipt", "0#/12/2026")
        assertFalse(looksLikeStatement(receipt, isPictured = true))
    }

    @Test
    fun `a named statement is one whatever its days look like`() {
        listOf("03/25/2026", "03/25", "Mar 25", "25 Mar 2026", "25.3.2026").forEach {
            assertTrue(it, looksLikeStatement(listing("Account statement", "", it)))
        }
    }

    /** Transactions with a balance, printed [offLine], that none of the [titles] is for. */
    private fun account(titles: List<String>, offLine: Float = 0f) = cellsOf(
        Page().apply {
            val columns = listOf(500f, 400f, 250f)
            right(1, 40f, 560f, "Account statement")
            titles.forEachIndexed { index, title -> right(1, 65f, columns[index], title) }
            repeat(9) { index ->
                val y = 80f + index * 15f
                listOf("0${index + 1}/03", "Shop", "45.00").forEachIndexed { column, text ->
                    right(1, y, columns[column], text)
                }
                right(1, y - offLine, 150f, "1,045.00")
            }
        }.glyphs
    )

    @Test
    fun `an amount beside another under one title is still an amount`() {
        listOf(
            account(listOf("Day", "What", "Sum")),
            account(listOf("Branch 12", "Main street", "Page 1")),
            account(listOf("Date", "Description", "Amount"), offLine = 2.4f)
        ).forEach { assertTrue(looksLikeStatement(it)) }
        val start = Page().apply {
            listOf("Date" to 500f, "Description" to 400f, "Amount" to 250f)
                .forEach { [title, x] -> right(1, 65f, x, title) }
        }
        val amounts = Page().apply {
            right(1, 80f, 250f, "₪500")
            right(1, 80f, 200f, "₪900")
        }
        assertTrue(looksLikeStatement(cellsOf(start.glyphs + amounts.glyphs), isPart = true))
    }

    @Test
    fun `a statement mentioned in a sentence names no document`() {
        val day = "25/03/2026"
        listOf(
            "This charge will appear on your credit card statement",
            "הקבלה תופיע גם בדף חשבון שישלח אליך בחודש הבא",
            "תודה רבה לך על תרומתך, ראה פירוט חיובים",
            "החיוב יופיע על דף חשבון"
        ).forEach { assertFalse(it, looksLikeStatement(listing(it, "", day))) }
        listOf("דף חשבון", "Bank Leumi account statement").forEach {
            assertTrue(it, looksLikeStatement(listing(it, "", day)))
        }
    }

    @Test
    fun `a locked statement is held back too, and sent only as text`() {
        val locked = object : PdfUnlocker {
            override fun open(bytes: ByteArray, passwords: List<String>) =
                PdfOpen.Text("חשמל 100.00 ₪", statement())
        }
        val file = AiInput.File(byteArrayOf(9), MIME_PDF)
        listOf(true, false).forEach { redactAll ->
            val held = unlockPdfs(listOf(file), locked, emptyList(), redactAll = redactAll)
            assertEquals(listOf(file), held.statements)
            assertTrue(held.inputs.isEmpty())
            val sent = unlockPdfs(
                listOf(file),
                locked,
                emptyList(),
                redactAll = redactAll,
                allowStatements = true
            )
            assertTrue(sent.inputs.single() is AiInput.Text)
        }
    }

    @Test
    fun `an allowed statement goes as text alone, unless it's for a question`() {
        val open = object : PdfUnlocker {
            override fun open(bytes: ByteArray, passwords: List<String>) = PdfOpen.NotLocked()

            override fun read(bytes: ByteArray) = PdfOpen.Text("חשמל 100.00 ₪", statement())
        }
        val file = AiInput.File(byteArrayOf(9), MIME_PDF)

        fun sent(redactAll: Boolean) = unlockPdfs(
            listOf(file),
            open,
            emptyList(),
            redactAll = redactAll,
            allowStatements = true
        ).inputs.single()
        assertTrue(sent(redactAll = true) is AiInput.Text)
        assertEquals(file, sent(redactAll = false))
    }

    @Test
    fun `a statement is found behind any other pages`() {
        val covers = (1..9).flatMap { page ->
            Page().apply { left(page, 60f, 100f, "Dear customer") }.glyphs
        }
        // One the phone can't read, as its total is another.
        val report = taxReport(total = "₪ 2,834")
        listOf(covers, report).forEach { before ->
            val last = before.maxOf { it.page }
            val all = before + statement().map { it.copy(page = last + 1) }
            val open = object : PdfUnlocker {
                override fun open(bytes: ByteArray, passwords: List<String>) = PdfOpen.NotLocked()

                override fun read(bytes: ByteArray) = PdfOpen.Text("", all)
            }
            val file = AiInput.File(byteArrayOf(9), MIME_PDF)
            assertEquals(listOf(file), unlockPdfs(listOf(file), open, emptyList()).statements)
        }
        assertFalse(looksLikeStatement(cellsOf(report)))
    }

    @Test
    fun `payslips are told of, to offer keeping their details in Finances`() {
        val other = Page().apply {
            right(1, 40f, 500f, "תלוש משכורת 11/2026")
            right(1, 60f, 500f, "שכר נטו 7,000.00")
        }.glyphs
        val letter = Page().apply { right(1, 40f, 500f, "מצורף תלוש שכר") }.glyphs
        val all = listOf(payslip(), other, letter, receipt())
        val files = all.indices.map { AiInput.File(byteArrayOf(it.toByte()), MIME_PDF) }
        val open = FakeUnlocker(all.indices.associate { it.toByte() to all[it] })
        val opened = unlockPdfs(files, open, emptyList(), redactAll = true)
        assertEquals(files.take(2), opened.payslips)
        // The maser import gets what it always did.
        assertEquals(listOf(7_700.5, null), opened.entries.map { it.net })
        assertEquals(2, opened.inputs.size)

        fun isPayslip(net: String) = looksLikePayslip(
            cellsOf(
                Page().apply {
                    right(1, 40f, 500f, "Payslip")
                    right(1, 60f, 500f, net)
                }.glyphs
            )
        )
        listOf("Net", "Net: 4,150.00", "Net pay", "Total net", "Take home pay")
            .forEach { assertTrue(it, isPayslip(it)) }
        listOf("Network", "Net of tax", "Internet").forEach { assertFalse(it, isPayslip(it)) }
    }

    @Test
    fun `Finances reads the rest of a payslip the maser import knows`() {
        val read = readPayslip(paperOf(cellsOf(payslip())))!!
        assertEquals("מפעלי דוגמה" to YearMonth.of(2026, 11), read.employer to read.month)
        assertEquals(1_000_000L to 770_050L, read.gross to read.net)
        assertEquals(PayTotals(229_950, 150_000, 60_000), read.totals)
    }

    @Test
    fun `a payslip doesn't speak for a statement put with it`() {
        // Bank statements list the employer too.
        val salary = Page().apply {
            right(1, 110f, 430f, "מפעלי דוגמה")
        }.glyphs
        val bank = statement().filterNot { it.y == 110f && it.x > 320f && it.x < 440f } + salary
        val attendance = Page().apply {
            right(2, 60f, 580f, "מפעלי דוגמה")
            right(2, 75f, 580f, "יתרה 4.00")
            (1..9).forEach {
                right(2, 90f + it * 15, 580f, "0$it/11/2026")
                right(2, 90f + it * 15, 300f, "8.50")
            }
        }.glyphs

        fun isHeld(glyphs: List<PdfGlyph>): Boolean {
            val open = object : PdfUnlocker {
                override fun open(bytes: ByteArray, passwords: List<String>) = PdfOpen.NotLocked()

                override fun read(bytes: ByteArray) = PdfOpen.Text("", glyphs)
            }
            val file = AiInput.File(byteArrayOf(9), MIME_PDF)
            return unlockPdfs(listOf(file), open, emptyList()).statements.isNotEmpty()
        }

        fun List<PdfGlyph>.onPage(page: Int) = map { it.copy(page = page) }
        val first = payslip().filter { it.page == 1 }
        listOf(payslip() + bank.onPage(3), first + bank.onPage(2)).forEach {
            assertTrue(readKnownDocument(cellsOf(it)) != null)
            assertTrue(isHeld(it))
        }
        assertTrue(looksLikeStatement(cellsOf(first + attendance)))
        assertFalse(isHeld(first + attendance))
        // However its days and amounts are written, and with its name over the first of them.
        listOf("Mar 25" to "₪500", "25 במרץ" to "₪500", "Mar 25" to "500").forEach { [day, sum] ->
            listOf(true, false).forEach { isNamed ->
                val listed = Page().apply {
                    if (isNamed) right(2, 40f, 580f, "Account statement")
                    right(2, 60f, 580f, day)
                    right(2, 60f, 430f, "מפעלי דוגמה")
                    right(2, 60f, 200f, sum)
                    (1..9).forEach {
                        right(2, 90f + it * 15, 580f, "0$it/11/2026")
                        right(2, 90f + it * 15, 300f, "8.50")
                    }
                    right(2, 300f, 580f, "יתרה")
                }.glyphs
                assertTrue("$day $sum", isHeld(first + listed))
            }
        }
    }

    /** Opens any file, and counts how many it was asked to [read]. */
    private class CountingUnlocker(
        private val isLong: Boolean,
        private val content: PdfOpen.Text?
    ) : PdfUnlocker {
        var reads = 0

        override fun open(bytes: ByteArray, passwords: List<String>) = PdfOpen.NotLocked(isLong)

        override fun read(bytes: ByteArray) = content.also { reads++ }
    }

    private val receiptText = PdfOpen.Text("Total: 77.00", receipt())
    private val file = AiInput.File(byteArrayOf(9), MIME_PDF)

    @Test
    fun `a question's PDF too long to check waits for the user, unread`() {
        val long = CountingUnlocker(isLong = true, receiptText)
        val photo = AiInput.File(byteArrayOf(1), "image/jpeg")
        val held = unlockPdfs(listOf(photo, file), long, emptyList())
        assertEquals(listOf(file), held.unchecked)
        assertTrue(held.statements.isEmpty())
        assertEquals(listOf<AiInput>(photo), held.inputs)
        val sent = unlockPdfs(listOf(file), long, emptyList(), sendWhole = setOf(file))
        assertEquals(listOf<AiInput>(file), sent.inputs)
        assertEquals(0, long.reads)
        // An import sends only the text the phone has read and checked.
        val read = unlockPdfs(listOf(file), long, emptyList(), redactAll = true)
        assertTrue(read.unchecked.isEmpty())
        // With none on the pages it read, the file would go as it is, whatever is on the rest.
        val blank = CountingUnlocker(isLong = true, content = null)
        val message = AiInput.Text("Paid 500")
        val left = unlockPdfs(listOf(file, message), blank, emptyList(), redactAll = true)
        assertEquals(listOf(file), left.unchecked)
        assertTrue(left.inputs.isEmpty())
        val scan = CountingUnlocker(isLong = false, content = null)
        val short = unlockPdfs(listOf(file), scan, emptyList(), redactAll = true)
        assertEquals(listOf<AiInput>(file), short.inputs)
    }

    @Test
    fun `a PDF with a page that can't be read is sent only when the user says so`() {
        val damaged = CountingUnlocker(isLong = false, PdfOpen.Text("", isPartial = true))
        val partly = CountingUnlocker(isLong = false, receiptText.copy(isPartial = true))
        listOf(true, false).forEach { redactAll ->
            listOf(damaged, partly).forEach {
                val held = unlockPdfs(listOf(file), it, emptyList(), redactAll = redactAll)
                assertEquals(listOf(file), held.unchecked)
                assertTrue(held.inputs.isEmpty() && held.entries.isEmpty())
                val reads = it.reads
                val sent = unlockPdfs(
                    listOf(file, AiInput.Text("Paid 500")),
                    it,
                    emptyList(),
                    redactAll = redactAll,
                    sendWhole = setOf(file)
                )
                assertEquals(file, sent.inputs.first())
                assertEquals(2, sent.inputs.size)
                assertTrue(sent.unchecked.isEmpty() && sent.page == null)
                assertEquals(reads, it.reads)
            }
        }
    }

    @Test
    fun `a statement isn't hidden by a page that can't be read, and is asked about by itself`() {
        // Whatever else is in the file, as all of it would be sent.
        val report = taxReport() + statement().map { it.copy(page = 9) }
        listOf(statement(), report).forEach { glyphs ->
            val partly = CountingUnlocker(isLong = false, PdfOpen.Text("", glyphs, true))
            listOf(true, false).forEach { redactAll ->
                val held = unlockPdfs(listOf(file), partly, emptyList(), redactAll = redactAll)
                assertEquals(listOf(file), held.statements)
                assertEquals(listOf(file), held.unchecked)
                val allowed = unlockPdfs(
                    listOf(file),
                    partly,
                    emptyList(),
                    redactAll = redactAll,
                    allowStatements = true
                )
                assertEquals(listOf(file), allowed.unchecked)
                assertTrue(allowed.statements.isEmpty() && allowed.inputs.isEmpty())
            }
        }
        // Nor does agreeing to send one file say anything of another.
        val whole = CountingUnlocker(isLong = false, PdfOpen.Text("", statement()))
        val other = AiInput.File(byteArrayOf(8), MIME_PDF)
        val held = unlockPdfs(listOf(file, other), whole, emptyList(), sendWhole = setOf(file))
        assertEquals(listOf(other), held.statements)
    }

    @Test
    fun `agreeing about statements says nothing of a long PDF without text`() {
        val blank = CountingUnlocker(isLong = true, content = null)
        val held = unlockPdfs(
            listOf(file),
            blank,
            emptyList(),
            redactAll = true,
            allowStatements = true
        )
        assertEquals(listOf(file), held.unchecked)
        assertTrue(held.inputs.isEmpty())
    }

    @Test
    fun `a receipt is read on the phone even when the message beside a held file isn't sent`() {
        val message = AiInput.Text("Thank you for your donation of ₪180")
        val held = listOf(PdfOpen.Text("", isPartial = true), PdfOpen.Text("", statement()))
        held.forEach { content ->
            val fake = object : PdfUnlocker {
                override fun open(bytes: ByteArray, passwords: List<String>) = PdfOpen.NotLocked()

                override fun read(bytes: ByteArray) =
                    if (bytes.single() == 1.toByte()) receiptText else content
            }
            val given = listOf(message, receiptPdf, file)
            val opened = unlockPdfs(given, fake, emptyList(), redactAll = true)
            assertEquals(listOf(180.0), opened.entries.map { it.amount })
            assertTrue(opened.inputs.isEmpty())
        }
    }

    @Test
    fun `a message beside a locked PDF that's only partly read isn't sent`() {
        val message = AiInput.Text("Your card charge is ₪3,200")

        fun open(content: PdfOpen.Text, allowStatements: Boolean = false) = unlockPdfs(
            listOf(message, file),
            { _, _ -> content.copy(isPartial = true) },
            listOf("pw12"),
            redactAll = true,
            allowStatements = allowStatements
        )
        val receipt = open(receiptText)
        assertTrue(receipt.inputs.isEmpty() && receipt.entries.isEmpty())
        assertEquals(1 to 1, receipt.unreadable to receipt.partlyRead)
        // The pages that could be read may still tell that it's a statement.
        val shown = PdfOpen.Text("", statement())
        assertEquals(listOf(file) to 0, open(shown).let { it.statements to it.partlyRead })
        val agreed = open(shown, allowStatements = true)
        assertTrue(agreed.inputs.isEmpty() && agreed.statements.isEmpty())
        assertEquals(1, agreed.partlyRead)
    }

    @Test
    fun `a message stays out once the files it came with are left out`() {
        val message = AiInput.Text("Your card charge is ₪3,200")
        val ready = AiInput.Text("Shul 100", isReady = true)
        val given = listOf(message, ready, receiptPdf, file)
        assertEquals(listOf(ready, receiptPdf), given.leavingOut(listOf(file)))
        assertEquals(given, given.leavingOut(emptyList()))
    }

    @Test
    fun `a statement is held back until the user says to send it`() {
        val pages = listOf(receipt(), taxReport(), statement())
        val fake = object : PdfUnlocker {
            override fun open(bytes: ByteArray, passwords: List<String>) = PdfOpen.NotLocked()

            override fun read(bytes: ByteArray) =
                PdfOpen.Text("חשמל 100.00 ₪", pages[bytes.single().toInt()])
        }
        val [receipt, report, statement] =
            pages.indices.map { AiInput.File(byteArrayOf(it.toByte()), MIME_PDF) }
        val all = listOf(receipt, report, statement)
        listOf(true, false).forEach { redactAll ->
            val held = unlockPdfs(all, fake, emptyList(), redactAll = redactAll)
            assertEquals(listOf(statement), held.statements)
            assertFalse(held.inputs.any { it is AiInput.Text && "חשמל" in it.text })
            assertFalse(statement in held.inputs)
        }
        val asked = unlockPdfs(listOf(statement), fake, emptyList(), redactAll = true)
        assertTrue(asked.inputs.isEmpty())
        val sent = unlockPdfs(listOf(statement), fake, emptyList(), allowStatements = true)
        assertEquals(listOf<AiInput>(statement), sent.inputs)
        assertTrue(sent.statements.isEmpty())
    }
}
