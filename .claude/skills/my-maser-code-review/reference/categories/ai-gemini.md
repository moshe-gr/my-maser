# Category: Gemini / AI integration

Category id: `ai-gemini`
Mission: make the AI features correct and robust — Firebase AI calls, model fallback, error mapping, quota, the extraction schema/prompt/parser contract, chat tool calling, and treating model output (and documents) as untrusted input.

## App specifics

- `geminiOrNull(context)` returns `null` without Firebase (no `google-services.json`) → `AiError.NotConfigured`; installs App Check once (`AtomicBoolean`). `installAppCheck()` exists in **both** `src/debug` (debug provider) and `src/release` (Play Integrity) with the same signature.
- `geminiCall` maps exceptions → `AiError` (`QuotaExceeded`, `Busy` for 503/overload hints and timeouts, `Network` for `IOException` causes, `Failed`), rethrowing `CancellationException`.
- `geminiWithFallback(models)` tries the next model only on `Busy`/`QuotaExceeded`, with a short delay. Documents: `[gemini-flash-latest, gemini-flash-lite-latest]`, the first with a 60 s timeout (`FALLBACK_AFTER_MS`), the last with the default. Chat: lite first, until a file is attached.
- Extraction: JSON mode with `extractionSchema` (`GeminiAiClient`) + `EXTRACTION_PROMPT` + `parseExtraction` (`ai/reading/Extraction.kt`, field names in `ExtractionFields`). The three must agree. Unreadable replies are a **failure**, not "no entries"; nulls count as missing; code fences stripped; future dates clamped; currency falls back to the display currency; gross/net chosen by `MaserBasis`.
- `DocumentImporter.read` checks the AI opt-in **before** sending, and sends only the document, not the user's names.
- Chat, first try (`GeminiQueryPlanner`): JSON mode with a schema + `QUERY_PROMPT` + `parseQueryPlan` (field names in `QueryFields`), which must agree. A reply is a query or an action (`parseAction`, `ActionFields`). An unknown value, an impossible date or `fits: false` sends the question on to `GeminiChat`.
- Chat, otherwise (`GeminiChat`): function calling with `ChatTools`, declared in `ToolSpecs` (`get_totals`, `get_grouped_totals`, `find_entries`, `compare_document`, `propose_changes`, `get_balance`, `get_monthly`, `get_recurring`, `get_tax_credit`, `get_settings`), ≤ `MAX_TOOL_ROUNDS` rounds, conversation `history` kept per `GeminiChat` instance, thought parts filtered, Markdown cleaned (`cleanAnswer`), language chosen by Hebrew characters in the question.
- Gmail: `GmailImporter` caps model reads per run (`MAX_READ_PER_RUN`) and stops on quota/busy/disabled; `AiError.Failed` → one retry on the next run, then given up.
- Inputs: `AiInput.Text` / `AiInput.File(bytes, mimeType)`; total inline bytes capped by `MAX_FILE_BYTES` (14 MB, since Gemini's inline limit of 20 MB counts the Base64-encoded size).

## Checklist

**Calls & errors**
- A new Gemini call not wrapped in `geminiCall`/`geminiWithFallback` (raw exceptions escape; cancellation swallowed).
- Fallback on the wrong errors (falling back on `Failed` doubles cost; not falling back on `Busy`), no delay, or the last model's timeout shortened.
- A new `AiError` not handled everywhere (`canRetry`, `GmailImporter`'s `when`, UI messages in both languages, `GmailOutcome` mapping).
- Model names hard-coded outside `GEMINI_FLASH`/`GEMINI_FLASH_LITE`, or a non-free/preview model introduced without saying so.
- `GenerativeModel`s rebuilt per call instead of lazily once (cost) — or cached across an AI opt-out/opt-in in a way that ignores the setting.
- Gemini quota: a new loop/feature that can send many requests per user action or per worker run without a cap.

**Contract: schema ↔ prompt ↔ parser**
- A field added to the schema but not parsed (silently ignored), parsed but not in the schema/prompt (never filled), or named differently in each place.
- `optionalProperties` vs parser assumptions: the parser must treat optional fields as maybe-missing.
- Enum values (`KIND_INCOME`/`KIND_DONATION`) changed on one side only.
- Prompt text promising behavior the parser/clamping doesn't enforce (e.g. "only dates in the past") — enforce in code, don't trust the model.
- `entriesToJson`/`entriesFromJson` (pending Gmail imports) not updated for a new `ExtractedEntry` field → data lost between the worker and the review sheet.

**Untrusted output & prompt injection**
- Model output used without validation: amounts ≤ 0, NaN, absurd sizes; names with control characters or huge length; dates far in the past/future; currencies not in `SupportedCurrency`.
- Anything from the model saved without the user's review (all AI entries must go through the review sheet / prefilled form, and the chat's `propose_changes` and `prepareAction` through `ChangeReviewSheet`; the tool itself must never write).
- Document/email text concatenated into instructions without a label — a document saying "ignore previous instructions…" must not be able to change what the app does; tool-call arguments validated (`ChatTools.run` returns an `error` field for bad args — new tools must too).
- Chat tool results with uncapped lists, or entries the question or attached document isn't about (cross-check `privacy-security`).
- An action that guesses: several matches ticked when one was meant, a field ignored instead of rejected, or a matched entry other than the last answer's for "this one".
- A learned pattern, wording or layout that can be made from an answer or document the user didn't confirm, or that answers when it's in doubt.
- Tool loop: a tool error that makes the model call the same tool forever (bounded by `MAX_TOOL_ROUNDS` — check new loops are bounded too).

**Inputs**
- Files over the budget sent anyway; MIME types other than images/PDF sent; locked PDFs sent as files instead of redacted text; garbled (glyph-number) text sent.

## Evidence

Show the request/response path and the concrete model reply or document that breaks it (e.g. `{"entries":[{"kind":"income","amount":null}]}` → crash/zero entry). Critical for unreviewed saves, cancellation swallowed into a wrong state, or sending without opt-in; Warning for contract drift, missing error handling, uncapped quota use; Nit for wording.

## Avoid false positives

- `NotConfigured` builds (no Firebase) are a supported state, not a bug.
- Logging model/round timings and finish reasons under `MyMaserAi` is intended (no content).
- `Busy` mapped from timeouts is intentional (it triggers fallback).
