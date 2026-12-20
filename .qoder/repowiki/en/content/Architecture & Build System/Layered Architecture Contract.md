# Layered Architecture Contract

<cite>
**Referenced Files in This Document**   
- [AppContainer.kt](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt)
- [build.gradle.kts](file://app/build.gradle.kts)
- [ReadingStateMerge.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt)
- [MetadataSanitizer.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/MetadataSanitizer.kt)
- [AnnotationBackup.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/AnnotationBackup.kt)
- [VocabularyMerge.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt)
- [WiktionaryEditions.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/WiktionaryEditions.kt)
- [LibraryFilters.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibraryFilters.kt)
- [LibraryLayout.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibraryLayout.kt)
- [LibrarySearch.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibrarySearch.kt)
- [LibraryShelf.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibraryShelf.kt)
- [LibrarySort.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibrarySort.kt)
- [ReadingStats.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStats.kt)
- [Series.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/Series.kt)
- [Book.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/Book.kt)
- [ReadingTracker (play).kt](file://app/src/play/kotlin/com/chmouel/liseur/providers/ReadingTracker.kt)
- [ReadingTracker (foss).kt](file://app/src/foss/kotlin/com/chmouel/liseur/providers/ReadingTracker.kt)
- [ServerConnections.kt](file://app/src/main/kotlin/com/chmouel/liseur/providers/ServerConnections.kt)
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
This document specifies the Liseur layering contract as it is implemented today. The app divides its code into four conceptual layers: presentation, domain, data, and external engines. Each layer knows only about layers below it. Presentation renders screens from ViewModels; ViewModels observe repository flows; repositories translate to Room entities and remote calls; Room entities are persisted without business logic; external engines such as Readium, Media3, ML Kit Translate, Rhino JS, and ONNX Runtime are owned by the data or lower layers and exposed upward only through interfaces.

The composition root `AppContainer` instantiates data-layer objects and hands them up to presentation. It is the seam where build-flavor implementations meet shared wiring. Flavor source sets form an orthogonal axis over this layering — the same domain contract can have different data implementations for Play and F-Droid builds.

## Project Structure
At build time, a single application namespace (`com.chmouel.liseur`) is assembled from several source roots under `app/src`:

- `app/src/main` provides the shared Kotlin package tree: `ui`, `domain`, `data`, `reader`, `providers`, plus entry points such as `AppContainer`.
- `app/src/play` adds Play-only providers, settings entries, and a fully working `HardcoverReadingTracker` implementation.
- `app/src/foss` shadows provider classes with no-op counterparts so F-Droid builds compile against the same `providers.*` API surface.
- `app/src/dev` provides variant resources consumed by the debug build that installs alongside production.
- `app/schemas` stores generated Room migration JSON snapshots referenced during database construction.
- `gradle/libs.versions.toml` centralizes third-party versions used by the Gradle configuration.

```mermaid
graph TB
    subgraph "Presentation"
        UI["ui/* Screens and Composables"]
        VM["ui/*ViewModel"]
    end

    subgraph "Domain"
        DMN["domain/*.kt Models and Pure Logic"]
    end

    subgraph "Data"
        ROOM["data/db/* Entity + DAO"]
        REPO["data/{calibre,komga,...}/ Repository"]
        REMOTE["data/remote/, data/settings/, data/security/"]
    end

    subgraph "External Engines"
        READIUM["org.readium.*"]
        MEDIA3["Media3"]
        MLKIT["ML Kit Translate"]
        RHINO["Rhino JS"]
        ONNX["ONNX Runtime"]
    end

    UI --> VM
    VM --> REPO
    VM --> DMN
    REPO --> ROOM
    REPO --> REMOTE
    REPO --> DMN
    ROOM --> DMN
    REPO --> READIUM
    REPO --> MEDIA3
    REPO --> MLKIT
    REPO --> RHINO
    REPO --> ONNX
```

The diagram shows directionality: presentation depends on view models and domain, domain may be imported by data, but domain does not import `androidx.compose`, `android.content.Context` for feature logic, or any data-layer package. Data owns the persistence and engine integrations and exposes results upward.

**Diagram sources**
- [AppContainer.kt:1-100](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L1-L100)
- [build.gradle.kts:1-30](file://app/build.gradle.kts#L1-L30)

**Section sources**
- [build.gradle.kts:60-120](file://app/build.gradle.kts#L60-L120)
- [AppContainer.kt:1-60](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L1-L60)

## Core Components

### Presentation Layer
Responsibility: render user state and collect user actions.
- Composition targets live under `app/src/main/kotlin/com/chmouel/liseur/ui/`, including library screens, reading chrome, statistics views, widget composables, and theme utilities.
- Corresponding `*ViewModel` files under `ui/` convert repository flows into screen-scoped state and trigger background work.
- Reader chrome is intentionally large; its JVM method-size pressure is documented in the performance section.

Allowed imports: Jetpack Compose, AndroidX UI, coroutines, room-facing data types, and domain models.
Prohibited imports: network APIs, file system access, `Context` except when calling strictly local infrastructure, and direct Room DAO calls outside repository boundaries.

### Domain Layer
Responsibility: platform-free book, series, vocabulary, stats, backup, and metadata logic.
- Pure Kotlin files under `app/src/main/kotlin/com/chmouel/liseur/domain/` define enums, sealed interfaces, pure functions, and small extension helpers.
- Examples include `ReadingStatus`, `FinishedOverride`, `readingStatusFor`, `sanitizeTitle`, `sanitizeAuthor`, vocabulary merge rules, annotation backup formats, reading stats range handling, Wiktionary edition selection, and library search/filter/sort/shelf/layout definitions.

Rules:
- No `import androidx.compose.*`.
- No `import android.*` unless genuinely necessary for a pure utility helper.
- Business rules must be testable by passing plain values — a function like status resolution takes progress and override arguments and returns a decision, independent of storage or networking.

**Section sources**
- [ReadingStateMerge.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L1-L200)
- [MetadataSanitizer.kt:1-38](file://app/src/main/kotlin/com/chmouel/liseur/domain/MetadataSanitizer.kt#L1-L38)
- [AnnotationBackup.kt:1-40](file://app/src/main/kotlin/com/chmouel/liseur/domain/AnnotationBackup.kt#L1-L40)
- [VocabularyMerge.kt:1-40](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt#L1-L40)
- [WiktionaryEditions.kt:1-40](file://app/src/main/kotlin/com/chmouel/liseur/domain/WiktionaryEditions.kt#L1-L40)

### Data Layer
Responsibility: persist state, perform remote IO, and turn protocols into domain-visible results.
- `data/db/` contains Room entities and their generated-style DAO interfaces. `app/schemas/` keeps generated migration schemas.
- Repository packages implement concrete access patterns for Calibre, Komga, BookOrbit, Liseur sync, OPDS, Kosync, Drive, and Hardcover.
- `data/remote/` abstracts HTTP and sync plumbing; `data/settings/` abstracts preferences and server connections; `data/security/` owns credentials-related operations.

Boundary rule: a repository translates between Room-backed persistence or network responses and domain data. Repositories may call domain utilities when transforming raw protocol values into stable models. They must not expose raw Room entities directly to screens.

**Section sources**
- [Book.kt:320-326](file://app/src/main/kotlin/com/chmouel/liseur/data/db/Book.kt#L320-L326)
- [ReadingStats.kt:1-30](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStats.kt#L1-L30)

### External Engine Layer
Responsibility: provide non-business runtime capabilities.
- Readium (`org.readium.r2.*`) opens EPUB/PDF streams and parses publication content.
- Media3 drives audio playback, including read-aloud features.
- ML Kit Translate performs text translation locally or through configured endpoints.
- Rhino JS executes JavaScript-based processing paths.
- ONNX Runtime powers machine-learning tasks inside the app.

These engines should be wrapped so callers receive domain results rather than engine-specific exceptions or types.

[No sources needed since this section describes architectural ownership rather than specific files]

## Architecture Overview
The composition root is `AppContainer`. It receives `Context`, creates one-time services, constructs the Room database, opens streamers, and exposes repository instances. Presentation obtains shared behavior through the container’s properties rather than re-instantiating engines or databases.

```mermaid
classDiagram
    class AppContainer {
        +Context context
        +CoroutineScope applicationScope
        +Job launchAppWide(block)
        +Object database
        +Object assetRetriever
        +Object publicationOpener
    }

    class BookDao
    class LibraryRepository
    class ScreenViewModel
    class ReadingStatusMerge

    AppContainer --> BookDao : "obtains via database"
    AppContainer --> LibraryRepository : "constructs"
    ScreenViewModel --> LibraryRepository : "observes flow"
    ScreenViewModel --> ReadingStatusMerge : "applies business rule"
    LibraryRepository --> BookDao : "persists or queries"
    LibraryRepository --> ReadingStatusMerge : "invokes pure rule"
```

The arrows represent dependency direction at runtime: `AppContainer` sits above both data and domain. `ScreenViewModel` depends on repositories and domain functions. Data persists and calls domain utilities but never imports presentation.

**Diagram sources**
- [AppContainer.kt:60-120](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L60-L120)
- [ReadingStateMerge.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L1-L200)
- [Book.kt:320-326](file://app/src/main/kotlin/com/chmouel/liseur/data/db/Book.kt#L320-L326)

## Detailed Component Analysis

### Reading State Merge: Pure Business Rule Consumed Across Layers
`ReadingStateMerge.kt` defines the canonical status-decision boundary:

- `ReadingStatus` and `FinishedOverride` describe intent and position-derived conclusions.
- `ReadingStatus.forProgression` and `readingStatusFor` decide the final display status from progression, explicit override, and narrative coverage.
- `ReadingBaseline` captures the last agreed-upon state so device-vs-device conflict resolution asks “which side changed,” not merely “are they equal.”
- Wire names and conversions keep protocol encoding near the decoding logic while remaining free of Android framework dependencies.

Both data synchronization and presentation query this same function instead of duplicating thresholds. That is why partial coverage does not finish a book whose recording only covered part of the narrative, and why explicit manual overrides always win.

```mermaid
flowchart TD
    Start(["Resolve Status"]) --> CheckOverride{"Explicit Override?"}
    CheckOverride -->|Yes| ApplyOverride["Return Override Status"]
    CheckOverride -->|No| CheckProgress{"Null, Zero, Partial Coverage, Full Progress?"}
    CheckProgress -->|Null or Zero| Ready["Ready to Read"]
    CheckProgress -->|Partial Coverage| Reading["Reading"]
    CheckProgress -->|Complete| Finished["Finished"]
    CheckProgress -->|Intermediate| Reading

    ApplyOverride --> End(["Result"])
    Ready --> End
    Reading --> End
    Finished --> End
```

**Diagram sources**
- [ReadingStateMerge.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L1-L200)

**Section sources**
- [ReadingStateMerge.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L1-L200)

### Metadata Sanitizer: Data Consumes Domain Utility
`MetadataSanitizer.kt` shows data-to-domain coupling in the correct direction:

- `sanitizeAuthor` normalizes author strings using pipe-separated field conventions.
- `sanitizeTitle` collapses repeated colon-separated parts into a clean title.
- `displayTitle` and `displayAuthor` extend the Room entity for formatting.

This is acceptable because a sanitizer belongs to domain policy, even though it extends a persistence model for convenience. Any new sanitization rule should stay under `domain/` so it can also be used by export, import, or remote preparation code.

**Section sources**
- [MetadataSanitizer.kt:1-38](file://app/src/main/kotlin/com/chmouel/liseur/domain/MetadataSanitizer.kt#L1-L38)

### Flavor Source Sets: An Orthogonal Axis Over Layering
Flavors add capability rows without changing every layer’s shape:

| Aspect | Shared main | `play` | `foss` |
|---|---|---|---|
| Providers package | Declared API contracts and defaults | Real Hardcover integration and full UI controls | No-op implementation |
| `isDefault = true` | Not applicable here | Declared on product flavor | Not default |
| Build visibility | All variants | Included when variant resolves | Included when variant resolves |
| Test scope | Common tests | Additional `testPlay` tests | Additional `testFoss` tests |

`ReadingTracker` in `src/play/.../providers` contains a fully realized Hardcover tracker, including UI composable methods that belong to the feature set of the Google Play variant. Its counterpart under `src/foss/.../providers` compiles to the same package and public surface but performs no tracking, so the rest of the app remains unchanged across distributions.

Gradle declares a `distribution` flavor dimension, marks `play` as default, and wires Play-specific build config and ProGuard rules. This arrangement makes flavor selection a switch at the seam rather than a conditional scattered through domain logic.

```mermaid
graph LR
    Domain["domain/<br/>Shared business rules"] --> MainProviders["main/providers API"]
    PlayImpl["src/play/...<br/>Hardcover ReadingTracker"] --> MainProviders
    FossImpl["src/foss/...<br/>No-op ReadingTracker"] --> MainProviders
    App["app/build.gradle<br/>flavorDimensions + productFlavors"] --> PlayImpl
    App --> FossImpl
```

**Diagram sources**
- [ReadingTracker (play).kt:1-80](file://app/src/play/kotlin/com/chmouel/liseur/providers/ReadingTracker.kt#L1-L80)
- [ReadingTracker (foss).kt:1-50](file://app/src/foss/kotlin/com/chmouel/liseur/providers/ReadingTracker.kt#L1-L50)
- [build.gradle.kts:200-260](file://app/build.gradle.kts#L200-L260)

**Section sources**
- [ReadingTracker (play).kt:1-50](file://app/src/play/kotlin/com/chmouel/liseur/providers/ReadingTracker.kt#L1-L50)
- [ReadingTracker (foss).kt:1-50](file://app/src/foss/kotlin/com/chmouel/liseur/providers/ReadingTracker.kt#L1-L50)
- [build.gradle.kts:200-260](file://app/build.gradle.kts#L200-L260)

### How `AppContainer` Sits Between Layers
`AppContainer` is annotated as the manual composition root reachable from `Context`. It:

1. Accepts `Context`.
2. Creates an `applicationScope` backed by `Dispatchers.IO` and `SupervisorJob`.
3. Exposes `launchAppWide(block)` for work that outlives a screen lifecycle.
4. Builds the Room database with all migrations.
5. Instantiates network-aware assets, streamers, repositories, and sync workers.
6. Starts background collection once, such as widget updates.

Because each factory field holds a constructed object graph, neither presentation nor domain needs to construct `Room`, `HttpClient`, or engines. A flavor wrapper replaces a single provider implementation without leaking `Context` downward into domain logic.

```mermaid
sequenceDiagram
    participant App as "Android Application"
    participant Container as "AppContainer"
    participant Repo as "Repository"
    participant Dao as "DAO"
    participant ViewModel as "*ViewModel"
    participant Screen as "Composable Screen"

    App->>Container: Construct with Context
    Container->>Repo: Create and configure
    ViewModel->>Repo: Observe Flow<T>
    Repo->>Dao: Query entities
    Dao-->>Repo: Persisted records
    Repo-->>ViewModel: Stable domain result
    ViewModel-->>Screen: Composable state
    Screen->>ViewModel: User action
    ViewModel->>Repo: Launch work or emit change
```

**Diagram sources**
- [AppContainer.kt:60-120](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L60-L120)

**Section sources**
- [AppContainer.kt:60-120](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L60-L120)

## Dependency Analysis
The allowed dependency directions are strict:

| From \ To | Presentation | Domain | Data | External Engines |
|---|---|---|---|---|
| Presentation | Allowed | Yes | Yes, through repository or ViewModel abstractions | No |
| Domain | No | Yes | May consume domain utilities | No direct consumer |
| Data | No | Yes | Yes | Yes |
| External Engines | No | No | Yes, if wrapped appropriately | Internal only |

Violations break maintainability because a change deep in the stack then forces unrelated UI recompilation, testing complexity, and distribution risk.

```mermaid
graph TD
    P["Presentation"] --> D["Domain"]
    P --> DATA["Data"]
    D --> DATA
    DATA --> ENG["Engines"]
    ENG -.->|"wrapped"| DATA
```

**Diagram sources**
- [ReadingStateMerge.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L1-L200)
- [AppContainer.kt:60-120](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L60-L120)

**Section sources**
- [AppContainer.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L1-L120)
- [ReadingStateMerge.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L1-L200)

## Performance Considerations
Three rules protect responsiveness and APK stability:

1. **Keep large files in `reader/`.** `ReaderScreen` is especially large. The Gradle build disables Compose debug information and trace markers to reduce generated method size, because `ReaderScreen` already approaches the JVM 64 KB method-size limit once upstream grows further. Splitting reader chrome into smaller reader-layer units preserves future upgrades.
2. **Move heavy work behind `applicationScope.launchAppWide(...)`.** Work launched from screens is scoped to those screens; long-running uploads, sync runs, and bulk conversions must use the container’s app-wide scope so leaving the screen does not cancel them.
3. **Cache flows at the ViewModel boundary.** A recomposition-triggered network call wastes bandwidth and blocks the UI path. ViewModels should subscribe to repository `Flow`s once and hold a `StateFlow` or cached value, letting multiple recompositions reuse the latest value.

Additional guidance:
- Keep I/O off the Compose thread; route through `Dispatchers.IO` or repository-defined dispatching.
- Minimize layout recomposition by holding expensive computation results in immutable view state rather than recomputing inside composables.
- Avoid storing large buffers in snapshot state; persist them through the data layer and load on demand.

[No sources needed since this section provides general performance guidance consistent with the project's build configuration]

## Troubleshooting Guide

Common violation categories and fixes:

| Violation | Why it breaks the contract | Recommended fix |
|---|---|---|
| Compose import inside a `reader` utility | Ties reader behavior to presentation state and prevents reuse in background rendering or non-Compose consumers | Move formatting or parsing logic out of Compose scope; pass values back up to the composable |
| Calling `DataStore` or a `SharedPreferences` directly from a screen | Bypasses settings abstraction and makes configuration testing hard | Route through `AppSettingsRepository` or another settings service defined under `data/settings/` |
| Network call inside a composable body | Triggers per-recomposition requests | Subscribe to a repository `Flow` in the ViewModel and display derived state |
| Domain importing `androidx.compose` or `android.app.Activity` | Makes business rules untestable and distribution-sensitive | Keep domain pure; introduce a thin adapter if context is genuinely required |
| Putting large reader lambdas in a screen file | Exacerbates the 64 KB method-size pressure on `ReaderScreen` | Extract to reader-layer files and reference them |

When reviewing a class, run this checklist:

- Does it contain business decisions about books, reading state, vocabulary, backups, series, stats, metadata, filters, or searches? → Put it under `domain/`.
- Does it touch the filesystem, database, or network? → Put it under `data/` and wrap it in a repository.
- Does it draw Compose UI or manage navigation? → Put it under `ui/` in the appropriate screen group.
- Does it need different implementations per store? → Declare the interface in `main`, place the Play implementation in `src/play/`, and shadow it in `src/foss/`.
- Can it be called with plain parameters and return plain values? → If yes, it likely belongs in `domain/`.

**Section sources**
- [AppContainer.kt:60-120](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L60-L120)
- [ReadingStateMerge.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L1-L200)

## Conclusion
Liseur’s layering contract separates what the user sees, what the app understands, how data is stored or fetched, and which external engines perform low-level work. Presentation reads domain-friendly state and emits user intent. Domain expresses book and reading-state semantics without Android framework coupling. Data persists and integrates engines through repositories. `AppContainer` connects everything without leaking types in either direction, and flavor source sets replace capability differences at well-defined seams. Respecting these boundaries keeps the app testable, rebuildable, and safe to evolve across Play and F-Droid distributions.

## Appendices

### Adding a New Domain Model Correctly
Step-by-step boundary-respecting workflow:

1. Define the model and pure business functions under `app/src/main/kotlin/com/chmouel/liseur/domain/`. Do not import Compose. If context is needed, design a small utility rather than embedding feature logic in Android types.
2. Add a Room entity and DAO under `app/src/main/kotlin/com/chmouel/liseur/data/db/` if the value must survive restarts. Increment the schema by generating and committing the new snapshot under `app/schemas/`.
3. Wrap access in a repository under the relevant package, for example `data/library/`, `data/calibre/`, or `data/remote/`. Convert from/to domain models; let domain handle decision logic.
4. Expose a `Flow` of domain values from the repository.
5. Read the flow in the responsible `ui/*ViewModel`, convert it to immutable screen state, and launch background work through the container’s `applicationScope`.
6. Render the state in the corresponding composable under `ui/`.
7. If the behavior differs by distribution, declare the domain contract in `main` and provide `src/play` and `src/foss` implementations.
8. Verify compliance by running the verification checklist: no Compose import, no `Context` unless justified, and testable pure functions.

[No sources needed since this appendix summarizes process rules applied across existing files]

### Flavor Wiring Checklist
- `app/build.gradle.kts` declares a `distribution` flavor dimension.
- The `play` flavor has `isDefault = true` so variants without an explicit flavor still include Play behavior.
- Place Play-only implementations in `app/src/play/kotlin/com/chmouel/liseur/...`.
- Provide a matching no-op or reduced implementation in `app/src/foss/kotlin/com/chmouel/liseur/...`.
- Keep shared behavior in `main`; do not duplicate business rules.
- Add Play-only tests under `app/src/testPlay/` and F-Droid-only tests under `app/src/testFoss/`.
- Confirm that the same package name allows IDE resolution and dependency injection without additional conditional imports.

[No sources needed since this appendix generalizes build configuration already shown earlier]