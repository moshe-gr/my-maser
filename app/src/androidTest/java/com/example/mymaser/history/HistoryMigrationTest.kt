package com.example.mymaser.history

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HistoryMigrationTest {

    @get:Rule
    val helper =
        MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), HistoryDb::class.java)

    @Test
    fun taxOnlyDonationsCountForTaxCreditAfterUpgrade() {
        helper.createDatabase(DB, 7).use { db ->
            db.execSQL(
                "INSERT INTO History" +
                    "(timeStamp, name, amount, isDonation, maserPercentage, currency, isTaxOnly) " +
                    "VALUES " +
                    "(1, 'Salary', 1000, 0, 10, 'ILS', 0), (2, 'Fund', 100, 1, 10, 'ILS', 0), " +
                    "(3, 'Hospital', 500, 1, 10, 'ILS', 1)"
            )
        }
        val db = helper.runMigrationsAndValidate(DB, 8, true)
        val flags =
            db.query("SELECT name, taxCredit FROM History ORDER BY timeStamp").use { cursor ->
                buildList {
                    while (cursor.moveToNext()) add(cursor.getString(0) to cursor.getInt(1))
                }
            }
        assertEquals(listOf("Salary" to 0, "Fund" to 0, "Hospital" to 1), flags)
    }

    @Test
    fun entriesKeepTheirDataAndStartWithoutReceiptNoteOrMarkAfterUpgrade() {
        helper.createDatabase(DB, 8).use { db ->
            db.execSQL(
                "INSERT INTO History" +
                    "(timeStamp, name, amount, isDonation, maserPercentage, currency, isTaxOnly, " +
                    "taxCredit) VALUES (1, 'Fund', 100, 1, 20, 'USD', 1, 1)"
            )
        }
        val db = helper.runMigrationsAndValidate(DB, 9, true)
        val row = db.query(
            "SELECT name, amount, maserPercentage, currency, isTaxOnly, taxCredit, receipt, " +
                "note, followUp FROM History"
        ).use { cursor ->
            cursor.moveToFirst()
            (0 until cursor.columnCount).map(cursor::getString)
        }
        assertEquals(listOf("Fund", "100.0", "20.0", "USD", "1", "1", "", "", "0"), row)
    }

    private companion object {
        const val DB = "migration-test"
    }
}
