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
        val collected = mailbox.collect()
        val waiting = mailbox.items.value.orEmpty().size
        if (collected.added > 0 && waiting > 0) postMailboxItems(applicationContext, waiting)
        // What failed is as good to ask again in an hour.
        return Result.success()
    }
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
