# PositionSyncCoordinator: Request Lifecycle & Gating

<cite>
**Referenced Files in This Document **
- [PositionSyncCoordinator.kt](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt)
- [PositionSyncCoordinatorTest.kt](file://app/src/test/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinatorTest.kt)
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

`PositionSyncCoordinator` is the single entry point for reading-position synchronization in this codebase. Its job is to prevent overlapping runs and ensure that every caller receives an honest answer about whether a sync actually covered what it asked for. The class exists because an earlier arrangement would immediately report “nothing to do” when another run was already holding its lock — callers such as pull-to-refresh then believed they had refreshed, while a subsequent synchronous read would show that nothing had changed.

Instead, the coordinator keeps one logical run at a time behind a mutex, records both queued requests and the currently running request, and honours two important promises:

- A request never silently returns without being served. It may join a later run or wait for its turn; it will always receive a `SyncOutcome`.
- A caller may only attach itself to work that started after its own prompt occurred. An older run cannot have seen what made the new caller ask, so answering now would lie about freshness.

The document walks through each public method, the internal state under its two mutexes, the exact join rules, the carry-on cap, the generation-based live-invalidation contract, and the lifecycle from gesture through dispatch to settled outcomes.

## Project Structure

`PositionSyncCoordinator` lives under the package `com.chmouel.liseur.sync` and depends on remote-sync contracts under `com.chmouel.liseur.data.remote`. Its test suite resides alongside it in the application module’s Kotlin test source set.

| Aspect | Location | Purpose |
|---|---|---|
| Coordinator implementation | `app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt` | Serializable request processing, outcome settlement, and live-topic accounting |
| Coordinator tests | `app/src/test/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinatorTest.kt` | Join-rules, carry-on caps, live invalidation, exception handling, and lifecycle expectations |
| Remote contracts | `com.chmouel.liseur.data.remote.*` | `PositionSync`, `SyncScope`, `SyncOutcome`, `PreviewOutcome`, `ResolveOutcome`, `SyncFingerprint`, `SyncSnapshot`, `SyncIdentity`, `LiveIdentity`, `LiveRefresh`, and `LiveTopic` |
| Main consumers | Reader view models, library view model, settings account view model, live connector, companion peer router | Call into `request`, preview, resolve, preserved conflict, live refresh, and identity methods |

```mermaid
flowchart TB
    Reader["Reader ViewModel"] --> Coordinator["PositionSyncCoordinator"]
    Library["Library ViewModel"] --> Coordinator
    Settings["Settings Account ViewModel"] --> Coordinator
    LiveConnector["LiveSyncConnector"] --> Coordinator
    CompanionRouter["PeerPositionSync / RemoteRouter"] --> Coordinator
    Coordinator --> Remote["PositionSync"]
    Coordinator --> TurnMutex["turn Mutex<br/>One run at a time"]
    Coordinator --> StateMutex["state Mutex<br/>inFlight, queued, live topics"]
    Coordinator --> Callbacks["carryOn, onStarted, onOutcome,<br/>onRun, onSynced"]
```

**Diagram sources**
- [PositionSyncCoordinator.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L1-L200)
- [PositionSyncCoordinator.kt:201-440](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L201-L440)

**Section sources**
- [PositionSyncCoordinator.kt:1-60](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L1-L60)

## Core Components

### SyncScope

`SyncScope` describes how much of the library a caller wants reconciled.

| Variant | Parameters | Meaning | Typical Use Case |
|---|---|---|---|
| `Full` | None | Reconcile all books. | Background startup catch-up, periodic maintenance, general refresh. |
| `Manual` | None | Reconcile everything requested by explicit user action. | User-triggered operations where no automatic skipping should apply. |
| `Book(bookUrl, forceLookup)` | Book URL and optional force flag | Reconcile a single book. | Opening a reader, pulling refresh on a particular title, or resolving disagreement about one book. |

`forceLookup` distinguishes an intentional lookup from an ordinary follow-up. When a `Book` scope has `forceLookup = true`, the run treats it as deliberately targeted. This matters because force lookups can change behaviour during deduplication and inside `canSatisfy`: an ordinary non-forced lookup may share a running `Book` run if that run is allowed to skip books, whereas a force lookup normally requires its own work unless an existing queued entry explicitly absorbed it.

**Section sources**
- [PositionSyncCoordinator.kt:17-28](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L17-L28)

### Injection Points

| Parameter | Type | Default | Side Effect |
|---|---|---|---|
| `sync` | `PositionSync` | Required | Delegates actual syncing, previews, identity reads, capability queries, and persistence. |
| `carryOn` | `() -> Unit` | No-op | Invoked when a completed run still has follow-up work and has not yet reached the consecutive carry-on cap. |
| `onSynced` | `suspend () -> Unit` | No-op | Invoked after successful or incomplete outcomes for follow-up bookkeeping. Failures here are caught because widget refresh is best-effort. |
| `onStarted` | `() -> Unit` | No-op | Called before the actual sync begins. Failures do not abort the run. |
| `onOutcome` | `(SyncOutcome) -> Unit` | No-op | Called with the final outcome. Failures here are isolated so a reporting failure cannot strand a caller waiting on a deferred. |
| `onRun` | `() -> (SyncOutcome?) -> Unit` | Returns a no-op reporter | Produces a `report(outcome)` function passed to downstream diagnostics. Passing `null` indicates that the run did not complete instead of reporting success. |

These injection points deliberately keep composition concerns in the root rather than spreading them across call sites. For example, `carryOn` is centralised so app start, pull-to-refresh, account connection, and the settings button all share one policy about when to continue chaining.

**Section sources**
- [PositionSyncCoordinator.kt:58-80](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L58-L80)
- [PositionSyncCoordinator.kt:300-360](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L300-L360)

## Architecture Overview

`PositionSyncCoordinator` uses two separate concurrency guards.

The first guard, `turn`, allows only one execution of the real sync logic at a time. It also serialises preview, resolution, furthest-position selection, and conflict reads because those must not observe positions mid-write.

The second guard, `state`, protects mutable bookkeeping that must be read atomically around request setup and outcome settlement. By design, the coordinator does not hold `state` while executing network calls. That prevents deadlocks and avoids holding bookkeeping locks over unbounded I/O.

Internal state under `state`:

| Field | Initial Kind | Responsibility |
|---|---|---|
| `inFlight` | `Running?` | The current run, including its scope, start time, ability to skip book-specific work, and shared completion deferred. |
| `queued` | `Map<SyncScope, Queued>` | Requests waiting for a turn or joining an existing leader. |
| `liveIdentity` | `LiveIdentity?` | Identity of the account whose live notifications the coordinator owns. |
| `liveAccountGeneration` | `Long` | Increased whenever the owned account changes. |
| `liveGeneration` | `Long` | Increased per notification batch for the current account. |
| `pendingTopics` | `Map<LiveTopic, Long>` | Topic → owning generation map used to match a completed refresh against its captured snapshot. |

```mermaid
stateDiagram-v2
    [*] --> Idle : "No in-flight run"
    Idle --> Running : "request becomes leader<br/>or completes old queue"
    Running --> Complete : "outcome received"
    Complete --> Idle : "clearInFlight"
    Running --> HoldingTurn : "refreshLive waits on turn"
    HoldingTurn --> Complete : "old result cleared<br/>new topics captured"
    Complete --> HoldingTurn : "next refreshLive captures pending topics"
    Idle --> Idle : "request queues<br/>joins identical scope"
    Running --> QueuedJoin : "new request arrives,<br/>joined but not leader"
    QueuedJoin --> Running : "wait until leader settles"
```

[No sources needed since this diagram shows conceptual lifecycle flows, not concrete class fields]

## Detailed Component Analysis

### Internal State Model

```mermaid
classDiagram
    class PositionSyncCoordinator {
        -Mutex turn
        -MutableMap~SyncScope,Queued~ queued
        -Running inFlight
        -LiveIdentity liveIdentity
        -long liveAccountGeneration
        -long liveGeneration
        -MutableMap~LiveTopic,long~ pendingTopics
        -int carriedOn
        +identity() SyncIdentity
        +request(scope, requestedAt, snapshot, carryingOn) SyncOutcome
        +refreshUnresolved() Unit
        +refreshLive(identity, excluding, refresh) LiveRefresh
        +liveAccount(identity) Unit
        +invalidate(identity, topics) Unit
        +hasLiveWork(identity, excluding) Boolean
        +preview(bookUrl, forceLookup) PreviewOutcome
        +takeFurthest(bookUrl, preview) ResolveOutcome
        +forgetFurthest(bookUrl, preview) ResolveOutcome
        +resolve(bookUrl, takeRemote, atRevision, expecting, peerId) ResolveOutcome
        +preservedConflict(bookUrl, abandonedRun) SyncPreview
        -lead(scope, snapshot, work, carryingOn) Unit
        -canSatisfy(current, scope, requestedAt) Boolean
        -clearInFlight(result) Unit
    }

    class Running {
        +SyncScope scope
        +long startedAt
        +boolean maySkipBooks
        +CompletableDeferred~SyncOutcome~ result
    }

    class Queued {
        +CompletableDeferred~SyncOutcome~ result
        +boolean forceLookup
    }

    PositionSyncCoordinator --> Running : "owns"
    PositionSyncCoordinator --> Queued : "stores"
```

**Diagram sources**
- [PositionSyncCoordinator.kt:72-98](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L72-L98)
- [PositionSyncCoordinator.kt:365-375](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L365-L375)

### Public Method Reference

#### `request(scope, requestedAt, snapshot, carryingOn) -> SyncOutcome`

This is the main dispatcher. It is documented line by line below.

| Parameter | Type | Purpose |
|---|---|---|
| `scope` | `SyncScope` | How much library work is required. |
| `requestedAt` | `Long` | Time of the user or background prompt. Used to decide whether a running run may honour the request honestly. |
| `snapshot` | `SyncSnapshot?` | Catalog data belonging to this specific request. Joins abandon it, because an existing run is responsible for doing fresh fetching. |
| `carryingOn` | `Boolean` | Marks this request as a continuation of an earlier run, counted toward the carry-on cap. |

Return value: a `SyncOutcome` that belongs to the caller who originally asked. Identical scopes awaiting the same run share one outcome instance.

Side effects:

- Enqueues work under `state`.
- Becomes the leader when no satisfiable run exists.
- Detaches a newly created run from the calling coroutine so long-running network calls cannot block the caller indefinitely.
- Completes the appropriate deferred when the run ends.
- Resets `carriedOn` for genuinely new requests and invokes `carryOn()` only within the 25-run cap.

**Line-by-line breakdown**

```mermaid
flowchart TD
    Start["request Enter"] --> LockState["Lock state"]
    LockState --> CheckFlight{"inFlight present<br/>and canSatisfy?"}
    CheckFlight -->|Yes| ReturnJoin["Return existing<br/>Queued.result"]
    CheckFlight -->|No| CheckQueue{"Same scope already queued?"}
    CheckQueue -->|Yes| ReturnDuplicated["Return existing<br/>Queued.result"]
    CheckQueue -->|No| IsBook{"Is Book?"}
    IsBook -->|Yes| AbsorbOrForce["Absorb force Lookup<br/>or prepare alternate queued key"]
    IsBook -->|No| Create["Create Queued<br/>with initial force Lookup"]
    AbsorbOrForce --> Create
    Create --> AddQueued["Put in queued Map"]
    AddQueued --> IsLeader{"Became leader?"}
    IsLeader -->|No| Await["Return result.await()"]
    IsLeader -->|Yes| Launch["Launch lead in detached job"]
    Launch --> Await
```

**Diagram sources**
- [PositionSyncCoordinator.kt:170-220](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L170-L220)

Key behavioural notes:

1. **Check for a later run.** If `inFlight` exists and `canSatisfy` agrees, the request joins its completion deferred and returns it immediately.
2. **Check for an identical queued scope.** Two callers requesting exactly the same scope while waiting for a turn share one `Queued` object, avoiding duplicate runs.
3. **Handle `Book` absorption.** For a `Book` scope, a queued entry with opposite `forceLookup` is reused when possible. A forced lookup that re-enqueues an already-absorbed entry sets `forceLookup = true` on the existing queued item.
4. **Allocate a fresh queued entry** when no eligible candidate exists.
5. **Only the leader launches.** Duplicates return immediately.
6. **Leader detachment.** The run is launched using the caller’s coroutine context plus a new child `Job`. This makes cancellation boundaries meaningful: the caller awaits the outcome and may cancel its wait, while the run retains an independent job for network operations that ignore cancellation.
7. **Wait for the outcome.** Both leaders and joiners await the same `CompletableDeferred`.

#### `refreshUnresolved()`

Recounts unresolved disagreements without starting a run. It forwards to `sync.refreshUnresolved()`.

Return value: `Unit`.

Side effects: Triggers remote reconciliation checks and lets downstream readers observe updated counts.

#### `identity()`

Delegates to `sync.identity()`.

Return value: the current `SyncIdentity`, or `null` when no account owns this device’s positions.

#### `liveAccount(identity)`

Registers which `LiveIdentity` owns current live updates.

| Condition | State Change |
|---|---|
| Identity differs from `liveIdentity` | Updates account, increments both `liveAccountGeneration` and `liveGeneration`, and clears `pendingTopics`. |
| Identity is unchanged | Performs no mutation. |

This reset ensures that pending notifications recorded for the previous account cannot leak into a subsequent session.

#### `invalidate(identity, topics)`

Marks additional topics owed to the supplied identity.

Rules:

- Only applied when `liveIdentity` equals the supplied identity.
- Increments `liveGeneration`.
- Puts each topic into `pendingTopics` with the new generation value.

A higher generation means a later capture; a refresh can use the recorded generation to reject results belonging to an old capture.

#### `hasLiveWork(identity, excluding)`

Returns `true` when:

- `liveIdentity` matches `identity`, and
- At least one pending topic is not contained in `excluding`.

It is a lightweight readiness check used by higher layers.

#### `refreshLive(identity, excluding, refresh)`

Runs a generation-safe notification sweep behind the `turn` mutex.

Sequence:

1. Acquire `turn` to avoid interleaving with another run.
2. Capture `(liveAccountGeneration, pendingTopics)` under `state`, excluding requested topics.
3. Return an empty `LiveRefresh` immediately when there is nothing to deliver.
4. Invoke `refresh(identity, captured.keys)`.
5. Recapture `liveIdentity` and `liveAccountGeneration` under `state`.
6. Reject the result when ownership or account generation changed; return `LiveRefresh()`.
7. Otherwise remove any topic listed in `completed` whose generation still matches the captured snapshot.

This ordering answers why stale notifications cannot escape identity switches: if `liveAccount` ran between the first capture and step 5, either `liveIdentity` differs or `liveAccountGeneration` differs, and `refreshLive` discards the intermediate result entirely.

```mermaid
sequenceDiagram
    participant Caller as "Caller"
    participant Coordinator as "PositionSyncCoordinator"
    participant Sync as "PositionSync"
    participant State as "state Mutex"

    Caller->>Coordinator: "refreshLive(identity, excluding, refresh)"
    Coordinator->>Coordinator: "Acquire turn"
    Coordinator->>State: "Capture account generation"
    State-->>Coordinator: "Pending topics"
    alt "No pending topics"
        Coordinator-->>Caller: "Empty LiveRefresh"
    else "Has pending topics"
        Coordinator->>Caller: "Invoke refresh callback"
        Caller->>Coordinator: "Completed topics"
        Coordinator->>State: "Recapture account generation"
        alt "Identity or generation changed"
            Coordinator-->>Caller: "Discard result, empty LiveRefresh"
        else "Still current"
            Coordinator->>State: "Remove completed entries"
            Coordinator-->>Caller: "LiveRefresh"
        end
    end
```

**Diagram sources**
- [PositionSyncCoordinator.kt:120-160](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L120-L160)

### The `request()` Line Walkthrough

| Step | Behaviour | Failure or Skip Guard |
|---|---|---|
| Enter | Read snapshot and flags from the caller. | Snapshot travels only with this request. |
| Lock `state` | Check `inFlight`. | `canSatisfy` decides join eligibility. |
| Join | Return existing `Queued.result` for a valid later run. | The joiner shares no snapshot. |
| Queue dedup | Return existing `Queued` for identical `SyncScope`. | Prevents two parallel runs for the same scope. |
| `Book` merge | Reuse queued entry with inverted `forceLookup`. Set `forceLookup = true` when the incoming request forces lookup. | Prevents unnecessary immediate reruns. |
| Allocate | Store new `Queued`. | Deferred is created once per distinct entry. |
| Lead or join | Non-leader returns early. | Leader detaches into a new `Job`. |
| Execute | `lead(...)` picks up the turn and performs the sync. | Cancel exceptions propagate; others become `completeExceptionally`. |
| Report | Call `onStarted` and `onRun`. | Caught failures do not stop sync. |
| Complete | Clear `inFlight`, notify `onOutcome`, optionally invoke `onSynced`, complete `work.result`. | Success and incomplete trigger `onSynced`. |
| Carry-on | Reset counter for finished runs. Increment within `MAX_CARRY_ONS` to chain the next run. | New explicit requests reset the count. |

#### Force lookup merging

When the coordinator already has a queued `Book(url, forceLookup = false)`, an incoming `Book(url, forceLookup = true)` consumes it rather than creating a second queued entry. The existing queued item’s `forceLookup` is upgraded to `true`. This preserves the caller’s intention without scheduling duplicate book work while still letting the running run treat the book as intentionally looked up.

#### Result settling order

Because the leader holds `turn`, every outstanding deferred for the same scope observes one ordered completion. A later scope cannot slip into the middle of that run unless it joined before it started — and even then, it awaited the same result.

**Section sources**
- [PositionSyncCoordinator.kt:160-220](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L160-L220)
- [PositionSyncCoordinator.kt:220-340](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L220-L340)

### The Join Rules Table

`canSatisfy` decides whether an already-running run may satisfy a new request.

| Current run scope | New request scope | Allowed to join? | Reasoning |
|---|---|---|---|
| Any | `Manual` | Only if current scope is `Manual`. | Manual requests represent an explicit, standalone user decision that cannot safely ride a broader background run. |
| Any | `Full` | Yes if current scope is `Full` or `Manual`. | A manual run covers everything a full refresh needs. A newer manual request is therefore acceptable for a full demand. |
| `Full` | `Book(bookUrl, forceLookup = false)` | Yes if the current run is allowed to skip books. | Skipping books is acceptable for routine work, so a non-forced book request may reuse the ongoing full scan. |
| `Full` | `Book(bookUrl, forceLookup = true)` | Never. | A force lookup is intentionally directed at one book and must be honoured independently. |
| `Manual` | `Book(bookUrl, *)` | Yes. | A manual request covers the whole library and can therefore settle one book without needing its own run. |
| `Book(runningUrl, *)` | `Book(bookUrl, forceLookup = false)` | Yes if `runningUrl == bookUrl` and the current run may skip books. | Identical books with non-forced semantics can reuse the same positional fetch. |
| `Book(runningUrl, *)` | `Book(bookUrl, forceLookup = true)` | Only when URLs match and the runner does not need its own lookup. | Intentional lookups are narrow; sharing across different books would be unsafe. |
| `Book(runningUrl, *)` | `Manual` or `Full` | Never. | A book-scoped run examines fewer books than the broad scope asks for. Answering would lie. |
| Same scope, same `startedAt` window, newer than `requestedAt` | — | Yes. | The run began late enough to have seen the prompt. |
| `startedAt < requestedAt` | — | Never. | The run could have collected state before the reason the caller asked occurred. |

The central invariant is that a running run may only answer when it is strictly no larger than the request and when it started late enough to see the cause of the request. A `Full` request is strictly larger than any `Book` scope, so it can never join a book run.

```mermaid
flowchart TD
    Start["Can satisfy?"] --> OldCheck{"Current run started<br/>before request?"}
    OldCheck -->|Yes| No["Cannot join"]
    OldCheck -->|No| ScopeType{"New request type"}
    ScopeType -->|Manual| MatchManual{"Running is Manual?"}
    MatchManual -->|Yes| Yes["May join"]
    MatchManual -->|No| No
    ScopeType -->|Full| FullMatch{"Running is Full or Manual?"}
    FullMatch -->|Yes| Yes
    FullMatch -->|No| No
    ScopeType -->|Book| RunningScope{"Running scope"}
    RunningScope -->|Full| FullBookCheck{"Non-forced<br/>and may skip books?"}
    FullBookCheck -->|Yes| Yes
    FullBookCheck -->|No| No
    RunningScope -->|Manual| Yes
    RunningScope -->|Book| BookMatch{"Same URL<br/>and allowed to skip?"}
    BookMatch -->|Yes| Yes
    BookMatch -->|No| No
```

**Diagram sources**
- [PositionSyncCoordinator.kt:395-415](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L395-L415)

### The Carry-On Mechanism

A `SyncOutcome` may advertise that further work remains. Rather than returning control and losing that signal, `lead` asks the coordinator to schedule another run.

Policy rules:

| Situation | Carry-on Behaviour |
|---|---|
| Outcome reports no continuation | `carriedOn` is reset to zero. |
| `carriedOn++ <= MAX_CARRY_ONS` | `carryOn()` is invoked exactly once per run cycle, allowing one more chained run. |
| Cap exceeded | No further `carryOn()` call. Later work waits for normal turns. |
| Genuine user-initiated request arrives | The counting rule resets by virtue of the next real `request()` replacing queued work and starting a new leadership cycle. |
| Follow-up `request(carryingOn = true)` is capped out | It does not add to the consecutive tally; it behaves like an ordinary request. |

`MAX_CARRY_ONS` is `25`. Tests assert that a steady stream of carry-ons bounded by advancing `requestedAt` times reaches a total between `1` and `50`, confirming that repetition is capped rather than permitted forever.

```mermaid
flowchart TD
    End["Run completes"] --> HasContinuation{"continuation set?"}
    HasContinuation -->|No| ResetCarryOn["Reset carriedOn"]
    HasContinuation -->|Yes| LessThanCap{"carriedOn < MAX_CARRY_ONS"}
    LessThanCap -->|Yes| Chain["carryOn()<br/>Increment carriedOn"]
    LessThanCap -->|No| Stop["Stop auto-chain"]
    ResetCarryOn --> End
    Chain --> End
    Stop --> End
```

**Diagram sources**
- [PositionSyncCoordinator.kt:330-340](file://app/src/main/kodafone.com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L330-L340)
- [PositionSyncCoordinatorTest.kt:200-280](file://app/src/test/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinatorTest.kt#L200-L280)

**Section sources**
- [PositionSyncCoordinator.kt:82-96](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L82-L96)
- [PositionSyncCoordinator.kt:320-340](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L320-L340)
- [PositionSyncCoordinatorTest.kt:165-285](file://app/src/test/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinatorTest.kt#L165-L285)

### Sequence Diagram: Gesture Through Outcome Settlement

```mermaid
sequenceDiagram
    participant Gesture as "UI Gesture"
    participant Coordinator as "PositionSyncCoordinator"
    participant Turn as "turn"
    participant State as "state"
    participant Job as "Detached Run"
    participant Remote as "PositionSync"

    Gesture->>Coordinator: "request(Book, requestedAt)"
    Coordinator->>State: "Lock and inspect inFlight and queued"
    alt "Later run can satisfy"
        State-->>Coordinator: "Existing Queued"
        Coordinator-->>Gesture: "Shared result await"
    else "Become leader"
        State-->>Coordinator: "New Queued"
        Coordinator->>Job: "Launch lead"
        Job->>Turn: "Acquire turn"
        Turn->>Job: "Selected scope"
        Job->>Remote: "syncBook or syncAll"
        Remote-->>Job: "SyncOutcome"
        Job->>State: "Clear inFlight"
        Job->>Coordinator: "onOutcome and onSynced"
        Job->>Turn: "Complete deferred and release"
        Job-->>Coordinator: "Result available"
        Coordinator-->>Gesture: "Await returns SyncOutcome"
    end
```

**Diagram sources**
- [PositionSyncCoordinator.kt:170-220](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L170-L220)
- [PositionSyncCoordinator.kt:220-340](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L220-L340)

### Additional Coordination Methods

#### `preview(bookUrl, forceLookup)`

Performs an authoritative single-book preview under `turn`. Because it holds the same turn as real sync work, it cannot observe a position while another run is writing it.

Return value: `PreviewOutcome`.

Side effects: none except remote inspection delegated to `PositionSync`.

#### `takeFurthest(bookUrl, preview)`

Applies the user’s chosen remote position when `preview.furthest` is non-null, guarded by local revision and peer ID.

Return value: `ResolveOutcome.Superseded` when no target is available, otherwise the delegated resolution outcome.

#### `forgetFurthest(bookUrl, preview)`

Forgets a previously taken furthest position subject to sequence and peer constraints.

Return value: `ResolveOutcome.Superseded` when no target is available.

#### `resolve(bookUrl, takeRemote, atRevision, expecting, peerId)`

Implements the post-preview resolution path:

- Optional `expecting` fingerprint is compared against the persisted conflict under `turn`.
- Mismatch or missing conflict returns `Superseded` so the question can be shown again with fresh server state.
- Choosing the remote applies it with an optional account-key expectation.
- Choosing local keeps the local position for the given peer.
- Unfiltered `peerId = null` is reserved for automated paths; dialogs specify their partner.

#### `preservedConflict(bookUrl, abandonedRun)`

Reads the last unresolved disagreement without issuing a remote query. With `abandonedRun = true`, it takes `turn` only when free and returns `null` when locked. This avoids blocking a reader waiting to open a book behind a run stuck on a dead network connection.

The returned conflict is filtered when it marks a pending unread-reset, keeping the UI focused on genuine positional disagreement.

**Section sources**
- [PositionSyncCoordinator.kt:340-440](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L340-L440)
- [PositionSyncCoordinatorTest.kt:820-989](file://app/src/test/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinatorTest.kt#L820-L989)

## Dependency Analysis

`PositionSyncCoordinator` is deliberately thin on business logic and relies on `PositionSync` for every remote operation. This separation produces a clean boundary: the coordinator owns ordering and safety, while the dependency implements transport, caching, and persistence.

```mermaid
graph LR
    Coordinator["PositionSyncCoordinator"] --> Remote["PositionSync"]
    Coordinator --> Deferred["Kotlinx CompletableDeferred"]
    Coordinator --> Mutex["kotlinx Coroutines Mutex"]
    Coordinator --> Jobs["Coroutine Job"]
    Remote --> Outcome["SyncOutcome"]
    Remote --> Preview["PreviewOutcome"]
    Remote --> Fingerprint["SyncFingerprint"]
    Remote --> Identity["SyncIdentity / LiveIdentity"]
    Remote --> Snapshot["SyncSnapshot"]
```

**Diagram sources**
- [PositionSyncCoordinator.kt:1-16](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L1-L16)
- [PositionSyncCoordinator.kt:100-115](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L100-L115)

Cohesion is high within request gating, queuing, outcome delivery, and live-generation accounting. Coupling to the rest of the application is limited to the `PositionSync` abstraction and a small set of composition-root callbacks. This reduces the number of places that must remember carry-on logic and keeps error-handling responsibility close to `lead`, where the actual remote work occurs.

Potential coupling risks to monitor:

- Direct invocation of `onSynced` from the completion path assumes the callback is safe to call under `turn`. The implementation catches non-cancellation exceptions precisely because widget-style side-effects can fail after sync succeeds.
- `refreshLive` acquires `turn` before capturing `pendingTopics`, making live sweeps wait behind ordinary sync runs. This is observable in the test that confirms a live sweep does not execute its callback until the ordinary sync finishes.
- The `try-catch(Exception)` around `automaticSyncMaySkipBooks()` deliberately treats capability errors as “books may be skipped”. Callers relying on conservative behaviour must understand this fallback.

**Section sources**
- [PositionSyncCoordinator.kt:220-340](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L220-L340)

## Performance Considerations

The coordinator prioritises correctness over throughput, but several design decisions limit unnecessary overhead:

| Concern | Design Decision | Trade-off |
|---|---|---|
| One run at a time | `turn` excludes concurrent syncs and resolution work. | Prevents race conditions on positions but queues requests instead of parallelising them. |
| Book overlap | Identical `SyncScope` values share `Queued`. | Avoids redundant catalog walking and network requests. |
| Snapshot reuse | `snapshot` is attached only to the leader. | Removes repeated catalog work while keeping snapshots off unrelated callers. |
| I/O locking | `state` is held only for bookkeeping. | Reduces lock contention across slow network calls. |
| Caller blocking | `request` awaits a deferred launched in a detached job. | Lets the caller give up promptly while allowing the underlying network timeout to elapse separately. |
| Carriage cap | `MAX_CARRY_ONS = 25`. | Protects battery and mobile data when reasoning about follow-ups is wrong. |
| Report isolation | `onStarted`, `onOutcome`, and `onRun` failures are wrapped in `runCatching`. | Keeps reporting bugs from stranding active syncs. |

The most sensitive performance boundary is `lead`. The coordinator deliberately starts the run in a detached job so that `await()` can return to the caller quickly. This matters especially in reader workflows where opening a book imposes its own deadline. Blocking the caller thread across a connect timeout would trap the entire screen for longer than necessary.

If future changes add large shared collections to `state`, the lock’s critical section should remain short. Every place that holds `state` reads or mutates only the small bookkeeping structures shown in the component table.

## Troubleshooting Guide

### Symptom: Outcome returned before anything was sent

This usually happens when a caller joins a run that is too old.

**Cause:** `canSatisfy` compares the caller’s `requestedAt` against the running run’s `startedAt`. If `startedAt < requestedAt`, the run cannot answer honestly and must wait.

**Resolution checklist:**

1. Verify the caller supplies a timestamp representing the gesture or background event, not the moment the coordinator was constructed.
2. Ensure multiple rapid gestures send increasing `requestedAt` values.
3. Confirm that the old run actually started later; if it began before the gesture, the request must queue.
4. Remember that `Full` may join `Full` or `Manual`, but never a narrower book run. A book run cannot answer a broader request.

**Relevant implementation area:** [canSatisfy](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L395-L415).

### Symptom: Pull-to-refresh appears to succeed without changing visible data

**Cause:** Earlier versions returned “success” immediately when a lock was held, then lied about having done work. The coordinator replaced this with joining or queuing.

**Resolution checklist:**

1. Make sure the caller uses `request` instead of polling an idle flag.
2. Inspect the returned `SyncOutcome`; joining a running run returns that run’s eventual outcome.
3. Confirm the underlying `PositionSync` reports a meaningful outcome rather than a spurious success.
4. Use `preservedConflict` when the expected symptom is a resolved disagreement remaining on disk.

**Relevant implementation area:** [Class documentation and lead](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L30-L56).

### Symptom: Live notifications disappear after switching accounts

**Cause:** `liveAccount` increases both account and global generations and clears pending topics.

**Resolution checklist:**

1. Call `liveAccount(newIdentity)` before sending new invalidate notifications.
2. Compare identities before invoking `invalidate`.
3. Expect `refreshLive` to discard results when `liveAccountGeneration` differs between capture and post-refresh recapture.
4. Confirm excluded topics were intended; excluded topics will not appear as owed.

**Relevant implementation areas:** [liveAccount](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L104-L115), [invalidate](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L117-L125), [refreshLive](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L127-L160).

### Symptom: App stays on a loading screen behind a slow server

**Cause:** Network calls under `turn` are not cancelled just because the caller drops its `await`.

**Resolution checklist:**

1. Keep the caller’s bound meaningful and let it cancel the caller-side await.
2. Use `preservedConflict(abandonedRun = true)` when the run is no longer awaited by its original owner.
3. Understand that the run may still hold `turn` until the underlying socket times out.
4. Treat absence of a preserved conflict as “nothing to settle”, not as a transient failure.

**Relevant implementation area:** [preservedConflict](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L415-L440).

### Symptom: Automatic sync chains consume excessive battery or data

**Cause:** A downstream run continues asking to be carried on.

**Resolution checklist:**

1. Verify the reported `SyncOutcome.continuation` value.
2. Confirm `MAX_CARRY_ONS` stops runaway chains; tests expect growth bounded by `1..50` across hundreds of repeated carry-on requests.
3. Trigger an explicit `request` without `carryingOn` when the user initiates sync after a chain stalled.
4. Remember that a successful or incomplete finish resets the counter for subsequent genuine requests.

**Relevant implementation area:** [lead continuation handling](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L320-L340), [carry-on tests](file://app/src/test/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinatorTest.kt#L200-L285).

### Symptom: Reporting fails but sync continues

**Cause:** This is intended. `onStarted`, `onOutcome`, and `onRun` invocations are wrapped in `runCatching`, and the underlying exception is discarded.

**Resolution checklist:**

1. Observe telemetry separately rather than throwing from these callbacks.
2. Do not rely on `onSynced` failure to detect sync failure; it only affects follow-up bookkeeping.
3. Real sync exceptions surface through `work.result.completeExceptionally`.

**Relevant implementation area:** [lead completion path](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L285-L340).

## Conclusion

`PositionSyncCoordinator` replaces a simple lock-and-report-nothing with a deterministic request lifecycle. It guarantees that every caller eventually receives a real `SyncOutcome`, while preserving strict rules that make that outcome honest:

- A run may only join if it started after the caller’s prompt.
- A broader scope may never join a narrower run.
- Identical scopes share one queued entry.
- Force lookup on a book is tracked through the queued entry so the running scope can honour an intentional lookup.
- The carry-on chain is capped at 25 and reset by genuine requests or finished runs.
- Generation accounting prevents live notifications from surviving account changes.

Its two-mutex design isolates one-at-a-time execution from bookkeeping, keeping the critical sections fast and avoiding deadlocks over unbounded remote work. The result is predictable coordination rather than silent “nothing to do” answers.