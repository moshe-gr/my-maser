package com.example.mymaser.gui.screens

import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.mymaser.R
import com.example.mymaser.ai.gemini.AiError
import com.example.mymaser.ai.gemini.AiInput
import com.example.mymaser.ai.query.AppAction
import com.example.mymaser.ai.query.SuggestedQuestion
import com.example.mymaser.ai.review.ChatProposal
import com.example.mymaser.ai.review.NameLink
import com.example.mymaser.document.ReadingProgress
import com.example.mymaser.document.ReadingStep
import com.example.mymaser.gui.components.AnimatedPresence
import com.example.mymaser.gui.components.AnswerButtons
import com.example.mymaser.gui.components.DocumentMenu
import com.example.mymaser.gui.components.EmptyState
import com.example.mymaser.gui.components.IconBadge
import com.example.mymaser.gui.components.LockedNote
import com.example.mymaser.gui.components.Note
import com.example.mymaser.gui.components.QueryAnswerCard
import com.example.mymaser.gui.components.ReadingLine
import com.example.mymaser.gui.components.SkippedNote
import com.example.mymaser.gui.components.messageRes
import com.example.mymaser.gui.textRes
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews
import com.example.mymaser.gui.viewmodels.ChatAttachment
import com.example.mymaser.gui.viewmodels.ChatDraft
import com.example.mymaser.gui.viewmodels.ChatFile
import com.example.mymaser.gui.viewmodels.ChatMessage
import com.example.mymaser.gui.viewmodels.canRetry
import com.example.mymaser.history.HistoryQuery
import java.time.LocalDate

private const val INTRO_KEY = "intro"
private const val THINKING_KEY = "thinking"

/** The corner of a bubble nearest whoever said it. */
private val TailCorner = CornerSize(4.dp)
private const val MAX_SUGGESTIONS = 6

/** Ask questions about your own records, and about photos or PDFs attached to a question. */
@Composable
fun ChatScreen(
    messages: List<ChatMessage>,
    thinking: Boolean,
    draft: ChatDraft,
    attachProgress: ReadingProgress?,
    onAttach: (List<Uri>) -> Unit,
    onStopAttaching: () -> Unit,
    onRemoveAttachment: (ChatAttachment) -> Unit,
    onStatements: (attach: Boolean) -> Unit,
    onUnchecked: (attach: Boolean) -> Unit,
    onAsk: (String) -> Unit,
    onAskSuggested: (SuggestedQuestion, String) -> Unit,
    onRetry: () -> Unit,
    onReview: (message: Int) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenHistory: (HistoryQuery) -> Unit,
    onPickName: (String) -> Unit,
    onNotMeant: () -> Unit,
    onAction: (AppAction) -> Unit,
    onRemind: (id: Int, day: LocalDate) -> Unit,
    enabled: Boolean = true,
    mostAsked: List<String> = emptyList()
) {
    if (!enabled) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            EmptyState(
                icon = Icons.AutoMirrored.Outlined.Chat,
                message = stringResource(R.string.chat_needs_ai),
                action = {
                    FilledTonalButton(onClick = onOpenSettings) {
                        Text(stringResource(R.string.open_settings))
                    }
                }
            )
        }
        return
    }
    var text by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()
    val busy = thinking || draft.reading
    val suggestions = SuggestedQuestion.entries.associateBy { stringResource(it.textRes) }

    /** A suggested question typed out is answered like a tapped one. */
    fun ask(question: String) {
        if (question.isBlank() || busy) return
        val suggested = suggestions[question.trim()]
        if (suggested == null) onAsk(question) else onAskSuggested(suggested, question.trim())
        text = ""
    }

    LaunchedEffect(messages.size, thinking) {
        val last = messages.size + (if (thinking) 1 else 0) - 1
        if (last >= 0) listState.animateScrollToItem(last)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (messages.isEmpty()) {
                item(key = INTRO_KEY) {
                    Box(Modifier.animateItem()) {
                        // The user's own first, then the built-in ones for the rest.
                        Intro((mostAsked + suggestions.keys).take(MAX_SUGGESTIONS), onAsk = ::ask)
                    }
                }
            }
            itemsIndexed(messages, key = { index, _ -> index }) { index, message ->
                Box(Modifier.fillMaxWidth().animateItem()) {
                    when (message) {
                        is ChatMessage.Question -> Bubble(message.text, mine = true, message.files)

                        is ChatMessage.Answer -> Column(
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            val isLast = index == messages.lastIndex && !busy
                            if (message.result == null) {
                                Bubble(message.text, mine = false)
                            } else {
                                QueryAnswerCard(
                                    answer = message.result,
                                    isLast = isLast && !message.isUsed,
                                    onOpenHistory = onOpenHistory,
                                    onPickName = onPickName,
                                    onNotMeant = onNotMeant
                                )
                            }
                            if (isLast && message.actions.isNotEmpty()) {
                                AnswerButtons(message.actions, onAction, onRemind)
                            }
                            message.proposal?.let { proposal ->
                                Proposal(proposal, message.saved, onReview = { onReview(index) })
                            }
                        }

                        is ChatMessage.Problem -> Problem(
                            error = message.error,
                            canRetry = index == messages.lastIndex && !busy,
                            onRetry = onRetry,
                            onOpenSettings = onOpenSettings
                        )
                    }
                }
            }
            if (thinking) {
                item(key = THINKING_KEY) {
                    Row(
                        modifier = Modifier.animateItem(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp
                        )
                        Text(
                            stringResource(R.string.chat_thinking),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }
        }
        Attachments(draft, onRemoveAttachment)
        // Of the one before it, a file coming next would keep the time that passed.
        attachProgress?.let { shown ->
            key(shown.file) {
                ReadingLine(shown, onStopAttaching, Modifier.padding(horizontal = 16.dp))
            }
        }
        when {
            draft.reading -> Unit

            draft.statements.isNotEmpty() -> HeldDialog(
                R.string.statement_found_title,
                R.string.statement_chat_text,
                onStatements
            )

            draft.unchecked.isNotEmpty() -> HeldDialog(
                R.string.pdf_unchecked_title,
                R.string.pdf_unchecked_chat_text,
                onUnchecked
            )
        }
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            placeholder = { Text(stringResource(R.string.chat_hint)) },
            shape = MaterialTheme.shapes.extraLarge,
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surface,
                unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
            ),
            maxLines = 4,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { ask(text) }),
            leadingIcon = { AttachButton(enabled = !busy, onAttach = onAttach) },
            trailingIcon = {
                FilledIconButton(
                    onClick = { ask(text) },
                    enabled = text.isNotBlank() && !busy,
                    modifier = Modifier.padding(end = 4.dp)
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.Send,
                        contentDescription = stringResource(R.string.chat_send)
                    )
                }
            }
        )
    }
}

@Composable
private fun AttachButton(enabled: Boolean, onAttach: (List<Uri>) -> Unit) {
    var menuOpen by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { menuOpen = true }, enabled = enabled) {
            Icon(
                Icons.Outlined.AttachFile,
                contentDescription = stringResource(R.string.chat_attach)
            )
        }
        DocumentMenu(menuOpen, onDismiss = { menuOpen = false }, onDocuments = onAttach)
    }
}

/** Asks before what is or may be a bank or card statement is attached, as all of it would be sent. */
@Composable
private fun HeldDialog(
    @StringRes title: Int,
    @StringRes text: Int,
    onDecide: (attach: Boolean) -> Unit
) {
    AlertDialog(
        onDismissRequest = { onDecide(false) },
        title = { Text(stringResource(title)) },
        // On a small screen with large letters it's longer than what's shown.
        text = { Text(stringResource(text), Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = {
            TextButton(onClick = { onDecide(false) }) {
                Text(stringResource(R.string.statement_leave_out))
            }
        },
        dismissButton = {
            TextButton(onClick = { onDecide(true) }) {
                Text(stringResource(R.string.statement_attach_anyway))
            }
        }
    )
}

/** The files going out with the next question, and why any that were picked aren't among them. */
@Composable
private fun Attachments(draft: ChatDraft, onRemove: (ChatAttachment) -> Unit) {
    if (draft.attachments.isNotEmpty()) {
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            items(draft.attachments) { attachment ->
                val name = attachment.file.label()
                InputChip(
                    selected = false,
                    onClick = { onRemove(attachment) },
                    label = {
                        Text(
                            name,
                            modifier = Modifier.widthIn(max = 160.dp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    leadingIcon = { FileIcon(attachment.file) },
                    trailingIcon = {
                        Icon(
                            Icons.Filled.Close,
                            contentDescription = stringResource(R.string.chat_remove_file, name),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                )
            }
        }
    }
    if (draft.locked > 0 || draft.skipped > 0) {
        Column(modifier = Modifier.padding(horizontal = 16.dp)) {
            LockedNote(draft.locked)
            SkippedNote(draft.skipped)
        }
    }
}

@Composable
private fun ChatFile.label(): String =
    name ?: stringResource(if (isPdf) R.string.chat_file_pdf else R.string.chat_file_photo)

@Composable
private fun FileIcon(file: ChatFile) = Icon(
    with(Icons.Outlined) { if (file.isPdf) PictureAsPdf else Image },
    contentDescription = null,
    modifier = Modifier.size(18.dp)
)

@Composable
private fun Intro(suggestions: List<String>, onAsk: (String) -> Unit) {
    var showPrivacy by rememberSaveable { mutableStateOf(false) }
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        IconBadge(Icons.AutoMirrored.Outlined.Chat, Modifier.padding(top = 8.dp), size = 64.dp)
        Text(
            stringResource(R.string.chat_welcome),
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() }
        )
        Text(
            stringResource(R.string.chat_privacy_short),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        TextButton(onClick = { showPrivacy = !showPrivacy }) {
            Text(
                stringResource(
                    if (showPrivacy) R.string.chat_details_hide else R.string.chat_details_show
                )
            )
        }
        AnimatedPresence(Unit.takeIf { showPrivacy }) {
            Text(
                stringResource(R.string.chat_intro),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
            suggestions.forEachIndexed { index, suggestion ->
                SegmentedListItem(
                    onClick = { onAsk(suggestion) },
                    shapes = ListItemDefaults.segmentedShapes(index, suggestions.size),
                    colors = ListItemDefaults.segmentedColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    ),
                    trailingContent = {
                        Icon(
                            Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                            contentDescription = null
                        )
                    }
                ) {
                    // The user's own may be in the other language than the app.
                    Text(
                        suggestion,
                        style = MaterialTheme.typography.bodyLarge
                            .copy(textDirection = TextDirection.Content)
                    )
                }
            }
        }
    }
}

@Composable
private fun Bubble(text: String, mine: Boolean, files: List<ChatFile> = emptyList()) {
    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart
    ) {
        Surface(
            color = with(MaterialTheme.colorScheme) {
                if (mine) primaryContainer else surface
            },
            shape = with(MaterialTheme.shapes.large) {
                if (mine) copy(bottomEnd = TailCorner) else copy(bottomStart = TailCorner)
            },
            modifier = Modifier.widthIn(max = 320.dp)
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                files.forEach { file ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        FileIcon(file)
                        Text(
                            file.label(),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
                SelectionContainer { Text(text, style = MaterialTheme.typography.bodyLarge) }
            }
        }
    }
}

/** Opens the changes an answer suggests; they can be reviewed again after saving some. */
@Composable
private fun Proposal(proposal: ChatProposal, saved: Int, onReview: () -> Unit) {
    FilledTonalButton(onClick = onReview) {
        Text(pluralStringResource(R.plurals.chat_review_changes, proposal.size, proposal.size))
    }
    if (saved > 0) Note(pluralStringResource(R.plurals.changes_saved, saved, saved))
}

@Composable
private fun Problem(
    error: AiError,
    canRetry: Boolean,
    onRetry: () -> Unit,
    onOpenSettings: () -> Unit
) {
    Column {
        Text(
            stringResource(error.messageRes(R.string.chat_error_failed)),
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodyMedium
        )
        if (error == AiError.Disabled) {
            TextButton(onClick = onOpenSettings) { Text(stringResource(R.string.open_settings)) }
        } else if (canRetry && error.canRetry) {
            TextButton(onClick = onRetry) { Text(stringResource(R.string.retry)) }
        }
    }
}

@ScreenPreviews
@Composable
private fun StatementDialogPreview() {
    MaserPreview {
        HeldDialog(R.string.statement_found_title, R.string.statement_chat_text) {}
    }
}

@ScreenPreviews
@Composable
private fun UncheckedDialogPreview() {
    MaserPreview { HeldDialog(R.string.pdf_unchecked_title, R.string.pdf_unchecked_chat_text) {} }
}

@ScreenPreviews
@Composable
private fun IntroPreview() {
    MaserPreview {
        Box(Modifier.padding(16.dp)) {
            Intro(
                listOf(
                    "How much did I give this year?",
                    "כמה מעשר נשאר לי?",
                    "Who did I give most?"
                ),
                onAsk = {}
            )
        }
    }
}

@ScreenPreviews
@Composable
private fun ChatScreenPreview() {
    val payslip = ChatFile("payslip-november.pdf", isPdf = true)
    MaserPreview {
        ChatScreen(
            messages = listOf(
                ChatMessage.Question("How much maser is due on this payslip?", listOf(payslip)),
                ChatMessage.Answer("The payslip shows ₪12,880 net, so ₪1,288 at 10%."),
                ChatMessage.Question("Remember that Ezer Mizion is עזר מציון"),
                ChatMessage.Answer(
                    "One change is waiting for your review.",
                    ChatProposal(links = listOf(NameLink("עזר מציון", "Ezer Mizion", true))),
                    saved = 1
                )
            ),
            thinking = false,
            draft = ChatDraft(
                attachments = listOf(
                    ChatAttachment(payslip, AiInput.Text("")),
                    ChatAttachment(ChatFile(name = null, isPdf = false), AiInput.Text(""))
                ),
                locked = 1
            ),
            attachProgress = ReadingProgress(
                listOf(ReadingStep.Open, ReadingStep.CheckPictures),
                current = ReadingStep.CheckPictures,
                name = "receipt.jpg",
                percent = 40
            ),
            onStopAttaching = {},
            onAttach = {},
            onRemoveAttachment = {},
            onStatements = {},
            onUnchecked = {},
            onAsk = {},
            onAskSuggested = { _, _ -> },
            onRetry = {},
            onReview = {},
            onOpenSettings = {},
            onOpenHistory = {},
            onPickName = {},
            onNotMeant = {},
            onAction = {},
            onRemind = { _, _ -> }
        )
    }
}
