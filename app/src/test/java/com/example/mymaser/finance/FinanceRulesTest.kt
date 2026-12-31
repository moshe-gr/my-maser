package com.example.mymaser.finance

import com.example.mymaser.SOURCE_ROOTS
import com.example.mymaser.appSources
import com.example.mymaser.finance.data.Account
import com.example.mymaser.finance.data.FinanceSnapshot
import com.example.mymaser.finance.data.Statement
import com.example.mymaser.finance.data.Txn
import com.example.mymaser.finance.domain.Category
import com.example.mymaser.finance.domain.CategoryFlow
import com.example.mymaser.finance.domain.PasswordProblem
import com.example.mymaser.finance.domain.PeriodKind
import com.example.mymaser.finance.domain.SearchableTxn
import com.example.mymaser.finance.domain.SortedTxn
import com.example.mymaser.finance.domain.TxnFilter
import com.example.mymaser.finance.domain.TxnOrder
import com.example.mymaser.finance.domain.TxnPeriod
import com.example.mymaser.finance.domain.accountFor
import com.example.mymaser.finance.domain.checkBackupPassword
import com.example.mymaser.finance.domain.filterTxns
import com.example.mymaser.finance.domain.shouldSuggestBackup
import com.example.mymaser.finance.domain.summarize
import com.example.mymaser.finance.statement.ParsedStatement
import com.example.mymaser.finance.statement.StatementColumn
import com.example.mymaser.finance.statement.StatementKind
import com.example.mymaser.finance.statement.SumCheck
import com.example.mymaser.inApp
import java.io.File
import java.lang.reflect.ParameterizedType
import java.time.LocalDate
import java.time.YearMonth
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val DAY = LocalDate.of(2026, 12, 1)

private fun account(id: Long, digits: String? = null, kind: StatementKind = StatementKind.Bank) =
    Account(id, kind, "Account $id", digits, "ILS")

private fun statement(
    id: Long,
    accountId: Long,
    lastDay: LocalDate,
    closing: Long? = null,
    currency: String? = "ILS".takeIf { closing != null }
) = Statement(
    id = id,
    accountId = accountId,
    firstDay = lastDay.minusDays(30),
    lastDay = lastDay,
    closingBalance = closing,
    closingCurrency = currency,
    documentHash = "",
    importedOn = lastDay
)

private fun txn(id: Long, amount: Long, description: String, day: LocalDate = DAY) =
    Txn(id, 1, 1, day, amount = amount, currency = "ILS", description = description)

class FinanceRulesTest {

    @Test
    fun `Finances locks again after a minute away, not before`() {
        val lock = FinanceLock()
        assertFalse(lock.isUnlocked)
        lock.unlock()
        lock.onLeave(now = 1_000)
        lock.onReturn(now = 1_000 + RELOCK_AFTER_MS - 1)
        assertTrue(lock.isUnlocked)
        lock.onLeave(now = 100_000)
        lock.onReturn(now = 100_000 + RELOCK_AFTER_MS)
        assertFalse(lock.isUnlocked)
        lock.onReturn(now = 900_000)
        assertFalse(lock.isUnlocked)
    }

    @Test
    fun `an account stands where its latest statement left it`() {
        val summaries = summarize(
            listOf(account(1), account(2)),
            listOf(statement(1, 1, DAY, 500), statement(2, 1, DAY.minusMonths(1), 900)),
            listOf(txn(1, -100, "Shop"))
        )
        assertEquals(listOf(500L, null), summaries.map { it.balance })
        assertEquals(listOf(DAY, null), summaries.map { it.asOf })
        assertEquals(listOf(1, 0), summaries.map { it.txns })
    }

    @Test
    fun `of two statements ending on one day the later import counts`() {
        val statements = listOf(statement(2, 1, DAY, 700), statement(1, 1, DAY, 500))
        assertEquals(700L, summarize(listOf(account(1)), statements, emptyList())[0].balance)
        // The latest prints no balance, and an older one's isn't where it stands.
        val without = statements + statement(3, 1, DAY.plusDays(1))
        val summary = summarize(listOf(account(1)), without, emptyList())[0]
        assertEquals(null to DAY.plusDays(1), summary.balance to summary.asOf)
    }

    @Test
    fun `a balance in another currency isn't shown as the account's`() {
        val dollars = statement(2, 1, DAY, 900, "USD")
        val alone = summarize(listOf(account(1)), listOf(dollars), emptyList())[0]
        assertEquals(null to DAY, alone.balance to alone.asOf)
        val shekels = statement(1, 1, DAY.minusDays(9), 500)
        val both = summarize(listOf(account(1)), listOf(shekels, dollars), emptyList())[0]
        assertEquals(500L to DAY.minusDays(9), both.balance to both.asOf)
    }

    @Test
    fun `shared spreadsheets go to Finances under any type that covers them`() {
        val csv = "text/csv"
        assertTrue(isForFinances(csv) { error("Not asked") })
        listOf("*/*", "application/*", null).forEach {
            assertTrue(isForFinances(it) { listOf("application/pdf", csv) })
            assertFalse(isForFinances(it) { listOf("application/pdf", null) })
        }
        assertFalse(isForFinances("application/pdf") { listOf(csv) })
    }

    @Test
    fun `a statement goes to an account by itself only when it's surely the same`() {
        val parsed =
            ParsedStatement(StatementKind.Bank, emptyList(), SumCheck.None, lastDigits = "1234")
        val accounts = listOf(account(1, "1234", StatementKind.Card), account(2, "1234"))
        assertEquals(2L, accountFor(parsed, accounts)?.id)
        assertNull(accountFor(parsed, accounts + account(3, "1234")))
        assertNull(accountFor(parsed.copy(lastDigits = null), listOf(account(1))))
    }

    @Test
    fun `a backup is suggested only for data no backup has`() {
        val statements = listOf(statement(1, 1, DAY))
        assertFalse(shouldSuggestBackup(emptyList(), null, null, DAY))
        assertTrue(shouldSuggestBackup(statements, null, null, DAY))
        assertFalse(shouldSuggestBackup(statements, null, DAY, DAY.plusDays(29)))
        assertTrue(shouldSuggestBackup(statements, null, DAY, DAY.plusDays(30)))
        val later = DAY.plusDays(1)
        assertFalse(shouldSuggestBackup(statements, null, later, DAY.plusDays(90)))
        // A note was written since.
        assertTrue(shouldSuggestBackup(statements, later, later, DAY.plusDays(90)))
        assertFalse(shouldSuggestBackup(statements, DAY, later, DAY.plusDays(90)))
    }

    @Test
    fun `transactions are found by words, amount and direction, by day`() {
        val txns = listOf(
            txn(1, -4_050, "Electric Company", DAY.plusDays(1)),
            txn(2, 900_000, "Salary"),
            txn(3, -4_000, "Shop").copy(note = "A Gift")
        ).map { SearchableTxn(SortedTxn(it, StatementKind.Bank, null)) }

        fun ids(filter: TxnFilter) =
            filterTxns(txns, filter, DAY).flatMap { it.txns }.map { it.txn.id }
        assertEquals(listOf(1L), ids(TxnFilter(text = "electric  comp")))
        assertEquals(listOf(1L, 3L), ids(TxnFilter(text = "40")))
        assertEquals(listOf(1L), ids(TxnFilter(text = "40.5")))
        assertEquals(listOf(3L), ids(TxnFilter(text = "gift")))
        assertEquals(listOf(2L), ids(TxnFilter(text = "9,000.00")))
        assertEquals(listOf(2L), ids(TxnFilter(flows = setOf(CategoryFlow.In))))
        assertTrue(ids(TxnFilter(accounts = setOf(2))).isEmpty())
        assertEquals(
            listOf(DAY.plusDays(1), DAY),
            filterTxns(txns, TxnFilter(), DAY).map { it.day }
        )
    }

    @Test
    fun `filters narrow down together, each by any of what's chosen in it`() {
        fun sorted(id: Long, amount: Long, category: Category?, day: LocalDate = DAY) =
            SortedTxn(txn(id, amount, "Name", day), StatementKind.Bank, category)
        val paid = sorted(1, -30_000, Category.CardPayment).copy(counted = 0)
        val parts = sorted(2, -10_000, Category.HomeGoods).let {
            it.copy(txn = it.txn.copy(installment = 2, installments = 3))
        }
        val txns = listOf(
            sorted(3, 900_000, Category.Salary, DAY.plusDays(1)),
            paid,
            parts,
            sorted(4, -50_000, null),
            sorted(5, -20_000, Category.OtherTransfer, DAY.minusYears(1))
        ).map(::SearchableTxn)

        fun ids(filter: TxnFilter) =
            filterTxns(txns, filter, DAY).flatMap { it.txns }.map { it.txn.id }
        assertEquals(listOf(2L, 4L), ids(TxnFilter(flows = setOf(CategoryFlow.Out))))
        // What another line stands for is in no total, whatever it's for.
        assertEquals(listOf(1L), ids(TxnFilter(flows = setOf(CategoryFlow.Neither))))
        assertEquals(
            listOf(4L, 5L),
            ids(TxnFilter(categories = setOf(null, Category.OtherTransfer)))
        )
        assertEquals(listOf(1L, 4L, 5L), ids(TxnFilter(atLeast = 20_000, atMost = 50_000)))
        assertEquals(listOf(2L), ids(TxnFilter(isInstallments = true)))
        assertEquals(
            listOf(4L),
            ids(TxnFilter(flows = setOf(CategoryFlow.Out), atLeast = 20_000, text = "name"))
        )
        assertEquals(listOf(3L, 4L, 1L, 5L, 2L), ids(TxnFilter(order = TxnOrder.Largest)))
        assertEquals(listOf(5L, 4L, 2L, 1L, 3L), ids(TxnFilter(order = TxnOrder.Oldest)))
        val none = TxnFilter(text = "no", order = TxnOrder.Largest)
        assertTrue(filterTxns(txns, none, DAY).isEmpty())
    }

    @Test
    fun `a period goes by the day it's asked on`() {
        val today = LocalDate.of(2027, 1, 15)

        fun holds(period: TxnPeriod, vararg days: String) =
            days.map { period.holds(LocalDate.parse(it), today) }
        val days = arrayOf("2025-12-31", "2026-12-31", "2027-01-01", "2027-01-31", "2027-02-01")

        fun of(kind: PeriodKind) = holds(TxnPeriod(kind), *days)
        assertEquals(listOf(true, true, true, true, true), of(PeriodKind.All))
        assertEquals(listOf(false, false, true, true, false), of(PeriodKind.ThisMonth))
        assertEquals(listOf(false, true, false, false, false), of(PeriodKind.LastMonth))
        assertEquals(listOf(false, false, true, true, true), of(PeriodKind.ThisYear))
        assertEquals(listOf(false, true, false, false, false), of(PeriodKind.LastYear))
        assertEquals(listOf(false, false, false, false, true), of(PeriodKind.NextMonth))
        assertEquals(listOf(false, false, false, false, false), of(PeriodKind.NextYear))
        assertEquals(
            listOf(false, true, false, false, false),
            holds(TxnPeriod(PeriodKind.Year, year = 2026), *days)
        )
        assertEquals(
            listOf(true, false, false, false, false),
            holds(TxnPeriod(YearMonth.of(2025, 12)), *days)
        )
        val open = TxnPeriod(PeriodKind.Days, from = LocalDate.of(2027, 1, 1))
        assertEquals(listOf(false, false, true, true, true), holds(open, *days))
        assertEquals(
            listOf(false, false, true, true, false),
            holds(open.copy(until = LocalDate.of(2027, 1, 31)), *days)
        )
    }

    @Test
    fun `a backup password is long and typed the same twice`() {
        assertEquals(PasswordProblem.TooShort, checkBackupPassword("short", "short"))
        assertEquals(PasswordProblem.Different, checkBackupPassword("long enough", "long enougH"))
        assertNull(checkBackupPassword("long enough", "long enough"))
    }

    @Test
    fun `columns survive being stored, without ones a later version made up`() {
        val columns = mapOf(3 to StatementColumn.Date, 0 to StatementColumn.Amount)
        assertEquals("0:Amount,3:Date", columns.toText())
        assertEquals(columns, columnsFromText(columns.toText() + ",5:Unheard,x"))
    }

    @Test
    fun `a backup holds every table`() {
        val schemas = File("schemas/com.example.mymaser.finance.data.FinanceDb")
        val latest = schemas.listFiles().orEmpty().maxBy { it.nameWithoutExtension.toInt() }
        val entities = JSONObject(latest.readText()).getJSONObject("database")
            .getJSONArray("entities")
        val tables = List(entities.length()) { entities.getJSONObject(it).getString("tableName") }
        val held = FinanceSnapshot::class.java.declaredFields
            .mapNotNull { it.genericType as? ParameterizedType }
            .map { (it.actualTypeArguments.single() as Class<*>).simpleName }
        assertEquals(tables.sorted(), held.sorted())
    }

    @Test
    fun `only the covered pages can go from Finances to Gemini`() {
        val inside = appSources().filter { file ->
            listOf("finance", "gui/finance").any { file.inApp().startsWith(it) }
        }
        assertTrue(inside.size > 20)
        // Import and chat send what they're given, so whoever names their ViewModels may send too.
        val senders = Regex(
            "Gemini\\w+\\(|\\w+Client\\b|DocumentImporter|com\\.google\\.firebase|" +
                "gui\\.viewmodels|ImportViewModel|ChatViewModel"
        )
        val sending = inside.filter { senders.containsMatchIn(it.readText()) }
        assertEquals(listOf("StatementImporter.kt"), sending.map { it.name })
        val importer = sending.single().readText()

        fun String.lines(of: String) =
            lines().map { it.trim() }.filter { Regex(of).containsMatchIn(it) }
        assertEquals(
            listOf(
                "private val pictureReader by lazy { GeminiTableReader(app) }",
                "pictureReader.read(pictures, asked.kind.content, ::isAiOn)"
            ),
            importer.lines(of = "\\bpictureReader\\b|GeminiTableReader\\(")
        )
        // Those pictures are made of the covered pages, while AI is on.
        assertTrue(
            Regex(
                "readCovered\\(asked, ::isAiOn, ScanPage::covered\\) \\{ pictures ->\\s+" +
                    "Log\\.i\\(.*\\)\\s+" +
                    // The user is told, in the same breath.
                    "queue\\.reading\\?\\.change \\{ it\\.sending\\(SentToGemini" +
                    "\\.CoveredPages\\) \\}\\s+" +
                    "pictureReader\\.read\\(pictures, asked\\.kind\\.content, " +
                    "::isAiOn\\)\\s+\\}"
            ).containsMatchIn(importer)
        )
        assertEquals(1, importer.lines(of = "\\bpictures ->|val pictures\\b").size)
        assertEquals(
            listOf("private suspend fun isAiOn(): Boolean = app.aiEnabledFlow().first()"),
            importer.lines(of = "fun isAiOn")
        )
        // What's sent is made in one place, out of what covering gave, and never of the page itself.
        val making = inside.filter { "AiInput" in it.readText() }
        assertEquals(listOf("SendPages.kt"), making.map { it.name })
        val source = making.single().readText()
        assertEquals(1, source.lines(of = "\\bcover\\(page, covers, ").size)
        assertEquals(
            listOf("send(pictures.filterNotNull().map { AiInput.File(it, \"image/jpeg\") })"),
            Regex("\\bsend\\(.*\\}\\)").findAll(source).map { it.value }.toList()
        )
        assertEquals(1, Regex("AiInput\\.File\\(").findAll(source).count())
        listOf(importer, source).forEach {
            assertFalse(it.contains("\\.picture\\b".toRegex()))
        }
    }

    @Test
    fun `nothing that talks to Gemini, Gmail or notifications can reach finance data`() {
        // Finances with its screens, and what holds the whole app together. Any other file, in a
        // new package too, is held to this.
        val mayReach = listOf("finance", "gui/finance", "gui/screens/MainScreen.kt")
        mayReach.forEach { path ->
            assertTrue(path, SOURCE_ROOTS.any { File(it, path).exists() })
        }
        val outside = appSources().filter { file ->
            val place = file.inApp()
            place.parentFile != null && mayReach.none { place.startsWith(it) }
        }
        // What matters most is named, as a list that missed them would pass.
        val needed =
            listOf("ai", "gmail", "gui/viewmodels", "history", "mailbox", "reminders", "settings")
        needed.forEach { folder ->
            assertTrue(folder, outside.any { it.inApp().startsWith(folder) })
        }
        assertTrue(outside.size > 20)
        // The guard needs only to tell what a statement looks like.
        val allowed = "com.example.mymaser.finance.statement.looksLikeStatement"
        outside.forEach { file ->
            val reached = Regex("com\\.example\\.mymaser\\.(?:gui\\.)?finance[\\w.]*")
                .findAll(file.readText()).map { it.value }.filter { it != allowed }.toList()
            assertEquals(file.path, emptyList<String>(), reached)
        }
    }
}
