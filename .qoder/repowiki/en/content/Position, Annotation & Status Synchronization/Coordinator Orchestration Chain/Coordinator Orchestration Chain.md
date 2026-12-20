# Coordinator Orchestration Chain

<cite>
**Referenced Files in This Document**
- [PositionSyncCoordinator.kt](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt)
- [LiveSyncConnector.kt](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt)
- [PositionSync.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/PositionSync.kt)
- [LiveChanges.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/LiveChanges.kt)
- [LiseurSyncPositionSync.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncPositionSync.kt)
- [PeerPositionSync.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/PeerPositionSync.kt)
- [PositionSyncCoordinatorTest.kt](file://app/src/test/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinatorTest.kt)
- [LiveSyncConnectorTest.kt](file://app/src/test/kotlin/com/chmouel/liseur/sync/LiveSyncConnectorTest.kt)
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
This document traces the execution path for a recorded reading progression through the coordinator orchestration chain. A user gesture or background event asks the `PositionSyncCoordinator` to reconcile positions, which then delegates down through `LiveSyncConnector`, `LatestPositionSync` (implemented by `LiseurSyncPositionSync`), `CompositePositionSync`, and finally per-provider `RemoteAccountRepository` calls over the wire protocol. The focus is on how the coordinator serializes runs, decides whether a request can join an already-running run, tracks live identity/topic work, counts carry-on follow-ups, and how failures and continuation signals propagate back to the caller.

## Project Structure
The orchestration lives across three packages:
- Scheduling and lifecycle: `com.chmouel.liseur.sync` (`PositionSyncCoordinator`, `LiveSyncConnector`)
- Protocol abstraction: `com.chmouel.liseur.data.remote` (`PositionSync`, `SyncOutcome`, `SyncPreview`, `ResolveOutcome`, `LiveIdentity`, `LiveRefresh`, `LiveTopic`, `LiveChanges`)
- Provider implementations and composition: `com.chmouel.liseur.data.liseursync` and `com.chmouel.liseur.data.remote` (`LiseurSyncPositionSync`, `CompositePositionSync`, `PeerPositionSync`)

```mermaid
graph TB
    UI["UI / Reader / Settings"] --> PSC["PositionSyncCoordinator.request"]
    PSC --> LSC["LiveSyncConnector"]
    LSC --> PSC_Live["coordinator.refreshLive(...)"]
    LSC --> PSC_Inv["coordinator.invalidate(...)"]
    PSC --> PS["PositionSync<br/>syncAll / syncBook"]
    PS --> CPS["CompositePositionSync"]
    CPS --> LPSS["LiseurSyncPositionSync"]
    CPS --> RPS["PeerPositionSync"]
    LPSS --> WIRE["liseur-sync HTTP / JSON"]
    RPS --> PEERWIRE["peer wire protocol"]
```

**Diagram sources**
- [PositionSyncCoordinator.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L1-L200)
- [LiveSyncConnector.kt:1-162](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt#L1-L162)
- [PositionSync.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/PositionSync.kt#L1-L200)
- [LiseurSyncPositionSync.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncPositionSync.kt#L1-L200)
- [PeerPositionSync.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/PeerPositionSync.kt)

**Section sources**
- [PositionSyncCoordinator.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L1-L200)
- [LiveSyncConnector.kt:1-162](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt#L1-L162)
- [PositionSync.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/PositionSync.kt#L1-L200)

## Core Components
- `PositionSyncCoordinator`: owns scheduling, turn serialization, request joining, state guarding, live-account/topic bookkeeping, and carry-on counting.
- `LiveSyncConnector`: opens one foreground connection per server, translates stream events into invalidation requests, drives periodic refreshes, and reports auth failures upstream.
- `PositionSync` interface: declares the contract used by providers — `syncAll`, `syncBook`, `previewBook`, `takeFurthestPosition`, `forgetFurthestPosition`, `identity`, `refreshUnresolved`, plus the outcome and preview types.
- `LisezSyncPositionSync`: the lirez-sync implementation of `PositionSync`. It manages catalog name resolution, cursor tracking, reconciliation, and the append-only log exchange.
- `CompositePositionSync` / `PeerPositionSync`: compose multiple providers and peer channels behind the single `PositionSync` interface so the coordinator remains implementation-agnostic.

**Section sources**
- [PositionSyncCoordinator.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L1-L200)
- [PositionSync.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/PositionSync.kt#L1-L200)
- [LiseurSyncPositionSync.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncPositionSync.kt#L1-L200)
- [PeerPositionSync.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/PeerPositionSync.kt)

## Architecture Overview
The coordinator is deliberately separated from provider details. A caller does not know whether a provider is lirez-sync, calibre-web, komga, drive-backed, or peer-connected; it only asks `request(scope, requestedAt, snapshot, carryingOn)`.

```mermaid
classDiagram
    class PositionSyncCoordinator {
        -turn: Mutex
        -state: Mutex
        -inFlight: Running?
        -queued: Map~SyncScope, Queued~
        -liveIdentity: LiveIdentity?
        -liveAccountGeneration: Long
        -liveGeneration: Long
        -pendingTopics: Map~LiveTopic, Long~
        -carriedOn: Int
        +refreshUnresolved(): void
        +identity(): SyncIdentity?
        +liveAccount(identity): void
        +invalidate(identity, topics): void
        +hasLiveWork(identity, excluding): boolean
        +refreshLive(identity, excluding, refresh): LiveRefresh
        +request(scope, requestedAt, snapshot, carryingOn): SyncOutcome
    }

    class LiveSyncConnector {
        -scope: CoroutineScope
        -accounts: Flow<RemoteServer?>
        -sourceFor: suspend(RemoteServer)->LiveChanges?
        -coordinator: PositionSyncCoordinator
        -requestBook: (String)->Unit
        -graceMillis: Long
        -retryJitter: ()->Double
        +foreground(): void
        +background(): void
    }

    class PositionSync {
        <<interface>>
        +supportsVocabularySync: Boolean
        +syncAll(snapshot?): SyncOutcome
        +syncBook(bookUrl): SyncOutcome
        +syncBook(bookUrl, forceLookup): SyncOutcome
        +canSync(bookUrl): Boolean
        +previewBook(bookUrl): PreviewOutcome
        +previewBook(bookUrl, forceLookup): PreviewOutcome
        +takeFurthestPosition(...): ResolveOutcome
        +forgetFurthestPosition(...): ResolveOutcome
        +preservedConflict(...): SyncPreview?
        +refreshUnresolved(): void
        +identity(): SyncIdentity?
    }

    class LiseurSyncPositionSync {
    }

    class CompositePositionSync {
    }

    class PeerPositionSync {
    }

    PositionSyncCoordinator --> PositionSync : "delegates"
    LiveSyncConnector --> PositionSyncCoordinator : "invalidates and refreshes"
    CompositePositionSync ..|> PositionSync
    LiseurSyncPositionSync ..|> PositionSync
    PeerPositionSync ..|> PositionSync
    PositionSyncCoordinator --> LiseuSyncPositionSync
```

**Diagram sources**
- [PositionSyncCoordinator.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L1-L200)
- [LiveSyncConnector.kt:1-162](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt#L1-L162)
- [PositionSync.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/PositionSync.kt#L1-L200)
- [LiseurSyncPositionSync.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncPositionSync.kt#L1-L200)

## Detailed Component Analysis

### PositionSyncCoordinator internals
The coordinator answers every request; it never tells a caller "there is nothing to do" merely because a run exists.

- **`turn` Mutex**: ensures exactly one run executes at a time. All bookkeeping that touches `inFlight` and `queued` happens inside `turn.withLock`; the shorter-lived per-run mutations also use `state.withLock`.
- **`state` Mutex**: guards `inFlight`, `queued`, `liveIdentity`, `liveAccountGeneration`, `liveGeneration`, and `pendingTopics`. By design, `state` is never held across a blocking sync, avoiding long lock spans.
- **Request joining policy**:
  - A request may join an already-running run only if that run started *at or after* the request was made (`requestedAt`). A run that began earlier may have read the library before the prompting event occurred, so answering immediately would report success without syncing anything observable.
  - Two identical waiting requests share one run to avoid doing the same work twice.
  - `Full` never settles for a `Book` run since it asks about more than one book.
- **`SyncScope` variants**:
  - `Full`: reconcile everything eligible.
  - `Manual`: reconcile with manual semantics (no carry-on continuation).
  - `Book(url, forceLookup = true)`: reconcile one book, with an optional forced lookup to bypass skipping logic.
- **`run` method**: builds a `Queued`, optionally joins an existing run, launches `lead` under a detached job bound to the caller's context so cancellation does not silently cancel network work, and awaits the result.
- **`canSatisfy(current, scope, requestedAt)`**: encapsulates the timing policy and scope-compatibility checks described above.

**Section sources**
- [PositionSyncCoordinator.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L1-L200)
- [PositionSyncCoordinator.kt:201-440](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L201-L440)

### Request joining and wait-for-answer policy
```mermaid
flowchart TD
    Start(["request(scope, requestedAt, snapshot, carryingOn)"]) --> CheckRunning{"inFlight present?"}
    CheckRunning -->|Yes| CanSatisfy{"startedAt <= requestedAt AND<br/>scope compatible?"}
    CanSatisfy -->|Yes| JoinRun["Queue as follower,<br/>isLeader = false"]
    CanSatisfy -->|No| WaitTurn["Wait its own turn"]
    CheckRunning -->|No| AlreadyQueued{"same scope queued?"}
    AlreadyQueued -->|Yes| ReuseQ["Reuse deferred,<br/>isLeader = false"]
    AlreadyQueued -->|No| Enqueue["Enqueue new Queued,<br/>isLeader = true"]
    JoinRun --> Launch{"isLeader?"}
    ReuseQ --> Launch
    Enqueue --> Launch
    Launch -->|Yes| Lead["launch lead()"]
    Launch -->|No| Await["await result"]
    Lead --> Await
    Await --> End(["return SyncOutcome"])
```

**Diagram sources**
- [PositionSyncCoordinator.kt:201-440](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L201-L440)

**Section sources**
- [PositionSyncCoordinator.kt:201-440](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L201-L440)

### Carry-on mechanism and runaway prevention
- Each run records how many consecutive follow-up runs asked to be carried on via `carriedOn`.
- Only results whose `continuation` flag is true advance this counter; successful completion resets it.
- When `outcome.continuation` holds, `carryOn()` is invoked again, but only while `carriedOn < MAX_CARRY_ONS` (25). Once capped, the rest is deferred until app start or an explicit refresh, which resets the count.
- Explicit non-carry-on callers reset the counter immediately, so ordinary manual requests cannot keep the chain alive.
- The cap is intentionally defensive: correct accounting should stop the chain naturally, but a mistake in it would otherwise schedule a sync roughly every fifteen seconds for as long as the phone is on.

**Section sources**
- [PositionSyncCoordinator.kt:201-440](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L201-L440)

### Live account, invalidation, and generation-based topic tracking
- `liveAccount(identity)` replaces the active identity, bumps both `liveAccountGeneration` and `liveGeneration`, and clears pending topics.
- `invalidate(identity, topics)` bumps `liveGeneration` once and marks each topic as pending with the current generation — but only when the identity matches.
- `hasLiveWork(identity, excluding)` reports whether any outstanding topic differs from `excluding` for the current identity.
- `refreshLive(identity, excluding, refresh)`:
  - Under `turn`, captures the current account generation and a filtered snapshot of pending topics.
  - If there is nothing to do, returns immediately with an empty result — no network round-trip.
  - Invokes `refresh` to perform the actual work and collects completed topics.
  - Re-checks identity and generation under `state` before removing completed topics, discarding stale results.

**Section sources**
- [PositionSyncCoordinator.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L1-L200)
- [LiveChanges.kt:1-35](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/LiveChanges.kt#L1-L35)

### LiveSyncConnector: one connection, stream-to-coordinator bridge
`LiveSyncConnector` owns one connection per server:
- It derives a `LiveIdentity` from the current `RemoteServer` and calls `coordinator.liveAccount(identity)` whenever the effective server changes.
- While connected, two coroutines run concurrently:
  - `streaming` collects `source.events(server)` and, for each event set, calls `coordinator.invalidate(identity, topics)` followed by `wake.trySend(Unit)`. On failure, it computes retry delay using `LiveRetry`, reporting `Unauthorised` when code `401` is received.
  - `refreshing` loops while `coordinator.hasLiveWork(identity, excluding = paused)` holds. For each iteration it calls `coordinator.refreshLive(identity, excluding = paused)`, reporting unauthorized/forbidden/insecure transport failures and queueing owed books via `requestBook`. Topics whose failure is not worth retrying are added to `paused` so they are skipped next time.
- Graceful deactivation uses `foreground()` / `background()` with a `lifecycleGeneration` guard so that bringing the app forward or hiding it cancels any previous delayed deactivation.

```mermaid
sequenceDiagram
    participant App as "App Lifecycle"
    participant Connector as "LiveSyncConnector"
    participant Coord as "PositionSyncCoordinator"
    participant Source as "LiveChanges (events)"
    participant Provider as "Per-provider PositionSync"

    App->>Connector: connect(server)
    Connector->>Coord: liveAccount(LiveIdentity.from(server))
    Connector->>Source: events(server)
    Source-->>Connector: Set<LiveTopic>
    Connector->>Coord: invalidate(identity, topics)
    Connector->>Coord: hasLiveWork(identity, excluding=paused)
    Coord-->>Connector: true
    Connector->>Coord: refreshLive(identity, excluding=paused, refresh=source::refresh)
    Coord->>Provider: syncBook(bookUrl) for each owed book
    Provider-->>Coord: SyncOutcome (partial/incomplete)
    Coord-->>Connector: LiveRefresh(completed, owedBooks, failures)
    Connector->>Coord: hasLiveWork(...)
    alt success
        Connector->>Connector: clear retry backoff
    else failed
        Connector->>Connector: add failed topics to paused
    end
```

**Diagram sources**
- [LiveSyncConnector.kt:1-162](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt#L1-L162)
- [PositionSyncCoordinator.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L1-L200)
- [LiveChanges.kt:1-35](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/LiveChanges.kt#L1-L35)

**Section sources**
- [LiveSyncConnector.kt:1-162](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt#L1-L162)

### Execution chain: gesture to baseline write-back
A typical flow for a recorded position progressing from UI to disk writes looks like:

1. UI gesture or reader resume triggers a `PositionSyncCoordinator.request(Full | Book(...))`.
2. `request` either joins an eligible running run or becomes leader.
3. Leader takes `turn`, selects the effective scope (promoting `Book` `forceLookup` from the queued request), records `maySkipBooks` using `sync.automaticSyncMaySkipBooks()`, and invokes `onStarted()`.
4. The run calls through `PositionSync` to the concrete implementation:
   - `syncAll` (full or manual) → `CompositePositionSync` → per-provider repositories → wire protocol.
   - `syncBook(url)` → the targeted provider repository → wire protocol.
5. Outcomes flow back:
   - `Success` or `Incomplete` triggers `onSynced()` and increments/continues the carry-on chain up to `MAX_CARRY_ONS`.
   - Any other outcome resets `carriedOn`.
6. `clearInFlight` nulls the runner; all waiters resolve with the single outcome.

```mermaid
sequenceDiagram
    participant User as "User Gesture"
    participant Coord as "PositionSyncCoordinator"
    participant PS as "PositionSync"
    participant Comp as "CompositePositionSync"
    participant Prov as "LiseurSyncPositionSync"
    participant Repo as "RemoteAccountRepository"
    participant Wire as "Wire Protocol"

    User->>Coord: request(Full, requestedAt, snapshot)
    Coord->>Coord: take turn, select scope
    Coord->>PS: syncAll(snapshot)
    PS->>Comp: delegate
    Comp->>Prov: syncAll(snapshot)
    Prov->>Repo: fetch catalog / positions
    Repo->>Wire: POST/GET JSON
    Wire-->>Repo: response
    Repo-->>Prov: aggregated data
    Prov->>Prov: reconcileReadingState, update cursor
    Prov-->>Comp: SyncOutcome
    Comp-->>PS: aggregated outcome
    PS-->>Coord: SyncOutcome
    Coord->>Coord: onSynced(), carryOn count
    Coord-->>User: SyncOutcome
```

**Diagram sources**
- [PositionSyncCoordinator.kt:201-440](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L201-L440)
- [PositionSync.kt:201-386](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/PositionSync.kt#L201-L386)
- [LiseurSyncPositionSync.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncPositionSync.kt#L1-L200)

### Responsibility and parameter table for the coordinator's public surface
| Method | Responsibility | Key Parameters | Notes |
|---|---|---|---|
| `refreshUnresolved()` | Re-count unresolved disagreements without starting a run | none | Delegates to the underlying `PositionSync` |
| `identity()` | Identify whose positions live on this device | none | Returns `null` when nobody |
| `liveAccount(identity)` | Bind the active identity and bump generations | `identity: LiveIdentity?` | Clears pending topics on change |
| `invalidate(identity, topics)` | Mark topics as pending for a matching identity | `identity`, `topics: Set<LiveTopic>` | Generation-bumps only when identity matches |
| `hasLiveWork(identity, excluding)` | Report pending topics outside `excluding` | `identity`, `excluding: Set<LiveTopic>` | Used by `LiveSyncConnector` to keep draining work |
| `refreshLive(identity, excluding, refresh)` | Drain pending topics with generation guards | `identity`, `excluding`, `refresh: suspend (...) -> LiveRefresh` | Skips network when capture is empty; validates generation before removing completed topics |
| `request(scope, requestedAt, snapshot, carryingOn)` | Schedule / join a run and await its outcome | `scope: SyncScope`, `requestedAt`, `snapshot: SyncSnapshot?`, `carryingOn: Boolean` | Join rule enforced by `canSatisfy`; leader launches `lead` under a detached job |
| `canSync(bookUrl)` | Quick check whether a book has a sync target | `bookUrl` | Delegates to the underlying provider |
| `preview(bookUrl, forceLookup)` | Ask about one book without acting | `bookUrl`, `forceLookup` | Takes the same turn as an ordinary sync |
| `takeFurthest(...)`, `forgetFurthest(...)` | Act on historical destination decisions | `bookUrl`, `preview`, peer identifiers | Guards against superseded peers |
| `resolve(takeRemote, atRevision, expecting, peerId)` | Apply a human choice between local and remote positions | `bookUrl`, `takeRemote`, `atRevision`, `expecting: SyncFingerprint?`, `peerId: String?` | Refuses if fingerprint or partner changed |
| `preservedConflict(bookUrl, abandonedRun)` | Read a preserved disagreement without blocking a slow run | `bookUrl`, `abandonedRun: Boolean` | Uses `tryLock` when the run is abandoned |

**Section sources**
- [PositionSyncCoordinator.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L1-L200)
- [PositionSyncCoordinator.kt:201-440](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L201-L440)
- [PositionSync.kt:201-386](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/PositionSync.kt#L201-L386)

### Outcome, continuation, and error handling model
- `SyncOutcome.Success` means positions were exchanged or agreed.
- `SyncOutcome.Incomplete` means everything asked for worked and more fetchable; `continuation = true`.
- `SyncOutcome.Partial(reason, continuation)` and `SyncOutcome.Failure(reason, continuation)` report problems while still allowing continuation where appropriate.
- `SyncOutcome.NotApplicable` means nothing to send (e.g., no account).
- On thrown exceptions during a run, the report callback is invoked with `null`, the in-flight entry is cleared, and the deferred completes exceptionally. The `CancellationException` path removes a pending queue entry under `NonCancellable` so a cancelled run never leaves a phantom waiter.

**Section sources**
- [PositionSync.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/PositionSync.kt#L1-L200)
- [PositionSyncCoordinator.kt:201-440](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L201-L440)

## Dependency Analysis
The coordinator depends only on the `PositionSync` abstraction and callbacks. Providers compose behind it, so adding a second kind of server adds an implementation rather than altering the coordinator.

```mermaid
graph TB
    PSC["PositionSyncCoordinator"] --> PSI["PositionSync"]
    PSI --> CPS["CompositePositionSync"]
    PSI --> LPS["LiseurSyncPositionSync"]
    PSI --> RPS["PeerPositionSync"]
    CXT["LiveSyncConnector"] --> PSC
```

**Diagram sources**
- [PositionSyncCoordinator.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L1-L200)
- [PositionSync.kt:201-386](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/PositionSync.kt#L201-L386)
- [LiveSyncConnector.kt:1-162](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt#L1-L162)

**Section sources**
- [PositionSyncCoordinator.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L1-L200)
- [PositionSync.kt:201-386](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/PositionSync.kt#L201-L386)
- [LiveSyncConnector.kt:1-162](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt#L1-L162)

## Performance Considerations
- Only one run occupies the `turn` at a time, preventing simultaneous I/O bursts from overlapping request paths.
- The `state` lock is short: bookkeeping never wraps a sync call, so long-running network operations do not block identity/topic bookkeeping.
- The carry-on cap (`MAX_CARRY_ONS = 25`) bounds a mistaken accounting path from scheduling near-continuous background syncs.
- `refreshLive` short-circuits when there is no captured work, avoiding unnecessary rounds trip to the provider.
- Detaching the run under a new `Job` prevents caller cancellation from cancelling in-flight network calls, which honor their own deadlines rather than coroutine cancellation.

## Troubleshooting Guide
- **Symptom: "Sync succeeded" but nothing changed.** Verify the `requestedAt` policy: if a run started before the prompt, the coordinator refuses to satisfy it, forcing a fresh run. Confirm the caller supplies a sensible timestamp.
- **Symptom: Sync never finishes.** If the provider throws, the deferred completes exceptionally and `onOutcome` receives `null` via the report callback. Inspect provider exceptions and network errors surfaced through `SyncFailure`.
- **Symptom: Stream drains and stops despite visible work.** Check `LiveSyncConnector.worthRetryingLive()` and `LiveRetry`. Topics with `worthRetrying == false` enter `paused` and must be retried later when the stream produces them again.
- **Symptom: Authenticated account appears unresponsive.** `LiveSyncConnector` detects `Unauthorised`/`Forbidden`/`InsecureTransport` and reports them; `401` leads to connection termination.
- **Testing hooks**: the coordinator exposes `refreshUnresolved`, `identity`, `preservedConflict`, `canSync`, and `preview` specifically so coordination rules and provider behavior can be tested without database, server, or device.

**Section sources**
- [PositionSyncCoordinator.kt:201-440](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L201-L440)
- [LiveSyncConnector.kt:1-162](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt#L1-L162)

## Conclusion
The coordinator separates the concurrency-sensitive choreography from provider specifics. Its `turn` mutex guarantees serial execution, its `state` mutex protects live-account/topic bookkeeping, and its request-joining policy prevents stale "nothing to do" responses by refusing to let an older run answer for a newer prompt. The carry-on chain with the `MAX_CARRY_ONS = 25` cap contains runaway synchronization, while `refreshLive` and generation-ticked invalidation give the live connector a precise, low-cost way to drain outstanding work without re-fetching everything each time. Together these pieces produce the reliable execution path from a user gesture through `LiveSyncConnector`, `LatestPositionSync`, `CompositePositionSync`, and per-provider repositories to wire protocol, with robust error and continuation handling along the way.