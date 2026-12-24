package com.example.mymaser.finance

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.mymaser.finance.data.Account
import com.example.mymaser.finance.data.BackupRead
import com.example.mymaser.finance.data.FinanceAccess
import com.example.mymaser.finance.data.FinanceDao
import com.example.mymaser.finance.data.FinanceStore
import com.example.mymaser.finance.data.Statement
import com.example.mymaser.finance.data.StatementLayout
import com.example.mymaser.finance.data.Txn
import com.example.mymaser.finance.statement.StatementKind
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

private const val PASSWORD = "סיסמה ארוכה 12"
private const val SECRET = "Invented Grocer"
private val DAY = LocalDate.of(2026, 12, 1)

@RunWith(AndroidJUnit4::class)
class FinanceStoreTest {

    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val directory = File(context.noBackupFilesDir, "test")
    private var store = FinanceStore(context, directory)

    private val dao: FinanceDao get() = (store.access.value as FinanceAccess.Ready).db.dao()

    private suspend fun fill() = dao.saveStatement(
        Account(kind = StatementKind.Bank, name = "Bank", lastDigits = "1234", currency = "ILS"),
        Statement(
            accountId = 0,
            firstDay = DAY,
            lastDay = DAY,
            closingBalance = 5_000,
            documentHash = "hash",
            importedOn = DAY
        ),
        List(3) {
            Txn(
                accountId = 0,
                statementId = 0,
                day = DAY,
                amount = -1_050L - it,
                currency = "ILS",
                description = SECRET
            )
        },
        StatementLayout("key", StatementKind.Bank, "0:Date")
    )

    /** Lets go of the file as the app closing does, and opens it again as a new start of it would. */
    private suspend fun reopen() {
        (store.access.value as? FinanceAccess.Ready)?.db?.close()
        store = FinanceStore(context, directory)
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

    @Test
    fun aBackupRestoresEverythingAndNeedsItsPassword() = runBlocking {
        fill()
        val before = dao.snapshot()
        val copy = File(directory, "copy.db")
        store.writeBackup(before, copy, PASSWORD)
        val bytes = copy.readBytes()
        assertFalse(SECRET in String(bytes, Charsets.ISO_8859_1))
        assertFalse(File(directory, "copy.db-wal").exists())

        assertEquals(BackupRead.Refused, store.readBackup(bytes, "another password"))
        assertEquals(BackupRead.Refused, store.readBackup(ByteArray(0), PASSWORD))
        assertEquals(BackupRead.Refused, store.readBackup("not a backup".toByteArray(), PASSWORD))
        val cut = store.readBackup(bytes.copyOf(bytes.size / 2), PASSWORD)
        assertTrue("$cut", cut !is BackupRead.Read)
        assertEquals(before, dao.snapshot())

        store.deleteAll()
        assertTrue(dao.txns().isEmpty())
        val read = store.readBackup(bytes, PASSWORD) as BackupRead.Read
        assertTrue(store.restore(read.snapshot))
        assertEquals(before, dao.snapshot())
        assertFalse(File(directory, "restore.db").exists())
    }

    @Test
    fun aBackupThatDoesNotFitChangesNothing() = runBlocking {
        fill()
        val before = dao.snapshot()
        assertFalse(store.restore(before.copy(statements = emptyList())))
        assertEquals(before, dao.snapshot())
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
    fun undoRemovesTheStatementAndItsNewAccount() = runBlocking {
        dao.undo(fill())
        assertTrue(dao.txns().isEmpty() && dao.accounts().isEmpty())
        assertEquals(1, dao.layouts().size)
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
