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
}

/** Inputs ready to send, with locked PDFs replaced by their redacted text or left out. */
data class Unlocked(val inputs: List<AiInput>, val locked: Int, val unreadable: Int)

/** For imports and the Gmail check, whose payslips and receipts are short. */
const val MAX_PDF_TEXT_CHARS = 20_000

/**
 * The chat compares whole documents, such as a year's statement, so far more is kept. It's for all
 * the locked PDFs in a conversation together, since every request sends their text again.
 */
const val MAX_CHAT_PDF_TEXT_CHARS = 200_000

internal const val PDF_TEXT_CUT =
    "\n(This PDF's text is too long; the rest of it is missing here.)"
private const val MIN_PASSWORD_LENGTH_TO_REDACT = 4

/** Labels as written and as PDF text reverses them. */
private fun hebrewLabels(vararg labels: String): String =
    labels.flatMap { listOf(it, it.reversed()) }.joinToString("|", transform = Regex::escape)

/** Labels of lines that hold the employee's ID or address. */
private val SENSITIVE_LABEL = Regex(
    hebrewLabels("ת.ז", "ת\"ז", "ת״ז", "תעודת זהות", "מספר זהות", "כתובת") +
        "|\\b(?:address|id no|id number)\\b",
    RegexOption.IGNORE_CASE
)

/**
 * Bank, branch and account numbers beside their labels, on either side since PDF text may be
 * reversed. Amounts with decimals or thousands separators, and dates like 10/2026, don't match.
 */
private val BANK_DETAILS = run {
    val label = "(?:" + hebrewLabels("בנק", "סניף", "חשבון") + "|\\b(?:bank|branch|account)\\b)"
    val number = "(?<![\\d.,/])(?<!\\d-)\\d+(?:-\\d+)*(?:/\\d{2,3})?(?![.,/-]?\\d)"
    val numbers = "$number(?: {1,3}$number){0,2}"
    Regex("($label\\D{0,15})$numbers|$numbers(?=\\D{0,3}$label)", RegexOption.IGNORE_CASE)
}

private fun String.withoutBankDetails(): String =
    replace(BANK_DETAILS) { it.groupValues[1] + "•••" }

/** Seven or more digits, maybe dash-separated: ID, bank account and phone numbers, never amounts. */
private val LONG_NUMBER = Regex("\\d(?:-?\\d){6,}")

/**
 * Mobile numbers printed with spaces, `052 123 4567` or `+972 52 123 4567`, standing alone so a row
 * of amounts isn't taken for one.
 */
private val SPACED_MOBILE =
    Regex("(?<!\\d[ .,/-]?)(?:\\+972[ -]?|0)5\\d[ -]?\\d{3}[ -]?\\d{4}(?![ .,/-]?\\d)")

/** The same in a Hebrew line, where PDF text has a number's groups last to first: `4567 123 052`. */
private val SPACED_MOBILE_REVERSED = Regex(
    "(?<!\\d[ .,/-]?)\\d{4} (?:\\d{3} (?:05\\d|5\\d \\+?972\\+?)|05\\d-?\\d{3})(?![ .,/-]?\\d)"
)

/** Card numbers as printed, `4580 1234 5678 9012` or `3782 822463 10005`, then last group first. */
private val SPACED_CARDS = listOf(
    "(?:[3-6]\\d{3}|2[2-7]\\d{2})(?: \\d{4}){3}|3[47]\\d{2} \\d{6} \\d{5}",
    "(?:\\d{4} ){3}(?:[3-6]\\d{3}|2[2-7]\\d{2})|\\d{5} \\d{6} 3[47]\\d{2}"
).map { Regex("(?<!\\d)(?<!\\d[.,/-])(?:$it)(?!\\d)(?![.,/-]\\d)") }

private fun String.withoutCards(): String {
    val [printed, reversed] = SPACED_CARDS
    return replace(printed) { if (isCard(it.value.split(' '))) "•••" else it.value }
        .replace(reversed) {
            if (isCard(it.value.split(' ').asReversed())) "•••" else it.value
        }
}

/** Tells a card from a row of amounts: its check digit fits, and amounts are mostly round. */
private fun isCard(groups: List<String>): Boolean {
    val sum = groups.joinToString("").reversed().mapIndexed { index, digit ->
        val value = digit.digitToInt() * (1 + index % 2)
        if (value > 9) value - 9 else value
    }.sum()
    return sum % 10 == 0 && groups.any { !it.endsWith('0') }
}

/** Street and house number before a town, e.g. `הרצל 5, ירושלים`; often on the employer's line, with no label. */
private val STREET_AND_NUMBER = Regex("[\\p{L}\"'׳״.-]+ +\\d{1,3}(?=, *\\p{L})")

/** The same as PDF text reverses it: `םילשורי ,5 לצרה`. */
private val STREET_AND_NUMBER_REVERSED = Regex("(?<=\\p{L} {0,3},)\\d{1,3} +[\\p{L}\"'׳״.-]+")

/** Street, number and town before a postal code already redacted, with no comma: `הרצל 5 ירושלים •••`. */
private val STREET_BEFORE_POSTCODE =
    Regex("[\\p{L}\"'׳״.-]+ +\\d{1,3} +\\p{L}+(?: \\p{L}+)? +(?=•••)")

private val EMAIL = Regex("[\\w.+-]+@[\\w-]+(?:\\.[\\w-]+)+")

/** IBANs, also grouped by spaces as printed: `IL62 0108 0000 0009 9999 999`. */
private val IBAN = Regex("\\b[A-Z]{2}\\d{2}(?: ?[A-Z\\d]{4}){2,7}(?: ?[A-Z\\d]{1,4})?\\b")

/**
 * A locked PDF's text with what identifies the person removed: the password itself, emails, IBANs,
 * card and other long numbers, bank details, street addresses, and lines labeled as ID or address.
 */
fun redactPdfText(
    text: String,
    passwords: List<String>,
    maxChars: Int = MAX_PDF_TEXT_CHARS
): String {
    var result = text
    passwords.filter {
        it.length >= MIN_PASSWORD_LENGTH_TO_REDACT
    }.forEach { result = result.replace(it, "•••") }
    val redacted = result.lines()
        .filterNot { SENSITIVE_LABEL.containsMatchIn(it) }
        .joinToString("\n") { line ->
            line.replace(EMAIL, "•••").replace(IBAN, "•••").withoutCards()
                .replace(SPACED_MOBILE, "•••").replace(SPACED_MOBILE_REVERSED, "•••")
                .withoutBankDetails()
                .replace(LONG_NUMBER, "•••")
                .replace(STREET_AND_NUMBER, "•••")
                .replace(STREET_AND_NUMBER_REVERSED, "•••")
                .replace(STREET_BEFORE_POSTCODE, "••• ")
        }
    if (redacted.length <= maxChars) return redacted
    // Whole lines only: a cut amount would read as a different one.
    return redacted.take(maxChars).substringBeforeLast('\n', "") + PDF_TEXT_CUT
}

/** Control characters never appear in a row in real text; digits read as glyph numbers become them. */
private val GLYPH_NUMBERS = Regex("[\\u0001-\\u0008\\u000B\\u000C\\u000E-\\u001F]{4,}")

/** PDF text that came out as glyph numbers instead of letters; it can't be read, nor redacted. */
fun isGarbled(text: String): Boolean = GLYPH_NUMBERS.containsMatchIn(text)

/** Opens locked PDFs among [inputs]; other inputs pass through unchanged. */
fun unlockPdfs(
    inputs: List<AiInput>,
    unlocker: PdfUnlocker,
    passwords: List<String>,
    maxChars: Int = MAX_PDF_TEXT_CHARS
): Unlocked {
    var locked = 0
    var unreadable = 0
    val opened = inputs.mapNotNull { input ->
        if (input !is AiInput.File || input.mimeType != MIME_PDF) return@mapNotNull input
        when (val result = unlocker.open(input.bytes, passwords)) {
            PdfOpen.NotLocked -> input

            PdfOpen.Locked -> null.also { locked++ }

            PdfOpen.NoText -> null.also { unreadable++ }

            is PdfOpen.Text -> AiInput.Text(
                LOCKED_PDF_HEADER + redactPdfText(result.text, passwords, maxChars)
            )
        }
    }
    return Unlocked(opened, locked, unreadable)
}

private const val LOCKED_PDF_HEADER =
    "Text of a password-protected PDF, read on the user's phone:\n"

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
                readText(bytes, password).let {
                    if (isGarbled(it)) readText(bytes, password, trustUnicodeMaps = false) else it
                }
            } catch (_: InvalidPasswordException) {
                continue
            } catch (_: IOException) {
                return PdfOpen.NoText
            } catch (_: RuntimeException) {
                return PdfOpen.NoText
            }
            return if (text.isBlank() || isGarbled(text)) PdfOpen.NoText else PdfOpen.Text(text)
        }
        return PdfOpen.Locked
    }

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

/** Opens locked PDFs with the passwords saved in Settings, off the main thread. */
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
}
