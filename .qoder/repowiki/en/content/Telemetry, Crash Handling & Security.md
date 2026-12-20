# Telemetry, Crash Handling & Security

<cite>
**Referenced Files in This Document**
- [UsageReporting.kt](file://app/src/main/kotlin/com/chmouel/liseur/insights/UsageReporting.kt)
- [PostHogUsageReporting.kt](file://app/src/play/kotlin/com/chmouel/liseur/insights/PostHogUsageReporting.kt)
- [LocalCrashReport.kt](file://app/src/play/kotlin/com/chmouel/liseur/insights/LocalCrashReport.kt)
- [FossReportingTest.kt](file://app/src/testFoss/kotlin/com/chmouel/liseur/insights/FossReportingTest.kt)
- [LocalCrashReportTest.kt](file://app/src/testFoss/kotlin/com/chmouel/liseur/insights/LocalCrashReportTest.kt)
- [ReportingTest.kt](file://app/src/testPlay/kotlin/com/chmouel/liseur/insights/ReportingTest.kt)
- [SecretCipher.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/security/SecretCipher.kt)
- [CredentialCipher.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CredentialCipher.kt)
- [SettingsBackupRepository.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/library/SettingsBackupRepository.kt)
- [BackupEncryption.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/library/BackupEncryption.kt)
- [AppContainer.kt](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt)
- [MainActivity.kt](file://app/src/main/kotlin/com/chmouel/liseur/MainActivity.kt)
- [LisezrApplication.kt](file://app/src/main/kotlin/com/chmouel/liseur/LiseurApplication.kt)
- [build.gradle.kts](file://app/build.gradle.kts)
- [POSTHOG.md](file://docs/POSTHOG.md)
- [PRIVACY.md](file://docs/PRIVACY.md)
</cite>

## Table of Contents

1. Introduction
2. Project Structure
3. Core Components
4. Architecture Overview
5. Detailed Component Analysis
6. Dependency Analysis
7. Performance Considerations
8. Troubleshooting Guide
9. Conclusion

## Introduction

This document describes Liseur's privacy-preserving telemetry, local crash handling, and credential-security implementation. Only Google Play builds send automatic usage reports through PostHog; the F-Droid and GitHub `foss` build ships without the SDK or automatic reporting. Both flavors keep crashes locally, but only the Play flavor offers an upload path.

The guidance applies to developers maintaining either distribution: do not add user-visible personal information to events, respect opt-out everywhere in the reporting pipeline, and never introduce telemetry behavior into a `foss` source set.

[No sources needed since this section summarizes without analyzing specific files]

## Project Structure

Telemetry and crash handling are split across shared Kotlin contracts and flavor-specific implementations:

- **Shared contract**: the core event model and capability interface live in the main source set.
- **Play flavor**: contains the PostHog transport, local crash persistence, provider classification, and preferences.
- **F-Droid flavor**: provides stubs that disable reporting while still exposing the same interfaces for non-telemetry callers.
- **Security utilities**: Keystore-backed encryption lives in the main source set and is used by credential and backup code paths.
- **Tests**: FOSS tests assert that reporting cannot be enabled or leak settings entries; Play tests validate queue gating, opt-out, batching, and payload filtering.

```mermaid
graph TB
    subgraph "Main source set"
        Usage["UsageReporting<br/>event enum + API"]
        Secret["SecretCipher<br/>AES/GCM via Android Keystore"]
        Backup["SettingsBackupRepository<br/>backups + credentials"]
    end

    subgraph "Play flavor"
        PH["PostHogUsageReporting<br/>PostHog queue + transport"]
        LocalCrash["LocalCrashReport<br/>local persistence hooks"]
        Preferences["ReportingPreference<br/>no-backup-file storage"]
    end

    subgraph "FOSS flavor"
        Stub["FlavorUsageReporting<br/>disabled stub"]
        EmptyCrash["Empty local handler<br/>return false"]
    end

    Usage --> PH
    Usage --> Stub
    PH --> Preferences
    PH --> Secret
    Backup --> Secret
    LocalCrash --> PH
```

**Diagram sources**
- [UsageReporting.kt:5-80](file://app/src/main/kotlin/com/chmouel/liseur/insights/UsageReporting.kt#L5-L80)
- [PostHogUsageReporting.kt:40-85](file://app/src/play/kotlin/com/chmouel/liseur/insights/PostHogUsageReporting.kt#L40-L85)
- [LocalCrashReport.kt:1-11](file://app/src/play/kotlin/com/chmouel/liseur/insights/LocalCrashReport.kt#L1-L11)
- [SecretCipher.kt:1-75](file://app/src/main/kotlin/com/chmouel/liseur/data/security/SecretCipher.kt#L1-L75)
- [SettingsBackupRepository.kt:820-880](file://app/src/main/kotlin/com/chmouel/liseur/data/library/SettingsBackupRepository.kt#L820-L880)

**Section sources**
- [UsageReporting.kt:5-80](file://app/src/main/kotlin/com/chmouel/liseur/insights/UsageReporting.kt#L5-L80)
- [build.gradle.kts:146-177](file://app/build.gradle.kts#L146-L177)
- [AppContainer.kt:575-580](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L575-L580)

## Core Components

### Telemetry API

`UsageEvent` lists every allowed event with its wire name and fixed feature category. It also exposes utility helpers such as reading-session bucketing and the `ServerTypeProperty` used by foreground reports. The `UsageReporting` interface documents its contract: optional session and foreground entry points, screen tagging, a guarded capture method, and an enabled state flow. Property maps are intentionally small because the transport layer has a payload allowlist.

**Section sources**
- [UsageReporting.kt:5-80](file://app/src/main/kotlin/com/chmouel/liseur/insights/UsageReporting.kt#L5-L80)

### Play Flavor Reporting Implementation

`PostHogUsageReporting` manages lifecycle, identity, the queue directory, network transport, and opt-out semantics. Each installation uses a distinct `noBackupFilesDir` folder so an older queued identity cannot be sent after re-enablement. Delivery is limited to `/i/v1/analytics/events`, with a short call timeout and rejection for disabled reporting or wrong endpoints. Provider properties are collected asynchronously and attached before dispatch unless the startup hold limit of 64 items is exceeded.

**Section sources**
- [PostHogUsageReporting.kt:36-113](file://app/src/play/kotlin/com/chmouel/liseur/insights/PostHogUsageReporting.kt#L36-L113)
- [PostHogUsageReporting.kt:115-200](file://app/src/play/kotlin/com/chmouel/liseur/insights/PostHogUsageReporting.kt#L115-L200)

### Local Crash Report Hooks

The Play flavor installs a real local crash handler, while the FOSS flavor returns no pending report and an empty composable prompt. Shared code can safely check whether a sanitization draft should appear without knowing which distribution is running.

**Section sources**
- [LocalCrashReport.kt:1-11](file://app/src/play/kotlin/com/chmouel/liseur/insights/LocalCrashReport.kt#L1-L11)
- [MainActivity.kt:319](file://app/src/main/kotlin/com/chmouel/liseur/MainActivity.kt#L319)

### Keystore Backed Secrets

`SecretCipher` encrypts secrets using AES/GCM/NoPadding with a generated Android Keystore key under a unique alias. Encryption always writes the initialization vector and ciphertext. Decryption returns null when the secret or underlying Keystore key cannot be recovered rather than crashing callers.

**Section sources**
- [SecretCipher.kt:1-75](file://app/src/main/kotlin/com/chmouel/liseur/data/security/SecretCipher.kt#L1-L75)

### Credential Storage

`CredentialCipher` wraps `SecretCipher` with a stable alias so server passwords and access tokens are kept out of plain-text database rows. When restoring backups, unreadable encrypted connections fail gracefully with a password error rather than losing unrelated settings.

**Section sources**
- [CredentialCipher.kt:1-25](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CredentialCipher.kt#L1-L25)
- [SettingsBackupRepository.kt:855-882](file://app/src/main/kotlin/com/chmouel/liseur/data/library/SettingsBackupRepository.kt#L855-L882)

## Architecture Overview

```mermaid
sequenceDiagram
    participant App as "App UI / Service"
    participant Container as "AppContainer"
    participant Reporting as "UsageReporting"
    participant PH as "PostHogUsageReporting"
    participant Queue as "PostHogQueue"
    participant Endpoint as "PostHog EU endpoint"

    App->>Container: Read usageReporting instance
    Container-->>App: UsageReporting binding
    App->>Reporting: capture(event, properties)
    Reporting->>PH: capture(...)
    PH->>PH: beforeAdmission gate
    PH->>Queue: enqueue sanitized event
    Note over PH,Queue: Provider values may attach later
    PH->>Endpoint: HTTP POST /i/v1/analytics/events
    Endpoint-->>PH: JSON result used for retry matching
    App->>Reporting: beginForeground()
    Reporting->>PH: app_foregrounded with server_type
    Note over PH: Transport rejects all other endpoints
```

**Diagram sources**
- [AppContainer.kt:575-580](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L575-L580)
- [UsageReporting.kt:70-80](file://app/src/main/kotlin/com/chmouel/liseur/insights/UsageReporting.kt#L70-L80)
- [PostHogUsageReporting.kt:36-150](file://app/src/play/kotlin/com/chmouel/liseur/insights/PostHogUsageReporting.kt#L36-L150)

## Detailed Component Analysis

### Usage Events and Their Scope

Every event in the shared enum must remain machine-readable and free of private content. Reader sessions use four bucketed time ranges instead of exact durations; translation, read-aloud, and position-sync outcomes fall into fixed categories. Companion events describe feature surfaces and broad lookup outcomes rather than profile contents. Vocabulary Builder emits one event per meaningful success, rejecting duplicate collection, rejected ratings, failed undo attempts, and imports.

The server-kind probe carries only its whitelisted category and always includes a value, including `none` for the absence of a primary connected server. Addresses, ports, library names, account identities, book identifiers, and detailed errors are excluded from telemetry payloads.

**Section sources**
- [UsageReporting.kt:5-69](file://app/src/main/kotlin/com/chmouel/liseur/insights/UsageReporting.kt#L5-L69)
- [POSTHOG.md:70-140](file://docs/POSTHOG.md#L70-L140)
- [PRIVACY.md:20-110](file://docs/PRIVACY.md#L20-L110)

### Consent, Opt-Out, and Distribution Gating

Opt-out is persisted outside the system settings backup directory so disabling reporting does not follow a restore. Turning reporting off clears held events, cancels in-flight requests, closes previous queues, and generates a new installation identifier. Re-enabling does not replay the disabled period. An already delivered request cannot be recalled after submission.

Distribution gating happens at three levels:

| Level | Behavior |
|---|---|
| Gradle flavor | `play` is default and defines the reporting token and ProGuard rules; `foss` remains an empty dimension. |
| Build type | Debug and dev builds clear the reporting token, preventing accidental use of the production project ID. |
| Official release | `officialPlayRelease=true` requires the consent-review environment variable. |

FOSS builds cannot enable reporting even if pre-existing preference data claims otherwise, and they do not expose a `usage_reporting` settings entry.

**Section sources**
- [build.gradle.kts:50-59](file://app/build.gradle.kts#L50-L59)
- [build.gradle.kts:146-177](file://app/build.gradle.kts#L146-L177)
- [PostHogUsageReporting.kt:82-113](file://app/src/play/kotlin/com/chmouel/liseur/insights/PostHogUsageReporting.kt#L82-L113)
- [FossReportingTest.kt:20-28](file://app/src/testFoss/kotlin/com/chmouel/liseur/insights/FossReportingTest.kt#L20-L28)

### PostHog Queue and Transport Controls

A custom queue provider records each created queue so the client can be stopped later. A per-installation storage prefix prevents old-identity directories from being reused, and stale directories are removed. The OkHttp interceptor blocks delivery if reporting was disabled, the client crashed, or the request targets anything except the analytics batch endpoint. Feature flags, snapshots, person profiles, web vitals, heatmaps, console logs, surveys, and session replay are explicitly disabled.

```mermaid
flowchart TD
    Capture["capture(event, properties)"] --> Admission["beforeAdmission hook"]
    Admission --> Epoch{"Current epoch active?"}
    Epoch -->|No| Drop["Drop event"]
    Epoch -->|Yes| Allowed{"Property map allowed?"}
    Allowed -->|No| Drop
    Allowed --> Held{"Startup held pool below limit?"}
    Held -->|Yes| Hold["Hold until providers ready"]
    Held -->|No| Dispatch["dispatch(pending)"]
    Hold --> ProvidersReady["providersReady(values)"]
    ProvidersReady --> Attach["Merge provider + property values"]
    Attach --> Dispatch
    Dispatch --> Gate{"Sending gate open?"}
    Gate -->|No| Discard["Discard buffered item"]
    Gate -->|Yes| Enqueue["client.capture(...)"]
    Enqueue --> Network["OkHttp interceptor"]
    Network --> AllowedPath{"/i/v1/analytics/events"}
    AllowedPath -->|No| Throw["Abort with IOException"]
    AllowedPath -->|Yes| Response{"Results present"}
    Response -->|Yes| Acknowledge["Match reported events"]
    Response -->|No| Retry["Leave in queue"]
```

**Diagram sources**
- [PostHogUsageReporting.kt:88-150](file://app/src/play/kotlin/com/chmouel/liseur/insights/PostHogUsageReporting.kt#L88-L150)
- [PostHogUsageReporting.kt:152-200](file://app/src/play/kotlin/com/chmouel/liseur/insights/PostHogUsageReporting.kt#L152-L200)
- [POSTHOG.md:15-60](file://docs/POSTHOG.md#L15-L60)

### Local Crash Handler and Optional Upload

A JVM uncaught exception is handled before normal application behavior resumes. The handler persists only the latest report so repeated crashes do not fill device storage indefinitely, then invokes Android's original handler. The Play flavor implements the upload-capable version; the FOSS flavor disables it while still allowing safe instrumentation calls.

```mermaid
stateDiagram-v2
    [*] --> Idle
    Idle --> Collecting : "Uncaught JVM exception"
    Collecting --> Persisted : "Sanitize frame and timestamp"
    Persisted --> Delegate : "Call previous handler"
    Delegate --> Idle : "Next library screen opens"
    Idle --> Prompting : "hasPendingCrashReport()"
    Prompting --> Sent : "User shares report"
    Prompting --> Deleted : "Dismiss or replace crash"
    Sent --> Idle
    Deleted --> Idle
```

**Diagram sources**
- [LocalCrashReportTest.kt:32-60](file://app/src/testFoss/kotlin/com/chmouel/liseur/insights/LocalCrashReportTest.kt#L32-L60)
- [LisezrApplication.kt:45](file://app/src/main/kotlin/com/chmouel/liseur/LisezrApplication.kt#L45)
- [MainActivity.kt:319](file://app/src/main/kotlin/com/chmouel/liseur/MainActivity.kt#L319)

### Encrypted Account Credentials and Backups

Account passwords, OAuth access tokens, refresh tokens, and Gemini/External service keys are encrypted through `SecretCipher`. The key material remains in the Android Keystore and cannot be exported from the device. If the key is lost, decryption returns null instead of raising an exception.

ZIP backups protect connection credentials and account entries with a user-supplied passphrase. During restore, failing to decrypt the connection block does not corrupt previously restored settings; it returns a recoverable password failure. Other archive contents, such as kept translations, are validated separately and may contain unencrypted text even when the archive itself is protected.

| Protected item | Storage protection | Backup protection |
|---|---|---|
| Server and service credentials | AES/GCM key from Android Keystore | Encrypted ZIP block requiring a passphrase |
| Translation cache and recaps | Device-private storage, not Keystore-encrypted | Included in ZIP backups unless cleared |
| Kept whole-book translations | Device-private storage, not Keystore-encrypted | Included in ZIP backups without extra secrecy |
| Installed device identity | Random UUID stored with reporting off-device | Not part of exported backups |

**Section sources**
- [SecretCipher.kt:14-60](file://app/src/main/kotlin/com/chmouel/liseur/data/security/SecretCipher.kt#L14-L60)
- [CredentialCipher.kt:1-25](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CredentialCipher.kt#L1-L25)
- [SettingsBackupRepository.kt:850-895](file://app/src/main/kotlin/com/chmouel/liseur/data/library/SettingsBackupRepository.kt#L850-L895)
- [PRIVACY.md:110-190](file://docs/PRIVACY.md#L110-L190)

## Dependency Analysis

```mermaid
graph LR
    BuildConfig["Gradle REPORTING_PROJECT_TOKEN"] --> PostHogImpl["PostHogUsageReporting"]
    Settings["AppSettingsRepository"] --> PostHogImpl
    PostHogImpl --> ReportingPreference
    PostHogImpl --> SecretCipher
    PostHogImpl --> OkHttpClient
    Usage["UsageReporting"] --> PostHogImpl
    Usage --> FlavorStub["FlavorUsageReporting (foss)"]
    MainActivity --> LocalCrash
    LocalCrash --> PostHogImpl
    CredentialCipher --> SecretCipher
    BackupRestore --> SecretCipher
```

**Diagram sources**
- [build.gradle.kts:146-177](file://app/build.gradle.kts#L146-L177)
- [UsageReporting.kt:70-80](file://app/src/main/kotlin/com/chmouel/liseur/insights/UsageReporting.kt#L70-L80)
- [PostHogUsageReporting.kt:36-85](file://app/src/play/kotlin/com/chmouel/liseur/insights/PostHogUsageReporting.kt#L36-L85)
- [SecretCipher.kt:40-70](file://app/src/main/kotlin/com/chmouel/liseur/data/security/SecretCipher.kt#L40-L70)
- [CredentialCipher.kt:1-25](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CredentialCipher.kt#L1-L25)

**Section sources**
- [PostHogUsageReporting.kt:36-200](file://app/src/play/kotlin/com/chmouel/liseur/insights/PostHogUsageReporting.kt#L36-L200)
- [CredentialsCipher.kt:1-25](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CredentialCipher.kt#L1-L25)
- [SecretCipher.kt:1-75](file://app/src/main/kotlin/com/chmouel/liseur/data/security/SecretCipher.kt#L1-L75)

## Performance Considerations

Use these recommendations because the telemetry module sits on critical UI paths:

- Always pass fixed-string properties and narrow provider strings through the allowlisted map rather than attaching raw configuration objects.
- Keep `beginSession()` short and avoid capturing during heavy synchronous parsing work.
- Do not call capture from tight loops; batch user intent at natural boundaries such as transaction commit points.
- Prefer coarse buckets over raw timestamps, lengths, counts larger than 64, URLs, or file paths.
- Remember that the startup hold buffer limits early captures to 64 items; excess startup captures should be treated as best effort rather than guaranteed.
- Verify minified behavior with both FOSS and Play builds, because R8 may inline small methods that affect timing-sensitive gates.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide

### Missing Play Reports

Check the deployment path first:

1. Confirm the app is a signed `play` release, not `dev`, `debug`, or `fossReleaseRuntimeClasspath`.
2. Verify `REPORTING_PROJECT_TOKEN` is defined in the `play` build flavor and blank for debug/dev.
3. Ensure `distribution=play` appears in the event and `server_type` has one of the approved values.
4. Validate that the PostHog endpoint accepts the batch and includes a top-level `results` object.
5. Disable and re-enable reporting, restart, wait for a foreground event, then flush to confirm a new installation identifier is used.
6. Check the device's `noBackupFilesDir/usage-reporting-queue` directory for stale identity folders.
7. For minified frames, compare `app_version` against the published mapping and retrace instead of matching stack indices.

### False Positive or Sensitive Telemetry

If an unexpected property appears:

1. Search call sites for the property name and remove it from both the producer map and any assumed downstream schema.
2. Inspect `beforeDispatch` and `beforeAdmission` hooks, which control admission order in unit tests.
3. Confirm the provider string is one of the known names; unknown hosts must become `custom`.
4. Run both the FOSS and Play insight test suites to verify no hidden dependency leakage or unintended behavior change.
5. If a crash body contains sensitive text, ensure only sanitized frames and exception classes reach the draft.

### FOSS Reporting Cannot Be Enabled

`FossReportingTest` asserts that pre-existing reporting data cannot activate the feature and that the `usage_reporting` entry is absent from merged settings. If testing changes to `SettingsEntries` or the FOSS flavor settings merge, update that assertion too.

### Crashes Appear Lost

Only the latest crash file survives. Repeated exceptions overwrite the earlier report, and the handler immediately continues delegation to Android. The developer report prompt only appears when `hasPendingCrashReport()` indicates a surviving file.

### Backups Fail to Restore Accounts

A missing or changed Keystore key makes decrypted credentials return null. Restore will surface a password or invalid-archive failure rather than deleting previously applied settings. Test the restoration path offline after forcing a credential reset and again with an intentionally mismatched passphrase.

**Section sources**
- [FossReportingTest.kt:20-28](file://app/src/testFoss/kotlin/com/chmouel/liseur/insights/FossReportingTest.kt#L20-L28)
- [LocalCrashReportTest.kt:17-40](file://app/src/testFoss/kotlin/com/chmouel/liseur/insights/LocalCrashReportTest.kt#L17-L40)
- [LocalCrashReportTest.kt:41-61](file://app/src/testFoss/kotlin/com/chmouel/liseur/insights/LocalCrashReportTest.kt#L41-L61)
- [ReportingTest.kt:70-200](file://app/src/testPlay/kotlin/com/chmouel/liseur/insights/ReportingTest.kt#L70-L200)
- [POSTHOG.md:110-183](file://docs/POSTHOG.md#L110-L183)

## Guidance for Adding New Telemetry Safely

1. Add a single `UsageEvent` with a fixed wire name and its smallest feature category.
2. Capture only after meaningful, user-driven actions complete. Repeat operations should not emit duplicates.
3. Keep properties immutable at capture time and represent providers as fixed names, falling back to `custom` when uncertain.
4. Never include book titles, passages, positions, addresses, account names, credentials, or free-form context.
5. Call `capture` on the shared `UsageReporting` instance from `AppContainer`; do not reference `PostHogUsageReporting` directly.
6. Place flavor-specific transport details in `app/src/play` and leave the main contract unchanged.
7. Avoid instrumenting `foss` resources or flavor-only imports.
8. Respect opt-out at every stage: admission, provider enrichment, queue dispatch, and crash dispatch.
9. Add a verification test when the change affects allowed properties, provider classification, opt-out timing, or build-gating behavior.
10. Update documentation whenever the retention, destination, or collected attribute set changes.

[No sources needed since this section provides procedural guidance]

## Privacy Stance

The privacy policy states that Liseur has no advertising and no required Liseur account. The `foss` build keeps only the latest JVM crash report on the device; users review, copy, share, email, or dismiss it. The Play build collects anonymous usage and crash reports by default unless the user opts out. Its location derives only from city and country after PostHog drops IP and finer geolocation. Reports exclude book content, positions, server addresses, credentials, navigation history, ANR traces, native crash dumps, and performance traces. Uninstalling removes locally stored application data.

**Section sources**
- [PRIVACY.md:1-20](file://docs/PRIVACY.md#L1-L20)
- [PRIVACY.md:20-160](file://docs/PRIVACY.md#L20-L160)
- [PRIVACY.md:160-200](file://docs/PRIVACY.md#L160-L200)

## Instrumentation References

`POSTHOG.md` specifies the pinned SDK version, the MIT dependencies, the fixed `UsageEvent` vocabulary, the distribution tag, the before-send allowlist, the single allowed transport endpoint, and how `options.process_person_profile` is configured. It also documents CI gating, PostHog project transformation filters, publication consent requirements, Data safety declarations, event taxonomies, dashboard metrics, server-kind probing, mapping-based retrace workflows, FOSS dependency verification, and emulator verification steps.

**Section sources**
- [POSTHOG.md:1-60](file://docs/POSTHOG.md#L1-L60)
- [POSTHOG.md:60-140](file://docs/POSTHOG.md#L60-L140)
- [POSTHOG.md:140-183](file://docs/POSTHOG.md#L140-L183)

## Conclusion

Liseur keeps privacy central by constraining telemetry to minimal fixed events, excluding identifiable and operational data, preserving opt-out across activation phases, and protecting credentials through the Android Keystore. The Play flavor adds a controlled PostHog integration behind flavor and release flags, while the FOSS flavor guarantees that no SDK or automatic reporting is compiled into the distribution. Developers can extend insights safely by following the shared event contract, honoring the payload allowlist, and validating both distribution-specific and cross-flavor behavior.

[No sources needed since this section summarizes without analyzing specific files]