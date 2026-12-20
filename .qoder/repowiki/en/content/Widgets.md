# Widgets

<cite>
**Referenced Files in This Document**
- [CoverOnlyWidget.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/CoverOnlyWidget.kt)
- [LibraryWidget.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/LibraryWidget.kt)
- [LibraryPage.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/LibraryPage.kt)
- [WidgetRepository.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/WidgetRepository.kt)
- [LiseurWidgetReceiver.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/LiseurWidgetReceiver.kt)
- [WidgetRefreshTrigger.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/WidgetRefreshTrigger.kt)
- [WidgetUpdater.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/WidgetUpdater.kt)
- [WidgetComponents.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/WidgetComponents.kt)
- [WidgetSession.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/WidgetSession.kt)
- [RefreshCoalescer.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/RefreshCoalescer.kt)
- [LiseurGlanceColorScheme.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/LiseurGlanceColorScheme.kt)
- [WidgetLaunchActivity.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/WidgetLaunchActivity.kt)
- [widget_cover_info.xml](file://app/src/main/res/xml/widget_cover_info.xml)
- [widget_library_info.xml](file://app/src/main/res/xml/widget_library_info.xml)
- [AndroidManifest.xml](file://app/src/main/AndroidManifest.xml)
- [AppContainer.kt](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt)
- [0039-the-widget-borrows-the-dashboards-other-devices.md](file://docs/adr/0039-the-widget-borrows-the-dashboards-other-devices.md)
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
This document describes the Glance-based home-screen widgets shipped by the Liseur reading app: the **current-cover widget** (a single book cover that opens the currently open book) and the **library-grid widget** (a paginated grid of library covers). It explains their layout constraints, how they borrow dashboard state (book list, cover) from the main process, the Glance screen classes, manifest declarations, and launch intent contract. It also documents refresh timing, data coalescing, and troubleshooting tips for widgets that appear stale or fail to update. Finally, it summarizes ADR-0039 regarding borrowing dashboard state across devices, noting the current amendment that removed the stats card so that only the cover widget remains.

## Project Structure
The widget surface lives in a small, dedicated package under the application module. The key files fall into four groups:

- **Widget screens**: `CoverOnlyWidget.kt` and `LibraryWidget.kt` define the two Glance screens; `LibraryPage.kt` defines pagination/grid math used by the library screen.
- **State borrowing**: `WidgetRepository.kt`, `WidgetSession.kt` build snapshots and keep a live session alive across responsive recompositions.
- **Update lifecycle**: `LiseurWidgetReceiver.kt`, `WidgetUpdater.kt`, `RefreshCoalescer.kt`, and `WidgetRefreshTrigger.kt` handle broadcast lifetimes, coalesced redraws, and database-watch-triggered updates.
- **Shared visual primitives and color scheme**: `WidgetComponents.kt` and `LiseurGlanceColorScheme.kt`.

```mermaid
graph TB
    subgraph "Glance Widget Screens"
        CoverScreen["CoverOnlyWidget"]
        LibraryScreen["LibraryWidget"]
    end

    subgraph "Live Session & Data"
        LiveSnapshot["LiveSnapshot"]
        Repo["WidgetRepository"]
    end

    subgraph "Update Lifecycle"
        Receiver["LiseurWidgetReceiver"]
        Updater["WidgetUpdater"]
        Coalescer["RefreshCoalescer"]
        Trigger["WidgetRefreshTrigger<br/>WIDGET_TABLES"]
    end

    subgraph "Persistence & Theme"
        DB["Room Database"]
        Colors["LiseurGlanceColorScheme"]
    end

    CoverScreen --> LiveSnapshot
    LiveSnapshot --> Repo
    LibraryScreen --> Repo
    Repo --> DB
    Receiver --> Updater
    Updater --> Coalescer
    Updater --> CoverScreen
    Updater --> LibraryScreen
    Trigger --> Updater
    CoverScreen --> Colors
    LibraryScreen --> Colors
```

**Diagram sources**
- [CoverOnlyWidget.kt:18-38](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/CoverOnlyWidget.kt#L18-L38)
- [LibraryWidget.kt:59-95](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/LibraryWidget.kt#L59-L95)
- [WidgetSession.kt:15-55](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/WidgetSession.kt#L15-L55)
- [WidgetRepository.kt:52-95](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/WidgetRepository.kt#L52-L95)
- [LiseurWidgetReceiver.kt:24-66](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/LiseurWidgetReceiver.kt#L24-L66)
- [WidgetUpdater.kt:40-120](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/WidgetUpdater.kt#L40-L120)
- [RefreshCoalescer.kt:20-55](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/RefreshCoalescer.kt#L20-L55)
- [WidgetRefreshTrigger.kt:10-25](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/WidgetRefreshTrigger.kt#L10-L25)

**Section sources**
- [CoverOnlyWidget.kt:1-40](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/CoverOnlyWidget.kt#L1-L40)
- [LibraryWidget.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/LibraryWidget.kt#L1-L200)
- [WidgetRepository.kt:1-151](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/WidgetRepository.kt#L1-L151)

## Core Components
This section summarizes the responsibility of each component and how they fit together.

| Component | Responsibility | Key Details |
|---|---|---|
| `CoverOnlyWidget` | Single-book cover screen. Tapping the cover launches the current book. | Declares `SizeMode.Responsive(setOf(CoverSmall, CoverLarge))`; reads `LiveSnapshot.observe().book`. |
| `CoverOnlyWidgetReceiver` | Manifest-received bridge. | Extends `LiseurWidgetReceiver`, exposes the `GlanceAppWidget`. |
| `LibraryWidget` | Paginated grid of library covers. Taps open a specific book. | `SizeMode.Exact`, `stateDefinition = PreferencesGlanceStateDefinition` for page anchor persistence. |
| `LibraryPage` | Grid math: columns, rows, featured cell layout, anchoring, windowed indices. | `libraryGrid(w,h)` picks 2–4 columns and 1–2 rows; `libraryWindow` pre-decodes all sizes. |
| `WidgetRepository` | Maps Room books to `WidgetBook` with decoded covers and open intents. | Two cover decode paths: full edge (`COVER_MAX_EDGE = 256`) vs shelf edge (`SHELF_COVER_MAX_EDGE = 160`). |
| `LiveSnapshot` | Holds one Room snapshot per Glance session; follows `WidgetUpdater.generation`. | Re-reads from `WidgetRepository` when generation advances. |
| `LiseurWidgetReceiver` | Centralized receiver handling system broadcasts. | Retires legacy WorkManager work on `ACTION_MY_PACKAGE_REPLACED`; requests redraw on time zone / locale / time changes. |
| `WidgetUpdater` | Coalesces and issues redraws. | Exposes `generation` flow bumped before every redraw; `requestRedraw` enqueues unique WorkManager job; `updateNow` bumps generation and calls `updateAll`. |
| `RefreshCoalescer` | Batches refresh requests. | Quiet-wait `QUIET_MS = 3_000` capped by `MAX_WAIT_MS = 15_000`; conflated channel prevents duplicate service runs. |
| `WidgetRefreshTrigger` | Watches the tables widgets read. | `WIDGET_TABLES` contains `books`, `reading_progress`, `work_alias`, `remote_server`; wired into `AppContainer`. |
| `WidgetComponents` | Shared UI: scaffold, empty shelf, book cover box. | `CoverSmall`/`CoverLarge`, `EmptyShelf`, `BookCoverImage`. |
| `LiseurGlanceColorScheme` | Fixed brand colors. | Never uses wallpaper dynamic color (avoids purple cover on Android 12+). |
| `WidgetLaunchActivity` | Unexported tap entry point. | Passes `EXTRA_BOOK` to `LaunchRequests.shared.widget(...)` then starts `MainActivity`. |

**Section sources**
- [CoverOnlyWidget.kt:1-40](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/CoverOnlyWidget.kt#L1-L40)
- [LibraryWidget.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/LibraryWidget.kt#L1-L200)
- [LibraryPage.kt:1-58](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/LibraryPage.kt#L1-L58)
- [WidgetRepository.kt:1-151](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/WidgetRepository.kt#L1-L151)
- [WidgetSession.kt:1-57](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/WidgetSession.kt#L1-L57)
- [LisezrWidgetReceiver.kt:1-67](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/LisezrWidgetReceiver.kt#L1-L67)
- [WidgetUpdater.kt:1-135](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/WidgetUpdater.kt#L1-L135)
- [RefreshCoalescer.kt:1-59](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/RefreshCoalescer.kt#L1-L59)
- [WidgetRefreshTrigger.kt:1-25](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/WidgetRefreshTrigger.kt#L1-L25)
- [WidgetComponents.kt:1-148](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/WidgetComponents.kt#L1-L148)
- [LirezrGlanceColorScheme.kt:1-118](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/LirezrGlanceColorScheme.kt#L1-L118)
- [WidgetLaunchActivity.kt:1-32](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/WidgetLaunchActivity.kt#L1-L32)

## Architecture Overview
Widgets are independent, low-lifecycle processes. They do not run the main app; instead they reach back into Room via `Context.container.database` and draw Compose through Jetpack Glance. Update signals originate either from the launcher (e.g., placement changes) or from internal observers when persisted data changes.

```mermaid
sequenceDiagram
    participant Launcher as "Launcher"
    participant Receiver as "LiseurWidgetReceiver"
    participant Updater as "WidgetUpdater"
    participant Coalescer as "RefreshCoalescer"
    participant Screen as "CoverOnlyWidget / LibraryWidget"
    participant Session as "LiveSnapshot"
    participant Repo as "WidgetRepository"
    participant DB as "Room Database"

    Launcher->>Receiver: APPWIDGET_UPDATE / broadcast
    Receiver->>Updater: requestRedraw(context)
    Updater->>Coalescer: request()
    Coalescer-->>Updater: redraw after quiet window
    Updater->>Screen: updateAll(app)
    Note over Session,Screen: For long-lived sessions, generation bump alone is watched; new provides happen only when the host restarts.
    Screen->>Repo: load / loadLibrary(anchor)
    Repo->>DB: mostRecentlyOpened() / allOnce()
    DB-->>Repo: books
    Repo-->>Screen: WidgetSnapshot / LibrarySnapshot
    Screen->>Screen: draw Glance composition
```

**Diagram sources**
- [LirezrWidgetReceiver.kt:24-66](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/LirezrWidgetReceiver.kt#L24-L66)
- [WidgetUpdater.kt:40-120](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/WidgetUpdater.kt#L40-L120)
- [RefreshCoalescer.kt:20-55](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/RefreshCoalescer.kt#L20-L55)
- [WidgetSession.kt:15-55](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/WidgetSession.kt#L15-L55)
- [WidgetRepository.kt:52-95](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/WidgetRepository.kt#L52-L95)

## Detailed Component Analysis

### Current-Cover Widget (`CoverOnlyWidget`)
Tapping the cover opens the book that is currently open on this device.

- Layout constraints: `sizeMode = Responsive(setOf(CoverSmall, CoverLarge))` where `CoverSmall = DpSize(110.dp, 165.dp)` and `CoverLarge = DpSize(180.dp, 270.dp)`. The launcher-side XML declares `minWidth="110dp"`, `minHeight="165dp"`, `targetCellWidth="2"`, `targetCellHeight="3"` with resizing in both dimensions.
- Data source: a `LiveSnapshot` started with the Glance id; `observe()` yields the latest `WidgetSnapshot`, whose `book` may be `null`.
- Visual path: `EmptyShelf(context)` when no book; otherwise a `WidgetScaffold` wrapping a `BookCoverImage` scaled with `fillMaxSize()` and `padding(4.dp)`.
- Launch behavior: tapping triggers `book.openIntent`, produced by `WidgetRepository.toWidgetBook` which prefers `ReaderActivity.intent(context, fileUrl, url)` and falls back to `WidgetLaunchActivity.intent(context, bookUrl = url)`.

```mermaid
flowchart TD
    Start([provideGlance]) --> Snapshot["LiveSnapshot.start(context, id, scope)"]
    Snapshot --> Observe["live.observe()"]
    Observe --> HasBook{"book != null?"}
    HasBook -->|No| Empty["EmptyShelf(context)"]
    HasBook -->|Yes| Scaffold["WidgetScaffold(onClick = book.openIntent)"]
    Scaffold --> Cover["BookCoverImage(fillMaxSize + padding)"]
    Empty --> End([return composition])
    Cover --> End
```

**Diagram sources**
- [CoverOnlyWidget.kt:18-38](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/CoverOnlyWidget.kt#L18-L38)
- [WidgetComponents.kt:56-88](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/WidgetComponents.kt#L56-L88)
- [WidgetRepository.kt:95-118](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/WidgetRepository.kt#L95-L118)

**Section sources**
- [CoverOnlyWidget.kt:1-40](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/CoverOnlyWidget.kt#L1-L40)
- [WidgetComponents.kt:1-148](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/WidgetComponents.kt#L1-L148)
- [widget_cover_info.xml:1-13](file://app/src/main/res/xml/widget_cover_info.xml#L1-L13)

### Library-Grid Widget (`LibraryWidget`)
Shows a page of covers and lets the user move between pages.

- Layout constraints: `sizeMode = Exact` — the launcher declares `minWidth="180dp"`, `minHeight="180dp"`, `targetCellWidth="4"`, `targetCellHeight="4"`. Column count and row count adapt inside the compose tree: ≥300 dp width gives 4 columns, ≥240 dp gives 3, otherwise 2; height ≥270 dp gives 2 rows.
- Page persistence: `PreferencesGlanceStateDefinition` stores the `LibraryAnchor` key. `SideEffect { requested.value = target }` pushes the current page back into widget state while rendering.
- Refresh trigger: taps on arrows run `LibraryPageAction`, which writes `LibraryAnchor` and calls `LibraryWidget().update(context, glanceId)`.
- Navigation: the header title is clickable and starts `WidgetLaunchActivity.intent(context)`.

```mermaid
flowchart TD
    Start([provideGlance]) --> Load["repository.loadLibrary(context, anchor)"]
    Load --> Combine["combine(generation, requested)"]
    Combine --> State["shelf.collectAsState()"]
    State --> Count{"count == 0?"}
    Count -->|Yes| Empty["EmptyShelf(context)"]
    Count -->|No| Shelf["Shelf(snapshot)"]
    Shelf --> Render{"grid.featuredLeft?"}
    Render -->|Yes| Featured["Featured left + side columns"]
    Render -->|No| Grid["Plain column grid"]
    Featured --> Click{"User taps?"}
    Grid --> Click
    Click -->|Previous/Next| Action["LibraryPageAction.write anchor + update()"]
    Click -->|Cover/Title| Launch["WidgetLaunchActivity.intent"]
```

**Diagram sources**
- [LibraryWidget.kt:59-95](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/LibraryWidget.kt#L59-L95)
- [LibraryWidget.kt:96-185](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/LibraryWidget.kt#L96-L185)
- [LibraryPage.kt:1-58](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/LibraryPage.kt#L1-L58)

**Section sources**
- [LibraryWidget.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/LibraryWidget.kt#L1-L200)
- [LibraryPage.kt:1-58](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/LibraryPage.kt#L1-L58)
- [widget_library_info.xml:1-13](file://app/src/main/res/xml/widget_library_info.xml#L1-L13)

### Dashboard-State Borrowing
Widgets do not own state; they borrow it from the main process through shared Room tables and a generation counter.

- `WidgetRepository` reads `mostRecentlyOpened()` and `allOnce()` from Room. Covers are decoded on the `IO` dispatcher and sized to stay under the RemoteViews binder budget (`COVER_MAX_MAXEDGE = 256`, `SHELF_COVER_MAX_EDGE = 160`).
- `LiveSnapshot` holds one snapshot per Glance session. When `WidgetUpdater.generation` changes, it re-reads from the repository.
- `AppContainer` installs a listener on `database.widgetInputs()` that calls `WidgetUpdater.schedule(context.applicationContext)` whenever any tracked table changes.
- `WidgetUpdater.generation` is bumped once per `updateNow`, and `updateAll` re-provides the widgets. A widget still running in a Glance session only needs to observe the `generation` flow.

```mermaid
classDiagram
    class WidgetRepository {
        +load(context): WidgetSnapshot
        +loadLibrary(context, anchor): LibrarySnapshot
        -toWidgetBook(context, decode): WidgetBook
    }
    class LiveSnapshot {
        +observe(): WidgetSnapshot
        +start(context, id, scope): LiveSnapshot
        -snapshot MutableStateFlow
        -follow(): Unit
    }
    class WidgetUpdater {
        +generation StateFlow<Long>
        +schedule(context): void
        +requestRedraw(context): void
        +updateNow(context): void
    }
    class LiseurDatabase {
        +invalidationTracker
        +bookDao()
    }
    class BookDao {
        +mostRecentlyOpened()
        +allOnce()
    }
    WidgetRepository --> BookDao : "reads"
    LiseurDatabase --> BookDao : "exposes"
    LiveSnapshot --> WidgetRepository : "reloads when generation changes"
    WidgetUpdater ..> WidgetRepository : "drives reload"
```

**Diagram sources**
- [WidgetRepository.kt:52-118](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/WidgetRepository.kt#L52-L118)
- [WidgetSession.kt:15-55](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/WidgetSession.kt#L15-L55)
- [WidgetUpdater.kt:40-120](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/WidgetUpdater.kt#L40-L120)

**Section sources**
- [WidgetRepository.kt:1-151](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/WidgetRepository.kt#L1-L151)
- [WidgetSession.kt:1-57](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/WidgetSession.kt#L1-L57)
- [AppContainer.kt:180-195](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L180-L195)

### Manifest Declaration and Launch Intent Contract
Both widgets are declared as receivers with provider metadata pointing to XML resource descriptors, and an unexported activity handles tap navigation.

- `WidgetLaunchActivity` is unexported. Taps go through `actionStartActivity(...)` and land here, which forwards `EXTRA_BOOK` to `LaunchRequests.shared.widget(bookUrl = ...)` and then launches `MainActivity` with `NEW_TASK | CLEAR_TOP | SINGLE_TOP`.
- `LirezrWidgetReceiver` is exported and declared in the manifest for each widget provider, forwarding known broadcasts (`MY_PACKAGE_REPLACED`, `TIME_CHANGED`, `TIMEZONE_CHANGED`, `LOCALE_CHANGED`) into work.

```mermaid
sequenceDiagram
    participant User as "User"
    participant Widget as "Glance AppWidget"
    participant Activity as "WidgetLaunchActivity"
    participant Launcher as "Main launcher"
    participant Main as "MainActivity"

    User->>Widget: tap cover
    Widget->>Activity: actionStartActivity(intent with EXTRA_BOOK)
    Activity->>Activity: LaunchRequests.shared.widget(bookUrl)
    Activity->>Launcher: startActivity(Intent(MainActivity), NEW_TASK)
    Launcher->>Main: resume/clear stack
    Activity->>Activity: finish()
```

**Diagram sources**
- [WidgetLaunchActivity.kt:10-32](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/WidgetLaunchActivity.kt#L10-L32)
- [AndroidManifest.xml:135-185](file://app/src/main/AndroidManifest.xml#L135-L185)

**Section sources**
- [WidgetLaunchActivity.kt:1-32](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/WidgetLaunchActivity.kt#L1-L32)
- [AndroidManifest.xml:135-185](file://app/src/main/AndroidManifest.xml#L135-L185)

## Dependency Analysis
The widget layer has minimal external coupling and deliberately avoids network access. All persisted data comes from the local Room database, and the only cross-process coordination point is the `WidgetUpdater.generation` flow plus the WorkManager `liseur-widget-redraw` queue.

```mermaid
graph LR
    CoverOnlyWidget --> WidgetSession
    CoverOnlyWidget --> WidgetComponents
    CoverOnlyWidget --> LisezrGlanceColorScheme
    LibraryWidget --> WidgetComponents
    LibraryWidget --> LisezrGlanceColorScheme
    WidgetSession --> WidgetUpdater
    WidgetSession --> WidgetRepository
    WidgetRepository --> Room["Room: BookDao"]
    LirezrWidgetReceiver --> WidgetUpdater
    WidgetUpdater --> RefreshCoalescer
    AppContainer --> WidgetUpdater
    WidgetRefreshTrigger --> AppContainer
```

**Diagram sources**
- [CoverOnlyWidget.kt:18-38](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/CoverOnlyWidget.kt#L18-L38)
- [LibraryWidget.kt:59-95](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/LibraryWidget.kt#L59-L95)
- [WidgetSession.kt:15-55](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/WidgetSession.kt#L15-L55)
- [WidgetRepository.kt:52-95](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/WidgetRepository.kt#L52-L95)
- [LirezrWidgetReceiver.kt:24-66](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/LirezrWidgetReceiver.kt#L24-L66)
- [WidgetUpdater.kt:40-120](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/WidgetUpdater.kt#L40-L120)
- [WidgetRefreshTrigger.kt:10-25](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/WidgetRefreshTrigger.kt#L10-L25)
- [AppContainer.kt:180-195](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L180-L195)

**Section sources**
- [WidgetUpdater.kt:1-135](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/WidgetUpdater.kt#L1-L135)
- [WidgetRefreshTrigger.kt:1-25](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/WidgetRefreshTrigger.kt#L1-L25)

## Performance Considerations
- **Coalesced redraws**: Reading the position happens on every page turn and checkpoint; `RefreshCoalescer` waits for at least `QUIET_MS = 3_000 ms` silence and caps delay with `MAX_WAIT_MS = 15_000 ms`, so the widget never lags more than 15 seconds behind active reading.
- **Binder/budget safety**: Covers are decoded on the IO thread, sampled down to a max edge, and converted to `RGB_565`. Shelf covers use a smaller edge to share the RemoteViews budget across up to five drawn sizes. Remote `Book.coverUrl` is intentionally ignored to avoid network hangs inside a widget process.
- **Generation-only recomposition**: A still-live Glance session is recomposed by `update`, never fully re-provided; watching `generation` keeps recompositions cheap compared to full re-provisioning.
- **Pre-decoded windows**: `libraryWindow` computes every index any placed widget might draw (portrait, landscape, 2–4 columns), so covers are decoded before the first frame instead of after.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common widget-update problems and their causes:

| Symptom | Likely Cause | Resolution |
|---|---|---|
| Widget never redraws after opening a book | The changed table is not in `WIDGET_TABLES`, so the watcher never fires | Add the relevant table to `WIDGET_TABLES` in `WidgetRefreshTrigger.kt`. |
| Widget stays stale after switching account/timezone/language | Broadcasts go through `LiseurWidgetReceiver`; ensure `requestRedraw` is invoked on those actions | Verify the receiver forwards `TIMEZONE_CHANGED`, `LOCALE_CHANGED`, `TIME_CHANGED`, and `MY_PACKAGE_REPLACED` to `WidgetUpdater.requestRedraw`. |
| Widget shows nothing after install | No widget is placed, so `updateAll` is a no-op until placement occurs | Place the widget on the home screen; note that redraw cost without placement is just the lookup. |
| Widget freezes briefly on large libraries | Decoding too many full-edge covers | Rely on `libraryWindow` shrunken to `SHELF_COVER_MAX_EDGE = 160` and pre-decoding; verify the index is included in the featured set if it must be larger. |
| Tap opens the wrong book or crashes | Missing or extra Glance extras; stray launches without extras crash the app per manifest note | Use `actionStartActivity` targets that go through `WidgetLaunchActivity`; do not add lazy lists without updating the trampoline configuration. |
| Legacy background jobs keep firing | Old periodic/work entries from previous versions remain | `retireLegacyWorkNow` cancels `LEGACY_PERIODIC_REFRESH` and `LEGACY_STATS_REFRESH`; the receiver triggers this on app replacement. |

A key architectural limitation: **widget state is not fully isolated from the main process**. Widgets read directly from Room via `Context.container.database` and share the `WidgetUpdater` singleton and generation counter. Because of this, anything that alters what a widget displays — including adding tables it reads — must explicitly participate in the refresh pipeline. Additionally, the widget’s knowledge of other devices was deliberately narrowed: the stats card was removed, and the surviving coverage widget only shows the current cover, meaning cross-device figures are driven by the dashboard and remote-stats cache rather than by the widget itself. Refer to ADR-0039 for the original design of borrowing the dashboard’s other-device state, and for the amendment that removed the stats card and its refresh path.

**Section sources**
- [WidgetRefreshTrigger.kt:1-25](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/WidgetRefreshTrigger.kt#L1-L25)
- [LirezrWidgetReceiver.kt:24-66](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/LirezrWidgetReceiver.kt#L24-L66)
- [WidgetUpdater.kt:40-135](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/WidgetUpdater.kt#L40-L135)
- [WidgetRepository.kt:120-151](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/WidgetRepository.kt#L120-L151)
- [AndroidManifest.xml:135-185](file://app/src/main/AndroidManifest.xml#L135-L185)
- [0039-the-widget-borrows-the-dashboards-other-devices.md:1-130](file://docs/adr/0039-the-widget-borrows-the-dashboards-other-devices.md#L1-L130)

## Conclusion
The Liseur widget surface is intentionally small. The current-cover widget shows the single most recently opened book, and the library-grid widget shows a resizable grid of covers with persistent page anchoring. Both borrow dashboard state from the main process through Room and a shared generation counter, rather than owning independent persistence. Updates are coalesced, binder-friendly, and triggered by explicit table watches or receiver broadcasts. The notable limitation is that widget state is not fully isolated from the main process, and the earlier cross-device dashboard-state approach described in ADR-0039 has been amended to remove the stats card — leaving only the cover widget and keeping remote statistics on the dashboard.

[No sources needed since this section summarizes without analyzing specific files]

## Appendices

### Widget Metadata Summary

| Attribute | Current-Cover Widget | Library-Grid Widget |
|---|---|---|
| Provider class | `CoverOnlyWidgetReceiver` | `LibraryWidgetReceiver` |
| Glance type | `GlanceAppWidget` | `GlanceAppWidget` |
| Size mode | `Responsive(CoverSmall, CoverLarge)` | `Exact` |
| Min size | 110 × 165 dp | 180 × 180 dp |
| Target cell | 2 × 3 | 4 × 4 |
| Resize support | horizontal \& vertical | horizontal \& vertical |
| Initial layout | `@layout/widget_loading` | `@layout/widget_loading` |
| Preview image | `@drawable/widget_preview_image_cover` | `@drawable/widget_preview_image_library` |
| Update period | 0 (on demand) | 0 (on demand) |
| Category | `home_screen` | `home_screen` |
| Launch target | `book.openIntent` (ReaderActivity or WidgetLaunchActivity) | Per-cover + header → `WidgetLaunchActivity` |

**Section sources**
- [widget_cover_info.xml:1-13](file://app/src/main/res/xml/widget_cover_info.xml#L1-L13)
- [widget_library_info.xml:1-13](file://app/src/main/res/xml/widget_library_info.xml#L1-L13)
- [CoverOnlyWidget.kt:1-40](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/CoverOnlyWidget.kt#L1-L40)
- [LibraryWidget.kt:59-95](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/LibraryWidget.kt#L59-L95)
- [WidgetLaunchActivity.kt:1-32](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/WidgetLaunchActivity.kt#L1-L32)

### Refresh Timing Reference

| Value | Meaning |
|---|---|
| `QUIET_MS = 3_000` | Minimum quiet window before a redraw |
| `MAX_WAIT_MS = 15_000` | Maximum delay before forcing a redraw |
| `COVER_MAX_EDGE = 256` | Full-size cover decoding budget |
| `SHELF_COVER_MAX_EDGE = 160` | Shelf cover sharing budget (up to 5 per size) |
| `LIBRARY_CAPACITIES = [2, 3, 4, 5]` | All page sizes any widget can render |
| `LIBRARY_FEATURED_CAPACITIES = [3, 5]` | Capacities drawing a featured two-row tall cover |

**Section sources**
- [WidgetUpdater.kt:120-135](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/WidgetUpdater.kt#L120-L135)
- [WidgetRepository.kt:140-151](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/WidgetRepository.kt#L140-L151)
- [LibraryPage.kt:30-58](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/LibraryPage.kt#L30-L58)