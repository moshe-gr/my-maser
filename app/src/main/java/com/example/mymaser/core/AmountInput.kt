package com.example.mymaser.core

fun formatAmountInput(amount: Float): String =
    if (amount == amount.toLong().toFloat()) amount.toLong().toString() else amount.toString()

private val AMOUNT_INPUT = Regex("^\\d{0,12}\\.?\\d{0,5}$")

/** Returns the normalized text when [input] is a valid partial amount, otherwise null. */
fun sanitizeAmountInput(input: String): String? =
    input.replace(',', '.').takeIf { AMOUNT_INPUT.matches(it) }
