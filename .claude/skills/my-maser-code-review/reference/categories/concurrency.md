# Category: Concurrency & coroutines

Category id: `concurrency`
Mission: find coroutine, Flow, thread and shared-state mistakes — races, lost updates, cancellation bugs, wrong dispatchers, overlapping background runs.

## App specifics

- `RecordChanges.start { }` runs changes to the records in a scope of the process, so they and their undo complete even if the screen goes away. Its `suspend` functions are only for use inside it: from `viewModelScope` they could be cancelled halfway. Other writes use `ViewModel.runChange { }` (`core/ViewModels.kt`): `viewModelScope` with `NonCancellable`.
- `CurrencyRepository.ensureRates()` is serialised with a `Mutex`; it's called from `HomeViewModel.init` (on every change of currencies/oldest entry), Settings and `ReminderWorker`.
- `GmailImportWorker.doWork` holds a companion `Mutex` (`runLock`) so the daily and "check now" runs never overlap (same process). Unique work names + `KEEP` policies.
- `ReminderReceiver` uses `goAsync()` + `CoroutineScope(Dispatchers.IO)` + `finally { pending.finish() }`.
- `silentGmailToken`/`clearGmailToken` bridge Play Services `Task`s with `suspendCancellableCoroutine`.
- `ImportViewModel` keeps one `job` and cancels it before starting another; `ChatViewModel` guards with `_thinking`.
- DataStore `edit {}` is atomic per call; `dataStore.data.first()` is a snapshot.

## Checklist

**Cancellation**
- `catch (e: Exception)` / `catch (t: Throwable)` / `runCatching { }` around suspend calls without rethrowing `CancellationException` (house pattern: explicit `catch (e: CancellationException) { throw e }` first, as in `geminiCall` and `ensureRates`). `runCatching` on a suspend call is always suspicious.
- State left inconsistent on cancellation: `_status = Loading` / `_thinking = true` / `ImportState.Reading` never reset when the job is cancelled (use `try/finally`).
- `NonCancellable` used for long or network work (should be only for short must-finish writes).
- `job?.cancel()` followed by state writes from the cancelled job racing the new job's writes (check `isActive`/`ensureActive` or that the old job can't write after cancel).

**Races & lost updates**
- Read-modify-write on DataStore split across two `edit {}` calls, or read with `first()` then written later (another writer in between loses data) — e.g. aliases, dismissed predictions, sent reminders, claimed tax years must merge **inside** one `edit {}`.
- `MutableStateFlow.value = f(value)` from concurrent coroutines instead of `update { }`.
- Check-then-act on `StateFlow.value` (e.g. `if (!_thinking.value) { … _thinking.value = true }` across a suspension point) letting a double-tap through.
- Two coroutines inserting the same entries (double-tap Save, review sheet save + undo); `insertAll` with `REPLACE` overwriting a concurrent edit.
- Worker overlap across **processes** isn't covered by the in-memory `Mutex` — fine for this app (single process) but flag new multi-process assumptions.
- `GmailScheduler.sync` / `ReminderScheduler.sync` called concurrently from Settings and `MainActivity.onCreate` with different settings snapshots → wrong final state.
- Shared mutable collections (`GeminiChat.history` is a `mutableListOf`) touched from overlapping `send` calls — guarded only by `ChatViewModel`'s `_thinking` flag.

**Dispatchers & threads**
- Blocking work (`HttpURLConnection`, file/`ContentResolver` reads, PDFBox, `Cipher`, big JSON) without `withContext(Dispatchers.IO)` (I/O) or `Default` (CPU).
- `withContext` switched too late (blocking call before it).
- Play Services listeners (`addOnSuccessListener`) run on the main thread — heavy work there; `suspendCancellableCoroutine` that can resume twice, or never (missing failure/cancel listener → hang); missing `invokeOnCancellation` when cancellation matters.
- Compose snapshot state / `MutableState` written from a background thread.

**Flows**
- `combine` over flows where one never emits (e.g. a nullable not-yet-loaded flow) → downstream never produces a value; `filterNotNull` hiding a load failure forever.
- `stateIn(…, SharingStarted.WhileSubscribed)` read via `.value` from code that isn't collecting → stale/initial value (cross-check `lifecycle-state`).
- `collect` inside `init`'s `viewModelScope.launch` that blocks later code in the same coroutine (code after `collect` never runs).
- `distinctUntilChanged` missing on a `dataStore.data.map {}` flow that drives expensive work (every unrelated preference write re-triggers it).
- `flatMapLatest`/`mapLatest` vs `map` for work that should be cancelled when input changes.

## Evidence

Name the two actors (coroutines/threads/workers), the shared state, and the interleaving that breaks it. Critical for lost or duplicated entries, a stuck "Reading…/Loading" state on a normal path, or a swallowed cancellation that corrupts state; Warning for rarer races or wrong dispatcher; Nit otherwise.

## Avoid false positives

- Room `suspend` DAO calls and `Flow` queries are main-safe; DataStore is main-safe.
- `CoroutineWorker` already runs off main.
- The `ReminderReceiver` bare scope is deliberate with `goAsync`.
- Single-writer state (only one coroutine ever writes it) doesn't race.
