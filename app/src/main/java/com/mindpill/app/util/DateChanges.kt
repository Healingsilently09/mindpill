package com.mindpill.app.util

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import java.time.LocalDate

/**
 * Today's date, emitted immediately and again whenever the system reports that the date, clock or
 * time zone changed. Event-driven: no polling, no wakeups while nothing changes.
 */
fun Context.dateChanges(): Flow<LocalDate> = callbackFlow {
    trySend(LocalDate.now())
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            trySend(LocalDate.now())
        }
    }
    val filter = IntentFilter().apply {
        addAction(Intent.ACTION_DATE_CHANGED)
        addAction(Intent.ACTION_TIME_CHANGED)
        addAction(Intent.ACTION_TIMEZONE_CHANGED)
    }
    ContextCompat.registerReceiver(this@dateChanges, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    awaitClose { runCatching { unregisterReceiver(receiver) } }
}.distinctUntilChanged()
