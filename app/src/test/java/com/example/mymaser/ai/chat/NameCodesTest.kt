package com.example.mymaser.ai.chat

import com.google.firebase.ai.type.FunctionCallPart
import com.google.firebase.ai.type.FunctionResponsePart
import com.google.firebase.ai.type.TextPart
import com.google.firebase.ai.type.content
import java.time.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class NameCodesTest {

    private fun codes(vararg names: String) = NameCodes().apply { know(names.toList()) }

    @Test
    fun `saved names are sent as codes and come back`() {
        val codes = codes("Yad Eliezer Fund", "עמותת חב\"ד", "O'Neil & Co.")
        val question = "Did I give yad eliezer fund more than O'Neil & Co?"
        val hidden = codes.hide(question)
        assertEquals("Did I give N1 more than N2?", hidden)
        assertEquals("Did I give Yad Eliezer Fund more than O'Neil & Co.?", codes.reveal(hidden))
        assertEquals("כמה נתתי ל-N3?", codes.hide("כמה נתתי לעמותת חב״ד?"))
        assertEquals("N1", codes.hide("Yad Eliezer Fund"))
        assertEquals("N2", codes.hide("O'Neil & Co."))
        assertEquals("נתת ל-עמותת חב\"ד ₪5", codes.reveal("נתת ל-N3 ₪5"))
    }

    @Test
    fun `a part of a name comes back as it was typed`() {
        val codes = codes("Moshe Cohen")
        val hidden = codes.hide("Add 100 to Cohen Bakery")
        assertEquals("Add 100 to N1 Bakery", hidden)
        assertEquals("Add 100 to Cohen Bakery", codes.reveal(hidden))
        assertEquals("N1 is part of the name N2.", codes.partsNote(hidden))
        assertEquals("N2", codes.hide("Moshe Cohen"))
        assertEquals("", codes.partsNote("N2"))
        val shared = codes("Moshe Cohen", "Cohen Bakery")
        assertEquals("", shared.partsNote(shared.hide("to Cohen")))
    }

    @Test
    fun `words of the question itself aren't names`() {
        val codes = codes("Maser", "March", "Tax credit", "Donation Fund", "JP", "Yad Sarah")
        listOf(
            "How much maser do I have left?",
            "Income in March?",
            "my tax credit",
            "every donation",
            "a jp b",
            "yad"
        ).forEach { assertEquals(it, codes.hide(it)) }
        assertEquals("to N1", codes.hide("to Donation Fund"))
    }

    @Test
    fun `a year, or a Hebrew word questions use, isn't hidden for being in a name`() {
        fun unchanged(question: String, vararg names: String) =
            assertEquals(question, codes(*names).hide(question))
        unchanged("כמה תרמתי השנה?", "מגבית ראש השנה")
        unchanged("כמה הכנסות היו לי השנה?", "הכנסות משכירות", "קרן תרומה")
        unchanged("שנה את התרומה האחרונה ל-200", "תרומה לבית הכנסת האחרונה")
        unchanged("How much did I give in 2025?", "Matanot 2025", "Dinner 2025")
        unchanged("2025-03-05", "Dinner 2025")
        assertEquals("to N1?", codes("Dinner 2025").hide("to Dinner 2025?"))
        assertEquals("כמה מ-N1?", codes("הכנסות משכירות").hide("כמה מהכנסות משכירות?"))
    }

    @Test
    fun `a name is hidden with an apostrophe and s after it too`() {
        val codes = codes("Google", "O'Neil", "Ezer Mizion", "Macy's")
        val question = "Google's, O’Neil’s and Ezer Mizion's total, and Macy's"
        val hidden = codes.hide(question)
        assertEquals("N1's, N2’s and N3's total, and N4", hidden)
        assertEquals(question.replace("O’Neil", "O'Neil"), codes.reveal(hidden))
    }

    @Test
    fun `a code the user typed isn't given to a name, and unknown codes stay`() {
        val codes = codes("Yad Eliezer")
        assertEquals("form N1 for N2", codes.hide("form N1 for Yad Eliezer"))
        assertEquals("N1, N9 and N22 for Yad Eliezer", codes.reveal("N1, N9 and N22 for N2"))
    }

    @Test
    fun `hiding twice changes nothing, and codes last as names are added`() {
        val codes = codes("Yad Eliezer")
        val hidden = codes.hide("to Yad Eliezer and Shaarei Zedek")
        assertEquals(hidden, codes.hide(hidden))
        codes.know(listOf("Shaarei Zedek", "Yad Eliezer"))
        assertEquals("to N1 and N2", codes.hide(hidden))
    }

    @Test
    fun `a conversation is hidden but for Gemini's own calls`() {
        val codes = codes("Yad Eliezer")
        val args = Json.parseToJsonElement("""{"name":"N1"}""").jsonObject
        val result = Json.parseToJsonElement(
            """{"rows":[{"name":"Yad Eliezer","amount":180.0,"note":"call yad eliezer"}]}"""
        ).jsonObject
        val call = FunctionCallPart("find_entries", args, "1")
        val history = listOf(
            content { text("to Yad Eliezer?") },
            content("model") { part(call) },
            content("user") { part(FunctionResponsePart("find_entries", result, "1")) }
        )
        val hidden = history.mapText(codes::hide)
        assertEquals("to N1?", (hidden[0].parts.single() as TextPart).text)
        assertSame(call, hidden[1].parts.single())
        val response = hidden[2].parts.single() as FunctionResponsePart
        assertEquals("1", response.id)
        assertEquals(
            """{"rows":[{"name":"N1","amount":180.0,"note":"call N1"}]}""",
            response.response.toString()
        )
        val back = hidden.mapText(codes::reveal)
        assertEquals("to Yad Eliezer?", (back[0].parts.single() as TextPart).text)
        assertTrue(
            "Yad Eliezer" in (back[2].parts.single() as FunctionResponsePart).response.toString()
        )
    }

    @Test
    fun `a question is framed in its own language, its name hidden`() {
        val codes = codes("Hebrew Academy")
        val framed = ChatTools.framedQuestion(
            "how much to hebrew academy",
            LocalDate.of(2026, 11, 12),
            codes = codes
        )
        assertTrue(framed.startsWith("Today is 2026-11-12. Answer in English. Names are written"))
        assertTrue(framed.endsWith("\n\nhow much to N1"))
        assertFalse("cademy" in framed)
    }

    @Test
    fun `tool results keep the values Gemini needs`() {
        val codes = codes("App", "Donation", "Income Ltd", "Yad Eliezer")
        val result: JsonObject = Json.parseToJsonElement(
            """{"kind":"donation","currency":"ILS","date":"2026-11-12","higher_side":"app"}"""
        ).jsonObject
        assertEquals(result, result.mapText(codes::hide))
    }

    @Test
    fun `a name the user renamed or deleted stays hidden in the conversation`() {
        val codes = codes("Yad Eliezer")
        assertEquals("to N1", codes.hide("to Yad Eliezer"))
        codes.know(listOf("Ezer Fund"))
        assertEquals("to N1 and N2", codes.hide("to Yad Eliezer and Ezer Fund"))
    }

    @Test
    fun `a question whose own calls have a saved name isn't sent again`() {
        fun asked(question: String, name: String) = listOf(
            content { text(question) },
            content("model") {
                part(
                    FunctionCallPart(
                        "find_entries",
                        Json.parseToJsonElement("""{"name":"$name"}""").jsonObject,
                        "1"
                    )
                )
            },
            content("user") {
                part(FunctionResponsePart("find_entries", JsonObject(emptyMap()), "1"))
            },
            content("model") { text("Nothing") }
        )
        val history = asked("to Yad Eliezer?", "Yad Eliezer") + asked("and to Shul?", "Shul")
        assertEquals(history.size, history.hidingNames(codes()).size)
        // Saved since: the call can't be altered, so its whole question goes.
        val hidden = history.hidingNames(codes("Yad Eliezer"))
        assertEquals(4, hidden.size)
        assertEquals("and to Shul?", (hidden[0].parts.single() as TextPart).text)
        assertSame(history[5].parts.single(), hidden[1].parts.single())
    }
}
