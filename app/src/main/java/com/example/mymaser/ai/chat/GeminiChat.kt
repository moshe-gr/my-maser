package com.example.mymaser.ai.chat

import android.content.Context
import android.util.Log
import com.example.mymaser.ai.gemini.AI_LOG_TAG
import com.example.mymaser.ai.gemini.AiError
import com.example.mymaser.ai.gemini.AiInput
import com.example.mymaser.ai.gemini.AiResult
import com.example.mymaser.ai.gemini.CHAT_MODELS
import com.example.mymaser.ai.gemini.DOCUMENT_MODELS
import com.example.mymaser.ai.gemini.MAX_FILE_BYTES
import com.example.mymaser.ai.gemini.TEXT_ROOM_BYTES
import com.example.mymaser.ai.gemini.addInputs
import com.example.mymaser.ai.gemini.geminiOrNull
import com.example.mymaser.ai.gemini.geminiWithFallback
import com.example.mymaser.ai.gemini.requestOptions
import com.example.mymaser.ai.gemini.sentBytes
import com.example.mymaser.ai.gemini.utf8Size
import com.example.mymaser.ai.query.ChatData
import com.example.mymaser.ai.reading.MAX_CHAT_PDF_TEXT_CHARS
import com.example.mymaser.ai.reading.lockedPdfChars
import com.example.mymaser.ai.review.ChatProposal
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.FunctionCallPart
import com.google.firebase.ai.type.FunctionDeclaration
import com.google.firebase.ai.type.FunctionResponsePart
import com.google.firebase.ai.type.InlineDataPart
import com.google.firebase.ai.type.Part
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.TextPart
import com.google.firebase.ai.type.Tool
import com.google.firebase.ai.type.content
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** An answer, with the changes it suggests for the user to review when they asked for any. */
data class ChatAnswer(val text: String, val proposal: ChatProposal? = null)

/** A conversation about the user's records; [ChatData] is read fresh for every question. */
interface AiChat {
    /** A file was attached to a question before, which later ones may be about. */
    val hasFiles: Boolean

    /** [files] were attached to this question; later questions can refer to them too. */
    suspend fun send(question: String, files: List<AiInput>, data: ChatData): AiResult<ChatAnswer>

    /**
     * Keeps a question answered on the phone in the conversation. It's sent only if the user asks
     * another one, which may be about it.
     */
    suspend fun remember(question: String, answer: String, data: ChatData)

    /** Takes back what [remember] just kept, as the answer wasn't to what was asked. */
    fun forgetLast()
}

internal const val DROPPED_FILE = "(A file attached here earlier is no longer available.)"

/**
 * The conversation with only the latest attached files that fit in [limit] bytes beside its text,
 * since every request sends all of it again and Gemini caps a request's size. A locked PDF's text is
 * a file too, and [pdfChars] of it are kept, as Gemini also limits how much text is sent a minute.
 * Empty when even the text is too long, so the question can still be answered.
 */
internal fun keepLatestFiles(
    history: List<Content>,
    limit: Int,
    pdfChars: Int = MAX_CHAT_PDF_TEXT_CHARS
): List<Content> {
    var left = limit - history.flatMap { it.parts }
        .filter { it.pdfChars() == null }.sumOf { it.textSize() }
    var charsLeft = pdfChars
    if (left < -TEXT_ROOM_BYTES) return emptyList()
    return history.asReversed().map { message ->
        val parts = message.parts.asReversed().map { part ->
            val chars = part.pdfChars()
            val size = when {
                part is InlineDataPart -> part.inlineData.size
                chars != null -> part.textSize()
                else -> return@map part
            }
            if (size <= left && (chars ?: 0) <= charsLeft) {
                left -= size
                charsLeft -= chars ?: 0
                part
            } else {
                if (size > left) left = 0 else charsLeft = 0
                TextPart(DROPPED_FILE)
            }
        }
        message.copy(parts = parts.asReversed())
    }.asReversed()
}

/** How much more text of locked PDFs a question with [files] can take. */
internal fun pdfTextLeft(files: List<AiInput>): Int = MAX_CHAT_PDF_TEXT_CHARS -
    files.filterIsInstance<AiInput.Text>().sumOf { lockedPdfChars(it.text) ?: 0 }

private fun Part.pdfChars(): Int? = (this as? TextPart)?.let { lockedPdfChars(it.text) }

/**
 * How many files the conversation is about, with [added] ones attached to this question. One since
 * dropped from [earlier] still counts, as the user may ask about it.
 */
internal fun filesInConversation(added: Int, earlier: List<Content>, before: Int): Int =
    added + if (earlier.isEmpty()) 0 else before

/**
 * The [documents] a question can use without reading them again. None beside an [added] file, which
 * is read afresh so its answers can't come from the one before, or without the [earlier] conversation.
 */
internal fun documentsFor(
    added: Int,
    earlier: List<Content>,
    documents: DocumentReads
): DocumentReads = if (added == 0 && earlier.isNotEmpty()) documents else emptyMap()

/**
 * A tool's result, the documents to remember after it ([read] unless it compared one), and the
 * changes it prepared, if any.
 */
internal fun runTool(
    name: String,
    args: Map<String, JsonElement>,
    data: ChatData,
    read: DocumentReads,
    files: Int
): Triple<Map<String, Any?>, DocumentReads, ChatProposal?> {
    if (name == ChatTools.PROPOSE) {
        val [result, proposal] = ChatTools.propose(args, data, read, files)
        return Triple(result, read, proposal)
    }
    if (name != ChatTools.COMPARE) return Triple(ChatTools.run(name, args, data), read, null)
    val completed = ChatTools.withDocument(args, read, files)
    val result = ChatTools.run(name, completed, data)
    val known = if ("error" in result) read else ChatTools.remember(completed, read)
    return Triple(result, known, null)
}

/**
 * [result] of a call for changes, telling the model what became of the [earlier] ones from the same
 * answer: the [proposed] ones took their place, or they still wait when this call prepared none.
 */
internal fun notingEarlier(
    result: Map<String, Any?>,
    proposed: ChatProposal?,
    earlier: ChatProposal?
): Map<String, Any?> = when {
    earlier == null -> result

    proposed != null -> result + (
        "replaced_earlier_changes" to "These took the place of the ${earlier.size} proposed " +
            "before in this answer. If the user needs both, call again once with all of them."
        )

    else -> result + (
        "earlier_changes_still_waiting" to "This call prepared nothing, so the ${earlier.size} " +
            "proposed before in this answer are still waiting for the user's review."
        )
}

/** What a part adds to a request besides files; tool results stay in the conversation too. */
private fun Part.textSize(): Int = when (this) {
    is TextPart -> text.utf8Size()
    is FunctionResponsePart -> response.toString().utf8Size()
    is FunctionCallPart -> args.toString().utf8Size()
    else -> 0
}

/**
 * Gemini answers by calling [ChatTools] on the phone, so only the totals it asks for, the entries a
 * question is about, in capped lists (100 entries, or 200 totals by name, month or year), and the
 * files the user attached are sent. Saved names are sent as [NameCodes], except in a conversation
 * with a file. The conversation lives only as long as this object.
 */
class GeminiChat(context: Context) : AiChat {

    private val appContext = context.applicationContext
    private val history = mutableListOf<Content>()

    /** Files attached in [history]; later questions may still be about them. */
    private var fileCount = 0

    override val hasFiles: Boolean get() = fileCount > 0

    private var documents: DocumentReads = emptyMap()

    /** Whether the last two messages came from [remember]. */
    private var remembered = false

    private val codes = NameCodes()

    private val models by lazy { modelsFor(CHAT_MODELS) }

    private val documentModels by lazy { modelsFor(DOCUMENT_MODELS) }

    private fun modelsFor(names: List<String>): List<GenerativeModel> {
        val ai = geminiOrNull(appContext) ?: return emptyList()
        return names.map { name ->
            ai.generativeModel(
                modelName = name,
                tools = listOf(Tool.functionDeclarations(ToolSpecs.all.map { it.toDeclaration() })),
                systemInstruction = content { text(ToolSpecs.SYSTEM_PROMPT) },
                requestOptions = requestOptions(name, names)
            )
        }
    }

    override suspend fun send(
        question: String,
        files: List<AiInput>,
        data: ChatData
    ): AiResult<ChatAnswer> {
        val today = data.now.toLocalDate()
        val plain = ChatTools.framedQuestion(question, today, files.size)
        val asking = files.sumOf { it.sentBytes } + plain.utf8Size()
        val kept = keepLatestFiles(history, MAX_FILE_BYTES - asking, pdfTextLeft(files))
        val inConversation = filesInConversation(files.size, kept, fileCount)
        // Gemini has to match a document's names to the user's, sometimes across languages.
        val hidesNames = inConversation == 0
        val [earlier, framed] = withContext(Dispatchers.Default) {
            codes.know(data.savedNames())
            val earlier = if (hidesNames) kept.hidingNames(codes) else kept.mapText(codes::reveal)
            val framed =
                if (hidesNames) ChatTools.framedQuestion(question, today, codes = codes) else plain
            earlier to framed
        }
        val chosen = if (inConversation > 0) documentModels else models
        if (chosen.isEmpty()) return AiResult.Error(AiError.NotConfigured)
        return geminiWithFallback(chosen) { model ->
            val turn = mutableListOf(
                content {
                    addInputs(files)
                    text(framed)
                }
            )
            var read = documentsFor(files.size, earlier, documents)
            var proposal: ChatProposal? = null
            repeat(MAX_TOOL_ROUNDS) { round ->
                val started = System.currentTimeMillis()
                val response = model.generateContent(earlier + turn)
                val candidate = response.candidates.firstOrNull()
                Log.d(
                    AI_LOG_TAG,
                    "chat round $round: ${System.currentTimeMillis() - started} ms, " +
                        "finish=${candidate?.finishReason?.name}, " +
                        "parts=${candidate?.content?.parts?.map { it::class.simpleName }}"
                )
                val reply =
                    candidate?.content ?: return@geminiWithFallback AiResult.Error(AiError.Failed)
                turn += reply
                val calls = reply.parts.filterIsInstance<FunctionCallPart>()
                if (calls.isEmpty()) {
                    val text = reply.parts.filterIsInstance<TextPart>().filterNot { it.isThought }
                    val answer =
                        ChatTools.cleanAnswer(codes.reveal(text.joinToString("") { it.text }))
                    if (answer.isEmpty()) {
                        Log.w(AI_LOG_TAG, "chat reply had no text")
                        return@geminiWithFallback AiResult.Error(AiError.Failed)
                    }
                    history.clear()
                    history += earlier + turn
                    fileCount = inConversation
                    documents = read
                    remembered = false
                    return@geminiWithFallback AiResult.Success(ChatAnswer(answer, proposal))
                }
                val results = withContext(Dispatchers.Default) {
                    calls.map { call ->
                        val args = call.args.mapValues { it.value.mapText(codes::reveal) }
                        val [returned, known, proposed] =
                            runTool(call.name, args, data, read, inConversation)
                        read = known
                        val result = if (call.name == ChatTools.PROPOSE) {
                            notingEarlier(returned, proposed, proposal)
                        } else {
                            returned
                        }
                        proposal = proposed ?: proposal
                        // Not the error itself, which can quote the document.
                        Log.d(
                            AI_LOG_TAG,
                            "tool ${call.name}(${call.args.keys}, " +
                                "items=${(call.args["items"] as? JsonArray)?.size}) " +
                                "-> ${if ("error" in result) "failed" else "ok"}"
                        )
                        val response = result.toJsonObject()
                        FunctionResponsePart(
                            call.name,
                            if (hidesNames) response.mapText(codes::hide) else response,
                            call.id
                        )
                    }
                }
                turn += content("user") { results.forEach { part(it) } }
            }
            Log.w(AI_LOG_TAG, "chat gave up after $MAX_TOOL_ROUNDS tool rounds")
            AiResult.Error(AiError.Failed)
        }
    }

    override suspend fun remember(question: String, answer: String, data: ChatData) {
        // Now, as a name deleted before the next question is sent would no longer be known.
        withContext(Dispatchers.Default) { codes.know(data.savedNames()) }
        history += content { text(ChatTools.framedQuestion(question, data.now.toLocalDate())) }
        history += content("model") { text(answer) }
        remembered = true
    }

    override fun forgetLast() {
        if (!remembered) return
        repeat(2) { history.removeAt(history.lastIndex) }
        remembered = false
    }

    private companion object {
        const val MAX_TOOL_ROUNDS = 6

        fun ChatTool.toDeclaration() = FunctionDeclaration(
            name = name,
            description = description,
            parameters = parameters.mapValues { [_, param] -> param.toSchema() },
            optionalParameters = optional
        )

        fun ChatParam.toSchema(): Schema = when (this) {
            is ChatParam.Text -> Schema.string(description)

            is ChatParam.Number -> Schema.double(description)

            is ChatParam.Choice -> Schema.enumeration(values, description)

            is ChatParam.Choices ->
                Schema.array(Schema.enumeration(values), description)

            is ChatParam.Items -> Schema.array(
                Schema.obj(
                    properties = fields.mapValues { [_, field] -> field.toSchema() },
                    optionalProperties = fields.keys.filterNot { it in required }
                ),
                description
            )
        }

        fun Map<*, *>.toJsonObject(): JsonObject =
            JsonObject(entries.associate { (key, value) -> key.toString() to value.toJson() })

        fun Any?.toJson(): JsonElement = when (this) {
            null -> JsonNull
            is Number -> JsonPrimitive(this)
            is Boolean -> JsonPrimitive(this)
            is Map<*, *> -> toJsonObject()
            is List<*> -> JsonArray(map { it.toJson() })
            else -> JsonPrimitive(toString())
        }
    }
}
