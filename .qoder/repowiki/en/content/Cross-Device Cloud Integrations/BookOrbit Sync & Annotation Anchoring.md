# BookOrbit Sync & Annotation Anchoring

<cite>
**Referenced Files in This Document**
- [BookOrbitCfi.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitCfi.kt)
- [BookOrbitCfiDom.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitCfiDom.kt)
- [BookOrbitCfiResource.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitCfiResource.kt)
- [BookOrbitLocalCfi.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrbitLocalCfi.kt)
- [BookOrbitCfiRecord.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrbitCfiRecord.kt)
- [BookOrbitPositionAgreement.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitPositionAgreement.kt)
- [BookOrbitPositionExchange.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitPositionExchange.kt)
- [BookOrbitPositionAgreement.kt (DAO)](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrbitPositionAgreement.kt)
- [BookOrbitStatusSync.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitStatusSync.kt)
- [BookOrbitStatusMapping.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitStatusMapping.kt)
- [BookOrbitStatusAgreement.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrbitStatusAgreement.kt)
- [BookOrbitTime.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitTime.kt)
- [BookOrbitOpening.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader\progress/BookOrbitOpening.kt)
- [BookOrbitIncomingAnchor.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/progress/BookOrbitIncomingAnchor.kt)
- [BookOrbitSelectionCfi.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/progress/BookOrbitSelectionCfi.kt)
- [BookOrbitViewportCfi.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/progress/BookOrbitViewportCfi.kt)
- [BookOrbitAnnotationImport.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/BookOrbitAnnotationImport.kt)
- [BookOrbitAnnotationClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitAnnotationClient.kt)
- [BookOrbitBinding.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrbitBinding.kt)
- [LiseurDatabase.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt)
</cite>

## Table of Contents
1. Introduction
2. Project Structure
3. Core Components
4. Architecture Overview
5. Detailed Component Analysis
6. Dependency Analysis
7. Performance Considerations
8. Troubleshooting Guide
9. Conclusion

## Introduction
The BookOrbit synchronization layer is a three-protocol agreement system for position, reading status, and annotation anchoring. Unlike a plain OPDS provider that merely lists content, it must keep a device's exact CFI-based location, book-level finished state, and remote annotations in sync across devices while protecting against EPUB repagination, lost network replies, stale files, and divergent reader choices. This document explains each protocol, the local anchor model, conflict resolution flow, timestamp conventions, and the complete annotation import path from a remote annotation to an anchored local highlight.

## Project Structure
The BookOrbit subsystem spans data models, network clients, persistence helpers, and reader-facing open/annotation code:

```mermaid
graph TB
    subgraph "Reader Open Path"
        Opening["BookOrbitOpening"]
        SelectionCfi["BookOrbitSelectionCfi"]
        ViewportCfi["BookOrbitViewportCfi"]
        IncomingAnchor["BookOrbitIncomingAnchor"]
    end

    subgraph "Position Protocols"
        Exchange["BookOrbitPositionExchange"]
        Agreement["BookOrbitPositionAgreementRepository"]
        PositionTable["book_orbit_position_agreement"]
        LocalCfiTable["book_orbit_local_cfi"]
        RemoteCfiTable["book_orbit_cfi"]
    end

    subgraph "Status Protocol"
        StatusSync["BookOrbitStatusSync"]
        StatusTable["book_orbit_status_agreement"]
        Mapping["BookOrbitStatusMapping"]
    end

    subgraph "Annotation Protocols"
        Import["BookOrbitAnnotationImport"]
        Client["BookOrbitAnnotationClient"]
        Binding["BookOrbitBinding"]
    end

    subgraph "Shared Anchor Model"
        Cfi["BookOrbitCfi"]
        CfiDom["BookOrbitCfiDom"]
        CfiResource["BookOrbitCfiResource"]
        Time["BookOrbitTime"]
    end

    Opening --> Exchange
    Opening --> SelectionCfi
    SelectionCfi --> ViewportCfi
    Exchange --> Agreement
    Agreement --> PositionTable
    Agreement --> LocalCfiTable
    Agreement --> RemoteCfiTable
    StatusSync --> StatusTable
    StatusSync --> Mapping
    Client --> Binding
    IncomingAnchor --> Import
    Import --> Cfi
    Import --> CfiDom
    ViewportCfi --> Cfi
    ViewportCfi --> CfiDom
    ViewportCfi --> CfiResource
    SelectionCfi --> CfiDom
    SelectionCfi --> CfiResource
    Cfi --> CfiResource
    Time --> Agreement
    Time --> StatusSync
```

**Diagram sources**
- [BookOrbitPositionAgreement.kt:100-300](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitPositionAgreement.kt#L100-L300)
- [BookOrbitPositionExchange.kt:1-82](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitPositionExchange.kt#L1-L82)
- [BookOrbitStatusSync.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitStatusSync.kt#L1-L120)
- [BookOrbitAnnotationClient.kt:1-208](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitAnnotationClient.kt#L1-L208)
- [BookOrbitIncomingAnchor.kt:1-231](file://app/src/main/kotlin/com/chmouel/liseur/reader/progress/BookOrbitIncomingAnchor.kt#L1-L231)
- [BookOrbitAnnotationImport.kt:1-95](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/BookOrbitAnnotationImport.kt#L1-L95)

**Section sources**
- [BookOrbitPositionAgreement.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitPositionAgreement.kt#L1-L200)
- [BookOrbitStatusSync.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitStatusSync.kt#L1-L200)
- [BookOrbitAnnotationClient.kt:1-208](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitAnnotationClient.kt#L1-L208)
- [BookOrbitCfi.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitCfi.kt#L1-L200)
- [BookOrbitCfiDom.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitCfiDom.kt#L1-L200)
- [BookOrbitCfiResource.kt:1-54](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitCfiResource.kt#L1-L54)

## Core Components
The subsystem organizes behavior into distinct layers:

- Anchor model: `BookOrbitCfi`, `BookOrbitCfiResource`, and `BookOrbitCfiDom` parse, locate, and verify CFI paths without treating them as absolute guarantees once the publication changes.
- Persistence anchors: `BookOrbitCfiRecord` stores raw foreign CFI; `BookOrbitLocalCfi` binds a verified Readium locator to that anchor.
- Position agreement: `BookOrbitPositionAgreementRepository` and its DAO own one durable request per account+book, guarded by the shared database mutexes.
- Status agreement: `BookOrbitStatusSync` and `BookOrbitStatusMapping` reconcile finished-state overrides independently of positions.
- Annotation import and replay: `BookOrbitIncomingAnchor`, `BookOrbitSelectionCfi`, `BookOrbitViewportCfi`, `BookOrbitAnnotationImport`, and `BookOrbitAnnotationClient` capture and place anchors under the bound file.

**Section sources**
- [BookOrbitCfiResource.kt:1-54](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitCfiResource.kt#L1-L54)
- [BookOrbitLocalCfi.kt:1-56](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrbitLocalCfi.kt#L1-L56)
- [BookOrbitCfiRecord.kt:1-43](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrbitCfiRecord.kt#L1-L43)
- [BookOrbitPositionAgreement.kt (DAO):1-68](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrbitPositionAgreement.kt#L1-L68)
- [BookOrbitStatusAgreement.kt:1-60](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrbitStatusAgreement.kt#L1-L60)
- [BookOrbitTime.kt:1-50](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitTime.kt#L1-L50)

## Architecture Overview
BookOrbit implements three durable protocols. Position synchronization uses a preflight, possible push or pull, and read-back confirmation. Status synchronization is independent of positions and carries explicit server source information. Annotation anchoring converts remote CFIs into locally verifiable DOM selections and retains the original binding so later replays use the same resource and file identity.

```mermaid
sequenceDiagram
    participant Reader as "Reader Session"
    participant Opening as "BookOrbitOpening"
    participant Exchange as "BookOrbitPositionExchange"
    participant Repo as "BookOrbitPositionAgreementRepository"
    participant DB as "LiseurDatabase"
    participant Server as "BookOrbit Progress API"

    Reader->>Opening: "Propose restore offer"
    Opening->>Exchange: "run(context)"
    Exchange->>Repo: "state + observe(remote)"
    Repo->>DB: "Check current binding and attempts"
    Repo->>Server: "Read progress for context"
    Server-->>Repo: "Remote CFI, percentage, saved flag"
    Repo-->>Exchange: "ExactPositionDecision"
    alt Push needed
        Exchange->>Repo: "prepare + send"
        Repo->>Server: "POST/PATCH progress bytes"
        Server-->>Repo: "Ack / uncertain / reject"
        Repo->>Server: "Read back"
    else Conflict or pull
        Exchange-->>Opening: "Conflict preview or agreed"
    end
    Opening-->>Reader: "Open at chosen locator"
```

**Diagram sources**
- [BookOrbitOpening.kt:1-74](file://app/src/main/kotlin/com/chmouel/liseur/reader\progress/BookOrbitOpening.kt#L1-L74)
- [BookOrbitPositionExchange.kt:20-82](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitPositionExchange.kt#L20-L82)
- [BookOrbitPositionAgreement.kt:100-300](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitPositionAgreement.kt#L100-L300)
- [LiseurDatabase.kt:74-77](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt#L74-L77)

## Detailed Component Analysis

### CFI Anchor Model
Three classes coordinate the lifecycle of a foreign EPUB CFI before it becomes a usable DOM anchor:

- `BookOrbitCfi` parses canonical CFI syntax, preserving full text assertions and side bias. It returns either a point or range with a parent path and two endpoint paths. Temporal or spatial offsets are rejected because they cannot be safely treated as text positions.
- `BookOrbitCfiResource.locate` strips spine and itemref prefix steps to produce a resource identifier plus local start/end paths. An invalid indirection pattern, missing step count, or mismatched spine step causes failure.
- `BookOrbitCfiDom` verifies the parsed paths inside a particular EPUB resource's DOM. It walks child indices, id assertions, text slot offsets, text-before/text-after assertions, and side biases, then validates ordering and offset ranges. Capture builds an exact wire representation only when re-resolution succeeds on the live node.

```mermaid
flowchart TD
    Start([Start with remote CFI]) --> Parse["Parse BookOrbitCfi"]
    Parse --> Locate{"Locate spine and itemref<br/>in BookOrbitEpubPackage"}
    Locate -->|No| Reject["Reject anchor"]
    Locate -->|Yes| Resolve["Walk DOM through BookOrbitCfiDom"]
    Resolve --> Valid{"Start and end valid<br/>and ordered?"}
    Valid -->|No| Reject
    Valid -->|Yes| Output["Return resolved Position/Range"]
```

**Diagram sources**
- [BookOrbitCfi.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitCfi.kt#L1-L200)
- [BookOrbitCfiResource.kt:10-54](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitCfiResource.kt#L10-L54)
- [BookOrbitCfiDom.kt:20-160](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitCfiDom.kt#L20-L160)

**Section sources**
- [BookOrbitCfi.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitCfi.kt#L1-L200)
- [BookOrbitCfiResource.kt:1-54](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitCfiResource.kt#L1-L54)
- [BookOrbitCfiDom.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitCfiDom.kt#L1-L200)

### Device-Local Anchors: BookOrbitLocalCfi and BookOrbitCfiRecord
Two tables distinguish verified device state from raw remote state:

| Entity | Purpose | Primary Key | Important Fields |
|---|---|---|---|
| `BookOrbitLocalCfi` | Verified Readium locator paired with one saved device position. | `account_key`, `book_url` | `book_id`, `file_id`, `binding_revision`, `local_revision`, `locator_json`, `raw_cfi` |
| `BookOrbitCfiRecord` | Foreign BookOrbit CFI only, not an acknowledged local position. | `account_key`, `book_url` | `book_id`, `file_id`, `binding_revision`, `raw_cfi` |

Both tables cascade on deletion from their owning `BookOrbitBinding`. The local version additionally depends on the `ReadingProgress` row so that a change in saved place can invalidate or refresh the binding.

**Section sources**
- [BookOrbitLocalCfi.kt:1-56](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrbitLocalCfi.kt#L1-L56)
- [BookOrbitCfiRecord.kt:1-43](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrbitCfiRecord.kt#L1-L43)

### Position Synchronization
Position synchronization has four stages:

1. **Capture**: A `BookOrbitOpenedEpub` provides a `BookOrbitCfiContext`, the loaded publication, and access to the original EPUB resource DOM. For user-created highlights, both selection and viewport captures convert WebView-selected DOM nodes into verified CFI strings.
2. **Negotiation**: `BookOrbitPositionExchange.run` serializes negotiation through its turn `Mutex` and delegates to `BookOrbitPositionAgreementRepository`. It distinguishes settled, pulled, pushed, conflicting, unresolved, recovered, and retry states.
3. **Persistence**: The repository writes the `book_orbit_position_agreement` row, including candidate state, outgoing request bytes, sent local revision/locator, preflight values, attempt generation, and current attempt state.
4. **Read-back or recovery**: A lost response leaves `MAY_HAVE_BEEN_SENT`, `UNCERTAIN`, or `RETRY_REQUIRED`. Next runs check whether the last known attempt should be recovered, retried, or discarded after validation.

#### Mutexes Guarding Per-Book State
`LiseurDatabase` exposes four shared `Mutex` instances used by BookOrbit subsystems:

| Mutex | Owner and Role |
|---|---|
| `bookOrbitPositionMutex` | Central serialized boundary for position-agreement reads, offers, writes, and preflights. |
| `bookOrbitTraversalMutex` | Bound traversal access for position discovery pages. |
| `bookOrbitStatusMutex` | Serialized boundary for status agreement fetch/sync/recovery. |
| `bookOrbitAnnotationMutex` | Serializes annotation discovery, create, patch, delete, and recovery operations against one reader session. |

Each exchange also uses a process-local `turn` `Mutex` inside `BookOrbitPositionExchange` so that multiple coroutines targeting the same book cannot interleave negotiation.

```mermaid
flowchart TD
    Enter(["Enter run(bookUrl)"]) --> CheckCfi["cfis.check(context)"]
    CheckCfi --> LoadState["Load book_orbit_position_agreement"]
    LoadState --> IsRejected{"Attempt REJECTED?"}
    IsRejected -->|Yes| Unresolved["Return Unresolved"]
    IsRejected -->|No| InFlight{"MAY_HAVE_BEEN_SENT,<br/>UNCERTAIN, RETRY_REQUIRED?"}
    InFlight -->|Yes| ReadBack["agreement.readBack(context)"]
    ReadBack --> Recover{"Agreed?"}
    Recover -->|Yes| Recovered(["Result.Recovered"])
    Recover -->|No| DeliverDelivered["delivered(result)"]
    DeliverDelivered --> RetryOrConflict(["RetryAfterReadBack or Conflict"])
    InFlight -->|No| Prepared{"PREPARED?"}
    Prepared -->|Yes and allowPush| StillMatches{"preparedStillMatches(context)?"}
    StillMatches -->|Yes| Send["agreement.send(context)"]
    Send --> Delivered(["Pushed"])
    StillMatches -->|No| Discard["discardStalePreparation(context)"]
    Prepared -->|No| Decide["observe(remote) decision"]
    Decide --> Settled{"Settled?"}
    Settled -->|Yes| Agreed(["Result.Agreed"])
    Settled -->|No| Pull{"Pull?"}
    Pull -->|Yes| UnresolvedChoice(["Result.Unresolved"])
    Pull -->|No| Conflict{"Conflict?"}
    Conflict -->|Yes| ConflictResult(["Result.Conflict"])
    Conflict -->|No| PushDecide{"Push?"}
    PushDecide -->|Yes and allowPush| Prepare["agreement.prepare(context)"]
    Prepare --> SendAgain["delivered(agreement.send(context))"]
    PushDecide -->|No| LeaveUnresolved(["Result.Unresolved"])
```

**Diagram sources**
- [BookOrbitPositionExchange.kt:20-82](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitPositionExchange.kt#L20-L82)
- [BookOrbitPositionAgreement.kt:100-300](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitPositionAgreement.kt#L100-L300)
- [LiseurDatabase.kt:74-77](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt#L74-L77)

**Section sources**
- [BookOrbitPositionExchange.kt:1-82](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitPositionExchange.kt#L1-L82)
- [BookOrbitPositionAgreement.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitPositionAgreement.kt#L1-L200)
- [BookOrbitPositionAgreement.kt (DAO):1-68](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrbitPositionAgreement.kt#L1-L68)
- [LiseurDatabase.kt:74-77](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt#L74-L77)

### Status Synchronization
`BookOrbitStatusSync` reconciles finished-state choices independently of position agreements. Its main entry performs the following sequence:

1. Serialize under `bookOrbitStatusMutex`.
2. Capture and validate the CFI context.
3. Detect uploaded-file replacement via `BookOrbitAdoptedSource`; if replaced, mark failures rather than mix statuses between editions.
4. Recover any outstanding persistent status mutation before fetching remotely.
5. Validate local identity revisions and owner account.
6. Determine target status from the local override and mapping.
7. If the remote already acknowledges it, settle immediately.
8. Otherwise persist the outgoing payload, mark may-have-been-sent, mutate, and then read back and confirm.
9. Adopt acknowledged remote status changes into local `FinishedState`.

`BookOrbitStatusMapping` translates between Liseur's `FinishedOverride` and remote string statuses such as `read`, `unread`, `want_to_read`, `on_hold`, `abandoned`, and conditional `reading`. The mapping deliberately rejects non-manual sources unless the progression justifies deriving a `reading` choice.

```mermaid
stateDiagram-v2
    [*] --> Identify : "sync(context)"
    Identify --> RecoverPending : "outgoingBytes != null"
    Identify --> Compare : "no pending request"
    RecoverPending --> Compare : "recovered or failed"
    Compare --> Settle : "remote acknowledges"
    Compare --> PersistRequest : "local changed or position changed status"
    PersistRequest --> Mutation : "send bytes"
    Mutation --> ReadBack : "accepted or uncertain"
    Mutation --> Failure : "rejected"
    ReadBack --> Settle : "acknowledged"
    ReadBack --> Uncertain : "not acknowledged"
    Compare --> ApplyRemote : "remote changed"
    ApplyRemote --> Settle : "adopted"
    Uncertain --> RetryNextRun : "save as UNCERTAIN"
    Settle --> [*]
```

**Diagram sources**
- [BookOrbitStatusSync.kt:20-200](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitStatusSync.kt#L20-L200)
- [BookOrbitStatusMapping.kt:1-50](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitStatusMapping.kt#L1-L50)
- [BookOrbitStatusAgreement.kt:1-60](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrbitStatusAgreement.kt#L1-L60)

**Section sources**
- [BookOrbitStatusSync.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitStatusSync.kt#L1-L200)
- [BookOrbitStatusMapping.kt:1-50](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitStatusMapping.kt#L1-L50)

### Annotation Import Wire Shapes and Anchoring
A remote annotation arrives as `BookOrbitRemoteAnnotation`, carrying `id`, optional `cfi`, `fileId`, `text`, `color`, `style`, `note`, `chapterTitle`, `origin`, `positionStatus`, and `updatedAt`. Bookmarks arrive separately as `BookOrbitRemoteBookmark`, which deduplicates by exact remote CFI.

The client supports:

| Operation | Request Shape | Success Behavior | Expected Failure Behavior |
|---|---|---|---|
| List annotations | GET `/books/{bookId}/annotations?readerFileId={fileId}` | Returns list of parsed annotations | Binding checked around network; stale context aborts result |
| Create annotation | POST body `{ cfi, bookFileId, text, color?, note?, chapterTitle? }` | Returns new annotation ID | 4xx mapped to `Rejected(status)`; uncertain network becomes `Uncertain` |
| Patch annotation | PATCH `{ note?: string|null, color?: string }` | Accepts partial update or clears note when requested | HTTP error propagated via `MutationResult` |
| Delete annotation | DELETE `/books/{bookId}/annotations/{id}` | Returns true for success or 404 | Non-ignored HTTP errors return false |
| Create bookmark | POST `{ cfi, bookFileId, title }` | Returns remote bookmark | 4xx mapped to `Rejected(status)`; uncertain becomes `Uncertain` |
| Delete bookmark | DELETE `/books/{bookId}/bookmarks/{id}` | Returns true for success or 404 | Non-ignored HTTP errors return false |

Import proceeds through `BookOrbitAnnotationImport`:

1. Parse the remote CFI into `BookOrbitCfi`.
2. Project it onto the bound publication using `BookOrbitCfiResource.locate`.
3. Resolve the CFI to DOM coordinates with `BookOrbitAnnotationCfi.resolve`.
4. Surround it with surrounding text through `surroundings`.
5. Return `Placed(href, text, before, after, progression)` for annotation placement.
6. Compute deterministic local IDs from account and remote identifier so repeated imports find existing marks instead of duplicating them.

For user-made highlights, the reader first captures a viewport or selection CFI. The viewport approach captures a DOM path, rebuilds a full epubcfi through `assemble`, resolves it in the original EPUB resource, checks surrounding text slots, and then double-checks stability. The selection approach evaluates JS to get start and end containers, computes local paths, and requires that the reconstructed text matches the selected quote.

`BookOrbitBinding` ties everything to the edition whose bytes were actually downloaded or adopted. The binding holds `accountKey`, `bookUrl`, `bookId`, `fileId`, `fileFormat`, `fileSize`, `fileName`, `revision`, `state`, `updatedAt`, and `localSha256` for uploads. A first-choice rule prevents automatic drift across scanned editions. Annotations are scoped through the `readerFileId` query parameter and validated before and after every call.

```mermaid
sequenceDiagram
    participant Remote as "BookOrbit Server"
    participant Client as "BookOrbitAnnotationClient"
    participant CfiRepo as "BookOrbitCfiRepository"
    participant Resource as "BookOrbitCfiResource"
    participant Dom as "BookOrbitCfiDom"
    participant Importer as "BookOrbitAnnotationImport"

    Remote-->>Client: "List /books/{bookId}/annotations"
    Client->>CfiRepo: "checked(context) - before"
    Client->>Remote: "HTTP GET"
    Remote-->>Client: "[{ cfi, text, color, style, ... }]"
    Client->>CfiRepo: "checked(context) - after"
    Client-->>Importer: "List of BookOrbitRemoteAnnotation"
    loop For each annotation
        Importer->>Resource: "locate(parse(cfi), publication)"
        Resource-->>Importer: "href + local paths"
        Importer->>Dom: "resolve(resource, document, cfi, text)"
        Dom-->>Importer: "Range or null"
        Importer-->>Caller: "Placed(href, text, before, after, progression) or skip"
    end
```

**Diagram sources**
- [BookOrbitAnnotationClient.kt:1-208](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitAnnotationClient.kt#L1-L208)
- [BookOrbitAnnotationImport.kt:1-95](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/BookOrbitAnnotationImport.kt#L1-L95)
- [BookOrbitCfiResource.kt:10-54](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitCfiResource.kt#L10-L54)
- [BookOrbitCfiDom.kt:20-160](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitCfiDom.kt#L20-L160)

#### Anchor Drift and Missing Resources
Common failure modes include:

- **EPUB repagination**: A surviving CFI path no longer indexes the same element or character offset. `BookOrbitCfiDom.resolve` returns null during verification, and the importer skips the annotation.
- **Missing resource**: `BookOrbitCfiResource.locate` cannot find a matching spine item or does not find the required spine/itemref indirection structure.
- **Text assertion mismatch**: text-before/text-after conditions do not match the joined DOM text slot.
- **DOM wrapper changes**: captured DOM differs from the stored path index, especially around injected wrappers, but `skipWrapper` only applies to caller-provided reader elements, not EPUB structure.
- **Wrong edition**: `BookOrbitBinding.revision` and `BookOrbitCfiRecord.bookId/fileId/bindingRevision` guard prevent applying a remote anchor to another local edition.

**Section sources**
- [BookOrbitAnnotationClient.kt:1-208](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitAnnotationClient.kt#L1-L208)
- [BookOrbitAnnotationImport.kt:1-95](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/BookOrbitAnnotationImport.kt#L1-L95)
- [BookOrbitCfiResource.kt:10-54](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitCfiResource.kt#L10-L54)
- [BookOrbitCfiDom.kt:20-160](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitCfiDom.kt#L20-L160)
- [BookOrbitBinding.kt:1-161](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrbitBinding.kt#L1-L161)

### Timestamp Ordering with BookOrbitTime
Timestamps come from a Node service backed by Postgres and are ISO-8601 instants, usually ending with `Z` but occasionally with an explicit server offset. `BookOrbitTime.parse` accepts a timezone-aware value, then falls back to a naive `LocalDateTime` interpreted as UTC rather than discarding potentially valid reading time data. `format` writes the canonical UTC string with milliseconds required by progress endpoints.

This object keeps position, status, and annotation timestamps comparable by epoch milliseconds. Conflicts in position negotiation should therefore rely on structured agreement fields and revision numbers; timestamps alone should not resolve concurrent changes made by multiple readers.

**Section sources**
- [BookOrbitTime.kt:1-50](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitTime.kt#L1-L50)

## Dependency Analysis
The synchronization components form cohesive boundaries:

```mermaid
graph LR
    Context["BookOrbitCfiContext"] --> Binding["BookOrbitBinding"]
    Context --> File["reader file identity"]
    Context --> Spine["spineStep + bookUrl"]

    Repo["BookOrbitPositionAgreementRepository"] --> PositionTable["book_orbit_position_agreement"]
    Repo --> LocalCfi["book_orbit_local_cfi"]
    Repo --> RemoteCfi["book_orbit_cfi"]
    Repo --> PositionMutex["bookOrbitPositionMutex"]

    Status["BookOrbitStatusSync"] --> StatusTable["book_orbit_status_agreement"]
    Status --> StatusMutex["bookOrbitStatusMutex"]
    Status --> Mapping["BookOrbitStatusMapping"]

    Import["BookOrbitAnnotationImport"] --> AnchorModel["BookOrbitCfi/CfiDom/CfiResource"]
    Import --> Spine

    Client["BookOrbitAnnotationClient"] --> Binding
    Client --> Http["BookOrbitHttp"]

    Opening["BookOrbitOpening"] --> Exchange["BookOrbitPositionExchange"]
    Selection["BookOrbitSelectionCfi"] --> Viewport["BookOrbitViewportCfi"]
    Viewport --> AnchorModel
    Selection --> AnchorModel
    Incoming["BookOrbitIncomingAnchor"] --> AnchorModel
```

**Diagram sources**
- [BookOrbitPositionAgreement.kt:100-300](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitPositionAgreement.kt#L100-L300)
- [BookOrbitStatusSync.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitStatusSync.kt#L1-L120)
- [BookOrbitAnnotationClient.kt:1-208](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitAnnotationClient.kt#L1-L208)
- [BookOrbitAnnotationImport.kt:1-95](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/BookOrbitAnnotationImport.kt#L1-L95)
- [BookOrbitOpening.kt:1-74](file://app/src/main/kotlin/com/chmouel/liseur/reader\progress/BookOrbitOpening.kt#L1-L74)

### Coupling Summary
- Position and status agreements share a common binding contract but maintain separate databases rows and dedicated mutexes. This reduces contention and prevents a stalled status sync from blocking position recovery.
- The anchor model is reused across incoming anchors, viewport captures, and selection captures, which avoids duplicating spine/itemref stripping and DOM walking logic.
- `BookOrbitAnnotationClient` delegates all identity checks to `BookOrbitCfiRepository`, keeping HTTP routing separate from version validation.
- `BookOrbitOpening` owns transient navigator lifecycle state; it survives view teardown for automatic pulls and accepted choices but clears itself after application or explicit failure.

**Section sources**
- [BookOrbitPositionExchange.kt:1-82](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitPositionExchange.kt#L1-L82)
- [BookOrbitAnnotationClient.kt:180-208](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitAnnotationClient.kt#L180-L208)
- [BookOrbitOpening.kt:1-74](file://app/src/main/kotlin/com/chmouel/liseur/reader\progress/BookOrbitOpening.kt#L1-L74)

## Performance Considerations
- DOM lookup dominates annotation import. Both `BookOrbitCfiDom.wolf` and viewport captures traverse parent and sibling chains, split text nodes, and compare quoted substrings. Capturing is safe only while the correct page and layout generation are confirmed.
- CFI parsing and splicing avoid instant DOM resolution; this preserves the exact foreign structure until a publication-specific verifier confirms it.
- Network calls always bracket the request with CFI context validation, preventing accidental work when the reader navigates away mid-call.
- Repagination detection relies on capturing twice for viewport candidates and asserting stable path, text, and surrounding tokens.
- Position and status mutations should be batched by callers where possible, because each successful attempt updates agreement metadata and revision counters.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
| Symptom | Likely Cause | Recommended Action |
|---|---|---|
| Position read-back reports `Unresolved` | Last attempt recorded rejection, or attempt is in an unexpected state. | Call `run` again after confirming the CFI context has not changed. |
| Status sync fails with `StaleIdentity` | Local `statusRevision`, `ownerAccount`, or finished override changed during sync, or uploaded file was replaced. | Re-run sync only after verifying `BookOrbitBinding.holdsUploaded` and latest local progress. |
| Status sync reports `StatusUnresolved` | Outgoing payload exists but remote did not acknowledge the intended target. | Allow the next sync run to recover; a newer local choice stays unsent. |
| Annotation disappears after reopening | CFI no longer resolves to the expected element or text slot. | Keep `BookOrbitRemoteAnnotation`; `hrefOf` remains available, but import returns `null` if verification fails. |
| Same remote annotation appears twice locally | Duplicate insertion before local ID resolution. | Use `BookOrbitAnnotationImport.localId` with account key and remote id, and treat duplicate writes as no-op. |
| Highlight jumps after page reflow | Selection capture happened while layout generation changed. | Retake selection or re-enter the viewport; the verification pipeline compares path and surrounding text. |
| Position sync loops between uncertain and conflict | Remote progress changed after send, or preflight CFI drifted. | Review candidate CFI versus `book_orbit_local_cfi.raw_cfi` and let read-back determine whether to retry. |

**Section sources**
- [BookOrbitPositionExchange.kt:20-82](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitPositionExchange.kt#L20-L82)
- [BookOrbitStatusSync.kt:120-200](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitStatusSync.kt#L120-L200)
- [BookOrbitAnnotationImport.kt:35-70](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/BookOrbitAnnotationImport.kt#L35-L70)
- [BookOrbitViewportCfi.kt:50-160](file://app/src/main/kotlin/com/chmouel/liseur/reader/progress/BookOrbitViewportCfi.kt#L50-L160)

## Conclusion
BookOrbit synchronization separates concerns cleanly: the CFI anchor model describes exact locations without falsely claiming permanence; `BookOrbitLocalCfi` and `BookOrbitCfiRecord` distinguish verified device state from remote origin; `BookOrbitPositionAgreementRepository` and `BookOrbitPositionExchange` serialize negotiation and recover from partially delivered requests; `BookOrbitStatusSync` manages finishing decisions independently; and the annotation pipeline projects remote CFIs onto verified DOM locations while retaining `BookOrbitBinding` identity for later replays. The shared `LiseurDatabase` mutexes isolate position, traversal, status, and annotation state, reducing cross-protocol interference. Failures generally map to repagination drift, missing resources, or stale bindings, and should be handled through verification failure and reattachment rather than guessing at percentages.