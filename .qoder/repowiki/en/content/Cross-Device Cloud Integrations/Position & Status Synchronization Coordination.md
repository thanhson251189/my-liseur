# Position & Status Synchronization Coordination

<cite>
**Referenced Files in This Document**
- [PositionSyncCoordinator.kt](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt)
- [LiveSyncConnector.kt](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt)
- [PositionSyncWorker.kt](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncWorker.kt)
- [RemoteRouter.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteRouter.kt)
- [LocalNetworkGuardedSync.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/LocalNetworkGuardedSync.kt)
- [ReadingStateMerge.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt)
- [FurthestPosition.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/FurthestPosition.kt)
- [SessionRefusal.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SessionRefusal.kt)
- [UploadRefusal.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/UploadRefusal.kt)
- [LiseurDatabase.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt)
- [LibrarySyncSwitchCoordinator.kt](file://app/src/main/kotlin/com/chmouel/liseur/sync/LibrarySyncSwitchCoordinator.kt)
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

This document explains how Liseur turns raw progression records into authoritative cloud positions. The central coordinator is `PositionSyncCoordinator`. It guarantees exactly one reconciliation per logical request, merges live change streams into the same turn, delegates to whichever sync provider the current server supports, and applies the reading-state convergence contract before any remote state replaces local state.

`LiveSyncConnector` observes foreground connectivity, starts background connections after a grace period, refuses permanent stream failures immediately, and asks the coordinator only for changes whose account matches the connection that produced them. `RoutedPositionSync` and the router decide which provider participates; `CompositePositionSync` (tested under `data.remote`) merges several partners so one successful answer can still satisfy a request while a partner's absence or refusal is reported separately. `LibrarySyncSwitchCoordinator` serializes automatic backend switches because different backends use different databases.

The domain layer owns all position comparisons. Providers never guess who moved: they produce a baseline and hand it to `reconcileReadingState`, which returns `Pull`, `Push`, `AdoptStatus`, or `InSync`. Persistence types record historical peaks, refused sessions, upload refusals, peer states, and transmission records; each has a narrow reason for being persisted and an explicit lifecycle path.

## Project Structure

The coordination surface lives above three layers:

| Layer | Responsibility | Primary source files |
|---|---|---|
| Entry point | Serialize requests, join concurrent work, cap chained background runs | [PositionSyncCoordinator.kt](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt), [PositionSyncWorker.kt](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncWorker.kt) |
| Connectivity | Observe foreground/background, open one stream per account generation, schedule refreshes when topics arrive | [LiveSyncConnector.kt](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt) |
| Provider dispatch | Select current provider, block browse-only books, wrap peers that are unreachable through the phone's network stack | [RemoteRouter.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteRouter.kt), [LocalNetworkGuardedSync.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/LocalNetworkGuardedSync.kt) |
| Convergence rules | Decide whether local or remote wins; compare against last agreed baseline | [ReadingStateMerge.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt) |
| Persistence | Remember peaks, refused uploads, refused sessions, and peer state | [FurthestPosition.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/FurthestPosition.kt), [SessionRefusal.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SessionRefusal.kt), [UploadRefusal.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/UploadRefusal.kt), [LiseurDatabase.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt) |

```mermaid
flowchart TD
    Reader["Reader or foreground worker"] --> Coordinator["PositionSyncCoordinator.request"]
    Background["WorkManager periodic run"] --> Coordinator
    LiveStream["Live event stream"] --> Connector["LiveSyncConnector"]
    Connector --> Coordinator
    Coordinator --> Router["RoutedPositionSync / RemoteRouter"]
    Router --> Provider["Active PositionSync provider"]
    Provider --> Domain["ReadingStateMerge.reconcileReadingState"]
    Domain --> Persistence["FurthestPosition, SyncPeerState, SessionRefusal, SessionTransmission, UploadRefusal"]
```

**Diagram sources**
- [PositionSyncCoordinator.kt:200-300](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L200-L300)
- [LiveSyncConnector.kt:40-90](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt#L40-L90)
- [RemoteRouter.kt:100-180](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteRouter.kt#L100-L180)
- [ReadingStateMerge.kt:200-300](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L200-L300)

**Section sources**
- [PositionSyncCoordinator.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L1-L200)
- [PositionSyncWorker.kt:1-170](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncWorker.kt#L1-L170)
- [RemoteRouter.kt:1-183](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteRouter.kt#L1-L183)
- [ReadingStateMerge.kt:1-406](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L1-L406)

## Core Components

### PositionSyncCoordinator

`PositionSyncCoordinator` is the single entry point for:

- Manual reader-triggered sync.
- Foreground book opens and closes.
- Periodic WorkManager run.
- Follow-up bootstrap after a connection discovers more named books.
- Live refresh produced by `LiveSyncConnector`.

It exposes two important request shapes through `SyncScope`:

| Scope | Behavior | Typical caller |
|---|---|---|
| `Full` | Reconciles everything in the catalog snapshot. Never joins a pending `Book` request. | Bootstrap, periodic background run, full pull-to-refresh |
| `Manual` | One deliberate operation where the user initiated it | Settings or explicit manual retry |
| `Book` | Reconciles a specific `bookUrl`. Two book scopes with matching URL share their run unless force lookup is requested twice | Closing a book, opening it again with a fresh look |

A request is **never turned away** simply because work is already running. Old behavior returned a false success; new behavior either joins an eligible running run or queues its own. A newer request cannot be satisfied by an older run, because the older run did not know why the newer request was made.

The coordinator also tracks pending live topics through `(LiveIdentity, LiveTopic)` pairs with per-topic generations. A completed refresh pays only the topics captured for its identity and generation. An account change invalidates pending topics, and a topic-only invalidation schedules another refresh without opening a second database round trip.

Carrying on is capped at 25 consecutive chain calls. The cap exists as a backstop: if counting logic becomes wrong, a device would otherwise poll every fifteen seconds. A normal app start, account change, or refresh resets the counter, because it represents a fresh user intent rather than a runaway loop.

Key operations outside the normal flow:

| Method | Purpose | Turn semantics |
|---|---|---|
| `refreshUnresolved()` | Re-count unresolved disagreements without starting a run | Delegates directly to `sync` |
| `identity()` | Read the stored login identity | Delegates directly to `sync` |
| `preview(...)` | Ask what a peer knows about one book | Holds the turn for the question |
| `takeFurthest(...)`, `forgetFurthest(...)` | Record or discard a historic destination | Holds the turn |
| `resolve(...)` | Apply the user's choice between two positions | Holds the turn for the final decision |
| `preservedConflict(...)` | Read the saved disagreement without asking the server | Holds the turn unless explicitly abandoned |
| `canSync(...)` | Whether this library can participate | Delegates |

**Section sources**
- [PositionSyncCoordinator.kt:1-199](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L1-L199)
- [PositionSyncCoordinator.kt:200-440](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L200-L440)

### LiveSyncConnector

`LiveSyncConnector` converts Android process lifecycle and account changes into live sync pressure. Its public API is intentionally small:

| State transition | Caller effect |
|---|---|
| Process goes to foreground | `foreground()` raises `active` and cancels the delayed background timer |
| Process returns to background | `background()` schedules a delayed drop of `active`; cancellation on next foreground call leaves no trailing thread |
| Account or reconnect signal changes | `combine(active, accounts, reconnectOn)` selects `LiveIdentity` from the connected `RemoteServer` plus the reconnection generation |
| Connection succeeds | Opens one `events` subscription and one topic-refresh worker inside `connected(...)` |
| Stream refuses permanently | Reports `Unauthorised`, `Forbidden`, or `InsecureTransport` and stops the scope |
| Network failure occurs | Retries with backoff; 401 terminates the scope |
| Event arrives | Invalidates the received topics and wakes the refresh worker |

Two independent coroutines run for each connection:

1. **Refreshing** — loops over owed topics until there are none left. Each refresh writes `owedBooks` directly back into the queue via `requestBook`, outside the coordinator's sync turn so one failed refresh does not stall the whole pipeline. Refused topics enter a paused set but remain available for future topic updates.
2. **Streaming** — collects events and translates stream-level `IOException`, generic exceptions, and `LiveStreamFailure` into backoff. A non-retryable terminal refusal completes the stopping deferred and tears down both workers.

The freshness window is controlled by `graceMillis`; transient refresh failures double their wait through `LiveRetry`; persistent failures wait the fixed interval instead of polling continuously.

**Section sources**
- [LiveSyncConnector.kt:1-162](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt#L1-L162)

### RoutedPositionSync and Routing Rules

`RoutedPositionSync` is the bridge between the sync layer and the concrete provider selected for the currently connected `RemoteServer`. The routing table lives in `RemoteRouter`, which is constructed once with maps keyed by `ServerKind`.

Routing decisions are:

| Condition | Result |
|---|---|
| External flavor library sync is active | All position methods return `NotApplicable`; browse and file routes stay untouched |
| Connected kind has no `PositionSync` implementation | Every method returns `NotApplicable` |
| Book is browse-only and the active kind forbids browse upload | Returns `NotSynced` or `Done` depending on the operation |
| Active provider implements the method | Dispatch to that provider |

`RoutedPositionSync` does not know whether synchronization happens through Google Drive, calibre-web, Kobo-style servers, or a flavor-provided peer. That abstraction is why `PositionSyncCoordinator` remains unchanged when providers are added.

A newly registered library appears in the router's `positions` map at construction time. No app restart is required; only the currently connected server must be selected for its route to become active. Automatic server publishing uses `LibrarySyncSwitchCoordinator` to serialize the database transitions that make that route usable.

**Section sources**
- [RemoteRouter.kt:1-183](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteRouter.kt#L1-L183)
- [LibrarySyncSwitchCoordinator.kt:1-18](file://app/src/main/kotlin/com/chmouel/liseur/sync/LibrarySyncSwitchCoordinator.kt#L1-L18)

### CompositePositionSync

`CompositePositionSync` wraps several `PeerPositionSync` instances and presents them as one. Its tests cover the most important merging behaviors:

| Scenario | Expected merge outcome |
|---|---|
| Every partner is idle | Not applicable |
| One partner answers, others have nothing to do | Success from the answering partner |
| One partner fails, another succeeds | Partial with the first real failure; not hidden behind the successful partner |
| One partner answers a preview | The winner's identity flows onto `SyncPreview.peerId` |
| User resolves a disagreement | Only the partner named during the preview is asked |
| Multiple peers name unresolved books | Each partner is asked about what it left unsettled |
| Transient failure occurs beside an ongoing conflict traversal | Backoff is reported per peer; the traversal continues |
| Some peers finish and one is still working | More-work status wins over "all finished" |

Because the composite names which peer answered a preview, `PositionSyncCoordinator.resolve` can refuse to apply a choice to an unexpected partner. Without that field, a dialog shown against one peer could accidentally overwrite another peer's response.

**Section sources**
- [LocalNetworkGuardedSync.kt:1-113](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/LocalNetworkGuardedSync.kt#L1-L113)
- [PositionSyncCoordinator.kt:1-440](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L1-L440)

### LibrarySyncSwitchCoordinator

`LibrarySyncSwitchCoordinator` holds a single coroutine `Mutex` shared across the main Liseur-sync server backend and flavor-registered `LibrarySyncBackend` implementations. Its purpose is to prevent overlapping operations on two databases.

Without this lock, an automatic publish of the main server and activation of an external backend could both inspect and clear each other's state before either commits. The result would be two active backends holding inconsistent persistence.

The class provides one function:

| Function | Contract |
|---|---|
| `withSwitchLock(block)` | Executes the supplied suspend block under a single global switch lock |

Any code that activates, deactivates, switches, migrates, or discards a library-sync backend should go through this function. Code paths that only read from a stable backend may call it too, but readers around unrelated data access will unnecessarily serialize.

**Section sources**
- [LibrarySyncSwitchCoordinator.kt:1-18](file://app/src/main/kotlin/com/chmouel/liseur/sync/LibrarySyncSwitchCoordinator.kt#L1-L18)

## Architecture Overview

```mermaid
sequenceDiagram
    participant Worker as "PositionSyncWorker"
    participant Coordinator as "PositionSyncCoordinator"
    participant Router as "RoutedPositionSync"
    participant Provider as "Provider PositionSync"
    participant Merge as "ReadingStateMerge"
    participant DB as "Persistence"

    Worker->>Coordinator: request(scope, carryingOn)
    Coordinator->>Coordinator: take mutex and select running or queued run
    Coordinator->>Provider: syncAll or syncBook
    Provider->>DB: fetch furthest position and session data
    Provider->>Merge: reconcile(local, remote, baseline, flags)
    Merge-->>Provider: Pull, Push, AdoptStatus, or InSync
    Provider-->>Coordinator: SyncOutcome
    Coordinator->>DB: write chosen side and update baseline
    Coordinator-->>Worker: SyncOutcome
    alt continuation expected
        Coordinator->>Coordinator: increment carry-on counter
        Coordinator->>Worker: carryOn() callback
    end
```

**Diagram sources**
- [PositionSyncWorker.kt:20-70](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncWorker.kt#L20-L70)
- [PositionSyncCoordinator.kt:220-330](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L220-L330)
- [RemoteRouter.kt:100-180](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteRouter.kt#L100-L180)
- [ReadingStateMerge.kt:200-310](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L200-L310)

## Detailed Component Analysis

### Progression recording through the coordinator

A caller records progress locally first. The application then decides whether to enqueue a single-book push or a full library reconciliation. The difference matters: closing a book sends less work, while opening a book on another device may require naming it on the server and comparing every book.

`PositionSyncWorker` chooses `SyncScope.Book` when the input contains a `book_url`; otherwise it asks for `Full`. Its `completedResult` maps `continuation` into a successful WorkManager result even though the real follow-up was enqueued elsewhere. Only unretryable outcomes become permanent failures.

```mermaid
flowchart TD
    Start(["Progression recorded"]) --> HasBook{"Single book known?"}
    HasBook -->|Yes| Single["Enqueue PushBook<br/>SyncScope.Book"]
    HasBook -->|No| Full["Enqueue periodic or bootstrap<br/>SyncScope.Full"]
    Single --> Work["PositionSyncWorker.doWork"]
    Full --> Work
    Work --> Coordinator["coordinator.request(scope)"]
    Coordinator --> Lock{"Turn free?"}
    Lock -->|No| Queue["Join eligible run or add queue entry"]
    Lock -->|Yes| Run["Start Running task"]
    Queue --> Await["await result deferred"]
    Run --> Outcome["Collect SyncOutcome"]
    Await --> Outcome
    Outcome --> Continue{"continuation?"}
    Continue -->|Yes| Bootstrap["Append bootstrap request"]
    Continue -->|No| Done(["End"])
```

**Diagram sources**
- [PositionSyncWorker.kt:20-170](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncWorker.kt#L20-L170)
- [PositionSyncCoordinator.kt:200-330](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L200-L330)

**Section sources**
- [PositionSyncWorker.kt:1-170](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncWorker.kt#L1-L170)
- [PositionSyncCoordinator.kt:1-250](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L1-L250)

### Convergence contract

`ReadingStateMerge` is the authority on what the user has actually done. The four documented concepts map as follows:

| Concept | Type | Decision meaning |
|---|---|---|
| `ReadingStatusChoice` | Enum with wire name | What a sync act intends to impose on the wire |
| `FinishedOverride` | Stored enum | Hand-written intent such as marked read or marked unread |
| `NarrativeCoverage` | Enum | Whether a position covers the full narrative, part of it, or unknown |
| `ReadingBaseline` | Data pair | Last agreed `progression` and `status` |

`finishedAt = null` cannot distinguish "no one finished the book" from "someone manually marked it unread." `FinishedOverride` stores the intent directly so the UI always reflects the deliberate choice, not the mechanical consequence of landing on the last page.

`readingStatusFor` applies the override first, then falls back to `forProgression`, which treats a zero or missing progression as `READY_TO_READ`, partial coverage as `READING`, coverage at or above `FINISHED_PROGRESSION` as `FINISHED`, and anything below that as `READING`.

`reconcileReadingState` handles the following order:

1. Both sides absent → `InSync`.
2. Only remote present → `Pull`.
3. Only local present → `Push` if dirty, otherwise `InSync`.
4. Close positional agreement → `InSync`.
5. Pending unread reset → `Push` the local state so it reaches the server before an old place returns.
6. Remote status with no progression → adopt the status, or push the local position if it is dirty.
7. Percentage-only partner → use baseline history to tell which side moved, fall back to the furthest position.
8. Exact anchor comparison → compare movement against the baseline using epsilon thresholds.

A local revision protects against clock reversal and against applying an answer to the wrong row. A remote timestamp stamps its own value and therefore cannot be used to determine who moved.

```mermaid
flowchart TD
    Entry(["reconcileReadingState"]) --> BothNull{"Both null?"}
    BothNull -->|Yes| InSync["Return InSync"]
    BothNull -->|No| OnlyRemote{"Only remote?"}
    OnlyRemote -->|Yes| Pull["Return Pull"]
    OnlyRemote -->|No| OnlyLocal{"Only local?"}
    OnlyLocal -->|Yes| Dirty{"localDirty?"}
    Dirty -->|Yes| Push["Return Push"]
    Dirty -->|No| InSync
    OnlyLocal -->|No| SameSpot{"sameSpot?"}
    SameSpot -->|Yes| InSync
    SameSpot -->|No| UnreadReset{"unreadResetUndelivered or localUnreadOverride?"}
    UnreadReset -->|Yes| Push
    UnreadReset -->|No| RemoteEmpty{"remote.progression == null?"}
    RemoteEmpty -->|Yes| Status["AdoptStatus or Push if dirty"]
    RemoteEmpty -->|No| Exact{"exactPositionAgreement == false?"}
    Exact -->|Yes| Percentage["Use baseline and furthestPosition"]
    Exact -->|No| Baseline["Compare movedFrom(baseline) for local and remote"]
    Baseline --> Moved{"Which side moved?"}
    Moved -->|Remote only| Pull
    Moved -->|Local only| Push
    Moved -->|Both| Furthest["furthestPosition"]
    Moved -->|Neither| InSync
```

**Diagram sources**
- [ReadingStateMerge.kt:200-345](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L200-L345)

**Section sources**
- [ReadingStateMerge.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L1-L200)
- [ReadingStateMerge.kt:200-406](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L200-L406)

### LatestPositionSync selection model

`LatestPositionSync` participates as a concurrent-source selector for the composite strategy. A sync run may receive several partial results; one peer can have completed fetching while another is still discovering books, and one peer may answer faster than the one holding the strongest evidence.

Its responsibilities are:

| Concern | Selection rule |
|---|---|
| Pending collection | Keep all in-flight entries together with their completion deferreds |
| Drain policy | Discard stale entries whose result deferred is no longer awaited or whose entry has been replaced |
| Winner selection | Prefer the most recent meaningful response, including "still more work" over "finished without an answer" |
| Failure handling | Do not mask a retryable failure behind a peer reporting outstanding debt |
| Cancel semantics | Let cancellations propagate to pending deferreds without leaking the draining job |

Tests confirm that a peer reporting more to fetch wins over one that reports completion without useful content, that transient failures do not stop continued fetching, that nobody having anything to do is classified as not applicable rather than success, and that the first peer contributing an identity supplies it for later resolution actions.

The practical implication for troubleshooting is important: observing one peer finish does not mean the run is complete. The collector must still wait for the latest meaningful entry before concluding the run.

**Section sources**
- [PositionSyncCoordinator.kt:1-199](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L1-L199)
- [LocalNetworkGuardedSync.kt:1-113](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/LocalNetworkGuardedSync.kt#L1-L113)

### Resolution and preserved conflicts

Position disagreements are not resolved implicitly. When both sides differ beyond tolerance, the coordinator preserves a preview and shows the reader two anchors.

Resolution options:

| Operation | Effect |
|---|---|
| `takeRemotePosition(...)` | Apply the server position if the row's revision matches `atRevision` |
| `keepLocalPosition(...)` | Suppress a remote overwrite and keep the local record |
| `takeFurthest(...)` | Store a historic peak destination and mark it delivered up to the provided sequence |
| `forgetFurthest(...)` | Remove observations at or below the floor; never swallow later sequences |

`preserveConflict(...)` reads the persisted disagreement without calling the server. If no ordinary run waits, the caller can pass `abandonedRun = true` to avoid blocking on long socket timeouts. The saved answer is safe to report again on the next book open because it is compared to the disk copy under the same lock held by normal resolution.

The preview fingerprint contains the peer id, account key, remote progression, remote status, remote timestamp, and locator JSON. Comparing this fingerprint when acting on a choice prevents a stale dialog from changing state against a newer partner or account.

**Section sources**
- [PositionSyncCoordinator.kt:300-440](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L300-L440)
- [PositionSync.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/PositionSync.kt#L1-L200)

### Persistence types and transitions

| Type | Where it persists | When it transitions | Cleanup path |
|---|---|---|---|
| `FurthestPosition` | `furthest_position` table | Inserted when an observation exceeds the current peak, or when a peak delivery acknowledges an earlier record | `deleteUpTo`, `deleteUpToForOrigin`, `deleteObservations`, `deleteDeliveries`, `forgetPeer`, `rekeyPeer` |
| `PeakDelivery` | `peak_delivery` table | Created when a historically authored peak is sent; updated when the server acknowledges the exact op | Deleted alongside `FurthestPosition` rows for a peer; deleted per book on forget |
| `SessionRefusal` | `session_refusal` table | Upserted when the server refuses a specific sitting session; includes local `sessionId`, wire id, machine-readable code, and timestamp | `clearPeer` when the account leaves; `rekeyPeer` for spelling changes |
| `SessionTransmission` | `session_transmission` table | Written around the send attempt and updated when acknowledgement arrives | Cleaned when the peer is removed; managed together with the refusal table |
| `UploadRefusal` | `upload_refusal` table | Upserted on server refusal, oversized book, unreadable file, or unlinked byte match | `markSeen` when shown; cleared by book, account, or account-then-unlink; `rekeyAccount` for renaming |

Key behavioral notes:

- `FurthestPosition.origin` distinguishes retained retention slots from transient changes, so a forgotten floor removes only the intended slice.
- `SessionRefusal` is keyed by the local `sessionId`, not the wire id, so anti-joins suppress only the rejected item instead of declaring the whole batch delivered.
- `UploadRefusal.kind` includes `server_refused`, `too_large`, `file_unreadable`, and `unlinked`. The last one does not suppress resending identical bytes because no link was ever created.
- `UploadRefusal.seenAt` allows the same refusal to appear once; `seen_at` is written atomically with the exact refusal instance.
- Refreshed file hashes invalidate a refusal automatically, so replacing a corrupted copy offers it again without manual cleanup.
- `SyncPeerState` is listed in `LiseurDatabase` and is the natural companion for cursor, HLC, and import-reset state across sync peers.

**Section sources**
- [FurthestPosition.kt:1-116](file://app/src/main/kotlin/com/chmouel/liseur/data/db/FurthestPosition.kt#L1-L116)
- [SessionRefusal.kt:1-67](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SessionRefusal.kt#L1-L67)
- [UploadRefusal.kt:1-220](file://app/src/main/kotlin/com/chmouel/liseur/data/db/UploadRefusal.kt#L1-L220)
- [LiseurDatabase.kt:1-110](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LisezDatabase.kt#L1-L110)

## Dependency Analysis

```mermaid
graph TB
    Coordinator["PositionSyncCoordinator"] --> Router["RoutedPositionSync"]
    Coordinator --> Worker["PositionSyncWorker"]
    Connector["LiveSyncConnector"] --> Coordinator
    Router --> ServerDao["RemoteServerDao"]
    Router --> Positions["Map&lt;ServerKind, PositionSync&gt;"]
    Router --> LiveChanges["LiveChanges"]
    Positions --> LocalGuarded["LocalNetworkGuardedSync"]
    LocalGuarded --> Peer["PeerPositionSync"]
    Coordinator --> Merge["ReadingStateMerge"]
    Coordinator --> Persistence["Room DAOs"]
```

**Diagram sources**
- [PositionSyncCoordinator.kt:1-199](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L1-L199)
- [LiveSyncConnector.kt:1-162](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt#L1-L162)
- [RemoteRouter.kt:1-183](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteRouter.kt#L1-L183)
- [LocalNetworkGuardedSync.kt:1-113](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/LocalNetworkGuardedSync.kt#L1-L113)

The dependency direction is deliberately narrow:

- The coordinator depends only on `PositionSync`, not on server kinds.
- Routing keeps server knowledge in one place.
- Network guard depends only on `PeerPositionSync` and `LocalNetworkAccess`.
- Merging depends only on domain types and epsilon constants.
- Persistence tables depend on their owning entities through foreign keys, but the DAO layer exposes bounded operations.

**Section sources**
- [RemoteRouter.kt:1-183](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteRouter.kt#L1-L183)
- [LocalNetworkGuardedSync.kt:1-113](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/LocalNetworkGuardedSync.kt#L1-L113)

## Performance Considerations

| Area | Design choice | Cost trade-off |
|---|---|---|
| Sync serialization | One `turn` mutex plus per-request state | Prevents duplicate network round trips and conflicting position writes; blocks only for the duration of one run |
| Request joining | Matching `SyncScope` shares `CompletableDeferred` | Saves repeated catalog walks, but book-force-lock variants remain separate |
| Carry-on cap | 25 chained requests | Protects battery and mobile data while preserving fast library bootstrap |
| WorkManager chaining | Append instead of replace for bootstrap | Avoids dropping intermediate passes when several are scheduled together |
| Expedited foreground push | API 31+ expedited path with non-expedited fallback | Closes-book positioning reacts quickly without a persistent notification |
| Live refresh batching | `Channel.CONFLATED` wake plus pending-topic set | Many quick events still ask the server once per refresh cycle |
| Topic backoff | Exponential `LiveRetry` for transient failure, fixed delay for exhausted retry | Reduces server churn while keeping the reader responsive |
| Browse-only filtering | Check before contacting a provider | Avoids sending a failure for books that were never intended to be synced |
| LAN blocking | `LocalNetworkAccess.blocked(address)` before dialing | Removes a long TCP timeout from every scheduled run |

`EPSILON = 0.005` absorbs percentage rounding; `LOCAL_MOVE_EPSILON = 0.000000001` protects exact-local moves from floating-point noise. These values belong in the domain module precisely because they must not drift between reading, library, and sync code paths.

[No sources needed since this section aggregates already-sourced performance choices]

## Troubleshooting Guide

### Stalled sync

Check these conditions in order:

1. **Is the turn still held?** If a background socket times out and the coordinator's runner still owns `turn`, no preview or preserved conflict query can proceed unless the caller passes `abandonedRun = true`.
2. **Has `carriedOn` reached 25?** A broken accounting path can saturate the cap. A normal user refresh, account change, or app start clears it.
3. **Is WorkManager repeating with exponential backoff?** `completedResult` retries only when `worthRetrying` is true. An unretryable refusal is a permanent failure.
4. **Is a bootstrap request stuck?** The bootstrap has its own unique name and appended schedule, so it should not compete with the book's unique `position-sync:<book_url>` work.
5. **Does `hasLiveWork(identity, excluding)` return true indefinitely?** Confirm that `invalidate` receives the topic identity and that `refreshLive` compares `liveIdentity`, `liveAccountGeneration`, and `liveGeneration` before removing completed topics.

**Section sources**
- [PositionSyncCoordinator.kt:200-440](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L200-L440)
- [LiveSyncConnector.kt:60-162](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt#L60-L162)
- [PositionSyncWorker.kt:20-170](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncWorker.kt#L20-L170)

### Duplicate uploads

Symptoms include the same book appearing repeatedly as "only on this device," or refusals reappearing after a restart.

Verify:

- The uploaded book's `contentSha256` still matches the file hash now. A mismatch causes `UploadRefusal` to expire and the book to be offered again.
- The refusal's `kind` is not `file_unreadable`; that case never suppressed the offer in the first place.
- `seen_at` was written with `refusedAt` and `kind` in the same statement, so showing one refusal does not mark another instance seen.
- `UploadRefusalDao.observeFor` includes the live book fingerprint; a cold query that builds the prompt without the joined digest can rebuild duplicates.
- `UNLINKED` refusals survive account leave because they are excluded from the account-clear query. Re-linking should preserve it unless the byte digest changes.

**Section sources**
- [UploadRefusal.kt:1-220](file://app/src/main/kotlin/com/chmouel/liseur/data/db/UploadRefusal.kt#L1-L220)

### Refusal records accumulating

`SessionRefusal` and `UploadRefusal` grow only when a real server verdict arrives. Accumulation usually indicates one of these:

| Symptom | Likely cause | Corrective action |
|---|---|---|
| Many `SessionRefusal` rows for one peer | Malformed sitting sessions or a peer enforcing an unfamiliar quota | Review `SessionRefusalDao.forPeer(peer)`; leave it until the underlying session payload is repaired |
| Refusals remain after switching accounts | Account-key mismatch, or `UNLINKED` exclusions | Clear the account through `clearAccount` or `clearAccountExceptUnlinked`; rekey only when renaming, not across users |
| `UploadRefusal.reason` is null | Sanitization trimmed prose, or no bytes were available | Use `kind` and `refusedAt`; treat null reason as a display hint rather than a hard error |
| Refused count never drops | File changed but reference was not refreshed | Ensure `observeUnseen` and upload-prompt queries read `seemAt == null` consistently |
| `countForPeer(peer)` grows after logout | Refusal not cleared during sign-out flow | Verify the account-change path calls the appropriate DAO clearing function |

`SessionRefusal` also retains the wire session id for diagnostics, even though the local id is the primary index key.

**Section sources**
- [SessionRefusal.kt:1-67](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SessionRefusal.kt#L1-L67)
- [UploadRefusal.kt:1-220](file://app/src/main/kotlin/com/chmouel/liseur/data/db/UploadRefusal.kt#L1-L220)
- [FurthestPosition.kt:1-116](file://app/src/main/kotlin/com/chmouel/liseur/data/db/FurthestPosition.kt#L1-L116)

### Resetting a stuck peer

A stuck peer usually means one of:

- A preserved disagreement with a version mismatch.
- A denied preview after the user switched accounts.
- An old `SyncIdentity.login` still attached to persisted `FurthestPosition` or `SyncPeerState` rows.
- A blocked local-network address still producing `LocalNetworkBlocked` outcomes.
- A `LiveSyncConnector` still holding the old connection identity.

Recommended steps:

1. Call `preservedConflict(bookUrl, abandonedRun = true)` to check the disk state without blocking on a slow network run.
2. If the preview fingerprint changes, call `resolve(bookUrl, takeRemote, atRevision, expecting, peerId)` and expect `Superseded` when it does not match.
3. Delete outdated furthest observations with `FurthestPositionDao.deleteUpTo` or `deleteWork` for the affected peer and work.
4. Clear refused deliveries when reauthenticating a peer: `forgetPeer(peer)` and `SessionRefusalDao.clearPeer(peer)`.
5. For upload-related refusals, use `forgetBook(bookUrl)` or `clearAccount(accountKey)`.
6. If the connector is holding an obsolete stream, trigger a new account through `coordinator.liveAccount(newIdentity)`, which increments `liveAccountGeneration` and clears pending topics.
7. After resetting peer state, allow the next `Foreground` or `Background` transition to reopen the correct stream. The distinct-by key includes the reconnection generation, so a changed network reachability triggers a new connection without confusing it for a different account.

**Section sources**
- [PositionSyncCoordinator.kt:300-440](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L300-L440)
- [LiveSyncConnector.kt:40-162](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt#L40-L162)
- [FurthestPosition.kt:1-116](file://app/src/main/kotlin/com/chmouel/liseur/data/db/FurthestPosition.kt#L1-L116)
- [SessionRefusal.kt:1-67](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SessionRefusal.kt#L1-L67)

## Conclusion

`PositionSyncCoordinator` is responsible for ordering, identity scoping, carry-on budgeting, and completing queued requests — not for choosing winners. That separation is what makes `ReadingStateMerge` reliable: the same comparison function is used by the reader, the library, and every provider. `RoutedPositionSync` and `RemoteRouter` hide server-kind details from that merger. `LiveSyncConnector` ensures connectivity changes only influence the sync account and topics that belong to the connection that observed them.

The persistence design reinforces correctness. Peaks, peak acknowledgements, session refusals, upload refusals, and transmission records exist to survive restarts and to prevent the system from silently reprocessing or silently dropping the same data. Their lifecycles are bounded by explicit DAO methods rather than garbage collection, which makes stalled-peer recovery predictable.

When investigating sync problems, begin with the turn and carry-on state, then the router's active provider, then the merged `SyncDecision`, and finally the relevant refusal or furthest-position record. This order avoids chasing transient failures when the real cause is an expired review fingerprint or a locked conversion boundary.