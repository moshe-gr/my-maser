package com.example.mymaser.ai

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.mymaser.settings.aiEnabledFlow
import com.example.mymaser.settings.claimedTaxYearsFlow
import com.example.mymaser.settings.dismissedPredictionsFlow
import com.example.mymaser.settings.maserBasisFlow
import com.example.mymaser.settings.maserPercentageFlow
import com.example.mymaser.settings.nameAliasesFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface ChatMessage {
    data class Question(val text: String, val files: List<ChatFile> = emptyList()) : ChatMessage

    /** [saved] counts the changes of [proposal] the user saved the last time they reviewed it. */
    data class Answer(val text: String, val proposal: ChatProposal? = null, val saved: Int = 0) :
        ChatMessage

    data class Problem(val error: AiError) : ChatMessage
}

/** How an attached file is shown; [name] is null when the phone doesn't give one. */
data class ChatFile(val name: String?, val isPdf: Boolean)

/** A file ready to send: a locked PDF's [input] is already its redacted text. */
class ChatAttachment(val file: ChatFile, val input: AiInput)

/** Files waiting to be sent with the next question, and how many of the last picked were left out. */
data class ChatDraft(
    val attachments: List<ChatAttachment> = emptyList(),
    val reading: Boolean = false,
    val skipped: Int = 0,
    val locked: Int = 0
)

/** The changes suggested by the answer at [message] in the conversation, open for review. */
data class OpenReview(val message: Int, val review: ChangeReview)

/**
 * Questions about the user's own records and files they attach. The conversation isn't saved, and
 * the changes an answer suggests only once the user has reviewed them.
 */
class ChatViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application
    private val chat: AiChat = GeminiChat(application)
    private val lockedPdfs = LockedPdfOpener(application)

    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    private val _thinking = MutableStateFlow(false)
    val thinking: StateFlow<Boolean> = _thinking.asStateFlow()

    private val _draft = MutableStateFlow(ChatDraft())
    val draft: StateFlow<ChatDraft> = _draft.asStateFlow()

    private val _review = MutableStateFlow<OpenReview?>(null)

    /** Suggested changes open for review, or null when none are. */
    val review: StateFlow<OpenReview?> = _review.asStateFlow()

    private val busy get() = _thinking.value || _draft.value.reading

    /** Reads picked or scanned files on the phone; they're sent only with the next question. */
    fun attach(uris: List<Uri>) {
        if (uris.isEmpty() || busy) return
        _draft.update { it.copy(reading = true, skipped = 0, locked = 0) }
        viewModelScope.launch {
            uris.forEach { uri ->
                val attached = _draft.value.attachments.map { it.input }
                val left = MAX_FILE_BYTES - attached.sumOf { it.sentBytes }
                val read = readFiles(app, listOf(uri), limit = left)
                val opened = lockedPdfs.open(read.inputs, maxChars = pdfTextLeft(attached))
                // A locked PDF's text can be larger than the PDF itself.
                val [kept, tooLong] = opened.inputs.partition { it.sentBytes <= left }
                val isPdf = read.inputs.any { it is AiInput.File && it.mimeType == MIME_PDF }
                val file = ChatFile(displayName(app, uri), isPdf)
                _draft.update { draft ->
                    draft.copy(
                        attachments =
                            draft.attachments + kept.map { ChatAttachment(file, it) },
                        skipped =
                            draft.skipped + read.skipped + opened.unreadable + tooLong.size,
                        locked = draft.locked + opened.locked
                    )
                }
            }
            _draft.update { it.copy(reading = false) }
        }
    }

    fun removeAttachment(attachment: ChatAttachment) =
        _draft.update { it.copy(attachments = it.attachments - attachment) }

    /** Asks the last question again after it failed, with its files, which went back to the draft. */
    fun retry(data: ChatData?) {
        val messages = _messages.value
        if (messages.lastOrNull() !is ChatMessage.Problem || busy) return
        val question = messages.dropLast(1).lastOrNull() as? ChatMessage.Question ?: return
        _messages.value = messages.dropLast(2)
        ask(question.text, data)
    }

    fun ask(question: String, data: ChatData?) {
        val text = question.trim()
        if (text.isEmpty() || busy) return
        val sent = _draft.value
        _draft.value = ChatDraft()
        _messages.update { it + ChatMessage.Question(text, sent.attachments.map { a -> a.file }) }
        send(text, sent, data)
    }

    private fun send(text: String, sent: ChatDraft, data: ChatData?) {
        _thinking.value = true
        viewModelScope.launch {
            val result = when {
                !app.aiEnabledFlow().first() -> AiResult.Error(AiError.Disabled)
                data == null -> AiResult.Error(AiError.Failed)
                else -> chat.send(text, sent.attachments.map { it.input }, withSettings(data))
            }
            val reply = when (result) {
                is AiResult.Success -> with(result.value) { ChatMessage.Answer(text, proposal) }
                is AiResult.Error -> ChatMessage.Problem(result.reason)
            }
            // The files weren't answered about, so they stay for a retry or a reworded question.
            if (result is AiResult.Error) _draft.value = sent
            _messages.update { it + reply }
            _thinking.value = false
        }
    }

    /** Opens the changes the answer at [index] suggests, checked against the records as they are. */
    fun openReview(index: Int, data: ChatData?) {
        val answer = _messages.value.getOrNull(index) as? ChatMessage.Answer
        val proposal = answer?.proposal ?: return
        data ?: return
        viewModelScope.launch {
            val aliases = app.nameAliasesFlow().first()
            _review.value =
                OpenReview(index, reviewChanges(proposal, data.stored, aliases, data.now))
        }
    }

    fun closeReview() {
        _review.value = null
    }

    /** Shows how many changes of the answer at [index] were saved, 0 once that's undone. */
    fun setSaved(index: Int, count: Int) = _messages.update { messages ->
        messages.mapIndexed { i, message ->
            val answer = (message as? ChatMessage.Answer)?.takeIf { i == index }
            answer?.copy(saved = count) ?: message
        }
    }

    private suspend fun withSettings(data: ChatData) = data.copy(
        aliases = app.nameAliasesFlow().first(),
        maserPercentage = app.maserPercentageFlow().first(),
        basis = app.maserBasisFlow().first(),
        claimedTaxYears = app.claimedTaxYearsFlow().first(),
        dismissedPredictions = app.dismissedPredictionsFlow().first()
    )
}
