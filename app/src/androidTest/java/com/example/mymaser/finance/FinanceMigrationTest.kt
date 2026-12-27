package com.example.mymaser.finance

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.mymaser.finance.data.FinanceDb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val DB = "finance-migration-test"

/** On a file without a password, as the changes to the tables are the same. */
@RunWith(AndroidJUnit4::class)
class FinanceMigrationTest {

    @get:Rule
    val helper =
        MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), FinanceDb::class.java)

    @Test
    fun transactionsAndNotesStayWhenCategoriesAreAdded() {
        helper.createDatabase(DB, 1).use { db ->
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
        helper.runMigrationsAndValidate(DB, 2, true).use { db ->
            db.query(
                "SELECT amount, note, category, maserEntry, isNotMaser FROM Txn"
            ).use { cursor ->
                assertEquals(1, cursor.count)
                cursor.moveToFirst()
                assertEquals(-1_050, cursor.getLong(0))
                assertEquals("A note", cursor.getString(1))
                assertTrue(cursor.isNull(2))
                assertTrue(cursor.isNull(3))
                assertEquals(0, cursor.getInt(4))
            }
            db.query("SELECT * FROM ShopRule").use { assertEquals(0, it.count) }
        }
    }

    @Test
    fun whatIsHereStaysWhenPlansAreAdded() {
        helper.createDatabase(DB, 2).use { db ->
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
        helper.runMigrationsAndValidate(DB, 3, true).use { db ->
            db.query("SELECT amount, note, category, maserEntry FROM Txn").use { cursor ->
                assertEquals(1, cursor.count)
                cursor.moveToFirst()
                assertEquals(-1_050, cursor.getLong(0))
                assertEquals("A note", cursor.getString(1))
                assertEquals("Bills", cursor.getString(2))
                assertEquals(7, cursor.getInt(3))
            }
            listOf("Statement", "ShopRule").forEach { table ->
                db.query("SELECT * FROM $table").use { assertEquals(1, it.count) }
            }
            listOf("Budget", "Goal", "Holding", "BalancePoint", "LoanTerms").forEach { table ->
                db.query("SELECT * FROM $table").use { assertEquals(0, it.count) }
            }
        }
    }

    @Test
    fun loansStayWhenSchedulesAndPayslipsAreAdded() {
        helper.createDatabase(DB, 3).use { db ->
            db.execSQL(
                "INSERT INTO Holding(id, kind, name, currency) VALUES (1, 'Loan', 'Car', 'ILS')"
            )
            db.execSQL("INSERT INTO BalancePoint(holdingId, day, amount) VALUES (1, 20000, 900)")
            db.execSQL("INSERT INTO LoanTerms(holdingId, payment, yearlyRate) VALUES (1, 50, 4250)")
        }
        helper.runMigrationsAndValidate(DB, 4, true).use { db ->
            db.query(
                "SELECT name, lastDigits, amount, payment FROM Holding " +
                    "JOIN BalancePoint ON BalancePoint.holdingId = id " +
                    "JOIN LoanTerms ON LoanTerms.holdingId = id"
            ).use { cursor ->
                assertEquals(1, cursor.count)
                cursor.moveToFirst()
                assertEquals("Car", cursor.getString(0))
                assertTrue(cursor.isNull(1))
                assertEquals(900, cursor.getLong(2))
                assertEquals(50, cursor.getLong(3))
            }
            listOf("LoanPlan", "LoanPayment", "Payslip", "PayDeposit").forEach { table ->
                db.query("SELECT * FROM $table").use { assertEquals(0, it.count) }
            }
        }
    }
}
