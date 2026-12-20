# LiveSyncConnector: Foreground Connection & Live Topics

<cite>
**Referenced Files in This Document **
- [LiveSyncConnector.kt](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt)
- [LiveChanges.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/LiveChanges.kt)
- [PositionSyncCoordinator.kt](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt)
- [LiveRetry.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/LiveRetry.kt)
- [LiveStreamFailure.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/LiveStreamFailure.kt)
- [SyncFailure.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/SyncFailure.kt)
- [AppContainer.kt](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt)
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

`LiveSyncConnector` is the foreground-only long-lived connection that turns library changes into live topic notifications for `PositionSyncCoordinator`. It does not hold a background socket indefinitely; instead it owns an activation window and opens one network connection per identity, then closes it when no longer needed.

The connector receives:

| Parameter | Type | Role |
|---|---|---|
| `accounts` | `Flow<RemoteServer?>` | Current active server. `null` means no live target. |
| `sourceFor` | `suspend (RemoteServer) -> LiveChanges?` | Constructs the source only when there is a reachable account and a foreground session. |
| `coordinator` | `PositionSyncCoordinator` | Supplies whether work remains and processes invalidations and refresh results. |
| `requestBook` | `(String) -> Unit` | Asks the coordinator to schedule book-specific sync debt after a successful refresh turn. |
| `reconnectOn` | `Flow<Long>` | External gate that triggers reopening without changing the account. Default is a constant zero flow. |
| `graceMillis` | `Long` | Waiting time after `background()` before deactivating. Defaults to 15000 ms. |
| `retryJitter` | `() -> Double` | Exposes backoff randomness so tests can produce deterministic intervals. |
| `reportFailure` | `suspend (LiveIdentity, SyncFailure) -> Unit` | Observes terminal problems such as authentication or protocol failures. |

The default values make `reconnectOn`, `graceMillis`, `retryJitter`, and `reportFailure` optional while preserving testability and deterministic scheduling.

**Section sources**
- [LiveSyncConnector.kt:25-46](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt#L25-L46)

## Project Structure

The connector lives under the `sync` package and delegates most sync logic to `PositionSyncCoordinator`. The stream interfaces are defined alongside `LiveIdentity`, `LiveRefresh`, `LiveTopic`, and `LiveStreamFailure`.

```mermaid
graph TB
    App["Foreground lifecycle"]
    Connector["LiveSyncConnector"]
    Accounts["accounts Flow"]
    Reconnect["reconnectOn Flow"]
    SourceFor["sourceFor function"]
    Changes["LiveChanges source"]
    Refresh["refreshing coroutine"]
    Stream["streaming coroutine"]
    Coordinator["PositionSyncCoordinator"]
    RequestBook["requestBook callback"]
    Failure["reportFailure callback"]

    App --> Connector
    Connector --> Accounts
    Connector --> Reconnect
    Connector --> SourceFor
    SourceFor --> Changes
    Changes --> Stream
    Changes --> Refresh
    Refresh --> Coordinator
    Refresh --> RequestBook
    Stream --> Coordinator
    Stream --> Failure
    Refresh --> Failure
```

**Diagram sources**
- [LiveSyncConnector.kt:47-162](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt#L47-L162)
- [LiveChanges.kt:1-35](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/LiveChanges.kt#L1-L35)
- [PositionSyncCoordinator.kt](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt)

**Section sources**
- [LiveSyncConnector.kt:25-46](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt#L25-L46)
- [LiveChanges.kt:1-35](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/LiveChanges.kt#L1-L35)

## Core Components

### Construction parameters

| Field | Purpose |
|---|---|
| `scope` | Lifecycle scope owning init and background tasks. |
| `active` | Mutable state describing whether the app is currently foreground. |
| `lifecycleGeneration` | Monotonic counter identifying the current activation cycle. |
| `lifecycleLock` | Protects generation and stopping-state transitions. |
| `stopping` | Deferred task representing an outstanding grace window. |

The constructor accepts `accounts` as a flow rather than a value because account availability can change while the application is alive. `sourceFor` returns `LiveChanges?`; a `null` result means opening is skipped even if the app is foreground and an account exists.

**Section sources**
- [LiveSyncConnector.kt:25-46](file://app/src/main/kotlin/com/chmouosec/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt#L25-L46)
- [LiveSyncConnector.kt:47-52](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt#L47-L52)

### Initialization and reconnect semantics

The `init` block launches a single pipeline composed of three flows:

1. `active` — whether the user is in the foreground.
2. `accounts` — the currently selected `RemoteServer?`.
3. `reconnectOn` — external reopen trigger.

These are combined into an optional pair containing both the server and the new generation counter. The important design choice is the distinct key: it is the combination of `LiveIdentity.from(server)` and `generation`, not `accounts`.

`LiveIdentity` deliberately omits the `generation` field. A generation change does not mean the user selected another server; it means reachability for the current server changed or the user has returned to the foreground. Because the identity part is stable across generations, the connector reopens the existing connection without treating it as an account switch. Only `LiveIdentity.from` produces a new identity, which happens when the underlying `RemoteServer` credential changes.

```mermaid
flowchart TD
    Active["active Flow"] --> Combine["combine(active, accounts, reconnectOn)"]
    Accounts["accounts Flow"] --> Combine
    Reconnect["reconnectOn Flow"] --> Combine
    Combine --> Map["Optional server-to-generation pair"]
    Map --> Distinct["distinctUntilChangedBy<br/>LiveIdentity + generation"]
    Distinct --> Collect["collectLatest"]
    Collect --> AccountCall["coordinator.liveAccount(identity)"]
    AccountCall --> Open{"sourceFor returns source?"}
    Open -->|No| Idle["Keep existing or no connection"]
    Open -->|Yes| Connected["Launch connected(...)"]
```

**Diagram sources**
- [LiveSyncConnector.kt:47-66](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt#L47-L66)
- [LiveChanges.kt:6-19](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/LiveChanges.kt#L6-L19)

**Section sources**
- [LiveSyncConnector.kt:47-66](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt#L47-L66)
- [LiveChanges.kt:6-19](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/LiveChanges.kt#L6-L19)

## Architecture Overview

`LiveSyncConnector` wraps two parallel responsibilities inside `connected()`:

| Coroutine | Responsibility | Termination signal |
|---|---|---|
| `refreshing` | Polls `coordinator.hasLiveWork`, runs `coordinator.refreshLive`, pays owed books, and tracks retriable topics. | Completed refresh loop or explicit stop. |
| `streaming` | Collects live events, invalidates relevant identities, wakes refreshing, and applies retry backoff. | Stream completion with non-retriable error or retry budget exhausted. |

A conflated `wake` channel connects them: every event batch wakes one refresh attempt, but overlapping wake signals are collapsed into a single attempt. This prevents redundant polling when a burst of events arrives faster than the refresh scheduler.

```mermaid
sequenceDiagram
    participant Lifecycle as "Lifecycle"
    participant Connector as "LiveSyncConnector"
    participant Source as "LiveChanges"
    participant Coordinator as "PositionSyncCoordinator"
    participant Report as "reportFailure"
    participant Request as "requestBook"

    Lifecycle->>Connector: foreground()
    Connector->>Source: sourceFor(server)
    Source-->>Connector: LiveChanges
    Connector->>Coordinator: refreshLive()
    Coordinator-->>Connector: LiveRefresh
    Connector->>Request: requestBook(owedBook)
    Connector->>Source: events(server)
    Source-->>Connector: Set of LiveTopic
    Connector->>Coordinator: invalidate(identity, topics)
    Connector->>Connector: wake refreshing
    Connector->>Connector: Has more failure work?
    Connector->>Report: reportFailure(identity, terminalFailure)
    Connector->>Connector: stop connected scope
```

**Diagram sources**
- [LiveSyncConnector.kt:94-151](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt#L94-L151)

**Section sources**
- [LiveSyncConnector.kt:94-151](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt#L94-L151)

## Detailed Component Analysis

### Foreground and background state machine

`foreground()` increments `lifecycleGeneration`, cancels any outstanding grace task, resets `stopping`, and sets `active.value = true`. Because `lifecycleGeneration` changes, the `init` pipeline considers the open pair distinct from the previous activation even if the account itself has not changed.

`background()` also increments `lifecycleGeneration`, but instead of immediately marking the connector inactive, it schedules a deferred task that waits `graceMillis`. Inside the delay, it rechecks whether `lifecycleGeneration` still equals the recorded value. If so, no newer `foreground()` call occurred, and the connector sets `active.value = false`.

This grace window prevents transient UI navigation from destroying the socket immediately. A quick trip away followed by an early return keeps the same generation active through the 15000 ms period. Only sustained background state causes deactivation.

```mermaid
stateDiagram-v2
    [*] --> Inactive : "no active foreground session"
    Inactive --> Connecting : "foreground() sets active=true"
    Connecting --> Connected : "sourceFor returns source"
    Connected --> Connected : "events, refresh, invalidation"
    Connected --> Grace : "background() starts grace timer"
    Grace --> Inactive : "grace elapsed, generation unchanged"
    Grace --> Connecting : "foreground() resets generation"
    Connected --> Terminated : "terminal failure or retry budget"
    Grace --> Terminated : "terminal failure"
    Terminated --> Inactive : "connected scope exits"
```

**Diagram sources**
- [LiveSyncConnector.kt:68-92](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt#L68-L92)
- [LiveSyncConnector.kt:94-151](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt#L94-L151)

#### foreground() behavior

- Increments the lifecycle generation atomically.
- Cancels any pending grace timer.
- Marks the connector active, causing `init` to evaluate `sourceFor` with the current server.

#### background() behavior

- Records its own generation before scheduling the timer.
- Launches the grace timer into the provided scope.
- After 15000 ms, checks that nothing newer replaced it.
- Sets `active` to `false` only if the generation is unchanged.

**Section sources**
- [LiveSyncConnector.kt:68-92](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt#L68-L92)

### Refreshing coroutine

The `refreshing` coroutine maintains:

- `paused` — topics whose latest refresh failed with a terminal failure.
- `retry` — a `LiveRetry` instance used for backoff when work remains after a failed turn.

Each wake produces one outer iteration. Inside it, a `while` loop continues until `coordinator.hasLiveWork(identity, excluding = paused)` returns `false`. For each attempt:

1. Call `coordinator.refreshLive(identity, excluding = paused, refresh = source::refresh)`.
2. Report terminal `Unauthorised`, `Forbidden`, or `InsecureTransport` failures immediately.
3. Stop the whole connection if `Unauthorised` appears anywhere in the result.
4. Add non-retriable topics to `paused`.
5. Request book-specific sync debt outside the coordinator’s synchronous turn.
6. Determine whether the next delay is exponential or fixed.
7. Use a fixed 15-second interval when the turn succeeded but work still exists.

When the refresh throws, the catch block marks the attempt as needing a retry delay without adding a concrete topic. That is deliberate: if the stream had nothing more to say, the connection should still keep trying according to backoff policy. The code comment explicitly states that the topic remains owed even when the stream contributes no further payload.

```mermaid
flowchart TD
    Wake["Wake channel"] --> Loop{"hasLiveWork(excluding paused)?"}
    Loop -->|No| AwaitWake["Await next wake"]
    Loop -->|Yes| TryRefresh["coordinator.refreshLive"]
    TryRefresh --> Terminal{"Terminal failure?"}
    Terminal -->|Unauthorised| Stop["Stop entire connection"]
    Terminal -->|Forbidden or InsecureTransport| Report["reportFailure"]
    Terminal -->|Transient| Pause["Add non-retriable topic to paused"]
    Report --> Owed["Pay owedBooks"]
    Pause --> Owed
    Owed --> Worth{"Any retriable failure?"}
    Worth -->|No| Reset["Reset retry backoff"]
    Worth -->|Yes| Backoff["Apply exponential delay"]
    Reset --> WorkCheck{"hasLiveWork?"}
    Backoff --> WorkCheck
    WorkCheck -->|Yes| Delay["Wait fixed or backoff delay"]
    WorkCheck -->|No| AwaitWake
```

**Diagram sources**
- [LiveSyncConnector.kt:96-132](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt#L96-L132)

**Section sources**
- [LiveSyncConnector.kt:96-132](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt#L96-L132)

### Streaming coroutine

The `streaming` coroutine repeatedly collects `source.events(server)` in an infinite loop. Each successful collection calls:

- `coordinator.invalidate(identity, topics)`
- `wake.trySend(Unit)` on the conflated channel

If the event flow completes normally or throws `IOException`, the coroutine treats it as a `LiveStreamFailure`. If the collector emits `LiveStreamFailure`, that failure is reused unchanged. Otherwise, the normal termination path assumes transient failure behavior.

After computing the wait duration, the coroutine either delays again or terminates the connection when retry budget expires. When a terminal `401` is reached, `reportFailure` is invoked with `SyncFailure.Unauthorised`.

```mermaid
flowchart TD
    Start(["Start streaming"]) --> Collect["source.events(server).collect"]
    Collect --> Invalidate["coordinator.invalidate(identity, topics)"]
    Invalidate --> Wake["wake.trySend"]
    Wake --> MoreEvents{"More events?"}
    MoreEvents -->|Yes| Invalidate
    MoreEvents -->|No| Completion{"Completion cause"}
    Completion -->|IOException| Transient["Treat as LiveStreamFailure"]
    Completion -->|LiveStreamFailure| UseFailure["Use captured failure"]
    Completion -->|Normal| Transient
    Transient --> Backoff["LiveRetry.delayMillis"]
    UseFailure --> Backoff
    Backoff --> Budget{"Budget exceeded?"}
    Budget -->|No| Wait["delay(wait)"]
    Budget -->|Yes| Code{"Failure code == 401?"}
    Code -->|Yes| Unauthorized["reportFailure Unauthorised"]
    Code -->|No| KeepOwed["Still owed to later reopen"]
    Unauthorized --> Stop["Stop connected scope"]
    KeepOwed --> Stop
    Stop --> End(["End streaming"])
    Wait --> Collect
```

**Diagram sources**
- [LiveSyncConnector.kt:133-151](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt#L133-L151)

**Section sources**
- [LiveSyncConnector.kt:133-151](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt#L133-L151)

### Four failure codes that terminate the stream

The connector distinguishes between transient issues and terminal conditions. The explicit terminal codes are:

| Condition | Origin | Behavior |
|---|---|---|
| `SyncFailure.Unauthorised` | Refresh result or retry budget exhaustion after a `401` | Stops the entire `connected` coroutine scope. |
| `SyncFailure.Forbidden` | Refresh result | Reported through `reportFailure`; the affected topic moves into `paused` and stays absent from future refresh attempts. |
| `SyncFailure.InsecureTransport` | Refresh result | Reported through `reportFailure` and removed from retriable work. |
| Retry budget exhausted after `401` | `LiveStreamFailure.code == 401` | Converts to `SyncFailure.Unauthorised` through `reportFailure` and stops the connection. |

`worthRetryingLive()` adds one important case beyond plain `SyncFailure.worthRetrying`: a `ServerError` with HTTP status `429` counts as retriable. This allows retry-based rate limiting while still permitting other server errors to move into `paused` when they are not otherwise retriable.

The `unauthorised` condition is stronger than the other two because it indicates credentials may be expired or revoked. Therefore the connector aborts the entire connection instead of merely pausing a topic.

**Section sources**
- [LiveSyncConnector.kt:103-110](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt#L103-L110)
- [LiveSyncConnector.kt:142-147](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt#L142-L147)
- [LiveSyncConnector.kt:153-155](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt#L153-L155)

### Why the stream stays owed

If `coordinator.refreshLive` throws, the refresh body catches the exception and returns `true` to indicate that the failure should influence the delay. It does not record a specific topic because none was successfully attributed during that turn. Meanwhile, the corresponding topic remains owed at the coordinator level.

This matters when the stream completed with no payload. Without keeping it owed, the connector would treat the empty stream as “nothing more to do” and leave unprocessed library updates behind. The retry strategy therefore persists until either the event flow resubmits the topic or a terminal failure removes it from work.

**Section sources**
- [LiveSyncConnector.kt:109-125](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt#L109-L125)

### Identity-mismatch handling

The `distinctUntilChangedBy` key includes both `LiveIdentity.from(server)` and the `generation`. `LiveIdentity` itself contains only `account`, `endpoint`, `kind`, `credential`, and `device`.

| Change | Identity change? | Generation change? | Connector action |
|---|---|---|---|
| New server selected | Yes | Also updated via pipeline combination | Close previous identity’s stream, open a new connection. |
| Reachability toggle | No | Yes | Reopen the existing identity’s connection without switching accounts. |
| Credential replacement | Yes | No direct guarantee | Produce a new identity, close the old connection, create a new one. |
| UI trip away then back within grace | No | Yes | Treat as the same identity and reopen if `sourceFor` is now available. |

Because the generation is not part of `LiveIdentity`, the coordinator receives the same account identity on generation changes. The connector intentionally signals “the network answer moved” rather than “change the identity.” Only credential material affects `LiveIdentity`.

**Section sources**
- [LiveSyncConnector.kt:49-66](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt#L49-L66)
- [LiveChanges.kt:6-19](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/LiveChanges.kt#L6-L19)

## Dependency Analysis

```mermaid
classDiagram
    class LiveSyncConnector {
        -CoroutineScope scope
        -MutableStateFlow~Boolean~ active
        -AtomicLong lifecycleGeneration
        -Object lifecycleLock
        -Job stopping
        +foreground() void
        +background() void
        -connected(server, identity, source) suspend void
        -worthRetryingLive(SyncFailure) Boolean
    }

    class PositionSyncCoordinator {
        +liveAccount(identity) void
        +hasLiveWork(identity, excluding) Boolean
        +invalidate(identity, topics) void
        +refreshLive(identity, excluding, refresh) LiveRefresh
    }

    class LiveChanges {
        <<interface>>
        +events(server) Flow~Set~
        +refresh(identity, topics) LiveRefresh
    }

    class LiveIdentity {
        +String account
        +String endpoint
        +ServerKind kind
        +String credential
        +String device
        +from(server) LiveIdentity
    }

    class LiveRetry {
        +delayMillis(failure) Long?
    }

    class LiveStreamFailure {
        +Int code
    }

    class SyncFailure {
        +Boolean worthRetrying
    }

    class RemoteServer {
        +String accountKey
        +String baseUrl
        +ServerKind kind
        +String liseurTokenCipher
        +String accountId
    }

    LiveSyncConnector --> PositionSyncCoordinator : "drives refresh and invalidation"
    LiveSyncConnector --> LiveChanges : "obtained from sourceFor"
    LiveSyncConnector --> LiveIdentity : "derived from RemoteServer"
    LiveSyncConnector --> LiveRetry : "controls backoff"
    LiveSyncConnector --> LiveStreamFailure : "interpreted from stream end"
    LiveSyncConnector --> SyncFailure : "reads retry and terminal decisions"
    LiveChanges --> LiveIdentity : "used as refresh identity"
    LiveChanges --> RemoteServer : "opened from"
```

**Diagram sources**
- [LiveSyncConnector.kt:25-162](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt#L25-L162)
- [LiveChanges.kt:1-35](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/LiveChanges.kt#L1-L35)
- [LiveSyncConnectorTest.kt:1-321](file://app/src/test/kotlin/com/chmouel/liseur/sync/LiveSyncConnectorTest.kt#L1-L321)

**Section sources**
- [LiveSyncConnector.kt:25-162](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt#L25-L162)
- [LiveChanges.kt:1-35](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/LiveChanges.kt#L1-L35)

## Performance Considerations

`LiveSyncConnector` avoids redundant refreshes through three mechanisms:

1. `distinctUntilChangedBy(LiveIdentity, generation)` suppresses duplicate reopen attempts from identical accounts or stability-preserving generation changes.
2. `Channel<Unit>(Channel.CONFLATED)` collapses multiple event batches into at most one refreshed turn.
3. Backoff is reset only after a refresh turn reports no retriable failures. Fixed 15-second spacing applies when work remains after a successful turn.

The `retryJitter` parameter exposes `LiveRetry` randomness. Deterministic jitter is essential for tests verifying that repeated 429 responses do not produce rapid polling. A value of `0.0` produces predictable intervals, allowing exact assertions about the number of refreshes after fixed `advanceTimeBy` periods.

Grace timers add minimal overhead because the timer is launched once per `background()` invocation and cancelled by the next lifecycle transition. Cancellation is explicit, so delayed execution does not keep stale connections alive.

**Section sources**
- [LiveSyncConnector.kt:49-92](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt#L49-L92)
- [LiveSyncConnector.kt:96-151](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt#L96-L151)
- [LiveSyncConnectorTest.kt:126-163](file://app/src/test/kotlin/com/chmouel/liseur/sync/LiveSyncConnectorTest.kt#L126-L163)

## Troubleshooting Guide

### Repeated 429 retries

HTTP 429 is classified as a retriable server error by `worthRetryingLive`. The connector therefore does not put the topic into `paused`; it continues waiting for the next refresh opportunity and applies `LiveRetry` backoff between attempts.

Expected pattern:

1. Event arrives → refresh fails with 429.
2. Topic remains owed.
3. Retry delay grows through `LiveRetry`.
4. Later event or timed wake attempts again.
5. Once the server succeeds, `retry` resets to its initial backoff curve.
6. `owedBooks` are requested outside the coordinator’s turn.

If retries appear too aggressive, check whether `retryJitter` is exposed or overridden. Tests use `retryJitter = { 0.0 }` to produce steady, predictable spacing. Production code uses `Random.nextDouble()`, which preserves variation but does not disable backoff entirely.

**Section sources**
- [LiveSyncConnector.kt:153-155](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt#L153-L155)
- [LiveSyncConnector.kt:111-129](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt#L111-L129)
- [LiveSyncConnectorTest.kt:126-163](file://app/src/test/kotlin/com/chmouel/liseur/sync/LiveSyncConnectorTest.kt#L126-L163)

### Identity-mismatch drops

A connection drop accompanied by `LiveIdentity` changes usually means the credential material in `RemoteServer` changed. Inspect:

| Diagnostic area | Question |
|---|---|
| `LiveIdentity.account` | Is the chosen account stable? |
| `LiveIdentity.endpoint` | Did the base URL change? |
| `LiveIdentity.credential` | Was `liseurTokenCipher` replaced? |
| `lifecycleGeneration` | Did foreground/`reconnectOn` cause a reopen? |
| `Reconnect flow` | Is an external `reconnectOn` emitter firing unexpectedly? |

Remember that `generation` alone cannot tell you whether the account changed, because it is excluded from `LiveIdentity`. A new generation with the same identity means the phone’s reachability answer moved, not that the user switched servers.

The connector responds correctly by:

- Closing the old stream through `stopped.complete(Unit)`.
- Cancelling both `streaming` and `refreshing`.
- Launching a fresh `connected` run for the new identity when `sourceFor` supplies a new `LiveChanges`.

**Section sources**
- [LiveSyncConnector.kt:63-70](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt#L63-L70)
- [LiveSyncConnector.kt:94-151](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt#L94-L151)
- [LiveChanges.kt:6-19](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/LiveChanges.kt#L6-L19)

### Forbidden topic stays paused but other topics still refresh

`SyncFailure.Forbidden` is reported through `reportFailure` and moved into `paused`. The refresh `while` loop excludes those topics through `excluding = paused`, so other live topics continue receiving refresh cycles. On the next foreground resume, the connector treats the resumed activation as a distinct generation and reopens the connection.

The test validates that:

1. `POSITIONS` is refreshed initially.
2. The same topic is omitted after `Forbidden`.
3. `INSIGHTS` is refreshed independently.
4. Resuming foreground restores refresh only for previously worked topics.

**Section sources**
- [LiveSyncConnector.kt:103-116](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt#L103-L116)
- [LiveSyncConnectorTest.kt:83-124](file://app/src/test/kotlin/com/chmouel/liseur/sync/LiveSyncConnectorTest.kt#L83-L124)

### Unsupported streams stop until a new foreground session

A `LiveStreamFailure` carrying a terminal response code does not keep the connector spinning. The retry budget eventually expires, the stream ends, and `connected()` cancels both coroutines. Because `active` remains `true`, the next `foreground()` call raises `lifecycleGeneration`, making the combine output distinct and reopening the source.

Tests verify this sequence by measuring exactly one open before backgrounding, one open after a 15000 ms gap, and a second open once `foreground()` resumes.

**Section sources**
- [LiveSyncConnectorTest.kt:165-199](file://app/src/test/kotlin/com/chmouel/liseur/sync/LiveSyncConnectorTest.kt#L165-L199)
- [LiveSyncConnector.kt:142-151](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt#L142-L151)

### Grace window prevents premature disconnects

If logs show a sudden reconnect immediately after leaving a screen, check whether `foreground()` was called before the 15000 ms grace timer fired. While the timer is pending and `lifecycleGeneration` has been incremented again, `active` remains `true` and the connection survives. Only after the grace timer observes no newer generation does `active` become `false`.

This behavior matches the design intent: a short trip away is not a reason to replay the opening hint or tear down a healthy long-lived socket.

**Section sources**
- [LiveSyncConnector.kt:68-92](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt#L68-L92)
- [LiveSyncConnectorTest.kt:106-124](file://app/src/test/kotlin/com/chmouel/liseur/sync/LiveSyncConnectorTest.kt#L106-L124)

## Conclusion

`LiveSyncConnector` isolates the cost of a foreground-only live socket from identity selection and lifecycle policy. Its generator-aware `distinctUntilChangedBy` decouples “network reachability changed” from “account changed,” while `LiveIdentity` retains only durable account and credential material.

The two-coroutine design cleanly separates:

- Work discovery and retry discipline through `refreshing`.
- Event consumption, invalidation, and stream-end interpretation through `streaming`.

Four terminal conditions guide user-visible and recovery behavior: `Unauthorised`, `Forbidden`, `InsecureTransport`, and retry-budget exhaustion after `401`. The remaining server failures remain owed so that library changes are not silently dropped when a stream closes prematurely. The 15000 ms grace window provides resilience against transient UI transitions without blocking permanent teardown.

For debugging, prefer `retryJitter` control, `reportFailure` inspection, and distinction between identity changes and generation-driven reopen signals.

[No sources needed since this section summarizes without analyzing specific files]