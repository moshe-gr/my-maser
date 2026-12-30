# Category: Background work, notifications & deep links

Category id: `background-work`
Mission: make sure daily jobs run when they should (and only then), report results correctly, post notifications that work on every supported Android version, and that taps land in the right place.

## App specifics

- **Reminders**: `ReminderScheduler.sync(context, rescheduleTime)` — unique periodic work `daily_reminders`, 1 day, initial delay to the chosen minute of day; `KEEP` normally, `CANCEL_AND_REENQUEUE` when the time changes (an `UPDATE` would keep the old schedule). Cancelled when reminders are off. `runNow` is a debug button. `ReminderWorker` refreshes rates, computes `computeReminders(...)` (pure, windows of days so a missed run doesn't lose a reminder) and records sent keys (pruned).
- **Gmail**: `GmailScheduler.sync` — unique periodic `gmail_import_daily` (1 day, `CONNECTED` network, `KEEP`), only while Gmail is connected **and** AI is on; `runNow` → unique one-time `gmail_import_now` (`KEEP`, tagged). `GmailImportWorker` returns `Result.retry()` on transient failures (records `GmailOutcome.Failed`), `success()` when it needs the user to reconnect (sets `GMAIL_NEEDS_RECONNECT`), retries auth twice (`MAX_AUTH_RETRIES`) after clearing the token, records `GMAIL_LAST_*`.
- **Muse**: `MailboxScheduler.sync` — unique periodic `mailbox_hourly` (1 hour, `CONNECTED` network, `KEEP`), only while the phone has a mailbox. `MailboxWorker` always succeeds, as the next hour is a retry. `Mailbox.collectIfDue` also collects when the app is opened, at most every 5 minutes. An item is deleted from the mailbox only once it's stored here.
- `MainActivity.onCreate` re-syncs all schedulers (WorkManager state isn't restored from backup; settings may have changed).
- **Notifications**: channels `reminders` (default) and `summaries` (low) created at start and before posting; `canPostNotifications()` checks the Android 13+ permission and `areNotificationsEnabled()`; posting catches `SecurityException`. IDs: `reminder.key.hashCode()`, a fixed id for email imports. Small icon `ic_stat_maser`.
- **Deep links**: `DeepLink.toIntent` (explicit `MainActivity`, `NEW_TASK|SINGLE_TOP|CLEAR_TOP`) ↔ `Intent.toDeepLink`; `PendingIntent.getActivity(…, FLAG_UPDATE_CURRENT | FLAG_IMMUTABLE)` with the notification id as request code. "Not this month" → `ReminderReceiver` (not exported) via broadcast `PendingIntent`.
- Permission: `POST_NOTIFICATIONS` requested in context only after the user turns reminders on (`needsNotificationPermission`).

## Checklist

**Scheduling**
- `enqueueUniquePeriodicWork` with `REPLACE`/`UPDATE`/`CANCEL_AND_REENQUEUE` where `KEEP` is needed (resets the schedule on every app start → reminders never fire or fire at the wrong time), or `KEEP` where a changed setting must apply.
- Work not cancelled when its feature is turned off (reminders off, Gmail disconnected, AI off) — or not re-enqueued when turned back on.
- Initial delay computed in the wrong zone / with `LocalDateTime` across DST; `delay.toMinutes()` truncation making it fire a minute early repeatedly.
- Constraints: network-dependent work without `CONNECTED`; new constraints that may never be met (charging, idle).
- One-time "now" work not unique (multiple taps enqueue many runs) or unique with `REPLACE` (cancels a running check).
- Periodic interval below 15 minutes; expedited work without quota handling.

**Worker results & state**
- `Result.retry()` for permanent failures (revoked access, AI off, nothing to do) → infinite backoff retries; `Result.failure()` for transient ones (network) → periodic work waits a whole day; `Result.success()` hiding a failure the user should see.
- Outcome recorded (`GMAIL_LAST_OUTCOME`) inconsistent with what happened; "needs reconnect" set/cleared at the wrong times.
- Worker reading settings once and not re-checking an opt-out during a long run (the importer checks AI per email).
- Long work without respecting cancellation (`isStopped`/coroutine cancellation) — WorkManager stops workers after 10 minutes.
- Sent-reminder keys recorded before posting succeeded (lost reminder) or not recorded (duplicates every day); new reminder keys without a year (never pruned by `pruneSentKeys`).

**Notifications**
- Posting without `canPostNotifications` / without catching `SecurityException`; a channel id used before `createNotificationChannels`; a new channel without localized name/description strings.
- Notification id collisions (`hashCode()` of different keys, a new fixed id equal to another) overwriting each other; request-code collisions making `FLAG_UPDATE_CURRENT` replace another notification's extras.
- `PendingIntent` without `FLAG_IMMUTABLE`/`FLAG_MUTABLE` (throws on API 31+, which most users run even though minSdk is 30) or wrapping an implicit intent.
- Missing `setSmallIcon`, `setAutoCancel`, or content intent; actions without icons are fine.
- Permission request flow: asking at app start instead of in context; not handling "denied" (reminders on but nothing ever shows — Settings must reflect it).

**Deep links & receivers**
- `toIntent`/`toDeepLink` extras out of sync (cross-check `bugs-logic`); a new `AppDestination` not handled by `MainScreen`'s navigation; `Prefill` fields added without extras.
- `BroadcastReceiver` doing async work without `goAsync()` + `finish()` in `finally`; receiver work exceeding ~10 s.
- New receivers/services not declared in the manifest, or declared exported.

## Evidence

Give the timeline: setting change / app start / worker run → WorkManager state → what the user sees (no reminder, duplicate notification, endless "Retrying"). Critical when reminders/Gmail imports silently stop or spam, or a tap crashes; Warning for wrong result semantics or id collisions; Nit for minor.

## Avoid false positives

- `CANCEL_AND_REENQUEUE` only when `rescheduleTime` is true is deliberate (see the KDoc).
- Reminder rules firing within a window of days, deduped by key, is deliberate.
- `runNow` for reminders not being unique is a debug-only button.
