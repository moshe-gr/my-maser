package com.example.mymaser.finance.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.TypeConverter
import com.example.mymaser.finance.statement.StatementKind
import java.time.LocalDate

/** A bank account or a card. Only its last digits are kept, never the whole number. */
@Entity
data class Account(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: StatementKind,
    val name: String,
    val lastDigits: String? = null,
    val currency: String
)

/** An imported statement. The file itself isn't kept; [documentHash] tells if it comes again. */
@Entity(
    foreignKeys = [
        ForeignKey(
            entity = Account::class,
            parentColumns = ["id"],
            childColumns = ["accountId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("accountId")]
)
data class Statement(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val accountId: Long,
    val firstDay: LocalDate,
    val lastDay: LocalDate,
    /** In the smallest unit; null when the statement prints no balance, as a card's doesn't. */
    val closingBalance: Long? = null,
    /** Of [closingBalance], which may not be the account's when a statement holds several. */
    val closingCurrency: String? = null,
    val documentHash: String,
    val importedOn: LocalDate
)

/**
 * A transaction. Amounts are whole agorot or cents, negative for money out, so sums are exact.
 * [statementId] is the statement that brought it, which others may list too.
 */
@Entity(
    foreignKeys = [
        ForeignKey(
            entity = Account::class,
            parentColumns = ["id"],
            childColumns = ["accountId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = Statement::class,
            parentColumns = ["id"],
            childColumns = ["statementId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("accountId", "day"), Index("statementId")]
)
data class Txn(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val accountId: Long,
    val statementId: Long,
    val day: LocalDate,
    /** When a card purchase was charged, or a bank transaction's value date. */
    val chargeDay: LocalDate? = null,
    val amount: Long,
    val currency: String,
    /** The purchase's own price, when it differs from what was charged. */
    val originalAmount: Long? = null,
    val originalCurrency: String? = null,
    val description: String,
    val details: String = "",
    val reference: String = "",
    val installment: Int? = null,
    val installments: Int? = null,
    val balance: Long? = null,
    val note: String = "",
    /** The name of the `Category` the user chose; null while the app works it out. */
    val category: String? = null,
    /** What the user decided about it for the maser records; null while it's undecided. */
    val maser: MaserMark? = null
)

/** The names are stored, so they're never changed. */
enum class MaserMark {
    /** An entry was added for it. */
    Added,

    /** It's not for maser, so it isn't suggested again. */
    Ignored
}

/**
 * What the user taught about transactions of one name, see `ruleKey`. Kept here and not with the
 * app's settings, as it says where money goes and those are in Google's backup.
 */
@Entity
data class ShopRule(
    @PrimaryKey val key: String,
    /** The name of the `Category` for all of them. */
    val category: String? = null,
    /** What the user calls it in the maser records. */
    val maserName: String? = null
)

/** Which column is which in statements laid out like one the user explained; see `layoutKey`. */
@Entity
data class StatementLayout(
    @PrimaryKey val key: String,
    val kind: StatementKind,
    val columns: String
)

class FinanceConverters {
    @TypeConverter
    fun toDay(epochDay: Long?): LocalDate? = epochDay?.let(LocalDate::ofEpochDay)

    @TypeConverter
    fun fromDay(day: LocalDate?): Long? = day?.toEpochDay()
}
