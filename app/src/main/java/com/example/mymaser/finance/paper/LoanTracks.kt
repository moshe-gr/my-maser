package com.example.mymaser.finance.paper

import com.example.mymaser.document.UNREADABLE_CELL
import com.example.mymaser.finance.statement.DateOrder
import com.example.mymaser.finance.statement.MINOR_DIGITS
import com.example.mymaser.finance.statement.datesIn
import com.example.mymaser.finance.statement.mayBeTransaction
import com.example.mymaser.finance.statement.parseMoney
import com.example.mymaser.finance.statement.readDate
import java.math.BigDecimal
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.sign

/** The loans of a paper's tables, and what it says they come to. */
internal class Tracks(
    val loans: List<ReadLoan>,
    val total: Long?,
    /** One of them has another balance in another table, as of another day. */
    val hasOtherBalances: Boolean = false,
    /** The day of the balances, when there are some of other days too. */
    val day: LocalDate? = null,
    /** How many more its tables tell of, without what's owed. */
    val missing: Int = 0
)

/** What a loan has beside its name and balance, which words under the table don't. */
private val TRACK_DETAILS = setOf(LoanField.Rate, LoanField.Payment, LoanField.Borrowed)

/** What a table may tell of loans that another one gives the balances of. */
private val MORE_DETAILS = TRACK_DETAILS +
    listOf(LoanField.Count, LoanField.FirstDay, LoanField.LastDay, LoanField.NextRate)
private val NAMING = setOf(LoanField.Number, LoanField.Name)

/** What's owed beside the principal, each in a column of its own. */
private val PARTS = listOf(
    LoanField.LinkageAmount,
    LoanField.InterestAmount,
    LoanField.InterestLinkage,
    LoanField.Fee,
    LoanField.Arrears
)

/** What a table's rows say of its loans. */
private enum class TableKind {
    Balances,

    /** The principal and what's added to it, which only a heading calls what's owed. */
    Parts,

    /** Only more of loans that are in another table. */
    Details
}

private fun kindOf(columns: List<LoanField>): TableKind? {
    val isNamed = NAMING.any { it in columns }
    return when {
        LoanField.Balance in columns ->
            TableKind.Balances.takeIf { (TRACK_DETAILS + NAMING).count { it in columns } >= 2 }

        !isNamed -> null

        LoanField.Borrowed in columns && LoanField.Total in columns &&
            (LoanField.LinkageAmount in columns || LoanField.InterestLinkage in columns) ->
            TableKind.Parts

        else -> TableKind.Details.takeIf { MORE_DETAILS.count { it in columns } >= 2 }
    }
}

/** The rows of a table up to one of its totals, or after the last of them. */
private class TablePart(
    val loans: List<ReadLoan>,
    val total: Long?,
    /** What its rows of fees and the like come to, which a later total may have in it. */
    val others: Long
) {
    val sum: Long get() = loans.sumOf { it.balance ?: 0L }
}

private class TrackTable(val kind: TableKind, val parts: List<TablePart>, val day: LocalDate?) {
    val loans: List<ReadLoan> = parts.flatMap { it.loans }
    val sum: Long get() = loans.sumOf { it.balance ?: 0L }

    /** With the number that's printed over it, when it has none of its own. */
    fun numbered(lastDigits: String?): TrackTable =
        if (lastDigits == null || loans.any { it.lastDigits != null }) {
            this
        } else {
            val now = parts.map { part ->
                TablePart(
                    part.loans.map { it.copy(lastDigits = lastDigits) },
                    part.total,
                    part.others
                )
            }
            TrackTable(kind, now, day)
        }

    /** One that its rows don't come to, with others before it or after: some of them weren't read. */
    private val larger: Long? = parts.indices.mapNotNull { at ->
        val before = parts.take(at + 1)
        val sums = listOf(parts[at].sum, before.sumOf { it.sum })
        val others = before.sumOf { it.others }
        parts[at].total?.takeIf { total ->
            at > 0 && total > sums.max() && sums.none {
                isNear(it, total) || isNear(it + others, total)
            }
        }
    }.maxOrNull()

    /** What it says that its own loans come to, if it says so of all of them. */
    val total: Long? = run {
        val totals = parts.map { it.total }
        val withLoans = parts.filter { it.loans.isNotEmpty() }
        when {
            parts.size == 1 -> totals.single()
            larger != null -> larger
            totals.any { it != null && isNear(it, sum) } -> sum
            withLoans.any { it.total == null } -> null
            else -> withLoans.sumOf { it.total ?: 0L }
        }
    }
}

/** Whether there's a name and an amount, which may be a whole number or unread. */
private fun PaperLine.hasNamedAmount(): Boolean = any { WORD_LETTERS.containsMatchIn(it.text) } &&
    (any { isUnreadable(it.text) } || mayBeTransaction(map { it.text }))

/** How far over a table its heading may be. */
private const val HEADING_LINES = 4
private val OWED = Regex("(?<!\\p{L})[בהול]{0,2}יתר(?:ה|ת|ות)(?!\\p{L})|\\b(?:balances?|owed)\\b")
private val PAID = Regex("ששול|שול[מם]|תשלומים|\\bpaid\\b|\\bpayments\\b")
private val AS_OF = Regex("(?<!\\p{L})(?:ליום|לתאריך)(?!\\p{L})|\\bas of\\b")

private fun isOfPaid(text: String): Boolean =
    PAID.containsMatchIn(text.lowercase()) && !OWED.containsMatchIn(text.lowercase())

/** The lines right over the line [at] that aren't of a table, the nearest first. */
private fun Paper.headingsOver(at: Int): List<String> =
    (at - 1 downTo maxOf(0, at - HEADING_LINES)).takeWhile { !isRow(it) }
        .map { texts[it].lowercase() }

/** Whether the last heading over the line [at] says it's what's owed and not paid. */
private fun Paper.isUnderBalances(at: Int): Boolean = headingsOver(at)
    .firstOrNull { OWED.containsMatchIn(it) || PAID.containsMatchIn(it) }
    ?.let { OWED.containsMatchIn(it) && !PAID.containsMatchIn(it) } == true

private fun onlyDayIn(heading: String, order: DateOrder): LocalDate? =
    datesIn(listOf(heading)).mapNotNull { readDate(it, order) }.distinct().singleOrNull()

/** What's owed, and see [ReadLoan.principal]. */
internal class Owed(val all: Long, val principal: Long? = null)

/** What of [PARTS] isn't in the balances of a schedule. */
private val NOT_IN_SCHEDULES =
    listOf(LoanField.InterestAmount, LoanField.InterestLinkage, LoanField.Fee)

/**
 * What's owed by a row or a list of [values]. Beside only the principal, an index may have added to
 * it or taken off it, and the total counts when it's just what its parts come to. Null when it
 * can't be told. A part with the balance's own sign adds to it, as some papers print what's owed
 * with a minus.
 */
internal fun owedBy(values: Map<LoanField, String>, isPrincipal: Boolean): Owed? {
    val printed = values[LoanField.Balance]?.let(::parseMoney)?.minor ?: return null

    fun money(field: LoanField) =
        values[field]?.let(::parseMoney)?.minor?.let { if (printed < 0) -it else it }
    val balance = abs(printed)
    val parts = PARTS.mapNotNull(::money)
    val total = money(LoanField.Total)
    val owed = when {
        total != null && parts.isNotEmpty() && isNear(balance + parts.sum(), total) -> {
            val more = NOT_IN_SCHEDULES.sumOf { money(it) ?: 0L }
            Owed(total, (total - more).takeIf { more != 0L })
        }

        !isPrincipal || LoanField.LinkageAmount !in values -> Owed(balance)

        else -> money(LoanField.LinkageAmount)?.let { Owed(balance + it) }
    }
    return owed?.takeIf { it.all >= 0 }
}

/** What every debt is, whichever sign it's printed with. */
private fun debtIn(text: String?): Long? = text?.let(::parseMoney)?.minor?.let(::abs)

/** So much under the title of the interest is no percentage. */
private const val LEAST_AMOUNT = 100_00L
private const val PERCENT = '%'

/** What a row under the titles tells of a loan. */
private class TrackRow(val loan: ReadLoan, val columns: Set<LoanField>, val hasBalance: Boolean)

/** Reads the rows under the titles of [header], a loan or a track in each. */
private class TrackRows(
    private val paper: Paper,
    private val header: PaperHeader<LoanField>,
    private val kind: TableKind,
    private val order: DateOrder,
    /** The line of the next titles, or after the last one. */
    end: Int
) {
    private val isPrincipal = header.titles.any { [title, field] ->
        field == LoanField.Balance && isPrincipalOnly(title.text)
    }

    /** The interest may be how much it comes to, and then small amounts of it aren't rates. */
    private val isAmount: Boolean

    init {
        val places = header.firstRow until end
        val total = places.firstOrNull { paper.lines[it].isTotal() }
        val rows = places.filter { total == null || it <= total }.map(::cellsAt)
        isAmount = LoanField.InterestLinkage in header.columns || rows.any { row ->
            val text = row[LoanField.Rate] ?: return@any false
            debtIn(text)?.let { it >= LEAST_AMOUNT || ',' in text } == true ||
                (
                    kind == TableKind.Parts && PERCENT !in text && addsUp(row, true) &&
                        !addsUp(row, false)
                    )
        }
    }

    private fun cellsAt(at: Int): Map<LoanField, String> =
        if (paper.isInPlace(header, at)) header.row(paper.lines[at]) else emptyMap()

    private fun valuesOf(
        row: Map<LoanField, String>,
        isAmount: Boolean = this.isAmount
    ): Map<LoanField, String> = buildMap {
        row.forEach { [field, text] ->
            val now = when {
                field == LoanField.Rate && isAmount -> LoanField.InterestAmount
                field == LoanField.Borrowed && kind == TableKind.Parts -> LoanField.Balance
                else -> field
            }
            if (isLoanValue(now, text)) put(now, text)
        }
    }

    /** Whether the row's own total is what its parts come to. */
    private fun addsUp(row: Map<LoanField, String>, isAmount: Boolean): Boolean {
        val values = valuesOf(row, isAmount)
        val total = debtIn(values[LoanField.Total]) ?: return false
        return owedBy(values, isPrincipal = false)?.let { isNear(it.all, total) } == true
    }

    fun totalAt(at: Int): Long? {
        val values = valuesOf(cellsAt(at))
        return if (kind == TableKind.Parts) {
            debtIn(values[LoanField.Total])
        } else {
            owedBy(values, isPrincipal)?.all
        }
    }

    /** The amount of a line that's named as something else than a loan, such as a fee. */
    fun otherAt(at: Int): Long? {
        val row = cellsAt(at)
        val field = row.values.firstNotNullOfOrNull { LOAN_LABELS.find(it)?.value }
        return if (field == null || field in NAMING) null else debtIn(row[LoanField.Balance])
    }

    fun rowAt(at: Int): TrackRow? {
        if (!paper.isInPlace(header, at)) return shiftedAt(at)
        val row = cellsAt(at)
        val values = valuesOf(row)
        // A number may be printed where the names are.
        val number = row[LoanField.Name]?.takeIf {
            LoanField.Name !in values && LoanField.Number !in values && digitsOf(it) != null
        }?.let { mapOf(LoanField.Number to it) }.orEmpty()
        val found = values + number
        val isNamed = NAMING.any { it in found }
        val isUnread = row[LoanField.Balance]?.let(::isUnreadable) == true
        val isLoan = when (kind) {
            TableKind.Balances -> if (LoanField.Balance in values) {
                values.size > 1
            } else {
                isNamed && (isUnread || TRACK_DETAILS.any { it in found })
            }

            TableKind.Parts -> isNamed && LoanField.Balance in found

            TableKind.Details -> isNamed && MORE_DETAILS.any { it in found }
        }
        if (!isLoan) return null
        val loan = loanOf(found.map { [field, text] -> Labeled(field, 0, text, at) }, order)
        // Nothing but its sum tells that the parts are of what's owed.
        val owed = owedBy(values, isPrincipal)
            .takeIf { kind != TableKind.Parts || addsUp(row, isAmount) }
        return TrackRow(
            loan.copy(balance = owed?.all, principal = owed?.principal),
            found.keys,
            hasBalance = LoanField.Balance in found || isUnread
        )
    }

    /** Only its name is surely what it is. In print, a Hebrew line begins at its right end. */
    private fun shiftedAt(at: Int): TrackRow? {
        if (kind != TableKind.Balances) return null
        val line = paper.lines[at]
        val start = if (paper.isPrinted && paper.hasHebrew) line.last() else line.first()
        val name = start.text.takeIf(WORD_LETTERS::containsMatchIn)?.let(::loanNameIn)
        // It may have no more than a balance beside that.
        val isLoan = paper.isShifted(header, at) ||
            (paper.isOfOtherFrame(header, at) && line.hasNamedAmount())
        if (!isLoan) return null
        val columns = if (name == null) emptySet() else setOf(LoanField.Name)
        return TrackRow(ReadLoan(name), columns, hasBalance = true)
    }
}

/** What a track or a loan is called, and what else is under a table isn't. */
private val TRACK_NAME = Regex(
    "קבוע|פריים|משתנ|צמוד|מסלול|הלוו?אה|\\b(?:fixed|prime|variable|tracks?|loan)\\b",
    RegexOption.IGNORE_CASE
)

/** A row with at least so many columns that all of the others have too is one of them. */
private const val MIN_COMMON_COLUMNS = 3

/** Whether a row after a total is one more loan, by the columns that each row [before] has. */
private fun TrackRow.isLike(before: List<TrackRow>): Boolean {
    if (!hasBalance) return false
    if (LoanField.Number in columns || loan.name?.let(TRACK_NAME::containsMatchIn) == true) {
        return true
    }
    val common = before.map { it.columns }.reduceOrNull { all, one -> all intersect one }.orEmpty()
    return common.size >= MIN_COMMON_COLUMNS && columns.containsAll(common)
}

/**
 * The tables under [header], up to the next titles: a loan or a track in each row, also after a
 * total, as each loan or page may have its own. What's no track may come after one too, so there a
 * row has to be like those before. A heading of another day begins another table under the same
 * titles. [numbers] are what the paper calls the loans, each for the rows that come after it, from
 * the line [from] on. The titles begin at the line [titlesAt], and a table of another kind at one
 * of [others].
 */
private fun Paper.tablesUnder(
    header: PaperHeader<LoanField>,
    kind: TableKind,
    order: DateOrder,
    titlesAt: Int,
    from: Int,
    numbers: List<Labeled<LoanField>>,
    others: Set<Int>
): Pair<List<TrackTable>, Int> {
    val top = header.firstRow
    val end = (top until lines.size)
        .firstOrNull { at ->
            at in others || headerAt(at, LOAN_LABELS) { kindOf(it) != null } != null
        }
        ?: lines.size
    val reader = TrackRows(this, header, kind, order, end)
    val isNumbered = LoanField.Number in header.columns

    // As over a table that is of that loan alone.
    fun numberFor(at: Int) = if (isNumbered) null else numbers.digitsOn(from until at)
    val tables = mutableListOf<TrackTable>()
    val parts = mutableListOf<TablePart>()
    val rows = mutableListOf<TrackRow>()
    var loans = mutableListOf<ReadLoan>()
    var fees = 0L
    var day = headingsOver(titlesAt).firstNotNullOfOrNull { onlyDayIn(it, order) }

    fun endPart(total: Long?) {
        parts += TablePart(loans, total, fees)
        loans = mutableListOf()
        fees = 0L
    }

    fun endTable() {
        if (loans.isNotEmpty() || parts.isEmpty()) endPart(null)
        tables += TrackTable(kind, parts.toList(), day)
        parts.clear()
    }
    var at = top
    while (at < end) {
        val line = lines[at]
        val isAfterTotal = parts.isNotEmpty() || tables.isNotEmpty()
        // Titles that aren't understood, or what was paid.
        val isTitles = line.size > 1 && line.isWords() && line.none { isUnreadable(it.text) }
        if (isTitles && (isAfterTotal || line.isTotal())) break
        if (isAfterTotal && (line.isTotal() || !isRow(at)) && isOfPaid(texts[at])) break
        val heading = texts[at].lowercase().takeIf { isAfterTotal && !isRow(at) }
            ?.takeIf { OWED.containsMatchIn(it) || AS_OF.containsMatchIn(it) }
        val other = heading?.let { onlyDayIn(it, order) }?.takeIf { it != day }
        if (other != null) {
            endTable()
            day = other
        } else if (line.isTotal()) {
            endPart(reader.totalAt(at))
        } else {
            val row = reader.rowAt(at)
            val extra = if (isAfterTotal) reader.otherAt(at) else null
            when {
                extra != null -> fees += extra

                row != null && (!isAfterTotal || row.isLike(rows)) -> {
                    rows += row
                    loans += row.loan
                        .copy(lastDigits = row.loan.lastDigits ?: numberFor(at))
                }
            }
        }
        at++
    }
    endTable()
    return tables to at
}

/** The number on the last of [lines] that has one. */
private fun List<Labeled<LoanField>>.digitsOn(lines: IntRange): String? =
    lastOrNull { it.line in lines }?.let { digitsOf(it.text) }

/** Those of parts that never add up tell only which loans there are. */
private fun TrackTable.withoutWrongParts(): TrackTable =
    if (kind != TableKind.Parts || loans.any { it.balance != null }) {
        this
    } else {
        val named = loans.map { ReadLoan(it.name, it.lastDigits) }
        TrackTable(TableKind.Details, listOf(TablePart(named, null, 0L)), day)
    }

/** The amounts of the lines that say what all of it comes to, wherever they're printed. */
private fun Paper.totalAmounts(): List<Long> = lines.filter { it.isTotal() }
    .flatMap { line -> line.mapNotNull { debtIn(amountIn(it.text)) } }

private val AFTER_COLON = Regex("^[^:]*: *")

private fun amountIn(text: String): String =
    if (WORD_LETTERS.containsMatchIn(text)) text.replace(AFTER_COLON, "") else text

/** Far more rows than there may be tracks, and too many to hold each against all others. */
private const val MAX_JOINED = 300

/**
 * The loans of all of the tables, as a mortgage's report may have one for each track, or one for
 * their balances and another for their terms, with a track in each row or in each column. Null when
 * there's none that says what's owed. [numbers] are those of loans that the paper has beside a label.
 */
internal fun Paper.trackTables(order: DateOrder, numbers: List<Labeled<LoanField>>): Tracks? {
    // The whole mortgage's own doesn't tell one of its tracks from another.
    val [ofAll, ofLoans] = numbers.partition { isOfWholeMortgage(it) }
    val tables = mutableListOf<TrackTable>()
    val beside = tablesOfTracksBesideEachOther(order)
    var from = 0
    var at = 0
    while (at < lines.size) {
        val side = beside[at]
        if (side != null) {
            val [table, end] = side
            tables += table.numbered(ofLoans.digitsOn(from until at))
            at = end
            from = end
            // Another one may begin right there.
            continue
        }
        val header = headerAt(at, LOAN_LABELS) { kindOf(it) != null }
        val kind = header?.let { kindOf(it.columns) }
        if (header == null || kind == null) {
            at++
            continue
        }
        val [under, end] = tablesUnder(header, kind, order, at, from, ofLoans, beside.keys)
        if (kind != TableKind.Parts || isUnderBalances(at)) {
            tables += under.map { it.withoutWrongParts() }
        }
        at = end
        from = header.firstRow
    }
    val [details, balances] = tables.filter { it.loans.isNotEmpty() }
        .partition { it.kind == TableKind.Details }
    if (balances.isEmpty()) return null
    if (balances.sumOf { it.loans.size } > MAX_JOINED) {
        return Tracks(balances.flatMap { it.loans }, total = null)
    }
    val printed = balances.flatMap { table -> table.parts.mapNotNull { it.total } } +
        totalAmounts()
    // Without a day a table tells how it is now, wherever it's printed.
    val day = balances.mapNotNull { it.day }.maxOrNull()
    val joined = joinedTracks(balances.map { OwedTable(it.loans, it.day ?: day) }, printed)
    val more = details.map { OwedTable(it.loans, it.day ?: day) }
    val all = more.fold(joined.tracks) { known, table -> known.withDetails(table) }
    val loans = all.map { it.loan }
    val number = ofAll.mapNotNull { digitsOf(it.text) }.distinct().singleOrNull()
    return Tracks(
        loans.singleOrNull()?.let { listOf(it.copy(lastDigits = it.lastDigits ?: number)) }
            ?: loans,
        total = if (joined.hasOtherBalances) null else totalOf(balances, joined, printed),
        hasOtherBalances = joined.hasOtherBalances,
        day = joined.day,
        missing = more.maxOfOrNull(all::missingOf) ?: 0
    )
}

/**
 * What the paper says that its loans come to, which is their sum when they're all here. A total
 * under one table of several may be of that table alone, and then it says nothing of the others.
 */
private fun totalOf(tables: List<TrackTable>, joined: JoinedTracks, printed: List<Long>): Long? {
    // One that's only printed again adds nothing.
    val counted = tables.filterIndexed { at, _ -> joined.added[at] > 0 }
    if (counted.size == 1) return counted.single().total
    if (printed.any { isNear(it, joined.sum) }) return joined.sum
    val isWhole = tables.indices.all { at ->
        joined.added[at] == 0 || joined.added[at] == tables[at].loans.size
    }
    if (isWhole && counted.all { it.total != null }) return counted.sumOf { it.total ?: 0L }
    return counted.firstNotNullOfOrNull { table ->
        table.total?.takeIf { !isNear(it, table.sum) }
    }
}

/** Fewer lines of labels with a value for each track aren't surely a table. */
private const val MIN_SIDE_LINES = 2
private const val MIN_SIDE_TRACKS = 2

/** In points, on a printed page: how far a value may be from the name of its track. */
private const val MAX_SIDE_DISTANCE = 20f

/** The line's label, which is where the reading begins, and the cells after it. */
private fun Paper.labelAndRest(line: PaperLine): Pair<PaperCell, PaperLine>? {
    val isLeftward = isPrinted && line.any { cell -> cell.text.any { it in 'א'..'ת' } }
    val label = (if (isLeftward) line.lastOrNull() else line.firstOrNull()) ?: return null
    return label to (line - label)
}

/**
 * The tables with a track in each column and the labels in the first one, by the line where each of
 * them begins, and the line after it. In every other way of reading them only the first track would
 * have a balance.
 */
private fun Paper.tablesOfTracksBesideEachOther(order: DateOrder): Map<Int, Pair<TrackTable, Int>> =
    buildMap {
        var at = 0
        var from = 0
        var over: SideTable? = null
        while (at < lines.size) {
            val rows = rowsOfTracksBesideEachOther(at, isUnderAnother = over != null)
            val table = rows?.let { tracksBesideEachOther(at, it, order) }
            if (table == null) {
                over = null
                at++
                continue
            }
            val both = over?.with(table)
            if (both == null) from = at
            at += rows
            over = both ?: table
            put(from, over.toTable() to at)
        }
    }

/**
 * What's printed of each track of a table, with what's owed as a plus, also when it's printed with a
 * minus. Another table may do otherwise, and by the sign a part of what's owed adds to it or is
 * taken off it. For a balance that can't be read its total tells, or the others of the table. When
 * they don't, what an index added can't be read either if it has a minus.
 */
private fun List<List<Labeled<LoanField>>>.withOwedAsPlus(): List<List<Labeled<LoanField>>> {
    fun signOf(track: List<Labeled<LoanField>>) = listOf(LoanField.Balance, LoanField.Total)
        .mapNotNull { field -> track.best(field)?.let(::parseMoney)?.minor?.sign }
        .firstOrNull { it != 0 } ?: 0
    val signs = map(::signOf)
    val ofTable = signs.sum().sign
    return zip(signs) { track, sign ->
        track.map { it.asOwed(if (sign != 0) sign else ofTable) }
    }
}

private fun Labeled<LoanField>.asOwed(sign: Int): Labeled<LoanField> {
    val minor = parseMoney(text)?.minor ?: return this
    val isPart = field in PARTS || field == LoanField.Total
    val owed = when {
        field == LoanField.Balance -> abs(minor)

        isPart && sign < 0 -> -minor

        // Only this one counts without a total that it adds up to.
        field == LoanField.LinkageAmount && sign == 0 && minor < 0 ->
            return copy(text = UNREADABLE_CELL)

        else -> return this
    }
    return copy(text = "${BigDecimal.valueOf(owed, MINOR_DIGITS)}")
}

/**
 * A track that's beside others, by all that's printed of it. [unread] is how well the label of a
 * balance that can't be read is known.
 */
private class SideTrack(
    private val found: List<Labeled<LoanField>>,
    private val unread: Int?,
    private val order: DateOrder
) {
    private val balances = found.filter { it.field == LoanField.Balance }.sortedBy { it.rank }
    val hasBalance = unread != null || balances.isNotEmpty()

    val inAll: Long? = balances.firstOrNull { !isOfPrincipal(it.rank) }?.let { debtIn(it.text) }
    private val ofPrincipal: Long? =
        balances.firstOrNull { isOfPrincipal(it.rank) }?.let { debtIn(it.text) }

    val loan: ReadLoan = loanOf(found, order).let { loan ->
        val best = balances.firstOrNull()?.rank
        // Another one that can be read may be less, as of the principal alone.
        val isUnread = unread != null && (best == null || unread < best)
        if (isUnread) loan.copy(balance = null, principal = null) else loan
    }

    /** Whether [other] owes just as much, or about that much, or null when it can't be told. */
    fun isSameAs(other: SideTrack): Boolean? {
        val same = listOf(inAll to other.inAll, ofPrincipal to other.ofPrincipal)
            .mapNotNull { [one, two] -> if (one == null || two == null) null else isNear(one, two) }
        if (same.isNotEmpty()) return same.all { it }
        // As the rest is less sure, nothing else may tell them apart.
        val hasOtherDetails =
            listOf(ReadLoan::yearlyRate, ReadLoan::borrowed, ReadLoan::lastDay).any { detail ->
                !isSame(detail(loan), detail(other.loan))
            }
        if (hasOtherDetails) return false
        val [all, principal] = listOf(inAll to other.ofPrincipal, other.inAll to ofPrincipal)
            .firstOrNull { [one, two] -> one != null && two != null } ?: return null
        if (all == null || principal == null) return null
        return isAboutAsMuch(all, principal)
    }

    /** What an index added may be printed with the one and what it was added to with the other. */
    fun with(other: SideTrack) =
        SideTrack(found + other.found, listOfNotNull(unread, other.unread).minOrNull(), order)
}

/** A table with a track in each column, which [naming] says the names or the numbers of. */
private class SideTable(
    val tracks: List<SideTrack>,
    val total: SideTrack?,
    val day: LocalDate?,
    val naming: Set<LoanField>
) {
    /** Both in one when [other] has the numbers of the same tracks and this their names, or so. */
    fun with(other: SideTable): SideTable? {
        if (naming.any { it in other.naming } || tracks.size != other.tracks.size) return null
        val same = tracks.zip(other.tracks) { one, two -> one.isSameAs(two) }
        if (false in same || true !in same) return null
        return SideTable(
            tracks.zip(other.tracks) { one, two -> one.with(two) },
            if (total != null && other.total != null) {
                total.with(other.total)
            } else {
                total ?: other.total
            },
            day ?: other.day,
            naming + other.naming
        )
    }

    fun toTable(): TrackTable {
        // One of the principal alone isn't what they come to in all.
        val sum = total?.takeIf { it.inAll != null || tracks.all { one -> one.inAll == null } }
        val part = TablePart(tracks.map { it.loan }, sum?.loan?.balance, 0L)
        return TrackTable(TableKind.Balances, listOf(part), day)
    }
}

/** Whether these are the titles of a table with a track in each row. */
private fun PaperLine.hasTitles(): Boolean =
    any { LOAN_LABELS.find(it.text) != null && !it.isTotalTitle() }

/** What the line [at] is of, when a track in each column has it. */
private fun Paper.sideLabelOn(at: Int): IndexedValue<LoanField>? =
    lines.getOrNull(at)?.let(::labelAndRest)?.let { [title, _] -> LOAN_LABELS.find(title.text) }

/** How many lines from the line [at] on are a table with a track in each column, or null. */
private fun Paper.rowsOfTracksBesideEachOther(at: Int, isUnderAnother: Boolean): Int? {
    fun hasBalance(on: IntRange) = on.any { sideLabelOn(it)?.value == LoanField.Balance }

    val naming = sideLabelOn(at)?.takeIf { it.value in NAMING } ?: return null
    val [_, names] = labelAndRest(lines[at]) ?: return null
    if (names.size < MIN_SIDE_TRACKS || names.hasTitles()) return null
    val last = at + lines.drop(at).takeWhile { line ->
        labelAndRest(line)?.let { [title, rest] ->
            LOAN_LABELS.find(title.text) != null && rest.size <= names.size && !rest.hasTitles()
        } == true
    }.size
    // Named again it's another table, unless it only says more of the same ones on the next page.
    val named = (at + 1 until last).filter { sideLabelOn(it)?.value in NAMING }
    // Their names and their numbers are together over it.
    val again = named.filter { it - 1 != at && it - 1 !in named }
    var end = again.zip(again.drop(1) + last).firstOrNull { [from, to] ->
        (from until to).any { sideLabelOn(it) == naming && texts[it] != texts[at] } ||
            (hasBalance(at until from) && hasBalance(from until to))
    }?.first ?: last
    // The one number over another table is of the loans in that.
    val isBeforeAnother = sideLabelOn(end)?.value in NAMING
    if (isBeforeAnother && sideLabelOn(end - 1)?.value == LoanField.Number &&
        labelAndRest(lines[end - 1])?.second?.size == 1
    ) {
        end--
    }
    return (end - at).takeIf { isUnderAnother || last - at > MIN_SIDE_LINES }
}

private fun Paper.tracksBesideEachOther(at: Int, rows: Int, order: DateOrder): SideTable? {
    val isPicture = widths != null
    val [_, names] = labelAndRest(lines[at]) ?: return null
    val found = names.map { mutableListOf<Labeled<LoanField>>() }
    // How well the label of a balance that can't be read is known, for each track.
    val unread = MutableList<Int?>(names.size) { null }
    for (index in at until at + rows) {
        val [title, rest] = labelAndRest(lines[index]) ?: continue
        val field = LOAN_LABELS.find(title.text) ?: continue

        fun cannotRead(track: Int) {
            if (field.value == LoanField.Balance) {
                unread[track] = minOf(field.index, unread[track] ?: field.index)
            }
        }
        // With a cell left out, a value whose track can't be told would be another's.
        if (isPicture && widths[index] != widths[at]) {
            names.indices.forEach(::cannotRead)
            continue
        }
        rest.forEach { cell ->
            val track = names.indices.minBy { names[it].distanceTo(cell) }
            if (names[track].distanceTo(cell) > MAX_SIDE_DISTANCE) return null
            if (isLoanValue(field.value, cell.text)) {
                found[track] += Labeled(field.value, field.index, cell.text, index)
            } else if (isUnreadable(cell.text)) {
                cannotRead(track)
            }
        }
    }
    val owed = found.withOwedAsPlus()
    val [totals, tracks] = names.indices
        .map { names[it] to SideTrack(owed[it], unread[it], order) }
        .partition { [name, _] -> name.isTotalTitle() }
    if (tracks.size < MIN_SIDE_TRACKS || tracks.any { [_, one] -> !one.hasBalance }) return null
    // In Hebrew the first track is the one on the right.
    val inOrder = if (isPrinted && hasHebrew) tracks.asReversed() else tracks
    return SideTable(
        inOrder.map { it.second },
        total = totals.singleOrNull()?.second,
        day = headingsOver(at).firstNotNullOfOrNull { onlyDayIn(it, order) },
        naming = (at until at + rows).mapNotNull { sideLabelOn(it)?.value }
            .filter { it in NAMING }.toSet()
    )
}

private fun PaperCell.isTotalTitle(): Boolean = listOf(this).isTotal()

/** A schedule and what's printed over it, by which it may be told whose it is. */
internal class LabeledSchedule(
    val read: PrintedSchedule,
    val name: String? = null,
    val lastDigits: String? = null,
    val heading: String = "",
    val isLinked: Boolean = false
)

/** A shorter name may be a part of any heading. */
private const val MIN_NAME_CHARS = 3

/** The place in [loans] of the only one that [this] is surely of. */
internal fun LabeledSchedule.placeIn(loans: List<ReadLoan>): Int? {
    fun only(isIt: (ReadLoan) -> Boolean) = loans.indices.filter { isIt(loans[it]) }.singleOrNull()

    fun ReadLoan.isOneOf(balances: List<Long>) = listOfNotNull(balance, borrowed)
        .filter { it > 0 }.any { amount -> balances.any { isNear(it, amount) } }

    // On its way down it may pass by what another one comes to, so where it begins tells more.
    fun byAmount(isIt: (ReadLoan) -> Boolean) =
        only { isIt(it) && it.isOneOf(listOf(read.opening)) }
            ?: only { isIt(it) && it.isOneOf(read.payments.map { one -> one.balance }) }
    val isNumbered = lastDigits != null && loans.any { it.lastDigits != null }
    if (isNumbered) {
        only { it.lastDigits == lastDigits }?.let { return it }
        return byAmount { it.lastDigits == lastDigits }
    }
    val said = labelKey("$heading ${name.orEmpty()}")
    val named = loans.indices.filter { at ->
        loans[at].name?.let(::labelKey)
            ?.let { it.length >= MIN_NAME_CHARS && " $it " in " $said " } == true
    }
    // `קבועה` is also a part of what another track is called.
    val longest = named.filter { at ->
        named.none { it != at && loans[it].name.orEmpty().length > loans[at].name.orEmpty().length }
    }
    return longest.singleOrNull() ?: byAmount { true }
}

/** The loans with their [schedules], and whether one of these is of none of them. */
internal fun List<ReadLoan>.withSchedules(
    schedules: List<LabeledSchedule>
): Pair<List<ReadLoan>, Boolean> {
    val places = schedules.map { it.placeIn(this) }
    val loans = mapIndexed { at, loan ->
        val own = schedules.indices.filter { places[it] == at }.singleOrNull()
        if (own == null) {
            loan
        } else {
            loan.copy(
                isLinked = loan.isLinked || schedules[own].isLinked,
                schedule = schedules[own].read
            )
        }
    }
    return loans to (loans.count { it.schedule != null } < schedules.size)
}
