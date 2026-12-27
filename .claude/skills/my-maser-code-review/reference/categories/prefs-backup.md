# Category: Preferences, keys, encryption & backup

Category id: `prefs-backup`
Mission: protect settings and small stored state — DataStore keys and their meaning across versions, one-time migrations, the Keystore-encrypted PDF password, and what Android backs up and restores.

## App specifics

- `Context.dataStore` (`core/AppDataStore.kt`, file `datastore/my_maser_prefs.preferences_pb`); keys in `preferences/SettingsKeys.kt`; typed reads (`Preferences.maserPercentage()`, `gmailSettings()`, …) and flows (`Context.xFlow()` + `distinctUntilChanged()`) in `preferences/AppPreferences.kt`, or in the feature's own `*Preferences.kt`; writes via `setPreference` or `dataStore.edit {}`.
- Legacy keys (`LEGACY_CURRENCY_SYMBOL` = `"currency_symbol"`, `LEGACY_TOTAL_MASER` = `"total maser"`) are read once by `migrateToMultiCurrency`, gated by `MULTI_CURRENCY_MIGRATED`.
- `theme_mirror` SharedPreferences: written by `applyThemeMode`, read synchronously in `MaserApplication.onCreate` so the right night mode applies before Compose.
- `PDF_PASSWORD`: AES-GCM with an AndroidKeyStore key (`preferences/PdfPasswords.kt`); IV prepended; Base64 `NO_WRAP`. If the key is gone (restore to another phone) the stored value is removed so Settings asks again.
- Backup: `res/xml/backup_rules.xml` (Android 11) and `res/xml/data_extraction_rules.xml` (cloud backup + device transfer, 12+) include the DB, the DataStore file, the AppCompat locale file and `theme_mirror.xml`; Firebase/Google identifiers are deliberately excluded. Manifest: `allowBackup="true"`, both rule files referenced.
- Finance data is deliberately outside Google's backup (`noBackupFilesDir`). Its copy is a file the user exports (`FinanceStore.export`/`readBackup`/`restore`), an SQLCipher database under their own password; `FINANCE_BACKED_UP_DAY` is the day of the last one.
- Sets stored as `stringSetPreferencesKey` are pruned (`pruneDismissed`, `pruneSentKeys`) so they don't grow forever.

## Checklist

**Keys**
- A key's **string name** renamed, reused for a different meaning, or its **type** changed (e.g. `floatPreferencesKey("x")` → `doublePreferencesKey("x")` throws `ClassCastException` on read for existing users) — Critical. New meaning ⇒ new key name; keep reading the old one if needed.
- New key not added to `SettingsKeys` (string literal elsewhere), or two keys sharing a name.
- Default changed for an existing key — existing users who never set it silently get the new behavior; make sure that's intended (e.g. reminder sub-toggles default `true`).
- New read without `distinctUntilChanged()` on a flow that drives work.
- New multi-key state written in several `edit {}` calls (non-atomic; cross-check `concurrency`), or read-modify-write outside `edit {}`.
- Unbounded growth: a new set/JSON blob that's only ever added to (house pattern: prune or cap, like `MAX_ALIASES`).
- JSON stored in a string pref parsed without `try/catch (JSONException)` (see `decodeAliases`).

**One-time migrations**
- A migration that can run twice (flag set before the work finishes, or work not idempotent), or never (flag checked in a path that doesn't always run) — `migrateToMultiCurrency` runs from `HistoryViewModel.init` and `ReminderWorker`; both may race.
- UI showing half-migrated values (house pattern: `balanceSetupFlow` emits `null` until migrated).

**Encryption**
- Key generation without GCM/no-padding, IV reuse, IV not stored, tag size changed, or decrypt with a mismatched spec.
- Password or plaintext written to logs, crash messages, exceptions, DataStore unencrypted, or `toString()` of a data class.
- Finances: the database key, a backup password or its bytes logged or kept longer than needed; data deleted because a key was lost; a restore that replaces anything before the whole backup was read; a table missing from `FinanceSnapshot`.
- New exception types from Keystore not caught (cross-check `crashes-anr`); a lost key not handled.

**Backup & restore**
- A new persisted file (DataStore file, SharedPreferences, database, files dir) not listed in **both** `backup_rules.xml` and `data_extraction_rules.xml` (cloud-backup **and** device-transfer) — it's silently not backed up, or (if rules change to exclude-style) backed up when it shouldn't be.
- The two rule files drifting apart.
- Something device-bound that must **not** be restored (Keystore-encrypted blobs can't be decrypted on another phone — handled by removal; tokens; Firebase installation ids; WorkManager's DB) newly included.
- Restored state that assumes scheduled work exists (WorkManager isn't restored — `MainActivity` re-syncs schedulers on start).

## Evidence

Show the key name/type before and after, or the file path and which rule file misses it, and what an existing user experiences on update/restore. Critical for crashes/lost settings on update, data loss on restore, or secret exposure; Warning for drift and non-atomic writes; Nit for naming.

## Avoid false positives

- Legacy keys read once and left in place on purpose.
- `theme_mirror` SharedPreferences is intentional (synchronous start-up read).
- `PDF_PASSWORD` being included in backup is fine: it's useless without the device key and is removed on failure.
