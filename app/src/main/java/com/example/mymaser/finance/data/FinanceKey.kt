package com.example.mymaser.finance.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import java.security.SecureRandom
import java.security.UnrecoverableKeyException
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private const val KEYSTORE = "AndroidKeyStore"
private const val KEY_ALIAS = "finance_key"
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

    /** The keystore didn't answer, which passes by itself. */
    data object Unavailable : KeyRead
}

/**
 * The database's random key, kept in [file] encrypted with one that never leaves the phone's
 * keystore. That one isn't tied to the screen lock on purpose: Android destroys such keys when the
 * lock is removed, and the data would go with it.
 */
internal class FinanceKey(private val file: File) {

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
            KeyRead.Lost
        } catch (_: UnrecoverableKeyException) {
            KeyRead.Lost
        } catch (_: IllegalArgumentException) {
            // Too short to hold a key.
            KeyRead.Lost
        } catch (_: GeneralSecurityException) {
            KeyRead.Unavailable
        } catch (_: ProviderException) {
            KeyRead.Unavailable
        } catch (_: IOException) {
            KeyRead.Unavailable
        }
    }

    /** Makes a new key, which is safely stored once this returns. */
    fun create(): ByteArray {
        val key = ByteArray(KEY_BYTES).also(SecureRandom()::nextBytes)
        val cipher = Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.ENCRYPT_MODE, storedKey() ?: newKey())
        }
        val sealed = cipher.iv + cipher.doFinal(key)
        val atomic = AtomicFile(file)
        val out = atomic.startWrite()
        try {
            out.write(sealed)
            atomic.finishWrite(out)
        } catch (e: IOException) {
            atomic.failWrite(out)
            throw e
        }
        return key
    }

    /** After this, what the key locked can't be read by anyone. */
    fun destroy() {
        AtomicFile(file).delete()
        KeyStore.getInstance(KEYSTORE).apply { load(null) }.deleteEntry(KEY_ALIAS)
    }

    private fun storedKey(): SecretKey? =
        KeyStore.getInstance(KEYSTORE).apply { load(null) }.getKey(KEY_ALIAS, null) as? SecretKey

    private fun newKey(): SecretKey {
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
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

/**
 * [key] the way SQLCipher takes a key as it is. Anything else is a password it first strengthens,
 * which takes a while and adds nothing to a random key.
 */
internal fun rawKey(key: ByteArray): ByteArray =
    key.joinToString("", prefix = "x'", postfix = "'") { "%02x".format(it) }.encodeToByteArray()
