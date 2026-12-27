package com.example.mymaser.history

import com.example.mymaser.core.isSameAmount
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/** Something worth doing now, worked out from the user's own entries. Home shows it as a card. */
sealed interface NextStep {
    /** What dismissing it remembers, so it's back only when there's something new to say. */
    val key: String

    /** Income came in and maser is [owed]; [usual] are donations that fit in it. */
    data class GiveMaser(
        val owed: Double,
        val currency: String,
        val usual: List<Prefill>,
        val incomeId: Int
    ) : NextStep {
        override val key = "give|$incomeId"
    }

    /** A regular entry that never came, too late by now for a card of what's due. */
    data class Missed(val prediction: Prediction) : NextStep {
        override val key = prediction.key
    }

    /** The last regular entry of a source isn't the [usual] amount. */
    data class AmountChanged(val entry: History, val usual: Double) : NextStep {
        override val key = "amount|${entry.id}"
    }

    /** Donations for the tax credit have no receipt number, though the user saves those. */
    data class ReceiptsMissing(val latestId: Int) : NextStep {
        override val key = "$RECEIPTS|$latestId"
    }
}

/** What the next steps are worked out from. */
data class NextStepInput(
    /** Entries as stored, each in its own currency. */
    val stored: List<History>,
    val balance: Double,
    val currency: String,
    /** False while the balance still misses entries that wait for an exchange rate. */
    val balanceKnown: Boolean,
    val dismissedPredictions: Set<String>,
    val dismissedSteps: Set<String>,
    val now: ZonedDateTime
)

private const val MAX_STEPS = 2

private const val MIN_OWED = 1.0

/** Adding up leaves the balance off by a hair, which mustn't hide a donation of just as much. */
private const val HALF_CENT = 0.005

private const val INCOME_DAYS = 7L
private const val MAX_USUAL = 3
private const val USUAL_MIN_ENTRIES = 3
private const val USUAL_DAYS = 365L

private const val CHANGED_DAYS = 14L

/** An amount kept this many times in a row before the last one is a regular one. */
private const val SAME_BEFORE = 3

private const val RECEIPT_DAYS = 30L

/** At most two next steps, the most useful first, without any the user dismissed. */
fun nextSteps(input: NextStepInput): List<NextStep> {
    val due = predictDueEntries(input.stored, input.dismissedPredictions, input.now)
        .map { it.isDonation to nameKey(it.name) }.toSet()
    return listOfNotNull(
        input.giveMaser(due),
        input.missed(due),
        input.amountChanged(),
        input.receiptsMissing()
    ).filterNot { it.key in input.dismissedSteps }.take(MAX_STEPS)
}

private fun NextStepInput.daysAgo(entry: History): Long =
    ChronoUnit.DAYS.between(entry.localDate(now.zone), now.toLocalDate())

/** [due] sources have a card of their own already. */
private fun NextStepInput.giveMaser(due: Set<Pair<Boolean, String>>): NextStep? {
    if (!balanceKnown || balance < MIN_OWED - HALF_CENT) return null
    val income = stored.filter { !it.isDonation && daysAgo(it) in 0..INCOME_DAYS }
        .maxByOrNull { it.timeStamp } ?: return null
    val thisMonth = YearMonth.from(now)
    // Given today, these would still be expected on their usual day.
    val ahead = expectedEntries(stored, dismissedPredictions, now, listOf(thisMonth))
        .filter { it.daysUntil(now.toLocalDate()) > EARLY_LOG_DAYS }
        .map { it.isDonation to nameKey(it.name) }.toSet()
    val sources = stored.filter { it.isMaserDonation && daysAgo(it) in 0..USUAL_DAYS }
        .bySource()
        .filter { [source, entries] ->
            source !in due && source !in ahead && entries.size >= USUAL_MIN_ENTRIES &&
                entries.none { YearMonth.from(it.localDate(now.zone)) == thisMonth }
        }
        .values
        .sortedWith(
            compareByDescending<List<History>> { it.size }
                .thenByDescending { entries -> entries.maxOf { it.timeStamp } }
        )
    var left = balance
    val usual = mutableListOf<Prefill>()
    for (entries in sources) {
        if (usual.size == MAX_USUAL) break
        val latest = entries.maxBy { it.timeStamp }
        val amount = suggestAmount(entries, latest.name, isDonation = true, now) ?: continue
        // Never more than is owed, which can only be told in the balance's own currency.
        if (amount.currency != currency || amount.amount > left + HALF_CENT) continue
        left -= amount.amount
        usual += Prefill(
            name = latest.name.trim(),
            amount = amount.amount,
            currency = amount.currency,
            isDonation = true,
            taxCredit = latest.taxCredit
        )
    }
    if (usual.isEmpty()) return null
    return NextStep.GiveMaser(balance, currency, usual, income.id)
}

private fun NextStepInput.missed(due: Set<Pair<Boolean, String>>): NextStep? {
    val today = now.toLocalDate()
    val month = YearMonth.from(today)
    return expectedEntries(stored, dismissedPredictions, now, listOf(month.minusMonths(1), month))
        .lastOrNull {
            it.daysUntil(today) < -LATE_LOG_DAYS && (it.isDonation to nameKey(it.name)) !in due
        }
        ?.let { NextStep.Missed(it) }
}

private fun NextStepInput.amountChanged(): NextStep? = stored.bySource().values
    .flatMap { detectRecurrences(it, now) }
    .mapNotNull { recurrence ->
        val sorted = recurrence.entries.sortedByDescending { it.timeStamp }
        val last = sorted.first()
        val before = sorted.drop(1).take(SAME_BEFORE)
        val usual = before.firstOrNull()?.amount
        val isChanged = before.size == SAME_BEFORE && usual != null &&
            before.all { it.currency == last.currency && isSameAmount(it.amount, usual) } &&
            !isSameAmount(last.amount, usual) &&
            daysAgo(last) in 0..CHANGED_DAYS && recurrence.isRegular(last, now.zone)
        if (isChanged) NextStep.AmountChanged(last, usual) else null
    }
    .filterNot { it.key in dismissedSteps }
    .maxByOrNull { it.entry.timeStamp }

/** Whether [entry] is the only one for some month's usual day; otherwise it's an extra one. */
private fun Recurrence.isRegular(entry: History, zone: ZoneId): Boolean {
    val day = entry.localDate(zone)
    val others = entries.filter { it.id != entry.id }.map { it.localDate(zone) }
    return (-1L..1L).map { YearMonth.from(day).plusMonths(it).atDayClamped(typicalDay) }
        .any { listOf(day).hasEntryFor(it) && !others.hasEntryFor(it) }
}

private fun NextStepInput.receiptsMissing(): NextStep? {
    // Someone who saves no receipt numbers doesn't miss any.
    if (stored.none { it.receipt.isNotBlank() }) return null
    val earliest = LocalDate.of(now.year - 1, 1, 1)
    return stored.filter {
        it.isMissingReceipt && daysAgo(it) > RECEIPT_DAYS &&
            !it.localDate(now.zone).isBefore(earliest)
    }.maxOfOrNull { it.id }?.let { NextStep.ReceiptsMissing(it) }
}

private const val RECEIPTS = "receipts"
private const val MAX_DISMISSED = 30

/**
 * The [dismissed] steps still worth keeping, and [key]. Only the latest of each kind are, as those
 * of older entries hardly ever return. All those for receipts are, since filling in the latest one
 * leaves an older one the latest.
 */
fun dismissing(dismissed: Set<String>, key: String): Set<String> =
    (dismissed - key).groupBy { it.substringBefore('|') }
        .flatMapTo(mutableSetOf(key)) { [kind, steps] ->
            if (kind == RECEIPTS) return@flatMapTo steps
            steps.sortedByDescending { it.substringAfterLast('|').toIntOrNull() ?: 0 }
                .take(MAX_DISMISSED)
        }
