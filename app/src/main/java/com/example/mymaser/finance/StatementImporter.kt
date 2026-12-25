package com.example.mymaser.finance

import android.app.Application
import android.util.Log
import com.example.mymaser.ai.AiError
import com.example.mymaser.ai.AiInput
import com.example.mymaser.ai.AiResult
import com.example.mymaser.ai.GeminiTableReader
import com.example.mymaser.ai.MAX_FILE_BYTES
import com.example.mymaser.ai.PdfBoxUnlocker
import com.example.mymaser.finance.data.Account
import com.example.mymaser.finance.data.FinanceStore
import com.example.mymaser.finance.data.SavedStatement
import com.example.mymaser.finance.data.Statement
import com.example.mymaser.finance.data.StatementLayout
import com.example.mymaser.finance.domain.accountFor
import com.example.mymaser.finance.scan.MAX_SCAN_PAGES
import com.example.mymaser.finance.scan.PageCover
import com.example.mymaser.finance.scan.covered
import com.example.mymaser.finance.scan.scanPages
import com.example.mymaser.finance.statement.ColumnMap
import com.example.mymaser.finance.statement.StatementKind
import com.example.mymaser.finance.statement.StatementRead
import com.example.mymaser.finance.statement.StatementTable
import com.example.mymaser.finance.statement.chooseColumns
import com.example.mymaser.finance.statement.describeLayout
import com.example.mymaser.finance.statement.firstDatedRow
import com.example.mymaser.finance.statement.headerIn
import com.example.mymaser.finance.statement.isMostlyUnread
import com.example.mymaser.finance.statement.layoutKey
import com.example.mymaser.finance.statement.parseStatement
import com.example.mymaser.finance.statement.readStatementFile
import com.example.mymaser.finance.statement.titles
import com.example.mymaser.settings.aiEnabledFlow
import com.example.mymaser.settings.displayCurrencyFlow
import com.example.mymaser.settings.pdfPasswords
import java.security.MessageDigest
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

private const val TAG = "MyMaserFinance"
private const val SAMPLES = 3

/** How saving a statement went. */
sealed interface ImportSaved {
    /** [saved] is what was added, to undo it. */
    data class Done(val saved: SavedStatement) : ImportSaved

    /** The account isn't as the review saw it. Nothing was saved; it's compared again. */
    data object Changed : ImportSaved

    data object Failed : ImportSaved
}

/**
 * Takes files through to the database, one after the other: reading, asking about columns when they
 * aren't known, and a review. [runChange] runs what must not stop halfway.
 */
class StatementImporter internal constructor(
    private val app: Application,
    private val store: FinanceStore,
    scope: CoroutineScope,
    private val runChange: (suspend () -> Unit) -> Unit
) {
    private val unlocker by lazy { PdfBoxUnlocker(app) }
    private val pictureReader by lazy { GeminiTableReader(app) }
    private val queue = StatementQueue(scope, ::read)

    val state: StateFlow<StatementImport> = queue.state

    private val _openImport = MutableStateFlow(false)

    /** Whether a statement came that the import screen should open for. */
    val openImport: StateFlow<Boolean> = _openImport.asStateFlow()

    internal val isSaving: Boolean get() = review?.isSaving == true

    private val review get() = state.value as? StatementImport.Review

    fun opened() {
        _openImport.value = false
    }

    /** What's on screen stays there; more files wait their turn after it. */
    internal fun add(loads: List<suspend () -> StatementFile?>) {
        if (loads.isEmpty()) return
        _openImport.value = true
        queue.add(loads)
    }

    /** Leaves this statement, and goes on to the next one if there is one. */
    fun skip() {
        // Saving goes on to the next by itself.
        if (!isSaving) queue.next()
    }

    internal fun clear() = queue.clear()

    private suspend fun read(file: StatementFile): StatementImport {
        val passwords = app.pdfPasswords()
        val [read, hash] = withContext(Dispatchers.Default) {
            val digest = MessageDigest.getInstance("SHA-256")
            file.parts.forEach(digest::update)
            readStatementFile(file.bytes, unlocker, passwords) to
                digest.digest().joinToString("") { "%02x".format(it) }
        }
        return when (read) {
            is StatementRead.Table -> understand(read.table, hash)

            is StatementRead.Failed -> if (read.reason == StatementRead.Reason.Picture) {
                askToCover(file, hash)
            } else {
                StatementImport.Failed(read.reason)
            }
        }
    }

    private suspend fun askToCover(file: StatementFile, documentHash: String): StatementImport {
        val pages = withContext(Dispatchers.Default) { scanPages(file.parts) }
        return when {
            pages.isNullOrEmpty() -> StatementImport.Failed(StatementRead.Reason.Picture)

            pages.size > MAX_SCAN_PAGES ->
                StatementImport.Failed(StatementRead.Reason.TooManyPages)

            else -> StatementImport.Covering(pages, documentHash)
        }
    }

    fun cover(page: Int, cover: PageCover) = queue.update {
        if (it is StatementImport.Covering) it.covering(page, cover) else it
    }

    fun uncover(page: Int) = queue.update {
        if (it is StatementImport.Covering) it.uncovering(page) else it
    }

    /**
     * Sends the covered pages to Gemini, once, after the user said so. Nothing else in Finances is
     * ever sent.
     */
    fun sendPages() {
        val asked = state.value as? StatementImport.Covering ?: return
        queue.runOnce(
            meanwhile = StatementImport.ReadingPictures,
            ask = { askGemini(asked) },
            then = { reply ->
                when (reply) {
                    is AiResult.Error -> asked.copy(problem = reply.reason)

                    is AiResult.Success -> {
                        val table = StatementTable(reply.value, isFromPictures = true)
                        if (table.hasCells) {
                            understand(table, asked.documentHash)
                        } else {
                            asked.copy(problem = AiError.Failed)
                        }
                    }
                }
            }
        )
    }

    private suspend fun askGemini(asked: StatementImport.Covering): AiResult<List<List<String>>> {
        // It may have been turned off since.
        if (!app.aiEnabledFlow().first()) return AiResult.Error(AiError.Disabled)
        val pictures = withContext(Dispatchers.Default) {
            asked.pages.zip(asked.covers) { page, covers ->
                ensureActive()
                page.covered(covers, limit = MAX_FILE_BYTES / asked.pages.size)
                    ?.let { AiInput.File(it, "image/jpeg") }
            }
        }
        // Without one of the pages the rest wouldn't add up.
        if (null in pictures) return AiResult.Error(AiError.Failed)
        Log.i(TAG, "Sending ${pictures.size} covered pages")
        return pictureReader.read(pictures.filterNotNull())
    }

    /** Goes on with a statement that was read into [table]. */
    private suspend fun understand(table: StatementTable, hash: String): StatementImport {
        // Finding them goes over the whole table.
        val key = withContext(Dispatchers.Default) { table.titles()?.let(::layoutKey) }
        val known = key?.let { store.ask { dao -> dao.layout(it) } }
        val currency = app.displayCurrencyFlow().first()
        val [columns, kind, isAsking] = withContext(Dispatchers.Default) {
            chooseColumns(
                table,
                LocalDate.now(),
                currency,
                known?.columns?.let(::columnsFromText),
                known?.kind,
                checkActive = { ensureActive() }
            )
        }
        return if (isAsking) {
            askForColumns(table, hash, columns, kind ?: StatementKind.Bank)
        } else {
            review(table, hash, columns, kind)
        }
    }

    private suspend fun askForColumns(
        table: StatementTable,
        documentHash: String,
        columns: ColumnMap?,
        kind: StatementKind,
        hasMinusForOut: Boolean? = null
    ): StatementImport = withContext(Dispatchers.Default) {
        val titles = table.titles().orEmpty()
        StatementImport.Columns(
            table = table,
            documentHash = documentHash,
            columns = columns ?: headerIn(titles).orEmpty(),
            kind = kind,
            titles = titles,
            samples = table.rows.drop(maxOf(table.firstDatedRow(), 0)).take(SAMPLES),
            hasMinusForOut = hasMinusForOut
        )
    }

    /** What the user chose so far, kept here so turning the phone doesn't lose it. */
    fun chooseColumns(columns: ColumnMap, kind: StatementKind) = queue.update {
        if (it is StatementImport.Columns) it.choosing(columns, kind) else it
    }

    /** The user said which column is which. */
    fun useColumns() {
        val asked = state.value as? StatementImport.Columns ?: return
        queue.run {
            review(
                asked.table,
                asked.documentHash,
                asked.columns,
                asked.kind,
                asked.hasMinusForOut
            )
        }
    }

    /** The user says something was read from the wrong column. */
    fun fixColumns() {
        val shown = review?.takeIf { !it.isSaving && !it.isComparing } ?: return
        queue.run {
            askForColumns(
                shown.table,
                shown.documentHash,
                shown.columns,
                shown.parsed.kind,
                shown.hasMinusForOut
            )
        }
    }

    private suspend fun review(
        table: StatementTable,
        documentHash: String,
        columns: ColumnMap?,
        kind: StatementKind?,
        hasMinusForOut: Boolean? = null
    ): StatementImport {
        val currency = app.displayCurrencyFlow().first()
        val parsed = withContext(Dispatchers.Default) {
            parseStatement(table, LocalDate.now(), currency, kind, columns, hasMinusForOut)
        }
        if (parsed == null || parsed.rows.isEmpty()) {
            Log.i(TAG, "No transactions in ${table.rows.size} rows")
            val layout = withContext(Dispatchers.Default) { table.describeLayout() }
            return StatementImport.Failed(StatementRead.Reason.Unknown, layout)
        }
        Log.i(TAG, "Read ${parsed.rows.size} transactions, ${parsed.unread.size} unread")
        val accounts = store.ask { it.accounts() }
        val layout = if (parsed.isMostlyUnread) {
            withContext(Dispatchers.Default) { table.describeLayout() }
        } else {
            null
        }
        return compare(
            StatementImport.Review(
                table = table,
                documentHash = documentHash,
                parsed = parsed,
                rows = emptyList(),
                accounts = accounts,
                account = accountFor(parsed, accounts) ?: newAccount(parsed),
                columns = columns,
                hasMinusForOut = hasMinusForOut,
                importedBefore = null,
                layout = layout
            )
        )
    }

    /** [shown] beside what the data holds now. A new account's name may be typed meanwhile. */
    private suspend fun compare(shown: StatementImport.Review): StatementImport.Review {
        val accounts = store.ask { it.accounts() }
        val account = shown.accountAmong(accounts)
        val statements = store.ask { it.statements() }
        val stored = if (account.id == 0L) emptyList() else store.ask { it.txnsOf(account.id) }
        val compared = withContext(Dispatchers.Default) {
            shown.comparedAgain(accounts, account, statements, stored)
        }
        val name = review?.takeIf { it.isNewAccount }?.account?.name
        if (!compared.isNewAccount || name == null) return compared
        return compared.copy(account = compared.account.copy(name = name))
    }

    private fun compareAgain(
        shown: StatementImport.Review,
        change: suspend (StatementImport.Review) -> StatementImport.Review = { it }
    ) = queue.run(meanwhile = shown.copy(isComparing = true)) { compare(change(shown)) }

    /**
     * After something was undone or deleted, which may have been what the review compared with. Work
     * still going on starts over rather than give way, as it may hold what the user just answered.
     */
    internal fun refresh() {
        if (!queue.startOver()) review?.takeIf { !it.isSaving }?.let(::compareAgain)
    }

    /**
     * After all of the data was replaced. Its accounts are others now, even under the same ids, so
     * the one to add to is found again.
     */
    internal fun dataReplaced() {
        suspend fun inNewData(shown: StatementImport.Review) =
            shown.withAccountAmong(store.ask { it.accounts() })
        val isGoingOn = queue.startOver {
            if (it is StatementImport.Review) compare(inNewData(it)) else it
        }
        if (!isGoingOn) review?.takeIf { !it.isSaving }?.let { compareAgain(it, ::inNewData) }
    }

    /** The user says whether a card's minus means a purchase, rather than money back. */
    fun setSigns(hasMinusForOut: Boolean) {
        val shown = review?.takeIf { !it.isSaving && !it.isComparing } ?: return
        if (hasMinusForOut == shown.parsed.hasMinusForOut) {
            updateReview { it.copy(hasMinusForOut = hasMinusForOut) }
            return
        }
        compareAgain(shown) {
            val currency = app.displayCurrencyFlow().first()
            val parsed = withContext(Dispatchers.Default) {
                parseStatement(
                    it.table,
                    LocalDate.now(),
                    currency,
                    it.parsed.kind,
                    it.columns,
                    hasMinusForOut
                )
            }
            // The rows are others now, so what was ticked among them isn't.
            if (parsed == null) {
                it
            } else {
                it.copy(parsed = parsed, hasMinusForOut = hasMinusForOut, added = emptySet())
            }
        }
    }

    /** Null is a new account. */
    fun chooseAccount(account: Account?) {
        // Those shown may be of data that was just replaced.
        val shown = review?.takeIf { !it.isSaving && !it.isComparing } ?: return
        compareAgain(
            shown.copy(account = account ?: newAccount(shown.parsed), added = emptySet())
        )
    }

    fun nameAccount(name: String) = updateReview {
        if (it.isNewAccount) it.copy(account = it.account.copy(name = name)) else it
    }

    fun setAdded(index: Int, isAdded: Boolean) = updateReview {
        when {
            it.isComparing -> it
            isAdded -> it.copy(added = it.added + index)
            else -> it.copy(added = it.added - index)
        }
    }

    private fun updateReview(change: (StatementImport.Review) -> StatementImport.Review) =
        queue.update { if (it is StatementImport.Review && !it.isSaving) change(it) else it }

    /** Saves the statement under [accountName] if its account is new, and goes on to the next. */
    fun save(accountName: String, onSaved: (ImportSaved) -> Unit) {
        val shown = review?.takeIf { it.canSave } ?: return
        val saving = shown.copy(isSaving = true)
        queue.update { saving }
        val rows = shown.parsed.rows
        val statement = Statement(
            accountId = shown.account.id,
            firstDay = rows.minOf { it.day },
            lastDay = rows.maxOf { it.day },
            closingBalance = shown.parsed.closing,
            closingCurrency = shown.parsed.balanceCurrency,
            documentHash = shown.documentHash,
            importedOn = LocalDate.now()
        )
        val layout = shown.columns?.let { columns ->
            shown.parsed.layout?.let { StatementLayout(it, shown.parsed.kind, columns.toText()) }
        }
        runChange {
            val result = store.save { dao ->
                dao.saveStatement(
                    account = shown.account.copy(name = accountName),
                    statement = statement,
                    txns = shown.chosen.map { it.toTxn() },
                    layout = layout,
                    comparedWith = shown.comparedWith,
                    dataVersion = store::dataVersion
                )?.let(ImportSaved::Done) ?: ImportSaved.Changed
            } ?: ImportSaved.Failed
            // Everything may have been deleted meanwhile, with the import.
            if (state.value === saving) {
                when (result) {
                    is ImportSaved.Done -> queue.next()
                    ImportSaved.Changed -> compareAgain(shown)
                    ImportSaved.Failed -> queue.update { shown }
                }
            }
            onSaved(result)
        }
    }
}
