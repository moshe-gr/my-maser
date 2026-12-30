package com.example.mymaser.finance.paper

import com.example.mymaser.document.PdfCell
import com.example.mymaser.document.UNREADABLE_CELL
import com.example.mymaser.finance.statement.StatementTable
import com.example.mymaser.finance.statement.parseMoney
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
data class Paper(
    val lines: List<PaperLine>,
    val isPrinted: Boolean,
    /**
     * How many cells each of [lines] was copied with from pictures, the empty ones too: Gemini may
     * leave out an empty one, which moves those after it. Null for any other paper.
     */
    val widths: List<Int>? = null,
    /**
     * In photos, which of [lines] have their columns at the same places. A page of another one may
     * be anywhere in its photo, so titles are only over the lines of their own. Null for the rest.
     */
    val frames: List<Int>? = null,
    /** Which page each of [lines] is printed on. Null when that isn't known. */
    val pages: List<Int>? = null
) {
    val texts: List<String> by lazy { lines.map { line -> line.joinToString(" ") { it.text } } }

    /** The same without what it only gives as an example. */
    internal val real: Paper by lazy { without(exampleLines()) }

    /** Looked for by more than one, and finding it goes over all of the lines. */
    internal val schedule: FoundSchedule? by lazy { real.findSchedule() }

    /** Asked for more than once too, to tell what paper it is and then to read it. */
    internal val loans: ReadLoans? by lazy { real.loansWith(schedule) }

    val hasHebrew: Boolean by lazy { texts.any { text -> text.any { it in HEBREW } } }

    /** The same without the lines at [places]. */
    internal fun without(places: Set<Int>): Paper {
        if (places.isEmpty()) return this

        fun <T> List<T>.kept() = filterIndexed { at, _ -> at !in places }
        return copy(
            lines = lines.kept(),
            widths = widths?.kept(),
            frames = frames?.kept(),
            pages = pages?.kept()
        )
    }
}

/**
 * A heading that says that what's under it is only an example. `לדוגמה` begins a sentence too, so
 * it's one only by itself or before a colon or a dash.
 */
private val EXAMPLE = Regex(
    "^(?:דוגמ(?:ה|א|ת|אות|ות)|להמחשה|המחשה|להדגמה|הדגמה)(?!\\p{L})|" +
        "^\\p{L}{1,2}דוגמ(?:ה|א|אות|ות) ?(?:[:–-]|$)|" +
        "^(?:for example|examples?) ?(?:[:–-]|$)|^examples? (?:of|calculation)\\b|" +
        "^(?:for )?illustration\\b",
    RegexOption.IGNORE_CASE
)
private const val MAX_HEADING_CHARS = 80
private const val MAX_HEADING_WORDS = 6

/** What a sentence has and a heading doesn't; `1,000` isn't one. */
private val IN_PROSE = Regex("[;?!]|[,.](?!\\d)")

internal fun PaperLine.isWords(): Boolean = none { cell -> cell.text.any(Char::isDigit) }

private fun PaperLine.isExampleTitle(): Boolean {
    val text = singleOrNull()?.text?.takeIf { it.length <= MAX_HEADING_CHARS } ?: return false
    if (!EXAMPLE.containsMatchIn(text)) return false
    return ':' in text || (
        !IN_PROSE.containsMatchIn(text) &&
            text.split(' ').count { it.any(Char::isLetter) } <= MAX_HEADING_WORDS
        )
}

/**
 * The lines under a heading that calls them an example, up to the next heading or titles after its
 * numbers, or to the end of its page. Its amounts look just like someone's own. Nothing tells where
 * a page of pictures ends, so there it's up to a label that the example has had already.
 */
private fun Paper.exampleLines(): Set<Int> = buildSet {
    var at = 0
    while (at < lines.size) {
        if (!lines[at].isExampleTitle()) {
            at++
            continue
        }
        val page = pages?.get(at)
        add(at++)
        var hasNumbers = false
        val labels = mutableSetOf<LoanField>()
        while (at < lines.size && pages?.get(at) == page) {
            if (hasNumbers && lines[at].isWords()) break
            if (widths != null && pages == null) {
                val label = lines[at].first().text.let(LOAN_LABELS::find)?.value
                if (label != null && !labels.add(label)) break
            }
            if (!lines[at].isWords()) hasNumbers = true
            add(at++)
        }
    }
}

/** Whether [text] is a value of which Gemini couldn't read all, such as `1?0.00`. */
internal fun isUnreadable(text: String): Boolean =
    UNREADABLE_CELL in text && text.none(Char::isLetter)

/** Two values so close would be one cell. */
private const val CELL_WIDTH = 0.9f

fun paperOf(table: StatementTable): Paper {
    val rows = table.rows.filter { row -> row.any { it.visible().isNotEmpty() } }
    return Paper(
        rows.map { row ->
            row.mapIndexedNotNull { index, text ->
                val shown = text.visible()
                if (shown.isEmpty()) {
                    null
                } else {
                    PaperCell(shown, index.toFloat(), index + CELL_WIDTH)
                }
            }
        },
        isPrinted = false,
        widths = if (table.isFromPictures) rows.map { it.size } else null
    )
}

/** For photos, [frames] are those of its pages. */
internal fun paperOf(cells: List<PdfCell>, frames: Map<Int, Int>? = null): Paper {
    val lines = printedLines(cells).map { line -> line.filter { it.text.visible().isNotEmpty() } }
        .filter { it.isNotEmpty() }.map { withScheduleTitles(it) ?: it }
    return Paper(
        lines.map { line -> line.map { PaperCell(it.text.visible(), it.left, it.right) } },
        isPrinted = true,
        frames = frames?.let { lines.map { line -> it.getValue(line.first().page) } },
        pages = lines.map { line -> line.first().page }
    )
}

private val HEBREW = 'א'..'ת'
private val NOT_IN_LABEL = Regex("[\"״”'׳`.*:₪$€£]|\\([^)]*\\)")
private val BETWEEN_WORDS = Regex("[\\s\\-־–_/]+")

/** A label without what differs between papers, such as quotes, dots and what's in brackets. */
internal fun labelKey(text: String): String = text.visible().replace(NOT_IN_LABEL, "")
    .replace(BETWEEN_WORDS, " ").trim().lowercase()

/**
 * What's between a label and its value in one cell. A dash right before a number is its minus,
 * unless it's right after the label too.
 */
private val AFTER_LABEL =
    Regex("^[-−–]?[ :.\"״'׳]*(?:[-−–](?![\\d₪$€£])[ :.\"״'׳]*)*")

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
            fields.getValue(key) to rest.replace(AFTER_LABEL, "")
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
            // What's past another label is that one's, and past a value that can't be read another.
            return places.takeWhile { names[it] == null }.map { line[it].text }
                .firstOrNull { isValue(whole.value, it) || isUnreadable(it) }
        }
        val isAlone = names.count { it != null } == 1
        val value = next(if (isLeftward) -1 else 1)
            ?: (if (isAlone) next(if (isLeftward) 1 else -1) else null)
        listOfNotNull(
            value?.takeIf { isValue(whole.value, it) }
                ?.let { Labeled(whole.value, whole.index, it, lineIndex) }
        )
    }
}

/** The one that counts most of each field, and the first of those. */
internal fun <F> List<Labeled<F>>.best(field: F): String? =
    filter { it.field == field }.minByOrNull { it.rank }?.text

/** A table's titles, each with the column it's of, and where its rows begin. */
internal class PaperHeader<C>(
    val titles: List<Pair<PaperCell, C?>>,
    val firstRow: Int,
    /** Farther than this from every title, a cell is under none. */
    private val maxDistance: Float,
    /** See [Paper.widths]. */
    val width: Int?,
    /** See [Paper.frames]. */
    val frame: Int?
) {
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
            if (column == null || title.distanceTo(cell) > maxDistance) return@forEach
            put(column, get(column)?.let { "$it ${cell.text}" } ?: cell.text)
        }
    }
}

/** In points, on a printed page. In a table a cell is in its title's column or in another. */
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
    // Of two titles for one field the one listed first counts, and of the same one the first.
    val found = titles.map { labels.find(it.text) }
    val best = found.filterNotNull().groupBy { it.value }
        .mapValues { [_, same] -> same.minOf { it.index } }
    val seen = mutableSetOf<C>()
    val columns = titles.zip(found) { cell, label ->
        cell to label?.takeIf { it.index == best[it.value] }?.value?.takeIf { seen.add(it) }
    }
    return PaperHeader(
        columns,
        at + count,
        maxDistance = if (isPrinted) MAX_TITLE_DISTANCE else 0f,
        width = widths?.subList(at, at + count)?.max(),
        frame = frames?.get(at)
    )
}

/** Whether each cell of the line [at] is surely under its own title in the table of [header]. */
internal fun Paper.isInPlace(header: PaperHeader<*>, at: Int): Boolean =
    (widths == null || widths[at] == header.width) && !isOfOtherFrame(header, at)

internal fun Paper.isOfOtherFrame(header: PaperHeader<*>, at: Int): Boolean =
    frames != null && frames[at] != header.frame

/** Whether [text] is a value, or was one that couldn't be read. */
private fun isValue(text: String): Boolean = parseMoney(text) != null || isUnreadable(text)

/**
 * Whether the line [at] is a row of the table of [header] that isn't in place, and not words, by
 * how many of its cells [isValue] takes.
 */
internal fun Paper.isShifted(
    header: PaperHeader<*>,
    at: Int,
    isValue: (String) -> Boolean = ::isValue
): Boolean {
    val values = lines[at].count { isValue(it.text) }
    if (isOfOtherFrame(header, at)) return values > 1
    if (widths == null || header.width == null || isInPlace(header, at)) return false
    return values > 1 || (values == 1 && widths[at] == header.width - 1)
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
    אחרון אחוז אחרי בגין ביטוח בריאות בסיס ברוטו גמל גמר דוח דיור הבראה החזר הכנסה הלוואה הלואה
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
    אחוזי בפיגור בפועל בסיסית גובה דוגמה דוגמא הבא הבאה החזרים הלוואות ההחזר החודשי הנוכחי המקורי
    הפירעון הפרעון הקרן הריבית התשלום חלק יתרות כולל לא לוח לפירעון לפרעון מדדית משוערכת
    מוקדם מקורי מקורית משתנה מצב מרווח נוכחי נוכחית נספח נקובה סופית סכומים עדכון עמלות עמלת
    פיגור פיגורים פירוט פירעון פרעון צמודה צמודים קבוע קרנות ריכוז ששולמו שינוי שיעורי
    תאריכים תיאור תת arrears change current early fee interests margin next penalty
    sub summary
    """.trim().split(Regex("\\s+")).toSet()

/** Whether [text] is a title of something, rather than a name. */
internal fun isOnlyTitle(text: String): Boolean =
    labelKey(text).split(" ").all { it in KNOWN_WORDS || it.none(Char::isLetter) }

/** With its vowels, or each letter of a pointed name would be a word. */
private val WORD = Regex("[\\p{L}\\p{M}\"״”'׳]+")
private val DIGIT = Regex("\\d")

/** As in `P + 1%`. Any other letter may be of a name that's printed with one to a box. */
private const val PRIME = "p"
private const val DESCRIBED_LINES = 120

/** Rows that are built the same say it once more, and so do the first of them. */
private const val SAME_ROWS = 3

/** A cell so long is a sentence. */
private const val MAX_CELL_WORDS = 6

/** Whether it's in sentences, of which a paper may have pages, rather than labels and values. */
private fun PaperLine.isProse(): Boolean =
    any { cell -> cell.text.split(' ').count { it.any(Char::isLetter) } > MAX_CELL_WORDS }

/** What [text] looks like, with every digit as 9 and every word that may tell something as x. */
private fun masked(text: String): String = text.replace(WORD) { match ->
    val word = labelKey(match.value)
    // By itself it's the name of a bank.
    val isBank = word == "לאומי" && !text.take(match.range.first).trimEnd().endsWith("ביטוח")
    if ((word in KNOWN_WORDS && !isBank) || word == PRIME) {
        match.value
    } else {
        "x".repeat(match.value.length)
    }
}.replace(DIGIT, "9")

private val VALUE = Regex("[-+]?[₪$€£%]? ?9[9,./:-]*[₪$€£%]?")

/** Whether it's of a table, or a label with its value. */
private fun PaperLine.isTelling(): Boolean =
    size > 2 || (size == 2 && any { parseMoney(it.text) != null })

/**
 * How the paper is laid out, to report one that isn't read: every digit as 9, and every word as x
 * unless it's one of [KNOWN_WORDS], which say nothing of anyone. Sentences and rows like the ones
 * before them are only counted, as what matters may come after pages of them.
 */
fun Paper.describe(): String {
    val all = describedLines { !it.isProse() }
    val lines = if (all.size <= DESCRIBED_LINES) {
        all
    } else {
        describedLines { !it.isProse() && it.isTelling() }
    }
    return lines.take(DESCRIBED_LINES).joinToString("\n")
}

private fun Paper.describedLines(isShown: (PaperLine) -> Boolean): List<String> {
    val described = mutableListOf<String>()
    var skipped = 0
    var page: Int? = null
    var shape = ""
    var same = 0

    fun flush() {
        if (skipped > 0) described += "($skipped …)"
        skipped = 0
    }
    for ([at, line] in lines.withIndex()) {
        // Enough to tell that there are too many.
        if (described.size > DESCRIBED_LINES) return described
        val on = pages?.get(at)
        if (on != page) {
            flush()
            page = on
            described += "[$on]"
            shape = ""
        }
        val text = line.joinToString(" | ") { masked(it.text) }
        // Two rows of a table differ only in their numbers.
        val now = text.replace(VALUE, "9")
        same = if (now == shape) same + 1 else 0
        shape = now
        if (!isShown(line) || same >= SAME_ROWS) {
            skipped++
        } else {
            flush()
            described += text
        }
    }
    flush()
    return described
}
