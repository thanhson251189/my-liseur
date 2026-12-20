# Ko-Sync Peer State & Missing Documents

<cite>
**Referenced Files in This Document **
- [KosyncPeer.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/KosyncPeer.kt)
- [KosyncMissingDocument.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/KosyncMissingDocument.kt)
- [RemoteStats.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/RemoteStats.kt)
- [RemoteServer.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/RemoteServer.kt)
- [KosyncAccountRepository.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncAccountRepository.kt)
- [KosyncPositionSync.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncPositionSync.kt)
- [0014-kosync.md](file://docs/adr/0014-kosync.md)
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
This document describes the persistence-backed state used by the Ko-Sync (KOReader kosync) peers subsystem. It focuses on two tables:

- `kosync_peer` — holds a single connection row describing a paired KOReader kosync server instance. Its rows encode the mount root, the username, an auth key sealed with the device Keystore, a pairing timestamp, and a last position-sync timestamp. A dedicated single-row scheme (`SINGLE_ID`) is used so one device has exactly one kosync partner record.
- `kosync_missing_document` — holds book-document names for which the remote server reported it knows nothing about a given document. These rows are a retry backlog: once a document becomes available locally or after an explicit purge, the corresponding entry is cleared.

These tables live in the main Liseur Room database and are accessed via the repositories in `data/kosync/`. The design is documented in ADR-0014, which explains why kosync is a separate partner (not a fifth server kind), why only the derived auth key is stored, and the rules around coverage, document naming, and account scoping.

## Project Structure
The relevant pieces sit across three packages:

- `com.chmouel.liseur.data.db` — Room entities, DAOs, and the shared table models referenced by many sync paths (`RemoteServer`, `RemoteStats`).
- `com.chmouel.liseur.data.kosync` — pairing, credential sealing, and the per-run reconciliation loop (`KosyncAccountRepository`, `KosyncPositionSync`).
- `docs/adr/0014-kosync.md` — the architectural decision that justifies the shape of both tables.

```mermaid
graph TB
    subgraph "Database (Room)"
        KP["Table: kosync_peer"]
        KMD["Table: kosync_missing_document"]
        RS["Entity: RemoteServer"]
        RSD["Entity: RemoteStatsDay / RemoteStatsWindow"]
    end

    subgraph "Repositories"
        KAR["KosyncAccountRepository"]
        KPS["KosyncPositionSync"]
    end

    KAR --> KP
    KAR --> KMD
    KPS --> KP
    KPS --> KMD
    KPS --> RS
    KPS --> RSD
```

**Diagram sources**
- [KosyncPeer.kt:1-91](file://app/src/main/kotlin/com/chmouel/liseur/data/db/KosyncPeer.kt#L1-L91)
- [KosyncMissingDocument.kt:1-24](file://app/src/main/kotlin/com/chmouel/liseur/data/db/KosyncMissingDocument.kt#L1-L24)
- [RemoteServer.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/db/RemoteServer.kt#L1-L200)
- [RemoteStats.kt:1-123](file://app/src/main/kotlin/com/chmouel/liseur/data/db/RemoteStats.kt#L1-L123)

**Section sources**
- [KosyncPeer.kt:1-91](file://app/src/main/kotlin/com/chmouel/liseur/data/db/KosyncPeer.kt#L1-L91)
- [KosyncMissingDocument.kt:1-24](file://app/src/main/kotlin/com/chmouel/liseur/data/db/KosyncMissingDocument.kt#L1-L24)

## Core Components
Two persistence models drive the subsystem:

| Model | Table | Key(s) | Purpose |
|---|---|---|---|
| `KosyncPeer` | `kosync_peer` | `id = SINGLE_ID = 1` (single row) | Connection metadata for the ko-sync partner: base URL, username, sealed auth key, addition time, last successful position-sync time |
| `KosyncMissingDocument` | `kosync_missing_document` | `(account_key, document)` composite primary key | One row per book-document whose remote server had no record; acts as a retransmit/refresh marker until cleared |

Both are persisted by DAOs declared in the same files. `KosyncPeerDao` also exposes a cascade purge for missing documents keyed by account, enabling cleanup when the account changes. `KosyncMissingDocumentDao` exposes atomic check/mark/clear operations over the composite key.

Notable constraints and invariants:

- Exactly one `kosync_peer` row is meaningful at any time because `id` is hard-coded to `SINGLE_ID`. Insert/update is therefore an upsert rather than an append.
- `accountKey` on `KosyncPeer` is computed as `kosync|{baseUrl}|{username}`. This is the per-account partition key propagated into downstream tables (`sync_peer_state`, `remote_stats_day`, `remote_stats_window`) to keep every user's agreements isolated.
- The password is never stored. It is hashed to the protocol's MD5 hex key at pair-time; that key is then sealed with `CredentialCipher`. The `credentials` property decrypts it on demand and returns `null` if the Keystore cannot open it (e.g., a restored database landing on a different phone).
- `position_synced_at` is deliberately updated with a targeted `UPDATE ... SET` inside the run, not by rewriting the whole row. That preserves whatever credentials were current at the start of the run instead of clobbering them.

**Section sources**
- [KosyncPeer.kt:1-91](file://app/src/main/kotlin/com/chmouel/liseur/data/db/KosyncPeer.kt#L1-L91)
- [KosyncMissingDocument.kt:1-24](file://app/src/main/kotlin/com/chmouel/liseur/data/db/KosyncMissingDocument.kt#L1-L24)

## Architecture Overview
Ko-Sync is modeled as a second, independent sync partner sitting alongside whatever catalog server is connected. It is NOT a fifth kind of server and must never share a single source of truth with the catalog's own position store. The design choices from ADR-0014 are reflected directly in the tables:

- Separate table (`kosync_peer`) instead of extra columns on `RemoteServer`, because the two connections have separate lives — disconnecting one must not take the other with it.
- Only the derived auth key survives on disk; the password is hashed first and never touches storage.
- The account key is `kosync|{url}|{username}`, and all per-account state — including the missing-document list and reading-state baselines — partitions on it. Signing in as a different user strands the old agreements rather than adopting them.
- A document name is validated against KOReader's partial-MD5 shape (`^[0-9a-f]{32}$`) before being addressed; this is the unique identity of a book on this path.

```mermaid
graph LR
    PK["Paired kosync server<br/>base_url + username + key_cipher"]
    AK["accountKey = 'kosync|{base_url}|{username}'"]
    M["missing_documents:<br/>per account_key + document"]
    S["sync_peer_state<br/>(bookUrl, peer_id)"]
    R["RemoteServer / RemoteStats<br/>catalog server side"]

    PK --> AK
    AK --> M
    AK --> S
    S --> R
```

**Diagram sources**
- [KosyncPeer.kt:29-74](file://app/src/main/kotlin/com/chmouel/liseur/data/db/KosyncPeer.kt#L29-L74)
- [KosyncMissingDocument.kt:6-22](file://app/src/main/kotlin/com/chmouel/liseur/data/db/KosyncMissingDocument.kt#L6-L22)
- [0014-kosync.md:1-165](file://docs/adr/0014-kosync.md#L1-L165)

## Detailed Component Analysis

### `KosyncPeer` — partner identity and session metadata
`KosyncPeer` is a Room `@Entity(tableName = "kosync_peer")` with a fixed single-row primary key. Its fields map directly onto the wire and security requirements of the protocol:

| Column | Type | Meaning |
|---|---|---|
| `id` | Long (primary key) | Always `SINGLE_ID = 1`; enforces one row per device |
| `base_url` | String | The protocol's mount root, e.g. `https://host/api/koreader` |
| `username` | String | The login associated with the partner |
| `key_cipher` | String | The Keystore-sealed hex-MD5 auth key; never the raw password |
| `added_at` | Long | Epoch-ms timestamp set at pair time; bumped on each reconnect to detect stale sessions |
| `position_synced_at` | Long? | Set by a successful run; updated in place so credentials are not overwritten |

The companion object offers `seal(key)` to wrap a freshly derived key before storage. The `credentials` getter lazily decrypts `key_cipher` and builds a `KosyncCredentials` value, returning `null` when the sealed bytes cannot be opened. This nullability is important — a restored backup may carry ciphertext bound to a hardware-backed Keystore key that a fresh phone does not possess.

The DAO provides read via `observe()`/`get()`, `upsert`, an in-place `setPositionSyncedAt`, the cascade `forgetMissingDocuments(accountKey)`, and `delete`. Note the separation of concerns: `forgetMissingDocuments` is exposed at the peer level so an account switch can purge orphaned entries for the outgoing account.

```mermaid
classDiagram
    class KosyncPeer {
        +Long id
        +String baseUrl
        +String username
        +String keyCipher
        +Long addedAt
        +Long? positionSyncedAt
        +credentials : KosyncCredentials?
        +accountKey : String
        +seal(key) String
    }
    class KosyncPeerDao {
        +observe(id) Flow~KosyncPeer?~
        +get(id) KosyncPeer?
        +upsert(peer) void
        +setPositionSyncedAt(at, id) void
        +forgetMissingDocuments(accountKey) void
        +delete(id) void
    }
    KosyncPeerDao --> KosyncPeer : "persists"
```

**Diagram sources**
- [KosyncPeer.kt:29-91](file://app/src/main/kotlin/com/chmouel/liseur/data/db/KosyncPeer.kt#L29-L91)

**Section sources**
- [KosyncPeer.kt:1-91](file://app/src/main/kotlin/com/chmouel/liseur/data/db/KosyncPeer.kt#L1-L91)
- [0014-kosync.md:1-165](file://docs/adr/0014-kosync.md#L1-L165)

### `KosyncMissingDocument` — retriable document backlog
`KosyncMissingDocument` is a Room `@Entity` with a composite primary key of `(account_key, document)`. The `document` column carries the KOReader partial MD5 of the file bytes; the `checked_at` column records epoch-ms when the client last confirmed the server knows nothing about it.

Operations:

| Method | Semantics |
|---|---|
| `checkedAt(accountKey, document)` | Returns the last check timestamp, if present |
| `mark(accountKey, document, checkedAt)` | Upserts a row via `INSERT OR REPLACE`, recording when the miss was observed |
| `clear(accountKey, document)` | Deletes the specific entry |

The `account_key` value supplied here is always `peerId` resolved from the active `KosyncPeer` row via its computed `accountKey`. Because the primary key includes the account, entries from different users never collide — signing in as another user strands the previous user's missing documents rather than merging into the new owner.

```mermaid
erDiagram
    kosync_peer {
        long id PK
        string base_url
        string username
        string key_cipher
        long added_at
        long position_synced_at
    }
    kosync_missing_document {
        string account_key PK
        string document PK
        long checked_at
    }
    kosync_peer ||--o{ kosync_missing_document : "partitioned by account_key"
```

**Diagram sources**
- [KosyncPeer.kt:29-74](file://app/src/main/kotlin/com/chmouel/liseur/data/db/KosyncPeer.kt#L29-L74)
- [KosyncMissingDocument.kt:6-22](file://app/src/main/kotlin/com/chmouel/liseur/data/db/KosyncMissingDocument.kt#L6-L22)

**Section sources**
- [KosyncMissingDocument.kt:1-24](file://app/src/main/kotlin/com/chmouel/liseur/data/db/KosyncMissingDocument.kt#L1-L24)

### Relationship to `RemoteServer` and `RemoteStats`
`RemoteServer` represents the *catalog* server side of the setup. It stores the connection kind, base URL, catalog URL, username/password/API-key ciphers, capabilities, plus liseur-sync cursors and tokens. Crucially, a kosync pairing is NOT stored there: ADR-0014 explicitly separates the two connections so that disconnecting the catalog does not tear down the kosync partner, and vice versa.

The bridge between them is the account key. Every per-account workspace table uses an `account_key` column — `kosync_missing_document.account_key`, plus the `remote_stats_day` and `remote_stats_window` rows kept under the same key. `RemoteStats` snapshots aggregate readings counted on other devices; the gap between a synced snapshot's coverage and this device's live sittings is tracked precisely so the widget can overlay live sessions without double-counting. When the account changes, `rekeyDays(from, to)` and `rekeyWindows(from, to)` migrate the stats namespace atomically, mirroring the same isolation guarantee provided for kosync's missing documents.

```mermaid
flowchart TD
    RS["RemoteServer<br/>catalog connection"]
    KS["KosyncPeer<br/>kosync partner"]
    AK["accountKey<br/>'kosync|{url}|{user}'"]
    MDOC["kosync_missing_document<br/>(account_key, document)"]
    DAY["remote_stats_day<br/>(account_key, date)"]
    WIN["remote_stats_window<br/>(account_key, range_id)"]

    RS --> AK
    KS --> AK
    AK --> MDOC
    AK --> DAY
    AK --> WIN
```

**Diagram sources**
- [RemoteServer.kt:20-60](file://app/src/main/kotlin/com/chmouel/liseur/data/db/RemoteServer.kt#L20-L60)
- [RemoteStats.kt:1-123](file://app/src/main/kotlin/com/chmouel/liseur/data/db/RemoteStats.kt#L1-L123)
- [KosyncPeer.kt:52-74](file://app/src/main/kotlin/com/chmouel/liseur/data/db/KosyncPeer.kt#L52-L74)
- [KosyncMissingDocument.kt:6-22](file://app/src/main/kotlin/com/chmouel/liseur/data/db/KosyncMissingDocument.kt#L6-L22)

**Section sources**
- [RemoteServer.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/db/RemoteServer.kt#L1-L200)
- [RemoteStats.kt:1-123](file://app/src/main/kotlin/com/chmouel/liseur/data/db/RemoteStats.kt#L1-L123)

### How `peerId` / `hlc` values flow through the sync layer
The document identifier flowing along the sync path is the KOReader partial MD5 of the book's file bytes, produced by `BookFingerprint.partialMd5`. This becomes the `document` column value and the path parameter sent on `GET /syncs/progress/{document}` and `PUT /syncs/progress`. On the receiving side, KOReader reads it as the positional locator handle. The logical clock value transmitted per push comes from the stored `ReadingProgress.updatedAt` (epoch milliseconds), not from the device clock — this ensures retries carry the same authoritative timestamp and do not regress older positions.

The `peerId` field on `PeerPositionSync` implementations is a fixed constant identifying the partner type; for ko-sync it resolves to `PeerPositionSync.KOSYNC`. Downstream tables key by this `peerId` together with `bookUrl`, so the catalog server's baseline and the kosync partner's baseline can coexist and overwrite neither. The merge itself is delegated to `domain.ReadingStateMerge.reconcileReadingState`, so adding a fourth partner requires no extra conflict rules.

```mermaid
sequenceDiagram
    participant Run as "KosyncPositionSync.run"
    participant FP as "BookFingerprintStore"
    participant Client as "KosyncClient"
    participant Miss as "KosyncMissingDocumentDao"
    participant State as "SyncPeerStateDao"

    Run->>FP: of(book) -> partialMd5
    Run->>Miss: checkedAt(peerId, document)
    alt cached miss within TTL
        Miss-->>Run: timestamp found
        Run-->>Run: skip network lookup
    else not cached or expired
        Run->>Client: getProgress(baseUrl, credentials, document)
        alt remote reports a progression
            Run->>Miss: clear(peerId, document)
            Run->>State: persistPending(...)
        else remote unknown and cache eligible
            Run->>Miss: mark(peerId, document, now())
        end
    end
    Run->>State: settle(...) / applyUnattendedPeerPull(...)
```

**Diagram sources**
- [KosyncPositionSync.kt:120-200](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncPositionSync.kt#L120-L200)
- [KosyncPositionSync.kt:450-520](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncPositionSync.kt#L450-L520)
- [KosyncPositionSync.kt:560-640](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncPositionSync.kt#L560-L640)

**Section sources**
- [KosyncPositionSync.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncPositionSync.kt#L1-L200)
- [KosyncPositionSync.kt:400-759](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncPositionSync.kt#L400-L759)
- [0014-kosync.md:1-165](file://docs/adr/0014-kosync.md#L1-L165)

### Lifecycle expectations for a missing-document row
A row in `kosync_missing_document` is created, refreshed, or removed according to the following rules:

1. **Created** — `previewBook` or `reconcileBook` calls `missingDocumentDao.mark(account.peerId, document, now())` when the remote server answered nothing for the document and the local progress is stale enough to warrant caching the miss.
2. **Refreshed** — `mark` is an `INSERT OR REPLACE`, so each subsequent confirmation updates `checked_at` in place rather than duplicating rows.
3. **TTL-gated** — `hasCachedMiss(account, bookUrl, document)` short-circuits lookups for up to `MISSING_DOCUMENT_TTL_MS` (24 hours). Within the window, repeated automatic runs skip the network call entirely.
4. **Deleted after successful transfer** — when the remote finally acknowledges the document (either a `GET /syncs/progress` answer or a successful `PUT /syncs/progress` push), the code calls `missingDocumentDao.clear(account.peerId, document)`. Both the pull and push branches perform this clearing inside a `forAccount` transaction guarded by `sameAccount`, so a background write belonging to a replaced account is silently dropped.
5. **Purged on account change** — `adopt` invokes `dao.forgetMissingDocuments(fresh.accountKey)`, which deletes all entries for the incoming account, and `disconnect` / `forget` call `forgetMissingDocuments(peer.accountKey)` before dropping the peer row.

```mermaid
stateDiagram-v2
    [*] --> Exists
    Exists --> Marked : "server answered nothing<br/>(mark checked_at)"
    Marked --> Exists : "clear(peerId, document)<br/>transfer completed"
    Marked --> Exists : "purge(accountKey)<br/>account changed"
    Exists --> Expired : "check timestamp out of TTL"
    Expired --> Marked : "next lookup finds miss"
```

**Diagram sources**
- [KosyncMissingDocument.kt:6-22](file://app/src/main/kotlin/com/chmouel/liseur/data/db/KosyncMissingDocument.kt#L6-L22)
- [KosyncPositionSync.kt:150-200](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncPositionSync.kt#L150-L200)
- [KosyncPositionSync.kt:450-520](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncPositionSync.kt#L450-L520)
- [KosyncPositionSync.kt:560-640](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncPositionSync.kt#L560-L640)
- [KosyncAccountRepository.kt:201-240](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncAccountRepository.kt#L201-L240)

**Section sources**
- [KosyncAccountRepository.kt:201-289](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncAccountRepository.kt#L201-L289)
- [KosyncPositionSync.kt:1-759](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncPositionSync.kt#L1-L759)

## Dependency Analysis
The two tables depend on, and are consumed by, the repository and DAO layer:

```mermaid
graph TB
    KAR["KosyncAccountRepository<br/>pairing / adopt / forget"]
    KPS["KosyncPositionSync<br/>reconciliation loop"]
    KPDao["KosyncPeerDao"]
    KMDao["KosyncMissingDocumentDao"]
    RSS["RemoteServer / RemoteStats"]

    KAR --> KPDao
    KAR --> KMDao
    KPS --> KPDao
    KPS --> KMDao
    KPS --> RSS
```

**Diagram sources**
- [KosyncAccountRepository.kt:1-289](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncAccountRepository.kt#L1-L289)
- [KosyncPositionSync.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncPositionSync.kt#L1-L200)
- [KosyncPeer.kt:76-91](file://app/src/main/kotlin/com/chmouel/liseur/data/db/KosyncPeer.kt#L76-L91)
- [KosyncMissingDocument.kt:14-24](file://app/src/main/kotlin/com/chmouel/liseur/data/db/KosyncMissingDocument.kt#L14-L24)

Coupling observations:

- `KosyncPeerDao.forgetAllMissingDocuments(accountKey)` couples the peer lifecycle to the missing-document table. This is intentional — orphaned rows are impossible after an account transition.
- `KosyncPositionSync` holds references to both DAOs, the `BookDao`, `ReadingProgressDao`, and `SyncPeerStateDao`. It reads the active `RemoteServer` only through a `connectedServer` lambda invoked on every run, so an account switch invalidates the pairing mid-flight without rebuilding the sync object.
- No circular dependency exists between `KosyncPeer` and `KosyncMissingDocument`; they are linked purely by the logical `accountKey` value, not by a foreign key constraint.

**Section sources**
- [KosyncPeer.kt:76-91](file://app/src/main/kotlin/com/chmouel/liseur/data/db/KosyncPeer.kt#L76-L91)
- [KosyncMissingDocument.kt:14-24](file://app/src/main/kotlin/com/chmouel/liseur/data/db/KosyncMissingDocument.kt#L14-L24)
- [KosyncPositionSync.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncPositionSync.kt#L1-L200)

## Performance Considerations
- **Single-row semantics.** Because `KosyncPeer` uses a fixed primary key, `upsert` is effectively an in-place update. There is no growth concern on the peer row.
- **In-place progress stamp.** `setPositionSyncedAt` issues a narrow `UPDATE ... SET position_synced_at = ?` rather than re-upserting the whole entity. This avoids overwriting the sealed credential copy held elsewhere, and keeps writes cheap.
- **Miss cache short-circuit.** `hasCachedMiss` gates lookups for up to 24 hours. Automatic runs avoid a full connect-per-book sequence for books known to be absent.
- **Early stop on unreachable servers.** `run` sets `unreachable` from the first failure carrying `unreachable = true` and breaks the candidate loop, preventing N additional connect timeouts per missing document.
- **Bounded candidate set.** Only downloaded books (`openableUrl != null`, optional `remote_uuid` and `ServerKind.isRemoteUrl(url)` when a catalog is present) participate. Kosync has no list endpoint, so every candidate costs one GET — the filter prevents unbounded scans of sideloaded shelves.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide

| Symptom | Likely cause | Where to look |
|---|---|---|
| A missing-document row never disappears | The remote never acknowledged the document; the 24-hour TTL keeps replaying the lookup | Check `checked_at` versus `now()` in `hasCachedMiss`; inspect `previewBook` and `reconcileBook` paths |
| Row persists after switching accounts | Account keys differ, so the old rows are stranded by design — they are only purged by `forgetMissingDocuments` on `adopt`/`disconnect` | `KosyncAccountRepository.adopt` and `forget` |
| Paired row exists but credentials cannot be decrypted | The sealed `key_cipher` is tied to a Keystore key on the original device; restoring the database on a new phone leaves ciphertext unreadable | `KosyncPeer.credentials` returns `null` in this case |
| Positions appear out of sync after a crash mid-run | `setPositionSyncedAt` is only written on a fully successful run; partial runs leave `position_synced_at` pointing at the last good moment | `run(...)` reporting block |
| Remote stats show stale timezone or duplicates | `RemoteStats.save` prunes days/windows outside the active zone before upserting | `RemoteStatsDao.save`, `pruneDays`, `pruneWindows` |

Practical diagnostics:

- Confirm the account key derivation is consistent: `kosync|{baseUrl}|{username}` must match exactly what the run computes via `Account.accountKey`. Any whitespace difference will produce a separate partition and hide entries.
- Validate the document name shape against the regex mandated in ADR-0014 (`^[0-9a-f]{32}$`). A malformed hash will be refused before reaching the wire.
- Remember that `position_synced_at` is advanced only at the end of a clean run; a failed run should NOT be taken as evidence that no work happened — use the unresolved count reported through `reporting.report` instead.

**Section sources**
- [KosyncPeer.kt:52-74](file://app/src/main/kotlin/com/chmouel/liseur/data/db/KosyncPeer.kt#L52-L74)
- [KosyncAccountRepository.kt:201-289](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncAccountRepository.kt#L201-L289)
- [KosyncPositionSync.kt:150-200](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncPositionSync.kt#L150-L200)
- [KosyncPositionSync.kt:400-520](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncPositionSync.kt#L400-L520)
- [RemoteStats.kt:70-123](file://app/src/main/kotlin/com/chmouel/liseur/data/db/RemoteStats.kt#L70-L123)
- [0014-kosync.md:1-165](file://docs/adr/0014-kosync.md#L1-L165)

## Conclusion
The ko-sync peers subsystem relies on two lightweight, purpose-built tables that mirror the protocol's own constraints. `kosync_peer` is a single-row ledger of the authenticated partner and its last successful position-sync instant; `kosync_missing_document` is a per-account, per-document retry marker backed by a composite primary key and a 24-hour TTL. They are linked only through the `accountKey` value, never by a schema-level foreign key, and are partitioned consistently alongside `RemoteStats` and the per-peer state tables.

ADR-0014 remains the authority for the contract: kosync is a second sync partner, not a server kind; only the derived auth key survives on disk; document names are partial MD5s validated before address; and every per-account boundary is drawn from `kosync|{url}|{username}`. Understanding those rules explains nearly every behavior of the two tables — the single-row scheme, the sealed key, the partitioned purge, the TTL-based miss cache, and the deletion-on-transfer invariant.

[No sources needed since this section summarizes without analyzing specific files]