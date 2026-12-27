package com.example.mymaser.data

import android.content.Context
import androidx.room3.AutoMigration
import androidx.room3.Database
import androidx.room3.DeleteColumn
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.room3.migration.AutoMigrationSpec
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.sqlite.execSQL
import com.example.mymaser.core.withoutFloatNoise
import com.example.mymaser.currency.ExchangeRate
import com.example.mymaser.currency.ExchangeRateDao
import com.example.mymaser.history.History
import com.example.mymaser.history.HistoryDao

@Database(
    entities = [History::class, ExchangeRate::class, PendingImport::class],
    version = 11,
    autoMigrations = [
        AutoMigration(from = 1, to = 2),
        AutoMigration(from = 2, to = 3),
        AutoMigration(from = 3, to = 4),
        AutoMigration(from = 4, to = 5, spec = HistoryDb.DropAttachments::class),
        AutoMigration(from = 5, to = 6),
        AutoMigration(from = 6, to = 7),
        AutoMigration(from = 7, to = 8, spec = HistoryDb.MarkTaxOnlyAsCredit::class),
        AutoMigration(from = 8, to = 9),
        AutoMigration(from = 9, to = 10),
        AutoMigration(from = 10, to = 11, spec = HistoryDb.MakeAmountsExact::class)
    ]
)
abstract class HistoryDb : RoomDatabase() {
    abstract fun getHistoryDao(): HistoryDao

    abstract fun getExchangeRateDao(): ExchangeRateDao

    abstract fun getPendingImportDao(): PendingImportDao

    @DeleteColumn(tableName = "History", columnName = "attachmentUri")
    class DropAttachments : AutoMigrationSpec

    /** Tax-only donations are kept for the tax credit, so they start out counting for it. */
    class MarkTaxOnlyAsCredit : AutoMigrationSpec {
        override suspend fun onPostMigrate(connection: SQLiteConnection) {
            connection.execSQL(
                "UPDATE History SET taxCredit = 1 WHERE isDonation = 1 AND isTaxOnly = 1"
            )
        }
    }

    /** Amounts were `Float`s until now; the column is the same, but 19.99 is in it as 19.98999977. */
    class MakeAmountsExact : AutoMigrationSpec {
        override suspend fun onPostMigrate(connection: SQLiteConnection) {
            val amounts = connection.prepare("SELECT id, amount FROM History").use { row ->
                buildList {
                    while (row.step()) add(row.getLong(0) to row.getDouble(1))
                }
            }
            connection.prepare("UPDATE History SET amount = ? WHERE id = ?").use { update ->
                for ([id, stored] in amounts) {
                    val amount = stored.withoutFloatNoise()
                    if (amount == stored) continue
                    update.bindDouble(1, amount)
                    update.bindLong(2, id)
                    update.step()
                    update.reset()
                }
            }
        }
    }

    companion object {
        private const val DB_NAME = "history.db"

        @Volatile
        private var instance: HistoryDb? = null

        fun getInstance(context: Context): HistoryDb = instance ?: synchronized(this) {
            // No destructive fallback: failing to open can be fixed by an update, wiped records can't.
            instance
                ?: Room.databaseBuilder(
                    context.applicationContext,
                    HistoryDb::class.java,
                    DB_NAME
                )
                    .setDriver(AndroidSQLiteDriver())
                    .build()
                    .also { instance = it }
        }
    }
}
