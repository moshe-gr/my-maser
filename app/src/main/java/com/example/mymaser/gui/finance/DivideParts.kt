package com.example.mymaser.gui.finance

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.mymaser.R
import com.example.mymaser.currency.formatPercent
import com.example.mymaser.finance.domain.DivideBy
import com.example.mymaser.finance.domain.Division
import com.example.mymaser.gui.components.ChipRow
import com.example.mymaser.gui.components.Note
import com.example.mymaser.gui.components.SectionHeader
import com.example.mymaser.gui.components.isolated
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews
import com.example.mymaser.gui.theme.tabular

private fun DivideBy.labelRes(): Int = when (this) {
    DivideBy.Owner -> R.string.finance_divide_owner
    DivideBy.Institution -> R.string.finance_divide_institution
    DivideBy.Mortgage -> R.string.finance_divide_mortgage
    DivideBy.Employer -> R.string.finance_divide_employer
}

/** What a page is divided by, which tapping again takes off. [order] goes before it. */
@Composable
internal fun DivideRow(
    options: List<DivideBy>,
    chosen: DivideBy?,
    onChoose: (DivideBy?) -> Unit,
    order: @Composable RowScope.() -> Unit = {}
) = ChipRow {
    order()
    options.forEach { by ->
        FilterChip(
            selected = by == chosen,
            onClick = { onChoose(by.takeIf { it != chosen }) },
            label = { Text(stringResource(by.labelRes())) }
        )
    }
}

/** The first of [names] is how it's sorted until another is chosen. */
@Composable
internal fun <T : Any> OrderChip(names: Map<T, String>, chosen: T, onChoose: (T) -> Unit) =
    MenuChip(
        chosen.takeIf { it != names.keys.first() },
        names.keys.toList(),
        stringResource(R.string.finance_order),
        label = names::getValue,
        onChoose = onChoose
    )

/** What the things of [division] have in common, or that it isn't known. */
@Composable
internal fun Division<*>.title(by: DivideBy): String = name?.let(::isolated) ?: stringResource(
    if (by == DivideBy.Mortgage) {
        R.string.finance_divide_no_mortgage
    } else {
        R.string.finance_divide_unset
    }
)

/** With what they come to and their part of all, unless the only row under it says the same. */
@Composable
internal fun DivisionHeader(title: String, division: Division<*>, currency: String) {
    val hasSum = division.unconverted == 0
    SectionHeader(title) {
        val about = listOfNotNull(
            formatMinor(division.amount, currency).takeIf { hasSum && division.items.size > 1 },
            division.share?.let { formatPercent(it) }
        )
        if (about.isNotEmpty()) {
            Text(
                about.joinToString(" · ") { isolated(it) },
                style = MaterialTheme.typography.titleSmall.tabular
            )
        }
    }
    if (!hasSum) {
        Note(
            pluralStringResource(
                R.plurals.finance_worth_unconverted,
                division.unconverted,
                division.unconverted
            )
        )
    }
}

/** A name to type, or to choose from those [used] before. */
@Composable
internal fun ChoiceField(
    value: String,
    label: String,
    used: List<String>,
    onChange: (String) -> Unit
) = Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.fillMaxWidth()
    )
    val others = used.filter { it != value.trim() }
    if (others.isNotEmpty()) {
        ChipRow {
            others.forEach { name ->
                SuggestionChip(onClick = { onChange(name) }, label = { Text(isolated(name)) })
            }
        }
    }
}

@ScreenPreviews
@Composable
private fun DividePreview() {
    val names = mapOf(1 to "Largest first", 2 to "Ends first")
    MaserPreview {
        Column {
            DivideRow(DivideBy.entries, DivideBy.Owner, {}) { OrderChip(names, 2) {} }
            DivisionHeader("דנה", Division("דנה", listOf(1, 2), 1_250_000, 0, 0.62), "ILS")
            DivisionHeader("Not set", Division(null, listOf(1), 5_000, 1, null), "ILS")
            ChoiceField("", "Person", listOf("דנה", "Avi")) {}
        }
    }
}
