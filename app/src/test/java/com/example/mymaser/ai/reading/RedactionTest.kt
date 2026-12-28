package com.example.mymaser.ai.reading

import com.example.mymaser.ai.gemini.AiInput
import com.example.mymaser.document.MIME_PDF
import com.example.mymaser.document.PdfOpen
import com.example.mymaser.document.PdfUnlocker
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
    fun `an amount named by a word alone stays beside an address, and the house number doesn't`() {
        assertEquals("••• סכום: 180", pdf("כתובת: הרצל 5 ירושלים סכום: 180").trim())
        assertEquals("", pdf("כתובת: הרצל 5 ירושלים").trim())
        val id = pdf("ת.ז: 123456789 תשלום: 987654321")
        assertFalse("123456" in id || "987654" in id)
    }

    @Test
    fun `a date written with dashes stays`() {
        listOf("05-11-2026", "2026-11-05").forEach { assertEquals(it, message(it)) }
        listOf("45-11-2026", "2026-31-05", "05-11-20261", "03-1234567")
            .forEach { assertEquals("•••", message(it)) }
    }

    @Test
    fun `a date of birth goes however it's written, and the payment's date stays`() {
        listOf(
            "Date of birth: 2001-11-05" to "Date of birth: •••",
            "DOB 05/11/2001, paid 05-11-2026" to "DOB •••, paid 05-11-2026",
            "Birthday: 5.11.1980" to "Birthday: •••",
            "Born 5 November 2001, paid 5 November 2026" to "Born •••, paid 5 November 2026",
            "תאריך לידה: 5 בנובמבר 2001" to "תאריך לידה: •••",
            "תאריך לידה: 05-11-2001" to "תאריך לידה: •••",
            "תאריך לידה (לועזי): 05/11/2001 תאריך תשלום: 05/11/2026" to
                "תאריך לידה (לועזי): ••• תאריך תשלום: 05/11/2026"
        ).forEach { [text, hidden] ->
            assertEquals(hidden, message(text))
            assertEquals(hidden, pdf(text))
        }
        assertEquals("••• :הדיל ךיראת", pdf("05-11-2001 :הדיל ךיראת"))
        assertEquals("••• :הדיל ךיראת", pdf("2001 רבמבונב 5 :הדיל ךיראת"))
        assertEquals("05-11-2026 :םולשת ךיראת", pdf("05-11-2026 :םולשת ךיראת"))
    }

    @Test
    fun `an amount beside an address is kept once`() {
        assertEquals("••• ₪180", pdf("תבותכ: הפיח 5 לצרה ₪180 םוכס"))
        assertEquals("••• סכום: 180", pdf("כתובת: הרצל 5 ירושלים סכום: 180"))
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
    fun `amounts beside bank words stay when a word marks them, account numbers don't`() {
        listOf(
            "תרמת בהעברה בנקאית 500",
            "Paid by bank transfer 500",
            "Donation 500 bank transfer",
            "על סך 500 בנק לאומי",
            "Account: NIS 500"
        ).forEach {
            assertEquals(it, pdf(it))
            assertEquals(it, message(it))
        }
        assertEquals("סכום: 180 חשבון •••", message("סכום: 180 חשבון 12-345"))
        assertEquals("תשלום לחשבון •••", message("תשלום לחשבון 12345"))
        assertEquals(
            "Paid to 12-345 account".replace("12-345", "•••"),
            pdf("Paid to 12-345 account")
        )
    }

    @Test
    fun `amounts in a line that PDF text reversed are kept too`() {
        listOf("ח\"ש 5000 ןובשחל ורבעוה", "ןובשח 500 :םוכס", "ח\"ש 180 :כ\"הס")
            .forEach { assertEquals(it, pdf(it)) }
        assertEquals("••• ןובשח", pdf("5000 ןובשח"))
        listOf("ח\"ש 180 :כ\"הס", "ח\"ש 180 םוכס", "םילקש 180", "180 :םוכס")
            .forEach { assertTrue(it, mayHoldAmount(it)) }
    }

    @Test
    fun `addresses and links are removed from a PDF as from a message`() {
        assertEquals("••• ירושלים", pdf("רחוב הרצל 5 ירושלים"))
        assertEquals("•••", pdf("רח' הרצל 5"))
        assertEquals("•••", pdf("5 לצרה בוחר"))
        assertEquals("כל הפרטים (link)", pdf("כל הפרטים https://pay.example.org/r?token=abc123"))
        // Lines labeled as an address go altogether.
        assertEquals("•••\nסכום: 180", pdf("כתובת:\nהרצל 5 ירושלים\nסכום: 180"))
        assertEquals("•••", pdf(":תבותכ\nםילשורי 5 לצרה"))
        assertEquals("סכום: 180", pdf("כתובת:\nסכום: 180"))
        listOf("רחוב הרצל תרומה 180", "רחוב הרצל 180 ש\"ח", "רחוב הרצל 180.50")
            .forEach { assertEquals(it, pdf(it)) }
    }

    @Test
    fun `no-break spaces and direction marks in a PDF don't keep what they're in`() {
        listOf(
            "052\u00A0123\u00A04567",
            "052\u200E 123 4567",
            "4580\u00A01234\u00A05678\u00A09015",
            "IL62\u00A00108\u00A00000\u00A00009\u00A09999\u00A0999"
        ).forEach { assertEquals("•••", pdf(it)) }
        assertEquals("•••, ירושלים", pdf("הרצל\u00A05, ירושלים"))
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
        listOf("Gross pay: 15000", "Net pay\n12500", "שכר נטו: 12500", "משכורת 9800")
            .forEach { assertTrue(it, mayHoldAmount(it)) }
        listOf(
            "",
            "Net salary for 2026",
            "תלוש שכר לעובד 1234",
            "תלוש שכר 11/2026",
            "תודה על התרומה",
            "Your receipt is attached",
            "Sent 12/2026 at 10:30",
            "Order 1234567"
        )
            .forEach { assertFalse(it, mayHoldAmount(it)) }
    }

    private class FakeUnlocker(private val open: String?) : PdfUnlocker {
        override fun open(bytes: ByteArray, passwords: List<String>) = PdfOpen.NotLocked()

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
    fun `a PDF with a page of text isn't taken for a scan, though it states no amount`() {
        val file = AiInput.File(byteArrayOf(1), MIME_PDF)
        val letter = List(20) { "Dear member number $it, welcome to our community" }
        val sent = prepared(file, (letter + "ת.ז 987654321").joinToString("\n"))
        assertFalse((sent as AiInput.Text).text.contains("987654321"))
        // A scanner's stamp is on every page.
        val stamps = List(50) { "Scanned by CamScanner" }.joinToString("\n")
        assertEquals(file, prepared(file, stamps))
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
