# Category: Crashes & ANRs

Category id: `crashes-anr`
Mission: find changes that can crash the process or block the main thread. Highest-priority category after money and privacy.

## Checklist

**Crashes**
- `!!`, `requireNotNull`, `first()`, `single()`, `last()`, `maxBy`, `minOf`, `reduce`, `get(i)` / `[i]` on lists that can be empty — history can be empty, a source can have one entry, Gemini can return `[]`, a Gmail message can have no parts.
- `getString`/`getDouble`/`getJSONObject`/`getBoolean` from `org.json` on model output, Gmail or frankfurter JSON — throws `JSONException` when a field is missing; the house pattern is `opt*` / a `text()` helper / a surrounding `catch (_: JSONException)`.
- `LocalDate.parse`, `ZoneId.of`, `Currency.getInstance`, `String.toInt()`/`toFloat()` (vs `toIntOrNull`) on user input, model output or stored strings — `DateTimeParseException`, `NumberFormatException`, `IllegalArgumentException`.
- `enumValueOf` / `valueOf` on a stored or extra string (DataStore, Intent extra, WorkManager data) — use `entries.firstOrNull { … }` like `ThemeMode.fromKey`.
- Division by zero / `NaN` / `Infinity` reaching `NumberFormat`, Compose layout (`weight(0f)`, `fillMaxWidth(NaN)`, Canvas drawing in `MonthlyBarChart`), or `roundToInt()` (throws on NaN).
- PDFBox: unchecked `RuntimeException`s on damaged PDFs (see `PdfBoxUnlocker`'s catches); `OutOfMemoryError` on huge files — reads must stay under `MAX_FILE_BYTES` via `readAtMost`.
- `ContentResolver.openInputStream` → `SecurityException` / `FileNotFoundException` for revoked/expired share grants; `startActivity` → `ActivityNotFoundException` (no app for an intent, no speech recognizer — `queries` in the manifest).
- Notifications on Android 13+: `notify` without the permission → `SecurityException` (house pattern: `canPostNotifications` check **and** `catch (_: SecurityException)`).
- `Firebase.ai` / `FirebaseAppCheck.getInstance()` when Firebase isn't initialised (no `google-services.json`) — must go through `geminiOrNull`.
- Keystore / `Cipher` exceptions (`GeneralSecurityException`, `AEADBadTagException`, `IllegalArgumentException` from Base64) on a restored device.
- Room: a new query/column used before a migration exists → crash on open; `IllegalStateException` for main-thread DB access.
- Compose: reading `LocalActivity.current!!`, `as ComponentActivity` casts, `remember` keys of non-stable types throwing, `LazyColumn` duplicate `key`s (crash: "Key was already used").
- `Intent.getParcelableExtra` type mismatch on a share from another app; `IntentCompat` is the house API.
- Missing `CancellationException` rethrow is a correctness issue for `concurrency`, but a `catch (e: Exception)` that turns cancellation into a `Failed` state that then crashes UI is yours.

**ANRs / main-thread blocking**
- `runBlocking`, `Thread.sleep`, `.get()` on a `Future`, `Tasks.await` on main.
- DB (`HistoryDb` DAO non-suspend calls), DataStore `first()` inside non-suspending code via `runBlocking`, file/PDF reading, `HttpURLConnection`, JSON parsing of large payloads, `Cipher` work — outside `Dispatchers.IO`/`Default`.
- Heavy computation directly in composition or in a `StateFlow.map` that runs on `Dispatchers.Main` over the whole history (e.g. recurrence detection, name analytics) — flag as ANR only if it's clearly O(n²) or unbounded; otherwise leave it to `performance`.
- `BroadcastReceiver.onReceive` doing work without `goAsync()` (house pattern in `ReminderReceiver`).
- `MaserApplication.onCreate` / `MainActivity.onCreate` / splash `setKeepOnScreenCondition` waiting on something that may never complete (e.g. `appearanceLoaded` never set if `appearanceFlow` throws).

## Evidence

Cite the exact call site and either the input that throws (an empty list, a missing JSON field, an unknown enum string) or why it runs on main. Critical for crashes on normal paths (opening a screen, saving an entry, a shared PDF, the daily worker); Warning for rare/error paths; Nit almost never.

## Avoid false positives

- `withContext(Dispatchers.IO/Default)` already wrapping the work (e.g. `readFiles`, `LockedPdfOpener.open`, `GmailApi.get`, `savePdfPassword`).
- Guards: `isEmpty()` early returns, `takeIf`, `orEmpty()`, `?: return`, `firstOrNull`.
- Room `suspend` DAO methods and `Flow` queries are main-safe.
- WorkManager `CoroutineWorker.doWork` runs on `Dispatchers.Default` already.
