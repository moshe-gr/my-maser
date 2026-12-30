# Category: Networking & auth tokens

Category id: `networking`
Mission: make the app's HTTP calls and Gmail token handling correct and resilient — offline, slow, rate-limited, expired.

## App specifics

- No Retrofit/OkHttp. Plain `HttpURLConnection` in `data/CurrencyRepository.fetchRange` (frankfurter.dev, `Accept: application/json`) and `gmail/GmailApi.get` (Gmail REST v1, `Authorization: Bearer`), both inside `withContext(Dispatchers.IO)`, `TIMEOUT_MS = 20_000` connect + read, `disconnect()` in `finally`, non-200 → `IOException` (Gmail 401 → `GmailUnauthorizedException`), error body capped at `ERROR_BODY_CHARS`.
- `mailbox/MailboxApi.call`: the user's own Worker, HTTPS only, no redirects followed, answers read up to a limit, a refusal → `MailboxRefusal` with only a code of the mailbox's own → `MailboxProblem`.
- Query values escaped with `Uri.encode`; message/attachment ids come from Gmail.
- Gmail tokens: `silentGmailToken` (Play Services `AuthorizationClient.authorize`) → token, `null` when the user must approve again (`hasResolution()`), or `IOException` for transient failures (`TRANSIENT_STATUS_CODES`). A rejected token is cleared (`clearGmailToken`) and retried up to `MAX_AUTH_RETRIES`, then the user is asked to reconnect. Tokens are never stored.
- Rates: `ensureRates` downloads once a day (`LAST_RATES_FETCH_DAY`) and back-fills history (`downloadStart`, `LEAD_DAYS`), status `Idle/Loading/Failed` with a Retry in the UI.
- Gemini goes through Firebase AI (network errors mapped to `AiError.Network`; see `ai-gemini`).

## Checklist

- Network or stream I/O outside `Dispatchers.IO`; missing connect **or** read timeout (default is infinite); `disconnect()`/stream `close()` missing on error paths; reading `inputStream` for non-2xx (throws) instead of `errorStream`.
- Status codes: treating every non-200 as fatal vs retryable (429/5xx should be retryable; 4xx other than 401/403/404 usually not); `responseCode` read twice; redirects (`HttpURLConnection` won't follow http→https).
- Response parsing assuming fields exist (cross-check `crashes-anr`); charset assumptions (Gmail bodies are base64url UTF-8; `decodeBase64Url` must use `URL_SAFE`, and Gmail may omit padding).
- URL building: unescaped user input (keywords, names) in query strings — must use `Uri.encode`; path segments from external data not validated.
- Large downloads read fully into memory without a size cap (`MAX_FILE_BYTES` for attachments; rate ranges for many years × currencies are small but check new endpoints).
- Paging: Gmail `nextPageToken` ignored where results are expected to exceed `maxResults` (currently deliberate: ids are cheap, the backlog drains over runs) — flag only new endpoints that need it.
- Token handling: a 401 that doesn't clear the cached token (retries reuse the bad token forever); `silentGmailToken` returning `null` treated as a network error (retry storm) or an `IOException` treated as "needs reconnect" (user nagged on a flaky connection); tokens logged or stored; token fetched once and used across a long run without handling expiry mid-run.
- Offline: work that hard-fails offline instead of degrading (rates missing → entries shown as unconverted with Retry, not a crash or a wrong total); repeated failing requests in a tight loop (no backoff — WorkManager retry provides it for workers).
- New hosts: HTTPS only; no cleartext; consider whether the request reveals user data (cross-check `privacy-security`).

## Evidence

Describe the network condition (offline, timeout, 429, 401, malformed body, slow 30 s response) and the resulting behavior. Critical for retry storms, a hang without timeout on a worker, a crash, or token leaks; Warning for wrong retry/permanent classification, missing caps; Nit otherwise.

## Avoid false positives

- No pagination for Gmail search (documented: the backlog drains over daily runs).
- `HttpURLConnection` instead of OkHttp is a deliberate choice.
- frankfurter.dev requests carry only currency codes and dates.
