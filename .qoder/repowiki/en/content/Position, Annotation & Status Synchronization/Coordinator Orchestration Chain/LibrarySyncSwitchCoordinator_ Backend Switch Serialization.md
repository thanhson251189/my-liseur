# LibrarySyncSwitchCoordinator: Backend Switch Serialization

<cite>
**Referenced Files in This Document **
- [LibrarySyncSwitchCoordinator.kt](file://app/src/main/kotlin/com/chmouel/liseur/sync/LibrarySyncSwitchCoordinator.kt)
- [RemoteAccountRepository.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteAccountRepository.kt)
- [DriveLibrarySync.kt](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveLibrarySync.kt)
- [AppContainer.kt](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt)
- [LibrarySyncBackendFactory.kt](file://app/src/play/kotlin/com/chmouel/liseur/providers/LibrarySyncBackendFactory.kt)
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

`LibrarySyncSwitchCoordinator` is a small, single-responsibility mutual-exclusion coordinator for the automatic library-sync backend switch protocol in Liseur Android. It exists to serialize two mutually exclusive ways the app can become "active" for syncing:

- The main catalog server path, exposed through `RemoteAccountRepository`, which persists its connection state into `RemoteServer` row `id = 1`.
- Any flavor-registered `LibrarySyncBackend`, such as the Play-only Google Drive implementation under `com.chmouel.liseur.drive`.

Both paths write and clear each other's coordination state across *separate databases*. Without a shared lock, an overlapping publish or connect on the main-server path and an activation/deactivation on the external-backend path could read and clear a peer marker that the other side had not yet committed. The worst practical failure mode is leaving both sync backends effectively active at once, which duplicates position publishing and produces confusing dual-state bookkeeping.

The class deliberately exposes only one public entry point: `withSwitchLock(block: suspend () -> T): T`. Every caller that reads or writes either side's account state must enter the same `Mutex`, so the critical section always covers the full inspect-and-act transition, even when that transition crosses multiple tables.

This document explains why the lock is needed, how it is wired into the composition root, where it wraps activate/deactivate flows alongside `PositionSyncWorker`, and how to use it correctly without deadlocking.

## Project Structure

The relevant source tree is concentrated around three places:

- `app/src/main/kotlin/com/chmouel/liseur/sync/LibrarySyncSwitchCoordinator.kt` defines the coordinator and its single method.
- `app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteAccountRepository.kt` holds the shared instance and uses it when publishing or restoring the main server.
- `app/src/play/kotlin/com/chmouel/liseur/drive/DriveLibrarySync.kt` holds another instance and gates every activation, deactivation, and conflict-resolution commit behind it.
- `app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt` builds one `librarySyncSwitchCoordinator` and wires it into both the repository and the flavor backend factory.
- `app/src/play/kotlin/com/chmouel/liseur/providers/LibrarySyncBackendFactory.kt` forwards the same shared instance into the Google Drive implementation.

```mermaid
graph TB
    Coordinator["LibrarySyncSwitchCoordinator<br/>single Mutex"]
    Repository["RemoteAccountRepository<br/>main-server path"]
    Factory["LibrarySyncBackendFactory<br/>Play build"]
    Drive["DriveLibrarySync<br/>flavor LibrarySyncBackend"]
    Container["AppContainer<br/>composition root"]
    Position["PositionSyncCoordinator<br/>PositionSyncWorker pipeline"]

    Container --> Coordinator
    Container --> Repository
    Container --> Factory
    Factory --> Drive
    Repository -->|beforeMainServerChange| Coordinator
    Drive -->|switchCoordinator| Coordinator
    Repository -->|position flow| Position
    Drive -->|positionPeer| Position
```

**Diagram sources **
- [LibrarySyncSwitchCoordinator.kt:1-18](file://app/src/main/kotlin/com/chmouel/liseur/sync/LibrarySyncSwitchCoordinator.kt#L1-L18)
- [RemoteAccountRepository.kt:220-295](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteAccountRepository.kt#L220-L295)
- [DriveLibrarySync.kt:1-958](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveLibrarySync.kt#L1-L958)
- [AppContainer.kt:790-850](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L790-L850)
- [AppContainer.kt:1135-1210](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L1135-L1210)
- [LibrarySyncBackendFactory.kt:1-56](file://app/src/play/kotlin/com/chmouel/liseur/providers/LibrarySyncBackendFactory.kt#L1-L56)

**Section sources**
- [LibrarySyncSwitchCoordinator.kt:1-18](file://app/src/main/kotlin/com/chmouel/liseur/sync/LibrarySyncSwitchCoordinator.kt#L1-L18)
- [RemoteAccountRepository.kt:220-295](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteAccountRepository.kt#L220-L295)
- [DriveLibrarySync.kt:1-958](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveLibrarySync.kt#L1-L958)
- [AppContainer.kt:790-850](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L790-L850)
- [AppContainer.kt:1135-1210](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L1135-L1210)
- [LibrarySyncBackendFactory.kt:1-56](file://app/src/play/kotlin/com/chmouel/liseur/providers/LibrarySyncBackendFactory.kt#L1-L56)

## Core Components

### LibrarySyncSwitchCoordinator

The whole class is a thin wrapper:

- A private field holding a `kotlinx.coroutines.sync.Mutex`.
- One generic `suspend` function, `withSwitchLock`, which delegates to `mutex.withLock { block() }`.
- No public fields, properties, configuration flags, or additional synchronization primitives.

The KDoc states the invariant precisely: because the main server (`id = 1`) and any flavor-registered `LibrarySyncBackend` persist state in separate databases, an overlapping server publish and external-backend activation may inspect and clear the other's state before either commits, which would leave both active.

Because the object is constructed once by `AppContainer` and injected into both consumers, a single process sees exactly one lock. Coroutines from different dispatcher threads can call `withSwitchLock` concurrently; only one will hold the `Mutex` at a time, and the rest await reentrantly.

A minimal usage shape—without copying real code—is: take the shared coordinator, wrap a two-branch operation that inspects one database, then acts on the other, inside `withSwitchLock { }`, and let cancellation propagate normally out of the block.

**Section sources**
- [LibrarySyncSwitchCoordinator.kt:1-18](file://app/src/main/kotlin/com/chmouel/liseur/sync/LibrarySyncSwitchCoordinator.kt#L1-L18)

### Why a Kotlin coroutine Mutex

Two design reasons make the coroutines-native mutex the correct choice here instead of a `java.util.concurrent` primitive:

1. **Cancellation compatibility.** Both callers are suspending functions whose blocks contain Room transactions, network-backed setup work, and WorkManager scheduling. A native `Mutex` participates in structured concurrency and stops waiting if its owning job is cancelled. A plain `ReentrantLock` would have to be manually tracked and explicitly interrupted, leaking cancellation semantics.
2. **Uniform asynchronous contract.** `withSwitchLock` returns `T` directly and throws the original exception if the block fails, so callers do not need a nested `lock()`/`unlock()` pairing and cannot accidentally leave the lock unlocked after I/O errors.

There is no global `var switchCoordinator` anywhere; `AppContainer` declares a `val` once and passes it by constructor parameter into both consumers. This keeps the critical section bounded to one application-process-wide pair of coordinating processes.

**Section sources**
- [LibrarySyncSwitchCoordinator.kt:1-18](file://app/src/main/kotlin/com/chmouel/liseur/sync/LibrarySyncSwitchCoordinator.kt#L1-L18)

## Architecture Overview

```mermaid
sequenceDiagram
    participant Caller as "Caller coroutine"
    participant Repo as "RemoteAccountRepository"
    participant Coord as "LibrarySyncSwitchCoordinator"
    participant MainDB as "RemoteServer row id=1"
    participant Drive as "DriveLibrarySync"
    participant Store as "drive_sync.db"

    Caller->>Repo: store(kind, credentials, capabilities)
    Repo->>Coord: withSwitchLock { ... }
    alt Lock held by this caller
        Coord-->>Repo: lock acquired
        Repo->>Repo: beforeMainServerChange()
        Repo->>MainDB: retire / upsert server row
        Repo-->>Coord: block returns
        Coord-->>Repo: release lock
    else Another consumer owns the lock
        Coord-->>Repo: wait until released
    end
    Note over Repo,Store: Drive activation runs the same withSwitchLock around drive_sync.db commits.<br/>Overlapping sequences are queued, so neither side clears the other's pending state.
    Caller->>Drive: activateAccount(permissionId, email)
    Drive->>Coord: withSwitchLock { ... }
    Drive->>Store: open and install schema
    Drive->>Repo: disconnect current main server
    Drive->>Store: set account ACTIVE
    Drive-->>Coord: release lock
```

**Diagram sources **
- [RemoteAccountRepository.kt:600-710](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteAccountRepository.kt#L600-L710)
- [DriveLibrarySync.kt:600-765](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveLibrarySync.kt#L600-L765)
- [LibrarySyncSwitchCoordinator.kt:1-18](file://app/src/main/kotlin/com/chmouel/liseur/sync/LibrarySyncSwitchCoordinator.kt#L1-L18)

## Detailed Component Analysis

### How `LibrarySyncSwitchCoordinator` is created and shared

`AppContainer` defines a property named `librarySyncSwitchCoordinator` and injects it twice:

- Into `RemoteAccountRepository`'s `switchCoordinator` constructor argument, so main-server publication also invokes `beforeMainServerChange`, which resolves to `librarySync.deactivate()`.
- Into `LibrarySyncBackendFactory.create(...)`, which constructs `DriveLibrarySync` and binds `beforeServerDisconnect` to cancelling calibre bulk downloads.

`AppContainer` also builds a composite `PositionSyncCoordinator` that routes reading-position updates through:

- A routed local-network catalog path guarded by LAN availability.
- A KOReader/KOSYNC path.
- `librarySync.positionPeer` for the flavor backend.

That order matters: position work does not itself take the switch lock, but running through one composite ensures the ordering rules in each worker still apply while the actual account-change critical sections are serialized separately by the coordinator.

```mermaid
flowchart TD
    Start(["AppContainer construction"]) --> MakeCoordinator["Create shared librarySyncSwitchCoordinator"]
    MakeCoordinator --> BuildRepo["Build RemoteAccountRepository with switchCoordinator"]
    BuildRepo --> RegisterDeactivate{"Register beforeMainServerChange = librarySync.deactivate"}
    RegisterDeactivate --> BuildFactory["Build LibrarySyncBackendFactory"]
    BuildFactory --> WireFactory["Forward same switchCoordinator into DriveLibrarySync"]
    WireFactory --> BuildPosition["Build PositionSyncCoordinator"]
    BuildPosition --> AttachPeers["Attach routed catalog, kosync, and librarySync.positionPeer"]
    AttachPeers --> Ready(["Application services ready"])
```

**Diagram sources **
- [AppContainer.kt:790-850](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L790-L850)
- [AppContainer.kt:1135-1210](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L1135-L1210)
- [LibrarySyncBackendFactory.kt:1-56](file://app/src/play/kotlin/com/chmouel/liseur/providers/LibrarySyncBackendFactory.kt#L1-L56)

**Section sources**
- [AppContainer.kt:790-850](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L790-L850)
- [AppContainer.kt:1135-1210](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L1135-L1210)
- [LibrarySyncBackendFactory.kt:1-56](file://app/src/play/kotlin/com/chmouel/liseur/providers/LibrarySyncBackendFactory.kt#L1-L56)

### Main-server path usage

`RemoteAccountRepository` receives the coordinator as a constructor property and uses it in three places:

1. **Backup restoration.** `restoreBackup(server)` enters the switch lock when restoring to a non-null server, calls `beforeMainServerChange()` first, then performs its own `retireForAccountSwitch()` and table updates inside `changingAccount { inTransaction { ... } }`. A null restore bypasses the lock entirely because nothing is being published against the server slot.
2. **Custom-server publication.** `publishCustom(...)` wraps the whole `changingAccount { inTransaction { storeLocked(...) } }` block plus any KOReader pairing adoption or forget in the lock, again calling `beforeMainServerChange()` at the top.
3. **Generic store path.** `store(kind, credentials, capabilities)` — used by other connection methods — calls `beforeMainServerChange()` outside the transaction but inside the switch lock, then runs `changingAccount { inTransaction { storeLocked(...) } }` inside it. It calls `relinkUploads()` after releasing the lock, intentionally keeping I/O outside the critical section.

The consistent pattern is: **enter the lock → deactivate any currently active external backend → acquire ownership of the account tables → commit**.

```mermaid
flowchart TD
    Entry(["restoreBackup / store / publishCustom"]) --> HasServer{"Are we publishing a non-null server?"}
    HasServer -->|No| DirectCommit["Run restoreLocked without the switch lock"]
    HasServer -->|Yes| AcquireLock["switchCoordinator.withSwitchLock { ... }"]
    AcquireLock --> DeactivateExternal["beforeMainServerChange() resolves to librarySync.deactivate()"]
    DeactivateExternal --> ChangeAccount["changingAccount { inTransaction { ... } }"]
    ChangeAccount --> Commit["Commit RemoteServer row and related tables"]
    Commit --> ReleaseLock["Exit withSwitchLock and release Mutex"]
    ReleaseLock --> PostWork["Call relinkUploads()"]
    DirectCommit --> Done(["State published or reverted"])
    PostWork --> Done
```

**Diagram sources **
- [RemoteAccountRepository.kt:220-295](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteAccountRepository.kt#L220-L295)
- [RemoteAccountRepository.kt:600-710](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteAccountRepository.kt#L600-L710)

**Section sources**
- [RemoteAccountRepository.kt:220-295](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteAccountRepository.kt#L220-L295)
- [RemoteAccountRepository.kt:600-710](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteAccountRepository.kt#L600-L710)

### Flavor backend usage

`DriveLibrarySync` holds its own `switchCoordinator` property, supplied by the factory. Its documented behavior is to enforce mutual exclusion with the main `RemoteServer` (`id = 1`) while leaving browse-only catalogs (`id > 1`) and KOSYNC pairings untouched.

It enters the lock around several distinct operations:

- **Deleting a book from the synced library.** The delete goes inside `changeEngine.withSyncLock { switchCoordinator.withSwitchLock { ... } }`, with the innermost check returning early if the active permission ID changed while waiting.
- **Resolving conflicts.** Similarly nested as `sync mutex -> switch lock`, matching the order expected by `DriveChangeEngine.sync`. A cover prefetch happens *before* acquiring either lock, so remote metadata is not fetched while holding synchronization.
- **Marking an account needing reconnect.** `markNeedsReconnectIfActive(...)` checks whether its own `permissionId` is still active while the lock is held, preventing stale work from winning a race with a newer switch.
- **Restoring paused account state.** `restoreAccountState(...)` compares `pendingSwitchPreviousState` inside a `store.withTransaction` block held by the switch lock. If the marker no longer matches what was recorded during pause, the restore aborts silently so a later completed switch is not undone.
- **Activating an account.** `activateAccount(...)` rechecks `remoteAccount.current()` under the switch lock because the user's confirmation happened outside it. It opens and installs `drive_sync.db`, disconnects the live main server through `beforeServerDisconnect()` plus `remoteAccount.disconnect(preserveHistoryStubs = true)`, pauses all previously active accounts, and finally sets the requested account `ACTIVE`.

```mermaid
stateDiagram-v2
    [*] --> NotConnected
    NotConnected --> Paused : "pauseForPendingSwitch(previous)"
    Paused --> Active : "restoreAccountState returns true"
    Paused --> Cancelled : "restoreAccountState returns false"
    Active --> Paused : "switch activated for a different account"
    Active --> NeedsReconnect : "markNeedsReconnectIfActive succeeds"
    NeedsReconnect --> Paused : "new account activates"
    NeedsReconnect --> Active : "older sequence wins and finds stale marker"
```

**Diagram sources **
- [DriveLibrarySync.kt:440-535](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveLibrarySync.kt#L440-L535)
- [DriveLibrarySync.kt:600-765](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveLibrarySync.kt#L600-L765)

**Section sources**
- [DriveLibrarySync.kt:440-535](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveLibrarySync.kt#L440-L535)
- [DriveLibrarySync.kt:600-765](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveLibrarySync.kt#L600-L765)

### Relationship with `PositionSyncWorker`

`PositionSyncWorker` itself does not import or use `LibrarySyncSwitchCoordinator`. Instead, the relationship is architectural rather than direct:

- `PositionSyncCoordinator` collects per-partner `LatestPositionSync` instances, including `LocalNetworkGuardedSync`, the KOSYNC worker, and `librarySync.positionPeer`.
- `librarySync.positionPeer` becomes part of the same composite pipeline that `PositionSyncCoordinator` drives.
- Because account activation and disconnection are serialized by the switch coordinator, a `positionPeer` pipeline run cannot begin committing position rows for a newly activated backend while a main-server publish is simultaneously clearing its previous owner's state.

The important constraint for maintainers is therefore: **do not add new independent position-synchronization entry points that can read or mark a backend's agreement tables without passing through the existing composite or the switch coordinator.** That preserves the ordering guarantee `PositionSyncCoordinator` relies on.

```mermaid
flowchart LR
    Reader["Reader position update"] --> Composite["PositionSyncCoordinator"]
    Composite --> LocalCatalog["Routed local-network catalog"]
    Composite --> Kosync["KOSYNC position peer"]
    Composite --> Flavor["Flavor LibrarySyncBackend.positionPeer"]
    Flavor --> Switch["LibrarySyncSwitchCoordinator"]
    LocalCatalog -->|"account changes"| Switch
    Kosync -->|"pairing changes"| Switch
    Switch -->|"serializes against"| Driver["DriveLibrarySync activation/deactivation"]
    Driver -->|"serializes against"| Repo["RemoteAccountRepository publish/store"]
```

**Diagram sources **
- [AppContainer.kt:1135-1210](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L1135-L1210)
- [DriveLibrarySync.kt:1-958](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveLibrarySync.kt#L1-L958)
- [RemoteAccountRepository.kt:600-710](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteAccountRepository.kt#L600-L710)

**Section sources**
- [AppContainer.kt:1135-1210](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L1135-L1210)

### Minimal usage example conceptually

The following is a conceptual sketch showing the intended shape; refer to the sources listed above for the real implementation patterns rather than copying untested code:

- Create a single `LibrarySyncSwitchCoordinator` (or inject the container-owned one).
- Wrap a two-branch operation — branch A reads one database and branch B modifies another — inside `withSwitchLock { }`.
- Check the "currently active" identity at the very beginning of the block, using `return@withSwitchLock false` or `throw` instead of relying on cached data loaded earlier.
- Perform short-lived transactions while locked.
- Defer file system work, WorkManager enqueueing, and long-running network retries to immediately after the block releases.

The concrete patterns to mirror are already visible in:

- `RemoteAccountRepository.store(...)`: switch lock → deactivate external backend → transactional account change → post-lock `relinkUploads()`.
- `DriveLibrarySync.activateAccount(...)`: switch lock → validate consent and current main server → install `drive_sync.db` → disconnect old server → transactionally set account `ACTIVE`.

**Section sources**
- [RemoteAccountRepository.kt:600-710](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteAccountRepository.kt#L600-L710)
- [DriveLibrarySync.kt:600-765](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveLibrarySync.kt#L600-L765)

## Dependency Analysis

`LibrarySyncSwitchCoordinator` has zero hard dependencies except the kotlinx coroutines synchronization primitives used inside its own file. All real coupling goes through injection:

| Consumer | Acquisition point | What is protected |
|---|---|---|
| `RemoteAccountRepository` | `restoreBackup`, `publishCustom`, `store` | Main `RemoteServer` row `id = 1` changes and the `beforeMainServerChange` hook |
| `DriveLibrarySync` | Book deletion, conflict resolution, reconnect marking, state restore, account activation | `drive_sync.db` account state and transitions against the same lock |
| `LibrarySyncBackendFactory` | Constructor default value `switchCoordinator = LibrarySyncSwitchCoordinator()` | Supplies the coordinator; tests override it with controlled instances |
| `AppContainer` | Properties `librarySyncSwitchCoordinator`, `remoteAccount`, and `librarySync` | Ensures only one coordinator instance is passed to both sides |

```mermaid
classDiagram
    class LibrarySyncSwitchCoordinator {
        -Mutex mutex
        +withSwitchLock(block) T
    }
    class RemoteAccountRepository {
        -LibrarySyncSwitchCoordinator switchCoordinator
        +restoreBackup(server)
        +publishCustom(capabilities, credentials, pairing)
        +store(kind, credentials, capabilities)
    }
    class DriveLibrarySync {
        -LibrarySyncSwitchCoordinator switchCoordinator
        +activateAccount(permissionId, email)
        +deleteFromSyncedLibrary(book)
        +resolveConflicts(conflictsToResolve, choice)
        +markNeedsReconnectIfActive(permissionId, reason)
        +restoreAccountState(permissionId, state)
    }
    class AppContainer {
        -LibrarySyncSwitchCoordinator librarySyncSwitchCoordinator
        +RemoteAccountRepository remoteAccount
        +LibrarySyncBackend librarySync
    }
    class LibrarySyncBackendFactory {
        +create(context, database, remoteAccount, switchCoordinator)
    }

    AppContainer --> LibrarySyncSwitchCoordinator : "creates and shares"
    AppContainer --> RemoteAccountRepository : "injects"
    AppContainer --> LibrarySyncBackendFactory : "builds flavor backend"
    LibrarySyncBackendFactory --> DriveLibrarySync : "forwards coordinator"
    RemoteAccountRepository --> LibrarySyncSwitchCoordinator : "mutual exclusion"
    DriveLibrarySync --> LibrarySyncSwitchCoordinator : "mutual exclusion"
```

**Diagram sources **
- [LibrarySyncSwitchCoordinator.kt:1-18](file://app/src/main/kotlin/com/chmouel/liseur/sync/LibrarySyncSwitchCoordinator.kt#L1-L18)
- [RemoteAccountRepository.kt:220-295](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteAccountRepository.kt#L220-L295)
- [DriveLibrarySync.kt:1-958](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveLibrarySync.kt#L1-L958)
- [AppContainer.kt:790-850](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L790-L850)
- [LibrarySyncBackendFactory.kt:1-56](file://app/src/play/kotlin/com/chmouel/liseur/providers/LibrarySyncBackendFactory.kt#L1-L56)

**Section sources**
- [LibrarySyncSwitchCoordinator.kt:1-18](file://app/src/main/kotlin/com/chmouel/liseur/sync/LibrarySyncSwitchCoordinator.kt#L1-L18)
- [RemoteAccountRepository.kt:220-295](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteAccountRepository.kt#L220-L295)
- [DriveLibrarySync.kt:1-958](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveLibrarySync.kt#L1-L958)
- [AppContainer.kt:790-850](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L790-L850)
- [LibrarySyncBackendFactory.kt:1-56](file://app/src/play/kotlin/com/chmouel/liseur/providers/LibrarySyncBackendFactory.kt#L1-L56)

## Performance Considerations

`withSwitchLock` adds negligible overhead beyond acquiring a coroutine-aware mutual exclusion primitive:

- No thread switches occur inside acquisition unless another caller currently holds it, because `Mutex` serializes suspension points.
- Each critical section contains either a single Room transaction or a small sequence of checks followed by a single transaction.
- Long work is kept outside the lock by design. `RemoteAccountRepository.store(...)` calls `relinkUploads()` after `withSwitchLock`; `DriveLibrarySync.activateAccount(...)` calls `beforeServerDisconnect()` and `resumeQueuedUploads()` around, not inside, the lock.
- Deadlocks are avoided by never holding the switch lock while awaiting a lock taken from the same coroutine stack deeper than the caller already took — see the explicit comment in `DriveLibrarySync.deleteFromSyncedLibrary` preserving the `changeEngine.withSyncLock` → `switchCoordinator.withSwitchLock` nesting direction.

Cost drivers worth tracking:

- Frequent rapid account switches increase lock contention, especially during startup recovery of `drive_sync.db`.
- Nested lock acquisition in the wrong order between unrelated components would convert brief contentions into full-thread stalls.
- Extensive logging or analytics inside `withSwitchLock` will directly slow down the main-server publish and Drive activation hot path.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide

### Symptom: the app appears hung while changing servers or enabling Google Drive

**Likely cause:** an outer code path is holding another lock — commonly `changeEngine.withSyncLock` or a nested Room/system-level lock — and calls `withSwitchLock` again from the same coroutine.

Check the exact nesting in the failing call site. In `DriveLibrarySync`, `deleteFromSyncedLibrary` and `resolveConflicts` deliberately nest `switchCoordinator.withSwitchLock` *inside* `changeEngine.withSyncLock`, and the documentation there records that locking order as required by `DriveChangeEngine.sync`. Reversing it causes deadlock.

**Diagnosis steps:**

1. Enable verbose logging around every `withSwitchLock { }` entry and exit.
2. Record the owning coroutine identifier and the enclosing method.
3. Confirm no inner call acquires `changeEngine.withSyncLock` while still holding the switch lock.
4. Verify `withSwitchLock` is not invoked from a non-suspending context that would force a blocking join elsewhere in the dependency chain.

**Section sources**
- [DriveLibrarySync.kt:440-535](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveLibrarySync.kt#L440-L535)

### Symptom: both the main catalog server and the flavor backend remain active

**Likely cause:** one code path read and cleared the peer marker without entering `withSwitchLock`, letting a second path observe a now-stale snapshot.

Trace the full sequence:

1. Where did the last successful account read come from?
2. Did that read happen outside `withSwitchLock`?
3. Does a backup restore or custom-server publish route through `beforeMainServerChange()`, which deactivates the flavor backend?
4. Is the corresponding activation also wrapped in `withSwitchLock { }`?

`RemoteAccountRepository.restoreBackup(...)`, `publishCustom(...)`, and `store(...)` should all be covered. `DriveLibrarySync.activateAccount(...)`, `restoreAccountState(...)`, `markNeedsReconnectIfActive(...)`, and the conflict-resolution and delete paths should likewise be covered. Any new database mutation touching either side's account identity belongs under the lock too.

**Section sources**
- [RemoteAccountRepository.kt:220-295](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteAccountRepository.kt#L220-L295)
- [RemoteAccountRepository.kt:600-710](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteAccountRepository.kt#L600-L710)
- [DriveLibrarySync.kt:600-765](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveLibrarySync.kt#L600-L765)

### Symptom: account state restores unexpectedly after a switch attempt crashes

**Likely cause:** `restoreAccountState(...)` applied a stale `pendingSwitchPreviousState`.

The implementation guards against this by comparing the persisted previous state against the value recorded during `pauseForPendingSwitch(...)`. If a newer `pauseAndDrain` ran afterward, the values will differ and the restore silently returns. Do not weaken that check; doing so lets a canceled-but-restarted switch undo a later successful one.

**Section sources**
- [DriveLibrarySync.kt:600-765](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveLibrarySync.kt#L600-L765)

### Recommended prevention checklist

- Always create a single `LibrarySyncSwitchCoordinator` and pass the same instance to both `RemoteAccountRepository` and the flavor backend factory.
- Never construct two independent coordinators for the same process.
- Keep every read of either account's "currently active" identity and its follow-up write inside the same `withSwitchLock { }`.
- Preserve the `changeEngine.withSyncLock` → `switchCoordinator.withSwitchLock` nesting order wherever both are required.
- Move WorkManager scheduling, file downloads, and retry loops outside the lock.
- Test concurrent activation/deactivation with independently injected coordinator instances so test suites verify serialization rather than coincidental ordering.

**Section sources**
- [LibrarySyncBackendFactory.kt:1-56](file://app/src/play/kotlin/com/chmouel/liseur/providers/LibrarySyncBackendFactory.kt#L1-L56)
- [AppContainer.kt:790-850](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L790-L850)

## Conclusion

`LibrarySyncSwitchCoordinator` is intentionally small. Its only job is to guarantee that the main catalog server path and any flavor-registered `LibrarySyncBackend` cannot inspect and mutate each other's separate persistence stores concurrently. Its single public API, `withSwitchLock(block)`, is backed by a coroutine-scoped `Mutex`, which makes cancellation predictable and avoids manual lock/unlock bookkeeping in suspending code.

Real safety comes from disciplined wrapping: every main-server publish must call `beforeMainServerChange()` inside the lock, and every flavor-side transition that touches `drive_sync.db` account state must also enter the lock. `AppContainer` centralizes wiring so that only one shared instance governs both sides, and `PositionSyncCoordinator` routes position updates through a known composite so the ordering policy remains auditable.

When diagnosing problems, treat any cross-database account-state transition as belonging under the switch lock, keep I/O outside it, and preserve the established lock nesting order. Those three rules prevent both deadlocks and the worst correctness bug described in the class KDoc: two sync backends left simultaneously active.

[No sources needed since this section summarizes without analyzing specific files]