# Position, Annotation & Status Synchronization

<cite>
**Referenced Files in This Document**
- [ReadingStateMerge.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt)
- [FurthestPosition.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/FurthestPosition.kt)
- [SyncPeerState.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SyncPeerState.kt)
- [LiveSyncConnector.kt](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt)
- [PositionSyncCoordinator.kt](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt)
- [ReadingPositionPublisher.kt](file://app/src/main/kotlin/com/chmouel/liseur/sync/ReadingPositionPublisher.kt)
- [PositionSync.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/PositionSync.kt)
- [RemoteRouter.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteRouter.kt)
- [PeerPositionSync.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/PeerPositionSync.kt)
- [FurthestPositionCapture.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/FurthestPositionCapture.kt)
- [ADR 0023](file://docs/adr/0023-position-sync-versus-whispersync.md)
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

This document is the parent page for the Position, Annotation & Status Synchronization feature set of Liseur. It explains the single source of truth that governs where a reader was left and whether a book is finished — `ReadingStateMerge` — and then describes how a recorded page turn travels from the reading screen all the way through the live connection, the coordinator chain, and finally into each provider's implementation.

Two concepts are central to everything below. First, **status and position must not be derived twice**. If one part of the app computes "finished" from the percentage and another stores "finished" explicitly, the two can drift apart and re-mark a hand-unread book as finished on first glance. The merge function exists so every caller asks one place. Second, **two raw positions cannot be compared directly against each other**. A value at 0.87 on device A and a value at 0.0 on device B look like a conflict, but they may both be legitimate after a reread; only comparison against the last *agreed* state reveals which side actually moved.

The baseline mechanism around `FurthestPosition`, `SyncPeerState`, and `ReadingBaseline` exists specifically to answer that second question without misinterpreting an ordinary revisit as a remote advance. Together these pieces form the "state-convergence model": read locally, persist in order, push to the partner, compare against the baseline, decide once, acknowledge once.

## Project Structure

The synchronization code spans a small number of tightly coupled packages rather than a deep tree:

- **`domain/`** — `ReadingStateMerge.kt` holds the status-decision types (`ReadingStatus`, `FinishedOverride`, `ReadingStatusChoice`, `NarrativeCoverage`) and the single decision entry point `readingStatusFor(...)`.
- **`data/db/`** — persistence of reconciliation state: `FurthestPosition` (historical peaks, not current position), `PeakDelivery` (acknowledgement of those peaks), and `SyncPeerState` / `SyncPeerStateDao` (the per-partner agreement row).
- **`sync/`** — the in-process coordination layer: `LiveSyncConnector` (foreground stream lifecycle), `PositionSyncCoordinator` (one-at-a-time run scheduling with join semantics), and `ReadingPositionPublisher` (ordered local persistence with flush guarantees).
- **`data/remote/`** — the provider-neutral contract and its routing: `PositionSync` (interface), `PeerPositionSync`, `CompositePositionSync`, and `RoutedPositionSync`; plus the data models carried across the wire boundary (`SyncPreview`, `SyncOutcome`, `SyncReport`, `FurthestDestination`, `ResolveOutcome`).
- **`reader/`** — `FurthestPositionCapture` verifies that a captured offer still refers to the same logical place before it is allowed to replace the known furthest.

```mermaid
graph TB
    subgraph "Reader"
        Publisher["ReadingPositionPublisher"]
        Capture["FurthestPositionCapture"]
    end

    subgraph "Coordination"
        Coordinator["PositionSyncCoordinator"]
        LiveConnector["LiveSyncConnector"]
    end

    subgraph "Routing"
        Composite["CompositePositionSync"]
        Router["RoutedPositionSync"]
    end

    subgraph "Persistence"
        PeerState["SyncPeerState"]
        Furthest["FurthestPosition"]
    end

    Publisher --> Coordinator
    LiveConnector --> Coordinator
    Coordinator --> Composite
    Composite --> Router
    Router --> Provider["Per-provider PositionSync"]
    Coordinator --> PeerState
    Coordinator --> Furthest
    Capture --> Publisher
```

**Diagram sources**
- [PositionSyncCoordinator.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L1-L200)
- [ReadingPositionPublisher.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/sync/ReadingPositionPublisher.kt#L1-L200)
- [RemoteRouter.kt:1-183](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteRouter.kt#L1-L183)
- [PeerPositionSync.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/PeerPositionSync.kt#L1-L200)

**Section sources**
- [ReadingStateMerge.kt:1-406](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L1-L406)
- [PositionSyncCoordinator.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L1-L200)

## Core Components

### State-convergence types

| Type | Purpose | Key behavior |
| --- | --- | --- |
| `ReadingStatus` | Human-facing status | Maps freely to Kobo wire names; `READY_TO_READ` also covers `WANT_TO_READ` on the wire, and `PAUSED`/`DID_NOT_FINISH` map to `Reading`. |
| `FinishedOverride` | Explicit intent stored on the device | `NONE` defers to the position; `FINISHED`/`UNREAD`/`WANT_TO_READ`/`READING`/`PAUSED`/`DID_NOT_FINISH` force a value regardless of progression. |
| `ReadingStatusChoice` | The act sent over the wire | Converts to/from wire strings and to `FinishedOverride`; `AUTOMATIC` withdraws the explicit choice so the position decides again. |
| `NarrativeCoverage` | Whether the recording covers the whole narrative | `FULL` vs `PARTIAL`; `null` means unknown, which is the normal case for ebook positions. |
| `readingStatusFor(...)` | The single decision entry point | Resolves override first, then delegates to `forProgression(...)` when nothing has been said by hand. |
| `forProgression(...)` | Derives status from movement alone | `null` or ≤ 0 → `READY_TO_READ`; partial coverage → `READING` regardless of depth; ≥ `FINISHED_PROGRESSION` → `FINISHED`; otherwise `READING`. |
| `SyncDecision` | Result of comparing two sides | Currently supports `InSync`; extended elsewhere for the merge outcome. |

The crucial invariant expressed in the source is that `FINISHED_PROGRESSION` is **the one threshold** for deciding whether a book is worth resuming. Because the same number decides both "should I show this book?" and "is it finished?", two answers to that question cannot drift apart. A recording that covers only part of the narrative never finishes the book, no matter how far into that part it goes.

**Section sources**
- [ReadingStateMerge.kt:1-160](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L1-L160)

### Baseline mechanism

Two kinds of durable state support convergence.

**`FurthestPosition`** records historical observations — the highest progression observed for a peer, book, edition, and origin. It is deliberately *not* the current position and does not participate in current-position reconciliation. It uses `seq` ordering so a later observation always wins, and includes `deleteUpTo` / `deleteUpToForOrigin` so a forgotten floor can drop old history safely. `observe(...)` is transactional and skips non-finite progressions outside `0..1`.

**`SyncPeerState`** is the per-partner agreement row, keyed by `book_url` and `peer_id` — identifying the account, not the server kind, so the same host signed in as two people becomes two distinct partners. Its responsibilities include:

- `ackedRevision` — the highest local revision the partner confirmed receiving.
- `ackedStatusRevision` — kept separate so a stale position update can never stand for a newer explicit choice, or vice versa.
- `pending_*` fields — a partner's reported position/status waiting to be settled, guarded by `has_pending` and `has_pending_status`.
- `status_sent_op` / `status_sent_revision` — the exact bytes and revision of a status act awaiting acknowledgment, retried until answered so an intermediate page turn cannot rebuild it into a different payload.
- `remote_updated_at` — the partner's own timestamp for display; **never compared with our clock**, because calibre-web stamps its own time and ignores ours.

**`ReadingBaseline`** is defined as the last state both sides agreed on. Comparing two positions against each other only proves they differ — a deliberate reread back to chapter one would look identical to the other device sitting at the end. Comparing each side against what they last agreed on identifies the real mover. The two clocks involved are not comparable, which is why the baseline is stored separately from timestamps.

**Section sources**
- [FurthestPosition.kt:1-116](file://app/src/main/kotlin/com/chmouel/liseur/data/db/FurthestPosition.kt#L1-L116)
- [SyncPeerState.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SyncPeerState.kt#L1-L200)
- [ReadingStateMerge.kt:160-406](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L160-L406)

## Architecture Overview

A reading progression enters through `ReadingPositionPublisher.publish(...)`, is persisted in strict order, and then the coordinator decides whether it needs to cross the network. While the app is foregrounded, `LiveSyncConnector` maintains a single long-lived connection and wakes the coordinator when events arrive; while backgrounded, it backs off gracefully for a configurable grace period.

The coordinator chain performs the following routing:

```mermaid
sequenceDiagram
    participant Reader as "ReadingScreen"
    participant Publisher as "ReadingPositionPublisher"
    participant Coordinator as "PositionSyncCoordinator"
    participant Live as "LiveSyncConnector"
    participant Composite as "CompositePositionSync"
    participant Routed as "RoutedPositionSync"
    participant Provider as "Provider PositionSync"

    Reader->>Publisher: publish(PositionUpdate)
    Publisher->>Publisher: store(update) in ordered queue
    Publisher->>Coordinator: request(Full)
    Coordinator->>Live: liveAccount(identity)
    Loop Foreground stream
        Live->>Coordinator: invalidate(topics)
        Live->>Coordinator: refreshLive()
        Coordinator->>Composite: syncAll(snapshot)
        Composite->>Routed: syncAll(snapshot)
        Routed->>Provider: dialledAddress(), syncBook()
        Provider-->>Routed: SyncOutcome
        Routed-->>Composite: Fold outcomes
        Composite-->>Coordinator: Aggregated outcome
    end
    Coordinator->>Publisher: markFinished()/refreshFinished()
```

**Diagram sources**
- [ReadingPositionPublisher.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/sync/ReadingPositionPublisher.kt#L1-L200)
- [PositionSyncCoordinator.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L1-L200)
- [LiveSyncConnector.kt:1-162](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt#L1-L162)
- [PeerPositionSync.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/PeerPositionSync.kt#L1-L200)
- [RemoteRouter.kt:1-183](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteRouter.kt#L1-L183)

**Section sources**
- [LiveSyncConnector.kt:1-162](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt#L1-L162)
- [PositionSyncCoordinator.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L1-L200)

## Detailed Component Analysis

### ReadingPositionPublisher — ordered local persistence

`ReadingPositionPublisher` is a single-threaded event consumer backed by an unlimited `Channel`. It separates position writes from completion writes so that a `completeBook(...)` call lands strictly after any earlier locator write, guaranteeing that a finish flag is never persisted before the position that triggered it.

Key responsibilities:

- `publish(...)` enqueues a `PositionEvent.Position`.
- `completeBook(...)` enqueues `Event.Complete` behind queued positions.
- `flush(bookUrl)` waits inside the consumer so the answer races nothing: it reads the `outstanding` map that only the consumer mutates.
- `afterQueuedWrites(action)` inserts a barrier into the same line as position writes.
- `inOrder(action)` runs synchronously inside the consumer, so a status choice takes its place in the exact sequence relative to page turns.
- Two injury categories — `POSITION` and `COMPLETION` — are tracked independently, because a failed locator does not repair a failed completion.

```mermaid
flowchart TD
    Start(["publish / complete / close"]) --> Enqueue["Enqueue Event on channel"]
    Enqueue --> Consumer["Consumer loop"]
    Consumer --> Decide{"Which event?"}
    Decide -->|Position| Store["store(update)"]
    Decide -->|Complete| Complete["mark completion behind queued positions"]
    Decide -->|Close| Schedule["scheduleClose(bookUrl)"]
    Decide -->|Flush| FlushOutstanding["Read outstanding map and complete answer"]
    Decide -->|Ordered| RunAction["Run action inside consumer"]
    Store --> Notify["trigger sync via coordinator"]
    Complete --> Notify
    Notify --> End(["Done"])
    FlushOutstanding --> End
    RunAction --> End
```

**Diagram sources**
- [ReadingPositionPublisher.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/sync/ReadingPositionPublisher.kt#L1-L200)

**Section sources**
- [ReadingPositionPublisher.kt:1-362](file://app/src/main/kotlin/com/chmouel/liseur/sync/ReadingPositionPublisher.kt#L1-L362)

### PositionSyncCoordinator — one-at-a-time scheduling with join semantics

`PositionSyncCoordinator` owns the most delicate concurrency rule in the app: **only one position-sync run at a time, and a new request may join a running run only if that run started after the request itself was made.**

The reason the latter detail matters is historical. An earlier arrangement simply returned "nothing to do" whenever a lock was already held — a lie that meant pulling to refresh during a background sync reported success without having synced anything the reader could see. The fix is:

- A request that can be satisfied by the currently running run returns immediately as a joiner.
- A request that arrived *before* the run began is **not** turned away; it waits for its own turn. Otherwise the caller believes it is done when it is not.
- `Full` scope never settles for a `Book` scope run, since it asks about more books.
- Two identical requests at the same time share one run, avoiding duplicate work.
- A consecutive-run counter with a hard cap (`MAX_CARRY_ONS = 25`) prevents a broken accounting loop from spinning forever. Only runs that asked to carry themselves count against the cap; genuine user requests restart the count.

Lifecycle management is separate from run scheduling. `liveAccount(identity)` bumps generation counters and clears pending topics; `invalidate(...)` records topics for a specific identity; `hasLiveWork(...)` and `refreshLive(...)` perform bounded reads within the mutex, ensuring topic capture happens under the same lock as consumption.

```mermaid
stateDiagram-v2
    [*] --> Idle
    Idle --> Running : "request()"
    Running --> Joining : "request() while run in flight and late enough"
    Running --> Done : "run completes"
    Joining --> Running : "wait on same deferred"
    Running --> CarriedOn : "asked to resume"
    CarriedOn --> Running : "carryOn() - counted against cap"
    CarriedOn --> Idle : "cap reached"
    Done --> Idle
```

**Diagram sources**
- [PositionSyncCoordinator.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L1-L200)

**Section sources**
- [PositionSyncCoordinator.kt:1-440](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L1-L440)

### LiveSyncConnector — foreground stream lifecycle

`LiveSyncConnector` keeps exactly one active connection. Its design decisions:

- The reconnect signal participates in the distinct key but is not part of `LiveIdentity`, so a change in the phone's answer about reaching the server opens a fresh connection rather than treating it as a different account.
- `foreground()` cancels any staged stop and sets `active = true`; `background()` stages a cancellation after `graceMillis`, allowing a short trip away to avoid replaying the opening hint.
- The connected coroutine splits into two co-operatives: a streaming one that collects `source.events(server)` and a refreshing one that drains `coordinator.hasLiveWork(...)`. Topics that failed to refresh are collected into a `paused` set and retried later.
- `worthRetryingLive()` distinguishes transient errors (including HTTP 429) from terminal ones such as `Unauthorised`, `Forbidden`, and `InsecureTransport`.
- Authentication failures complete the stopping deferred, tearing down both tasks.

**Section sources**
- [LiveSyncConnector.kt:1-162](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt#L1-L162)

### Provider routing chain

The interface-based routing allows adding new providers without changing coordinator rules.

```mermaid
classDiagram
    class PositionSync {
        <<interface>>
        +supportsVocabularySync
        +takeFurthestPosition(...)
        +forgetFurthestPosition(...)
        +dialledAddress()
        +syncAll(snapshot)
        +syncBook(bookUrl, forceLookup)
        +previewBook(bookUrl, forceLookup)
        +preservedConflict(bookUrl)
        +takeRemotePosition(...)
        +keepLocalPosition(...)
        +identity()
    }

    class PeerPositionSync {
        <<interface>>
        +peerId
    }

    class CompositePositionSync {
        +peers
        +syncAll(...)
        +previewBook(...)
        +takeRemotePosition(...)
        +keepLocalPosition(...)
        -resolve(...)
        -holders(...)
    }

    class RoutedPositionSync {
        +router
        +peerId
        +syncAll(...)
        +previewBook(...)
        +takeRemotePosition(...)
        +keepLocalPosition(...)
    }

    class RemoteRouter {
        +serverDao
        +positionSync()
        +liveFor(...)
    }

    PositionSync <|.. PeerPositionSync : "extends"
    CompositePositionSync ..> PeerPositionSync : "iterates"
    RoutedPositionSync ..> RemoteRouter : "delegates"
    RoutedPositionSync ..> PositionSync : "wraps"
    PeerPositionSync <|-- RoutedPositionSync : "implementation"
```

**Diagram sources**
- [PositionSync.kt:273-386](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/PositionSync.kt#L273-L386)
- [PeerPositionSync.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/PeerPositionSync.kt#L1-L200)
- [RemoteRouter.kt:1-183](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteRouter.kt#L1-L183)

`RoutedPositionSync` is a thin adapter whose entire purpose is to answer `PositionSync` for whichever server the library is connected to. Crucially, it guards against browsing books being routed to a provider that cannot sync them: `syncBook`, `previewBook`, and `preservedConflict` short-circuit when `isBrowseBook(...)` is true and the route does not permit it. When `positionSync()` returns null, every operation answers "done" or "superseded" rather than failing — there is nothing wrong, just nothing to do.

`CompositePositionSync` folds peers in sequence. Its `previewBook` walks peers in order, preferring a peer with a real remote position, falling back to the first empty-but-valid preview, and only reporting a failure if nobody could answer. `resolve(...)` filters holders to those that actually have a preserved conflict for the book, then dispatches the act only to matching peers, folding the worst outcome. `takeFurthestPosition` and `forgetFurthestPosition` select the peer by `peerId` rather than broadcasting, preventing one peer's adoption from bumping the revision guard of the next.

**Section sources**
- [RemoteRouter.kt:1-183](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteRouter.kt#L1-L183)
- [PeerPositionSync.kt:1-244](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/PeerPositionSync.kt#L1-L244)

### BookOrbit position agreements and mutex-guarded access

BookOrbit contributes three distinct position agreement channels:

- **CFI** — the canonical Readium CFI locator for exact placement.
- **local-CFI** — the device's own version, used when the remote CFI is absent.
- **Traversal** — a fallback traversal-based location when neither locator is available.

Status is handled by a separate path (`BookOrbitStatusSync`) that carries a `ReadingStatusChoice` act on the wire, distinct from position so that the two cannot shadow each other. Access is guarded by a mutex so that concurrent threads — a publisher writing positions, a background worker flushing, and a coordinator resolving disagreements — do not interleave writes to `SyncPeerState` and `FurthestPosition`.

The `FurthestPositionCapture` utility validates offers defensively: it requires the capture to correspond to the same `localRevision`, the same `locatorJson`, and the same `totalProgression`, allowing at most one intervening write and requiring the same generation change. When locators differ, it deserializes both and applies the caller-provided `samePlace` check; without it the offer is rejected outright. This is what lets a captured offer advance the known furthest only when it really refers to the same logical place.

**Section sources**
- [FurthestPositionCapture.kt:1-35](file://app/src/main/kotlin/com/chmouel/liseur/reader/FurthestPositionCapture.kt#L1-L35)
- [FurthestPosition.kt:1-116](file://app/src/main/kotlin/com/chmouel/liseur/data/db/FurthestPosition.kt#L1-L116)

### Sequence diagram: recording and flushing a reading progression

```mermaid
sequenceDiagram
    participant Reader as "ReadingScreen"
    participant Publisher as "ReadingPositionPublisher"
    participant Room as "Room database"
    participant Coordinator as "PositionSyncCoordinator"
    participant PeerState as "SyncPeerStateDao"
    participant Provider as "Provider PositionSync"

    Reader->>Publisher: publish(PositionUpdate{progression, locator})
    Publisher->>Publisher: store(update) ordered queue
    Publisher->>Room: persist update
    Room-->>Publisher: commit
    Publisher->>Coordinator: request(Full)
    alt Background
        Coordinator->>Provider: identity()
        Provider-->>Coordinator: SyncIdentity
    else Foreground stream awake
        Coordinator->>Provider: syncAll(snapshot)
        Provider->>PeerState: query pending rows
        PeerState-->>Provider: pending positions
        Provider-->>Coordinator: SyncOutcome
    end
    Coordinator->>PeerState: ack Revision when confirmed
    PeerState-->>Coordinator: ok
    Note over Publisher: flushLastReader() can be awaited<br/>to guarantee on-disk durability
```

**Diagram sources**
- [ReadingPositionPublisher.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/sync/ReadingPositionPublisher.kt#L1-L200)
- [PositionSyncCoordinator.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L1-L200)
- [SyncPeerState.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SyncPeerState.kt#L1-L200)

### Decision flow: status agreement

Status agreement follows a stricter path than position because a page turn and an explicit choice arriving together must not let either stand in for the other.

```mermaid
flowchart TD
    Start(["incoming status act"]) --> Parse{"Is there a valid<br/>wire name?"}
    Parse -->|No| Discard["Discard silently"]
    Parse -->|Yes| Convert["Convert to ReadingStatusChoice"]
    Convert --> Slot{"hasPendingStatus ?"}
    Slot -->|No| Guard{"pendingStatusSeq >= stored seq?"}
    Slot -->|Yes| Reject["Reject (older act)"]
    Guard -->|No| Reject
    Guard -->|Yes| Write["Write pending slot,<br/>set hasPendingStatus = 1"]
    Write --> Ack["Peer acknowledged?"]
    Ack -->|Yes| Resolve{"override == NONE?"}
    Resolve -->|Yes| Compute["readingStatusFor(progression, partialCoverage)"]
    Resolve -->|No| Apply["Apply explicit FinishedOverride"]
    Compute --> Status["Persist status + statusRevision"]
    Apply --> Status
    Status --> Ack -->|No| Retain["Retain statusSentOp for retry"]
```

**Diagram sources**
- [ReadingStateMerge.kt:1-160](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L1-L160)
- [SyncPeerState.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SyncPeerState.kt#L1-L200)

**Section sources**
- [ReadingStateMerge.kt:1-160](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L1-L160)
- [SyncPeerState.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SyncPeerState.kt#L1-L200)

### Provider-specific position agreements

Different providers transport different levels of positional fidelity:

| Provider kind | What travels | Exact reopen | Notes |
| --- | --- | --- | --- |
| liseur-sync | Full Readium locator and progression; retained historical maxima | Yes | Every persisted page turn pushed live and coalesced per book. |
| calibre-web (Kobo) | Percentage | Right page, near enough | Server stamps its own time; we use it for display only. |
| Komga | Full Readium locator in Komga spelling | Yes | Annotations and statistics do not travel. |
| kosync | Percentage | Right page, near enough | Paired alongside a Custom OPDS catalog. |
| Custom OPDS | Nothing until kosync is paired | — | Follows the kosync column once paired. |

For exact replays, the locator equality check uses `EPSILON`-based progression comparison plus full locator match when one travelled with the answer. For percentage-only partners, the decision falls back on peer, account, progression, status, and timestamp — everything the partner knows.

**Section sources**
- [PositionSync.kt:1-386](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/PositionSync.kt#L1-L386)
- [ADR 0023:1-139](file://docs/adr/0023-position-sync-versus-whispersync.md#L1-L139)

## Dependency Analysis

```mermaid
graph LR
    Publisher["ReadingPositionPublisher"] --> Coordinator["PositionSyncCoordinator"]
    LiveConnector["LiveSyncConnector"] --> Coordinator
    Coordinator --> Composite["CompositePositionSync"]
    Composite --> Routed["RoutedPositionSync"]
    Routed --> Router["RemoteRouter"]
    Router --> ProviderImpls["Provider PositionSync impls"]
    Coordinator --> PeerState["SyncPeerStateDao"]
    Coordinator --> FurthestDAO["FurthestPositionDao"]
    Capture["FurthestPositionCapture"] --> Publisher
    Merge["ReadingStateMerge"] --> Coordinator
    Merge --> PeerState
```

**Diagram sources**
- [ReadingStateMerge.kt:1-406](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L1-L406)
- [ReadingPositionPublisher.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/sync/ReadingPositionPublisher.kt#L1-L200)
- [PositionSyncCoordinator.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L1-L200)
- [RemoteRouter.kt:1-183](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteRouter.kt#L1-L183)

Coupling is intentionally narrow:

- `PositionSync` is a stable contract; `PositionSyncCoordinator` depends only on that interface, so adding a second server kind changes one registration instead of the scheduler.
- `RoutedPositionSync` isolates provider knowledge from the rest of the app, including the library and download workers.
- `CompositePositionSync` is the natural extension point for additional peers; peers run sequentially precisely because they write the same rows.
- `SyncPeerState` owns everything that is meaningful only in relation to a partner, keeping `reading_progress` free to hold only device-local facts.

Potential circular concerns are avoided by keeping the coordinator out of the provider loop entirely: the connector calls `coordinator.invalidate(...)` and `coordinator.refreshLive(...)` from the stream thread, and the coordinator serializes both the topic capture and the refresh through a single mutex. The `turn` mutex bounds a full run, while the lighter `state` mutex bounds only bookkeeping.

**Section sources**
- [PositionSync.kt:273-386](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/PositionSync.kt#L273-L386)
- [PositionSyncCoordinator.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L1-L200)

## Performance Considerations

- **One run at a time** avoids redundant network trips and prevents two concurrent reconciliations of the same book from racing over the reader's place.
- **Join semantics** mean repeated pulls during a long sync do not spawn new runs; they share the running deferred.
- **Carry-on cap** of 25 consecutive self-requested runs bounds worst-case battery drain if accounting ever goes wrong.
- **Sequential peers** trade a small amount of background network cost for correctness, since all peers mutate the same `SyncPeerState` and `FurthestPosition` rows.
- **Bounded topic retention** — `pendingTopics` is cleared on account switch and pruned by completed-topic keys, so a long-lived connection does not accumulate unbounded work.
- **Deferred `outstanding` tracking** in the publisher avoids a second read-modify-write pass on failure state.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide

### Stuck sync states

Symptoms: `has_pending` or `has_pending_status` remains true across restarts.

Likely causes and remedies:

- **Stale `pending_seq` / `pendingStatusSeq`**: acts older than the stored sequence are rejected deliberately. Check that the peer reported a monotonically advancing sequence. See `SyncPeerState.pendingStatusSeq` guarding in [SyncPeerState.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SyncPeerState.kt#L1-L200).
- **`status_sent_op` unretried**: a transmitted status act is retried using the stored bytes. If the peer never acknowledges, the op stays pinned. The retry loop lives in `LiveSyncConnector`'s refreshing task, which pauses individual topics without aborting the session.
- **Topic-level pause**: a topic whose refresh failed is added to `paused` and retried later. A credential change or foreground boundary cancels it. Verify the topic is absent from `excluded` in `refreshLive`.

### Duplicate revisions

Symptoms: the same position arrives twice, or the same peak is offered repeatedly.

Behavior: `FurthestPosition.observe(...)` uses `seq` ordering, so a later observation always wins; `FurthestPositionDao` exposes `deleteUpTo(peer, work, floor)` and `deleteUpToForOrigin(peer, work, origin, floor)` to prune beneath a forgotten floor. `PeakDelivery` records the exact `sent_op` so a lost answer retries a byte-identical payload and can be named `duplicate` rather than redone. See [FurthestPosition.kt:1-116](file://app/src/main/kotlin/com/chmouel/liseur/data/db/FurthestPosition.kt#L1-L116).

### Libraries switching mid-read

Symptoms: the book appears stranded, or a review of the book picks up a stranger's progress.

Explanation: `SyncPeerState` keys are `(book_url, peer_id)` where `peer_id` is the account, not the server kind. Signing in as a different person strands their reading rather than adopting it. `RemoteRouter.positionSync()` returns null when no server is connected, making every call return `NotApplicable` instead of failing, and `RoutedPositionSync.takeRemotePosition` returns `Superseded` when the expected account key mismatches. See [SyncPeerState.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SyncPeerState.kt#L1-L200) and [RemoteRouter.kt:1-183](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteRouter.kt#L1-L183).

### Other useful diagnostics

- **Unresolved disagreement count**: `SyncPeerStateDao.countPending(peerId)` and `nonCleanPeerStateCountForBook` expose unsettled rows without starting a run.
- **Dirty detection**: `SyncPeerState.isDirty(localRevision)` and `owesStatus(statusRevision)` tell callers whether there is anything to send.
- **Progression epsilon**: comparisons against the remote position use `EPSILON`; a `SyncFingerprint` match additionally compares peer, account, status, timestamp, and locator JSON, so a changed account rejects an otherwise identical preview. See [PositionSync.kt:223-236](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/PositionSync.kt#L223-L236).

**Section sources**
- [SyncPeerState.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SyncPeerState.kt#L1-L200)
- [FurthestPosition.kt:1-116](file://app/src/main/kotlin/com/chmouel/liseur/data/db/FurthestPosition.kt#L1-L116)
- [PositionSync.kt:223-386](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/PositionSync.kt#L223-L386)
- [RemoteRouter.kt:1-183](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteRouter.kt#L1-L183)

## Conclusion

The synchronization layer rests on three design choices that make the rest of the feature predictable:

1. **One decision for status.** `readingStatusFor(...)` is the single authority, combining an explicit `FinishedOverride` with progression-derived `FOR_PROGRESSION` logic and `NarrativeCoverage`. Hand-written marks survive re-evaluation of the percentage.
2. **One baseline, not pairwise comparison.** `ReadingBaseline` plus `SyncPeerState` track the last agreed state per partner, so the direction of movement — who actually advanced — is observable rather than assumed from two unrelated numbers.
3. **One chain, many providers.** `PositionSync` → `RoutedPositionSync` → `CompositePositionSync` → provider implementations, with `PositionSyncCoordinator` enforcing ordering across all of them and `LiveSyncConnector` feeding it from a single foreground connection.

When something breaks, trace the path in reverse: status disagreement starts at `SyncPeerState.has_pending_status`, duplication at `FurthestPosition.seq` and `PeakDelivery.sent_op`, and silent non-sync at `RoutedPositionSync` returning `NotApplicable` for browse-book routes. The ADR documenting Liseur's standing against Kindle Whispersync remains the authoritative behavioral reference across provider kinds.

[No sources needed since this section summarizes without analyzing specific files]