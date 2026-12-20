# PositionSyncWorker: Background & Bootstrap Work Chaining

<cite>
**Referenced Files in This Document**
- [PositionSyncWorker.kt](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncWorker.kt)
- [PositionSyncCoordinator.kt](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt)
- [PositionSync.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/PositionSync.kt)
- [SyncFailure.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/SyncFailure.kt)
- [PositionSyncWorkerTest.kt](file://app/src/test/kotlin/com/chmouel/liseur/sync/PositionSyncWorkerTest.kt)
- [AppContainer.kt](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt)
- [LiseurApplication.kt](file://app/src/main/kotlin/com/chmouel/liseur/LiseurApplication.kt)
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

`PositionSyncWorker` is a `CoroutineWorker` that moves reading-position synchronization off the UI thread. Its purpose is to exchange a book's current position with calibre-web (and other backends) so that closing a book on one device and opening it on another lands on the same page without any user interaction.

The worker is intentionally thin: its `doWork()` only decides *what* to synchronize (one book versus the whole library) and delegates the actual network work to `PositionSyncCoordinator`, which in turn calls into the `PositionSync` implementation. The coordinator owns concurrency, join-semantics, and the carry-on cap; the worker owns WorkManager scheduling, constants, retry policy, and the translation from `SyncOutcome` to `androidx.work.Result`.

This document focuses on the worker class, its public API surface (`pushBook`, `retryBook`, `continueBootstrap`, `schedulePeriodic`), every constant, and how the bootstrap chaining mechanism lets a large library complete beyond two passes without getting stuck.

## Project Structure

The worker lives in the sync package alongside its coordinator, and uses outcome types defined in the remote data layer:

```mermaid
graph TB
    subgraph "Sync Layer"
        Worker["PositionSyncWorker"]
        Coordinator["PositionSyncCoordinator"]
    end

    subgraph "Remote Contract"
        PositionSync["PositionSync<br/>(interface)"]
        Outcome["SyncOutcome<br/>(sealed interface)"]
        Failure["SyncFailure<br/>(sealed interface)"]
    end

    subgraph "Scheduling"
        AppContainer["AppContainer"]
        Application["LiseurApplication"]
    end

    Application --> Worker
    AppContainer --> Worker
    AppContainer --> Coordinator
    Worker --> Coordinator
    Coordinator --> PositionSync
    Outcome --> Worker
    Outcome --> Coordinator
    Failure --> Outcome
```

**Diagram sources**
- [PositionSyncWorker.kt:1-170](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncWorker.kt#L1-L170)
- [PositionSyncCoordinator.kt:1-440](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L1-L440)
- [PositionSync.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/PositionSync.kt#L1-L200)
- [SyncFailure.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/SyncFailure.kt#L1-L200)
- [AppContainer.kt](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt)
- [LiseurApplication.kt](file://app/src/main/kotlin/com/chmouel/liseur/LiseurApplication.kt)

**Section sources**
- [PositionSyncWorker.kt:1-170](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncWorker.kt#L1-L170)

## Core Components

### PositionSyncWorker — a thin `CoroutineWorker` wrapper

`PositionSyncWorker` extends `CoroutineWorker` and receives a `Context` plus `WorkerParameters`. Everything meaningful happens in three places:

| Member | Kind | Responsibility |
|---|---|---|
| `doWork()` | override | Resolves the coordinator, picks the scope, calls `completedResult(coordinator.request(...))` |
| `isBootstrap()` | private | Reads `KEY_CARRYING_ON`; feeds `carryingOn = true` for follow-ups |
| `completedResult(outcome)` | internal | Translates `SyncOutcome` → `androidx.work.Result` |
| `continueBootstrap(context)` | public companion | Chains the next bootstrap pass |
| `pushBook(context, bookUrl)` | public companion | Enqueues one book push, expedited, append-or-replace |
| `retryBook(context, bookUrl)` | public companion | Enqueues one book retry, non-expedited, keep |
| `enqueueBook(context, ...)` | private companion | Shared path: constraints, backoff, expedited fallback, unique key |
| `schedulePeriodic(context)` | public companion | Registers the hourly periodic job |

**Section sources**
- [PositionSyncWorker.kt:29-39](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncWorker.kt#L29-L39)
- [PositionSyncWorker.kt:40-45](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncWorker.kt#L40-L45)
- [PositionSyncWorker.kt:48-62](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncWorker.kt#L48-L62)

## Architecture Overview

The high-level sequence for a single book push is:

```mermaid
sequenceDiagram
    participant App as "App / ReaderViewModel"
    participant Worker as "PositionSyncWorker.doWork()"
    participant Coord as "PositionSyncCoordinator"
    participant Sync as "PositionSync (implementation)"

    App->>Worker: enqueueUniqueWork("position-sync:{bookUrl}", EXPEDITED)
    Worker->>Worker: inputData.getString(KEY_BOOK_URL)
    alt bookUrl != null
        Worker->>Coord: request(SyncScope.Book(bookUrl, false), carryingOn=false)
    else bookUrl == null
        Worker->>Coord: request(SyncScope.Full, carryingOn=false)
    end
    Coord->>Sync: syncBook(bookUrl, forceLookup=false) or syncAll()
    Sync-->>Coord: SyncOutcome
    Coord-->>Worker: SyncOutcome
    Worker->>Worker: completedResult(outcome)
    Worker-->>App: Result.retry / Result.failure / Result.success
```

**Diagram sources**
- [PositionSyncWorker.kt:31-39](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncWorker.kt#L31-L39)
- [PositionSyncWorker.kt:120-166](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncWorker.kt#L120-L166)
- [PositionSyncCoordinator.kt:200-290](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L200-L290)

## Detailed Component Analysis

### `doWork()` — scope selection via `KEY_BOOK_URL`

`doWork()` performs three steps:

1. **Resolve the coordinator.** It reads `applicationContext.container.positionSync` — the dependency-injection container — rather than instantiating anything itself. This keeps the worker testable and decouples it from a singleton lookup.
2. **Extract `KEY_BOOK_URL`.** If the key is present, the scope is `SyncScope.Book(it, forceLookup = false)`. The comment explains why: closing a book should reconcile just that one book, which is fast and keeps the common case off the network longer. With `forceLookup = false`, the coordinator may be satisfied by an earlier run that can skip books (see `canSatisfy`).
3. **Fall back to full.** When `KEY_BOOK_URL` is absent, the scope is `SyncScope.Full`, meaning the whole library is reconciled.

Finally it calls `coordinator.request(scope, carryingOn = isBootstrap())` and hands the result to `completedResult(...)`.

**Section sources**
- [PositionSyncWorker.kt:31-39](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncWorker.kt#L31-L39)
- [PositionSyncCoordinator.kt:385-416](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L385-L416)

### `completedResult(outcome)` — translating outcomes to WorkManager results

This is the most important method for correctness. It maps `SyncOutcome` to `androidx.work.Result`:

| Input `SyncOutcome` | Output `Result` | Rationale |
|---|---|---|
| Any outcome where `continuation == true` | `Result.success()` | A coordinator-scheduled successor exists; failing would cancel it even though the report is accurate |
| `SyncOutcome.Failure` with `worthRetrying == false` | `Result.failure()` | Permanent failure — do not burn battery re-attempting |
| `SyncOutcome.Partial` with `worthRetrying == false` | `Result.failure()` | Some books settled, some did not; the reason dictates retry behavior |
| Any outcome with `worthRetrying == true` | `Result.retry()` | Let WorkManager apply the exponential backoff and try again later |
| `SyncOutcome.NotApplicable` | `Result.success()` | No account/nothing to send — nothing failed |
| `SyncOutcome.Success` | `Result.success()` | Positions were exchanged |
| `SyncOutcome.Incomplete` | `Result.success()` (via continuation) | More bounded work is ready |

The critical shortcut is the `continuation` check at the top: if the coordinator has already scheduled a follow-up, this run must *succeed* so WorkManager does not cancel the appended successor. See the discussion of the bootstrap chain below.

The mapping for `Failure`/`Partial` branches collapses both into the same branch, then consults `failure.worthRetrying`. That property is defined on `SyncFailure`: transient failures (`Offline`, `Timeout`, `Malformed`, `StaleIdentity`) and `ServerError` with code ≥ 500 are worth retrying; auth errors, forbidden, not found, insecure transport, local-network blocked, unresolved positions/statuses are not.

**Section sources**
- [PositionSyncWorker.kt:48-62](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncWorker.kt#L48-L62)
- [SyncFailure.kt:75-89](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/SyncFailure.kt#L75-L89)
- [PositionSyncWorkerTest.kt:12-37](file://app/src/test/kotlin/com/chmouel/liseur/sync/PositionSyncWorkerTest.kt#L12-L37)

### Constants reference

| Constant | Visibility | Value | Purpose |
|---|---|---|---|
| `KEY_BOOK_URL` | `const val` | `"book_url"` | Data key holding the book URL chosen by the caller |
| `KEY_CARRYING_ON` | `private const val` | `"carrying_on"` | Data key indicating this run is a follow-up requested by a previous run |
| `FULL_SYNC` | `private const val` | `"position-sync"` | Base name used to build the unique key `$FULL_SYNC:$bookUrl` |
| `PERIODIC_SYNC` | `private const val` | `"position-sync-periodic"` | Unique key for the hourly periodic job |
| `BOOTSTRAP_SYNC` | `private const val` | `"position-sync-bootstrap"` | Unique name for the bootstrap follow-up chain |
| `BOOTSTRAP_DELAY_SECONDS` | `private const val` | `15L` | Seconds before carrying on with a connection still finding its feet |
| `onNetwork` | `private val` | `Constraints(NetworkType.CONNECTED)` | Network constraint reused across all enqueued work |
| `MAX_CARRY_ONS` | coordinator companion | `25` | Backstop cap on consecutive carry-ons |

Note that only `KEY_BOOK_URL` and `FULL_SYNC` are `public/internal` enough to be visible outside the class; `KEY_CARRYING_ON`, `PERIODIC_SYNC`, `BOOTSTRAP_SYNC`, and `BOOTSTRAP_DELAY_SECONDS` are private because they are consumed internally or through the public functions.

**Section sources**
- [PositionSyncWorker.kt:48-95](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncWorker.kt#L48-L95)
- [PositionSyncCoordinator.kt:186-188](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L186-L188)

### `continueBootstrap(context)` — the append strategy

```kotlin
fun continueBootstrap(context: Context) {
    WorkManager.getInstance(context).enqueueUniqueWork(
        BOOTSTRAP_SYNC,
        ExistingWorkPolicy.APPEND_OR_REPLACE,
        OneTimeWorkRequestBuilder<PositionSyncWorker>()
            .setConstraints(onNetwork)
            .setInputData(Data.Builder().putBoolean(KEY_CARRYING_ON, true).build())
            .setInitialDelay(BOOTSTRAP_DELAY_SECONDS, TimeUnit.SECONDS)
            .build(),
    )
}
```

Two design decisions dominate this function:

1. **`APPEND_OR_REPLACE` instead of `KEEP`.** The comment is explicit: the run asking for the bootstrap is very often the *previous follow-up*. If WorkManager saw its own unique name still running, it would drop the new request entirely. By appending, the next pass queues behind the one that asked for it, so a library needing three passes chains past the first two. Without append, a three-pass library stops after two.
2. **A fresh unique name per bootstrap.** `BOOTSTRAP_SYNC` is its own unique name, so chaining a bootstrap neither disturbs a book's own queued sync (`"$FULL_SYNC:$bookUrl"`) nor inherits the exponential backoff that belongs to *failures*. The 15-second initial delay keeps it from being read as a tight loop against the server while remaining short enough that a reader who just connected an account sees the shelf fill rather than walking away and coming back.

**Section sources**
- [PositionSyncWorker.kt:96-118](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncWorker.kt#L96-L118)

### `pushBook(context, bookUrl)` and `retryBook(context, bookUrl)`

Both delegate to the shared private `enqueueBook`:

| Function | Policy | Expedited | Backoff | Meaning |
|---|---|---|---|---|
| `pushBook` | `ExistingWorkPolicy.APPEND_OR_REPLACE` | Yes | Exponential | Called when a book is closed; overwrites any in-flight book sync and runs promptly on API 31+ |
| `retryBook` | `ExistingWorkPolicy.KEEP` | No | Exponential | Retries a failed foreground send without resetting existing backoff |
| `enqueueBook` (shared) | parameter | parameter | Always `EXPONENTIAL` starting at 1 minute | Builds the request, applies network constraints, optionally sets expedited, and enqueues uniquely under `"$FULL_SYNC:$bookUrl"` |

Key detail in `enqueueBook`: the backoff criteria are always `BackoffPolicy.EXPONENTIAL` with an initial delay of 1 minute. This means a `retryBook` call using `KEEP` preserves whatever backoff was accumulated by the prior attempt — the caller explicitly does not want to reset it.

**Section sources**
- [PositionSyncWorker.kt:120-166](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncWorker.kt#L120-L166)

### Expedited work and the SDK guard

`enqueueBook` conditionally configures expedited work:

```
if (expedited && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
    request.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
}
```

- On Android 12 (API 31, `Build.VERSION_CODES.S`) and above, a closed-book push requests prompt execution via `setExpedited`.
- If the expedited quota is unavailable, `RUN_AS_NON_EXPEDITED_WORK_REQUEST` tells WorkManager to run it as ordinary work instead of dropping it — no crash, no lost sync.
- Below API 31, expedited work is not configured at all. The comments explain why: below that level expedited work requires a foreground notification, and a few dozen bytes of position do not justify paying that cost, so older phones keep the plain job.

**Section sources**
- [PositionSyncWorker.kt:138-150](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncWorker.kt#L138-L150)

### `schedulePeriodic(context)` and the unique-key naming strategy

```kotlin
fun schedulePeriodic(context: Context) {
    WorkManager.getInstance(context).enqueueUniquePeriodicWork(
        PERIODIC_SYNC,
        ExistingPeriodicWorkPolicy.UPDATE,
        PeriodicWorkRequestBuilder<PositionSyncWorker>(1, TimeUnit.HOURS)
            .setConstraints(onNetwork)
            .build(),
    )
}
```

- **Unique key:** `PERIODIC_SYNC = "position-sync-periodic"`. A single identifier means repeated calls cannot accumulate duplicate jobs.
- **Policy:** `ExistingPeriodicWorkPolicy.UPDATE`. The documentation notes this deliberately uses `UPDATE` rather than `KEEP` — otherwise every phone that already has the old six-hourly wifi-only job would keep it forever and none of this would reach people who need it.
- **Interval:** 1 hour, which is WorkManager's minimum for periodic work.
- **Constraints:** `NetworkType.CONNECTED` — any network will do.

Why not Wi-Fi only? The comment states the rationale clearly: a reading position is a few dozen bytes, less than a single cover thumbnail, and the cost of being frugal was a reader picking up a phone on mobile data and finding the wrong page. Connectivity is what matters; being considerate about radio type is not worth sending the user to the wrong chapter.

`schedulePeriodic` is invoked once from `LiseurApplication`, keeping the app start side effect out of the library code.

**Section sources**
- [PositionSyncWorker.kt:168-170](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncWorker.kt#L168-L168)
- [LiseurApplication.kt:68](file://app/src/main/kotlin/com/chmouel/liseur/LiseurApplication.kt#L68)

### How the carry-on cap interacts with the coordinator

The worker reports `carryingOn = isBootstrap()` into the coordinator. Inside `PositionSyncCoordinator`, `carryOn` increments a counter, but only if the counter is below `MAX_CARRY_ONS` (25). The counter resets to zero whenever a run is *not* a carry-on, and again whenever a run completes without `continuation`.

This cap is the backstop against a broken accounting that would otherwise cause a sync every fifteen seconds for as long as the phone is on. Reaching the cap leaves the rest to the next app start or refresh, exactly as it was before — and either of those starts the count over, since the cap is a guard against a run that keeps asking for itself, not a limit on how much a reader may sync.

**Section sources**
- [PositionSyncCoordinator.kt:126-148](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L126-L148)
- [PositionSyncCoordinator.kt:273-283](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L273-L283)
- [PositionSyncWorker.kt:40-45](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncWorker.kt#L40-L45)

### Public API to work-type and policy table

| Public API | Work type | Unique key | Policy | Constraints | Backoff | Expedited |
|---|---|---|---|---|---|---|
| `pushBook(context, bookUrl)` | `OneTimeWorkRequest` | `position-sync:{bookUrl}` | `APPEND_OR_REPLACE` | CONNECTED | EXPONENTIAL, 1 min | Yes (≥ S), fallback RUN_AS_NON_EXPEDITED |
| `retryBook(context, bookUrl)` | `OneTimeWorkRequest` | `position-sync:{bookUrl}` | `KEEP` | CONNECTED | EXPONENTIAL, 1 min | No |
| `continueBootstrap(context)` | `OneTimeWorkRequest` | `position-sync-bootstrap` | `APPEND_OR_REPLACE` | CONNECTED | None (no backoff set) | No |
| `schedulePeriodic(context)` | `PeriodicWorkRequest` | `position-sync-periodic` | `UPDATE` | CONNECTED | None | No |

**Section sources**
- [PositionSyncWorker.kt:96-170](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncWorker.kt#L96-L170)

### Class diagram of the sync contract

```mermaid
classDiagram
    class SyncScope {
        <<sealed>>
    }
    class Full {
        <<data object>>
    }
    class Manual {
        <<data object>>
    }
    class Book {
        +string bookUrl
        +bool forceLookup
    }

    class SyncOutcome {
        <<sealed>>
        +bool continuation
    }
    class Success {
        <<data object>>
    }
    class Incomplete {
        <<data object>>
        +bool continuation = true
    }
    class Partial {
        +SyncFailure reason
        +bool continuation
    }
    class NotApplicable {
        <<data object>>
    }
    class Failure {
        +SyncFailure reason
        +bool continuation
    }

    class SyncFailure {
        <<sealed>>
        +bool worthRetrying
    }
    class Offline
    class Timeout
    class Unauthorised
    class Forbidden
    class NotFound
    class ServerError {
        +int code
    }
    class Malformed
    class InsecureTransport
    class StaleIdentity
    class PositionUnresolved
    class StatusUnresolved
    class LocalNetworkBlocked

    SyncScope <|-- Full
    SyncScope <|-- Manual
    SyncScope <|-- Book
    SyncOutcome <|-- Success
    SyncOutcome <|-- Incomplete
    SyncOutcome <|-- Partial
    SyncOutcome <|-- NotApplicable
    SyncOutcome <|-- Failure
    SyncFailure <|-- Offline
    SyncFailure <|-- Timeout
    SyncFailure <|-- Unauthorised
    SyncFailure <|-- Forbidden
    SyncFailure <|-- NotFound
    SyncFailure <|-- ServerError
    SyncFailure <|-- Malformed
    SyncFailure <|-- InsecureTransport
    SyncFailure <|-- StaleIdentity
    SyncFailure <|-- PositionUnresolved
    SyncFailure <|-- StatusUnresolved
    SyncFailure <|-- LocalNetworkBlocked
    Partial --> SyncFailure : "reason"
    Failure --> SyncFailure : "reason"
```

**Diagram sources**
- [PositionSync.kt:1-75](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/PositionSync.kt#L1-L75)
- [SyncFailure.kt:1-90](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/SyncFailure.kt#L1-L90)

## Dependency Analysis

```mermaid
flowchart TD
    AppStart["LiseurApplication<br/>schedulePeriodic()"] --> Worker["PositionSyncWorker"]
    AppContainer["AppContainer<br/>carryOn / pushBook / retryBook"] --> Worker
    Worker --> Container["applicationContext.container.positionSync"]
    Container --> Coordinator["PositionSyncCoordinator"]
    Coordinator --> SyncInterface["PositionSync (implementation)"]
    Worker --> WM["WorkManager"]
    Coordinator --> CarryOnCallback{"carryOn ?"}
    CarryOnCallback -->|Yes| Bootstrap["continueBootstrap()<br/>APPEND_OR_REPLACE"]
    CarryOnCallback -->|No| Done(["done"])
    Bootstrap --> WM
```

**Diagram sources**
- [PositionSyncWorker.kt:31-39](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncWorker.kt#L31-L39)
- [PositionSyncWorker.kt:96-118](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncWorker.kt#L96-L118)
- [AppContainer.kt](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt)
- [LiseurApplication.kt](file://app/src/main/kotlin/com/chmouel/liseur/LiseurApplication.kt)

**Section sources**
- [PositionSyncWorker.kt:1-170](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncWorker.kt#L1-L170)
- [PositionSyncCoordinator.kt:1-440](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L1-L440)

## Performance Considerations

The worker and coordinator are designed around several deliberate performance choices:

- **Offloading scope decision to WorkManager.** Network I/O happens inside the coordinator's detached `Job`, never on the caller's dispatcher. The doc comment in the coordinator explains that blocking network calls ignore cancellation, so a caller running the work itself would stay inside connect timeouts regardless of any deadline it set. Detaching means the caller merely awaits and can stop doing so immediately.
- **`forceLookup = false` for book closures.** Closing a book picks the narrowest scope and allows an earlier run to answer, avoiding unnecessary work for the common case.
- **Exponential backoff on retries.** Failed book sends back off exponentially starting at one minute, preventing tight loops against a struggling server.
- **15-second initial delay on bootstrap chains.** This is described as long enough not to read as a tight loop, yet short enough that a newly connected account appears to populate the shelf quickly.
- **Carry-on cap of 25.** Without it, a mistake in accounting would produce a sync every fifteen seconds for as long as the phone is on — somebody's battery and somebody's data.
- **`NetworkType.CONNECTED` instead of Wi-Fi-only.** A position is a few dozen bytes; conserving Wi-Fi costs far more than the data, since it leads to the wrong page on mobile connections.
- **Eager cancellation of appended work.** `completedResult` returns success whenever `continuation` is set, so WorkManager does not cancel the coordinator-scheduled successor.

**Section sources**
- [PositionSyncWorker.kt:48-62](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncWorker.kt#L48-L62)
- [PositionSyncWorker.kt:96-118](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncWorker.kt#L96-L118)
- [PositionSyncWorker.kt:138-150](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncWorker.kt#L138-L150)
- [PositionSyncCoordinator.kt:200-230](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L200-L230)
- [PositionSyncCoordinator.kt:126-148](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L126-L148)

## Troubleshooting Guide

| Symptom | Likely cause | Where to look |
|---|---|---|
| Bootstrap chain stalls after two passes | Using `KEEP` instead of `APPEND_OR_REPLACE` for bootstrap; WorkManager drops its own running name | `continueBootstrap` policy |
| Book sync is slow on the first close after install | Expected — the bootstrap chain waits 15 s before carrying on with a connection still finding its feet | `BOOTSTRAP_DELAY_SECONDS` |
| Periodic sync never runs on mobile | Intended; `NetworkType.CONNECTED` accepts any connectivity | `onNetwork` |
| Retry does not reschedule | The outcome reported `NotApplicable` or `Success`; `completedResult` returns `Result.success()` | `completedResult` branch for non-failure outcomes |
| Battery drained on a broken server | Carried on capped at 25 consecutive carry-ons; if exceeded the chain stops | `MAX_CARRY_ONS` in the coordinator |
| Permission error logged but no retry | `worthRetrying` is `false` for `Unauthorised`, `Forbidden`, `NotFound`, `InsecureTransport`, `LocalNetworkBlocked`, `PositionUnresolved`, `StatusUnresolved` | `SyncFailure.worthRetrying` |
| Duplicate periodic jobs accumulating | Should not happen — `PERIODIC_SYNC` is a unique key and `UPDATE` replaces rather than duplicates | `schedulePeriodic` |

**Section sources**
- [PositionSyncWorker.kt:48-62](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncWorker.kt#L48-L62)
- [PositionSyncWorker.kt:96-170](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncWorker.kt#L96-L170)
- [SyncFailure.kt:75-89](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/SyncFailure.kt#L75-L89)
- [PositionSyncCoordinator.kt:186-188](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L186-L188)

## Conclusion

`PositionSyncWorker` is a carefully minimal bridge between `androidx.work` and the application's sync contract. Its responsibilities break down cleanly:

- `doWork()` resolves the coordinator from the DI container, extracts `KEY_BOOK_URL`, and selects `SyncScope.Book(bookUrl, forceLookup = false)` versus `SyncScope.Full`.
- `completedResult()` is the translation layer, returning `Result.success()` for `continuation` (protecting coordinator-scheduled successors) and `NotApplicable`, and routing `Failure`/`Partial` through `worthRetrying` to choose `Result.retry()` or `Result.failure()`.
- The constants `FULL_SYNC`, `PERIODIC_SYNC`, and `BOOTSTRAP_SYNC` give stable unique keys; `KEY_BOOK_URL` and `KEY_CARRYING_ON` carry scoped intent through WorkManager `Data`.
- `continueBootstrap()` uses `APPEND_OR_REPLACE` precisely so a library needing three passes chains beyond the first two — the central reason the function exists.
- `pushBook` (append-or-replace, expedited on API 31+) and `retryBook` (keep, non-expedited) share `enqueueBook`, which layers network constraints, exponential backoff, the SDK-gated expedited fallback, and the unique key `$FULL_SYNC:$bookUrl`.
- `schedulePeriodic()` registers an hourly periodic job under `position-sync-periodic` with `UPDATE`, using `NetworkType.CONNECTED` because a few dozen bytes of position are not worth deferring until Wi-Fi.
- The carry-on cap documented in `PositionSyncCoordinator` (25) is the final safety net against tight loops.

Together these pieces ensure reading positions move off the UI thread, retry sensibly, chain correctly across large libraries, and never burn battery on permanent failures.