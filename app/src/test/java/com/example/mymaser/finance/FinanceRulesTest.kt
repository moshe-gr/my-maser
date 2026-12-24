package com.example.mymaser.finance

import com.example.mymaser.finance.data.Account
import com.example.mymaser.finance.data.FinanceSnapshot
import com.example.mymaser.finance.data.Statement
import com.example.mymaser.finance.data.Txn
import com.example.mymaser.finance.domain.PasswordProblem
import com.example.mymaser.finance.domain.TxnDirection
import com.example.mymaser.finance.domain.TxnFilter
import com.example.mymaser.finance.domain.accountFor
import com.example.mymaser.finance.domain.checkBackupPassword
import com.example.mymaser.finance.domain.filterTxns
import com.example.mymaser.finance.domain.shouldSuggestBackup
import com.example.mymaser.finance.domain.summarize
import com.example.mymaser.finance.statement.ParsedStatement
import com.example.mymaser.finance.statement.StatementColumn
import com.example.mymaser.finance.statement.StatementKind
import com.example.mymaser.finance.statement.SumCheck
import java.io.File
import java.lang.reflect.ParameterizedType
import java.time.LocalDate
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val DAY = LocalDate.of(2026, 12, 1)

private fun account(id: Long, digits: String? = null, kind: StatementKind = StatementKind.Bank) =
    Account(id, kind, "Account $id", digits, "ILS")

private fun statement(id: Long, accountId: Long, lastDay: LocalDate, closing: Long? = null) =
    Statement(id, accountId, lastDay.minusDays(30), lastDay, closing, "", lastDay)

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
        assertFalse(shouldSuggestBackup(emptyList(), null, DAY))
        assertTrue(shouldSuggestBackup(statements, null, DAY))
        assertFalse(shouldSuggestBackup(statements, DAY, DAY.plusDays(29)))
        assertTrue(shouldSuggestBackup(statements, DAY, DAY.plusDays(30)))
        assertFalse(shouldSuggestBackup(statements, DAY.plusDays(1), DAY.plusDays(90)))
    }

    @Test
    fun `transactions are found by words, amount and direction, by day`() {
        val txns = listOf(
            txn(1, -4_050, "Electric Company", DAY.plusDays(1)),
            txn(2, 900_000, "Salary"),
            txn(3, -4_000, "Shop")
        )

        fun ids(filter: TxnFilter) = filterTxns(txns, filter).flatMap { it.txns }.map { it.id }
        assertEquals(listOf(1L), ids(TxnFilter(text = "electric  comp")))
        assertEquals(listOf(1L, 3L), ids(TxnFilter(text = "40")))
        assertEquals(listOf(2L), ids(TxnFilter(text = "9,000.00")))
        assertEquals(listOf(2L), ids(TxnFilter(direction = TxnDirection.In)))
        assertTrue(ids(TxnFilter(accountId = 2)).isEmpty())
        assertEquals(listOf(DAY.plusDays(1), DAY), filterTxns(txns, TxnFilter()).map { it.day })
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
    fun `nothing that talks to Gemini, Gmail or notifications can reach finance data`() {
        val root = File("src/main/java/com/example/mymaser")
        val outside = listOf("ai", "gmail", "reminders", "history", "settings")
            .flatMap { File(root, it).walk().filter { file -> file.extension == "kt" } }
        assertTrue(outside.size > 20)
        // The guard needs only to tell what a statement looks like.
        val allowed = "com.example.mymaser.finance.statement.looksLikeStatement"
        outside.forEach { file ->
            val reached = Regex("com\\.example\\.mymaser\\.finance[\\w.]*")
                .findAll(file.readText()).map { it.value }.filter { it != allowed }.toList()
            assertEquals(file.name, emptyList<String>(), reached)
        }
    }
}
