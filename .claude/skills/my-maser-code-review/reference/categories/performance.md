# Category: Performance

Category id: `performance`
Mission: find jank, wasted work and memory spikes introduced by the change. Prefer `crashes-anr` for outright freezes; this category is for "noticeably slow / wasteful".

## App specifics

- The whole history is loaded into memory (`observeAll()`), converted once in `RecordsSource` (`Records`), and fed through several `combine`/`map` chains in `HomeViewModel` (`forecast`, `pace`, `predictions`, `reminderPrompt`) and `EntryFormViewModel` (`rankedNames`) — each recomputes on every DB/setting emission. Histories are hundreds to a few thousand entries, so O(n) per emission is fine; O(n²) or repeated full scans per row are not.
- These `stateIn` flows run on `Dispatchers.Main` (viewModelScope) unless moved with `flowOn`.
- Composables call pure functions like `computeHomeStats`, `computeOverview` inside `remember(keys)`.
- File work: shares/picks read up to 14 MB into memory; PDFBox parses PDFs; ML Kit scanner returns images.

## Checklist

**ViewModel / Flow**
- New `combine`/`map` over the whole history doing O(n²) work (nested `filter` per entry, `groupBy` inside a loop, `detectRecurrences` per name per emission) on the main thread — consider `flowOn(Dispatchers.Default)` or caching.
- Missing `distinctUntilChanged` before expensive downstream work, so unrelated DataStore writes recompute everything.
- `SharingStarted.Eagerly` for flows only one screen needs (work runs even when nothing shows them).
- Re-querying the DB (`getAll()`) per item in a loop, or calling `observeHistory().first()` repeatedly in one operation.

**Compose**
- Expensive computation (sorting, grouping, analytics, formatting a list of thousands) in a composable body without `remember(keys)`, or `remember` keyed on something that changes every recomposition (e.g. `ZonedDateTime.now()`, a new list instance).
- `LazyColumn` items without `key`/`contentType`; nested scrollables; `Column(Modifier.verticalScroll)` for unbounded lists (history must be lazy).
- Reading fast-changing state (scroll offset, animation value) high in the tree, recomposing large subtrees each frame — use lambda modifiers (`Modifier.offset { }`, `graphicsLayer { }`) or `derivedStateOf`.
- Allocations per frame in `Canvas`/`drawBehind` (charts): creating `Paint`, `Path`, `TextMeasurer` results or formatted strings each draw.
- `NumberFormat.getInstance()`/`DateTimeFormatter.ofPattern()` created per item per recomposition in a long list.

**Memory & I/O**
- Reading entire files when a size check could reject early; keeping `ByteArray`s of shared files alive after sending (e.g. stored in state for retry — `ImportViewModel.Retry` holds documents only while a retryable failure is shown; don't widen that).
- Decoding full-resolution images where a downscaled one suffices.
- PDFBox documents not closed (`use {}`), or a PDF opened several times unnecessarily (one extra open for the garbled-text fallback is deliberate).
- Unbounded caches/lists (chat history, aliases, rate tables are bounded or small — check new ones).

**Startup**
- New work in `MaserApplication.onCreate` or before the splash screen clears (`appearanceLoaded`), especially I/O or Firebase initialisation on the main thread.

## Evidence

State the frequency (per frame / per bind / per emission / once) and the size (n entries) that makes it matter. Warning for scroll/compose hot paths or main-thread work scaling with history size; Nit for micro-allocations off hot paths; Critical only if it nears an ANR (then also note `crashes-anr`).

## Avoid false positives

- O(n) passes over history per emission (by design, n is small).
- One-shot work already off the main thread.
- `remember`ed computations with correct keys.
