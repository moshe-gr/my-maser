package com.example.mymaser.finance

import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteFullException
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.room3.withWriteTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.mymaser.ai.reading.readFiles
import com.example.mymaser.core.SealedKey
import com.example.mymaser.finance.data.Account
import com.example.mymaser.finance.data.BackupRead
import com.example.mymaser.finance.data.BalancePoint
import com.example.mymaser.finance.data.Budget
import com.example.mymaser.finance.data.DecidedTxns
import com.example.mymaser.finance.data.DepositKind
import com.example.mymaser.finance.data.DocumentDetail
import com.example.mymaser.finance.data.FinanceAccess
import com.example.mymaser.finance.data.FinanceDao
import com.example.mymaser.finance.data.FinanceDb
import com.example.mymaser.finance.data.FinanceStore
import com.example.mymaser.finance.data.FundLink
import com.example.mymaser.finance.data.Goal
import com.example.mymaser.finance.data.Holding
import com.example.mymaser.finance.data.HoldingKind
import com.example.mymaser.finance.data.LoanDetails
import com.example.mymaser.finance.data.LoanPayment
import com.example.mymaser.finance.data.LoanPlan
import com.example.mymaser.finance.data.LoanTerms
import com.example.mymaser.finance.data.LoanUpdate
import com.example.mymaser.finance.data.PayDeposit
import com.example.mymaser.finance.data.Payslip
import com.example.mymaser.finance.data.SavedBatch
import com.example.mymaser.finance.data.ShopRule
import com.example.mymaser.finance.data.Statement
import com.example.mymaser.finance.data.StatementLayout
import com.example.mymaser.finance.data.Txn
import com.example.mymaser.finance.statement.StatementKind
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.security.KeyStore
import java.text.Normalizer
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

private const val PASSWORD = "סיסמה ארוכה 12"
private const val SECRET = "Invented Grocer"

/** Not the app's own, which these tests would delete. */
private const val KEY_ALIAS = "finance_key_test"
private val DAY = LocalDate.of(2026, 12, 1)

@RunWith(AndroidJUnit4::class)
class FinanceStoreTest {

    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val directory = File(context.noBackupFilesDir, "test")
    private var store = FinanceStore(context, directory, KEY_ALIAS)

    private val db: FinanceDb get() = (store.access.value as FinanceAccess.Ready).db
    private val dao: FinanceDao get() = db.dao()

    private val statement = Statement(
        accountId = 0,
        firstDay = DAY,
        lastDay = DAY,
        closingBalance = 5_000,
        closingCurrency = "ILS",
        documentHash = "hash",
        importedOn = DAY
    )

    private fun txns(count: Int) = List(count) {
        Txn(
            accountId = 0,
            statementId = 0,
            day = DAY,
            amount = -1_050L - it,
            currency = "ILS",
            description = SECRET
        )
    }

    private suspend fun fill(count: Int = 3) = dao.saveStatement(
        Account(kind = StatementKind.Bank, name = "Bank", lastDigits = "1234", currency = "ILS"),
        statement,
        txns(count),
        StatementLayout("key", StatementKind.Bank, "0:Date"),
        comparedWith = emptySet(),
        chosenIn = store.dataVersion,
        more = listOf(DocumentDetail(field = "creditLimit", value = "5000")),
        moreOfTxns = mapOf(1 to listOf(DocumentDetail(field = "city", value = SECRET))),
        dataVersion = store::dataVersion
    )!!.also {
        val id = dao.txns().first().id
        dao.chooseCategory(id, "Bills", ruleKey = null)
        dao.chooseCategory(dao.txns().last().id, "Groceries", "-invented grocer")
        dao.decideMaser(mapOf(id to 7), setOf(dao.txns().last().id), mapOf("+work" to "Work"))
        dao.saveBudgets(listOf(Budget("Groceries", 200_000, "ILS")))
        dao.saveGoals(listOf(Goal(name = "Goal", target = 5_000, currency = "USD", byDay = DAY)))
        dao.addHolding(
            Holding(kind = HoldingKind.Mortgage, name = "Track", currency = "ILS"),
            BalancePoint(holdingId = 0, day = DAY, amount = 90_000_000),
            LoanTerms(holdingId = 0, payment = 450_000, yearlyRate = 4_250)
        )
        dao.saveLoans(
            listOf(update(dao.holdings().last(), 90_000_000)),
            store.dataVersion,
            store::dataVersion
        )
        dao.savePayslip(
            Payslip(employer = "Work", month = DAY, currency = "ILS", gross = 900, net = 700),
            listOf(PayDeposit(0, 0, DepositKind.Pension, "Fund", 54, 58, 74)),
            replaces = null,
            store.dataVersion,
            listOf(DocumentDetail(field = "jobPercent", value = "100")),
            store::dataVersion
        )
        dao.saveFundLinks(listOf(FundLink(DepositKind.Pension, "fund", "work", "", "ILS", null)))
    }

    /** A loan's paper with a schedule of two payments. */
    private fun update(holding: Holding, balance: Long) = LoanUpdate(
        holding.copy(lastDigits = "1234"),
        BalancePoint(holdingId = 0, day = DAY, amount = balance),
        plan = LoanPlan(0, balance, isCalculated = false, isLinked = true),
        payments = List(2) {
            LoanPayment(0, DAY.plusMonths(it.toLong()), balance / 2, 0, balance / 2 * (1 - it))
        },
        details = LoanDetails(0, borrowed = 100_000_000, isLinked = true),
        history = listOf(BalancePoint(0, DAY.minusYears(1), balance + 1)),
        more = listOf(
            DocumentDetail(field = "arrears", value = "$balance"),
            DocumentDetail(section = "extra", field = "label", value = "Purpose")
        )
    )

    private suspend fun read(bytes: ByteArray, password: String = PASSWORD) =
        store.readBackup(ByteArrayInputStream(bytes), password)

    /** Lets go of the file as the app closing does, and opens it again as a new start of it would. */
    private suspend fun reopen() {
        (store.access.value as? FinanceAccess.Ready)?.db?.close()
        store = FinanceStore(context, directory, KEY_ALIAS)
        store.open()
    }

    @Before
    fun setUp() = runBlocking {
        directory.deleteRecursively()
        directory.mkdirs()
        store.deleteAll()
    }

    @After
    fun tearDown() {
        (store.access.value as? FinanceAccess.Ready)?.db?.close()
        directory.deleteRecursively()
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(KEY_ALIAS)
    }

    @Test
    fun dataSurvivesARestartAndIsUnreadableInItsFiles() = runBlocking {
        fill()
        val before = dao.snapshot()
        val files = directory.listFiles().orEmpty()
        assertTrue(files.any { it.name == "finance.db" })
        files.forEach { file ->
            val content = String(file.readBytes(), Charsets.ISO_8859_1)
            assertFalse(file.name, SECRET in content)
            assertFalse(file.name, "SQLite format 3" in content)
        }
        reopen()
        assertEquals(before, dao.snapshot())
    }

    @Test
    fun whatIsTypedInIsCorrectedAndDeletedWithWhatBelongsToIt() = runBlocking {
        fill()
        val goal = dao.goals().single()
        dao.addToGoal(goal.id, 700)
        dao.saveGoals(listOf(goal.copy(name = "Renamed", saved = 900)))
        dao.addToGoal(goal.id, 100)
        assertEquals(listOf(goal.copy(name = "Renamed", saved = 1_000)), dao.goals())
        dao.saveBudgets(listOf(Budget("Groceries", 100_000, "ILS")))
        assertEquals(100_000L, dao.budgets().single().amount)

        val loan = dao.holdings().single()
        dao.deleteBalance(loan.id, DAY.minusYears(1))
        dao.saveBalances(
            listOf(BalancePoint(loan.id, DAY, 80), BalancePoint(loan.id, DAY.plusDays(1), 70))
        )
        assertEquals(listOf(80L, 70L), dao.balances().map { it.amount })
        dao.deleteBalance(loan.id, DAY)
        assertEquals(listOf(70L), dao.balances().map { it.amount })
        // The last one stays, or the loan would be on no page.
        dao.deleteBalance(loan.id, DAY.plusDays(1))
        assertEquals(listOf(70L), dao.balances().map { it.amount })
        dao.changeHolding(loan.id, "Other", LoanTerms(loan.id, 5, 0), details = null)
        assertEquals(
            "Other" to 5L,
            dao.holdings().single().name to dao.loanTerms().single().payment
        )
        // The user cleared what was lent.
        assertTrue(dao.loanDetails().isEmpty())
        val details = LoanDetails(loan.id, borrowed = 900, lastDay = DAY)
        dao.changeHolding(loan.id, "Other", terms = null, details = details)
        assertTrue(dao.loanTerms().isEmpty())
        assertEquals(listOf(details), dao.loanDetails())
        dao.changeHolding(loan.id, "Other", LoanTerms(loan.id, 5, 0), details = null)
        dao.deleteHolding(loan.id)
        assertTrue(dao.balances().isEmpty() && dao.loanTerms().isEmpty())
        assertTrue(dao.loanDetails().isEmpty())
        // One deleted meanwhile isn't brought back by its balance.
        assertThrows(SQLiteException::class.java) {
            runBlocking { dao.saveBalances(listOf(BalancePoint(loan.id, DAY, 80))) }
        }
        assertEquals(3, dao.txns().size)
    }

    /** Told apart from nothing to change, or the user wouldn't hear that it's not saved. */
    @Test
    fun aChangeWithNoRoomLeftIsRefusedAndMayBeSavedLater() = runBlocking {
        fill()
        val before = dao.snapshot()
        val long = Goal(name = "Long".repeat(100_000), target = 5_000, currency = "ILS")
        limitPages(1)
        assertNull(store.save { it.saveGoals(listOf(long)) })
        val refused = store.saveChange(store.dataVersion) {
            it.saveGoals(listOf(long))
            true
        }
        assertNull(refused)
        assertEquals(before, dao.snapshot())
        limitPages(1_000_000)
        assertEquals(Unit, store.save { it.saveGoals(listOf(long)) })
        assertEquals(before.goals.size + 1, dao.goals().size)
    }

    @Test
    fun aChangeIsNotMadeToOtherDataOrToWhatIsGone() = runBlocking {
        fill()
        val txn = dao.txns().first()
        val version = store.dataVersion
        assertEquals(true, store.saveChange(version) { it.note(txn.id, "Before") })
        // The backup has another transaction of the same id.
        val backup = dao.snapshot()
        assertTrue(store.restore(backup))
        assertEquals(false, store.saveChange(version) { it.note(txn.id, "After") })
        assertEquals(backup, dao.snapshot())

        val gone = BalancePoint(holdingId = 999, day = DAY, amount = 80)
        val refused = store.saveChange(store.dataVersion) {
            it.note(txn.id, "Half")
            it.saveBalances(listOf(gone))
            true
        }
        assertEquals(false, refused)
        assertEquals(backup, dao.snapshot())
    }

    private suspend fun FinanceDao.note(id: Long, note: String): Boolean {
        setNote(id, note)
        return true
    }

    /** As a full phone does; never less than what's there already. */
    private suspend fun limitPages(count: Int) = db.withWriteTransaction {
        usePrepared("PRAGMA max_page_count = $count") { assertTrue(it.step()) }
    }

    @Test
    fun aRuleKeepsBothThingsTaughtAboutAName() = runBlocking {
        fill()
        val [first, second] = dao.txns().map { it.id }
        assertEquals(listOf("Bills", null, null), dao.txns().map { it.category })
        assertEquals(listOf(7, null, null), dao.txns().map { it.maserEntry })
        assertEquals(listOf(false, false, true), dao.txns().map { it.isNotMaser })
        dao.decideMaser(mapOf(second to 8), setOf(first), mapOf("-invented grocer" to "Name"))
        assertEquals(listOf(null, 8, null), dao.txns().map { it.maserEntry })
        val expected = ShopRule("-invented grocer", "Groceries", "Name")
        assertEquals(expected, dao.rule("-invented grocer"))
        dao.chooseCategory(second, "Home", "-invented grocer")
        assertEquals(expected.copy(category = "Home"), dao.rule("-invented grocer"))
        // One transaction's own category teaches nothing, and gives way to a new rule.
        dao.chooseCategory(second, "Bills", null)
        assertEquals(expected.copy(category = "Home"), dao.rule("-invented grocer"))
        dao.chooseCategory(second, "Home", "-invented grocer")
        assertEquals(listOf("Bills", null, null), dao.txns().map { it.category })
        // The same name written otherwise, which one rule goes for from now on.
        dao.chooseCategory(second, "Home", "-invented grocer י", listOf("-invented grocer"))
        assertEquals(expected.copy(category = null), dao.rule("-invented grocer"))
        assertEquals("Home", dao.rule("-invented grocer י")?.category)
        dao.forgetCategory("-invented grocer י")
        assertEquals(null, dao.rule("-invented grocer י")?.category)
        val decided = DecidedTxns(dao.txns().map { it.id }.toSet(), store.dataVersion)
        // Of data that was replaced since.
        assertFalse(dao.undecideMaser(decided, emptySet()) { decided.dataVersion + 1 })
        assertTrue(dao.txns().any { it.maserEntry != null })
        // One whose entry was kept stays linked to it, unlike what isn't for maser.
        assertTrue(dao.undecideMaser(decided, setOf(8), store::dataVersion))
        assertEquals(listOf(null, 8, null), dao.txns().map { it.maserEntry })
        assertTrue(dao.txns().none { it.isNotMaser })
        assertTrue(dao.undecideMaser(decided, emptySet(), store::dataVersion))
        assertTrue(dao.txns().all { it.maserEntry == null && !it.isNotMaser })
        val names = mapOf("-invented grocer" to "Late name")
        val added = mapOf(first to 9)
        assertFalse(dao.decideMaser(decided, added, names) { decided.dataVersion + 1 })
        assertTrue(dao.txns().all { it.maserEntry == null && !it.isNotMaser })
        assertEquals("Name", dao.rule("-invented grocer")?.maserName)
        assertTrue(dao.decideMaser(decided, added, names, store::dataVersion))
        assertEquals(listOf(9, null, null), dao.txns().map { it.maserEntry })
        assertEquals(listOf(false, true, true), dao.txns().map { it.isNotMaser })
    }

    @Test
    fun aLostKeyDeletesNothing() = runBlocking {
        fill()
        val key = File(directory, "finance.key")
        val file = File(directory, "finance.db")
        val saved = key.readBytes()
        (store.access.value as FinanceAccess.Ready).db.close()
        val size = file.length()

        key.delete()
        reopen()
        assertEquals(FinanceAccess.Unreadable, store.access.value)
        key.writeBytes(ByteArray(saved.size))
        reopen()
        assertEquals(FinanceAccess.Unreadable, store.access.value)
        assertEquals(size, file.length())

        key.writeBytes(saved)
        reopen()
        assertEquals(3, dao.txns().size)
    }

    @Test
    fun nothingIsLockedWithAKeyThatWasNotKept() = runBlocking {
        store.deleteAll()
        (store.access.value as FinanceAccess.Ready).db.close()
        directory.deleteRecursively()
        // A full folder in the key's place, which the finished key can't replace.
        val inTheWay = File(directory, "finance.key").apply { mkdirs() }
        File(inTheWay, "file").writeText("in the way")
        assertThrows(IOException::class.java) { SealedKey(inTheWay, KEY_ALIAS).create() }

        directory.deleteRecursively()
        directory.mkdirs()
        reopen()
        fill()
        reopen()
        assertEquals(3, dao.txns().size)
    }

    @Test
    fun anotherAppFailingToGiveOrTakeAFileIsNoCrash() = runBlocking {
        var asked = 0
        val broken = object : ContentProvider() {
            override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
                asked++
                throw IllegalStateException("broken")
            }

            override fun onCreate() = true

            override fun getType(uri: Uri): String = "application/pdf"

            override fun query(
                uri: Uri,
                projection: Array<String>?,
                selection: String?,
                selectionArgs: Array<String>?,
                sortOrder: String?
            ): Cursor? = null

            override fun insert(uri: Uri, values: ContentValues?): Uri? = null

            override fun delete(uri: Uri, where: String?, args: Array<String>?) = 0

            override fun update(
                uri: Uri,
                values: ContentValues?,
                where: String?,
                args: Array<String>?
            ) = 0
        }
        broken.attachInfo(context, ProviderInfo().apply { authority = "broken" })
        val withBroken = object : ContextWrapper(context) {
            override fun getApplicationContext() = this

            override fun getContentResolver() = ContentResolver.wrap(broken)
        }
        val file = Uri.parse("content://broken/file")
        (store.access.value as FinanceAccess.Ready).db.close()
        store = FinanceStore(withBroken, directory, KEY_ALIAS)
        store.open()

        assertFalse(store.export(file, PASSWORD))
        assertEquals(BackupRead.Failed, store.readBackup(file, PASSWORD))
        assertNull(readStatement(withBroken, file))
        assertEquals(1, readFiles(withBroken, listOf(file)).skipped)
        assertEquals(4, asked)
    }

    @Test
    fun aDamagedFileIsKept() = runBlocking {
        fill()
        (store.access.value as FinanceAccess.Ready).db.close()
        val file = File(directory, "finance.db")
        val damaged = ByteArray(file.length().toInt()) { 7 }
        file.writeBytes(damaged)
        reopen()
        assertEquals(FinanceAccess.Unreadable, store.access.value)
        assertTrue(damaged.contentEquals(file.readBytes()))
    }

    /** As on a full phone, where Room can't make its lock file. Nobody is told to delete the data. */
    @Test
    fun aFileThatCannotBeLockedIsNotTakenForDamaged() = runBlocking {
        fill()
        val before = dao.snapshot()
        val copy = File(directory, "copy.db")
        store.writeBackup(before, copy, PASSWORD)
        val inTheWay = listOf("finance.db.lck", "restore.db.lck").map { File(directory, it) }
        inTheWay.forEach {
            it.delete()
            assertTrue(it.mkdir())
        }
        assertEquals(BackupRead.Failed, read(copy.readBytes()))
        reopen()
        assertEquals(FinanceAccess.Unavailable, store.access.value)
        inTheWay.forEach { it.delete() }
        store.open()
        assertEquals(before, dao.snapshot())
    }

    @Test
    fun aBackupRestoresEverythingAndNeedsItsPassword() = runBlocking {
        fill()
        val before = dao.snapshot()
        val copy = File(directory, "copy.db")
        store.writeBackup(before, copy, PASSWORD)
        val bytes = copy.readBytes()
        assertFalse(SECRET in String(bytes, Charsets.ISO_8859_1))
        assertFalse(File(directory, "copy.db-wal").exists())

        assertEquals(BackupRead.Refused, read(bytes, "another password"))
        assertEquals(BackupRead.Refused, read(ByteArray(0)))
        assertEquals(BackupRead.Refused, read("not a backup".toByteArray()))
        val cut = read(bytes.copyOf(bytes.size / 2))
        assertTrue("$cut", cut !is BackupRead.Read)
        assertEquals(before, dao.snapshot())

        store.deleteAll()
        assertTrue(dao.txns().isEmpty())
        val read = read(bytes) as BackupRead.Read
        assertTrue(store.restore(read.snapshot))
        assertEquals(before, dao.snapshot())
        assertFalse(File(directory, "restore.db").exists())
    }

    @Test
    fun aRestoreRemovesWhatWasAddedSince() = runBlocking {
        fill()
        val before = dao.snapshot()
        dao.saveBudgets(listOf(Budget("Bills", 50_000, "ILS")))
        dao.saveGoals(listOf(Goal(name = "Later", target = 9_000, currency = "ILS")))
        dao.addHolding(
            Holding(kind = HoldingKind.Loan, name = "Later", currency = "ILS"),
            BalancePoint(holdingId = 0, day = DAY, amount = 7_000),
            LoanTerms(holdingId = 0, payment = 500, yearlyRate = 0)
        )
        assertTrue(store.restore(before))
        assertEquals(before, dao.snapshot())
    }

    @Test
    fun aBackupIsTestedWithSomethingInEveryTable() = runBlocking {
        fill()
        val full = dao.snapshot()
        listOf(
            full.accounts, full.statements, full.txns, full.layouts, full.rules, full.budgets,
            full.goals, full.holdings, full.balances, full.loanTerms, full.loanPlans,
            full.loanPayments, full.payslips, full.payDeposits, full.loanDetails,
            full.documentDetails, full.fundLinks
        ).forEach { assertTrue(it.isNotEmpty()) }
    }

    @Test
    fun aBackupThatDoesNotFitChangesNothing() = runBlocking {
        fill()
        val before = dao.snapshot()
        assertFalse(store.restore(before.copy(statements = emptyList())))
        assertEquals(before, dao.snapshot())
    }

    @Test
    fun aChangeThatWaitsIsStillSavedAfterARestoreThatFailed() = runBlocking {
        fill()
        val before = dao.snapshot()
        val version = store.dataVersion
        val id = before.txns.first().id
        assertFalse(store.restore(before.copy(statements = emptyList())))
        assertEquals(version, store.dataVersion)
        assertEquals(true, store.saveChange(version) { it.note(id, "First") })

        // Fails only once it's all written, as on a full phone: a goal is missed at the commit.
        db.useWriterConnection {
            it.executeSQL(
                "CREATE TABLE Late (goal INTEGER REFERENCES Goal(id) DEFERRABLE INITIALLY DEFERRED)"
            )
            it.executeSQL("INSERT INTO Late SELECT id FROM Goal")
        }
        assertFalse(store.restore(before.copy(goals = emptyList())))
        assertEquals(version, store.dataVersion)
        // SQLite leaves the transaction open after this failure, unlike when it's full.
        store.readFailed(db, SQLiteFullException())
        store.open()
        assertEquals("First", dao.txns().first().note)
        assertEquals(true, store.saveChange(version) { it.note(id, "Second") })
        assertEquals("Second", dao.txns().first().note)
    }

    @Test
    fun aDayThatCannotBeNotedIsNoCrash() = runBlocking {
        val full = object : DataStore<Preferences> {
            override val data: Flow<Preferences> = emptyFlow()

            override suspend fun updateData(
                transform: suspend (Preferences) -> Preferences
            ): Preferences = throw IOException("full")
        }
        full.noteDays { it.clear() }
    }

    @Test
    fun aBackupReplacesDataWhoseKeyIsLost() = runBlocking {
        fill()
        val before = dao.snapshot()
        File(directory, "finance.key").delete()
        reopen()
        assertTrue(store.restore(before))
        assertEquals(before, dao.snapshot())
        reopen()
        assertEquals(before, dao.snapshot())
    }

    @Test
    fun aFailedRestoreLeavesUnreadableDataAsItWas() = runBlocking {
        fill()
        val before = dao.snapshot()
        val key = File(directory, "finance.key")
        val saved = key.readBytes()
        (store.access.value as FinanceAccess.Ready).db.close()
        key.writeBytes(ByteArray(saved.size))
        val file = File(directory, "finance.db").readBytes()
        reopen()
        val version = store.dataVersion
        assertFalse(store.restore(before.copy(statements = emptyList())))
        assertEquals(version, store.dataVersion)
        assertEquals(FinanceAccess.Unreadable, store.access.value)
        assertTrue(file.contentEquals(File(directory, "finance.db").readBytes()))

        // An update that can read it again finds it all.
        key.writeBytes(saved)
        reopen()
        assertEquals(before, dao.snapshot())
    }

    @Test
    fun damageInTheMiddleIsFoundOnReadingAndKept() = runBlocking {
        // So many that the middle is far from where the tables begin, which grows with each new one.
        fill(count = 6_000)
        val before = dao.snapshot()
        (store.access.value as FinanceAccess.Ready).db.close()
        val file = File(directory, "finance.db")
        RandomAccessFile(file, "rw").use {
            // The first pages, which opening it reads, are whole. The rest are of transactions.
            val quarter = (it.length() / 4).toInt()
            it.seek(it.length() / 2)
            it.write(ByteArray(quarter) { 7 })
        }
        reopen()
        val db = (store.access.value as FinanceAccess.Ready).db
        try {
            db.dao().txns()
            error("Damaged data was read")
        } catch (e: SQLiteException) {
            store.readFailed(db, e)
        }
        assertEquals(FinanceAccess.Unreadable, store.access.value)
        assertTrue(file.exists())
        assertTrue(store.restore(before))
        assertEquals(before, dao.snapshot())
    }

    @Test
    fun whatAStoppedBackupLeftIsRemoved() = runBlocking {
        fill()
        (store.access.value as FinanceAccess.Ready).db.close()
        val left = listOf("export.db", "restore.db").map { File(directory, it) }
        left.forEach { it.writeText("left") }
        store = FinanceStore(context, directory, KEY_ALIAS)
        store.open()
        assertTrue(left.none { it.exists() })
        assertEquals(3, dao.txns().size)
    }

    @Test
    fun aBackupWithAnUnknownKindIsUnsupported() = runBlocking {
        fill()
        val copy = File(directory, "copy.db")
        store.writeBackup(dao.snapshot(), copy, PASSWORD)
        val password = Normalizer.normalize(PASSWORD, Normalizer.Form.NFC).encodeToByteArray()
        FinanceDb.open(context, copy, password, isSingleFile = true).apply {
            useWriterConnection { it.executeSQL("UPDATE Account SET kind = 'Wallet'") }
            close()
        }
        assertEquals(BackupRead.Unsupported, read(copy.readBytes()))
    }

    @Test
    fun aStatementComparedWithOldDataIsNotSaved() = runBlocking {
        val saved = fill()
        val account = dao.accounts().single()
        val compared = dao.txnIdsOf(account.id).toSet()

        suspend fun save(
            account: Account,
            comparedWith: Set<Long>,
            chosenIn: Int = store.dataVersion
        ) = dao.saveStatement(
            account,
            statement,
            txns(1),
            null,
            comparedWith,
            chosenIn,
            dataVersion = store::dataVersion
        )
        assertNull(save(account, emptySet()))
        // Chosen in other data, where the same ids were others'.
        assertNull(save(account, compared, store.dataVersion - 1))
        assertEquals(3, dao.txns().size)
        assertEquals(1, save(account, compared)?.txns)

        // An undo at the same time takes back only its own statement.
        val now = dao.txnIdsOf(account.id).toSet()
        val undoing = async(Dispatchers.IO) { dao.undo(saved, store::dataVersion) }
        val added = async(Dispatchers.IO) { save(account, now) }
        undoing.await()
        val kept = 1 + if (added.await() == null) 0 else 1
        assertEquals(listOf(account), dao.accounts())
        assertEquals(kept, dao.statements().size)
        assertEquals(kept, dao.txns().size)
        assertNull(save(account, now))
    }

    @Test
    fun undoRemovesTheStatementAndItsNewAccount() = runBlocking {
        assertTrue(dao.undo(fill(), store::dataVersion))
        assertTrue(dao.txns().isEmpty() && dao.accounts().isEmpty())
        assertEquals(1, dao.layouts().size)
    }

    @Test
    fun undoingLoansRemovesTheNewAndGivesTheOthersBackWhatTheyHad() = runBlocking {
        fill()
        val before = dao.snapshot()
        val known = before.holdings.single()
        val new = Holding(kind = HoldingKind.Loan, name = "New", currency = "ILS")
        // Nothing in it is as it was, or it wouldn't show that it's given back.
        val details = LoanDetails(0, 90_000_000, DAY.plusYears(9), DAY.plusYears(1))
        val saved = dao.saveLoans(
            listOf(
                update(known, 80_000_000).copy(terms = LoanTerms(0, 7, 7), details = details),
                update(new, 5_000)
            ),
            store.dataVersion,
            store::dataVersion
        )!!
        assertEquals(2, saved.count)
        // Each has its earlier balance first, and the known one keeps what it had for that day.
        assertEquals(
            listOf(90_000_001L, 80_000_000L, 5_001L, 5_000L),
            dao.balances().map { it.amount }
        )
        assertEquals(4, dao.loanPayments().size)
        assertEquals(
            // What was linked once stays so.
            details.copy(holdingId = known.id, isLinked = true),
            dao.loanDetails().single { it.holdingId == known.id }
        )
        assertTrue(dao.undoLoans(saved, store::dataVersion))
        assertEquals(before, dao.snapshot())
        // One that was deleted meanwhile stops all of them.
        dao.deleteHolding(known.id)
        val without = dao.snapshot()
        val both = listOf(update(new, 5_000), update(known, 70_000_000))
        assertNull(dao.saveLoans(both, store.dataVersion, store::dataVersion))
        assertEquals(without, dao.snapshot())
    }

    @Test
    fun aPaperKeepsWhatItDoesNotSayOfALoan() = runBlocking {
        fill()
        val known = dao.holdings().single()
        val changes = DAY.plusYears(2)
        val later = update(known, 80_000_000).copy(details = LoanDetails(0, nextRateDay = changes))
        dao.saveLoans(listOf(later), store.dataVersion, store::dataVersion)
        assertEquals(
            listOf(LoanDetails(known.id, 100_000_000, null, changes, isLinked = true)),
            dao.loanDetails()
        )
    }

    @Test
    fun whatElseADocumentSaysGoesWithWhatItIsOf() = runBlocking {
        val saved = fill()

        fun values(details: List<DocumentDetail>) = details.map { it.value }
        val txn = dao.txns()[1]
        assertEquals(listOf(SECRET), values(dao.observeMoreOfTxn(txn.id).first()))
        assertEquals(listOf("5000"), values(dao.observeMoreOfAccount(txn.accountId).first()))
        val loan = dao.holdings().single()
        val other = DocumentDetail(field = "rateType", value = "prime")
        val purpose = DocumentDetail(section = "extra", field = "label", value = "New")
        val later = update(loan, 80_000_000).copy(more = listOf(other, purpose))
        dao.saveLoans(listOf(later), store.dataVersion, store::dataVersion)
        // A field that isn't said again stays, and a list is as it was said last.
        assertEquals(listOf("90000000", "prime", "New"), values(dao.moreOfHolding(loan.id)))
        dao.deleteHolding(loan.id)
        dao.deletePayslip(dao.payslips().single().id)
        assertEquals(listOf("5000", SECRET), values(dao.documentDetails()))
        assertTrue(dao.undo(saved, store::dataVersion))
        assertTrue(dao.documentDetails().isEmpty())
    }

    @Test
    fun earlierBalancesAndOldDetailsGiveWay() = runBlocking {
        fill()
        val loan = dao.holdings().single()
        val yearBefore = DAY.minusYears(1)
        val before = dao.balances().single { it.day == yearBefore }
        val twoYearsBefore = BalancePoint(0, DAY.minusYears(2), 7)
        val later = update(loan, 80_000_000)
            .copy(more = emptyList(), said = setOf("arrears", "schedule"))
        dao.saveLoans(
            listOf(later.copy(history = later.history + twoYearsBefore)),
            store.dataVersion,
            store::dataVersion
        )
        // The day that had one keeps it, and the other is new.
        assertEquals(
            listOf(7L, before.amount, 80_000_000L),
            dao.balances().sortedBy { it.day }.map { it.amount }
        )
        assertEquals(listOf("extra"), dao.moreOfHolding(loan.id).map { it.section })
    }

    @Test
    fun loansMatchedWithOtherDataAreNotSaved() = runBlocking {
        fill()
        val before = dao.snapshot()
        val matched = listOf(update(before.holdings.single(), 5_000))
        assertNull(dao.saveLoans(matched, store.dataVersion - 1, store::dataVersion))
        assertEquals(before, dao.snapshot())
    }

    @Test
    fun removingAScheduleLeavesTheLoan() = runBlocking {
        fill()
        val before = dao.snapshot()
        dao.deleteLoanPlan(before.holdings.single().id)
        assertTrue(dao.loanPayments().isEmpty())
        assertEquals(before.balances to before.loanTerms, dao.balances() to dao.loanTerms())
    }

    @Test
    fun undoingAPayslipGivesBackTheOneItReplaced() = runBlocking {
        fill()
        val before = dao.snapshot()
        val old = before.payslips.single()

        suspend fun save(replaces: Long?, chosenIn: Int = store.dataVersion) = dao.savePayslip(
            old.copy(id = 0, net = 650),
            listOf(PayDeposit(0, 0, DepositKind.StudyFund, "", 1, 2, 0)),
            replaces,
            chosenIn,
            dataVersion = store::dataVersion
        )

        // Chosen in other data, where the same id was another's.
        assertNull(save(old.id, store.dataVersion - 1))
        assertEquals(before, dao.snapshot())
        val saved = save(old.id)!!
        assertEquals(650L, dao.payslips().single().net)
        assertEquals(DepositKind.StudyFund, dao.payDeposits().single().kind)
        // The user corrects what the app goes by, and not what else the payslip says.
        assertEquals(listOf("100"), dao.moreOfPayslip(saved.id).map { it.value })
        assertTrue(dao.undoPayslip(saved, store::dataVersion))
        assertEquals(before, dao.snapshot())

        val second = save(replaces = null)!!
        assertEquals(2, dao.payslips().size)
        assertTrue(dao.undoPayslip(second, store::dataVersion))
        assertEquals(before, dao.snapshot())
        dao.deletePayslip(old.id)
        assertTrue(dao.payDeposits().isEmpty())
        assertNull(save(old.id))
    }

    @Test
    fun whoseThingsAreStaysAndIsInABackup() = runBlocking {
        fill()
        val loan = dao.holdings().single()
        dao.describeHoldings(setOf(loan.id), "Dana", "Bank", null)
        // What isn't given stays as it was.
        dao.describeHoldings(setOf(loan.id), null, "", "Home")
        val described = loan.copy(owner = "Dana", institution = "", partOf = "Home")
        assertEquals(described, dao.holdings().single())
        dao.changeHolding(loan.id, "Other", terms = null, details = null)
        assertEquals(described.copy(name = "Other"), dao.holdings().single())

        val payslip = dao.payslips().single()
        dao.setPayslipOwner(setOf(payslip.id), "Dana")
        // A corrected or a new copy of it doesn't say whose it is.
        dao.savePayslip(
            payslip.copy(id = 0, net = 650, owner = null),
            emptyList(),
            payslip.id,
            store.dataVersion,
            dataVersion = store::dataVersion
        )
        assertEquals("Dana" to 650L, dao.payslips().single().let { it.owner to it.net })

        val link = FundLink(DepositKind.StudyFund, "fund", "work", "dana", "ILS", loan.id)
        dao.saveFundLinks(listOf(link))
        val before = dao.snapshot()
        assertTrue(link in before.fundLinks)
        val copy = File(directory, "copy.db")
        store.writeBackup(before, copy, PASSWORD)
        dao.saveFundLinks(listOf(link.copy(holdingId = null)))
        val read = read(copy.readBytes()) as BackupRead.Read
        assertTrue(store.restore(read.snapshot))
        assertEquals(before, dao.snapshot())
        dao.deleteHolding(loan.id)
        assertFalse(dao.fundLinks().any { it.kind == DepositKind.StudyFund })
    }

    @Test
    fun undoingABatchTakesBackEverythingThatWasSavedTogether() = runBlocking {
        fill()
        val before = dao.snapshot()
        val loan = before.holdings.single()

        suspend fun updateTo(amount: Long) =
            dao.saveLoans(listOf(update(loan, amount)), store.dataVersion, store::dataVersion)!!

        // The second changes what the first saved, so they're given back in the other order.
        val loans = listOf(updateTo(80_000_000), updateTo(70_000_000))
        val payslip = dao.savePayslip(
            before.payslips.single().copy(id = 0, net = 650),
            emptyList(),
            replaces = before.payslips.single().id,
            store.dataVersion,
            dataVersion = store::dataVersion
        )!!
        val batch = SavedBatch(loans + payslip, store.dataVersion)
        assertTrue(dao.undoImport(batch, store::dataVersion))
        assertEquals(before, dao.snapshot())
    }

    @Test
    fun undoAfterARestoreLeavesTheStatementThatHasTheSameId() = runBlocking {
        val saved = fill()
        val before = dao.snapshot()
        val other = before.copy(
            statements = before.statements.map { it.copy(documentHash = "another") }
        )
        assertTrue(store.restore(other))
        dao.undo(saved, store::dataVersion)
        assertEquals(other, dao.snapshot())
    }

    @Test
    fun undoAfterARestoreLeavesEvenTheSameStatement() = runBlocking {
        val saved = fill()
        val before = dao.snapshot()
        assertTrue(store.restore(before))
        assertFalse(dao.undo(saved, store::dataVersion))
        assertEquals(before, dao.snapshot())
    }

    @Test
    fun twoBackupsReadAtOnceDoNotMixUp() = runBlocking {
        val copies = listOf(3, 500).map { count ->
            fill(count)
            val copy = File(directory, "copy$count.db")
            val snapshot = dao.snapshot()
            store.writeBackup(snapshot, copy, PASSWORD)
            snapshot to copy.readBytes()
        }
        val reads = copies.map { [_, bytes] -> async(Dispatchers.IO) { read(bytes) } }
        assertEquals(copies.map { BackupRead.Read(it.first) }, reads.map { it.await() })
    }

    @Test
    fun deletingEverythingLeavesNothingOfItBehind() = runBlocking {
        fill()
        val old = File(directory, "finance.key").readBytes()
        store.deleteAll()
        assertTrue(dao.accounts().isEmpty() && dao.layouts().isEmpty())
        assertFalse(old.contentEquals(File(directory, "finance.key").readBytes()))
        assertFalse(SQLiteDatabase.deleteDatabase(File(directory, "export.db")))
    }
}
