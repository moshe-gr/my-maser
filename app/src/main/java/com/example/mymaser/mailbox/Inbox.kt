package com.example.mymaser.mailbox

import android.annotation.SuppressLint
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit
import org.json.JSONException
import org.json.JSONObject

/** What the mailbox lets wait too. Over these the rest stays there, and is collected later. */
private const val MAX_WAITING = 200
private const val MAX_WAITING_BYTES = 200L * 1024 * 1024

/** What's left free for the phone itself. */
private const val SPARE_BYTES = 10L * 1024 * 1024

/** Its first line, which holds a few ids and numbers. */
private const val MAX_HEAD_BYTES = 1024

private const val WAITING = "waiting"
private const val SETTLED = "settled"

/** Long enough for an undo, which is offered for a minute. */
private val KEEP_SETTLED = TimeUnit.HOURS.toMillis(1)

/** Longer than the mailbox keeps anything, so nothing it had can come a second time. */
internal val KEEP_SEEN = TimeUnit.DAYS.toMillis(30)

/** What Muse sent and the user hasn't decided on. It's still sealed, so this is all that's known. */
data class WaitingItem(
    val envelope: Envelope,
    /** Of the sealed bytes. */
    val bytes: Int,
    /** The app's own request that it answers. */
    val requestId: String?
) {
    val id: String get() = envelope.id
}

/**
 * Keeps what was collected as it came, sealed, one file for each in [directory], which no backup
 * takes from. What's settled stays for a while, for an undo. Not for two threads at once.
 */
internal class Inbox(private val directory: File) {
    private val folder = File(directory, "inbox")

    /** Names of those that were here, empty files, whose time is when they came. */
    private val seen = File(folder, "seen")

    /** Also those whose file couldn't be marked, or the user could save them a second time. */
    private val settled = mutableSetOf<String>()

    /** Oldest first. What can't be read is left out. */
    fun waiting(): List<WaitingItem> = files(WAITING).mapNotNull(::itemIn)
        .filterNot { it.id in settled }
        .sortedWith(compareBy({ it.envelope.at }, { it.id }))

    fun hasSeen(id: String): Boolean = File(seen, id).exists()

    fun hasRoomFor(bytes: Int): Boolean {
        val files = files(WAITING)
        return files.size < MAX_WAITING && files.sumOf { it.length() } + bytes <= MAX_WAITING_BYTES
    }

    /**
     * Whether the phone has storage for it, so it isn't downloaded each hour for nothing. What
     * other apps' caches take doesn't count, as writing a file here doesn't clear them.
     */
    @SuppressLint("UsableSpace")
    fun hasStorageFor(bytes: Int): Boolean = directory.usableSpace > bytes + SPARE_BYTES

    /** It's safely stored once this returns, or it throws. */
    fun put(item: WaitingItem, sealed: ByteArray, now: Long) {
        if (!seen.isDirectory && !seen.mkdirs()) throw IOException("No place for the inbox")
        val temporary = File(folder, "new")
        temporary.outputStream().use {
            it.write(headOf(item))
            it.write(sealed)
            it.fd.sync()
        }
        if (!temporary.renameTo(file(item.id, WAITING))) throw IOException("The item wasn't kept")
        val mark = File(seen, item.id)
        mark.createNewFile()
        mark.setLastModified(now)
    }

    /** Null when it isn't there any more. */
    fun sealed(id: String): ByteArray? = try {
        file(id, WAITING).inputStream().use {
            it.readHead()
            it.readBytes()
        }
    } catch (_: IOException) {
        null
    }

    /** The user decided on them. */
    fun settle(ids: Collection<String>, now: Long) = ids.forEach { id ->
        settled += id
        val kept = file(id, SETTLED)
        if (file(id, WAITING).renameTo(kept)) kept.setLastModified(now)
    }

    fun bringBack(ids: Collection<String>) = ids.forEach {
        settled -= it
        file(it, SETTLED).renameTo(file(it, WAITING))
    }

    /** Deletes what nothing asks for any more. */
    fun tidy(now: Long) {
        File(folder, "new").delete()
        files(SETTLED).filter { now - it.lastModified() > KEEP_SETTLED }.forEach { it.delete() }
        seen.listFiles().orEmpty().filter { now - it.lastModified() > KEEP_SEEN }
            .forEach { it.delete() }
    }

    fun clear() {
        folder.deleteRecursively()
    }

    private fun file(id: String, state: String) = File(folder, "$id.$state")

    private fun files(state: String): List<File> =
        folder.listFiles { file -> file.extension == state }.orEmpty().toList()

    private fun itemIn(file: File): WaitingItem? = try {
        val head = JSONObject(file.inputStream().buffered().use { it.readHead() }.decodeToString())
        head.toWaitingItem()?.takeIf { it.id == file.nameWithoutExtension }
    } catch (_: IOException) {
        null
    } catch (_: JSONException) {
        null
    }
}

private fun headOf(item: WaitingItem): ByteArray = JSONObject()
    .put("id", item.envelope.id)
    .put("batchId", item.envelope.batchId)
    .put("at", item.envelope.at)
    .put("kind", item.envelope.kind.key)
    .put("bytes", item.bytes)
    .put("requestId", item.requestId ?: JSONObject.NULL)
    .toString().plus("\n").encodeToByteArray()

/** Up to the end of the line, which is taken off the stream with it. */
private fun InputStream.readHead(): ByteArray {
    val head = ByteArrayOutputStream()
    while (true) {
        val next = read()
        if (next == '\n'.code) return head.toByteArray()
        if (next < 0 || head.size() >= MAX_HEAD_BYTES) throw IOException("No head")
        head.write(next)
    }
}

/** An id goes into a file's name, so nothing else may pass for one. */
private val ID = Regex("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}")

internal fun JSONObject.idOrNull(name: String): String? =
    if (isNull(name)) null else optString(name).takeIf(ID::matches)

/** Null unless it's all there and right, as the mailbox is out of the phone's hands. */
internal fun JSONObject.toWaitingItem(): WaitingItem? {
    val kind = ItemKind.entries.firstOrNull { it.key == optString("kind") } ?: return null
    val at = optLong("at").takeIf { it > 0 } ?: return null
    val bytes = optInt("bytes").takeIf { it > 0 } ?: return null
    val envelope =
        Envelope(idOrNull("id") ?: return null, idOrNull("batchId") ?: return null, at, kind)
    return WaitingItem(envelope, bytes, idOrNull("requestId"))
}
