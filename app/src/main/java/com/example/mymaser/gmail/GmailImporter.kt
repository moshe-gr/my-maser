package com.example.mymaser.gmail

import com.example.mymaser.ai.AiError
import com.example.mymaser.ai.AiInput
import com.example.mymaser.ai.AiResult
import com.example.mymaser.ai.DocumentImporter
import com.example.mymaser.ai.MAX_FILE_BYTES
import com.example.mymaser.ai.Unlocked
import com.example.mymaser.ai.entriesToJson
import com.example.mymaser.ai.mayHoldAmount
import com.example.mymaser.ai.toExtracted
import com.example.mymaser.document.MIME_PDF
import com.example.mymaser.preferences.MaserBasis
import java.io.IOException
import java.time.Instant
import java.time.ZoneId

/** Where mail comes from; [GmailApi] in the app, a fake in tests. */
interface GmailSource {
    suspend fun search(query: String): List<String>

    suspend fun message(id: String): GmailMessage

    suspend fun pdf(messageId: String, ref: GmailMessage.PdfRef): ByteArray?
}

/** Why an email isn't sent to be read, though it may hold a payslip or a receipt. */
enum class GmailLeftOut {
    /** It has what looks like a bank or card statement. */
    Statement,

    /** It has a PDF too big to look at, or that the phone couldn't check all of. */
    Unchecked
}

/**
 * These emails that were left out, each as when it was found and its id, and [messageId] with them.
 * One found again, as when the check was stopped before settling it, counts once.
 */
internal fun Set<String>.withLeftOut(messageId: String, nowMillis: Long): Set<String> =
    filterNot { it.substringAfter(':') == messageId }.toSet() + "$nowMillis:$messageId"

/** How long Settings tells of an email that was left out. */
internal const val KEEP_LEFT_OUT_MILLIS = 7L * 24 * 60 * 60 * 1000

/** Those of [withLeftOut] found at [millis] or later. */
internal fun Set<String>.foundSince(millis: Long): Set<String> =
    filter { (it.substringBefore(':').toLongOrNull() ?: 0) >= millis }.toSet()

/** What the importer needs to store; [PendingImportDao] in the app. */
interface PendingImportStore {
    /** Ids already settled, so not read again; emails waiting for a retry aren't among them. */
    suspend fun knownIds(ids: List<String>): List<String>

    suspend fun retryIds(ids: List<String>): List<String>

    /** Adds the email, or replaces its retry record. */
    suspend fun insert(item: PendingImport)
}

/**
 * [found] emails were added for review and [locked] hold a PDF no saved password opens. [stoppedBy]
 * or [failure] is why the run ended before reading them all.
 */
data class GmailRun(
    val found: Int,
    val locked: Int = 0,
    val stoppedBy: AiError? = null,
    val failure: IOException? = null
)

/**
 * Reads new matching emails into [PendingImport]s. Each email is looked at once: what it holds is
 * kept for review, and emails with nothing to add are remembered so they're skipped next time.
 * [unlock] redacts what's sent and reads the documents the phone knows by itself. An email with no
 * amount in it isn't sent at all, and neither is one with a bank or card statement, or with a PDF
 * that's too big to tell or that the phone couldn't check all of.
 * An entry the document gives no date is dated the day the email arrived in [zone] (see
 * [parseExtraction][com.example.mymaser.ai.parseExtraction]), not the day it's reviewed.
 * [onLeftOut] hears the id of each email left out, and why, before it's settled, as it isn't looked at
 * again even if the run is stopped just then.
 * [log] gets one line per step, with message ids but never mail content.
 */
class GmailImporter(
    private val store: PendingImportStore,
    private val importer: DocumentImporter,
    private val unlock: suspend (
        List<AiInput>
    ) -> Unlocked = { Unlocked(it, locked = 0, unreadable = 0) },
    private val onLeftOut: suspend (messageId: String, GmailLeftOut) -> Unit = { _, _ -> },
    private val log: (String) -> Unit = {},
    private val zone: ZoneId = ZoneId.systemDefault()
) {
    /**
     * Stops early, without failing, when the AI quota is used up or AI was turned off. A network
     * failure is thrown, or returned as [GmailRun.failure] when emails were already found.
     * An email with a PDF the saved password can't open is left for a later run, so it's read once
     * the right password is saved.
     */
    suspend fun run(
        source: GmailSource,
        query: String,
        basis: MaserBasis,
        fallbackCurrency: String,
        nowMillis: Long
    ): GmailRun {
        val ids = source.search(query)
        if (ids.isEmpty()) {
            log("Search matched no emails")
            return GmailRun(0)
        }
        val known = store.knownIds(ids).toSet()
        val unread = ids.filterNot { it in known }
        val batch = unread.take(MAX_OPENED_PER_RUN)
        val retrying = if (batch.isEmpty()) emptySet() else store.retryIds(batch).toSet()
        log("Search matched ${ids.size}, already read ${known.size}, unread ${unread.size}")
        var found = 0
        var locked = 0
        var sentToAi = 0

        suspend fun settle(id: String, status: String, entriesJson: String = "[]") = store.insert(
            PendingImport(
                messageId = id,
                entriesJson = entriesJson,
                createdAt = nowMillis,
                status = status
            )
        )

        val today = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
        for (id in batch) {
            if (sentToAi == MAX_READ_PER_RUN) break
            val message = try {
                source.message(id)
            } catch (e: IOException) {
                return stoppedByNetwork(e, found, locked)
            }
            val attached = try {
                contentOf(message, id, source)
            } catch (e: IOException) {
                return stoppedByNetwork(e, found, locked)
            }
            val opened = unlock(attached)
            val leftOut = message.pdfs.size - attached.count { it is AiInput.File } +
                opened.unchecked.size + opened.partlyRead
            val parts =
                "text=${message.text.length} pdfs=${message.pdfs.size} attached=${attached.size}"
            if (opened.locked > 0) {
                locked++
                log(
                    "$id: $parts, ${opened.locked} PDF(s) locked with no matching password, left for later"
                )
                continue
            }
            val inputs = opened.inputs
            val sentOn = message.receivedMillis?.let {
                Instant.ofEpochMilli(it).atZone(zone).toLocalDate()
            }
            val readHere = opened.entries
                .toExtracted(basis, fallbackCurrency, today, sentOn, onPhone = true)
            if (opened.statements.isNotEmpty()) {
                onLeftOut(id, GmailLeftOut.Statement)
                log("$id: a bank or card statement, not sent")
            } else if (leftOut > 0) {
                onLeftOut(id, GmailLeftOut.Unchecked)
                log("$id: $leftOut PDF(s) too big or not fully checked, not sent")
            }
            val nothingToSend = opened.statements.isNotEmpty() || leftOut > 0 ||
                inputs.all { it is AiInput.Text && !mayHoldAmount(it.text) }
            if (nothingToSend && readHere.isNotEmpty()) {
                log("$id: $parts, ${readHere.size} entr(ies) read on the phone")
                settle(id, PendingImport.PENDING, entriesToJson(readHere))
                found++
                continue
            }
            if (inputs.isEmpty() && opened.statements.isEmpty() && leftOut == 0) {
                log("$id: $parts, nothing readable (${opened.unreadable} unreadable PDF(s)), done")
                settle(id, PendingImport.DONE)
                continue
            }
            if (nothingToSend) {
                log("$id: $parts, nothing to send, done without AI")
                settle(id, PendingImport.DONE)
                continue
            }
            sentToAi++
            when (
                val result = importer.read(
                    inputs,
                    basis,
                    fallbackCurrency,
                    today = today,
                    sentOn = sentOn,
                    page = opened.page
                )
            ) {
                is AiResult.Success -> {
                    val entries = readHere + result.value
                    val status =
                        if (entries.isEmpty()) PendingImport.DONE else PendingImport.PENDING
                    log("$id: $parts, ${entries.size} entr(ies), $status")
                    settle(id, status, entriesToJson(entries))
                    if (entries.isNotEmpty()) found++
                }

                is AiResult.Error -> when (result.reason) {
                    AiError.Network ->
                        return stoppedByNetwork(IOException("Gemini unreachable"), found, locked)

                    AiError.Failed -> {
                        val status = when {
                            id !in retrying -> PendingImport.RETRY
                            readHere.isEmpty() -> PendingImport.DONE
                            else -> PendingImport.PENDING.also { found++ }
                        }
                        log(
                            "$id: $parts, AI couldn't read it, ${if (status == PendingImport.RETRY) "will retry" else "gave up"}"
                        )
                        settle(id, status, entriesToJson(readHere))
                    }

                    AiError.QuotaExceeded, AiError.Busy, AiError.Disabled, AiError.NotConfigured,
                    AiError.Unavailable -> {
                        log("$id: stopped, AI ${result.reason}")
                        return GmailRun(found, locked, stoppedBy = result.reason)
                    }
                }
            }
        }
        return GmailRun(found, locked)
    }

    private suspend fun contentOf(
        message: GmailMessage,
        id: String,
        source: GmailSource
    ): List<AiInput> = buildList {
        val text =
            listOf(message.subject, message.text).filter { it.isNotBlank() }.joinToString("\n\n")
        if (text.isNotEmpty()) add(AiInput.Text(text))
        var budget = MAX_FILE_BYTES
        message.pdfs.forEach { ref ->
            if (ref.size > budget) return@forEach
            val bytes = source.pdf(id, ref)?.takeIf { it.size <= budget } ?: return@forEach
            budget -= bytes.size
            add(AiInput.File(bytes, MIME_PDF))
        }
    }

    private fun stoppedByNetwork(e: IOException, found: Int, locked: Int): GmailRun =
        if (found == 0) throw e else GmailRun(found, locked, failure = e)

    private companion object {
        /** Keeps one run well inside the free Gemini quota. */
        const val MAX_READ_PER_RUN = 10

        /** Locked emails are opened again every run, so past them there's still room for new ones. */
        const val MAX_OPENED_PER_RUN = 30
    }
}
