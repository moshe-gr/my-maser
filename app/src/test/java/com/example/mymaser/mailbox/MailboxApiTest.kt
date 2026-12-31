package com.example.mymaser.mailbox

import java.io.BufferedReader
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MailboxApiTest {
    private val connection = Connection.create()

    /** What one call sent to a server that answers with [status] and [body], and what came of it. */
    private fun exchange(
        status: Int,
        body: String,
        call: suspend (MailboxApi) -> Unit
    ): Pair<String, IOException?> {
        val asked = CompletableFuture<String>()
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            thread {
                server.accept().use { socket ->
                    val reader = socket.getInputStream().bufferedReader()
                    asked.complete(reader.request())
                    val length = body.encodeToByteArray().size
                    val head = "HTTP/1.1 $status X\r\nContent-Length: $length\r\n" +
                        "Connection: close\r\n\r\n"
                    socket.getOutputStream().write((head + body).encodeToByteArray())
                }
            }
            val api = MailboxApi("http://localhost:${server.localPort}", connection.appKey)
            val failure = try {
                runBlocking { call(api) }
                null
            } catch (e: IOException) {
                e
            }
            return asked.get(20, TimeUnit.SECONDS) to failure
        }
    }

    private fun BufferedReader.request(): String {
        val head = generateSequence(::readLine).takeWhile { it.isNotEmpty() }.toList()
        val length = head.firstOrNull { it.startsWith("Content-Length:", ignoreCase = true) }
            ?.substringAfter(':')?.trim()?.toInt() ?: 0
        val body = CharArray(length)
        var at = 0
        while (at < length) at += read(body, at, length - at)
        return head.joinToString("\n") + "\n" + String(body)
    }

    private fun claim(status: Int, body: String) =
        exchange(status, body) { it.claim(connection, "muse key") }

    @Test
    fun `the claim doesn't show the app's key to whoever is at the address`() {
        val [asked, failure] = claim(200, """{"claimed":"my-maser"}""")
        assertNull(failure)
        assertTrue(asked, asked.startsWith("POST /app/claim "))
        assertFalse(asked, "Authorization" in asked)
        listOf(connection.appKey, "muse key").forEach { assertFalse(asked, it in asked) }
        assertTrue(
            hashOf(connection.appKey).replace("/", "\\/") in asked ||
                hashOf(connection.appKey) in asked
        )
        val [next, _] = exchange(200, "{}") { it.delete("a") }
        assertTrue(next, "Authorization: Bearer ${connection.appKey}" in next)
    }

    @Test
    fun `a server that says yes to anything isn't a mailbox`() {
        listOf("Hello World!", "", "{}", """{"claimed":true}""").forEach {
            val refusal = claim(200, it).second as MailboxRefusal
            assertEquals(it, MailboxProblem.NotAMailbox, refusal.claimProblem())
        }
        assertEquals(
            MailboxProblem.WrongCode,
            (claim(401, """{"error":"wrong-code"}""").second as MailboxRefusal).claimProblem()
        )
    }
}
