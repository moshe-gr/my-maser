package com.example.mymaser.core

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.transformLatest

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

/** Today's date, and each next one from its midnight on, in the latest of the [zones]. */
@OptIn(ExperimentalCoroutinesApi::class)
fun todayFlow(zones: Flow<ZoneId>, now: () -> Instant = Instant::now): Flow<LocalDate> =
    zones.transformLatest { zone ->
        while (true) {
            val time = now().atZone(zone)
            val today = time.toLocalDate()
            emit(today)
            // At least a moment, in case the clock was set back or runs slower than the wait.
            val left = Duration.between(time, today.plusDays(1).atStartOfDay(zone)).toMillis()
            delay(maxOf(left, 0) + 1)
        }
    }.distinctUntilChanged()
