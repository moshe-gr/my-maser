# Finding schema, severity, envelope and scoping rules

Every category agent, the tooling agent and the verification agent use this shape.

## Per-finding fields

```yaml
id: "<category-id>-<n>"            # e.g. maser-domain-1
category: "<category-id>"          # see list below
severity: Critical | Warning | Nit
file: "<repo-relative path>"
lines: "<start>-<end>"             # or a single line; for new files, the file's lines
title: "<short imperative title>"
description: "<what is wrong and the user impact>"
evidence:
  - "<concrete code/behavior fact supporting the claim, with path:line>"
scenario: "<concrete trigger: user action / input / timing → wrong outcome>"
suggested_fix: "<concrete fix; a code snippet when possible; name the test to add>"
confidence: high | medium | low    # before verification
```

## Category ids

`crashes-anr` · `bugs-logic` · `maser-domain` · `lifecycle-state` · `compose-ui` · `concurrency` · `room` · `prefs-backup` · `ai-gemini` · `privacy-security` · `background-work` · `networking` · `localization-rtl` · `performance` · `wiring-leaks` · `resources-build` · `tests` · `android-lint` · `unit-tests`

## Severity guide (My Maser)

| Severity | Use when |
|---|---|
| **Critical** | Wrong maser balance/totals/tax figures shown or saved; entries lost, duplicated or corrupted; a Room/DataStore change that loses data or fails to open on upgrade; personal data sent off the phone without opt-in or unredacted; secrets/mail content/document text in logs; crash or ANR on a normal path; a unit test that now fails |
| **Warning** | Likely bug on a less common path; lifecycle/state loss (rotation, process death, back); missing error handling or retry; wrong thread; missing Hebrew string; untestable clock-reading logic; changed pure logic without a test |
| **Nit** | Maintainability, clarity, convention drift, micro-performance with low user impact |

Money and privacy outrank crashes: a silent wrong number is worse than a visible crash.

## Response envelope

```markdown
## Category: <category-id>
## Findings
<findings in the schema above, or "No findings.">
## Notes
<optional: files skipped and why, assumptions, things you could not verify>
```

Do not edit files. Do not run builds or Gradle (only the tooling and verification agents do). Stay inside your category; if you notice something important in another category, add one line under Notes naming that category — don't file it.

## Scoping rule — diff mode

Review the change, not the codebase. Report only on code this change adds or modifies.
- A pre-existing problem in untouched code is out of scope — even in the same file, even when severe.
- The one exception: a pre-existing issue that this change makes newly reachable, newly concurrent, or materially worse. Say which change triggers it.
- Untracked/new files have no diff — the whole file is in scope.
- Deleted files: check the rest of the code for dangling references (strings, keys, routes, DAO methods, tests).
- Read as much surrounding context as you need (callers, callees, the ViewModel, the DAO, the strings), but anchor every finding to a changed line.
- A file whose only change is a rename, import reorder or formatting has no findings.

## Scoping rule — full-audit mode

Every listed file is in scope; there is no diff. Report real defects and meaningful risks anywhere in them. Because volume is higher, raise the bar: no Nits for style the compiler or Lint enforces, and at most 5 Nits per category. Prefer findings with a concrete scenario.

## Avoiding false positives (all categories)

- Check the house conventions in `project-context.md` before flagging a pattern — many look odd but are deliberate (e.g. `runChange` with `NonCancellable`, `Float` percentages next to `Double` amounts, `null` = not loaded, `[a, b]` destructuring, no destructive migration fallback).
- Find the guard before claiming its absence: search for null checks, early returns, `takeIf`, `coerce*`, `try/catch`, `withContext(Dispatchers.IO)`, `distinctUntilChanged`.
- Test code under `src/test`/`src/androidTest` and `@Preview` sample data are not production paths (except for the `tests` category).
- No finding without a concrete scenario you could describe to the author.
