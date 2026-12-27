package com.example.mymaser.gui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.VolunteerActivism
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.mymaser.R
import com.example.mymaser.gui.label
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews
import com.example.mymaser.preferences.CHOMESH_PERCENTAGE
import com.example.mymaser.preferences.formatPercentage
import com.example.mymaser.preferences.incomeRateOptions
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** Connected buttons for choosing one of a short, fixed set of options. */
@Composable
fun <T> SegmentedChoice(
    options: List<Pair<T, String>>,
    selected: T?,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    maxLines: Int = 1,
    iconOf: ((T) -> ImageVector)? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)
    ) {
        options.forEachIndexed { index, [value, label] ->
            val isSelected = value == selected
            ToggleButton(
                checked = isSelected,
                onCheckedChange = { onSelect(value) },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .semantics {
                        role = Role.RadioButton
                        this.selected = isSelected
                    },
                icon = iconOf?.let { { Icon(it(value), contentDescription = null) } },
                shapes = when (index) {
                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    options.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
            ) {
                Text(label, maxLines = maxLines, textAlign = TextAlign.Center)
            }
        }
    }
}

/** Switches the add form between income and donation. */
@Composable
fun EntryTypeSelector(isDonation: Boolean, onChange: (Boolean) -> Unit) {
    SegmentedChoice(
        options = listOf(
            false to stringResource(R.string.income),
            true to stringResource(R.string.donation)
        ),
        selected = isDonation,
        onSelect = onChange,
        maxLines = LABEL_LINES,
        iconOf = { donation ->
            if (donation) Icons.Filled.VolunteerActivism else Icons.Filled.AccountBalanceWallet
        }
    )
}

/** Chooses whether a donation comes out of maser or is kept only for tax receipts. */
@Composable
fun DonationTypeSelector(isTaxOnly: Boolean, onChange: (Boolean) -> Unit) {
    SegmentedChoice(
        options = listOf(
            false to stringResource(R.string.donation_type_maser),
            true to stringResource(R.string.donation_type_tax_only)
        ),
        selected = isTaxOnly,
        onSelect = onChange,
        maxLines = LABEL_LINES
    )
}

/** The rate one income is counted at, e.g. chomesh for a single income on top of the usual maser. */
@Composable
fun IncomeRateSelector(rate: Float, usualRate: Float, onChange: (Float) -> Unit) {
    val rates = incomeRateOptions(usualRate).let { if (rate in it) it else (it + rate).sorted() }
    SegmentedChoice(
        options = rates.map { option ->
            option to stringResource(
                if (option ==
                    CHOMESH_PERCENTAGE
                ) {
                    R.string.income_rate_chomesh
                } else {
                    R.string.income_rate_maser
                },
                formatPercentage(option)
            )
        },
        selected = rate,
        onSelect = onChange,
        maxLines = LABEL_LINES
    )
}

private const val LABEL_LINES = 2

/** A title/subtitle row with an optional trailing control. */
@Composable
fun ControlRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailing: @Composable (() -> Unit)? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            subtitle?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(16.dp))
            trailing()
        }
    }
}

@Composable
fun SwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    subtitle: String? = null
) {
    ControlRow(
        title = title,
        subtitle = subtitle,
        modifier = Modifier.toggleable(
            value = checked,
            role = Role.Switch,
            onValueChange = onCheckedChange
        )
    ) {
        Switch(checked = checked, onCheckedChange = null)
    }
}

/** Free text to remember about an entry; it can run over a few lines. */
@Composable
fun NoteField(value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(stringResource(R.string.note_label)) },
        maxLines = NOTE_LINES,
        shape = MaterialTheme.shapes.small,
        modifier = modifier
    )
}

private const val NOTE_LINES = 4

/** Marks an entry as one the user still has something to do about. */
@Composable
fun FollowUpSwitch(checked: Boolean, onChange: (Boolean) -> Unit) {
    SwitchRow(
        title = stringResource(R.string.follow_up_tag),
        subtitle = stringResource(R.string.follow_up_hint),
        checked = checked,
        onCheckedChange = onChange
    )
}

/** The day to be reminded about a marked entry, if the user chose one. */
@Composable
fun ReminderDayRow(day: LocalDate?, onChange: (LocalDate?) -> Unit) {
    var picking by rememberSaveable { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { picking = true }, Modifier.weight(1f, fill = false)) {
            Icon(Icons.Outlined.NotificationsActive, null, Modifier.size(18.dp))
            Text(
                if (day == null) {
                    stringResource(R.string.reminder_day_choose)
                } else {
                    stringResource(R.string.reminder_day, day.label())
                },
                Modifier.padding(start = 8.dp)
            )
        }
        if (day != null) {
            IconButton(onClick = { onChange(null) }) {
                Icon(Icons.Filled.Close, stringResource(R.string.reminder_day_remove))
            }
        }
    }
    if (picking) {
        ReminderDayPicker(
            day = day,
            onPick = {
                picking = false
                onChange(it)
            },
            onDismiss = { picking = false }
        )
    }
}

@Composable
internal fun ReminderDayPicker(
    day: LocalDate?,
    onPick: (LocalDate) -> Unit,
    onDismiss: () -> Unit
) {
    // Today's reminders may have been sent already.
    val tomorrow = rememberToday().plusDays(1)
    DayPicker(day, from = tomorrow, until = LocalDate.MAX, onPick, onDismiss)
}

/** Starts at [day], or at the nearest one that can be chosen. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DayPicker(
    day: LocalDate?,
    from: LocalDate,
    until: LocalDate,
    onPick: (LocalDate) -> Unit,
    onDismiss: () -> Unit
) {
    val state = rememberDatePickerState(
        initialSelectedDateMillis = (day ?: from).coerceIn(from, until).pickerMillis(),
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) =
                utcTimeMillis.pickedDay() in from..until

            override fun isSelectableYear(year: Int) = year in from.year..until.year
        }
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = { state.selectedDateMillis?.let { onPick(it.pickedDay()) } },
                enabled = state.selectedDateMillis != null
            ) { Text(stringResource(R.string.save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        }
    ) { DatePicker(state, Modifier.verticalScroll(rememberScrollState())) }
}

@ScreenPreviews
@Composable
private fun ReminderDayRowPreview() {
    MaserPreview { ReminderDayRow(LocalDate.of(2026, 9, 14), onChange = {}) }
}

/** The date picker works in UTC days. */
private fun LocalDate.pickerMillis() = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

private fun Long.pickedDay(): LocalDate =
    Instant.ofEpochMilli(this).atZone(ZoneOffset.UTC).toLocalDate()

/** Whether a donation counts for the section 46 tax credit. */
@Composable
fun TaxCreditSwitch(
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    label: String = stringResource(R.string.tax_credit_switch)
) {
    SwitchRow(title = label, checked = checked, onCheckedChange = onChange)
}
