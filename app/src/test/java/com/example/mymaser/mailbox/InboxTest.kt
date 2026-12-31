package com.example.mymaser.mailbox

import com.example.mymaser.document.BotDocumentType
import java.io.File
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private const val NOW = 1_798_711_200_000

class InboxTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val inbox by lazy { Inbox(folder.root) }

    private fun item(at: Long = NOW, kind: ItemKind = ItemKind.Document) = WaitingItem(
        Envelope(UUID.randomUUID().toString(), UUID.randomUUID().toString(), at, kind),
        bytes = 3,
        requestId = UUID.randomUUID().toString()
    )

    private fun put(item: WaitingItem) = inbox.put(item, byteArrayOf(10, 0, 10), NOW)

    @Test
    fun `what was collected is kept sealed, oldest first, for the next time the app runs`() {
        assertEquals(emptyList<WaitingItem>(), inbox.waiting())
        val [late, early] = item(at = NOW) to item(at = NOW - 5, kind = ItemKind.File)
        put(late)
        put(early.copy(requestId = null))
        val again = Inbox(folder.root)
        assertEquals(listOf(early.copy(requestId = null), late), again.waiting())
        assertArrayEquals(byteArrayOf(10, 0, 10), again.sealed(late.id))
        assertNull(again.sealed(UUID.randomUUID().toString()))
    }

    @Test
    fun `what's settled is gone, comes back for an undo, and isn't collected twice`() {
        val item = item()
        put(item)
        inbox.settle(listOf(item.id), NOW)
        assertEquals(emptyList<WaitingItem>(), inbox.waiting())
        assertNull(inbox.sealed(item.id))
        assertTrue(inbox.hasSeen(item.id))

        inbox.tidy(NOW + 1000)
        inbox.bringBack(listOf(item.id))
        assertEquals(listOf(item), inbox.waiting())

        inbox.settle(listOf(item.id), NOW)
        inbox.tidy(NOW + TimeUnit.HOURS.toMillis(2))
        inbox.bringBack(listOf(item.id))
        assertEquals(emptyList<WaitingItem>(), inbox.waiting())
        assertTrue(inbox.hasSeen(item.id))

        inbox.tidy(NOW + KEEP_SEEN + 1000)
        assertFalse(inbox.hasSeen(item.id))
        put(item())
        inbox.clear()
        assertEquals(emptyList<File>(), folder.root.listFiles()!!.toList())
    }

    @Test
    fun `what's settled doesn't wait again when its file can't be marked`() {
        val item = item()
        put(item)
        // Nothing can be renamed to a folder that isn't empty.
        val inTheWay = File(folder.root, "inbox/${item.id}.settled/a")
        assertTrue(inTheWay.mkdirs())
        inbox.settle(listOf(item.id), NOW)
        assertEquals(emptyList<WaitingItem>(), inbox.waiting())
        inbox.bringBack(listOf(item.id))
        assertEquals(listOf(item), inbox.waiting())
    }

    @Test
    fun `a damaged file doesn't hide the others, and there's an end to how much is kept`() {
        val item = item()
        put(item)
        File(folder.root, "inbox/${UUID.randomUUID()}.waiting").writeText("not json\n123")
        File(folder.root, "inbox/${UUID.randomUUID()}.waiting").writeText("{}")
        File(folder.root, "inbox/${UUID.randomUUID()}.waiting").writeText("")
        assertEquals(listOf(item), inbox.waiting())
        assertTrue(inbox.hasRoomFor(1000))
        assertFalse(inbox.hasRoomFor(Int.MAX_VALUE))
        repeat(200) { put(item()) }
        assertFalse(inbox.hasRoomFor(1))
    }

    @Test
    fun `only what's right in the mailbox's answer is taken`() {
        val id = UUID.randomUUID().toString()
        val right = """{"id":"$id","batchId":"$id","at":5,"kind":"file","bytes":9,""" +
            """"requestId":null}"""
        val wrong = listOf(
            right.replaceFirst(id, "../../finance.db"),
            right.replace("\"file\"", "\"other\""),
            right.replace("9", "-9"),
            right.replace(":5", ":0"),
            "7"
        )
        val asked = """{"id":"$id","types":["payslip","new"],"from":"2026-01-01","to":null,""" +
            """"name":"Example Ltd","isForFile":true,"at":5,"received":2,"outcome":"only-some"}"""
        val answer = """{"items":[${(wrong + right).joinToString()}],"requests":[$asked,{},""" +
            asked.replace("payslip", "gone") + "]}"
        val waiting = waitingIn(answer.encodeToByteArray())!!
        assertEquals(
            listOf(WaitingItem(Envelope(id, id, 5, ItemKind.File), 9, requestId = null)),
            waiting.items
        )
        val question = MuseQuestion(
            setOf(BotDocumentType.Payslip),
            from = LocalDate.of(2026, 1, 1),
            name = "Example Ltd",
            isForFile = true
        )
        assertEquals(
            listOf(MuseRequest(id, question, 5, 2, RequestOutcome.OnlySome)),
            waiting.requests
        )
        val deep = "[".repeat(50_000) + "]".repeat(50_000)
        listOf(
            "",
            "[]",
            "<html>",
            "{}",
            """{"items":{},"requests":[]}""",
            """{"items":$deep,"requests":[]}""",
            """{"items":[],"requests":[[[[[[[[1]]]]]]]]}""",
            // A reader that takes comments would go down where nobody looked.
            """{"items":[/*"*/$deep/*"*/],"requests":[]}""",
            """{'items':[],'requests':[]}"""
        ).forEach {
            assertNull(it.take(60), waitingIn(it.encodeToByteArray()))
        }
    }

    @Test
    fun `a request says only what the user chose`() {
        val question = MuseQuestion(
            setOf(BotDocumentType.Loan, BotDocumentType.Statement),
            to = LocalDate.of(2026, 12, 31),
            name = " Example Bank "
        )
        val json = question.toJson()
        assertEquals(setOf("types", "to", "name", "isForFile"), json.keys().asSequence().toSet())
        assertEquals("""["statement","loan"]""", json.getJSONArray("types").toString())
        assertEquals("Example Bank" to "2026-12-31", json["name"] to json["to"])
        assertTrue(question.canBeSent)
        assertFalse(question.copy(types = emptySet()).canBeSent)
        assertFalse(question.copy(from = LocalDate.of(2027, 1, 1)).canBeSent)
        assertFalse(question.copy(name = "a".repeat(101)).canBeSent)
    }

    @Test
    fun `a file comes with its name, which can't be more than one`() {
        fun plain(head: String, bytes: ByteArray = byteArrayOf(10, 1)) =
            head.encodeToByteArray() + 10 + bytes

        val head = JSONObject().put("format", "my-maser-file").put("version", 1)
        val file = fileIn(plain(head.put("name", "a\u202Efdp.exe\u0000").toString()))!!
        assertEquals("afdp.exe", file.name)
        assertArrayEquals(byteArrayOf(10, 1), file.bytes)
        assertEquals(200, fileIn(plain(head.put("name", "a".repeat(900)).toString()))!!.name.length)
        listOf("", "x", "{}", head.put("version", 2).toString(), " ".repeat(3000)).forEach {
            assertNull(it, fileIn(plain(it)))
        }
        assertNull(fileIn(ByteArray(0)))

        fun type(vararg first: Int) =
            OpenedItem.File("a", first.map { it.toByte() }.toByteArray() + 1).mimeType
        assertEquals("image/jpeg", type(0xFF, 0xD8, 0xFF))
        assertEquals("image/png", type(0x89, 0x50, 0x4E, 0x47))
        assertNull(type(0x50, 0x4B, 3, 4))
        assertNull(type(0x89, 0x50, 0x4E))
    }

    @Test
    fun `what wasn't sealed for this phone is broken`() {
        val item = item()
        assertEquals(OpenedItem.Broken, PhoneKeys.create().openItem(item, ByteArray(300)))
    }
}
