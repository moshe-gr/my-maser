# Category: Object wiring, singletons & leaks

Category id: `wiring-leaks`
Mission: the app has no DI framework — objects are wired by hand. Check that new wiring is correct (one instance where there should be one, the right lifetime, the right Context) and that nothing retains an Activity, a composition or a callback longer than it should.

## App specifics (the wiring patterns)

- **Process singletons** via `companion object { @Volatile private var instance; fun getInstance(context) = instance ?: synchronized(this) { instance ?: X(context).also { instance = it } } }`, always storing `context.applicationContext`: `HistoryDb`, `CurrencyRepository`, `GeminiAiClient`.
- **Top-level objects**: `GmailScheduler`, `ReminderScheduler`, `ChatTools` (stateless), `MaserMotion`, `SettingsKeys`.
- **ViewModels**: `AndroidViewModel(app)` that construct their own; `ImportViewModel` and `FinanceViewModel` are given theirs by their `Factory`. Between them: `HistoryRepository(HistoryDb.getInstance(app).getHistoryDao())`, `LockedPdfOpener(app)`, `DocumentImporter(GeminiAiClient.getInstance(app)) { app.aiEnabledFlow().first() }`, `GeminiChat(app)`.
- **Workers** build what they need from `applicationContext` per run.
- **Extension-based settings**: `Context.xFlow()`, `Context.setPreference()` on whatever Context is passed — the DataStore delegate is process-wide.
- `LockedPdfOpener` creates `PdfBoxUnlocker` lazily (it initialises `PDFBoxResourceLoader` with the application context).
- `GeminiChat` keeps the conversation in memory for its lifetime (the `ChatViewModel`'s).

## Checklist

**Instances & lifetimes**
- A second instance of something that must be single: building `Room.databaseBuilder` outside `HistoryDb.getInstance` (two DB instances → invalidation/locking bugs), a new `CurrencyRepository(...)` bypassing its `Mutex`, a new `DataStore` delegate for the same file (crash: "multiple DataStores active for the same file").
- Non-thread-safe lazy singletons (`if (instance == null) instance = …` without `@Volatile` + `synchronized`), or a singleton keyed on arguments that differ per call (first caller wins silently).
- Stateful objects created per call where they should be shared (rebuilding `GenerativeModel`s per request, a new `GeminiChat` per question → conversation lost), or shared where they must be per-scope (a chat conversation in a process singleton leaking between sessions).
- A ViewModel obtaining a *different* ViewModel's state by constructing its repository separately and assuming they share in-memory state (they share only the DB/DataStore).
- `viewModel()` called in a nested composable creating a second instance with a different owner than intended (e.g. inside a `NavHost` destination → scoped to the back-stack entry, not the activity). `ImportViewModel`/`NavigationViewModel` must be the activity's instances passed down.

**Leaks**
- Singletons, `object`s, companion fields or top-level `val`/`var`s holding an `Activity`, `View`, composable lambda, `NavController`, `SnackbarHostState`, `Lifecycle` or a non-application `Context`.
- ViewModels holding Activity contexts (only the `Application` is allowed), or callbacks that capture the Activity (e.g. a lambda from `MainActivity` stored in a ViewModel).
- Listeners/callbacks registered on long-lived objects without removal (Play Services `Task` listeners added with an Activity are auto-removed; without one they live until completion — fine for one-shots).
- `DisposableEffect` registering something (lifecycle observer, broadcast receiver, `OnBackPressedCallback`) without `onDispose` cleanup.
- Coroutines launched in a scope that outlives their owner (`GlobalScope`, a singleton's own `CoroutineScope` never cancelled).
- Large data (shared file bytes, PDF text) retained in a singleton or long-lived StateFlow after use.

## Evidence

Show the retainer → retained object → missing cleanup, or the two instances and what diverges between them. Critical for double DB/DataStore instances or an Activity leak on a main path; Warning for wrong lifetime/scope; Nit for style.

## Avoid false positives

- Holding `Application`/`applicationContext` in singletons and AndroidViewModels is the house pattern.
- Stateless `object`s.
- `GeminiChat` history lasting as long as the `ChatViewModel` is intended (documented).
