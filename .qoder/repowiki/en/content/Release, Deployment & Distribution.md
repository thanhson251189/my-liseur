# Release, Deployment & Distribution

<cite>
**Referenced Files in This Document**
- [app/build.gradle.kts](file://app/build.gradle.kts)
- [build.gradle.kts](file://build.gradle.kts)
- [Makefile](file://Makefile)
- [fastlane/Fastfile](file://fastlane/Fastfile)
- [fastlane/Appfile](file://fastlane/Appfile)
- [.github/dependabot.yml](file://.github/dependabot.yml)
- [.github/pull_request_template.md](file://.github/pull_request_template.md)
- [MY_CHANGES.md](file://MY_CHANGES.md)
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

## Introduction

This project maintains two distinct published identities:

- **Official Liseur**, published to Google Play and F-Droid under package `com.chmouel.liseur`, built through Gradle and distributed by GitHub release or F-Droid servers.
- **Fork builds** developed separately under package `com.chmouel.liseur.fork`, with a development variant under `com.chmouel.liseur.fork.dev`. These are designed to coexist alongside the official app and are signed with an independent key.

Versioning therefore has three linked identity pieces rather than a single value:

| Meaning | Official build | Fork build |
|---|---|---|
| Application ID | `com.chmouel.liseur` | `com.chmouel.liseur.fork` |
| Development application ID | N/A in this fork file | `com.chmouel.liseur.fork.dev` |
| Version code | Controlled through source version constants and CI automation | `versionCode = 138` at time of inspection |
| Version name | Controlled through source version constants and CI automation | `versionName = "0.39.0"` at time of inspection |
| Fork identifier | Not present | `FORK_BUILD = 15` |

The main risks when releasing are signature mismatch, listing metadata drift, wrong track promotion, stale screenshots or feature graphics, and forgetting to bump a value that must change together. All of these have dedicated guards: signing is opt-in and validated at build time; Play track promotion uses explicit version codes; metadata is staged against the live listing languages; and Fastlane validates image checksums before uploading.

## Project Structure

Release-related artifacts are spread across four layers:

1. Build configuration defines namespace, application ID, version fields, signing, flavors, and the fork-only `FORK_BUILD` constant.
2. The Gradle wrapper and wrapper properties provide reproducible toolchain usage.
3. Make targets orchestrate local builds, device installation, verification tasks, store checks, and workflow dispatch.
4. Fastlane coordinates Play Store uploads, internal-to-production promotion, screenshot synchronization, and feature-graphic synchronization.

```mermaid
graph TB
    AppBuild["app/build.gradle.kts<br/>namespace, applicationId, versionCode,<br/>versionName, FORK_BUILD, signing"]
    RootBuild["build.gradle.kts<br/>top-level plugins"]
    Wrapper["gradle/wrapper/<br/>Gradle wrapper"]
    Makefile["Makefile<br/>targets and local orchestration"]
    Fastfile["fastlane/Fastfile<br/>Play lanes"]
    Appfile["fastlane/Appfile<br/>JSON key and package name"]
    Metadata["fastlane/metadata/android<br/>listing text, changelogs, images"]

    AppBuild --> Wrapper
    RootBuild --> Wrapper
    Makefile --> AppBuild
    Makefile --> Wrapper
    Fastfile --> AppBuild
    Fastfile --> Metadata
    Fastfile --> Appfile
    Metadata --> Metadata
```

**Diagram sources**
- [app/build.gradle.kts:60-180](file://app/build.gradle.kts#L60-L180)
- [build.gradle.kts:1-8](file://build.gradle.kts#L1-L8)
- [Makefile:1-120](file://Makefile#L1-L120)
- [fastlane/Fastfile:1-120](file://fastlane/Fastfile#L1-L120)
- [fastlane/Appfile:1-2](file://fastlane/Appfile#L1-L2)

The layout keeps Play-specific automation separate from building. The comment at the top of `Fastfile` states explicitly that it is not part of building Liseur; F-Droid and the GitHub release use plain Gradle and never touch `fastlane/`.

**Section sources**
- [app/build.gradle.kts:1-180](file://app/build.gradle.kts#L1-L180)
- [build.gradle.kts:1-8](file://build.gradle.kts#L1-L8)
- [fastlane/Fastfile:1-20](file://fastlane/Fastfile#L1-L20)

## Core Components

### Version Identity Fields

| Field | Purpose | Where Defined | Notes |
|---|---|---|---|
| `namespace` | Kotlin compile-time package and Android module identity | `android { namespace = ... }` | Must remain `com.chmouel.liseur` even though the running package differs. |
| `applicationId` | Installed package identity | `defaultConfig.applicationId` | Set to `com.chmouel.liseur.fork` so fork installs never overwrite official Liseur. |
| `versionCode` | Incremental numeric build identity consumed by Play and other stores | `defaultConfig.versionCode` | Bumped with every fork release. Must be strictly increasing. |
| `versionName` | Human-readable version string shown to users | `defaultConfig.versionName` | Bumped with every fork release. |
| `FORK_BUILD` | Internal fork build number compared by the self-updater | `buildConfigField("int", "FORK_BUILD", ...)` | Must be bumped together with `versionCode`; the updater compares release tags against it. |

The `dev` and `devOptimized` variants append `.dev` to the application ID rather than changing the base. That preserves independent storage while still sharing the same compiled Java/Kotlin package tree. This separation matters because installing over the production package replaces library data such as reading positions and highlights; a side-by-side dev build does not.

Signing lives inside `signingConfigs`:

- `storeFile`, `storePassword`, `keyAlias`, and `keyPassword` come from a gradle `Properties` object loaded from `keystore.properties` at the repository root.
- If `keystore.properties` is missing, the release type simply builds unsigned instead of failing the checkout.
- Missing required keystore fields throw a `GradleException` naming exactly which property is absent.
- An unresolved `storeFile` path also throws early, directing setup to the developer documentation.
- `enableV3Signing = true` records signing lineage so the key can be rotated without breaking update compatibility.

An explicit `officialPlayRelease` guard requires the `LISEUR_REPORTING_CONSENT_REVIEWED=true` environment variable before allowing an official Play release build. This gate exists independently from the fork identity and applies to the build script itself, not only to the Play channel upload.

**Section sources**
- [app/build.gradle.kts:23-60](file://app/build.gradle.kts#L23-L60)
- [app/build.gradle.kts:61-110](file://app/build.gradle.kts#L61-L110)
- [app/build.gradle.kts:110-180](file://app/build.gradle.kts#L110-L180)

### Fork Signing Convention

Fork releases must not use the official Play signing key. From the fork maintenance rules:

1. Every fork release is signed with the private key under `Documents\liseur-fork-signing`, alias `liseur-fork`.
2. Its certificate fingerprint is declared as `1B:FA:19:49:B1:65:AA:E6:85:7C:28:13:C0:CF:C7:53:00:21:36:A1:0E:65:C6:A5:63:F9:CE:64:FC:4F:4B:AA`.
3. `keystore.properties` points directly to that key. Do not create a replacement, do not delete the file, and do not publish an unsigned fork release.
4. Before publishing, compare fingerprints with the released bundle.
5. Changing the key makes existing fork installations unable to upgrade, unless the new key is registered correctly and the user's trusted-set context allows it.

The application ID convention follows the same rule: after `v0.39.0-fork.7`, all builds keep `applicationId = "com.chmouel.liseur.fork"`, while `dev` becomes `com.chmouel.liseur.fork.dev`. Keeping the namespace unchanged and giving the installed package its own suffix ensures both builds run at once and have separate databases, `DataStore`, SAF grants, and caches.

For Play integration tests on the release packagename, a matching Android OAuth client must exist for that exact package plus SHA-1. A missing OAuth mapping produces `Could not authorize/reach Google Drive` behavior rather than a clean error during install.

**Section sources**
- [MY_CHANGES.md:1-60](file://MY_CHANGES.md#L1-L60)
- [app/build.gradle.kts:110-150](file://app/build.gradle.kts#L110-L150)

### Build Variants and Flavors

| Variant / Flavor | Build type | Application ID | Minification | Purpose |
|---|---|---|---|---|
| `fossDebug` / `fossRelease` | `debug` / `release` | `com.chmouel.liseur.fork` | Debug disabled; release minified + resource shrinking | Source-of-truth F-Droid and GitHub release APK |
| `playDebug` / `playRelease` | `debug` / `release` | `com.chmouel.liesel.fork` | Debug disabled; release minified | Play-flavored source set, ML Kit, Play Services auth dependency |
| `playDev` | Custom debug extension | `com.chmouel.liesel.fork.dev` | Disabled | Side-by-side development app |
| `playDevOptimized` | Custom debug extension | `com.chmouel.liesel.fork.dev` | R8 + resource shrinking | Compact ~25 MB dev APK for slow links |
| `playRelease` AAB | Bundle output | `com.chmouel.liesel.fork` | Minified | Uploaded by Fastlane lane `internal` |

Flavor dimension is named `distribution`, with `play` as default. Only `play` contributes Play-specific build config and ProGuard rules; `foss` carries no special Play plugin. The Play flavor adds telemetry and Play-only dependencies, while `foss` remains compatible with strict FOSS reproducibility.

**Section sources**
- [app/build.gradle.kts:150-220](file://app/build.gradle.kts#L150-L220)

### Makefile Targets Relevant to Release

| Target | Behavior | Release Relevance |
|---|---|---|
| `make check` | Runs JVM tests, lint, both debug builds, and release-tool verifications | Primary pre-release quality gate |
| `make verify-release-tools` | Delegates to `verify-fdroid-tags` then runs several release sanity scripts | Local copy of CI validation |
| `make verify-fdroid-tags` | Runs `hack/test-fdroid-tags` | Verifies tag policy |
| `make assembleFossRelease` | Builds the F-Droid/GitHub release artifact through Gradle | Used by `make release-apk` |
| `make bundle` | Builds `bundlePlayRelease` AAB for Google Play | Required before Fastlane `internal` |
| `make release VERSION=patch\|minor` | Validates `VERSION` and triggers GitHub Actions `cut-release.yml` | Releases off `main` through CI |
| `make store-status` | Inspects listings and Play crash metrics via `hack/store-status` | Post-release monitoring |
| `make screenshots`, `make icon`, `make feature-graphic` | Regenerate assets used by store media | Prerequisite for listing updates |

Two make targets are especially important for release safety:

- `make check` combines testing, static analysis, debug builds of both distribution flavors, and the full `verify-release-tools` suite.
- `make verify-release-tools` depends on `verify-fdroid-tags` and calls helper test scripts that check release allocation, prerelease pruning, release APK verification, stored images, AI stub availability, and OpenAI voice access.

**Section sources**
- [Makefile:20-120](file://Makefile#L20-L120)
- [Makefile:120-200](file://Makefile#L120-L200)
- [Makefile:280-341](file://Makefile#L280-L341)

### Fastlane Automation

Fastlane exposes three major families of lanes:

| Lane | Input | Result |
|---|---|---|
| `internal` | Optional `promote:` flag | Uploads the existing `playRelease` AAB to internal; optionally promotes to closed track without rebundling |
| `production` | Explicit `version_code:NN`, `PLAY_VERSION_CODE`, or current `versionCode` | Promotes a verified internal build to production |
| `promote` | Explicit `version_code:NN`, `ENV[PLAY_VERSION_CODE]`, or current `versionCode` | Promotes to the closed testing track without rebuilding |
| `screenshots` | Optional `version_code:NN` or `PLAY_VERSION_CODE` | Repairs screenshots for every live listing language |
| `feature_graphic` | Optional `version_code:NN`, `PLAY_VERSION_CODE`, or current `versionCode` | Updates feature graphics for selected languages |
| `liseur_promote` | Private helper | Promotes from internal to target track while preserving internal placement |

Track names are explicit:

- `INTERNAL_TRACK = "internal"`
- `CLOSED_TRACK = "Testing"`
- `PRODUCTION_TRACK = "production"`

Version resolution is deliberate. Instead of hard-coding the version in `fastlane/`, `liseur_version_code()` reads the first `versionCode` integer from `app/build.gradle.kts`. That keeps upload references anchored to source rather than a mutable working-tree value.

Listing language detection queries the live API through `Supply`. Screenshots and feature graphics are pushed against those detected languages so Play does not reject images for translations the store does not carry. Image sets are copied into a temporary stage directory; no permanent listing files are rewritten.

A `validate_only` option is wired through `PLAY_VALIDATE_ONLY=true`. When enabled, Fastlane performs API edits without committing them to Play. This is valuable for reviewing upload and image-edit consequences without producing actual store changes.

**Section sources**
- [fastlane/Fastfile:1-120](file://fastlane/Fastfile#L1-L120)
- [fastlane/Fastfile:120-200](file://fastlane/Fastfile#L120-L200)
- [fastlane/Fastfile:200-261](file://fastlane/Fastfile#L200-L261)
- [fastlane/Appfile:1-2](file://fastlane/Appfile#L1-L2)

### Dependabot Maintenance

Dependabot monitors two ecosystems on a monthly schedule:

- GitHub Actions workflows under `/`.
- Gradle dependencies under `/`.

Both groups receive the `dependencies` label. Each ecosystem is grouped by pattern `*`, meaning each managed dependency generates its own pull request instead of one collective update PR. Monthly scheduling avoids review churn during active development while keeping security patches flowing.

**Section sources**
- [.github/dependabot.yml:1-23](file://.github/dependabot.yml#L1-L23)

### PR Template Requirements

Every Pull Request is expected to include:

1. **Summary** describing purpose and linking issues using `Fixes #...`.
2. **Changes** section with a bullet summary.
3. **Testing checklist**:
   - `./gradlew testFossDebugUnitTest testPlayDebugUnitTest`
   - `./gradlew lintFossDebug lintPlayDebug`
   - `./gradlew assembleFossDebug assemblePlayDebug`
   - Manual device/emulator test where applicable
4. Screenshots or recordings for UI changes, with personal information removed.
5. Checklist items confirming:
   - Change is focused and user-facing behavior is documented.
   - Tests were added or updated.
   - Dependencies remain FOSS and obtainable from allowed repositories.
   - No credentials, private data, copyrighted book content, or generated build artifacts were committed.

These requirements are the human-side counterpart to the automated `make check` and verification helpers. A release-oriented change should satisfy both.

**Section sources**
- [.github/pull_request_template.md:1-25](file://.github/pull_request_template.md#L1-L25)

## Architecture Overview

The release flow moves from immutable source version constants into signed bundles, through store automation, and finally into track promotion.

```mermaid
flowchart TD
    Developer["Developer commit"] --> Check["make check"]
    Check --> Tools["make verify-release-tools"]
    Tools --> Bundles{"Which release?"}
    Bundles -->|"GitHub / F-Droid"| FossilGradle["Gradle fossRelease assembly"]
    Bundles -->|"Google Play"| PlayBundle["make bundle<br/>assemblePlayRelease"]
    PlayBundle --> Fastlane["fastlane android internal"]
    Fastlane --> Internal["Internal track upload"]
    Internal --> PromoteClosed["Promote to Testing if requested"]
    PromoteClosed --> Closed["Closed testing track"]
    PromoteClosed --> ReleaseDecision{"Ship to Production?"}
    ReleaseDecision -->|"Yes"| Production["fastlane android production"]
    ReleaseDecision -->|"No"| InternalKeep["Remains on internal"]
    Closed --> Production
    Production --> Live["Production track"]
    FossilGradle --> Tag["Git tag and release notes"]
    InternalKeep --> ScreenshotCheck["Make sure screenshots and feature graphic match fastlane/metadata"]
    Closed --> ScreenshotCheck
    Live --> ScreenshotCheck
    ScreenshotCheck --> Status["make store-status"]
```

[No sources needed since this diagram shows conceptual workflow, not actual code structure]

## Detailed Component Analysis

### Version Synchronization

Because there is no central version database, correctness depends on keeping five values consistent:

1. `versionCode`
2. `versionName`
3. `FORK_BUILD`
4. Git tag or CI-generated release tag
5. Play-store listing text and changelog

The recommended manual order is:

```mermaid
flowchart TD
    Start([Start release]) --> Read["Read current versionCode, versionName, FORK_BUILD"]
    Read --> Decide["Decide version bump strategy"]
    Decide --> BumpCode["Bump versionCode"]
    BumpCode --> BumpName["Update versionName"]
    BumpName --> BumpFork["Bump FORK_BUILD"]
    BumpFork --> UpdateNotes["Update docs/release-notes and fastlane changelog"]
    UpdateNotes --> Verify["Run make check and verify-release-tools"]
    Verify --> Sign{"Keystore configured?"}
    Sign -->|"No"| UnsignedFail["Release build stays unsigned"]
    Sign -->|"Yes"| SignedBuild["Build signed variant"]
    SignedBuild --> Test["Verify package, name, and fingerprint"]
    Test --> PublishPath{"Distribution?"}
    PublishPath -->|"Fork"| LocalSign["Use liseur-fork keystore"]
    PublishPath -->|"Official Play"| Guard["Require LISEUR_REPORTING_CONSENT_REVIEWED"]
    LocalSign --> End([Finish])
    Guard --> End
    UnsignedFail --> End
```

**Diagram sources**
- [app/build.gradle.kts:65-110](file://app/build.gradle.kts#L65-L110)
- [app/build.gradle.kts:110-150](file://app/build.gradle.kts#L110-L150)

Why `FORK_BUILD` must change together with `versionCode`:

- The self-updater compares the installed build number against the tagged release it wants to download.
- If `versionCode` advances but `FORK_BUILD` does not, the updater logic may consider the installed state identical to another release tag and refuse or misroute an upgrade.
- Bumping `FORK_BUILD` alone without `versionCode` will break the Play identity contract: `versionCode` is what the store uses as version ordering.

Recommended pairing:

| Scenario | `versionCode` | `versionName` | `FORK_BUILD` |
|---|---:|---|---:|
| Initial fork release | Bump from previous fork value | Set stable `x.y.z` | Start or increment |
| Patch | Increment by one | Patch revision | Same as patch |
| Minor upgrade | Increment minor and reset patch | `x.y.0` style | Increment for distinct fork series |
| Backport to older series | New incremental code | Original version | Fork number distinguishing backport |

Do not let `versionCode` wrap around beyond the signed integer range; do not reuse it after a release.

**Section sources**
- [app/build.gradle.kts:65-110](file://app/build.gradle.kts#L65-L110)
- [MY_CHANGES.md:1-60](file://MY_CHANGES.md#L1-L60)

### Release Workflow

#### Step 1 — Prepare the Branch

Before touching version numbers, ensure upstream-compatible changes are tested:

```bash
make check
make verify-release-tools
```

If any store asset changed, regenerate it locally:

```bash
make screenshots
make feature-graphic
```

#### Step 2 — Bump Version Constants

Edit `app/build.gradle.kts`:

1. Increase `versionCode`.
2. Update `versionName`.
3. Update `FORK_BUILD`.
4. Confirm `namespace` is still `com.chmouel.liseur`.
5. Confirm `applicationId` is still `com.chmouel.liseur.fork`.

Confirm that the Play flavor build includes Play-only resources and ProGuard rules, and that `foss` does not depend on Play-only classes.

#### Step 3 — Assemble Variants

For Google Play:

```bash
make bundle
```

This resolves `app/build/outputs/bundle/playRelease/app-play-release.aab`. Fastlane rejects its absence with a message pointing directly at `bundlePlayRelease`.

For GitHub / F-Droid:

```bash
make release-apk
```

or invoke Gradle directly:

```bash
./gradlew assembleFossRelease
```

#### Step 4 — Verify Signature and Package Identity

For the fork release:

```bash
apksigner verify --print-certs app-play-release.aab
```

Required result:

- Certificate alias is `liseur-fork`.
- Fingerprint equals `1B:FA:19:49:B1:65:AA:E6:85:7C:28:13:C0:CF:C7:53:00:21:36:A1:0E:65:C6:A5:63:F9:CE:64:FC:4F:4B:AA`.
- Package ID matches `com.chmouel.liseur.fork`.
- `versionCode` and `versionName` match the commit being released.

Also confirm the debug development build did not leak into the release artifact.

#### Step 5 — Update Listing Metadata

If listing text or short description changed, edit the matching files under `fastlane/metadata/android/<locale>/`. Keep the canonical English set authoritative; other languages are translated copies maintained alongside it. Changelogs belong under `fastlane/metadata/android/en-US/changelogs/`, with one file per `versionCode`.

If screenshots or feature graphics changed, push them through Fastlane rather than editing the console directly. The listing declarations kept outside the repository — data safety, content rating, target audience — stay in the Play Console.

#### Step 6 — Upload Internal Track

```bash
cd fastlane
fastlane android internal
```

By default this promotes to the closed track after upload. If only internal testing is wanted:

```bash
fastlane android internal promote:false
```

#### Step 7 — Verify Close Testing

Install the closed-track build through the Play opt-in link. Verify:

- Installation succeeds over an existing install.
- The package is `com.chmouel.liesel.fork`.
- `versionName` matches the bump.
- The self-updater identifies the correct fork series.
- Offline features in `foss` still compile if that build is part of the same release pipeline.

#### Step 8 — Promote to Production

```bash
fastlane android production version_code:<exact_version_code>
```

Explicitly passing `version_code` is safer than relying on `liseur_version_code()`, because it documents exactly which internal build was promoted.

#### Step 9 — Tag and Release

Tag after the upload completes, not before. For CI-triggered releases, use:

```bash
make release VERSION=patch
```

or

```bash
make release VERSION=minor
```

The target refuses any other value and delegates to `gh workflow run cut-release.yml`.

#### Step 10 — Post-Release Monitoring

```bash
make store-status
```

Then confirm that Play accepts the uploaded metadata without starting a listing review. Listing edits that change protected fields enter the approval pipeline, whereas screenshots and changelogs behave differently.

**Section sources**
- [Makefile:20-120](file://Makefile#L20-L120)
- [Makefile:120-200](file://Makefile#L120-L200)
- [fastlane/Fastfile:60-200](file://fastlane/Fastfile#L60-L200)
- [MY_CHANGES.md:1-70](file://MY_CHANGES.md#L1-L70)

### Sequence Diagram: Fastlane Internal Upload and Promotion

```mermaid
sequenceDiagram
    participant Dev as "Developer"
    participant Gradle as "Gradle bundlePlayRelease"
    participant Fastlane as "Fastfile internal lane"
    participant Play as "Play Store API"
    participant Store as "Closed Testing track"

    Dev->>Gradle: Build playRelease bundle
    Gradle-->>Dev: app-play-release.aab
    Dev->>Fastlane: fastlane android internal
    Fastlane->>Fastlane: liseur_version_code()
    Fastlane->>Play: Upload bundle to internal track
    Play-->>Fastlane: Internal release version code
    alt promote:false
        Fastlane-->>Dev: Version code is on internal
    else default promotion
        Fastlane->>Play: Promote internal build to Testing
        Play-->>Fastlane: Promotion result
        Fastlane-->>Dev: Version code is on internal and Testing
    end
```

**Diagram sources**
- [fastlane/Fastfile:120-170](file://fastlane/Fastfile#L120-L170)
- [fastlane/Fastfile:60-120](file://fastlane/Fastfile#L60-L120)

## Dependency Analysis

Release infrastructure depends on three runtime inputs:

| Dependency | Provided By | Failure Effect |
|---|---|---|
| Android SDK / emulator tools | `$ANDROID_SDK_ROOT` or `local.properties` | `make` target fails before Gradle runs |
| Google CLI | Environment PATH | `make release` cannot dispatch `gh workflow run` |
| JSON service account | `SUPPLY_JSON_KEY` or `fastlane/Appfile` JSON key | Fastlane cannot begin a Play API edit |
| Keystore properties | `keystore.properties` | Release build is unsigned unless all fields are valid |
| Physical device for dev work | ADB with a non-emulator serial | `dev-*` targets fail explicitly instead of silently targeting an emulator |
| Store image validator | `hack/store-images` | Screenshots and feature graphics lanes refuse unsafe uploads |

```mermaid
graph TB
    AppGradle["app/build.gradle.kts"]
    Keystore["keystore.properties"]
    SupKey["Environment SUPPLY_JSON_KEY"]
    Appfile["fastlane/Appfile"]
    Fastfile["fastlane/Fastfile"]
    Makefile["Makefile"]
    HackImages["hack/store-images"]
    HelperScripts["hack/test-* scripts"]
    Cli["gh command"]
    Adb["ADB and AVD"]

    Makefile --> AppGradle
    Makefile --> Adb
    Makefile --> HelperScripts
    Makefile --> Cli
    Fastfile --> AppGradle
    Fastfile --> Appfile
    Fastfile --> SupKey
    Fastfile --> HackImages
    AppGradle --> Keystore
    HelperScripts --> AppGradle
```

**Diagram sources**
- [app/build.gradle.kts:23-110](file://app/build.gradle.kts#L23-L110)
- [fastlane/Appfile:1-2](file://fastlane/Appfile#L1-L2)
- [fastlane/Fastfile:80-200](file://fastlane/Fastfile#L80-L200)
- [Makefile:1-120](file://Makefile#L1-L120)

**Section sources**
- [app/build.gradle.kts:23-180](file://app/build.gradle.kts#L23-L180)
- [fastlane/Appfile:1-2](file://fastlane/Appfile#L1-L2)
- [fastlane/Fastfile:1-200](file://fastlane/Fastfile#L1-L200)
- [Makefile:1-120](file://Makefile#L1-L120)

## Performance Considerations

The release APK benefits from AGP shrinker behavior already enabled in the release build type:

- Code minification is enabled.
- Resources are shrunk.
- Debug symbols for `.so` artifacts are preserved only for debug packaging.
- Native ABIs are restricted for the `dev` build to `arm64-v8a`, reducing Play APK size by roughly 45 MB.
- The `devOptimized` variant reuses release-style ProGuard and compressed native libraries to reach roughly 25 MB.
- The unit-test parallel fork setting scales with available CPU cores, halving logical workers with a minimum of one.

Two release-performance decisions are worth noting specifically:

1. The Compose compiler skips debug-only source information and trace markers. This reduces generated composable size and is justified by the ReaderScreen method-limit problem described in the source file. It is not an obfuscation change.
2. The AGP dependency manifest is excluded from both APK and AAB. It is encrypted with a Google key and would otherwise block byte-identical rebuilds; disabling it is required for F-Droid reproducibility rather than for runtime performance.

The cost is that reproducing the exact binary requires the same NDK, ProGuard version, and AGP configuration. CI isolation and the pinned Gradle wrapper exist precisely to reduce variation across build machines.

**Section sources**
- [app/build.gradle.kts:1-40](file://app/build.gradle.kts#L1-L40)
- [app/build.gradle.kts:150-230](file://app/build.gradle.kts#L150-L230)
- [app/build.gradle.kts:230-280](file://app/build.gradle.kts#L230-L280)

## Troubleshooting Guide

### Signed Package Mismatch

Symptom: a fork update refuses to replace the existing installation, or Play reports a different signing key.

Diagnostic steps:

1. Inspect the installed package ID:

   ```bash
   adb shell pm list packages | grep chmouel
   ```

2. Print the bundle certificate:

   ```bash
   apksigner verify --print-certs app-play-release.aab
   ```

3. Compare the fingerprint against `1B:FA:19:49:B1:65:AA:E6:85:7C:28:13:C0:CF:C7:53:00:21:36:A1:0E:65:C6:A5:63:F9:CE:64:FC:4F:4B:AA`.

Common causes and fixes:

| Cause | Fix |
|---|---|
| Released with debug key | Repeat the release with `liseur-fork` |
| Changed `applicationId` | Restore `com.chmouel.liesel.fork`; `dev` must be suffixed, not renamed |
| Accidentally imported official keystore | Use the fork keystore under `Documents\liseur-fork-signing` |
| `keystore.properties` missing | Leave the build unsigned or restore it; never skip fork signing |
| Key fingerprint changed without updating trust | Treat this as a real security event; existing installs cannot upgrade until identity is reconciled |
| Official vs fork key mixed by hand | Always pin `keyAlias` to `liseur-fork` |

If the key has been rotated, the safest recovery is to inform existing users to uninstall and reinstall the fork, while verifying that the new key fingerprint is clearly documented and the new `keystore.properties` entry is validated before the next release.

**Section sources**
- [MY_CHANGES.md:1-60](file://MY_CHANGES.md#L1-L60)
- [app/build.gradle.kts:23-60](file://app/build.gradle.kts#L23-L60)

### Metadata Mismatch

Symptom: `fastlane android screenshots` or `feature_graphic` refuses the upload, or Play returns an invalid edit.

Cause categories:

1. Play returned a language code with no corresponding `fastlane/metadata/android/<language>/images` directory.
2. A feature graphic PNG is missing for one of the requested languages.
3. Images violate Play's accepted dimensions or format checks.
4. An attempt to edit protected listing fields that do not live in the repository.
5. A version code passed to Fastlane does not exist on the target track.

Fix sequence:

1. Run the image checker before calling Play:

   ```bash
   ./hack/store-images --check phoneScreenshots tenInchScreenshots
   ./hack/store-images --check --feature-graphic <paths>
   ```

2. Regenerate images with:

   ```bash
   make screenshots
   make feature-graphic
   ```

3. Push only screenshots or feature graphics through Fastlane if metadata itself changed elsewhere in the Play Console.

4. Protect sensitive listing changes by using:

   ```bash
   PLAY_VALIDATE_ONLY=true fastlane android screenshots
   ```

   Then repeat without `PLAY_VALIDATE_ONLY=true` after reviewing the staged edit.

Avoid editing the Play Console text directly when an equivalent file exists under `fastlane/metadata/android`. The repo should remain the source of truth for translated description lines, short descriptions, titles, and changelogs.

**Section sources**
- [fastlane/Fastfile:120-200](file://fastlane/Fastfile#L120-L200)
- [fastlane/Fastfile:200-261](file://fastlane/Fastfile#L200-L261)

### Failed Fastlane Uploads

| Error Condition | Likely Cause | Recommended Action |
|---|---|---|
| No bundle found | Bundle output path does not exist | Run `make bundle` from repository root before invoking Fastlane |
| Invalid version code | Non-integer or zero value passed | Pass a positive integer or let `liseur_version_code()` read from `app/build.gradle.kts` |
| `no versionCode in app/build.gradle.kts` | Gradle build script parsing failed | Verify the `versionCode = ...` line still exists |
| Images refused by Play | Dimensions or format not approved | Run `hack/store-images` and regenerate through `make feature-graphic` |
| Feature graphic missing for language | Language requested but PNG absent | Narrow the `languages:` option to languages having feature graphics |
| Protected field edit rejected | Edited listing declarations outside scope | Keep data safety, content rating, and target audience in the Play Console |
| JSON key invalid | `SUPPLY_JSON_KEY` unset or expired | Regenerate the Google service account JSON and refresh the secret |
| Upload appears to succeed but listing unchanged | Validate mode was used without enabling real edit | Remove `PLAY_VALIDATE_ONLY=true` to make the change |
| Promotion affects unintended builds | Old version code reused | Always pass the explicit version code of the internal build |
| Internal and closed tracks diverge | Build already on closed track was rebuilt with same version code | Promote the intended build; avoid regenerating identical bundles across tracks |

The most reliable promotion pattern is:

1. Build once.
2. Upload to internal.
3. Promote explicitly to the closed track if testing is desired.
4. Promote explicitly to production using the exact same version code.

Never assume a second upload replaced the first: Play treats duplicate version codes on the same track as invalid, which is why promotion—not reupload—is the mechanism for moving a bundle between tracks.

**Section sources**
- [fastlane/Fastfile:60-170](file://fastlane/Fastfile#L60-L170)
- [fastlane/Fastfile:170-261](file://fastlane/Fastfile#L170-L261)

### Common Pre-Release Verification Checklist

```mermaid
flowchart TD
    Start([Begin post-release verification]) --> Package{"Package is<br/>com.chmouel.liesel.fork?"}
    Package -->|"No"| StopFix["Fix applicationId and rebuild"]
    Package -->|"Yes"| Sig{"Fingerprint matches<br/>liseur-fork?"}
    Sig -->|"No"| StopKey["Regenerate using fork keystore"]
    Sig -->|"Yes"| Version{"versionCode and<br/>versionName correct?"}
    Version -->|"No"| StopVersion["Bump app/build.gradle.kts constants"]
    Version -->|"Yes"| Store{"Upload status accepted?"}
    Store -->|"No"| StopUpload["Review error and retry<br/>with validate_only if safe"]
    Store -->|"Yes"| Listings{"Metadata, screenshots,<br/>feature graphic intact?"}
    Listings -->|"No"| FixMetadata["Re-run Fastlane image lanes<br/>and verify listing edit"]
    Listings -->|"Yes"| Tracking{"Changelog and release notes<br/>published?"}
    Tracking -->|"No"| AddNotes["Create changelog and notes"]
    Tracking -->|"Yes"| Done([Release verified])
    StopFix --> Rebuild["Rebuild and re-verify"]
    StopKey --> Rebuild
    StopVersion --> Rebuild
    StopUpload --> Rebuild
    FixMetadata --> Rebuild
    AddNotes --> Done
    Rebuild --> Package
```

**Diagram sources**
- [fastlane/Fastfile:60-200](file://fastlane/Fastfile#L60-L200)
- [Makefile:120-200](file://Makefile#L120-L200)
- [MY_CHANGES.md:1-60](file://MY_CHANGES.md#L1-L60)

## Conclusion

This project separates release concerns cleanly:

- Identity lives in `app/build.gradle.kts`.
- Local orchestration lives in `Makefile`.
- Play automation lives in `fastlane/`.
- Fork identity rules live in `MY_CHANGES.md`.
- Dependency maintenance lives in `.github/dependabot.yml`.
- Contribution expectations live in `.github/pull_request_template.md`.

Safe releases follow the same invariant set:

1. Bump `versionCode`, `versionName`, and `FORK_BUILD` together.
2. Keep `namespace = "com.chmouel.liesel"`, `applicationId = "com.chmouel.liesel.fork"`, and `dev` as `.dev`.
3. Build the bundle first, verify it, then upload.
4. Promote by explicit version code, not by assumed latest build.
5. Synchronize screenshots and feature graphics through Fastlane rather than editing the console.
6. Validate image integrity before opening a Play edit.
7. Confirm signature, package name, and version before tagging.
8. Monitor store status and crashes after promotion.

Following this discipline avoids the three failure modes most likely to affect users: broken upgrades caused by a different signing key, incorrect installs caused by a shared package ID, and degraded store presentation caused by listing metadata drift.