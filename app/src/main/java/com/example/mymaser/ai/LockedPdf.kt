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

    /** Opened with a password but holds no readable text, e.g. a scan or a damaged file. */
    data object NoText : PdfOpen

    data class Text(val text: String) : PdfOpen
}

fun interface PdfUnlocker {
    fun open(bytes: ByteArray, passwords: List<String>): PdfOpen

    /** The text of a PDF that isn't locked, or null when it holds none that's readable. */
    fun textOf(bytes: ByteArray): String? = null
}

/** Inputs ready to send, with locked PDFs replaced by their redacted text or left out. */
data class Unlocked(val inputs: List<AiInput>, val locked: Int, val unreadable: Int)

/** For imports and the Gmail check, whose payslips and receipts are short. */
const val MAX_PDF_TEXT_CHARS = 20_000

/**
 * For PDFs that aren't locked, which may be a long statement. Far more than any payslip or receipt,
 * so entries aren't lost to the cut, and still within what Gemini takes at once.
 */
const val MAX_OPEN_PDF_TEXT_CHARS = 200_000

/**
 * The chat compares whole documents, such as a year's statement, so far more is kept. It's for all
 * the locked PDFs in a conversation together, since every request sends their text again.
 */
const val MAX_CHAT_PDF_TEXT_CHARS = 200_000

internal const val PDF_TEXT_CUT =
    "\n(This PDF's text is too long; the rest of it is missing here.)"

/** Control characters never appear in a row in real text; digits read as glyph numbers become them. */
private val GLYPH_NUMBERS = Regex("[\\u0001-\\u0008\\u000B\\u000C\\u000E-\\u001F]{4,}")

/** PDF text that came out as glyph numbers instead of letters; it can't be read, nor redacted. */
fun isGarbled(text: String): Boolean = GLYPH_NUMBERS.containsMatchIn(text)

/**
 * Opens locked PDFs among [inputs]; other inputs pass through unchanged. With [redactAll], message
 * text and PDFs that aren't locked are sent as redacted text too. Photos, and PDFs whose text shows
 * no amount, such as scans, can only be read as they are.
 */
fun unlockPdfs(
    inputs: List<AiInput>,
    unlocker: PdfUnlocker,
    passwords: List<String>,
    maxChars: Int = MAX_PDF_TEXT_CHARS,
    redactAll: Boolean = false
): Unlocked {
    var locked = 0
    var unreadable = 0

    fun openText(file: AiInput.File): AiInput {
        val text = unlocker.textOf(file.bytes)?.takeIf(::mayHoldAmount) ?: return file
        val others = passwords.filter { it.length >= MIN_OTHER_PASSWORD_LENGTH }
        val redacted = redactPdfText(text, others, MAX_OPEN_PDF_TEXT_CHARS)
        return AiInput.Text(OPEN_PDF_HEADER + redacted, isReady = true)
    }

    val opened = inputs.mapNotNull { input ->
        if (input is AiInput.Text && redactAll && !input.isReady) {
            return@mapNotNull AiInput.Text(redactMessage(input.text, passwords), isReady = true)
        }
        if (input !is AiInput.File || input.mimeType != MIME_PDF) return@mapNotNull input
        when (val result = unlocker.open(input.bytes, passwords)) {
            PdfOpen.NotLocked -> if (redactAll) openText(input) else input

            PdfOpen.Locked -> null.also { locked++ }

            PdfOpen.NoText -> null.also { unreadable++ }

            is PdfOpen.Text -> AiInput.Text(
                LOCKED_PDF_HEADER + redactPdfText(result.text, passwords, maxChars),
                isReady = true
            )
        }
    }
    return Unlocked(opened, locked, unreadable)
}

private const val LOCKED_PDF_HEADER =
    "Text of a password-protected PDF, read on the user's phone:\n"

private const val OPEN_PDF_HEADER = "Text of a PDF, read on the user's phone:\n"

/** How much of a locked PDF's own text [sent] holds, or null when it's any other text. */
internal fun lockedPdfChars(sent: String): Int? = sent.takeIf { it.startsWith(LOCKED_PDF_HEADER) }
    ?.removePrefix(LOCKED_PDF_HEADER)?.removeSuffix(PDF_TEXT_CUT)?.length

/**
 * Reads locked PDFs with PDFBox, so only their text, never the file, is sent on. PDFBox also
 * throws unchecked exceptions on damaged files.
 */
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
        } catch (_: RuntimeException) {
            return PdfOpen.NotLocked
        }
        for (password in passwords) {
            val text = try {
                readableText(bytes, password)
            } catch (_: InvalidPasswordException) {
                continue
            } catch (_: IOException) {
                return PdfOpen.NoText
            } catch (_: RuntimeException) {
                return PdfOpen.NoText
            }
            return if (text == null) PdfOpen.NoText else PdfOpen.Text(text)
        }
        return PdfOpen.Locked
    }

    override fun textOf(bytes: ByteArray): String? = try {
        readableText(bytes, password = "")
    } catch (_: IOException) {
        null
    } catch (_: RuntimeException) {
        null
    }

    private fun readableText(bytes: ByteArray, password: String): String? =
        readText(bytes, password).let {
            if (isGarbled(it)) readText(bytes, password, trustUnicodeMaps = false) else it
        }.takeUnless { it.isBlank() || isGarbled(it) }

    /**
     * Some payroll software writes the fonts' ToUnicode maps wrongly. Without [trustUnicodeMaps]
     * they're dropped, and PDFBox falls back to the character table inside each embedded font.
     */
    private fun readText(
        bytes: ByteArray,
        password: String,
        trustUnicodeMaps: Boolean = true
    ): String = PDDocument.load(bytes, password).use { document ->
        if (!trustUnicodeMaps) {
            document.document.getObjectsByType(COSName.FONT)
                .mapNotNull { it.`object` as? COSDictionary }
                .filter { it.getCOSName(COSName.SUBTYPE) == COSName.TYPE0 }
                .forEach { it.removeItem(COSName.TO_UNICODE) }
        }
        PDFTextStripper().apply { sortByPosition = true }.getText(document)
    }
}

/** Opens PDFs with the passwords saved in Settings, off the main thread. */
class LockedPdfOpener(private val context: Context) {

    private val unlocker by lazy { PdfBoxUnlocker(context) }

    /** Keeps at most [maxChars] of each PDF's text. */
    suspend fun open(inputs: List<AiInput>, maxChars: Int = MAX_PDF_TEXT_CHARS): Unlocked {
        if (inputs.none { it is AiInput.File && it.mimeType == MIME_PDF }) {
            return Unlocked(
                inputs,
                0,
                0
            )
        }
        val passwords = context.pdfPasswords()
        return withContext(Dispatchers.Default) {
            unlockPdfs(inputs, unlocker, passwords, maxChars)
        }
    }

    /**
     * For imports and the Gmail check, which only need amounts, names and dates: message text and
     * every PDF that has text are redacted as well.
     */
    suspend fun openRedacted(inputs: List<AiInput>): Unlocked {
        val passwords = context.pdfPasswords()
        return withContext(Dispatchers.Default) {
            unlockPdfs(inputs, unlocker, passwords, redactAll = true)
        }
    }
}
