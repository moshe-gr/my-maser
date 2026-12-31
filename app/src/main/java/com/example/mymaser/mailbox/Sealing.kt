package com.example.mymaser.mailbox

import java.math.BigInteger
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECFieldFp
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

private const val INFO = "my-maser mailbox v1"
private const val HMAC = "HmacSHA256"
private const val COORDINATE_BYTES = 32
private const val PUBLIC_KEY_BYTES = 1 + 2 * COORDINATE_BYTES
private const val UNCOMPRESSED: Byte = 4
private const val KEY_BYTES = 32
private const val NONCE_BYTES = 12
private const val TAG_BITS = 128
private const val SECRET_BYTES = 32

/** Letters and digits that aren't taken for one another, 32 of them, so each is 5 random bits. */
private const val CODE_LETTERS = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"

/** 130 bits, which can't be guessed. */
private const val CODE_LENGTH = 26

/** What the mailbox keeps, a document's data or a file as it was. */
enum class ItemKind(val key: String) {
    Document("document"),
    File("file")
}

/** What a sealed item is bound to: it opens as nothing else, and at no other time. */
data class Envelope(val id: String, val batchId: String, val at: Long, val kind: ItemKind) {
    internal val bound: ByteArray
        get() = "my-maser|1|${kind.key}|$id|$batchId|$at".encodeToByteArray()
}

/**
 * What everything sent to this phone is sealed for. The private half never leaves the phone. It isn't
 * made in Android's keystore, which can't do this on Android 11: [MailboxVault] keeps it instead.
 */
class PhoneKeys private constructor(private val privateKey: PrivateKey, val publicKey: ByteArray) {

    /** To be kept encrypted. */
    internal val encoded: ByteArray get() = privateKey.encoded

    /** Throws [GeneralSecurityException] unless [sealed] is whole and was sealed as [envelope]. */
    fun open(sealed: ByteArray, envelope: Envelope): ByteArray {
        if (sealed.size < PUBLIC_KEY_BYTES) throw GeneralSecurityException("Too short")
        val theirs = sealed.copyOf(PUBLIC_KEY_BYTES)
        val spec = (privateKey as ECPrivateKey).params
        val shared = KeyAgreement.getInstance("ECDH").run {
            init(privateKey)
            doPhase(KeyFactory.getInstance("EC").generatePublic(spec.publicKey(theirs)), true)
            generateSecret()
        }
        val derived = hkdf(shared, theirs + publicKey, INFO.encodeToByteArray())
        val key = SecretKeySpec(derived, 0, KEY_BYTES, "AES")
        return Cipher.getInstance("AES/GCM/NoPadding").run {
            init(
                Cipher.DECRYPT_MODE,
                key,
                GCMParameterSpec(TAG_BITS, derived, KEY_BYTES, NONCE_BYTES)
            )
            updateAAD(envelope.bound)
            doFinal(sealed, PUBLIC_KEY_BYTES, sealed.size - PUBLIC_KEY_BYTES)
        }
    }

    companion object {
        fun create(): PhoneKeys {
            val pair = KeyPairGenerator.getInstance("EC").run {
                initialize(ECGenParameterSpec("secp256r1"))
                generateKeyPair()
            }
            val point = (pair.public as ECPublicKey).w
            val publicKey = byteArrayOf(UNCOMPRESSED) + point.affineX.toCoordinate() +
                point.affineY.toCoordinate()
            return PhoneKeys(pair.private, publicKey)
        }

        internal fun of(encoded: ByteArray, publicKey: ByteArray): PhoneKeys = PhoneKeys(
            KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(encoded)),
            publicKey
        )
    }
}

/** A point that isn't on the curve could be made to tell of the private key. */
private fun ECParameterSpec.publicKey(raw: ByteArray): ECPublicKeySpec {
    if (raw[0] != UNCOMPRESSED) throw GeneralSecurityException("Not a point")
    val x = BigInteger(1, raw.copyOfRange(1, 1 + COORDINATE_BYTES))
    val y = BigInteger(1, raw.copyOfRange(1 + COORDINATE_BYTES, PUBLIC_KEY_BYTES))
    val p = (curve.field as ECFieldFp).p
    val isOnCurve = x < p && y < p &&
        (y * y - (x * x * x + curve.a * x + curve.b)).mod(p) == BigInteger.ZERO
    if (!isOnCurve) throw GeneralSecurityException("Not on the curve")
    return ECPublicKeySpec(ECPoint(x, y), this)
}

private fun BigInteger.toCoordinate(): ByteArray {
    val bytes = toByteArray()
    // It may have a zero in front, for its sign, or be shorter.
    return ByteArray(maxOf(0, COORDINATE_BYTES - bytes.size)) +
        bytes.copyOfRange(maxOf(0, bytes.size - COORDINATE_BYTES), bytes.size)
}

/** RFC 5869 with SHA-256, for the two blocks that a key and a nonce take. */
private fun hkdf(secret: ByteArray, salt: ByteArray, info: ByteArray): ByteArray {
    fun hmac(key: ByteArray, text: ByteArray) =
        Mac.getInstance(HMAC).apply { init(SecretKeySpec(key, HMAC)) }.doFinal(text)
    val key = hmac(salt, secret)
    val first = hmac(key, info + 1)
    return first + hmac(key, first + info + 2)
}

/** A key that the app or Muse shows the mailbox, in letters that need no escaping. */
internal fun newKey(): String =
    Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes(SECRET_BYTES))

internal fun newSetupCode(): String =
    randomBytes(CODE_LENGTH).map { CODE_LETTERS[it.toInt() and 31] }.joinToString("")

private fun randomBytes(count: Int) = ByteArray(count).also(SecureRandom()::nextBytes)

/** What the mailbox knows of a key: enough to recognise it, not to use it. */
internal fun hashOf(key: String): String =
    MessageDigest.getInstance("SHA-256").digest(key.encodeToByteArray()).toBase64()

internal fun ByteArray.toBase64(): String = Base64.getEncoder().encodeToString(this)
