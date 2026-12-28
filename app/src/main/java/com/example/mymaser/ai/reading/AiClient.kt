package com.example.mymaser.ai.reading

import android.content.Context
import com.example.mymaser.ai.gemini.AiInput
import com.example.mymaser.ai.gemini.AiResult
import com.example.mymaser.ai.gemini.askForJson
import com.example.mymaser.ai.gemini.documentModels
import com.google.firebase.ai.type.Schema

interface AiClient {
    /** The model's raw JSON reply for [inputs], following [EXTRACTION_PROMPT]. */
    suspend fun extract(inputs: List<AiInput>): AiResult<String>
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
