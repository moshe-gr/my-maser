package com.example.mymaser.gui.components

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.mymaser.R
import com.example.mymaser.ai.ChangeReview
import com.example.mymaser.ai.ChosenChanges
import com.example.mymaser.ai.EntryChange
import com.example.mymaser.ai.ExtractedEntry
import com.example.mymaser.ai.NameLink
import com.example.mymaser.ai.ReviewEntry
import com.example.mymaser.gui.formatCurrency
import com.example.mymaser.gui.label
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews
import com.example.mymaser.history.EntryWarning
import com.example.mymaser.history.History
import com.example.mymaser.history.NewEntry
import com.example.mymaser.history.followUpDay
import com.example.mymaser.history.nameKey
import java.time.LocalDate
import java.util.Date

/** Lets the user go over the changes a chat answer suggests, and save the ones they choose. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChangeReviewSheet(
    review: ChangeReview,
    onCheck: (NewEntry) -> EntryWarning?,
    onConfirm: (ChosenChanges) -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberSheetState()) {
        ChangeReviewContent(review, onCheck, onConfirm, onDismiss)
    }
}

/** Restores choices only for the [review] they were made in, as another may open after a restart. */
internal fun selectionSaver(review: ChangeReview) = listSaver<SnapshotStateList<Boolean>, Any>(
    save = { listOf(review.hashCode()) + it },
    restore = { saved ->
        saved.takeIf { it.first() == review.hashCode() }
            ?.drop(1)?.map { it as Boolean }?.toMutableStateList()
    }
)

/**
 * Whether each of [size] changes is chosen; all are to begin with, since the user asked for them,
 * unless they're there to pick from.
 */
@Composable
private fun rememberSelection(review: ChangeReview, size: Int): SnapshotStateList<Boolean> =
    rememberSaveable(review, saver = selectionSaver(review)) {
        List(size) { !review.chooseFrom }.toMutableStateList()
    }

/**
 * Chooses every part of the split of the stored entry [id], or none: lowering its amount without
 * adding the rest, or the other way round, would change how much was given.
 */
internal fun selectSplit(
    id: Int,
    selected: Boolean,
    review: ChangeReview,
    edits: MutableList<Boolean>,
    adds: MutableList<ReviewRow>
) {
    review.edits.forEachIndexed { index, change ->
        if (change.before.id == id) edits[index] = selected
    }
    adds.forEachIndexed { index, row ->
        if (row.item.splitOf == id) adds[index] = row.copy(selected = selected)
    }
}

/** Chooses the edit at [index] or not, and leaves out the others when only one can be meant. */
internal fun selectEdit(
    index: Int,
    selected: Boolean,
    review: ChangeReview,
    edits: MutableList<Boolean>
) {
    if (selected && review.pickOne) edits.indices.forEach { edits[it] = false }
    edits[index] = selected
}

@Composable
private fun ChangeReviewContent(
    review: ChangeReview,
    onCheck: (NewEntry) -> EntryWarning?,
    onConfirm: (ChosenChanges) -> Unit,
    onDismiss: () -> Unit
) {
    val adds = rememberSaveable(review, saver = reviewRowsSaver(review.adds)) {
        review.adds.map { ReviewRow(it) }
            .map { if (review.chooseFrom) it.copy(selected = false) else it }
            .toMutableStateList()
    }
    val edits = rememberSelection(review, review.edits.size)
    val deletes = rememberSelection(review, review.deletes.size)
    val links = rememberSelection(review, review.links.size)
    val nowMillis = remember(review) { System.currentTimeMillis() }
    // Kept out here, as checking goes over the whole history and a row's own state is lost on scroll.
    val warnings = remember(review) { mutableMapOf<NewEntry, EntryWarning?>() }

    fun warningFor(entry: NewEntry): EntryWarning? {
        if (entry !in warnings) warnings[entry] = onCheck(entry)
        return warnings[entry]
    }

    val entries = adds.map { it.toNewEntry(nowMillis) }
    val addIndexes = adds.indices.filter { adds[it].selected }
    val chosenAdds = addIndexes.map { entries[it] }
    val chosen = ChosenChanges(
        adds = chosenAdds.filterNotNull(),
        edits = review.edits.filterIndexed { index, _ -> edits[index] },
        deletes = review.deletes.filterIndexed { index, _ -> deletes[index] },
        links = review.links.filterIndexed { index, _ -> links[index] },
        addIndexes = addIndexes,
        addSplits = addIndexes.map { adds[it].item.splitOf }
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp)
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            stringResource(
                if (review.chooseFrom) R.string.changes_choose else R.string.changes_title
            ),
            style = MaterialTheme.typography.titleLarge
        )
        if (review.isEmpty) {
            Text(stringResource(R.string.changes_none), style = MaterialTheme.typography.bodyLarge)
            TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) {
                Text(stringResource(R.string.close))
            }
            return@Column
        }
        // Lazy, since a yearly report can bring dozens of entries, each with its own fields.
        LazyColumn(
            modifier = Modifier.weight(1f, fill = false),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            section(R.string.changes_edit, review.edits) { index, change ->
                val id = change.before.id
                val isSplit = review.adds.any { it.splitOf == id }
                ChangeCard(
                    selected = edits[index],
                    onSelect = {
                        if (isSplit) {
                            selectSplit(id, it, review, edits, adds)
                        } else {
                            selectEdit(index, it, review, edits)
                        }
                    }
                ) {
                    EditDetails(change)
                    if (isSplit) Note(stringResource(R.string.change_split))
                }
            }
            section(R.string.changes_delete, review.deletes) { index, entry ->
                ChangeCard(deletes[index], { deletes[index] = it }) { EntryDetails(entry) }
            }
            section(R.string.changes_names, review.links) { index, link ->
                ChangeCard(links[index], { links[index] = it }) {
                    Text(
                        stringResource(
                            R.string.change_name_link,
                            isolated(link.documentName),
                            isolated(link.name)
                        ),
                        style = MaterialTheme.typography.bodyLarge
                    )
                }
            }
            section(R.string.changes_add, adds) { index, row ->
                ReviewRowCard(
                    row = row,
                    warning = entries[index]?.takeIf { row.item.loggedAs == null }
                        ?.let(::warningFor),
                    onChange = { changed ->
                        adds[index] = changed
                        changed.item.splitOf?.takeIf { changed.selected != row.selected }
                            ?.let { selectSplit(it, changed.selected, review, edits, adds) }
                    }
                )
            }
        }
        Row(modifier = Modifier.align(Alignment.End)) {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
            Button(
                onClick = { onConfirm(chosen) },
                enabled = chosen.size > 0 && chosenAdds.none { it == null }
            ) {
                Text(stringResource(R.string.changes_save_selected))
            }
        }
    }
}

private fun <T> LazyListScope.section(
    @StringRes title: Int,
    changes: List<T>,
    card: @Composable (Int, T) -> Unit
) {
    if (changes.isEmpty()) return
    item(key = title, contentType = "title") {
        Text(
            stringResource(title),
            modifier = Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
    itemsIndexed(
        changes,
        key = { index, _ -> "$title-$index" },
        contentType = { _, _ -> title }
    ) { index, change ->
        card(index, change)
    }
}

@Composable
private fun ChangeCard(
    selected: Boolean,
    onSelect: (Boolean) -> Unit,
    details: @Composable ColumnScope.() -> Unit
) {
    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .toggleable(selected, role = Role.Checkbox, onValueChange = onSelect)
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Checkbox(checked = selected, onCheckedChange = null)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp), content = details)
        }
    }
}

@Composable
private fun EntryDetails(entry: History) {
    val kind = stringResource(if (entry.isDonation) R.string.donation else R.string.income)
    val date = rememberDateFormat().format(Date(entry.timeStamp))
    Text(
        "$kind · $date",
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary
    )
    Text(
        "${isolated(entry.name)} · ${entry.formattedAmount()}",
        style = MaterialTheme.typography.bodyLarge
    )
    EntryTags(entry)
}

@Composable
private fun EditDetails(change: EntryChange) {
    val [before, after, documentName] = change
    val dateFormat = rememberDateFormat()
    EntryDetails(before)
    if (after.name != before.name) {
        FromTo(R.string.name_label, isolated(before.name), isolated(after.name))
    }
    if (after.amount != before.amount) {
        FromTo(R.string.amount, before.formattedAmount(), after.formattedAmount())
    }
    if (after.timeStamp != before.timeStamp) {
        FromTo(
            R.string.change_date,
            dateFormat.format(Date(before.timeStamp)),
            dateFormat.format(Date(after.timeStamp))
        )
    }
    if (after.isTaxOnly != before.isTaxOnly) {
        ChangeText(
            stringResource(
                if (after.isTaxOnly) R.string.change_now_tax_only else R.string.change_now_maser
            )
        )
    }
    if (after.taxCredit != before.taxCredit) {
        ChangeText(
            stringResource(
                if (after.taxCredit) {
                    R.string.change_now_tax_credit
                } else {
                    R.string.change_not_tax_credit
                }
            )
        )
    }
    if (after.receipt != before.receipt) {
        when {
            after.receipt.isBlank() ->
                ChangeText(
                    stringResource(R.string.change_removes_receipt, isolated(before.receipt))
                )

            before.receipt.isBlank() ->
                ChangeText(
                    stringResource(
                        R.string.labelled_value,
                        stringResource(R.string.receipt_number),
                        isolated(after.receipt)
                    )
                )

            else ->
                FromTo(R.string.receipt_number, isolated(before.receipt), isolated(after.receipt))
        }
    }
    if (after.note != before.note) {
        if (after.note.isBlank()) {
            ChangeText(stringResource(R.string.change_removes_note, isolated(before.note)))
        } else {
            ChangeText(
                stringResource(
                    R.string.labelled_value,
                    stringResource(R.string.note_label),
                    isolated(after.note)
                )
            )
            if (before.note.isNotBlank() && before.note !in after.note) {
                Note(stringResource(R.string.change_replaces_note, isolated(before.note)))
            }
        }
    }
    if (after.followUp != before.followUp) {
        ChangeText(
            stringResource(
                if (after.followUp) R.string.change_follow_up else R.string.change_followed_up
            )
        )
    }
    after.followUpDay?.takeIf { it != before.followUpDay }?.let {
        ChangeText(stringResource(R.string.change_remind_on, it.label()))
    }
    if (documentName != null && nameKey(documentName) != nameKey(before.name)) {
        Note(stringResource(R.string.import_document_name, isolated(documentName)))
    }
}

@Composable
private fun FromTo(@StringRes label: Int, from: String, to: String) =
    ChangeText(stringResource(R.string.change_from_to, stringResource(label), from, to))

@Composable
private fun ChangeText(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium)

private fun History.formattedAmount() = formatCurrency(amount.toDouble(), currencyCode = currency)

@ScreenPreviews
@Composable
private fun ChangeReviewPreview() {
    val donation = History(
        id = 1,
        timeStamp = 1_794_000_000_000,
        name = "Yad Eliezer",
        amount = 200F,
        isDonation = true
    )
    MaserPreview {
        ChangeReviewContent(
            review = ChangeReview(
                adds = listOf(
                    ReviewEntry(
                        ExtractedEntry(
                            isDonation = true,
                            name = "Bonei Olam",
                            amount = 100F,
                            currency = "ILS",
                            date = LocalDate.of(2026, 9, 14),
                            taxCredit = true
                        ),
                        documentName = "בוני עולם (ע\"ר)"
                    )
                ),
                edits = listOf(
                    EntryChange(
                        donation,
                        donation.copy(amount = 250F, taxCredit = true, receipt = "10234"),
                        documentName = "יד אליעזר (ע\"ר)"
                    ),
                    EntryChange(
                        donation.copy(id = 3),
                        donation.copy(
                            id = 3,
                            note = "Not in the 2026 tax report, ask the tax authority",
                            followUp = true
                        )
                    ),
                    EntryChange(
                        donation.copy(id = 4, receipt = "12-AB", note = "3 קבלות חסרות"),
                        donation.copy(id = 4, receipt = "12-AC")
                    )
                ),
                deletes = listOf(donation.copy(id = 2, followUp = true, isTaxOnly = true)),
                links = listOf(NameLink("יד אליעזר (ע\"ר)", "Yad Eliezer", isDonation = true))
            ),
            onCheck = { null },
            onConfirm = {},
            onDismiss = {}
        )
    }
}
