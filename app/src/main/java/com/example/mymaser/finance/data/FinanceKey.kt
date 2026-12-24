package com.example.mymaser.finance.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private const val KEYSTORE = "AndroidKeyStore"
private const val TRANSFORMATION = "AES/GCM/NoPadding"
private const val IV_BYTES = 12
private const val TAG_BITS = 128
private const val KEY_BYTES = 32

internal sealed interface KeyRead {
    class Found(val key: ByteArray) : KeyRead

    /** None was ever made. */
    data object Missing : KeyRead

    /** The phone no longer has what opens it, so what it locked can't be read again. */
    data object Lost : KeyRead

    /** The keystore didn't answer or failed, which may pass by itself. */
    data object Unavailable : KeyRead
}

/**
 * The database's random key, kept in [file] encrypted with one that never leaves the phone's
 * keystore, where it's called [alias]. That one isn't tied to the screen lock on purpose: Android
 * destroys such keys when the lock is removed, and the data would go with it.
 */
internal class FinanceKey(private val file: File, private val alias: String) {

    fun read(): KeyRead {
        if (!file.exists()) return KeyRead.Missing
        return try {
            val sealed = AtomicFile(file).readFully()
            val key = storedKey() ?: return KeyRead.Lost
            val cipher = Cipher.getInstance(TRANSFORMATION).apply {
                init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, sealed, 0, IV_BYTES))
            }
            KeyRead.Found(cipher.doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES))
        } catch (_: AEADBadTagException) {
            // Another key sealed it, or the file is damaged.
            KeyRead.Lost
        } catch (_: IllegalArgumentException) {
            // Too short to hold a key.
            KeyRead.Lost
        } catch (e: GeneralSecurityException) {
            if (e.isInvalidated) KeyRead.Lost else KeyRead.Unavailable
        } catch (_: ProviderException) {
            KeyRead.Unavailable
        } catch (_: IOException) {
            KeyRead.Unavailable
        }
    }

    /** Makes a new key, which is safely stored once this returns. */
    fun create(): ByteArray {
        val key = ByteArray(KEY_BYTES).also(SecureRandom()::nextBytes)
        val cipher = try {
            sealing(storedKey() ?: newKey())
        } catch (e: GeneralSecurityException) {
            if (!e.isInvalidated) throw e
            sealing(newKey())
        }
        val sealed = cipher.iv + cipher.doFinal(key)
        val atomic = AtomicFile(file)
        val out = atomic.startWrite()
        try {
            out.write(sealed)
            out.fd.sync()
            atomic.finishWrite(out)
        } catch (e: IOException) {
            atomic.failWrite(out)
            throw e
        }
        // Finishing only logs a failure, and data locked with a key that wasn't kept is lost.
        if (!atomic.readFully().contentEquals(sealed)) throw IOException("The key wasn't kept")
        return key
    }

    /** After this, what the key locked can't be read by anyone. */
    fun destroy() {
        AtomicFile(file).delete()
        KeyStore.getInstance(KEYSTORE).apply { load(null) }.deleteEntry(alias)
    }

    private fun sealing(key: SecretKey): Cipher =
        Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key) }

    private fun storedKey(): SecretKey? =
        KeyStore.getInstance(KEYSTORE).apply { load(null) }.getKey(alias, null) as? SecretKey

    private fun newKey(): SecretKey {
        val spec = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).apply {
            init(spec)
        }.generateKey()
    }
}

/** Android wraps it in other errors in some versions. */
private val Throwable.isInvalidated: Boolean
    get() = generateSequence(this) { it.cause }.any { it is KeyPermanentlyInvalidatedException }

/**
 * [key] the way SQLCipher takes a key as it is. Anything else is a password it first strengthens,
 * which takes a while and adds nothing to a random key.
 */
internal fun rawKey(key: ByteArray): ByteArray =
    key.joinToString("", prefix = "x'", postfix = "'") { "%02x".format(it) }.encodeToByteArray()
