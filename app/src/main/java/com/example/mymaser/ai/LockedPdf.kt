package com.example.mymaser.ai

import android.content.Context
import com.example.mymaser.settings.pdfPasswords
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What opening a PDF on the phone gave. */
sealed interface PdfOpen {
    data object NotLocked : PdfOpen
    data object Locked : PdfOpen

    /** Opened with a password but holds no readable text, e.g. a scan. */
    data object NoText : PdfOpen
    data class Text(val text: String) : PdfOpen
}

fun interface PdfUnlocker {
    fun open(bytes: ByteArray, passwords: List<String>): PdfOpen
}

/** Inputs ready to send, with locked PDFs replaced by their redacted text or left out. */
data class Unlocked(val inputs: List<AiInput>, val locked: Int, val unreadable: Int)

private const val MAX_PDF_TEXT_CHARS = 20_000
private const val MIN_PASSWORD_LENGTH_TO_REDACT = 4

/** Labels of lines that hold the employee's ID or address, as written and as PDF text reverses them. */
private val SENSITIVE_LABELS = listOf("ת.ז", "ת\"ז", "ת״ז", "תעודת זהות", "מספר זהות", "כתובת")
    .flatMap { listOf(it, it.reversed()) } + listOf("address", "id no", "id number")

/** Seven or more digits, maybe dash-separated: ID, bank account and phone numbers, never amounts. */
private val LONG_NUMBER = Regex("\\d(?:-?\\d){6,}")

/** Street and house number before a town, e.g. `הרצל 5, ירושלים`; often on the employer's line, with no label. */
private val STREET_AND_NUMBER = Regex("[\\p{L}\"'׳״.-]+ +\\d{1,3}(?=, *\\p{L})")

/**
 * A locked PDF's text with what identifies the person removed: the password itself, long numbers,
 * street addresses, and lines labeled as ID or address.
 */
fun redactPdfText(text: String, passwords: List<String>): String {
    var result = text
    passwords.filter { it.length >= MIN_PASSWORD_LENGTH_TO_REDACT }.forEach { result = result.replace(it, "•••") }
    return result.lines()
        .filterNot { line -> SENSITIVE_LABELS.any { line.contains(it, ignoreCase = true) } }
        .joinToString("\n") { it.replace(LONG_NUMBER, "•••").replace(STREET_AND_NUMBER, "•••") }
        .take(MAX_PDF_TEXT_CHARS)
}

/** Control characters never appear in a row in real text; digits read as glyph numbers become them. */
private val GLYPH_NUMBERS = Regex("[\\u0001-\\u0008\\u000B\\u000C\\u000E-\\u001F]{4,}")

/** PDF text that came out as glyph numbers instead of letters; it can't be read, nor redacted. */
fun isGarbled(text: String): Boolean = GLYPH_NUMBERS.containsMatchIn(text)

/** Opens locked PDFs among [inputs]; other inputs pass through unchanged. */
fun unlockPdfs(inputs: List<AiInput>, unlocker: PdfUnlocker, passwords: List<String>): Unlocked {
    var locked = 0
    var unreadable = 0
    val opened = inputs.mapNotNull { input ->
        if (input !is AiInput.File || input.mimeType != MIME_PDF) return@mapNotNull input
        when (val result = unlocker.open(input.bytes, passwords)) {
            PdfOpen.NotLocked -> input
            PdfOpen.Locked -> null.also { locked++ }
            PdfOpen.NoText -> null.also { unreadable++ }
            is PdfOpen.Text -> AiInput.Text(LOCKED_PDF_HEADER + redactPdfText(result.text, passwords))
        }
    }
    return Unlocked(opened, locked, unreadable)
}

private const val LOCKED_PDF_HEADER = "Text of a password-protected PDF, read on the user's phone:\n"

/** Reads locked PDFs with PDFBox, so only their text, never the file, is sent on. */
class PdfBoxUnlocker(context: Context) : PdfUnlocker {

    init {
        PDFBoxResourceLoader.init(context.applicationContext)
    }

    override fun open(bytes: ByteArray, passwords: List<String>): PdfOpen {
        try {
            PDDocument.load(bytes).close()
            return PdfOpen.NotLocked
        } catch (_: InvalidPasswordException) {
            // Needs a password; tried below.
        } catch (_: IOException) {
            return PdfOpen.NotLocked
        }
        for (password in passwords) {
            val text = try {
                readText(bytes, password).let { if (isGarbled(it)) readText(bytes, password, trustUnicodeMaps = false) else it }
            } catch (_: IOException) {
                continue
            }
            return if (text.isBlank() || isGarbled(text)) PdfOpen.NoText else PdfOpen.Text(text)
        }
        return PdfOpen.Locked
    }

    /**
     * Some payroll software writes the fonts' ToUnicode maps wrongly. Without [trustUnicodeMaps]
     * they're dropped, and PDFBox falls back to the character table inside each embedded font.
     */
    private fun readText(bytes: ByteArray, password: String, trustUnicodeMaps: Boolean = true): String =
        PDDocument.load(bytes, password).use { document ->
            if (!trustUnicodeMaps) {
                document.document.getObjectsByType(COSName.FONT)
                    .mapNotNull { it.`object` as? COSDictionary }
                    .filter { it.getCOSName(COSName.SUBTYPE) == COSName.TYPE0 }
                    .forEach { it.removeItem(COSName.TO_UNICODE) }
            }
            PDFTextStripper().apply { sortByPosition = true }.getText(document)
        }
}

/** Opens locked PDFs with the passwords saved in Settings, off the main thread. */
class LockedPdfOpener(private val context: Context) {

    private val unlocker by lazy { PdfBoxUnlocker(context) }

    suspend fun open(inputs: List<AiInput>): Unlocked {
        if (inputs.none { it is AiInput.File && it.mimeType == MIME_PDF }) return Unlocked(inputs, 0, 0)
        val passwords = context.pdfPasswords()
        return withContext(Dispatchers.Default) { unlockPdfs(inputs, unlocker, passwords) }
    }
}
