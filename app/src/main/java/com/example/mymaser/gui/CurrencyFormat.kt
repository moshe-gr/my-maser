package com.example.mymaser.gui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import com.example.mymaser.currency.DEFAULT_CURRENCY
import com.example.mymaser.currency.formatCurrency
import com.example.mymaser.currency.formatSignedCurrency

/** ISO 4217 code of the currency amounts are shown in. */
val LocalDisplayCurrency = staticCompositionLocalOf { DEFAULT_CURRENCY }

@Composable
fun formatCurrency(amount: Double, trimWholeDecimals: Boolean = false): String =
    formatCurrency(amount, trimWholeDecimals, LocalDisplayCurrency.current)

@Composable
fun formatSignedCurrency(amount: Double, isNegative: Boolean): String =
    formatSignedCurrency(amount, isNegative, LocalDisplayCurrency.current)
