package com.example.mymaser.mailbox

import com.example.mymaser.document.number
import com.example.mymaser.document.string
import java.io.File
import java.security.GeneralSecurityException
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SealingTest {
    /** Sealed by the mailbox itself. */
    private val example =
        Json.parseToJsonElement(File("../mailbox/examples/sealed.json").readText()).jsonObject
    private val phone = example.getValue("phone").jsonObject
    private val envelope = example.getValue("envelope").jsonObject.let {
        Envelope(
            it.string("id")!!,
            it.string("batchId")!!,
            it.number("at")!!,
            ItemKind.entries.single { kind -> kind.key == it.string("kind") }
        )
    }
    private val sealed = bytes(example.string("sealed"))
    private val keys =
        PhoneKeys.of(bytes(phone.string("privateKey")), bytes(phone.string("publicKey")))

    private fun bytes(base64: String?) = Base64.getDecoder().decode(base64)

    private fun refuses(sealed: ByteArray, envelope: Envelope, keys: PhoneKeys = this.keys) {
        assertThrows(GeneralSecurityException::class.java) { keys.open(sealed, envelope) }
    }

    @Test
    fun `the phone opens what the mailbox sealed`() {
        assertEquals(example.string("plain"), keys.open(sealed, envelope).decodeToString())
    }

    @Test
    fun `nothing opens once a byte or what it's bound to has changed`() {
        listOf(1, 40, 64, 65, sealed.size - 1).forEach { at ->
            val changed = sealed.copyOf().also { it[at] = (it[at].toInt() xor 1).toByte() }
            refuses(changed, envelope)
        }
        refuses(sealed.copyOf(sealed.size - 1), envelope)
        refuses(ByteArray(10), envelope)
        refuses(ByteArray(200), envelope)
        refuses(sealed, envelope.copy(id = envelope.batchId))
        refuses(sealed, envelope.copy(batchId = envelope.id))
        refuses(sealed, envelope.copy(at = envelope.at + 1))
        refuses(sealed, envelope.copy(kind = ItemKind.File))
        refuses(sealed, envelope, PhoneKeys.create())
    }

    @Test
    fun `new keys have the form the mailbox takes, and are kept as they were`() {
        repeat(300) {
            val created = PhoneKeys.create()
            assertEquals(65, created.publicKey.size)
            assertEquals(4, created.publicKey[0].toInt())
        }
        val connection = Connection.create()
        val read = Connection.fromJson(connection.toJson())
        assertArrayEquals(connection.keys.publicKey, read.keys.publicKey)
        assertArrayEquals(connection.keys.encoded, read.keys.encoded)
        assertEquals(connection.appKey, read.appKey)
        assertEquals(connection.museKey, read.museKey)
        assertEquals(connection.setupCode, read.setupCode)
        assertNull(read.address)
        val given = Connection.fromJson(read.with(address = "https://a.b", museKey = null).toJson())
        assertEquals("https://a.b" to null, given.address to given.museKey)
    }

    @Test
    fun `secrets are long, random and never printed`() {
        val connection = Connection.create()
        assertTrue(Regex("[0-9A-Z]{26}").matches(connection.setupCode))
        assertTrue(Regex("[\\w-]{43}").matches(connection.appKey))
        assertEquals(1000, List(1000) { newKey() }.toSet().size)
        assertFalse(connection.appKey == connection.museKey)
        assertFalse(connection.appKey in connection.toString())
        // As the mailbox hashes it: SHA-256 of the text, in base64.
        assertEquals("ungWv48Bz+pBQUDeXa4iI7ADYaOWF3qctBD/YfIAFa0=", hashOf("abc"))
    }

    @Test
    fun `an address is taken from any of its pages, and only an encrypted one`() {
        val right = "https://my-maser-mailbox.name.workers.dev"
        listOf(
            right,
            " $right/ ",
            "$right/mcp",
            "My-Maser-Mailbox.name.workers.dev",
            "HTTPS://my-maser-mailbox.name.workers.dev/app?x#y"
        ).forEach { assertEquals(it, right, mailboxAddress(it)) }
        listOf(
            "",
            "http://my-maser-mailbox.name.workers.dev",
            "https://user:key@name.workers.dev",
            "https://name.workers.dev:8443",
            "https://localhost",
            "https://192.168.1.1",
            "https://[::1]",
            "file:///data",
            "two words.dev",
            "https://${"a".repeat(300)}.dev"
        ).forEach { assertNull(it, mailboxAddress(it)) }
    }

    @Test
    fun `an error is known only by the mailbox's own codes`() {
        assertEquals("used-code", errorCode("""{"error":"used-code"}""".encodeToByteArray()))
        listOf("", "<html>", "{}", """{"error":"Someone's name, 5"}""").forEach {
            assertNull(it, errorCode(it.encodeToByteArray()))
        }

        fun claim(status: Int, code: String?) = MailboxRefusal(status, code).claimProblem()
        assertEquals(MailboxProblem.UsedCode, claim(409, "used-code"))
        assertEquals(MailboxProblem.WrongCode, claim(401, "wrong-code"))
        assertEquals(MailboxProblem.NoSetupCode, claim(503, "no-setup-code"))
        assertEquals(MailboxProblem.NotAMailbox, claim(404, "not-found"))
        assertEquals(MailboxProblem.Other, claim(500, "failed"))

        fun other(status: Int, code: String?) = MailboxRefusal(status, code).problem()
        assertEquals(MailboxProblem.NotOurs, other(401, "wrong-key"))
        assertEquals(MailboxProblem.TooManyRequests, other(429, "too-many-requests"))
        assertEquals(MailboxProblem.Other, other(500, "failed"))

        // Cloudflare's own pages have no code: some mean that it's busy, the others that it's wrong.
        listOf(200, 400, 403, 404).forEach {
            assertEquals(MailboxProblem.NotAMailbox, claim(it, null))
            assertEquals(MailboxProblem.NotAMailbox, other(it, null))
        }
        listOf(429, 500, 503, 522).forEach {
            assertEquals(MailboxProblem.Other, claim(it, null))
            assertEquals(MailboxProblem.Other, other(it, null))
        }
    }

    @Test
    fun `an item opens as what it was sealed as`() {
        fun opened(envelope: Envelope, sealed: ByteArray) =
            keys.openItem(WaitingItem(envelope, sealed.size, requestId = null), sealed)

        val document = opened(envelope, sealed) as OpenedItem.Document
        assertEquals(example.string("plain"), document.bytes.decodeToString())

        val example =
            Json.parseToJsonElement(File("../mailbox/examples/sealed-file.json").readText())
                .jsonObject
        val sealedFile = bytes(example.string("sealed"))
        val at = example.getValue("envelope").jsonObject
        val ofFile = Envelope(
            at.string("id")!!,
            at.string("batchId")!!,
            at.number("at")!!,
            ItemKind.File
        )
        val file = opened(ofFile, sealedFile) as OpenedItem.File
        assertEquals(example.string("name"), file.name)
        assertEquals(example.string("content"), file.bytes.decodeToString())
        assertEquals("application/pdf", file.mimeType)
        assertEquals(OpenedItem.Broken, opened(ofFile.copy(kind = ItemKind.Document), sealedFile))
    }
}
