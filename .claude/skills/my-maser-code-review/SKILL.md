---
name: my-maser-code-review
description: Multi-agent senior code review of the My Maser Android app (ma'aser tracker — Kotlin, Compose, Room, DataStore, WorkManager, Gemini/Firebase AI, Gmail import, en + Hebrew). Launches one specialist agent per relevant category plus Android Lint and unit tests, then a verification agent that proves or dismisses every finding and fixes the confirmed ones. Use when the user asks to review, code-review, audit or check My Maser changes, a branch, a commit range, a path, or the whole app ("full review"); supports report-only, quick, no-lint and no-tests modes.
---

# My Maser Code Review (Multi-Agent)

Orchestrate a senior-level review of My Maser changes: specialist agents per category, Android Lint + unit tests, then one verification agent that proves or dismisses each finding and applies fixes.

`SKILL_DIR` below means the directory holding this file (the base directory you were given when the skill loaded, normally `<repo>/.claude/skills/my-maser-code-review`). Agents read their instructions from files under `SKILL_DIR` — always pass **absolute** paths.

| File | Purpose |
|---|---|
| `reference/project-context.md` | What the app is, stack, architecture map, house conventions. **Every** agent reads it. |
| `reference/finding-schema.md` | Finding schema, severity guide, response envelope, scoping rules. **Every** agent reads it. |
| `reference/categories/<id>.md` | One specialist prompt per category. |
| `reference/tooling.md` | Tooling agent prompt (Lint + unit tests). |
| `reference/verification.md` | Verification + fix agent prompt. |
| `scripts/review_scope.sh` | Computes the review scope (changed files, base, line counts, exclusions). |
| `scripts/android_env.sh` | Finds a JDK and the Android SDK; `eval "$(bash …/android_env.sh)" && ./gradlew …` in one command. |
| `scripts/filter_lint.py` | Filters Lint XML to the files under review, in finding-schema form. |

## Options

Parse these from the user's request (words or flags):

| Option | Effect |
|---|---|
| *(default)* **Review + Fix** | Review → verify → full report → fix confirmed Critical/Warning (and trivial Nits) |
| `report only` / `no fixes` / `dry run` | Same, but no edits |
| `full` / `whole app` / `audit` | Scope = every source file, not a diff (uses the full-audit scoping rule) |
| `branch` / `--base <ref>` | Scope = everything since the merge-base with `<ref>` (default `origin/main`) |
| `--range A..B` / a commit sha | Scope = that commit range (a single sha means `sha^..sha`) |
| a path (`app/src/main/java/.../gmail`) | Narrow scope to that path |
| `quick` | One combined reviewer agent instead of one per category (cheaper, for small diffs) |
| `no lint` / `no tests` / `agents only` | Skip that part of tooling (`agents only` skips both) |

## Tooling authorization

Invoking this skill authorizes, without asking again: running `scripts/android_env.sh`, `./gradlew :app:lintDebug`, `./gradlew :app:testDebugUnitTest`, `./gradlew :app:compileDebugKotlin` (verification only, after fixes), and the scripts in `SKILL_DIR/scripts`. It does **not** authorize `assemble*`/`bundle*`, instrumented tests (`connected*`), installing SDKs/JDKs, committing, or pushing — ask for those separately.

## Progress checklist

```
Review progress:
- [ ] Phase 1  Scope: run review_scope.sh, build the change digest
- [ ] Phase 2  Pick categories (record skips with reasons)
- [ ] Phase 3  Launch tooling agent + category agents in parallel
- [ ] Phase 4  Wait for all; aggregate + dedupe
- [ ] Phase 5  Verification agent (verify, fix, compile + re-test)
- [ ] Phase 6  Final report
```

## Phase 1 — Scope

Run the scope script from the repo root (pass through the user's option):

```bash
bash "$SKILL_DIR/scripts/review_scope.sh"                      # default: uncommitted + unpushed + untracked
bash "$SKILL_DIR/scripts/review_scope.sh" --base origin/main   # whole branch
bash "$SKILL_DIR/scripts/review_scope.sh" --range A..B
bash "$SKILL_DIR/scripts/review_scope.sh" --full
bash "$SKILL_DIR/scripts/review_scope.sh" [options] -- app/src/main/java/com/example/mymaser/gmail
```

It prints `BASE`, the `DIFF_CMD` agents use to see hunks, the in-scope files (status, +/-), untracked files (read in full), deleted files, Room schema files, skipped files, and totals. It already drops build output, IDE files, `.kotlin/`, `.claude/`, binaries, and whitespace-only diffs.

**Stop conditions**
- `NO CHANGES` with a `HINT` that the branch is ahead of `origin/main`: the user almost certainly means the branch — rerun with `--base origin/main` and say so in the report.
- `NO CHANGES` otherwise: report "No changes to review", launch nothing, run no tooling.
- Large scope (> ~120 files or > ~4,000 changed lines, excluding `--full`): say so and ask whether to review everything or narrow (a path, a package, working-tree only).
- `--full` on this ~10k-line app is fine; do not ask.

Build a **change digest**: a bulleted list of in-scope files with one line each on what changed and why (read the diff, `git log` messages for the range help). Agents get the digest + paths + `DIFF_CMD`, not pasted diffs.

## Phase 2 — Pick categories

Gate on what the scope touches. Path → category hints for this codebase (package `app/src/main/java/com/example/mymaser/`):

| Category id | Agent description | Launch when scope touches |
|---|---|---|
| `crashes-anr` | Review crashes/ANR | **always** for any `.kt` |
| `bugs-logic` | Review bugs/logic | **always** for any `.kt` |
| `maser-domain` | Review maser math | `history/`, `currency/`, `records/`, `reminders/ReminderRules.kt`, `ai/reading/Extraction.kt`, `ai/quickadd/QuickAdd.kt`, `ai/review/NameMatching.kt`, `ai/chat/` (the tools), `core/AmountInput.kt`, `document/DocumentValues.kt`, `preferences/AppPreferences.kt`, or any code using `amount`, `maserDelta`, `maserPercentage`, `isTaxOnly`, `taxCredit`, `currency`, `timeStamp`, `ZoneId`, `LocalDate` |
| `lifecycle-state` | Review lifecycle/state | `*ViewModel.kt`, `MainActivity.kt`, `SettingsActivity.kt`, `gui/**`, `settings/gui/**`, intents/deep links |
| `compose-ui` | Review Compose UI | `gui/**`, `settings/gui/**`, any `@Composable` |
| `concurrency` | Review concurrency | coroutines, `Flow`/`StateFlow`, `Mutex`, `NonCancellable`, workers, receivers (`goAsync`), `suspendCancellableCoroutine` |
| `room` | Review Room | `HistoryDb.kt`, any `@Entity`/`@Dao`, `History.kt`, `ExchangeRate.kt`, `PendingImport.kt`, `app/schemas/**`, migration tests |
| `prefs-backup` | Review prefs/backup | `preferences/**`, `*Preferences.kt`, `core/AppDataStore.kt`, `MultiCurrencyMigration.kt`, any `dataStore.edit`/`SharedPreferences`, `res/xml/backup_rules.xml`, `res/xml/data_extraction_rules.xml` |
| `ai-gemini` | Review Gemini AI | `ai/**`, `document/**`, `gmail/GmailImporter.kt`, `src/debug|release/**/AppCheckSetup.kt`, Firebase deps |
| `privacy-security` | Review privacy/security | `ai/**`, `document/**`, `gmail/**`, `preferences/PdfPasswords.kt`, any `Log.`, manifest, backup rules, intents/PendingIntent, anything that sends data off the phone |
| `background-work` | Review background work | `gmail/GmailImportWorker.kt`, `reminders/**`, WorkManager, notifications, `BroadcastReceiver`, `PendingIntent`, deep links |
| `networking` | Review networking | `HttpURLConnection`/`URL`, `data/CurrencyRepository.kt`, `gmail/GmailApi.kt`, `gmail/GmailAuth.kt`, token handling |
| `localization-rtl` | Review localization/RTL | `res/values*/strings.xml`, any user-facing text, number/currency/date formatting, Hebrew text handling |
| `performance` | Review performance | composables with computation, ViewModel `combine`/`map` over the whole history, list rendering, PDF/bitmap/file reading, DAO calls in loops |
| `wiring-leaks` | Review wiring/leaks | new classes holding `Context`, `getInstance` singletons, `AndroidViewModel` changes, listeners/callbacks, `object` state |
| `resources-build` | Review resources/build | `AndroidManifest.xml`, `res/**` (non-strings), `*.gradle.kts`, `gradle/libs.versions.toml`, `proguard-rules.pro`, `lint.xml`, debug/release source sets, new libraries, API-level gated calls |
| `tests` | Review tests | any change to pure logic (`history/`, `currency/`, `data/`, `records/`, `finance/`, `ai/` parsing, `gmail/` parsing/importer, `reminders/` rules/scheduler, `gui/viewmodels/` and `settings/` pure functions) or to `src/test`/`src/androidTest` |

When in doubt, launch — a skipped category is a silent blind spot. `--full` launches all 17. Record every skipped category with a one-line reason for the coverage table.

## Phase 3 — Launch agents (one message, in parallel)

**Tooling agent** (unless `agents only`, or both `no lint` and `no tests`):
- `subagent_type: "general-purpose"`, description `"Lint + unit tests"`, `run_in_background: true`
- Prompt:
  ```
  You are the tooling agent for a My Maser code review.
  First read, in full: <SKILL_DIR>/reference/tooling.md and <SKILL_DIR>/reference/finding-schema.md.
  Repo root: <abs path>. SKILL_DIR: <abs path>.
  Run lint: yes|no. Run unit tests: yes|no.
  Files under review (repo-relative, one per line):
  <list>
  ```

**Category agents** (normal mode) — one per selected category, all `subagent_type: "general-purpose"`, `run_in_background: true`, description from the table. Prompt template:

```
You are the <category-id> specialist in a multi-agent review of the My Maser Android app.
Before anything else, read these files in full:
  <SKILL_DIR>/reference/project-context.md
  <SKILL_DIR>/reference/finding-schema.md
  <SKILL_DIR>/reference/categories/<category-id>.md
Then review the scope below strictly within your category.

Repo root: <abs path>
Scope mode: diff | full audit        (apply the matching scoping rule from finding-schema.md)
See a file's hunks with: <DIFF_CMD> -- <path>
Change digest:
<digest>
Files in scope (repo-relative; status):
<list>
Untracked/new files (no diff — whole file in scope): <list or "none">
Deleted files (check for dangling references): <list or "none">

Stay strictly inside your category. Return only the response envelope from finding-schema.md
(findings or "No findings."). Do not edit files. Do not run Gradle or lint.
```

**Quick mode** — instead of category agents, launch one agent (description `"Review all categories"`) with the same template, but tell it to read *every* selected category file and return one envelope per category. Tooling still runs.

## Phase 4 — Aggregate

Wait until **every** launched agent has returned (category + tooling). Never aggregate partial results. An agent that failed or returned nothing usable is a coverage gap: record it, don't drop it silently.

Merge category findings + filtered Lint + failing tests:
- Dedupe by file + overlapping lines + same root cause. Keep the highest severity and the richest description; keep the other source ids in `evidence` (e.g. `also: android-lint UnusedResource`, `also: concurrency-2`).
- Keep `category` = the owning category; add `sources: [...]` listing every agent that reported it.
- Number nothing new — ids stay as the agents gave them.
- Tooling failed/skipped → note it for the report; do not abort.

## Phase 5 — Verification agent

Launch one agent after aggregation: `subagent_type: "general-purpose"`, description `"Verify and fix findings"`, foreground (you need its result). Prompt:

```
You are the verification + fix agent for a My Maser code review.
Before anything else, read in full:
  <SKILL_DIR>/reference/verification.md
  <SKILL_DIR>/reference/project-context.md
  <SKILL_DIR>/reference/finding-schema.md
Repo root: <abs path>. SKILL_DIR: <abs path>.
Mode: Review + Fix | Report only
Toolchain available: yes|no   (from the tooling agent: whether Gradle ran)
Scope mode + DIFF_CMD + change digest + file list: <same as category agents>
Aggregated findings:
<all findings>
```

Apply no further code changes yourself, unless the verification agent failed to edit and left exact patch instructions — then apply those patches and say so.

## Phase 6 — Final report (always, in every mode)

Emit the full report even when fixes were applied — never collapse it to "fixed N issues".

```markdown
# My Maser Code Review

## Summary
[1–3 sentences: what the changes do]
- Scope: <mode, BASE, N files, +A/−D lines>
- Mode: Review + Fix | Report only [· quick]

## Verified issues

### Critical
- **ID:** `<category>-n`  ·  **Sources:** …
- **File:** `path:Lstart-Lend`
- **Title:** …
- **Description:** what is wrong and the user impact (wrong balance, data loss, crash, data sent off the phone, …)
- **Proof:** trigger → mechanism → impact; why nearby code does not already prevent it
- **Suggested fix:** concrete approach / snippet
- **Fix status:** applied (`path`, + test `path`) | not applied (report-only) | deferred (needs author)

### Warning
[same fields]

### Nit
[same fields]

(`None.` for an empty bucket.)

## Dismissed (false positives)
- **ID / File:** … — **Why dismissed:** the specific guard, pattern or misread

## Needs author input
- **ID / File:** … — **Question:** …

## Category coverage
| Category | Status | Findings (pre-verify) | Confirmed | Dismissed |
|---|---|---|---|---|
| … | ran / skipped (<reason>) / failed | n | n | n |

All 17 categories plus `android-lint` and `unit-tests` appear. A failed agent is a coverage gap, not a clean result.

## Tooling
- Toolchain: JDK … · Android SDK … | unavailable (<reason>)
- `:app:lintDebug` — ok | skipped | failed (<reason>) · issues on files in scope: n
- `:app:testDebugUnitTest` — ok (n tests) | failed (list) | skipped (<reason>)
- After fixes: `:app:compileDebugKotlin` + `:app:testDebugUnitTest` — ok | failed (<reason>) | not run
- Device-only checks not run: [e.g. `HistoryMigrationTest` via `connectedDebugAndroidTest` when a migration changed]

## Fixes applied
[finding id → files → one line on what changed; tests added]
[or: "Report only — no edits."]

## Suggested commit message
[Only if fixes were applied, in the repo's style: "<Area>: <plain-language outcome>, <outcome>" — e.g.
"Review fixes: the balance no longer counts tax-only donations twice, Gmail retries after a timeout". Do not commit unless asked.]

## Questions
- …
```

Style: actionable and respectful; concrete code over vague advice; skip pure style that the compiler or Lint already enforces. Priority: correctness of the user's money and data → privacy → crashes → maintainability → readability.
