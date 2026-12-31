package com.example.mymaser.finance.data

import android.content.Context
import androidx.room3.AutoMigration
import androidx.room3.ColumnTypeConverters
import androidx.room3.Database
import androidx.room3.Room
import androidx.room3.RoomDatabase
import java.io.File
import net.zetetic.database.sqlcipher.driver.SQLCipherDriver

/**
 * Bank and card data, apart from the maser records: encrypted, never in Google's backup, and out
 * of reach of the chat, the Gmail check and the reminders.
 */
@Database(
    entities = [
        Account::class,
        Statement::class,
        Txn::class,
        StatementLayout::class,
        ShopRule::class,
        Budget::class,
        Goal::class,
        Holding::class,
        BalancePoint::class,
        LoanTerms::class,
        LoanPlan::class,
        LoanPayment::class,
        LoanDetails::class,
        Payslip::class,
        PayDeposit::class,
        DocumentDetail::class,
        FundLink::class
    ],
    version = 7,
    autoMigrations = [
        AutoMigration(from = 1, to = 2),
        AutoMigration(from = 2, to = 3),
        AutoMigration(from = 3, to = 4),
        AutoMigration(from = 4, to = 5),
        AutoMigration(from = 5, to = 6),
        AutoMigration(from = 6, to = 7)
    ]
)
@ColumnTypeConverters(FinanceConverters::class)
abstract class FinanceDb : RoomDatabase() {
    abstract fun dao(): FinanceDao

    companion object {
        /**
         * Opens [file], creating it if it isn't there, with [password] as SQLCipher takes it. A
         * backup is opened with [isSingleFile], so nothing of it stays in a file beside it.
         */
        internal fun open(
            context: Context,
            file: File,
            password: ByteArray,
            isSingleFile: Boolean = false
        ): FinanceDb {
            System.loadLibrary("sqlcipher")
            // No destructive fallback, as in HistoryDb.
            return Room.databaseBuilder(
                context.applicationContext,
                FinanceDb::class.java,
                file.absolutePath
            )
                .setDriver(SQLCipherDriver(password, null, null, !isSingleFile))
                .setJournalMode(
                    if (isSingleFile) JournalMode.TRUNCATE else JournalMode.WRITE_AHEAD_LOGGING
                )
                .build()
        }
    }
}
