## What system/approach is used

This is a **Gradle multi-module Android project** that manages third-party dependencies through:

1. **Gradle Version Catalog** (`gradle/libs.versions.toml`) — the single source of truth for every dependency version.
2. **`dependencyResolutionManagement.repositoriesMode = FAIL_ON_PROJECT_REPOS`** in `settings.gradle.kts`, which enforces centralized repository declarations and blocks any per-module `repositories { }` blocks.
3. **Gradle wrapper pinned to Gradle 9.9.3** with SHA-256 verification (`distributionSha256Sum`, `validateDistributionUrl=true`).
4. **Dependabot** configured (`.github/dependabot.yml`) to monitor both `github-actions` and `gradle` ecosystems on a monthly schedule, grouping all updates under `dependencies` labels.
5. **No private Maven/ivy registry, no vendored dependencies, no `mavenLocal()` or `GOOGLE_API_KEY` overrides.** All artifacts come from `google()`, `mavenCentral()` (for plugins via `pluginManagement`), and `gradlePluginPortal()`.

## Key files and packages

| File | Role |
|---|---|
| `gradle/libs.versions.toml` | Declares `[versions]`, `[libraries]`, and `[plugins]` entries referenced by `alias(libs...)` across modules. Contains AGP (`agp` = `9.5.3`), Kotlin Compose plugin (`kotlinComposePlugin` = `2.4.21`), KSP (`ksp` = `2.3.14`), Compose BOM (`composeBom` = `2026.11.01`), Readium (`readium` = `3.4.0`), Media3 (`media3` = `1.11.0`), Room (`room` = `2.8.5`), Coil (`coil` = `3.6.3`), OKHttp (`okhttp` = `5.5.1`), WorkManager, Glance, Coroutines, Navigation3/navigation-event/adaptive-navigation3, DataStore, Desugar, JSoup, Rhino, Robolectric, ML Kit Translate, Play Services Auth, JUnit, MockWebServer, ONNX Runtime. |
| `settings.gradle.kts` | Registers `pluginManagement { repositories { google(), mavenCentral(), gradlePluginPortal() } }`, sets `dependencyResolutionManagement { repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS); repositories { google(), mavenCentral() } }`, names the root project, and includes only `:app`. No other subprojects are declared as modules here. |
| `build.gradle.kts` (root) | Applies `android.application`, `kotlin.compose`, `ksp` plugins via `alias(libs.plugins.android.application) apply false`. Comment documents AGP 9's built-in Kotlin support removing the need for `kotlin-android`. |
| `app/build.gradle.kts` | Consumes all libraries through `libs.*` aliases; configures flavor dimensions (`distribution: foss / play`), build types (`debug`, `dev`, `devOptimized`, `release`), desugaring, ProGuard, signing, and packaging. |
| `gradle.properties` | Enables configuration cache (`org.gradle.configuration-cache=true`), build cache (`org.gradle.caching=true`), JVM args (`-Xmx3072m -XX:MaxMetaspaceSize=512m`), UTF-8 encoding. |
| `gradle/wrapper/gradle-wrapper.properties` | Pins Gradle distribution URL + SHA-256, retries/backoff, timeout. |
| `.github/dependabot.yml` | Watches `gradle` ecosystem monthly with grouped `*` pattern and `dependencies` label. |
| `.pre-commit-config.yaml` | Pre-push hook runs `testPlayDebugUnitTest` and `lintPlayDebug` against `app/`, `gradle/`, `*.gradle.kts`, and `gradle.properties`. |

## Architecture and conventions

- **Single version catalog**: Every module references versions exclusively through `version.ref = "<key>"` or `version = <literal>`; there is no inline version string scattered in individual `build.gradle.kts` files (checked by the pre-commit lint hook which targets `*.gradle.kts`).
- **Flavor-scoped vs build-scope**: Some versions are intentionally scoped to specific flavors in the catalog comments — e.g. `mlkitTranslate` and `playServicesAuth` are annotated `# Play build only`, and `onnxruntime` is annotated `# Fork-only (MY_CHANGES.md)` — indicating how fork vs Play variants select different feature sets rather than duplicating versions in per-flavor scripts.
- **Version alignment comments**: The `media3 = "1.11.0"` entry carries the explicit comment `# Pinned to what readium-navigator-media-tts was built against.` — documenting a hard transitive compatibility constraint rather than an arbitrary choice.
- **Fail-fast repository policy**: `FAIL_ON_PROJECT_REPOS` means adding a new Maven repo requires editing exactly one file (`settings.gradle.kts`), preventing per-module drift.
- **No vendoring / lockfile**: There is no `gradle.lockfile`, `implementationOnlyDependencies`, or vendor directory; dependency resolution is performed at build time against the public mirrors. This makes builds non-reproducible across machines unless the same Gradle/Cached version is used. Reproducibility is achieved indirectly through the pinned Gradle wrapper checksum and deterministic source sets (no runtime dependency injection of versions).
- **Plugin versioning separate from library versioning**: Plugins (`android-application`, `kotlin-compose`, `ksp`) live in the same catalog but are declared with their own keys (`agp`, `kotlinComposePlugin`, `ksp`) and referenced via `alias(libs.plugins.*)`.
- **Multi-module layout**: Although the description identifies many logical modules (audiobook, reader, translation, companion, etc.), only `include(":app")` is present in `settings.gradle.kts`; they are structured as Kotlin source folders inside `app/src/main/kotlin/com/chmouel/liseur/...` rather than separate Gradle modules. Consequently there is no cross-module dependency graph to manage beyond a single application module.

## Conventions and constraints

- **Rule (enforced)**: `settings.gradle.kts` calls `dependencyResolutionManagement { repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS) }`. Any `build.gradle.kts` adding its own `repositories { }` block will cause the build to fail rather than silently merging repos.
- **Rule (enforced)**: `gradlew` uses `distributionSha256Sum=4f21...b1e4b` and `validateDistributionUrl=true`; downloading a tampered Gradle distribution aborts the build.
- **Convention**: Versions live only in `gradle/libs.versions.toml` and are consumed as `libs.<version-key>`. The `gradle/` directory is treated as immutable infrastructure by the pre-commit hook (its paths are watched, not changed).
- **Convention**: Flavor-specific dependencies are noted in the catalog with comments (`# Play build only`, `# Fork-only (MY_CHANGES.md)`) instead of being split into separate catalog fragments, keeping a single manifest.
- **Convention**: Transitive incompatibilities are documented inline (e.g. `media3` pinned to `readium-navigator-media-tts`'s expected version).
- **Convention**: Dependent tooling is updated centrally via Dependabot (`monthly`, grouped by `gradle` and `github-actions`) and labeled `dependencies` so PRs are triaged together.
- **Not applicable areas**: There is no Node/npm/Yarn/pnpm usage in the Android app (the `promo/` subtree has its own `package.json`/`lockfile` but that is outside the Android dependency surface). There is no Go workspace (`go.mod` absent). No private registry or credentials configuration exists in the repo; signing keystore properties are explicitly excluded from Git via `keystore.properties` not tracked.
