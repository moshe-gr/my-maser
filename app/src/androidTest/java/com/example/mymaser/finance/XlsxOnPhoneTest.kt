package com.example.mymaser.finance

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.mymaser.document.PdfOpen
import com.example.mymaser.finance.statement.StatementRead
import com.example.mymaser.finance.statement.readStatementFile
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Android reads XML with another parser than the one unit tests run on. */
@RunWith(AndroidJUnit4::class)
class XlsxOnPhoneTest {

    private fun read(sheet: String): StatementRead {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            zip.putNextEntry(ZipEntry("xl/worksheets/sheet1.xml"))
            zip.write(sheet.toByteArray())
            zip.closeEntry()
        }
        return readStatementFile(bytes.toByteArray(), { _, _ -> PdfOpen.Locked }, emptyList())
    }

    @Test
    fun readsASheet() {
        val read = read(
            "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">" +
                "<sheetData><row><c r=\"A1\" t=\"inlineStr\"><is><t>תאריך</t></is></c>" +
                "<c r=\"C1\"><v>40.099999999999994</v></c></row></sheetData></worksheet>"
        )
        assertEquals(
            listOf(listOf("תאריך", "", "40.1")),
            (read as StatementRead.Table).table.rows
        )
    }

    @Test
    fun refusesADocumentType() {
        // Without the refusal the first would be read as a table of its own.
        listOf("\"abc\"", "SYSTEM \"file:///proc/self/cmdline\"").forEach { entity ->
            val read = read(
                "<!DOCTYPE x [<!ENTITY e $entity>]>" +
                    "<worksheet><sheetData><row><c t=\"str\"><v>&e;</v></c><c><v>1</v></c>" +
                    "<c><v>2</v></c></row></sheetData></worksheet>"
            )
            assertTrue("$entity: $read", read is StatementRead.Failed)
        }
    }
}
