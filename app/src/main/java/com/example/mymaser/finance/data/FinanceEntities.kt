package com.example.mymaser.finance.data

import androidx.room3.ColumnInfo
import androidx.room3.ColumnTypeConverter
import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Index
import androidx.room3.PrimaryKey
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
    /** The id of the `History` entry added for it. The user may have deleted that since. */
    val maserEntry: Int? = null,
    /** The user said it's not for maser, so it isn't suggested again. */
    @ColumnInfo(defaultValue = "0") val isNotMaser: Boolean = false
)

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

/** The most the user means to spend on a category in a month. */
@Entity
data class Budget(
    /** The name of the `Category`. */
    @PrimaryKey val category: String,
    val amount: Long,
    val currency: String
)

/** Something the user saves for. The money itself is in an account, so it's no part of a total. */
@Entity
data class Goal(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val target: Long,
    val saved: Long = 0,
    val currency: String,
    val byDay: LocalDate? = null
)

/** What a [Holding] is. Stored by name, so a rename needs a migration. */
enum class HoldingKind(val isOwed: Boolean = false) {
    Savings,
    StudyFund,
    Pension,
    Investment,
    Property,
    Cash,
    OtherOwned,
    Mortgage(isOwed = true),
    Loan(isOwed = true),
    OtherOwed(isOwed = true)
}

/**
 * Something owned or owed that no bank statement here tells of. The user types what it comes to, or
 * imports a loan's papers.
 */
@Entity
data class Holding(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: HoldingKind,
    val name: String,
    val currency: String,
    /** Of a loan's own number, to know it when another paper of it comes. */
    val lastDigits: String? = null,
    /**
     * The person whose it is, as only the user can tell. This and the others below are null when
     * nothing said them, and empty when the user says there's none.
     */
    val owner: String? = null,
    /** The bank or fund company. */
    val institution: String? = null,
    /** The mortgage a track is of, or a group of the user's own. */
    val partOf: String? = null
)

/** What a [Holding] came to on a day, never negative: its kind says whether it's owed. */
@Entity(
    primaryKeys = ["holdingId", "day"],
    foreignKeys = [
        ForeignKey(
            entity = Holding::class,
            parentColumns = ["id"],
            childColumns = ["holdingId"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class BalancePoint(val holdingId: Long, val day: LocalDate, val amount: Long)

/** How a loan is paid back, to estimate when it ends. */
@Entity(
    foreignKeys = [
        ForeignKey(
            entity = Holding::class,
            parentColumns = ["id"],
            childColumns = ["holdingId"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class LoanTerms(
    @PrimaryKey val holdingId: Long,
    /** Each month. */
    val payment: Long,
    /** In thousandths of a percent, so 4.25% is 4250. */
    val yearlyRate: Int
)

/** What a loan's papers say of it beside how it's paid back. What they don't say is null. */
@Entity(
    foreignKeys = [
        ForeignKey(
            entity = Holding::class,
            parentColumns = ["id"],
            childColumns = ["holdingId"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class LoanDetails(
    @PrimaryKey val holdingId: Long,
    /** What was lent at first. */
    val borrowed: Long? = null,
    val lastDay: LocalDate? = null,
    /** When its interest is next set again. */
    val nextRateDay: LocalDate? = null,
    /** Goes by an index or the prime rate. */
    val isLinked: Boolean = false
) {
    val isEmpty: Boolean
        get() = borrowed == null && lastDay == null && nextRateDay == null && !isLinked

    /** With what [older] says that this doesn't. */
    fun over(older: LoanDetails?): LoanDetails = copy(
        borrowed = borrowed ?: older?.borrowed,
        lastDay = lastDay ?: older?.lastDay,
        nextRateDay = nextRateDay ?: older?.nextRateDay,
        // Many papers don't say it, and what was linked once stays so.
        isLinked = isLinked || older?.isLinked == true
    )
}

/** Tells that a loan's balance goes down by its [LoanPayment]s. */
@Entity(
    foreignKeys = [
        ForeignKey(
            entity = Holding::class,
            parentColumns = ["id"],
            childColumns = ["holdingId"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class LoanPlan(
    @PrimaryKey val holdingId: Long,
    /** What's owed before the first of the payments. */
    val opening: Long,
    /** Worked out here for equal payments, and not printed on a schedule. */
    val isCalculated: Boolean,
    /** Goes by an index or the prime rate, so what's ahead will be different. */
    val isLinked: Boolean
)

/** A payment of a [LoanPlan], made already or still ahead. */
@Entity(
    primaryKeys = ["holdingId", "day"],
    foreignKeys = [
        ForeignKey(
            entity = LoanPlan::class,
            parentColumns = ["holdingId"],
            childColumns = ["holdingId"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class LoanPayment(
    val holdingId: Long,
    val day: LocalDate,
    val payment: Long,
    /** The part of [payment] that isn't taken off the loan. */
    val interest: Long,
    /** What's owed after it. */
    val balance: Long
)

/** What a payslip says. What it doesn't, or what couldn't be read, is null. */
@Entity
data class Payslip(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val employer: String,
    /** The first day of the month it's for. */
    val month: LocalDate,
    val currency: String,
    val gross: Long,
    val net: Long,
    val incomeTax: Long? = null,
    val nationalInsurance: Long? = null,
    val healthTax: Long? = null,
    /** The person whose pay it is, as only the user can tell; as [Holding.owner]. */
    val owner: String? = null
)

/** Stored by name, so a rename needs a migration. */
enum class DepositKind { Pension, StudyFund }

/** What was paid into a fund with a [Payslip]. It says nothing of what the fund is worth. */
@Entity(
    foreignKeys = [
        ForeignKey(
            entity = Payslip::class,
            parentColumns = ["id"],
            childColumns = ["payslipId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("payslipId")]
)
data class PayDeposit(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val payslipId: Long,
    val kind: DepositKind,
    /** As the payslip calls it, if it does. */
    val fund: String = "",
    /** Taken off the pay. */
    val employee: Long,
    /** Paid by the employer on top of it. */
    val employer: Long,
    val severance: Long
)

/**
 * Which fund a payslip's deposits go into, by the user: a payslip hardly says it. The names are by
 * their `labelKey`, as each payslip may write them a little differently, and empty for none.
 */
@Entity(
    primaryKeys = ["kind", "fund", "employer", "owner", "currency"],
    foreignKeys = [
        ForeignKey(
            entity = Holding::class,
            parentColumns = ["id"],
            childColumns = ["holdingId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("holdingId")]
)
data class FundLink(
    val kind: DepositKind,
    val fund: String,
    val employer: String,
    val owner: String,
    val currency: String,
    /** Null for one that's in none of those there are. */
    val holdingId: Long?
)

/**
 * One more thing a document says, which the app only shows: totals go by the other tables. It's of
 * just one statement, transaction, holding or payslip, and is deleted with it.
 */
@Entity(
    foreignKeys = [
        ForeignKey(
            entity = Statement::class,
            parentColumns = ["id"],
            childColumns = ["statementId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = Txn::class,
            parentColumns = ["id"],
            childColumns = ["txnId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = Holding::class,
            parentColumns = ["id"],
            childColumns = ["holdingId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = Payslip::class,
            parentColumns = ["id"],
            childColumns = ["payslipId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("statementId"), Index("txnId"), Index("holdingId"), Index("payslipId")]
)
data class DocumentDetail(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val statementId: Long? = null,
    val txnId: Long? = null,
    val holdingId: Long? = null,
    val payslipId: Long? = null,
    /** The list it's in by its name in the format, or empty when it's in none. */
    val section: String = "",
    /** Its place in that list, which others of the same thing share. */
    val item: Int = 0,
    /** By its name in the format. */
    val field: String,
    /** As the format writes it, such as `2026-12-01` or `1000.00`. */
    val value: String
)

class FinanceConverters {
    @ColumnTypeConverter
    fun toDay(epochDay: Long?): LocalDate? = epochDay?.let(LocalDate::ofEpochDay)

    @ColumnTypeConverter
    fun fromDay(day: LocalDate?): Long? = day?.toEpochDay()
}
