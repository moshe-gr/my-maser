package com.example.mymaser.finance

import android.content.Context
import androidx.room3.testing.MigrationTestHelper
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.sqlite.execSQL
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.mymaser.finance.data.FinanceDb
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val DB = "finance-migration-test"

/** On a file without a password, as the changes to the tables are the same. */
@RunWith(AndroidJUnit4::class)
class FinanceMigrationTest {

    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        context.getDatabasePath(DB),
        AndroidSQLiteDriver(),
        FinanceDb::class
    )

    @Before
    fun setUp() {
        context.deleteDatabase(DB)
    }

    private fun SQLiteConnection.count(table: String): Long =
        prepare("SELECT COUNT(*) FROM $table").use {
            it.step()
            it.getLong(0)
        }

    @Test
    fun transactionsAndNotesStayWhenCategoriesAreAdded() = runBlocking {
        helper.createDatabase(1).use { db ->
            db.execSQL(
                "INSERT INTO Account(id, kind, name, currency) VALUES (1, 'Bank', 'Bank', 'ILS')"
            )
            db.execSQL(
                "INSERT INTO Statement(id, accountId, firstDay, lastDay, documentHash, " +
                    "importedOn) VALUES (1, 1, 20000, 20030, 'hash', 20031)"
            )
            db.execSQL(
                "INSERT INTO Txn(id, accountId, statementId, day, amount, currency, " +
                    "description, details, reference, note) VALUES " +
                    "(1, 1, 1, 20001, -1050, 'ILS', 'Invented Grocer', '', '', 'A note')"
            )
        }
        helper.runMigrationsAndValidate(2).use { db ->
            db.prepare(
                "SELECT amount, note, category, maserEntry, isNotMaser FROM Txn"
            ).use { row ->
                assertTrue(row.step())
                assertEquals(-1_050, row.getLong(0))
                assertEquals("A note", row.getText(1))
                assertTrue(row.isNull(2))
                assertTrue(row.isNull(3))
                assertEquals(0, row.getLong(4))
                assertFalse(row.step())
            }
            assertEquals(0, db.count("ShopRule"))
        }
    }

    @Test
    fun whatIsHereStaysWhenPlansAreAdded() = runBlocking {
        helper.createDatabase(2).use { db ->
            db.execSQL(
                "INSERT INTO Account(id, kind, name, currency) VALUES (1, 'Bank', 'Bank', 'ILS')"
            )
            db.execSQL(
                "INSERT INTO Statement(id, accountId, firstDay, lastDay, closingBalance, " +
                    "documentHash, importedOn) VALUES (1, 1, 20000, 20030, 500, 'hash', 20031)"
            )
            db.execSQL(
                "INSERT INTO Txn(id, accountId, statementId, day, amount, currency, " +
                    "description, details, reference, note, category, maserEntry) VALUES " +
                    "(1, 1, 1, 20001, -1050, 'ILS', 'Grocer', '', '', 'A note', 'Bills', 7)"
            )
            db.execSQL("INSERT INTO ShopRule(`key`, category) VALUES ('-grocer', 'Groceries')")
        }
        helper.runMigrationsAndValidate(3).use { db ->
            db.prepare("SELECT amount, note, category, maserEntry FROM Txn").use { row ->
                assertTrue(row.step())
                assertEquals(-1_050, row.getLong(0))
                assertEquals("A note", row.getText(1))
                assertEquals("Bills", row.getText(2))
                assertEquals(7, row.getLong(3))
                assertFalse(row.step())
            }
            listOf("Statement", "ShopRule").forEach { assertEquals(1, db.count(it)) }
            listOf("Budget", "Goal", "Holding", "BalancePoint", "LoanTerms").forEach {
                assertEquals(0, db.count(it))
            }
        }
    }

    @Test
    fun loansStayWhenSchedulesAndPayslipsAreAdded() = runBlocking {
        helper.createDatabase(3).use { db ->
            db.execSQL(
                "INSERT INTO Holding(id, kind, name, currency) VALUES (1, 'Loan', 'Car', 'ILS')"
            )
            db.execSQL("INSERT INTO BalancePoint(holdingId, day, amount) VALUES (1, 20000, 900)")
            db.execSQL("INSERT INTO LoanTerms(holdingId, payment, yearlyRate) VALUES (1, 50, 4250)")
        }
        helper.runMigrationsAndValidate(4).use { db ->
            db.prepare(
                "SELECT name, lastDigits, amount, payment FROM Holding " +
                    "JOIN BalancePoint ON BalancePoint.holdingId = id " +
                    "JOIN LoanTerms ON LoanTerms.holdingId = id"
            ).use { row ->
                assertTrue(row.step())
                assertEquals("Car", row.getText(0))
                assertTrue(row.isNull(1))
                assertEquals(900, row.getLong(2))
                assertEquals(50, row.getLong(3))
                assertFalse(row.step())
            }
            listOf("LoanPlan", "LoanPayment", "Payslip", "PayDeposit").forEach {
                assertEquals(0, db.count(it))
            }
        }
    }

    @Test
    fun schedulesStayWhenLoanDetailsAreAdded() = runBlocking {
        helper.createDatabase(4).use { db ->
            db.execSQL(
                "INSERT INTO Holding(id, kind, name, currency) VALUES (1, 'Loan', 'Car', 'ILS')"
            )
            db.execSQL("INSERT INTO BalancePoint(holdingId, day, amount) VALUES (1, 20000, 900)")
            db.execSQL(
                "INSERT INTO LoanPlan(holdingId, opening, isCalculated, isLinked) " +
                    "VALUES (1, 1000, 0, 1)"
            )
            db.execSQL(
                "INSERT INTO LoanPayment(holdingId, day, payment, interest, balance) " +
                    "VALUES (1, 20000, 110, 10, 900)"
            )
        }
        helper.runMigrationsAndValidate(5).use { db ->
            db.prepare(
                "SELECT name, opening, isLinked, balance FROM Holding " +
                    "JOIN LoanPlan ON LoanPlan.holdingId = id " +
                    "JOIN LoanPayment ON LoanPayment.holdingId = id"
            ).use { row ->
                assertTrue(row.step())
                assertEquals("Car", row.getText(0))
                assertEquals(1_000, row.getLong(1))
                assertEquals(1, row.getLong(2))
                assertEquals(900, row.getLong(3))
                assertFalse(row.step())
            }
            assertEquals(1, db.count("BalancePoint"))
            assertEquals(0, db.count("LoanDetails"))
        }
    }

    @Test
    fun payslipsStayWhenDocumentDetailsAreAdded() = runBlocking {
        helper.createDatabase(5).use { db ->
            db.execSQL(
                "INSERT INTO Payslip(id, employer, month, currency, gross, net) " +
                    "VALUES (1, 'Work', 20000, 'ILS', 900, 700)"
            )
            db.execSQL(
                "INSERT INTO PayDeposit(id, payslipId, kind, fund, employee, employer, " +
                    "severance) VALUES (1, 1, 'Pension', 'Fund', 54, 58, 74)"
            )
        }
        helper.runMigrationsAndValidate(6).use { db ->
            listOf("Payslip", "PayDeposit").forEach { assertEquals(1, db.count(it)) }
            assertEquals(0, db.count("DocumentDetail"))
        }
    }

    @Test
    fun loansAndPayslipsStayWhenItIsSaidWhoseTheyAre() = runBlocking {
        helper.createDatabase(6).use { db ->
            db.execSQL(
                "INSERT INTO Holding(id, kind, name, currency, lastDigits) " +
                    "VALUES (1, 'Mortgage', 'Bank · Prime', 'ILS', '1234')"
            )
            db.execSQL(
                "INSERT INTO DocumentDetail(id, holdingId, section, item, field, value) " +
                    "VALUES (1, 1, '', 0, 'mortgage', 'Home')"
            )
            db.execSQL(
                "INSERT INTO Payslip(id, employer, month, currency, gross, net) " +
                    "VALUES (1, 'Work', 20000, 'ILS', 900, 700)"
            )
        }
        helper.runMigrationsAndValidate(7).use { db ->
            db.prepare(
                "SELECT name, lastDigits, Holding.owner, institution, partOf, employer, " +
                    "Payslip.owner FROM Holding JOIN Payslip"
            ).use { row ->
                assertTrue(row.step())
                assertEquals("Bank · Prime", row.getText(0))
                assertEquals("1234", row.getText(1))
                (2..4).forEach { assertTrue(row.isNull(it)) }
                assertEquals("Work", row.getText(5))
                assertTrue(row.isNull(6))
                assertFalse(row.step())
            }
            assertEquals(1, db.count("DocumentDetail"))
            assertEquals(0, db.count("FundLink"))
        }
    }

    @Test
    fun dataOfTheFirstVersionStaysThroughEveryUpgrade() = runBlocking {
        helper.createDatabase(1).use { db ->
            db.execSQL(
                "INSERT INTO Account(id, kind, name, lastDigits, currency) " +
                    "VALUES (1, 'Card', 'Card', '1234', 'ILS')"
            )
            db.execSQL(
                "INSERT INTO Statement(id, accountId, firstDay, lastDay, closingBalance, " +
                    "documentHash, importedOn) VALUES (1, 1, 20000, 20030, 500, 'hash', 20031)"
            )
            db.execSQL(
                "INSERT INTO Txn(id, accountId, statementId, day, chargeDay, amount, currency, " +
                    "description, details, reference, installment, installments, note) VALUES " +
                    "(1, 1, 1, 20001, 20010, -1050, 'ILS', 'חנות', '', '55', 2, 3, 'A note')"
            )
            db.execSQL(
                "INSERT INTO StatementLayout(`key`, kind, columns) VALUES ('key', 'Card', 'Day')"
            )
        }
        helper.runMigrationsAndValidate(7).use { db ->
            val values = db.prepare(
                "SELECT Account.name, lastDigits, closingBalance, documentHash, day, chargeDay, " +
                    "amount, description, reference, installment, installments, note, " +
                    "category IS NULL, maserEntry IS NULL, isNotMaser FROM Txn " +
                    "JOIN Account ON Account.id = Txn.accountId " +
                    "JOIN Statement ON Statement.id = Txn.statementId"
            ).use { row ->
                assertTrue(row.step())
                (0..14).map(row::getText)
            }
            assertEquals(
                listOf(
                    "Card", "1234", "500", "hash", "20001", "20010", "-1050", "חנות", "55", "2",
                    "3", "A note", "1", "1", "0"
                ),
                values
            )
            listOf("Account", "Statement", "Txn", "StatementLayout").forEach {
                assertEquals(1, db.count(it))
            }
        }
    }
}
