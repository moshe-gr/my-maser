package com.example.mymaser.ai.query

import com.example.mymaser.ai.review.aliasKey
import com.example.mymaser.history.DisplayHistory
import com.example.mymaser.history.History
import com.example.mymaser.history.YearEndForecast
import com.example.mymaser.history.predictionKey
import com.example.mymaser.preferences.DEFAULT_MASER_PERCENTAGE
import com.example.mymaser.preferences.MaserBasis
import java.time.ZonedDateTime

/**
 * What the chat may look at: entries already converted to [currency], and the figures Home shows.
 * Only totals and the entries a question is about, filtered or matched on the phone, are sent.
 */
data class ChatData(
    val entries: List<History>,
    val currency: String,
    val balance: Double,
    val forecast: YearEndForecast?,
    val now: ZonedDateTime,
    /** The entries in shekels, the currency section 46 amounts and tax reports are in. */
    val shekelEntries: List<History>,
    /** The entries as stored, each in its own currency, which is what changes apply to. */
    val stored: List<History> = entries,
    /** The entries in the currency of a document that isn't in the one shown. */
    val inCurrency: (String) -> DisplayHistory = { DisplayHistory(emptyList(), 0) },
    /** The user's renames of document names, see [aliasKey]. */
    val aliases: Map<String, String> = emptyMap(),
    val maserPercentage: Float = DEFAULT_MASER_PERCENTAGE,
    val basis: MaserBasis = MaserBasis.Net,
    val claimedTaxYears: Set<Int> = emptySet(),
    /** Entries in other currencies left out of [entries] until their exchange rates arrive. */
    val waitingForRates: Int = 0,
    /** The same for [shekelEntries]. */
    val shekelsWaitingForRates: Int = 0,
    /** Expected recurring entries the user skipped, by [predictionKey]. */
    val dismissedPredictions: Set<String> = emptySet()
) {
    val storedById: Map<Int, History> by lazy { stored.associateBy { it.id } }
}
