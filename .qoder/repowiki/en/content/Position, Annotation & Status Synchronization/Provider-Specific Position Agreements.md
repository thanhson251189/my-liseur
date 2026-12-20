# Provider-Specific Position Agreements

<cite>
**Referenced Files in This Document**
- [BookOrbitPositionAgreement.kt (dao)](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrbitPositionAgreement.kt)
- [BookOrbitCfiRecord.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrbitCfiRecord.kt)
- [BookOrbitLocalCfi.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrbitLocalCfi.kt)
- [BookOrbitStatusAgreement.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrbitStatusAgreement.kt)
- [BookOrbitPositionAgreement.kt (repository)](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitPositionAgreement.kt)
- [BookOrbitPositionExchange.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitPositionExchange.kt)
- [BookOrbitProgressClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitProgressClient.kt)
- [BookOrbitCfiRepository.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitCfiRepository.kt)
- [BookOrbitLocalPositionWriter.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitLocalPositionWriter.kt)
- [ReadingStateMerge.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt)
- [LiseurDatabase.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt)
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

BookOrbit is treated as a remote provider whose position agreement protocol sits beneath the reader's generic coordinator chain. Instead of one monolithic row, the implementation uses four cooperating tables plus a traversal path and a dedicated repository that owns the mutex guarding cross-thread access to them:

- `book_orbit_position_agreement` — the durable baseline for a single selected file; it stores the CFI-vs-local-CFI/traversal/state decision surface and one durable request attempt, but never status.
- `book_orbit_cfi` — an immutable mirror of the foreign source's own submission for that account/book pair.
- `book_orbit_local_cfi` — the locally resolved CFI paired with exactly one saved Readium position, used as the local anchor during reconciliation.
- `book_orbit_status_agreement` — the decided reading status kept in a completely separate table from the positional agreement.

This document explains how these tables relate, which mutex protects them against concurrent readers and background writers, how resolution order works when a published CFI exists alongside a locally computed one, how a percentage-only fallback behaves when traversal returns no CFI, and why status agreements are decoupled from positional ones.

## Project Structure

The BookOrbit data layer is split into persistence entities/DAOs under `data/db` and coordination logic under `data/bookorbit`. The schema for all four tables, including their indexes and constraints, is registered centrally in `LiseurDatabase`. The progress exchange (`BookOrbitProgressClient`) is the only HTTP boundary on `/books/{id}/progress`, while the position repository performs the reconciliation.

```mermaid
graph TB
    subgraph "Persistence"
        POA["book_orbit_position_agreement"]
        CFI["book_orbit_cfi"]
        LOC["book_orbit_local_cfi"]
        STA["book_orbit_status_agreement"]
    end

    subgraph "Coordination"
        REP["BookOrbitPositionAgreementRepository"]
        EXC["BookOrbitPositionExchange"]
        CLI["BookOrbitProgressClient"]
        WRT["BookOrbitLocalPositionWriter"]
        MER["reconcileExactPosition"]
    end

    EXC --> REP
    REP --> CLI
    REP --> WRT
    REP --> POA
    REP --> CFI
    REP --> LOC
    REP --> STA
    CLI --> POA
    WRT --> LOC
    WRT --> POA
    MER --> POA
```

**Diagram sources**
- [LiseurDatabase.kt:2228-2364](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt#L2228-L2364)
- [BookOrbitPositionAgreement.kt (repository):78-1018](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitPositionAgreement.kt#L78-L1018)
- [BookOrbitProgressClient.kt:60-95](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitProgressClient.kt#L60-L95)
- [BookOrbitLocalPositionWriter.kt:13-75](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitLocalPositionWriter.kt#L13-L75)

**Section sources**
- [LiseurDatabase.kt:2228-2364](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt#L2228-L2364)
- [BookOrbitPositionAgreement.kt (repository):1-30](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitPositionAgreement.kt#L1-L30)

## Core Components

### Table Roles at a Glance

| Table | Row identity | Guarding purpose | Decides / Mirrors | Foreign key anchors |
| --- | --- | --- | --- | --- |
| `book_orbit_position_agreement` | `account_key` + `book_url` | Baseline + one durable request attempt per selected file | Position reconciliation surface; never status | `BookOrbitBinding(account_key, book_url)` |
| `book_orbit_cfi` | `account_key` + `book_url` | Foreign submission mirror | Only the raw CFI submitted by another device or the server; never acknowledged locally nor restored | `BookOrbitBinding(account_key, book_url)` |
| `book_orbit_local_cfi` | `account_key` + `book_url` | Local anchor for exact CFI comparison | Verified local CFI paired with exactly one saved Readium position | `BookOrbitBinding(account_key, book_url)` + `ReadingProgress(book_url)` |
| `book_orbit_status_agreement` | `account_key` + `book_url` | Independent status baseline + one durable request attempt | Resolved reading status only, never position | `BookOrbitBinding(account_key, book_url)` |

**Section sources**
- [BookOrbitPositionAgreement.kt (dao):13-68](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrbitPositionAgreement.kt#L13-L68)
- [BookOrbitCfiRecord.kt:8-43](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrbitCfiRecord.kt#L8-L43)
- [BookOrbitLocalCfi.kt:9-56](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrbitLocalCfi.kt#L9-L56)
- [BookOrbitStatusAgreement.kt:8-60](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrbitStatusAgreement.kt#L8-L60)

### Fields Mapped Per Table

**`book_orbit_position_agreement` fields**

| Column | Meaning | Notes |
| --- | --- | --- |
| `account_key`, `book_url` | Row identity and binding anchor | Composite primary key |
| `book_id`, `file_id`, `binding_revision` | Which binding this row belongs to | Staleness check on every read/write |
| `connection_epoch`, `base_url` | Active connection snapshot | Rebound on re-auth/connect |
| `agreed_local_revision`, `agreed_locator_json` | Last fully agreed local place | Updated when reconciliation settles on the local CFI |
| `agreed_remote_cfi`, `agreed_remote_percentage`, `agreed_remote_saved` | Last fully agreed remote place | Updated on settled agreement |
| `candidate_cfi`, `candidate_percentage`, `candidate_saved`, `candidate_updated_at` | Remote side of a potential choice | Refreshed by `observe` after each preflight |
| `outgoing_bytes` | Pending POST body | Must be present to be sendable |
| `sent_local_revision`, `sent_locator_json` | Snapshot captured before the POST | Cleared once agreed |
| `preflight_cfi`, `preflight_percentage`, `preflight_saved` | Remote provenance checked right before sending | Used in read-back matching |
| `attempt_state`, `attempt_generation` | Protocol phase and mutation counter | Guards against stale retries |

**`book_orbit_cfi` fields**

| Column | Meaning | Notes |
| --- | --- | --- |
| `account_key`, `book_url` | Row identity and binding anchor | Composite primary key |
| `book_id`, `file_id`, `binding_revision` | Binding provenance | Dropped if binding changes |
| `raw_cfi` | The foreign submission verbatim | Never interpreted as a locally chosen position |

**`book_orbit_local_cfi` fields**

| Column | Meaning | Notes |
| --- | --- | --- |
| `account_key`, `book_url` | Row identity and binding anchor | Composite primary key |
| `book_id`, `file_id`, `binding_revision` | Binding provenance | Comparison target for verification |
| `local_revision` | Version of `reading_progress.position_revision` at write time | Invalidates the entry when the reader moves |
| `locator_json`, `raw_cfi` | Readium locator and its verified CFI | Canonicalized through `ResourceAddress.canonicalPath` |
| Index on `book_url` | Fast lookup by book | Supports clearing per book |

**`book_orbit_status_agreement` fields**

| Column | Meaning | Notes |
| --- | --- | --- |
| `account_key`, `book_url` | Row identity and binding anchor | Composite primary key |
| `book_id`, `binding_revision` | Binding provenance |
| `connection_epoch`, `base_url` | Active connection snapshot |
| `agreed_local_status_revision`, `agreed_local_override` | Base revision and explicit override bits |
| `agreed_remote_status`, `agreed_remote_source` | Last fully agreed remote status |
| `outgoing_bytes`, `sent_status`, `sent_local_status_revision`, `sent_local_override` | Pending POST payload and pre-send snapshot |
| `preflight_remote_status`, `preflight_remote_source` | Pre-flight verification |
| `attempt_state`, `attempt_generation` | Phase and mutation counter |

**Section sources**
- [BookOrbitPositionAgreement.kt (dao):19-66](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrbitPositionAgreement.kt#L19-L66)
- [BookOrbitCfiRecord.kt:14-41](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrbitCfiRecord.kt#L14-L41)
- [BookOrbitLocalCfi.kt:15-54](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrbitLocalCfi.kt#L15-L54)
- [BookOrbitStatusAgreement.kt:14-58](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrbitStatusAgreement.kt#L14-L58)

## Architecture Overview

The position round-trip is deliberately split from the general position-sync orchestrator. Each write is one attempt, and a lost response can only be resolved by a later `GET /books/files/{id}/progress` read-back.

```mermaid
sequenceDiagram
    participant Reader as "Reader"
    participant Repo as "BookOrbitPositionAgreementRepository"
    participant Db as "Room Database"
    participant Exchange as "BookOrbitPositionExchange"
    participant Prog as "BookOrbitProgressClient"
    participant Server as "BookOrbit /progress"

    Reader->>Repo: observe(context)
    Repo->>Db: observe(accountKey, bookUrl)
    Db-->>Reader: Flow<BookOrbitPositionAgreement?>

    Note over Exchange: Bounded loop run(bookUrl)
    Exchange->>Repo: state(context)
    Repo->>Db: current(context)
    Db-->>Exchange: pending row or null

    alt unacknowledged PREPARED or retryable
        Exchange->>Repo: send(context)
        Repo->>Prog: sendBytes(outgoingBytes)
        Prog->>Server: POST /books/files/{fileId}/progress
        Server-->>Prog: MutationResult
        Prog-->>Repo: Acknowledged, Rejected, or Unresolvable
        Repo->>Repo: readBackLocked(context)
    else accepted ACKNOWLEDGED
        Exchange->>Prog: read(context)
        Prog->>Server: GET /books/files/{fileId}/progress
        Server-->>Prog: BookOrbitFileProgress
        Prog-->>Repo: remote state
    end
```

**Diagram sources**
- [BookOrbitPositionExchange.kt:44-82](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitPositionExchange.kt#L44-L82)
- [BookOrbitPositionAgreement.kt (repository):589-750](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitPositionAgreement.kt#L589-L750)
- [BookOrbitProgressClient.kt:60-95](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitProgressClient.kt#L60-L95)

## Detailed Component Analysis

### Four Cooperating Tables and Their Contracts

#### `BookOrbitPositionAgreement` — Ownership of the Decision Surface

This entity declares the full decision surface for one selected file: the last fully agreed local and remote places, the candidate side of a potential choice, the serialized outgoing POST bytes and their pre-send snapshot, the pre-flight remote provenance captured just before the POST, and the attempt protocol state machine. It is explicitly documented as "never status agreement".

Key behaviours:

- `state(context)` runs inside a transaction together with `checkCurrent(context)`, so a changed binding or connection epoch always raises `stale()` rather than returning a row for a dead session.
- `canChoose()` allows preparation when the row is `null` or `ACKNOWLEDGED`, or when there is an existing outstanding payload and the state is `MAY_HAVE_BEEN_SENT`, `UNCERTAIN`, `RETRY_REQUIRED`, or `REJECTED`.
- `matchesCandidate(remote)` requires the persisted candidate payload to agree byte-by-byte with the freshly observed remote, preventing choices from being attached to stale server state.
- `discardStalePreparation(context)` clears a prepared request when the reader has moved past it, so a subsequent normal flow recomputes it instead of replaying.

**Section sources**
- [BookOrbitPositionAgreement.kt (repository):78-1018](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitPositionAgreement.kt#L78-L1018)
- [BookOrbitPositionAgreement.kt (dao):62-68](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrbitPositionAgreement.kt#L62-L68)

#### `BookOrbitCfiRecord` — Immutable Foreign Mirror

The class comment states precisely what this table is: "Foreign source data only: never an acknowledged or locally restored position." It records only `account_key`, `book_url`, `book_id`, `file_id`, `binding_revision`, and the opaque `raw_cfi`. There is no `revision`, timestamp, ownership, or decision column, because interpretation of that string belongs to the reconciliation step below.

It is exposed through a DAO with a row query, an upsert, and an account-wide clear. A separate `BookOrbitCfiRepository` captures context around opening and parsing without registering for sync, which is why the comment says "later phases can retain a fetched CFI without adopting it".

**Section sources**
- [BookOrbitCfiRecord.kt:1-43](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrbitCfiRecord.kt#L1-L43)
- [BookOrbitCfiRepository.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitCfiRepository.kt#L1-L200)

#### `BookOrbitLocalCfi` — Verified Local Anchor

`BookOrbitLocalCfi` ties a confirmed CFI to exactly one saved `ReadingProgress`. Verification happens by comparing `bookId`, `fileId`, `bindingRevision` against the binding, plus `localRevision` against `positionRevision` and `locatorJson` against the current locator. When any of those diverge the entry is treated as unverified.

The `clearBook(bookUrl)` call is part of `BookOrbitLocalPositionWriter.save`, which means every position save begins by evicting the previous verified entry and then writes a fresh one only after all validation passes. That ordering guarantees that an interrupted write cannot leave a half-written verified link behind, because the whole replacement is inside `withTransaction`.

The `book_url` index makes per-book clearance cheap enough to run on every position update.

**Section sources**
- [BookOrbitLocalCfi.kt:9-56](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrbitLocalCfi.kt#L9-L56)
- [BookOrbitLocalPositionWriter.kt:13-75](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitLocalPositionWriter.kt#L13-L75)

#### `BookOrbitStatusAgreement` — Status Decoupled From Position

The status table mirrors the shape of the position agreement table closely — account, URL, IDs, connection snapshot, agreed local and remote fields, `outgoing_bytes`, pre-flight values, attempt state and generation — but every agreed field carries a `status` suffix. Its comment names the contract directly: "BookOrbit's status baseline and one durable status-only request."

Because the two tables share no columns other than the account/book identity, a positional disagreement cannot corrupt the stored status, and a failed status POST cannot invalidate a positional one. Both tables independently track `connection_epoch` and support `rebindConnection(epoch, baseUrl)`, which is important because BookOrbit endpoints may move when credentials change.

**Section sources**
- [BookOrbitStatusAgreement.kt:1-60](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrbitStatusAgreement.kt#L1-L60)

### Mutex-Guarded Cross-Thread Access

The entire write surface is funneled through one lock obtained from `database.bookOrbitPositionMutex`:

- `previewConflict(context)` acquires the lock immediately and delegates to `previewConflictLocked`.
- `prepareKeepLocal(preview, ...)` acquires the lock, then calls the locked variant.
- `keepLocal(preview, inReader)` locks, prepares, and sends within the same critical section.
- `adoptApproximateBaseline`, `adoptOpenOffer`, `declineServerPlace`, and `catchUpOffer` all go through `attemptMutex.withLock`.
- `send(context)` obtains the lock directly and releases it in `finally`, which is intentional: `readBackLocked` continues work off the main dispatcher even if the caller was cancelled, because a lost response must eventually settle.
- `readBackIfPending(context)` and `readBack(context)` likewise hold the lock across both the database check and the network call.

Two additional layers complement the lock:

1. **`BookOrbitPositionExchange.turn`** is a second `Mutex` protecting the bounded open-and-reconcile loop itself, ensuring that multiple background runs targeting the same book cannot interleave.
2. **`fenced(bookUrl, inReader, apply)`** chooses between `readingProgress.openBooks.whileHeld(bookUrl, apply)` when the reader made the choice and `unlessOpen(bookUrl, apply)` for a closed book. This prevents a reader from choosing a place that its own open-page set will immediately discard.

Note that `sendLocked` deliberately does not use `fenced` — the documentation comments explain why. A send writes only the agreement row and never scrolls the page; a page turn meanwhile produces a newer revision that stays dirty for the next send. This keeps the sent bytes aligned with the physical file rather than a cursor that already moved forward.

```mermaid
flowchart TD
    Start(["Entry"]) --> CheckState["Check attempt_state"]
    CheckState -->|PREPARED and allowPush| Send["POST outgoing_bytes"]
    CheckState -->|MAY_HAVE_BEEN_SENT<br/>or UNCERTAIN or RETRY_REQUIRED| ReadBack["Read back progress"]
    CheckState -->|rejected| Unresolved["Return Unresolved"]
    CheckState -->|accepted| Observe["Preflight and reconcile"]
    Send --> Outcome{"HTTP outcome"}
    Outcome -->|Rejected| MarkRejected["Set REJECTED<br/>and return status"]
    Outcome -->|Other| ReadBack
    ReadBack --> Match{"Remote matches sent CFIs?"}
    Match -->|Yes| Settled["ACKNOWLEDGED,<br/>commit agreed revisions"]
    Match -->|Anchor identical but CFI empty| RetryRequired["RETRY_REQUIRED"]
    Match -->|No| Conflict["UNCERTAIN"]
    Observe --> Decide["reconcileExactPosition"]
    Decide -->|Settled| Settled
    Decide -->|Pull| Unresolved
    Decide -->|Conflict| Conflict
    Decide -->|Unresolved| Unresolved
    Decide -->|Push| Prepare["Capture bytes and mark PREPARED"]
    Prepare --> Send
```

**Diagram sources**
- [BookOrbitPositionExchange.kt:44-82](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitPositionExchange.kt#L44-L82)
- [BookOrbitPositionAgreement.kt (repository):589-750](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitPositionAgreement.kt#L589-L750)

### Resolution Order: Published CFI Versus Locally Computed One

Resolution is delegated to `reconcileExactPosition` in `ReadingStateMerge`. That function receives six input pairs — the last agreed local revision and locator, the last agreed remote saved flag, CFI and percentage, and the corresponding current local and remote values — plus the local verified CFI.

The ordering rules, derived from the implementation, are:

1. If the local side moved since the last agreement and the local verified CFI is absent, the result is `Unresolved`. The absence of a verified CFI means there is nothing precise enough to base a conflict on.
2. If the remote is a percentage-only place and either it has no known agreed remote yet or it has moved since, the result is `Unresolved`. A percentage-only place is never pulled or overwritten blindly.
3. If the local verified CFI equals the remote CFI, the result is `Settled`. This is the fast path for the common case where one device's exact place wins.
4. If no remote has ever been agreed and the remote reports a saved place, `Unresolved` — the client should await a read-back confirmation rather than assume.
5. If only the local moved, `Push`.
6. If only the remote moved, `Pull` when the remote value has been verified against the EPUB, otherwise `Unresolved`.
7. If both sides moved, `Conflict`.
8. Percentage-only places settle to `Settled` when nothing moved.
9. The remaining default is `Unresolved`.

`observe(context, remote)` feeds the fresh remote into that function and persists the candidate fields. When reconciliation yields `Settled` with a verified local CFI and the remote CFI matches that verified value, the repository also promotes the local revision and locator into the `agreed_*` columns in the same transaction, so the row reflects the outcome even if the HTTP path never completes.

**Section sources**
- [ReadingStateMerge.kt:340-406](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L340-L406)
- [BookOrbitPositionAgreement.kt (repository):480-560](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitPositionAgreement.kt#L480-L560)

### Local-CFI Fallback When Traversal Returns Empty

Traversal is represented by `BookOrbitCfiResource.locate(cfi, publication)`, which walks the CFI path components and verifies they resolve through the spine. It refuses anything containing more than one indirection component and rejects a range whose endpoints do not share the first three spine-related steps. When any step fails — the spine component is not a `Step`, the itemref resolves to zero or multiple items, or the endpoint structure is invalid — `locate` returns `null` rather than throwing.

This `null` propagates upward as the absence of a verified local CFI. Because `reconcileExactPosition` treats a missing local verified CFI combined with local movement as `Unresolved`, a traversal failure degrades the interaction from a decisive push into a waiting posture: the client observes the remote, updates the candidate columns, and stops trying to assert ownership until the CFI can be reconstructed.

The percentage-only branch provides a related but weaker fallback. `reconcileExactPosition` permits a percentage-only remote to reach `Settled` when neither side has moved, and it forbids blind pulls or overwrites of percentage-only places. Once the device opens at that percentage and records it as the agreed remote, the unchanged percentage becomes the remote's identity; further reading pushes an exact place, and any different percentage stays unresolved.

`BookOrbitLocalPositionWriter.save` complements this by refusing to persist a CFI when the locator JSON is malformed or when the canonicalized `href` path does not match the candidate, logging and abandoning the write instead of writing an unverifiable link.

```mermaid
flowchart TD
    Start(["Observe remote"]) --> Resolve["BookOrbitCfiResource.locate"]
    Resolve --> Found{"Resolved?"}
    Found -->|No| NoLoc["local verified CFI = null"]
    Found -->|Yes| HasLoc["Valid local CFI"]
    HasLoc --> Compare{"Equals remote CFI?"}
    Compare -->|Yes| Settled["Settled"]
    Compare -->|No| Moved{"Only one side moved?"}
    NoLoc --> Moved
    Moved -->|Only local| Unresolved["Unresolved - wait"]
    Moved -->|Only remote| PullOrWait{"Verified remote?"}
    PullOrWait -->|Yes| Pull["Pull"]
    PullOrWait -->|No| Unresolved
    Moved -->|Both| Conflict["Conflict"]
    Moved -->|Neither| Percent{"Percentage only?"}
    Percent -->|Yes| Settled
    Percent -->|No| Unresolved
```

**Diagram sources**
- [BookOrbitCfiResource.kt:13-54](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitCfiResource.kt#L13-L54)
- [ReadingStateMerge.kt:340-406](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L340-L406)
- [BookOrbitLocalPositionWriter.kt:40-75](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitLocalPositionWriter.kt#L40-L75)

### Keeping Status Decoupled From Positional Agreements

Status and position share the same conceptual template — a baseline row plus a persistent request attempt, pre-flight verification, and an attempt state machine — but occupy disjoint tables with disjoint columns:

- Position fields carry `cfi`, `locator_json`, `percentage`, and `saved`; status fields carry `status` and `override` values instead.
- The position table's `agreed_*` fields are updated from `reconcileExactPosition`, which ignores reading status entirely. Its comment in the merge module states that "BookOrbit's exact position is independent of reading status and percentage rounding".
- Status uses its own `connection_epoch` and `baseUrl` columns, so a rebind affects only the status route.
- Both tables implement `get`, `write`, `rebindConnection`, and `clearAccount` with matching signatures, which keeps migration patterns consistent without introducing shared state.

The practical consequence is that a failed status upload can leave a valid positional agreement in `ACKNOWLEDGED`, and a stale positional row cannot make the status row appear settled.

**Section sources**
- [BookOrbitStatusAgreement.kt:8-60](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrbitStatusAgreement.kt#L8-L60)
- [ReadingStateMerge.kt:340-356](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L340-L356)

## Dependency Analysis

```mermaid
graph LR
    Repo["BookOrbitPositionAgreementRepository"]
    Dao["BookOrbitPositionAgreementDao"]
    LcDao["BookOrbitLocalCfiDao"]
    CfDao["BookOrbitCfiDao"]
    StaDao["BookOrbitStatusAgreementDao"]
    Prog["BookOrbitProgressClient"]
    Xport["BookOrbitProgressMutationTransport"]
    Exch["BookOrbitPositionExchange"]
    Writer["BookOrbitLocalPositionWriter"]
    Merge["reconcileExactPosition"]
    Db["LiseurDatabase"]

    Repo --> Dao
    Repo --> LcDao
    Repo --> CfDao
    Repo --> Prog
    Repo --> Xport
    Exch --> Repo
    Writer --> LcDao
    Writer --> Dao
    Repo --> Merge
    Dao --> Db
    LcDao --> Db
    CfDao --> Db
    StaDao --> Db
```

**Diagram sources**
- [BookOrbitPositionAgreement.kt (repository):78-1018](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitPositionAgreement.kt#L78-L1018)
- [BookOrbitPositionExchange.kt:1-82](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitPositionExchange.kt#L1-L82)
- [BookOrbitLocalPositionWriter.kt:1-75](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitLocalPositionWriter.kt#L1-L75)

Key coupling observations:

- The repository depends on four DAOs and two clients, making it the integration hub for the position protocol.
- `BookOrbitCfiContext` is passed around instead of individual row fields, which centralizes staleness checks in `checkCurrent` and `current`.
- `reconcileExactPosition` is the only dependency between the domain layer and the BookOrbit position state, keeping the BookOrbit-specific tables out of the domain abstraction.
- The position repository does not import the status DAO directly, reinforcing the table-level decoupling.

**Section sources**
- [BookOrbitCfiRepository.kt:31-55](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitCfiRepository.kt#L31-L55)
- [BookOrbitPositionAgreement.kt (repository):78-1018](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitPositionAgreement.kt#L78-L1018)

## Performance Considerations

- All state mutations go through `withTransaction`, and every read goes through `state`/`current`, which validate `bindingRevision` and `connection_epoch` before returning a row. This costs one extra small SELECT per operation but avoids serving rows tied to a dead binding.
- The `book_orbit_local_cfi` table carries an explicit index on `book_url`, which makes the per-write `clearBook` call proportional to the number of rows rather than scanning the whole table.
- `try-catch` over `CancellationException` around network calls in `readBackLocked` preserves cancellation semantics while still allowing the code to fall through to the network path.
- `sendLocked` uses `NonCancellable` for the read-back phase so that a cancellation that occurred after the POST does not leave the server state permanently `MAY_HAVE_BEEN_SENT`.
- The `turn` mutex in `BookOrbitPositionExchange` bounds the reconciliation loop so that repeated scheduler invocations do not serialize into N simultaneous network requests for the same book.
- The `processSpool` directory under `BookOrbitCfiRepository` ensures that parsing copies belong to a single process, allowing earlier processes' leftovers to be swept concurrently with a live open.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide

| Symptom | Likely cause | Where to inspect |
| --- | --- | --- |
| `BookOrbitPositionUnresolved` raised on every retry | Connection epoch or `base_url` no longer matches the row | `current(context)` after `checkCurrent(context)` |
| `preFlightCfi/preFlightSaved` differ from the current remote | The file changed between capture and send | `sendLocked` candidate mismatch branch |
| `attemptState` stuck at `REJECTED` | HTTP returned a non-acknowledging status | `readBackLocked` rejection branch |
| `attemptState` stuck at `MAY_HAVE_BEEN_SENT` | Network error during read-back | `readBackLocked` catch of `IOException` |
| `attemptState` stuck at `UNCERTAIN` | Read-back conflict or IO error | `readBackLocked` branch selection |
| `Unresolved` despite a visible position | Local verified CFI is absent or stale | `reconcileExactPosition` rule 1 and verification predicates in `observe`/`prepare` |
| Conflict reported even though nothing moved remotely | `remoteVerified` is false while the server did move | `reconcileExactPosition` rule 6 |
| Percentage-only place never progresses | The percentage drifted away from the agreed remote | `reconcileExactPosition` rules 2 and 8 |
| Status and position disagree | Expected, because they are separate tables with separate baselines | Compare `book_orbit_status_agreement` against `book_orbit_position_agreement` |
| Duplicate submissions after restart | Response loss during POST | Pre-flight captured in `preflight_*` columns and consumed by the read-back matcher |

**Section sources**
- [BookOrbitPositionAgreement.kt (repository):589-750](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitPositionAgreement.kt#L589-L750)
- [ReadingStateMerge.kt:340-406](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L340-L406)
- [BookOrbitProgressClient.kt:60-95](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitProgressClient.kt#L60-L95)

## Conclusion

BookOrbit's position protocol is separated from the generic coordinator chain into four focused tables plus a narrow repository. `BookOrbitPositionAgreement` owns the CFI-vs-local-CFI/traversal/state decision surface and the single durable attempt per selected file; `BookOrbitCfiRecord` holds the foreign submission verbatim without interpreting it; `BookOrbitLocalCfi` pins the verified local CFI to one saved `ReadingProgress`; and `BookOrbitStatusAgreement` stores reading status in a parallel layout that shares no meaningful columns with the positional one.

Mutual exclusion is provided by `database.bookOrbitPositionMutex`, the inner `turn` mutex on `BookOrbitPositionExchange`, and the `fenced` selector over the active open-books list, covering readers, background synchronizers, and restarted processes alike. Resolution order favors the verified local CFI, falls back to `Unresolved` when traversal yields nothing, allows percentage-only places to pass through without blind pull, and commits the settlement into the agreed columns so the observer always sees a stable answer. The two tables for position and status keep their outcomes isolated, which is exactly what makes a failed status upload harmless to an already-agreed position.

For the annotation side of the same provider, see ADR-0080, *BookOrbit annotation sync*, which describes the separate two-way sync for highlights, passage notes, bookmarks, and book notes. For the lower-level transport contracts exercised here, refer to the `data/bookorbit/` client references under `app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/`, particularly `BookOrbitHttp`, `BookOrbitProgressClient`, and `BookOrbitProgressMutationTransport`.