package com.example.mymaser.finance

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async

/**
 * Work that takes too long to do twice for the same document. It goes on when the work that waits
 * for it is cancelled to start over, which then waits for the same, until it's [forget]ten. To be
 * used from one thread, the one of [scope].
 */
internal class KeptWork<T>(private val scope: CoroutineScope) {
    private var documentHash: String? = null
    private var work: Deferred<T>? = null

    /** What [make] made of the document, now or before. Only the last document's is kept. */
    suspend fun of(documentHash: String, make: suspend () -> T): T {
        work?.takeIf { this.documentHash == documentHash }?.let { return it.await() }
        forget()
        this.documentHash = documentHash
        return scope.async { make() }.also { work = it }.await()
    }

    /** Also stops it when it's still going on. */
    fun forget() {
        work?.cancel()
        work = null
        documentHash = null
    }
}
