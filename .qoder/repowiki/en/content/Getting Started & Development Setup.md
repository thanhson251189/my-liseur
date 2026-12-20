# Getting Started & Development Setup

<cite>
**Referenced Files in This Document **
- [Makefile](file://Makefile)
- [settings.gradle.kts](file://settings.gradle.kts)
- [app/build.gradle.kts](file://app/build.gradle.kts)
- [DEVELOPER.md](file://DEVELOPER.md)
- [hack/README.md](file://hack/README.md)
- [hack/lib/device.sh](file://hack/lib/device.sh)
- [gradle/wrapper/gradle-wrapper.properties](file://gradle/wrapper/gradle-wrapper.properties)
</cite>

## Table of Contents

1. [Introduction](#introduction)
2. [Project Structure](#project-structure)
3. [Core Build Components](#core-build-components)
4. [Architecture Overview](#architecture-overview)
5. [Detailed Component Analysis](#detailed-component-analysis)
6. [Dependency Analysis](#dependency-analysis)
7. [Performance Considerations](#performance-considerations)
8. [Troubleshooting Guide](#troubleshooting-guide)
9. [Conclusion](#conclusion)

## Introduction

Liseur is a Play Store and F-Droid Android reading application built with Kotlin, Compose, Readium, Room, and Media3. A developer works on a single `:app` module, selects a distribution flavor, and picks a build type that determines the APK name, signing behavior, R8 minification, and package identity on the device.

The repository provides three supported development workflows:

- Command-line builds driven by `make` and Gradle.
- Android Studio, using the same Gradle configuration.
- Optional helper scripts under `hack/`.

This guide focuses on command-line setup and the make targets you actually run during iteration. It does not require any hidden toolchain outside the ones declared in this project.

## Project Structure

| Path | Responsibility |
| --- | --- |
| `app/` | Single Android application module. Source sets include `main`, optional flavor source sets such as `play` and `foss`, debug or dev-specific resources, unit tests, and exported Room schemas. |
| `app/src/play` | Play-only code, including Google Drive-related sources and Play ProGuard rules. |
| `app/src/foss` | F-Droid-only replacements for features that are not allowed in F-Droid builds. |
| `app/src/dev` | Dev-side-by-side resources, including a dev icon and resource overrides. |
| `settings.gradle.kts` | Declares repository root plugins and the single `:app` module. |
| `build.gradle.kts` | Root-level plugin management; app settings live in `app/build.gradle.kts`. |
| `gradle/libs.versions.toml` | Central version catalog used by the Gradle `libs.*` extensions. |
| `gradle/wrapper/gradle-wrapper.properties` | Pins Gradle 9.9.3 and its checksum. |
| `Makefile` | Device workflow entry point for install, launch, locale switching, logs, screenshots, release metadata tasks, and side-by-side development installs. |
| `DEVELOPER.md` | Official developer reference describing JDK requirements, gradle commands, flavors, signing, and release policy. |
| `hack/` | Developer utilities that are wrapped by `make` but not required to compile the app. |

```mermaid
graph TB
    root["Repository Root"]
    settings["settings.gradle.kts<br/>declares :app"]
    appGradle["app/build.gradle.kts<br/>modules, flavors,<br/>build types, dependencies"]
    gradleWrapper["gradle wrapper properties<br/>Gradle 9.9.3"]
    makefile["Makefile<br/>device and build targets"]
    devDoc["DEVELOPER.md<br/>JDK and build rules"]
    hackReadme["hack/README.md<br/>optional helpers"]
    deviceLib["hack/lib/device.sh<br/>UI automation helpers"]
    mainSources["app/src/main"]
    playSources["app/src/play"]
    fossSources["app/src/foss"]
    devRes["app/src/dev/res"]
    testSources["app/src/test"]

    root --> settings
    root --> makefile
    root --> devDoc
    root --> hackReadme
    settings --> appGradle
    appGradle --> mainSources
    appGradle --> playSources
    appGradle --> fossSources
    appGradle --> devRes
    appGradle --> testSources
    root --> gradleWrapper
    makefile --> appGradle
    makefile --> deviceLib
```

**Diagram sources **
- [settings.gradle.kts:1-18](file://settings.gradle.kts#L1-L18)
- [app/build.gradle.kts:1-120](file://app/build.gradle.kts#L1-L120)
- [Makefile:1-40](file://Makefile#L1-L40)
- [DEVELOPER.md:1-40](file://DEVELOPER.md#L1-L40)
- [hack/README.md:1-30](file://hack/README.md#L1-L30)

**Section sources**
- [settings.gradle.kts:1-18](file://settings.gradle.kts#L1-L18)
- [app/build.gradle.kts:1-120](file://app/build.gradle.kts#L1-L120)
- [Makefile:1-40](file://Makefile#L1-L40)
- [DEVELOPER.md:1-40](file://DEVELOPER.md#L1-L40)

## Core Build Components

### Java and Android SDK requirements

The project requires:

| Requirement | Version or value | Location |
| --- | --- | --- |
| JDK | 17 or newer | `DEVELOPER.md` build instructions |
| Compile target | `JavaVersion.VERSION_17` | `app/build.gradle.kts` `compileOptions` |
| Kotlin JVM target | `JvmTarget.JVM_17` | `app/build.gradle.kts` `kotlin.compilerOptions` |
| Android compile SDK | 37 | `app/build.gradle.kts` `compileSdk` |
| Minimum Android API | 26 | `app/build.gradle.kts` `defaultConfig.minSdk` |
| Target Android API | 37 | `app/build.gradle.kts` `defaultConfig.targetSdk` |
| Gradle wrapper | 9.9.3 | `gradle/wrapper/gradle-wrapper.properties` |

Use the repository wrapper instead of a system-wide Gradle installation:

```bash
./gradlew assemblePlayDebug
./gradlew assembleFossRelease
./gradlew bundlePlayRelease
```

For contributors who prefer IDE integration, open the project root rather than the `app` directory. Android Studio should read the same `settings.gradle.kts`, use `compileSdk 37`, Kotlin JVM 17, and the pinned Gradle wrapper.

**Section sources**
- [DEVELOPER.md:10-25](file://DEVELOPER.md#L10-L25)
- [app/build.gradle.kts:1-25](file://app/build.gradle.kts#L1-L25)
- [app/build.gradle.kts:120-165](file://app/build.gradle.kts#L120-L165)
- [app/build.gradle.kts:225-250](file://app/build.gradle.kts#L225-L250)
- [gradle/wrapper/gradle-wrapper.properties:1-10](file://gradle/wrapper/gradle-wrapper.properties#L1-L10)

### Gradle module layout

The root build file declares exactly one module:

| Setting | Value | Effect |
| --- | --- | --- |
| `rootProject.name` | `Liseur` | Makes `:liseur` resolve the top-level Gradle project where needed. |
| `include(":app")` | Yes | Compiles only the single Android application module. |
| Repository policy | `FAIL_ON_PROJECT_REPOS` | Forces dependency repositories into `settings.gradle.kts` and `gradle/libs.versions.toml`. |

Do not add another module unless you also register it explicitly. Any other Gradle task must still be executed against `:app` or through a make target.

```mermaid
graph LR
    gradle["Gradle root"]
    settings["settings.gradle.kts"]
    moduleApp[":app"]
    variants["Flavor × Build Type variants"]
    debug["debug"]
    dev["dev"]
    devOptimized["devOptimized"]
    release["release"]
    flavors["distribution dimension:<br/>play, foss"]

    gradle --> settings
    settings --> moduleApp
    moduleApp --> variants
    variants --> debug
    variants --> dev
    variants --> devOptimized
    variants --> release
    variants --> flavors
```

**Diagram sources **
- [settings.gradle.kts:14-18](file://settings.gradle.kts#L14-L18)
- [app/build.gradle.kts:120-190](file://app/build.gradle.kts#L120-L190)

**Section sources**
- [settings.gradle.kts:1-18](file://settings.gradle.kts#L1-L18)

### Key Makefile targets

The makefile wraps Gradle and ADB calls. The most useful developer targets are:

| Target | What it builds or does |
| --- | --- |
| `make help` | Prints every available target and variable. |
| `make build` | Runs `assemble{Flavor}Debug`. Default flavor is `play`. |
| `make build-all` | Builds both `foss` and `play` debug packages. |
| `make install` | Builds the debug flavor APK and reinstalls it. |
| `make run-bg` | Starts the emulator if needed, waits for boot, installs, optionally sets an app locale, and launches `MainActivity`. |
| `make run` | Same as `run-bg`, then opens `scrcpy`. |
| `make reset` | Runs `run-bg` and seeds demo books through a helper script. |
| `make release-apk` | Builds the signed F-Droid/GitHub `foss` release. |
| `make bundle` | Builds the Google Play AAB. |
| `make test` | Runs F-Droid and Play unit tests. |
| `make test-fast` | Runs Play unit tests once. |
| `make lint` | Runs lint for `foss` and `play` debug builds. |
| `make check` | Runs tests, lint, `build-all`, and release validation. |
| `make dev` | Builds `app-{flavor}-dev.apk`, which coexists with production Liseur. |
| `make dev-install` | Installs the dev APK beside production. |
| `make dev-run` | Installs and starts the dev app. |
| `make dev-optimized` | Builds the `devOptimized` variant with R8 shrinking. |
| `make dev-optimized-install` | Builds and installs the optimized dev APK. |
| `make dev-uninstall` | Removes only the dev app package. |
| `make dev-logcat` | Streams `logcat` for the currently running dev process ID. |
| `make dev-clear` | Wipes dev data and Android backup without rebuilding. |
| `make dev-reset` | Uninstalls, rebuilds, installs, and launches dev from scratch. |
| `make emulator` | Validates and starts the configured AVD. |
| `make clean` | Runs `./gradlew clean`. |

Important variables:

| Variable | Default | Purpose |
| --- | --- | --- |
| `FLAVOR` | `play` | Selects `play` or `foss`. |
| `AVD` | `liseur_phone_api36` | Emulator profile used by `make emulator`. |
| `SERIAL` | `emulator-5554` | ADB device selector for emulator scenarios. |
| `PHONE` | First attached physical device excluding emulators | Target for dev targets. |
| `LOCALE` | empty | Sets app language when installing or launching. |

```mermaid
flowchart TD
    start(["Developer enters make target"]) --> choose{"Which goal?"}
    choose -->|"build, install, run"| prod["Build and install production package"]
    choose -->|"dev* targets"| devVariant["Build and install com.chmouel.liseur.dev"]
    choose -->|"test, lint, check"| analysis["Compile unit tests and run static checks"]
    choose -->|"e2e, screenshots, ai-stub"| tools["Run optional device or automation tooling"]
    prod --> appDebug["assemble{Flavor}Debug"]
    devVariant --> appDev["assemble{Flavor}Dev or DevOptimized"]
    appDebug --> adbInstall["adb install -r"]
    appDev --> adbInstall
    adbInstall --> deviceActions{"Physical device or emulator?"}
    deviceActions -->|"run or dev-run"| launch["am start activity"]
    deviceActions -->|"only dev targets"| failOrStart["Fail if no physical device,<br/>then launch via PHONE serial"]
    failOrStart --> launch
    launch --> end(["Application runs on device"])
```

**Diagram sources **
- [Makefile:40-100](file://Makefile#L40-L100)
- [Makefile:215-280](file://Makefile#L215-L280)

**Section sources**
- [Makefile:1-40](file://Makefile#L1-L40)
- [Makefile:40-100](file://Makefile#L40-L100)
- [Makefile:215-330](file://Makefile#L215-L330)

### Product flavors

The build uses a single `distribution` flavor dimension:

| Flavor | Behavior |
| --- | --- |
| `play` | Default flavor. Adds PostHog, Play Services AuthorizationClient, ML Kit translation, and Play ProGuard rules. Declared under `app/src/play`. |
| `foss` | Removes Play-only code and replaces sensitive functionality with safe stubs. Used by F-Droid and the GitHub release. |

Both flavors share the same `applicationId`, `versionCode`, `versionName`, namespace, and signing key by default. That means they cannot be installed side by side; replacing one with the other preserves nothing except what survives a normal app upgrade.

Build output locations follow the pattern:

```
app/build/outputs/apk/{foss,play}/{debug,dev,release}/
app/build/outputs/bundle/playRelease/
```

**Section sources**
- [app/build.gradle.kts:165-190](file://app/build.gradle.kts#L165-L190)
- [DEVELOPER.md:10-40](file://DEVELOPER.md#L10-L40)
- [Makefile:1-40](file://Makefile#L1-L40)

### Build types

| Build type | Debug signing | Minify | Package suffix | Intended use |
| --- | --- | --- | --- | --- |
| `debug` | Yes, platform debug key | No | none | Production-package debug build. Overwrites installed Liseur. |
| `dev` | Inherited from `debug` | No | `.dev` | Co-installed side-by-side work-in-progress. |
| `devOptimized` | Inherited from `dev` | Yes, without obfuscation | none | Side-by-side build whose size is closer to a real APK. |
| `release` | Only if `keystore.properties` exists | Yes | none | Distribution artifact. |

The `dev` type inherits from `debug`, adds an `applicationIdSuffix` of `.dev`, a `versionNameSuffix` of `-dev`, and limits native ABIs to `arm64-v8a`. The resulting package name is `com.chmouel.liseur.dev`, with its own Room database, DataStore preferences, SAF grants, and server device keys.

The `devOptimized` type inherits from `dev` and applies R8 shrinking plus compressed native libraries. Its final artifact path includes `devOptimized`, making it distinct even though its runtime package stays `com.chmouel.liseur.dev`.

**Section sources**
- [app/build.gradle.kts:115-200](file://app/build.gradle.kts#L115-L200)

## Architecture Overview

The runtime package structure matters more than the filesystem layout for day-to-day development.

```mermaid
graph TB
    subgraph "Production App"
        prodPackage["com.chmouel.liseur"]
        prodDatabase["Room database"]
        prodDatastore["DataStore"]
        prodSAF["SAF tree grant"]
    end

    subgraph "Dev Side-by-Side App"
        devPackage["com.chmouel.liseur.dev"]
        devDatabase["Separate Room database"]
        devDatastore["Separate DataStore"]
        devSAF["Separate SAF tree grant"]
    end

    subgraph "Build Output"
        debugApk["app-play-debug.apk"]
        devApk["app-play-dev.apk"]
        devOptApk["app-play-devOptimized.apk"]
        releaseApk["app-foss-release.apk"]
    end

    debugApk --> prodPackage
    releaseApk --> prodPackage
    devApk --> devPackage
    devOptApk --> devPackage
    prodPackage --> prodDatabase
    prodPackage --> prodDatastore
    prodPackage --> prodSAF
    devPackage --> devDatabase
    devPackage --> devDatastore
    devPackage --> devSAF
```

**Diagram sources **
- [app/build.gradle.kts:90-200](file://app/build.gradle.kts#L90-L200)
- [Makefile:10-30](file://Makefile#L10-L30)

**Section sources**
- [app/build.gradle.kts:90-200](file://app/build.gradle.kts#L90-L200)
- [Makefile:10-30](file://Makefile#L10-L30)

## Detailed Component Analysis

### Application package identity and why `dev` needs its own suffix

The module’s base namespace is `com.chmouel.liseur`. The production `applicationId` defaults to the same package for the `foss` and `play` debug builds. Because both share this ID, building and installing a debug APK replaces any previously installed production package and can destroy local state such as reading positions, highlights, notes, sessions, and SAF permissions.

Setting `applicationIdSuffix = ".dev"` changes the fully qualified package to `com.chmouel.liseur.dev` while keeping the Java/Kotlin namespace unchanged. The Android package manager treats it as a separate application:

- Different launcher icon.
- Separate `data/data/com.chmouel.liseur.dev` storage.
- Separate Room database.
- Separate DataStore.
- Separate SAF tree grant.
- Separate device token and server pairing state.

That isolation is precisely why the makefile defines explicit components such as:

| Concept | Value or derivation |
| --- | --- |
| Production package | `com.chmouel.liseur` |
| Development package | `com.chmouel.liseur.dev` |
| Development component name | `com.chmouel.liseur.dev/com.chmouel.liseur.MainActivity` |

The full component name is required because relative component names like `.MainActivity` are resolved against `applicationId`. The `dev` package no longer equals the class namespace, so the relative form fails at launch.

```mermaid
flowchart TD
    setApplicationId["Default applicationId = com.chmouel.liseur.fork"]
    debugBuild["debug / foss / play builds"]
    devType["buildType dev"]
    suffix["applicationIdSuffix .dev"]
    devFinal["Application ID becomes com.chmouel.liseur.fork.dev"]
    phonePackageManager["Android package manager"]
    isolatedState["Own database, DataStore, SAF grant, device identity"]

    setApplicationId --> debugBuild
    setApplicationId --> devType
    devType --> suffix
    debugBuild --> phonePackageManager
    suffix --> devFinal
    devFinal --> phonePackageManager
    phonePackageManager --> isolatedState
```

**Diagram sources **
- [app/build.gradle.kts:90-170](file://app/build.gradle.kts#L90-L170)
- [Makefile:10-30](file://Makefile#L10-L30)

**Section sources**
- [app/build.gradle.kts:90-170](file://app/build.gradle.kts#L90-L170)
- [Makefile:10-30](file://Makefile#L10-L30)

### Signing configuration for release builds

Release signing is opt-in. If `keystore.properties` is absent, the release build type remains unsigned instead of failing. That allows CI and contributors to produce release outputs without committing secrets.

When present, the properties object validates:

1. `storeFile` points to an existing file.
2. `storePassword` is present.
3. `keyAlias` is present.
4. `keyPassword` is present.
5. The keystore file itself exists before the signing block is configured.

The generated signing block enables V3 signature scheme. V3 signature records preserve signing lineage, so the key can be rotated later while Android continues to accept updates from the new key over older releases.

Reference material points to the user’s persistent `signing_dir` rather than `/tmp`:

| Property | Meaning |
| --- | --- |
| `storeFile` | Absolute path to decoded PKCS#12 keystore. |
| `storePassword` | Keystore password. |
| `keyAlias` | Key alias inside the keystore. |
| `keyPassword` | Private key password. |

A developer generating their own key will get a separate signature. Installing that over the official app will cause signature mismatch failures, so the generated key is primarily useful for local development or private forks—not for releasing under the published `applicationId`.

**Section sources**
- [app/build.gradle.kts:26-115](file://app/build.gradle.kts#L26-L115)
- [DEVELOPER.md:45-120](file://DEVELOPER.md#L45-L120)

### Device workflow and log inspection

The `dev` family of targets assumes a real device. The logic rejects:

- No attached device.
- An emulator selected through `PHONE=`.

After `dev-run`, you can inspect logs with:

```bash
make dev-logcat
```

This target finds the current PID of `com.chmouel.liseur.dev` and streams `--pid=PID` output. Log filtering by process ID is used because Liesel produces many tag prefixes; only the PID guarantees you see logs belonging to the specific installed build and not to a sibling installation.

To clear installed dev state without rebuilding:

```bash
make dev-clear
```

If `pm clear` lacks permission on the active device build, the target falls back to `run-as`, empties the app’s data directory, removes Android-managed external data, and wipes Android Backup transport data for that package.

To reset from first launch:

```bash
make dev-reset
```

That uninstall-and-reinstall flow is deliberately the way to wipe storage, because `pm clear` is sometimes blocked while `uninstall` + `install -r` always establishes a fresh sandbox.

**Section sources**
- [Makefile:215-330](file://Makefile#L215-L330)

### Locale handling

Most device make targets support a `LOCALE` environment variable. For production-style targets, the locale is applied to `com.chmouel.liseur`. For dev targets, it is applied to `com.chmouel.liseur.dev`.

If the terminal is interactive and `gum` is available, `make locale` and `make dev-locale` may offer a list of supported app languages instead of requiring a manual code.

Supported values shown in those targets include codes such as `cs`, `de`, `en`, `es`, `fr`, `it`, `pt-BR`, `ru`, and `zh-Hans`, or a reset-to-system-default choice.

**Section sources**
- [Makefile:180-215](file://Makefile#L180-L215)
- [Makefile:245-290](file://Makefile#L245-L290)

### Hack utilities as optional helpers

Scripts under `hack/` improve workflow speed but are not build prerequisites. `hack/README.md` documents them, and several have make wrappers. Representative examples include:

| Script | Role | Required for compilation? |
| --- | --- | --- |
| `lib/demo-books.sh` | Demo book list and shared download/push/grant helpers. | No. Sourced by higher-level tools. |
| `lib/device.sh` | uiautomator-based UI automation, node search, tap coordinates, settings switch queries. | No. Used by e2e and screenshot flows. |
| `reset-books` | Clears app storage and reseeds a demo library. | No. Backed by `make reset`. |
| `screenshots` | Captures store and README screenshots after seeding test content. | No. Backed by `make screenshots`. |
| `ai-stub` | Fake OpenAI-compatible endpoint for testing AI features locally. | No. Backed by `make ai-stub`. |
| `install` and `install-release` | Install over a released signature or a signed release artifact. | No. Requires a matching release signing key. |
| `release`, `prune-prereleases`, `verify-fdroid-tags` | Release packaging, retention cleanup, and F-Droid tag policy checks. | No. Part of the release workflow. |
| `store-status` | Reports publication status across GitHub, F-Droid, and Google Play tracks. | No. Convenience reporting. |
| `brand`, `shelf-textures`, `feature-graphic-font`, `store-images` | Asset generation and validation. | No. Used by branding and release preparation. |

Developers can safely ignore these scripts until they need UI automation, reproducible screenshots, release publishing, or offline AI feature testing. They complement Gradle but do not participate in module compilation.

**Section sources**
- [hack/README.md:1-147](file://hack/README.md#L1-L147)
- [hack/lib/device.sh:1-60](file://hack/lib/device.sh#L1-L60)
- [hack/lib/demo-books.sh:1-60](file://hack/lib/demo-books.sh#L1-L60)

## Dependency Analysis

```mermaid
graph LR
    settings["settings.gradle.kts"]
    appGradle["app/build.gradle.kts"]
    versions["gradle/libs.versions.toml"]
    composePlugins["KSP, Compose, AGP plugins"]
    roomRuntime["Room runtime and KSP compiler"]
    media3["Media3 ExoPlayer and Session"]
    composeUi["Compose UI, Material3, Navigation 3"]
    network["OkHttp and JSoup"]
    datastore["AndroidX DataStore"]
    devices["Device files and document APIs"]

    settings --> appGradle
    appGradle --> versions
    appGradle --> composePlugins
    appGradle --> roomRuntime
    appGradle --> media3
    appGradle --> composeUi
    appGradle --> network
    appGradle --> datastore
    appGradle --> devices
```

**Diagram sources **
- [settings.gradle.kts:14-18](file://settings.gradle.kts#L14-L18)
- [app/build.gradle.kts:200-360](file://app/build.gradle.kts#L200-L360)

Key implementation implications for developers:

- Kotlin uses JVM 17. If your JDK is older, `./gradlew` will report a toolchain or target mismatch before Gradle touches source code.
- Room schema generation runs through KSP and writes JSON under `app/schemas`. Add or update models, then regenerate schemas before running migration-oriented tests.
- Play-only dependencies such as PostHog, ML Kit translation, and Google Play Services AuthorizationClient belong to the `playImplementation` configuration. Do not move them to plain `implementation` unless the F-Droid variant has a deliberate replacement.
- Test-only configurations use MockWebServer, Robolectric, and in-process Room. These run independently per unit test suite and split across cores based on detected CPU count.

**Section sources**
- [app/build.gradle.kts:200-360](file://app/build.gradle.kts#L200-L360)

## Performance Considerations

Use the optimized dev variant when transfer time is the bottleneck rather than debug symbol fidelity.

| Variant | Minify | Native ABI filter | Relative size characteristic |
| --- | --- | --- | --- |
| `dev` | No | `arm64-v8a` only | Faster edit/debug iteration. |
| `devOptimized` | Yes | Same as `dev` | Closer to release APK size for slow link transfers. |
| `release` | Yes | Configured by flavor/product | Smallest shipped artifact. |

Other relevant characteristics:

- The dev build disables R8 because debuggable behavior is the goal.
- `devOptimized` enables minification and resource shrinking without enabling the `release` base build type. Keeping it separate preserves byte-for-byte F-Droid reproducibility of the actual release variant.
- Tests set `isReturnDefaultValues = true` and enable Android resources so unit tests invoking `android.util.Log` do not throw.
- Unit tests run with parallelism capped at half the available processors, subject to a minimum fork count of 1.
- JNI debug symbols are kept in packaged artifacts through AGP legacy packaging for `devOptimized`, while other packaging decisions keep F-Droid reproducible by excluding encrypted dependency manifests.

Practical guidance:

1. Start with `make dev` or `make dev-install` during screen editing.
2. Use `make dev-optimized` when debugging whether a change affects APK size, R8 behavior, or memory layout near release conditions.
3. Keep production debug builds unminified for ordinary device troubleshooting.
4. Reserve `make build-all` for pre-commit verification, because it exercises two flavors.

**Section sources**
- [app/build.gradle.kts:115-200](file://app/build.gradle.kts#L115-L200)
- [app/build.gradle.kts:200-260](file://app/build.gradle.kts#L200-L260)
- [Makefile:215-290](file://Makefile#L215-L290)

## Troubleshooting Guide

### Wrapper failed due to permissions or missing executable

On some clones, Git checked out the wrapper with restricted bits. Regenerate or restore executable mode from the repository version. Then call:

```bash
chmod +x ./gradlew ./gradlew.bat
./gradlew assemblePlayDebug
```

If the wrapper downloads a newer or different Gradle, verify `distributionUrl` and `distributionSha256Sum` in `gradle/wrapper/gradle-wrapper.properties`. Mismatched hashes trigger validation failures before Gradle begins building.

**Section sources**
- [gradle/wrapper/gradle-wrapper.properties:1-10](file://gradle/wrapper/gradle-wrapper.properties#L1-L10)

### Missing Android SDK or SDK Platform 37

Errors mentioning `compileSdk`, `ANDROID_HOME`, `sdk.dir`, or `build-tools` indicate that Android Studio did not sync the project SDK, or the CLI environment lacks `platform-tools` and API level 37.

Resolve this by:

- Installing Android SDK Platform 37 in Android Studio.
- Ensuring `platform-tools` contains `adb`.
- Leaving `ANDROID_SDK_ROOT` unset so the `Makefile` falls back to `ANDROID_HOME` or `local.properties`, or setting it explicitly.

The makefile resolves `ADB` from `${SDK_DIR}/platform-tools/adb`; otherwise it delegates to system `adb`. The emulator path follows the same hierarchy.

**Section sources**
- [Makefile:1-10](file://Makefile#L1-L10)
- [DEVELOPER.md:10-20](file://DEVELOPER.md#L10-L20)
- [app/build.gradle.kts:70-85](file://app/build.gradle.kts#L70-L85)

### JVM memory errors or toolchain failures

Kotlin JVM target is fixed at 17 and Gradle is pinned to 9.9.3. Common fixes are:

- Set `JAVA_HOME` to JDK 17 or newer.
- Run `./gradlew --stop` if a background daemon holds an older JDK.
- Increase Gradle heap only when reports mention OOM under large task graphs, not as a substitute for a compatible JDK.
- Avoid requesting an automatic toolchain download when using F-Droid build environments; the module pins `JvmTarget.JVM_17` specifically to avoid that lookup.

**Section sources**
- [app/build.gradle.kts:70-85](file://app/build.gradle.kts#L70-L85)
- [app/build.gradle.kts:225-240](file://app/build.gradle.kts#L225-L240)
- [gradle/wrapper/gradle-wrapper.properties:1-10](file://gradle/wrapper/gradle-wrapper.properties#L1-L10)

### `versionCode` mismatch between debug, release, and dev variants

The `defaultConfig` declares one `versionCode`. Flavors share it. If you modify `versionCode`, treat it as a public artifact evolution:

- Bumping `versionCode` is required whenever the installed application package must be recognized as an update rather than rejected by the package manager.
- The makefile `release` target enforces `VERSION` to be `patch` or `minor` before dispatching the GitHub release workflow.
- The release script checks F-Droid tags and release-allocation policies through `verify-release-tools`.
- The build config embeds a fork build number intended for self-update comparisons, separate from the standard `versionCode`.
- Never bump `versionCode` for changes that only affect debug logging or transient resource differences.

For the dev side-by-side variant, remember that `versionNameSuffix` makes it appear as `-dev` in package metadata, but package identity comes from `applicationIdSuffix`, not version numbers. Two apps with the same `applicationId` cannot coexist; two apps with different IDs can.

**Section sources**
- [app/build.gradle.kts:90-120](file://app/build.gradle.kts#L90-L120)
- [Makefile:40-120](file://Makefile#L40-L120)

### Dev targets reject an emulator

The `dev-phone` rule exits with an error when:

- No device appears as attached.
- `PHONE=` names something beginning with `emulator-`.

The reason is that `dev-*` targets are designed to test changes on a real installation next to a working production Liseur. To continue, connect a USB or Wi-Fi physical device and let `make` select the first non-emulator device through `PHONE=`.

**Section sources**
- [Makefile:215-230](file://Makefile#L215-L230)

### `make dev-logcat` says the package is not running

The target uses `pidof` on the dev package. If it returns nothing, it asks you to launch the app first:

```bash
make dev-run
make dev-logcat
```

Because Liseur logs under multiple tags, filtering by process ID avoids noise from the production build or any other installed package.

**Section sources**
- [Makefile:305-325](file://Makefile#L305-L325)

### Uninstall vs package-not-found

Uninstalling a package that is not present is harmless. However, `make dev-reset` treats a refusal to uninstall as a real failure, because reinstalling over a package with stale data would defeat the purpose of resetting. Use `make dev-clear` if you only need to wipe data and keep the existing binary.

**Section sources**
- [Makefile:285-305](file://Makefile#L285-L305)

## Conclusion

For everyday development, start with:

- JDK 17+, Android SDK Platform 37, and the Gradle 9.9.3 wrapper.
- `make build`, `make install`, or `make run` for the production package.
- `make dev`, `make dev-install`, and `make dev-run` when your change must not touch the production library.
- `make dev-logcat` to trace logs for the currently installed dev application.
- `make dev-uninstall`, `make dev-clear`, or `make dev-reset` to manage side-by-side state.
- `make help` as the authoritative summary of available targets.

Keep production `debug` and `release` behaviors untouched. Put Play-only code behind `playImplementation`, keep F-Droid code free of Play dependencies, and use the `dev` build type whenever you want to iterate without losing a reader's shelf. Once setup works, follow the referenced release signing and architecture sections before touching distribution packaging.