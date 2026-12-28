# Category: Maser, money & dates (domain correctness)

Category id: `maser-domain`
Mission: make sure every number the user sees or saves is right — the maser balance, totals, percentages, tax credit, forecasts, predictions, conversions and the days things fall on. This is the core of the product: a wrong balance is Critical.

## Domain rules (from the code — verify against it, it is the source of truth)

- Income adds `amount × maserPercentage / 100`; donations subtract `amount`; tax-only donations add **0** to the balance. See `maserDelta(...)` / `History.maserDelta` in `history/HistoryCalculations.kt`.
- `maserPercentage` is stored per entry at save time (`NewEntry.toHistory(percentage)`); edits of an **income** may change it (`EntryEdit.rate`), donations keep theirs. Changing the setting must never rewrite old entries.
- Chomesh = 20% (`CHOMESH_PERCENTAGE`); valid range 1–100 (`isValidMaserPercentage`); `incomeRateOptions`.
- `MaserBasis` Net/Gross chooses which payslip figure an AI-read income uses.
- `isMaserDonation` = donation && !taxOnly → counts toward "donated" and pace; `isTaxCreditDonation` = donation && taxCredit (tax-only donations can still be tax-credit).
- Balance = Σ `maserDelta` of **countable** entries (already in the display currency) + the converted `BalanceAdjustment`. `null` until loaded / migrated.
- Conversion: `RateTable.convert(amount, from, to, epochDay)` with rates per EUR, **floor** lookup (latest rate on or before the day); entries that can't convert stay in their currency, are counted in `unconverted`, and are **excluded** from totals via `countable(displayCurrency)`.
- Dates: `History.timeStamp` is epoch millis; the local day is `localDate(zone)`; AI-read documents are stamped at **noon** in the zone (`documentTimeStamp`) so they land on the right day in nearby zones; future document dates are clamped to today.
- Domain functions take `now`/`today`/`zone` parameters; the user's zone is typically `Asia/Jerusalem` (UTC+2/+3 with DST).

## Checklist

**Arithmetic**
- Amounts are `Double` from the form to the database. A `Float` anywhere on the way (`toFloat()`, `toFloatOrNull()`, a `Float` extra or saved value) loses agorot from about 131,000 up. What older versions kept as a `Float` is read through `withoutFloatNoise()`/`toExact()`.
- An amount from Gemini goes through `usableAmount()`, which drops the noise of its sums. Whether an entry is already logged, or of a usual amount, is told by `isSameAmount()`, as a large one from an older version may be a few agorot off; never use it where an amount is being changed.
- Equality/zero checks on money need a tolerance (`abs(x) < 0.005`/`0.01`), not `== 0.0`/`== 0f`; "all given" vs "given ahead" boundaries.
- Percentages: `/ 100` applied once (not twice, not missing); a `Float` percentage like 12.5 not truncated to `Int`.
- Sign conventions: positive balance = left to give; negative = given ahead. UI/notifications/chat tools must split signed values into plain amounts (see `RecordTools.balance`) — never "−₪500 left".
- Rounding only at display/tool boundaries (`round(…)` in `ai/chat/ToolResults.kt`), never before summing.
- Amount input parsing (`sanitizeAmountInput`, `formatAmountInput`): locale decimal separators, thousands separators, digit caps (overflow to `Infinity`), Hebrew input.

**Which entries count**
- Tax-only donations wrongly reducing the balance or counting toward "donated"/pace — or wrongly excluded from tax-credit totals.
- Unconverted (other-currency, no rate yet) entries summed as if they were in the display currency, or silently dropped from a list (they must still be **shown**, just not totalled).
- Using display (converted) entries where originals are needed (detecting recurrences per currency, editing, `lastTaxCredit`) or originals where converted ones are needed (totals in the display currency).
- The balance adjustment forgotten in a new balance computation, or added twice.

**Dates & periods**
- Month/year/week boundaries computed in UTC or with `System.currentTimeMillis()` instead of `now.zone`; `monthRange`/`yearRange` inclusive/exclusive ends; `isBefore`/`isAfter` vs `!isAfter` at the boundary day.
- Week start (Israel: Sunday) — check what the code assumes and stay consistent.
- Day-of-month predictions for 29/30/31 in short months; Dec→Jan year rollover; "next expected" across months; recurrences paid several times a month (each payment its own prediction, amount and skip — commit `accc7f4`).
- DST: adding hours instead of days; comparing `LocalDateTime` across a DST change.
- Tax year = calendar year in Israel; section 46 credit rules as encoded in `history/TaxCredit.kt`: `TAX_CREDIT_RATE` (35%), `TAX_CREDIT_INCOME_CAP` (30% of the year's income), `TAX_CLAIM_YEARS` (6), the per-year minimum in `MIN_DONATION_BY_YEAR` (a year missing from the map must not silently become 0 or crash). Flag constant changes without a source.
- Forecast to Dec 31: remaining months counted correctly on the last day of a month and in December; expected income/recurring donations included exactly once; dismissed predictions excluded.
- Exchange rates: the epoch day of an entry computed in the same zone used elsewhere; `LEAD_DAYS` so weekend/holiday entries get a rate; adjustments converted at their own day.

**Inputs from AI/quick add**
- Extracted gross vs net picked per `MaserBasis`; a missing net falling back sensibly; currency defaulted to the display currency only when the document has none; negative or zero amounts rejected.
- Quick-add parsing: several numbers in one note, "1,200" vs "1.200", "₪", "שקל", "$", Hebrew number words — wrong amount saved silently is Critical.

## Evidence

Work the numbers: give inputs (amounts, percentages, currencies, rates, timestamps + zone) and show expected vs actual output. A finding without a worked example is low confidence. Critical when a displayed or saved total, balance, tax figure or reminder amount is wrong on a normal path; Warning for edge cases (DST night, Feb 29, a currency with no rate); Nit for clarity.

## Avoid false positives

- Percentages stay `Float`, and are counted with through `toExact()`. The balance counts up on Home in `Float`s, and ends at the exact amount.
- Entries left out of totals while unconverted is intended and surfaced via `unconvertedCount`/`RatesNotice`.
- Rounding inside the chat tools' outputs is intended.
- Test fixtures in `src/test` with fixed `ZonedDateTime` are fine.
