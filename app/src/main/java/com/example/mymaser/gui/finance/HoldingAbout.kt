package com.example.mymaser.gui.finance

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.mymaser.R
import com.example.mymaser.finance.data.FundLink
import com.example.mymaser.finance.data.Holding
import com.example.mymaser.finance.data.HoldingKind
import com.example.mymaser.finance.domain.FundSource
import com.example.mymaser.finance.domain.HoldingAbout
import com.example.mymaser.finance.domain.Plans
import com.example.mymaser.finance.domain.SAVED_KINDS
import com.example.mymaser.finance.domain.besides
import com.example.mymaser.finance.domain.sourcesFor
import com.example.mymaser.gui.components.LabelValueRow
import com.example.mymaser.gui.components.Note
import com.example.mymaser.gui.components.SectionHeader
import com.example.mymaser.gui.components.SwitchRow
import com.example.mymaser.gui.components.isolated
import com.example.mymaser.gui.components.monthYearLabel
import com.example.mymaser.gui.components.surfaceCardColors
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews
import java.time.YearMonth

/** Whether it's at a bank or a fund company, as a house isn't. */
private val HoldingKind.isHeldBySomeone get() = isOwed || this in SAVED_KINDS

/** Whose it is, at which bank, and what mortgage it's of. */
@Composable
internal fun AboutCard(
    holding: Holding,
    plans: Plans,
    onDescribe: (ids: Set<Long>, HoldingAbout) -> Unit
) {
    var isChanging by rememberSaveable { mutableStateOf(false) }
    SectionHeader(stringResource(R.string.finance_about_title))
    Card(colors = surfaceCardColors(), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOfNotNull(
                R.string.finance_about_owner to holding.owner,
                (R.string.finance_about_institution to holding.institution)
                    .takeIf { holding.kind.isHeldBySomeone },
                (R.string.finance_about_mortgage to holding.partOf).takeIf { holding.kind.isOwed }
            ).forEach { [label, value] ->
                LabelValueRow(
                    stringResource(label),
                    value?.let(::isolated) ?: stringResource(R.string.finance_divide_unset),
                    MaterialTheme.typography.bodyLarge,
                    wraps = true
                )
            }
            TextButton(onClick = { isChanging = true }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.finance_about_change))
            }
        }
    }
    if (isChanging) {
        AboutDialog(
            holding,
            plans,
            onDescribe = { ids, about ->
                isChanging = false
                onDescribe(ids, about)
            },
            onDismiss = { isChanging = false }
        )
    }
}

@Composable
private fun AboutDialog(
    holding: Holding,
    plans: Plans,
    onDescribe: (ids: Set<Long>, HoldingAbout) -> Unit,
    onDismiss: () -> Unit
) {
    var owner by rememberSaveable { mutableStateOf(holding.owner.orEmpty()) }
    var institution by rememberSaveable { mutableStateOf(holding.institution.orEmpty()) }
    var partOf by rememberSaveable { mutableStateOf(holding.partOf.orEmpty()) }
    val others = remember(plans, holding) { plans.besides(holding).map { it.id }.toSet() }
    var isOfAll by rememberSaveable { mutableStateOf(true) }
    FieldsDialog(
        title = isolated(holding.name),
        canSave = true,
        onSave = {
            // What wasn't changed isn't the user's word, so a later paper may still tell it.
            fun changed(typed: String, from: String?) =
                typed.trim().takeIf { it != from.orEmpty().trim() }
            val isSpread = isOfAll && others.isNotEmpty()
            onDescribe(
                if (isSpread) others + holding.id else setOf(holding.id),
                HoldingAbout(
                    // Others of the mortgage may not have it yet.
                    if (isSpread) {
                        owner.trim().ifEmpty { changed(owner, holding.owner) }
                    } else {
                        changed(owner, holding.owner)
                    },
                    changed(institution, holding.institution),
                    changed(partOf, holding.partOf)
                )
            )
        },
        onDismiss = onDismiss
    ) {
        ChoiceField(owner, stringResource(R.string.finance_about_owner), plans.people) {
            owner = it
        }
        if (holding.kind.isHeldBySomeone) {
            ChoiceField(
                institution,
                stringResource(R.string.finance_about_institution),
                plans.institutions
            ) { institution = it }
        }
        if (holding.kind.isOwed) {
            ChoiceField(
                partOf,
                stringResource(R.string.finance_about_mortgage),
                plans.mortgages
            ) { partOf = it }
        }
        if (others.isNotEmpty()) {
            SwitchRow(
                title = pluralStringResource(
                    R.plurals.finance_about_all,
                    others.size,
                    others.size
                ),
                checked = isOfAll,
                onCheckedChange = { isOfAll = it }
            )
        }
    }
}

/** The payslips' deposits that go into this [fund], and those that may. */
@Composable
internal fun FundDeposits(
    fund: Holding,
    plans: Plans,
    onLink: (FundLink) -> Unit,
    onOpenAll: () -> Unit
) {
    val sources = remember(plans, fund) {
        plans.sourcesFor(fund).filter { it.holding == null || it.holding.id == fund.id }
    }
    if (sources.isEmpty()) return
    SectionHeader(stringResource(R.string.finance_fund_deposits))
    Card(colors = surfaceCardColors(), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            sources.forEach { one ->
                SwitchRow(
                    title = isolated(one.fund.ifBlank { one.employer }),
                    subtitle = one.about(),
                    checked = one.holding != null,
                    onCheckedChange = { isOn ->
                        onLink(one.source.linkedTo(fund.id.takeIf { isOn }))
                    }
                )
            }
        }
    }
    Note(stringResource(R.string.finance_fund_deposits_note))
    if (sources.any { it.holding != null }) {
        AllPaymentsButton(stringResource(R.string.finance_deposits_all), onOpenAll)
    }
}

@Composable
private fun FundSource.about(): String = listOfNotNull(
    employer.takeIf { fund.isNotBlank() }?.let(::isolated),
    owner?.let(::isolated),
    YearMonth.from(month).monthYearLabel(),
    formatMinor(amount, source.currency)
).joinToString(" · ")

@ScreenPreviews
@Composable
private fun AboutPreview() {
    val fund = sampleWorth[1]
    val holding = fund.holding?.copy(owner = "דנה", institution = "חברה לדוגמה") ?: return
    val plans = Plans(worth = listOf(fund.copy(holding = holding)), payslips = samplePayslips)
    MaserPreview {
        Column {
            AboutCard(holding, plans) { _, _ -> }
            FundDeposits(holding, plans, {}, {})
        }
    }
}

@ScreenPreviews
@Composable
private fun AboutDialogPreview() {
    val loan = sampleWorth.last()
    val track = loan.holding?.copy(kind = HoldingKind.Mortgage, partOf = "משכנתה") ?: return
    val other = loan.copy(holding = track.copy(id = 9, owner = "דנה"))
    MaserPreview {
        AboutDialog(track, Plans(worth = listOf(loan.copy(holding = track), other)), { _, _ -> }) {}
    }
}
