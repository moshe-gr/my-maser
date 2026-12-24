package com.example.mymaser.finance.statement

import com.example.mymaser.ai.PdfOpen
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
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

private fun read(bytes: ByteArray) =
    readStatementFile(bytes, { _, _ -> PdfOpen.Locked }, emptyList())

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
    fun refusesSpreadsheetsThatReachOut() {
        val attack = """<!DOCTYPE x [<!ENTITY e SYSTEM "file:///etc/passwd">]>
            <worksheet><sheetData><row><c t="str"><v>&e;</v></c><c><v>1</v></c></row></sheetData>
            </worksheet>"""
        assertEquals(StatementRead.Reason.Unknown, reason(zip(SHEET_1 to attack)))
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
}
