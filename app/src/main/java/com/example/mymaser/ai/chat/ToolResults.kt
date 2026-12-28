package com.example.mymaser.ai.chat

import com.example.mymaser.ai.chat.ToolSpecs.FOLLOW_UP
import com.example.mymaser.ai.chat.ToolSpecs.KIND_DONATION
import com.example.mymaser.ai.chat.ToolSpecs.KIND_INCOME
import com.example.mymaser.ai.chat.ToolSpecs.NOTE
import com.example.mymaser.ai.chat.ToolSpecs.RECEIPT_NUMBER
import com.example.mymaser.ai.query.ChatData
import com.example.mymaser.core.roundedToCents
import com.example.mymaser.history.History
import com.example.mymaser.history.isMaserDonation
import com.example.mymaser.history.localDate
import com.example.mymaser.history.maserDelta

// What the results of several tools share.

internal val ChatData.countedFrom: String get() = "${basis.key} pay"

internal fun ChatData.waitingNote(): Map<String, Any?> = waitingNote(waitingForRates)

internal fun waitingNote(count: Int): Map<String, Any?> = if (count > 0) {
    mapOf("entries_left_out_waiting_for_exchange_rates" to count)
} else {
    emptyMap()
}

internal fun History.row(data: ChatData): Map<String, Any?> = buildMap {
    put("id", id)
    put("date", localDate(data.now.zone).toString())
    put("kind", if (isDonation) KIND_DONATION else KIND_INCOME)
    put("name", name.trim())
    put("amount", round(amount))
    data.storedById[id]?.takeIf { it.currency != currency }?.let {
        put("logged_amount", round(it.amount))
        put("logged_currency", it.currency)
    }
    if (isDonation) {
        put("counts_toward_maser", isMaserDonation)
        put("tax_credit", taxCredit)
        if (receipt.isNotBlank()) put(RECEIPT_NUMBER, receipt)
    } else {
        put("maser_created", round(maserDelta))
    }
    if (note.isNotBlank()) put(NOTE, note)
    if (followUp) put(FOLLOW_UP, true)
}

internal fun List<History>.total() = round(sumOf { it.amount })

internal fun noteIf(needed: Boolean, note: () -> String): Map<String, Any?> =
    if (needed) mapOf("note" to note()) else emptyMap()

internal fun round(value: Double): Double = value.roundedToCents().toDouble()
