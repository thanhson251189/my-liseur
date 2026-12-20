# BookOrbit Concurrency & Agreement Tables

<cite>
**Referenced Files in This Document **
- [BookOrbitCfiRecord.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrbitCfiRecord.kt)
- [BookOrbitLocalCfi.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrbitLocalCfi.kt)
- [BookOrbitPositionAgreement.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrbitPositionAgreement.kt)
- [BookOrbitStatusAgreement.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrbitStatusAgreement.kt)
- [BookOrbitPositionTraversal.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrbitPositionTraversal.kt)
- [BookOrbitBinding.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrbitBinding.kt)
- [BookOrbitAnnotationAgreement.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrbitAnnotationAgreement.kt)
- [BookEvaluation.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookEvaluation.kt)
- [BookMetadataOverride.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookMetadataOverride.kt)
- [BookAiPreferences.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookAiPreferences.kt)
- [LiseurDatabase.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt)
- [BookOrbitCfiRepository.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitCfiRepository.kt)
- [BookOrbitPositionSync.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitPositionSync.kt)
- [BookOrbitStatusSync.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitStatusSync.kt)
- [BookOrbitAnnotationSync.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitAnnotationSync.kt)
- [0077-hardcover-rating-review-sync.md](file://docs/adr/0077-hardcover-rating-review-sync.md)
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
10. Appendices

## Introduction
This document describes the BookOrbit-specific persistence tables that enforce a local-CFI / traversal / status agreement protocol and guard cross-thread access through four dedicated coroutines `Mutex`es. The tables fall into two groups: (1) identity and mapping tables that tie a local book copy to the remote BookOrbit file it was read from, and (2) per-book agreement tables that record the last known values on each side so that a lost network response cannot silently drop an edit. Together they prevent two readers editing the same book from silently overwriting each other's work, and they let the position-sync coordinator iterate over books without re-downloading pages.

## Project Structure
The BookOrbit data model lives under `app/src/main/kotlin/com/chmouel/liseur/data/db/`, one Kotlin entity + DAO pair per table. All entities are registered in the Room `@Database` declaration in `LiseurDatabase.kt`, which also declares the four mutexes used to serialize BookOrbit operations. The corresponding coordinators live alongside them under `app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/`.

```mermaid
graph TB
    subgraph "Data layer"
        Binding["BookOrbitBinding"]
        CfiRecord["BookOrbitCfiRecord"]
        LocalCfi["BookOrbitLocalCfi"]
        PosAgreement["BookOrbitPositionAgreement"]
        StatusAgreement["BookOrbitStatusAgreement"]
        Traversal["BookOrbitPositionTraversal / _item"]
        AnnotationAgreement["BookOrbitAnnotationAgreement"]
        Evaluation["BookEvaluation (+ sync/poll/retained)"]
        MetaOverride["BookMetadataOverride (revisions + sync + poll)"]
        AiPrefs["BookAiPreferences"]
    end

    subgraph "Coordinators"
        PositionSync["BookOrbitPositionSync"]
        StatusSync["BookOrBitStatusSync"]
        AnnotationSync["BookOrbitAnnotationSync"]
        CfiRepo["BookOrbitCfiRepository"]
    end

    Binding --> CfiRecord
    Binding --> LocalCfi
    Binding --> PosAgreement
    Binding --> StatusAgreement
    Binding --> AnnotationAgreement
    Traversal --> Binding
    CfiRepo --> LocalCfi
    PositionSync --> Traversal
    PositionSync --> PosAgreement
    StatusSync --> StatusAgreement
    AnnotationSync --> AnnotationAgreement
```

**Diagram sources **
- [LiseurDatabase.kt:1-80](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt#L1-L80)
- [BookOrbitBinding.kt:1-161](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrbitBinding.kt#L1-L161)
- [BookOrbitPositionTraversal.kt:1-73](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrbitPositionTraversal.kt#L1-L73)

**Section sources**
- [LiseurDatabase.kt:1-80](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt#L1-L80)

## Core Components
Each component below specifies primary key, indexes/column types/nullability at a conceptual level, and which DAO operations carry or participate in mutex protection. The primary keys are defined by Room's `primaryKeys` attribute; indices are declared via Room's `indices` attribute where present; nullability follows Kotlin property types (`?` → nullable column, non-null → NOT NULL with a default).

| Table | Primary Key | Indexes | Guarded Ops |
|---|---|---|---|
| `book_orbit_binding` | `(account_key, book_url)` | none (unique PK implicit) | `bindIfUnbound`, `write`, `clearBook`, `clearAccount`, `positionPage`, `unlinkedUploads`, `clearOrphans` |
| `book_orbit_cfi` | `(account_key, book_url)` | none | `write`, `get`, `clearAccount` |
| `book_orbit_local_cfi` | `(account_key, book_url)` | `INDEX_book_orbit_local_cfi_book_url` on `book_url` | `write`, `get`, `clearBook`, `clearAccount` |
| `book_orbit_position_agreement` | `(account_key, book_url)` | none | `write`, `observe`, `get`, `rebindConnection`, `clearAccount`, plus all `attempt_*` state changes |
| `book_orbit_status_agreement` | `(account_key, book_url)` | none | `write`, `get`, `rebindConnection`, `clearAccount` |
| `book_orbit_position_traversal` | `(account_key)` | none | `write`, `get`, `clearAccount` |
| `book_orbit_position_traversal_item` | `(account_key, book_url)` | none (PK) | `capture`, `page` |
| `book_orbit_annotation_agreement` | `(account_key, book_url, kind, remote_id)` | `book_orbit_annotation_agreement_book_url_local_id_idx` on `(book_url, local_id)` | `upsert`, `forBook`, `byLocalId`, `delete*`, `deleteForAccount`, `deleteForBook` |
| `book_evaluation` | `(book_url, field)` | none | `edit`, `upsert`, `retain*` |
| `metadata_override_revision` | `(book_url, field)` | none | `revision*`, `nextRevision`, `retireEdits` |
| `metadata_override_sync` | `(peer_id, book_url, field)` | none | `states`, `state`, `upsertState`, `invalidateWork`, `rekeyStates` |
| `metadata_override_poll` | `peer_id` | none | `poll`, `latestPoll`, `deletePoll`, `countForPeer` |
| `book_ai_preferences` | `book_url` | none | `put`, `get`, `forget`, `setTranslation`, `setNarration` |

Key nullability patterns worth noting: many fields are deliberately nullable to hold transient request state — for example `BookOrbitPositionAgreement.outgoingBytes`, `candidateCfi`, `sentLocalRevision`, `preflightCfi`, `attemptState`; and `BookOrbitStatusAgreement.agreedRemoteStatus`, `sentStatus`, `preflightRemoteStatus`, `attemptState`. Nullability is what makes the "no pending round-trip yet" vs "pending but unacked" vs "acked" states distinguishable without a separate state column.

**Section sources**
- [BookOrbitBinding.kt:25-161](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrbitBinding.kt#L25-L161)
- [BookOrbitCfiRecord.kt:9-43](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrbitCfiRecord.kt#L9-L43)
- [BookOrbitLocalCfi.kt:9-56](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrbitLocalCfi.kt#L9-L56)
- [BookOrbitPositionAgreement.kt:12-68](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrbitPositionAgreement.kt#L12-L68)
- [BookOrbitStatusAgreement.kt:9-60](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrbitStatusAgreement.kt#L9-L60)
- [BookOrbitPositionTraversal.kt:8-73](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrbitPositionTraversal.kt#L8-L73)
- [BookOrbitAnnotationAgreement.kt:14-62](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrbitAnnotationAgreement.kt#L14-L62)
- [BookEvaluation.kt:10-38](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookEvaluation.kt#L10-L38)
- [BookMetadataOverride.kt:14-187](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookMetadataOverride.kt#L14-L187)
- [BookAiPreferences.kt:9-38](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookAiPreferences.kt#L9-L38)

## Architecture Overview
The protocol has three cooperating loops. A traversal loop walks the catalog once per connection epoch and collects the set of books whose positions must be polled. For each book, a per-row attempt state records exactly one durable request. A second, independent status loop reconciles read/unread/finished state separately from passage position. An annotation loop reconciles anchor-based highlights and notes. All three loops are serialized against four distinct `Mutex`es.

```mermaid
sequenceDiagram
    participant Reader as "Reader thread"
    participant Sync as "BookOrbitPositionSync"
    participant Traversal as "BookOrbitPositionTraversalDao"
    participant Agg as "BookOrbitPositionAgreementDao"
    participant Status as "BookOrBitStatusSync"
    participant Annot as "BookOrbitAnnotationSync"

    Reader->>Sync: syncAll(snapshot)
    Sync->>Sync: turn.withLock() (bookOrbitTraversalMutex)
    Sync->>Traversal: clearAccount + write(traversal)
    Sync->>Traversal: capture(accountKey)
    loop page by page
        Sync->>Traversal: page(accountKey, afterUrl, limit)
        Sync->>Agg: get(accountKey, bookUrl)
        Note over Agg: attempt_state records one request row
    end
    Status->>Status: bookOrbitStatusMutex.withLock()
    Status->>Status: reconcile read/unread/finished
    Annot->>Annot: bookOrbitAnnotationMutex.withLock()
    Annot->>Annot: reconcile incoming annotations by anchor
```

**Diagram sources **
- [BookOrbitPositionSync.kt:1-60](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitPositionSync.kt#L1-L60)
- [BookOrbitStatusSync.kt:1-60](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitStatusSync.kt#L1-L60)
- [BookOrbitAnnotationSync.kt:20-40](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitAnnotationSync.kt#L20-L40)

### How Lost Updates Are Prevented
The central invariant is that every remotely-visible value is compared against a stored base before being written back. The mechanism varies by domain:

- **Position**: `BookOrbitPositionAgreement` stores the server-side baseline (`agreedRemoteCfi`, `agreedRemotePercentage`) plus one durable outgoing request described by `outgoingBytes` and `sentLocalRevision`. If the write is not acknowledged, the client re-reads the server, detects that the remote value matches what it had already sent, and does not overwrite the locally newer candidate. The `connection_epoch` column lets account switching invalidate in-flight rows so a replacement connection does not replay stale state.
- **Status**: `BookOrbitStatusAgreement` mirrors the shape above but tracks `agreedLocalStatusRevision` / `agreedLocalOverride` and their sent counterparts. `sync()` returns early when the local choice is not new and there is no prepared attempt, and when nothing changed since the last ack it falls through to recovery rather than a redundant write.
- **Annotations**: `BookOrbitAnnotationAgreement.last_*` columns store the last value both sides agreed on, while `pending_op` / `pending_payload` hold the outstanding op until ACK. Because the entity is keyed by `(account_key, book_url, kind, remote_id)`, a conflict between local and remote edits is expressed as a new pending op row rather than an unguarded overwrite, and conflicts are surfaced via `last_cfi` comparison.
- **Evaluations / metadata overrides**: these use a per-field revision counter plus `acked_revision`. `BookEvaluation.revision > max(retiredRevision, state?.ackedRevision ?: 0)` drives whether a value is still owed to any peer, and `RetainedEvaluation` preserves the high-water mark across re-keying of work identities.

**Section sources**
- [BookOrbitPositionAgreement.kt:12-68](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrbitPositionAgreement.kt#L12-L68)
- [BookOrBitStatusAgreement.kt:9-60](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrbitStatusAgreement.kt#L9-L60)
- [BookOrBitAnnotationAgreement.kt:14-62](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrbitAnnotationAgreement.kt#L14-L62)
- [BookEvaluation.kt:10-38](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookEvaluation.kt#L10-L38)

## Detailed Component Analysis

### `BookOrbitCfiRecord` — Server-Side CFI Mapping
Maps one account + one remote book URL to the canonical server-side CFI string, together with the file identity and the binding revision that was current when the mapping was captured. It carries no position ownership information — the class comment marks it foreign-source only and explicitly excludes locally restored positions.

Primary key: `(account_key, book_url)` — composite, referencing `BookOrbitBinding` via `account_key` + `book_url` with cascade delete/update. The `binding_revision` column lets the consumer reject the record if the underlying binding has been replaced. Columns: `account_key` (String), `book_url` (String), `book_id` (Long), `file_id` (Long), `binding_revision` (Long), `raw_cfi` (String).

DAO guardedness: `BookOrbitCfiDao.get` / `write` / `clearAccount` are plain transactions accessed through `BookOrbitCfiRepository.capture()`, which runs inside `database.withTransaction { }` and is invoked from synchronization paths. Writes are always preceded by a `check(context)` that validates the binding, so a stale `fileId` causes the caller to bail rather than publish a wrong mapping.

```mermaid
flowchart TD
    Start(["capture(bookUrl)"]) --> Tx["withTransaction"]
    Tx --> GetBind["binding = get(accountKey, bookUrl)"]
    GetBind --> BindNull{"binding == null?"}
    BindNull -->|Yes| Stale["stale() -> return null context"]
    BindNull -->|No| Build["build BookOrbitCfiContext(... binding ...)"]
    Build --> Match{"matches(binding)?"}
    Match -->|No| Stale
    Match -->|Yes| Return["return context"]
```

**Diagram sources **
- [BookOrbitCfiRepository.kt:63-80](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitCfiRepository.kt#L63-L80)

**Section sources**
- [BookOrBitCfiRecord.kt:9-43](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrBitCfiRecord.kt#L9-L43)
- [BookOrBitCfiRepository.kt:63-80](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitCfiRepository.kt#L63-L80)

### `BookOrBitLocalCfi` — Device-Local CFI, Latest Value and Revision
Pairs a verified local CFI with exactly one saved Readium position. It adds two version counters beyond the shared binding identity: `localRevision` (the position row's revision the locator came from) and `localRevision` plus `locator_json` to detect out-of-band position updates, and `file_id` / `file_format` / `file_size` / `file_name` to prove the locator belongs to the currently-bound edition.

Primary key: `(account_key, book_url)`. Index: `book_url` alone. Foreign keys cascade from `BookOrbitBinding` and from `ReadingProgress`. Columns include `account_key`, `book_url`, `book_id`, `file_id`, `binding_revision`, `local_revision`, `locator_json`, `raw_cfi`.

Guarantees: `BookOrbitLocalCfiDao.clearBook(bookUrl)` and `clearAccount(accountKey)` let the reader drop the validated local mapping when the binding itself changes or the account switches, forcing re-verification on next open. `write` is an upsert keyed by the composite PK.

**Section sources**
- [BookOrBitLocalCfi.kt:9-56](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrBitLocalCfi.kt#L9-L56)

### `BookOrBitPositionAgreement` — Recorded Latest CFI and Comparison Result
The core of the position protocol. It holds:

- The stable baseline: `connection_epoch`, `baseUrl`, plus the latest values agreed with the server (`agreedLocalRevision`, `agreedLocatorJson`, `agreedRemoteCfi`, `agreedRemotePercentage`, `agreedRemoteSaved`).
- One durable outgoing request: `candidateCfi`, `candidatePercentage`, `candidateSaved`, `candidateUpdatedAt`, `outgoingBytes`, `sentLocalRevision`, `sentLocatorJson`.
- Preflight snapshots: `preflightCfi`, `preflightPercentage`, `preflightSaved`.
- Retry metadata: `attemptState`, `attemptGeneration`.

Primary key: `(account_key, book_url)`. No index. `attemptGeneration` defaults to 0 and acts as a cheap CAS guard inside Kotlin code for the retry loop; `attemptState` is the durable handshake phase token.

DAO guardedness: `get`, `observe`, `write`, `rebindConnection`, `clearAccount` are all exposed through `BookOrBitPositionAgreementDao`. Crucially, the repository methods that mutate attempt state acquire `database.bookOrbitPositionMutex`: `previewConflict`, `prepareKeepLocal`, and `keepLocal` all run through `attemptMutex.withLock`, and `keepLocal` chains `prepareKeepLocalLocked` then `sendLocked` under the same lock. `rebindConnection` is called by account-switch logic to swap `connection_epoch` / `baseUrl` on the whole account, preventing a replacement connection from consuming rows bound to the old socket.

```mermaid
stateDiagram-v2
    [*] --> Unattempted
    Unattempted --> Preflighted : "preflight succeeds"
    Unattempted --> Outgoing : "sendLocked"
    Outgoing --> Acked : "server acked"
    Outgoing --> Rejected : "non-2xx"
    Rejected --> Outgoing : "retry within attempt_generation"
    Acked --> Agreed : "re-read confirms"
    Agreed --> [*]
    Outgoing --> Conflict : "server differs from candidate"
    Conflict --> ExplicitRetryRequired : "user kept local"
    ExplicitRetryRequired --> Outgoing : "keepLocal => sendLocked"
```

**Diagram sources **
- [BookOrBitPositionAgreement.kt:60-150](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrBitPositionAgreement.kt#L60-L150)

**Section sources**
- [BookOrBitPositionAgreement.kt:12-68](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrBitPositionAgreement.kt#L12-L68)
- [BookOrBitPositionAgreement.kt:60-150](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrBitPositionAgreement.kt#L60-L150)

### `BookOrBitStatusAgreement` — Read/Unread/Finished State Reconciliation
Records the book-level status baseline separately from passage position. It mirrors the position agreement shape with status-specific names: `agreedLocalStatusRevision`, `agreedLocalOverride`, `agreedRemoteStatus`, `agreedRemoteSource`, plus `sentStatus`, `sentLocalStatusRevision`, `sentLocalOverride`, `preflightRemoteStatus`, `preflightRemoteSource`, `attemptState`, `attemptGeneration`.

Primary key: `(account_key, book_url)`. Foreign key to `BookOrBitBinding` cascades. Columns are mostly nullable except `connection_epoch`, `base_url`, `agreedLocalStatusRevision` (default 0), `agreedLocalOverride` (default 0), `attemptGeneration` (default 0).

DAO guardedness: `get`, `write`, `rebindConnection`, `clearAccount` are exposed through `BookOrBitStatusAgreementDao`. All mutations happen inside `database.bookOrbitStatusMutex.withLock { }` — the entire `sync()` method is wrapped with this lock, so opening the reader, doing a status check, and pushing a new status cannot interleave with another device or background worker. The lock is coarse-grained per account, not per book, which keeps a status round-trip atomic end-to-end.

**Section sources**
- [BookOrBitStatusAgreement.kt:9-60](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrBitStatusAgreement.kt#L9-L60)
- [BookOrBitStatusSync.kt:24-60](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitStatusSync.kt#L24-L60)

### `BookOrBitPositionTraversal` and `BookOrBitPositionTraversalItem` — Ordered Pagination Without Re-Download
A two-table design that turns an infinite catalog stream into a finite, restartable queue. `BookOrbitPositionTraversal` is a single row per account capturing the observation session: `connection_epoch`, `baseUrl`, `afterUrl` (cursor), `succeeded`, `failure`, `finished`. `BookOrbitPositionTraversalItem` is a frozen snapshot of the membership for that session, carrying `(account_key, book_url, book_id, fileId, bindingRevision)`.

Primary keys: traversal row `(account_key)`; items `(account_key, book_url)`. Cascade foreign key from traversal to item.

DAO guardedness: `get`, `write`, `clearAccount` on traversal; `capture` and `page` on items. `capture` joins `book_orbit_binding` against `books` and filters to EPUB files that are `SELECTED` or `DOWNLOADED` and still linked to the `books` table with a non-null `remote_uuid` and a null `browse_server_id` — i.e., only real BookOrbit books, never browse-only items. The `page` query is ordered by `book_url` and uses `afterUrl` as a cursor so repeated calls resume exactly where the last one left off.

```mermaid
flowchart TD
    Acct(["acquire traversal for accountKey"]) --> Clear["traversals.clearAccount(accountKey)"]
    Clear --> Write["write(BookOrBitPositionTraversal)"]
    Write --> Capture["capture(accountKey): join binding to books"]
    Capture --> Page["page(accountKey, afterUrl=NULL, limit)"]
    Page --> HasRow{"any rows?"}
    HasRow -->|Yes| Send["poll position for each book_url"]
    Send --> Advance["advance afterUrl"]
    Advance --> Page
    HasRow -->|No| Finish["mark finished=true"]
```

**Diagram sources **
- [BookOrBitPositionTraversal.kt:8-73](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrBitPositionTraversal.kt#L8-L73)
- [BookOrBitPositionSync.kt:26-56](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitPositionSync.kt#L26-L56)

**Section sources**
- [BookOrBitPositionTraversal.kt:8-73](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrBitPositionTraversal.kt#L8-L73)
- [BookOrBitPositionSync.kt:26-56](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitPositionSync.kt#L26-L56)

### `BookOrBitBinding` — Local-to-Remote Identity Anchor
The foundational table. It answers the question "which remote BookOrbit file is *this* local book read as?". It carries the server-supplied `book_id`, `file_id`, `file_format`, `file_size`, `file_name`, a monotonically bumped `revision` (default 0), a persisted `state` enum name, `updated_at`, and an optional `local_sha256` for upload-adopted books.

Primary key: `(account_key, book_url)`. No index beyond the PK. The `state` column stores the enum spelling directly so the spellings become part of the schema.

Four states matter to the protocol: `UNBOUND`, `SELECTED`, `DOWNLOADED`, `MISSING`. Once a choice leaves `UNBOUND`, a refresh never replaces it — the reader must explicitly choose again. `bindIfUnbound` is annotated `@Transaction` and returns the existing row unchanged if a non-`UNBOUND` row already exists, then inserts the first candidate using `insertMissing` with `OnConflictStrategy.IGNORE`. `write` is a Room-generated upsert, deliberately not hand-written because Liseur's minimum SQLite is too old for the required syntax — this is a deliberate compatibility constraint checked by tests.

Guarantees: cascade FK to `BookOrbitBinding` means deleting the binding deletes all derived agreement/cfi/local-cfi rows automatically. `clearOrphans` purges bindings whose remote-only `books` row vanished during cleanup, and `unlinkedUploads` finds uploads whose local `books` row lost its `remote_uuid`.

```mermaid
classDiagram
    class BookOrBitBinding {
        +String accountKey
        +String bookUrl
        +Long bookId
        +Long? fileId
        +String? fileFormat
        +Long? fileSize
        +String? fileName
        +Long revision
        +String state
        +Long updatedAt
        +String? localSha256
        +stateValue(): BookOrBitBindingState
    }
    class BookOrBitBindingState {
        <<enum>> UNBOUND
        <<enum>> SELECTED
        <<enum>> DOWNLOADED
        <<enum>> MISSING
        +fromStored(value): BookOrBitBindingState
    }
    class BookOrBitBindingDao {
        +get(accountKey, bookUrl) BookOrBitBinding
        +forAccount(accountKey) List
        +positionPage(accountKey, afterUrl, limit) List
        +bookUrls(accountKey) List
        +delete(accountKey, bookUrl)
        +clearAccount(accountKey)
        +clearBook(bookUrl)
        +unlinkedUploads(accountKey) List
        +clearOrphans()
        +bindIfUnbound(binding) BookOrBitBinding
        +insertMissing(binding) Long
        +write(binding)
    }
    BookOrBitBinding ..> BookOrBitBindingState : "uses"
    BookOrBitBindingDao --> BookOrBitBinding : "operates on"
```

**Diagram sources **
- [BookOrBitBinding.kt:25-161](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrBitBinding.kt#L25-L161)

**Section sources**
- [BookOrBitBinding.kt:25-161](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrBitBinding.kt#L25-L161)

### `BookOrBitAnnotationAgreement` — Anchor-Based Incoming Annotation Reconciliation
One row per remote annotation or bookmark per account + book + kind + remote identifier. It stores the local id (derived from `account + remoteId`, or an adopted legacy id), the `file_id` (CFIs are only valid for that edition), the last agreed-on content (`last_cfi`, `last_text`, `last_note`, `last_color`), and the pending operation (`pending_op`, `pending_payload`) which is null when in sync. `updated_at` defaults to `System.currentTimeMillis()`.

Primary key: `(account_key, book_url, kind, remote_id)`. Index: `(book_url, local_id)`, used by `byLocalId` lookups. Note the absence of a foreign key — this is intentional so annotation rows survive deletion of the binding without cascading away.

DAO guardedness: `forBook`, `byLocalId`, `upsert`, `delete`, `deleteForAccount`, `deleteForBook` are all exposed through `BookOrBitAnnotationAgreementDao`. Every mutation path in `BookOrBitAnnotationSync` acquires `database.bookOrbitAnnotationMutex`, so opening imports and reader edits cannot race. Because `remote_id` is assigned eagerly as a negative provisional id, offline creates and interrupted writes survive restarts inside this single table instead of requiring a separate queue table.

**Section sources**
- [BookOrBitAnnotationAgreement.kt:14-62](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrBitAnnotationAgreement.kt#L14-L62)
- [BookOrBitAnnotationSync.kt:20-40](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitAnnotationSync.kt#L20-L40)

### `BookEvaluation` — Per-Book Rating Stored Locally Before Push to Hardcover (ADR-0077)
Per book and per field (`rating`, `review`) the rating/review value plus the display title/author, plus `revision` and `retiredRevision` for merge resolution. `updateAt` is a wall-clock timestamp. The `owed(state)` helper answers whether a row is still waiting for any peer acknowledgment.

Three supporting tables extend it: `evaluation_sync` (per-peer, per-book, per-field acknowledgement tracking with `work_id`, `acked_revision`, `sent_json`, `sent_revision`, `applied_write_id`, `polled_at`, `remote_cover_sha256`, `remote_cover_updated_at`, `remote_head`); `evaluation_poll` (per-peer polling start timestamp); and `retained_evaluation` (preserves evaluation values across work identity migrations, storing `original_url` and JSON `identifiers`).

DAO guardedness: `edit(bookUrl, field, value, title, author, now)` is a `@Transaction` that validates the field, invalidates any applied write for that field, and upserts a new revision obtained from `nextRevision()`. Retention flows go through `retain(bookUrl, identifiers)` which joins work aliases, persists a retained identity, rewrites the evaluated values and agreements, and marks them retained. `retireEdits()` + `deletePeer(peerId)` form `forgetPeer`, which drops a peer's influence on convergence without losing the writer's own edits.

ADR-0077 intent: ratings and reviews flow both ways whenever a Hardcover account is connected; the `book_evaluation` table holds the authoritative local value, and `acked_revision` plus the peer-level `evaluation_sync` state ensure a change on either side is not silently overwritten when both differ.

```mermaid
erDiagram
  BOOK_EVALUATION {
    string book_url PK
    string field PK
    string value
    string title
    string author
    long revision
    long retired_revision
    long updated_at
  }
  EVALUATION_SYNC {
    string peer_id PK
    string book_url PK
    string field PK
    string work_id
    long acked_revision
    string sent_json
    long sent_revision
    string applied_write_id
    long polled_at
  }
  EVALUATION_POLL {
    string peer_id PK
    long started_at
  }
  RETAINED_EVALUATION {
    string book_url PK
    string original_url
    string identifiers
  }
  BOOK_EVALUATION ||--o{ EVALUATION_SYNC : "acknowledged by peer"
  EVALUATION_SYNC ||--|| EVALUATION_POLL : "one poll per peer"
  BOOK_EVALUATION ||--o{ RETAINED_EVALUATION : "retained through migration"
```

**Diagram sources **
- [BookEvaluation.kt:10-176](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookEvaluation.kt#L10-L176)

**Section sources**
- [BookEvaluation.kt:10-176](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookEvaluation.kt#L10-L176)
- [0077-hardcover-rating-review-sync.md:1-60](file://docs/adr/0077-hardcover-rating-review-sync.md#L1-L60)

### `BookMetadataOverride` — User-Supplied Title/Author/Cover Overrides That Survive Refresh
Stores user-provided overrides in `metadata_override_revision` (keyed by `book_url + field`, where `field ∈ {title, author, description, cover}`) with `revision`, `retired_revision`, and `updated_at`. Two sync tables track convergence per peer: `metadata_override_sync` (per peer, book, field) carrying `work_id`, `acked_revision`, `sent_json`, `sent_revision`, `polled_at`, plus remote cover provenance (`remote_cover_sha256`, `remote_cover_updated_at`, `remote_head`) and an `adopted` flag marking values taken from the server rather than the reader. `metadata_override_poll` records per-peer polling starts.

DAO guardedness: `nextRevision()` reads `MAX(revision) + 1` across *all* books, including retired revisions, so concurrent writers from multiple devices cannot claim the same revision. `trackedBooks(peerId)` unions unsynced revisions and active sync rows so discovery always includes peers with pending work. `owedRevisionCountForBook` and `outstandingSyncCountForBook` answer the convergence questions the scheduler needs before issuing a poll. `deleteForBook` combines `deleteRevisionsForBook` and `deleteStatesForBook`, and `rekeyPeer(from, to)` atomically remaps both `metadata_override_sync` and `metadata_override_poll`.

**Section sources**
- [BookMetadataOverride.kt:14-187](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookMetadataOverride.kt#L14-L187)

### `BookAiPreferences` — Per-Book AI / Read-Aloud Choices
Holds two free-form directions: `translation_direction` and `narration_direction`, both default empty strings, keyed solely by `book_url`.

DAO guardedness: `get`, `put`, `forget` are plain; `setTranslation` and `setNarration` are `@Transaction` methods that perform a get-or-create followed by a copy update, so two simultaneous readers setting different preferences resolve deterministically on a single database row rather than interleaving writes. This is the lightest example of the pattern: the column-level PK plus a small transaction gives you serializable semantics without an explicit mutex.

**Section sources**
- [BookAiPreferences.kt:9-38](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookAiPreferences.kt#L9-L38)

## Dependency Analysis
The four mutexes are owned by `LiseurDatabase` and distributed to the classes that need them. They are deliberately separated by protocol dimension rather than shared globally, which limits contention while still guaranteeing intra-protocol safety.

```mermaid
graph LR
    DB["LiseurDatabase<br/>bookOrbitPositionMutex / <br/>bookOrbitTraversalMutex / <br/>bookOrbitStatusMutex / <br/>bookOrbitAnnotationMutex"]
    PS["BookOrbitPositionSync"]
    PA["BookOrBitPositionAgreementRepository"]
    SS["BookOrBitStatusSync"]
    AS["BookOrBitAnnotationSync"]
    CR["BookOrBitCfiRepository"]

    DB -->|"bookOrbitTraversalMutex"| PS
    DB -->|"bookOrbitPositionMutex"| PA
    DB -->|"bookOrbitStatusMutex"| SS
    DB -->|"bookOrbitAnnotationMutex"| AS
```

**Diagram sources **
- [LiseurDatabase.kt:74-77](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt#L74-L77)
- [BookOrBitPositionSync.kt:34-36](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitPositionSync.kt#L34-L36)
- [BookOrBitPositionAgreement.kt:78](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrBitPositionAgreement.kt#L78)
- [BookOrBitStatusSync.kt:26](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitStatusSync.kt#L26)
- [BookOrBitAnnotationSync.kt:37](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitAnnotationSync.kt#L37)

The diagram shows which accessor a given component reads, and every access site is annotated in the source.

**Section sources**
- [LiseurDatabase.kt:74-77](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt#L74-L77)
- [BookOrBitPositionSync.kt:34-36](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitPositionSync.kt#L34-L36)
- [BookOrBitStatusSync.kt:26](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitStatusSync.kt#L26)
- [BookOrBitAnnotationSync.kt:37](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitAnnotationSync.kt#L37)

### Relationship Between the `Mutex` Discipline and the Position-Sync Coordinator
`BookOrBitPositionSync` implements `PositionSync`, and the app's `PositionSyncCoordinator` composes it (alongside the Drive peer) through the `PositionSyncCoordinator(PositionSync)` constructor. The coordinator is what the periodic WorkManager-backed `PositionSyncWorker` invokes, so the traversal mutex is effectively the single entry point for any automatic book-position walk initiated by background scheduling.

There are three distinct locks, and their scope matters:

1. **`bookOrbitTraversalMutex`** — held by `BookOrBitPositionSync.syncAll(syncAll(snapshot))` around the whole traversal + per-book poll loop. This guarantees one active traversal per connection, so a re-dial clears `afterUrl` and starts fresh rather than desynchronizing cursors.
2. **`bookOrbitPositionMutex`** — acquired by `BookOrBitPositionAgreementRepository.previewConflict`, `prepareKeepLocal`, and `keepLocal`. These are the reader-facing decision points, so an explicit keep-local choice blocks further conflict previews and retries for that attempt.
3. **`bookOrbitStatusMutex`** — held by `BookOrBitStatusSync.sync(context, restoreAfterPosition)`, which wraps the entire read-unread/finished reconciliation.
4. **`bookOrbitAnnotationMutex`** — held by `BookOrBitAnnotationSync.enqueueCreate` and every other mutation, guaranteeing an import+edit sequence cannot overlap.

Because the position traversal holds `bookOrbitTraversalMutex` for the duration of its loop, and the per-book attempt state in `book_orbit_position_agreement` is mutable only under `bookOrbitPositionMutex`, the two layers compose safely: a traversal may observe rows written by an attempt path, but it never mutates them. The only shared mutation path is through the DAO accessors themselves, which is why `rebindConnection` / `clearAccount` appear on both agreement tables and on the traversal row alike — they are coordinated by `RemoteAccountRepository` when the underlying account switches.

```mermaid
sequenceDiagram
    participant Worker as "PositionSyncWorker"
    participant Coord as "PositionSyncCoordinator"
    participant PS as "BookOrbitPositionSync"
    participant DB as "LiseurDatabase"
    participant Dao as "BookOrbitPositionTraversalDao"

    Worker->>Coord: startPeriodic()
    Coord->>PS: syncAll(SyncSnapshot?)
    PS->>DB: bookOrbitTraversalMutex.withLock()
    DB-->>PS: lock acquired
    PS->>Dao: clearAccount + write(traversal)
    PS->>Dao: capture(accountKey)
    loop paging
        PS->>Dao: page(accountKey, afterUrl, limit)
        Note over PS,Dao: attemptState rows updated under bookOrbitPositionMutex elsewhere
    end
```

**Diagram sources **
- [BookOrBitPositionSync.kt:34-56](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitPositionSync.kt#L34-L56)
- [LiseurDatabase.kt:74-77](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt#L74-L77)

## Performance Considerations
- **Traversal pagination** avoids re-downloading by paging `book_orbit_position_traversal_item` on `book_url` with an `afterUrl` cursor. `LIMIT` is supplied by the caller, so the loop is bounded regardless of library size.
- **Index usage**: `book_orbit_local_cfi.book_url` supports fast per-book lookups by the CFI repository; `book_orbit_annotation_agreement.book_url + local_id` supports the import lookup path. No additional indexes exist on the agreement tables because each update touches a single well-known composite primary key, making an extra index unnecessary overhead.
- **Row size**: the position and status agreement rows intentionally carry large payload columns (`outgoingBytes: ByteArray`, `locator_json: String`) so that a single read-back can reconstruct a full attempt without a secondary lookup. This trades space for fewer joins during the common retry path.
- **Batch clearing**: account-scoped clear methods (`clearAccount`, `clearOrphans`, `deleteForBook`) batch related deletions in one DAO call rather than pulling lists into Kotlin, reducing round trips during account teardown.
- **`rebindConnection` vs `clearAccount`**: the preferred upgrade path is `rebindConnection(accountKey, epoch, baseUrl)` when only the socket changes, which preserves every `attemptState` and candidate row and merely bumps the epoch so stale attempts notice the switch. Full `clearAccount` is reserved for genuine account rotation.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
- **"Position stuck at 'rejected' or 'explicit retry required'** — inspect `book_orbit_position_agreement.attemptState` and `attemptGeneration`. Non-null `outgoingBytes` with a matching `sentLocalRevision` means the client believes it wrote something; a server mismatch will show a `candidateCfi`/`candidatePercentage` pair from the last read-back. If `attemptState` is non-null and no progress is possible, clearing the account (which calls `clearAccount`) resets it.
- **"Two readers see each other's place"** — verify `binding_revision` in `book_orbit_binding` matches the value carried by the CFI record and local CFI row. If a refresh moved the book to a different `file_id`, the reader must explicitly write the binding again; otherwise the stored choice stays pointing at the older file.
- **"Status never converges"** — check `book_orbit_status_agreement.sentStatus` vs `agreedRemoteStatus`. When `outgoingBytes` is non-null and no preflight is recorded, a round trip is in flight. The status loop holds `bookOrbitStatusMutex` for the whole `sync` call, so concurrent background workers must not bypass it.
- **"Annotation duplicate after restart"** — confirm the provisional `remote_id` is negative in `book_orbit_annotation_agreement`; a positive id means the server assigned one, and a second create would collide on the PK. Because the row is recreated through `upsert` with `REPLACE`, the previous pending op is simply superseded.
- **"Rating missing after work identity changed"** — `book_evaluation` and `evaluation_sync` are rewired through `retain(bookUrl, identifiers)` and `rekeyPeer`; if `retained_evaluation` is empty for a book that previously rated, the identity was never retained. `retained_evaluation.original_url` is the backup of the pre-migration `book_url`.
- **"Overrides disappear on refresh"** — overrides live in `metadata_override_revision` (and optionally `metadata_override_sync` if pushed). `deleteForBook(bookUrl)` clears both; accidental cleanup of the `books` row triggers `clearOrphans`, which removes the binding but not the override. Re-link the `books.url` to `metadata_override_revision.book_url` to recover visibility.
- **Mutex deadlocks** — because the four mutexes are scoped by protocol dimension, a deadlock can only arise if a method acquires more than one. Audited call sites hold exactly one: `syncAll` (traversal), `keepLocal` (position agreement), `sync` (status), and `enqueueCreate` / import paths (annotation). Never nest calls between protocols.

**Section sources**
- [BookOrBitPositionAgreement.kt:12-68](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrBitPositionAgreement.kt#L12-L68)
- [BookOrBitStatusAgreement.kt:9-60](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrBitStatusAgreement.kt#L9-L60)
- [BookOrBitAnnotationAgreement.kt:14-62](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrBitAnnotationAgreement.kt#L14-L62)
- [BookEvaluation.kt:10-176](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookEvaluation.kt#L10-L176)
- [BookMetadataOverride.kt:14-187](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookMetadataOverride.kt#L14-L187)
- [BookOrBitBinding.kt:25-161](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrBitBinding.kt#L25-L161)

## Conclusion
The ten BookOrbit-related tables form a layered contract: `BookOrBitBinding` pins the remote edition, `BookOrBitCfiRecord` and `BookOrBitLocalCfi` pin the position representation, and the `*_agreement` tables pin the last-values on each side so a failed round trip cannot silently discard work. The positional loop walks a finite traversal cursor, the status loop reconciles read/unread/finished independently, and the annotation loop serializes anchor edits — all behind four narrow `Mutex`es that mirror those three protocols plus one reader-choice gate. Combined with revision counters, `acked_revision` baselines, and `connection_epoch`-based invalidation, this design prevents the classic lost-update problem across simultaneous readers while keeping each synchronization pass bounded and deterministic.

[No sources needed since this section summarizes without analyzing specific files]

## Appendices

### A. Entity Summary Table

| Table | Row shape (key fields) | Purpose |
|---|---|---|
| `book_orbit_binding` | `(account_key, book_url)` + `book_id`, `file_id`, `file_format`, `file_size`, `file_name`, `revision`, `state`, `updatedAt`, `localSha256` | Canonical remote-file identity for a local book |
| `book_orbit_cfi` | `(account_key, book_url)` + `book_id`, `file_id`, `binding_revision`, `raw_cfi` | Server-supplied CFI mapping only |
| `book_orbit_local_cfi` | `(account_key, book_url)` + `file_id`, `binding_revision`, `local_revision`, `locator_json`, `raw_cfi` | Verified local CFI paired with a saved position |
| `book_orbit_position_agreement` | `(account_key, book_url)` + baseline + one candidate + preflight + attempt state | Position read/write handshake |
| `book_orbit_status_agreement` | `(account_key, book_url)` + baseline + sent/preflt/status fields | Status-only read/unread/finished handshake |
| `book_orbit_position_traversal[_item]` | `(account_key)` + `(account_key, book_url)` + `file_id`, `binding_revision` | Ordered, resumable book walk |
| `book_orbit_annotation_agreement` | `(account_key, book_url, kind, remote_id)` + `file_id`, last agreed content, pending op | Anchor-based annotation reconciliation |
| `book_evaluation(+ sync/poll/retained)` | `(book_url, field)` + `value`, `title`, `author`, `revision`, `retiredRevision` | Per-book rating/review with merge resolution |
| `metadata_override_revision(+ sync/poll)` | `(book_url, field)` + `revision`, `retiredRevision`, `updated_at` | User overrides that survive refresh |
| `book_ai_preferences` | `book_url` + `translationDirection`, `narrationDirection` | Per-book AI/read-aloud choices |

**Section sources**
- [BookOrBitBinding.kt:25-161](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrBitBinding.kt#L25-L161)
- [BookOrBitCfiRecord.kt:9-43](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrBitCfiRecord.kt#L9-L43)
- [BookOrBitLocalCfi.kt:9-56](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrBitLocalCfi.kt#L9-L56)
- [BookOrBitPositionAgreement.kt:12-68](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrBitPositionAgreement.kt#L12-L68)
- [BookOrBitStatusAgreement.kt:9-60](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrBitStatusAgreement.kt#L9-L60)
- [BookOrBitPositionTraversal.kt:8-73](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrBitPositionTraversal.kt#L8-L73)
- [BookOrBitAnnotationAgreement.kt:14-62](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrBitAnnotationAgreement.kt#L14-L62)
- [BookEvaluation.kt:10-176](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookEvaluation.kt#L10-L176)
- [BookMetadataOverride.kt:14-187](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookMetadataOverride.kt#L14-L187)
- [BookAiPreferences.kt:9-38](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookAiPreferences.kt#L9-L38)