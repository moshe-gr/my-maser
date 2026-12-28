package com.example.mymaser.ai.chat

import com.example.mymaser.ai.query.QUERY_YEARS
import java.time.LocalDate
import java.time.format.DateTimeParseException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

// How the arguments Gemini called a tool with are read; one that makes no sense throws.

internal fun Map<String, JsonElement>.text(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

/** Passed as an empty text, which asks to clear it, rather than left out. */
internal fun Map<String, JsonElement>.isBlank(key: String): Boolean =
    (this[key] as? JsonPrimitive)?.contentOrNull?.isBlank() == true

internal fun Map<String, JsonElement>.number(key: String): Double? = text(key)?.let {
    val number = it.replace(",", "").toDoubleOrNull()
    requireNotNull(number?.takeIf(Double::isFinite)) { "$key must be a number, got $it" }
}

internal fun Map<String, JsonElement>.wholeNumber(key: String): Int? = number(key)?.toInt()

internal fun Map<String, JsonElement>.year(): Int? = wholeNumber("year")?.also {
    require(it in QUERY_YEARS) { "year must be a calendar year like 2026, got $it" }
}

internal fun Map<String, JsonElement>.choice(key: String, values: List<String>): String? =
    text(key)?.lowercase()?.also {
        require(it in values) { "$key must be one of $values, got $it" }
    }

internal fun Map<String, JsonElement>.choices(key: String, values: List<String>): List<String> =
    (this[key] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
        .map { it.trim().lowercase() }.distinct()
        .onEach { require(it in values) { "$key can only have $values, got $it" } }

internal fun Map<String, JsonElement>.items(key: String): List<JsonObject> =
    (this[key] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()

internal fun date(text: String): LocalDate = try {
    inRange(LocalDate.parse(text.trim()))
} catch (_: DateTimeParseException) {
    throw IllegalArgumentException("dates must look like 2026-01-31, got $text")
}

internal fun inRange(date: LocalDate): LocalDate = date.also {
    require(it.year in QUERY_YEARS) { "dates must be in $QUERY_YEARS, got $it" }
}
