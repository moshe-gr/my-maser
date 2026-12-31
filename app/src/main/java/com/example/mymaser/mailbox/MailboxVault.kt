package com.example.mymaser.mailbox

import android.util.AtomicFile
import com.example.mymaser.core.KeyRead
import com.example.mymaser.core.SealedKey
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.ProviderException
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.json.JSONException
import org.json.JSONObject

private const val TRANSFORMATION = "AES/GCM/NoPadding"
private const val IV_BYTES = 12
private const val TAG_BITS = 128

/** This phone's side of a mailbox. It holds secrets, so it isn't a data class, which prints itself. */
class Connection(
    /** Such as `https://my-maser-mailbox.name.workers.dev`, or null until it's claimed. */
    val address: String?,
    /** What the user gives the mailbox to know this phone by, once. */
    val setupCode: String,
    val keys: PhoneKeys,
    val appKey: String,
    /** Kept only until the user says that Muse has it. */
    val museKey: String?,
    /** One that the mailbox was given, and never said that it has. */
    val nextMuseKey: String? = null
) {
    fun with(
        address: String? = this.address,
        museKey: String? = this.museKey,
        nextMuseKey: String? = this.nextMuseKey
    ): Connection = Connection(address, setupCode, keys, appKey, museKey, nextMuseKey)

    internal fun toJson(): String = JSONObject()
        .put("address", address)
        .put("setupCode", setupCode)
        .put("privateKey", keys.encoded.toBase64())
        .put("publicKey", keys.publicKey.toBase64())
        .put("appKey", appKey)
        .put("museKey", museKey)
        .put("nextMuseKey", nextMuseKey)
        .toString()

    companion object {
        fun create(): Connection =
            Connection(null, newSetupCode(), PhoneKeys.create(), newKey(), newKey())

        internal fun fromJson(json: String): Connection {
            val root = JSONObject(json)

            fun bytes(name: String) = Base64.getDecoder().decode(root.getString(name))

            fun textOrNull(name: String) = if (root.isNull(name)) null else root.getString(name)
            return Connection(
                address = textOrNull("address"),
                setupCode = root.getString("setupCode"),
                keys = PhoneKeys.of(bytes("privateKey"), bytes("publicKey")),
                appKey = root.getString("appKey"),
                museKey = textOrNull("museKey"),
                nextMuseKey = textOrNull("nextMuseKey")
            )
        }
    }
}

internal sealed interface VaultRead {
    class Found(val connection: Connection) : VaultRead

    data object Empty : VaultRead

    /** Its key is gone, so nothing sent to this phone can be opened again. */
    data object Lost : VaultRead

    /** The keystore didn't answer, which may pass by itself. */
    data object Unavailable : VaultRead
}

/** Where the [Connection] is kept, which is in memory in tests. */
internal interface ConnectionVault {
    fun read(): VaultRead

    /** It's safely stored once this returns, or it throws. */
    fun write(connection: Connection)

    fun clear()
}

/**
 * Keeps the [Connection] in [directory], encrypted. That's a place no backup takes from, as another
 * phone needs a connection of its own.
 */
internal class MailboxVault(directory: File, keyAlias: String = "mailbox") : ConnectionVault {
    private val key = SealedKey(File(directory, "mailbox.key"), keyAlias)
    private val file = AtomicFile(File(directory, "mailbox.connection"))

    override fun read(): VaultRead {
        if (!file.baseFile.exists()) return VaultRead.Empty
        val secret = when (val read = key.read()) {
            is KeyRead.Found -> read.key
            KeyRead.Missing, KeyRead.Lost -> return VaultRead.Lost
            KeyRead.Unavailable -> return VaultRead.Unavailable
        }
        return try {
            val sealed = file.readFully()
            val json = Cipher.getInstance(TRANSFORMATION).run {
                val nonce = GCMParameterSpec(TAG_BITS, sealed, 0, IV_BYTES)
                init(Cipher.DECRYPT_MODE, SecretKeySpec(secret, "AES"), nonce)
                doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES)
            }
            VaultRead.Found(Connection.fromJson(json.decodeToString()))
        } catch (_: AEADBadTagException) {
            VaultRead.Lost
        } catch (_: IllegalArgumentException) {
            VaultRead.Lost
        } catch (_: JSONException) {
            VaultRead.Lost
        } catch (_: GeneralSecurityException) {
            VaultRead.Unavailable
        } catch (_: IOException) {
            VaultRead.Unavailable
        }
    }

    override fun write(connection: Connection) {
        val secret = when (val read = key.read()) {
            is KeyRead.Found -> read.key
            KeyRead.Missing, KeyRead.Lost -> key.create()
            KeyRead.Unavailable -> throw IOException("The keystore didn't answer")
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
            .apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(secret, "AES")) }
        val sealed = cipher.iv + cipher.doFinal(connection.toJson().encodeToByteArray())
        val out = file.startWrite()
        try {
            out.write(sealed)
            out.fd.sync()
            file.finishWrite(out)
        } catch (e: IOException) {
            file.failWrite(out)
            throw e
        }
        // Finishing only logs a failure, and what's sealed for a key that wasn't kept is lost.
        if (!file.readFully().contentEquals(sealed)) throw IOException("The connection wasn't kept")
    }

    /** Without the file nothing is left to open, so a keystore that doesn't answer doesn't matter. */
    override fun clear() {
        file.delete()
        try {
            key.destroy()
        } catch (_: GeneralSecurityException) {
            return
        } catch (_: ProviderException) {
            return
        }
    }
}
