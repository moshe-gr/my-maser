package com.example.mymaser.document

import java.io.File
import java.time.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private val TODAY = LocalDate.of(2026, 12, 31)
private val MAILBOX = File("../mailbox")

/** The mailbox's tests read the same files, so that the two agree on what's right. */
class BotDocumentTest {
    private val format = DocumentFormat(File(MAILBOX, "format/format.schema.json").readText())

    private fun examples(folder: String): Map<String, JsonObject> =
        File(MAILBOX, "examples/$folder").listFiles().orEmpty().associate {
            it.nameWithoutExtension to Json.parseToJsonElement(it.readText()).jsonObject
        }

    private fun read(text: String) = format.read(text.encodeToByteArray(), TODAY)

    private fun sealed(document: Any) = """{"format":"my-maser","version":1,"document":$document}"""

    @Test
    fun `every valid example is read as its type`() {
        val valid = examples("valid")
        assertEquals(2 * BotDocumentType.entries.size, valid.size)
        valid.forEach { [name, document] ->
            assertEquals(name, emptyList<DocumentProblem>(), format.check(document, TODAY))
            val read = read(sealed(document)) as BotDocumentRead.Read
            assertEquals(name.substringBefore('-'), read.type.key)
            assertEquals(document, read.fields)
        }
    }

    @Test
    fun `every invalid example has just the problems it says`() {
        val invalid = examples("invalid")
        assertTrue(invalid.size > 40)
        invalid.forEach { [name, example] ->
            val expected = example.list("problems").map { it.string("at") to it.string("code") }
            val found = format.check(example.getValue("document"), TODAY)
            assertEquals(name, expected, found.map { it.at to it.code.code })
        }
        val codes = invalid.values.flatMap { it.list("problems") }.mapNotNull { it.string("code") }
        assertEquals(ProblemCode.entries.map { it.code }.toSet(), codes.toSet())
    }

    @Test
    fun `only an envelope of this version is opened`() {
        val document = examples("valid").getValue("payslip-minimal")
        val good = sealed(document)
        assertEquals(BotDocumentRead.Newer, read(good.replace("\"version\":1", "\"version\":2")))
        listOf(
            "",
            "[]",
            "not json",
            good.dropLast(1),
            good.replace("my-maser", "another"),
            """{"format":"my-maser","version":1}"""
        ).forEach { assertEquals(it, BotDocumentRead.Unreadable, read(it)) }
        assertTrue(read(sealed(JsonArray(emptyList()))) is BotDocumentRead.Refused)
    }

    @Test
    fun `what's too big or too deep isn't read at all`() {
        val deep = "[".repeat(100_000) + "]".repeat(100_000)
        assertEquals(BotDocumentRead.Unreadable, read(sealed(deep)))
        assertEquals(BotDocumentRead.Unreadable, read(" ".repeat(MAX_DOCUMENT_BYTES + 1)))
        assertEquals(2, depthOf("""{"a[[[\"{{{":["]]}}[[{{"]}"""))
    }

    @Test
    fun `amounts are whole agorot`() {
        val fields = Json.parseToJsonElement(
            """{"a":"1","b":"1.5","c":"-0.05","d":"999999999999.99"}"""
        ).jsonObject
        assertEquals(
            listOf(100L, 150L, -5L, 99_999_999_999_999L, null),
            listOf("a", "b", "c", "d", "e").map(fields::minor)
        )
    }
}
