package com.example.mymaser.data

import android.content.Context
import androidx.room3.testing.MigrationTestHelper
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.sqlite.execSQL
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HistoryMigrationTest {

    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        context.getDatabasePath(DB),
        AndroidSQLiteDriver(),
        HistoryDb::class
    )

    @Before
    fun setUp() {
        context.deleteDatabase(DB)
    }

    @Test
    fun taxOnlyDonationsCountForTaxCreditAfterUpgrade() = runBlocking {
        helper.createDatabase(7).use { db ->
            db.execSQL(
                "INSERT INTO History" +
                    "(timeStamp, name, amount, isDonation, maserPercentage, currency, isTaxOnly) " +
                    "VALUES " +
                    "(1, 'Salary', 1000, 0, 10, 'ILS', 0), (2, 'Fund', 100, 1, 10, 'ILS', 0), " +
                    "(3, 'Hospital', 500, 1, 10, 'ILS', 1)"
            )
        }
        val db = helper.runMigrationsAndValidate(8)
        val flags =
            db.prepare("SELECT name, taxCredit FROM History ORDER BY timeStamp").use { row ->
                buildList {
                    while (row.step()) add(row.getText(0) to row.getLong(1).toInt())
                }
            }
        assertEquals(listOf("Salary" to 0, "Fund" to 0, "Hospital" to 1), flags)
    }

    @Test
    fun entriesKeepTheirDataAndStartWithoutReceiptNoteOrMarkAfterUpgrade() = runBlocking {
        helper.createDatabase(8).use { db ->
            db.execSQL(
                "INSERT INTO History" +
                    "(timeStamp, name, amount, isDonation, maserPercentage, currency, isTaxOnly, " +
                    "taxCredit) VALUES (1, 'Fund', 100, 1, 20, 'USD', 1, 1)"
            )
        }
        val db = helper.runMigrationsAndValidate(9)
        val values = db.prepare(
            "SELECT name, amount, maserPercentage, currency, isTaxOnly, taxCredit, receipt, " +
                "note, followUp FROM History"
        ).use { row ->
            assertTrue(row.step())
            listOf(
                row.getText(0),
                row.getDouble(1),
                row.getDouble(2),
                row.getText(3),
                row.getLong(4),
                row.getLong(5),
                row.getText(6),
                row.getText(7),
                row.getLong(8)
            )
        }
        assertEquals(listOf<Any>("Fund", 100.0, 20.0, "USD", 1L, 1L, "", "", 0L), values)
    }

    @Test
    fun markedEntriesStartWithoutADayToBeRemindedAfterUpgrade() = runBlocking {
        helper.createDatabase(9).use { db ->
            db.execSQL(
                "INSERT INTO History" +
                    "(timeStamp, name, amount, isDonation, maserPercentage, currency, isTaxOnly, " +
                    "taxCredit, receipt, note, followUp) " +
                    "VALUES (1, 'Fund', 100, 1, 20, 'USD', 0, 0, '12', 'Ask', 1)"
            )
        }
        val db = helper.runMigrationsAndValidate(10)
        db.prepare("SELECT receipt, note, followUp, followUpOn FROM History").use { row ->
            assertTrue(row.step())
            assertEquals("12", row.getText(0))
            assertEquals("Ask", row.getText(1))
            assertEquals(1, row.getLong(2))
            assertTrue(row.isNull(3))
        }
    }

    @Test
    fun amountsAreWhatWasTypedAfterUpgrade() = runBlocking {
        val typed = listOf(19.99, 250_000.55, 0.12345, 1000.0, 180.5)
        helper.createDatabase(10).use { db ->
            db.prepare(
                "INSERT INTO History" +
                    "(timeStamp, name, amount, isDonation, maserPercentage, currency, isTaxOnly, " +
                    "taxCredit, receipt, note, followUp) " +
                    "VALUES (?, 'Fund', ?, 1, 12.5, 'USD', 0, 1, '12', 'Ask', 1)"
            ).use { insert ->
                typed.forEachIndexed { index, amount ->
                    insert.bindLong(1, index.toLong())
                    // As the app stored it until now.
                    insert.bindDouble(2, amount.toFloat().toDouble())
                    insert.step()
                    insert.reset()
                }
            }
        }
        val db = helper.runMigrationsAndValidate(11)
        val rows = db.prepare(
            "SELECT amount, name, maserPercentage, currency, taxCredit, receipt, note, followUp " +
                "FROM History ORDER BY timeStamp"
        ).use { row ->
            buildList {
                while (row.step()) {
                    add(row.getDouble(0) to (1..7).map(row::getText))
                }
            }
        }
        assertEquals(typed, rows.map { it.first })
        val rest = listOf("Fund", "12.5", "USD", "1", "12", "Ask", "1")
        assertEquals(List(typed.size) { rest }, rows.map { it.second })
    }

    @Test
    fun entriesOfTheFirstVersionStayThroughEveryUpgrade() = runBlocking {
        helper.createDatabase(1).use { db ->
            db.prepare(
                "INSERT INTO History(id, timeStamp, name, amount, isDonation) " +
                    "VALUES (7, 1000, 'משכורת', ?, 0), (8, 2000, 'Fund', 100, 1)"
            ).use {
                it.bindDouble(1, 19.99f.toDouble())
                it.step()
            }
        }
        val db = helper.runMigrationsAndValidate(11)
        val rows = db.prepare(
            "SELECT id, timeStamp, name, amount, isDonation, maserPercentage, currency, " +
                "isTaxOnly, taxCredit, receipt, note, followUp, followUpOn IS NULL " +
                "FROM History ORDER BY id"
        ).use { row ->
            buildList {
                while (row.step()) {
                    // As text, the numbers would come out rounded.
                    val numbers = listOf(row.getDouble(3), row.getDouble(5))
                    add(numbers to ((0..2) + 4 + (6..12)).map(row::getText))
                }
            }
        }
        val added = listOf("ILS", "0", "0", "", "", "0", "1")
        assertEquals(
            listOf(
                listOf(19.99, 10.0) to listOf("7", "1000", "משכורת", "0") + added,
                listOf(100.0, 10.0) to listOf("8", "2000", "Fund", "1") + added
            ),
            rows
        )
    }

    @Test
    fun entriesWithAnAttachmentStayWhenAttachmentsAreDropped() = runBlocking {
        helper.createDatabase(4).use { db ->
            db.execSQL(
                "INSERT INTO History" +
                    "(timeStamp, name, amount, isDonation, attachmentUri, maserPercentage, " +
                    "currency) VALUES (1, 'Fund', 100, 1, 'content://receipt', 20, 'USD'), " +
                    "(2, 'Salary', 50, 0, NULL, 10, 'ILS')"
            )
            db.execSQL(
                "INSERT INTO ExchangeRate(epochDay, currency, ratePerEur) VALUES (20000, 'USD', 1.1)"
            )
        }
        val db = helper.runMigrationsAndValidate(11)
        val rows = db.prepare(
            "SELECT name, amount, maserPercentage, currency FROM History ORDER BY timeStamp"
        ).use { row ->
            buildList {
                while (row.step()) {
                    add(listOf(row.getText(0), row.getDouble(1), row.getDouble(2), row.getText(3)))
                }
            }
        }
        assertEquals(
            listOf(
                listOf<Any>("Fund", 100.0, 20.0, "USD"),
                listOf<Any>("Salary", 50.0, 10.0, "ILS")
            ),
            rows
        )
        db.prepare("SELECT ratePerEur FROM ExchangeRate").use { row ->
            assertTrue(row.step())
            assertEquals(1.1, row.getDouble(0), 0.0)
        }
    }

    private companion object {
        const val DB = "migration-test"
    }
}
