package com.example.mymaser.gui.screens

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.example.mymaser.R
import com.example.mymaser.gui.components.monthYearLabel
import com.example.mymaser.history.HistoryQuery
import com.example.mymaser.history.TimeFilter
import com.example.mymaser.history.TypeFilter
import java.time.YearMonth

@StringRes
internal fun TypeFilter.labelRes() = when (this) {
    TypeFilter.All -> R.string.filter_all
    TypeFilter.Income -> R.string.incomes
    TypeFilter.Donations -> R.string.donations
    TypeFilter.TaxOnly -> R.string.filter_tax_only
    TypeFilter.FollowUp -> R.string.follow_up_tag
    TypeFilter.NoReceipt -> R.string.filter_no_receipt
}

@StringRes
private fun TimeFilter.labelRes() = when (this) {
    TimeFilter.AllTime -> R.string.filter_all_time
    TimeFilter.Today -> R.string.today
    TimeFilter.ThisWeek -> R.string.this_week
    TimeFilter.ThisMonth -> R.string.this_month
    TimeFilter.ThisYear -> R.string.this_year
    TimeFilter.LastYear -> R.string.filter_last_year
    TimeFilter.SpecificMonth -> R.string.filter_specific_month
    TimeFilter.SpecificYear -> R.string.filter_specific_year
}

@Composable
internal fun SearchField(
    value: String,
    hint: String = stringResource(R.string.search_hint),
    onValueChange: (String) -> Unit
) {
    val focusManager = LocalFocusManager.current
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        placeholder = { Text(hint) },
        leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
        trailingIcon = if (value.isNotEmpty()) {
            {
                IconButton(onClick = { onValueChange("") }) {
                    Icon(
                        Icons.Filled.Clear,
                        contentDescription = stringResource(R.string.clear_search)
                    )
                }
            }
        } else {
            null
        },
        singleLine = true,
        shape = CircleShape,
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = MaterialTheme.colorScheme.surface,
            unfocusedContainerColor = MaterialTheme.colorScheme.surface,
            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
        ),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
    )
}

private enum class TimeMenuLevel { Root, Months, Years }

/** The time filter, with a second menu level for picking one month or year. */
@Composable
internal fun TimeFilterChip(
    query: HistoryQuery,
    availableMonths: List<YearMonth>,
    availableYears: List<Int>,
    onSelect: (TimeFilter, YearMonth?, Int?) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    var level by remember { mutableStateOf(TimeMenuLevel.Root) }
    val label = when {
        query.time == TimeFilter.SpecificMonth && query.month != null ->
            query.month.monthYearLabel()

        query.time == TimeFilter.SpecificYear && query.year != null -> query.year.toString()

        else -> stringResource(query.time.labelRes())
    }

    fun choose(time: TimeFilter, month: YearMonth? = null, year: Int? = null) {
        onSelect(time, month, year)
        expanded = false
    }

    Box {
        FilterChip(
            selected = query.time != TimeFilter.AllTime,
            onClick = {
                level = TimeMenuLevel.Root
                expanded = true
            },
            label = { Text(label) },
            trailingIcon = {
                Icon(
                    Icons.Filled.ArrowDropDown,
                    contentDescription = null,
                    modifier = Modifier.size(FilterChipDefaults.IconSize)
                )
            }
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            if (level != TimeMenuLevel.Root) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.back)) },
                    leadingIcon = {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                    },
                    onClick = { level = TimeMenuLevel.Root }
                )
            }
            when (level) {
                TimeMenuLevel.Root -> TimeFilter.entries.forEach { option ->
                    MenuOption(
                        text = stringResource(option.labelRes()),
                        selected = query.time == option,
                        onClick = {
                            when (option) {
                                TimeFilter.SpecificMonth -> level = TimeMenuLevel.Months
                                TimeFilter.SpecificYear -> level = TimeMenuLevel.Years
                                else -> choose(option)
                            }
                        }
                    )
                }

                TimeMenuLevel.Months -> availableMonths.forEach { month ->
                    MenuOption(
                        text = month.monthYearLabel(),
                        selected = query.time == TimeFilter.SpecificMonth && query.month == month,
                        onClick = { choose(TimeFilter.SpecificMonth, month = month) }
                    )
                }

                TimeMenuLevel.Years -> availableYears.forEach { year ->
                    MenuOption(
                        text = year.toString(),
                        selected = query.time == TimeFilter.SpecificYear && query.year == year,
                        onClick = { choose(TimeFilter.SpecificYear, year = year) }
                    )
                }
            }
        }
    }
}

@Composable
private fun MenuOption(text: String, selected: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(text) },
        onClick = onClick,
        trailingIcon = if (selected) {
            { Icon(Icons.Filled.Check, contentDescription = null) }
        } else {
            null
        }
    )
}
