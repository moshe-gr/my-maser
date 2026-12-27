package com.example.mymaser.history

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.PrimaryKey
import com.example.mymaser.currency.DEFAULT_CURRENCY
import com.example.mymaser.preferences.DEFAULT_MASER_PERCENTAGE
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

@Entity
data class History(
    @PrimaryKey(autoGenerate = true)
    val id: Int = 0,
    val timeStamp: Long = 0,
    val name: String = "",
    val amount: Double = 0.0,
    val isDonation: Boolean = false,
    /** The percentage in force when the entry was saved, so later edits reverse exactly what it added. */
    @ColumnInfo(defaultValue = "10")
    val maserPercentage: Float = DEFAULT_MASER_PERCENTAGE,
    /** ISO 4217 code of [amount]; entries keep their original currency and are converted for display. */
    @ColumnInfo(defaultValue = DEFAULT_CURRENCY)
    val currency: String = DEFAULT_CURRENCY,
    /** A donation kept for tax receipts that doesn't reduce the maser balance. */
    @ColumnInfo(defaultValue = "0")
    val isTaxOnly: Boolean = false,
    /** A donation the user says counts for the section 46 tax credit. */
    @ColumnInfo(defaultValue = "0")
    val taxCredit: Boolean = false,
    /** The number on a donation's receipt, as printed; empty when it isn't known. */
    @ColumnInfo(defaultValue = "")
    val receipt: String = "",
    /** Anything the user wants to remember about the entry. */
    @ColumnInfo(defaultValue = "")
    val note: String = "",
    /** Something is still to be done about it, such as asking the tax authority why it's missing. */
    @ColumnInfo(defaultValue = "0")
    val followUp: Boolean = false,
    /** The day to be reminded about a [followUp] entry, as an epoch day; null for no certain day. */
    val followUpOn: Long? = null
)

val History.followUpDay: LocalDate? get() = followUpOn?.let(LocalDate::ofEpochDay)

fun History.localDate(zone: ZoneId): LocalDate =
    Instant.ofEpochMilli(timeStamp).atZone(zone).toLocalDate()
