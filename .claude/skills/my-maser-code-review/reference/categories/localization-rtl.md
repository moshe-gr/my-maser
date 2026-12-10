# Category: Localization, Hebrew & RTL

Category id: `localization-rtl`
Mission: every user-facing string exists in English and Hebrew with matching placeholders and plurals, numbers/money/dates format correctly for the locale, and layouts and text handling work right-to-left.

## App specifics

- Locales: `values/strings.xml` (English, default) and `values-iw-rIL/strings.xml` (Hebrew). `locales_config.xml` declares `en` and `he-IL` (Android maps `iw` ↔ `he`; `UnusedTranslation` is suppressed in `lint.xml` for that). In-app language picker via AppCompat per-app locales.
- `translatable="false"` (in `values/` only) for format-only strings (`%1$s · %2$s`), language names (`English`, `עברית`) and debug-only text (`run_reminders_now`).
- Counts use `<plurals>` (`notify_email_title` via `getQuantityString(id, n, n)`); Hebrew needs at least `one` and `other` (and `two` where natural).
- `android:supportsRtl="true"`; money is wrapped with `BidiFormatter.unicodeWrap` in `formatCurrency`/`formatSignedCurrency`; negative sign is U+2212 `−`.
- Hebrew text processing: `ChatTools.framedQuestion` detects Hebrew (`'֐'..'׿'`) to choose the answer language; `LockedPdf` regexes include reversed Hebrew labels (`hebrewLabels`) because PDF text can come out reversed; `nameKey` normalises names; default Gmail keywords mix Hebrew and English.

## Checklist

**Strings**
- Hard-coded user-facing text in Kotlin: `Text("…")`, `contentDescription = "…"`, snackbar/toast/notification text, `label = { Text("…") }`, error messages shown to the user, chat/system strings shown in UI. (`@Preview` sample data, log messages and model prompts are exempt.)
- A new/changed key in `values/strings.xml` missing from `values-iw-rIL/strings.xml` (or vice versa); a key renamed in one file only; a deleted key still present in the other (stale).
- Placeholder mismatch between locales (`%s` vs `%1$s`, count/order/type `%d` vs `%s`), or a placeholder string used with the wrong number of args in code.
- Quantities built with `if (n == 1)` or a non-plural string instead of `<plurals>`; `pluralStringResource`/`getQuantityString` called without passing the count twice when the string formats it.
- Sentences assembled by concatenating translated fragments (breaks Hebrew word order and RTL) — use one string with placeholders.
- `translatable="false"` on something that does need translating, or a non-translatable string duplicated into `values-iw-rIL`.
- Hebrew text quality: obvious machine-translation errors, wrong gender/number agreement, inconsistent terms vs existing strings (מעשר/חומש, הכנסה, תרומה, זיכוי מס) — Nit unless meaning is wrong.
- XML escaping: unescaped `'` or `"`, `&` without `&amp;`, `%` that isn't a placeholder without `%%` (crash in `getString(id, args)`).

**Formatting**
- Numbers/money formatted with `toString()`, `String.format("%.2f")` (locale-dependent decimal separator), or `"₪$x"` instead of `formatCurrency`/`formatPercent`/`NumberFormat` with `Locale.getDefault()`.
- Dates formatted with fixed patterns (`"dd/MM/yyyy"`) instead of `DateTimeFormatter.ofLocalizedDate(...)`/`ofPattern` with locale; month/day names not localized.
- Parsing user input with a locale-unaware parser (cross-check `maser-domain`'s amount input).
- ASCII hyphen-minus for negative amounts instead of `−`, or bidi-unsafe concatenation of a currency symbol with a number in a Hebrew sentence (`unicodeWrap` missing).

**RTL layout & text**
- `Arrangement.Left/Right`, `Alignment.Left/Right`, `TextAlign.Left/Right`, `absolutePadding`, `Modifier.offset(x = …)` used where direction should follow the locale.
- Directional icons (arrows, chevrons, send) not using `Icons.AutoMirrored.*`.
- Charts/progress bars drawn left-to-right in Canvas without considering `LocalLayoutDirection`.
- Text processing assuming LTR or ASCII: regexes with `\w`/`[a-zA-Z]` where Hebrew must match (`\p{L}`), case-insensitive matching that doesn't matter for Hebrew but breaks for final letters (ך ם ן ף ץ), string reversal, `substring` splitting surrogate pairs or combining marks (niqqud).

## Evidence

Quote the literal or key, list which locale file lacks it, and show the placeholder mismatch or the RTL layout result. Warning by default; Critical only if it crashes (`%` misuse, missing format arg) or shows an empty/wrong-meaning primary action in one language; Nit for wording.

## Avoid false positives

- `@Preview` literals, log tags/messages, model prompts and tool descriptions (sent to Gemini in English by design).
- Strings that are `translatable="false"` on purpose (listed above).
- Brand/product names (Gmail, Gemini) left untranslated.
