package com.example.mymaser.history

/** Values to open the income or donation form with. */
data class Prefill(
    val name: String,
    val amount: Float?,
    val currency: String?,
    val isDonation: Boolean,
    val isTaxOnly: Boolean = false,
    val taxCredit: Boolean = false
)

fun Prediction.toPrefill() = Prefill(name, amount, currency, isDonation, isTaxOnly, taxCredit)

/** A confirmed entry ready to store, with the time it happened. */
data class NewEntry(
    val name: String,
    val amount: Float,
    val currency: String,
    val isDonation: Boolean,
    val timeStamp: Long = System.currentTimeMillis(),
    val isTaxOnly: Boolean = false,
    /** How the imported document named the source, so a rename can be remembered. */
    val documentName: String? = null,
    val taxCredit: Boolean = false,
    /** The maser percentage for this income, or null for the usual one. */
    val rate: Float? = null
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
    taxCredit = isDonation && taxCredit
)

/** What the edit dialog can change on a stored entry. */
data class EntryEdit(
    val name: String,
    val amount: Float,
    val isTaxOnly: Boolean,
    val taxCredit: Boolean,
    val rate: Float
)

/** The entry with [edit] applied; a donation keeps its stored rate, and income is never tax-only or a credit. */
fun History.applyEdit(edit: EntryEdit): History = copy(
    name = edit.name,
    amount = edit.amount,
    maserPercentage = if (isDonation) maserPercentage else edit.rate,
    isTaxOnly = isDonation && edit.isTaxOnly,
    taxCredit = isDonation && edit.taxCredit
)
