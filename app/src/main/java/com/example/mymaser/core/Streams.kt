package com.example.mymaser.core

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Opens or copies a file of another app with [use]. Its provider may throw anything, which is made
 * an [IOException], as that file failing is no reason for this app to crash.
 */
internal inline fun <T> fromOtherApp(use: () -> T): T = try {
    use()
} catch (e: RuntimeException) {
    throw IOException(e)
}

/**
 * The stream's bytes, or null when it holds more than [limit]. How many are [expected] saves copying
 * them time and again as they come.
 */
fun readAtMost(stream: InputStream, limit: Int, expected: Int = 0): ByteArray? {
    val out = ByteArrayOutputStream(maxOf(expected, DEFAULT_BUFFER_SIZE))
    return if (copyAtMost(stream, out, limit)) out.toByteArray() else null
}

/** Copies up to [limit] bytes of [from]. Returns whether that was all of it. */
fun copyAtMost(from: InputStream, to: OutputStream, limit: Int): Boolean {
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var copied = 0
    while (true) {
        val read = from.read(buffer)
        if (read < 0) return true
        if (read > limit - copied) return false
        to.write(buffer, 0, read)
        copied += read
    }
}
