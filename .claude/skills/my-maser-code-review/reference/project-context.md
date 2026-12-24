# My Maser — project context for reviewers

Read this before reviewing. It tells you what "correct" means in this codebase. A finding that contradicts a convention below is usually a false positive; code that breaks one is usually a real finding.

## What the app does

A personal **ma'aser** (Jewish tithe) tracker, in English and Hebrew.
- **Income** adds `amount × maserPercentage%` to the maser balance (default 10%; **chomesh** = 20%; any 1–100%). The percentage in force is **stored on each entry** (`History.maserPercentage`) so later setting changes never rewrite history.
- **Donations** subtract their amount. A **tax-only** donation (`isTaxOnly`) is kept for tax receipts but does **not** reduce the balance. `taxCredit` marks a donation that counts for the Israeli **section 46** tax credit, and `receipt` is its receipt number.
- Any entry can hold a `note` and a `followUp` mark ("To take care of"), shown on Home and as a History filter until the user clears it; neither affects any total.
- **Multi-currency**: each entry keeps its own ISO 4217 `currency`; everything is shown in the user's display currency using ECB rates (frankfurter.dev) for the entry's **day** (`RateTable` floor lookup). Entries without a rate yet are counted in `unconverted` and **left out of totals**, never silently treated as 0 or as the display currency.
- A one-off **balance adjustment** carries over the pre-multi-currency running total.
- **Predictions / forecast / pace**: recurring income/donations are detected, due cards and reminders are shown, and the year-end balance is projected.
- **AI (opt-in)**: documents shared into the app, scanned (ML Kit) or picked, and a daily **Gmail** check (read-only scope) are read by **Gemini** (Firebase AI) into entries the user reviews before saving. Locked payslip PDFs are opened **on the phone** with a Keystore-encrypted password. Emails, shared text and PDFs that have text are sent only as **redacted text**; photos and scans go as files. The questions the chat suggests, and simple quick-add notes with a day, are answered on the phone. In the **chat**, Gemini turns most questions into a form (`RecordQuery`) that the phone fills in and shows as a table, so only the question is sent; a question like an earlier one isn't sent at all. Questions that don't fit the form, and those about a file, are answered by Gemini calling on-device tools that return totals, comparisons and **only the entries a question is about**, in capped lists. When the user asks, it also **proposes** adding, editing or deleting entries (`propose_changes` → `ChatProposal`), which are saved only from `ChangeReviewSheet`, with undo. A plain request ("add 180 to…", "remind me on Sunday") comes back as a form too (`RecordAction`), and the phone finds the entries and prepares the same review. Answers have buttons for the next step (`actionsFor`), and Home shows up to two next-step cards (`nextSteps`); both only open a form, a review or History.
- **Finances**: a locked tab for bank and card statements (Excel, CSV, PDF), read **on the phone** into accounts and transactions, in an encrypted database of their own. Nothing in it is sent to Gemini, or reachable from the chat, Gmail or reminders. It shows no In/Out totals yet: a card's bill and its purchases would be counted twice.
- **Reminders**: daily WorkManager job → notifications with deep links into a prefilled form. Entries marked to take care of are brought up once a month, in its first week. An entry can also have its own day (`remindOn`), when it's brought up once.

Money is the product. A wrong balance, a lost entry, or personal data leaving the phone is the worst outcome.

## Stack

Single module `:app`, package `com.example.mymaser`, no build flavors (variants: `debug`, `release` — release is R8-minified with resource shrinking).
- Kotlin 2.5 via AGP 9.5 built-in Kotlin, JDK 17, KSP. `minSdk 30`, `targetSdk`/`compileSdk 37`.
- Jetpack Compose + Material 3, Navigation Compose, `lifecycle-viewmodel-compose`, AppCompat (for per-app locales and night mode), SplashScreen.
- Room 2.8 (`HistoryDb`, version 10, `AutoMigration`s, schemas exported to `app/schemas/`), and `FinanceDb` (version 1) opened through SQLCipher.
- DataStore Preferences (`Context.dataStore`, file `my_maser_prefs`), one SharedPreferences file (`theme_mirror`) for synchronous start-up reads.
- WorkManager (`GmailImportWorker`, `ReminderWorker`), notifications, one `BroadcastReceiver`.
- Firebase AI (Gemini, `GenerativeBackend.googleAI()`), Firebase App Check (debug provider in `src/debug`, Play Integrity in `src/release`). The app must build and run **without** `google-services.json` (AI then reports `AiError.NotConfigured`).
- Play Services Identity `AuthorizationClient` for the Gmail token; Gmail REST and frankfurter.dev over plain `HttpURLConnection`.
- PDFBox-Android (locked PDFs), ML Kit document scanner, `org.json` (parsing), `kotlinx.serialization.json` (`JsonElement` only, for function-call args — no `@Serializable` classes).
- **Not used** (don't recommend them as fixes): Hilt/Koin/Dagger or any DI framework, Retrofit/OkHttp, RxJava, EventBus, LiveData, Fragments, XML layouts, EncryptedSharedPreferences. SQLCipher is for `FinanceDb` only.

## Architecture map (`app/src/main/java/com/example/mymaser/`)

| Package | Holds |
|---|---|
| root | `MainActivity` (singleTop; share target; deep links via `onNewIntent`), `MaserApplication`, `AppDataStore.kt` |
| `history/` | `History` entity, `HistoryDb`/`HistoryDao`/`HistoryRepository`, `HistoryViewModel`, `TaxCreditViewModel`, and **pure** domain logic: `HistoryCalculations`, `Predictions`, `Forecast`, `Pace`, `Suggestions`, `NameAnalytics`, `Overview`, `TaxCredit`, `EntryChecks`, `Prefill`, `NextSteps` (Home's suggestions), `MultiCurrencyMigration` |
| `currency/` | `ExchangeRate` entity/DAO, `CurrencyRepository` (singleton, download + cache, `Mutex`), `Conversion` (`RateTable`, `toDisplay`, `maserBalance`, `parseRates`), `SupportedCurrency` |
| `ai/` | `AiClient`/`GeminiAiClient` (singleton), `geminiCall`/`geminiWithFallback`, `Extraction` (schema, prompt, JSON parse), `DocumentImporter` (checks AI opt-in), `SharedContent` (reads shares/picks, `MAX_FILE_BYTES` budget), `LockedPdf` (PDFBox), `Redaction` (what's removed from PDF and message text, `mayHoldAmount`), `KnownDocuments` + `PdfLayout` (documents read without Gemini, by where their text is printed), `QuickAdd` + `NoteDay` (offline parser), `NotePatterns` (remembered wording), `LearnedLayouts` (documents read without Gemini after two confirmed ones), `LocalAnswers` (suggested questions, answered without Gemini), `RecordQuestions` → `QuestionPatterns` (remembered questions), `QueryPlanner` (Gemini fills in the form), `RecordQuery` (the form and its strict parser), `QueryAnswers` (`runQuery`), `RecordAction` (a requested change and its strict parser) + `ActionPlans` (`prepareAction`), `AnswerActions` + `AppAction` (buttons under answers and on cards), `EntryFilter` (shared by queries and `ChatTools`), `NameCodes` (codes sent in place of saved names), `NameSound` (one name in two alphabets), `NameMatching`, `ChatTools` + `GeminiChat` + `ChatViewModel`, `ChatChanges` (proposed changes, checked again with `reviewChanges` whenever a review opens), `ImportViewModel` |
| `gmail/` | `GmailAuth` (silent token, clear token), `GmailApi` (REST), `GmailImporter` (pure-ish, testable via `GmailSource`/`PendingImportStore` fakes), `GmailImportWorker` + `GmailScheduler`, `PendingImport` entity/DAO |
| `reminders/` | `ReminderRules` (pure), `ReminderScheduler`, `ReminderWorker`, `Notifications`, `ReminderReceiver`, `DeepLink` |
| `settings/` | `SettingsKeys`, `AppPreferences` (typed reads/flows/writes), `PdfPasswords` (Keystore AES-GCM), `SettingsViewModel`, `SettingsActivity`, `settings/gui/**` |
| `finance/` | `data/` (`FinanceDb`, `FinanceKey`, `FinanceStore`: opening, backup, restore, delete), `statement/` (file → `StatementTable` → `parseStatement` → `mergeStatement`, and the guard `looksLikeStatement`), pure `domain/`, `FinanceLock`, `StatementImport`, `FinanceViewModel` |
| `gui/` | `finance/**` (gate, own navigation graph, overview, transactions, import, backup), `screens/**` (Main, Home, History, Chat, bars, `NavigationViewModel`), `components/**`, `theme/**` (`MaserMotion`, `maserColors`, `ScreenPreviews`), `CurrencyFormat.kt` |

Tests: `app/src/test` — plain JUnit 4 on the JVM (no Robolectric), fakes for `AiClient`, `GmailSource`, `PendingImportStore`, `PdfUnlocker`; `org.json` added as a test dependency. `app/src/androidTest` — `HistoryMigrationTest` (Room `MigrationTestHelper`), `PdfBoxUnlockerTest`.

## House conventions (reviewers enforce these)

**Structure & state**
- Domain logic lives in **pure top-level functions** that take `now: ZonedDateTime` / `today: LocalDate` / `zone: ZoneId` / `nowMillis` as parameters. Only ViewModels, workers and composables call `ZonedDateTime.now()` / `LocalDate.now()`. New logic that reads the clock internally is untestable and a finding.
- ViewModels are `AndroidViewModel(app)` (or plain `ViewModel`) created with `by viewModels()` / `viewModel()` — **no factories, no DI**. Repositories/clients are built inside the ViewModel or obtained from a `getInstance(context)` singleton.
- Singletons: `@Volatile private var instance` + `synchronized` double-checked `getInstance(context)`, storing **`context.applicationContext` only**.
- Exposed state is `StateFlow` via `stateIn(viewModelScope, SharingStarted.Eagerly | WhileShown (WhileSubscribed(5_000)), initial)`. **`null` means "not loaded yet"** and the UI must not show defaults/empty states for it (e.g. `totalMaser`, `history`, `SettingsState`).
- DB writes from a ViewModel go through `runChange { }` (`viewModelScope.launch { withContext(NonCancellable) { … } }`) so a started change always lands.
- One-shot navigation/prefill requests are `StateFlow<T?>` + `consume…()` in `NavigationViewModel`, or a `MutableSharedFlow(extraBufferCapacity = 1)`.
- Results across layers are sealed types (`AiResult`/`AiError`, `ImportState`, `PdfOpen`, `GmailRun`), not thrown exceptions. Catch **specific** exceptions; **always rethrow `CancellationException`** (never swallow it in a broad `catch (e: Exception)`).

**Persistence**
- Room: every entity change bumps `HistoryDb.version` and adds an `AutoMigration` (with an `AutoMigrationSpec` for deletes/renames/data fixes); new non-null columns need `@ColumnInfo(defaultValue = …)`; the new `app/schemas/.../<version>.json` must be committed; data-changing migrations get a `HistoryMigrationTest` case. **Never** `fallbackToDestructiveMigration` ("failing to open can be fixed by an update, wiped records can't").
- DataStore keys live in `SettingsKeys`. **Their string names are persisted: never rename, reuse or change a key's type.** Reads go through `Preferences.x()` + `Context.xFlow()` with `.distinctUntilChanged()`; multi-key writes happen in **one** `dataStore.edit {}`.
- `backup_rules.xml` (Android 11) and `data_extraction_rules.xml` (12+) must stay in step; they include the DB, the DataStore file, the locale file and `theme_mirror.xml`, and deliberately exclude Firebase/Google identifiers. Any new persisted file must be consciously included or excluded in **both**.
- **Finance data is kept apart**: `finance.db` and its key live in `noBackupFilesDir`, so they're in no backup rule on purpose. `FinanceStore` never deletes data because it can't be read; it says so (`FinanceAccess.Unreadable`) and the user restores or starts over. The Keystore key isn't tied to the screen lock, as Android destroys such keys when the lock is removed: `FinanceLock` guards the screens, encryption guards the files.
- Finance money is whole minor units (`Long`), not `Float`. Only an account's last 4 digits are kept, also inside descriptions and references (`withoutOwners`), and never the statement file. `FinanceSnapshot` must hold every table (`FinanceRulesTest`), or a backup would leave one out.
- The PDF password is AES-GCM encrypted with an AndroidKeyStore key; a key lost after restore removes the stored value.

**AI & privacy**
- `ai/`, `gmail/`, `reminders/`, `history/` and `settings/` may not import anything from `finance/` but `looksLikeStatement` (`FinanceRulesTest`). `unlockPdfs` holds back a PDF that looks like a statement, going by all of its pages: a share offers Finances, the chat asks (also about a PDF over `MAX_READ_PAGES`, which it can't check whole), and Gmail sends nothing of that email, nor of one with a PDF too big, or with no text in its first 200 pages and more after them. A known document in the file (`knownPages`) clears only its own pages. A photo of a statement can't be recognized, and the texts say so.
- Nothing is sent to Gemini unless `AI_ENABLED` is on — `DocumentImporter.read` checks it, the chat checks it, the Gmail worker and scheduler check it.
- A chat question without a file goes through `RecordQuestions` first: a remembered pattern, else one request to `GeminiQueryPlanner` with the question and up to `EARLIER_QUESTIONS` earlier ones and their forms, **never results or amounts from the records**. `parseQueryPlan` rejects any unknown value instead of guessing. Only a question that doesn't fit the form goes on to `GeminiChat`, without asking, as the user chose.
- `QuestionPatterns` match exactly, with no fuzzy matching: a near miss would answer another question. "Not what I meant" stores a pattern with no query, so it isn't learned again. Each keeps a count and the user's last wording, names included, for `mostAsked`; that wording never leaves the phone except in its backup.
- `RecordAction` requests aren't remembered. "Add my usual" offers only what's due by now or within `EARLY_LOG_DAYS`, as an entry logged earlier would be expected again. A value the parser doesn't know, or one the phone can't use, means it doesn't fit. When one entry was meant and several match, the review opens with nothing ticked (`chooseFrom`), and lets a receipt number go on only one of them.
- `NotePatterns`: exact match but for the amount, learned only when the user saves the form with the note's own amount and currency, and never from a note with two numbers or an unclear day. The match still opens the form.
- `NameCodes`: names the user saved are sent as `N1`, `N2`… in the question, tool results, notes and earlier answers, and put back on the phone. Not when a file is in the conversation, as Gemini has to match its names. A name renamed or deleted since stays hidden for the conversation, so `know` comes before anything is kept in it, also when nothing is sent. Gemini's own thoughts and function calls are sent back unaltered, or it rejects the request; a question whose calls hold a saved name is left out of what's sent next (`hidingNames`).
- `LearnedLayouts`: learned only from a PDF with one entry that the user confirmed unchanged, trusted after a second, different document agrees, and stored as hashes with none of the document's words or values. All places a value was found must agree, else Gemini reads the document. A correction, or "Read with Gemini instead", drops the layout, and so does turning off a tax credit it gave. Not used for a donation with an amount below zero on the page, or a page of over 2,000 cells.
- Outside the form, the chat sends **what `ChatTools` returns** (totals, and the entries a question asks about or a document comparison turns up, at most `MAX_ROWS` entries or `MAX_GROUPS` totals by name, month or year in a list; a group of one entry shows its name, amount and date) and the files the user attached to a question (locked PDFs as redacted text), never all the entries unasked.
- Locked PDFs: only text from `redactPdfText` (password, card and other long numbers, also spaced and in a Hebrew line's reversed group order, bank details, street addresses, addresses under their label, links, ID/address lines removed) is sent, cut at a whole line with a note: `MAX_PDF_TEXT_CHARS` (20,000) for imports and Gmail, `MAX_CHAT_PDF_TEXT_CHARS` (200,000) for all the locked PDFs in a chat together, the oldest dropped first; garbled text is never sent.
- Documents with a known layout (EasyCount donation receipts, Hilan payslips, the Tax Authority's donation report) are read by `readKnownDocument` and not sent. A reader must check what it read against the document's own totals and return null on any doubt, so Gemini reads it instead. A message that came with documents is dropped only when all of them were read and it states no amount at all (`statesNoAmount`), even one of theirs, as another donation may be as much. Otherwise both are sent. Current limits: an amount only in words, with no digits or currency, isn't noticed, so such a message can be dropped; and a locked PDF with no text (`PdfOpen.NoText`) can't be sent, so it's counted as skipped and the message goes without it. A file with several payslips goes to Gemini. The chat gets the report as `TaxReport.asText()`.
- Imports and Gmail go through `LockedPdfOpener.openRedacted`: message text by `redactMessage`, PDFs that aren't locked by `redactPdfText` (up to `MAX_OPEN_PDF_TEXT_CHARS`, 200,000). Only a PDF with almost no text, and no amount in it, is taken for a scan and sent as a file. At most 200 pages are read. A receipt's own number is kept, and so are amounts: losing one silently loses a donation. The chat still sends other PDFs that aren't locked as files.
- Imports send only the document: `resolveName` finds the user's name on the phone, by `sameSound` across alphabets when it's certain, else the review asks ("Is this X?"). `ExtractedEntry.knownName` is only for emails read by older versions. A quick-add note is sent as typed, without the user's names; `formPrefill` finds the name for the form the same way. When Gemini fails, the review still shows what the phone read, or what was shown before "Read with Gemini instead", and says why (`afterFailure`). An email in which `mayHoldAmount` finds nothing is settled without being sent.
- Gmail: read-only scope; email subjects are not stored; logs carry ids, counts and timings — **never** mail content, document text, names with amounts, tokens or passwords. Log tags: `MyMaserAi`, `MyMaserGmail`.
- Model output is untrusted JSON: parse defensively (`org.json` `opt*`, nulls = missing), clamp future dates, never save without the user's review.
- Gemini models: `DOCUMENT_MODELS = [flash, flash-lite]`, chat leads with flash-lite; fall back on `Busy`/`QuotaExceeded` only. Gmail runs cap AI reads per run (`MAX_READ_PER_RUN`) to stay inside the free quota.

**UI**
- Compose only. `collectAsStateWithLifecycle()` for flows; `rememberSaveable` (with a `Saver`/`listSaver` for holders like `AmountInput`) for anything the user typed or chose; `remember(keys)` for derived computation.
- Animations from `MaserMotion`; semantic colors from `MaterialTheme.maserColors`; money via `formatCurrency`/`formatSignedCurrency` + `LocalDisplayCurrency` (BidiFormatter-wrapped, `−` U+2212 for negatives); percentages via `formatPercent`/`formatPercentage`.
- New screens/components get `@ScreenPreviews` (Light, Dark, Hebrew, 2× font) wrapped in `MaserPreview`.
- Strings in callbacks come from `LocalResources.current` (or are read with `stringResource` during composition), not a captured `Context`.

**Strings & locales**
- Two locales: `values/` (English, default) and `values-iw-rIL/` (Hebrew; `locales_config.xml` declares `he-IL`). Every user-facing string exists in **both**; counts use `<plurals>`; format-only or brand strings are `translatable="false"` in `values/` only.
- Hebrew is RTL and PDF text may come out reversed; Hebrew-aware regexes include reversed label forms.

**Kotlin style**
- Kotlin 2.5 **positional destructuring uses brackets**: `val [a, b] = pair`, `.map { [k, v] -> … }`. Parenthesised `(a, b)` is name-based and Lint flags it on Pair/Triple/Map.Entry/lists.
- Magic numbers become named `const val` with a KDoc saying the unit/why (`TIMEOUT_MS`, `MAX_READ_PER_RUN`, `LEAD_DAYS`).
- Comments: short KDoc in plain English explaining *why*; no narration of what the code does.
- Dependencies go through `gradle/libs.versions.toml`.

**Commit style** (for suggested messages only): `<Area>: <plain-language user-visible outcome>, <outcome>` — e.g. `Gmail: retry emails the AI fails on once instead of dropping them`.
