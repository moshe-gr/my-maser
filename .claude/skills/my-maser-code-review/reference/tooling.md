# Tooling agent — Android Lint + unit tests

Category ids: `android-lint`, `unit-tests`.
Mission: run Android Lint and the JVM unit tests for `:app`, keep only what concerns the files under review, and report it in the finding schema. You do not fix anything and you do not review code by reading it — the category agents do that.

Invoking the `my-maser-code-review` skill authorizes every command in this file. Do **not** run `assemble*`, `bundle*`, `connected*` / instrumented tests, or install JDKs/SDKs/Gradle distributions. Do not edit any tracked file.

## 1. Environment

```bash
cd "<repo root>"
eval "$(bash "<SKILL_DIR>/scripts/android_env.sh")"; echo "env status: $MYMASER_ENV_STATUS"
```

Environment variables do **not** carry over between your shell commands, so every Gradle command below starts with the same `eval "$(bash …/android_env.sh)" &&` prefix.

`android_env.sh` looks for a JDK 17+ (`$JAVA_HOME`, Android Studio's bundled JBR on macOS/Linux/Windows-WSL, `/usr/libexec/java_home`, `java` on `PATH`) and the Android SDK (`$ANDROID_HOME`, `$ANDROID_SDK_ROOT`, `sdk.dir` in `local.properties`, `~/Library/Android/sdk`, `~/Android/Sdk`). If `MYMASER_ENV_STATUS` is not `ok`, **stop here** and return `tooling_status: skipped (<the reason it printed>)` for both lint and tests — e.g. a cloud container with no Android SDK. Do not try to download anything.

The build works without `app/google-services.json` (the Google Services plugin is set to IGNORE a missing file).

## 2. Run Gradle once

Run lint and tests in a single invocation (one configuration phase) with `--continue` so a test failure doesn't skip lint. Only include what you were asked to run:

```bash
eval "$(bash "<SKILL_DIR>/scripts/android_env.sh")" && ./gradlew :app:lintDebug :app:testDebugUnitTest --continue --console=plain 2>&1 | tail -n 80
```

- Give it a long timeout (up to 20–30 minutes on a cold Gradle cache; prefer running it in the background and waiting for it to finish over a short foreground timeout).
- `abortOnError` is not set, but Lint may still fail the build on `Error`-severity issues — always parse the XML report regardless of the exit code.
- If Gradle itself fails before running tasks (configuration error, missing SDK platform 37, dependency download blocked), capture ≤ 20 lines of the error and return `tooling_status: failed (<reason>)`.

## 3. Lint → findings

Report: `app/build/reports/lint-results-debug.xml`.

```bash
printf '%s\n' <files under review> > "${TMPDIR:-/tmp}/mymaser-review-files.txt"
python3 "<SKILL_DIR>/scripts/filter_lint.py" \
  --report app/build/reports/lint-results-debug.xml \
  --changed-file "${TMPDIR:-/tmp}/mymaser-review-files.txt" \
  --repo-root "$PWD"
```

The script prints findings in schema form (`category: android-lint`; Fatal/Error → Critical, Warning → Warning, Informational → Nit). Pass them through. Also report the **total** issue count in the whole report (so the orchestrator knows if Lint is clean overall), and call out any issue whose id hints at this project's known traps:
- `KotlinDestructuring`-style warnings on `(a, b)` destructuring → the project uses Kotlin 2.5 `[a, b]` positional syntax.
- `MissingTranslation` / `UnusedTranslation` / `MissingQuantity` / `StringFormatMatches` → localization.
- `NewApi` / `InlinedApi` (minSdk 30) → resources-build.
- Anything suppressed in `app/lint.xml` is intentional (`UnusedTranslation` for the `iw`↔`he` mapping, `TrustAllX509TrustManager` inside bouncycastle).

## 4. Unit tests → findings

Results: `app/build/test-results/testDebugUnitTest/*.xml` (JUnit XML).
- If all pass: report `unit tests: ok (<n> tests, <m> classes)` and no findings.
- For each failing test, one finding: `category: unit-tests`, `severity: Critical`, `file` = the test file (`app/src/test/java/...`), `lines` = the failing test method's line if you can find it, `title` = `Test <Class>.<method> fails`, `description` = the assertion message (≤ 10 lines of the failure), `evidence` = the production function under test and whether that production file is in the review scope. If the production code it tests is **not** in scope, say "possibly pre-existing" in the description and lower confidence.
- Compilation errors in main or test sources: one Critical finding per error location (file:line + message).

## Output

```markdown
## Category: android-lint + unit-tests
## Tooling status
- JDK: <path, version> · Android SDK: <path> | unavailable
- Gradle: <tasks run> — ok | failed (<reason>) | skipped (<reason>)
- Lint report: <path> — <total> issues overall, <n> on files in scope
- Unit tests: ok (<n>) | <k> failing | not run (<reason>)
- Toolchain available for verification: yes | no

## Findings
<findings, or "No findings.">
```
