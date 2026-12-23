package com.example.mymaser.history

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
            listOf(
                cursor.getString(0),
                cursor.getFloat(1),
                cursor.getFloat(2),
                cursor.getString(3),
                cursor.getInt(4),
                cursor.getInt(5),
                cursor.getString(6),
                cursor.getString(7),
                cursor.getInt(8)
            )
        }
        assertEquals(listOf<Any>("Fund", 100F, 20F, "USD", 1, 1, "", "", 0), row)
    }

    @Test
    fun markedEntriesStartWithoutADayToBeRemindedAfterUpgrade() {
        helper.createDatabase(DB, 9).use { db ->
            db.execSQL(
                "INSERT INTO History" +
                    "(timeStamp, name, amount, isDonation, maserPercentage, currency, isTaxOnly, " +
                    "taxCredit, receipt, note, followUp) " +
                    "VALUES (1, 'Fund', 100, 1, 20, 'USD', 0, 0, '12', 'Ask', 1)"
            )
        }
        val db = helper.runMigrationsAndValidate(DB, 10, true)
        db.query("SELECT receipt, note, followUp, followUpOn FROM History").use { cursor ->
            cursor.moveToFirst()
            assertEquals("12", cursor.getString(0))
            assertEquals("Ask", cursor.getString(1))
            assertEquals(1, cursor.getInt(2))
            assertTrue(cursor.isNull(3))
        }
    }

    private companion object {
        const val DB = "migration-test"
    }
}
