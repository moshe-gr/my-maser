package com.example.mymaser.gui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.mymaser.gui.components.EntryForm
import com.example.mymaser.gui.components.EntryTypeSelector
import com.example.mymaser.gui.components.rememberAmountInput
import com.example.mymaser.gui.viewmodels.EntryFormViewModel
import com.example.mymaser.history.History

/** The add form. Switching between income and donation keeps the amount; names differ, so those start over. */
@Composable
internal fun AddEntryScreen(
    isDonation: Boolean,
    onTypeChange: (Boolean) -> Unit,
    viewModel: EntryFormViewModel,
    navigationViewModel: NavigationViewModel,
    maserPercentage: Float,
    lastEntry: History?,
    onSaved: () -> Unit,
    importButton: @Composable () -> Unit
) {
    val prefill by navigationViewModel.prefill.collectAsStateWithLifecycle()
    val namesFlow = if (isDonation) viewModel.donationNames else viewModel.incomeNames
    val names by namesFlow.collectAsStateWithLifecycle()
    val amountInput = rememberAmountInput()

    key(isDonation) {
        EntryForm(
            isDonation = isDonation,
            names = names,
            lastEntry = lastEntry,
            onSuggestionPicked = { viewModel.suggestedAmount(it, isDonation) },
            onSave = {
                viewModel.save(it)
                onSaved()
            },
            amountInput = amountInput,
            maserPercentage = maserPercentage,
            taxCreditFor = viewModel::lastTaxCredit,
            prefill = prefill,
            onPrefillConsumed = navigationViewModel::consumePrefill,
            onCheck = viewModel::check,
            header = {
                EntryTypeSelector(isDonation = isDonation, onChange = onTypeChange)
                importButton()
            }
        )
    }
}
