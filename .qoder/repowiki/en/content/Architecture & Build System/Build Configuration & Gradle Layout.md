# Build Configuration & Gradle Layout

<cite>
**Referenced Files in This Document**
- [settings.gradle.kts](file://settings.gradle.kts)
- [app/build.gradle.kts](file://app/build.gradle.kts)
- [build.gradle.kts](file://build.gradle.kts)
- [gradle/libs.versions.toml](file://gradle/libs.versions.toml)
- [gradle.properties](file://gradle.properties)
- [Makefile](file://Makefile)
- [MY_CHANGES.md](file://MY_CHANGES.md)
- [DEVELOPER.md](file://DEVELOPER.md)
- [app/proguard-rules-play.pro](file://app/proguard-rules-play.pro)
- [app/proguard-rules-dev-optimized.pro](file://app/proguard-rules-dev-optimized.pro)
</cite>

## Table of Contents
1. [Introduction](#introduction)
2. [Project Structure](#project-structure)
3. [Core Components](#core-components)
4. [Architecture Overview](#architecture-overview)
5. [Detailed Component Analysis](#detailed-component-analysis)
6. [Dependency Analysis](#dependency-analysis)
7. [Performance Considerations](#performance-considerations)
8. [Troubleshooting Guide](#troubleshooting-guide)
9. [Conclusion](#conclusion)
10. [Appendices](#appendices)

## Introduction
This document explains the Liseur Android project's Gradle-based build configuration. It covers `settings.gradle.kts`, `app/build.gradle.kts`, the version catalog, and supporting files that together define how debug, release, dev, and devOptimized variants are produced for two distribution flavors: `foss` and `play`. It is written to be approachable for newcomers while remaining precise enough for release engineers performing reproducible builds and signed releases.

The project ships a single application module (`:app`) with no library modules. Everything from SDK levels, Kotlin/Compose configuration, flavor-specific ProGuard inputs, native packaging rules, Room schema generation, and dependencies is centralized in `app/build.gradle.kts` and `gradle/libs.versions.toml`.

## Project Structure
The build is deliberately minimal: one root settings file, one top-level `build.gradle.kts` plugin manifest, and one heavily-configured application build script. A version catalog centralizes every third-party library and its pinned version.

```mermaid
graph TB
    settings["settings.gradle.kts"] --> app_build["app/build.gradle.kts"]
    root_build["build.gradle.kts<br/>plugin manifests"] --> app_build
    catalog["gradle/libs.versions.toml"] --> app_build
    gradle_props["gradle.properties"] --> app_build
    dev_make["Makefile<br/>wrapper tasks"] --> app_build
```

**Diagram sources**
- [settings.gradle.kts:1-18](file://settings.gradle.kts#L1-L18)
- [build.gradle.kts:1-8](file://build.gradle.kts#L1-L8)
- [app/build.gradle.kts:1-12](file://app/build.gradle.kts#L1-L12)
- [gradle/libs.versions.toml:1-103](file://gradle/libs.versions.toml#L1-L103)

Key layout facts:
- The only declared module is `:app`, included via `include(":app")`.
- Centralized repositories use `RepositoriesMode.FAIL_ON_PROJECT_REPOS`, so per-project repository declarations are rejected.
- Version catalogs pin AGP, Compose compiler, KSP, and every runtime/test library.
- Build logic (assemble/lint/test/bundle commands) is surfaced through `Makefile` targets but delegates to Gradle.

**Section sources**
- [settings.gradle.kts:1-18](file://settings.gradle.kts#L1-L18)
- [build.gradle.kts:1-8](file://build.gradle.kts#L1-L8)
- [gradle/libs.versions.toml:1-103](file://gradle/libs.versions.toml#L1-L103)

## Core Components
The build centers on a few concepts:

- **Module declaration**: `settings.gradle.kts` declares only `:app` and enforces centrally managed repositories.
- **Application identity**: `namespace = "com.chmouel.liseum"` and `applicationId = "com.chmouel.liseur.fork"`, with `.dev` suffix for side-by-side testing.
- **Versioning**: `versionCode`, `versionName`, and `FORK_BUILD` must be bumped together per fork rules.
- **Signing**: optional PKCS#12 keystore via `keystore.properties` with v3 signing lineage enabled.
- **Build types**: release, debug, dev, devOptimized — each with distinct minify/shrink/R8 behavior and resource sets.
- **Flavors**: `foss` (minimal) and `play` (default, PostHog + ML Kit + Play Services Auth).
- **Toolchain and language settings**: Java 17 source/target, desugaring, Compose enabled, buildConfig, locale config, lint suppression for partial Vietnamese resources.
- **Packaging controls**: excludes duplicate META-INF artifacts, keeps .so debug symbols for reproducibility, strips AGP dependency manifest to avoid environment leaks.
- **Schema generation**: KSP outputs Room schemas into `app/schemas`, which are additionally merged into `debug` assets.

**Section sources**
- [settings.gradle.kts:1-18](file://settings.gradle.kts#L1-L18)
- [app/build.gradle.kts:1-200](file://app/build.gradle.kts#L1-L200)

## Architecture Overview
The build composes variants from build type × flavor × ABI. For this project:

- Four build types: `release`, `debug`, `dev`, `devOptimized`.
- Two flavors: `foss` and `play` (play is default).
- NDK `abiFilters` restrict the `dev` variant to `arm64-v8a`.

```mermaid
graph TB
    subgraph "Build Types"
        rel["release<br/>minify + shrinkResources<br/>proguard-rules.pro"]
        dbg["debug<br/>unminified<br/>REPORTING_PROJECT_TOKEN empty"]
        dev["dev<br/>.dev package<br/>arm64-v8a only<br/>src/dev/res"]
        dov["devOptimized<br/>inherits dev<br/>R8 shrink<br/>proguard-rules-dev-optimized.pro"]
    end

    subgraph "Flavors"
        foss["foss<br/>minimal<br/>no Play libraries"]
        play["play (default)<br/>PostHog token<br/>proguard-rules-play.pro<br/>ML Kit translate<br/>Play Services Auth"]
    end

    dev -.->|initWith("debug")| dbg
    dov -.->|initWith("dev")| dev
    dev -.->|withSourceSet(res)| src_dev["src/dev/res"]
```

**Diagram sources**
- [app/build.gradle.kts:80-170](file://app/build.gradle.kts#L80-L170)

**Section sources**
- [app/build.gradle.kts:80-170](file://app/build.gradle.kts#L80-L170)

## Detailed Component Analysis

### Settings and Repository Policy
`settings.gradle.kts` registers three plugin management repositories (`google()`, `mavenCentral()`, `gradlePluginPortal()`), then centralizes repositories under `dependencyResolutionManagement` with `RepositoriesMode.FAIL_ON_PROJECT_REPOS`. Only `google()` and `mavenCentral()` are allowed; any `repositories { }` block inside `app/build.gradle.kts` would fail configuration.

**Section sources**
- [settings.gradle.kts:1-18](file://settings.gradle.kts#L1-L18)

### Application Identity and Versions
In `app/build.gradle.kts`:

- `namespace = "com.chmouel.liseur"` remains fixed to preserve library compatibility.
- `compileSdk` is set with a `release()` helper, pinning API level semantics.
- `defaultConfig` defines:
  - `applicationId = "com.chmouel.liseur.fork"` (fork identity, never collides with official Play/F-Droid).
  - `minSdk = 26`, `targetSdk = 37`.
  - `versionCode = 138` and `versionName = "0.39.0"`, bumped together with `FORK_BUILD = 15`.
  - `buildConfigField("int", "FORK_BUILD", ...)` read by the self-updater at runtime.

Per fork governance, `versionCode`, `versionName`, and `FORK_BUILD` must be updated together on every fork release; otherwise the self-updater cannot match published tags correctly.

**Section sources**
- [app/build.gradle.kts:34-70](file://app/build.gradle.kts#L34-L70)
- [MY_CHANGES.md:10-11](file://MY_CHANGES.md#L10-L11)

### Release Signing and Keystore Recovery
Signing is optional: if `keystore.properties` does not exist, the release build type compiles unsigned instead of failing. When present, the build loads the properties and validates that `storeFile`, `storePassword`, `keyAlias`, and `keyPassword` are populated. If `storeFile` points to a nonexistent path, configuration fails early with recovery guidance pointing to `DEVELOPER.md`.

The `signingConfigs.release` block enables `enableV3Signing = true`, which records signing lineage so that the key can be rotated later without breaking existing installed packages.

Recovery behaviour: `keystore.properties` must point at a decoded copy of the PKCS#12 keystore in persistent user data (not `/tmp`). If missing or broken, `hack/release` reruns the recovery step. Deleting `keystore.properties` is how you intentionally produce an unsigned build.

**Section sources**
- [app/build.gradle.kts:23-78](file://app/build.gradle.kts#L23-L78)
- [DEVELOPER.md:95-140](file://DEVELOPER.md#L95-L140)

### Build Types

#### release
Enables R8 minification (`isMinifyEnabled = true`), resource shrinking (`isShrinkResources = true`), and includes `proguard-android-optimize.txt` plus `proguard-rules.pro`. Applies the `release` signing config when the keystore is available.

#### debug
Sets `REPORTING_PROJECT_TOKEN` to an empty string, disables minification. This ensures debug builds carry no reporting telemetry token.

#### dev
- Created via `initWith(debug)` — inherits debug signing and unminified code.
- Adds `applicationIdSuffix = ".dev"` and `versionNameSuffix = "-dev"`, yielding a separate package so the installed app owns its own Room database, DataStore, SAF grant, and server device key; it can never overwrite the production library.
- Restricts ABIs to `arm64-v8a` via `ndk.abiFilters`, trimming ~45 MB from the APK.
- Reads additional resources from `src/dev/res`.

#### devOptimized
- Created via `initWith(dev)` and flips minification + resource shrinking on.
- Adds `matchingFallbacks += listOf("release", "debug")` so downstream configurations resolve against both bases.
- Includes `proguard-rules-dev-optimized.pro`, which adds `-dontobfuscate` so logcat output stays readable while still stripping unused code/resources.
- Uses legacy packaging for `jniLibs`, required because the devOptimized variant uses `abiFilters` (legacy packaging avoids merging issues with filtered ABIs).

```mermaid
flowchart TD
    Start(["Configure buildTypes"]) --> Rel["release:<br/>minify + shrink + proguard-rules.pro"]
    Rel --> Dbg["debug:<br/>no minify<br/>REPORTING_PROJECT_TOKEN empty"]
    Dbg --> Dev["dev:<br/>initWith(debug)<br/>+ '.dev' package<br/>arm64-v8a<br/>src/dev/res"]
    Dev --> Dov["devOptimized:<br/>inherits dev<br/>+ minify + shrink<br/>+ matchingFallbacks [release, debug]<br/>+ proguard-rules-dev-optimized.pro (-dontobfuscate)"]
    Dov --> End(["Variants ready"])
```

**Diagram sources**
- [app/build.gradle.kts:100-165](file://app/build.gradle.kts#L100-L165)

**Section sources**
- [app/build.gradle.kts:100-165](file://app/build.gradle.kts#L100-L165)

### Distribution Flavors
A `distribution` dimension holds two product flavors:

- `foss`: minimal, no Play libraries. This is what F-Droid reproduces and the GitHub release carries.
- `play` (default): adds `REPORTING_PROJECT_TOKEN` (PostHog token), includes `proguard-rules-play.pro`, ML Kit translate, and Play Services Auth. Code lives under `app/src/play/`; the `foss` APK contains none of it.

Because both flavors share `applicationId`, `versionCode`, and version name, they are interchangeable updates to users.

**Section sources**
- [app/build.gradle.kts:166-180](file://app/build.gradle.kts#L166-L180)
- [DEVELOPER.md:20-55](file://DEVELOPER.md#L20-L55)

### Language, Toolchain, and Build Features
- `compileOptions.sourceCompatibility` and `targetCompatibility` are set to Java 17. Readium requires desugaring, so `isCoreLibraryDesugaringEnabled = true` is enabled.
- `kotlin.compilerOptions.jvmTarget.set(JvmTarget.JVM_17)` pins the Kotlin JVM target to 17 without requiring a toolchain lookup; this lets F-Droid build the app as-is, since it runs Gradle with auto-download of toolchains disabled.
- `buildFeatures.compose = true` and `buildFeatures.buildConfig = true`.
- `androidResources.generateLocaleConfig = true` lists bundled UI languages so Android 13+ offers Liseur in per-app system language settings; the default language is declared in `res/resources.properties`.
- `lint.disable += "MissingTranslation"` suppresses translation warnings caused by a partial `values-vi` (only feature strings shipped by the fork).

AGP 9 removes the need for the standalone `kotlin-android` plugin; the top-level `build.gradle.kts` applies only the `android.application`, `kotlin-compose`, and `ksp` plugins.

**Section sources**
- [app/build.gradle.kts:181-200](file://app/build.gradle.kts#L181-L200)
- [app/build.gradle.kts:216-225](file://app/build.gradle.kts#L216-L225)
- [build.gradle.kts:1-8](file://build.gradle.kts#L1-L8)

### Packaging Rules and Reproducible Builds
Two packaging decisions protect reproducibility:

- `packaging.resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"` drops duplicate license metadata that would otherwise cause conflicts between AARs.
- `packaging.jniLibs.keepDebugSymbols += "**/*.so"` retains debug symbols embedded in prebuilt native libraries. Without this, letting AGP strip them again ties the APK bytes to whatever NDK the build machine happens to have — exactly the environment leak that breaks reproducible builds.

Additionally, `dependenciesInfo.includeInApk` and `includeInBundle` are disabled, because AGP's dependency manifest is encrypted with a Google key that nobody except Google Play can decrypt; including it prevents F-Droid from reproducing the same APK.

For `devOptimized`, `androidComponents.onVariants(...)` sets `useLegacyPackaging` for JNIs, which is needed when `abiFilters` limits the native ABI set.

**Section sources**
- [app/build.gradle.kts:200-245](file://app/build.gradle.kts#L200-L245)

### Room Schema Generation and Debug Assets
KSP is configured with `room.schemaLocation` pointing at `$projectDir/schemas`, so generated Room migration JSONs are committed alongside the source. In addition, the `debug` source set merges those same schemas into `assets`, because the migration tests read schemas through the asset manager (under Robolectric, this means the variant's merged assets). Debug-only inclusion avoids shipping a hundred kilobytes of JSON describing databases nobody will ever open on release.

**Section sources**
- [app/build.gradle.kts:225-235](file://app/build.gradle.kts#L225-L235)

### Variant ProGuard Inputs via matchingFallbacks
Each variant resolves its minification input as follows:

- `release`: `proguard-android-optimize.txt` + `proguard-rules.pro` (+ optional release signing).
- `debug`: none (minification off).
- `dev`: none (minification off, inherits debug).
- `devOptimized`: `proguard-android-optimize.txt` + `proguard-rules.pro` + `proguard-rules-dev-optimized.pro`, with `matchingFallbacks += ["release", "debug"]` so R8 can find base rules referenced by either base.

For `foss`, only the common rules apply; `proguard-rules-play.pro` is added exclusively by the `play` flavor to preserve ML Kit's reflection-discovered registrars.

**Section sources**
- [app/build.gradle.kts:100-165](file://app/build.gradle.kts#L100-L165)
- [app/proguard-rules-play.pro:1-8](file://app/proguard-rules-play.pro#L1-L8)
- [app/proguard-rules-dev-optimized.pro:1-3](file://app/proguard-rules-dev-optimized.pro#L1-L3)

### Dependency Block
Dependencies are grouped by category inside `dependencies { }`:

| Category | Dependencies | Scope |
|---|---|---|
| Compose / BOM | `compose-bom`, `compose-ui`, `compose-ui-graphics`, `compose-ui-tooling`, `compose-ui-tooling-preview`, `compose-material3`, `compose-material-icons-extended` | Common (BOM + `compose.ui.tooling` in debug) |
| Navigation 3 + navigationevent + adaptive-navigation3 | `navigation3-runtime`, `navigation3-ui`, `navigationevent-compose`, `material3-adaptive-navigation3` | Common |
| Readium shared/streamer/navigator/media-tts | `readium-shared`, `readium-streamer`, `readium-navigator`, `readium-navigator-media-tts` | Common |
| media3-session/exoplayer/datasource-okhttp | `media3-session`, `media3-exoplayer`, `media3-datasource-okhttp` | Common |
| Room | `room-runtime`, `room-ktx`, `room-compiler` (via `ksp`) | Common |
| OkHttp (+SSE) | `okhttp`, `okhttp-sse`, `mockwebserver3-junit4`, `okhttp-tls` | Common |
| Coil + androidsvg | `coil-compose`, `coil-network-okhttp`, `androidsvg` | Common |
| Work Manager | `work-runtime-ktx` | Common |
| Glance (appwidget) | `glance-appwidget`, `glance-material3` | Common |
| DataStore Preferences | `datastore-preferences` | Common |
| HTTP parsers | `jsoup`, `json` (test-only) | Common |
| Testing | `robolectric`, `mockwebserver3-junit4`, `coroutines-test`, `room-testing`, `junit`, `rhino` | Test |
| ONNX Runtime (MoxhiMT) | `onnxruntime-android` | Common (fork-only at runtime) |
| Play-only | `posthog-android`, `mlkit-translate`, `play-services-auth` | `playImplementation` |

`playImplementation` is used only for PostHog, ML Kit Translate, and Play Services Auth. All other libraries are `implementation`, so both flavors receive them. Desugaring (`desugar-jdk-libs`) is always enabled because Readium requires it.

**Section sources**
- [app/build.gradle.kts:235-360](file://app/build.gradle.kts#L235-L360)
- [gradle/libs.versions.toml:1-103](file://gradle/libs.versions.toml#L1-L103)

### Kotlin Compiler Options
- `jvmTarget = JVM_17` pins compilation target and sidesteps the toolchain auto-download lookup that F-Droid disables.
- `composeCompiler { includeSourceInformation = false; includeTraceMarkers = false }` shrinks generated composers, addressing the JVM 64 KB method limit exceeded by `ReaderScreen` after upstream growth.

**Section sources**
- [app/build.gradle.kts:14-22](file://app/build.gradle.kts#L14-L22)
- [app/build.gradle.kts:216-225](file://app/build.gradle.kts#L216-L225)

### Official Release Gate
Setting the Gradle property `officialPlayRelease=true` triggers a hard check: the environment variable `LISEUR_REPORTING_CONSENT_REVIEWED` must also equal `"true"`, otherwise configuration aborts. This gate forces reviewers to confirm applicable reporting consent requirements before publishing.

**Section sources**
- [app/build.gradle.kts:48-55](file://app/build.gradle.kts#L48-L55)

## Dependency Analysis
The following diagram shows how `gradle/libs.versions.toml` flows into the application module and which libraries are gated behind `playImplementation`.

```mermaid
graph TB
    catalog["gradle/libs.versions.toml<br/>[versions] + [libraries] + [plugins]"]
    app_cfg["app/build.gradle.kts"]
    pro_guard_play["app/proguard-rules-play.pro"]
    pro_guard_dev_opt["app/proguard-rules-dev-optimized.pro"]
    make["Makefile"]

    catalog --> app_cfg
    catalog --> app_cfg
    pro_guard_play --> app_cfg
    pro_guard_dev_opt --> app_cfg
    make --> app_cfg

    subgraph "Play-only deps"
        posthog["posthog-android"]
        mlkit["mlkit-translate"]
        playservices["play-services-auth"]
    end
    app_cfg --> posthog
    app_cfg --> mlkit
    app_cfg --> playservices
```

**Diagram sources**
- [gradle/libs.versions.toml:1-103](file://gradle/libs.versions.toml#L1-L103)
- [app/build.gradle.kts:235-360](file://app/build.gradle.kts#L235-L360)

**Section sources**
- [gradle/libs.versions.toml:1-103](file://gradle/libs.versions.toml#L1-L103)
- [app/build.gradle.kts:235-360](file://app/build.gradle.kts#L235-L360)

## Performance Considerations
- `org.gradle.configuration-cache=true` and `org.gradle.caching=true` in `gradle.properties` accelerate repeated builds.
- `org.gradle.jvmargs` allocates 3 GB heap and enables G1 periodic GC tuning for long runs.
- `dev` restricts to `arm64-v8a`, cutting roughly 45 MB from the APK compared to shipping all ABIs.
- `devOptimized` uses R8 shrinking without obfuscation to reach ~25 MB APKs suitable for slow links.
- Resource shrinking is enabled on `release` and `devOptimized`.
- `testOptions.unitTests.maxParallelForks` scales parallel unit test execution based on CPU cores.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common build-time issues and their resolutions:

| Symptom | Cause | Resolution |
|---|---|---|
| `Invalid keystore.properties` at configuration time | Missing `storeFile`, `storePassword`, `keyAlias`, or `keyPassword` | Recreate `keystore.properties` per `DEVELOPER.md` signing section |
| `Release signing keystore does not exist` | `storeFile` path points nowhere | Decode the PKCS#12 keystore into persistent user data and point `storeFile` there |
| Release builds unsigned unintentionally | `keystore.properties` absent | Generate your own PKCS#12 with `keytool` or restore from pass |
| `Could not instantiate ...Registrar` (Play build) | R8 removed ML Kit's Firebase registrars | Keep rule in `proguard-rules-play.pro` preserved (it stays committed) |
| Build fails on F-Droid due to toolchain lookup | Missing Kotlin/JDK toolchain | `jvmTarget = JVM_17` already avoids this; do not remove it |
| Locale strings flagged by lint | Partial `values-vi` | `lint.disable += "MissingTranslation"` suppresses only this warning |
| Debug builds carry reporting token | `REPORTING_PROJECT_TOKEN` should be empty in debug | Ensure `debug {}` buildType sets the field to `""` |
| APK differs across machines | Unstable NDK or dependency manifest | Keep `keepDebugSymbols += "**/*.so"` and `dependenciesInfo.includeInApk/Bundled = false` |
| `dev` app replaces production app | Wrong package name used | Install `com.chmouel.liseur.fork.dev`, not `com.chmouel.liseur.fork` |

Signing recovery steps (from `DEVELOPER.md`): decode the PKCS#12 keystore from `pass` into a persistent directory, write `keystore.properties` referencing it, and run `./gradlew assembleFossRelease` to verify. If the keystore disappears, re-run the same setup; `hack/release` will prompt recovery automatically.

**Section sources**
- [app/build.gradle.kts:23-78](file://app/build.gradle.kts#L23-L78)
- [app/proguard-rules-play.pro:1-8](file://app/proguard-rules-play.pro#L1-L8)
- [DEVELOPER.md:95-140](file://DEVELOPER.md#L95-L140)

## Conclusion
Liseur's Gradle build is compact but explicit: a single module, a centrally-managed repository policy, a comprehensive `app/build.gradle.kts` covering signing, build types, flavors, packaging, schema generation, and Kotlin/Compose configuration, plus a fully-pinned version catalog. The design favors reproducibility (centralized repos, disabled dependency manifest, explicit ABI filters, kept debug symbols) and safety (mandatory reporting-consent review for official Play releases, optional signing, clear errors when keystores are missing).

Known gaps worth noting explicitly:
- There is no CI-specific build file beyond Gradle invocations; CI relies on standard `./gradlew` commands and external workflows.
- Signing is entirely manual via `keystore.properties` plus `pass`; there is no automated sign store integration.
- Publishing `officialPlayRelease=true` requires the reviewer to set `LISEUR_REPORTING_CONSENT_REVIEWED=true` beforehand.

[No sources needed since this section summarizes without analyzing specific files]

## Appendices

### Gradle Commands Reference
From `DEVELOPER.md` and `Makefile`:

- `./gradlew assemblePlayDebug` — debug APK with Gemini and ML Kit (Play flavor).
- `./gradlew assembleFossRelease` — minified release APK for F-Droid / GitHub.
- `./gradlew bundlePlayRelease` — minified release AAB for Google Play only.

APK output locations (relative to repository root):
- `app/build/outputs/apk/{foss,play}/{debug,dev,release}/`
- `app/build/outputs/apk/{foss,play}/dev/app-{foss,play}-dev.apk`
- `app/build/outputs/apk/{foss,play}/devOptimized/app-{foss,play}-devOptimized.apk`
- Bundle: `app/build/outputs/bundle/playRelease/`

Additional Makefile targets: `make build`, `make build-all`, `make release-apk`, `make bundle`, `make test`, `make test-fast`, `make lint`, `make check`, `make clean`.

**Section sources**
- [DEVELOPER.md:20-55](file://DEVELOPER.md#L20-L55)
- [Makefile:1-200](file://Makefile#L1-L200)

### Version Catalog Reference Table
| Property | Value | Notes |
|---|---|---|
| `agp` | 9.5.3 | Android Gradle Plugin; built-in Kotlin support means `kotlin-android` is not used |
| `kotlinComposePlugin` | 2.4.21 | Compose compiler plugin; standalone `kotlin-android` is unnecessary |
| `composeBom` | 2026.11.01 | Aligns all Compose artifact versions |
| `readium` | 3.4.0 | Shared, streamer, navigator, navigator-media-tts |
| `media3` | 1.11.0 | Pinned to what `readium-navigator-media-tts` was built against |
| `room` | 2.8.5 | runtime, ktx, compiler (KSP) |
| `coil` | 3.6.3 | coil-compose + coil-network-okhttp |
| `okhttp` | 5.5.1 | okhttp + okhttp-sse; also powers mockwebserver + okhttp-tls |
| `work` | 2.12.0 | work-runtime-ktx |
| `glance` | 1.2.0 | glance-appwidget + glance-material3 |
| `onnxruntime` | 1.32.0 | Fork-only: on-device MoxhiMT model inference |

AGP/Kotlin compatibility: AGP 9.x integrates with Kotlin natively, so the `kotlin-compose` plugin is still required and the standalone `kotlin-android` plugin is neither used nor permitted. The pinned `jvmTarget = JVM_17` matches the source/target Java version and requires no extra toolchain, keeping F-Droid builds working out of the box.

**Section sources**
- [gradle/libs.versions.toml:1-103](file://gradle/libs.versions.toml#L1-L103)
- [build.gradle.kts:1-8](file://build.gradle.kts#L1-L8)

### Signing Flow Summary
1. Retrieve PKCS#12 keystore from `pass` (`android/liseur.keystore.p12`, password, alias).
2. Decode it to persistent user data (e.g. `~/.local/share/liseur/signing/release.p12`).
3. Write `keystore.properties` referencing `storeFile`, `storePassword`, `keyAlias`, `keyPassword`.
4. Run the release command; Gradle validates and enables v3 signing lineage automatically.
5. Verify signatures with `apksigner verify --print-certs` before publishing.

If `keystore.properties` is missing, the release build type stays unsigned rather than failing, which is how CI and F-Droid build safely without secrets.

**Section sources**
- [DEVELOPER.md:95-140](file://DEVELOPER.md#L95-L140)
- [app/build.gradle.kts:23-78](file://app/build.gradle.kts#L23-L78)

### My Changes (Fork Governance) Highlights
- Rule 10 fixes the fork identity: `applicationId = "com.chmouel.liseur.fork"`, namespace `com.chmouel.liseur`, display name `My Liseur` (dev: `My Liseur (dev)`).
- The signing rule mandates using the dedicated `liseur-fork` alias and SHA-256 fingerprint; do not create a new key or upload an unsigned release.
- Rule 7 documents the recommended daily workflow: rebuild the exact dev flavor, run targeted unit tests, and keep Play/Foss test suites sequential to avoid parallel KSP schema writes.

**Section sources**
- [MY_CHANGES.md:1-25](file://MY_CHANGES.md#L1-L25)
- [MY_CHANGES.md:35-45](file://MY_CHANGES.md#L35-L45)