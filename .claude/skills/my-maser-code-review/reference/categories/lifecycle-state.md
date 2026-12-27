# Category: Lifecycle & state survival

Category id: `lifecycle-state`
Mission: make sure work, observations and user-entered state respect Activity/ViewModel/Compose lifecycles — rotation, theme change, process death, back, `onNewIntent`, and app reopen from Recents.

## App specifics

- `MainActivity` is `singleTop` and handles shares/deep links in `onCreate` (only when `savedInstanceState == null`) and `onNewIntent`; it ignores intents with `FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY` (Recents redelivers old shares/notifications).
- `configChanges="uiMode"` on both activities: a dark-mode switch does **not** recreate them; rotation and locale changes do.
- Per-app language via AppCompat (`AppCompatDelegate.setApplicationLocales`) recreates activities.
- `RecordsSource`, `RecordChanges` and `Notices` live as long as the process. An undo in `Notices` can run after the ViewModel that offered it is cleared, so it must save through `RecordChanges.start` or `ChangeKeeper`, never `viewModelScope`. Its lambda must not capture that ViewModel either (calling a member function does), or `Notices` keeps all of it in memory.
- `MainNavigation`'s graph is built once: state is read inside each screen, not passed in, or the graph would be built anew on every change.
- ViewModels: `HomeViewModel`, `HistoryViewModel`, `EntryFormViewModel`, `TaxCreditViewModel`, `ChatViewModel` (scoped in `MainScreen` via `viewModel()`), `ImportViewModel` and `NavigationViewModel` (activity-scoped, `by viewModels()`, shared into Compose), `SettingsViewModel`.
- `null` StateFlow values mean "not loaded"; screens must not flash empty/default content.
- `rememberToday()` (in `components/Common.kt`) refreshes the date on resume — screens that show "today"/"this month" must use it or recompute on resume.

## Checklist

**Survival**
- User-typed or chosen state held in `remember` instead of `rememberSaveable` (form fields, selected tab, sheet open state, review-sheet edits, filters, chat input) → lost on rotation/process death. Custom holders need a `Saver` (see `AmountInput.Saver`).
- State held in a ViewModel that must survive process death (e.g. an in-progress import review) — note if it's lost and whether that's acceptable; ViewModel state does **not** survive process death without `SavedStateHandle`.
- `rememberSaveable` of a type that isn't `Bundle`-able without a Saver (crash on save) — e.g. `LocalDate`, data classes, lists of non-parcelables.
- Navigation: routes and arguments restored correctly; `restoreState`/`saveState` on tab switches; the add form (`ADD_ROUTE`) state when switching entry type.

**Intents & one-shot events**
- A share or deep link processed twice (both `onCreate` and `onNewIntent`, or again after rotation/Recents), or lost when the activity already runs.
- Prefill/destination requests not consumed, or consumed before the screen actually opened them (lost if the composable isn't on screen yet).
- `SharedFlow` events emitted while no collector is active (screen in background) are dropped — `extraBufferCapacity = 1` only buffers one.
- Undo snackbars, dialogs and sheets referencing an entry that no longer exists after recreation.

**Observation**
- Flows collected with `collectAsState` instead of `collectAsStateWithLifecycle` (keeps collecting in background, wakes `WhileSubscribed` upstreams).
- `stateIn` sharing: `Eagerly` where `WhileShown` suffices (keeps DB/combine work alive for nothing) or `WhileSubscribed` where a value must be ready when read synchronously (`chatData()`, `checkNewEntry`, `original()`, `lastTaxCredit` read `.value` — those upstreams must be `Eagerly` or otherwise active).
- `LaunchedEffect`/`DisposableEffect` keyed wrongly so they restart on every recomposition or never restart when an input changes.
- Values captured at composition time and used later in a callback after they've changed (stale lambdas — use `rememberUpdatedState`).

**Ownership & scope**
- Activity/Context/`NavController`/`SnackbarHostState` stored in a ViewModel or singleton.
- Work that must finish (DB writes, marking emails done, saving aliases) launched in `viewModelScope` without `NonCancellable`, or in a composable's `rememberCoroutineScope` that dies when the screen leaves — house pattern is `runChange { }`.
- `GlobalScope` / bare `CoroutineScope(...)` for UI work (the only sanctioned bare scope is in `ReminderReceiver` with `goAsync`).
- Settings changes that must reschedule work (`ReminderScheduler.sync`, `GmailScheduler.sync`) launched in a scope that can be cancelled when Settings closes, before the schedule call runs.

## Evidence

Name the edge (rotate, process death via "Don't keep activities", back, reopen from Recents, notification tap while running, language change) and what the user loses or sees twice. Critical if an entry is lost/duplicated or the app crashes on the edge; Warning for lost input/stale UI; Nit for minor.

## Avoid false positives

- ViewModel state that's fine to lose on process death (chat history is documented as transient).
- `configChanges="uiMode"` means theme switches don't recreate — don't flag "lost on dark-mode switch" for activity state.
- `remember` for purely derived values that are recomputed from saved state.
