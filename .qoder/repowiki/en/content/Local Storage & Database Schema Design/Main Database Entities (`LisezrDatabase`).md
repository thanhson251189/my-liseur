# Main Database Entities (`LisezrDatabase`)

<cite>
**Referenced Files in This Document**
- [Book.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/Book.kt)
- [BookAnnotation.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookAnnotation.kt)
- [BookMetadata.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookMetadata.kt)
- [BookReadingMode.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookReadingMode.kt)
- [BookScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookScreen.kt)
- [BookTypography.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookTypography.kt)
- [FurthestPosition.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/FurthestPosition.kt)
- [ReadingProgress.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/ReadingProgress.kt)
- [ReadingSession.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/ReadingSession.kt)
- [GlossaryEntry.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/GlossaryEntry.kt)
- [WorkIdentity.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/WorkIdentity.kt)
- [SyncPeerState.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SyncPeerState.kt)
- [VocabularySync.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/VocabularySync.kt)
- [UploadRefusal.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/UploadRefusal.kt)
- [AnnotationSync.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/AnnotationSync.kt)
- [LiseurDatabase.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt)
- [ReadingStateMerge.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt)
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

The `com.chmouel.liseur.data.db` package stores the main reading library and its synchronization state for Lisezr. At the center is Room's `LiseurDatabase`, currently schema version 91, whose entity list contains every persisted book, position, session, annotation, typography override, vocabulary review staging area, per-peer sync contract, upload refusal, glossary entry, work identity, and fingerprint row.

Two design concerns dominate this data model:

- **Permanence versus locality.** The `url` column on each book is declared the permanent identity — a local file URL or a `calibre:<uuid>` server identifier that survives re-downloads, removals, imports, and work remapping. A separate `localUri` points only to a file the app can open locally; it is filled when a download completes and cleared when a copy is removed. Because `reading_progress`, `annotations`, `reading_sessions`, and several sync rows are keyed by `url`, reusing the file URL as the identity would lose reader progress whenever a book moved between storage locations.
- **Versioned reconciliation rather than wall-clock comparison.** `reading_progress` keeps independent revision counters (`localRevision`, `ackedRevision`, `positionRevision`, `statusRevision`, `statusRetiredRevision`), the last mutually agreed state in `agreedLocatorJson` / `agreedProgression` / `agreedStatus`, and an explicit `finishedOverride` so a manually marked-unread book cannot be accidentally finished again. Remote agreement history lives beside the row itself in `sync_peer_state`, precisely because one device can hold positions agreed with more than one partner.

This document describes the tables listed in the objective, their Room annotations and indices, field types with SQLite affinity, nullability, defaults, indexes, and foreign-key relationships. It also notes representative query patterns exposed through DAOs and explains how the persistence layer crosses into the domain merge contract in `domain/ReadingStateMerge.kt`.

## Project Structure

All entities referenced here live under `com.chmouel.liseur.data.db`. `LisezrDatabase` owns the version, migration policy, and DAO accessors. Domain enums and merge functions live one level up under `com.chmouel.liseur.domain`, where reading status decisions are centralized instead of scattered across callers.

```mermaid
graph TB
    Database["LiseurDatabase<br/>Room @Database, version 91"]
    Library["books"]
    Progress["reading_progress"]
    PeerState["sync_peer_state"]
    Furthest["furthest_position / peak_delivery"]
    Sessions["reading_sessions"]
    Annotations["annotations"]
    MetadataRows["book_metadata"]
    Typography["book_typography"]
    Screen["book_screen"]
    Mode["book_reading_mode"]
    Glossary["translation_glossary"]
    WorkAlias["work_alias / work_ambiguity"]
    Fingerprint["book_fingerprint"]
    Refusals["upload_refusal"]
    AnnotationSync["annotation_sync"]
    VocabularyWord["vocabulary_word_sync"]
    VocabularyReview["vocabulary_review_sync"]
    VocabularyStaged["vocabulary_staged_review"]

    Database --> Library
    Database --> Progress
    Database --> PeerState
    Database --> Furthest
    Database --> Sessions
    Database --> Annotations
    Database --> MetadataRows
    Database --> Typography
    Database --> Screen
    Database --> Mode
    Database --> Glossary
    Database --> WorkAlias
    Database --> Fingerprint
    Database --> Refusals
    Database --> AnnotationSync
    Database --> VocabularyWord
    Database --> VocabularyReview
    Database --> VocabularyStaged
```

**Diagram sources**
- [LiseurDatabase.kt:24-70](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt#L24-L70)

**Section sources**
- [LiseurDatabase.kt:24-70](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt#L24-L70)

## Core Components

### `books` — the persistent library record

| Aspect | Value |
|---|---|
| Table name | `books` |
| Room type | `@Entity(tableName = "books", indices = [...])` |
| Generated primary key | `id` — `Long`, auto-incremented |
| Permanent identity | `url` — `TEXT`, unique index |
| Primary index | `Index(value = ["url"], unique = true)` |
| Secondary indexes | `series_name`, `remote_uuid + browse_server_id`, `catalog_missing_since` |

Fields most relevant to identity and permanence:

| Kotlin field | SQL column | Type | Nullable | Default | Notes |
|---|---|---|---|---|---|
| `id` | `id` | INTEGER | No | Auto-generated surrogate | Never used to match books across devices. |
| `url` | `url` | TEXT | No | None | Permanent identity: local file URL or `calibre:<uuid>`; never duplicated. |
| `title` | `title` | TEXT | No | None | Display title. |
| `author` | `author` | TEXT | Yes | `null` | Display author. |
| `coverPath` | `cover_path` | TEXT | Yes | `null` | Local cover path. |
| `source` | `source` | TEXT | Yes | `null` | Tree URL for library folders; `null` for individually imported files. |
| `addedAt` | `added_at` | INTEGER | No | None | Epoch milliseconds. |
| `lastOpenedAt` | `last_opened_at` | INTEGER | Yes | `null` | Epoch milliseconds. |
| `localUri` | `local_uri` | TEXT | Yes | `null` | App-ownable URI for downloaded or re-picked documents; cleared on remove. |
| `remoteUuid` | `remote_uuid` | TEXT | Yes | `null` | Server-side identifier. |
| `linkGeneration` | `link_generation` | INTEGER | No | `0` | Counts clears of `remote_uuid`; prevents older catalog responses from replacing newer links. |
| `browseServerId` | `browse_server_id` | INTEGER | Yes | `null` | Connection supplying this catalog row; `null` for the main server. |
| `remoteBookId` | `remote_book_id` | INTEGER | Yes | `null` | Catalog-level remote identifier. |
| `coverUrl` | `cover_url` | TEXT | Yes | `null` | Network cover. |
| `downloadHref` | `download_href` | TEXT | Yes | `null` | Direct format URL. |
| `downloadFormats` | `download_formats` | TEXT | Yes | `null` | Serialized `DownloadFormats` string when multiple formats exist. |
| `downloadState` | `download_state` | TEXT | No | `DOWNLOADED` | Enum mapped to strings: `REMOTE`, `QUEUED`, `DOWNLOADING`, `DOWNLOADED`, `FAILED`. |
| `remoteUpdatedAt` | `remote_updated_at` | INTEGER | Yes | `null` | Server timestamp for display. |
| `downloadedAt` | `downloaded_at` | INTEGER | Yes | `null` | Epoch milliseconds. |
| `fileModifiedAt` | `file_modified_at` | INTEGER | Yes | `null` | File modification timestamp. |
| `workId` | `work_id` | TEXT | Yes | `null` | EPUB identifier or title+author fallback. |
| `identityAuthor` | `identity_author` | TEXT | Yes | `null` | Author used for `work_id`, before display normalization; empty means no author, `null` means legacy. |
| `finishedAt` | `finished_at` | INTEGER | Yes | `null` | When marked read by hand or completion. |
| `archivedAt` | `archived_at` | INTEGER | Yes | `null` | Off-shelf but still synced and holding place. |
| `remotePageCount` | `remote_page_count` | INTEGER | Yes | `null` | Server-counted pages; `null` for local books. |
| `sizeBytes` | `size_bytes` | INTEGER | Yes | `null` | Catalog claim; not trusted for sums without validation. |
| `seriesName` | `series_name` | TEXT | Yes | `null` | Effective series name used for shelf grouping. |
| `seriesIndex` | `series_index` | REAL | Yes | `null` | Numeric order inside the effective series. |
| `fileSeriesName` / `fileSeriesIndex` | `file_series_name`, `file_series_index` | TEXT / REAL | Yes | `null` | Book's own metadata, kept separately from the effective value. |
| `seriesId` | `series_id` | TEXT | Yes | `null` | Server-only series identifier (Komga). Not used for grouping. |
| `seriesChecked` | `series_checked` | INTEGER | No | `false` | Whether the file has already been scanned for series metadata. |
| `fileMetadataChecked` | `file_metadata_checked` | INTEGER | No | `false` | Whether file metadata was successfully read once. |
| Catalog-derived series fields | `catalog_series_name`, `catalog_series_index`, `catalog_folder_id`, `catalog_series_source` | TEXT / DOUBLE / STRING | Yes | `null` | Series origin and source tier. |
| User-series fields | `user_series_name`, `user_series_index`, `series_overridden`, `user_series_updated_at`, `series_claim_pending`, `series_claim_reset`, `personal_series_updated_at` | Various | Yes / No | `false` / `null` / `false` | Personal filing and unacknowledged claims. |

An important invariant is documented directly above the class: `url` is the stable identity while `localUri` is mutable storage attachment. Reuse of the same file URL as the identity would break reading history because `reading_progress` uses `book_url` as its key.

#### Sample `books` rows

| id | url | title | download_state | remote_uuid | series_name | series_index | local_uri | downloaded_at | archived_at |
|---|---|---|---|---|---|---|---|---|---|
| 1 | `content://downloads/book.epub` | *A Local Story* | DOWNLOADED | null | null | null | `content://downloads/book.epub` | 1700000000000 | null |
| 2 | `calibre:7f3a9e12-cc24-4b90-b1c4-ae8d08f50117` | *Server Novel* | REMOTE | `7f3a9e12-...` | *Drama Quartet* | 2 | null | null | null |
| 3 | `calibre:7f3a9e12-cc24-4b90-b1c4-ae8d08f50117` | *Server Novel* | DOWNLOADED | `7f3a9e12-...` | *Drama Quartet* | 2 | `file:///data/.../downloaded.epub` | 1700003600000 | null |
| 4 | `calibre:7f3a9e12-cc24-4b90-b1c4-ae8d08f50117` | *Server Novel* | DOWNLOADED | null | *Drama Quartet* | 2 | null | 1700003600000 | null |

Row 4 shows the intended post-removal shape: `localUri` is cleared while `url` remains, so `reading_progress` for that URL is preserved. Row 2 → 3 illustrates a successful catalog-to-device transfer filling `localUri` and setting `downloadState = DOWNLOADED`.

#### Query pattern: listing books with join order

Because `series_name` drives grouping rather than `seriesId`, queries must select the effective columns first and only use `catalog_*` or `file_*` variants when needed. The canonical ordering typically joins the table against related metadata after choosing the active series value, reads `series_overridden` before accepting a server-provided name, and filters by `url` when joining back into other tables rather than by `id`.

**Section sources**
- [Book.kt:29-188](file://app/src/main/kotlin/com/chmouel/liseur/data/db/Book.kt#L29-L188)
- [Book.kt:1-28](file://app/src/main/kotlin/com/chmouel/liseur/data/db/Book.kt#L1-L28)

### `BookAnnotation` — selection anchor plus text body

| Aspect | Value |
|---|---|
| Table name | `annotations` |
| Primary key | `id` — `String`, the application-defined mark identifier |
| Keyed by | `book_id`, which is a `books.url` value |
| Indexes | `Index("book_id")` and composite `Index(value = ["book_id", "id"])` |

| Field | SQL column | Type | Nullable | Default | Affinity | Notes |
|---|---|---|---|---|---|---|
| `id` | `id` | TEXT | No | None | TEXT | Persistent mark identity; used by `annotation_sync`. |
| `bookId` | `book_id` | TEXT | No | None | TEXT | Permanent `books.url`; survives file moves. |
| `kind` | `kind` | TEXT | No | None | TEXT | `HIGHLIGHT`, `NOTE`, `BOOK_NOTE`, `BOOKMARK`. |
| `locatorJson` | `locator_json` | TEXT | No | None | TEXT | Selection anchor. |
| `text` | `text` | TEXT | Yes | `null` | TEXT | Passage for notebook and export. |
| `note` | `note` | TEXT | Yes | `null` | TEXT | Reader-written note body. |
| `tint` | `tint` | TEXT | Yes | `null` | TEXT | Highlight color. |
| `chapter` | `chapter` | TEXT | Yes | `null` | TEXT | Chapter title at creation time. |
| `position` | `position` | INTEGER | Yes | `null` | INTEGER | Page number shown offline. |
| `totalProgression` | `total_progression` | REAL | Yes | `null` | REAL | Position relative to total length. |
| `createdAt` | `created_at` | INTEGER | No | None | INTEGER | Creation epoch milliseconds. |
| `noteCreatedAt` | `note_created_at` | INTEGER | Yes | `null` | INTEGER | Note body creation. |
| `noteUpdatedAt` | `note_updated_at` | INTEGER | Yes | `null` | INTEGER | Note body change in microseconds. |
| `updatedAt` | `updated_at` | INTEGER | No | `0` | INTEGER | Last edit in microseconds; sent verbatim as `client_ts`. |

Because marks are joined to `books.url`, `BookAnnotationDao.observeLibraryNotes()` performs a `LEFT JOIN` with `books b ON b.url = a.book_id` and excludes bookmarks from the unified note list. Backup pagination uses `(book_id, id) > (:lastBook, :lastId)`. Reparenting is done through `moveBook(from, to)`.

```mermaid
erDiagram
    BOOKS {
        long id PK
        string url UK
        string title
        text local_uri
        text remote_uuid
        text series_name
        double series_index
    }
    ANNOTATIONS {
        string id PK
        string book_id FK
        string kind
        text locator_json
        text text
        text note
        int position
        datetime created_at
        datetime updated_at
    }
    BOOKS ||--o{ ANNOTATIONS : "identified by url"
```

**Diagram sources**
- [Book.kt:29-68](file://app/src/main/kotlin/com/chmouel/liseur/data/db/Book.kt#L29-L68)
- [BookAnnotation.kt:25-48](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookAnnotation.kt#L25-L48)

**Section sources**
- [BookAnnotation.kt:19-184](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookAnnotation.kt#L19-L184)

### Per-book overrides

#### `book_metadata`

| Aspect | Value |
|---|---|
| Table name | `book_metadata` |
| Composite primary key | `book_url`, `source` |
| Foreign key | `book_url → books.url` with `CASCADE` delete |
| Row meaning | One source of detailed metadata per book, such as `file` and `catalog` |

Most columns store JSON arrays or objects as TEXT, including `publishers`, `imprints`, `languages`, `subjects`, `contributors`, and `identifiers`. List-valued fields are `null` when empty; the DAO exposes `encode` and `strings` helpers. Boolean and numeric columns use INTEGER affinity for page counts and file sizes, but JSON content is always serialized TEXT.

Foreign-key cascading ensures removing a book also removes both its `file` and `catalog` metadata entries. There are no additional indexes beyond the primary key, because lookups run through `book_url`.

#### `book_reading_mode`

| Aspect | Value |
|---|---|
| Table name | `book_reading_mode` |
| Primary key | `book_url` |
| Columns | `scroll` — BOOLEAN |

No row means “follow the app-wide setting”; a row records only a deliberate per-book exception. The accessor returns the local `scroll` value if present, otherwise the global default.

#### `book_screen`

| Aspect | Value |
|---|---|
| Table name | `book_screen` |
| Primary key | `book_url` |
| Columns | `keep_screen_on` — BOOLEAN |

Same null-overrides-global pattern as reading mode.

#### `book_typography`

| Aspect | Value |
|---|---|
| Table name | `book_typography` |
| Primary key | `book_url` |
| Columns | `font`, `fontSize`, `lineHeight`, `pageMargins`, `topMargin`, `bottomMargin`, `syncVerticalMargins` |

Font size and margins have REAL affinity; line height and vertical-margin flags may be nullable. Storing the raw font identifier instead of a resolved instance allows an imported font to be reattached later. An embedded derivation helper writes sanitized values so malformed preferences cannot create rows that crash on next open.

```mermaid
classDiagram
    class Book {
        +long id
        +string url
        +string title
        +string localUri
        +string remoteUuid
        +string seriesName
        +double seriesIndex
    }
    class BookMetadata {
        +string bookUrl
        +string source
        +string subtitle
        +string description
        +string publishers
        +string languages
        +int pageCount
    }
    class BookReadingMode {
        +string bookUrl
        +boolean scroll
    }
    class BookScreen {
        +string bookUrl
        +boolean keepScreenOn
    }
    class BookTypography {
        +string bookUrl
        +string font
        +double fontSize
        +double lineHeight
        +double pageMargins
    }
    Book ||--o{ BookMetadata : "per source"
    Book ||--o| BookReadingMode : "override"
    Book ||--o| BookScreen : "override"
    Book ||--o| BookTypography : "override"
```

**Diagram sources**
- [Book.kt:29-188](file://app/src/main/kotlin/com/chmouel/liseur/data/db/Book.kt#L29-L188)
- [BookMetadata.kt:24-44](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookMetadata.kt#L24-L44)
- [BookReadingMode.kt:20-31](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookReadingMode.kt#L20-L31)
- [BookScreen.kt:20-31](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookScreen.kt#L20-L31)
- [BookTypography.kt:27-40](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookTypography.kt#L27-L40)

**Section sources**
- [BookMetadata.kt:24-212](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookMetadata.kt#L24-L212)
- [BookReadingMode.kt:1-44](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookReadingMode.kt#L1-L44)
- [BookScreen.kt:1-44](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookScreen.kt#L1-L44)
- [BookTypography.kt:1-115](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookTypography.kt#L1-L115)

### `furthest_position` and `peak_delivery` — baseline comparison records

`FurthestPosition` is deliberately excluded from current-position reconciliation: it captures historical observations of how far a peer has gone, identified by `peer_id`, `work_id`, `edition`, and `origin`. Its composite key includes all four columns; none of them participate in deciding which position wins.

| Field | Column | Type | Nullable | Default | Affinity | Purpose |
|---|---|---|---|---|---|---|
| `peerId` | `peer_id` | TEXT | No | None | TEXT | Identity of observing device. |
| `workId` | `work_id` | TEXT | No | None | TEXT | Canonical work identifier. |
| `edition` | `edition` | TEXT | No | None | TEXT | Edition boundary. |
| `origin` | `origin` | TEXT | No | None | TEXT | Retained operation ID; empty for generated entries. |
| `progression` | `progression` | REAL | No | None | REAL | Highest progression seen. |
| `seq` | `seq` | INTEGER | No | None | INTEGER | Ordering sequence. |
| `payload` | `payload` | TEXT | No | None | TEXT | Original payload. |

A guard in `observe(row)` skips non-finite or out-of-range progressions before comparing with existing observations, then inserts only if it strictly advances progression or carries a smaller sequence for equal progression. Deletion supports dropping everything below a floor or under a particular origin, and rekeying supports account migrations.

`PeakDelivery` records acknowledgement of a locally authored peak and binds to `reading_progress.book_url` with cascade delete.

| Field | Column | Type | Nullable | Default | Affinity | Purpose |
|---|---|---|---|---|---|---|
| `peerId` | `peer_id` | TEXT | No | None | TEXT | Origin device. |
| `bookUrl` | `book_url` | TEXT | No | None | TEXT | Binds to `reading_progress.book_url`. |
| `workId` | `work_id` | TEXT | No | None | TEXT | Canonical work identifier. |
| `revision` | `revision` | INTEGER | No | None | INTEGER | Associated progress revision. |
| `acknowledged` | `acknowledged` | BOOLEAN | No | `false` | INTEGER | Server confirmation. |
| `sentOp` | `sent_op` | TEXT | Yes | `null` | TEXT | Exact bytes for retry. |

An index on `book_url` accelerates delivery lookup. Peak data is dropped when the owning progress row disappears.

**Section sources**
- [FurthestPosition.kt:11-116](file://app/src/main/kotlin/com/chmouel/liseur/data/db/FurthestPosition.kt#L11-L116)

### `reading_progress` — per-book position, coverage, status, and timestamps

| Aspect | Value |
|---|---|
| Table name | `reading_progress` |
| Primary key | `book_url` — TEXT |
| Locator representation | `locator_json` — TEXT containing a serialized Readium Locator |

This row is the single authoritative location for a device, but reconciliation depends on columns kept solely for peer reasoning:

| Field | Column | Type | Nullable | Default | Affinity | Meaning |
|---|---|---|---|---|---|---|
| `bookUrl` | `book_url` | TEXT | No | None | TEXT | Same `books.url`. |
| `locatorJson` | `locator_json` | TEXT | No | None | TEXT | Saved passage locator. |
| `totalProgression` | `total_progression` | REAL | No | None | REAL | Progress through the full narrative. |
| `readingSpeed` | `reading_speed` | REAL | Yes | `null` | REAL | Legacy v1 pace; retained for history. |
| `readingSecondsPerPosition` | `reading_seconds_per_position` | REAL | Yes | `null` | REAL | Current paced reading speed. |
| `readingPaceSamples` | `reading_pace_samples` | INTEGER | No | `0` | INTEGER | Pace evidence count. |
| `readingPaceElapsedMs` | `reading_pace_elapsed_ms` | INTEGER | No | `0` | INTEGER | Accumulated pace evidence. |
| `readingPaceEvidence` | `reading_pace_evidence` | REAL | No | `0.0` | REAL | Numerical pace evidence. |
| `updatedAt` | `updated_at` | INTEGER | No | None | INTEGER | Last write on this device. |
| `readAt` | `read_at` | INTEGER | Yes | `null` | INTEGER | When the actual reading happened. |
| `status` | `status` | TEXT | Yes | `null` | TEXT | Kobo-style status. |
| `syncedAt` | `synced_at` | INTEGER | Yes | `null` | INTEGER | Last mutual agreement time. |
| `localRevision` | `local_revision` | INTEGER | No | `0` | INTEGER | Genuine local writes only. |
| `ackedRevision` | `acked_revision` | INTEGER | No | `0` | INTEGER | Revision confirmed by server. |
| `agreedLocatorJson` | `agreed_locator_json` | TEXT | Yes | `null` | TEXT | Last agreed position. |
| `agreedProgression` | `agreed_progression` | REAL | Yes | `null` | REAL | Last agreed progression. |
| `agreedStatus` | `agreed_status` | TEXT | Yes | `null` | TEXT | Last agreed status. |
| `agreedAccount` | `agreed_account` | TEXT | Yes | `null` | TEXT | Account responsible for the baseline. |
| `pendingProgression` | `pending_progression` | REAL | Yes | `null` | REAL | Unsolved peer-reported position. |
| `pendingLocatorJson` | `pending_locator_json` | TEXT | Yes | `null` | TEXT | Locator accompanying pending position. |
| `pendingStatus` | `pending_status` | TEXT | Yes | `null` | TEXT | Pending peer status. |
| `pendingUpdatedAt` | `pending_updated_at` | INTEGER | Yes | `null` | INTEGER | Pending peer timestamp. |
| `pendingAccount` | `pending_account` | TEXT | Yes | `null` | TEXT | Reporting account. |
| `ownerAccount` | `owner_account` | TEXT | Yes | `null` | TEXT | Last agreeing account; provenance. |
| `remoteUpdatedAt` | `remote_updated_at` | INTEGER | Yes | `null` | INTEGER | Server timestamp for display. |
| `finishedOverride` | `finished_override` | INTEGER | No | `0` | INTEGER | Ordinal of `FinishedOverride`. |
| `statusRevision` | `status_revision` | INTEGER | No | `0` | INTEGER | Changed only on explicit status changes. |
| `positionRevision` | `position_revision` | INTEGER | No | `0` | INTEGER | Changed only when the saved passage changes. |
| `lastMoveRevision` | `last_move_revision` | INTEGER | Yes | `null` | INTEGER | Revision of the last genuine movement. |
| Peak columns | `peakProgression`, `peakLocator`, `peakRevision`, `peakAt`, `peakEdition` | REAL / TEXT / INTEGER | Yes | `null` | REAL / TEXT / INTEGER | Historical peak, decoupled from current position. |
| `unreadResetRevision` | `unread_reset_revision` | INTEGER | Yes | `null` | INTEGER | Unread-mark revision surviving reading. |
| `coverage` | `coverage` | TEXT | Yes | `null` | TEXT | `full` / `partial` / unknown. |
| `peakCoverage` | `peak_coverage` | TEXT | Yes | `null` | TEXT | Coverage for the peak only. |
| `statusRetiredRevision` | `status_retired_revision` | INTEGER | No | `0` | INTEGER | Monotonic retirement bound. |

Computed properties include `isDirty` (`localRevision > ackedRevision`), `statusRetired`, `hasPending`, `narrativeCoverage`, `partialCoverage`, `peakNarrativeCoverage`, and `hasSavedPlace`. The companion method treats either a non-empty locator or a non-null total progression as having saved progress.

A crucial architectural consequence follows from the key design: **`reading_progress` is keyed by URL**. Therefore, the file URL must not become the row identity. A `content://` or `file://` URL can be invalidated by system cleanup, moved by backup software, or differ between restored and freshly downloaded copies. Using it as the stable key would lose `readingProgress`, `annotations`, `reading_sessions`, and related per-book state whenever the OS changed the actual storage path.

Another necessary detail is why `book.localUri` is cleared during removal rather than the row deleted entirely. Clearing `localUri` releases the openable file handle while preserving `url`. That lets readers see their place after deleting the local copy, keeps library lists consistent while syncing, and preserves cross-device state that should only disappear when the reader explicitly removes the book from the sync identity.

```mermaid
flowchart TD
    Start(["Read progress"]) --> Locate["Find row by book_url"]
    Locate --> HasLocator{"Non-null and valid\nlocator or progression?"}
    HasLocator -->|Yes| Derived["Derive ReadingStatus"]
    HasLocator -->|No| Ready["READY_TO_READ"]
    Derived --> Override{"Explicit FinishedOverride?"}
    Override -->|FINISHED| Finish["FINISHED"]
    Override -->|UNREAD| ToRead["READY_TO_READ"]
    Override -->|WANT_TO_READ| Want["WANT_TO_READ"]
    Override -->|READING| Active["READING"]
    Override -->|PAUSED| Paused["PAUSED"]
    Override -->|DID_NOT_FINISH| Abandoned["DID_NOT_FINISH"]
    Override -->|NONE| Compare["Compare progression with threshold"]
    Compare --> Partial{"Partial coverage?"}
    Partial -->|Yes| Reading["READING"]
    Partial -->|No| Threshold{">= FINISHED_PROGRESSION?"}
    Threshold -->|Yes| Finish
    Threshold -->|No| Reading
```

**Diagram sources**
- [ReadingProgress.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/db/ReadingProgress.kt#L1-L200)
- [ReadingStateMerge.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L1-L200)

**Section sources**
- [ReadingProgress.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/db/ReadingProgress.kt#L1-L200)

### `reading_sessions` — clocked reading stretches

| Aspect | Value |
|---|---|
| Table name | `reading_sessions` |
| Primary key | `id` — INTEGER, auto-incremented |
| Unique constraint | `remote_session_id` |
| Indexes | `book_url`, `started_at` |

| Field | Column | Type | Nullable | Default | Affinity | Notes |
|---|---|---|---|---|---|---|
| `id` | `id` | INTEGER | No | Auto | INTEGER | Internal sequence. |
| `bookUrl` | `book_url` | TEXT | No | None | TEXT | Permanent book identity. |
| `startedAt` | `started_at` | INTEGER | No | None | INTEGER | Session start. |
| `endedAt` | `ended_at` | INTEGER | Yes | `null` | INTEGER | Closed sessions. |
| `lastCheckpointAt` | `last_checkpoint_at` | INTEGER | No | None | INTEGER | Last safely persisted moment. |
| `durationMs` | `duration_ms` | INTEGER | No | `0` | INTEGER | Android monotonic clock; immune to wall-clock correction. |
| `startProgression` | `start_progression` | REAL | Yes | `null` | REAL | Fractional chapter position. |
| `endProgression` | `end_progression` | REAL | Yes | `null` | REAL | Final fractional position. |
| `idleMs` | `idle_ms` | INTEGER | Yes | `null` | INTEGER | Non-reading time computed at close. |
| `uploadedAt` | `uploaded_at` | INTEGER | Yes | `null` | INTEGER | Sync server acceptance. |
| `legacyEvidenceUnknown` | `legacy_evidence_unknown` | INTEGER | No | `false` | INTEGER | Pre-migration uncertainty flag. |
| `importedAt` | `imported_at` | INTEGER | Yes | `null` | INTEGER | Backup restore marker; not uploaded. |
| `remoteSessionId` | `remote_session_id` | TEXT | Yes | `null` | TEXT | Cross-device identity; assigned once when null. |
| `originDeviceId` | `origin_device_id` | TEXT | Yes | `null` | TEXT | Pull origin; `null` means local. |

The DAO distinguishes open and closed sessions through `endedAt`. Checkpoint updates use `MAX(duration_ms, ...)` and `MAX(last_checkpoint_at, ...)` so retries and stale checkpoints never reduce totals, and `COALESCE` protects earlier unknown progression fields. Closed sessions are intentionally excluded from further checkpoint writes. Eligibility for cross-device upload requires both progression endpoints to be populated.

**Section sources**
- [ReadingSession.kt:12-353](file://app/src/main/kotlin/com/chmouel/liseur/data/db/ReadingSession.kt#L12-L353)

### `translation_glossary` — per-book translation terms

| Aspect | Value |
|---|---|
| Table name | `translation_glossary` |
| Primary key | `id` — INTEGER, auto-incremented |
| Index | `book_url` |

| Field | Column | Type | Nullable | Default | Affinity | Notes |
|---|---|---|---|---|---|---|
| `id` | `id` | INTEGER | No | Auto | INTEGER | Identifier. |
| `bookUrl` | `book_url` | TEXT | No | None | TEXT | Scoped to one book. |
| `term` | `term` | TEXT | No | None | TEXT | Word searched in book text. |
| `aliases` | `aliases` | TEXT | No | `""` | TEXT | Comma-separated alternatives. |
| `translation` | `translation` | TEXT | No | `""` | TEXT | Suggested translation. |
| `note` | `note` | TEXT | No | `""` | TEXT | Character or term note. |
| `target` | `target` | TEXT | No | `""` | TEXT | Target language tag. |
| `enabled` | `enabled` | BOOLEAN | No | `true` | INTEGER | Quick toggle. |
| `updatedAt` | `updated_at` | INTEGER | No | None | INTEGER | Modification time. |

Entries are backed up with highlights but are explicitly not synchronized, so they remain local even when translations travel elsewhere. Ordered retrieval ignores case using `COLLATE NOCASE`.

**Section sources**
- [GlossaryEntry.kt:1-52](file://app/src/main/kotlin/com/chmouel/liseur/data/db/GlossaryEntry.kt#L1-L52)

### `work_alias`, `work_ambiguity`, and `book_fingerprint`

`work_alias` maps `book_url` to a server's `work_id` per peer:

| Field | Column | Type | Nullable | Default | Affinity | Notes |
|---|---|---|---|---|---|---|
| `bookUrl` | `book_url` | TEXT | No | None | TEXT | Library identity. |
| `peerId` | `peer_id` | TEXT | No | None | TEXT | Account-bound. |
| `workId` | `work_id` | TEXT | No | None | TEXT | Server identifier. |
| `confidence` | `confidence` | TEXT | No | None | TEXT | `high`, `low`, or `rejected`. |
| `confirmed` | `confirmed` | BOOLEAN | No | `false` | INTEGER | Reader-approved match. |
| `seeded` | `seeded` | BOOLEAN | No | `false` | INTEGER | Server asked once. |
| `sourceSent` | `source_sent` | BOOLEAN | No | `false` | INTEGER | Catalog id transmitted. |
| `editionSha` | `edition_sha` | TEXT | Yes | `null` | TEXT | Resolving edition. |
| `annotationsReconciledAt` | `annotations_reconciled_at` | INTEGER | No | `0` | INTEGER | Last annotation reconciliation. |
| `furthestFloor` | `furthest_floor` | INTEGER | No | `0` | INTEGER | Peak history cutoff. |
| `resolvedAt` | `resolved_at` | INTEGER | No | None | INTEGER | Resolution timestamp. |

Composite primary key is `(book_url, peer_id)`, with an index on `(peer_id, work_id)`. Accessor properties compute `usable` and `awaitingAnswer`.

`work_ambiguity` is `(book_url, peer_id)` primary key, with `work_ids` stored as newline-separated candidates and `noticed_at`.

`book_fingerprint` holds `(book_url)` primary key, storing `sha256`, `partial_md5`, `file_size`, `file_modified_at`, and `computed_at`. Its purpose is explicitly to avoid putting expensive, cheap-to-recompute hash data into `books`, which could otherwise be silently overwritten during re-indexing. A join comparing `books.file_modified_at` to the cached fingerprint timestamp avoids unnecessary rehashing.

```mermaid
erDiagram
    BOOKS {
        long id PK
        string url PK
        text remote_uuid
        datetime file_modified_at
    }
    WORK_ALIAS {
        string book_url
        string peer_id
        string work_id
        boolean confirmed
        integer furthest_floor
    }
    WORK_AMBIGUITY {
        string book_url
        string peer_id
        string work_ids
    }
    BOOK_FINGERPRINT {
        string book_url PK
        string sha256
        string partial_md5
        long file_size
    }
    BOOKS ||--o| WORK_ALIAS : "maps to work per peer"
    BOOKS ||--o| WORK_AMBIGUITY : "unresolved match"
    BOOKS ||--|| BOOK_FINGERPRINT : "byte identity"
```

**Diagram sources**
- [WorkIdentity.kt:21-37](file://app/src/main/kotlin/com/chmouel/liseur/data/db/WorkIdentity.kt#L21-L37)
- [WorkIdentity.kt:41-104](file://app/src/main/kotlin/com/chmouel/liseur/data/db/WorkIdentity.kt#L41-L104)
- [WorkIdentity.kt:106-124](file://app/src/main/kotlin/com/chmouel/liseur/data/db/WorkIdentity.kt#L106-L124)

**Section sources**
- [WorkIdentity.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/db/WorkIdentity.kt#L1-L200)

### `sync_peer_state` — per-peer convergence state

`sync_peer_state` is the pair-wise memory that makes multi-server reconciliation possible. A single row per `(book_url, peer_id)` records what that specific partner has acknowledged and what is still awaiting settlement.

| Field | Column | Type | Nullable | Default | Affinity | Notes |
|---|---|---|---|---|---|---|
| `bookUrl` | `book_url` | TEXT | No | None | TEXT | Local book identity. |
| `peerId` | `peer_id` | TEXT | No | None | TEXT | Identifies the account; identical hosts with different accounts differ. |
| `ackedRevision` | `acked_revision` | INTEGER | No | `0` | INTEGER | Latest local progress acknowledged. |
| `ackedStatusRevision` | `acked_status_revision` | INTEGER | No | `0` | INTEGER | Latest explicit status acknowledged. |
| `pendingDrivePositionJson` | `pending_drive_position_json` | TEXT | Yes | `null` | TEXT | Drive-backed staged position. |
| `driveAgreedPositionFp` | `drive_agreed_position_fp` | TEXT | Yes | `null` | TEXT | Drive-agreed position fingerprint. |
| `driveAdoptedPositionFp` | `drive_adopted_position_fp` | TEXT | Yes | `null` | TEXT | Adopted drive position fingerprint. |
| `agreedLocatorJson` | `agreed_locator_json` | TEXT | Yes | `null` | TEXT | Last agreed locator. |
| `agreedProgression` | `agreed_progression` | REAL | Yes | `null` | REAL | Last agreed progression. |
| `agreedStatus` | `agreed_status` | TEXT | Yes | `null` | TEXT | Last agreed status. |
| `pendingProgression` | `pending_progression` | REAL | Yes | `null` | REAL | Partner-reported value. |
| `pendingLocatorJson` | `pending_locator_json` | TEXT | Yes | `null` | TEXT | Companion locator. |
| `pendingEditionSha` | `pending_edition_sha` | TEXT | Yes | `null` | TEXT | Companion edition hash. |
| `pendingStatus` | `pending_status` | TEXT | Yes | `null` | TEXT | Partner-reported status. |
| `pendingCoverage` | `pending_coverage` | TEXT | Yes | `null` | TEXT | Narrative coverage with position. |
| `pendingUpdatedAt` | `pending_updated_at` | INTEGER | Yes | `null` | INTEGER | Partner timestamp. |
| `pendingSeq` | `pending_seq` | INTEGER | Yes | `null` | INTEGER | Sequence guard. |
| `hasPending` | `has_pending` | BOOLEAN | No | `false` | INTEGER | Position/status pending marker. |
| `hasPendingStatus` | `has_pending_status` | BOOLEAN | No | `false` | INTEGER | Status act pending marker. |
| `pendingStatusChoice` | `pending_status_choice` | TEXT | Yes | `null` | TEXT | `ReadingStatusChoice` wire form. |
| `pendingStatusSeq` | `pending_status_seq` | INTEGER | Yes | `null` | INTEGER | Status sequence guard. |
| `pendingStatusUpdatedAt` | `pending_status_updated_at` | INTEGER | Yes | `null` | INTEGER | Status timestamp. |
| `statusSentOp` | `status_sent_op` | TEXT | Yes | `null` | TEXT | Unacknowledged status op bytes. |
| `statusSentRevision` | `status_sent_revision` | INTEGER | Yes | `null` | INTEGER | Associated status revision. |
| `remoteUpdatedAt` | `remote_updated_at` | INTEGER | Yes | `null` | INTEGER | Display-only partner timestamp. |
| `syncedAt` | `synced_at` | INTEGER | Yes | `null` | INTEGER | Last synchronization time. |
| `pendingHlc` | `pending_hlc` | TEXT | Yes | `null` | TEXT | Hybrid logical clock for convergence ordering. |
| `driveImportedResetRevision` | `drive_imported_reset_revision` | INTEGER | Yes | `null` | INTEGER | Imported reset baseline. |

The primary key is `(book_url, peer_id)`; there is additionally an index on `peer_id`. Helper methods return whether the local revision exceeds the acknowledged revision, whether a status choice is owed, and what the pending status act states. DAO `updatePending` performs an explicit `UPDATE` followed by insert logic within a single transaction, avoiding read-modify-write races with other partners’ acknowledgements.

**Section sources**
- [SyncPeerState.kt:14-619](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SyncPeerState.kt#L14-L619)
- [LiseurDatabase.kt:108-131](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt#L108-L131)

### `vocabulary_word_sync`, `vocabulary_review_sync`, and `vocabulary_staged_review`

These three tables implement a staged, peer-scoped vocabulary reconciliation pipeline:

| Table | Primary key | Additional index | Purpose |
|---|---|---|---|
| `vocabulary_word_sync` | `peer_id, language, normalized` | None | Per-word lifecycle, rev/generation, accepted vs pending payloads. |
| `vocabulary_review_sync` | `peer_id, review_id` | `(peer_id, local_review_id)` and `(peer_id, language, normalized)` | Immutable review events bound to a word generation. |
| `vocabulary_staged_review` | `peer_id, review_id` | `(peer_id, language, normalized)` | Temporary reviews buffered until their parent word arrives. |

Key word-sync states are encoded as TEXT: `SYNCED`, `LOCAL_DELETE_PENDING`, `DELETE_THEN_RESURRECT`, and `RESURRECT_PENDING`. Intent states are `UPSERT` or `DELETE`. Pending operations carry exact JSON along with sequence numbers, fingerprints, base payloads, refused fingerprints, and refusal reasons. Reviews are immutable and attach to `word_generation`; staged reviews are detached until the correct parent word lands.

**Section sources**
- [VocabularySync.kt:1-236](file://app/src/main/kotlin/com/chmouel/liseur/data/db/VocabularySync.kt#L1-L236)

### `upload_refusal` — durable upload feedback

| Aspect | Value |
|---|---|
| Table name | `upload_refusal` |
| Composite primary key | `book_url`, `account_key` |
| Foreign key | `book_url → books.url` with `CASCADE` |
| Index | `(account_key, seen_at)` |

| Field | Column | Type | Nullable | Default | Affinity | Notes |
|---|---|---|---|---|---|---|
| `bookUrl` | `book_url` | TEXT | No | None | TEXT | Library identity. |
| `accountKey` | `account_key` | TEXT | No | None | TEXT | Account-specific verdict. |
| `refusedAt` | `refused_at` | INTEGER | No | None | INTEGER | Verdict time. |
| `kind` | `kind` | TEXT | No | None | TEXT | `server_refused`, `too_large`, `file_unreadable`, or `unlinked`. |
| `reason` | `reason` | TEXT | Yes | `null` | TEXT | Sanitized server message. |
| `contentSha256` | `content_sha256` | TEXT | Yes | `null` | TEXT | Digest of submitted bytes; null for unreadable files. |
| `seenAt` | `seen_at` | INTEGER | Yes | `null` | INTEGER | When the reader was informed. |

Crucially, suppression depends on `contentSha256` matching the current file hash. Replacing a refused file with better bytes automatically invalidates the suppression, and `FILE_UNREADABLE` refuses nothing because there were no transmittable bytes. Refusals survive disconnects, account renaming, and reconnects, but they are scoped per account.

**Section sources**
- [UploadRefusal.kt:14-220](file://app/src/main/kotlin/com/chmouel/liseur/data/db/UploadRefusal.kt#L14-L220)

### `annotation_sync` — durable annotation reconciliation

| Aspect | Value |
|---|---|
| Table name | `annotation_sync` |
| Composite primary key | `id`, `peer_id` |
| Indexes | `book_id`, `work_id` |

| Field | Column | Type | Nullable | Default | Affinity | Notes |
|---|---|---|---|---|---|---|
| `id` | `id` | TEXT | No | None | TEXT | Annotation identity. |
| `peerId` | `peer_id` | TEXT | No | None | TEXT | Server scope. |
| `bookId` | `book_id` | TEXT | No | None | TEXT | Permanent book identity for cleanup. |
| `workId` | `work_id` | TEXT | No | None | TEXT | Scope for bulk reconciliation. |
| `rev` | `rev` | INTEGER | No | `0` | INTEGER | Last server confirmation. |
| `seq` | `seq` | INTEGER | No | `0` | INTEGER | Sequence guard. |
| `ackedFingerprint` | `acked_fingerprint` | TEXT | Yes | `null` | TEXT | Content hash of accepted payload. |
| `pendingKind` | `pending_kind` | TEXT | Yes | `null` | TEXT | `write` or `delete`. |
| `pendingJson` | `pending_json` | TEXT | Yes | `null` | TEXT | Exact request item; never reparsed. |
| `pendingRev` | `pending_rev` | INTEGER | No | `0` | INTEGER | Base or delete revision. |
| `pendingFingerprint` | `pending_fingerprint` | TEXT | Yes | `null` | TEXT | Pending content fingerprint. |
| `rejectedFingerprint` | `rejected_fingerprint` | TEXT | Yes | `null` | TEXT | Indefinitely failing payload. |
| `retryNotBefore` | `retry_not_before` | INTEGER | No | `0` | INTEGER | Backoff deadline. |

Because annotations are edited rather than replaced, the table compares what exists now against what the server confirmed, using `ackedFingerprint` to detect edits and the presence/absence of a live annotation to detect deletions. Replay always sends the verbatim `pendingJson` recorded when the request left the device.

**Section sources**
- [AnnotationSync.kt:1-159](file://app/src/main/kotlin/com/chmouel/liseur/data/db/AnnotationSync.kt#L1-L159)

## Architecture Overview

The persistence layer combines a stable identity model with explicit reconciliation state so that two independent reading histories can coexist and settle without guessing.

```mermaid
sequenceDiagram
    participant Reader as "Reader UI"
    participant ProgressDao as "ReadingProgressDao"
    participant ProgressRow as "reading_progress"
    participant PeerDao as "SyncPeerStateDao"
    participant PeerRow as "sync_peer_state"
    participant Merge as "ReadingStateMerge"

    Reader->>ProgressDao: Save book_url, locator, progression
    ProgressDao->>ProgressRow: INSERT OR UPDATE by book_url
    ProgressRow-->>ProgressDao: Acknowledge new local_revision
    ProgressDao->>PeerDao: Upsert peer pending state
    PeerDao->>PeerRow: Store progression, locator, seq, hlc
    PeerRow-->>PeerDao: Confirmed pairing
    ProgressDao->>Merge: Derive final ReadingStatus(progression, override, partialCoverage)
    Merge-->>ProgressDao: Decision applied through finished_override
```

**Diagram sources**
- [ReadingProgress.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/db/ReadingProgress.kt#L1-L200)
- [SyncPeerState.kt:14-180](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SyncPeerState.kt#L14-L180)
- [ReadingStateMerge.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L1-L200)

## Detailed Component Analysis

### Entity group relationships

```mermaid
erDiagram
    BOOKS {
        string url PK
        text local_uri
        text remote_uuid
        text series_name
    }
    BOOK_METADATA {
        string book_url FK
        string source PK
    }
    BOOK_TYPGRAPHY {
        string book_url PK
    }
    BOOK_SCREEN {
        string book_url PK
    }
    BOOK_READING_MODE {
        string book_url PK
    }
    READING_PROGRESS {
        string book_url PK
    }
    SYNC_PEER_STATE {
        string book_url
        string peer_id
    }
    BOOK_ANNOTATION {
        string id PK
        string book_id
    }
    FURTHEST_POSITION {
        string peer_id
        string work_id
        string edition
        string origin
    }
    PEAK_DELIVERY {
        string peer_id
        string book_url
        string work_id
    }
    READING_SESSIONS {
        string book_url
        text remote_session_id
    }
    ANNOTATION_SYNC {
        string id
        string peer_id
    }
    UPLOAD_REFUSAL {
        string book_url
        string account_key
    }
    WORK_ALIAS {
        string book_url
        string peer_id
    }
    GLOSSARY_ENTRY {
        string book_url
        string term
    }
    VOCAB_WORD_SYNC {
        string peer_id
        string language
        string normalized
    }
    VOCAB_REVIEW_SYNC {
        string peer_id
        string review_id
    }
    VOCAB_STAGED_REVIEW {
        string peer_id
        string review_id
    }
    BOOKS ||--o{ BOOK_METADATA : "one source per row"
    BOOKS ||--|| READING_PROGRESS : "by url"
    BOOKS ||--o{ BOOK_ANNOTATION : "by url"
    BOOKS ||--o{ READING_SESSIONS : "by url"
    BOOKS ||--o{ UPLOAD_REFUSAL : "cascade"
    BOOKS ||--o{ WORK_ALIAS : "per peer"
    BOOKS ||--o{ GLOSSARY_ENTRY : "per book"
    READING_PROGRESS ||--o{ PEAK_DELIVERY : "cascade"
    SYNC_PEER_STATE ||--o{ ANNOTATION_SYNC : "reconciliation scope"
    SYNC_PEER_STATE ||--o{ VOCAB_WORD_SYNC : "peers share a vocabulary graph"
```

**Diagram sources**
- [Book.kt:29-188](file://app/src/main/kotlin/com/chmouel/liseur/data/db/Book.kt#L29-L188)
- [ReadingProgress.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/db/ReadingProgress.kt#L1-L200)
- [SyncPeerState.kt:14-180](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SyncPeerState.kt#L14-L180)
- [AnnotationSync.kt:1-159](file://app/src/main/kotlin/com/chmouel/liseur/data/db/AnnotationSync.kt#L1-L159)
- [VocabularySync.kt:1-236](file://app/src/main/kotlin/com/chmouel/liseur/data/db/VocabularySync.kt#L1-L236)
- [UploadRefusal.kt:14-220](file://app/src/main/kotlin/com/chmouel/liseur/data/db/UploadRefusal.kt#L14-L220)
- [BookMetadata.kt:24-44](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookMetadata.kt#L24-L44)

### How DAO usage defines expected query shapes

Several DAOs show the repository’s preferred read patterns:

- **List and filter books by effective series** — use `series_name` rather than `seriesId`; apply `series_overridden` before accepting catalog or file values. Join metadata only after choosing the active columns so grouped shelves remain stable across catalog refreshes.
- **Update furthest positions** — call the DAO observer for a `(peer, work)` combination, skip non-finite or out-of-range progressions, compare `edition` and `origin`, then insert only when progression increases or sequence improves equality.
- **Save reading position** — write to `reading_progress` by `book_url`, increment `localRevision` on genuine local changes, and bump `positionRevision` only when the saved passage actually changed. Increment `statusRevision` only on explicit status transitions.
- **Close a reading session** — compute duration and idle time with monotonic timestamps; protect totals with `MAX` and set `endedAt` through `MAX(started_at, last_checkpoint_at, ...)`.
- **Back up or migrate annotations** — prefer `forBook(bookId)` for immediate exports and paginate with `(book_id, id)` pairs for large libraries; reparent marks through `moveBook` rather than rewriting individual rows.
- **Check upload eligibility** — join `upload_refusal` to `book_fingerprint` and reject rows whose `content_sha256` differs from the current `sha256`.

### Why `finished_override` matters for `reading_progress`

The domain contract states that a person marking a book unread leaves it at its last page; deriving status purely from position would therefore immediately reclassify it as finished. Storing `finished_override` as an ordinal over `FinishedOverride` breaks that loop. The `finished_at` column records when the person acted; `statusRevision` tracks subsequent explicit status changes; `statusRetiredRevision` bounds choices delivered before they reached peers. `ReadingStatus.forProgression` only applies when `FinishedOverride.NONE` is active, which is why sync can translate an automated decision back into `AUTOMATIC`.

### Cross-referencing the sync-convergence contract

`domain/ReadingStateMerge.kt` centralizes:

- `ReadingStatus`: `READY_TO_READ`, `READING`, `FINISHED`, `WANT_TO_READ`, `PAUSED`, `DID_NOT_FINISH`.
- `FinishedOverride`: `NONE`, `FINISHED`, `UNREAD`, `WANT_TO_READ`, `READING`, `PAUSED`, `DID_NOT_FINISH`.
- `readingStatusFor(progression, override, partialCoverage)` — the single place where a persisted position becomes a status.
- `ReadingStatusChoice` — wire spelling for liseur-sync acts, with mapping to `FinishedOverride`.
- `NarrativeCoverage` — `FULL` or `PARTIAL`, where a missing value means unknown.
- `ReadingState` and `ReadingBaseline` — the observable result and the last mutually agreed snapshot.
- `SyncDecision` — sealed outcome of comparing two sides.

The baseline concept is what makes sync-safe: comparing two raw positions cannot answer which side moved, but comparing each against the last agreement can. `reading_progress.agree*` columns plus `sync_peer_state.agreed*` and `pending*` columns together represent this contract at rest, while `pendingHlc` provides hybrid logical clock ordering for concurrent arrivals.

**Section sources**
- [ReadingStateMerge.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L1-L200)

## Dependency Analysis

### Logical dependencies between persisted concepts

```mermaid
graph LR
    Books["books.url"] --> Progress["reading_progress.book_url"]
    Books --> Annotation["annotations.book_id"]
    Books --> Session["reading_sessions.book_url"]
    Books --> Metadata["book_metadata.book_url"]
    Books --> Refusal["upload_refusal.book_url"]
    Progress --> Peak["peak_delivery.book_url"]
    Progress --> Furthest["furthest_position.work_id"]
    Annotation --> Sync["annotation_sync.id + peer_id"]
    Progress --> PeerState["sync_peer_state.book_url"]
    PeerState --> WordSync["vocabulary_word_sync.peer_id"]
    PeerState --> ReviewSync["vocabulary_review_sync.peer_id"]
    PeerState --> Staged["vocabulary_staged_review.peer_id"]
    WorkAlias["work_alias.book_url"] --> Books
    Fingerprint["book_fingerprint.book_url"] --> Books
```

**Diagram sources**
- [Book.kt:29-68](file://app/src/main/kotlin/com/chmouel/liseur/data/db/Book.kt#L29-L68)
- [ReadingProgress.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/db/ReadingProgress.kt#L1-L200)
- [FurthestPosition.kt:11-116](file://app/src/main/kotlin/com/chmouel/liseur/data/db/FurthestPosition.kt#L11-L116)
- [AnnotationSync.kt:1-159](file://app/src/main/kotlin/com/chmouel/liseur/data/db/AnnotationSync.kt#L1-L159)
- [WorkIdentity.kt:41-124](file://app/src/main/kotlin/com/chmouel/liseur/data/db/WorkIdentity.kt#L41-L124)
- [VocabularySync.kt:1-236](file://app/src/main/kotlin/com/chmouel/liseur/data/db/VocabularySync.kt#L1-L236)

### Coupling characteristics

| Relationship | Kind | Risk | Mitigation |
|---|---|---|---|
| `books.url` → `reading_progress.book_url` | Implicit via DAO parameter; no enforced foreign key | Losing a book without clearing progress is architecturally possible unless callers stay consistent. | Use DAOs that clear or forget associated rows, and rely on explicit deletion flows. |
| `books.url` → `book_metadata.book_url` | Enforced `CASCADE` | Safe; metadata follows the book. | None required. |
| `books.url` → `upload_refusal.book_url` | Enforced `CASCADE` | Safe; refusals follow the book. | None required. |
| `reading_progress.book_url` → `peak_delivery.book_url` | Enforced `CASCADE` | Safe. | None required. |
| `reading_progress` ↔ `sync_peer_state` | Shared `book_url` and `peer_id` semantics | Each side can drift if only one is updated. | Updated atomically during sync boundaries; `pendingHlc` coordinates arrival order. |
| `WorkAlias` ↔ `work_ambiguity` | Mutually exclusive interpretation of one identity problem | A bug could leave both populated. | DAOs clear ambiguity when resolution succeeds and guard by book generation. |
| `annotation_sync` ↔ `annotations` | Explicit by id; implicit ownership by book/work ids | Orphan agreements remain after manual deletion. | DAOs expose `forgetBook` and `missingForPeer` to find residual agreements. |

The most consequential coupling is indirect: many tables expect `book_url` to point at `books.url`, but only `book_metadata`, `upload_refusal`, and `peak_delivery` declare it explicitly. Callers must treat `url` removal as requiring synchronized cleanup of the remaining tables.

**Section sources**
- [BookMetadata.kt:24-44](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookMetadata.kt#L24-L44)
- [UploadRefusal.kt:14-25](file://app/src/main/kotlin/com/chmouel/liseur/data/db/UploadRefusal.kt#L14-L25)
- [FurthestPosition.kt:48-66](file://app/src/main/kotlin/com/chmouel/liseur/data/db/FurthestPosition.kt#L48-L66)
- [LiseurDatabase.kt:108-131](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt#L108-L131)

## Performance Considerations

- **Unique index on `books.url`** prevents accidental duplicate identities and makes library scans safe when the same URL is written repeatedly.
- **Composite index on `(book_id, id)` for `annotations`** optimizes paginated backup extraction and fast single-record retrieval.
- **Index on `sync_peer_state.peer_id`** accelerates scanning all outstanding agreements for one account or drive namespace.
- **Index on `(peer_id, work_id)` for `work_alias`** speeds alias discovery during work resolution.
- **Index on `book_url` for `book_fingerprint`**, combined with `file_modified_at` comparison in `observeFingerprints()`, avoids recomputing hashes for unchanged files.
- **SQLite affinities matter**: numeric comparisons and `MAX` checks in session checkpoints perform correctly only because durations, progressions, epochs, and revisions are stored under INTEGER or REAL affinity.
- **JSON storage has limits**: `book_metadata` arrays and `reading_progress` locators are readable but not indexed or sortable by SQLite. Large payloads increase sync sizes and should stay bounded through `MetadataSnapshot.bounded()` and similar validators.
- **Microsecond timestamps** for `annotations.updated_at` and `note_updated_at` improve deduplication accuracy but should not be assumed to beat system clock resets.
- **Avoid updating whole rows when one column suffices**; `setPosition` and some DAO mutations update exactly what needs changing so that replication fingerprints do not change unexpectedly.
- **Schema maintenance** relies on explicit migrations like `MIGRATION_84_85` and `MIGRATION_85_86`, plus automatic migrations from version 80 onward, rather than full rebuilds.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide

### A book loses its place after removing a downloaded file

Symptom: `localUri` becomes `null`, but the row still exists and its `url` stays intact.

Cause: This is intentional. The URL is the stable identity; `reading_progress` is keyed by URL. If the code had used the file URL as the row identity, a fresh download would produce a different path and erase history.

Resolution: Do not replace `url` with `localUri` when creating or migrating rows. Restore or re-download the file if opening is required, but the reading position should already be retrievable through `reading_progress.book_url`.

**Section sources**
- [Book.kt:35-55](file://app/src/main/kotlin/com/chmouel/liseur/data/db/Book.kt#L35-L55)

### A manually marked-unread book appears finished again

Symptom: The book sits at the last page and is relabeled finished.

Cause: Status derived only from position would classify any complete progress as finished.

Resolution: Verify `reading_progress.finished_override` is not `NONE`. The merge function in `domain/ReadingStateMerge.kt` only falls back to position when the override is `NONE`; explicit user intent takes precedence everywhere.

**Section sources**
- [ReadingProgress.kt:160-200](file://app/src/main/kotlin/com/chmouel/liseur/data/db/ReadingProgress.kt#L160-L200)
- [ReadingStateMerge.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L1-L200)

### Two devices disagree about who moved

Symptom: One device rereads chapter one and the other appears further ahead.

Cause: Comparing two raw positions only shows disagreement. Without a baseline, any return to earlier material looks like the other device advanced.

Resolution: Examine `agreedProgression`, `agreedStatus`, and `agreedLocatorJson` alongside `sync_peer_state`. Compare each device's position against the last agreement rather than against each other. Ensure `pendingSeq`, `pendingHlc`, and `statusSentRevision` are handled consistently during reconciliation.

**Section sources**
- [ReadingProgress.kt:80-160](file://app/src/main/kotlin/com/chmouel/liseur/data/db/ReadingProgress.kt#L80-L160)
- [SyncPeerState.kt:90-180](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SyncPeerState.kt#L90-L180)

### Annotation edits are lost after network interruption

Symptom: A note disappears or a deletion reappears.

Cause: Annotation requests whose response was lost must be replayed with exact original bytes. Recomputing the payload from the edited row would produce a different shape and bypass the server's byte-identical check.

Resolution: Confirm `annotation_sync.pendingKind`, `pendingJson`, and `pendingRev` describe the same in-flight request. Use `sameRequestAs(sent)` before applying acknowledgment responses.

**Section sources**
- [AnnotationSync.kt:14-110](file://app/src/main/kotlin/com/chmouel/liseur/data/db/AnnotationSync.kt#L14-L110)

### Upload prompt recurs endlessly

Symptom: The app keeps offering to send the same book.

Cause: Refusal suppression depends on `content_sha256` matching the current `sha256`. Either the digest mismatch indicates the underlying bytes changed, or `FILE_UNREADABLE` was recorded without bytes.

Resolution: Inspect `UploadRefusal.kind` and `seenAt`. For `SERVER_REFUSED` or `TOO_LARGE`, compare digests before offering again. For `FILE_UNREADABLE`, confirm the file is accessible, since that kind suppresses nothing. For `UNLINKED`, ensure `account_key` still refers to the current account.

**Section sources**
- [UploadRefusal.kt:14-220](file://app/src/main/kotlin/com/chmouel/liseur/data/db/UploadRefusal.kt#L14-L220)

### Session totals change after correcting device time

Symptom: A previously tall reading session gains or loses time.

Cause: `duration_ms` comes from Android's monotonic clock and is never recomputed from wall-clock seconds. Only `startedAt`, `lastCheckpointAt`, and `endedAt` use wall-clock timestamps.

Resolution: Expect total reading time to remain stable after timezone or clock corrections. Treat `endedAt` computation as the only time-sensitive session closure path.

**Section sources**
- [ReadingSession.kt:12-80](file://app/src/main/kotlin/com/chmouel/liseur/data/db/ReadingSession.kt#L12-L80)

## Conclusion

The main `LisezrDatabase` model separates what a book *is* from where its temporary file lives, making `url` the durable identity while allowing `localUri` to be attached and released freely. Reading history, annotations, sessions, metadata, typography overrides, glossary entries, and synchronization contracts all reference that stable URL.

Reconciliation is built explicitly into the schema rather than inferred from timestamps: `reading_progress` carries independent local, acknowledged, and retired revisions; `sync_peer_state` stores pair-wise baselines, pending positions, status acts, and hybrid logical clocks; `furthest_position` and `peak_delivery` record historical peaks without interfering with the active position; `annotation_sync` remembers exact outgoing payloads; and `vocabulary_sync` stages words and reviews around a well-defined lifecycle machine.

The clearest operational rule is that `reading_progress` is keyed by URL. Any codepath that considers switching to `localUri`, a transient file ID, or a synthetic generated key risks erasing reader progress whenever storage paths move. Similarly, clearing `localUri` during removal must preserve `url`, because that is the row that must retain its place. Finally, every status decision flows through `domain/ReadingStateMerge.kt`, ensuring that the reader, the library, and sync agree on a single source of truth.