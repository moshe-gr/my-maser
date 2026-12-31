# Category: Privacy & security

Category id: `privacy-security`
Mission: make sure the user's financial and personal data only leaves the phone when they opted in, only in the minimal redacted form, and never ends up in logs, backups, notifications or other apps where it shouldn't.

## What may leave the phone (the privacy contract)

| Destination | Allowed | Gate |
|---|---|---|
| frankfurter.dev | currency codes and date ranges only | always |
| Gemini (Firebase AI) | shared/scanned/picked documents and quick-add notes the user sends; **redacted text** of shared text, matching Gmail messages and every PDF that has text (scans and photos as files); chat questions and requests, and the forms of earlier ones; for questions that don't fit the form, chat tool results from `ChatTools` (totals and the entries a question is about, at most `MAX_ROWS` entries or `MAX_GROUPS` totals in a list); files the user attaches to a chat question | `AI_ENABLED` on (and Gmail connected for email) |
| Gemini, from Finances | pictures of a statement's, loan paper's or payslip's pages, with what the user covered painted over, and no metadata | `AI_ENABLED` on, and the user agrees in a dialog each time |
| Gmail API | read-only search/read with the user's token | user connected Gmail |
| The user's mailbox | what the user chose in "Ask Muse" (kinds, days, a name, whether the file), hashes of keys and the phone's public key; deletions by id. Muse and Meta see the questions | the user connected Muse, and taps Send each time |
| A backup file of Finances | everything in `finance.db`, encrypted with the user's password | the user picks the password and the place |
| Google backup | DB, DataStore, locale file, theme mirror (no Firebase/Google ids) | Android backup |

Never: anything from `finance.db` to Gemini, Google backup, notifications or logs; a recognized statement or loan paper without asking; a full account or card number stored; entries a chat question isn't about, unredacted locked-PDF text or files, unredacted email text, PDF passwords, tokens, email subjects stored, mail/document content or amounts-with-names in logs.

## Checklist

**Data egress**
- A new or changed path that sends data to Gemini without checking `AI_ENABLED` (via `DocumentImporter`'s `isEnabled`, `aiEnabledFlow().first()`), or that keeps sending after the user turns AI off mid-run (Gmail worker checks per email via the importer).
- Chat tools returning more than the question needs: uncapped lists, entries unrelated to the attached document (e.g. a whole year's for one receipt), exact timestamps or ids (except an entry's own `id` in its row, which `propose_changes` needs to edit or delete it) — `ChatData` holds all entries, only tool outputs may be sent.
- A saved name sent as it is, in an import, or in a chat without a file: everything in the chat that's sent goes through `NameCodes.hide`, including new fields in tool results.
- Results of a query sent to the planner with a follow-up question; only the form may be.
- Learned layouts or patterns keeping a document's words, or an amount, date or number. Patterns hold the question's words with names, years and limits taken out, except `wording`, which must never be sent; `NotePattern` holds a quick-add note without its amount. "Forget" (`LEARNED`) clears all of them.
- Locked PDFs: anything other than `redactPdfText(...)` output sent; redaction weakened (patterns removed, `MIN_PASSWORD_LENGTH_TO_REDACT` raised, `MAX_PDF_TEXT_CHARS` for imports or `MAX_CHAT_PDF_TEXT_CHARS` for the chat removed, garbled check skipped); new identifier formats not covered (Israeli ID 9 digits, bank `12-345-678901`, IBAN `IL…`, phone `05x-xxxxxxx`, email addresses).
- Gmail: scope widened beyond `gmail.readonly`; subjects/bodies persisted (`PendingImport.subject` must stay empty); search window/keywords sending unrelated mail; attachments other than PDFs sent.
- Finances: a page sent by any way but `StatementImporter.sendPages` with `ScanPage.covered`, sent again without asking (a retry, `startOver`), covers drawn onto the decoded bitmap itself (its gain map would be saved too), or placed differently from what the screen showed; a scan or photo written to storage, or left in the cache.
- New third-party endpoints, analytics, crash reporting or SDKs that receive user data.
- The privacy explanation strings (Settings AI/Gmail sections) no longer matching what is actually sent.

- Muse: a question holding anything the user didn't type or choose (an amount, a balance, an account number), sent without a tap; a tool of the Worker that returns what was submitted; an item opened before it's needed, kept open, or stored unsealed; a document used without `DocumentFormat.read`; a private or app key logged, backed up, or sent elsewhere than to the mailbox's own address; redirects followed.

**Logs**
- `Log.*`/`println`/exception messages containing: amounts with names, entry lists, document/email text, model replies, chat questions/answers, tokens (`Authorization` headers), PDF passwords, email addresses. House rule: ids, counts, sizes, timings, finish reasons only (`MyMaserAi`, `MyMaserGmail`, `MyMaserFinance`, `MyMaserMailbox`, `MyMaserInbox`).
- `IOException("Gmail answered $code: $reason")` style messages carrying response bodies that might include personal data — capped at `ERROR_BODY_CHARS`; don't widen.
- `toString()` of data classes holding sensitive fields being logged implicitly (string templates).

**Android surface**
- `mailbox/`: Muse's key refused on every `/app` route and the app's on `/mcp` and `/files`; no request logs (`observability` off); limits checked before anything is parsed; the notification of what waits says only how much.
- `MainActivity` is exported (launcher + share target): shared intents are untrusted — size limits (`MAX_FILE_BYTES`, `readAtMost`), MIME checks, `SecurityException` on URIs, no `file://` paths trusted, text length caps.
- Deep-link extras (`DeepLink.toDeepLink`) only read from the app's own `PendingIntent`s — but `MainActivity` is exported, so another app can send those extras: they must only **prefill** a form the user confirms, never save or delete.
- `PendingIntent`s must be `FLAG_IMMUTABLE` with explicit intents (component set); unique request codes so extras don't collide.
- New components with `exported="true"`, new intent filters, `ContentProvider`s, `FileProvider` paths that expose files.
- Notifications showing amounts/names on the lock screen — consider `VISIBILITY_PRIVATE` for new sensitive notifications.
- Cleartext HTTP (`http://`), `usesCleartextTraffic`, custom `TrustManager`/`HostnameVerifier`.
- Secrets/API keys committed in source or resources (Firebase config lives in the ignored `google-services.json`).
- Clipboard writes of sensitive data; screenshots of sensitive screens (`FLAG_SECURE` is on while Finances is shown, through the one `SecureWindow` in `MainScreen`; elsewhere only flag a new screen that shows secrets like the PDF password).

**Storage**
- Secrets stored unencrypted (passwords, tokens) — the Gmail token must never be stored; only the Keystore-encrypted PDF password may be.
- Backup rules newly including device-bound or identifying data (cross-check `prefs-backup`).

## Evidence

Name the data, the sink (Gemini request, log line, notification, backup, other app) and the path. Critical for personal data leaving the phone without opt-in or unredacted, secrets in logs/storage, or an exported entry point that can change records; Warning for weaker-than-house redaction/logging, exported-surface hygiene; Nit for wording of privacy text.

## Avoid false positives

- Data sent to Gemini **after** opt-in, through the existing redaction paths, is the feature.
- `MyMaserAi`/`MyMaserGmail` logs with ids/counts/timings.
- Notifications showing the user's own balance (existing behavior) — unless a change makes them more revealing.
- `lint.xml`'s suppressed `TrustAllX509TrustManager` is in bouncycastle (pulled by PDFBox), not app code.
