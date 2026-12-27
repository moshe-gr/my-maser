package com.example.mymaser.finance.paper

import com.example.mymaser.ai.PdfCell
import com.example.mymaser.finance.statement.StatementTable
import com.example.mymaser.finance.statement.printedLines
import com.example.mymaser.finance.statement.visible

/** What a file brought to Finances may be. */
enum class PaperKind { Statement, Loan, Payslip }

/** Some text and how far across the page it reaches: in points, or by its column in a table. */
data class PaperCell(val text: String, val left: Float, val right: Float) {
    val center get() = (left + right) / 2

    /** How far apart the two are across the page; 0 when one is over the other. */
    fun distanceTo(other: PaperCell): Float = maxOf(0f, other.left - right, left - other.right)
}

typealias PaperLine = List<PaperCell>

/**
 * A page of labels and small tables, such as a payslip, as lines of cells from left to right. In a
 * table's rows a label comes first in either language; printed in Hebrew it's right of its value.
 */
data class Paper(val lines: List<PaperLine>, val isPrinted: Boolean) {
    val texts: List<String> by lazy { lines.map { line -> line.joinToString(" ") { it.text } } }
}

/** Two values so close would be one cell. */
private const val CELL_WIDTH = 0.9f

fun paperOf(table: StatementTable): Paper = Paper(
    table.rows.map { row ->
        row.mapIndexedNotNull { index, text ->
            val shown = text.visible()
            if (shown.isEmpty()) {
                null
            } else {
                PaperCell(shown, index.toFloat(), index + CELL_WIDTH)
            }
        }
    }.filter { it.isNotEmpty() },
    isPrinted = false
)

internal fun paperOf(cells: List<PdfCell>): Paper = Paper(
    printedLines(cells).map { line ->
        line.map { PaperCell(it.text.visible(), it.left, it.right) }.filter { it.text.isNotEmpty() }
    }.filter { it.isNotEmpty() },
    isPrinted = true
)

private val HEBREW = 'א'..'ת'
private val NOT_IN_LABEL = Regex("[\"״”'׳`.*:₪$€£]|\\([^)]*\\)")
private val BETWEEN_WORDS = Regex("[\\s\\-־–_/]+")

/** A label without what differs between papers, such as quotes, dots and what's in brackets. */
internal fun labelKey(text: String): String = text.visible().replace(NOT_IN_LABEL, "")
    .replace(BETWEEN_WORDS, " ").trim().lowercase()

/** A longer one is a sentence, which may say anything of what it names. */
private const val MAX_LABELED_CHARS = 80

/** Labels with commas between them, over as many lines as they take. */
internal fun labels(text: String): List<String> = text.split(",").map { it.trim() }

/** The labels of fields; of two fields' the paper may print, the one listed first counts. */
internal class Labels<F>(vararg labels: Pair<F, List<String>>) {
    /** In the order they were given, which says which counts. */
    private val fields: Map<String, IndexedValue<F>> = buildMap {
        var place = 0
        labels.forEach { [field, texts] ->
            texts.forEach { putIfAbsent(labelKey(it), IndexedValue(place++, field)) }
        }
    }

    fun find(text: String): IndexedValue<F>? = fields[labelKey(text)]

    /** Longest first, for a cell that goes on with the value itself. */
    private val byLength = fields.keys.sortedByDescending { it.length }

    /** The field [text] starts with, and what comes after its label. */
    fun startOf(text: String): Pair<IndexedValue<F>, String>? {
        val shown = text.visible()
        if (shown.length > MAX_LABELED_CHARS) return null
        val whole = labelKey(shown)
        // The value may hold what a label's key leaves out, so it's cut off where the label ends.
        return byLength.filter { whole.startsWith(it) }.firstNotNullOfOrNull { key ->
            val end = shown.indices.firstOrNull { labelKey(shown.take(it + 1)) == key }
                ?: return@firstNotNullOfOrNull null
            val rest = shown.drop(end + 1)
            if (rest.isEmpty() || rest.first().isLetterOrDigit()) return@firstNotNullOfOrNull null
            fields.getValue(key) to rest.trimStart(' ', ':', '-', '–', '.', '"', '״', '\'', '׳')
        }
    }
}

/** A value and the label it's printed with, on the line [line]. */
internal data class Labeled<F>(val field: F, val rank: Int, val text: String, val line: Int)

/**
 * The values printed beside the labels of [labels], each in the label's own cell or in the nearest
 * one on its line that [isValue] takes for that field.
 */
internal fun <F> Paper.labeled(
    labels: Labels<F>,
    isValue: (F, String) -> Boolean
): List<Labeled<F>> = lines.flatMapIndexed { lineIndex, line ->
    val names = line.map { labels.find(it.text) }
    line.flatMapIndexed cells@{ index, cell ->
        val whole = names[index]
        if (whole == null) {
            val [found, rest] = labels.startOf(cell.text) ?: return@cells emptyList()
            return@cells if (isValue(found.value, rest)) {
                listOf(Labeled(found.value, found.index, rest, lineIndex))
            } else {
                emptyList()
            }
        }
        val isLeftward = isPrinted && cell.text.any { it in HEBREW }

        fun next(step: Int): String? {
            val places =
                generateSequence(index + step) { it + step }.takeWhile { it in line.indices }
            // What's past another label is that one's.
            return places.takeWhile { names[it] == null }.map { line[it].text }
                .firstOrNull { isValue(whole.value, it) }
        }
        val isAlone = names.count { it != null } == 1
        val value = next(if (isLeftward) -1 else 1)
            ?: (if (isAlone) next(if (isLeftward) 1 else -1) else null)
        listOfNotNull(value?.let { Labeled(whole.value, whole.index, it, lineIndex) })
    }
}

/** The one that counts most of each field, and the first of those. */
internal fun <F> List<Labeled<F>>.best(field: F): String? =
    filter { it.field == field }.minByOrNull { it.rank }?.text

/** A table's titles, each with the column it's of, and where its rows begin. */
internal class PaperHeader<C>(val titles: List<Pair<PaperCell, C?>>, val firstRow: Int) {
    val columns: List<C> = titles.mapNotNull { it.second }

    /** What [line] has in each known column. */
    fun row(line: PaperLine): Map<C, String> = buildMap {
        line.forEach { cell ->
            val [title, column] = titles.minWith(
                compareBy(
                    { it.first.distanceTo(cell) },
                    { kotlin.math.abs(it.first.center - cell.center) }
                )
            )
            // Farther than this it's under no title at all.
            if (column == null || title.distanceTo(cell) > MAX_TITLE_DISTANCE) return@forEach
            put(column, get(column)?.let { "$it ${cell.text}" } ?: cell.text)
        }
    }
}

private const val MAX_TITLE_DISTANCE = 40f
private const val MAX_TITLE_LINES = 3
private const val MIN_TITLES = 2

/** Titles at [at], which may be printed over a few lines, when [isHeader] says they're enough. */
internal fun <C> Paper.headerAt(
    at: Int,
    labels: Labels<C>,
    isHeader: (List<C>) -> Boolean
): PaperHeader<C>? {
    // A row of amounts, of which a statement has thousands.
    if (lines[at].count { cell -> cell.text.none(Char::isDigit) } < MIN_TITLES) return null
    val count = (1..MAX_TITLE_LINES).firstOrNull { count ->
        at + count <= lines.size && isHeader(titlesOf(at, count, labels).columns)
    } ?: return null
    // What's over the titles isn't a part of them, or it would make others out of them.
    val isLater = (1..<count).any { isHeader(titlesOf(at + it, count - it, labels).columns) }
    return if (isLater) null else titlesOf(at, count, labels)
}

private fun <C> Paper.titlesOf(at: Int, count: Int, labels: Labels<C>): PaperHeader<C> {
    val titles = lines.subList(at, at + count).reduce { above, below -> above.over(below) }
    // The same title twice says nothing of which is which, so the first counts.
    val seen = mutableSetOf<C>()
    val columns = titles.map { cell ->
        cell to labels.find(cell.text)?.value?.takeIf { seen.add(it) }
    }
    return PaperHeader(columns, at + count)
}

/** Titles of one line with what's printed right under them. */
private fun PaperLine.over(below: PaperLine): PaperLine {
    val under = below.groupBy { cell -> firstOrNull { it.distanceTo(cell) == 0f } }
    val joined = map { cell ->
        under[cell].orEmpty().fold(cell) { above, one ->
            PaperCell(
                "${above.text} ${one.text}",
                minOf(above.left, one.left),
                maxOf(above.right, one.right)
            )
        }
    }
    return (joined + under[null].orEmpty()).sortedBy { it.left }
}

/** Words that say what a paper is about, and nothing of whose it is. */
private val KNOWN_WORDS =
    """
    אחרון אחוז אחרי בגין בריאות בסיס ברוטו גמל גמר דוח דיור הבראה החזר הכנסה הלוואה הלואה
    ההלוואה ההלואה הפקדה הפקדות הפרשות הפרשי הפרשה הצמדה השתלמות חודש חודשי חודשים חיוב חובה יום
    יתרה יתרת לאומי לאחר לחודש ליום לסילוק לפני לשנה לתשלום מבוטח מדד מועד מחיר מניין מס מסלול
    מסלולים מספר מעביד מעסיק מצטבר משכורת משכנתא משכנתה נומינלית נטו ניכוי ניכויי ניכויים נכון
    נסיעות סהכ סוג סופי סיום סילוק סילוקין סך סכום ספרות עובד עמלה פיצויים פנסיה פנסיוני פריים
    פתיחה צמוד קבועה קופה קופות קופת קל קרן ראשון ריבית שכר שיעור שם שנה שנים שנתית תאריך
    תגמולים תחילה תחילת תלוש תקופה תשלום תשלומי תשלומים account after amount annual as balance
    base before borrowed contribution count date day deduction deductions deposit due earnings
    employee employer end ending fees final first fixed fund gross health income index insurance
    installment interest last left linked loan maturity month monthly months mortgage national
    net no number of opening outstanding paid pay payment payments payoff payslip pension period
    plan prime principal rate remaining repayment salary schedule severance start statement
    study tax taxes term to total track variable year yearly years
    """.trim().split(Regex("\\s+")).toSet()

/** Whether [text] is a title of something, rather than a name. */
internal fun isOnlyTitle(text: String): Boolean =
    labelKey(text).split(" ").all { it in KNOWN_WORDS || it.none(Char::isLetter) }

private val WORD = Regex("[\\p{L}\"״”'׳]+")
private const val DESCRIBED_LINES = 60

/**
 * How the paper is laid out, to report one that isn't read: every digit as 9, and every word as x
 * unless it's one of [KNOWN_WORDS], which say nothing of anyone.
 */
fun Paper.describe(): String = lines.take(DESCRIBED_LINES).joinToString("\n") { line ->
    line.joinToString(" | ") { cell ->
        cell.text.replace(WORD) { match ->
            val word = labelKey(match.value)
            if (word in KNOWN_WORDS ||
                word.length == 1
            ) {
                match.value
            } else {
                "x".repeat(match.value.length)
            }
        }.replace(Regex("\\d"), "9")
    }
}
