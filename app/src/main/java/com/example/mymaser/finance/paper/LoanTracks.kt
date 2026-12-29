package com.example.mymaser.finance.paper

import com.example.mymaser.finance.statement.DateOrder
import com.example.mymaser.finance.statement.mayBeTransaction
import com.example.mymaser.finance.statement.parseMoney
import kotlin.math.abs

/** The loans of a paper's tables, and what it says they come to. */
internal class Tracks(
    val loans: List<ReadLoan>,
    val total: Long?,
    /** One of them has another balance in another table, as of another day. */
    val hasOtherBalances: Boolean = false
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

/** Amounts of a row are each rounded by themselves. */
private const val ROUNDED = 3L

private fun isNear(one: Long, other: Long) = abs(one - other) <= ROUNDED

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

private class TrackTable(
    val kind: TableKind,
    val loans: List<ReadLoan>,
    val total: Long?,
    /** The line after its last one. */
    val end: Int
)

/** Whether there's a name and an amount, which may be a whole number or unread. */
private fun PaperLine.hasNamedAmount(): Boolean = any { WORD_LETTERS.containsMatchIn(it.text) } &&
    (any { isUnreadable(it.text) } || mayBeTransaction(map { it.text }))

/** How far over a table its heading may be. */
private const val HEADING_LINES = 4
private val OWED = Regex("(?<!\\p{L})[בהול]{0,2}יתר(?:ה|ת|ות)(?!\\p{L})|\\b(?:balances?|owed)\\b")
private val PAID = Regex("ששול|שולמ|תשלומים|\\bpaid\\b|\\bpayments\\b")

/** Whether the last heading over the line [at] says it's what's owed and not paid. */
private fun Paper.isUnderBalances(at: Int): Boolean =
    (at - 1 downTo maxOf(0, at - HEADING_LINES)).takeWhile { !isRow(it) }
        .map { texts[it].lowercase() }
        .firstOrNull { OWED.containsMatchIn(it) || PAID.containsMatchIn(it) }
        ?.let { OWED.containsMatchIn(it) && !PAID.containsMatchIn(it) } == true

/**
 * What's owed by a row of [values]. Beside only the principal, an index may have added to it, and
 * the row's own total counts when it's just what its parts come to.
 */
private fun owedBy(values: Map<LoanField, String>, isPrincipal: Boolean): Long? {
    fun money(field: LoanField) = values[field]?.let(::parseMoney)?.minor?.let(::abs)
    val balance = money(LoanField.Balance) ?: return null
    val parts = PARTS.mapNotNull(::money)
    val total = money(LoanField.Total)
    return when {
        total != null && parts.isNotEmpty() && isNear(balance + parts.sum(), total) -> total
        isPrincipal -> balance + (money(LoanField.LinkageAmount) ?: 0L)
        else -> balance
    }
}

/**
 * The table under [header]: a loan or a track in each row, up to its total or to the next titles.
 * One whose balance can't be read is still a loan.
 */
private fun Paper.trackTable(
    header: PaperHeader<LoanField>,
    kind: TableKind,
    order: DateOrder
): TrackTable {
    var end = header.firstRow
    while (end < lines.size && headerAt(end, LOAN_LABELS) { kindOf(it) != null } == null) {
        if (lines[end++].isTotal()) break
    }
    val rows = (header.firstRow until end).associateWith { at ->
        if (isInPlace(header, at)) header.row(lines[at]) else emptyMap()
    }
    // The interest may be how much it comes to, and then small amounts of it aren't rates.
    val isAmount = LoanField.InterestLinkage in header.columns || rows.values.any { row ->
        row[LoanField.Rate]?.let { parseMoney(it) != null && rateIn(it) == null } == true
    }
    val isPrincipal = header.titles.any { [title, field] ->
        field == LoanField.Balance && isPrincipalOnly(title.text)
    }
    val loans = mutableListOf<ReadLoan>()
    var total: Long? = null

    fun valuesOf(row: Map<LoanField, String>): Map<LoanField, String> = buildMap {
        row.forEach { [field, text] ->
            val now = when {
                field == LoanField.Rate && isAmount -> LoanField.InterestAmount
                field == LoanField.Borrowed && kind == TableKind.Parts -> LoanField.Balance
                else -> field
            }
            if (isLoanValue(now, text)) put(now, text)
        }
    }
    for ([at, row] in rows) {
        val line = lines[at]
        val values = valuesOf(row)
        if (line.isTotal()) {
            total = owedBy(values, isPrincipal)
            continue
        }
        if (!isInPlace(header, at)) {
            if (kind != TableKind.Balances) continue
            // Only its name is surely what it is. In print, a Hebrew line begins at its right end.
            val start = if (isPrinted && hasHebrew) line.last() else line.first()
            val name = start.text.takeIf(WORD_LETTERS::containsMatchIn)?.let(::loanNameIn)
            // It may have no more than a balance beside that.
            val isLoan = isShifted(header, at) ||
                (isOfOtherFrame(header, at) && line.hasNamedAmount())
            if (isLoan) loans += ReadLoan(name)
            continue
        }
        // A number may be printed where the names are.
        val number = row[LoanField.Name]?.takeIf {
            LoanField.Name !in values && LoanField.Number !in values && digitsOf(it) != null
        }?.let { mapOf(LoanField.Number to it) }.orEmpty()
        val found = values + number
        val isNamed = NAMING.any { it in found }
        val isLoan = when (kind) {
            TableKind.Balances -> if (LoanField.Balance in values) {
                values.size > 1
            } else {
                isNamed && (
                    row[LoanField.Balance]?.let(::isUnreadable) == true ||
                        TRACK_DETAILS.any { it in found }
                    )
            }

            // Nothing but its sum tells that these are its parts.
            TableKind.Parts -> isNamed && owedBy(values, isPrincipal = false) ==
                values[LoanField.Total]?.let(::parseMoney)?.minor

            TableKind.Details -> isNamed && MORE_DETAILS.any { it in found }
        }
        if (!isLoan) continue
        val loan = loanOf(found.map { [field, text] -> Labeled(field, 0, text, at) }, order)
        loans += loan.copy(balance = owedBy(values, isPrincipal))
    }
    return TrackTable(kind, loans, total, end)
}

/**
 * The loan's number that's printed between the lines [from] and [until], as over a table that is
 * of that loan alone.
 */
private fun Paper.numberOver(from: Int, until: Int, numbers: List<Labeled<LoanField>>): String? =
    numbers.lastOrNull { it.line in from until until }?.let { digitsOf(it.text) }

/** What [this] doesn't say and [other] does, when nothing they both say differs but the balance. */
private fun ReadLoan.with(other: ReadLoan) = copy(
    name = name ?: other.name,
    lastDigits = lastDigits ?: other.lastDigits,
    balance = balance ?: other.balance,
    yearlyRate = yearlyRate ?: other.yearlyRate,
    payment = payment ?: other.payment,
    isLinked = isLinked || other.isLinked,
    borrowed = borrowed ?: other.borrowed,
    paidBack = paidBack ?: other.paidBack,
    total = total ?: other.total,
    count = count ?: other.count,
    firstDay = firstDay ?: other.firstDay,
    lastDay = lastDay ?: other.lastDay,
    nextRateDay = nextRateDay ?: other.nextRateDay
)

private fun isSame(one: Any?, other: Any?) = one == null || other == null || one == other

/** Whether [other], out of another table, may be the same loan by its name and its number. */
private fun ReadLoan.mayBe(other: ReadLoan): Boolean =
    isSame(name?.let(::labelKey), other.name?.let(::labelKey)) &&
        isSame(lastDigits, other.lastDigits) &&
        ((name != null && other.name != null) || (lastDigits != null && other.lastDigits != null))

/** Whether they surely are: tracks of two loans may have one name, but not one number too. */
private fun ReadLoan.isSurely(other: ReadLoan): Boolean =
    mayBe(other) && isSame(yearlyRate, other.yearlyRate) &&
        (balance == other.balance || (lastDigits != null && lastDigits == other.lastDigits))

/**
 * These with what [more] says of them, each of its loans told by its number or its name. Those that
 * aren't here yet are added when they [areLoans], and otherwise there's nothing to add them by.
 */
private fun List<ReadLoan>.joined(more: List<ReadLoan>, areLoans: Boolean): List<ReadLoan> {
    val loans = toMutableList()
    more.forEach { loan ->
        // Only those that were there before, as each row of one table is a loan of its own.
        val known = indices.filter { at ->
            if (areLoans) this[at].isSurely(loan) else this[at].mayBe(loan)
        }
        val alike = more.count { it.mayBe(loan) }
        val one = known.singleOrNull()?.takeIf { alike == 1 }
            ?: known.singleOrNull { this[it].balance != null && this[it].balance == loan.balance }
        when {
            one != null -> loans[one] = loans[one].with(loan)
            areLoans -> loans += loan
        }
    }
    return loans
}

/** The amounts of the lines that say what all of it comes to, wherever they're printed. */
private fun Paper.totalAmounts(): List<Long> = lines.filter { it.isTotal() }
    .flatMap { line -> line.mapNotNull { parseMoney(amountIn(it.text))?.minor?.let(::abs) } }

private val AFTER_COLON = Regex("^[^:]*: *")

private fun amountIn(text: String): String =
    if (WORD_LETTERS.containsMatchIn(text)) text.replace(AFTER_COLON, "") else text

/**
 * The loans of all of the tables, as a mortgage's report may have one for each track, or one for
 * their balances and another for their terms. Null when there's none that says what's owed.
 */
internal fun Paper.trackTables(order: DateOrder): Tracks? {
    val numbers = labeled(LOAN_LABELS, ::isLoanValue).filter { it.field == LoanField.Number }
    val tables = mutableListOf<TrackTable>()
    var from = 0
    var at = 0
    while (at < lines.size) {
        val header = headerAt(at, LOAN_LABELS) { kindOf(it) != null }
        val kind = header?.let { kindOf(it.columns) }
        if (header == null || kind == null) {
            at++
            continue
        }
        val table = trackTable(header, kind, order)
        val number = if (LoanField.Number in header.columns) {
            null
        } else {
            numberOver(from, at, numbers)
        }
        if (kind != TableKind.Parts || isUnderBalances(at)) {
            tables += TrackTable(
                kind,
                table.loans.map { it.copy(lastDigits = it.lastDigits ?: number) },
                table.total,
                table.end
            )
        }
        at = table.end
        from = header.firstRow
    }
    val [details, balances] = tables.filter { it.loans.isNotEmpty() }
        .partition { it.kind == TableKind.Details }
    if (balances.isEmpty()) return null
    val loans = balances.drop(1).fold(balances.first().loans) { all, table ->
        all.joined(table.loans, areLoans = true)
    }
    val all = details.fold(loans) { known, table -> known.joined(table.loans, areLoans = false) }
    val hasOthers = balances.drop(1).any { table ->
        table.loans.any { loan ->
            all.any {
                it.isSurely(loan) && it.balance != null && loan.balance != null &&
                    !isNear(it.balance, loan.balance)
            }
        }
    }
    return Tracks(all, totalOf(balances, all.sumOf { it.balance ?: 0L }), hasOthers)
}

/**
 * What the paper says that its loans come to, which is [sum] when they're all here. A total under
 * one table of several may be of that table alone, and then it says nothing of the others.
 */
private fun Paper.totalOf(tables: List<TrackTable>, sum: Long): Long? {
    val totals = tables.mapNotNull { it.total }
    if (tables.size == 1) return totals.singleOrNull()
    (totals + totalAmounts()).firstOrNull { isNear(it, sum) }?.let { return sum }
    if (totals.size == tables.size) return totals.sum()
    return tables.firstNotNullOfOrNull { table ->
        table.total?.takeIf { total -> !isNear(total, table.loans.sumOf { it.balance ?: 0L }) }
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
 * A table with a track in each column, and the labels in the first one. In every other way of
 * reading it only the first track would have a balance.
 */
internal fun Paper.tracksBesideEachOther(order: DateOrder): Tracks? {
    val isPicture = widths != null
    lines.indices.forEach { at ->
        val [label, names] = labelAndRest(lines[at]) ?: return@forEach
        if (LOAN_LABELS.find(label.text)?.value !in NAMING) return@forEach
        if (names.size < MIN_SIDE_TRACKS) return@forEach
        if (names.any { LOAN_LABELS.find(it.text) != null && !it.isTotalTitle() }) return@forEach
        val rows = lines.drop(at).takeWhile { line ->
            labelAndRest(line)?.let { [title, rest] ->
                LOAN_LABELS.find(title.text) != null && rest.size <= names.size
            } == true
        }
        // A value whose track can't be told would be another's.
        val isAligned = !isPicture || widths.subList(at, at + rows.size).distinct().size == 1
        if (rows.size <= MIN_SIDE_LINES || !isAligned) return@forEach
        val found = names.map { mutableListOf<Labeled<LoanField>>() }
        rows.forEachIndexed { index, line ->
            val [title, rest] = labelAndRest(line) ?: return@forEachIndexed
            val field = LOAN_LABELS.find(title.text) ?: return@forEachIndexed
            rest.forEach { cell ->
                val track = names.indices.minBy { names[it].distanceTo(cell) }
                if (names[track].distanceTo(cell) > MAX_SIDE_DISTANCE) return null
                if (isLoanValue(field.value, cell.text)) {
                    found[track] += Labeled(field.value, field.index, cell.text, at + index)
                }
            }
        }
        val loans = names.indices.map { track -> names[track] to loanOf(found[track], order) }
        val [totals, tracks] = loans.partition { [name, _] -> name.isTotalTitle() }
        if (tracks.size < MIN_SIDE_TRACKS || tracks.any { it.second.balance == null }) {
            return@forEach
        }
        // In Hebrew the first track is the one on the right.
        val inOrder = if (isPrinted && hasHebrew) tracks.asReversed() else tracks
        return Tracks(inOrder.map { it.second }, totals.singleOrNull()?.second?.balance)
    }
    return null
}

private fun PaperCell.isTotalTitle(): Boolean = listOf(this).isTotal()

/** A schedule and what's printed over it, by which it may be told whose it is. */
internal class LabeledSchedule(
    val read: PrintedSchedule,
    val name: String? = null,
    val lastDigits: String? = null,
    val heading: String = ""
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
            loan.copy(schedule = schedules[own].read)
        }
    }
    return loans to (loans.count { it.schedule != null } < schedules.size)
}
