# Cross-Device Cloud Integrations

<cite>
**Referenced Files in This Document**   
- [RemoteAccountRepository.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteAccountRepository.kt)
- [DRIVE_SYNC.md](file://docs/DRIVE_SYNC.md)
- [0078-google-drive-sync.md](file://docs/adr/0078-google-drive-sync.md)
- [SERVER_CAPABILITIES.md](file://docs/SERVER_CAPABILITIES.md)
- [HardcoverClient.kt](file://app/src/play/kotlin/com/chmouel/liseur/hardcover/HardcoverClient.kt)
- [BookOrbitAnnotationSync.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitAnnotationSync.kt)
- [0038-bookorbit-as-a-remote-provider.md](file://docs/adr/0038-bookorbit-as-a-remote-provider.md)
- [0014-kosync.md](file://docs/adr/0014-kosync.md)
- [0075-hardcover-reading-tracker.md](file://docs/adr/0075-hardcover-reading-tracker.md)
- [0077-hardcover-rating-review-sync.md](file://docs/adr/0077-hardcover-rating-review-sync.md)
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

This page is the entry point for cross-device cloud integrations in Liseur. It explains how a library’s remote identity is chosen, what each provider can do, and where its data lives under `data/<source>/` or the Play-only Drive package.

A single connected server is held by `RemoteAccountRepository`. Its `server` flow exposes it as a `RemoteServer`, while the repository keeps per-account tables such as annotation cursors, evaluations, metadata overrides, vocabulary state, upload refusals, session statistics, starter catalog progress, and settings baselines separate from local user settings. Switching or disconnecting forgets these account-scoped records rather than carrying an unrelated token’s history into the next connection.

The supported providers fall into three groups:

| Provider | Connection kind | Primary role | Main persistence area |
|---|---|---|---|
| calibre-web | Custom OPDS + Kobo sync | Catalog, download, percentage position, Kobo delete token | OPDS feed path, `/opds`, Kobo cookie/token state |
| Komga | Dedicated client | Catalog, EPUB download, full Readium position, series metadata | OPDS-style entries, Komga book and series identifiers |
| BookOrbit | Dedicated client | Catalog, exact CFI position, status, annotation import, file binding, upload/delete | Account-scoped scope, CFI maps, annotation agreements, bindings |
| liseur-sync | Dedicated client | Full library sync, catalog, position, series, settings, translation, evaluation, metadata override | Per-peer tables keyed by `peerId` in `liseur.db` |
| kosync | Companion part of Custom | Position pairing with KOReader without an OPDS address | Pairing table plus per-file progress pointers |
| OPDS | Any standard 1.x source | Browse and download when no dedicated client exists | Catalog root and visited navigation state |
| Google Drive | Play-only app-data mirror | Library snapshots, deltas, covers, and EPUBs across devices | `drive.appdata` manifest/deltas/snapshots + `drive.file` EPUB folder |
| Hardcover | Play-only catalogue + reader profile | ISBN-backed edition lookup, push reading tracker, rating/review sync, details override | `hardcover.db` + existing `hcb_user_book_*` rows |

**Section sources**
- [RemoteAccountRepository.kt:1-90](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteAccountRepository.kt#L1-L90)
- [REMOTE_ACCOUNT_REPOSITORY_SECTION:1000-1324](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteAccountRepository.kt#L1000-L1324)

## Project Structure

Each provider has its own package and capability surface, but they share the same account selection pattern:

```mermaid
flowchart LR
    UI["Library and server settings"] --> Repository["RemoteAccountRepository"]
    Repository --> ServerKind["ServerKind discriminator"]
    ServerKind --> Calibre["calibre-web<br/>OPDS + Kobo"]
    ServerKind --> Komga["Komga"]
    ServerKind --> BookOrbit["BookOrbit"]
    ServerKind --> LiseurSync["liseur-sync"]
    ServerKind --> Kosync["kosync<br/>(Custom pairing)"]
    ServerKind --> OPDS["Custom (OPDS)"]
    ServerKind --> Drive["Google Drive<br/>(Play only)"]
    ServerKind --> Hardcover["Hardcover<br/>(Play only)"]
    Repository --> LocalState["liseur.db per-peer state"]
    Repository --> ProviderDB["Provider-specific database"]
```

**Diagram sources**
- [RemoteAccountRepository.kt:90-160](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteAccountRepository.kt#L90-L160)
- [SERVER_CAPABILITIES.md:1-40](file://docs/SERVER_CAPABILITIES.md#L1-L40)

### Where provider data lives

| Area | What it stores | Ownership on disconnect |
|---|---|---|
| `data/<catalog>` | Catalog browse cache, downloaded OPDS/Komga/BookOrbit/Liseur-sync entries, file-bound URLs | Remains usable if another catalog shares an entry; URL identities are scoped per server |
| `data/local` | Downloaded EPUB files and their fingerprints | Not removed unless explicitly deleted |
| `data/annotation` | Notes, highlights, bookmarks, and provider CFI mappings | Annotations stay; provider-specific agreement/cursor state moves with the account |
| `data/sync` | Outbox state, cursors, acknowledgements, conflict resolution, furthest positions | Per-peer rows for the disconnected account are cleared so the next peer starts fresh |
| `data/settings` | Reader choices | Never cleared when a server disconnects; only server-negotiated setting baselines follow the account |
| `data/remote/<provider>` | Network configuration, tokens, setup answers, capability flags, per-book bindings | Account keys are invalidated; one server’s refusal or missing-permission verdict is not reused by another |
| `hardcover.db` | Hardcover user, editions, matched books, default editions, and review/read tracking | Only matters when the Hardcover token is active |
| `drive_sync.db` | HLC, batches, apply receipts, conflict rows, outbox state, cover and EPUB inventory | Owned by the current `permissionId`; switching accounts changes partition usage |

**Section sources**
- [RemoteAccountRepository.kt:90-160](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteAccountRepository.kt#L90-L160)
- [0078-google-drive-sync.md:20-60](file://docs/adr/0078-google-drive-sync.md#L20-L60)

## Core Components

### RemoteAccountRepository

`RemoteAccountRepository` is the parent decision point: it holds the one main server, observes it as a flow, and owns all per-account state that must move with or disappear from a specific connection. Its responsibilities include:

- Observing the current `RemoteServer` and browse servers.
- Holding snapshots used by non-suspending callers.
- Selecting a `ServerSetup` from a `Map<ServerKind, ServerSetup>` for connection negotiation.
- Separating account-keyed state (`evaluationDao`, `metadataOverrideDao`, `vocabularySyncDao`, `sessionDao`, `remoteStatsDao`, `settingsSyncState`, etc.) from the reader's general preferences.
- Clearing per-account annotations, evaluations, metadata, vocabulary, sessions, transmissions, statistics, refusals, settings baselines, and translations when the previous account ends.
- Invoking `beforeMainServerChange()` and the mutual-exclusion coordinator before publishing the new main connection.

The critical contract for the rest of this document is that **the repository chooses the provider, but the provider negotiates capabilities**. For example, calibre-opds provides download checks and Kobo token provisioning, Komga probes roles, BookOrbit maps permissions after login, liseur-sync introspects scopes, and the Custom/OPDS path requires a parseable Atom root.

**Section sources**
- [RemoteAccountRepository.kt:1-160](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteAccountRepository.kt#L1-L160)
- [RemoteAccountRepository.kt:1280-1324](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteAccountRepository.kt#L1280-L1324)

### Capability negotiation matrix

| Provider | Negotiation signal | Limitation visible to the library |
|---|---|---|
| calibre-web | OPDS root, downloadable acquisition link, Kobo web session | Upload is not implemented; only deletion is supported through a fragile web form |
| Komga | `X-API-Key` + `GET /api/v2/users/me` roles | No remote upload API; delete is intentionally hidden |
| BookOrbit | Login response or `/api/v1/auth/me` permissions | Collections and statistics endpoints are not wired yet |
| liseur-sync | `/v1/token` scopes | `library-upload`/admin controls upload and delete visibility |
| Custom/OPDS + kosync | Root parses as Atom; optional kosync pairing | Search uses OpenSearch differently across servers; Liseur searches locally |
| Google Drive | Play flavor, Drive tokens, manifest and snapshot handshake | Vocabulary history pauses when a device omits it from replay |
| Hardcover | Bearer GraphQL endpoint | One top-level field per call; expired sessions return 401/403 instead of normal GraphQL errors |

**Section sources**
- [SERVER_CAPABILITIES.md:40-200](file://docs/SERVER_CAPABILITIES.md#L40-L200)

## Architecture Overview

High-level flow:

```mermaid
sequenceDiagram
    participant User as "User"
    participant Settings as "Server settings"
    participant Repo as "RemoteAccountRepository"
    participant Setup as "ServerSetup"
    participant Provider as "Provider service"
    participant Storage as "Per-account storage"

    User->>Settings: Choose provider and credentials
    Settings->>Repo: Connect()
    Repo->>Repo: beforeMainServerChange()
    Repo->>Setup: probe() and credentials()
    Setup->>Provider: Auth + capability check
    Provider-->>Setup: Scopes, roles, or error
    Setup-->>Repo: Server description
    Repo->>Storage: Publish main row
    Repo->>Storage: Apply per-account tables
    Repo-->>User: server flow updates
```

**Diagram sources**
- [RemoteAccountRepository.kt:90-160](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteAccountRepository.kt#L90-L160)
- [SERVER_CAPABILITIES.md:1-40](file://docs/SERVER_CAPABILITIES.md#L1-L40)

### Local network requirement

Kosync and other custom connections may contact services that Android classifies as potentially personal or device-local. The permission system guards network paths intended for those hosts, and a request without permission surfaces a failure rather than silently connecting. A failed permission should be treated as a connection problem, not just a transient HTTP error.

[No sources needed since this section summarizes existing architectural behavior]

### Catalog fallback behavior

Catalog discovery depends on what was configured. A Custom/OPDS account falls back to visiting the configured root and walking navigation feeds breadth-first until it hits the bounded depth and budget limits. When the walk stops early, incomplete discovery is reported but existing cached books are not automatically pruned. Providers such as Komga and calibre-web rely on their own catalog APIs rather than generic OPDS browsing. If the primary account fails, the library should distinguish between “no catalog”, “authenticated”, and “unauthorized” because each has a different recovery step.

**Section sources**
- [SERVER_CAPABILITIES.md:201-280](file://docs/SERVER_CAPABILITIES.md#L201-L280)

## Detailed Component Analysis

### Google Drive wire formats (Play only)

Drive sync is not stored like other remote accounts. It uses two Drive scopes:

- `appDataFolder` — manifest, delta batches, partial snapshots, covers, and device inventory.
- `drive.file` — published EPUBs under a canonical `Liseur/` folder.

#### Identifiers

| Identifier | Purpose |
|---|---|
| `permissionId` | Drive user string from `about.get`; partitions all `drive_sync.db` tables |
| `peerId` | `drive:<permissionId>`, applied to every per-peer `liseur.db` table |
| `deviceId` | Install-scoped UUID generated once and excluded from backup transfers |
| `hlc` | Hybrid logical clock `(wallMs, counter, deviceId)` compared lexicographically |
| `batchId` | Deterministic name-derived UUID for idempotent retries under `appDataFolder` |
| `workKey` | Normalized work identity using ISBN, DC identifier, edition SHA, or stub |
| `conflictId` | Combined content fingerprint pair plus domain key |
| `fp` | Version fingerprint including `op`, canonical body, and HLC |
| `contentFp` | Content-only fingerprint, never sent over the wire |

`workKey` selection follows a strict precedence: normalized ISBN-13 first, then any usable `dc:` identifier not in the useless list, then the local edition SHA. When a collision would place two unrelated EPUBs under the same ISBN or `dc:` key, the newer candidate falls back to `sha:<editionSha>`. On a Server → Drive switch, previously forgotten downloads are captured as deterministic `stub:<...>` entries before server alias rows are removed.

#### HLC reconciliation

The hybrid clock increments wall time when local time advances and resets a four-hex-digit counter to zero on overflow instead of widening the field. This guarantees a total order even when counters wrap. On receipt, both `wallMs` and counter are raised at least to the maximum seen value.

```mermaid
flowchart TD
    SendStart["Send event"] --> NowCheck{"nowMs > hlc.wallMs ?"}
    NowCheck -->|Yes| ResetCounter["wallMs = nowMs<br/>counter = 0"]
    NowCheck -->|No| IncrementCounter["counter += 1"]
    ResetCounter --> CheckOverflow{"counter == 0x10000 ?"}
    IncrementCounter --> CheckOverflow
    CheckOverflow -->|Yes| LogicalTick["wallMs += 1<br/>counter = 0"]
    CheckOverflow -->|No| EmitHLC["Emit formatted HLC"]
    LogicalTick --> EmitHLC
    EmitHLC --> Compare["Compare strings lexically with device-id tie-break"]
    Compare --> Receive{"Remote HLC newer?"}
    Receive -->|Yes| UpdateLocal["localWall = max(localWall, remoteWall)<br/>advance counter"]
    Receive -->|No| KeepLocal["Keep current local baseline"]
```

**Diagram sources**
- [DRIVE_SYNC.md:1-120](file://docs/DRIVE_SYNC.md#L1-L120)
- [0078-google-drive-sync.md:60-120](file://docs/adr/0078-google-drive-sync.md#L60-L120)

#### Fileless stubs and vocabulary exclusion

The client deliberately does not publish vocabulary records through Drive. Earlier builds’ vocabulary sequences remain paused for replay, and their sequence numbers persist even when no records remain. Devices that previously sent vocabulary keep the last snapshot and subsequent deltas while deferring new snapshots that would omit earlier history.

When a local EPUB is removed during a transition to Drive, the system captures up to four levels of work identity before deleting server aliases. If nothing concrete remains, it derives a portable `stub:` key from the original book URL. Later, when the same work is downloaded, the stub can be upgraded into a real edition match.

**Section sources**
- [DRIVE_SYNC.md:1-200](file://docs/DRIVE_SYNC.md#L1-L200)
- [0078-google-drive-sync.md:120-260](file://docs/adr/0078-google-drive-sync.md#L120-L260)

#### Crash recovery

Recovery is defined by a two-database commit order: the `liseur.db` row plus any immediate acknowledgement commits first, then the `drive_sync.db` transaction containing causal state and cursor information commits second. If the process dies between them, a restart replays application effects against `liseur.db` before fixing revision adapters and applying receipts.

For `evaluation_sync` and `metadata_override_sync`, Drive uses a revision-to-fingerprint adapter because neither Room table carries an explicit version column. Recovery compares `sync.acked_revision` with the persisted record state and either recomputes a missing `published_fp` from the already-committed row or seeds ancestry from `sent_json.vfp` when a local edit occurred after the crash.

```mermaid
stateDiagram-v2
    [*] --> Idle
    Idle --> Diffing : "Start sync"
    Diffing --> Applying : "Remote records available"
    Applying --> Committing : "liseur.db row accepted"
    Committing --> SyncDbCommit : "Write drive_sync.db state"
    SyncDbCommit --> Idle
    Committing --> Recovering : "Crash before drive_sync.db"
    Recovering --> RepairFp : "Compare revision and sent_json"
    RepairFp --> RebuildVersion : "Seed fp and ancestors"
    RebuildVersion --> Idle
```

**Diagram sources**
- [0078-google-drive-sync.md:260-420](file://docs/adr/0078-google-drive-sync.md#L260-L420)
- [DRIVE_SYNC.md:1-200](file://docs/DRIVE_SYNC.md#L1-L200)

#### Drive acceptance test matrix

The specification fixes acceptance criteria for multi-device HLC ordering, HLC overflow, malformed HLC parsing, duplicate batch retry, snapshot part integrity, resolved conflicts surviving compaction, fileless stub upgrade, vocabulary omission, and crash recovery between the two databases. Tests validate canonical JSON serialization, fixed-width numeric formatting, sorted arrays, null-versus-missing fields, and golden SHA-256 fingerprints.

### Hardcover read tracker and rating round-trip (Play only)

Hardcover uses a single GraphQL endpoint with bearer authentication. Calls are spaced to respect a burst-and-refill rate limit, and each top-level GraphQL field counts separately against the quota. Expired sessions return 401 or 403 instead of structured GraphQL failures.

#### Push-only reading tracker

The reading tracker writes pages, started date, finished date, and edition choice through dedicated read mutations. These changes affect the Hardcover shelf without requiring bidirectional position anchoring. A read update is targeted by `user_book_read.id` and applies only the fields present in the step object.

#### Bidirectional rating and review sync

Ratings and reviews have two directions:

1. **Push:** The reader sends an explicit rating, an explicit removal, a review text, or a review removal.
2. **Pull:** The library opens a known Hardcover entry and reads its latest `rating`, `review_markdown`, and `review_raw` values.

A mutation returning an HTTP error or a GraphQL error array is treated as a sync failure. Invalid tokens map to `Unauthorised`, forbidden tokens map to `Forbidden`, and 429 responses remain throttle failures for later retry.

```mermaid
sequenceDiagram
    participant Reader as "Reader app"
    participant Client as "HardcoverClient"
    participant API as "Hardcover GraphQL"
    participant Cache as "Local matching + edition resolver"

    Reader->>Cache: Resolve book by ISBN
    Cache-->>Reader: HardcoverRef
    Reader->>API: shelfState(userId, bookId)
    API-->>Reader: Current rating, review, read
    Reader->>Client: updateEntry or updateRead
    Client->>API: Spaced mutation
    API-->>Client: Accepted payload
    Client-->>Reader: Result
    Reader->>API: Pull refreshed shelfState
    API-->>Reader: Final authoritative values
```

**Diagram sources**
- [HardcoverClient.kt:1-260](file://app/src/play/kotlin/com/chmouel/liseur/hardcover/HardcoverClient.kt#L1-L260)
- [0077-hardcover-rating-review-sync.md](file://docs/adr/0077-hardcover-rating-review-sync.md)

#### Metadata override

Hardcover also publishes selected catalogue details—such as title, author, description, cover, series name, and series index—for a chosen local book when the client has matched an edition. This is separate from rating and review synchronization and is intended for readers who want locally chosen editions to improve metadata presentation rather than alter the underlying work mapping.

**Section sources**
- [HardcoverClient.kt:1-260](file://app/src/play/kotlin/com/chmouel/liseur/hardcover/HardcoverClient.kt#L1-L260)

### BookOrbit annotation import and incoming anchors

BookOrbit annotations are serialized through `BookOrbitAnnotationSync`. All operations for one bound EPUB are serialized by the database mutex, so opening an import and editing the same annotation cannot race. New marks use a negative `remote_id` placeholder until the server responds, and interrupted operations survive inside `book_orbit_annotation_agreement`.

Import creates a pending create operation with normalized note text, highlight color, chapter title, and CFI. On flush, the code verifies the pending agreement still belongs to the same file context and resolves whether the server already knows about the mark by comparing remote IDs. Because BookOrbit deduplicates incoming annotations by CFI within a file, a local mark that arrives again remotely is settled as a no-op after the successful send.

Editing a note preserves what the editor actually changed. If another application edited the note in the meantime, the saved copy becomes a new annotation so the editor's intent does not silently overwrite the intervening change. If the remote cleared the note while the editor was open, the local draft must not restore it.

Incoming anchors arrive with a remote ID and CFI. The sync layer matches them against the local annotation store by anchor type, CFI, and file binding. Anchors cannot be committed blindly, because the same EPUB may hold different pagination states across devices; the agreement rows track pending local origins so pushes and pulls settle on a consistent side.

```mermaid
flowchart TD
    Create["Editor creates or edits annotation"] --> Persist["Persist annotation and pending agreement"]
    Persist --> Flush{"Network available?"}
    Flush -->|No| Queue["Stay queued under pending operation"]
    Flush -->|Yes| Verify["Verify context and fileId"]
    Verify --> PendingOp{"Pending create?"}
    PendingOp -->|Already sent| Settle["Match remote set and settle"]
    PendingOp -->|First attempt| Send["POST create payload"]
    Send --> ServerOk{"Server created or duplicated?"}
    ServerOk -->|Created| RemoteId["Replace negative id with remote id"]
    ServerOk -->|Duplicate| MarkNoop["Mark no-op because CFI matched"]
    RemoteId --> FlushDone(["Flush complete"])
    MarkNoop --> FlushDone
    Queue --> NextSync(["Next sync retry"])
```

**Diagram sources**
- [BookOrbitAnnotationSync.kt:1-260](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitAnnotationSync.kt#L1-L260)

**Section sources**
- [BookOrbitAnnotationSync.kt:1-260](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitAnnotationSync.kt#L1-L260)
- [0038-bookorbit-as-a-remote-provider.md](file://docs/adr/0038-bookorbit-as-a-remote-provider.md)

### Kosync peer state and missing documents

Kosync pairing is owned by the `KosyncPairing` abstraction behind `RemoteAccountRepository`. Filling only the OPDS address, only the kosync address, or both are all legal. A blank kosync address removes a previous pairing rather than treating it as anonymous. The pairing keeps its own derived key instead of storing the password, so logging into the OPDS catalog does not expose the companion credentials.

Missing documents occur when kosync reports a book that is not present in the local database or catalog. The safest handling is to treat the report as a request to discover the book, not to invent an entry. If the host cannot resolve it, the sync should skip the missing row and continue the stream. A missing document is not the same as a missing page: it indicates an unsynchronized catalog boundary or a locally removed EPUB whose kosync pointer remains stale.

**Section sources**
- [SERVER_CAPABILITIES.md:201-280](file://docs/SERVER_CAPABILITIES.md#L201-L280)
- [0014-kosync.md](file://docs/adr/0014-kosync.md)

## Dependency Analysis

```mermaid
graph TB
    Repository["RemoteAccountRepository"] --> CalibreSetup["CalibreSetupClient"]
    Repository --> KomgaSetup["KomgaSetupClient"]
    Repository --> LiseurSetup["LiseurSyncServerSetup"]
    Repository --> OpdsSetup["OpdsSetupClient"]
    Repository --> KosyncPairing["KosyncPairing"]
    Repository --> AnnotationCursor["Annotation sync cursor"]
    Repository --> EvaluationRows["Evaluation sync rows"]
    Repository --> OverrideRows["Metadata override rows"]
    Repository --> VocabularyState["Vocabulary sync state"]
    Repository --> SessionState["Session statistics and refusals"]
    Repository --> SettingsBaseline["Negotiated settings baseline"]
```

**Diagram sources**
- [RemoteAccountRepository.kt:90-160](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteAccountRepository.kt#L90-L160)
- [RemoteAccountRepository.kt:1280-1324](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteAccountRepository.kt#L1280-L1324)

The repository directly owns or delegates several dependency layers:

- **Capability detection.** Each `ServerSetup` decides whether a connection succeeded before account rows become live.
- **Peer-scoped tables.** Annotated sync revisions, evaluation metadata, vocabulary words and reviews, furthest positions, and peak delivery all live under the current account key.
- **Transient refusal state.** Upload refusals and session refusals are per-server opinions; they must not survive into a different server.
- **Translation peer state.** Translation watermark and pull cursor belong to one partner and are dropped when that partner leaves.
- **Starter catalog progress.** Discovery progress belongs to the originating catalog, so reconnecting a different server starts exploration again.

## Performance Considerations

- Drive HLC comparison is lexical string comparison, which is inexpensive but depends on stable width. Counter overflow must advance `wallMs` and reset `counter` rather than widening the field.
- Canonical JSON fingerprinting is a deliberate cost: sorting keys, stripping whitespace, and formatting numbers deterministically avoids subtle locale and representation drift.
- Hardcover calls space requests because each top-level GraphQL field consumes the rate-limit burst individually. Batching must not disable spacing or refill semantics.
- BookOrbit annotation operations serialize through one database mutex to prevent concurrent imports and reader edits from colliding on the same file CFI.
- Custom/OPDS catalog walks are bounded by visited entries, navigation depth, and request count. Incomplete results are marked incomplete instead of corrupting the cache.
- RemoteAccountRepository transactions are wrapped so catalog refreshes and account switches observe a consistent owner.

[No sources needed since this section summarizes implementation characteristics described above]

## Troubleshooting Guide

### Auth expiry

| Symptom | Likely cause | Recommended action |
|---|---|---|
| Drive manifest load fails repeatedly | `drive.appdata` token expired or revoked | Reauthenticate, then rescan the app-data inventory before reconciling deltas |
| Hardcover `me` returns 401 or 403 | Session expired or token lacks required scope | Refresh the Hardcover token; do not retry indefinitely after clear invalidation |
| BookOrbit search or sync begins working then stops | Renewable session expired without renewal hook | Reconnect and allow the setup client to refresh or obtain a new session |
| calibre-web downloads fail immediately | Basic-auth credential mismatch or CSRF/session pattern changed | Re-provision credentials; the catalogue probe may return success while protected endpoints still reject |
| Komga shows a connected account but no books | Role missing or download role revoked | Confirm `FILE_DOWNLOAD` role and re-run setup |

### Catalog refresh loops

A loop usually means a provider reports availability inconsistently:

1. Confirm the root responded as valid XML for Custom/OPDS.
2. Check whether download links are reachable and return an EPUB MIME type.
3. Compare `complete = false` with actual remaining shelves; an interrupted walk is expected under bounds and should not invalidate good results.
4. Verify the account did not change mid-refresh; `RemoteAccountRepository` retries cold reads a limited number of times for exactly this reason.
5. Ensure the library UI is not forcing a refresh on every resume when a background refresh is already in progress.

### Inconsistent timestamps

| Timestamp kind | Source | Resolution rule |
|---|---|---|
| Drive `hlc` | Wall time, monotonic counter, device ID | Lexicographic comparison always wins; counter overflow advances logical wall time |
| Rating/review dates | Hardcover read or reviewed-at fields | Treated as server-supplied facts on pull; local drafts are only pushed when explicitly edited |
| Annotation updated/created time | Local Room row | Preserves its own identity; imported remote copies carry their origin perspective |
| Position cursor | Append-only op log or provider-specific protocol | Advanced only after the covering write is durable |
| Settings baseline timestamp | Issuing server negotiation | Moved with the account so reconnecting the same peer restores the baseline meaningfully |
| Catalog updatedAt | Feed element | Used where applicable, but never trusted above HLC or protocol cursors |

If timestamps appear to regress, inspect the offending field rather than globally resetting the account. A regression across distinct domains often means a provider returned older metadata, a stale local row was applied by mistake, or a retry used an outdated HLC or cursor.

**Section sources**
- [DRIVE_SYNC.md:1-120](file://docs/DRIVE_SYNC.md#L1-L120)
- [HardcoverClient.kt:1-260](file://app/src/play/kotlin/com/chmouel/liseur/hardcover/HardcoverClient.kt#L1-L260)
- [RemoteAccountRepository.kt:1280-1324](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteAccountRepository.kt#L1280-L1324)

## Conclusion

Cross-device integration in Liseur is unified by `RemoteAccountRepository`, which chooses one active provider and tracks everything that must move with—or disappear from—its connection. Providers differ strongly in capability: calibre-web and Komga are strongest for basic library access, BookOrbit adds precise position and annotation anchoring, lisezr-sync provides full peer-scoped library state, kosync pairs position with KOReader, Custom/OPDS adapts to third-party catalogs, Drive mirrors the entire library graph for Play users, and Hardcover provides ISBN-based edition lookup with push tracking and bidirectional rating/review sync.

Correct troubleshooting requires understanding where each identifier comes from, which database owns each timestamp, and whether the provider is push-only or bidirectional. The most delicate flows—Drive HLC reconciliation, Hardcover rating round-trips, and BookOrbit incoming annotations—all depend on deterministic identity, durable acknowledgement state, and careful handling of offline or crashed operations.