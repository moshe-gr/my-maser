package com.example.mymaser.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PictureTablesTest {

    @Test
    fun `rows come with a cell for each column, empty ones too`() {
        val reply = """{"rows":[["תאריך","חובה","זכות"],
            ["01/12/2026","","5,000.00"],["","?",null]]}"""
        assertEquals(
            listOf(
                listOf("תאריך", "חובה", "זכות"),
                listOf("01/12/2026", "", "5,000.00"),
                listOf("", "?", "")
            ),
            parseTableReply(reply)
        )
    }

    @Test
    fun `numbers are read as cells, and rows of nothing left out`() {
        val reply = "```json\n{\"rows\":[[\"Shop\",12],[\"\",\" \"],\"text\",[]]}\n```"
        assertEquals(listOf(listOf("Shop", "12")), parseTableReply(reply))
    }

    @Test
    fun `a page without a table isn't a reply that can't be read`() {
        assertEquals(emptyList<List<String>>(), parseTableReply("""{"rows":[]}"""))
        listOf("", "Sorry", "{}", """{"rows":[["01/12/2026","Sh""").forEach {
            assertNull(it, parseTableReply(it))
        }
    }

    @Test
    fun `a reply that goes on and on is cut`() {
        val row = List(100) { "\"${"x".repeat(900)}\"" }.joinToString(",", "[", "]")
        val cells = parseTableReply("{\"rows\":[$row]}")!!.single()
        assertEquals(60 to 500, cells.size to cells.first().length)
    }
}
