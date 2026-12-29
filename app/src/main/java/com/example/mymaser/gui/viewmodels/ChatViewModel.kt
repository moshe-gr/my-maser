package com.example.mymaser.gui.viewmodels

import android.app.Application
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.mymaser.ai.chat.AiChat
import com.example.mymaser.ai.chat.ChatAnswer
import com.example.mymaser.ai.chat.GeminiChat
import com.example.mymaser.ai.chat.QuestionOutcome
import com.example.mymaser.ai.chat.RecordQuestions
import com.example.mymaser.ai.chat.askedAbout
import com.example.mymaser.ai.chat.pdfTextLeft
import com.example.mymaser.ai.gemini.AI_LOG_TAG
import com.example.mymaser.ai.gemini.AiError
import com.example.mymaser.ai.gemini.AiInput
import com.example.mymaser.ai.gemini.AiResult
import com.example.mymaser.ai.gemini.MAX_FILE_BYTES
import com.example.mymaser.ai.gemini.sentBytes
import com.example.mymaser.ai.query.AnswerAction
import com.example.mymaser.ai.query.ChatData
import com.example.mymaser.ai.query.GeminiQueryPlanner
import com.example.mymaser.ai.query.QueryAnswer
import com.example.mymaser.ai.query.StoredPatterns
import com.example.mymaser.ai.query.SuggestedQuestion
import com.example.mymaser.ai.query.actionsFor
import com.example.mymaser.ai.query.answerLocally
import com.example.mymaser.ai.query.marking
import com.example.mymaser.ai.query.mostAsked
import com.example.mymaser.ai.query.questionPatternsFlow
import com.example.mymaser.ai.reading.LockedPdfOpener
import com.example.mymaser.ai.reading.Unlocked
import com.example.mymaser.ai.reading.readFiles
import com.example.mymaser.ai.review.AppliedChanges
import com.example.mymaser.ai.review.ChangeReview
import com.example.mymaser.ai.review.ChatProposal
import com.example.mymaser.ai.review.ChosenChanges
import com.example.mymaser.ai.review.EntryPatch
import com.example.mymaser.ai.review.nameAliasesFlow
import com.example.mymaser.ai.review.reviewChanges
import com.example.mymaser.ai.review.savedAdds
import com.example.mymaser.core.WhileShown
import com.example.mymaser.document.MIME_PDF
import com.example.mymaser.document.ReadingBoard
import com.example.mymaser.document.ReadingProgress
import com.example.mymaser.document.ReadingStep
import com.example.mymaser.history.EntryWarning
import com.example.mymaser.history.NewEntry
import com.example.mymaser.history.claimedTaxYearsFlow
import com.example.mymaser.history.dismissedPredictionsFlow
import com.example.mymaser.preferences.aiEnabledFlow
import com.example.mymaser.preferences.maserBasisFlow
import com.example.mymaser.preferences.maserPercentageFlow
import com.example.mymaser.records.Notice
import com.example.mymaser.records.Notices
import com.example.mymaser.records.RecordChanges
import com.example.mymaser.records.RecordsSource
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val ATTACHING_STEPS = listOf(ReadingStep.Open, ReadingStep.CheckPictures)

sealed interface ChatMessage {
    data class Question(val text: String, val files: List<ChatFile> = emptyList()) : ChatMessage

    /** [saved] counts the changes of [proposal] the user saved the last time they reviewed it. */
    data class Answer(
        val text: String,
        val proposal: ChatProposal? = null,
        val saved: Int = 0,
        /** The stored ids of the proposal's added entries saved so far, by their place in it. */
        val savedAdds: Map<Int, Int> = emptyMap(),
        /** The entries whose suggested change was saved, and not undone. */
        val savedEdits: Set<Int> = emptySet(),
        /** Being saved: until it is, what's saved already would be offered again. */
        val saving: Boolean = false,
        /** What the phone worked out from the records itself; [text] then sums it up. */
        val result: QueryAnswer? = null,
        /** What the user may want to do next about it. */
        val actions: List<AnswerAction> = emptyList()
    ) : ChatMessage {
        /** Changes were saved from it, so it can't be replaced by another answer. */
        val isUsed: Boolean get() = saving || saved > 0
    }

    data class Problem(val error: AiError) : ChatMessage
}

internal fun ChatAnswer.toMessage() = ChatMessage.Answer(text, proposal)

/** The conversation with the answer at [index] changed, if it's still there. */
internal fun List<ChatMessage>.withAnswer(
    index: Int,
    change: (ChatMessage.Answer) -> ChatMessage.Answer
): List<ChatMessage> = mapIndexed { i, message ->
    if (i == index && message is ChatMessage.Answer) change(message) else message
}

/** The answer once [applied] was saved from it. When nothing could be, it stays as it was. */
internal fun ChatMessage.Answer.withSaved(chosen: ChosenChanges, applied: AppliedChanges) = copy(
    saved = applied.size.takeIf { it > 0 } ?: saved,
    savedAdds = savedAdds + savedAdds(chosen, applied),
    savedEdits = savedEdits + applied.edits.map { it.after.id },
    saving = false
)

/**
 * Goes back to what was saved [before], as an earlier part of the answer may still be. The ids of
 * added entries stay known: one the user edited since is kept, and one that's gone is offered
 * again anyway. Of the changed ones only those [undone] are forgotten.
 */
internal fun ChatMessage.Answer.withUndone(before: ChatMessage.Answer, undone: Set<Int>) =
    copy(saved = before.saved, savedEdits = savedEdits - (undone - before.savedEdits))

/** Whether a day to be reminded on was saved, other than one that was there before. */
internal val AppliedChanges.setsReminder: Boolean
    get() = added.any { it.followUpOn != null } || edits.any { [before, after] ->
        after.followUpOn != null && after.followUpOn != before.followUpOn
    }

/** How an attached file is shown; [name] is null when the phone doesn't give one. */
data class ChatFile(val name: String?, val isPdf: Boolean)

/** A file ready to send: a locked PDF's [input] is already its redacted text. */
class ChatAttachment(val file: ChatFile, val input: AiInput)

/**
 * Files waiting to be sent with the next question, and how many of the last picked were left out.
 * [statements] look like bank or card statements and [unchecked] couldn't be checked for one. They
 * wait for the user to say they may be sent, and a file in both is asked about twice.
 */
data class ChatDraft(
    val attachments: List<ChatAttachment> = emptyList(),
    val reading: Boolean = false,
    val skipped: Int = 0,
    val locked: Int = 0,
    val statements: List<ChatAttachment> = emptyList(),
    val unchecked: List<ChatAttachment> = emptyList()
) {
    /** Once the user let the [statements] be attached, or not. */
    fun statementsDecided(attach: Boolean) = copy(
        statements = emptyList(),
        unchecked = if (attach) unchecked else unchecked - statements
    )

    /**
     * With [file] as it was [opened], attached or waiting for the user's word. Of what may be sent
     * only [bytesLeft] fit: a locked PDF's text can be larger than the PDF itself.
     */
    internal fun adding(file: ChatFile, opened: Unlocked, bytesLeft: Int): ChatDraft {
        val [kept, tooLarge] = opened.inputs.partition { it.sentBytes <= bytesLeft }
        val held = (opened.statements + opened.unchecked).distinct()
            .associateWith { ChatAttachment(file, it) }
        return copy(
            attachments = attachments + kept.map { ChatAttachment(file, it) },
            skipped = skipped + opened.unreadable + tooLarge.size,
            locked = locked + opened.locked,
            statements = statements + opened.statements.map(held::getValue),
            unchecked = unchecked + opened.unchecked.map(held::getValue)
        )
    }

    /** What the user's word on the [statements] is enough for. */
    val onlyStatements: List<ChatAttachment> get() = statements - unchecked
}

/**
 * Suggested changes open for review. [message] is the place in the conversation of the answer that
 * suggests them, by itself or with a button; null when it's a card on Home that does.
 */
data class OpenReview(val message: Int?, val review: ChangeReview)

/**
 * Questions about the user's own records and files they attach. The conversation isn't saved, and
 * the changes an answer suggests only once the user has reviewed them.
 */
class ChatViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application
    private val source = RecordsSource.getInstance(application)
    private val changes = RecordChanges.getInstance(application)
    private val notices = Notices.instance
    private val chat: AiChat = GeminiChat(application)
    private val questions =
        RecordQuestions(GeminiQueryPlanner(application), StoredPatterns(application)) {
            Log.w(AI_LOG_TAG, "Couldn't read or save learned questions", it)
        }
    private val lockedPdfs = LockedPdfOpener(application)

    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    private val _thinking = MutableStateFlow(false)
    val thinking: StateFlow<Boolean> = _thinking.asStateFlow()

    private val _draft = MutableStateFlow(ChatDraft())
    val draft: StateFlow<ChatDraft> = _draft.asStateFlow()

    private var attaching: Job? = null
    private val board = ReadingBoard()

    /** How far the phone is with a file being attached. */
    val attachProgress: StateFlow<ReadingProgress?> = board.progress

    /** The records [mostAsked] has to be answerable from. */
    private val askedAbout = MutableStateFlow<ChatData?>(null)

    /** The user's own most-asked questions, which the phone answers without Gemini. */
    val mostAsked: StateFlow<List<String>> =
        combine(app.questionPatternsFlow(), askedAbout.filterNotNull()) { patterns, data ->
            mostAsked(patterns, withSettings(data))
        }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, WhileShown, emptyList())

    private val _review = MutableStateFlow<OpenReview?>(null)

    /** Suggested changes open for review, or null when none are. */
    val review: StateFlow<OpenReview?> = _review.asStateFlow()

    /** The review being opened; dropped when another is, or once one is saved. */
    private var opening: Job? = null

    /** The last question skipped the form, which a retry should too. */
    private var withoutForm = false

    private val busy get() = _thinking.value || _draft.value.reading

    /** The records as they are, which may change while an answer is on its way. */
    private fun data(): ChatData? = source.chatData()

    fun loadMostAsked() {
        data()?.let { askedAbout.value = it }
    }

    /** Reads picked or scanned files on the phone; they're sent only with the next question. */
    fun attach(uris: List<Uri>) {
        if (uris.isEmpty() || busy) return
        _draft.update { it.copy(skipped = 0, locked = 0) }
        attachEach(uris) { uri, reading ->
            val read = readFiles(app, listOf(uri), limit = bytesLeft())
            reading.change { it.copy(name = read.name) }
            val isPdf = read.inputs.any { it is AiInput.File && it.mimeType == MIME_PDF }
            val file = ChatFile(read.name, isPdf)
            _draft.update { it.copy(skipped = it.skipped + read.skipped) }
            add(file, read.inputs, reading)
        }
    }

    /** Runs [attach] for [all], one after the other, and shows how far it is. */
    private fun <T> attachEach(all: List<T>, attach: suspend (T, ReadingBoard.Reading) -> Unit) {
        _draft.update { it.copy(reading = true) }
        attaching = viewModelScope.launch {
            all.forEachIndexed { index, one ->
                val reading = board.start(
                    ReadingProgress(ATTACHING_STEPS, file = index + 1, files = all.size)
                )
                attach(one, reading)
            }
            attached()
        }
    }

    private fun attached() {
        attaching = null
        board.stop()
        _draft.update { it.copy(reading = false) }
    }

    /** Leaves out the file being read and those after it. What's attached already stays. */
    fun stopAttaching() {
        attaching?.cancel()
        attached()
    }

    /** Files that wait for the user's word are in memory too, and may be sent together. */
    private fun bytesLeft(): Int = with(_draft.value) {
        MAX_FILE_BYTES -
            (attachments + statements + unchecked).distinct().sumOf { it.input.sentBytes }
    }

    /** With [isAllowed] the user said that [inputs] may be sent, all of them. */
    private suspend fun add(
        file: ChatFile,
        inputs: List<AiInput>,
        reading: ReadingBoard.Reading,
        isAllowed: Boolean = false
    ) {
        val attached = _draft.value.attachments.map { it.input }
        val left = bytesLeft()
        val opened = lockedPdfs.open(
            inputs,
            pdfTextLeft(attached),
            allowStatements = isAllowed,
            sendWhole = if (isAllowed) {
                inputs.filterIsInstance<AiInput.File>().toSet()
            } else {
                emptySet()
            },
            onPictures = { share ->
                reading.change { it.reading(ReadingStep.CheckPictures, share) }
            }
        )
        _draft.update { it.adding(file, opened, left) }
    }

    /** What the user decided about the statements among the files: attach them, or leave them out. */
    fun decideStatements(attach: Boolean) {
        if (busy) return
        val allowed = _draft.value.onlyStatements
        _draft.update { it.statementsDecided(attach) }
        if (attach) attachAllowed(allowed)
    }

    /** The same about the files that couldn't be checked, asked after the statements. */
    fun decideUnchecked(attach: Boolean) {
        if (busy) return
        val allowed = _draft.value.unchecked
        _draft.update { it.copy(unchecked = emptyList()) }
        if (attach) attachAllowed(allowed)
    }

    private fun attachAllowed(allowed: List<ChatAttachment>) {
        if (allowed.isEmpty()) return
        attachEach(allowed) { one, reading ->
            reading.change { it.copy(name = one.file.name) }
            add(one.file, listOf(one.input), reading, isAllowed = true)
        }
    }

    fun removeAttachment(attachment: ChatAttachment) =
        _draft.update { it.copy(attachments = it.attachments - attachment) }

    /** Asks the last question again after it failed, with its files, which went back to the draft. */
    fun retry(describe: (QueryAnswer) -> String) {
        val messages = _messages.value
        if (messages.lastOrNull() !is ChatMessage.Problem || busy) return
        val question = messages.dropLast(1).lastOrNull() as? ChatMessage.Question ?: return
        _messages.value = messages.dropLast(2)
        ask(question.text, describe.takeUnless { withoutForm })
    }

    /**
     * [describe] puts an answer the phone worked out into words; without it the question goes
     * straight to the conversation with Gemini.
     */
    fun ask(question: String, describe: ((QueryAnswer) -> String)?) {
        val text = question.trim()
        if (text.isEmpty() || busy) return
        val sent = _draft.value
        _draft.value = ChatDraft()
        _messages.update { it + ChatMessage.Question(text, sent.attachments.map { a -> a.file }) }
        send(text, sent, describe)
    }

    /** Asks the last question again in the conversation with Gemini, as its form was wrong. */
    fun askInstead() {
        val last = _messages.value.lastOrNull() as? ChatMessage.Answer
        if (last?.result == null || last.isUsed || busy) return
        val current = data() ?: return
        val question =
            _messages.value.dropLast(1).lastOrNull() as? ChatMessage.Question ?: return
        chat.forgetLast()
        viewModelScope.launch { questions.misunderstood(current) }
        _messages.update { it.dropLast(1) }
        send(question.text, ChatDraft(), describe = null)
    }

    /**
     * Answers the last question about [name], picked from the names suggested for it. What the
     * phone can't answer about it either goes on to Gemini.
     */
    fun askAbout(name: String, describe: (QueryAnswer) -> String) {
        val unknown = lastResult() as? QueryAnswer.UnknownName ?: return
        if (busy) return
        val now = data() ?: return
        val question =
            _messages.value.dropLast(1).lastOrNull() as? ChatMessage.Question ?: return
        _thinking.value = true
        viewModelScope.launch {
            val current = withSettings(now)
            val answer = withContext(Dispatchers.Default) {
                questions.answerAbout(unknown, name, current)
            }
            chat.forgetLast()
            if (answer == null) {
                val meant = unknown.askedAbout(question.text, name)
                _messages.update { it.dropLast(2) + ChatMessage.Question(meant) }
                send(meant, ChatDraft(), describe = null)
                return@launch
            }
            val reply = remembered(question.text, answer, current, describe)
            _messages.update { it.dropLast(1) + reply }
            openIfAsked(reply)
            _thinking.value = false
        }
    }

    private fun lastResult(): QueryAnswer? =
        (_messages.value.lastOrNull() as? ChatMessage.Answer)?.result

    /** The answer's words are kept for a later question to Gemini, but not its table. */
    private suspend fun remembered(
        question: String,
        answer: QueryAnswer,
        data: ChatData,
        describe: (QueryAnswer) -> String
    ): ChatMessage.Answer {
        val text = describe(answer)
        chat.remember(question, text, data)
        return ChatMessage.Answer(
            text,
            proposal = (answer as? QueryAnswer.Changes)?.proposal,
            result = answer,
            actions = actionsFor(answer, data)
        )
    }

    /**
     * Answers one of the suggested questions on the phone, in the words [describe] gives. With files
     * attached the question may be about them, so it's asked like any other.
     */
    fun askSuggested(question: SuggestedQuestion, text: String, describe: (QueryAnswer) -> String) {
        val now = data()
        if (now == null || _draft.value.attachments.isNotEmpty()) {
            ask(text, describe)
            return
        }
        if (busy) return
        _thinking.value = true
        _messages.update { it + ChatMessage.Question(text) }
        viewModelScope.launch {
            val current = withSettings(now)
            val answer = QueryAnswer.Known(answerLocally(question, current))
            val words = describe(answer)
            withContext(Dispatchers.Default) { questions.note(text, current) }
            chat.remember(text, words, current)
            _messages.update {
                it + ChatMessage.Answer(words, actions = actionsFor(answer, current))
            }
            _thinking.value = false
        }
    }

    private fun send(text: String, sent: ChatDraft, describe: ((QueryAnswer) -> String)?) {
        _thinking.value = true
        withoutForm = describe == null
        viewModelScope.launch {
            val asked = data()
            val reply = when {
                !app.aiEnabledFlow().first() -> ChatMessage.Problem(AiError.Disabled)
                asked == null -> ChatMessage.Problem(AiError.Failed)
                else -> reply(text, sent, withSettings(asked), describe)
            }
            // The files weren't answered about, so they stay for a retry or a reworded question.
            if (reply is ChatMessage.Problem) _draft.value = sent
            _messages.update { it + reply }
            _thinking.value = false
            openIfAsked(reply)
        }
    }

    /**
     * A change the user asked for opens right away, as reviewing it is all that's left to do,
     * unless they opened another review meanwhile. Its own button opens it then.
     */
    private fun openIfAsked(reply: ChatMessage) {
        if (_review.value != null || opening?.isActive == true) return
        if ((reply as? ChatMessage.Answer)?.result is QueryAnswer.Changes) {
            openReview(_messages.value.lastIndex)
        }
    }

    private suspend fun reply(
        text: String,
        sent: ChatDraft,
        data: ChatData,
        describe: ((QueryAnswer) -> String)?
    ): ChatMessage {
        // A question with a file, or after one, may be about it, which the form can't tell.
        val withFiles = sent.attachments.isNotEmpty() || chat.hasFiles
        if (describe != null && !withFiles) {
            val outcome = withContext(Dispatchers.Default) { questions.answer(text, data) }
            val remembered = outcome is QuestionOutcome.Answered && outcome.fromMemory
            Log.d(
                AI_LOG_TAG,
                "question: ${outcome::class.simpleName}, remembered=$remembered"
            )
            when (outcome) {
                is QuestionOutcome.Answered ->
                    return remembered(text, outcome.answer, data, describe)

                is QuestionOutcome.Failed -> return ChatMessage.Problem(outcome.error)

                QuestionOutcome.NotForTheForm -> Unit
            }
        } else if (describe != null) {
            withContext(Dispatchers.Default) { questions.note(text, data) }
        }
        return when (val result = chat.send(text, sent.attachments.map { it.input }, data)) {
            is AiResult.Success -> result.value.toMessage()
            is AiResult.Error -> ChatMessage.Problem(result.reason)
        }
    }

    /** Opens the changes the answer at [index] suggests, checked against the records as they are. */
    fun openReview(index: Int) {
        val answer = _messages.value.getOrNull(index) as? ChatMessage.Answer
        openReview(answer?.proposal ?: return, message = index)
    }

    /** Opens changes that a button under the last answer suggests, which count as saved from it. */
    fun openFromAnswer(proposal: ChatProposal) =
        openReview(proposal, message = _messages.value.lastIndex)

    /** Opens changes that a card suggests, or a button under the answer at [message]. */
    fun openReview(proposal: ChatProposal, message: Int? = null) {
        val data = data()
        val answer = message?.let { _messages.value.getOrNull(it) as? ChatMessage.Answer }
        if (data == null || answer?.saving == true) return
        opening?.cancel()
        opening = viewModelScope.launch {
            val aliases = app.nameAliasesFlow().first()
            val review = reviewChanges(
                proposal,
                data.stored,
                aliases,
                data.now,
                answer?.savedAdds.orEmpty(),
                answer?.savedEdits.orEmpty()
            )
            _review.value = OpenReview(message, review)
        }
    }

    /** Opens a reminder about the entry [id] on [day] for review. */
    fun remind(id: Int, day: LocalDate) {
        val data = data() ?: return
        openFromAnswer(data.marking(listOf(id), EntryPatch(remindOn = day)))
    }

    fun closeReview() {
        _review.value = null
    }

    fun check(entry: NewEntry): EntryWarning? = source.check(entry)

    /** Closes the review and saves what was [chosen] in it, once even if it's tapped twice. */
    fun saveReview(chosen: ChosenChanges) {
        // From a double tap on the answer: it would offer what's being saved again.
        opening?.cancel()
        val message = (_review.getAndUpdate { null } ?: return).message
        if (message != null) {
            _messages.update { it.withAnswer(message) { answer -> answer.copy(saving = true) } }
        }
        val messages = _messages
        changes.start {
            val applied = applyChanges(chosen)
            val before = message?.let { markSaved(it, chosen, applied) }
            if (applied.size == 0) {
                notices.post(Notice.NamesNotSaved)
                return@start
            }
            val withNames = applied.links == chosen.links.size
            notices.post(Notice.ChangesSaved(applied.size, withNames)) {
                start {
                    val undone = undoChanges(applied)
                    if (message != null && before != null) {
                        messages.update {
                            it.withAnswer(message) { answer -> answer.withUndone(before, undone) }
                        }
                    }
                }
            }
            if (applied.setsReminder) notices.checkReminders(app)
        }
    }

    /**
     * Remembers what was saved from the answer at [index], and returns that answer as it was before,
     * for [withUndone].
     */
    private fun markSaved(
        index: Int,
        chosen: ChosenChanges,
        applied: AppliedChanges
    ): ChatMessage.Answer? {
        val before = _messages.value.getOrNull(index) as? ChatMessage.Answer ?: return null
        _messages.update { it.withAnswer(index) { answer -> answer.withSaved(chosen, applied) } }
        return before
    }

    private suspend fun withSettings(data: ChatData) = data.copy(
        aliases = app.nameAliasesFlow().first(),
        maserPercentage = app.maserPercentageFlow().first(),
        basis = app.maserBasisFlow().first(),
        claimedTaxYears = app.claimedTaxYearsFlow().first(),
        dismissedPredictions = app.dismissedPredictionsFlow().first()
    )
}
