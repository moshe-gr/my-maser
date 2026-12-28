# Category: Resources, manifest & build

Category id: `resources-build`
Mission: catch manifest, resource and build-configuration problems — the kind that only show up in release builds, on certain API levels, or on other devices.

## App specifics

- Single module `:app`; `minSdk 30`, `targetSdk`/`compileSdk 37` (`release(37) { minorApiLevel = 2 }`); AGP 9.5 with built-in Kotlin, KSP, Compose compiler plugin, Google Services plugin with `MissingGoogleServicesStrategy.IGNORE`.
- Release: `isMinifyEnabled = true`, `isShrinkResources = true`, `proguard-rules.pro` (only PDFBox JPEG2000 `-dontwarn`s so far). Debug-only deps: `ui-tooling`, `firebase-appcheck-debug`.
- Distribution: the `distribute` job in `android-ci.yml` sends each merge to `main` to the `testers` group in Firebase App Distribution, as a release APK. `versionCode` is the run number (`BUILD_NUMBER`), and the key comes from `SIGNING_KEYSTORE_FILE`; without them, it's 1 and release is unsigned. The key must stay the same, or the app can't update in place. The repository is public: secrets and APKs are never uploaded as artifacts.
- Source sets: `src/debug/.../ai/gemini/AppCheckSetup.kt` and `src/release/.../ai/gemini/AppCheckSetup.kt` both define `internal fun installAppCheck()`; androidTest assets include `app/schemas`.
- Dependencies through `gradle/libs.versions.toml`; plugin versions in the root `build.gradle.kts`.
- `app/lint.xml` suppresses `UnusedTranslation` (manifest `iw`/`he`) and `TrustAllX509TrustManager` (bouncycastle).
- Manifest: `INTERNET`, `POST_NOTIFICATIONS`; `<queries>` for `RecognitionService`; `MainActivity` exported (launcher + `SEND`/`SEND_MULTIPLE` for text, images, PDF), `singleTop`, `configChanges="uiMode"`, `adjustResize`, splash theme; `SettingsActivity` and `ReminderReceiver` not exported; AppCompat locale service; `localeConfig`; backup rules.
- Resources: adaptive icon, monochrome-friendly `ic_stat_maser`, Heebo font, `values-night/colors.xml`, `themes.xml` (`Theme.MyMaser`, `Theme.MyMaser.Starting`).

## Checklist

**Release / R8**
- New reflection-based code or libraries (Gson/Moshi reflection, `Class.forName`, `kotlinx.serialization` `@Serializable` classes, enums looked up by name from external data, JNI) without keep rules — works in debug, crashes or silently misbehaves in release.
- Library warnings in release that need `-dontwarn` (build fails with "Missing classes detected while running R8").
- Resources only referenced dynamically (`getIdentifier`, names in strings) stripped by `isShrinkResources` without a `tools:keep`.

**Variants & source sets**
- A function/class added to `src/debug` but not `src/release` (or with a different signature) → one variant doesn't compile. Debug-only behavior (the App Check debug provider, `run_reminders_now`) leaking into release.
- `BuildConfig.DEBUG` checks vs source-set splits: consistent with the existing pattern.
- `debugImplementation` dependency used from `main` code.

**API levels (minSdk 30)**
- APIs above 30 used without `Build.VERSION.SDK_INT` checks (`NewApi`) — e.g. Android 13 `POST_NOTIFICATIONS` handling (house pattern in `canPostNotifications`), `PendingIntent.FLAG_MUTABLE` semantics (31), per-app language APIs (33 — AppCompat backports them), predictive back (33/34), photo picker.
- Behavior changes for targetSdk 37: edge-to-edge enforced (insets), foreground-service types, exact alarms, implicit intents, background activity starts.

**Manifest**
- New permissions that aren't needed, or missing for new APIs (e.g. `RECORD_AUDIO` is **not** needed for `RecognizerIntent`; `FOREGROUND_SERVICE_*` if a foreground service is added; `SCHEDULE_EXACT_ALARM` if exact alarms are added).
- New components without `android:exported` set explicitly; exported where not needed (cross-check `privacy-security`).
- Intent-filter changes on `MainActivity` (MIME types accepted for shares must match what `isSupportedMimeType`/`readShare` handle).
- `<queries>` missing for new implicit intents the app resolves on API 30+ (package visibility).
- `launchMode`/`configChanges`/`windowSoftInputMode` changes with side effects (e.g. removing `uiMode` would recreate on theme change).

**Resources**
- New drawables as PNGs without density variants (prefer vectors); notification icons that aren't monochrome/transparent.
- Colors added to `values/colors.xml` without a `values-night` counterpart when they must differ in dark mode (most UI colors come from Compose `maserColors`, so XML colors are for window/splash only).
- Unused resources added; resource names colliding with library resources.
- Theme changes that break the splash screen (`postSplashScreenTheme`) or edge-to-edge.

**Build scripts**
- Dependencies added directly in `app/build.gradle.kts` with a version instead of via `libs.versions.toml`; version bumps of Room/Compose/AGP/Kotlin without checking compatibility (KSP version must match Kotlin; Compose compiler plugin version = Kotlin version).
- `testImplementation`/`androidTestImplementation` scopes wrong (test-only libs shipped).
- Lint suppressions added to `lint.xml` or `@SuppressLint` without a comment saying why.

## Evidence

Name the variant/API level/device condition and the failure (release crash, compile error in one variant, permission denial). Critical for release-only crashes or a variant that doesn't build; Warning for API-level gaps and manifest hygiene; Nit for resource tidiness.

## Avoid false positives

- `org.json`/`kotlinx.serialization.json` `JsonElement` use doesn't need keep rules (no reflection).
- `lint.xml`'s existing suppressions are documented and intentional.
- Missing `google-services.json` is a supported configuration.
