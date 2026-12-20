# Flavors, Security Boundaries & Dependency Matrix

<cite>
**Referenced Files in This Document **
- [app/build.gradle.kts](file://app/build.gradle.kts)
- [gradle/libs.versions.toml](file://gradle/libs.versions.toml)
- [DEVELOPER.md](file://DEVELOPER.md)
- [docs/POSTHOG.md](file://docs/POSTHOG.md)
- [docs/SERVER_CAPABILITIES.md](file://docs/SERVER_CAPABILITIES.md)
- [app/src/play/kotlin/com/chmouel/liseur/insights/FlavorUsageReporting.kt](file://app/src/play/kotlin/com/chmouel/liseur/insights/FlavorUsageReporting.kt)
- [app/src/foss/kotlin/com/chmouel/liseur/translate/TranslateFeatureFactory.kt](file://app/src/foss/kotlin/com/chmouel/liseur/translate/TranslateFeatureFactory.kt)
- [app/proguard-rules.pro](file://app/proguard-rules.pro)
- [app/proguard-rules-play.pro](file://app/proguard-rules-play.pro)
- [app/proguard-rules-dev-optimized.pro](file://app/proguard-rules-dev-optimized.pro)
- [app/src/main/kotlin/com/chmouel/liseur/data/security/SecretCipher.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/security/SecretCipher.kt)
- [app/src/main/kotlin/com/chmouel/liseur/data/library/BackupEncryption.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/library/BackupEncryption.kt)
</cite>

## Table of Contents

1. Introduction
2. Project Structure and Flavor Dimensions
3. Capability Matrix
4. Build Configuration and Versioning Rules
5. Telemetry Opt-in Gates
6. Encryption and Credentials Boundaries
7. ProGuard and R8 Roles
8. Migration Checklist for Optional Integrations
9. Troubleshooting Guide
10. Conclusion

## Introduction

Liseur exposes two distribution flavors plus an internal debug build variant: `foss` for F-Droid and GitHub, `play` for Google Play, and a separate `dev`/`devOptimized` installation used for side-by-side testing. The matrix determines which third-party libraries, strings, source files, tests, and runtime behaviors are actually included in each published APK or AAB.

The important security consequence is that `foss` and `play` normally share the package identity (`applicationId`), version code, and signing configuration. Installing one flavor over the other replaces the shared library data, including reading positions, highlights, notes, translation caches, and account configuration — except when the `dev` suffix creates its own package name.

This document reconstructs the complete dependency matrix, explains why the Play-only integrations are restricted to the Play flavor from a licensing and telemetry perspective, enumerates the telemetry opt-in gates, defines the encryption boundaries around `connections.enc.json`, describes ProGuard responsibilities by build type, and provides the migration checklist required before adding any new optional integration.

## Project Structure and Flavor Dimensions

```mermaid
graph TB
    subgraph "Build inputs"
        Versions["gradle/libs.versions.toml"]
        AppBuild["app/build.gradle.kts"]
    end

    subgraph "Source trees"
        Main["app/src/main/<br/>common application code"]
        PlaySrc["app/src/play/<br/>Play-only feature source set"]
        FossSrc["app/src/foss/<br/>F-Droid feature source set"]
        TestPlay["app/src/testPlay/<br/>Play test suite"]
        TestFoss["app/src/testFoss/<br/>F-Droid test checks"]
    end

    subgraph "Product flavors"
        PlayFlavor["play<br/>isDefault = true"]
        FossFlavor["foss"]
    end

    subgraph "Build types"
        Debug["debug"]
        Dev["dev<br/>.dev applicationIdSuffix"]
        DevOpt["devOptimized"]
        Release["release"]
    end

    Versions --> AppBuild
    AppBuild --> PlayFlavor
    AppBuild --> FossFlavor
    PlayFlavor --> PlaySrc
    FossFlavor --> FossSrc
    PlayFlavor --> TestPlay
    FossFlavor --> TestFoss
    DevOpt --> Dev
    Debug --> Dev
    Debug --> Release
```

**Diagram sources **
- [app/build.gradle.kts:129-183](file://app/build.gradle.kts#L129-L183)
- [app/build.gradle.kts:214-224](file://app/build.gradle.kts#L214-L224)

### Flavor dimensions

The project declares exactly one product flavor dimension: `distribution`.

| Build identifier | Dimension | Default | Packaging target | Source roots |
|---|---|---:|---|---|
| `play` | distribution | Yes | `bundlePlayRelease`, `assemblePlay*` | `main`, `play`, `testPlay` |
| `foss` | distribution | No | `assembleFoss*` | `main`, `foss`, `testFoss` |
| `debug` | base type | Used by dev | Unminified, unobfuscated | — |
| `dev` | extends debug | N/A | Independent package via `.dev` suffix | — |
| `devOptimized` | extends dev | N/A | Minified without obfuscation | `dev/res` resources |
| `release` | base type | N/A | Minified, resource shrinking | — |

The comment describing the `dev` build makes its isolation policy explicit: it installs beside the installed Liseur instead of replacing it, so temporary code under development never overwrites the real application’s database, DataStore, SAF grants, or server pairing. The real app has no matching package when the `.dev` suffix is present, so there is no accidental overwrite even if a developer uses ordinary install commands on that output.

The documentation also warns that neither `debug` nor `release` should be changed merely because a fork adds a dev build. F-Droid rebuilds the release build byte-for-byte, and every automation script and automated scenario still assumes the original package name.

**Section sources**
- [app/build.gradle.kts:40-118](file://app/build.gradle.kts#L40-L118)
- [DEVELOPER.md:32-76](file://DEVELOPER.md#L32-L76)

## Capability Matrix

Both flavors compile the common Kotlin source tree; the difference comes from Gradle dependencies, source-set overrides, manifest entries, resource overrides, tests, and build-time configuration constants.

### Shared libraries across both distributions

| Category | Artifact | Purpose | Declared as |
|---|---|---|---|
| Compose | Jetpack Compose BOM + UI, graphics, tooling preview, Material 3, extended icons | Modern rendering and theming | `implementation` |
| Navigation | navigation3 runtime and UI, navigationevent compose, adaptive-navigation3 | Type-safe screen routing and foldable layout support | `implementation` |
| Window | AndroidX window | Foldable/flip device window state | `implementation` |
| Lifecycle | lifecycle runtime and process, Compose runtime, ViewModel Compose | Process lifecycle and state holder wiring | `implementation` |
| Core and splashscreen | AndroidX core-ktx and splashscreen | System utilities and startup visuals | `implementation` |
| Activity and fragment | activity-compose, fragment-compose | Component hosting and navigation fragments | `implementation` |
| Reordering | reorderable list | Shelf reordering behavior | `implementation` |
| Readium | `readium-shared`, `readium-streamer`, `readium-navigator` | EPUB parsing, stream delivery, and navigator shell | `implementation` |
| Text-to-speech | `readium-navigator-media-tts` | Sentence-level TTS routing | `implementation` |
| Media playback | media3-session, exoplayer, okhttp datasource | Background audio session and streaming | `implementation` |
| HTTP | okhttp and okhttp-sse | REST transport and Server-Sent Events | `implementation` |
| Storage | room-runtime, room-ktx, room-compiler | Reading-position and metadata database | `implementation` / KSP |
| Settings | datastore-preferences | Device preferences | `implementation` |
| Images | coil-compose, coil-network-okhttp, androidsvg | Cover decoding and SVG rasterization | `implementation` |
| Documents | documentfile | Storage Access Framework integration | `implementation` |
| Scheduling | work-runtime-ktx | Background tasks such as uploads | `implementation` |
| Widgets | glance-appwidget, glance-material3 | Glance-based home screens | `implementation` |
| Language features | kotlinx-coroutines | Concurrent request orchestration | Directly referenced by usage |
| Parsing | jsoup | HTML catalog helpers | `implementation` |
| JSON | org.json | Built-in format handling | `testImplementation` only |
| Desugaring | desugar_jdk_libs | Java 17 compatibility with older SDK levels | `coreLibraryDesugaring` |

Two important notes appear directly above these declarations. First, jsoup is declared explicitly even though Readium already transitively depends on it, because the reader parses footnotes and note markers independently and cannot rely on an indirect transitive contract. Second, Readium’s TTS navigator handles sentence iteration while media3 keeps the audio session active; neither component is Play-specific, although only the Gemini voice provider is gated behind Play.

### Play-only libraries

| Library | Version reference | Included dependency | Why it belongs only in `play` |
|---|---:|---:|---|
| PostHog Android | 4.1.0 | `playImplementation` | Automatic analytics is disabled in the foss build; this artifact must not reach F-Droid builds |
| ML Kit Translate | 17.0.3 | `playImplementation` | Proprietary SDK whose model downloads can report usage metrics to Google |
| Play Services Auth | 22.0.0 | `playImplementation` | Google Drive OAuth entry point, not permitted in the reproducible foss build |

All three follow the same structural rule: they are added as `playImplementation` rather than `implementation`. That guarantees their symbols are absent from the `foss` source graph, prevents them from appearing in FOSS dependency graphs, and stops `foss` unit tests from compiling against Play-only classes.

### Fork-only library

| Library | Version reference | Included dependency | Purpose |
|---|---:|---:|---:|
| ONNX Runtime Android | 1.32.0 | `implementation` | Runs the MoxhiMT on-device translation model through native JNI without a Play dependency |

This dependency is described in the repository as a fork-only addition. It stays on `implementation` because the Moxhi translation path lives in the main source tree, but fork maintainers should verify whether production packaging still needs it. Its ABI footprint is deliberately narrower than a general Play distribution, which is why the optimized dev build restricts NDK delivery to `arm64-v8a` at the source-build level.

### Play-only feature areas

`mlkit-translate` powers on-device ML Kit translation, including the dedicated language management page and engine implementation. `play-services-auth` provides the `AuthorizationClient` flow that enables opt-in Google Drive sync. PostHog initialization is constructed through `createUsageReporting`, which lives in the Play source set.

The `hardcover` reporting module is similarly kept under `app/src/play/`. F-Droid compiles only a no-op replacement reached through callback interfaces and composition slots. Push-only state writes go through the shared repository lock and spacing controls; no position peer is affected by the module’s presence.

### Complete capability summary

| Area | foss | play | Comment |
|---|---|---|---|
| Compose BOM, Material 3, navigation3, navigationevent, adaptive-navigation3, window | Yes | Yes | Shared UI foundation |
| Readium shared/streamer/navigator/media-tts | Yes | Yes | Both distributions include open toolkit and sentence TTS |
| media3-session/exoplayer/datasource-okhttp | Yes | Yes | Base media and background playback |
| okhttp (+SSE) | Yes | Yes | Common transport layer |
| Room, datastore-preferences, documentfile, work-runtime-ktx, glance widgets | Yes | Yes | Persistence and platform services |
| kotlinx-coroutines, jsoup, gson/json, kotlin-desugar | Yes | Yes | Platform compatibility and parsing (json is test-only) |
| PostHog Android | No | Yes | Distributed only by Google Play |
| ML Kit Translate 17.0.3 | No | Yes | Proprietary on-device translation |
| Play Services Auth 22.0.0 | No | Yes | Google Drive OAuth |
| ONNX Runtime Android 1.32.0 | Fork only | Fork-only | Local MoxhiMT execution |
| ML Kit language pages | Fallback only | Yes | Fallback provided in the foss translation factory |
| Hardcover reporting | No-op | Yes | Push-only state, separate hardened database |

**Section sources**
- [app/build.gradle.kts:240-357](file://app/build.gradle.kts#L240-L357)
- [gradle/libs.versions.toml:1-103](file://gradle/libs.versions.toml#L1-L103)
- [app/src/play/kotlin/com/chmouel/liseur/insights/FlavorUsageReporting.kt:1-9](file://app/src/play/kotlin/com/chmouel/liseur/insights/FlavorUsageReporting.kt#L1-L9)
- [app/src/foss/kotlin/com/chmouel/liseur/translate/TranslateFeatureFactory.kt:1-31](file://app/src/foss/kotlin/com/chmouel/liseur/translate/TranslateFeatureFactory.kt#L1-L31)
- [DEVELOPER.md:15-30](file://DEVELOPER.md#L15-L30)

## Build Configuration and Versioning Rules

### Application identity and replaceability

```mermaid
flowchart TD
    Build["assembleRelease / assembleDebug"] --> BothFlavors["Build both foss and play flavors"]
    BothFlavors --> SharedIdentity["Shared applicationId,<br/>versionCode, versionName"]
    SharedIdentity --> InstalledApp["Installed Liseur package"]
    InstallOver{"Install other flavor<br/>on top?"}
    InstalledApp --> InstallOver
    InstallOver --> Replace["Replaces existing application"]
    InstallOver --> KeepSeparate["Keep separate"]
    Replace --> SharedData["Shares Room database,<br/>DataStore, SAF grants,<br/>reading positions, highlights, notes"]
    KeepSeparate --> DevPackage["dev buildType uses .dev suffix"]
    DevPackage --> OwnDatabase["Own package identity and local data"]
```

**Diagram sources **
- [app/build.gradle.kts:62-68](file://app/build.gradle.kts#L62-L68)
- [app/build.gradle.kts:90-118](file://app/build.gradle.kts#L90-L118)

Both flavors inherit the `defaultConfig.applicationId`, `versionCode`, and `versionName`. `signingConfigs.release` is attached to `release` only when the gitignored `keystore.properties` exists, pointing at a PKCS#12 keystore with v3 signature enablement. The property file itself is deliberately excluded from version control so a fresh clone or CI runner does not fail simply because the signing secret is unavailable.

If the file is missing entirely, the release remains unsigned rather than aborting — which is acceptable during ordinary forks, local experimentation, and reproducible environments. If the file exists but a required key is blank, or the resolved store path does not refer to a regular file, Gradle fails at configuration time with guidance pointing to the developer guide.

Because `installRelease` and `installDebug` target both flavors by default, installing one flavor where the other was previously installed replaces the stored data. Only the `dev` build type changes the package, applying `.dev` to the inherited `applicationId` and adding `-dev` to the version string.

### Distribution build rules

| Requirement | Rule |
|---|---|
| Shared package identity | Both flavors use the `defaultConfig` `applicationId` |
| Shared versions | Both flavors use `versionCode` and `versionName` from `defaultConfig` |
| Shared signing | `releaseSigningConfig` is assigned to `release` whenever a keystore is configured |
| Separate dev data | `dev` applies `.dev` suffix instead of changing the shared base id |
| Reproducible foss release | Nothing about release packaging may depend on `debug` |
| Toolchain availability | JVM target is pinned to `JVM_17` without requesting runtime toolchain download |
| AGP dependency manifest | Excluded from APK and bundle so F-Droid can rebuild byte-identical artifacts |
| Debug assets | Database schema assets stay in the debug source set, not in release |

The documentation states that `buildConfigField("String", "REPORTING_PROJECT_TOKEN", "...")` is part of the Play flavor configuration. The same constant is declared as an empty string in the `debug` build type. Consequently, the token is not meaningful at runtime for local debug sessions, while a published Play release can initialize analytics only through the Play source-set implementation.

**Section sources**
- [app/build.gradle.kts:21-38](file://app/build.gradle.kts#L21-L38)
- [app/build.gradle.kts:62-118](file://app/build.gradle.kts#L62-L118)
- [app/build.gradle.kts:129-183](file://app/build.gradle.kts#L129-L183)
- [app/build.gradle.kts:185-236](file://app/build.gradle.kts#L185-L236)

## Telemetry Opt-in Gates

### Reporting project token values

| Build | Token value | Automatic reporting | Source location |
|---|---|---|---|
| `foss` release | Empty | Disabled | Not compiled into PostHog initialization |
| `play` release | Fixed project token | Enabled by default | Flavor build configuration |
| `debug` | Empty string | Disabled | Base `debug` build type |
| `officialPlayRelease` | Same as `play`, plus mandatory gate | Mandatory consent environment variable | Buildscript validation |

The Play flavor sets the token directly into its build configuration. The `debug` build type hardcodes it to an empty string. The actual runtime creation of the PostHog-backed usage reporter happens in `app/src/play/kotlin/.../insights/FlavorUsageReporting.kt`, reading `BuildConfig.REPORTING_PROJECT_TOKEN`. Because that constructor lives in the Play source set, the foss compilation produces only the non-telemetry reporter implementation.

### Official release consent gate

The `officialPlayRelease` variable reads the Gradle property `-PofficialPlayRelease=true`. When it evaluates to true, the build validates that the `LISEUR_REPORTING_CONSENT_REVIEWED` environment variable equals `"true"`. Without it, the failure message instructs the operator to resolve applicable reporting consent requirements before publication.

This check does not change application behavior. It prevents an official release pipeline from producing an automatically reporting binary unless an operator has consciously acknowledged the relevant privacy obligations. The `docs/POSTHOG.md` guidance documents what consent analysis should cover before enabling this gate.

### Allowed event content

The telemetry design intentionally minimizes what leaves the device. The following may enter the queue:

- Fixed `UsageEvent` event names.
- The fixed distribution value `play`.
- A fixed, preapproved server kind category.
- A sanitized JVM exception class name.
- The currently displayed screen tag.
- JVM heap used and maximum heap size reported in megabytes.
- City name, country code, and country name derived after IP discarding.
- Provider properties using only known hosted names, built-in service names, or `custom`.

Book titles, passage text, server addresses, account identities, positions, error detail payloads, and full request/response bodies are not included. Turning reporting off preserves the preference, cancels in-flight calls, persists the change, drains queued deletion, and replaces the installation identifier. An already-delivered network request cannot be recalled.

A successful PostHog response must contain a `results` object so retry tracking can identify events. Delivery is best effort and does not guarantee persistence after a disk-full condition, abrupt process termination, or certain native crashes. Native crashes and ANRs are explicitly out of scope.

### Privacy declaration alignment

Play Data Safety lists App activity / App interactions, App info and performance / Crash logs, and Approximate location based on GeoIP as collected rather than shared. Exact location is not. No subscription billing means usage remains under the free allocation and cannot generate charges. Events are retained for one year.

The Cloud endpoint has client IP data discarded, with a transformation limited to city name and country. Autocapture, heatmaps, dead-click detection, console logging, web vitals, session replay, surveys, and external destinations remain disabled.

```mermaid
stateDiagram-v2
    [*] : Application start
    Development : debug build
    Production : play release
    Off : user opts out
    Pending : events accepted but not sent
    Sent : HTTP batch delivered
    Deleted : queue cleared after disabling
    Development --> Off : telemetry disabled
    Production --> On : token present and permission granted
    On --> Off : disable in Settings
    Off --> On : re-enable in Settings
    On --> Pending : capture allowed event
    Pending --> Sent : analytics POST
    Pending --> Deleted : disable with pending queue
    Sent --> On : results received
    Sent --> Pending : transient failure
```

**Diagram sources **
- [docs/POSTHOG.md:1-60](file://docs/POSTHOG.md#L1-L60)
- [docs/POSTHOG.md:61-103](file://docs/POSTHOG.md#L61-L103)
- [app/src/play/kotlin/com/chmouel/liseur/insights/FlavorUsageReporting.kt:5-9](file://app/src/play/kotlin/com/chmouel/liseur/insights/FlavorUsageReporting.kt#L5-L9)

### Verification requirements

After any change involving reporting, run:

1. Play insight tests under the Play debug test configuration.
2. Debug and release lint for both flavors.
3. `assembleFossRelease`.
4. `assemblePlayRelease`.
5. Inspection of the minified release mappings.
6. Verification that the foss runtime classpath contains no PostHog modules, SDK class references, project tokens, or EU endpoint references.

**Section sources**
- [app/build.gradle.kts:40-44](file://app/build.gradle.kts#L40-L44)
- [app/build.gradle.kts:154-160](file://app/build.gradle.kts#L154-L160)
- [app/build.gradle.kts:174-183](file://app/build.gradle.kts#L174-L183)
- [docs/POSTHOG.md:1-183](file://docs/POSTHOG.md#L1-L183)

## Encryption and Credentials Boundaries

The system distinguishes two protection mechanisms depending on context.

### Keystore-backed secrets

`SecretCipher` derives a symmetric key from the Android Keystore under a named alias. Generation is AES/GCM with block mode GCM and no extra padding, followed by an AEAD tag of 128 bits. The private key material never touches normal storage; only ciphertext and its associated IV travel outside the key slot. Decryption returns `null` when the stored representation cannot be parsed or when the underlying Keystore key is lost.

The accompanying documentation states the limitation clearly: Keystore-backed encryption protects secrets at rest while the app owns the device. It does not establish an independent user passphrase boundary, because the application always needs the plaintext while running.

### Backup payload encryption

`connections.enc.json` uses a different scheme because backup decryption requires a password supplied by the user at restore time rather than relying on the device Keystore.

| Parameter | Value |
|---|---|
| Cipher | AES-256-GCM |
| Key derivation | PBKDF2-HMAC-SHA256 |
| Iterations | 600,000 |
| Salt length | 32 bytes, freshly generated per archive |
| Nonce length | 12 bytes, freshly generated per archive |
| Authentication tag | 128 bits |
| Version field | `1` |
| AAD | Fixed Liseur connection payload version label |
| Maximum input | 1 MiB encrypted archive; half-size guard for plaintext input |
| Encoding | Base64 inside a JSON parameter envelope |

On encryption, the algorithm generates a new salt and nonce every time, encrypts the password-derived bytes through PBKDF2, applies GCM with explicit AAD, and serializes all parameters together with ciphertext. On decryption, the envelope is fully validated before any bytes touch the cipher: version, iterations, cipher name, KDF name, salt length, nonce length, and minimum ciphertext length. The derived key is zeroed afterward, and the raw password array is cleared once generation completes.

### What is backed up

| Archive entry | Encrypted? | Notes |
|---|---:|---|
| Manifest, settings, annotations, positions, companion | No | Subject to strict limits and malformed-entry rejection |
| Fonts | No | Content-based filenames routed through the standard importer |
| `connections.enc.json` | Yes | Account, KOReader pairing credentials, API keys, Play Gemini key |
| `translations.json` | No | Whole-book translation records with rows and failure markers |
| `sessions.json` | No | Closed sittings with timestamps and progression summaries |
| `books.json` plus matched EPUB blobs | No | Verified by manifest SHA-256 |

Service addresses are included. Passwords and sensitive credentials are excluded unless the user explicitly enables account export. Only the single `connections.enc.json` envelope then carries those secrets.

### What restore refuses

Restore previews the full replacement first, authenticates and validates every entry before writing anything, and accepts the user password once. A wrong password changes nothing and can be retried. Restoring encrypted payloads over another instance re-encrypts accounts with the destination device Keystore; it does not attempt to import encrypted credentials from the source archive.

Restore skips:

- Sync cursors.
- Acknowledgement records.
- Pending work queues.
- Any unknown payload that fails schema validation.
- Books that cannot be matched in the destination library.
- Anything exceeding announced limits.

Version mismatches, unsupported structure, unsafe paths, duplicate entries, checksum failures, negative timestamps, overflow values, or archives newer than the declared format are rejected. For whole-book translations, imported coverage begins as unverified until a subsequent validation run confirms it.

### Restore flow

```mermaid
flowchart TD
    Pick["Choose backup archive"] --> ValidateManifest["Validate manifest and known fields"]
    ValidateManifest --> Valid{"Format supported?<br/>Sizes valid?<br/>Checksums match?"}
    Valid -->|No| Reject["Reject without writing"]
    Valid -->|Yes| Preview["Preview account replacement"]
    Preview --> Prompt["Ask for connection password once"]
    Prompt --> Authenticate["Authenticate encrypted connections"]
    Authenticate --> Decrypt{"Decryption succeeds?"}
    Decrypt -->|No| Retry["Allow password retry"]
    Decrypt -->|Yes| ValidateEntries["Validate individual entries"]
    ValidateEntries --> Apply["Apply restored data"]
    Apply --> Retire["Retire replaced accounts without live login"]
    Retire --> EncryptDest["Re-encrypt with destination Keystore"]
    EncryptDest --> Success["Completed restore"]
    Reject --> End(["Exit"])
    Retry --> Prompt
    Success --> End
```

**Diagram sources **
- [DEVELOPER.md:176-248](file://DEVELOPER.md#L176-L248)
- [app/src/main/kotlin/com/chmouel/liseur/data/library/BackupEncryption.kt:1-64](file://app/src/main/kotlin/com/chmouel/liseur/data/library/BackupEncryption.kt#L1-L64)
- [app/src/main/kotlin/com/chmouel/liseur/data/security/SecretCipher.kt:1-75](file://app/src/main/kotlin/com/chmouel/liseur/data/security/SecretCipher.kt#L1-L75)

### Credential boundary summary

| Boundary | Mechanism | Exception / limitation |
|---|---|---|
| Connection passwords entered by user | Kept in memory only | Must exist temporarily to derive the KDF and perform encryption |
| Staging buffers | Hold only ciphertext | Cleared when encryption or validation completes |
| liseur-sync device token | Never copied into backups | Must be reapaired on restore |
| Keystore-owned secrets | Derived from AndroidKeyStore | Decryption works while the app runs; does not protect against a compromised device OS |
| Backup archive secret | User-supplied password via PBKDF2 + AES-256-GCM | Fresh 32-byte salt and 12-byte nonce per file |
| Importing encrypted payload | Not imported during restore | Accounts remain untouched; destination Keystore performs its own encryption |

**Section sources**
- [DEVELOPER.md:176-248](file://DEVELOPER.md#L176-L248)
- [app/src/main/kotlin/com/chmouel/liseur/data/security/SecretCipher.kt:1-75](file://app/src/main/kotlin/com/chmouel/liseur/data/security/SecretCipher.kt#L1-L75)
- [app/src/main/kotlin/com/chmouel/liseur/data/library/BackupEncryption.kt:1-64](file://app/src/main/kotlin/com/chmouel/liseur/data/library/BackupEncryption.kt#L1-L64)

## ProGuard and R8 Roles

ProGuard/R8 rules are split into three layers. Each successive build can add tighter optimization without changing the base behavior.

| File | Applies to | Role |
|---|---|---|
| `proguard-rules.pro` | Base release and optimized dev builds | Keep crash-mapping attributes, app classes and lines, and ONNX Runtime JNI API |
| `proguard-rules-play.pro` | Play flavor | Keep ML Kit Firebase `ComponentRegistrar` reflectively discovered classes and constructors |
| `proguard-rules-dev-optimized.pro` | `devOptimized` | Disable obfuscation while retaining shrink and optimization |

### Base rules

The base file keeps `SourceFile` and `LineNumberTable` so opt-in JVM crash reports remain retraceable in both distributions. It keeps every class inside the Liseur namespace while allowing shrinker optimization. It also keeps the entire `ai.onnxruntime.**` API surface, because Microsoft’s ONNX Runtime locates and invokes native methods by class and member name at runtime; R8 would otherwise remove members whose direct Java call graph does not expose them.

### Play rules

ML Kit registers components through Firebase `ComponentDiscovery`, which reflects over manifest-declared registrars. A specific Firebase components dependency keeps the registrar classes themselves but not their constructors. In full R8 mode, those constructors would disappear unless explicitly preserved. The Play rule restores exactly that reflection boundary so ML Kit models and remote model managers can be initialized.

### Dev optimized rules

The optimized dev build applies base rules and additionally disables obfuscation. Its goal is readable logcat output for device troubleshooting while keeping dead-code removal and resource shrinking active. Its minification is intentionally weaker than `release`, so fast iteration stays practical.

```mermaid
flowchart TD
    Base["Base rules<br/>crash mapping + app classes"] --> Release["Release build"]
    Base --> DevOpt["devOptimized build"]
    PlayRules["Play rules<br/>Firebase ComponentRegistrar"] --> Release
    PlayRules --> DevOpt
    DevRules["Disable obfuscation"] --> DevOpt
    Release --> Shrink["Minify + resource shrinking"]
    DevOpt --> FastLocal["Readable logs,<br/>still shrunk"]
```

**Diagram sources **
- [app/build.gradle.kts:86-96](file://app/build.gradle.kts#L86-L96)
- [app/build.gradle.kts:108-117](file://app/build.gradle.kts#L108-L117)
- [app/proguard-rules.pro:1-11](file://app/proguard-rules.pro#L1-L11)
- [app/proguard-rules-play.pro:1-8](file://app/proguard-rules-play.pro#L1-L8)
- [app/proguard-rules-dev-optimized.pro:1-3](file://app/proguard-rules-dev-optimized.pro#L1-L3)

### Verification expectations

Crashes observed in a released Play build must be retranscribed with the mapping belonging to the exact same version. AGP embeds the Play mapping inside the bundle, whereas the Developer Reporting API returns unmangled frames plus a matching map ID. The repository publishes both FOSS and Play mappings under distinct version-specific names and advises against matching by frame index alone, because R8 removes unmatched frames and expands inlined calls.

**Section sources**
- [app/proguard-rules.pro:1-11](file://app/proguard-rules.pro#L1-L11)
- [app/proguard-rules-play.pro:1-8](file://app/proguard-rules-play.pro#L1-L8)
- [app/proguard-rules-dev-optimized.pro:1-3](file://app/proguard-rules-dev-optimized.pro#L1-L3)
- [docs/POSTHOG.md:146-175](file://docs/POSTHOG.md#L146-L175)

## Migration Checklist for Optional Integrations

### Step 1: Decide which build receives the dependency

| Integration characteristics | Placement |
|---|---|
| Part of the core open library stack | `implementation` |
| Uses proprietary SDKs, Play Services APIs, or automatic telemetry | `playImplementation` |
| Fork-only native model runtime | Keep as fork `implementation`, but verify fork packaging still needs it |
| Test-only helper | `testImplementation` or `testPlayImplementation` / `testFossImplementation` |
| Conditional behavior only visible in one flavor | Source set override, never unconditional symbol access |

### Step 2: Place conditional behavior under the correct source tree

- Put Play-only implementation under `app/src/play/`.
- Keep shared abstraction or fallbacks under `app/src/main/`.
- Provide the foss counterpart under `app/src/foss/`.
- Put Play tests under `app/src/testPlay/`.
- Add foss-focused checks under `app/src/testFoss/`.

`TranslateFeatureFactory` is a good reference example. The foss implementation builds a translator list containing only device, Moxhi, QT, and server translators, and delegates the Play translator selection through the Play source set. Adding a new service means extending that list and exposing it through a binding reachable from `AppContainer` rather than calling a Play-class name from shared code.

### Step 3: Bind through an interface in the container

New integrations should be exposed as a dependency-construction step or provider method on `AppContainer`, not as direct references from presentation or domain code. This lets each flavor supply its own implementation and keeps the main source graph independent of the concrete third-party SDK.

### Step 4: Declare the dependency correctly

Add the dependency using `playImplementation` or the flavor-specific variant. Do not convert it to `implementation` unless every distribution can legally and technically ship it.

### Step 5: Update dependency documentation

Record the new capability in `docs/SERVER_CAPABILITIES.md` and cross-reference the relevant architecture decision record. Include:

- Whether the capability ships in both flavors.
- Which optional library backs it.
- Licensing implications.
- Data that may leave the device.
- Required user action, such as opting in to translation or syncing.
- How foss degrades when the provider is unavailable.

### Step 6: Verify lint passes on the foss source set

Run lint for both flavors separately. If the foss source tree lacks the Play implementation, any shared code referencing Play classes will fail compilation or lint inspection. Disable generic warnings only when appropriate; do not blanket-disable `MissingTranslation` as a workaround for a genuine untranslated feature.

### Step 7: Update documentation and privacy declarations

If the integration collects events, changes encryption behavior, introduces a network endpoint, or alters backup contents, update `DEVELOPER.md`, the privacy statement, and `docs/POSTHOG.md` accordingly. A Play-only authentication flow affecting Data Safety declarations must be reflected there too.

### Step 8: Confirm packaging and reproduction

Before marking the change complete:

1. Build `assembleFossRelease`.
2. Build `assemblePlayRelease`.
3. Inspect the foss runtime classpath and packaged classes for the optional dependency.
4. Run Play-only tests.
5. Run foss-only test expectations.
6. Verify that the foss artifact excludes the new library and its telemetry hooks.

### Recommended order for adding one optional integration

1. Create the abstract interface in `main` if none exists.
2. Implement it in `play`.
3. Implement or reuse the fallback in `foss`.
4. Register both implementations in `AppContainer`.
5. Add `playImplementation` dependency.
6. Add tests under `testPlay` or `testFoss`.
7. Document capability.
8. Run dual-flavor lint and builds.
9. Audit license, telemetry, and backup impact.

[No sources needed since this section specifies procedure rather than analyzing a single source block]

## Troubleshooting Guide

| Symptom | Likely cause | Resolution |
|---|---|---|
| `foss` build fails with an unresolved Play-only symbol | Shared `implementation` code imports a `playImplementation` class | Move the reference to `app/src/play/` or route it through an `AppContainer`-bound interface with a `foss` fallback |
| `play` build unexpectedly includes a shared dependency | The dependency is declared as `implementation` | Keep only genuinely shared artifacts on `implementation`; gate the optional integration behind the Play source set or `playImplementation` |
| Missing class at runtime in Play minified build | R8 removed a reflectively loaded plugin | Add the minimal necessary keep rule to `proguard-rules-play.pro` |
| Missing class at runtime in foss minified build | Expected ProGuard keep rule missing from base file | Add it to `app/proguard-rules.pro` and verify that the base file applies to every minified build type |
| `devOptimized` logs show obfuscated names | Obfuscation unexpectedly enabled | Ensure `proguard-rules-dev-optimized.pro` contains the no-obfuscation directive and is still listed in the variant’s proguard chain |
| PostHog telemetry absent from foss build | Correct behavior; SDK belongs in `playImplementation` | No fix needed; confirm via foss runtime classpath inspection |
| PostHog telemetry appears in foss build | A shared dependency transitively pulls the SDK | Isolate it to `playImplementation` and review the dependency graph |
| `officialPlayRelease` fails at Gradle configuration | `LISEUR_REPORTING_CONSENT_REVIEWED` not set | Set the environment variable only after reviewing the applicable consent requirements |
| `BUILD_CONFIG` token resolves to empty string at runtime | Building `debug` or a non-Play build | Use the release Play build or provide a proper Play flavor token as defined in build configuration |
| `connect` restore reports unsupported or malformed connection payload | Archive uses a different version, KDF, cipher, salt size, or nonce size | Reject the archive rather than importing it; preserve the existing destination connection until validation succeeds |
| Wrong backup password silently leaves data unchanged | Design intended for safety and retryability | Supply the correct password and retry without fearing partial writes |
| Device token missing after restore | Intentionally excluded from the archive | Re-pair the device through the normal setup flow |
| ML Kit initialization fails with registrar error | Constructor removed by R8 full mode | Keep the Firebase `ComponentRegistrar` implementations and their constructors in `proguard-rules-play.pro` |
| MoxhiMT crashes at first inference | ONNX Runtime native API members stripped | Keep `ai.onnxruntime.**` in `app/proguard-rules.pro` as stated |
| F-Droid build fails because of toolchain lookup | Pinning JVM toolchain dynamically | Use the `JVM_17` compiler option pinning instead of requesting runtime toolchain discovery |
| Release is unintentionally unsigned | `keystore.properties` missing or incomplete | Generate or place a usable properties file, then rebuild |
| Version mismatch in post-hoc crash retrace | Mapping extracted from another version | Recompile the tagged release and use its own mapping or bundle mapping |

The most frequent source-set mistakes involve accessing a Play-only class from `main` or failing to add the corresponding `foss` fallback. The safest pattern is an interface or factory that both source sets implement, combined with `AppContainer` construction. The second most common mistake is promoting a Play-only dependency to `implementation`, which breaks reproducibility and licensing assumptions for the foss artifact.

**Section sources**
- [app/build.gradle.kts:40-118](file://app/build.gradle.kts#L40-L118)
- [app/build.gradle.kts:154-183](file://app/build.gradle.kts#L154-L183)
- [app/build.gradle.kts:240-357](file://app/build.gradle.kts#L240-L357)
- [app/proguard-rules.pro:1-11](file://app/proguard-rules.pro#L1-L11)
- [app/proguard-rules-play.pro:1-8](file://app/proguard-rules-play.pro#L1-L8)
- [app/proguard-rules-dev-optimized.pro:1-3](file://app/proguard-rules-dev-optimized.pro#L1-L3)
- [DEVELOPER.md:15-76](file://DEVELOPER.md#L15-L76)

## Conclusion

The Liseur flavor matrix is intentionally narrow. `foss` and `play` share application identity, version identifiers, signing entry points, and the bulk of the open toolkit, so users can move between them without reinstalling unrelated packages — but doing so replaces their shared library data. The `dev` build breaks that contract deliberately by appending `.dev` to the package name.

Play-only integrations are restricted to `playImplementation` for two independent reasons. First, ML Kit Translate 17.0.3 and Play Services Auth 22.0.0 introduce proprietary SDKs and Play-specific APIs. Second, PostHog 4.1.0 adds automatic telemetry that requires consent review for official releases. Both families leave no symbol, dependency entry, or string in the foss artifact.

Security boundaries separate Keystore-backed secrets, which protect stored data but require the app to run, from user-supplied backup encryption, which uses AES-256-GCM, PBKDF2-HMAC-SHA256, a 600,000-iteration KDF, and a fresh salt and nonce per archive. Restore validation is strict: unsupported formats, mismatched parameters, wrong passwords, oversized or malformed payloads, and credential envelopes are all refused without modifying the destination.

When adding an optional integration, bind behavior through `AppContainer`, place implementation in `app/src/play/`, declare it as `playImplementation`, document it in `docs/SERVER_CAPABILITIES.md`, and verify that lint and both `assembleFossRelease` and `assemblePlayRelease` still pass. Following this checklist keeps F-Droid reproducibility, Play distribution rules, and security boundaries intact.