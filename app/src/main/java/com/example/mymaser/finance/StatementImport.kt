package com.example.mymaser.finance

import com.example.mymaser.ai.gemini.AiError
import com.example.mymaser.finance.data.Account
import com.example.mymaser.finance.data.DocumentDetail
import com.example.mymaser.finance.data.Holding
import com.example.mymaser.finance.data.LoanUpdate
import com.example.mymaser.finance.data.PayslipWithDeposits
import com.example.mymaser.finance.data.Statement
import com.example.mymaser.finance.data.StatementLayout
import com.example.mymaser.finance.data.Txn
import com.example.mymaser.finance.domain.accountFor
import com.example.mymaser.finance.domain.typedToMinor
import com.example.mymaser.finance.paper.LoanPaperKind
import com.example.mymaser.finance.paper.PaperKind
import com.example.mymaser.finance.paper.PayTotals
import com.example.mymaser.finance.paper.ReadLoans
import com.example.mymaser.finance.paper.ReadPayslip
import com.example.mymaser.finance.scan.MAX_SCAN_PAGES
import com.example.mymaser.finance.scan.PageCover
import com.example.mymaser.finance.scan.ScanPage
import com.example.mymaser.finance.statement.ColumnMap
import com.example.mymaser.finance.statement.KnownRow
import com.example.mymaser.finance.statement.MergedRow
import com.example.mymaser.finance.statement.ParsedStatement
import com.example.mymaser.finance.statement.RowState
import com.example.mymaser.finance.statement.StatementColumn
import com.example.mymaser.finance.statement.StatementKind
import com.example.mymaser.finance.statement.StatementRead
import com.example.mymaser.finance.statement.StatementRow
import com.example.mymaser.finance.statement.StatementTable
import com.example.mymaser.finance.statement.SumCheck
import com.example.mymaser.finance.statement.firstDatedRow
import com.example.mymaser.finance.statement.isMostlyUnread
import com.example.mymaser.finance.statement.mergeStatement
import java.time.LocalDate
import kotlin.math.abs

/** Where importing a statement stands. */
sealed interface StatementImport {
    data object Idle : StatementImport

    data object Reading : StatementImport

    /** [layout] describes a table no transactions were found in, without what it says. */
    data class Failed(
        val reason: StatementRead.Reason,
        val layout: String? = null,
        /** What was read, if anything, as it may be another kind of paper. */
        val source: PaperSource? = null
    ) : StatementImport

    /** A photo or a scan for Gemini to read, whose private parts the user covers before any of it may be sent. */
    data class Covering(
        val pages: List<ScanPage>,
        val documentHash: String,
        /** What's covered on each of [pages]. */
        val covers: List<List<PageCover>> = pages.map { emptyList() },
        /** What the user says the pages are. */
        val kind: PaperKind = PaperKind.Statement,
        /** Why Gemini didn't read it the last time it was sent. */
        val problem: AiError? = null,
        /** The phone tried first, and found nothing it understands. */
        val isUnreadOnPhone: Boolean = false,
        /** The pages of a PDF with text, rather than photos or a scan. */
        val isPdf: Boolean = false,
        /** What the phone read when it wasn't understood, as it may be another kind of paper. */
        val source: PaperSource? = null,
        /** What was shown of the phone's own reading, to go back to rather than send anything. */
        val before: StatementImport? = null,
        /** The data [before] was compared with, as in any other the same ids are others'. */
        val dataVersion: Int = 0,
        /** The place of the page on screen among [pages]. */
        val at: Int = 0,
        /** Places of the pages the user looked at, as none is sent before that. */
        val seen: Set<Int> = setOf(at),
        /** Places of the pages the user leaves out, which are never sent. */
        val skipped: Set<Int> = emptySet(),
        /** Where each of [pages] is in the document, from 1 on. */
        val numbers: List<Int> = pages.indices.map { it + 1 },
        /** How many pages the document has, those that weren't chosen too. */
        val pagesInAll: Int = pages.size,
        /** The PDF that [pages] are chosen from, to choose others; null when they're all of it. */
        val pdf: ByteArray? = null
    ) : StatementImport {
        /** The pages that may be sent, each with what's covered on it. */
        val toSend: List<Pair<ScanPage, List<PageCover>>>
            get() = pages.zip(covers).filterIndexed { page, _ -> page !in skipped }

        /** How many of the document's pages Gemini doesn't get. */
        val leftOut: Int get() = pagesInAll - toSend.size

        /**
         * The next page to look at before any may be sent: one after this page if there is one, or
         * else before it. Null once the user saw all but those they leave out.
         */
        val nextToSee: Int?
            get() {
                val left = pages.indices.filter { it !in skipped && it !in seen }
                return left.firstOrNull { it > at } ?: left.firstOrNull()
            }

        val canBeSent: Boolean get() = toSend.isNotEmpty() && nextToSee == null

        fun covering(page: Int, cover: PageCover) = changing(page) { it + cover }

        /** Without the last thing covered on that page. */
        fun uncovering(page: Int) = changing(page) { it.dropLast(1) }

        private fun changing(page: Int, change: (List<PageCover>) -> List<PageCover>) =
            copy(covers = covers.mapIndexed { i, on -> if (i == page) change(on) else on })

        fun showing(page: Int) =
            if (page in pages.indices) copy(at = page, seen = seen + page) else this

        /** What's covered on it stays, for when it's brought back. */
        fun skipping(page: Int, isSkipped: Boolean) =
            copy(skipped = if (isSkipped) skipped + page else skipped - page)

        fun keepingOnly(page: Int) = copy(skipped = pages.indices.toSet() - page)

        /**
         * With these [pages] of the document instead, whose places in it are [numbers]. What was
         * covered on one that's here already stays covered.
         */
        fun having(pages: List<ScanPage>, numbers: List<Int>) = copy(
            pages = pages,
            covers = numbers.map { covers.getOrNull(this.numbers.indexOf(it)).orEmpty() },
            // What the phone read off pictures was on the pages there were before.
            source = source.takeIf { isPdf },
            at = 0,
            seen = setOf(0),
            skipped = emptySet(),
            numbers = numbers
        )
    }

    /** A PDF with more pages than can be covered, or read from pictures, for the user to choose some. */
    data class Choosing(
        val pdf: ByteArray,
        /** What the chosen pages are for, with those chosen before if there were any. */
        val asked: Covering,
        /** By their place in the document, from 1 on. */
        val chosen: Set<Int> = emptySet(),
        /** The phone chose them, as they seem to say what's owed. */
        val isSuggested: Boolean = false,
        /** One of those chosen couldn't be opened. */
        val isUnreadable: Boolean = false
    ) : StatementImport {
        /** The phone reads a scan first, unless the user turned to Gemini already. */
        val isForPhone: Boolean
            get() = !asked.isPdf && asked.before == null && asked.problem == null

        /** There are pages chosen before, or what the phone read, to go back to. */
        val canGoBack: Boolean get() = asked.pages.isNotEmpty() || asked.before != null

        val canChooseMore: Boolean get() = chosen.size < MAX_SCAN_PAGES

        /** One more than may be isn't added. */
        fun choosing(number: Int, isChosen: Boolean): Choosing {
            if (isChosen && !canChooseMore) return this
            return copy(
                chosen = if (isChosen) chosen + number else chosen - number,
                isSuggested = false,
                isUnreadable = false
            )
        }
    }

    /** Gemini has the covered pages, and hasn't answered yet. */
    data object ReadingPictures : StatementImport

    /** The columns aren't known, so the user says which is which. */
    data class Columns(
        val table: StatementTable,
        val documentHash: String,
        /** What the user chose so far. */
        val columns: ColumnMap,
        val kind: StatementKind,
        val titles: List<String>,
        /** A few of the table's rows. */
        val samples: List<List<String>>,
        /** See [Review.hasMinusForOut]. */
        val hasMinusForOut: Boolean? = null,
        /** See [LoanReview.isEdited]. */
        val isEdited: Boolean = false
    ) : StatementImport {
        /** What the user said of the minus was about the column and kind they saw it in. */
        fun choosing(columns: ColumnMap, kind: StatementKind): Columns {
            fun ColumnMap.amounts() = filterValues { it == StatementColumn.Amount }.keys
            val isSame = kind == this.kind && columns.amounts() == this.columns.amounts()
            return copy(
                columns = columns,
                kind = kind,
                hasMinusForOut = hasMinusForOut.takeIf { isSame },
                isEdited = true
            )
        }
    }

    data class Review(
        val table: StatementTable,
        val documentHash: String,
        val parsed: ParsedStatement,
        val rows: List<MergedRow>,
        val accounts: List<Account>,
        /** One of [accounts], or a new one while its id is 0. */
        val account: Account,
        /** Which data [account] is of: after a restore the same id may be another's. */
        val dataVersion: Int,
        /** Columns the user pointed out, to remember once saved. */
        val columns: ColumnMap?,
        /** What the user said a card's minus means, or null while it's only worked out. */
        val hasMinusForOut: Boolean? = null,
        /** The day this very file was imported before. */
        val importedBefore: LocalDate?,
        /** The account's transactions [rows] were compared with. */
        val comparedWith: Set<Long> = emptySet(),
        /** Unsure rows the user wants, by their place in [rows]. */
        val added: Set<Int> = emptySet(),
        /** See [Failed.layout]; null unless most of the statement wasn't read. */
        val layout: String? = null,
        val isSaving: Boolean = false,
        /** [rows] are still of the account chosen before. */
        val isComparing: Boolean = false,
        /** See [LoanReview.isEdited]. */
        val isEdited: Boolean = false,
        /** What a bot's document says beside [parsed]. */
        val extras: StatementExtras? = null
    ) : StatementImport {
        /** Taking purchases for refunds would turn all of the amounts around. */
        val isAskingOfSigns: Boolean get() = parsed.signExample != null && hasMinusForOut == null
        val canSave: Boolean get() = !isSaving && !isComparing && !isAskingOfSigns
        val isNewAccount: Boolean get() = account.id == 0L

        /** What saving adds, each with its place in [rows]. */
        private val chosenPlaces: List<IndexedValue<MergedRow>>
            get() = rows.withIndex().filter { [index, row] ->
                row.state == RowState.New || (row.state == RowState.Unsure && index in added)
            }

        val chosen: List<MergedRow> get() = chosenPlaces.map { it.value }

        /** What else is said of each of [chosen], by its place among them. */
        internal val moreOfChosen: Map<Int, List<DocumentDetail>>
            get() = chosenPlaces.mapIndexedNotNull { place, [index, _] ->
                extras?.ofRows?.get(index)?.let { place to it }
            }.toMap()

        /** What was ticked was among the rows of the account chosen before. */
        fun addingTo(account: Account) =
            copy(account = account, added = emptySet(), isEdited = true)

        /** Only a new account is named here. */
        fun naming(name: String) =
            if (isNewAccount) copy(account = account.copy(name = name), isEdited = true) else this

        fun adding(index: Int, isAdded: Boolean) =
            copy(added = if (isAdded) added + index else added - index, isEdited = true)

        fun saying(hasMinusForOut: Boolean) = copy(hasMinusForOut = hasMinusForOut, isEdited = true)
    }

    /** Loans as a paper tells of them, or an empty one to fill in when it couldn't be read. */
    data class LoanReview(
        val table: StatementTable,
        val documentHash: String,
        val kind: LoanPaperKind,
        val loans: List<LoanDraft>,
        /** See [ReadLoans.total]. */
        val total: Long? = null,
        /** See [ReadLoans.missing]. */
        val missing: Int = 0,
        /** See [ReadLoans.hasOtherSchedule]. */
        val hasOtherSchedule: Boolean = false,
        /** See [ReadLoans.hasOtherBalances]. */
        val hasOtherBalances: Boolean = false,
        /** Describes a paper nothing was read from, without what it says. */
        val layout: String? = null,
        val isSaving: Boolean = false,
        /** The data the loans were matched with, as in any other the same ids are others'. */
        val dataVersion: Int = 0,
        /** The user corrected or filled in something, which reading it again would lose. */
        val isEdited: Boolean = false
    ) : StatementImport {
        /**
         * How far the balances are now from the paper's own [total], the ones left out as well.
         * Null when there's nothing to compare, or when they come to it though some are [missing].
         */
        val offBy: Long?
            get() = total?.takeIf { kind != LoanPaperKind.Terms }
                ?.let { all -> abs(all - loans.sumOf { typedToMinor(it.balance) ?: 0L }) }
                ?.takeIf { it != 0L || missing == 0 }

        fun choosing(kind: LoanPaperKind) =
            if (kind == this.kind) this else copy(kind = kind, isEdited = true)

        fun changing(index: Int, change: (LoanDraft) -> LoanDraft) = copy(
            loans = loans.mapIndexed { i, loan -> if (i == index) change(loan) else loan },
            isEdited = true
        )

        /** With an empty one, for what the paper says and wasn't read. */
        fun adding() = copy(
            loans =
                loans +
                    loans.last().let {
                        LoanDraft(kind = it.kind, currency = it.currency, day = it.day)
                    },
            isEdited = true
        )

        /** What saving adds and changes among [holdings], or null while something is missing. */
        fun updates(holdings: List<Holding>, today: LocalDate): List<LoanUpdate>? {
            val updates = loans.filter { it.isIncluded }
                .map { it.toUpdate(kind, holdings, today) ?: return null }
            val known = updates.map { it.holding.id }.filter { it != 0L }
            return updates.takeIf { it.isNotEmpty() && known.distinct().size == known.size }
        }
    }

    /** A payslip as it was read, or an empty one to fill in when it couldn't be. */
    data class PayslipReview(
        val table: StatementTable,
        val documentHash: String,
        val draft: PayslipDraft,
        /** What it prints itself, to check [draft] by. */
        val totals: PayTotals = PayTotals(),
        /** See [ReadPayslip.hasMore]. */
        val hasMore: Boolean = false,
        /** The one already kept that the user wants this in place of. */
        val replaces: Long? = null,
        /** The user says that it's another one of the same month. */
        val isAnother: Boolean = false,
        /** Describes a payslip nothing was read from, without what it says. */
        val layout: String? = null,
        val isSaving: Boolean = false,
        /** The data [replaces] was chosen in, as in any other the same id is another's. */
        val dataVersion: Int = 0,
        /** See [LoanReview.isEdited]. */
        val isEdited: Boolean = false,
        /** What a bot's document says beside [draft]. */
        val more: List<DocumentDetail> = emptyList()
    ) : StatementImport {
        fun changing(change: (PayslipDraft) -> PayslipDraft) =
            copy(draft = change(draft), isEdited = true)

        /** Null is to keep it beside the ones of the same month. */
        fun replacing(id: Long?): PayslipReview {
            val isSame = id == replaces && isAnother == (id == null)
            if (isSame) return this
            return copy(replaces = id, isAnother = id == null, isEdited = true)
        }

        /** What to save among those already [kept], or null while something isn't answered yet. */
        fun toSave(kept: List<PayslipWithDeposits>): PayslipToSave? {
            val payslip = draft.toPayslip() ?: return null
            val same = draft.sameAmong(kept).map { it.payslip.id }
            val replaced = replaces?.takeIf { it in same }
            return PayslipToSave(payslip, replaced)
                .takeIf { same.isEmpty() || isAnother || replaced != null }
        }
    }

    /** Something saved, which only a bot's document tells of. */
    data class SavingReview(
        val documentHash: String,
        val draft: SavingDraft,
        val isSaving: Boolean = false,
        /** The data [draft] was matched with, as in any other the same ids are others'. */
        val dataVersion: Int = 0,
        /** See [LoanReview.isEdited]. */
        val isEdited: Boolean = false
    ) : StatementImport {
        fun changing(change: (SavingDraft) -> SavingDraft) =
            copy(draft = change(draft), isEdited = true)
    }
}

/** [replaces] is the id of the one it's in place of. */
data class PayslipToSave(val payslip: PayslipWithDeposits, val replaces: Long?)

/** What a file was read into, to read it as something else when it was taken for the wrong kind. */
data class PaperSource(val table: StatementTable, val documentHash: String)

/** Whether Gemini may be asked to read the pages it's from, once they're covered. */
internal val StatementTable.canBeCovered: Boolean
    get() = isReadOnPhone || pdfPages > 0

/** The same when the pages turned out not to be there to cover, so they aren't offered again. */
internal fun StatementImport.withoutPages(): StatementImport {
    fun StatementTable.alone() = copy(pdfPages = 0)
    return when (this) {
        is StatementImport.Failed -> copy(source = source?.run { copy(table = table.alone()) })
        is StatementImport.Columns -> copy(table = table.alone())
        is StatementImport.Review -> copy(table = table.alone())
        is StatementImport.LoanReview -> copy(table = table.alone())
        is StatementImport.PayslipReview -> copy(table = table.alone())
        else -> this
    }
}

/** Null when there's nothing to read again, or it's too late to. */
internal val StatementImport.source: PaperSource?
    get() = when (this) {
        is StatementImport.Failed -> source
        is StatementImport.Columns -> PaperSource(table, documentHash)
        is StatementImport.Review -> PaperSource(table, documentHash).takeIf { !isSaving }
        is StatementImport.LoanReview -> PaperSource(table, documentHash).takeIf { !isSaving }
        is StatementImport.PayslipReview -> PaperSource(table, documentHash).takeIf { !isSaving }
        else -> null
    }?.takeUnless { it.table.isData }

/** It came as data, so it isn't a matter of how well a paper was read. */
internal val StatementImport.isData: Boolean
    get() = when (this) {
        is StatementImport.Review -> table.isData
        is StatementImport.LoanReview -> table.isData
        is StatementImport.PayslipReview -> table.isData
        is StatementImport.SavingReview -> true
        else -> false
    }

/** Nothing was read from it, not even words to tell how it's laid out. */
internal val StatementImport.isEmpty: Boolean
    get() = this is StatementImport.Failed ||
        (this is StatementImport.LoanReview && layout?.isEmpty() == true) ||
        (this is StatementImport.PayslipReview && layout?.isEmpty() == true)

/**
 * Whether what the phone read off a picture is worth showing. What's mostly unread, or only a form
 * to fill in, is better read by Gemini, if the user wants that.
 */
internal val StatementImport.isUnderstood: Boolean
    get() = when (this) {
        is StatementImport.Review -> !parsed.isMostlyUnread
        is StatementImport.LoanReview -> layout == null
        is StatementImport.PayslipReview -> layout == null
        is StatementImport.Columns -> true
        else -> false
    }

/**
 * The same for a PDF that's most likely a paper of [kind]. Asking which column is which is of use only
 * for a list of transactions, and not for a letter or a table of something else.
 */
internal fun StatementImport.isUnderstoodAs(kind: PaperKind): Boolean = isUnderstood &&
    (
        this !is StatementImport.Columns ||
            (kind == PaperKind.Statement && table.firstDatedRow() >= 0)
        )

/** Whether the user did something in it that reading the document again would lose. */
internal val StatementImport.isEdited: Boolean
    get() = when (this) {
        is StatementImport.Columns -> isEdited
        is StatementImport.Review -> isEdited
        is StatementImport.LoanReview -> isEdited
        is StatementImport.PayslipReview -> isEdited
        is StatementImport.SavingReview -> isEdited
        else -> false
    }

/**
 * What to show once the phone read these pages as [read], or as nothing: that, or these pages again
 * when it isn't worth showing, for Gemini to read or for the user to say what they are. What there is
 * of a PDF all the same, such as a form of the kind the user chose, is there to go back to, as of the
 * data at [dataVersion].
 */
internal fun StatementImport.Covering.orRead(
    read: StatementImport?,
    dataVersion: Int = this.dataVersion
): StatementImport {
    if (read?.isUnderstood == true) return read
    // After a problem with Gemini, it would say that nothing was sent.
    val asked = copy(isUnreadOnPhone = problem == null)
    if (!isPdf) return asked
    return asked.copy(
        before = read.takeUnless { it is StatementImport.Failed },
        dataVersion = dataVersion
    )
}

/**
 * These pages of a PDF for Gemini to read, as the phone read it into [source] and doesn't
 * understand it as a paper of [kind]. What there is of it all the same, [shown], such as a part of
 * the rows or a form to fill in, is there to go back to, as of the data at [dataVersion].
 */
internal fun StatementImport.Covering.ofUnknownPdf(
    shown: StatementImport,
    kind: PaperKind,
    source: PaperSource,
    dataVersion: Int
) = copy(
    kind = kind,
    source = source,
    isUnreadOnPhone = true,
    isPdf = true,
    before = shown.takeUnless { it is StatementImport.Failed },
    dataVersion = dataVersion
)

/**
 * What to show once Gemini read these pages as [read]. What isn't understood is typed in, as from
 * any other file, but not in place of what the phone did read and understand. When nothing was read
 * it's back to these pages, rather than covering them all again.
 */
internal fun StatementImport.Covering.orSent(read: StatementImport): StatementImport =
    read.takeIf { if (before == null || source != null) !it.isEmpty else it.isUnderstood }
        ?: afterProblem(AiError.Failed)

/** An empty form, for the user to fill in what couldn't be read. */
internal val StatementImport.isForm: Boolean
    get() = !isEdited && when (this) {
        is StatementImport.LoanReview -> layout != null
        is StatementImport.PayslipReview -> layout != null
        else -> false
    }

/**
 * These pages, or when there are too many to cover, the question of which. For a loan, those that
 * most [likely] say what's owed are chosen already.
 */
internal fun StatementImport.Covering.orChoosing(likely: List<Int> = emptyList()): StatementImport {
    if (pdf == null || pages.isNotEmpty()) return this
    val chosen = likely.take(MAX_SCAN_PAGES).toSet().takeIf { kind == PaperKind.Loan }.orEmpty()
    return StatementImport.Choosing(pdf, this, chosen, isSuggested = chosen.isNotEmpty())
}

/**
 * What was made [before] of the pages at [numbers], with what's covered on them by now, as it's kept
 * from when the user first chose them.
 */
internal fun StatementImport.Choosing.withCovers(
    before: StatementImport,
    numbers: List<Int>
): StatementImport =
    if (before is StatementImport.Covering) asked.having(before.pages, numbers) else before

/** The pages at [numbers], of which [draw] makes only those that aren't here. Null if it can't. */
internal inline fun StatementImport.Covering.pagesAt(
    numbers: List<Int>,
    draw: (missing: List<Int>) -> List<ScanPage>?
): List<ScanPage>? {
    val here = this.numbers.zip(pages).toMap()
    val missing = numbers.filter { it !in here }
    val drawn = if (missing.isEmpty()) emptyList() else draw(missing) ?: return null
    val all = here + missing.zip(drawn)
    return numbers.map { all[it] ?: return null }
}

/** To choose other pages than these, or null when they're all there are. */
internal fun StatementImport.Covering.choosingAgain(): StatementImport.Choosing? = pdf?.let {
    val kept = numbers.filterIndexed { page, _ -> page !in skipped }
    StatementImport.Choosing(it, asked = this, chosen = kept.toSet())
}

internal fun StatementImport.Covering.afterProblem(problem: AiError) =
    copy(problem = problem, isUnreadOnPhone = false)

/**
 * These pages for Gemini to read instead of [shown], which the phone read off them when the data
 * was at [dataVersion]. They're most likely a paper of [likely], which goes before how [shown] had
 * to be shown when it wasn't understood. Null when [shown] is of another document, or can't be left now.
 */
internal fun StatementImport.Covering.insteadOf(
    shown: StatementImport,
    dataVersion: Int,
    likely: PaperKind = shown.paperKind
): StatementImport.Covering? {
    val source = shown.source?.takeIf { it.documentHash == documentHash } ?: return null
    if (shown is StatementImport.Review && shown.isComparing) return null
    // There's nothing to go back to when it couldn't be read, but it may be another kind.
    val isFailed = shown is StatementImport.Failed
    val isUnread = isFailed || (shown is StatementImport.Columns && !shown.isEdited)
    return copy(
        kind = if (isUnread) likely else shown.paperKind,
        problem = null,
        isUnreadOnPhone = isFailed,
        source = source.takeIf { isFailed },
        before = shown.takeUnless { isFailed },
        dataVersion = dataVersion
    )
}

/** What the paper is being read as. */
internal val StatementImport.paperKind: PaperKind
    get() = when (this) {
        is StatementImport.LoanReview -> PaperKind.Loan
        is StatementImport.PayslipReview -> PaperKind.Payslip
        is StatementImport.Covering -> kind
        is StatementImport.Choosing -> asked.kind
        else -> PaperKind.Statement
    }

internal val StatementImport.isBeingSaved: Boolean
    get() = when (this) {
        is StatementImport.Review -> isSaving
        is StatementImport.LoanReview -> isSaving
        is StatementImport.PayslipReview -> isSaving
        is StatementImport.SavingReview -> isSaving
        else -> false
    }

/** What a card's minus means when [ParsedStatement.signExample] is a purchase, or money back. */
internal fun ParsedStatement.minusForOutIf(isPurchase: Boolean): Boolean {
    val isReadAsPurchase = signExample != null && signExample.amount < 0
    return if (isPurchase == isReadAsPurchase) hasMinusForOut else !hasMinusForOut
}

/** With all that was money out as money in, where a bot had a card's signs the other way. */
internal fun ParsedStatement.turnedAround(): ParsedStatement {
    fun StatementRow.turned() = copy(amount = -amount, originalAmount = originalAmount?.let { -it })
    return copy(
        rows = rows.map { it.turned() },
        // Its totals went by the signs it had.
        sums = SumCheck.None,
        hasMinusForOut = !hasMinusForOut,
        signExample = signExample?.turned()
    )
}

internal fun newAccount(parsed: ParsedStatement) = Account(
    kind = parsed.kind,
    name = parsed.institution.orEmpty(),
    lastDigits = parsed.lastDigits,
    currency = parsed.rows.groupingBy { it.currency }.eachCount().maxBy { it.value }.key
)

/**
 * The account to add to out of the ones there are now. When the chosen one was deleted meanwhile,
 * it's the one the statement surely belongs to, or a new one under the name it had.
 */
internal fun StatementImport.Review.accountAmong(accounts: List<Account>): Account {
    if (isNewAccount) return account
    return accounts.firstOrNull { it.id == account.id }
        ?: accountFor(parsed, accounts)
        ?: newAccount(parsed).copy(name = account.name)
}

/** For [accounts] that have nothing to do with the ones there were, so what was chosen doesn't count. */
internal fun StatementImport.Review.withAccountAmong(accounts: List<Account>) = copy(
    account = accountFor(parsed, accounts) ?: newAccount(parsed),
    added = emptySet()
)

/**
 * The review compared again with what the data holds now, where [stored] are the transactions of
 * [account]. What the user ticked stays, unless it's no longer in doubt.
 */
internal fun StatementImport.Review.comparedAgain(
    accounts: List<Account>,
    account: Account,
    statements: List<Statement>,
    stored: List<Txn>
): StatementImport.Review {
    val rows = mergeStatement(parsed.rows, stored.map { it.toKnown() })
    return copy(
        rows = rows,
        accounts = accounts,
        account = account,
        importedBefore = statements.filter { it.documentHash == documentHash }
            .maxOfOrNull { it.importedOn },
        comparedWith = stored.mapTo(mutableSetOf()) { it.id },
        added = added.filterTo(mutableSetOf()) { rows[it].state == RowState.Unsure },
        isComparing = false
    )
}

internal fun Txn.toKnown() = KnownRow(
    id = id,
    day = day,
    amount = amount,
    currency = currency,
    description = description,
    chargeDay = chargeDay,
    reference = reference,
    installment = installment
)

internal fun MergedRow.toTxn() = Txn(
    accountId = 0,
    statementId = 0,
    day = row.day,
    chargeDay = row.chargeDay,
    amount = row.amount,
    currency = row.currency,
    originalAmount = row.originalAmount,
    originalCurrency = row.originalCurrency,
    description = row.description,
    details = row.details,
    reference = row.reference,
    installment = row.installment?.number,
    installments = row.installment?.of,
    balance = row.balance
)

/** As stored in [StatementLayout.columns]: `0:Date,2:Description`. */
internal fun ColumnMap.toText(): String =
    entries.sortedBy { it.key }.joinToString(",") { [index, column] -> "$index:${column.name}" }

/** Columns this version doesn't know are left out. */
internal fun columnsFromText(text: String): ColumnMap = text.split(",").mapNotNull { part ->
    val index = part.substringBefore(":").toIntOrNull() ?: return@mapNotNull null
    val name = part.substringAfter(":", "")
    StatementColumn.entries.firstOrNull { it.name == name }?.let { index to it }
}.toMap()
