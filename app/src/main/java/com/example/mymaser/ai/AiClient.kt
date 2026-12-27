package com.example.mymaser.ai

import android.content.Context
import android.util.Log
import com.example.mymaser.document.PAY_MONTH
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.ai.FirebaseAI
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.APINotConfiguredException
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.FirebaseAIException
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.InvalidAPIKeyException
import com.google.firebase.ai.type.InvalidLocationException
import com.google.firebase.ai.type.PermissionMissingException
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestOptions
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ServiceDisabledException
import com.google.firebase.ai.type.UnsupportedUserLocationException
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Something to read: free text, or a file such as a photo or a PDF. */
sealed interface AiInput {
    /** [isReady] when it can be sent as it is: already redacted, or the user's own note. */
    data class Text(val text: String, val isReady: Boolean = false) : AiInput

    class File(val bytes: ByteArray, val mimeType: String) : AiInput
}

/** How much of [MAX_FILE_BYTES] this takes; a locked PDF's text counts too. */
internal val AiInput.sentBytes: Int
    get() = when (this) {
        is AiInput.Text -> text.utf8Size()
        is AiInput.File -> bytes.size
    }

internal fun String.utf8Size(): Int = encodeToByteArray().size

sealed interface AiResult<out T> {
    data class Success<T>(val value: T) : AiResult<T>

    data class Error(val reason: AiError) : AiResult<Nothing>
}

enum class AiError {
    /** google-services.json is missing, so Firebase never started. */
    NotConfigured,

    /** The user hasn't turned on AI features in Settings. */
    Disabled,
    QuotaExceeded,
    Network,

    /** Gemini is overloaded right now; trying again shortly usually works. */
    Busy,

    /** Gemini can't be used at all (key, API, permission or location); every request fails the same way. */
    Unavailable,
    Failed
}

internal fun Content.Builder.addInputs(inputs: List<AiInput>) = inputs.forEach {
    when (it) {
        is AiInput.Text -> text(it.text)
        is AiInput.File -> inlineData(it.bytes, it.mimeType)
    }
}

interface AiClient {
    /** The model's raw JSON reply for [inputs], following [EXTRACTION_PROMPT]. */
    suspend fun extract(inputs: List<AiInput>): AiResult<String>
}

/**
 * Free-tier models; the aliases follow Google's current releases. Each has its own daily quota and
 * load, and Flash's free quota is small (about 20 requests a day), so callers list them in order of
 * preference and fall back to the other when one is busy or used up.
 */
internal const val GEMINI_FLASH = "gemini-flash-latest"
internal const val GEMINI_FLASH_LITE = "gemini-flash-lite-latest"

/** Reading documents benefits most from the stronger model. */
internal val DOCUMENT_MODELS = listOf(GEMINI_FLASH, GEMINI_FLASH_LITE)

private const val BUSY_RETRY_DELAY_MS = 1_500L
private val BUSY_HINTS =
    listOf(
        "high demand",
        "overloaded",
        "unavailable",
        "503",
        "try again later",
        "deadline expired",
        "internal error"
    )

/** A Gemini server error: transient ones are [AiError.Busy], so callers fall back or try again later. */
internal fun serverError(message: String?): AiError = if (BUSY_HINTS.any {
        message.orEmpty().contains(it, ignoreCase = true)
    }
) {
    AiError.Busy
} else {
    AiError.Failed
}

private fun FirebaseAIException.isProjectWide(): Boolean =
    this is InvalidAPIKeyException || this is ServiceDisabledException ||
        this is APINotConfiguredException ||
        this is PermissionMissingException || this is UnsupportedUserLocationException ||
        this is InvalidLocationException

/** How long a request waits for a model that has another to fall back to; the last gets the default 3 minutes. */
private const val FALLBACK_AFTER_MS = 60_000L

/** The timeout for [model], one of [models] tried in order, see [FALLBACK_AFTER_MS]. */
internal fun requestOptions(model: String, models: List<String>): RequestOptions =
    if (model == models.last()) RequestOptions() else RequestOptions(FALLBACK_AFTER_MS)

private val appCheckInstalled = AtomicBoolean(false)

/** The Gemini service, or null when google-services.json is missing and Firebase never started. */
internal fun geminiOrNull(context: Context): FirebaseAI? {
    if (FirebaseApp.getApps(context).isEmpty()) return null
    if (appCheckInstalled.compareAndSet(false, true)) installAppCheck()
    return Firebase.ai(backend = GenerativeBackend.googleAI())
}

/** Runs a Gemini call, turning its failures into an [AiError]. */
internal suspend fun <T> geminiCall(block: suspend () -> AiResult<T>): AiResult<T> = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (e: QuotaExceededException) {
    Log.w(AI_LOG_TAG, "Gemini quota exceeded", e)
    AiResult.Error(AiError.QuotaExceeded)
} catch (e: ServerException) {
    Log.w(AI_LOG_TAG, "Gemini server error", e)
    AiResult.Error(serverError(e.message))
} catch (e: RequestTimeoutException) {
    Log.w(AI_LOG_TAG, "Gemini took too long", e)
    AiResult.Error(AiError.Busy)
} catch (e: FirebaseAIException) {
    Log.w(AI_LOG_TAG, "Gemini call failed", e)
    AiResult.Error(
        when {
            e.cause is IOException -> AiError.Network
            e.isProjectWide() -> AiError.Unavailable
            else -> AiError.Failed
        }
    )
} catch (e: IOException) {
    Log.w(AI_LOG_TAG, "Gemini unreachable", e)
    AiResult.Error(AiError.Network)
}

internal const val AI_LOG_TAG = "MyMaserAi"

private val FALL_BACK_ON = setOf(AiError.Busy, AiError.QuotaExceeded)

/** Runs [block] on each of [models] in turn while Gemini reports it's busy or out of quota. */
internal suspend fun <T> geminiWithFallback(
    models: List<GenerativeModel>,
    isAllowed: suspend () -> Boolean = { true },
    block: suspend (GenerativeModel) -> AiResult<T>
): AiResult<T> = withFallback(
    models,
    beforeNext = { index ->
        Log.i(AI_LOG_TAG, "Gemini model $index of ${models.size} unavailable, trying the next one")
        delay(BUSY_RETRY_DELAY_MS.milliseconds)
    },
    isAllowed = isAllowed
) { model -> geminiCall { block(model) } }

/**
 * Calls each of [models] in turn while the result is busy or out of quota; [beforeNext] runs before
 * each fallback. None is called once [isAllowed] says no.
 */
internal suspend fun <M, T> withFallback(
    models: List<M>,
    beforeNext: suspend (index: Int) -> Unit,
    isAllowed: suspend () -> Boolean = { true },
    call: suspend (M) -> AiResult<T>
): AiResult<T> {
    var result: AiResult<T> = AiResult.Error(AiError.Busy)
    models.forEachIndexed { index, model ->
        if (index > 0) beforeNext(index)
        if (!isAllowed()) return AiResult.Error(AiError.Disabled)
        result = call(model)
        if ((result as? AiResult.Error)?.reason !in FALL_BACK_ON) return result
    }
    return result
}

/**
 * The models that read documents by [prompt] and answer as [schema] says, or none when Firebase
 * never started. [timeout] is that of a model by its name.
 */
internal fun documentModels(
    context: Context,
    prompt: String,
    schema: Schema,
    timeout: (String) -> RequestOptions = { requestOptions(it, DOCUMENT_MODELS) }
): List<GenerativeModel> {
    val ai = geminiOrNull(context) ?: return emptyList()
    return DOCUMENT_MODELS.map { name ->
        ai.generativeModel(
            modelName = name,
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = schema
            },
            systemInstruction = content { text(prompt) },
            requestOptions = timeout(name)
        )
    }
}

/**
 * The raw JSON reply of the first of these models that isn't busy or out of quota. Off the main
 * thread, as Firebase turns all of the files into text on the one it's called from.
 */
internal suspend fun List<GenerativeModel>.askForJson(
    inputs: List<AiInput>,
    isAllowed: suspend () -> Boolean = { true }
): AiResult<String> {
    if (isEmpty()) return AiResult.Error(AiError.NotConfigured)
    return withContext(Dispatchers.Default) {
        val request = content { addInputs(inputs) }
        geminiWithFallback(this@askForJson, isAllowed) { model ->
            val reply = model.generateContent(request).text
            if (reply.isNullOrBlank()) AiResult.Error(AiError.Failed) else AiResult.Success(reply)
        }
    }
}

class GeminiAiClient private constructor(context: Context) : AiClient {

    private val appContext: Context = context.applicationContext

    private val models by lazy { documentModels(appContext, EXTRACTION_PROMPT, extractionSchema) }

    override suspend fun extract(inputs: List<AiInput>): AiResult<String> =
        models.askForJson(inputs)

    companion object {
        private val extractionSchema: Schema = with(ExtractionFields) {
            Schema.obj(
                mapOf(
                    ENTRIES to Schema.array(
                        Schema.obj(
                            properties = mapOf(
                                KIND to Schema.enumeration(listOf(KIND_INCOME, KIND_DONATION)),
                                NAME to Schema.string("Employer, payer or organisation"),
                                AMOUNT to Schema.double(),
                                GROSS to Schema.double("Payslip gross pay"),
                                NET to Schema.double("Payslip net pay"),
                                CURRENCY to Schema.string("ISO 4217 code"),
                                DATE to Schema.string("YYYY-MM-DD"),
                                PAY_MONTH to Schema.string("YYYY-MM, the month a payslip is for"),
                                TAX_CREDIT to
                                    Schema.boolean("Donation recognised under section 46"),
                                RECEIPT to Schema.string("Number of a donation receipt")
                            ),
                            optionalProperties = listOf(
                                GROSS,
                                NET,
                                CURRENCY,
                                DATE,
                                PAY_MONTH,
                                TAX_CREDIT,
                                RECEIPT
                            )
                        )
                    )
                )
            )
        }

        @Volatile
        private var instance: GeminiAiClient? = null

        fun getInstance(context: Context): GeminiAiClient = instance ?: synchronized(this) {
            instance ?: GeminiAiClient(context).also { instance = it }
        }
    }
}
