package com.example.mymaser.history

import com.example.mymaser.document.LayoutLesson
import java.time.LocalDate

/** Values to open the income or donation form with. */
data class Prefill(
    val name: String,
    val amount: Double?,
    val currency: String?,
    val isDonation: Boolean,
    val isTaxOnly: Boolean = false,
    val taxCredit: Boolean = false,
    /** The quick-add note it was read from. */
    val note: QuickNote? = null,
    /** The user stated the amount, rather than the app expecting it. */
    val isStated: Boolean = false,
    /** The user stated [currency] too, rather than it being the usual or the display one. */
    val isCurrencyStated: Boolean = false
)

fun Prediction.toPrefill() = Prefill(name, amount, currency, isDonation, isTaxOnly, taxCredit)

/** A confirmed entry ready to store, with the time it happened. */
data class NewEntry(
    val name: String,
    val amount: Double,
    val currency: String,
    val isDonation: Boolean,
    val timeStamp: Long = System.currentTimeMillis(),
    val isTaxOnly: Boolean = false,
    /** How the imported document named the source, so a rename can be remembered. */
    val documentName: String? = null,
    val taxCredit: Boolean = false,
    /** The maser percentage for this income, or null for the usual one. */
    val rate: Float? = null,
    val receipt: String = "",
    val note: String = "",
    val followUp: Boolean = false,
    val remindOn: LocalDate? = null,
    /** What saving this says about the layout of the document it was read from. */
    val lesson: LayoutLesson? = null,
    /** The quick-add note it was typed as, to learn its wording. */
    val typedAs: QuickNote? = null,
    /** See `ReviewEntry.sourceId`. */
    val sourceId: Long? = null,
    /** The email it was read from, if any. */
    val emailId: String? = null
)

fun Prediction.toNewEntry() =
    NewEntry(name, amount, currency, isDonation, isTaxOnly = isTaxOnly, taxCredit = taxCredit)

fun NewEntry.toHistory(usualPercentage: Float) = History(
    timeStamp = timeStamp,
    name = name,
    amount = amount,
    isDonation = isDonation,
    maserPercentage = rate ?: usualPercentage,
    currency = currency,
    isTaxOnly = isDonation && isTaxOnly,
    taxCredit = isDonation && taxCredit,
    receipt = if (isDonation) receipt.trim() else "",
    note = note.trim(),
    followUp = followUp,
    followUpOn = remindOn?.toEpochDay()?.takeIf { followUp }
)

/** What the edit dialog can change on a stored entry. */
data class EntryEdit(
    val name: String,
    val amount: Double,
    val isTaxOnly: Boolean,
    val taxCredit: Boolean,
    val rate: Float,
    val receipt: String,
    val note: String,
    val followUp: Boolean,
    val remindOn: LocalDate? = null
)

/** The entry as it is, to change only some of it. */
fun History.toEdit() = EntryEdit(
    name,
    amount,
    isTaxOnly,
    taxCredit,
    maserPercentage,
    receipt,
    note,
    followUp,
    followUpDay
)

/**
 * The entry with [edit] applied; a donation keeps its stored rate, and income is never tax-only or a
 * credit and has no receipt number.
 */
fun History.applyEdit(edit: EntryEdit): History = copy(
    name = edit.name,
    amount = edit.amount,
    maserPercentage = if (isDonation) maserPercentage else edit.rate,
    isTaxOnly = isDonation && edit.isTaxOnly,
    taxCredit = isDonation && edit.taxCredit,
    receipt = if (isDonation) edit.receipt.trim() else "",
    note = edit.note.trim(),
    followUp = edit.followUp,
    followUpOn = edit.remindOn?.toEpochDay()?.takeIf { edit.followUp }
)

/** A quick-add note opened in the form, to learn its wording from what the user saves. */
data class QuickNote(
    val template: String,
    val amount: Double,
    /** What the form was filled in with. */
    val currency: String?,
    val namesCurrency: Boolean,
    /** What the app makes of the note without having learned it, if anything. */
    val readAs: Prefill? = null
)
