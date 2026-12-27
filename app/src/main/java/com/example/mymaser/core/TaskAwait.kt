package com.example.mymaser.core

import com.google.android.gms.tasks.Task
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * The task's result, or null when it failed or was canceled. Awaited in a composition's scope,
 * leaving the screen stops the wait, so nothing is launched from a screen that's gone.
 */
suspend fun <T : Any> Task<T>.awaitOrNull(): T? = suspendCancellableCoroutine { continuation ->
    addOnSuccessListener { continuation.resume(it) }
    addOnFailureListener { continuation.resume(null) }
    addOnCanceledListener { continuation.resume(null) }
}
