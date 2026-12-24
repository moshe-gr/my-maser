package com.example.mymaser.finance

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Long enough to answer a message or pick a file, short enough for a phone left on a table. */
internal const val RELOCK_AFTER_MS = 60_000L

/**
 * Whether Finances may be shown. It starts locked with the app and locks again after a minute away.
 * It's Compose state, so nothing is drawn once more between coming back and locking.
 */
class FinanceLock {
    var isUnlocked by mutableStateOf(false)
        private set

    private var leftAt: Long? = null

    fun unlock() {
        isUnlocked = true
    }

    fun lock() {
        isUnlocked = false
    }

    /** [now] is time since the phone started, which changing its clock doesn't move. */
    fun onLeave(now: Long) {
        leftAt = now
    }

    fun onReturn(now: Long) {
        val left = leftAt ?: return
        leftAt = null
        if (now - left >= RELOCK_AFTER_MS) lock()
    }

    companion object {
        /** One for the whole app, as screens come and go. */
        val instance = FinanceLock()
    }
}
