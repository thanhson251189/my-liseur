# RoutedPositionSync: Server-Kind Dispatch & Peer Position Contract

<cite>
**Referenced Files in This Document**
- [RemoteRouter.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteRouter.kt)
- [PeerPositionSync.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/PeerPositionSync.kt)
- [PositionSync.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/PositionSync.kt)
- [LibrarySyncBackend.kt](file://app/src/main/kotlin/com/chmouel/liseur/sync/LibrarySyncBackend.kt)
- [PositionSyncCoordinator.kt](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt)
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

This document explains the dispatch layer that sits between the rest of the Liseur app and whatever "server" is currently connected to the library. The central piece is `RemoteRouter`, a small class whose sole responsibility is to answer questions about the connected server — what kind it is, which catalog/source implementation to use, and whether position sync is even available — without the rest of the app having to know there is more than one kind of server.

The second piece is `RoutedPositionSync`, an implementation of `PeerPositionSync` that forwards every position-sync method through `RemoteRouter`. It is what `PositionSyncCoordinator` actually wraps, so the coordinator's ordering rules (one run at a time, never claiming a run that started too early) hold for both the main server and any external-library sync backend without being written twice.

The key design idea is simple and repeated in several places: when no server is connected, or when the connected server's kind cannot participate in a particular operation, do **not** fail. Return an outcome that means "nothing wrong, nothing to do". A retry would not change that answer either way, so a retry is a waste of network and battery.

**Section sources**
- [RemoteRouter.kt:1-30](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteRouter.kt#L1-L30)
- [PeerPositionSync.kt:1-30](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/PeerPositionSync.kt#L1-L30)

## Project Structure

The dispatch layer lives under `com.chmouel.liseur.data.remote`. The two classes this document covers are defined in two files; they depend on three interfaces/types also in that package (`PositionSync`, `ServerKind`, `SyncSnapshot`) plus `LibrarySyncBackend` from the `sync` package.

```mermaid
graph TB
    subgraph "data/remote"
        RR["RemoteRouter"]
        RPG["RoutedPositionSync"]
        PPS["interface PeerPositionSync"]
        PS["interface PositionSync"]
        SS["SyncSnapshot"]
    end

    subgraph "sync"
        LSB["LibrarySyncBackend"]
    end

    subgraph "called by"
        COORD["PositionSyncCoordinator"]
    end

    COORD --> PPS
    PPS --> PS
    RPG --> PPS
    RPG --> RR
    RR --> LSB
    RR --> SS
```

**Diagram sources**
- [RemoteRouter.kt:1-30](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteRouter.kt#L1-L30)
- [PeerPositionSync.kt:1-30](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/PeerPositionSync.kt#L1-L30)
- [PositionSyncCoordinator.kt:1-40](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L1-L40)

**Section sources**
- [RemoteRouter.kt:1-183](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteRouter.kt#L1-L183)
- [PeerPositionSync.kt:1-244](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/PeerPositionSync.kt#L1-L244)
- [PositionSyncCoordinator.kt:1-40](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L1-L40)

## Core Components

### RemoteRouter — the server-kind dispatcher

`RemoteRouter` holds a set of *maps keyed by `ServerKind`* rather than a single implementation. Each map stores one real object per supported server kind, so routing is a plain map lookup instead of a chain of if/else branches. The companion object of `ServerKind` lists the values this logic can branch on.

The constructor fields and their purpose are:

| Field | Type | Purpose |
|-------|------|---------|
| `serverDao` | `RemoteServerDao` | Read the currently connected server once and return its `ServerKind?`. Used only by private helpers `kind()` and `positionSync()`. |
| `catalogs` | `Map<ServerKind, CatalogSource>` | Maps a server kind to the catalog source that answers catalog queries. Present for every kind the router knows about. |
| `files` | `Map<ServerKind, FileSource>` | Maps a server kind to the downloader for that kind. Present for every kind the router knows about. |
| `positions` | `Map<ServerKind, PositionSync>` | Maps a server kind to a position-sync implementation. Only kinds that support position sync appear here. |
| `seriesClaims` | `Map<ServerKind, SeriesClaimSync>` | Maps a server kind to the series-claim writer. Default `emptyMap()` means no kind supports it unless registered. |
| `deleters` | `Map<ServerKind, BookDeleter>` | Maps a server kind to the book deleter. Absent entries mean deletion is never offered. |
| `uploaders` | `Map<ServerKind, BookUploader>` | Maps a server kind to the book uploader. Absent entries mean uploading is never offered. |
| `audiobooks` | `Map<ServerKind, AudiobookSource>` | Maps a server kind to the audiobook source. Default `emptyMap()`. |
| `live` | `Map<ServerKind, LiveChanges>` | Maps a server kind to the live-changes feed. Default `emptyMap()`. |
| `externalLibrarySync` | `() -> LibrarySyncBackend` | Flavor-supplied automatic library-sync backend supplier. Default returns `LibrarySyncBackend.None`. |

Note that every collection-based field except `serverDao`, `catalogs`, `files`, and `positions` has a default value of `emptyMap()`. That means a router can be constructed with only the four mandatory maps and still function safely — all optional features simply resolve to `null` lookups.

**Section sources**
- [RemoteRouter.kt:14-38](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteRouter.kt#L14-L38)

### RoutedPositionSync — the peer wrapper

`RoutedPositionSync` implements `PeerPositionSync` and exists so that `PositionSyncCoordinator` always talks to exactly one `PositionSync`-like surface, regardless of which backend is active. Its fields are:

| Field | Type | Value / Purpose |
|-------|------|-----------------|
| `router` | `RemoteRouter` | The dispatcher used for every query. |
| `isBrowseBook` | `(String) -> Boolean` | Determines whether a given `bookUrl` comes from the browsed/catalog server. Default `{ false }` makes it treat everything as non-browse. |

The class-level comment states the intent precisely: with nothing connected, or a server whose kind cannot sync, every call answers "not applicable" rather than failing. As a peer, `RoutedPositionSync` is one partner among possibly several; the one whose reading positions the connected server shows in its own interface is the one that matters.

`peerId` is hard-wired to `PeerPositionSync.CATALOG`, i.e. `"catalog"`. This is the stable, account-independent name used for reporting and logs.

**Section sources**
- [PeerPositionSync.kt:96-130](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/PeerPositionSync.kt#L96-L130)

## Architecture Overview

`RemoteRouter` is composed into `RoutedPositionSync`, which is then passed into `PositionSyncCoordinator` as the `PositionSync` it wraps. The coordinator calls methods on `PositionSync`; `RoutedPositionSync` translates them onto the right `PositionSync` instance selected by the router based on the currently connected server's kind. When an external-library sync backend is active, `RemoteRouter.positionSync()` returns `null`, and `RoutedPositionSync` converts nulls into protocol-neutral outcomes (`NotApplicable`, `Superseded`, `Done`).

```mermaid
classDiagram
    class RemoteRouter {
        -serverDao RemoteServerDao
        -catalogs Map
        -files Map
        -positions Map
        -seriesClaims Map
        -deleters Map
        -uploaders Map
        -audiobooks Map
        -live Map
        -externalLibrarySync ()
        +catalogFor(ServerKind) CatalogSource
        +filesFor(ServerKind) FileSource
        +positionSync() PositionSync
        +supportsVocabularySync() Boolean
        +maySyncBrowseBook() Boolean
        +audiobooksFor(ServerKind) AudiobookSource
        +liveFor(ServerKind) LiveChanges
        +deleterFor(ServerKind) BookDeleter
        +uploaderFor(ServerKind) BookUploader
        +seriesClaimsFor(ServerKind) SeriesClaimSync
    }

    class RoutedPositionSync {
        -router RemoteRouter
        -isBrowseBook Function
        +peerId String
        +dialledAddress() String
        +syncAll(snapshot, carryingOn) SyncOutcome
        +syncManually(snapshot) SyncOutcome
        +automaticSyncMaySkipBooks() Boolean
        +syncBook(bookUrl, forceLookup) SyncOutcome
        +canSync(bookUrl) Boolean
        +previewBook(bookUrl, forceLookup) PreviewOutcome
        +preservedConflict(bookUrl, peerId) SyncPreview
        +previewKnownBook(bookUrl) PreviewOutcome
        +takeRemotePosition(...) ResolveOutcome
        +keepLocalPosition(bookUrl, peerId) ResolveOutcome
        +takeFurthestPosition(...) ResolveOutcome
        +forgetFurthestPosition(...) ResolveOutcome
        +refreshUnresolved() void
        +identity() SyncIdentity
    }

    class PeerPositionSync {
        <<interface>>
        +peerId String
    }

    class PositionSync {
        <<interface>>
        +supportsVocabularySync Boolean
        +dialledAddress() String
    }

    class LibrarySyncBackend {
        <<interface>>
        +isActive() Boolean
        +positionPeer PeerPositionSync
    }

    class PositionSyncCoordinator {
        +request(...)
        +canSync(bookUrl)
        +preview(...)
        +takeFurthest(...)
        +forgetFurthest(...)
        +resolve(...)
    }

    RoutedPositionSync ..|> PeerPositionSync
    PeerPositionSync --|> PositionSync
    RoutedPositionSync --> RemoteRouter : "delegates"
    RemoteRouter --> LibrarySyncBackend : "supplier"
    PositionSyncCoordinator --> RoutedPositionSync : "wraps"
```

**Diagram sources**
- [RemoteRouter.kt:14-183](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteRouter.kt#L14-L183)
- [PeerPositionSync.kt:1-244](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/PeerPositionSync.kt#L1-L244)
- [PositionSyncCoordinator.kt:1-40](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L1-L40)

## Detailed Component Analysis

### RemoteRouter methods

Every public method on `RemoteRouter` follows the same shape: read the current kind, look up the kind in the relevant map, and return `null` when absent. Only `positionSync()` and the two kind predicates additionally consult `externalLibrarySync`.

#### `kind()`

A private `suspend` helper that reads `serverDao.get()?.kind`. It is the single place where the connected server's identity is observed, which prevents the bug described in the comment: looking up the catalog again after the user signed into a different account could leak the new account's secret to the old account's host.

**Section sources**
- [RemoteRouter.kt:34-36](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteRouter.kt#L34-L36)

#### `catalogFor(kind)` and `filesFor(kind)`

Simple map lookups returning `CatalogSource?` and `FileSource?`. Both carry the same warning comment: the caller must use these for a server already in hand, not re-query the connected server. Reading the connected server again risks a stale view where the new account's secret reaches the old account's host. `catalogFor` accepts an *explicit* `ServerKind`; this lets callers who already know the kind bypass `serverDao` entirely.

**Section sources**
- [RemoteRouter.kt:38-50](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteRouter.kt#L38-L50)

#### `positionSync()`

Returns `null` whenever `externalLibrarySync().isActive()` is true. Otherwise it resolves the current kind and looks it up in the `positions` map. This is the branch point where an active external-library backend takes over the entire sync surface: `RoutedPositionSync` sees `null` and turns it into a neutral outcome.

**Section sources**
- [RemoteRouter.kt:46-51](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteRouter.kt#L46-L51)

#### `supportsVocabularySync()`

Two-stage check. If `externalLibrarySync().isActive()`, forward to `external.positionPeer?.supportsVocabularySync == true` (safe even when `positionPeer` is `null`). Otherwise fall back to `positionSync()?.supportsVocabularySync == true`. So vocabulary sync is only reported when a backing peer actually exists.

**Section sources**
- [RemoteRouter.kt:53-58](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteRouter.kt#L53-L58)

#### `maySyncBrowseBook()`

Returns `false` immediately when `externalLibrarySync().isActive()`, and otherwise returns `kind() == ServerKind.LISEUR_SYNC`. The comment explains why: liseur-sync can identify a downloaded book by its bytes regardless of origin, so cross-device syncing of browse-only books is safe only for that kind. Every other kind — including the case where no server is connected — returns `false`, which routes callers into the "not synced" / "done" paths discussed later.

**Section sources**
- [RemoteRouter.kt:60-65](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteRouter.kt#L60-L65)

#### Accessors: `audiobooksFor`, `liveFor`, `deleterFor`, `uploaderFor`, `seriesClaimsFor`

All four are single-lookups against their maps and all return nullable values. Their documentation is consistent with the overall pattern: "the ... for a server already in hand, when the kind has one." An absent entry means the action is never offered.

**Section sources**
- [RemoteRouter.kt:67-80](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteRouter.kt#L67-L80)

### RoutedPositionSync method table

The table below lists every route in `RoutedPositionSync`, grouped by method. For each it gives the input parameters, the guards (including the shared browse-book guard), and the return value semantics. All methods return through `router.positionSync()`, and a `null` result is translated as described in the notes.

| Method | Input parameters | Guards | Guard → return value | Fallback when `positionSync()` is null | Integration note |
|--------|------------------|--------|----------------------|----------------------------------------|------------------|
| `peerId` | none | — | constant `PeerPositionSync.CATALOG` (`"catalog"`) | N/A | Used to tag previews and conflicts so choices reach the correct peer. |
| `dialledAddress()` | none | delegates to `router.positionSync()?.dialledAddress()` | — | `null` | Coordinator uses it to show/connect status. |
| `syncAll(snapshot)` | `snapshot: SyncSnapshot?` | delegates to `router.positionSync()?.syncAll(snapshot)` | — | `SyncOutcome.NotApplicable` | The "two-argument" form is delegated to the full overload. |
| `syncAll(snapshot, carryingOn)` | `snapshot, carryingOn: Boolean` | delegates to `router.positionSync()?.syncAll(snapshot, carryingOn)` | — | `SyncOutcome.NotApplicable` | Coordinator chains these when a previous run had more work. |
| `syncManually(snapshot)` | `snapshot: SyncSnapshot?` | delegates to `router.positionSync()?.syncManually(snapshot)` | — | `SyncOutcome.NotApplicable` | Called for explicit "sync now" requests. |
| `automaticSyncMaySkipBooks()` | none | delegates to `router.positionSync()?.automaticSyncMaySkipBooks() == true` | coerces `null` to `false` | `false` | Controls whether the coordinator can drop unread-state changes. |
| `syncBook(bookUrl)` | `bookUrl: String` | `forceLookup = true`, then `isBrowseBook(bookUrl) && !router.maySyncBrowseBook()` | `SyncOutcome.NotApplicable` | `SyncOutcome.NotApplicable` | Browse-only book on a non-liseur-sync backend: nothing to sync. |
| `syncBook(bookUrl, forceLookup)` | `bookUrl, forceLookup: Boolean` | browse-book guard above | `SyncOutcome.NotApplicable` | `SyncOutcome.NotApplicable` | The canonical entry point called by the coordinator. |
| `canSync(bookUrl)` | `bookUrl: String` | `(!isBrowseBook(bookUrl) || router.maySyncBrowseBook()) && router.positionSync()?.canSync(bookUrl) ?: false` | short-circuits to `false` when a browse book is asked of a non-syncable backend | `false` | Prevents showing a sync affordance the backend cannot honour. |
| `previewBook(bookUrl)` | `bookUrl: String` | `forceLookup = true`, then browse-book guard | `PreviewOutcome.NotSynced` | `PreviewOutcome.NotSynced` | Coordinator uses this to decide which side wins a disagreement. |
| `previewBook(bookUrl, forceLookup)` | `bookUrl, forceLookup: Boolean` | browse-book guard above | `PreviewOutcome.NotSynced` | `PreviewOutcome.NotSynced` | Returns the first peer that reports a position; browse book fails fast. |
| `preservedConflict(bookUrl, peerId)` | `bookUrl, peerId: String?` | browse-book guard | `null` (no conflict preserved) | Delegates with `null` peerId forwarded | Browse book has no conflict to preserve. |
| `previewKnownBook(bookUrl)` | `bookUrl: String` | browse-book guard | `PreviewOutcome.NotSynced` | `PreviewOutcome.NotSynced` | Fast path when the coordinator already knows whether a peer participates. |
| `takeRemotePosition(...)` | `bookUrl, atRevision: Long, peerId: String?, expectedAccountKey: String?` | browse-book guard | `ResolveOutcome.Done` | `ResolveOutcome.Superseded` when `expectedAccountKey != null`, else `Done` | This is the deliberate asymmetry: "done" signals the question was answered, while the `Superseded` fallback means "my answer invalidated yours" so the caller falls back. |
| `keepLocalPosition(bookUrl, peerId)` | `bookUrl, peerId: String?` | browse-book guard | `ResolveOutcome.Done` | `ResolveOutcome.Done` | Keeping local is a no-op for an unsupported backend and counts as resolved. |
| `takeFurthestPosition(...)` | `bookUrl, atRevision: Long, destination: FurthestDestination, peerId: String?` | browse-book guard | `ResolveOutcome.Superseded` | `ResolveOutcome.Superseded` | Returns `Superseded` specifically so the caller's fallback logic wins. |
| `forgetFurthestPosition(...)` | `bookUrl, destination: FurthestDestination, uptoSeq: Long, peerId: String?` | browse-book guard | `ResolveOutcome.Superseded` | `ResolveOutcome.Superseded` | Same rationale: let the caller's fallback win when the backend cannot obey. |
| `refreshUnresolved()` | none | delegates to `router.positionSync()?.refreshUnresolved()` | — | No-op | Reads persisted disagreements without starting a run. |
| `identity()` | none | delegates to `router.positionSync()?.identity()` | — | `null` | Who positions belong to, or nobody. |

The recurring pattern is a **three-tier decision**:

1. Is this a browse book that the connected server is not allowed to sync? → return a "not applicable / done / not synced" sentinel that tells the caller *don't try*.
2. Is `router.positionSync()` `null`? → return the appropriate sentinel. The sentinel differs by method because the coordinator interprets `Superseded` ("invalidated, ask again") differently from `Done` ("handled") and `NotApplicable` / `NotSynced` ("nothing to do").
3. Otherwise delegate to the underlying `PositionSync`.

**Section sources**
- [PeerPositionSync.kt:96-183](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/PeerPositionSync.kt#L96-L183)

### Route-by-route consequence analysis

The prompt asks explicitly to list every route whose branch returns a sentinel when a browse book is asked of a backend that does not allow it, and to explain the consequence. Here is the complete mapping, derived from the code above.

| Route | Sentinel returned | Consequence for the caller |
|-------|-------------------|----------------------------|
| `syncAll(snapshot, carryingOn)` | `SyncOutcome.NotApplicable` | The coordinator treats this as "no work happened, but nothing went wrong". It does not schedule a retry. A follow-up run is therefore skipped, which is correct because the reason (browse book on a non-syncable backend) will not change until the connection itself changes. |
| `syncAll(snapshot)` (overload) | `SyncOutcome.NotApplicable` | Same consequence as above; the two-argument overload just routes to the full one. |
| `syncManually(snapshot)` | `SyncOutcome.NotApplicable` | Same consequence as above. Note that manual sync is the only explicit trigger that does not loop via `carryOn`, so the outcome is consumed by `onOutcome` / `onRun`. |
| `syncBook(bookUrl, forceLookup)` | `SyncOutcome.NotApplicable` | The coordinator's `lead()` marks the result as a failure only when the outcome is a genuine failure; `NotApplicable` stays "nothing to do", so the book open finishes without an error and without a sync attempt. |
| `canSync(bookUrl)` | `false` | UI elements that conditionally show sync controls (for example, the sync button on a book details screen) stay hidden. This is a pure capability query and has no background cost. |
| `previewBook(bookUrl, forceLookup)` | `PreviewOutcome.NotSynced` | The coordinator's `preview()` path receives "not synced" and does not present a conflict dialog. The reader stays on the book without blocking. |
| `preservedConflict(bookUrl, peerId)` | `null` | Returning `null` is the contract for "there is nothing to remember". The coordinator's `takeFurthestPosition` / `forgetFurthestPosition` guards compare `preview.furthest` against null before calling through; since `preservedConflict` is `null`, no furthest-position comparison ever starts for a browse book. |
| `previewKnownBook(bookUrl)` | `PreviewOutcome.NotSynced` | Same as `previewBook`: no conflict shown. |
| `takeRemotePosition(...)` | `ResolveOutcome.Done` | Unlike the other branches, this returns **`Done`**, not `Superseded`. The explanation is in the surrounding code: `Done` means "the question has been settled" — the caller does not need to retry. The important asymmetry is that the *fallback* branch (when `positionSync()` is `null` but `expectedAccountKey != null`) returns `Superseded`, so the caller falls back rather than believing it succeeded. |
| `keepLocalPosition(bookUrl, peerId)` | `ResolveOutcome.Done` | Keeping local is a harmless no-op for an unsupported backend and is treated as fully resolved, avoiding a spurious retry loop. |
| `takeFurthestPosition(...)` | `ResolveOutcome.Superseded` | **Deliberate.** Returning `Superseded` tells the caller "your cached premise is invalid, please re-read the situation". Because the coordinator's fallback re-fetches the preview, the caller gets a fresh answer from the next available peer rather than acting on stale data. This is the mechanism by which a non-syncable backend yields control to whatever fallback the caller intended. |
| `forgetFurthestPosition(...)` | `ResolveOutcome.Superseded` | Same rationale as `takeFurthestPosition`: let the caller's fallback logic win. |
| `refreshUnresolved()` | no-op | Nothing happens, which is safe — there are no resolutions pending anyway. |

The design note is worth repeating verbatim from the source comment: "with nothing connected, or a server whose kind cannot sync, every call answers 'not applicable' rather than failing: there is nothing wrong, there is simply nothing to do, and a retry would not change that." The `Superseded` variants are the one exception — they signal "this specific cached state is no longer valid", not "error".

```mermaid
flowchart TD
    Start(["Enter RoutedPositionSync method"]) --> IsBrowse{"isBrowseBook<br/>(bookUrl)?"}
    IsBrowse -->|No| HasPS{"router.positionSync()<br/>is not null?"}
    IsBrowse -->|Yes| Allow{"router.maySyncBrowseBook()?"}
    Allow -->|No| NotApplicable["Return NotApplicable / Done / Superseded"]
    Allow -->|Yes| HasPS
    HasPS -->|No| NullBranch{"expectedAccountKey?<br/>or kind-specific sentinel"}
    NullBranch -->|expectedAccountKey != null| Superseded["ResolveOutcome.Superseded"]
    NullBranch -->|otherwise| DoneOrNAP["Done or NotApplicable"]
    HasPS -->|Yes| Delegate["Delegate to real PositionSync"]
    NotApplicable --> End(["Exit"])
    Superseded --> End
    DoneOrNAP --> End
    Delegate --> End
```

**Diagram sources**
- [PeerPositionSync.kt:96-183](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/PeerPositionSync.kt#L96-L183)

**Section sources**
- [PeerPositionSync.kt:96-183](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/PeerPositionSync.kt#L96-L183)

### How the coordinator integrates this router

`PositionSyncCoordinator` is constructed with a single `PositionSync` parameter and a small set of callbacks (`carryOn`, `onSynced`, `onStarted`, `onOutcome`, `onRun`). The very first line of its constructor documentation states that `PositionSync` is a thing to sync, and that ordering rules keep holding without being told there is more than one server involved. In practice the caller passes a `RoutedPositionSync` — sometimes directly, sometimes wrapped in `CompositePositionSync` when multiple peers exist.

The coordinator exposes the operations most callers care about:

| Coordinator API | Underlying dispatch | Notes |
|-----------------|---------------------|-------|
| `request(scope, requestedAt, snapshot, carryingOn)` | `sync.syncAll` / `sync.syncManually` / `sync.syncBook` | One turn at a time; joins late runs; caps consecutive carry-ons at 25. |
| `canSync(bookUrl)` | `sync.canSync(bookUrl)` | Pure capability query. |
| `preview(bookUrl, forceLookup)` | `sync.previewBook(bookUrl, forceLookup)` | Takes the same turn so it cannot read a position mid-write. |
| `takeFurthest(bookUrl, preview)` | `sync.takeFurthestPosition(bookUrl, localRevision, target, peerId)` | Short-circuits to `Superseded` when `preview.furthest` is null. |
| `forgetFurthest(bookUrl, preview)` | `sync.forgetFurthestPosition(bookUrl, target, uptoSeq, peerId)` | Same guard. |
| `resolve(bookUrl, takeRemote, atRevision, expecting, peerId)` | `sync.preservedConflict(...)` then `takeRemotePosition` or `keepLocalPosition` | Verifies the preserved conflict fingerprint still matches before acting. |
| `refreshUnresolved()` | `sync.refreshUnresolved()` | Disk read only. |
| `identity()` | `sync.identity()` | Who positions belong to. |

The important integration consequence is that because `RoutedPositionSync` translates "unsupported" into protocol-neutral outcomes, the coordinator never needs special-case branches for the server kind. Its mutex, queue, carry-on counter, and lifetime logic apply uniformly. That uniformity is exactly why the comment says the ordering rules hold "without being written twice".

```mermaid
sequenceDiagram
    participant Caller as "Caller (e.g. book open)"
    participant Coord as "PositionSyncCoordinator"
    participant Router as "RemoteRouter"
    participant RP as "RoutedPositionSync"
    participant Backend as "Real PositionSync"
    participant Ext as "LibrarySyncBackend"

    Caller->>Coord: request(Book(url))
    Coord->>RP: syncBook(url, forceLookup)
    RP->>Router: maySyncBrowseBook()
    Router->>Ext: isActive()
    Ext-->>Router: false
    Router-->>RP: false
    RP->>Router: positionSync()
    Router-->>RP: PositionSync
    RP->>Backend: syncBook(url, forceLookup)
    Backend-->>RP: SyncOutcome
    RP-->>Coord: SyncOutcome
    Coord->>Coord: record outcome, maybe carryOn
    Coord-->>Caller: SyncOutcome
```

**Diagram sources**
- [PositionSyncCoordinator.kt:140-200](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L140-L200)
- [PeerPositionSync.kt:140-160](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/PeerPositionSync.kt#L140-L160)
- [RemoteRouter.kt:46-65](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteRouter.kt#L46-L65)

**Section sources**
- [PositionSyncCoordinator.kt:40-80](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L40-L80)
- [PositionSyncCoordinator.kt:140-200](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L140-L200)
- [PositionSyncCoordinator.kt:200-330](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L200-L330)

## Dependency Analysis

The dependency graph is shallow and directional: `RemoteRouter` depends on persistence (`RemoteServerDao`) and on the backend supplier; `RoutedPositionSync` depends only on `RemoteRouter` and the `PeerPositionSync` interface; `PositionSyncCoordinator` depends only on the `PositionSync` interface. There are no cycles, and no knowledge of `ServerKind` leaks past `RemoteRouter`.

```mermaid
graph LR
    RS["ServerKind enum"]
    RSD["RemoteServerDao"]
    LS["LibrarySyncBackend"]
    RR["RemoteRouter"]
    RP["RoutedPositionSync"]
    PPS["PeerPositionSync"]
    PS["PositionSync"]
    COORD["PositionSyncCoordinator"]

    RS --> RR
    RSD --> RR
    LS --> RR
    RR --> RP
    RP --> PPS
    PPS --> PS
    COORD --> PS
```

**Diagram sources**
- [RemoteRouter.kt:1-38](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteRouter.kt#L1-L38)
- [PeerPositionSync.kt:1-30](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/PeerPositionSync.kt#L1-L30)
- [PositionSyncCoordinator.kt:1-40](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L1-L40)

Key observations:

- **One composition point.** `RoutedPositionSync` is constructed once, injected into `PositionSyncCoordinator`, and reused throughout the app. Adding a new kind of server means changing `RemoteRouter` (adding map entries) rather than editing every call site.
- **No runtime branching on `ServerKind` outside the router.** Callers see only `Null`, truthy, or sentinel outcomes. This keeps the sync engine free of knowledge about calibre-web vs. kosync vs. liseur-sync.
- **Supplier indirection for the external backend.** `externalLibrarySync` is a lambda returning `LibrarySyncBackend`, defaulting to `LibrarySyncBackend.None`. This keeps the flavor-provided sync path out of the critical path when no external library is configured, since the default implementation's `isActive()` is `false` and costs almost nothing.
- **Interface-based decoupling.** `PeerPositionSync` extends `PositionSync`, and `RoutedPositionSync` satisfies both roles, which is why `PositionSyncCoordinator` can accept either a raw backend or the routed wrapper interchangeably.

**Section sources**
- [RemoteRouter.kt:14-80](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteRouter.kt#L14-L80)
- [LibrarySyncBackend.kt:44-129](file://app/src/main/kotlin/com/chmouel/liseur/sync/LibrarySyncBackend.kt#L44-L129)

## Performance Considerations

The routing layer itself performs at most one `serverDao` read and one map lookup per call, which is effectively O(1). The performance-relevant decisions are semantic rather than algorithmic:

- **Avoiding a second server read.** The comments in `catalogFor` and `filesFor` warn callers not to re-query the connected server inside the same logical operation, because the identity may have changed in between. This avoids accidentally sending credentials to the wrong host.
- **`externalLibrarySync()` is invoked frequently but cheaply.** `isActive()` is called from `positionSync()`, `supportsVocabularySync()`, and `maySyncBrowseBook()`. Since the default `LibrarySyncBackend.None.isActive()` returns `false` with no side effects, the common path (no external backend) is effectively zero cost.
- **`NotApplicable` short-circuits retries.** Because the coordinator only schedules another carry-on when the outcome indicates there is genuinely more work, the sentinel outcomes prevent infinite or repeated sync loops for browsers on non-syncable backends. The cap of 25 consecutive carry-ons (`MAX_CARRY_ONS`) is a defensive backstop, but the sentinel logic is what keeps the normal count near zero.
- **Coordinate turns protect memory pressure.** `PositionSyncCoordinator` takes a `Mutex` around every run and holds it for the whole synchronous block, preventing concurrent reconciliation of the same book rows. Network-bound operations intentionally run detached (`launch { ... }` inside a fresh `Job`) so cancellation boundaries do not extend into blocking socket timeouts.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide

Common diagnostic signs and their meanings:

| Symptom | Likely cause | Where to look |
|---------|--------------|---------------|
| A browse-only book never appears in cross-device sync | `maySyncBrowseBook()` is `false` for all kinds except `ServerKind.LISEUR_SYNC`, and returns `false` when `externalLibrarySync().isActive()` | `RemoteRouter.maySyncBrowseBook` |
| A book opens with no sync attempt, and no error | `syncBook` hit the browse-book guard and returned `SyncOutcome.NotApplicable` | `RoutedPositionSync.syncBook` branch |
| Sync controls are missing from the book details screen | `canSync` returned `false` either because the book is browse-only or the backend reports `canSync == false` | `RoutedPositionSync.canSync` |
| No conflict dialog ever appears for a browse book | `preservedConflict` returns `null`, so the coordinator's furthest-position flow never starts | `RoutedPositionSync.preservedConflict` |
| A disagreement is silently discarded | The retained `SyncFingerprint` did not match `expecting`, so `resolve` returned `ResolveOutcome.Superseded` | `PositionSyncCoordinator.resolve` |
| Vocabulary sync is unavailable even though a server is connected | Either `externalLibrarySync().isActive()` returned true with a backend lacking `positionPeer`, or neither the external peer nor `positionSync()` reports `supportsVocabularySync` | `RemoteRouter.supportsVocabularySync` |
| A sync run hangs indefinitely on a dead connection | The run is detached from the caller's job, so cancellation does not propagate into blocking network calls. The `turn.withLock` guard plus the fixed `MAX_CARRY_ONS` of 25 bound the damage | `PositionSyncCoordinator.lead` |

The single most useful mental model: whenever you see a sentinel outcome come out of `RoutedPositionSync`, ask whether it came from the **browse-book guard**, from the **`positionSync() == null` fallback**, or from the **real backend**. The first two always mean "do not try"; the third means the backend itself declined.

**Section sources**
- [PeerPositionSync.kt:96-183](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/PeerPositionSync.kt#L96-L183)
- [PositionSyncCoordinator.kt:200-330](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L200-L330)

## Conclusion

`RemoteRouter` and `RoutedPositionSync` together implement a thin, deterministic dispatch layer. `RemoteRouter` centralises the server-kind decision in one place through indexed maps and a single `serverDao` read, exposing both the operational factories (`catalogFor`, `filesFor`, `audiobooksFor`, `liveFor`, `deleterFor`, `uploaderFor`, `seriesClaimsFor`) and the kind predicates that gate sync behavior (`positionSync`, `supportsVocabularySync`, `maySyncBrowseBook`). `RoutedPositionSync` wraps that router into a `PeerPositionSync` whose `peerId` is `PeerPositionSync.CATALOG`, forwarding every method and converting `null` results into protocol-neutral outcomes.

The crucial behavioural rule is that unsupported cases return sentinels — `NotApplicable`, `Superseded`, `Done`, or `NotSynced` depending on the exact API — rather than throwing. This allows `PositionSyncCoordinator` to apply its one-run-at-a-time ordering, join semantics, and carry-on cap uniformly across all backends without any knowledge of server kinds. The deliberate choice to return `Superseded` for `takeFurthestPosition` and `forgetFurthestPosition` (and `Done` for `keepLocalPosition`) ensures the caller's fallback logic wins when the backend cannot comply, keeping the fallback paths robust and predictable.

Because the router is composed once and handed to the coordinator, adding a new backend type requires changes in only one place, and the rest of the application remains oblivious to how many kinds of servers exist.

[No sources needed since this section summarizes without analyzing specific files]