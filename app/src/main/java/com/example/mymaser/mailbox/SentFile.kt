package com.example.mymaser.mailbox

import com.example.mymaser.document.shown
import java.security.GeneralSecurityException
import org.json.JSONException
import org.json.JSONObject

private const val FORMAT = "my-maser-file"
private const val VERSION = 1
private const val MAX_FILE_NAME = 200
private const val MAX_HEAD_BYTES = 2048

/** An item once it's opened. */
sealed interface OpenedItem {
    /** Not checked yet. */
    class Document(val bytes: ByteArray) : OpenedItem

    /** A file as it was. Its [name] is only what Muse calls it. */
    class File(val name: String, val bytes: ByteArray) : OpenedItem {
        /** By what's in it, as its name could say anything. Null for what isn't a page or a picture. */
        val mimeType: String?
            get() = when {
                bytes.startsWith(0x25, 0x50, 0x44, 0x46) -> "application/pdf"
                bytes.startsWith(0xFF, 0xD8, 0xFF) -> "image/jpeg"
                bytes.startsWith(0x89, 0x50, 0x4E, 0x47) -> "image/png"
                else -> null
            }
    }

    /** It wasn't sealed for this phone, or was changed since. */
    data object Broken : OpenedItem
}

internal fun PhoneKeys.openItem(item: WaitingItem, sealed: ByteArray): OpenedItem {
    val plain = try {
        open(sealed, item.envelope)
    } catch (_: GeneralSecurityException) {
        return OpenedItem.Broken
    }
    return when (item.envelope.kind) {
        ItemKind.Document -> OpenedItem.Document(plain)
        ItemKind.File -> fileIn(plain) ?: OpenedItem.Broken
    }
}

/** A line that names it goes before the file. */
internal fun fileIn(plain: ByteArray): OpenedItem.File? {
    val end = plain.indexOf('\n'.code.toByte())
    if (end !in 1..MAX_HEAD_BYTES) return null
    val name = try {
        val head = JSONObject(plain.decodeToString(0, end))
        if (head.optString("format") != FORMAT || head.optInt("version") != VERSION) return null
        head.optString("name").shown().take(MAX_FILE_NAME)
    } catch (_: JSONException) {
        return null
    }
    return OpenedItem.File(name, plain.copyOfRange(end + 1, plain.size))
}

private fun ByteArray.startsWith(vararg first: Int) =
    size >= first.size && first.indices.all { this[it] == first[it].toByte() }
