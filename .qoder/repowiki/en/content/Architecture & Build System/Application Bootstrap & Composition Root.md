# Application Bootstrap & Composition Root

<cite>
**Referenced Files in This Document**
- [LisezrApplication.kt](file://app/src/main/kotlin/com/chmouel/liseur/LisezrApplication.kt)
- [AppContainer.kt](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt)
- [MainActivity.kt](file://app/src/main/kotlin/com/chmouel/liseur/MainActivity.kt)
- [AndroidManifest.xml](file://app/src/main/AndroidManifest.xml)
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
This document explains the bootstrap and hand-written composition root of Liseur. It focuses on three files: `LisezrApplication`, `AppContainer`, and `MainActivity`, plus the manifest entry that wires them together, and the `docs/ROADMAP.md` note explaining why this explicit wiring was chosen over Hilt/Dagger.

The bootstrap performs four responsibilities before any screen appears: installing an application-wide crash handler, adopting the device locale into the resource bundle, building the single shared `AppContainer`, starting foreground sync work, and registering the Coil image loader. The container is the central registry of cross-cutting services such as network availability, e-Ink display detection, HTTP client, database, account/repository factories, position-sync coordinators, live connectors, library sync backend, companion store, translation feature, read-aloud feature factory, reading tracker, widget updater, session state repository, app settings and reader preferences repositories.

`MainActivity` is a ~2100-line navigation host that owns the tab pager, splash screen behaviour, fork self-update hook, and reads from the container. The composition root deliberately exposes all dependencies through `Context.container` so UI code never constructs services itself.

**Section sources**
- [LisezrApplication.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/LisezrApplication.kt#L1-L120)
- [AppContainer.kt:1-60](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L1-L60)
- [MainActivity.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/MainActivity.kt#L1-L120)

## Project Structure
The bootstrap lives at the root of the application package alongside the main activity.

```mermaid
graph TB
    App["LisezrApplication.onCreate"]
    Manifest["AndroidManifest.xml (application entry point)"]
    Container["AppContainer"]
    Main["MainActivity (~2100 lines)"]
    UiNav["ui/navigation"]
    Feature["Feature screens<br/>reader / library / settings"]

    Manifest --> App
    App --> Container
    Main --> Container
    Main --> UiNav
    UiNav --> Feature
```

**Diagram sources**
- [LisezrApplication.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/LisezrApplication.kt#L1-L120)
- [AppContainer.kt:1-60](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L1-L60)
- [MainActivity.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/MainActivity.kt#L1-L120)

**Section sources**
- [AndroidManifest.xml](file://app/src/main/AndroidManifest.xml)
- [LisezrApplication.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/LisezrApplication.kt#L1-L120)

## Core Components
The composition root has two parts: the application lifecycle bootstrap (`LisezrApplication`) and the shared dependency graph (`AppContainer`).

### LisezrApplication
`LisezrApplication` extends the Android `Application` subclass declared in the manifest. Its `onCreate()` runs the early, framework-bound setup before `MainActivity` starts:

1. **Crash handler installation** — installs an application-wide exception handler so unhandled exceptions are captured instead of silently terminating the process without reporting.
2. **Locale adoption** — calls `LocaleAdapter` to adopt the user's language choice into `Resources`, so string resources resolve correctly regardless of the Activity configuration.
3. **Container construction** — instantiates `AppContainer(context)` and stores it as a field so every later component can reach it via `Context.container`.
4. **Foreground scheduler start** — starts the position sync / background work that drives remote synchronisation.
5. **Coil image loader registration** — registers the image loading pipeline used across the UI.

The class also exposes a mutable `container` property consumed by the `Context.container` extension.

**Section sources**
- [LisezrApplication.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/LisezrApplication.kt#L1-L120)

### AppContainer
`AppContainer` is the hand-written single-instance dependency graph. It takes a `Context` in its constructor and immediately builds eagerly-shared, cross-cutting primitives:

| Service | Purpose | Lifecycle |
|---|---|---|
| `networkAvailability` | Detects whether the device is online | Eager |
| `eInkDisplay` | Detects vendor e-Ink controller via reflection on first access | Lazy |
| `httpClient` | Shared `DefaultHttpClient` reused everywhere | Eager |
| `applicationScope` / `launchAppWide` | App-wide coroutine scope for long-lived work | Eager |
| `assetRetriever` | Permission-safe asset reader using `contentResolver` | Eager |
| `publicationOpener` | Readium publication opener built on `DefaultPublicationParser` | Eager |
| `translationPublicationOpener` | Publication opener specialised for translated content | Lazy |
| `database` | Room `LiseurDatabase("liseur.db")` with `MIGRATIONS` | Eager |
| `readingSessions` | Reading session manager wired to usage reporting | Eager |
| `remoteAccount` | Factory/manager for catalog accounts | Eager |
| `positionSync` | Coordinator chaining routed sync + kosync + library sync | Eager |
| `liveSync` | Live WebSocket connector per server kind | Eager |
| `librarySync` | Flavor-selected library sync backend | Lazy |
| `readAloud` | Audio feature factory selected by flavor | Lazy |
| `translate` | Translation feature factory selected by flavor | Lazy |
| `companionServer` | Companion/codex service factory | Lazy |
| `serviceAccounts` | Build-specific service accounts (Play vs F-Droid) | Lazy |
| `readingTracker` | Cross-device reading reporter | Lazy |
| `widgetUpdater` | Widget schedule subscriber | Eager via init block |
| `sessionState` | Reader session state repository | Eager |
| `appSettings` / `readerPreferences` | App-level and reader-level preferences | Eager |

Lazy delegates appear in two recurring patterns:

- **Repeated class-load cost trade-off.** `eInkDisplay` uses `lazy { OnyxEInkDisplay.bind() }` because the binding performs failed class loads on every device that is not an e-reader; doing it lazily means those costs only happen if the screen ever renders an e-Ink setting. Similarly, `translationPublicationOpener`, `librarySync`, `readAloud`, `translate`, `companionServer`, `serviceAccounts`, `readingTracker`, and `serverConnections` defer expensive reflective or build-branch logic until first use.
- **Deferred database store opening.** `savedTranslationsOpening` and `companionStoreOpening` lazily build secondary Room databases only when the corresponding feature actually opens a store, avoiding a second open on phones that never translate or never use the companion.

Every public member is reachable from `Context` through the `Context.container` extension at the end of the file, which casts `applicationContext` back to `LisezrApplication` and returns its `container`.

**Section sources**
- [AppContainer.kt:60-200](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L60-L200)
- [AppContainer.kt:200-450](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L200-L450)
- [AppContainer.kt:450-700](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L450-L700)
- [AppContainer.kt:1500-1526](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L1500-L1526)

### MainActivity
`MainActivity` is approximately 2100 lines and acts as the navigation tree host. It owns:

- The Compose-based navigation tree and the tab pager (Material 3 adaptive layout with list-detail scene strategy).
- Splash screen integration via `installSplashScreen()`.
- Fork self-update hook handling, which lets a forked variant check and install its own update channel.
- Deep-link and intent handling (e.g., opening a book, returning to a reading session).
- Consumption of `AppContainer` for features such as library operations, reading positions, translation, read-aloud, companion, and settings backup.

It does not construct services directly; it requests them from `context.container` or passes the container into composables through composition locals.

**Section sources**
- [MainActivity.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/MainActivity.kt#L1-L120)

## Architecture Overview
The bootstrap sequence establishes a strict order: manifest entry → application class → crash handler → locale → container → schedulers → main activity → navigation → feature screens.

```mermaid
sequenceDiagram
    participant Manifest as "AndroidManifest.xml"
    participant App as "LisezrApplication"
    participant Container as "AppContainer"
    participant Main as "MainActivity"
    participant Nav as "ui/navigation"
    participant Screen as "Feature screen"

    Manifest->>App: onCreate()
    App->>App: Install crash handler
    App->>App: LocaleAdapter.set(...)
    App->>Container: new AppContainer(context)
    Note over Container: Build httpClient, database,<br/>publicationOpener, readingSessions, etc.
    Container->>Container: init blocks start WidgetUpdater.schedule(...)
    App->>App: Start foreground sync scheduler
    App->>App: Register Coil image loader
    App->>Main: Set ContentView
    Main->>Main: installSplashScreen()
    Main->>Nav: Render navigation tree
    Nav->>Screen: Launch destination (reader / library / settings)
    Screen->>Container: context.container.readBook(url) / ...
```

**Diagram sources**
- [LisezrApplication.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/LisezrApplication.kt#L1-L120)
- [AppContainer.kt:60-120](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L60-L120)
- [MainActivity.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/MainActivity.kt#L1-L120)

## Detailed Component Analysis

### AppContainer Services Enumerated
The container groups services by responsibility. The following table summarizes the key objects it creates.

| Group | Objects | Notes |
|---|---|---|
| Connectivity | `networkAvailability`, `localNetwork`, `syncReporting` | Network state and last-sync outcome source |
| Display | `eInkDisplay` | Reflection-backed; lazy |
| HTTP | `httpClient`, `assetRetriever`, `publicationOpener`, `translationPublicationOpener` | Shared `DefaultHttpClient`; `DefaultPublicationParser` wired here |
| Persistence | `database`, `bookFingerprints`, `savedTranslations`, `companionStore`, `homeQuotes`, `quoteDatabase` | Main Room DB plus several feature-scoped DBs |
| Library | `libraryRepository`, `bookRemoval`, `finishedState`, `readerPreferences`, `userFonts`, `readingPace` | Local shelf management |
| Accounts | `remoteAccount`, `serverSetups`, `workResolver` | Multi-server catalog setup |
| Sync | `positionSync`, `latestPositionSync`, `requestBookSync`, `requestFullSync`, `liveSync`, `librarySync` | Position and full sync coordination |
| Features | `readAloud`, `translate`, `companionServer`, `serviceAccounts`, `readingTracker` | Flavor-selected feature factories |
| Settings | `appSettings`, `readerPreferences`, `settingsBackup`, `settingsSyncState`, `serverConnections` | Backupable settings set |
| Streaming | `openBookHandles`, `readingPositions`, `pauseListening`, `listeningCheckpoints` | Reader presence and playback |
| Catalog browsing | `browseCatalog`, `remoteCatalog`, `seriesExtras`, `bookDownloads`, `bookUploads` | Browse/download/upload flows |

**Section sources**
- [AppContainer.kt:60-300](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L60-L300)
- [AppContainer.kt:300-700](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L300-L700)
- [AppContainer.kt:700-1100](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L700-L1100)
- [AppContainer.kt:1100-1526](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L1100-L1526)

### Component Interaction Diagram
The diagram below shows how the bootstrap layer composes the core runtime graph described in the documentation objective.

```mermaid
graph TB
    subgraph "Bootstrap"
        LA["LisezrApplication"]
        AC["AppContainer"]
    end

    subgraph "Persistence"
        DB["LiseurDatabase<br/>(LisezrDatabase.MIGRATIONS)"]
        SD["TranslationCacheDatabase"]
        CD["CompanionDatabase"]
    end

    subgraph "Networking"
        RA["RemoteAccountRepository"]
        RR["RemoteRouter"]
        LS["LibrarySyncBackend"]
    end

    subgraph "Sync Layer"
        PS["PositionSyncCoordinator"]
        RPS["CompositePositionSync<br/>RoutedPositionSync + Kosync"]
        LC["LiveSyncConnector"]
    end

    LA --> AC
    AC --> DB
    AC --> RA
    AC --> PS
    AC --> LC
    AC --> LS
    PS --> RPS
    PS --> LS
    LC --> RR
    RR --> RA
    AC -.-> SD
    AC -.-> CD
```

**Diagram sources**
- [AppContainer.kt:60-300](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L60-L300)
- [AppContainer.kt:700-1200](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L700-L1200)

### MainActivity Consumption of the Container
`MainActivity` reads cross-cutting concerns from `AppContainer` rather than constructing them. Examples include accessing `context.container.database`, `context.container.libraryRepository`, `context.container.translate`, `context.container.readAloud`, and `context.container.companionServer` inside composables or view model builders. The splash screen is installed and dismissed around the first readable screen, and the navigation tree is composed once the container and initial deep link are resolved.

**Section sources**
- [MainActivity.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/MainActivity.kt#L1-L120)

### Why Manual Wiring Is Preferred
`docs/ROADMAP.md` records the rationale explicitly. The entry states that interfaces in front of repositories or splitting into several Gradle modules were turned down, because the manual composition root in `AppContainer.kt` is deliberate:

- **No Hilt, no Koin** — there is no indirection that only exists for tests.
- **Explicit lifecycle control** — the exact ordering of construction is visible in one place.
- **Deterministic construction order** — everything needed by a caller is already built or lazily bound under the same roof.
- **Testability without framework fixtures** — pure logic that needs testing already lives in `domain/`, and tests can assemble their own container-like assembly without injecting a container graph.
- **No hidden indirection across ~1500 lines** — the whole graph fits in one file and is easy to read.

The roadmap also warns against artificial splitting such as splitting `ReaderViewModel` (around 500 lines), reiterating that refactoring should be driven by a real surface change, not by convention.

**Section sources**
- [ROADMAP.md:1-143](file://docs/ROADMAP.md#L1-L143)

## Dependency Analysis
The container is the single edge between the application process and every feature. The following diagram maps the high-level dependency relationships across the compose UI boundary.

```mermaid
graph LR
    MA["MainActivity"]
    NAV["ui/navigation"]
    LIB["Library screen"]
    READER["Reader screen"]
    SETTINGS["Settings screen"]
    CONTAINER["AppContainer"]

    MA --> NAV
    NAV --> LIB
    NAV --> READER
    NAV --> SETTINGS
    LIB --> CONTAINER
    READER --> CONTAINER
    SETTINGS --> CONTAINER
```

`MainActivity` delegates destination rendering to `ui/navigation`, and each screen pulls exactly what it needs from `context.container`. This keeps the container as the sole place where service lifetimes and ordering are decided.

**Diagram sources**
- [MainActivity.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/MainActivity.kt#L1-L120)
- [AppContainer.kt:1500-1526](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L1500-L1526)

**Section sources**
- [AppContainer.kt:1-60](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L1-L60)

## Performance Considerations
Several design choices in the composition root carry deliberate performance trade-offs:

- **Eager `httpClient` and `database`** are cheap to hold and save repeated connection establishment.
- **Lazy `eInkDisplay`** avoids failed class loads on non-e-reader devices unless an e-Ink UI path is reached. The comment documents that the answer cannot change while the process lives, and the lookup cost is paid repeatedly on every attempt — hence it is cached by Kotlin `lazy`.
- **Lazy `translationPublicationOpener`** follows the same pattern: a late-binding, reflectively-resolved implementation is only loaded if translation is used.
- **Secondary Room databases** (`TranslationCacheDatabase`, `CompanionDatabase`, `QuoteDatabase`) are opened lazily and only when the feature actually opens its first store, avoiding unnecessary database handles on fresh installs.
- **Sweep intervals** are guarded by a `SWEEP_SPACING_MS` constant so library scans do not trigger cascading translation sweeps.
- **`bookFingerprints`** is marked explicitly as slow and computed on demand rather than during a library scan.
- **`librarySync`** is constructed lazily so the flavor factory is not invoked during cold boot unless library sync is configured.

[No sources needed since this section provides general guidance grounded in documented patterns]

## Troubleshooting Guide

Common mistakes and their fixes:

- **Constructing another Room instance.** Never call `Room.databaseBuilder(...)` inside a feature or test helper when a `container.database` already exists. Two Room instances for the same schema fragment cause `IllegalStateException` about multiple `SQLiteConnection` usage. Always obtain persistence through `context.container.database`.
- **Holding references too eagerly.** A service holding a reference to a lazily-bound container member will force that member at construction time. Keep references as lambdas (as `kosync = { kosyncAccount }` is declared) so the pairing is reached only after a connection lands.
- **Starting work outside `applicationScope`.** Long-lived work started from a short-lived screen cancels when the screen leaves. Use `context.container.launchAppWide { ... }` instead of the screen's `lifecycleScope` for uploads and persistent queues.
- **Forgetting `requestBookSync`.** Calling `positionSync.request` directly bypasses retry and insight reporting; use `requestBookSync(bookId)` or `requestFullSync()` exposed on the container.
- **Assuming the companion or translation store exists.** Both are guarded by `isInitialized()` checks and `savedTranslationsFile.exists()` checks. Always pass the lambda variants (`{ savedTranslations }`) rather than holding the store directly.
- **Missing manifest wiring.** If `LisezrApplication` is not registered as the `<application android:name="...">` entry, `Context.container` will throw a cast exception and the app will fail before `MainActivity` runs.

**Section sources**
- [AppContainer.kt:100-200](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L100-L200)
- [AppContainer.kt:650-750](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L650-L750)
- [AppContainer.kt:1500-1526](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L1500-L1526)

## Conclusion
Liseur's bootstrap is a small, fully explicit composition root. `LisezrApplication.onCreate()` establishes lifecycle, locale, and then hands off to `AppContainer`, which is the single shared object reachable via `Context.container`. Every cross-cutting service — connectivity, persistence, synchronization, library operation, feature factories, and settings — is wired in one class, giving deterministic construction order, straightforward testing without DI fixtures, and zero hidden indirection. `MainActivity` consumes the container and delegates to `ui/navigation`, keeping the UI layers free of construction details. The roadmap records this as an intentional preference over Hilt/Dagger, with an agreed migration strategy for any future switch: keep pure logic in `domain/`, prefer lambdas for late bindings, and keep the graph in one place so ordering remains obvious.

[No sources needed since this section summarises without analyzing additional files]