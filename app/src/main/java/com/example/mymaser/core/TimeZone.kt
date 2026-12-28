package com.example.mymaser.core

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import java.time.ZoneId
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

/** The phone's time zone, and every one it changes to. */
fun Context.timeZoneFlow(): Flow<ZoneId> = callbackFlow {
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            trySend(ZoneId.systemDefault())
        }
    }
    ContextCompat.registerReceiver(
        this@timeZoneFlow,
        receiver,
        IntentFilter(Intent.ACTION_TIMEZONE_CHANGED),
        ContextCompat.RECEIVER_NOT_EXPORTED
    )
    // Read only once it listens, so that no change is missed in between.
    trySend(ZoneId.systemDefault())
    awaitClose { unregisterReceiver(receiver) }
}.distinctUntilChanged()
