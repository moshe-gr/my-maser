package com.example.mymaser.ai

import com.example.mymaser.history.History
import com.example.mymaser.history.isMaserDonation
import com.example.mymaser.history.isTaxCreditDonation
import com.example.mymaser.history.isTaxOnlyDonation
import com.example.mymaser.history.localDate
import kotlin.math.ulp

/** Amounts are shown to the cent, so filters by amount allow for what rounding hides. */
private const val HALF_CENT = 0.005

/** Large amounts are stored less precisely than to the cent. */
private val History.slack: Double get() = maxOf(HALF_CENT, amount.ulp.toDouble())

internal fun QuerySubject.includes(entry: History): Boolean = when (this) {
    QuerySubject.Everything -> true
    QuerySubject.Income, QuerySubject.MaserFromIncome -> !entry.isDonation
    QuerySubject.Donations -> entry.isDonation
    QuerySubject.MaserDonations -> entry.isMaserDonation
    QuerySubject.TaxOnlyDonations -> entry.isTaxOnlyDonation
    QuerySubject.TaxCreditDonations -> entry.isTaxCreditDonation
}

/** Which entries a question is about, whether the phone answers it or Gemini does with a tool. */
internal data class EntryFilter(
    val range: DayRange = DayRange.ALL,
    /** An entry has to be in all of these. */
    val subjects: List<QuerySubject> = emptyList(),
    /** Any name containing it, whatever its case and quote marks. */
    val name: String? = null,
    val min: Double? = null,
    val max: Double? = null,
    /** A [receiptKey]. */
    val receipt: String? = null,
    val followUp: Boolean = false
) {
    private val nameKey = name?.let(::searchKey)

    fun select(data: ChatData): List<History> = data.entries.filter { entry ->
        entry.localDate(data.now.zone) in range && subjects.all { it.includes(entry) } &&
            (nameKey == null || searchKey(entry.name).contains(nameKey)) &&
            (min == null || entry.amount + entry.slack >= min) &&
            (max == null || entry.amount - entry.slack <= max) &&
            (receipt == null || receiptKey(entry.receipt) == receipt) &&
            (!followUp || entry.followUp)
    }
}
