# Category: Bugs & Logic

Category id: `bugs-logic`
Mission: find incorrect behavior that isn't primarily about maser/money math (`maser-domain`), lifecycle, threading or persistence — wrong conditions, state machines, data flow and mapping.

## Checklist

- Inverted or double-negated booleans; `&&`/`||` mix-ups; `!in` vs `in`; `?: return` returning from the wrong scope (`return@launch` vs `return`, `return@mapNotNull`).
- `when` over sealed/enum types with an `else` that hides a newly added case (`ImportState`, `AiError`, `GmailOutcome`, `PdfOpen`, `DeepLink`, `Reminder`, `ReminderToggle`, `ThemeMode`, `MaserBasis`, `AppDestination`). A new `AiError` must be handled in `canRetry`, `GmailImporter.run`'s `when`, UI messages, etc. — grep every `when` on the type.
- State not updated on every path: success path updates, error path leaves `Reading`/`thinking = true`/`Loading` forever (`ImportViewModel.start`, `ChatViewModel.send`, `CurrencyRepository.ensureRates` status).
- A retry that resends stale data, or loses the `locked`/`skipped` counts (`ImportViewModel.Retry`); a retry offered for a non-retryable error.
- Producer/consumer key mismatches: Intent extras in `DeepLink.toIntent` vs `toDeepLink`; `ReminderReceiver` action/extras vs `postReminder`; `PendingImport` status strings vs DAO queries; `entriesToJson` vs `entriesFromJson` field names; `ExtractionFields` vs schema vs parser; WorkManager tag/unique names (`GmailScheduler.NOW`/`DAILY`).
- One-shot events: prefill/destination consumed twice or never (`NavigationViewModel.consume…`); `MutableSharedFlow(extraBufferCapacity = 1)` dropping a second quick-add result; snackbar undo restoring the wrong entry (`deleteEntry` returns the stored original — the undo must use it, not the converted display entry).
- Converted vs original entries: UI shows entries converted to the display currency; **edits, deletes, tax-credit toggles and restores must act on the stored original** (`HistoryViewModel.original(entry)`), never write a converted amount/currency back.
- Duplicate submission: double-tap on Save/Log/Import saves twice; review sheet saving while a previous save is in flight; due card "Log" tapped twice (house pattern: disable after first tap).
- Filters and search: `nameKey` normalisation applied on one side only; case/whitespace/Hebrew final-letter differences; `contains` vs `startsWith` inconsistent with the documented behavior.
- Gmail importer bookkeeping: an email settled as `DONE` when it should be `RETRY`/left for later (locked PDF, network failure, quota), so it is never read again; or left un-settled so it's re-read and re-sent to Gemini every run.
- Default values that change meaning: `0` vs `null` for "unknown amount"; empty list vs `null` for "not loaded"; `Prefill.amount = 0.0` vs `null`.
- Copy-paste errors: income/donation branches swapped, `isDonation` passed where `isTaxOnly` was meant, wrong string resource for the branch.
- Dead or contradictory branches after a refactor; a parameter that's accepted but ignored.

## Evidence

State expected vs actual behavior with a concrete input (e.g. "share one PDF dated yesterday → `single` is null → review sheet, correct; but a quick-add note 'yesterday 200 to X' → …"). Critical if it corrupts or loses entries or silently drops imports; Warning otherwise; Nit for clarity-only.

## Avoid false positives

- Behavior documented in a KDoc as intentional (e.g. a single entry from another day goes to the review sheet, not the form; locked emails are left for a later run).
- Equivalent refactors.
- Money/percentage/currency/date arithmetic → leave to `maser-domain` (note it under Notes).
