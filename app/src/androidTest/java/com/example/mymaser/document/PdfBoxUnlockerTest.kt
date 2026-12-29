package com.example.mymaser.document

import android.content.Context
import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.mymaser.ai.quickadd.NoteDay
import com.example.mymaser.ai.quickadd.findDay
import com.example.mymaser.ai.reading.mayHoldAmount
import com.example.mymaser.ai.reading.redactMessage
import com.example.mymaser.ai.reading.redactPdfText
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

private const val BUNDLED_FONT = "com/tom_roush/pdfbox/resources/ttf/LiberationSans-Regular.ttf"

@RunWith(AndroidJUnit4::class)
class PdfBoxUnlockerTest {

    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val unlocker = PdfBoxUnlocker(context)

    private fun payslip(
        userPassword: String?,
        font: (PDDocument) -> PDFont = { PDType1Font.HELVETICA }
    ): ByteArray {
        PDDocument().use { document ->
            val page = PDPage()
            document.addPage(page)
            PDPageContentStream(document, page).use { stream ->
                stream.beginText()
                stream.setFont(font(document), 12f)
                stream.newLineAtOffset(72f, 700f)
                stream.showText("Acme Ltd payslip 10/2026  Gross 16,450.00  Net 12,880.50")
                stream.endText()
            }
            if (userPassword != null) {
                document.protect(
                    StandardProtectionPolicy("owner-pw", userPassword, AccessPermission())
                )
            }
            return ByteArrayOutputStream().also { document.save(it) }.toByteArray()
        }
    }

    /** Claims that glyph numbers are the text, as some payroll software does. */
    private fun fontWithWrongUnicodeMap(document: PDDocument): PDFont =
        context.assets.open(BUNDLED_FONT).use { PDType0Font.load(document, it, false) }
            .also { it.cosObject.setItem(COSName.TO_UNICODE, COSName.IDENTITY_H) }

    @Test
    fun aPlainPdfIsLeftAsAFile() {
        val opened = unlocker.open(payslip(null), listOf("123456789"))
        assertEquals(PdfOpen.NotLocked(pages = 1), opened)
    }

    @Test
    fun aLockedPdfOpensOnlyWithItsPassword() {
        val locked = payslip("123456789")
        assertEquals(PdfOpen.Locked, unlocker.open(locked, emptyList()))
        assertEquals(PdfOpen.Locked, unlocker.open(locked, listOf("000000000")))
        val opened = unlocker.open(locked, listOf("000000000", "123456789"))
        assertTrue(opened is PdfOpen.Text && opened.text.contains("Net 12,880.50"))
    }

    @Test
    fun aPlainPdfsTextCanBeRead() {
        assertTrue(unlocker.read(payslip(null))?.text.orEmpty().contains("Net 12,880.50"))
    }

    @Test
    fun onlyAPdfWithPagesLeftUnreadIsLong() {
        fun pages(count: Int) = PDDocument().use { document ->
            repeat(count) { document.addPage(PDPage()) }
            ByteArrayOutputStream().also { document.save(it) }.toByteArray()
        }
        listOf(MAX_READ_PAGES to false, MAX_READ_PAGES + 1 to true).forEach { [count, isLong] ->
            assertEquals(PdfOpen.NotLocked(isLong, count), unlocker.open(pages(count), emptyList()))
        }
        // Pages with nothing on them could be read all the same.
        assertNull(unlocker.read(pages(2)))
    }

    /** A scanned page may hide between others, and a blank one is no scan. */
    @Test
    fun pagesThatArePicturesAreToldApart() {
        val text: PDPageContentStream.() -> Unit = {
            beginText()
            setFont(PDType1Font.HELVETICA, 12f)
            newLineAtOffset(72f, 700f)
            showText("Received 45.00")
            endText()
        }
        val line: PDPageContentStream.() -> Unit = {
            moveTo(72f, 600f)
            lineTo(300f, 600f)
            stroke()
        }

        fun pictured(vararg pages: PDPageContentStream.(PDDocument) -> Unit): List<String>? {
            val bytes = PDDocument().use { document ->
                pages.forEach { draw ->
                    val page = PDPage()
                    document.addPage(page)
                    PDPageContentStream(document, page).use { it.draw(document) }
                }
                ByteArrayOutputStream().also { document.save(it) }.toByteArray()
            }
            return unlocker.read(bytes)?.pictured?.map { it.trim() }
        }

        val picture: PDPageContentStream.(PDDocument) -> Unit = { document ->
            val bitmap = Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888)
            drawImage(LosslessFactory.createFromImage(document, bitmap), 72f, 300f)
        }
        assertEquals(listOf(""), pictured({ text() }, picture))
        assertEquals(
            listOf("Received 45.00"),
            pictured({ document ->
                text()
                picture(document)
            })
        )
        // Letters may be drawn as lines, so those count too, with what text there is beside them.
        assertEquals(listOf(""), pictured({ text() }, { line() }))
        assertEquals(emptyList<String>(), pictured({ text() }, {}))
        assertEquals(
            listOf("Received 45.00"),
            pictured(
                {
                    text()
                    line()
                },
                {}
            )
        )
    }

    @Test
    fun aPdfThatCannotBeReadIsNotTakenForAScan() {
        val damaged = byteArrayOf(1, 2, 3)
        assertEquals(PdfOpen.NotLocked(), unlocker.open(damaged, emptyList()))
        assertEquals(PdfOpen.Text("", isPartial = true), unlocker.read(damaged))
    }

    /** Three pages, and what [change] made of the second, locked with [password] if there's one. */
    private fun threePages(password: String? = null, change: (PDPage) -> Unit): ByteArray {
        fun PDDocument.toBytes() = ByteArrayOutputStream().also { save(it) }.toByteArray()
        val whole = PDDocument().use { document ->
            // Holds only the letters that are used, and no table of its own of what they are.
            val font = context.assets.open(BUNDLED_FONT).use { PDType0Font.load(document, it) }
            repeat(3) { index ->
                val page = PDPage()
                document.addPage(page)
                PDPageContentStream(document, page).use { stream ->
                    stream.beginText()
                    stream.setFont(if (index == 1) font else PDType1Font.HELVETICA, 12f)
                    stream.newLineAtOffset(72f, 700f)
                    stream.showText("Statement 01/12/2026 1,234.50 page ${index + 1}")
                    stream.endText()
                }
            }
            document.toBytes()
        }
        return PDDocument.load(whole).use { document ->
            change(document.getPage(1))
            if (password != null) {
                document.protect(StandardProtectionPolicy("owner-pw", password, AccessPermission()))
            }
            document.toBytes()
        }
    }

    private fun PDPage.font() = resources.getFont(resources.fontNames.first()).cosObject

    @Test
    fun aPageThatCannotBeReadIsNoticedAndHidesNoneOfTheOthers() {
        assertEquals(false, unlocker.read(threePages {})?.isPartial)
        listOf<(PDPage) -> Unit>(
            { it.font().setItem(COSName.TO_UNICODE, COSName.IDENTITY_H) },
            { it.font().removeItem(COSName.TO_UNICODE) },
            {
                val contents = it.cosObject.getDictionaryObject(COSName.CONTENTS) as COSStream
                contents.setItem(COSName.FILTER, COSName.getPDFName("Unknown"))
            }
        ).forEachIndexed { index, change ->
            val read = unlocker.read(threePages(change = change))
            assertEquals("$index", true, read?.isPartial)
            assertEquals("$index", setOf(1, 3), read?.glyphs.orEmpty().map { it.page }.toSet())
            assertTrue("$index", read?.text.orEmpty().contains("page 3"))
            // A password doesn't hide that.
            assertEquals("$index", read, unlocker.open(threePages("pw12", change), listOf("pw12")))
        }
    }

    /** Android's regex engine differs from the JVM's that unit tests run on. */
    @Test
    fun redactionWorksOnAndroid() {
        assertEquals(
            "בנק ••• סניף ••• חשבון •••\n••• ןובשח\nNet paid November 2026 12,880.50",
            redactPdfText(
                "בנק 12 סניף 345 חשבון 123456\n123456 ןובשח\nת.ז 1234\nNet paid November 2026 12,880.50",
                emptyList()
            )
        )
        assertEquals(
            "כתובת: ••• סכום: 180 קבלה מס' 12345678 טלפון •••",
            redactMessage(
                "כתובת: הרצל 5 ירושלים סכום: 180 קבלה מס' 12345678 טלפון 0521234567",
                emptyList()
            )
        )
        assertTrue(mayHoldAmount("180 ש\"ח"))
    }

    @Test
    fun quickAddDatesAreReadOnAndroid() {
        val today = LocalDate.of(2026, 11, 12)
        assertEquals(
            NoteDay.Found(LocalDate.of(2026, 10, 5), 0..11),
            findDay("ב-5 באוקטובר תרמתי 180", today, emptyList())
        )
    }

    @Test
    fun aWrongUnicodeMapIsReplacedByTheFontsOwnTable() {
        val opened =
            unlocker.open(payslip("123456789", ::fontWithWrongUnicodeMap), listOf("123456789"))
        assertTrue(
            opened.toString(),
            opened is PdfOpen.Text && opened.text.contains("Net 12,880.50")
        )
    }
}
