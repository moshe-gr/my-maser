package com.example.mymaser.ai.reading

import com.example.mymaser.ai.gemini.AiInput
import com.example.mymaser.document.MIME_PDF
import com.example.mymaser.document.PDF_TEXT_CUT
import com.example.mymaser.document.PdfGlyph
import com.example.mymaser.document.PdfOpen
import com.example.mymaser.document.PdfPage
import com.example.mymaser.document.PdfUnlocker
import com.example.mymaser.document.isGarbled
import com.example.mymaser.document.joinPages
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LockedPdfTest {

    @Test
    fun `identifying details are removed, pay figures stay`() {
        val text = """
            Acme Ltd   תלוש שכר לחודש 10/2026
            ת.ז 123456789
            כתובת: הרצל 5 ירושלים
            בנק 12 סניף 345 חשבון 12-345-678901
            ברוטו 16,450.00   נטו לתשלום 12,880.50
            9000 1200
        """.trimIndent()
        val redacted = redactPdfText(text, passwords = listOf("123456789"))
        assertFalse(redacted.contains("123456789"))
        assertFalse(redacted.contains("הרצל"))
        assertFalse(redacted.contains("678901"))
        assertTrue(redacted.contains("Acme Ltd"))
        assertTrue(redacted.contains("ברוטו 16,450.00   נטו לתשלום 12,880.50"))
        assertTrue(redacted.contains("10/2026"))
        assertTrue(redacted.contains("9000 1200"))
    }

    @Test
    fun `labels reversed by PDF text extraction are recognised too`() {
        assertFalse(redactPdfText("תבותכ: הרצל 5", emptyList()).contains("הרצל"))
    }

    @Test
    fun `a street address without a label is removed, the employer beside it stays`() {
        assertEquals(
            "•••, קרית ספר   ••• אקמי בע\"מ 1,430.00 ברוטו",
            redactPdfText("רש\"י  25, קרית ספר   1234567 אקמי בע\"מ 1,430.00 ברוטו", emptyList())
        )
    }

    private fun redact(text: String) = redactPdfText(text, emptyList())

    @Test
    fun `bank, branch and short account numbers are removed`() {
        assertEquals("בנק ••• סניף ••• חשבון •••", redact("בנק 12 סניף 345 חשבון 123456"))
        assertEquals("חשבון: •••", redact("חשבון: 123456/78"))
        assertEquals("חשבון-•••", redact("חשבון-123456"))
        assertEquals("בנק סניף חשבון •••", redact("בנק סניף חשבון 12 345 123456"))
        assertEquals("••• ןובשח", redact("123456 ןובשח"))
        assertEquals("Account •••", redact("Account 123456"))
    }

    @Test
    fun `a table of bank details is removed, though its labels are a line above`() {
        assertEquals("בנק סניף מספר חשבון\n•••", redact("בנק סניף מספר חשבון\n10 766 39000000"))
        assertEquals("בנק סניף\nנטו 7,700.50", redact("בנק סניף\nנטו 7,700.50"))
        assertEquals("שכר\n10 766", redact("שכר\n10 766"))
    }

    @Test
    fun `pay figures and dates beside bank labels stay`() {
        listOf(
            "לחשבון הבנק 12,880.50",
            "12,880.50 חשבון",
            "חשבון לחודש 10/2026",
            "Net paid November 2026 12,880.50"
        ).forEach { assertEquals(it, redact(it)) }
        assertEquals("", redact("ID No. 1234"))
    }

    @Test
    fun `long text is cut between lines and says so`() {
        val text = "Shul 100\nGemach 2500\nKollel 300"
        assertEquals(text, redactPdfText(text, emptyList(), maxChars = text.length))
        assertEquals("Shul 100$PDF_TEXT_CUT", redactPdfText(text, emptyList(), maxChars = 18))
    }

    @Test
    fun `an opened PDF's text is cut at the length asked for`() {
        val unlocker = PdfUnlocker { _, _ -> PdfOpen.Text("Shul 100\nGemach 2500") }
        val locked = listOf(AiInput.File(byteArrayOf(1), MIME_PDF))

        fun text(maxChars: Int) =
            (unlockPdfs(locked, unlocker, emptyList(), maxChars).inputs.single() as AiInput.Text)
                .text
        assertTrue(text(maxChars = 12).endsWith("\nShul 100$PDF_TEXT_CUT"))
        assertTrue(text(maxChars = 20).endsWith("Gemach 2500"))
    }

    @Test
    fun `mobile numbers with spaces are removed, rows of amounts stay`() {
        listOf("052 123 4567", "052-123 4567", "+972 52 123 4567").forEach {
            assertEquals("נייד: ••• דוא\"ל", redact("נייד: $it דוא\"ל"))
        }
        listOf("050 182 9000.50", "050 182 9000 1200", "1050 182 9000", "1000 2000 3000 4000")
            .forEach { assertEquals(it, redact(it)) }
    }

    @Test
    fun `glyph numbers are told apart from real text`() {
        assertTrue(isGarbled("\u0014\u0015\u000F\u001B\u001B\u0013\u0011\u0018\u0013 ʭʥʬʹʺʬ"))
        assertFalse(isGarbled("נטו לתשלום 12,880.50\r\n\r\n\t\t\n\u0002 ברוטו"))
    }

    @Test
    fun `a page that can't be read is noticed, and the others are still read`() {
        fun page(number: Int, text: String?) = PdfPage(
            text,
            listOf(PdfGlyph(number, 0f, 0f, 5f, "$number")),
            number = number
        )
        val garbled = "\u0014\u0015\u000F\u001B\n"
        val pages = listOf(page(1, "Shul 100\n"), page(2, garbled), page(3, null))

        fun join(again: List<PdfPage> = pages) = joinPages(pages, again)!!
        val once = join()
        assertEquals("Shul 100\n" to true, once.text to once.isPartial)
        assertEquals(listOf(1), once.glyphs.map { it.page })
        assertEquals(listOf(2, 3), once.unread)
        // Read another way, it's better only when that works.
        val fixed = join(listOf(page(1, garbled), page(2, "Kollel 300\n"), page(3, "Gemach\n")))
        assertEquals("Shul 100\nKollel 300\nGemach\n" to false, fixed.text to fixed.isPartial)
        assertEquals(emptyList<Int>(), fixed.unread)
        assertEquals("Shul 100\n", join(listOf(page(1, null), page(2, null), page(3, null))).text)

        // Pages without any text are pictures, which is no failure.
        val scan = listOf(page(1, "\n"), page(2, ""))
        assertEquals(null, joinPages(scan, scan))
        val long = joinPages(pages.take(1), pages.take(1), isCut = true)!!
        assertTrue(long.text.endsWith(PDF_TEXT_CUT) && long.isCut)
    }

    @Test
    fun `what's beside a picture on its page is known, also when it's nothing`() {
        val pages = listOf(
            PdfPage("Shul 100\n", emptyList()),
            PdfPage("Gemach 5\n", emptyList(), isPictured = true),
            PdfPage("\n", emptyList(), isPictured = true),
            PdfPage("\n", emptyList()),
            PdfPage(null, emptyList(), isPictured = true)
        )
        assertEquals(listOf("Gemach 5\n", "\n"), joinPages(pages, pages)!!.pictured)
    }

    @Test
    fun `locked PDFs become redacted text, unopened ones are counted, others pass through`() {
        val open = AiInput.File(byteArrayOf(1), MIME_PDF)
        val secret = AiInput.File(byteArrayOf(2), MIME_PDF)
        val stuck = AiInput.File(byteArrayOf(3), MIME_PDF)
        val scan = AiInput.File(byteArrayOf(4), MIME_PDF)
        val photo = AiInput.File(byteArrayOf(2), "image/jpeg")
        val note = AiInput.Text("note", isReady = true)
        val message = AiInput.Text("Your card charge is ₪3,200")
        val unlocker = PdfUnlocker { bytes, passwords ->
            when (bytes.single().toInt()) {
                1 -> PdfOpen.NotLocked()
                2 -> if ("pw12" in passwords) PdfOpen.Text("נטו 100 pw12") else PdfOpen.Locked
                3 -> PdfOpen.Locked
                else -> PdfOpen.NoText
            }
        }

        val given = listOf(note, message, open, secret, stuck, scan, photo)
        val result = unlockPdfs(given, unlocker, listOf("pw12"))

        assertEquals(1, result.locked)
        assertEquals(1, result.unreadable)
        assertEquals(4, result.inputs.size)
        assertEquals(note, result.inputs[0])
        assertEquals(open, result.inputs[1])
        val text = (result.inputs[2] as AiInput.Text).text
        assertTrue(text.contains("נטו 100") && !text.contains("pw12"))
        assertEquals(photo, result.inputs[3])

        // A message waits for the password with the PDF it came with, and is read once that opens.
        fun with(password: String) = unlockPdfs(
            listOf(message, secret),
            unlocker,
            listOf(password),
            redactAll = true
        )
        assertEquals(emptyList<AiInput>() to 1, with("other").let { it.inputs to it.locked })
        assertEquals(2 to 0, with("pw12").let { it.inputs.size to it.locked })
    }

    @Test
    fun `addresses reversed by PDF text, or without a comma before the postcode, are removed`() {
        assertFalse(redact("םילשורי ,5 לצרה").contains("לצרה"))
        val plain = redact("הרצל 5 ירושלים 9100000")
        assertFalse(plain.contains("הרצל"))
        assertFalse(plain.contains("9100000"))
        listOf("ברוטו 1,430.00", "₪ 5,000.00 וטנ", "ימי עבודה 22 שעות 186").forEach {
            assertEquals(it, redact(it))
        }
    }

    @Test
    fun `emails and spaced IBANs are removed, amounts and dates stay`() {
        val redacted =
            redact(
                "מייל: dana.levi+pay@example.co.il IBAN IL62 0108 0000 0009 9999 999 נטו 12,880.50 10/2026"
            )
        assertFalse(redacted.contains("dana.levi"))
        assertFalse(redacted.contains("0108"))
        assertTrue(redacted.contains("12,880.50"))
        assertTrue(redacted.contains("10/2026"))
    }

    @Test
    fun `card numbers printed with spaces are removed, in either order`() {
        // PDFBox gives a Hebrew line's number groups last to first.
        listOf(
            "4580 1234 5678 9015",
            "9015 5678 1234 4580",
            "3782 822463 10005",
            "10005 822463 3782"
        ).forEach {
            assertEquals("כרטיס ••• 1,200.00", redact("כרטיס $it 1,200.00"))
            assertEquals("05/03/2026 •••", redact("05/03/2026 $it"))
        }
        assertEquals("חשבון •••", redact("חשבון 4580 1234 5678 9015"))
    }

    @Test
    fun `rows of whole amounts aren't taken for cards`() {
        // The first fits a card's check digit, but amounts are round; the second doesn't fit it.
        listOf("4000 3000 2000 1000", "4580 1234 5678 9016", "2023 2024 2025 2026")
            .forEach { assertEquals(it, redact(it)) }
    }

    @Test
    fun `mobile numbers in a Hebrew line, whose groups come last to first, are removed`() {
        listOf("4567 123 052", "4567 052-123", "4567 123 52 972+").forEach {
            assertEquals("נייד •••", redact("נייד $it"))
        }
        listOf("4567 123 520", "9000 050 182 1200").forEach { assertEquals(it, redact(it)) }
    }

    @Test
    fun `only a locked PDF's own text counts as such`() {
        val unlocker = PdfUnlocker { _, _ -> PdfOpen.Text("Shul 100\nGemach 2500") }
        val locked = listOf(AiInput.File(byteArrayOf(1), MIME_PDF))

        fun chars(maxChars: Int) = lockedPdfChars(
            (unlockPdfs(locked, unlocker, emptyList(), maxChars).inputs.single() as AiInput.Text)
                .text
        )
        assertEquals("Shul 100".length, chars(maxChars = 12))
        assertEquals("Shul 100\nGemach 2500".length, chars(maxChars = 20))
        assertEquals(null, lockedPdfChars("Shul 100"))
    }

    @Test
    fun `a first line that doesn't fit is left out, not cut short`() {
        assertEquals(PDF_TEXT_CUT, redactPdfText("Shul 100", emptyList(), maxChars = 7))
        assertEquals(PDF_TEXT_CUT, redactPdfText("Shul 100\nGemach 5", emptyList(), maxChars = 0))
    }

    @Test
    fun `a picture that shows a statement is never sent unasked, nor what was said of it`() {
        val [loan, receipt, long, agreed] = List(4) { AiInput.File(byteArrayOf(1), "image/jpeg") }
        val note = AiInput.Text("My loan of 5,000")
        val ready = AiInput.Text("Text of a PDF", isReady = true)
        val given = Unlocked(listOf(note, ready, loan, receipt, long, agreed), 0, 0)
        val asked = mutableListOf<AiInput.File>()
        val checked = runBlocking {
            given.checkingPictures(settled = setOf(agreed)) { files ->
                asked += files
                files.map {
                    when (it) {
                        loan -> true
                        long -> null
                        else -> false
                    }
                }
            }
        }
        assertEquals(listOf(loan, receipt, long), asked)
        assertEquals(listOf(loan), checked.statements)
        assertEquals(listOf(long), checked.unchecked)
        assertEquals(listOf(ready, receipt, agreed), checked.inputs)
        // Only what was looked at counts as checked.
        assertEquals(setOf(receipt), checked.cleared)
        val onlyReceipt = Unlocked(listOf(note, receipt), 0, 0)
        assertEquals(
            onlyReceipt.copy(cleared = setOf(receipt)),
            runBlocking { onlyReceipt.checkingPictures(emptySet()) { listOf(false) } }
        )
    }

    /** A statement with text, and pictures of which the phone tells as [areStatements] says. */
    private class Shared(private vararg val areStatements: Boolean?) {
        val pdf = AiInput.File(byteArrayOf(1), MIME_PDF)
        val pictures = areStatements.map { AiInput.File(byteArrayOf(2), "image/jpeg") }
        val read = mutableListOf<AiInput.File>()
        private val statement = Page().apply {
            right(1, 40f, 560f, "Account statement")
            right(1, 80f, 500f, "01/12/2026")
            right(1, 80f, 200f, "45.00")
        }.glyphs
        private val unlocker = object : PdfUnlocker {
            override fun open(bytes: ByteArray, passwords: List<String>) = PdfOpen.NotLocked()

            override fun read(bytes: ByteArray) = PdfOpen.Text("Shop 45.00", statement)
        }

        fun open(
            allowed: List<AiInput.File> = emptyList(),
            sendWhole: List<AiInput.File> = emptyList(),
            cleared: Set<AiInput.File> = emptySet()
        ): Unlocked = runBlocking {
            unlockPdfs(
                listOf(pdf) + pictures,
                unlocker,
                emptyList(),
                redactAll = true,
                allowed = allowed.toSet(),
                sendWhole = sendWhole.toSet()
            ).checkingPictures((allowed + sendWhole + cleared).toSet()) { files ->
                read += files
                files.map { areStatements[pictures.indexOf(it)] }
            }
        }
    }

    @Test
    fun `a picture of a statement is asked about together with a PDF of one`() {
        val shared = Shared(true, false)
        val [photo, receipt] = shared.pictures
        val first = shared.open()
        assertEquals(listOf(shared.pdf, photo), first.statements)
        assertEquals(listOf<AiInput>(receipt), first.inputs)
        // Allowing the PDF alone would still ask about the photo.
        val other = shared.open(allowed = listOf(shared.pdf), cleared = first.cleared)
        assertEquals(listOf(photo), other.statements)
        shared.read.clear()
        val second = shared.open(allowed = first.statements, cleared = first.cleared)
        assertEquals(emptyList<AiInput.File>(), second.statements + second.unchecked)
        assertEquals(listOf(photo, receipt), second.inputs.drop(1))
        // The PDF goes as the text that was read, never as a file.
        assertTrue("Shop 45.00" in (second.inputs.first() as AiInput.Text).text)
        assertEquals(emptyList<AiInput.File>(), shared.read)
    }

    @Test
    fun `for the chat only what has no text of its own is read as a picture`() {
        val photo = AiInput.File(byteArrayOf(1), "image/jpeg")
        val letter = AiInput.File(byteArrayOf(2), MIME_PDF)
        val scan = AiInput.File(byteArrayOf(3), MIME_PDF)
        val unlocker = object : PdfUnlocker {
            override fun open(bytes: ByteArray, passwords: List<String>) = PdfOpen.NotLocked()

            override fun read(bytes: ByteArray) = PdfOpen.Text(
                if (bytes.first() == 2.toByte()) "Received: 45.00" else "",
                emptyList()
            )
        }
        val read = mutableListOf<AiInput.File>()

        fun open(areStatements: Boolean?) = runBlocking {
            unlockPdfs(listOf(photo, letter, scan), unlocker, emptyList())
                .checkingPictures(emptySet()) { files ->
                    read += files
                    files.map { areStatements }
                }
        }

        val clear = open(false)
        assertEquals(listOf(photo, scan), read)
        assertEquals(listOf<AiInput>(photo, letter, scan), clear.inputs)
        val statements = open(true)
        assertEquals(listOf(photo, scan), statements.statements)
        assertEquals(listOf<AiInput>(letter), statements.inputs)
        assertEquals(listOf(photo, scan), open(null).unchecked)
    }

    @Test
    fun `for the chat a scanned page among others with text is read as a picture`() {
        val pdf = AiInput.File(byteArrayOf(1), MIME_PDF)

        fun read(pictured: List<String>, redactAll: Boolean = false): List<AiInput.File> {
            val unlocker = object : PdfUnlocker {
                override fun open(bytes: ByteArray, passwords: List<String>) = PdfOpen.NotLocked()

                override fun read(bytes: ByteArray) =
                    PdfOpen.Text("Received: 45.00", pictured = pictured)
            }
            val read = mutableListOf<AiInput.File>()
            val opened = unlockPdfs(listOf(pdf), unlocker, emptyList(), redactAll = redactAll)
            val checked = runBlocking {
                opened.checkingPictures(emptySet()) { files ->
                    read += files
                    files.map { null }
                }
            }
            assertEquals(read, checked.unchecked)
            return read
        }

        assertEquals(listOf(pdf), read(listOf("\n")))
        // A scanner's stamp, or a page number, says nothing of the picture.
        assertEquals(listOf(pdf), read(listOf("Received: 45.00", "Scanned by an app, page 2")))
        // One with a logo has text of its own, and so has one with no pictures at all.
        assertEquals(emptyList<AiInput.File>(), read(listOf("Received: 45.00")))
        assertEquals(emptyList<AiInput.File>(), read(emptyList()))
        // An import sends only the text that was read.
        assertEquals(emptyList<AiInput.File>(), read(listOf("\n"), redactAll = true))
    }

    @Test
    fun `a picture the phone couldn't check is asked about by itself, whatever else is allowed`() {
        val shared = Shared(null)
        val photo = shared.pictures.single()
        val first = shared.open()
        assertEquals(listOf(shared.pdf) to listOf(photo), first.statements to first.unchecked)
        assertEquals(emptySet<AiInput.File>(), first.cleared)
        val anyway = shared.open(allowed = first.statements)
        assertEquals(listOf(photo), anyway.unchecked)
        assertFalse(photo in anyway.inputs)
        val agreed = shared.open(allowed = first.statements, sendWhole = first.unchecked)
        assertEquals(emptyList<AiInput.File>(), agreed.unchecked)
        assertTrue(photo in agreed.inputs)
    }
}
