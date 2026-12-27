# Category: Compose UI, design system & accessibility

Category id: `compose-ui`
Mission: catch Compose correctness, state/effect, recomposition and structure issues in changed UI, plus drift from the app's design system and accessibility problems.

## App UI system

- Theme: `MaserAppTheme` (loads appearance, sets edge-to-edge bars, provides `LocalDisplayCurrency`) → `MyMaserTheme` (Material 3 + `LocalMaserColors`). Semantic colors via `MaterialTheme.maserColors` (`gui/theme/Color.kt`), typography `MaserTypography` (Heebo font), shapes `MaserShapes`.
- Motion: `MaserMotion` (`tabEnter/Exit`, `expand/collapse`, `swapIn/Out`, `contentSize`, `totalCount`); `AnimatedPresence` helper in `components/Common.kt`.
- Shared components: `components/Common.kt` (`ScreenColumn`, `rememberToday`, …), `components/Controls.kt`, sheets (`ForecastSheet`, `OverviewSheet`, `HistorySummarySheet`, `TaxCreditSheet`, `ImportReviewSheet`) — sheets open fully and a swipe down from the top stops at half height.
- Money: `formatCurrency` / `formatSignedCurrency` (`gui/CurrencyFormat.kt`) with `LocalDisplayCurrency`, or those of `currency/CurrencyFormat.kt` with a currency code.
- Previews: `@ScreenPreviews` (Light, Dark, Hebrew, 2× font) + `MaserPreview { }`.

## Checklist

**State & effects**
- `mutableStateOf` without `remember`; user input in `remember` instead of `rememberSaveable` (cross-check `lifecycle-state`); derived values recomputed without `remember(keys)`/`derivedStateOf`.
- `remember` with missing keys → stale values when inputs change (e.g. `remember { computeX(history) }` ignoring `history`); too many keys → recomputed every frame.
- `LaunchedEffect(Unit)` that should restart on an input; effects keyed on a lambda or unstable object; side effects (ViewModel calls, navigation, `consume…()`, haptics, analytics) run directly in the composition body.
- Suspending or blocking work in composition; `rememberCoroutineScope().launch` for work that must outlive the screen (DB writes belong in the ViewModel's `runChange`).
- Callbacks capturing stale state — `rememberUpdatedState` for long-lived effects.
- `collectAsState` instead of `collectAsStateWithLifecycle`.
- Hoisting: child mutates parent state directly; two sources of truth for the same value (e.g. form text in both a `TextFieldValue` and a ViewModel).

**Lists & recomposition**
- `LazyColumn`/`LazyRow` `items` without a stable `key` (history rows must key by `History.id`) or with keys that can collide (converted vs original entries share ids — fine; synthetic rows must not).
- Unstable parameters (`List<…>` from non-stable sources, lambdas recreated each recomposition) on hot composables causing wide recomposition — mention only if the composable is heavy.
- Heavy sorting/grouping/analytics inside composition without `remember` (leave pure perf to `performance` unless it's clearly a correctness issue).

**Design-system drift**
- Hard-coded colors (`Color(0xFF…)`, `Color.Red`) instead of `MaterialTheme.colorScheme`/`maserColors`; hard-coded `tween(...)` instead of `MaserMotion`; ad-hoc money formatting (`"₪$amount"`, `String.format("%.2f")`) instead of `formatCurrency`; duplicated components that already exist in `components/`.
- New screen or component without `@ScreenPreviews`; previews with hard-coded user-facing strings are fine.
- Window insets: content under status/navigation bars or the IME (`imePadding`, `consumeWindowInsets`, `Scaffold` padding not applied); `adjustResize` is set on both activities.

**Accessibility**
- Icon-only buttons/`Icon`s that act as controls with `contentDescription = null`; decorative icons that *should* be `null`.
- Touch targets under 48dp for custom clickable elements; `Modifier.clickable` on a `Row` without `role`/semantics; toggles not exposed as `toggleable`/`selectable`.
- Text that clips or overlaps at 2× font scale (fixed heights, `maxLines = 1` on amounts without `TextOverflow`/auto-size); amounts that must never truncate.
- Charts (`MonthlyBarChart`) and color-only meaning without a text/semantics alternative (`summary_bar_description`-style content descriptions).
- RTL: `Icons.AutoMirrored` for directional icons; `Arrangement.Start/End` instead of `Left/Right`; `absolutePadding`/`offset(x)` that ignores layout direction (cross-check `localization-rtl`).

## Evidence

Point to the composition-vs-effect mistake, the state owner mismatch, or the exact a11y failure (TalkBack says "Button, unlabeled"; 2× font clips the balance). Warning by default; Critical if an effect causes a crash, double save, or a loop; Nit for design-system drift and structure.

## Avoid false positives

- `@Preview` functions and their sample data.
- `remember` for things recomputed from saved inputs anyway.
- Stability: Compose 1.13 with strong skipping enabled by default — don't flag "unstable List parameter" unless you show real cost.
