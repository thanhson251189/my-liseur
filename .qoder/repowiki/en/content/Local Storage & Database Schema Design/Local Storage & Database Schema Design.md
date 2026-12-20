# Local Storage & Database Schema Design

<cite>
**Referenced Files in This Document**
- [LiseurDatabase.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt)
- [Book.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/Book.kt)
- [ReadingProgress.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/ReadingProgress.kt)
- [BookAnnotation.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookAnnotation.kt)
- [SyncPeerState.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SyncPeerState.kt)
- [WorkIdentity.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/WorkIdentity.kt)
- [FurthestPosition.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/FurthestPosition.kt)
- [ReadingSession.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/ReadingSession.kt)
- [SeriesExtra.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SeriesExtra.kt)
- [UploadRefusal.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/UploadRefusal.kt)
- [GlossaryEntry.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/GlossaryEntry.kt)
- [KosyncPeer.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/KosyncPeer.kt)
- [BookEvaluation.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookEvaluation.kt)
- [BookMetadata.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookMetadata.kt)
- [SavedTranslations.kt](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt)
- [QuoteDatabase.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/QuoteDatabase.kt)
- [DriveSyncDatabase.kt](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveSyncDatabase.kt)
- [HardcoverDatabase.kt](file://app/src/play/kotlin/com/chmouel/liseur/hardcover/HardcoverDatabase.kt)
- [CompanionStore.kt](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionStore.kt)
- [MigrationTest.kt](file://app/src/test/kotlin/com/chmouel/liseur/data/db/MigrationTest.kt)
- [build.gradle.kts](file://app/build.gradle.kts)
- [91.json](file://app/schemas/com.chmouel.liseur.data.db.LiseurDatabase/91.json)
- [TranslationPresence.kt](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/TranslationPresence.kt)
- [AppContainer.kt](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt)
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
9. [Data Lifecycle, Retention, and Wire-Schema Reconciliation](#data-lifecycle-retention-and-wire-schema-reconciliation)
10. [Conclusion](#conclusion)

## Introduction
This document describes the Liseur Room data model as implemented in the repository: the main `LiseurDatabase` entity graph and every separate database namespace (`com.chmouel.liseur.companion.CompanionDatabase`, `QuoteDatabase`, `com.chmouel.liseur.drive.DriveSyncDatabase`, `com.chmouel.liseur.hardcover.HardcoverDatabase`, `com.chmouel.liseur.mytextfix.TextFixDatabase`, `com.chmouel.liseur.mywebnovel.WebNovelDatabase`, and `com.chmouel.liseur.translate.TranslationCacheDatabase`). For each entity it specifies fields, types, primary and foreign keys, indexes, nullability, and the business rules encoded in column comments. It explains how auto-migrations and `exportSchema = true` work with the `schemas/` directory that holds 91 JSON schemas for the main database, where wire-schema identifiers are reconciled, what concurrency guards exist, how DAOs are used, expected data lifecycle and retention, and the known gap in migration test coverage.

## Project Structure
The persistence layer is organized by feature area under `app/src/main/kotlin/com/chmouel/liseur`:

- `data/db/` contains the central `LiseurDatabase` class and the entities/dtos/DAOs that make up its schema (books, annotations, evaluations, progress, sessions, series, quotes, sync peer state, glossary entries, work identity, upload refusals).
- `data/quotes/QuoteDatabase.kt` owns a standalone database for home-screen quote records.
- Play-only modules under `app/src/play/kotlin/com/chmouel/liseur/` contain `DriveSyncDatabase` and `HardcoverDatabase`.
- Companion database lives alongside the companion feature behind `CompanionStore`, referenced by generated `_Impl.kt` artifacts.
- MyTextFix and WebNovel databases live in their respective packages and are wired into play/source set artifacts.
- Translation cache lives under the translate package.
- `app/schemas/com.chmouel.liseur.data.db.LiseurDatabase/` contains 91 exported JSON schemas — one per released version.
- Tests under `app/src/test/.../db/MigrationTest.kt` replay each released schema forward through migrations.

```mermaid
graph TB
    subgraph "Main Database"
        LDB["LiseurDatabase<br/>version=91"]
    end
    subgraph "Feature Databases"
        COMP["CompanionDatabase"]
        QUO["QuoteDatabase"]
        DRV["DriveSyncDatabase"]
        HCD["HardcoverDatabase"]
        TXT["TextFixDatabase"]
        WEB["WebNovelDatabase"]
        TRN["TranslationCacheDatabase"]
    end
    subgraph "Schemas Directory"
        SCH["schemas/<br/>91 JSON files"]
    end
    subgraph "Generated Artifacts"
        GEN1["*_Impl.kt"]
        GEN2["AutoMigration_*_Impl.kt"]
    end

    LDB --> GEN1
    LDB --> GEN2
    COMP --> GEN1
    QUO --> GEN1
    DRV --> GEN1
    HCD --> GEN1
    TXT --> GEN1
    WEB --> GEN1
    TRN --> GEN1
    LDB --> SCH
```

**Diagram sources**
- [LiseurDatabase.kt:1-60](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt#L1-L60)
- [build.gradle.kts:340-360](file://app/build.gradle.kts#L340-L360)

**Section sources**
- [LiseurDatabase.kt:1-60](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt#L1-L60)
- [build.gradle.kts:340-360](file://app/build.gradle.kts#L340-L360)

## Core Components

### Main Database: `LiseurDatabase`
- Declared at `@Database(entities = [...], version = 91, autoMigrations = [...], exportSchema = true)` with Room enabled via KSP.
- The `entities` array lists every table, including reading progress, evaluations (and sync tables), furthest positions, peaks, books, library folders, remote servers, annotations, typography/screen/reading mode, reading sessions, sync peer state, book fingerprints, work alias/ambiguity, series extra, annotation sync, kosync peer/missing documents, upload/refusal/session refusal/transmission, starter catalog progress, BookOrbit agreement tables, remote stats, glossary entries, AI preferences, book metadata, session import source, vocabulary words/occurrences/reviews/sync/staged review, and BookOrbit annotation agreement.
- Auto-migrations are declared for versions `80→81`, `88→89`, `89→90`, and `90→91`. Manual `Migration` objects exist for the earlier ranges (e.g., `MIGRATION_85_86`, `MIGRATION_84_85`, `MIGRATION_83_84`).
- `exportSchema = true` causes Room to write one JSON file per version into `app/schemas/com.chmouel.liseur.data.db.LiseumDatabase/`, which currently contains files `1.json` through `91.json`.

Concurrency guards: four internal mutexes guard cross-thread access to BookOrbit tables:
- `bookOrbitPositionMutex`
- `bookOrbitTraversalMutex`
- `bookOrbitStatusMutex`
- `bookOrbitAnnotationMutex`

DAO exposure includes progress, furthest position, sessions, peer state, work identity, books, series orders, library folders, remote servers, kosync peers/missing docs, annotations, typography, screen, reading mode, series extra, upload/refusal/session transmission, starter catalog progress, all BookOrbit agreement DAOs, remote stats, AI preferences, glossary, book metadata, session import source, vocabulary, and vocabulary sync.

**Section sources**
- [LiseurDatabase.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt#L1-L120)

### Entities Overview
The principal entities form an entity graph centered on a book's permanent identity (`url`). Key relationships:

- `Book` is the library entry. It references the physical file via `localUri` and keeps the server identifier separately via `remote_uuid`. Columns such as `series_name` group books onto shelves; `series_id` is the Komga-specific series id only. Download tracking uses `download_state`, `size_bytes`, and `remote_page_count`.
- `BookMetadata` stores per-source (file vs catalog) descriptive data joined to `Book` via foreign key with `CASCADE` delete.
- `BookFingerprintRow` holds SHA256/partial MD5/size for change detection and is not inside `Books`; this avoids silent dropping when a scan rewrites whole `Book` rows.
- `ReadingProgress` is keyed by `book_url` and carries revision-based sync state (`local_revision`, `acked_revision`), agreed baseline (`agreed_locator_json`, `agreed_progression`, `agreed_status`, `agreed_account`), and pending side effects waiting for a server confirmation.
- `SyncPeerState` separates partner-specific agreement columns from `ReadingProgress`, keyed by `(book_url, peer_id)`, because a book can be shared between both a catalog server and a dedicated sync server.
- `AnnotationSync`, `EvaluationSync`, `EvaluationPoll`, `RetainedEvaluation`, `MetadataOverrideRevision`, `MetadataOverrideSync`, and `MetadataOverridePoll` back sync feeds for notes, ratings/reviews, and metadata overrides.
- `FurthestPosition` and `PeakDelivery` store historical peak observations and their acknowledgements.
- `WorkAlias` / `WorkAmbiguity` reconcile a local `Book` with the server's `work_id`, including confidence and reader confirmations.
- `SeriesExtra`, `RemoteServer`, `LibraryFolder`, `RemoteStatsDay`, `RemoteStatsWindow`, `StarterCatalogProgress`, and `SessionImportSource` are supporting tables.
- `BookOrbit*` tables record CFI records, local CFI, position/status/annotation agreements and traversals.
- `UploadRefusal` and `SessionRefusal` persist refused uploads and refused sittings so repeated prompting is avoided per-account and per-item.
- `VocabularyWord`, `VocabularyOccurrence`, `VocabularyReview`, plus `VocabularyWordSync`, `VocabularyReviewSync`, and `VocabularyStagedReview` provide a word-list / SRS model backed by sync queues.
- `GlossaryEntry` is kept locally with highlights and is never synced; `BookAiPreferences` and `SessionTransmission` carry AI/session wiring.

```mermaid
erDiagram
    BOOK {
        long id PK
        string url UK
        string title
        string author
        string cover_path
        string source
        long added_at
        long last_opened_at
        string local_uri
        string remote_uuid
        long link_generation
        long browse_server_id FK
        int remote_book_id
        string cover_url
        string download_href
        string download_formats
        enum download_state
        long remote_updated_at
        long downloaded_at
        long file_modified_at
        string work_id
        string identity_author
        long finished_at
        long archived_at
        int remote_page_count
        long size_bytes
        string series_name
        double series_index
        string file_series_name
        double file_series_index
        string series_id
        boolean series_checked
        boolean file_metadata_checked
        string catalog_series_name
        double catalog_series_index
        string catalog_folder_id
        string catalog_series_source
        string user_series_name
        double user_series_index
        boolean series_override
        long user_series_updated_at
        boolean series_claim_pending
        boolean series_claim_reset
        long personal_series_updated_at
    }

    BOOK_METADATA {
        string book_url PK
        string source PK
        string subtitle
        string description
        string publishers
        string imprints
        string published
        string languages
        string subjects
        string contributors
        string identifiers
        int page_count
        long fileSizeBytes
        string accessibility
    }

    BOOK_FINGERPRINT_ROW {
        string book_url PK
        string sha256
        string partial_md5
        long fileSize
        long file_modified_at
        long computed_at
    }

    READING_PROGRESS {
        string book_url PK
        string locator_json
        double total_progression
        double reading_speed
        double reading_seconds_per_position
        int reading_pace_samples
        long reading_pace_elapsed_ms
        double reading_pace_evidence
        long updated_at
        long read_at
        string status
        long synced_at
        long local_revision
        long acked_revision
        string agreed_locator_json
        double agreed_progression
        string agreed_status
        string agreed_account
        double pending_progression
        string pending_locator_json
        string pending_status
        long pending_updated_at
        string pending_account
        string owner_account
        long remote_updated_at
        int finished_override
        long status_revision
        long position_revision
        long last_move_revision
        double peak_progression
        string peak_locator
        long peak_revision
        long peak_at
        string peak_edition
        long unread_reset_revision
        string coverage
        string peak_coverage
        long status_retired_revision
    }

    SYNC_PEER_STATE {
        string book_url PK
        string peer_id PK
        long acked_revision
        long acked_status_revision
        string pending_drive_position_json
        string drive_agreed_position_fp
        string drive_adopted_position_fp
        string agreed_locator_json
        double agreed_progression
        string agreed_status
        double pending_progression
        string pending_locator_json
        string pending_edition_sha
        string pending_status
        string pending_coverage
        long pending_updated_at
        long pending_seq
        boolean has_pending
        boolean has_pending_status
        string pending_status_choice
        long pending_status_seq
        long pending_status_updated_at
        string status_sent_op
        long status_sent_revision
        long remote_updated_at
        long synced_at
        string pending_hlc
        long drive_imported_reset_revision
    }

    ANNOTATIONS {
        string id PK
        string book_id
        string kind
        string locator_json
        string text
        string note
        string tint
        string chapter
        int position
        double total_progression
        long created_at
        long note_created_at
        long note_updated_at
        long updated_at
    }

    WORK_ALIAS {
        string book_url PK
        string peer_id PK
        string work_id
        string confidence
        boolean confirmed
        boolean seeded
        boolean source_sent
        string edition_sha
        long annotations_reconciled_at
        long furthest_floor
        long resolved_at
    }

    FURTHEST_POSITION {
        string peer_id PK
        string work_id PK
        string edition PK
        string origin PK
        double progression
        long seq
        string payload
    }

    PEAK_DELIVERY {
        string peer_id PK
        string book_url PK
        string work_id PK
        long revision
        boolean acknowledged
        string sent_op
    }

    BOOK_SESSIONS {
        long id PK
        string book_url
        long started_at
        long ended_at
        long last_checkpoint_at
        long duration_ms
        double start_progression
        double end_progression
        long idle_ms
        long uploaded_at
        boolean legacyEvidenceUnknown
        long imported_at
        string remote_session_id UK
        string origin_device_id
    }

    SERIES_EXTRA {
        string series_id PK
        string summary
        string status
        int total_book_count
        long fetched_at
    }

    UPLOAD_REFUSAL {
        string book_url PK
        string account_key PK
        long refused_at
        string kind
        string reason
        string content_sha256
        long seen_at
    }

    SESSION_REFUSAL {
        string peer_id PK
        long session_id PK
        string wire_session_id
        string code
        long refused_at
    }

    GLOSSARY_ENTRY {
        long id PK
        string book_url
        string term
        string aliases
        string translation
        string note
        string target
        boolean enabled
        long updated_at
    }

    BOOK ||--o{ BOOK_METADATA : "one metadata per source"
    BOOK ||--|| BOOK_FINGERPRINT_ROW : "fingerprint"
    BOOK ||--o{ READING_PROGRESS : "progress"
    BOOK ||--o{ ANNOTATIONS : "marks"
    BOOK ||--o{ BOOK_SESSIONS : "readings"
    READING_PROGRESS ||--o{ SYNC_PEER_STATE : "per-partner agreement"
    BOOK ||--o{ WORK_ALIAS : "work resolution"
    WORK_ALIAS ||--o{ FURTHEST_POSITION : "historical peaks"
    READING_PROGRESS ||--o{ PEAK_DELIVERY : "peak acknowledgement"
    BOOK ||--o{ SERIES_EXTRA : "via series_id"
    BOOK ||--o{ UPLOAD_REFUSAL : "refused to send"
    BOOK_SESSIONS ||--o{ SESSION_REFUSAL : "refused sitting"
    BOOK ||--o{ GLOSSARY_ENTRY : "glossary terms"
```

**Diagram sources**
- [Book.kt:44-120](file://app/src/main/kotlin/com/chmouel/liseur/data/db/Book.kt#L44-L120)
- [ReadingProgress.kt:40-160](file://app/src/main/kotlin/com/chmouel/liseur/data/db/ReadingProgress.kt#L40-L160)
- [SyncPeerState.kt:30-140](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SyncPeerState.kt#L30-L140)
- [BookAnnotation.kt:25-70](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookAnnotation.kt#L25-L70)
- [WorkIdentity.kt:20-120](file://app/src/main/kotlin/com/chmouel/liseur/data/db/WorkIdentity.kt#L20-L120)
- [FurthestPosition.kt:10-60](file://app/src/main/kotlin/com/chmouel/liseur/data/db/FurthestPosition.kt#L10-L60)
- [ReadingSession.kt:20-80](file://app/src/main/kotlin/com/chmouel/liseur/data/db/ReadingSession.kt#L20-L80)
- [SeriesExtra.kt:17-40](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SeriesExtra.kt#L17-L40)
- [UploadRefusal.kt:35-75](file://app/src/main/kotlin/com/chmouel/liseur/data/db/UploadRefusal.kt#L35-L75)
- [GlossaryEntry.kt:18-45](file://app/src/main/kotlin/com/chmouel/liseur/data/db/GlossaryEntry.kt#L18-L45)
- [BookEvaluation.kt:11-60](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookEvaluation.kt#L11-L60)
- [BookMetadata.kt:20-60](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookMetadata.kt#L20-L60)

## Architecture Overview
The app composes several Room databases rather than one monolith. Each has its own namespace, version, and schema evolution path:

| Database Namespace | Package | Version | Notes |
|---|---|---|---|
| `com.chmouel.liseur.data.db.LiseurDatabase` | `com.chmouel.liseur.data.db` | 91 | Central library, reading positions, sync, vocabulary, quotes, glossary, work identity, uploads, refusals |
| `com.chmouel.liseur.data.quotes.QuoteDatabase` | `com.chmouel.liseur.data.quotes` | 3 | Home-screen quotes |
| `com.chmouel.liseur.drive.DriveSyncDatabase` | `com.chmouel.liseur.drive` (play) | 8 | Google Drive sync state |
| `com.chmouel.liseur.hardcover.HardcoverDatabase` | `com.chmouel.liseur.hardcover` (play) | 3 | Hardcover tracker/rating/review sync |
| `com.chmouel.liseur.companion.CompanionDatabase` | `com.chmouel.liseur.companion` | generated | Companion chat-backed features (generated implementation under build output) |
| `com.chmouel.liseur.mytextfix.TextFixDatabase` | `com.chmouel.liseur.mytextfix` | 2 | Text-fix rules/junk cleaning for reader pages |
| `com.chmouel.liseur.mywebnovel.WebNovelDatabase` | `com.chmouel.liseur.mywebnovel` | 3 | MyWebNovel web-novel integration |
| `com.chmouel.liseur.translate.TranslationCacheDatabase` | `com.chmouel.liseur.translate` | 6 | Cached translated sentences/pages |

```mermaid
graph TB
    LDB["LiseurDatabase v91"]
    QDB["QuoteDatabase v3"]
    DSD["DriveSyncDatabase v8"]
    HDD["HardcoverDatabase v3"]
    CBD["CompanionDatabase"]
    TXD["TextFixDatabase v2"]
    WND["WebNovelDatabase v3"]
    TRC["TranslationCacheDatabase v6"]
    SCHEMAS["schemas/*.json<br/>91 files"]
    TESTS["MigrationTest.kt<br/>LATEST=91"]

    LDB --> SCHEMAS
    QDB -.->|"exported schema"| SCHEMAS
    DSD -.->|"exported schema"| SCHEMAS
    HDD -.->|"exported schema"| SCHEMAS
    TXD -.->|"exported schema"| SCHEMAS
    WND -.->|"exported schema"| SCHEMAS
    TRC -.->|"exported schema"| SCHEMAS
    TESTS --> LDB
```

**Diagram sources**
- [LiseurDatabase.kt:20-60](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt#L20-L60)
- [91.json:1-10](file://app/schemas/com.chmouel.liseur.data.db.LiseurDatabase/91.json#L1-L10)
- [MigrationTest.kt:2326-2328](file://app/src/test/kotlin/com/chmouel/liseur/data/db/MigrationTest.kt#L2326-L2328)

## Detailed Component Analysis

### Books and Identity Resolution
- **`Book`**: primary key `id` (auto), unique index on `url`, indices on `series_name`, `(remote_uuid, browse_server_id)`, and `catalog_missing_since`. Nullability: `author`, `coverPath`, `source`, `lastOpenedAt`, `localUri`, `remoteUuid`, `browseServerId`, `remoteBookId`, `coverUrl`, `downloadHref`, `downloadFormats`, `remoteUpdatedAt`, `downloadedAt`, `fileModifiedAt`, `workId`, `identityAuthor`, `finishedAt`, `archivedAt`, `remotePageCount`, `sizeBytes`, `seriesName`, `seriesIndex`, `fileSeriesName`, `fileSeriesIndex`, `seriesId`, `catalogSeriesName`, `catalogSeriesIndex`, `catalogFolderId`, `catalogSeriesSource`, `userSeriesName`, `userSeriesIndex`, `userSeriesUpdatedAt`, `personalSeriesUpdatedAt` are all nullable except booleans/defaulted columns. Business rules:
  - `url` is the immutable book identity across local and calibre-web downloads.
  - `localUri` is separate from `url` so downloading or removing does not lose the reader's place (which is keyed by URL).
  - `series_name` drives grouping; `series_id` is Komga-only and excluded from grouping.
  - `series_overridden` protects the shelf against catalog refreshes overwriting the reader's choice; `seriesClaimPending`/`seriesClaimReset` carry unacknowledged client-layer changes.
  - `workId` is the EPUB's identifier; `identityAuthor` captures the author before display corrections so a replaced file with the same path is distinguished.
- **`WorkIdentity` tables**:
  - `BookFingerprintRow` stores SHA256, partial MD5, file size, modification time, and computation time; exposed via `fingerprint()` and `observeFingerprint()`.
  - `WorkAlias` identifies a server's `work_id`, `confidence` (`high`/`low`/`rejected`), `confirmed`, `seeded`, `source_sent`, `edition_sha`, `annotations_reconciled_at`, `furthest_floor`, and `resolved_at`. Usability requires `confirmed` or `HIGH`; low-confidence matches wait for reader input.
  - `WorkAmbiguity` records newline-separated candidate work ids until the reader chooses; `candidates` splits them.
- Foreign-key constraints: `BookMetadata.book_url -> Book.url` CASCADE.

```mermaid
flowchart TD
    Start(["Import or catalogue refresh"]) --> CheckFile["Compute fingerprint / read file metadata"]
    CheckFile --> HasWork{"Work identity known?"}
    HasWork -->|Yes| Resolve["Use existing WorkAlias<br/>annotations_reconciled_at reset if needed"]
    HasWork -->|No| Offer{"Low-confidence match?"}
    Offer -->|Yes| Ambig["Insert WorkAmbiguity<br/>await reader answer"]
    Offer -->|No| Alias["Insert WorkAlias seed row<br/>resolved_at populated"]
    Resolve --> Reconcile["Reconcile annotations and furthest positions"]
    Ambig --> Confirm{"Reader confirms work?"}
    Confirm -->|Yes| Save["saveResolution(book, alias)"]
    Confirm -->|No| Reject["Persist rejected confidence"]
    Save --> Reconcile
    Reject --> Reconcile
    Reconcile --> Done(["Ready for sync and positioning"])
```

**Diagram sources**
- [WorkIdentity.kt:20-200](file://app/src/main/kotlin/com/chmouel/liseur/data/db/WorkIdentity.kt#L20-L200)
- [Book.kt:44-200](file://app/src/main/kotlin/com/chmouel/liseur/data/db/Book.kt#L44-L200)

**Section sources**
- [Book.kt:44-200](file://app/src/main/kotlin/com/chmouel/liseur/data/db/Book.kt#L44-L200)
- [WorkIdentity.kt:20-200](file://app/src/main/kotlin/com/chmouel/liseur/data/db/WorkIdentity.kt#L20-L200)
- [BookMetadata.kt:20-80](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookMetadata.kt#L20-L80)

### Reading Progress and Sync Baseline
- **`ReadingProgress`**: primary key `book_url`. Notable columns include `locator_json`, `total_progression`, `reading_seconds_per_position`, `reading_pace_*` pacing counters, `updated_at`, `read_at`, `status`, `synced_at`, `local_revision`, `acked_revision`, `agreed_locator_json`, `agreed_progression`, `agreed_status`, `agreed_account`, pending progression/locator/status/timestamps/account, `owner_account`, `remote_updated_at`, `finished_override`, `status_revision`, `position_revision`, `last_move_revision`, `peak_*`, `unread_reset_revision`, `coverage`, `peak_coverage`, `status_retired_revision`.
  - Rules: `isDirty` compares `localRevision > ackedRevision`; `statusRetired` checks `statusRevision <= statusRetiredRevision`; `hasPending` reports awaiting settlement; `hasSavedPlace` accepts non-empty `locator_json` or non-null `totalProgression`. Pacing returns `ReadingPace.of(...)` excluding legacy v1 data.
- **`SyncPeerState`**: primary key `(book_url, peer_id)`, index on `peer_id`. Holds per-partner agreement columns, pending position/status acts, sequence guards (`pending_seq`, `pending_status_seq`, `pending_status_updated_at`), sent op bytes (`status_sent_op`, `status_sent_revision`), `remote_updated_at`, `synced_at`, `pending_hlc`, `drive_imported_reset_revision`. Helper methods `isDirty(localRevision)`, `owesStatus(statusRevision)`, `pendingChoice()`, and `hasPendingStatusAct` expose readiness states.

```mermaid
sequenceDiagram
    participant Reader as "Reader"
    participant RP as "ReadingProgressDao"
    participant PS as "SyncPeerStateDao"
    participant Server as "Sync Server"

    Reader->>RP: recordLocal(bookUrl, locatorJson, progression, ...)
    RP->>RP: bump localRevision + positionRevision
    RP->>PS: insert/update peer row for this book
    RP-->>Reader: isDirty = true

    Note over Server: Push progresses until acked

    Server-->>PS: deliver peer state (progression, status, hlc)
    PS->>PS: updatePending(...) before cursor moves
    Reader->>RP: ack revisions when server confirms
    RP-->>Reader: isDirty = false
```

**Diagram sources**
- [ReadingProgress.kt:40-160](file://app/src/main/kotlin/com/chmouel/liseur/data/db/ReadingProgress.kt#L40-L160)
- [SyncPeerState.kt:30-140](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SyncPeerState.kt#L30-L140)

**Section sources**
- [ReadingProgress.kt:40-160](file://app/src/main/kotlin/com/chmouel/liseur/data/db/ReadingProgress.kt#L40-L160)
- [SyncPeerState.kt:30-140](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SyncPeerState.kt#L30-L140)

### Annotations and Book Evaluations
- **`BookAnnotation`**: primary key `id`, index on `book_id` and composite `(book_id, id)`. Columns include `kind` (`HIGHLIGHT`, `NOTE`, `BOOK_NOTE`, `BOOKMARK`), `locator_json`, optional `text` (empty only for anchorless `BOOK_NOTE`), `note`, highlight `tint`, `chapter`, `position`, `total_progression`, `created_at`, `note_created_at`, `note_updated_at`, and `updated_at` stored in epoch microseconds.
  - DAO `update(id, change)` re-reads then writes inside a transaction so edits land on top of sync-pulled data.
  - `setPosition(id, position)` rewrites only the printed page number without restamping — it is reader-side and must not affect sync.
  - `insertMissing(...)` uses `OnConflictStrategy.IGNORE` so importing twice is harmless and a stale backup cannot overwrite later device edits.
- **`BookEvaluation`**, **`EvaluationSync`**, **`EvaluationPoll`**, and **`RetainedEvaluation`** back private ratings and reviews with revisioning (`revision`, `retired_revision`), per-peer sync state (`acked_revision`, `sent_json`, `applied_write_id`), polling windows, and retained identifiers when paths change. `edit(...)` validates `PersonalEvaluation.valid(field, value)`, invalidates applied writes, and advances the next revision using `nextRevision()`.

**Section sources**
- [BookAnnotation.kt:20-184](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookAnnotation.kt#L20-184)
- [BookEvaluation.kt:11-176](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookEvaluation.kt#L11-L176)

### Reading Sessions, Transmissions, Refusals, and Imports
- **`ReadingSession`**: primary key `id`, indices on `book_url`, `started_at`, and unique `remote_session_id`. Duration uses Android monotonic clock (`durationMs`); wall-clock bounds (`started_at`, `ended_at`) are supplemented by `lastCheckpointAt`. `idle_ms` tracks non-reading time. `startProgression`/`endProgression` are fractions, deliberately not pages. `uploadedAt`, `legacyEvidenceUnknown`, `importedAt`, `remoteSessionId`, and `originDeviceId` track provenance.
  - `checkpoint(id, ...)` is idempotent via `MAX(durationMs, ...)`.
  - `finish(id, ...)` closes a session and sets `ended_at` deterministically.
  - `localSessionsForSync()` excludes imported backup sessions and sessions pulled from other devices, requiring non-null progression values.
- **`SessionTransmission`**, **`SessionImportSource`**, and **`SessionRefusal`**: refusal is keyed by `(peer_id, session_id)` and has a `ForeignKey(session_refusal.session_id -> reading_sessions.id)` with `CASCADE`. A machine-readable `code` may be null when only prose is given; `wire_session_id` is retained for log readability. Per-peer keying prevents one server's verdict blocking another's identical payload.
- **`UploadRefusal`**: primary key `(book_url, account_key)` with `Cascade` to `Book.url`, index on `(account_key, seen_at)`. `kind` is one of `server_refused`, `too_large`, `file_unreadable`, or `unlinked`. `contentSha256` (null for unreadable) suppresses re-offers while matching current file digest; `seenAt` is marked exactly by `(book_url, account_key, refused_at, kind)` so a concurrent second refusal is not silently consumed.

**Section sources**
- [ReadingSession.kt:20-160](file://app/src/main/kotlin/com/chmouel/liseur/data/db/ReadingSession.kt#L20-L160)
- [GlossaryEntry.kt:10-52](file://app/src/main/kotlin/com/chmouel/liseur/data/db/GlossaryEntry.kt#L10-L52)

### Series, Metadata Override, Remote Stats, Glossary, AI Preferences
- **`SeriesExtra`**: primary key `series_id`; contains summary, status, `totalBookCount`, and `fetchedAt`. Only decoration — grouping comes from `books.series_name`; clear-all semantics use `deleteAll` (`clear()`).
- **`RemoteStatsDay`**, **`RemoteStatsWindow`**: aggregated reporting buckets for remote-server statistics.
- **`GlossaryEntry`**: auto-increment id, index on `book_url`, fields `term`, `aliases`, `translation`, `note`, `target`, `enabled`, `updatedAt`. Kept locally with highlights; `all()` and `observe(bookUrl)` support notebook-style listing.
- **`BookAiPreferences`**: per-book AI options for features such as read-aloud or generation-driven features.

**Section sources**
- [SeriesExtra.kt:10-43](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SeriesExtra.kt#L10-L43)
- [GlossaryEntry.kt:10-52](file://app/src/main/kotlin/com/chmouel/liseur/data/db/GlossaryEntry.kt#L10-L52)

### Furthest Positions, Peak Deliveries, and Vocabulary
- **`FurthestPosition`**: primary key `(peer_id, work_id, edition, origin)`. `origin` is a local retention slot (empty for changes; otherwise a retained op id). Validation rejects non-finite or out-of-range progressions. `deleteUpTo(peer, work, floor)` drops observations below the server-reported floor.
- **`PeakDelivery`**: primary key `(peer_id, book_url, work_id)` with `CASCADE` to `ReadingProgress.book_url` and index on `book_url`. `sentOp` allows retransmitting the exact bytes the server might already hold.
- **Vocabulary tables**: `vocabulary_words` keyed by normalized form/language/owner, `vocabulary_occurrences` keyed by word occurrence, `vocabulary_reviews` keyed by word, plus sync queues `vocabulary_word_sync`, `vocabulary_review_sync`, and staging `vocabulary_staged_review` with peer-scoped primary keys and multiple indexes backing efficient feed scans and deduplication. Migration 83→84 added these, created new indexes, and backfilled SRS baseline columns on existing words.

**Section sources**
- [FurthestPosition.kt:10-116](file://app/src/main/kotlin/com/chmouel/liseur/data/db/FurthestPosition.kt#L10-L116)
- [LiseurDatabase.kt:160-340](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt#L160-L340)

### Other Supporting Entities
- **`RemoteServer`**, **`LibraryFolder`**, **`StarterCatalogProgress`**, **`SessionImportSource`**, and the **`BookOrbit*`** tables (`binding`, `cfiRecord`, `localCfi`, `positionAgreement`, `positionTraversal`, `positionTraversalItem`, `statusAgreement`, `annotationAgreement`) implement external-catalog, Orbits sync, and positional agreement logic.
- **`KosyncPeer`**: singleton (`SINGLE_ID = 1L`); `keyCipher` is Keystore-sealed hex-MD5 auth key, not the password. `credentials` property decrypts on demand and returns `null` when restored ciphertext cannot be opened on another phone. `accountKey` is `"kosync|$baseUrl|$username"` and names the peer used by `sync_peer_state`.

**Section sources**
- [KosyncPeer.kt:10-91](file://app/src/main/kotlin/com/chmouel/liseur/data/db/KosyncPeer.kt#L10-L91)

### Separate Database Namespaces

#### `com.chmouel.liseur.companion.CompanionDatabase`
Declared under the companion package and referenced by `CompanionStore`. Its generated implementations appear in build output, indicating Room schema handling follows the same pattern as other databases. See the `_Impl.kt` artifacts under `app/build/generated/ksp/.../com.chmouel/liseur/companion/` for compiler-emitted accessors.

#### `com.chmouel.liseur.data.quotes.QuoteDatabase`
A small database holding home-screen quotes. Its generated implementation exists under `app/build/generated/ksp/.../com/chmouel/liseur/data/quotes/QuoteDatabase_Impl.kt`.

#### `com.chmouel.liseur.drive.DriveSyncDatabase`
Play-only database tracking Google Drive sync state. Schemas live under `schemas/com.chmouel.liseur.drive.DriveSyncDatabase/` and include migrations; an auto-migration `7→8` is present in generated artifacts.

#### `com.chmouel.liseur.hardcover.HardcoverDatabase`
Play-only database for hardcover reading tracking, rating, and review sync. Schemas reside under `schemas/com.chmouel.liseur.hardcover.HardcoverDatabase/`; auto-migrations `1→2` and `2→3` exist in generated artifacts.

#### `com.chmouel.liseur.mytextfix.TextFixDatabase`
MyTextFix text-fix rules and junk-cleaning configuration. Schema under `schemas/com.chmouel.liseur.mytextfix.TextFixDatabase/` with two exported versions.

#### `com.chmouel.liseur.mywebnovel.WebNovelDatabase`
MyWebNovel web-novel integration state. Schema under `schemas/com.chmouel.liseur.mywebnovel.WebNovelDatabase/` with three exported versions.

#### `com.chmouel.liseur.translate.TranslationCacheDatabase`
Cached translated sentences/pages persisted locally. Schemas reside under `schemas/com.chmouel.liseur.translate.TranslationCacheDatabase/` with six exported versions (`1.json` … `6.json`). It is declared `@Database(entities = [TranslatedSentence, PageTranslationModeRow, TranslationSyncState, TranslationRekeyMove, TranslationAccountClear, KeptTranslation, KeptFailure], version = 6, exportSchema = true)` in `SavedTranslations.kt` and exposes `sentences()`, `modes()`, `translationSync()`, `rekeyMoves()`, `accountClears()`, and `keptTranslations()` DAOs; `NAME = "translations.db"`.

The database itself does not know about shelving. Its `present()` hook is supplied by the caller and determines whether a cached translation row survives a cleanup pass. In Liseur this hook is wired from `AppContainer.kt` for both the whole-book translation flow and the companion translation flows. Those call sites are unchanged — the implementation of presence detection was refactored out of an inline block into a single helper called twice:

- `com.chmouel.liseur.mywebnovel.translationPresentUrls(context, bookDao)`, implemented in `app/src/main/kotlin/com/chmouel/liseur/mywebnovel/TranslationPresence.kt`.

`TranslationPresence.translationPresentUrls` first asks `BookDao.presentUrls(urls)` for the normal shelf-resident books, takes the complement (urls absent from the shelf), and then runs a disk check on those missing URLs: each address whose scheme is `file` is resolved to a path and tested against `isWebNovelEpubPath(..., WebNovel.EPUB_DIR)` on `Dispatchers.IO`. Any web-novel EPUB still standing on disk is appended to the returned list, so sentences cached for books read without being shelved survive across restarts. Both call sites in `AppContainer.kt` receive the resulting `suspend (List<String>) -> List<String>` lambda unchanged.

| Aspect | Detail |
|---|---|
| Declaration | `SavedTranslations.kt` → `@Database(version = 6, exportSchema = true)` |
| Tables | `translated_sentences`, `page_translation_modes`, `translation_sync_state`, `translation_rekey_moves`, `translation_account_clears`, `kept_translations`, `kept_failures` |
| Versions | 6 manual migrations (`1→2`, `2→3`, `3→4`, `4→5`, `5→6`) plus the generated `6` surface |
| Persistence name | `translations.db` (not part of `liseur.db` so backups named for that database skip it) |
| Presence hook | `TranslationPresence.kt::translationPresentUrls`, called once per `SavedTranslations` instance by `AppContainer.kt` (whole-book translation + companion translations) |
| Backing DAOs | `KeptTranslationDao` (`@Upsert`, `invalidate`, `forget`, `fail`), `TranslatedSentenceDao`, `PageTranslationModeDao`, `TranslationSyncStateDao`, `TranslationRekeyMoveDao`, `TranslationAccountClearDao` |
| Backup rule | Excluded explicitly because sentences can always be reasked |

```mermaid
classDiagram
    class QuoteDatabase
    class DriveSyncDatabase {
        +schemas[1..8]
        +AutoMigration_7_8
    }
    class HardcoverDatabase {
        +schemas[1..3]
        +AutoMigration_1_2
        +AutoMigration_2_3
    }
    class TextFixDatabase {
        +schemas[1..2]
    }
    class WebNovelDatabase {
        +schemas[1..3]
    }
    class TranslationCacheDatabase {
        +schemas[1..6]
        +NAME="translations.db"
        +MIGRATIONS[5]
        +present_hook
    }
    class TranslationPresence {
        +translationPresentUrls(context, dao) : suspend (List~String~)->List~String~
    }
    class AppContainer {
        +present = translationPresentUrls(...)
    }
    TranslationCacheDatabase --|> RoomDatabase
    AppContainer ..> TranslationCacheDatabase
    AppContainer ..> TranslationPresence
    TranslationPresence ..> BookDao.presentUrls
```

**Diagram sources**
- [SavedTranslations.kt:376-495](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L376-L495)
- [TranslationPresence.kt:14-35](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/TranslationPresence.kt#L14-L35)
- [AppContainer.kt:245-252](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L245-L252)

## Dependency Analysis

Room wiring is driven by three mechanisms:

1. `@Database(version, entities, autoMigrations, exportSchema = true)` on `LiseurDatabase` declares all entities and the auto-migration ranges.
2. `ksp(libs.room.compiler)` activates compile-time codegen; the resulting `*_Impl.kt` and `LiseurDatabase_AutoMigration_*_Impl.kt` artifacts prove the declared schemas and migrations are valid.
3. `testImplementation(libs.room.testing)` enables `MigrationTestHelper` in `MigrationTest.kt`.

Dependencies and wiring points:

| Source | Dependent On | Effect |
|---|---|---|
| `build.gradle.kts` → `ksp(libs.room.compiler)` | Room compiler | Generates DAO proxies and database implementations |
| `build.gradle.kts` → `testImplementation(libs.room.testing)` | `room-testing` | Enables `MigrationTestHelper` |
| `LiseurDatabase.kt` | All `Entity` classes | Registers the 91-version schema surface |
| `LiseurDatabase.kt` | `autoMigrations = [...]` | Room verifies clean auto-migrate paths |
| `LiseurDatabase.kt` | manual `Migration` objects | Performs incremental `ALTER TABLE` + backfills |
| `MigrationTest.kt` | `LATEST = 91` | Verifies every released schema migrates to head |
| `91.json` | Entity models | Consumed by schema validation and diff tooling |
| `AppContainer.kt` | `TranslationPresence.translationPresentUrls` | Supplies the `present` hook to two `SavedTranslations` instances |

```mermaid
flowchart LR
    GRADLE["build.gradle.kts<br/>room.compiler + room.testing"] --> KSP["KSP codegen"]
    ENTITY["@Database @Entity @Dao"] --> KSP
    KSP --> IMPL["*_Impl.kt"]
    KSP --> AMIG["AutoMigration_*_Impl.kt"]
    MIG["Manual Migrations"] --> RUNTIME["Room runtime"]
    SCHEMA["schemas/*.json"] --> RUNTIME
    TEST["MigrationTest.kt"] --> IMPL
    TEST --> SCHEMA
    CONTAINER["AppContainer.kt"] --> PRESENT["translationPresentUrls"]
    PRESENT --> TRCACHE["TranslationCacheDatabase present hook"]
```

**Diagram sources**
- [build.gradle.kts:340-360](file://app/build.gradle.kts#L340-L360)
- [LiseurDatabase.kt:1-60](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt#L1-L60)
- [MigrationTest.kt:2320-2328](file://app/src/test/kotlin/com/chmouel/liseur/data/db/MigrationTest.kt#L2320-L2328)
- [AppContainer.kt:245-252](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L245-L252)

**Section sources**
- [build.gradle.kts:340-360](file://app/build.gradle.kts#L340-L360)
- [MigrationTest.kt:1-50](file://app/src/test/kotlin/com/chmouel/liseur/data/db/MigrationTest.kt#L1-L50)

## Performance Considerations
- Composite indexes and uniqueness constraints reduce join cost and enforce identity at the database level: `(book_url, series_name)`-adjacent indexes on `books`, `(book_id, id)` on `annotations`, `(peer_id)` on `sync_peer_state`, unique `remote_session_id` on `reading_sessions`, and multi-column indexes on vocabulary sync/staged tables.
- Idempotent updates via `MAX(duration_ms, ...)` on sessions, conditional column existence checks (`if ("x" !in connection.columnsOf("table"))`) in migrations, and `IGNORE` conflict strategies on imports avoid redundant work and rolling-back errors.
- The `bookOrbit*` internal mutexes serialize conflicting cross-thread access across position, traversal, status, and annotation streams so that concurrent BookOrbit operations do not corrupt ordered state.
- Storing large blobs as JSON strings (locator, metadata snapshots, payloads) means queries do not inspect inside arrays, keeping SQL simple and predictable.
- The translation cache presence probe performs one filesystem stat per absent URL on `Dispatchers.IO`; batched filtering avoids blocking the main thread.

## Troubleshooting Guide
Common failure modes and their mitigations:

| Symptom | Cause | Mitigation |
|---|---|---|
| Upgrades drop reading positions | Migration that alters `reading_progress` unexpectedly | `exportSchema = true` plus `MigrationTest` replay catches unexpected column loss |
| Uploaded hours lost after a neighbour refusal | Old behaviour suppressed entire batches | `session_refusal` is per-peer and per-item; `DELETE` cascade removes only the named sitting |
| Upload prompt loops forever | Refusal forgotten once server says no | `upload_refusal` keyed by `(book_url, account_key)`, suppressed while digest matches |
| Duplicate notes on re-import | Import replaces existing rows | `OnConflictStrategy.IGNORE` in `insertMissing` |
| Wrong page number propagated to server | Full-row rewrite timestamps the mark | `setPosition(id, position)` rewrites only the printed column |
| Cross-device session identity collides | Multiple sessions without deterministic id | `assignRemoteSessionIdIfNull(id, sid)` assigns once; unique index guards inserts |
| Restored DB on another phone loses kosync credentials | `key_cipher` sealed with local Keystore | `credentials` returns `null` safely |
| Catalog refresh restores reader series | Missing override flag | `series_override` checked before applying catalog series claims |
| Web-novel cached translations vanish on restart | Cache assumed shelved | `TranslationPresence.translationPresentUrls` augments shelf results with still-present EPUB paths |

**Section sources**
- [ReadingSession.kt:100-200](file://app/src/main/kotlin/com/chmouel/liseur/data/db/ReadingSession.kt#L100-L200)
- [TranslationPresence.kt:14-35](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/TranslationPresence.kt#L14-L35)

## Data Lifecycle, Retention, and Wire-Schema Reconciliation

### Lifecycle
- **Books**: created on import or catalogue refresh; `localUri` populated on download completion and cleared on removal. `workId` and `identityAuthor` disambiguate replaced files. Archived books keep `archived_at` but remain synced and retain their place.
- **Progress**: `locators` and `totalProgression` survive downloads/removals because they are keyed by `book_url`. Pending states survive process death until the cursor commits.
- **Annotations**: attached to `book_id`; marks retained for a synthetic key can be moved with `moveBook(from, to)`.
- **Sessions**: open sessions are checkpointed periodically; crash-recovery counts orphaned open sessions and closes them deterministically. Imported sessions are excluded from sync; peer-derived sessions have `origin_device_id`.
- **Refusals**: live until the reader sees them (`seen_at`) or the account changes spelling; refusals tied to a dropped book cascade. `UNLINKED` refusals survive disconnects and are not cleared when the same account returns.
- **Peaks**: `furthest_position` persists historical observations; `PeakDelivery` acknowledgements are dropped at the server-reported floor.
- **Glossary**: local only; deleted with the book.
- **Evaluations**: retire edits with `retireEdits()`; retained identifiers bridge path reuse.
- **Translations**: `kept_translations` tracks job identity, generation, progress counters and the file's SHA-256 approved at the reader prompt so resuming skips recheck; failures are tracked per key and compared against `translated_sentences` so produced rows are never reported again. `translation_sync_state` remembers per-peer push cursors, `translation_rekey_moves` maps old sentence keys to new ones after a rekey, and `translation_account_clears` delays clears until the peer has caught up. The `present` hook decides which of these rows survive.

### Retention Expectations
- Reading positions and annotations are long-lived and preserved across catalogue refreshes.
- Pending sync state waits indefinitely until settled, guarded by explicit acks and revision numbers.
- Refusals are per-account and bounded by content digest comparison; `UNLINKED` refuses never block retries.
- Kosync peer credentials are single-row and sealed; old credential ciphertext becomes inert rather than leaking secrets.
- Translation rows survive unless the book falls out of `presentUrls` **and** is absent from `WebNovel.EPUB_DIR`. Because the presence probe also inspects unshelved EPUBs, reading a web novel without shelve-ing still keeps its cached sentences. `kept_translations.fingerprint` (added in `MIGRATION_5_6`) carries the approved file digest so resume can skip the full check.

### Wire-Schema Identifier Reconciliation
- `WorkAlias` pairs a local `Book` to the server's `work_id`, with `confidence` and `confirmed` controlling whether reading state is exchanged.
- `WorkAmbiguity` forces reader confirmation for low-confidence collisions before any destructive merge occurs.
- `SyncPeerState` keys agreements by `peer_id` naming the account, so one host signed into two accounts never adopts each other's agreements.
- `evaluation_sync.work_id` ties evaluation fields to the work; `retainIdentities(...)` seeds the association only when confirmed or high-confidence.
- `VocabularyWordSync.word_generation`, `VocabularyReviewSync.word_generation`, and staging rows carry generation numbers so stale messages cannot downgrade state.
- `KeptTranslation.identity` + `generation` identify a translation job; `invalidation()` bumps generations so downstream readers observe a fresh result.

### Concurrency Guards and Access Patterns
- Four internal mutexes on `LiseurDatabase`: `bookOrbitPositionMutex`, `bookOrbitTraversalMutex`, `bookOrbitStatusMutex`, `bookOrbitAnnotationMutex`.
- Access is exclusively through DAOs exposed on the database instance; DAOs encapsulate transactions (`@Transaction`), idempotent upserts (`@Upsert`), and defensive reads-before-writes.
- `SavedTranslations` serializes writes through `writes` so every write goes through a single path while reads take no lock; the `present` predicate is evaluated only by the caller during cleanup, not during normal reads.

### Known Gap: Migration Test Coverage
The migration suite tests every released schema forward to the latest version and exercises selected upgrade scenarios, but it does not assert every individual column transition for every intermediate pair. The `LATEST` constant must stay in lockstep with the declared `version = 91` of `LiseurDatabase`; otherwise the assertion would be meaningless. New migrations should extend coverage by adding targeted fixtures analogous to the existing ones (reading survival, pending sequence retention, metadata cascade, and contributor re-index). The separate translation cache, companion, Drive, Hardcover, text-fix, and web-novel databases are not covered by `MigrationTest` beyond the main database.

```mermaid
flowchart TD
    Change["Change entity/column"] --> Schema["Increment LiseurDatabase.version<br/>and add JSON schema"]
    Schema --> AutoMig{"Simple column add/drop?"}
    AutoMig -->|Yes| Declare["Declare AutoMigration(from,to)"]
    AutoMig -->|No| Manual["Add Migration object<br/>with ALTER + safe checks"]
    Manual --> Test["Update MigrationTest fixtures"]
    AutoMig --> Test
    Test --> Verify["Run runMigrationsAndValidate(LATEST)"]
    Verify --> Pass{"Passes?"}
    Pass -->|No| Fix["Fix migration/schema"]
    Pass -->|Yes| Ship["Ship together"]
```

[No sources needed since this diagram shows conceptual workflow, not actual code structure]

### Security Concerns
- **Encrypted accounts**: kosync credentials are stored as `key_cipher`, a Keystore-sealed hex-MD5 authentication key, never the plaintext password. Access goes through `CredentialCipher.decrypt(keyCipher)`, returning `null` when restored ciphertext cannot be opened.
- **Sanitized metadata**: upload reasons are described as pre-bounded and sanitized text before storage. `UploadRefusal.reason` is documented as "already bounded and sanitised".
- **Sanitized field lengths**: metadata serialization rounds through `snapshot.bounded()` before persisting strings/objects, limiting sizes.
- **Export scope**: `exportSchema = true` emits only structure — no live data — so schema inspection is safe.

## Conclusion
The Liseur persistence layer centers on a single, 91-version `LiseurDatabase` whose `@Database` declaration anchors every entity, auto-migration window, and exported schema. Specialized Feature databases isolate companion, Drive, Hardcover, text fix, web novel, translation, and quote concerns. Business rules are expressed as much in Kotlin type/property documentation as in SQL indexes: revision counters and acknowledgment flags prevent lost reads; content digests and per-account keys prevent repeated failed uploads; foreign keys and cascades keep children consistent; and the single-row kosync peer guarantees credentials are never persisted in plaintext. The combination of `exportSchema = true`, a 91-file `schemas/` tree, and `MigrationTest`'s replay loop provides a practical guarantee chain for surviving upgrades. Care should be taken to keep `LATEST` synchronized with the declared version and to grow migration fixtures alongside schema changes so that accidental column loss across upgrades remains a CI failure rather than a production surprise.

For the translation cache specifically, survival of cached translations depends entirely on the `present` predicate supplied at construction. That predicate was refactored into `TranslationPresence.translationPresentUrls` and is invoked from `AppContainer.kt` for both the whole-book translation and companion translation flows — the callers are unchanged, and only the implementation of EPUB-presence detection moved into a shared helper so unshelved web-novel files living under `WebNovel.EPUB_DIR` continue to protect their cached sentences.