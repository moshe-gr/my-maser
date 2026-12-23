package com.example.mymaser.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RedactionTest {

    private fun message(text: String) = redactMessage(text, listOf("123456789", "2026"))

    private fun pdf(text: String) = redactPdfText(text, emptyList())

    @Test
    fun `what identifies the user is removed from an email, the donation stays`() {
        val redacted = message(
            """
            שלום משה, תודה על תרומתך ליד אליעזר
            ת.ז: 12345678-2 טלפון: 052-1234567 מייל: dana@example.co.il
            סכום: 180 ש"ח תאריך: 05/11/2026
            כרטיס 4580 1234 5678 9015
            https://example.org/receipt?token=abc123
            """.trimIndent()
        )
        listOf("12345678", "1234567", "dana", "9015", "abc123").forEach {
            assertFalse(it, redacted.contains(it))
        }
        listOf("יד אליעזר", "סכום: 180 ש\"ח", "05/11/2026", "(link)").forEach {
            assertTrue(it, redacted.contains(it))
        }
    }

    @Test
    fun `an email that is one long line keeps its amount beside the labels removed`() {
        assertEquals(
            "קבלה לכבוד: דנה כתובת: ••• סכום: 180 תודה",
            message("קבלה לכבוד: דנה כתובת: הרצל 5 ירושלים סכום: 180 תודה")
        )
        assertEquals("כתובת: ••• ₪180", message("כתובת: הרצל 5 ירושלים ₪180"))
        assertEquals("כתובת: ••• 180 ש\"ח", message("כתובת: הרצל 5 ירושלים 180 ש\"ח"))
    }

    @Test
    fun `an address on the line after its label is removed`() {
        assertEquals("כתובת:\n•••\nסכום: 180", message("כתובת:\nהרצל 5 ירושלים\nסכום: 180"))
        assertEquals("Address:\n\n•••", message("Address:\n\n5 Herzl, Jerusalem"))
        assertEquals("Address:\nTotal 180", message("Address:\nTotal 180"))
    }

    @Test
    fun `streets are removed from a message only where they're marked as one`() {
        assertEquals("גר ב •••, ירושלים", message("גר ב רחוב הרצל 5, ירושלים"))
        assertEquals("••• •••", message("הרצל 5 ירושלים 9100000"))
        listOf(
            "תרמת 180, תודה רבה",
            "You gave 180, thank you",
            "סך 180 שקלים טלפון •••",
            "December 8, Tuesday"
        ).forEach { assertEquals(it, message(it)) }
    }

    @Test
    fun `a short password isn't removed from a message, as it may be a year or an amount`() {
        assertEquals("שולם ב 2026", message("שולם ב 2026"))
        assertEquals("•••", message("123456789"))
    }

    @Test
    fun `marks for text direction don't hide what's beside them`() {
        assertEquals("טלפון •••", message("טלפון \u200E052-1234567\u200F"))
    }

    @Test
    fun `a receipt's own number stays, other long numbers don't`() {
        listOf(
            "קבלה מס' 12345678",
            "מספר קבלה: 12345678",
            "קבלה על תרומה מספר 12345678",
            "Receipt No. 12345678",
            "Receipt #12345678",
            "12345678 'סמ הלבק",
            "12345678 :הלבק רפסמ"
        ).forEach {
            assertEquals(it, pdf(it))
            assertEquals(it, message(it))
        }
        listOf(
            "קבלה נשלחה לטלפון 0521234567",
            "קבלה עבור ת.ז מספר 12345678",
            "קבלה עבור משה כהן 12345678",
            "Receipt for account number 12345678",
            "מספר עסקה 12345678"
        ).forEach {
            assertFalse(it, pdf(it).contains("1234567"))
            assertFalse(it, message(it).contains("1234567"))
        }
    }

    @Test
    fun `amounts beside bank words stay when they're marked as amounts`() {
        listOf(
            "הועברו לחשבון 5000 ש\"ח",
            "Account credited: ₪500",
            "חשבון סכום 500",
            "Account 500 NIS"
        )
            .forEach {
                assertEquals(it, pdf(it))
                assertEquals(it, message(it))
            }
        assertEquals("חשבון •••", pdf("חשבון 5000"))
    }

    @Test
    fun `a PDF line with an address keeps only its amounts`() {
        assertEquals("••• 1,180.00 ₪50", pdf("כתובת: הרצל 5 ירושלים 1,180.00 ₪50"))
        assertEquals("", pdf("כתובת: הרצל 5 ירושלים"))
    }

    @Test
    fun `an amount in a PDF isn't taken for a house number`() {
        listOf(
            "סכום 180, תודה",
            "תרומה 180 עבור טלפון •••",
            "Total 180, thank you",
            "ILS 180, paid"
        )
            .forEach { assertEquals(it, pdf(it)) }
        assertEquals("•••, ירושלים", pdf("הרצל 5, ירושלים"))
        assertEquals("•••", pdf("הרצל 5 ירושלים טל 02-6234567").trim().removeSuffix(" •••"))
    }

    @Test
    fun `text that may hold an amount is told apart from text that can't`() {
        listOf("₪180", "180 ש\"ח", "NIS 50", "1,200", "99.90", "סכום: 180", "Total: 5", "180 תרומה")
            .forEach { assertTrue(it, mayHoldAmount(it)) }
        listOf(
            "",
            "תודה על התרומה",
            "Your receipt is attached",
            "Sent 12/2026 at 10:30",
            "Order 1234567"
        )
            .forEach { assertFalse(it, mayHoldAmount(it)) }
    }

    private class FakeUnlocker(private val open: String?) : PdfUnlocker {
        override fun open(bytes: ByteArray, passwords: List<String>) = PdfOpen.NotLocked

        override fun read(bytes: ByteArray) = open?.let { PdfOpen.Text(it) }
    }

    private fun prepared(input: AiInput, pdfText: String? = null, redactAll: Boolean = true) =
        unlockPdfs(listOf(input), FakeUnlocker(pdfText), listOf("123456789"), redactAll = redactAll)
            .inputs.single()

    @Test
    fun `a PDF that isn't locked is sent as redacted text`() {
        val file = AiInput.File(byteArrayOf(1), MIME_PDF)
        val sent = prepared(file, "ת.ז 123456789\nקבלה 77 סכום ₪180") as AiInput.Text
        assertTrue(sent.text.endsWith("\nקבלה 77 סכום ₪180"))
        assertFalse(sent.text.contains("123456789"))
    }

    @Test
    fun `a scan, a photo and a chat's PDF stay files`() {
        val file = AiInput.File(byteArrayOf(1), MIME_PDF)
        val photo = AiInput.File(byteArrayOf(1), "image/jpeg")
        assertEquals(file, prepared(file, pdfText = null))
        assertEquals(file, prepared(file, pdfText = "Scanned by CamScanner"))
        assertEquals(photo, prepared(photo, pdfText = "₪180"))
        assertEquals(file, prepared(file, pdfText = "₪180", redactAll = false))
    }

    @Test
    fun `text is redacted once, and the user's own note not at all`() {
        val once = prepared(AiInput.Text("סכום 180 טלפון 0521234567"))
        assertEquals(AiInput.Text("סכום 180 טלפון •••", isReady = true), once)
        assertEquals(once, prepared(once))
        val note = AiInput.Text("gave 180 to 0521234567", isReady = true)
        assertEquals(note, prepared(note))
    }
}
