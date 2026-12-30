package com.example.mymaser.gui.finance

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountBalance
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.Payments
import androidx.compose.material.icons.outlined.QuestionAnswer
import androidx.compose.material.icons.outlined.ReportProblem
import androidx.compose.material.icons.outlined.RequestQuote
import androidx.compose.material.icons.outlined.Savings
import androidx.compose.material.icons.outlined.VolunteerActivism
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.mymaser.R
import com.example.mymaser.document.BotDocumentType
import com.example.mymaser.finance.BatchState
import com.example.mymaser.finance.BotSummary
import com.example.mymaser.finance.LookAt
import com.example.mymaser.gui.components.ContentMaxWidth
import com.example.mymaser.gui.components.EmptyState
import com.example.mymaser.gui.components.Note
import com.example.mymaser.gui.components.ScreenColumn
import com.example.mymaser.gui.components.SectionHeader
import com.example.mymaser.gui.components.isolated
import com.example.mymaser.gui.components.monthYearLabel
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews
import com.example.mymaser.mailbox.Collected
import com.example.mymaser.mailbox.MailboxProblem
import com.example.mymaser.mailbox.MailboxStatus
import com.example.mymaser.mailbox.MuseQuestion
import com.example.mymaser.mailbox.MuseRequest
import com.example.mymaser.mailbox.RequestOutcome
import java.time.LocalDate
import java.time.YearMonth

private const val BYTES_PER_MB = 1024 * 1024.0
private val SPACE = 12.dp

/** What the user does with what Muse sent. */
internal class InboxActions(
    val onCheck: () -> Unit,
    val onAsk: () -> Unit,
    val onCancelRequest: (MuseRequest) -> Unit,
    val onReviewEntries: () -> Unit,
    val onReview: (String) -> Unit,
    /** Of a file, to look for income and donations in it. */
    val onReadForRecords: (String) -> Unit,
    val onDismiss: (List<String>) -> Unit,
    val onSaveReady: () -> Unit,
    val onOpenSettings: () -> Unit
)

/** What the app knows of asking the mailbox. */
internal class MailboxView(
    val status: MailboxStatus?,
    val requests: List<MuseRequest>,
    val check: Collected?,
    val isChecking: Boolean,
    val isSaving: Boolean
)

/** All that Muse sent and the user hasn't decided on. Nothing is saved before they say so. */
@Composable
internal fun InboxScreen(state: InboxState?, mailbox: MailboxView, actions: InboxActions) {
    // The file whose kind the user is asked for.
    var asked by rememberSaveable { mutableStateOf<String?>(null) }
    // What was here when they asked to be rid of everything. More may come while they're asked.
    var dismissing by rememberSaveable { mutableStateOf<List<String>?>(null) }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier.widthIn(max = ContentMaxWidth).fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)
        ) {
            if (state == null || mailbox.isSaving) {
                item(key = "progress") {
                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = SPACE))
                }
            }
            if (state != null && state.ready > 0) {
                item(key = "ready") {
                    SaveReady(state.ready, mailbox.isSaving, actions.onSaveReady)
                }
            }
            if (state != null) {
                lines(state, canChange = !mailbox.isSaving, actions, onAskKind = { asked = it })
            }
            if (state != null && state.ids.size > 1) {
                item(key = "dismiss") {
                    TextButton(
                        onClick = { dismissing = ArrayList(state.ids) },
                        enabled = !mailbox.isSaving
                    ) { Text(stringResource(R.string.inbox_dismiss_all)) }
                }
            }
            if (state?.isEmpty == true) {
                item(key = "empty") { NothingHere(mailbox.status, state.unopened.isNotEmpty()) }
            }
            item(key = "mailbox") { MailboxPart(mailbox, actions) }
        }
    }
    asked?.let { id ->
        MessageDialog(
            title = stringResource(R.string.inbox_file_title),
            text = stringResource(R.string.inbox_file_text),
            confirm = stringResource(R.string.inbox_file_finances),
            onConfirm = {
                asked = null
                actions.onReview(id)
            },
            onDismiss = { asked = null },
            other = stringResource(R.string.inbox_file_records),
            onOther = {
                asked = null
                actions.onReadForRecords(id)
            }
        )
    }
    dismissing?.let { ids ->
        MessageDialog(
            title = stringResource(R.string.inbox_dismiss_all_title),
            text = stringResource(R.string.inbox_dismiss_all_text),
            confirm = stringResource(R.string.inbox_dismiss_all),
            onConfirm = {
                dismissing = null
                actions.onDismiss(ids)
            },
            onDismiss = { dismissing = null }
        )
    }
}

@Composable
private fun SaveReady(count: Int, isSaving: Boolean, onSave: () -> Unit) = Column(
    Modifier.padding(bottom = SPACE),
    verticalArrangement = Arrangement.spacedBy(SPACE)
) {
    Button(onClick = onSave, enabled = !isSaving, modifier = Modifier.fillMaxWidth()) {
        Text(pluralStringResource(R.plurals.inbox_save_ready, count, count))
    }
    Note(stringResource(R.string.inbox_ready_hint))
}

@Composable
private fun NothingHere(status: MailboxStatus?, hasUnopened: Boolean) = EmptyState(
    Icons.Outlined.Inbox,
    stringResource(
        when {
            status == MailboxStatus.Unavailable || hasUnopened -> R.string.mailbox_unavailable
            status is MailboxStatus.Connected -> R.string.inbox_empty
            else -> R.string.inbox_not_connected
        }
    ),
    Modifier.fillMaxWidth()
)

/** Asking for more, or connecting it first. */
@Composable
private fun MailboxPart(mailbox: MailboxView, actions: InboxActions) = Column(
    Modifier.padding(top = SPACE),
    verticalArrangement = Arrangement.spacedBy(SPACE)
) {
    if (mailbox.status is MailboxStatus.Connected) {
        Checking(mailbox, mailbox.status.isRefused, actions)
        Requests(mailbox.requests, actions)
    } else if (mailbox.status != null && mailbox.status != MailboxStatus.Unavailable) {
        OutlinedButton(onClick = actions.onOpenSettings, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.mailbox_connect))
        }
    }
}

private fun LazyListScope.lines(
    state: InboxState,
    canChange: Boolean,
    actions: InboxActions,
    onAskKind: (String) -> Unit
) {
    val before = if (state.entries == null) 0 else 1
    val count = state.lines.size + before
    state.entries?.let { entries ->
        item(key = "entries") {
            Line(
                0,
                count,
                Icons.Outlined.VolunteerActivism,
                pluralStringResource(R.plurals.inbox_entries, entries.count, entries.count),
                stringResource(R.string.inbox_entries_text),
                isReady = false,
                onOpen = actions.onReviewEntries,
                onDismiss = { actions.onDismiss(entries.ids) },
                isEnabled = canChange
            )
        }
    }
    itemsIndexed(state.lines, key = { _, line -> line.id }) { index, line ->
        val content = line.content
        val title = content.title()
        Line(
            index + before,
            count,
            content.icon(),
            title,
            content.text(),
            line.isReady,
            onOpen = when (content) {
                is LineContent.Document -> {
                    { actions.onReview(line.id) }
                }

                is LineContent.File -> {
                    { if (content.canBeEntries) onAskKind(line.id) else actions.onReview(line.id) }
                }

                LineContent.Newer, LineContent.Unusable -> null
            },
            onDismiss = { actions.onDismiss(listOf(line.id)) },
            isEnabled = canChange,
            // The title of the others is what's wrong with them.
            dismissLabel = when (content) {
                is LineContent.Document, is LineContent.File ->
                    stringResource(R.string.inbox_dismiss, title)

                LineContent.Newer, LineContent.Unusable ->
                    stringResource(R.string.inbox_dismiss_this)
            }
        )
    }
}

/** Without [onOpen] there's nothing to tap but the button that's rid of it. */
@Composable
private fun Line(
    index: Int,
    count: Int,
    icon: ImageVector,
    title: String,
    text: String,
    isReady: Boolean,
    onOpen: (() -> Unit)?,
    onDismiss: () -> Unit,
    isEnabled: Boolean = true,
    dismissLabel: String = stringResource(R.string.inbox_dismiss, title)
) {
    val shapes = ListItemDefaults.segmentedShapes(index, count)
    val surface = MaterialTheme.colorScheme.surface
    val leading = @Composable {
        if (isReady) {
            Icon(
                Icons.Outlined.CheckCircle,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        } else {
            Icon(icon, contentDescription = null)
        }
    }
    val dismiss = @Composable {
        IconButton(onClick = onDismiss, enabled = isEnabled) {
            Icon(Icons.Outlined.Close, dismissLabel)
        }
    }
    val content = @Composable { Text(title, style = MaterialTheme.typography.titleMedium) }
    if (onOpen == null) {
        ListItem(
            modifier = Modifier.clip(shapes.shape),
            supportingContent = { Text(text) },
            leadingContent = leading,
            trailingContent = dismiss,
            colors = ListItemDefaults.colors(containerColor = surface),
            content = content
        )
    } else {
        SegmentedListItem(
            onClick = onOpen,
            shapes = shapes,
            enabled = isEnabled,
            colors = ListItemDefaults.segmentedColors(containerColor = surface),
            leadingContent = leading,
            supportingContent = { Text(text) },
            trailingContent = dismiss,
            content = content
        )
    }
}

private fun LineContent.icon(): ImageVector = when (this) {
    is LineContent.Document -> when (summary.type) {
        BotDocumentType.Statement -> Icons.Outlined.AccountBalance
        BotDocumentType.Payslip -> Icons.Outlined.Payments
        BotDocumentType.Loan -> Icons.Outlined.RequestQuote
        BotDocumentType.Saving -> Icons.Outlined.Savings
        BotDocumentType.Entries -> Icons.Outlined.VolunteerActivism
    }

    is LineContent.File -> Icons.Outlined.Description

    LineContent.Newer, LineContent.Unusable -> Icons.Outlined.ReportProblem
}

@Composable
private fun LineContent.title(): String = when (this) {
    is LineContent.Document -> summary.title()
    is LineContent.File -> isolated(name.ifEmpty { stringResource(R.string.inbox_file) })
    LineContent.Newer -> stringResource(R.string.inbox_newer)
    LineContent.Unusable -> stringResource(R.string.inbox_unusable)
}

/** Whose it is and of when, such as "Example Ltd · November 2026". */
@Composable
private fun BotSummary.title(): String = listOfNotNull(
    isolated(name.ifEmpty { stringResource(type.labelRes()) }),
    lastDigits?.let { stringResource(R.string.finance_ends_in, it) },
    month?.monthYearLabel() ?: day?.shortLabel()
).joinToString(" · ")

@Composable
private fun LineContent.text(): String = when (this) {
    is LineContent.Document -> listOfNotNull(
        stringResource(summary.type.labelRes()),
        summary.amount?.let { formatMinor(it, summary.currency) },
        summary.added?.takeIf { it > 0 }
            ?.let { pluralStringResource(R.plurals.finance_count_new, it, it) },
        state.text()
    ).joinToString(" · ")

    is LineContent.File ->
        stringResource(R.string.inbox_file_size, (bytes / BYTES_PER_MB).coerceAtLeast(MIN_MB))

    LineContent.Newer -> stringResource(R.string.inbox_newer_text)

    LineContent.Unusable -> stringResource(R.string.inbox_unusable_text)
}

private const val MIN_MB = 0.1

@Composable
private fun BatchState.text(): String = when (this) {
    BatchState.Ready -> stringResource(R.string.inbox_ready)
    BatchState.NothingNew -> stringResource(R.string.inbox_nothing_new)
    is BatchState.Look -> reasons.sorted().map { stringResource(it.labelRes()) }.joinToString(" · ")
}

@StringRes
private fun LookAt.labelRes(): Int = when (this) {
    LookAt.NewAccount -> R.string.inbox_look_new_account
    LookAt.NewEmployer -> R.string.inbox_look_new_employer
    LookAt.NewLoan -> R.string.inbox_look_new_loan
    LookAt.NewSaving -> R.string.inbox_look_new_saving
    LookAt.OtherName -> R.string.inbox_look_other_name
    LookAt.DoesNotAddUp -> R.string.inbox_look_off
    LookAt.Unchecked -> R.string.inbox_look_unchecked
    LookAt.MayRepeat -> R.string.inbox_look_repeats
    LookAt.ImportedBefore -> R.string.inbox_look_before
    LookAt.SameMonth -> R.string.inbox_look_same_month
    LookAt.OlderBalance -> R.string.inbox_look_older
    LookAt.Incomplete -> R.string.inbox_look_incomplete
}

@StringRes
internal fun BotDocumentType.labelRes(): Int = when (this) {
    BotDocumentType.Entries -> R.string.inbox_type_entries
    BotDocumentType.Statement -> R.string.inbox_type_statement
    BotDocumentType.Payslip -> R.string.inbox_type_payslip
    BotDocumentType.Loan -> R.string.inbox_type_loan
    BotDocumentType.Saving -> R.string.inbox_type_saving
}

@Composable
private fun Checking(mailbox: MailboxView, isRefused: Boolean, actions: InboxActions) {
    Button(onClick = actions.onAsk, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.inbox_ask))
    }
    OutlinedButton(
        onClick = actions.onCheck,
        enabled = !mailbox.isChecking,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            stringResource(
                if (mailbox.isChecking) R.string.inbox_checking else R.string.inbox_check
            )
        )
    }
    val problem = mailbox.check?.problem ?: MailboxProblem.NotOurs.takeIf { isRefused }
    when {
        problem != null -> ProblemNote(problem)

        mailbox.check?.added == 0 -> Note(
            stringResource(R.string.inbox_nothing_came),
            Modifier.semantics { liveRegion = LiveRegionMode.Polite }
        )
    }
}

/** It appears on its own, so it's read out too. */
@Composable
internal fun ProblemNote(problem: MailboxProblem) = Note(
    stringResource(problem.messageRes()),
    Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    MaterialTheme.colorScheme.error
)

@Composable
private fun Requests(requests: List<MuseRequest>, actions: InboxActions) {
    if (requests.isEmpty()) return
    SectionHeader(stringResource(R.string.inbox_requests))
    Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
        requests.forEachIndexed { index, request ->
            val title = request.question.words()
            Line(
                index,
                requests.size,
                Icons.Outlined.QuestionAnswer,
                title,
                request.standing(),
                isReady = request.outcome == RequestOutcome.Done,
                onOpen = null,
                onDismiss = { actions.onCancelRequest(request) },
                dismissLabel = stringResource(R.string.inbox_request_cancel, title)
            )
        }
    }
    Note(stringResource(R.string.inbox_requests_hint))
}

@Composable
private fun MuseRequest.standing(): String = listOfNotNull(
    received.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.inbox_received, it, it) },
    when (outcome) {
        null -> stringResource(R.string.inbox_request_waiting)
        RequestOutcome.Done -> stringResource(R.string.inbox_request_done)
        RequestOutcome.OnlySome -> stringResource(R.string.inbox_request_some)
        RequestOutcome.NotFound -> stringResource(R.string.inbox_request_not_found)
        RequestOutcome.NoAccess -> stringResource(R.string.inbox_request_no_access)
    }
).joinToString(" · ")

@StringRes
internal fun MailboxProblem.messageRes(): Int = when (this) {
    MailboxProblem.Unreachable -> R.string.inbox_problem_unreachable

    MailboxProblem.NotAMailbox -> R.string.mailbox_problem_not_mailbox

    MailboxProblem.NotOurs -> R.string.mailbox_problem_not_ours

    MailboxProblem.TooManyRequests -> R.string.inbox_problem_requests

    MailboxProblem.PhoneFull -> R.string.mailbox_problem_phone_full

    MailboxProblem.InboxFull -> R.string.inbox_problem_full

    MailboxProblem.NoKey -> R.string.mailbox_unavailable

    MailboxProblem.BadAddress, MailboxProblem.NoSetupCode, MailboxProblem.WrongCode,
    MailboxProblem.UsedCode, MailboxProblem.NotSaved, MailboxProblem.Other ->
        R.string.mailbox_problem_other
}

private val NO_ACTIONS = InboxActions({}, {}, {}, {}, {}, {}, {}, {}, {})

@ScreenPreviews
@Composable
private fun InboxPreview() {
    val payslip = BotSummary(
        BotDocumentType.Payslip,
        "Example Ltd",
        month = YearMonth.of(2026, 11),
        amount = 800_000,
        currency = "ILS"
    )
    val statement = BotSummary(
        BotDocumentType.Statement,
        "בנק לדוגמה",
        "1234",
        LocalDate.of(2026, 12, 31),
        currency = "ILS",
        added = 41
    )
    MaserPreview {
        InboxScreen(
            InboxState(
                InboxEntries(mapOf("a" to 3)),
                listOf(
                    InboxLine("b", LineContent.Document(payslip, BatchState.Ready)),
                    InboxLine(
                        "c",
                        LineContent.Document(
                            statement,
                            BatchState.Look(setOf(LookAt.NewAccount, LookAt.MayRepeat))
                        )
                    ),
                    InboxLine("d", LineContent.File("statement.pdf", 300_000, true)),
                    InboxLine("e", LineContent.Unusable)
                )
            ),
            MailboxView(
                MailboxStatus.Connected("https://a.b", hasNewMuseKey = false),
                listOf(
                    MuseRequest(
                        "r",
                        MuseQuestion(
                            setOf(BotDocumentType.Payslip),
                            LocalDate.of(2026, 1, 1),
                            LocalDate.of(2026, 12, 31)
                        ),
                        at = 1,
                        received = 2
                    )
                ),
                Collected(0),
                isChecking = false,
                isSaving = false
            ),
            NO_ACTIONS
        )
    }
}

@ScreenPreviews
@Composable
private fun EmptyInboxPreview() = MaserPreview {
    InboxScreen(
        InboxState(null, emptyList()),
        MailboxView(MailboxStatus.Disconnected, emptyList(), null, false, false),
        NO_ACTIONS
    )
}
