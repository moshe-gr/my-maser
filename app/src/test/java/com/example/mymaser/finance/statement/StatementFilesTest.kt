package com.example.mymaser.finance.statement

import com.example.mymaser.ai.reading.Page
import com.example.mymaser.document.PdfOpen
import com.example.mymaser.document.PdfUnlocker
import com.example.mymaser.finance.paper.readLoans
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val SHEET_1 = "xl/worksheets/sheet1.xml"

private fun zip(vararg parts: Pair<String, String>): ByteArray {
    val bytes = ByteArrayOutputStream()
    ZipOutputStream(bytes).use { zip ->
        parts.forEach { [name, content] ->
            zip.putNextEntry(ZipEntry(name))
            zip.write(content.toByteArray())
            zip.closeEntry()
        }
    }
    return bytes.toByteArray()
}

private fun read(bytes: ByteArray, unlocker: PdfUnlocker = PdfUnlocker { _, _ -> PdfOpen.Locked }) =
    readStatementFile(bytes, unlocker, emptyList())

private fun rows(bytes: ByteArray) = (read(bytes) as StatementRead.Table).table.rows

private fun reason(bytes: ByteArray) = (read(bytes) as StatementRead.Failed).reason

class StatementFilesTest {
    private val sheet = """
        <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>
        <row r="1"><c r="A1" t="s"><v>0</v></c><c r="C1" t="inlineStr"><is><t>חובה</t></is></c></row>
        <row r="2"><c r="A2" s="1"><v>46357</v></c><c r="B2"><f>1+1</f><v>40.099999999999994</v></c>
        <c r="C2" s="2"><v>46357</v></c></row>
        </sheetData></worksheet>
    """.trimIndent()
    private val shared = """
        <sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
        <si><r><t>תאר</t></r><r><t>יך</t></r><rPh><t>x</t></rPh></si></sst>
    """.trimIndent()
    private val styles = """
        <styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
        <numFmts><numFmt numFmtId="170" formatCode="dd/mm/yy"/>
        <numFmt numFmtId="171" formatCode="[Red]#,##0.00&quot;day&quot;"/></numFmts>
        <cellStyleXfs><xf numFmtId="14"/></cellStyleXfs>
        <cellXfs><xf numFmtId="0"/><xf numFmtId="170"/><xf numFmtId="171"/></cellXfs></styleSheet>
    """.trimIndent()

    @Test
    fun readsExcelTextDatesAndNumbers() {
        val file = zip(
            SHEET_1 to sheet,
            "xl/sharedStrings.xml" to shared,
            "xl/styles.xml" to styles
        )
        assertEquals(
            listOf(listOf("תאריך", "", "חובה"), listOf("2026-12-01", "40.1", "46357")),
            rows(file)
        )
    }

    @Test
    fun refusesSpreadsheetsWithADocumentType() {
        fun sheet(entity: String) = """<!DOCTYPE x [<!ENTITY e $entity>]>
            <worksheet><sheetData><row><c t="str"><v>&e;</v></c><c><v>1</v></c><c><v>2</v></c></row>
            </sheetData></worksheet>"""
        // Without the refusal, either would be read as a table of its own.
        listOf("\"abc\"", "SYSTEM \"file:///etc/passwd\"").forEach {
            assertEquals(it, StatementRead.Reason.Unknown, reason(zip(SHEET_1 to sheet(it))))
        }
    }

    private fun cells(vararg values: String) = "<worksheet><sheetData><row>" +
        values.joinToString("") { "<c><v>$it</v></c>" } + "</row></sheetData></worksheet>"

    @Test
    fun oddNumbersAndSheetNamesDoNotStopIt() {
        val huge = listOf("1E999999999", "1E-999999999", "1E3")
        assertEquals(
            listOf(huge.take(2) + "1000"),
            rows(zip(SHEET_1 to cells(*huge.toTypedArray())))
        )
        val sheets = zip(
            "xl/worksheets/sheet99999999999.xml" to cells("3", "4"),
            "xl/worksheets/sheet2.xml" to cells("1", "2")
        )
        assertEquals(listOf(listOf("1", "2"), listOf("3", "4")), rows(sheets))
    }

    @Test
    fun readsDatesOfAMacsOldCalendar() {
        val styles = """<styleSheet><cellXfs><xf numFmtId="0"/><xf numFmtId="14"/></cellXfs>
            </styleSheet>"""
        val file = zip(
            SHEET_1 to """<worksheet><sheetData><row><c s="1"><v>44895</v></c><c><v>5</v></c></row>
                </sheetData></worksheet>""",
            "xl/styles.xml" to styles,
            "xl/workbook.xml" to """<workbook><workbookPr date1904="1"/></workbook>"""
        )
        assertEquals(listOf(listOf("2026-12-01", "5")), rows(file))
    }

    @Test
    fun excelsWholeAmountsAreReadOrListed() {
        fun row(vararg cells: String) = "<row>" + cells.joinToString("") {
            if (it.toDoubleOrNull() == null) "<c t=\"str\"><v>$it</v></c>" else "<c><v>$it</v></c>"
        } + "</row>"
        val sheet = "<worksheet><sheetData>" + row("תאריך", "תיאור", "חובה") +
            row("01/12/2026", "גז", "400.00") + row("", "מים", "40.50") +
            "</sheetData></worksheet>"
        val table = StatementTable(rows(zip(SHEET_1 to sheet)))
        val read = parseStatement(table, LocalDate.of(2026, 12, 20), "ILS")!!
        assertEquals(listOf(-40000L), read.rows.map { it.amount })
        assertEquals(1, read.unread.size)
    }

    @Test
    fun readsAPdfThatOpensAndCallsAnEmptyOneAPicture() {
        val pdf = "%PDF-1.4".toByteArray()
        val page = Page().apply {
            listOf(80f, 95f, 110f).forEach { y ->
                listOf(100f, 200f, 300f, 400f).forEach { x -> right(1, y, x, "12.00") }
            }
        }

        fun opening(result: PdfOpen, text: PdfOpen.Text? = null) = object : PdfUnlocker {
            override fun open(bytes: ByteArray, passwords: List<String>) = result

            override fun read(bytes: ByteArray) = text
        }

        fun reason(unlocker: PdfUnlocker) = (read(pdf, unlocker) as StatementRead.Failed).reason
        val whole = PdfOpen.Text("text", page.glyphs)
        listOf(opening(PdfOpen.NotLocked(), whole), opening(whole)).forEach {
            assertEquals(3, (read(pdf, it) as StatementRead.Table).table.rows.size)
        }
        val stamp = PdfOpen.Text("text", Page().apply { left(1, 80f, 100f, "1") }.glyphs)
        // One with a page missing would look like the whole statement.
        val partly = opening(PdfOpen.NotLocked(), whole.copy(isPartial = true))
        listOf(opening(PdfOpen.NotLocked()), partly).forEach {
            assertEquals(StatementRead.Reason.Picture, reason(it))
        }
        // Android can't draw one with a password, which the user has to be told.
        listOf(
            opening(PdfOpen.NoText),
            opening(stamp),
            opening(whole.copy(isPartial = true))
        ).forEach {
            assertEquals(StatementRead.Reason.LockedPicture, reason(it))
        }
        // Nor may one with more pages than are read, whether it was locked or not.
        val cut = whole.copy(isCut = true)
        listOf(
            opening(PdfOpen.NotLocked(), cut),
            opening(cut),
            opening(cut.copy(isPartial = true))
        ).forEach {
            assertEquals(StatementRead.Reason.TooLarge, reason(it))
        }
    }

    @Test
    fun ofALongLoanReportThePagesThatSumItUpAreKnown() {
        val page = Page().apply {
            right(1, 60f, 560f, "דוח יתרות משכנתא")
            right(1, 80f, 560f, "בדוח זה מוסברים מונחים כמו ריבית, יתרה לסילוק ותשלום חודשי")
            // Only the names of what's explained, with no amount.
            right(2, 60f, 560f, "יתרה לסילוק")
            right(2, 80f, 560f, "ריבית")
            right(2, 100f, 560f, "תשלום חודשי")
            right(3, 60f, 560f, "מסלול")
            right(3, 60f, 420f, "יתרה לסילוק")
            right(3, 60f, 280f, "ריבית")
            right(3, 60f, 160f, "תשלום חודשי")
            listOf("קבועה" to "400,000.00", "פריים" to "200,000.00").forEachIndexed { at, row ->
                val y = 80f + at * 20
                right(3, y, 560f, row.first)
                right(3, y, 420f, row.second)
                right(3, y, 280f, "4.25%")
                right(3, y, 160f, "2,500.00")
            }
            // A schedule names them as well, for each payment.
            listOf("תאריך", "תשלום", "קרן", "ריבית", "יתרה").forEachIndexed { at, title ->
                right(4, 60f, 560f - at * 100, title)
            }
            listOf(
                listOf("10/01/2026", "1,010.00", "1,000.00", "10.00", "2,000.00"),
                listOf("10/02/2026", "1,006.67", "1,000.00", "6.67", "1,000.00"),
                listOf("10/03/2026", "1,003.33", "1,000.00", "3.33", "0.00")
            ).forEachIndexed { at, row ->
                row.forEachIndexed { cell, text ->
                    right(4, 80f + at * 20, 560f - cell * 100, text)
                }
            }
        }

        fun loanPages(pages: Int): List<Int> {
            val unlocker = object : PdfUnlocker {
                override fun open(bytes: ByteArray, passwords: List<String>) =
                    PdfOpen.NotLocked(pages = pages)

                override fun read(bytes: ByteArray) = PdfOpen.Text("text", page.glyphs)
            }
            return (read("%PDF-1.4".toByteArray(), unlocker) as StatementRead.Table).table.loanPages
        }
        assertEquals(listOf(3), loanPages(11))
        // All of these can be covered, so none has to be chosen.
        assertEquals(emptyList<Int>(), loanPages(10))
    }

    @Test
    fun aLoanReportWithAPageThatCantBeReadIsStillReadAndSaysWhich() {
        fun opened(vararg lines: Pair<String, String>): StatementRead {
            val page = Page().apply {
                lines.forEachIndexed { at, [label, value] ->
                    right(1, 60f + at * 20, 560f, label)
                    right(1, 60f + at * 20, 300f, value)
                }
            }
            val content =
                PdfOpen.Text("text", page.glyphs, isPartial = true, unread = listOf(2, 5))
            return read(
                "%PDF-1.4".toByteArray(),
                object : PdfUnlocker {
                    override fun open(bytes: ByteArray, passwords: List<String>) =
                        PdfOpen.NotLocked(pages = 5)

                    override fun read(bytes: ByteArray) = content
                }
            )
        }
        val loan = opened(
            "דוח יתרות משכנתא" to "2026",
            "יתרה לסילוק" to "400,000.00",
            "ריבית" to "4.25%",
            "תשלום חודשי" to "2,500.00",
            "מספר תשלומים" to "240"
        ) as StatementRead.Table
        assertEquals(listOf(2, 5), loan.table.emptyPages)
        assertEquals(40_000_000L, readLoans(loan.table.paper)!!.loans.single().balance)
        // Of a statement, transactions would be missing.
        val statement = opened(*Array(6) { "01/12/2026" to "400.00" })
        assertEquals(
            StatementRead.Reason.Picture,
            (statement as StatementRead.Failed).reason
        )
    }

    @Test
    fun allPagesOfAPdfThatCanBeDrawnCountAlsoThoseWithoutText() {
        val page = Page().apply {
            listOf(80f, 95f, 110f, 125f).forEach { y ->
                listOf(100f, 200f, 300f).forEach { x -> right(1, y, x, "12.00") }
            }
        }
        val whole = PdfOpen.Text("text", page.glyphs)

        fun pages(opened: PdfOpen): Int {
            val unlocker = object : PdfUnlocker {
                override fun open(bytes: ByteArray, passwords: List<String>) = opened

                override fun read(bytes: ByteArray) = whole
            }
            return (read("%PDF-1.4".toByteArray(), unlocker) as StatementRead.Table).table.pdfPages
        }
        assertEquals(1, pages(PdfOpen.NotLocked(pages = 1)))
        // The text is all on the first of them.
        assertEquals(12, pages(PdfOpen.NotLocked(pages = 12)))
        // Android can't draw one with a password.
        assertEquals(0, pages(whole))
    }

    @Test
    fun aFileCutShortIsNotShownAsWhole() {
        assertEquals(MAX_ROWS, rows("א,1\n".repeat(MAX_ROWS).toByteArray()).size)
        val long = "א,1\n".repeat(MAX_ROWS + 5)
        assertEquals(StatementRead.Reason.TooLarge, reason(long.toByteArray()))
        val page = "<table>" + "<tr><td>א</td><td>1</td></tr>".repeat(MAX_ROWS + 5) + "</table>"
        assertEquals(StatementRead.Reason.TooLarge, reason(page.toByteArray()))
    }

    @Test
    fun refusesSpreadsheetsThatUnpackIntoTooMuch() {
        val part = "0".repeat(33 * 1024 * 1024)
        val bomb = zip("a" to part, "b" to part)
        assertTrue(bomb.size < 1024 * 1024)
        assertEquals(StatementRead.Reason.TooLarge, reason(bomb))
    }

    @Test
    fun damagedAndOtherFilesSayWhy() {
        val file = zip(SHEET_1 to sheet)
        assertEquals(StatementRead.Reason.Unknown, reason(file.copyOf(60)))
        assertEquals(StatementRead.Reason.Unknown, reason(ByteArray(0)))
        val old = byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte())
        assertEquals(StatementRead.Reason.OldExcel, reason(old))
        val photo = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())
        assertEquals(StatementRead.Reason.Picture, reason(photo))
        assertEquals(StatementRead.Reason.Locked, reason("%PDF-1.4".toByteArray()))
    }

    @Test
    fun readsCsvInBothEncodings() {
        val text = "תאריך,תיאור,סכום\r\n01/12/2026,\"סופר, \"\"הכל\"\"\",50.00\r\n" +
            "02/12/2026,סה\"כ,1.00"
        val expected = listOf(
            listOf("תאריך", "תיאור", "סכום"),
            listOf("01/12/2026", "סופר, \"הכל\"", "50.00"),
            listOf("02/12/2026", "סה\"כ", "1.00")
        )
        assertEquals(expected, rows(text.toByteArray()))
        assertEquals(expected, rows(("\uFEFF" + text).toByteArray()))
        assertEquals(expected, rows(text.toByteArray(Charset.forName("windows-1255"))))
        assertEquals(expected, rows(byteArrayOf(-1, -2) + text.toByteArray(Charsets.UTF_16LE)))
        listOf(";", "\t").forEach { separator ->
            assertEquals(
                listOf(listOf("תאריך", "סכום"), listOf("01/12/2026", "1,234.50")),
                rows("תאריך${separator}סכום\n01/12/2026${separator}1,234.50".toByteArray())
            )
        }
    }

    @Test
    fun aSeparatorInsideAValueIsNotTheFiles() {
        val text = "Date;Description;Amount\n01/12/2026;\"A,B,C,D,E,F\";50.00"
        assertEquals(
            listOf(
                listOf("Date", "Description", "Amount"),
                listOf("01/12/2026", "A,B,C,D,E,F", "50.00")
            ),
            rows(text.toByteArray())
        )
    }

    @Test
    fun balancesOverTheTableDoNotTellItsSeparator() {
        val text = "Opening balance,01/12/2026,100.00\nClosing balance,03/12/2026,50.00\n" +
            "Date;Description;Amount\n01/12/2026;Gas;10\n02/12/2026;Shop;20\n03/12/2026;Water;20"
        assertEquals(listOf("03/12/2026", "Water", "20"), rows(text.toByteArray()).last())
        // Nor do two tables' worth of titles, when only one has whole amounts under them.
        val titled = "Date,Description,Amount\nDate;Description;Amount\n01/12/2026;Gas;10"
        assertEquals(listOf("01/12/2026", "Gas", "10"), rows(titled.toByteArray()).last())
    }

    @Test
    fun whatIsWrittenOverTheTableDoesNotTellItsSeparator() {
        val over = "Bank, branch 123\nAccount, 4567\nPeriod, December 2026\n"
        listOf("Date;Description;Debit;Credit;Balance", "א;ב;ג;ד;ה").forEach { titles ->
            val rows = rows("$over$titles\n01/12/2026;Gas, big;1,210.00;;90.00".toByteArray())
            assertEquals(listOf("01/12/2026", "Gas, big", "1,210.00", "", "90.00"), rows.last())
        }
    }

    @Test(timeout = 20_000)
    fun aPageOfNothingButStartsIsReadQuickly() {
        val table = "<table><tr><td>א</td><td>1</td></tr></table>"
        listOf(
            "<!--",
            "<script>",
            "<style ",
            "<head",
            "<a ",
            "<!---->",
            "<b>",
            "<script></script  >",
            "<script></script "
        ).forEach { start ->
            val page = table + start.repeat(200_000) + table
            assertEquals(start, listOf("א", "1"), rows(page.toByteArray()).first())
        }
        val hidden = "<!--$table--><STYLE>$table</style ><script>$table</script>"
        assertEquals(1, rows((hidden + table).toByteArray()).size)
        // The first end is no whole one, and the other is no name the app knows.
        val odd = "<script>$table</scripts></SCRIPT\n>$table<\u017Fcript>"
        assertEquals(1, rows(odd.toByteArray()).size)
    }

    @Test
    fun aCellLongerThanExcelAllowsIsCutShort() {
        val long = "א".repeat(MAX_CELL_CHARS + 10)
        val page = "<table><tr><td>$long<br>$long</td><td>1</td></tr></table>"
        val sheet = "<worksheet><sheetData><row><c t=\"s\"><v>0</v></c>" +
            "<c t=\"str\"><v>$long</v></c></row></sheetData></worksheet>"
        val strings = "<sst><si><t>$long</t></si></sst>"
        listOf(
            "$long,1\n\"$long\",2".toByteArray(),
            page.toByteArray(),
            zip(SHEET_1 to sheet, "xl/sharedStrings.xml" to strings)
        ).forEach { file ->
            val cells = rows(file).flatten().filter { it.length > 1 }
            assertTrue(cells.isNotEmpty())
            cells.forEach { assertEquals(MAX_CELL_CHARS, it.length) }
        }
    }

    @Test
    fun readsAWebPageNamedXls() {
        val page = """
            <html><head><title>1</title></head>
            <script>"<table><tr><td>no</td></tr>"</script>
            <table><tr><th colspan="2">תאריך&nbsp;ערך</th><th>חובה</th></tr>
            <tr><td>01/12/2026<td>א &amp; ב<br>ג</td><td title="a>b">&#8362;5</td></tr></table></html>
        """.trimIndent()
        assertEquals(
            listOf(listOf("תאריך ערך", "", "חובה"), listOf("01/12/2026", "א & ב ג", "₪5")),
            rows(page.toByteArray())
        )
    }

    @Test
    fun aTagWithoutEndIsNoTrouble() {
        val page = "<table><tr><td>א</td><td>1</td></tr></table><a " + "\"\"".repeat(200_000) + ">"
        assertEquals(listOf(listOf("א", "1")), rows(page.toByteArray()))
    }
}
