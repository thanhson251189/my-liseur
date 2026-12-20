# Google Drive Sync (Play Only)

<cite>
**Referenced Files in This Document**
- [DRIVE_SYNC.md](file://docs/DRIVE_SYNC.md)
- [DriveWireCodec.kt](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveWireCodec.kt)
- [DriveRestClient.kt](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveRestClient.kt)
- [DriveHlc.kt](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveHlc.kt)
- [DriveSyncDatabase.kt](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveSyncDatabase.kt)
- [1.json](file://app/schemas/com.chmouel.liseur.drive.DriveSyncDatabase/1.json)
- [2.json](file://app/schemas/com.chmouel.liseur.drive.DriveSyncDatabase/2.json)
- [3.json](file://app/schemas/com.chmouel.liseur.drive.DriveSyncDatabase/3.json)
- [4.json](file://app/schemas/com.chmouel.liseur.drive.DriveSyncDatabase/4.json)
- [5.json](file://app/schemas/com.chmouel.liseur.drive.DriveSyncDatabase/5.json)
- [6.json](file://app/schemas/com.chmouel.liseur.drive.DriveSyncDatabase/6.json)
- [7.json](file://app/schemas/com.chmouel.liseur.drive.DriveSyncDatabase/7.json)
- [8.json](file://app/schemas/com.chmouel.liseur.drive.DriveSyncDatabase/8.json)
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
10. [Appendices](#appendices)

## Introduction

The Google Drive sync integration is a Play-product feature. It persists per-account state, causal history, upload queues, conflict records, and applied receipts in a separate `drive_sync.db` Room database so that the F-Droid build never sees the tables and each install keeps its own device identity. The wire format is defined by `docs/DRIVE_SYNC.md`; the app’s `play` source tree contains the codecs, REST client, HLC implementation, Room schema, and domain-specific sync logic referenced throughout this document.

The protocol is not a conventional application-level HTTP API. Instead, the app:

- Uses Google Drive’s user-scoped `appDataFolder` for JSON manifests, delta batches, snapshot parts, covers, EPUB metadata, and change-cursor artifacts.
- Uses Google Drive’s `drive.file` space for EPUB content under an app-created `Liseur/` folder.
- Communicates exclusively with the official Drive v3 REST endpoints behind `DriveRemoteApi`, retrying transient errors and honoring `Retry-After`.
- Maintains an internal logical ordering through Hybrid Logical Clock values.
- Records what was successfully delivered separately from what has been locally committed.

Because most “API” surface is expressed as files plus JSON envelopes, the practical contract here is the file layout, `appProperties` fields, envelope schemas, record schemas, conflict resolution rules, crash-recovery commits, and error classes thrown by the REST client.

[No sources needed since this section introduces scope without analyzing specific code]

## Project Structure

The Play-drive feature lives under `app/src/play/kotlin/com/chmouel/liseur/drive/`. The important pieces are:

| Responsibility | Primary file |
|---|---|
| Wire formats, envelopes, domain bodies, canonicalization constants | `DriveWireCodec.kt` |
| Google Drive v3 HTTP transport, retries, resumable uploads, changes feed | `DriveRestClient.kt` |
| Hybrid Logical Clock implementation and monotonic comparison | `DriveHlc.kt` |
| Room database definition and migrations | `DriveSyncDatabase.kt` |
| Versioned Room export files | `app/schemas/com.chmouel.liseur.drive.DriveSyncDatabase/{1..8}.json` |
| Domain wire documentation and acceptance matrix | `docs/DRIVE_SYNC.md` |

```mermaid
graph TB
    A["DriveRestClient<br/>Google Drive v3 REST"] --> B["DriveWireCodec<br/>envelope encode/decode"]
    C["DriveHlc<br/>wall-ms / counter / deviceId"] --> B
    D["DriveSyncDatabase<br/>Room + 8 versions"] --> E["Domain sync layers<br/>workAlias, catalog, position, annotation, etc."]
    B --> E
    E --> D
    E --> A
```

**Diagram sources**
- [DriveWireCodec.kt:700-780](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveWireCodec.kt#L700-L780)
- [DriveRestClient.kt:100-140](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveRestClient.kt#L100-L140)
- [DriveHlc.kt:1-92](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveHlc.kt#L1-L92)
- [DriveSyncDatabase.kt:1-70](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveSyncDatabase.kt#L1-L70)

**Section sources**
- [DRIVE_SYNC.md:1-40](file://docs/DRIVE_SYNC.md#L1-L40)
- [DriveWireCodec.kt:1-90](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveWireCodec.kt#L1-L90)
- [DriveRestClient.kt:1-100](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveRestClient.kt#L1-L100)
- [DriveSyncDatabase.kt:1-70](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveSyncDatabase.kt#L1-L70)

## Core Components

### Shared primitives

The protocol fixes these identifiers first because every later field or table references them:

| Primitive | Format and lifetime | Wire and storage role |
|---|---|---|
| `permissionId` | Opaque string returned by `about.get?fields=user(permissionId,emailAddress)` | Partition key for all `drive_sync.db` tables. Never keyed by email. |
| `peerId` | `"drive:" + permissionId` | Used by per-peer tables in the main database, including work alias, peer state, furthest position, peak delivery, annotation sync, evaluation sync, metadata override sync, vocabulary review sync, staged vocabulary review, drive apply receipt, and position baselines. Per-device baseline rows append `"/" + deviceId`. Disconnecting the account removes both kinds. |
| `deviceId` | Lowercase 36-character UUIDv4 created once per install | Stored in `drive_install.device_id`, excluded from Android backup and transfer, and embedded in HLC strings. Not derived from `DeviceIdentity.id`. |
| `hlc` | `%013d-%04x-%s` | Monotonic hybrid logical clock persisted by wall milliseconds, counter, and `deviceId`. Compared lexicographically. |
| `batchId` | Deterministic `UUID.nameUUIDFromBytes("batch|$deviceId|$seq")` | Idempotent key for `appDataFolder` lookup during retry. |
| `workKey` | `isbn:<isbn13>`, `dc:<sha256hex>`, `sha:<editionSha256>`, or `stub:<sha256hex>` | Canonical book selector used by the work alias and catalog domains. |
| `conflictId` | `sha256Hex(domain ∣ recordKey ∣ min(fpA, fpB) ∣ max(fpA, fpB))` | Primary key together with `permission_id` in `drive_conflict`. |

Every number written into a wire string — HLC components, `%010d` and `%03d` filename parts, and numeric `appProperties` such as `seq`, `throughSeq`, and `partIndex` — uses ASCII digits only through `Locale.ROOT`. This prevents non-ASCII digit sets from changing sort order across devices.

**Section sources**
- [DRIVE_SYNC.md:42-130](file://docs/DRIVE_SYNC.md#L42-L130)
- [DriveRestClient.kt:100-140](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveRestClient.kt#L100-L140)
- [DriveSyncDatabase.kt:20-40](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveSyncDatabase.kt#L20-L40)

### Canonical serialization

Canonical JSON is required before any fingerprint is computed:

1. UTF-8 with no byte-order mark and no insignificant whitespace.
2. Object keys sorted by UTF-16 code units.
3. Every declared body field is always emitted; nullable absent fields become JSON `null`. Optional envelope fields appear only for their permitted operations.
4. Standard RFC 8259 JSON escaping for control characters; non-ASCII remains unescaped.
5. Base-10 decimal integers with `Locale.ROOT`, no leading zeros.
6. `Double` values reject `NaN` and infinities, normalize `-0.0` to `"0"`, and use `BigDecimal.valueOf(value).stripTrailingZeros().toPlainString()`.
7. Embedded locators are recursively canonicalized before embedding.
8. Set-semantics arrays are sorted before serialization: `resolvedFps`, `resRefs`, `(scheme, value)` identifier pairs, and edition SHA-256 values.

This rule matters most for fingerprints. The same edited note must produce identical bytes on two platforms; otherwise two devices making equal edits would open an unnecessary conflict.

**Section sources**
- [DRIVE_SYNC.md:114-176](file://docs/DRIVE_SYNC.md#L114-L176)
- [DriveWireCodec.kt:200-260](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveWireCodec.kt#L200-L260)

### Identifier collision handling

The canonical `workKey` prefers the strongest stable identifier, but it can collide across books sharing an erroneous ISBN or `dc:` identifier.

Collision order is:

1. Normalized ISBN-13 derived from the work’s identifiers when available.
2. `dc:` identifier digest if usable and not in the useless-identifier list.
3. Edition SHA-256 fingerprint.
4. Stable portable stub when no real identifier exists.

If a local file claims an identifier already held by a different normalized title and author pair, the local row falls back to `sha:<editionSha>`. On recovery after another device publishes a catalog entry under the shared key, the device whose published copy is newer by HLC moves to `sha:<editionSha>` while the earlier publisher retains the key. That behavior is limited to the two colliding devices; a third device or catalog-only install does not perform the re-key in the current version, and previously published book-scoped records under the shared key are not migrated retroactively.

Fileless stub semantics matter during the `drive:` → Drive server migration. Before retiring the previous server, the app captures one work alias per book using ISBN-13, usable `dc:`, retiring server edition SHA, or a portable `liseur-stub|v1|url` fallback. Those entries are upserted as `high-confidence, confirmed, not-yet-seeded` aliases so retained fileless books seed Drive immediately. Once published, `work_alias.work_id` freezes; a stronger identifier discovered later emits a new `workAlias` record rather than mutating the old key.

**Section sources**
- [DRIVE_SYNC.md:60-110](file://docs/DRIVE_SYNC.md#L60-L110)

## Architecture Overview

At runtime, data flows between four layers.

```mermaid
graph TB
    subgraph "Local persistence"
        LDB["Main application database<br/>liseur.db"]
        DDB["Drive sync database<br/>drive_sync.db"]
    end

    subgraph "Protocol encoding"
        WIRE["DriveWireCodec<br/>envelopes + domain bodies"]
        HLC["DriveHlc<br/>hybrid logical clock"]
        CANON["Canonical JSON + fingerprints"]
    end

    subgraph "Transport"
        REST["DriveRestClient<br/>Google Drive v3 REST"]
    end

    subgraph "Google Drive"
        APPDATA["appDataFolder<br/>manifest, delta, snapshot,<br/>cover, change token"]
        DRIVE_SPACE["drive.file space<br/>Liseur/<epub>"]
    end

    LDB --> WIRE
    DDB --> WIRE
    HLC --> WIRE
    WIRE --> CANON
    CANON --> REST
    REST --> APPDATA
    REST --> DRIVE_SPACE
```

**Diagram sources**
- [DriveWireCodec.kt:700-780](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveWireCodec.kt#L700-L780)
- [DriveRestClient.kt:100-140](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveRestClient.kt#L100-L140)
- [DriveHlc.kt:1-92](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveHlc.kt#L1-L92)
- [DriveSyncDatabase.kt:1-70](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveSyncDatabase.kt#L1-L70)

## Detailed Component Analysis

### File and envelope system

#### File inventory

| File name pattern | Storage | Writer | Mutability | Required `appProperties` |
|---|---|---|---|---|
| `device-<deviceId>-manifest.json` | `appDataFolder` | Owning device | Updated in place | `liseur=1`, `kind=manifest`, `schemaVersion=1`, `deviceId` |
| `device-<deviceId>-seq-<%010d>.json` | `appDataFolder` | Owning device | Immutable once uploaded | `kind=delta`, `schemaVersion=1`, `deviceId`, `seq`, `batchId` |
| `device-<deviceId>-snapshot-<%010d-throughSeq>-part-<%03d>.json` | `appDataFolder` | Owning device | Immutable, ≤ 4 MiB | `kind=snapshot`, `schemaVersion=1`, `deviceId`, `throughSeq`, `partIndex`, optional `sha256` |
| `cover-<sha256>.webp` | `appDataFolder` | Any device | Immutable and content-addressed | `kind=cover`, `schemaVersion=1`, `sha256` |
| `Liseur/<sanitized-filename>.epub` | `drive.file` | Any device | Immutable per edition upload | `kind=epub`, `sha256=<editionSha>`, `workKey` |

Among visible app-created folders under `drive.file`, the lexicographically smallest `(createdTime, fileId)` is canonical. New EPUB writes target only that folder; reads discover EPUBs from any app-created folder carrying `liseurKind=epub`. Removed or trashed EPUBs clear availability for that edition. An invalid-token rescan treats missing items as removed before committing the new token.

Each `appProperties` entry must stay within 124 UTF-8 bytes for its combined key and value.

**Section sources**
- [DRIVE_SYNC.md:178-215](file://docs/DRIVE_SYNC.md#L178-L215)
- [DriveWireCodec.kt:740-800](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveWireCodec.kt#L740-L800)

#### Manifest envelope

The manifest declares:

- Device label and application version code.
- `updatedHlc`, the writer’s latest authoring timestamp.
- Current and previous snapshot refs, including part names, remote `fileId`, part SHA-256, record count, and resolution count.
- `domains`, the highest schema version each supported domain has published.
- Optional `epubFolder`, null until the user permits EPUB sync.
- `appliedVector`, mapping `permissionId` to the lowest batch sequence still owed by that peer.

`previousSnapshot` remains null until the first compaction occurs.

**Section sources**
- [DRIVE_SYNC.md:216-280](file://docs/DRIVE_SYNC.md#L216-L280)
- [DriveWireCodec.kt:820-910](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveWireCodec.kt#L820-L910)

#### Delta batch envelope

A delta batch carries a deterministic `batchId`, the owning `deviceId`, monotonically increasing `seq`, `createdHlc`, the highest domain versions, and records. Record limits are:

- Maximum 2,000 records per batch.
- Maximum 1,048,576 UTF-8 bytes for the encoded batch.
- Larger queues are split into consecutive batch sequences.
- One record per `(d, k)` appears in a batch. When both a resolution and a later edit must be sent, they occupy consecutive batches allocated inside one freeze transaction.

Records are ordered within the envelope by applying-domain rank.

**Section sources**
- [DRIVE_SYNC.md:178-190](file://docs/DRIVE_SYNC.md#L178-L190)
- [DRIVE_SYNC.md:282-408](file://docs/DRIVE_SYNC.md#L282-L408)
- [DriveWireCodec.kt:680-760](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveWireCodec.kt#L680-L760)

#### Snapshot-part envelope

Snapshots are triggered after ≥ 20 deltas or ≥ 2 MiB of deltas since the last snapshot. Each part is capped at 4 MiB and uploaded as a resumable media session. Readers verify every part’s SHA-256 against the manifest before parsing.

A snapshot’s `records` section contains:

- For mutable domains: the device’s newest record plus `anc` and uncapped `resRefs`.
- Tombstones are never dropped in version 1.
- For append-only domains: every authored record.
- For vocabulary occurrence and review records: the originating delta `seq` used by delete vectors.
- Origin provenance for republished children.
- Revival records for deleted vocabulary words.

Only `drive_authored_record` is used to build the snapshot, not `drive_record_state`. Each authored write goes through the same freeze transaction that allocates `seq`, creates the outbox row, and records the authored row.

Resolution facts are kept in an uncapped `resolutions` array outside the 64-entry `anc` cap, and are never pruned in version 1.

Retention follows a one-generation lag: the server-visible snapshot points at `S_k` while `S_{k-1}` is preserved as `previousSnapshot`, and only then may older snapshots and covering deltas be deleted.

Known limitation: because `anc` holds only the newest 64 superseded fingerprints and the bridge preserves resolutions, a device missing more than 64 intermediate edits will open an `EDIT_EDIT` conflict instead of fast-forwarding silently. No data is lost; the reader selects between two live bodies.

**Section sources**
- [DRIVE_SYNC.md:408-465](file://docs/DRIVE_SYNC.md#L408-L465)
- [DRIVE_SYNC.md:180-200](file://docs/DRIVE_SYNC.md#L180-L200)
- [DriveWireCodec.kt:700-780](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveWireCodec.kt#L700-L780)

### HLC reconciliation

An `DriveHlc` contains `wallMs`, `counter`, and `deviceId`. Its serialized form is always exactly 13 digits, 4 hex characters, and the device identifier.

Outgoing advances obey:

- If the local physical time exceeds the stored wall, reset `wallMs = nowMs` and `counter = 0`.
- Otherwise increment the counter.
- When incrementing would reach `0x10000`, advance the wall by one logical tick and reset the counter to zero. Never widen the `%04x` field.
- The wall is capped at `MAX_WALL_MS`; exceeding it throws rather than producing a wider string.

Incoming observations merge by taking the maximum of the local wall, the current physical time, and the remote wall. The next counter depends on which walls matched and whether both sides share the same wall. Counter overflow then advances the merged wall and resets the counter.

Lexicographic string comparison yields strict total order across devices because the device identifier breaks ties after the wall and counter.

```mermaid
flowchart TD
    Start(["Mint HLC"]) --> TimeAhead{"nowMs > wallMs?"}
    TimeAhead -->|Yes| ResetCounter["wallMs = nowMs<br/>counter = 0"]
    TimeAhead -->|No| CounterAvailable{"counter < MAX_COUNTER?"}
    CounterAvailable -->|Yes| IncrementCounter["wallMs unchanged<br/>counter += 1"]
    CounterAvailable -->|No| OverflowWall["wallMs += 1<br/>counter = 0"]
    ResetCounter --> Clamp["Clamp wall and counter"]
    IncrementCounter --> Clamp
    OverflowWall --> Clamp
    Clamp --> Format["Format as 13-digit-hyphen-4-hex-hyphen-deviceId"]
    Format --> End(["Return compared DriveHlc"])
```

**Diagram sources**
- [DriveHlc.kt:1-92](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveHlc.kt#L1-L92)
- [DRIVE_SYNC.md:46-60](file://docs/DRIVE_SYNC.md#L46-L60)

The apply layer compares HLC only after mandatory pre-resolution settlement and provenance checks. It is not used alone to decide supersession.

**Section sources**
- [DriveHlc.kt:1-92](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveHlc.kt#L1-L92)
- [DRIVE_SYNC.md:46-60](file://docs/DRIVE_SYNC.md#L46-L60)

### Conflict detection and resolution

Conflict rules run in a fixed sequence and deliberately prioritize durable resolution proofs over raw timestamp comparison.

| Step | Condition | Effect |
|---|---|---|
| Pre-step 0 | Incoming `op: "resolve"` or proven `resRefs` | Persist `drive_resolution`; settle covered conflicts to `RESOLVED`; collect candidate resolution bridges. Do not yet modify local `res_refs(L)`. |
| Step 1 | Unseen | Apply directly; set current version, origin, ancestor chain, and winning resolution bridge. |
| Step 2 | Agreement | Equal fingerprints, equal `contentFp` puts, concurrent deletions adopting higher HLC, or incoming resolve matching local content. Merge ancestors and resolution bridges; do not confuse duplicate deletes. |
| Step 3 | Incoming resolve | Silent arbitration only when both the local current version and incoming record are `op: "resolve"` with equivalent resolved fps sets. Handle partially overlapping sets by preserving independent branches and opening conflicts for the uncovered ones. |
| Step 4 | Causal supersession | Fast-forward when `R.fp ∈ anc(L)`, or when proven resolution descent connects `R` to the winning resolution. |
| Step 5 | Stale | Ignore the body when `R.fp ∈ anc(L)` or `R` is retired by a winning resolution. |
| Step 6 | Concurrent divergence | Open `EDIT_EDIT` for two live puts, `DELETE_EDIT` for put vs. delete, or keep agreement for two deletes. Store the complete remote record envelope, never only its body. |

Batch boundaries help because `drive_cursor` and `drive_session_ack` only advance after pre-step 0 and subsequent steps have idempotently settled durable resolution facts. Crash recovery may replay a compacted successor as Agreement or Stale, but cannot silently adopt a version without settling the bridging resolution first.

```mermaid
flowchart TD
    Rcv(["Incoming record R"]) --> PreStep["Step 0:<br/>persist resolution<br/>and settle covered conflicts"]
    PreStep --> Unseen{"Unseen?"}
    Unseen -->|Yes| Apply1["Apply R as new version"]
    Unseen -->|No| Agree{"Agreement?"}
    Agree -->|Yes| Merge["Merge anc and resRefs"]
    Agree -->|No| ResolveCheck{"Op resolve?"}
    ResolveCheck -->|Yes| ResolveRules["Restricted<br/>silent arbitration<br/>partial overlap or<br/>subsequent local edit"]
    ResolveCheck -->|No| CauseCheck{"Causal supersession?"}
    ResolveRules --> CauseCheck
    CauseCheck -->|Yes| Apply4["Fast-forward silently"]
    CauseCheck -->|No| StaleCheck{"Stale?"}
    StaleCheck -->|Yes| Ignore["Ignore body"]
    StaleCheck -->|No| Conflict["Open EDIT_EDIT<br/>or DELETE_EDIT"]
    Apply1 --> Done(["Commit and advance cursor"])
    Merge --> Done
    Apply4 --> Done
```

**Diagram sources**
- [DRIVE_SYNC.md:466-634](file://docs/DRIVE_SYNC.md#L466-L634)

### Fileless stub semantics

A fileless stub means there is no locally downloaded EPUB, but a persistent selector still exists so the book can be surfaced, restored, or merged later.

- The work alias is created before the underlying server peer is forgotten.
- Preferred keys follow ISBN-13, usable `dc:`, retiring-server edition SHA, then a portable `stub:` fallback.
- A stale or unavailable EPUB is marked archived through the catalog domain rather than by removing the selector.
- A newly downloaded EPUB merges with a fileless stub when title, author, and work key agree, emitting a `workAlias merge:` record.
- Deletion propagates through the standard delete envelope, keeping tombstones alive and retaining per-peer synchronization rows.
- Vocabulary deletion additionally carries a `restore` payload so later reviews and occurrences can be understood even if the device did not observe the original add.

**Section sources**
- [DRIVE_SYNC.md:80-110](file://docs/DRIVE_SYNC.md#L80-L110)
- [DRIVE_SYNC.md:400-435](file://docs/DRIVE_SYNC.md#L400-L435)

### Vocabulary exclusion from Drive

Vocabulary entries remain intentionally off Drive. Earlier builds used wire domains for vocabulary words, occurrences, and reviews, and `DRIVE_SYNC.md` documents that wire format. Current builds pause those domains for replay, remove vocabulary records from unsent batches, and retain sequence numbering even when no records remain.

Effect on backup and restore:

- Devices that had previously synced vocabulary keep the last published snapshot and later deltas for replay.
- New snapshot publishing is deferred while it would omit that history.
- Other devices continue normal compaction.
- Retries reuse an existing Drive copy by `batchId` when the earlier upload reached Drive before the local receipt was saved; they do not replace or erase the existing file.

The vocabulary delete envelope retains `observed` and `restore` precisely so that reviews and occurrences surviving outside the observed vector can still be reconciled deterministically even though the word itself is no longer replicated to Drive.

**Section sources**
- [DRIVE_SYNC.md:18-25](file://docs/DRIVE_SYNC.md#L18-L25)
- [DRIVE_SYNC.md:282-408](file://docs/DRIVE_SYNC.md#L282-L408)
- [DriveWireCodec.kt:540-560](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveWireCodec.kt#L540-L560)

### Crash recovery and the upload retry loop

The critical invariant is commit order: Transaction 1 updates `liseur.db` and the `drive_apply_receipt`, then Transaction 2 updates `drive_sync.db`.

| Failure point | Observed state | Recovery behavior |
|---|---|---|
| After Tx 1 only | Local row modified, no successful receipt | Re-apply normally unless a valid receipt names the exact `R.fp`; then repair state and advance cursor. |
| After Tx 2 only | Outbox ACK present, but local row changed | Treat the local change as a post-apply edit; keep it dirty, join `R.fp` in `anc(L)`, and replay as Stale. |
| Upload half-completed without receipt | Old outbox row and partial Drive artifact | Find a prior file by `batchId`, treat it as already delivered, and resume from the acknowledged offset or start a fresh session. |
| Resumable upload returns `InProgress` | Acknowledged bytes below current offset | Back off, probe the offset again, advance only on forward progress, and restart a new session when Drive reports `Expired`. |
| Rate limit or quota | `429` or throttled `403` | Respect `Retry-After`, honor exponential backoff with jitter, and probe the upload offset or search for the prior `batchId` before retrying. |
| Non-retryable authentication failure | `401` or unsupported permissions | Raise `DriveAuthExpiredException`; do not retry indefinitely. |
| Missing resource | `404` | Raise `DriveNotFoundException`; do not mask it as a recoverable network error. |

For idempotent batch uploads containing `batchId`, the client searches `appProperties.batchId` before posting. For resumable uploads, `queryResumableUploadOffset` determines whether the session completed, needs more bytes, or expired. A repeated session expiration forces a fresh initialization. Without a `batchId`, a `5xx` cannot be reconciled safely, so retries around a create attempt are constrained.

```mermaid
sequenceDiagram
    participant App as "Sync engine"
    participant Rest as "DriveRestClient"
    participant Drive as "Google Drive v3 API"

    App->>Rest: uploadAppDataJsonBatch(batchId, payload)
    Rest->>Drive: GET by appProperties.batchId
    alt Previous attempt already landed
        Drive-->>Rest: existing file
        Rest-->>App: reuse fileId
    else First attempt
        Rest->>Drive: POST multipart batch
        alt Success
            Drive-->>Rest: file metadata
            Rest-->>App: success
        else Retryable or 5xx
            Rest->>Drive: GET by batchId before retry
            alt Already committed
                Drive-->>Rest: existing file
                Rest-->>App: deduplicate
            else Not yet committed
                Rest->>Rest: exponential backoff + jitter
                Rest->>Drive: POST multipart batch
            end
        end
    end
```

**Diagram sources**
- [DriveRestClient.kt:440-540](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveRestClient.kt#L440-L540)
- [DRIVE_SYNC.md:560-634](file://docs/DRIVE_SYNC.md#L560-L634)

**Section sources**
- [DRIVE_SYNC.md:560-634](file://docs/DRIVE_SYNC.md#L560-L634)
- [DriveRestClient.kt:340-540](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveRestClient.kt#L340-L540)

### Message and request schema summary

| Interface method | Effective endpoint or mechanism | Principal purpose | Important behavior |
|---|---|---|---|
| `getAbout` | `GET /drive/v3/about` with `fields=user(permissionId,emailAddress)` | Identify the authenticated account | Validates that `user.permissionId` is present. Throws if missing. |
| `listLiseurFolders` | Search under `spaces=drive` | Discover app-created `Liseur/` folders | Filters by app property, folder MIME type, and trash state. Returns deterministic canonical order. |
| `ensureLiseurFolder` | Create under `spaces=drive` if absent | Guarantee a canonical EPUB upload target | Rereads the folder list after creation so both racers converge on the oldest folder. |
| `listDriveEpubFiles` | Search under `spaces=drive` | Discover EPUBs published by any app | Requires `liseurKind=epub` and not trashed. |
| `getStartPageToken` | `GET /drive/v3/changes/startPageToken` | Obtain the initial change cursor | Does not pass `spaces`; requires a valid token in the response. |
| `listChanges` | `GET /drive/v3/changes` with `includeRemoved=true` | Replicate deletions and added files | Page size is coerced to 1–1000; invalid or expired page tokens raise `DriveInvalidPageTokenException`. |
| `listAppDataFiles` | `GET /drive/v3/files` with `spaces=appdata` | Discover manifests, deltas, and snapshots | Accepts optional filter query and page size. |
| `findAppDataFileByBatchId` | Query app properties by literal `batchId` | Deduplicate failed delta upload retry | Matches only non-trashed files. Sorts deterministically before selecting. |
| `downloadMedia` | `GET /drive/v3/files/{id}/media` | Read snapshot, cover, or small JSON content | Uses the generic retry wrapper for downloads. |
| `uploadAppDataJsonBatch` | Multipart upload to `/drive/v3/files` | Publish a delta batch | Searches by `batchId` first, posts `multipart/related`, and retries only while idempotent reconciliation is possible. |
| `createAppDataFile` | Multipart upload with generated name | Publish manifest, snapshot part, or cover | Non-idempotent create path handled by the generic retry wrapper. |
| `updateFileMedia` | PATCH via multipart related or direct media | Update cover or metadata attributes | App properties update is idempotent; media update is wrapped for retry. |
| `deleteFile` | `DELETE /drive/v3/files/{id}` | Remove temporary Drive artifacts | Treated as idempotent. |
| `trashFile` | PATCH `/drive/v3/files/{id}` with `trashed=true` | Hide EPUB metadata when its edition disappears | Returns updated metadata. |
| `initiateResumableUpload` | `POST /drive/v3/files?uploadType=resumable` | Start EPUB, snapshot, or large content transfer | Requires a `Location` header; validates non-negative length. |
| `queryResumableUploadOffset` | Resume probe against session URI | Resume, detect completion, or restart | Maps 404/410 to `ResumableUploadStatus.Expired`. |
| `uploadResumableChunk` | PUT chunk with `Content-Range` | Advance a resumable session | Reports incomplete, completed, expired, or fatal outcomes. |
| `uploadResumableFile` | Orchestrated multi-chunk transfer | Transfer EPUBs and snapshots | Probes offset, honors high-water progress, retrys rate-limited and backend errors, and restarts expired sessions once. |
| `downloadResumable` | Resume-aware download | Stream snapshots or content to an output stream | Rewinds or discards based on whether Drive ignores the `Range` header. |

Response entities relevant to clients include:

| Entity | Meaning |
|---|---|
| `DriveUserAbout` | Stable cross-install identity and email. |
| `DriveRemoteFile` | File name, parents, trash state, `appProperties`, size, checksum, creation time, or Drive v3 metadata view. |
| `LiseurFolderResolution` | Canonical target plus all visible folders. |
| `DriveChange` | Remote-side file operation and optional metadata. |
| `DriveChangesPage` | Paginated change list plus new start token. |
| `ResumableUploadStatus` | `InProgress(nextByteOffset)`, `Completed(file)`, or `Expired`. |
| `DriveDownloadResult` | Bytes written, optional total size, and whether the transfer restarted from zero. |

**Section sources**
- [DriveRestClient.kt:100-561](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveRestClient.kt#L100-L561)
- [DriveRestClient.kt:562-914](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveRestClient.kt#L562-L914)

### Error codes and rate-limit backoff

| Exception | Typical trigger | Behavior guidance |
|---|---|---|
| `DriveAuthExpiredException` | OAuth access token rejected, usually HTTP 401 or insufficient Drive scope | Invalidate cached credentials and require re-authentication. Do not retry forever. |
| `DriveQuotaException` | HTTP 429, throttled 403, or storage quota exceeded | Honor `retryAfterMs`. Rate-limited upload failures probe the resumable session offset before retrying; quota exceptions are surfaced to the caller once the retry budget is exhausted. |
| `DriveNotFoundException` | HTTP 404 for a requested file or session | Do not retry as a transient error; the resource is genuinely absent. |
| `DriveInvalidPageTokenException` | HTTP 400 or 404 from `changes.list` | Discard the stale cursor and fetch `startPageToken`. |
| `DriveHttpException` | Other non-2xx responses with optional reason and retry delay | Retry only for idempotent requests; do not blindly repeat creates. |
| Generic `DriveApiException` | Transport or parse failure without a structured subclass | Use for unknown or lower-priority failures. |

Backoff policy combines:

- Exponential growth.
- Drift reduction through random jitter between roughly 0.75× and 1.25×.
- Explicit delay honoring `Retry-After`.
- Deferral decisions based on the configured clock and current time.
- An upper bound controlled by `maxBackoffMs`.
- A maximum retry count enforced before throwing.

For resumable uploads, the retry loop protects correctness by probing the acknowledged byte offset after each retryable failure. If the server completed the upload between attempts, the loop returns early. If the session expired, it starts a fresh session with offset zero and allows one restart attempt before failing hard.

**Section sources**
- [DriveRestClient.kt:26-64](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveRestClient.kt#L26-L64)
- [DriveRestClient.kt:562-914](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveRestClient.kt#L562-L914)

### Room schema and migration history

`DriveSyncDatabase` currently exposes version 8. Schema exports exist for versions 1 through 8.

Persistent tables include:

| Table | Purpose | Primary key |
|---|---|---|
| `drive_install` | Install-scoped `deviceId` and creation time | `id` |
| `drive_account` | Account connection state, folder reference, sequence counters, HLC wall and counter, metered transfers, pending-switch markers, and upload-selection timestamp | `permission_id` |
| `drive_device` | Peer device label, manifest reference, app version, snapshot depth, and last seen time | `(permission_id, device_id)` |
| `drive_cursor` | Applied sequence per peer, device, and domain | `(permission_id, device_id, domain)` |
| `drive_file` | Known Drive artifacts mapped by domain and remote `fileId` | Defined by schema version |
| `drive_outbox` | Records queued for publication with domain, key, fingerprint, and acknowledgment metadata | Defined by schema version |
| `drive_record_state` | Current local version, operation kind, ancestry, winning resolution bridge, origin provenance, hold marker, and verified authoring HLC | Defined by schema version |
| `drive_resolution` | Completed durable resolution facts | Defined by schema version |
| `drive_conflict` | Open or resolving divergences between local and remote versions | `(permission_id, conflictId)` |
| `drive_session_ack` | Last acknowledged application session fingerprint | Defined by schema version |
| `drive_upload` | EPUB upload queue rows with automatic/manual selection | Defined by schema version |

Migration history is explicit in `DriveSyncDatabase`:

| Migration | Change |
|---|---|
| 1 → 2 | Added `pending_switch_previous_state` to `drive_account`, enabling startup recovery of an abandoned account-switch confirmation. |
| 2 → 3 | Added `ack_metadata_json` to `drive_outbox` for revision-based `evaluation_sync` and `metadata_override_sync` acknowledgments. |
| 3 → 4 | Added remote operation, sequence, ancestry, and resolution-reference columns to `drive_conflict`, so a reopened conflict remembers what it was resolving. |
| 4 → 5 | Added `upload_selection_at` to `drive_account` and `auto_selected` to `drive_upload`; the upgrade acts as a cutoff that excludes already-present books from automatic upload offers. |
| 5 → 6 | Added `held` to `drive_record_state`, marking records retained for works whose catalog tombstone arrived before the book. |
| 6 → 7 | Added `version_hlc` to `drive_record_state` and backfilled it for rows whose authoring HLC could be proven against committed body JSON or known delete envelopes. Unverified rows remain NULL. |
| 7 → 8 | Declared as an automatic migration; the exported v8 schema contains the account-level `upload_selection_at` and `pending_switch_previous_state` columns alongside the remaining v1 tables. |

The database is constructed by `DriveSyncDatabase.open(context)`, which registers the explicit migrations and adds the auto-migration. Application code should call `open()` once and obtain DAO handles for installs, accounts, devices, cursors, files, outbox, record states, resolutions, conflicts, session acknowledgements, and uploads.

**Section sources**
- [DriveSyncDatabase.kt:1-186](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveSyncDatabase.kt#L1-L186)
- [1.json:1-200](file://app/schemas/com.chmouel.liseur.drive.DriveSyncDatabase/1.json#L1-L200)
- [8.json:1-200](file://app/schemas/com.chmouel.liseur.drive.DriveSyncDatabase/8.json#L1-L200)

## Dependency Analysis

The Play-drive module has an inward dependency on Room and SQLite, an outward dependency on Google Drive v3 HTTP, and no compile-time dependency on the F-Droid build's alternative sync path.

```mermaid
graph LR
    W["DriveWireCodec"] --> J["JSON structures"]
    W --> C["CanonicalJson"]
    R["DriveRestClient"] --> J
    R --> O["OkHttp client"]
    D["Domain sync layers"] --> W
    D --> H["DriveHlc"]
    D --> S["DriveSyncDatabase"]
    D --> R
    S --> Room["Room runtime"]
```

**Diagram sources**
- [DriveWireCodec.kt:1-30](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveWireCodec.kt#L1-L30)
- [DriveRestClient.kt:1-30](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveRestClient.kt#L1-L30)
- [DriveSyncDatabase.kt:1-20](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveSyncDatabase.kt#L1-L20)

Tightest coupling is between `DriveWireCodec` and the domain encoders it contains, and between `DriveRestClient` and every class extending `DriveApiException`. `DriveHlc` remains nearly self-contained, which makes HLC testing straightforward. The database layer isolates Room versions from wire encoding.

**Section sources**
- [DriveWireCodec.kt:1-90](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveWireCodec.kt#L1-L90)
- [DriveRestClient.kt:26-100](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveRestClient.kt#L26-L100)
- [DriveHlc.kt:1-92](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveHlc.kt#L1-L92)
- [DriveSyncDatabase.kt:1-70](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveSyncDatabase.kt#L1-L70)

## Performance Considerations

Recommended operational limits and design consequences:

| Constraint | Implication |
|---|---|
| Delta batch: 2,000 records, 1 MiB | Queue splits naturally across sequential batch IDs; do not assume one write produces one Drive file. |
| Snapshot part: 4 MiB | Large histories spread across multiple parts; readers must ingest all `resolutions` before `records`. |
| `appProperties` key/value sum: ≤ 124 bytes | Avoid long identifiers such as full work keys in `appProperties`. |
| Ancestors: 64 entries | Long sequential edits on one key degrade to conflicts rather than silent fast-forwards; prefer smaller meaningful edits where possible. |
| Resolution bridge: unlimited `resRefs` | Large ancestry lists can themselves exceed the 1 MiB batch limit and cause selective withholding. |
| Resume chunk: default 1 MiB | Suitable for EPUB-sized transfers; reduces repeated uploads after a failed partial segment. |
| Backoff with jitter | Reduces synchronized thundering-herd retries when many devices reconnect simultaneously. |
| Separate `drive_sync.db` | Keeps Drive state isolated from the main library database and eligible for per-install device identity. |

Oversized records are withheld rather than truncated. They never block other records, never alter the local row, and republish when a successor fits. This avoids cascading failures caused by a single large annotation note.

[No sources needed since this section aggregates constraints without analyzing new code]

## Troubleshooting Guide

Use this flowchart when diagnosing stalled uploads, missed deletes, spurious conflicts, or corrupted cursors.

```mermaid
flowchart TD
    Problem(["Sync issue reported"]) --> CheckAuth{"Authentication valid?"}
    CheckAuth -->|No| Refresh["Refresh OAuth token<br/>raise DriveAuthExpiredException"]
    CheckAuth -->|Yes| CheckPage{"change token valid?"}
    CheckPage -->|No| RestartCursor["Fetch startPageToken<br/>and resume"]
    CheckPage -->|Yes| CheckLimit{"Rate limited?"}
    CheckLimit -->|Yes| Backoff["Honor Retry-After<br/>exponential backoff + jitter"]
    CheckLimit -->|No| CheckPayload{"batchId known?"}
    CheckPayload -->|Yes| FindExisting["Search appProperties.batchId<br/>before retrying"]
    CheckPayload -->|No| RetryOnce["Retry idempotent request only"]
    FindExisting --> ResumeOrReplace["Resume completed session<br/>or start fresh"]
    Restore(["Resume or replace"]) --> VerifyManifest{"Manifest and part SHA match?"}
    VerifyManifest -->|No| PruneAndRebuild["Prune invalid parts<br/>then rebuild snapshot"]
    VerifyManifest -->|Yes| VerifyConflict{"Conflict still OPEN?"}
    VerifyConflict -->|Yes| ReviewHistory["Review drive_conflict.remote_json<br/>and drive_resolution"]
    VerifyConflict -->|No| CheckCursor{"Cursor advanced past batch seq?"}
    CheckCursor -->|No| InspectOutbox["Inspect outbox and apply receipt"]
    CheckCursor -->|Yes| Normal(["Sync healthy"])
```

**Diagram sources**
- [DriveRestClient.kt:440-914](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveRestClient.kt#L440-L914)
- [DRIVE_SYNC.md:466-634](file://docs/DRIVE_SYNC.md#L466-L634)

Common causes and remedies:

| Symptom | Likely cause | Diagnostic focus |
|---|---|---|
| Upload loop with no progress | Server returned `InProgress` at the same offset | Probe the session URI, enforce forward progress, and restart after two expired sessions. |
| Repeated `429` loops | Client ignoring `Retry-After` | Verify `shouldDeferRetry` and the configured backoff ceiling. |
| Duplicate delta files | Upload without `batchId` crashed before receiving `fileId` | Add or carry the deterministic `batchId` and query it before posting. |
| Spurious conflict after pruning | More than 64 intermediate edits between peers | Accept editor or reader choice; this is a documented v1 limitation with no data loss. |
| Cursor jumped but data looks stale | Crash between Transaction 1 and Transaction 2 | Inspect `drive_apply_receipt.version_fp` and compare with the committed local row fingerprint. |
| Missing EPUB despite catalog entry | Canonical `Liseur/` folder selection or edition `appProperties.sha256` mismatch | Compare advertised `sha256` and `workKey` against `drive_file` cache. |
| Vocabulary drop persists while reviews remain | Delete `observed` vector did not cover the child | Keep `revives.delRecord` and `restore` so reviewers can still order children correctly. |
| Cannot migrate schema | Missing explicit migration between installed version and exported schema | Align `DriveSyncDatabase` migrations with the corresponding file under `app/schemas/.../DriveSyncDatabase/`. |
| Wrong locale-sensitive number formatting | Using default locale for integer or floating-point output | Always format through `Locale.ROOT` or an equivalent ASCII-only formatter. |
| Metadata field renamed without migration | Column drift between entity and Room export | Update the Java/Kotlin entity, the migration script, and regenerate the schema JSON. |

**Section sources**
- [DriveRestClient.kt:26-64](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveRestClient.kt#L26-L64)
- [DriveRestClient.kt:440-914](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveRestClient.kt#L440-L914)
- [DRIVE_SYNC.md:466-634](file://docs/DRIVE_SYNC.md#L466-L634)
- [DriveSyncDatabase.kt:70-186](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveSyncDatabase.kt#L70-L186)

## Conclusion

The Google Drive integration is best understood as a versioned event log rather than a request-response API. Correctness depends on canonical JSON, fixed-width HLC ordering, deterministic `batchId` deduplication, durable resolution bridges, and a strict Transaction 1 → Transaction 2 commit boundary.

The most frequent integration mistakes involve assuming that timestamps alone establish order, that successful HTTP sends are durable, or that every history survives compaction. The protocol mitigates those risks through:

- Content fingerprints for equality and version fingerprints for causality.
- Deterministic batch identifiers for idempotent retry.
- Uncapped `resRefs` bridges for crossing snapshot boundaries.
- Explicit conflict classifications instead of guessing the winner.
- Crash-safe receipts that distinguish post-apply local edits from uncommitted applies.
- Separation of publish state from causal state.
- Explicit Room schema exports and versioned migrations.

Future improvements should address the known v1 limitations: spurious `EDIT_EDIT` conflicts after more than 64 sequential edits, per-record version vectors, and broader work-alias re-key propagation to devices that initially held neither colliding file.

[No sources needed since this section summarizes without analyzing new files]

## Appendices

### Schema version index

| Version | Export file | Key distinguishing column |
|---|---|---|
| 1 | `1.json` | Initial install, account, device, cursor, file, outbox, record state, resolution, conflict, session, and upload tables. |
| 2 | `2.json` | Adds `ack_metadata_json` to `drive_outbox`. |
| 3 | `3.json` | Adds remote operation, sequence, ancestry, and resolution-reference fields to `drive_conflict`. |
| 4 | `4.json` | Adds `upload_selection_at` and `auto_selected` for upload picker confirmation. |
| 5 | `5.json` | Adds `held` to `drive_record_state`. |
| 6 | `6.json` | Adds `version_hlc` for verified authoring clocks. |
| 7 | `7.json` | Final explicit-migration baseline for current Room declaration. |
| 8 | `8.json` | Auto-migrated view including pending-switch and upload-selection columns. |

**Section sources**
- [1.json:1-787](file://app/schemas/com.chmouel.liseur.drive.DriveSyncDatabase/1.json#L1-L787)
- [8.json:1-846](file://app/schemas/com.chmouel.liseur.drive.DriveSyncDatabase/8.json#L1-L846)