package com.example.mymaser.mailbox

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.mymaser.reminders.postMailboxItems
import java.util.concurrent.TimeUnit

/** About once an hour, brings what Muse sent to the phone. It stays sealed, so none of it is read. */
class MailboxWorker(context: Context, params: WorkerParameters) :
    CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val mailbox = Mailbox.getInstance(applicationContext)
        mailbox.load()
        val before = mailbox.items.value.orEmpty()
        try {
            mailbox.collect()
        } finally {
            // Also when it was stopped: what came is known the next time, and never told again.
            newlyWaiting(before, mailbox.items.value.orEmpty())
                ?.let { postMailboxItems(applicationContext, it) }
        }
        // What failed is as good to ask again in an hour.
        return Result.success()
    }
}

/** How many wait [now], or null when none came since [before]. */
internal fun newlyWaiting(before: List<WaitingItem>, now: List<WaitingItem>): Int? {
    val known = before.mapTo(HashSet()) { it.id }
    return now.size.takeIf { now.any { item -> item.id !in known } }
}

object MailboxScheduler {
    private const val HOURLY = "mailbox_hourly"

    /** Runs only while the phone has a mailbox. */
    suspend fun sync(context: Context) {
        val mailbox = Mailbox.getInstance(context)
        mailbox.load()
        val workManager = WorkManager.getInstance(context)
        when (mailbox.status.value) {
            is MailboxStatus.Connected -> workManager.enqueueUniquePeriodicWork(
                HOURLY,
                ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<MailboxWorker>(1, TimeUnit.HOURS)
                    .setConstraints(
                        Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
                    )
                    .build()
            )

            // It may answer the next time.
            MailboxStatus.Unavailable, null -> Unit

            MailboxStatus.Disconnected, is MailboxStatus.SettingUp ->
                workManager.cancelUniqueWork(HOURLY)
        }
    }
}
