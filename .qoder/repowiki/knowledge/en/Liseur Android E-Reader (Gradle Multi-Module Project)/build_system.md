## Approach

Liseur is an **AGP + Gradle Kotlin DSL** multi-module Android project. The root `settings.gradle.kts` declares a single `:app` module and centralizes all repositories in one place (`RepositoriesMode.FAIL_ON_PROJECT_REPOS`), forcing every dependency declaration through `gradle/libs.versions.toml`. There are no Makefiles, Dockerfiles, or shell build scripts — everything is expressed in Gradle.

The repository layers a thin Bash/Makefile CLI on top of Gradle for developer ergonomics (see below) and relies entirely on GitHub Actions for CI and releases.

## Key Files

- `gradle/libs.versions.toml` — Catalog of *every* version (AGP 9.5.3, Kotlin Compose plugin 2.4.21, KSP 2.3.14, Room 2.8.5, Readium 3.4.0, Media3 1.11.0, Compose BOM 2026.11.01, etc.) plus library entries keyed by name with `version.ref = ...` references.
- `build.gradle.kts` (root) — Declares the three plugins (`android.application`, `kotlin.compose`, `ksp`) with `apply false`; child modules opt in via `alias(libs.plugins.*)` only.
- `settings.gradle.kts` — Centralized `pluginManagement` / `dependencyResolutionManagement` repositories; includes `:app` as the only project.
- `gradle.properties` — JVM args (`-Xmx3072m`), Gradle cache enabled, `org.gradle.configuration-cache=true`, `android.useAndroidX=true`.
- `app/build.gradle.kts` — Flavor definition, signing config, R8 shrinker, ProGuard rules per flavor, `minSdk = 26`, `targetSdk = 37`, application id `com.chmouel.liseur.fork`, `versionName = "0.39.0"`, `versionCode = 138`, fork marker `FORK_BUILD = 15`, and `composeCompiler { includeSourceInformation = false; includeTraceMarkers = false }`.
- `Makefile` — Developer convenience layer over `./gradlew`. Targets: `build debug build-all release release-apk nightly bundle test test-fast lint check verify-release-tools e2e ai-stub emulator run reset locale dev … screenshots promo-video icon feature-graphic store-status clean`.
- `.github/workflows/build.yml` — PR/push CI: `changes` filter → `policy` (bash syntax check + policy script assertions) → `unit-tests`, `lint`, `assemble` (JDK 17 Temurin, Gradle setup-action v6, Robolectric jar cache keyed by `libs.versions.toml`). Full build runs only for pushes to `main` or PRs labeled `full-ci`.
- `.github/workflows/cut-release.yml` — Manual dispatch (`VERSION_INCREMENT = patch | minor`); calls `hack/prepare-ci-release` to bump `versionCode`/`versionName`, push a tag, then delegates to reusable `.github/workflows/release.yml`.
- `.github/workflows/release.yml` — Tag-triggered build & publish: validates version format (`vMAJOR.MINOR.PATCH[-rc/test.<N>|nightly.<YYYYMMDD>[.<R>]]`), reads `fastlane/metadata/android/en-US/changelogs/<code>.txt` for final releases, signs APK with keystore from secrets, verifies signature SHA-256 via `apksigner`, uploads artifact named `r8-mapping-foss-<version_code>`.
- `.github/workflows/nightly.yml`, `openai-voices.yml`, `pages.yml` — Nightly tagging, voice-list regeneration, pages deployment.
- `proguard-rules.pro`, `proguard-rules-dev-optimized.pro`, `proguard-rules-play.pro` — Per-flavor shrinking rules.

## Architecture & Conventions

### Versioning strategy
Versions are stored in two places and must stay in sync: `app/build.gradle.kts` `versionName` / `versionCode`, and `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt`. `cut-release.yml` enforces this by `grep -Fq 'versionName = "$version"' app/build.gradle.kts` and by asserting the changelog file exists for non-prerelease tags. Pre-releases follow regex rules: `-rc.<N>` and `-test.<N>` are free-form prereleases; `-nightly.<YYYYMMDD>(.<R>)?` are dated nightlies.

### Flavor model
Three sourcesets map directly to business flavors: `main`, `dev` (side-by-side install via separate package `com.chmouel.liseur.fork.dev`), `foss`, `play`. The `Makefile` exposes `FLAVOR=play|foss`, auto-converting it to task suffixes like `assemblePlayDebug`. `build-all` builds both foss and play debug variants; `bundle` issues `bundlePlayRelease` (Play-only).

### Signing
Keystore is external (`keystore.properties`, gitignored). Missing file is tolerated so local debug/releasing works without a keystore; `release` type conditionally enables `signingConfig`. CI reconstructs `keystore.properties` from `secrets.LISEUR_KEYSTORE_*`. The workflow also requires `secrets.LISEUR_GITLAB_TOKEN` for the F-Droid upload job.

### R8 / optimization
Release type sets `isMinifyEnabled = true`, `isShrinkResources = true`, and applies `proguard-android-optimize.txt` + flavor-specific `proguard-rules*.pro`. The root build comment notes AGP 9 makes `kotlin-android` obsolete — only `kotlin.compose` remains required. Debug side-by-side dev builds deliberately keep R8 off.

### CI shape
- `changes` job uses `dorny/paths-filter` to classify whether code/android files changed, controlling downstream work. Documentation-only changes skip jobs but still let the aggregator report success.
- `policy` job runs bash syntax checks on every release-hack script and asserts F-Droid tags, release allocation, store images, AI stub, OpenAI voices.
- `unit-tests` runs `testFossDebugUnitTest testPlayDebugUnitTest --max-workers=1`; caches Robolectric jars under `~/.m2/repository/org/robolectric` keyed by `libs.versions.toml` hash.
- `lint` runs both `lintFossDebug` and `lintPlayDebug` separately with `--no-daemon --max-workers=1`.
- `assemble` builds both debug flavors, then also exercises the release type (unsigned, just to prove R8 rules don't break reflection).

### Developer CLI (Makefile)
The Makefile is a *convenience wrapper*, not the build system itself. It shells out to `./gradlew` for every real task, while providing device orchestration: `emulator`/`stop`/`shutdown` via AVD selection (`AVD=liseur_phone_api36`), `run-bg`/`run` installing the debug APK, launching MainActivity, and optionally showing via `scrcpy`. `reset` wipes storage and re-seeds via `hack/reset-books`. `locale` calls `cmd locale set-app-locales`. `verify-release-tools` chains the `hack/test-*` script suite. `nightly` dispatches `nightly.yml` and polls/watches its run.

### Release flow
1. Author runs `make release VERSION=patch|minor` → triggers `.github/workflows/cut-release.yml`.
2. That workflow runs `hack/prepare-ci-release` which bumps version fields and commits a tag.
3. Tag push fires `.github/workflows/release.yml`: validates tag prefix `v*`, reads changelog, signs, verifies via `apksigner`, writes artifacts, optionally publishes Play (internal track) and F-Droid (`hack/release --fdroid-only <tag>`).
4. `release.yml` accepts `environment: release` secrets and a concurrency group named `release` that cancels-in-progress=false but queues pending runs.

## Conventions & Enforced Rules

- All dependency versions live exclusively in `gradle/libs.versions.toml`; no `project.dependencies { implementation(...) "..." }` string-literal versions are permitted at the top level (the repo's `settings.gradle.kts` disables per-project repos).
- AGP version is pinned through `libs.versions.toml` (`agp = "9.5.3"`) consumed by `alias(libs.plugins.android.application)`; the root `build.gradle.kts` comment records that AGP 9 removed the `kotlin-android` plugin requirement.
- `org.gradle.configuration-cache=true` in `gradle.properties` (and referenced in `DEVELOPER.md`) is the configured caching mode for Gradle.
- `minSdk = 26`, `compileSdk/targetSdk = 37` are centralized in `app/build.gradle.kts`; `applicationId = "com.chmouel.liseur.fork"` is fork-local.
- Flavor/source-set convention: `src/<flavor>/` replaces resources/Kotlin selectively, and test sources are split into `test`, `testFoss`, `testPlay` source sets.
- Release version enforcement: `cut-release.yml` rejects any tag not matching `^v[0-9]+\.[0-9]+\.[0-9]+$`, `-rc.<N>$`, `-test.<N>$`, or `-nightly.<YYYYMMDD>(\.[0-9]+)?$`; final releases additionally require `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt` to exist.
- `officialPlayRelease` property gates `LISEUR_REPORTING_CONSENT_REVIEWED` environment variable in `app/build.gradle.kts`; building Play release without it fails.
- The release signing key must be present as `keystore.properties` (or CI will inject it); otherwise `release` type stays unsigned rather than failing.
- The Makefile enforces `VERSION=patch|minor` before invoking `gh workflow run cut-release.yml`; any other value aborts with `Set VERSION to patch or minor`.
- Nightly targets use `force=true` to allow repeat dispatch; release tag naming carries `-nightly.<date>` with optional `.retry` index.