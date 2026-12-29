# Category: Tests & testability

Category id: `tests`
Mission: changed logic stays covered and testable. This project leans on fast JVM unit tests of pure functions — keep it that way.

## App specifics

- `app/src/test` — JUnit 4, no Robolectric/Mockito. Test files mirror packages: `history/` (`HistoryCalculationsTest`, `PredictionsTest`, `SuggestionsTest`, `NameAnalyticsTest`, `OutlookTest` (forecast/pace), `EntryChecksAndForecastTest`, `DisplayHistoryTest`), `currency/ConversionTest`, `data/DownloadStartTest`, `gui/viewmodels/` (`ImportStateTest`, `ChatMessageTest`), `ai/`'s packages (`ExtractionTest`, `QuickAddTest`, `NameMatchingTest`, `LockedPdfTest`, `ChatToolsTest`, `DocumentImporterTest`, `NameAliasesTest`, `SharedContentTest`), `core/StreamsTest`, `document/SharedFilesTest`, `gmail/GmailTest`, `reminders/` (`ReminderRulesTest`, `ReminderSchedulerTest`), `preferences/IncomeRateTest`, and `ArchitectureTest` (which package may import which).
- Style: backtick test names describing behavior (`` `query searches recent mail for any keyword` ``); fixed `ZonedDateTime`/`LocalDate` inputs; small hand-written fakes implementing interfaces (`AiClient`, `GmailSource`, `PendingImportStore`, `PdfUnlocker`); `runBlocking` for suspend code; `org.json` available as a test dependency (Android's stub would throw).
- `app/src/androidTest` — `HistoryMigrationTest` and `FinanceMigrationTest` (`MigrationTestHelper`, schemas from `app/schemas`), `DeepLinkTest`, `FinanceStoreTest`, `ScanPagesTest`, `XlsxOnPhoneTest`, `PdfBoxUnlockerTest` (real PDFBox on device), `TimeZoneTest` (switches the device's time zone and puts it back). Not run by the review tooling (needs a device).
- Seams that exist for testing: `GmailSource`, `PendingImportStore`, `PdfUnlocker`, `AiClient`, `DocumentImporter(isEnabled)`, `GmailImporter(unlock, log)`, pure functions taking `now`/`today`/`zone`/`nowMillis`.

## Checklist

**Coverage of the change**
- New or changed pure logic (calculations, predictions, forecast, pace, tax credit, suggestions, name matching, quick-add parsing, extraction parsing, redaction, Gmail parsing/importer decisions, reminder rules, scheduler delay, rate download start) without a test that would fail if the change were reverted — Warning (Critical-adjacent for money math: say which number is unprotected).
- A bug fix without a regression test reproducing the bug.
- Edge cases the change introduces but tests don't touch: empty history, one entry, unconverted currency, tax-only donation, month-end/Dec 31/Jan 1, DST, Hebrew input, reversed PDF text, model JSON with missing/null fields, quota/busy errors mid-run.

**Testability**
- New logic that reads the clock (`ZonedDateTime.now()`, `LocalDate.now()`, `System.currentTimeMillis()`), `ZoneId.systemDefault()`, `Locale.getDefault()` or Android APIs (`Context`, `Log`, `Uri`, `Base64` from `android.util`) inside what should be a pure function — makes it untestable on the JVM. Pass values in; keep Android calls at the edges.
- New collaborators constructed inside a class with no seam (e.g. `GmailApi(token)` built inside the importer instead of passed as `GmailSource`).
- `android.util.Log` inside pure code (throws "Method … not mocked" in JVM tests) — house pattern is an injected `log: (String) -> Unit`.

**Test quality**
- Tests that can't fail (asserting on the fake's own output, no assertions, `assertTrue(true)`), assert too little (only "not empty"), or depend on the real clock/time zone/locale (flaky across machines and midnight).
- Tests changed to match new (possibly wrong) behavior without the change explaining why — check the expected values are still right, not just updated.
- Floating-point equality on money without a delta (`assertEquals(expected, actual, 0.001)`).
- Deleted or `@Ignore`d tests — never acceptable as a fix.
- Migration changes without a `HistoryMigrationTest` case when the migration transforms data.

## Evidence

Name the changed function, the behavior that's unprotected, and the concrete test to add (file, name, inputs, expected output). Warning by default; Critical when a test was weakened/removed to make a change pass, or money math changed with no test at all; Nit for style.

## Avoid false positives

- UI composables, workers and ViewModels other than `ImportViewModel` and `FinanceViewModel` aren't unit-tested in this project — don't demand tests for them; do demand that logic they contain is extracted when non-trivial.
- Thin wrappers over tested functions.
- androidTest coverage for code that genuinely needs a device.
