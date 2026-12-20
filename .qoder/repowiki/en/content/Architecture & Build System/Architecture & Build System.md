# Architecture & Build System

<cite>
**Referenced Files in This Document**
- [settings.gradle.kts](file://settings.gradle.kts)
- [build.gradle.kts](file://build.gradle.kts)
- [app/build.gradle.kts](file://app/build.gradle.kts)
- [gradle/libs.versions.toml](file://gradle/libs.versions.toml)
- [AppContainer.kt](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt)
- [LisezrApplication.kt](file://app/src/main/kotlin/com/chmouel/liseur/LisezrApplication.kt)
- [MainActivity.kt](file://app/src/main/kotlin/com/chmouel/liseur/MainActivity.kt)
- [proguard-rules.pro](file://app/proguard-rules.pro)
- [proguard-rules-play.pro](file://app/proguard-rules-play.pro)
- [proguard-rules-dev-optimized.pro](file://app/proguard-rules-dev-optimized.pro)
- [ROADMAP.md](file://docs/ROADMAP.md)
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

Liseur is a single-module Android application built with the Gradle Kotlin DSL and structured as one `:app` module. The project deliberately avoids dependency-injection frameworks (Dagger, Hilt, Koin, etc.) in favor of a hand-written composition root that constructs all shared services at process start. This design keeps the build graph shallow, makes every cross-cutting concern explicit, and allows product flavors (`foss`, `play`) to gate platform-specific integrations cleanly.

This document describes the build system, the layered architecture, the manual composition root, and the security boundaries between flavors. It also notes known gaps such as the lack of schema-migration testing.

## Project Structure

The repository root contains only configuration for multi-module resolution; there is exactly one application module.

```mermaid
graph TB
    subgraph "Repository Root"
        ROOT["Root <br/> settings + plugin versions"]
        LIBS["Version Catalog<br/> gradle/libs.versions.toml"]
    end

    subgraph "Gradle Configuration"
        SETTINGS["settings.gradle.kts<br/> includes ':app' only"]
        ROOT_BUILD["build.gradle.kts<br/> plugin aliases apply false"]
    end

    subgraph "Single Module :app"
        APP_BUILD["app/build.gradle.kts<br/> flavors, build types, compose flags, R8"]
        MAIN["src/main<br/> AppContainer, MainActivity, features"]
        FOSS["src/foss<br/> F-Droid-only code"]
        PLAY["src/play<br/> Play Store-only code"]
        DEV["src/dev<br/> dev-only resources"]
        TESTS["src/test + testFoss / testPlay"]
    end

    SETTINGS --> MAIN
    ROOT --> SETTINGS
    ROOT_BUILD --> APP_BUILD
    LIBS --> APP_BUILD
    APP_BUILD --> MAIN
    APP_BUILD --> FOSS
    APP_BUILD --> PLAY
    APP_BUILD --> DEV
```

**Diagram sources**
- [settings.gradle.kts:1-18](file://settings.gradle.kts#L1-L18)
- [build.gradle.kts:1-8](file://build.gradle.kts#L1-L8)
- [app/build.gradle.kts:1-360](file://app/build.gradle.kts#L1-L360)

### Single-Module Layout

The root `settings.gradle.kts` enables strict centralized version control via `RepositoriesMode.FAIL_ON_PROJECT_REPOS`, declares the three repositories (`google()`, `mavenCentral()`), and includes **only** `:app`. There are no nested modules, no feature modules, and no domain/data split into separate Gradle modules. Instead, layering is enforced purely through package naming under `com.chmouel.liseur`.

The root `build.gradle.kts` applies **no plugins** directly — it only registers the three plugin aliases with `apply false`: `android.application`, `kotlin.compose`, and `ksp`. All actual plugin application happens inside `app/build.gradle.kts`. This is what allows the top-level file to stay stable while AGP/Kotlin/Compose versions upgrade in the catalog.

### Product Flavors

Two flavor dimensions are declared on dimension `distribution`:

| Flavor | Default | Notes |
|---|---|---|
| `play` | Yes | Defines `REPORTING_PROJECT_TOKEN` for telemetry and appends `proguard-rules-play.pro` |
| `foss` | No | Clean F-Droid variant; no Play SDK, no ML Kit translate, no Drive OAuth |

Flavor source sets live under `app/src/{foss,play}`. Code that depends on Play-only APIs (ML Kit translation, Google Drive OAuth via AuthorizationClient) is placed in `app/src/play/...`, while equivalent interfaces or no-op implementations can exist in `app/src/foss/...`. Build-time selection means these dependencies never leak into the other flavor's classpath.

### Build Types

Four build types are defined:

| Type | Minify | Shrink Resources | Signing Notes |
|---|---|---|---|
| `release` | Yes | Yes | Uses `proguard-rules.pro`; optional keystore signing |
| `debug` | No | No | Empty reporting token |
| `dev` | No | No | `.dev` applicationId suffix; 64-bit arm64-v8a ABI filter only |
| `devOptimized` | Yes | Yes | Inherits `dev`; adds `proguard-rules-dev-optimized.pro`; matchingFallbacks `release`,`debug` |

The `dev` type exists so developers can install a work-in-progress alongside the production app without overwriting library data (reading positions, highlights, notes). It has its own package name and therefore its own database and SAF grants. The `devOptimized` type is intended to approximate a release APK size (~25 MB) for transfer over slow links, using the same side-by-side package but with R8 shrinking (without obfuscation) and compressed native libraries.

**Section sources**
- [settings.gradle.kts:1-18](file://settings.gradle.kts#L1-L18)
- [build.gradle.kts:1-8](file://build.gradle.kts#L1-L8)
- [app/build.gradle.kts:1-360](file://app/build.gradle.kts#L1-L360)

## Core Components

At runtime, the application bootstraps a small set of global services assembled by the hand-written composition root `AppContainer`, which is exposed on any `Context` via the `container` property extension.

```mermaid
classDiagram
    class LisezrApplication {
        +AppContainer container
        +onConfigurationChanged(Configuration) void
        +onCreate() void
        +newImageLoader(PlatformContext) ImageLoader
    }

    class AppContainer {
        +AndroidNetworkAvailability networkAvailability
        +DefaultHttpClient httpClient
        +CoroutineScope applicationScope
        +PublicationOpener publicationOpener
        +RoomDatabase database
        +ReadingSessionManager readingSessions
        +RemoteAccountRepository remoteAccount
        +PositionSyncCoordinator positionSync
        +LiveSyncConnector liveSync
        +LibrarySyncBackend librarySync
        +launchAppWide(block) Job
    }

    class Database {
        +bookDao() BookDao
        +readingSessionDao() ReadingSessionDao
        +remoteServerDao() RemoteServerDao
        +withTransaction(block) Unit
    }

    class ReadingSessionManager {
        +resume() void
        +suspend() void
    }

    LisezrApplication --> AppContainer : "constructs at startup"
    AppContainer --> Database : "creates Room instance"
    AppContainer --> ReadingSessionManager : "wires DAO and scope"
    AppContainer --> PublicationOpener : "wraps parser + asset retriever"
```

**Diagram sources**
- [LisezrApplication.kt:1-215](file://app/src/main/kotlin/com/chmouel/liseur/LisezrApplication.kt#L1-L215)
- [AppContainer.kt:134-500](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L134-L500)

### Services Constructed by the Composition Root

The following table lists the major services instantiated in `AppContainer` and their responsibilities.

| Service | Purpose |
|---|---|
| `AndroidNetworkAvailability` | Surface connectivity state used by sync and UI |
| `DefaultHttpClient` | Shared OkHttp-based HTTP client for Readium and remote calls |
| `PublicationOpener` | Wraps `DefaultPublicationParser` with an asset retriever and the shared HTTP client |
| `LiseurDatabase` (Room) | Central persistence: books, sessions, progress, annotations, accounts |
| `TranslationCacheDatabase` | Separate per-book sentence translation cache |
| `CompanionDatabase` | Per-user chapter recaps and companion metadata |
| `ReadingSessionManager` | Tracks active reading sessions and reports usage events |
| `RemoteAccountRepository` | Stores and resolves server credentials and account state |
| `PositionSyncCoordinator` | Orchestrates position uploads/downloads across backends |
| `LiveSyncConnector` | Manages foreground/background live-sync lifecycle |
| `LibrarySyncBackend` (via factory) | Abstraction over server-backed library sync |

Additional collaborators include `BookRemoval`, `SavedTranslations`, `AccountTranslationClears`, `HomeQuotes`, `EInkDisplay`, `WidgetUpdater`, and `translationAdmissions`.

### Startup Wiring in LisezrApplication

`LisezrApplication.onCreate()` performs the following ordered steps:

1. Install a local crash handler.
2. Adopt legacy locale choice and apply the process default language.
3. Instantiate `AppContainer(this)`, which builds all shared services.
4. In a background scope: check for unreadable accounts, retire the starter Gutenberg shelf, prime the remote account (eagerly loading credentials so the first screenful does not block), and prime the BookOrbit session.
5. Resume the reading tracker and the library sync.
6. Schedule periodic `PositionSyncWorker`.
7. Retire legacy widget workers.
8. Register a foreground lifecycle observer for debounced sync-on-resume.

The `container` property exposed on `Context` is the single access point that every screen, view model, and worker uses to reach shared services — there is no framework-provided injector.

**Section sources**
- [LisezrApplication.kt:1-215](file://app/src/main/kotlin/com/chmouel/liseur/LisezrApplication.kt#L1-L215)
- [AppContainer.kt:134-500](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L134-L500)
- [AppContainer.kt:766-780](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L766-L780)
- [AppContainer.kt:1164-1266](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L1164-L1266)

## Architecture Overview

The codebase follows a deliberate four-layer discipline enforced by package names rather than Gradle module boundaries.

```mermaid
flowchart TD
    PRESENTATION["presentation<br/> ui/ → Compose screens, navigation, theming"]
    DOMAIN["domain<br/> pure Kotlin, framework-free business rules"]
    DATA["data<br/> Room entities, DAOs, remote repositories"]
    ENGINE["external engines<br/> Readium, Media3, ML Kit, Rhino"]

    PRESENTATION --> DOMAIN
    DOMAIN --> DATA
    DATA --> ENGINE

    ENTRY["MainActivity → ui/navigation"]
    ENTRY --> FEATURE_SCREENS["feature screens<br/> library / reader / settings"]
    FEATURE_SCREENS --> DOMAIN
    DOMAIN --> DATA
    DATA --> ENGINE
```

### Layer Responsibilities

| Layer | Package Area | Responsibilities | External Frameworks Allowed |
|---|---|---|---|
| Presentation | `ui/*` | Compose UI, navigation, theming, widgets | Compose, Material3, Navigation3, Glide-like Coil |
| Domain | `domain/` | Pure Kotlin business rules, no Android | None (pure Kotlin) |
| Data | `data/db`, `data/remote`, `data/settings`, `data/library`, `data/calibre`, `data/komga`, `data/liseursync`, `data/kosync`, `data/bookorbit`, `data/quotes` | Room databases, DAOs, credential ciphering, remote HTTP clients, backup/export | Room, OkHttp, Work Manager |
| External Engines | `reader/`, `translate/`, `readaloud/`, `providers/`, `sync/`, `companion/` | Readium publication parsing/streaming, Media3 playback, ML Kit text translation, Rhino scripting, TTS server keys | Readium toolkit, Media3, ML Kit Translate, Rhino |

The domain layer is intentionally framework-free so that business rules are unit-testable without Android dependencies. The data layer owns Room schemas and remote repository contracts. The external-engine layer isolates third-party toolkits that are hard to mock.

### Intentional Absence of a DI Framework

The project explicitly rejects Dagger, Hilt, Koin, Kodein, and similar frameworks. The documented rationale is that a hand-written composition root avoids:

- Hidden initialization order and lifecycle coupling.
- Hard-to-read injection graphs that span many files.
- Extra compile time and bytecode from annotation processors beyond `ksp`.
- Tests being forced to run through a framework container instead of constructing values directly.

This approach is consistent with the project's philosophy recorded in `docs/ROADMAP.md`, which prioritizes readability and deterministic bootstrap over framework elegance.

**Section sources**
- [AppContainer.kt:134-145](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L134-L145)
- [ROADMAP.md](file://docs/ROADMAP.md)

## Detailed Component Analysis

### AppContainer — Hand-Written Composition Root

`AppContainer` is a plain class constructed with an `android.content.Context`. It holds the following categories of state:

- **Infrastructure**: `networkAvailability`, `httpClient`, `assetRetriever`, `publicationOpener`, `translationPublicationOpener`.
- **Persistence**: `database` (main), `savedTranslations` (translation cache), `companionStore` (companion recaps), `quoteDatabase` (home quotes).
- **Lifecycle work**: `applicationScope` — a long-lived `SupervisorJob + Dispatchers.IO` for work that must outlive screens. A public `launchAppWide` helper exposes this scope.
- **Domain coordination**: `readingSessions`, `bookRemoval`, `accountTranslationClears`, `translationAdmissions`, `pageTranslations(bookUrl)`.
- **External orchestration**: `librarySync` (via `LibrarySyncBackendFactory.create`), `positionSync` (`PositionSyncCoordinator`), `liveSync` (`LiveSyncConnector`).

A crucial design detail is lazy database construction for translation and companion caches: the `TranslationCacheDatabase` and `CompanionDatabase` are only opened when a translation or recap actually needs them, and they self-clean via `sweep()` when the main library invalidation tracker reports changed book URLs.

Another important pattern is transactional book removal. `BookRemoval` is constructed with `inTransaction = { database.withTransaction { ... } }`, ensuring that removing a book from the library, dropping sessions, progress, annotations, evaluations, metadata overrides, glossary entries, and BookOrbit bindings happens atomically.

```mermaid
sequenceDiagram
    participant Main as "MainActivity"
    participant Container as "AppContainer"
    participant DB as "Room Database"
    participant Sync as "PositionSyncCoordinator"
    participant Live as "LiveSyncConnector"
    participant Backend as "LibrarySyncBackend"

    Main->>Container: get readingSessions, remoteAccount, librarySync
    Container->>DB: query bookDao().presentUrls(...)
    DB-->>Container: list of present URLs
    Main->>Sync: request(SyncScope.Full, now)
    Sync->>Backend: persist position via backend
    Main->>Live: foreground()
    Live->>Backend: start live topic monitoring
    Backend-->>Live: changes pushed over network
```

**Diagram sources**
- [AppContainer.kt:183-235](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L183-L235)
- [AppContainer.kt:1164-1266](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L1164-L1266)

#### Class Diagram of Key Collaborators

```mermaid
classDiagram
    class AppContainer {
        +AndroidNetworkAvailability networkAvailability
        +DefaultHttpClient httpClient
        +CoroutineScope applicationScope
        +PublicationOpener publicationOpener
        +LiseurDatabase database
        +ReadingSessionManager readingSessions
        +RemoteAccountRepository remoteAccount
        +PositionSyncCoordinator positionSync
        +LiveSyncConnector liveSync
        +LibrarySyncBackend librarySync
        +SavedTranslations savedTranslations
        +CompanionStore companionStore
        +PageTranslationCache pageTranslations(url)
        +BookRemoval bookRemoval
        +AccountTranslationClears accountTranslationClears
    }

    class ReadingSessionManager {
        +resume() void
        +pause() void
    }

    class PositionSyncCoordinator {
        +request(scope, timestamp) Job
    }

    class LiveSyncConnector {
        +foreground() void
        +background() void
    }

    class LibrarySyncBackend {
        +isActive() Boolean
        +schedulePeriodic(context) void
    }

    AppContainer --> ReadingSessionManager : "creates"
    AppContainer --> PositionSyncCoordinator : "creates"
    AppContainer --> LiveSyncConnector : "creates"
    AppContainer --> LibrarySyncBackend : "factory creates"
```

**Diagram sources**
- [AppContainer.kt:183-500](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L183-L500)
- [AppContainer.kt:766-780](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L766-L780)
- [AppContainer.kt:1164-1266](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L1164-L1266)

### MainActivity and Navigation

`MainActivity` is the application entry point for the main screen flow. It hosts the tab pager (`MainTabBar`, `TabPager`) and routes to feature screens — library, reader, stats, vocabulary, settings, and the reading companion.

The navigation strategy combines Jetpack Compose's adaptive navigation 3 (`adaptive-navigation3`, `ListDetailSceneStrategy`) with the custom `NavigationEventDispatcher` from the `navigation-event` library. Routes are modeled as sealed classes/types in `ui.navigation` (e.g., `Route`, `MainTab`, `MainTabsState`) and the activity maintains a launch stack that survives rotations.

The `ui/navigation` package provides helpers such as `push`, `pop`, `openSettingsResult`, `selectTab`, `mainTab`, `mainTabBarSpace`, and `contentKey`, which keep route manipulation declarative and testable.

```mermaid
flowchart TD
    START(["MainActivity.onCreate"]) --> SET_CONTENT["setContent(LiseurTheme)"]
    SET_CONTENT --> TAB_STATE["rememberMainTabsState"]
    TAB_STATE --> TAB_BAR["MainTabBar"]
    TAB_BAR --> LIBRARY["LibraryScreen"]
    TAB_BAR --> READER["ReaderActivity / Reader screen"]
    TAB_BAR --> STATS["ReadingStatsScreen"]
    TAB_BAR --> VOCAB["VocabularyScreen"]
    TAB_BAR --> SETTINGS["SettingsScreen + nested pages"]
    SETTINGS --> ACCOUNT["ServerAccountScreen"]
    LIBRARY --> BOOK_DETAILS["BookDetailsScreen"]
    LIBRARY --> SERIES["SeriesScreen"]
```

**Diagram sources**
- [MainActivity.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/MainActivity.kt#L1-L200)

**Section sources**
- [MainActivity.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/MainActivity.kt#L1-L200)

## Dependency Analysis

All third-party versions are centralized in the version catalog at `gradle/libs.versions.toml`. The catalog groups related libraries under `[versions]` and exposes them as named artifacts under `[libraries]`, which the app module imports via `alias(libs.plugins.*)` and `libs.<name>`.

### Version Catalog Categories

| Category | Notable Versions | Notes |
|---|---|---|
| Platform | AGP `9.5.3`, Kotlin Compose plugin `2.4.21`, KSP `2.3.14` | Pinned centrally |
| Lifecycle & Activity | Lifecycle `2.11.0`, Activity Compose `1.13.0`, Fragment Compose `1.9.1` | Used throughout ViewModel/UI layers |
| Compose BOM | `composeBom = 2026.11.01` | BOM coordinates `compose-ui`, `compose-material3`, `compose-ui-tooling*` |
| Reader Engine | Readium `3.4.0` | Includes `readium-shared`, `readium-streamer`, `readium-navigator`, `readium-navigator-media-tts` |
| Playback | Media3 `1.11.0` | `media3-session`, `media3-exoplayer`, `media3-datasource-okhttp` |
| Persistence | Room `2.8.5` | `room-runtime`, `room-ktx`, `room-compiler`, `room-testing` |
| Imaging | Coil `3.6.3`, androidsvg `1.4` | `coil-compose`, `coil-network-okhttp`, `androidsvg-aar` |
| Networking | OkHttp `5.5.1`, jsoup `1.24.1` | `okhttp`, `okhttp-sse`, `json`, `documentfile` |
| Background | Work Manager `2.12.0` | `work-runtime-ktx` for sync workers |
| Widgets | Glance `1.2.0` | `glance-appwidget`, `glance-material3` |
| Account/Telemetry | PostHog `4.1.0`, Play Services Auth `22.0.0`, ML Kit Translate `17.0.3` | Play flavor only |
| Scripting | Rhino `1.9.2` | Embedded JS engine |
| Testing | Robolectric `4.18.1`, JUnit `4.13.2`, MockWebServer | Test scope only |
| Fork-only | ONNX Runtime `1.32.0` | MoxhiMT on-device translator |

### Build-Time Flags and Compiler Options

| Setting | Location | Value / Effect |
|---|---|---|
| `includeSourceInformation` | `app/build.gradle.kts` `composeCompiler {}` | `false` — shrinks generated composables |
| `includeTraceMarkers` | `app/build.gradle.kts` `composeCompiler {}` | `false` — shrinks generated composables |
| `compileOptions.sourceCompatibility` | `app/build.gradle.kts` | `JavaVersion.VERSION_17` |
| `compileOptions.targetCompatibility` | `app/build.gradle.kts` | `JavaVersion.VERSION_17` |
| `isCoreLibraryDesugaringEnabled` | `app/build.gradle.kts` | `true` — required by the Readium toolkit |
| `lint.disable += MissingTranslation` | `app/build.gradle.kts` | Fork-specific, allows partial `values-vi` |
| `generateLocaleConfig` | `app/build.gradle.kts` | `true` — Android 13+ per-app languages |

The two Compose compiler flags are disabled specifically because `ReaderScreen` approaches the JVM's 64 KB method-size limit once upstream grows further. Dropping the debug-only source information and trace markers shrinks every generated composable with no behavioral change; the comment marks the change as temporary until `ReaderScreen` is split upstream.

**Section sources**
- [gradle/libs.versions.toml:1-103](file://gradle/libs.versions.toml#L1-L103)
- [app/build.gradle.kts:1-360](file://app/build.gradle.kts#L1-L360)

## Performance Considerations

### Method-Size Pressure in ReaderScreen

`ReaderScreen` sits near the JVM 64 KB method-size boundary. The Compose compiler's `includeSourceInformation` and `includeTraceMarkers` options were both disabled to reduce the size of generated composables. Without this, `make run` and release builds risk failing method-size limits during generation. The intent is documented as a fork hook marker and should be reverted once the reader screen is refactored upstream.

### APK Size Optimization

| Strategy | Applies To | Effect |
|---|---|---|
| R8 minification + resource shrinking | `release`, `devOptimized` | Removes unused code/resources |
| NDK ABI filtering (`arm64-v8a`) | `dev` | Cuts ~45 MB from the APK on physical 64-bit ARM phones |
| Matching fallbacks (`release`, `debug`) | `devOptimized` | Keeps behavior aligned with release while still testable |
| Pre-stripped native libs in AARs | All | AGP strip would re-tie bytes to a specific NDK |

### JNI Stripping and Packaging Excludes

Native code ships prebuilt inside library AARs. The build config explicitly leaves the stripping decision to the AAR authors and lets AGP keep those bytes unchanged. Resource packaging excludes `/META-INF/{AL2.0,LGPL2.1}` to avoid duplicate licensing metadata from transitive dependencies.

### Foreground Sync Debounce

Foreground syncing is debounced via `lastForegroundSyncAt` and `FOREGROUND_SYNC_DEBOUNCE_MS` so that flicking to another app and back does not trigger a full sync round trip on every resume. The decision whether a sync is due is computed from the last written timestamps via `shouldSyncOnForeground`, plus the library sync's own `shouldSyncOnForeground(now)` signal.

**Section sources**
- [app/build.gradle.kts:1-360](file://app/build.gradle.kts#L1-L360)
- [LisezrApplication.kt:1-215](file://app/src/main/kotlin/com/chmouel/liseur/LisezrApplication.kt#L1-L215)

## Troubleshooting Guide

### Release Signing Is Optional

If `keystore.properties` is missing, the release build stays unsigned instead of failing. If the file exists but lacks `storeFile`, `storePassword`, `keyAlias`, or `keyPassword`, or if `storeFile` points to a non-file path, the build fails fast with a descriptive `GradleException`. V3 signing is enabled so key rotation does not break updates.

### Reporting Consent Guard

When the `officialPlayRelease` property is `"true"`, the build requires the `LISEUR_REPORTING_CONSENT_REVIEWED` environment variable to equal `"true"`. This prevents accidental publication of a build that may collect telemetry without proper consent review.

### Translation Cache Corruption

Translation storage is split across `TranslationCacheDatabase` plus its SQLite WAL/SHM files. When a book URL disappears from the library, `clearBookTranslations` pauses the whole-book job, invalidates preparation, clears the store, notifies the Moxhi translator cache tracker, and—if there were account clears pending—requests a book sync. Uncaught exceptions are logged but swallowed so a bad clear cannot abort a user action.

### Known Gap — Schema Migration Testing

The project maintains JSON schema snapshots under `app/schemas/` for every Room database (`LiseurDatabase` has snapshots up to version 91, `BookOrbitCfiRecord` and others have fewer). However, the `room-testing` artifact is listed in the catalog without a corresponding assertion in the build that verifies `app/schemas/**` matches the current `@Database(version = …)` declarations. New migration changes can therefore drift silently against the checked-in snapshots unless a developer validates them manually after running the schema generator.

**Section sources**
- [app/build.gradle.kts:1-360](file://app/build.gradle.kts#L1-L360)
- [AppContainer.kt:235-367](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L235-L367)

## Conclusion

Liseur's build system is intentionally minimal: one `:app` module, strict centralized repositories, a small version catalog, and four carefully chosen build configurations. Its architecture is equally deliberate — a four-layer split enforced by packages rather than modules, a hand-written composition root that makes every cross-cutting service visible, and flavor-gated integration behind `foss`/`play` source sets.

The most consequential architectural decisions are:

- **No DI framework.** `AppContainer` plus `Context.container` give deterministic, inspectable bootstrap logic at the cost of maintaining assembly by hand.
- **Composition, not inheritance.** Services are composed together at startup; the `librarySync`, `positionSync`, and `liveSync` trio form a tight feedback loop around foreground/backgrond lifecycle.
- **Intentional compression.** Compose compiler diagnostics are stripped because `ReaderScreen` is close to the method-size limit; NDK stripping is left to prebuilt AARs to keep byte identity stable; ABI filtering cuts APK size dramatically for developer builds.

Known risks are primarily around the growing single-module monolith — method-size pressure in `ReaderScreen`, and schema snapshot tests that are not asserted as part of the build — both flagged explicitly in the source so future contributors see the trade-offs.