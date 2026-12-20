# Baseline & Conflict Resolution

<cite>
**Referenced Files in This Document **
- [ReadingStateMerge.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt)
- [SyncPeerState.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SyncPeerState.kt)
- [FurthestPosition.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/FurthestPosition.kt)
- [PositionSync.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/PositionSync.kt)
- [PeerPositionSync.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/PeerPositionSync.kt)
- [LocalNetworkGuardedSync.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/LocalNetworkGuardedSync.kt)
- [PositionSyncCoordinator.kt](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt)
- [DrivePositionSync.kt](file://app/src/play/kotlin/com/chmouel/liseur/drive/DrivePositionSync.kt)
- [ReadingStateMergeTest.kt](file://app/src/test/kotlin/com/chmouel/liseur/domain/ReadingStateMergeTest.kt)
- [0023-position-sync-versus-whispersync.md](file://docs/adr/0023-position-sync-versus-whispersync.md)
- [0059-forget-the-furthest-position.md](file://docs/adr/0059-forget-the-furthest-position.md)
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

This document explains the baseline and conflict-resolution layer that keeps a reader's position in step with other devices. The central difficulty is not "the two numbers differ" — any two positions tell you only that they differ, not which device moved. Reading chapter one on a second phone looks exactly identical to another device sitting at the end: both rows carry a progression value, and neither tells you who got there first.

The answer is to keep a shared anchor — the last state both sides agreed on — and ask each side *relative* to that anchor whether it actually moved. That anchor lives in `ReadingBaseline`, and the persistence backing it lives in `SyncPeerState`. When an incoming position has advanced past the local furthest position it wins outright (replay detection), when it regresses we rely on the comparison-plus-time ordering described in `SyncPeerState`, and when neither side has changed since baseline nothing happens.

The decision returned from that comparison is a sealed interface `SyncDecision` with variants (`InSync`, `Pull`, `Push`, `AdoptStatus`) that downstream code consumes to drive write-back of the new baseline.

Reference: the rationale behind this approach versus Amazon's Whispersync is documented in ADR-0023.

**Section sources**
- [0023-position-sync-versus-whispersync.md:1-139](file://docs/adr/0023-position-sync-versus-whispersync.md#L1-L139)
- [ReadingStateMerge.kt:191-205](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L191-L205)

## Project Structure

The baseline/conflict logic spans three layers:

- **Domain layer** — pure merge rules in `ReadingStateMerge.kt`: data types (`ReadingState`, `ReadingBaseline`, `SyncDecision`) and the `reconcileReadingState` function.
- **Persistence layer** — Room entities and DAOs in `SyncPeerState.kt` and `FurthestPosition.kt`, storing per-peer baselines and historical peaks.
- **Integration layer** — `PositionSync`, `PeerPositionSync`, `CompositePositionSync`, and `LocalNetworkGuardedSync` orchestrate the call across partners; `PositionSyncCoordinator` serialises runs so decisions are never racey.

```mermaid
graph TB
    subgraph "Domain"
        RSM["ReadingStateMerge.kt<br/>reconcileReadingState()"]
        RS["ReadingState"]
        RB["ReadingBaseline"]
        SD["SyncDecision<br/>InSync / Pull / Push / AdoptStatus"]
    end
    subgraph "Persistence"
        SPS["SyncPeerState.kt<br/>sync_peer_state table"]
        FP["FurthestPosition.kt<br/>furthest_position table"]
        PD["peak_delivery"]
    end
    subgraph "Integration"
        PS["PositionSync.kt<br/>PositionSync interface"]
        PPS["PeerPositionSync.kt<br/>PeerPositionSync"]
        CPS["CompositePositionSync"]
        LNS["LocalNetworkGuardedSync"]
        COORD["PositionSyncCoordinator.kt"]
    end
    subgraph "Provider"
        DPS["DrivePositionSync.kt<br/>consumes reconcileReadingState"]
    end
    RSM --> SD
    RSM --> RS
    RSM --> RB
    RSM --> SPS
    RSM --> FP
    DPS --> RSM
    DPS --> SPS
    COORD --> PS
    PS --> PPS
    PPS --> CPS
    PPS --> LNS
    CPS --> DPS
    CPS --> LNS
```

**Diagram sources**
- [ReadingStateMerge.kt:191-205](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L191-L205)
- [SyncPeerState.kt:1-100](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SyncPeerState.kt#L1-L100)
- [FurthestPosition.kt:1-40](file://app/src/main/kotlin/com/chmouel/liseur/data/db/FurthestPosition.kt#L1-L40)
- [PositionSync.kt:1-60](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/PositionSync.kt#L1-L60)
- [PeerPositionSync.kt:1-40](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/PeerPositionSync.kt#L1-L40)
- [PositionSyncCoordinator.kt:1-60](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L1-L60)
- [DrivePositionSync.kt:1253-1260](file://app/src/play/kotlin/com/chmouel/liseur/drive/DrivePositionSync.kt#L1253-L1260)

**Section sources**
- [ReadingStateMerge.kt:1-406](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L1-L406)
- [SyncPeerState.kt:1-619](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SyncPeerState.kt#L1-L619)
- [FurthestPosition.kt:1-116](file://app/src/main/kotlin/com/chmouel/liseur/data/db/FurthestPosition.kt#L1-L116)

## Core Components

### ReadingState — what someone says about a book right now

`ReadingState` carries `progression`, `status`, and `updatedAt` (epoch ms). It is the snapshot of where a book was left, whether recorded here or fetched from the server.

### ReadingBaseline — the last state both sides agreed on

`ReadingBaseline` holds only `progression` and `status`. Its KDoc states the purpose directly: comparing two positions tells you they differ, not who moved; comparing each side against what they last agreed on tells you which actually moved. The stored clocks are not comparable — calibre-web stamps its own time and ignores ours — so timestamps from the wire cannot decide anything.

### SyncDecision — the consumed outcome

`SyncDecision` is a sealed interface with four implementations:

| Variant | Meaning |
|---|---|
| `InSync` | Positions agree closely enough to leave alone. |
| `Pull(state)` | Accept the remote position and apply it here. |
| `Push(state)` | Keep the local position and send it back. |
| `AdoptStatus(status)` | The server reported status without a position — worth keeping, but a missing progression is not a progression of zero. |

The `exactPositionAgreement`, `localAtAgreedAnchor`, and `remoteAtAgreedAnchor` parameters distinguish exact-anchor partners (where a differing percentage is meaningful) from percentage-only partners (where rounding and layout differences demand tolerance).

### SyncPeerState — per-peer persistence backing the baseline

`SyncPeerState` is keyed by `book_url` and `peer_id`. The `peerId` identifies the **account**, not the server kind — the same host signed into as two people is two partners. Reading agreed with one is never treated as agreed with the other.

Key fields for baseline/merge:

| Field | Role |
|---|---|
| `agreedProgression` / `agreedStatus` / `agreedLocatorJson` | Stored baseline values written by `settle()`. |
| `ackedRevision` | Highest local revision this partner confirmed receiving. |
| `ackedStatusRevision` | Separate acknowledgement for explicit choices, kept apart from position so a stale position update can never stand for a newer choice. |
| `pendingProgression` / `pendingLocatorJson` / `pendingStatus` | What the partner reported but is not yet settled. |
| `remoteUpdatedAt` | Partner's timestamp, for display only — never compared with ours. |
| `hasPending` / `hasPendingStatus` | Flags that drive `needsReconciling`. |
| `pending_seq` / `pending_status_seq` | Sequence guards so one kind of op cannot overwrite the other. |

### FurthestPosition — historical observations that support replay detection

`FurthestPosition` records historic maxima per peer/work/edition/origin. Crucially, these are **not** part of current-position reconciliation — their comment states they "never participate in current-position reconciliation". They back the "furthest ever" offer in the manual sync dialog. `PeakDelivery` remembers the exact sent operation so retries name an already-held sequence rather than re-take the peak.

**Section sources**
- [ReadingStateMerge.kt:191-205](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L191-L205)
- [SyncPeerState.kt:24-100](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SyncPeerState.kt#L24-L100)
- [FurthestPosition.kt:1-40](file://app/src/main/kotlin/com/chmouel/liseur/data/db/FurthestPosition.kt#L1-L40)

## Architecture Overview

The flow is: fetch local + remote state → compare against baseline → produce a `SyncDecision` → act on it → write back the new baseline.

```mermaid
sequenceDiagram
    participant Caller as "PositionSyncCoordinator"
    participant Provider as "DrivePositionSync"
    participant Merge as "reconcileReadingState"
    participant DB as "SyncPeerStateDao"
    participant Store as "reading_progress"
    Caller->>Provider: syncBook(bookUrl)
    Provider->>DB: read local state + baseline
    Provider->>Provider: fetch remote state from server
    Provider->>Merge: reconcileReadingState(local, remote, baseline, ...)
    Merge-->>Provider: SyncDecision
    alt Pull(remote)
        Provider->>Store: apply remote progression/status
        Provider->>DB: settle(new ackedRevision, progression, status)
    else Push(local)
        Provider->>Store: push to server
        Provider->>DB: settle(...)
    else AdoptStatus(status)
        Provider->>Store: adopt status only
        Provider->>DB: clear pending flags
    else InSync
        Note over Provider: nothing to do
    end
    Provider-->>Caller: SyncOutcome
```

**Diagram sources**
- [ReadingStateMerge.kt:205-300](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L205-L300)
- [SyncPeerState.kt:430-620](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SyncPeerState.kt#L430-L620)
- [DrivePositionSync.kt:1700-1815](file://app/src/play/kotlin/com/chmouel/liseur/drive/DrivePositionSync.kt#L1700-L1815)

**Section sources**
- [PositionSync.kt:1-386](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/PositionSync.kt#L1-L386)
- [PositionSyncCoordinator.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L1-L120)

## Detailed Component Analysis

### reconcileReadingState — the single place conflict is decided

The function is deliberately unit-tested and positioned as the sole arbiter. Its shape (local, remote, baseline, plus `localDirty`, `localUnreadOverride`, `unreadResetUndelivered`, `exactPositionAgreement`, `localAtAgreedAnchor`, `remoteAtAgreedAnchor`) encodes the full policy surface.

#### Control flow

```mermaid
flowchart TD
    Start(["reconcileReadingState"]) --> BothNull{"local == null<br/>and remote == null?"}
    BothNull -->|Yes| InSync1["InSync"]
    BothNull -->|No| LocalNull{"local == null?"}
    LocalNull -->|Yes| PullRemote["Pull(remote)"]
    LocalNull -->|No| RemoteNull{"remote == null?"}
    RemoteNull -->|Yes| DirtyCheck{"localDirty?"}
    DirtyCheck -->|Yes| PushLocal["Push(local)"]
    DirtyCheck -->|No| InSync2["InSync"]
    RemoteNull -->|No| SameSpot{"sameSpot(local, remote, exact)?"}
    SameSpot -->|Yes| InSync3["InSync"]
    SameSpot -->|No| ResetCheck{"unreadResetUndelivered OR<br/>unresolved unread override?"}
    ResetCheck -->|Yes| PushLocal2["Push(local)"]
    ResetCheck -->|No| StatusOnly{"remote.progression == null?"}
    StatusOnly -->|Yes| StatusBranch["AdoptStatus / Push / InSync"]
    StatusOnly -->|No| ExactCheck{"exactPositionAgreement == false?"}
    ExactCheck -->|Yes| PercentageBranch["Percentage-only path:<br/>tolerance + furthest"]
    ExactCheck -->|No| RevisionBranch["Revision-based:<br/>movedFrom(baseline)"]
    StatusBranch --> End(["Return SyncDecision"])
    PercentageBranch --> End
    RevisionBranch --> End
```

**Diagram sources**
- [ReadingStateMerge.kt:205-330](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L205-L330)

#### Key mechanics

- **Direct position comparison is short-circuited**: `sameSpot` compares status first, then uses the passed `exactPositionAgreement` flag, otherwise applies the `EPSILON` tolerance (0.005) to progressions. If they match within tolerance, return `InSync` immediately — no baseline needed.
- **Pending unread reset short-circuits**: an unacknowledged reset must reach the server before an old place can be restored.
- **Status-only branch**: if `remote.progression == null`, a status travelled without a position. Adopt it if different, but a dirty local progression that has never been acknowledged is still owed — calling it settled would drop it permanently.
- **Percentage-only branch**: partners without exact locators (`exactPositionAgreement == false`) get tolerance. When exactly one side moved and the agreement predates locator storage (`baseline?.progression != null && localAtAgreedAnchor == null && remoteAtAgreedAnchor == null`), the baseline anchors the move direction. Competing moves fall through to `furthestPosition`.
- **Exact-path branch**: `movedFrom(baseline, state, EPSILON)` asks "has this side genuinely left the place both sides agreed on?" using `LOCAL_MOVE_EPSILON` once a local revision proves movement. The result is: remote moved only → pull; local moved only → push; both moved → `furthestPosition`; neither → `InSync`.

#### Epsilon constants

| Constant | Value | Purpose |
|---|---|---|
| `EPSILON` | 0.005 | Roughly a page in a novel — small enough to notice a real move, wide enough to absorb calibre-web rounding to whole percentage points. |
| `LOCAL_MOVE_EPSILON` | 0.000000001 | Only floating-point noise is ignored once a local revision proves movement. |

**Section sources**
- [ReadingStateMerge.kt:205-330](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L205-L330)
- [ReadingStateMerge.kt:320-340](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L320-L340)
- [ReadingStateMergeTest.kt:47-53](file://app/src/test/kotlin/com/chmouel/liseur/domain/ReadingStateMergeTest.kt#L47-L53)

### Per-peer vs per-device baseline design

`SyncPeerState`'s header comment explains the deliberate design: `reading_progress` held a single set of columns which was correct with one server, but not once a book can be shared between a catalog server and a dedicated sync server. The baseline both sides last agreed on is a fact about a **pair**, and keeping one copy would have each partner overwrite the other's — precisely how a deliberate reread turns back into "the other device is further on."

What stays on `reading_progress` describes this device alone: the locator, `local_revision`, and whether someone marked the book read by hand. Everything relational to a partner lives in `sync_peer_state`.

This per-peer design is what makes multi-peer libraries safe: signing in as a different person strands their reading rather than adopting it, because reconciliation keys identify the account, not the kind of server.

**Section sources**
- [SyncPeerState.kt:1-30](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SyncPeerState.kt#L1-L30)
- [PeerPositionSync.kt:1-40](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/PeerPositionSync.kt#L1-L40)

### Replay detection via FurthestPosition

`FurthestPosition` stores historical observations keyed by `peer_id`, `work_id`, `edition`, and `origin`. Its `observe` method enforces monotonicity:

- Progression must be finite and inside `0.0..1.0` (invalid entries are dropped).
- A new row replaces the old one only if its progression is strictly greater, or equal with a smaller `seq` (newer observation at the same level).

Because peaks never participate in current-position reconciliation, they form a separate "furthest ever" record that powers the manual sync dialog's offer — and the `forget` flow in ADR-0059 raises a per-work floor so forgotten peaks cannot resurface after the next sync rebuild.

```mermaid
flowchart TD
    Observe(["observe(row)"]) --> Finite{"progression is finite<br/>and in 0.0..1.0?"}
    Finite -->|No| Drop["Drop - invalid"]
    Finite -->|Yes| Lookup["forWork(peer, work)"]
    Lookup --> Exists{"Same edition + origin<br/>already exists?"}
    Exists -->|Yes| Compare{"row.progression > old<br/>OR same progression<br/>AND row.seq < old.seq?"}
    Compare -->|Yes| Put["put(row)"]
    Compare -->|No| Ignore["Ignore"]
    Exists -->|No| Put
    Put --> End(["Done"])
    Ignore --> End
    Drop --> End
```

**Diagram sources**
- [FurthestPosition.kt:42-60](file://app/src/main/kotlin/com/chmouel/liseur/data/db/FurthestPosition.kt#L42-L60)
- [0059-forget-the-furthest-position.md:1-56](file://docs/adr/0059-forget-the-furthest-position.md#L1-L56)

### How DrivePositionSync drives write-back of the new baseline

`DrivePositionSync` calls `reconcileReadingState` and branches on the resulting `SyncDecision`. The patterns are:

- `SyncDecision.Pull(remote)` → apply the remote position and then settle the baseline via `syncer.settle(...)`.
- `SyncDecision.AdoptStatus(remote.status)` → adopt only the status.
- `SyncDecision.Push(local)` → persist the local position upward, then settle.

The `settle` method writes the baseline into `SyncPeerState` (or inserts the row if absent), clearing pending fields and setting `synced_at` — marking the point at which both sides agreed.

**Section sources**
- [DrivePositionSync.kt:1714-1815](file://app/src/play/kotlin/com/chmouel/liseur/drive/DrivePositionSync.kt#L1714-L1815)
- [SyncPeerState.kt:560-619](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SyncPeerState.kt#L560-L619)

### Step-by-step cases

#### Case 1: Remote advances → accept remote + record baseline

Local sits at 0.4, remote returns 0.8, baseline is 0.4. Neither side has a dirty revision proving a local move (`movedFrom(baseline, remote, EPSILON)` is true while `movedFrom(baseline, local, LOCAL_MOVE_EPSILON)` is false for an undirty row), so `SyncDecision.Pull(remote)` is returned. The caller applies the remote position and calls `settle(ackedRevision, 0.8, status)`, writing the new baseline into `sync_peer_state`. Next run sees both sides at 0.8 relative to the new baseline → `InSync`.

#### Case 2: Local advances during offline work → reject remote replay

Local advances to 0.9 offline, so `localDirty = true`. Remote still reports 0.8 with its baseline anchored at 0.4. `movedFrom(baseline, local, LOCAL_MOVE_EPSILON)` is true because the local revision is ahead — proven movement even below the epsilon threshold. Since both `localMoved` and `remoteMoved` are true, the code falls through to `furthestPosition`, which returns `SyncDecision.Push(local)`. The remote 0.8 is rejected as a replay; the higher local 0.9 wins and is pushed back.

#### Case 3: Stale timestamp on server because calibre-web stamps its own time

The `RemoteUpdatedAt` field exists only for display. Its KDoc explicitly says it is "Never compared with ours" — "The two clocks involved are not comparable: calibre-web stamps its own time and ignores ours." This is why the algorithm prefers the durable `localDirty` revision flag and baseline-relative movement checks instead of wall-clock comparison. `localDirty` survives a clock that jumps backwards and cannot be confused by the server stamping its own time on what it sends back.

#### Case 4: Regression handled by SyncPeerState ordering

When the incoming position regresses (e.g., an older position arrives after a newer one), regression cannot be resolved by timestamps alone. Instead:

1. The peer's `pending_seq` and the locally remembered `ackedRevision` provide ordering.
2. `settle()` accepts a revision argument and refuses to lower `ackedRevision` — it only moves forward.
3. `acknowledgePositionRevision(...)` uses `< :revision` so an old acknowledgement is silently dropped rather than rolling the baseline back.
4. For status acts, `ackedStatusRevision` is tracked separately so a position update can never stand for a newer explicit choice, or vice versa.

When the remote's progress regresses below the local `ackedRevision`, the comparison resolves correctly because `movedFrom` measures against the baseline and the baseline only moves forward via `settle` with a monotonically increasing revision.

```mermaid
stateDiagram-v2
    [*] --> BaselineEstablished : "first successful reconcile"
    BaselineEstablished --> Updated : "accept remote advancement"
    BaselineEstablished --> Updated : "push local advancement"
    Updated --> Updated : "further advancement accepted"
    Updated --> Unsettled : "incoming regress, pending registered"
    Unsettled --> Updated : "pending seq resolved, settle()"
    Updated --> [*]
```

**Diagram sources**
- [SyncPeerState.kt:430-619](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SyncPeerState.kt#L430-L619)
- [ReadingStateMerge.kt:300-330](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L300-L330)

## Dependency Analysis

```mermaid
graph LR
    A["ReadingStateMerge.kt"] --> B["SyncPeerState.kt"]
    A --> C["FurthestPosition.kt"]
    D["PositionSync.kt"] --> A
    E["PeerPositionSync.kt"] --> D
    F["LocalNetworkGuardedSync.kt"] --> E
    G["PositionSyncCoordinator.kt"] --> D
    H["DrivePositionSync.kt"] --> A
    H --> B
    H --> C
```

**Diagram sources**
- [ReadingStateMerge.kt:1-6](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L1-L6)
- [SyncPeerState.kt:1-10](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SyncPeerState.kt#L1-L10)
- [PositionSync.kt:1-8](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/PositionSync.kt#L1-L8)

### Coupling notes

- `ReadingStateMerge` has no Android dependency — it imports nothing from the app package except Kotlin stdlib. This is intentional: it is unit-testable and provider-neutral.
- `SyncPeerStateDao` methods use raw SQL with explicit transaction boundaries around `persistPending`, `persistPendingStatus`, `settle`, and `rememberStatusSent`, guaranteeing that a pending registration is paired with its cursor advance atomically.
- `CompositePositionSync` forces peers to run one-after-another precisely because they write to the same rows; parallel reconciliation of the same book would race over the reader's place.
- `LocalNetworkGuardedSync` wraps each peer individually, not the composite, because a LAN-partner blocked alongside a healthy public-catalog partner should not silence the healthy one.

**Section sources**
- [PeerPositionSync.kt:1-40](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/PeerPositionSync.kt#L1-L40)
- [LocalNetworkGuardedSync.kt:1-113](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/LocalNetworkGuardedSync.kt#L1-L113)
- [PositionSyncCoordinator.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L1-L120)

## Performance Considerations

- **Epsilon comparison avoids heavy operations**: `sameSpot` short-circuits before touching the baseline, so identical progressions (within ~one page) cost two numeric comparisons.
- **Per-peer storage is cheap**: the primary key is `book_url, peer_id`; indices exist on `peer_id` for sweep scans such as `forgetPeer`.
- **`needsReconciling` filters early**: the Kobo sync feed is incremental, so silence means "nothing new here" rather than "no position on the server". Only books the server just named, that have unresolved history, or that this device has read on since the last agreement incur reconciliation costs.
- **`isDirty` is an integer compare**: `localRevision > ackedRevision` is a single long comparison with no database access.
- **`observe` short-circuits invalid values**: non-finite or out-of-range progressions are discarded without a round-trip query.
- **Coordinator caps chained runs**: `carriedOn` prevents a runaway chain of self-restarting runs from burning battery — reaching the cap leaves work for the next app start or refresh.

**Section sources**
- [ReadingStateMerge.kt:205-330](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L205-L330)
- [SyncPeerState.kt:100-130](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SyncPeerState.kt#L100-L130)
- [ReadingStateMerge.kt:380-406](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L380-L406)
- [PositionSyncCoordinator.kt:60-120](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L60-L120)
- [FurthestPosition.kt:42-60](file://app/src/main/kotlin/com/chmouel/liseur/data/db/FurthestPosition.kt#L42-L60)

## Troubleshooting Guide

| Symptom | Likely cause | Where to look |
|---|---|---|
| Position appears to jump backward | Stale timestamp misinterpreted | Remember `remoteUpdatedAt` is display-only; `movedFrom` never compares it |
| Deliberate reread becomes "the other device is further" | Single shared baseline across peers | Per-peer `SyncPeerState` keyed by account |
| Status flip undone by position sync | Position update standing for status revision | `ackedStatusRevision` is tracked separately |
| Manual sync dialog shows wrong peak | Forgotten floor not applied | `forgetFloor` / `peaksUpToSeq` handling |
| Sync never finishes | Peers running in parallel race | `CompositePositionSync` folds sequentially |
| Calibre-web rounds position to whole percent | Tolerance path | `EPSILON = 0.005` covers rounding |
| Offline reads lost after restart | Pending not settled before cursor moves | `updatePending` + `insertPending` transaction pair |

### Diagnostic checklist

1. Confirm the baseline is per-peer, not global — check `SyncPeerState.book_url, peer_id`.
2. Verify `ackedRevision` is monotonically increasing via `settle`.
3. Check `localDirty` is derived from `localRevision > ackedRevision`, not from timestamps.
4. If the status seems overridden, inspect `ackedStatusRevision` vs `ackedRevision` independently.
5. For "furthest ever" issues, consult `FurthestPosition` and ADR-0059's forget-floor semantics.

**Section sources**
- [SyncPeerState.kt:24-130](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SyncPeerState.kt#L24-L130)
- [SyncPeerState.kt:430-560](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SyncPeerState.kt#L430-L560)
- [ReadingStateMerge.kt:205-230](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L205-L230)

## Conclusion

The baseline/conflict layer solves a deceptively simple problem — deciding which of two positions came from which device — with three deliberate design choices:

1. **Compare each side against a shared anchor, not against each other.** `ReadingBaseline` (plus `SyncPeerState.agreedProgression/agreedStatus`) answers the only sound question: did this side move since we last agreed?

2. **Use durable evidence, not wall clocks.** `localDirty` from revision counters survives clock jumps and cannot be confused by calibre-web stamping its own time. Timestamps travel only for display.

3. **Decide once, in pure code.** `reconcileReadingState` is the single place all conflict resolution happens, returning a `SyncDecision` that downstream providers consume uniformly. `SyncPeerState` provides the per-peer memory that makes multi-peer libraries safe, and `FurthestPosition` records historical peaks separate from current reconciliation — replay detection without contamination.

The trade-off is clear: baseline values are stored per peer rather than per device, and each baseline update requires an `ackedRevision` monotonicity guard. This costs a few extra columns but prevents the catastrophic case where a deliberate reread silently reverts to "the other device is further on". The approach is formally backed by ADR-0023, which documents why liseur-sync's merge rule (competing moves keep the furthest current position automatically; the historical furthest is an explicit action only) meets and, in places, exceeds the Kindle Whispersync behaviour users expect.

**Section sources**
- [0023-position-sync-versus-whispersync.md:60-139](file://docs/adr/0023-position-sync-versus-whispersync.md#L60-L139)
- [ReadingStateMerge.kt:191-205](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L191-L205)
- [SyncPeerState.kt:1-30](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SyncPeerState.kt#L1-L30)