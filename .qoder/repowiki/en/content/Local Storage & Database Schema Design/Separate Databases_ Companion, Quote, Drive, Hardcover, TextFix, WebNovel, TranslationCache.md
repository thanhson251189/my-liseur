# Separate Databases: Companion, Quote, Drive, Hardcover, TextFix, WebNovel, TranslationCache

<cite>
**Referenced Files in This Document **
- [CompanionStore.kt](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionStore.kt)
- [CompanionDatabase schema 5.json](file://app/schemas/com.chmouel.liseur.companion.CompanionDatabase/5.json)
- [QuoteDatabase.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/QuoteDatabase.kt)
- [QuoteDatabase schema 3.json](file://app/schemas/com.chmouel.liseur.data.quotes.QuoteDatabase/3.json)
- [DriveSyncDatabase.kt](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveSyncDatabase.kt)
- [DriveSyncDatabase schema 8.json](file://app/schemas/com.chmouel.liseur.drive.DriveSyncDatabase/8.json)
- [DRIVE_SYNC.md](file://docs/DRIVE_SYNC.md)
- [HardcoverDatabase.kt](file://app/src/play/kotlin/com/chmouel/liseur/hardcover/HardcoverDatabase.kt)
- [HardcoverDatabase schema 3.json](file://app/schemas/com.chmouel.liseur.hardcover.HardcoverDatabase/3.json)
- [ADR-0077](file://docs/adr/0077-hardcover-rating-review-sync.md)
- [TextFixData.kt](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixData.kt)
- [TextFixDatabase schema 2.json](file://app/schemas/com.chmouel.liseur.mytextfix.TextFixDatabase/2.json)
- [WebNovel.kt](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovel.kt)
- [WebNovelDatabase schema 3.json](file://app/schemas/com.chmouel.liseur.mywebnovel.WebNovelDatabase/3.json)
- [SavedTranslations.kt](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt)
- [TranslationCacheDatabase schema 6.json](file://app/schemas/com.chmouel.liseur.translate.TranslationCacheDatabase/6.json)
- [ADR-0071](file://docs/adr/0071-home-quotes-come-from-what-was-read.md)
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

The main application database is not the only persistent store on disk. Seven secondary Room namespaces keep their own files, schemas, versions, and entity graphs under `app/schemas/`. Each one has a distinct business purpose:

- `com.chmouel.liseur.companion.CompanionDatabase` holds companion summaries, chapter recaps, recap batches, queues, and per-book recall choices.
- `QuoteDatabase` stores short lines that Home surfaces after they are found in read content.
- `com.chmouel.liseur.drive.DriveSyncDatabase` tracks Google Drive synchronization wire entries, batch identifiers, conflicts, sessions, upload state, device identity, and highest logical clock values.
- `HardcoverDatabase` records Hardcover account linkage, edition selection, pending pushes, forgotten links, and two-way rating or review evaluation rows.
- `TextFixDatabase` stores find-and-replace rules that apply within this fork's reader.
- `WebNovelDatabase` tracks imported web novels, chapters, translations, and reading state.
- `TranslationCacheDatabase` caches sentence translations per book while supporting cross-device push watermarks and page translation mode selections.

Each database declares its version explicitly, exports its JSON schema, and defines migrations where required. The composition root constructs these databases alongside the primary `liseur.db`, so the separate storage decisions stay visible at runtime as well as in source control.

This document summarizes every tracked schema version, the exported snapshot count for each namespace, the entities it exposes, the table-level keys and indexes, and the retention expectations that arise from how rows are updated or deleted.

## Project Structure

The secondary databases share the same general pattern: an annotated Room class, one or more Kotlin entity models, optional DAOs, explicit migrations, and a snapshot directory containing one JSON file per schema version.

```mermaid
graph TB
    Liseur["Main Database<br/>liseur.db"]
    Companion["CompanionDatabase<br/>Companion cache"]
    Quote["QuoteDatabase<br/>quotes.db"]
    Drive["DriveSyncDatabase<br/>drive_sync.db"]
    Hardcover["HardcoverDatabase<br/>hardcover.db"]
    TextFix["TextFixDatabase<br/>mytextfix.db"]
    WebNovel["WebNovelDatabase<br/>mywebnovel.db"]
    Translate["TranslationCacheDatabase<br/>translations.db"]

    Liseur --> Companion
    Liseur --> Quote
    Liseur --> Drive
    Liseur --> Hardcover
    Liseur --> TextFix
    Liseur --> WebNovel
    Liseur --> Translate
```

[No sources needed since this diagram shows conceptual file ownership, not specific code structure]

Every snapshot path follows `app/schemas/<databaseClassName>/<version>.json`. The number of snapshots equals the final version reported by the corresponding `@Database` declaration.

| Database | Snapshot path | Tracked versions | Exported snapshots | File name | Schema version |
|---|---|---:|---:|---|---:|
| `com.chmouel.liseur.companion.CompanionDatabase` | `app/schemas/com.chmouel.liseur.companion.CompanionDatabase/` | 1–5 | 5 | — | 5 |
| `com.chmouel.liseur.data.quotes.QuoteDatabase` | `app/schemas/com.chmouel.liseur.data.quotes.QuoteDatabase/` | 1–3 | 3 | `quotes.db` | 3 |
| `com.chmouel.liseur.drive.DriveSyncDatabase` | `app/schemas/com.chmouel.liseur.drive.DriveSyncDatabase/` | 1–8 | 8 | `drive_sync.db` | 8 |
| `com.chmouel.liseur.hardcover.HardcoverDatabase` | `app/schemas/com.chmouel.liseur.hardcover.HardcoverDatabase/` | 1–3 | 3 | `hardcover.db` | 3 |
| `com.chmouel.liseur.mytextfix.TextFixDatabase` | `app/schemas/com.chmouel.liseur.mytextfix.TextFixDatabase/` | 1–2 | 2 | `mytextfix.db` | 2 |
| `com.chmouel.liseur.mywebnovel.WebNovelDatabase` | `app/schemas/com.chmouel.liseur.mywebnovel.WebNovelDatabase/` | 1–3 | 3 | `mywebnovel.db` | 3 |
| `com.chmouel.liseur.translate.TranslationCacheDatabase` | `app/schemas/com.chmouel.liseur.translate.TranslationCacheDatabase/` | 1–6 | 6 | `translations.db` | 6 |

**Section sources**
- [CompanionDatabase schema 5.json:1-10](file://app/schemas/com.chmouel.liseur.companion.CompanionDatabase/5.json#L1-L10)
- [QuoteDatabase.kt:101-107](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/QuoteDatabase.kt#L101-L107)
- [QuoteDatabase schema 3.json:1-10](file://app/schemas/com.chmouel.liseur.data.quotes.QuoteDatabase/3.json#L1-L10)
- [DriveSyncDatabase.kt:20-55](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveSyncDatabase.kt#L20-L55)
- [DriveSyncDatabase schema 8.json:1-12](file://app/schemas/com.chmouel.liseur.drive.DriveSyncDatabase/8.json#L1-L12)
- [HardcoverDatabase schema 3.json:1-10](file://app/schemas/com.chmouel.liseur.hardcover.HardcoverDatabase/3.json#L1-L10)
- [TextFixData.kt:61-74](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixData.kt#L61-L74)
- [TextFixDatabase schema 2.json:1-10](file://app/schemas/com.chmouel.liseur.mytextfix.TextFixDatabase/2.json#L1-L10)
- [WebNovelDatabase schema 3.json:1-10](file://app/schemas/com.chmouel.liseur.mywebnovel.WebNovelDatabase/3.json#L1-L10)
- [SavedTranslations.kt:376-391](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L376-L391)
- [TranslationCacheDatabase schema 6.json:1-10](file://app/schemas/com.chmouel.liseur.translate.TranslationCacheDatabase/6.json#L1-L10)

## Core Components

### CompanionDatabase: character profiles, summaries, passage index, and catalog state

Version 5 documents five tables plus a choice row referenced through DAO queries.

| Table | Primary key | Notable columns | Indexes | Business role |
|---|---|---|---|---|
| `chapter_recap` | `book_url`, `unit_key` | `unit`, `content_sha`, `server_id`, `model`, `format`, `json`, `saved_at`, `used_at` | `used_at` | Caches one finished chapter recap per server model and format so later reads can reuse it. |
| `recap_part` | `book_url`, `unit_key`, `batch_index` | `batch_count`, `content_sha`, `server_id`, `model`, `format`, `json`, `saved_at` | none declared | Retains a long chapter part when generation was interrupted, avoiding another full request. |
| `recap_queue` | `book_url`, `unit_key` | `unit`, `content_sha`, `enqueued_at` | none declared | Holds finished chapters waiting for recap work. |
| `story_summary` | `book_url`, `key` | `level`, `lo`, `hi`, `content_sha`, `recap_format`, `summary_format`, `deps`, `text`, `saved_at`, `used_at`, `detail` | `used_at` | Stores windowed story summaries keyed by the chapters they came from. |
| `recap_choice` | `book_url` | `enabled` | none declared | Stores the reader's per-book recap preference independent of global settings. |

Two DAO queries also use `kept_translations`, which means the companion module refers to a table maintained by `TranslationCacheDatabase`. That cross-namespace boundary is intentional: the summary/recap side depends on kept translation state without owning its schema.

Retention relies on SHA fingerprints, format markers, `used_at` timestamps, `save_at` ordering, explicit deletion by book URL, and an explicit removal path that deletes queue rows whose books are no longer enabled.

**Section sources**
- [CompanionStore.kt:31-124](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionStore.kt#L31-L124)
- [CompanionStore.kt:125-198](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionStore.kt#L125-L198)
- [CompanionDatabase schema 5.json:1-200](file://app/schemas/com.chmouel.liseur.companion.CompanionDatabase/5.json#L1-L200)

### QuoteDatabase: home-screen quotes from read content

`QuoteDatabase.version` is 3. The module comment makes the retention expectation explicit: everything here is recomputed from the current books, stays out of backups and sync, and does not need migration when the scoring algorithm changes.

| Table | Primary key | Notable columns | Indexes | Business role |
|---|---|---|---|---|
| `book_quote` | `book_url`, `ord` | `text`, `locator_json`, `total_progression`, `chapter`, `score`, `work_id` | none | One quote line, including the locator and the score used for Home presentation. |
| `book_quote_scan` | `book_url` | `scanned_through`, `version`, `usable`, `scanned_at`, `work_id` | none | Tracks how far scanning reached and whether the book can be walked again. |

The primary design point is `work_id` duplication on both the quote row and the scan row. A replaced book keeps the same URL, so the work identifier attached directly to the line prevents old words from being displayed with a new title.

Deletion is always by `book_url`, either individually or for a list. A single transaction clears all quotes for a URL before upserting the replacement set and recording the new scan state.

**Section sources**
- [QuoteDatabase.kt:12-58](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/QuoteDatabase.kt#L12-L58)
- [QuoteDatabase.kt:59-107](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/QuoteDatabase.kt#L59-L107)
- [QuoteDatabase schema 3.json:10-119](file://app/schemas/com.chmouel.liseur.data.quotes.QuoteDatabase/3.json#L10-L119)
- [ADR-0071](file://docs/adr/0071-home-quotes-come-from-what-was-read.md)

### DriveSyncDatabase: HLC-backed synchronization wire entries

`DriveSyncDatabase.version` is 8 and the class is placed under the Play source set so the F-Droid build never compiles Drive tables. It also deliberately avoids Android cloud backup and device transfer so every installation owns its own `drive_install.device_id`.

| Table | Primary key | Notable columns | Indexes | Business role |
|---|---|---|---|---|
| `drive_install` | `id` | `device_id`, `created_at` | none | Stable per-install identity required for drive setup. |
| `drive_account` | `permission_id` | `email`, `state`, `connected_at`, `last_success_at`, `last_error`, `folder_id`, `start_page_token`, `next_seq`, `manifest_file_id`, `snapshot_through_seq`, `deltas_since_snapshot`, `hlc_wall_ms`, `hlc_counter`, `metered_transfers`, `upload_selection_at`, `pending_switch_previous_state` | none | Per-Google-account state, sequence numbering, snapshot depth, delta accounting, and highest logical clock counters. |
| `drive_device` | `permission_id`, `device_id` | `label`, `manifest_file_id`, `app_version_code`, `snapshot_through_seq`, `last_seen_at` | none | Device registry owned by an account. |
| `drive_cursor` | defined by schema | cursor position | defined by schema | Sync progress state. |
| `drive_file` | defined by schema | metadata and catalog relationship | defined by schema | Catalog and file mapping record. |
| `drive_outbox` | defined by schema | outgoing payload | defined by schema | Upload queue awaiting response. |
| `drive_record_state` | defined by schema | version fingerprint, last HLC, authoring HLC, body JSON, held marker | defined by schema | Record lineage and conflict resolution history. |
| `drive_resolution` | defined by schema | permission/domain/key/fingerprint tie | defined by schema | Resolves a conflicting record state to one authoritative fingerprint. |
| `drive_conflict` | defined by schema | remote op, remote seq, remote ancestors, remote references | defined by schema | Opened conflict still knows what it was resolving against. |
| `drive_session_ack` | defined by schema | session acknowledgment state | defined by schema | Confirms an uploaded batch or session step. |
| `drive_upload` | defined by schema | batch id and auto-selection flag | defined by schema | Pending transfer offer backed by a user-driven acceptance timestamp. |

Version 7 separated authoring clock values (`version_hlc`) from the highest observed clock (`last_hlc`). Migration 6 → 7 backfills only verifiable authoring clocks; unverified rows remain NULL. Migration 5 → 6 added a hold flag so a retained record survives until a catalog tombstone precedes its book restoration.

Migration 4 → 5 introduced `upload_selection_at` and marked existing queue rows manually picked. Migration 3 → 4 added remote envelope fields so reopened conflicts remember their original target.

Batch IDs, conflict IDs, and work keys travel through wire records rather than through the main library database. Reconciliation is driven by `last_hlc`, `version_hlc`, resolutions, and sequence-based deltas.

**Section sources**
- [DriveSyncDatabase.kt:1-19](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveSyncDatabase.kt#L1-L19)
- [DriveSyncDatabase.kt:20-55](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveSyncDatabase.kt#L20-L55)
- [DriveSyncDatabase.kt:56-186](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveSyncDatabase.kt#L56-L186)
- [DriveSyncDatabase schema 8.json:1-200](file://app/schemas/com.chmouel.liseur.drive.DriveSyncDatabase/8.json#L1-L200)
- [DRIVE_SYNC.md](file://docs/DRIVE_SYNC.md)

### HardcoverDatabase: rating and review evaluation rows

`HardcoverDatabase.version` is 3. Two additional tables beyond account, link, owner, pending, and forgetting state live under ADR-0077.

| Table | Primary key | Notable columns | Indexes | Business role |
|---|---|---|---|---|
| `hardcover_account` | `id` | `user_id`, `username`, `token_cipher`, `added_at`, `auto_sync`, `token_refused` | none | Single-row account credential and connection preferences. |
| `hardcover_book` | `book_url` | `hardcover_book_id`, `edition_id`, `edition_title`, `edition_pages`, `excluded`, `pushed_at`, `pushed_rating`, `dates_pending`, `edition_chosen`, `imported_cover_url`, `imported_cover_sha256` | none | Edition selection and push tracking per local book. |
| `hardcover_links_owner` | `id` | `user_id` | none | Binds edition links to a user across reconnects. |
| `hardcover_pending` | `book_url` | `queued_at` | none | Serializes rate-limited push attempts. |
| `hardcover_forgetting` | `book_url` | none | none | Prevents use of an outdated edition during a linking transaction. |
| `hardcover_evaluation` | `book_url`, `field` | `base_local`, `base_remote`, `has_base`, `conflict`, `conflict_local`, `conflict_remote`, `remote_too_long` | none | Two-way base/conflation state for one rating or one review per book. |

The composite key `book_url` + `field` is essential because a book carries at least two field values: rating and review. Evaluation rows survive even when the direct Hardcover book link is removed, so reconciliation can continue once the link returns.

A push sets `dates_pending`, updates pushed timestamps and ratings, then clears the pending flags. Conflict rows carry both sides of the disagreement and a boolean indicating whether a remote value exceeded the length limit.

**Section sources**
- [HardcoverDatabase.kt:18-124](file://app/src/play/kotlin/com/chmouel/liseur/hardcover/HardcoverDatabase.kt#L18-L124)
- [HardcoverDatabase schema 3.json:10-280](file://app/schemas/com.chmouel.liseur.hardcover.HardcoverDatabase/3.json#L10-L280)
- [ADR-0077](file://docs/adr/0077-hardcover-rating-review-sync.md)

### TextFixDatabase: rule store and engine preference

`TextFixDatabase.version` is 2. Version 1 → 2 adds the regex flag, defaulting older rows to disabled behavior.

| Table | Primary key | Notable columns | Indexes | Business role |
|---|---|---|---|---|
| `text_fix_rules` | `id` (auto-generated) | `find`, `replace`, `is_regex`, `book_url`, `book_title`, `enabled`, `updated_at` | `book_url` | Fork-specific word or pattern substitution applied by the text-processing engine. |

There is exactly one entity but three related concerns inside it:

1. **Rule store.** `find` and `replace` define a transformation.
2. **Scope.** A null `book_url` applies globally; a non-null URL limits it to one book. `book_title` exists mainly so the manager can name the scoped rule.
3. **Engine preference.** `is_regex` lets the matching engine treat patterns differently without changing the surrounding DAO layer.

Retention is based on `updated_at` ordering, explicit row deletion, and per-book deletion. Because the database is isolated behind a dedicated filename, removing this fork removes its file and its data.

**Section sources**
- [TextFixData.kt:12-60](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixData.kt#L12-L60)
- [TextFixData.kt:61-74](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixData.kt#L61-L74)
- [TextFixDatabase schema 2.json:10-83](file://app/schemas/com.chmouel.liseur.mytextfix.TextFixDatabase/2.json#L10-L83)

### WebNovelDatabase: imported chapter models and reading state

`WebNovelDatabase.version` is 3. It is initialized lazily by the `WebNovel` singleton and registers migrations 1 → 2 and 2 → 3.

| Table | Primary key | Notable columns | Indexes | Business role |
|---|---|---|---|---|
| `web_books` | `book_key` | `source_id`, `book_path`, `file_slug`, `title`, `author`, cover paths, status, description, total chapters, downloaded chapters, `epub_path`, `shelved`, `favorite`, `last_opened_at`, `updated_at` | `epub_path`, `last_opened_at` | Imported web novel metadata, shelf state, and generated EPUB location. |
| `web_chapters` | `book_key`, `chapter_index` | `chapter_path`, `title`, `content_text`, `downloaded_at` | `book_key` | Downloaded or cached chapter skeleton or full text. |
| `web_translations` | `cache_key` | `translated_text`, `updated_at` | none | Lightweight translation result cache tied to chapters. |

The `epub_path` index supports quick validation during rebuild, while `last_opened_at` orders recent activity. Chapters are identified by a `(book_key, chapter_index)` pair so re-downloads replace earlier content instead of appending duplicates.

State management spans three layers:

- Book rows carry durable import state, favorite/shelve state, and generated file paths.
- Chapter rows carry download timestamps and optional inline text.
- Translation rows hold process-scoped cached results that can be cleared when the Moxhi model changes.

**Section sources**
- [WebNovel.kt:32-110](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovel.kt#L32-L110)
- [WebNovelDatabase schema 3.json:10-232](file://app/schemas/com.chmouel.liseur.mywebnovel.WebNovelDatabase/3.json#L10-L232)

### TranslationCacheDatabase: sentence cache, push watermarks, and page modes

`TranslationCacheDatabase.version` is 6 and its class documentation explains why it lives outside `liseur.db`: a cache that can always be regenerated must not be included in backups.

| Table | Primary key | Notable columns | Indexes | Business role |
|---|---|---|---|---|
| `translated_sentences` | `book_url`, `key` | `translation`, `used_at`, `saved_at` (default 0) | `used_at`, `saved_at` | Per-sentence translation with read-time update and cross-device save watermark. |
| `page_translation_modes` | `book_url` | `source`, `target`, `updated_at` | none | Per-book saved translation source/target selection. |
| `translation_sync_state` | `peer_id`, `book_url` | `work_id`, `pushed_saved_at`, `pushed_rowid`, `pull_cursor` | none | Push and pull watermarks per peer-per-book pair. |
| `translation_rekey_moves` | `from_key`, `to_key` | none | none | Ordered rekey mapping for changed sentence fingerprints. |
| `translation_account_clears` | `peer_id`, `work_id` | `generation` | none | Account-owned sentence clear requests. |
| `kept_translations` | defined by schema | book association | defined by schema | Allows selected books to escape automatic pruning. |
| `kept_failures` | defined by schema | failure association | defined by schema | Records failed books so cache accounting includes them. |

The composite key on `book_url` + `key` pairs the cached result with both the book and the deterministic inputs that produced it: service, model, languages, context, and sentence. The `used_at` index supports oldest-first pruning, while the `saved_at` index supports incremental push queries.

Retention has three distinct behaviors:

1. **Read-based churn.** `used_at` advances when a translation is looked up, making older sentences eligible for trimming.
2. **Save-based replication.** Rows with `saved_at = 0` come from peers and preserve their original save time, preventing them from being pushed back.
3. **Account-level pruning.** Non-kept books are trimmed first by `used_at`, falling back to row id for stable ordering among equal timestamps.

Version 3 introduces `saved_at` and the cross-device sync state, mapping pre-upgrade sentences' last read time into `saved_at` so they become sharable exactly once. Versions 4, 5, and 6 add account clear requests, kept-translation support, and supporting indexing.

**Section sources**
- [SavedTranslations.kt:33-95](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L33-L95)
- [SavedTranslations.kt:96-369](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L96-L369)
- [SavedTranslations.kt:376-391](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L376-L391)
- [TranslationCacheDatabase schema 6.json:1-200](file://app/schemas/com.chmouel.liseur.translate.TranslationCacheDatabase/6.json#L1-L200)

## Architecture Overview

All seven databases are constructed through `Room.databaseBuilder` calls. Some are accessed through singleton modules; others expose DAOs directly from the database class. The Play-only variants do not compile into F-Droid builds.

```mermaid
flowchart TD
    App["Application / Feature Module"]
    MainDb["LiseurDatabase<br/>liseur.db"]
    Comp["CompanionDatabase"]
    Quot["QuoteDatabase"]
    Drv["DriveSyncDatabase"]
    Hard["HardcoverDatabase"]
    Fix["TextFixDatabase"]
    Web["WebNovelDatabase"]
    Trans["TranslationCacheDatabase"]

    App --> MainDb
    App --> Comp
    App --> Quot
    App --> Drv
    App --> Hard
    App --> Fix
    App --> Web
    App --> Trans

    Comp -->|"reads kept translations"| Trans
```

[No sources needed since this diagram shows ownership relationships, not exact method call flow]

### Composition-root integration

The composition root imports every secondary database alongside the primary database. This makes the following contracts explicit:

| Responsibility | Owner | Backup / sync exposure |
|---|---|---|
| Character profiles and summaries | `CompanionDatabase` | Backed up because it reflects meaningful companion state. |
| Home-screen quotes | `QuoteDatabase` | Excluded from backup and sync because content is recomputable. |
| Drive synchronization | `DriveSyncDatabase` | Excluded from device transfer and cloud backup so install identity stays fresh. |
| Hardcover linkage and evaluations | `HardcoverDatabase` | Linked to account credentials stored separately. |
| Text fix rules | `TextFixDatabase` | Removed completely when the fork is removed. |
| Web novel chapters | `WebNovelDatabase` | Local import artifact. |
| Translation cache and push watermarks | `TranslationCacheDatabase` | Explicitly excluded from backups. |

**Section sources**
- [CompanionStore.kt:280-296](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionStore.kt#L280-L296)
- [QuoteDatabase.kt:101-107](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/QuoteDatabase.kt#L101-L107)
- [DriveSyncDatabase.kt:20-55](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveSyncDatabase.kt#L20-L55)
- [HardcoverDatabase.kt:257-280](file://app/src/play/kotlin/com/chmouel/liseur/hardcover/HardcoverDatabase.kt#L257-L280)
- [TextFixData.kt:61-74](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixData.kt#L61-L74)
- [WebNovel.kt:32-54](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovel.kt#L32-L54)
- [SavedTranslations.kt:376-391](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L376-L391)

## Detailed Component Analysis

### CompanionDatabase: recap lifecycle and used-at retention

```mermaid
sequenceDiagram
    participant Reader as "Reader"
    participant Store as "CompanionStore"
    participant Dao as "CompanionRecapDao"
    participant Db as "CompanionDatabase"

    Reader->>Store: Finish chapter
    Store->>Db: Enqueue RecapQueueRow
    Note over Db: recap_queue(book_url, unit_key)

    Store->>Db: Put recap or recap parts
    Note over Db: chapter_recap(recap_parts) with used_at
    Store->>Dao: touch() used_at

    Reader->>Store: Request recap
    Store->>Dao: watchRecaps()/recap()
    Dao-->>Store: Existing cached recap

    Store->>Dao: firstBackupPage(nextBackupPage())
    Dao-->>Store: Pages ordered by used_at
    Store->>Db: Export older recaps
```

[No sources needed since this diagram describes a generic retrieval and caching workflow]

#### Complexity considerations

- Lookup is primarily by `book_url` and `unit_key`, supported by a composite primary key.
- Long-chapter batching uses a three-column composite key.
- Summary storage is bounded by `book_url` + `key`, with level partitioning handled at query time.
- Backup pagination relies on ordering by `used_at DESC`, followed by `book_url` and `unit_key` to establish a stable cursor.
- Forgetting operations filter by `content_sha` and `format`, ensuring old server outputs are not reused after a book file changes.

**Section sources**
- [CompanionStore.kt:31-124](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionStore.kt#L31-L124)
- [CompanionStore.kt:125-198](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionStore.kt#L125-L198)
- [CompanionDatabase schema 5.json:1-200](file://app/schemas/com.chmouel.liseur.companion.CompanionDatabase/5.json#L1-L200)

### QuoteDatabase: replacement-safe scan and quote emission

```mermaid
flowchart TD
    Start(["Scan book"]) --> CheckScan{"Scan state exists?"}
    CheckScan -->|Yes| CompareWork{"work_id unchanged?"}
    CompareWork -->|No| ClearUrls["Clear all quotes by book_url"]
    CompareWork -->|Yes| ScanRange["Walk range from scanned_through"]
    CheckScan -->|No| ClearUrls
    ScanRange --> EmitQuotes["Emit QuoteRow with work_id"]
    EmitQuotes --> UpsertScan["Upsert QuoteScanRow"]
    ClearUrls --> EmitQuotes
    UpsertScan --> End(["Home can display quotes"])
```

[No sources needed since this diagram represents conceptual scan flow, not exact DAO implementation]

Retention is intentionally simple. A scan row carries the same `work_id` as emitted quote rows. If a book is replaced, quotes from the previous work are still distinguishable, and clearing happens together with the new scan record. No background garbage collection is required.

**Section sources**
- [QuoteDatabase.kt:12-58](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/QuoteDatabase.kt#L12-L58)
- [QuoteDatabase.kt:59-107](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/QuoteDatabase.kt#L59-L107)
- [QuoteDatabase schema 3.json:10-119](file://app/schemas/com.chmouel.liseur.data.quotes.QuoteDatabase/3.json#L10-L119)

### DriveSyncDatabase: HLC reconciliation and upload queue

```mermaid
sequenceDiagram
    participant Device as "Local Device"
    participant Outbox as "DriveOutbox"
    participant State as "DriveRecordState"
    participant Resolution as "DriveResolution"
    participant Cloud as "Google Drive"

    Device->>Cloud: Upload batch
    Cloud-->>Device: Acknowledged sequence
    Device->>Outbox: Insert upload with batch id
    Device->>State: Record last_hlc and version_hlc
    Note over State: version_hlc filled only when verification matches
    Device->>Resolution: Write resolution fingerprint
    Cloud-->>Device: Conflict with newer remote
    Device->>State: Keep held record
    Device->>Resolution: Add remote_op and remote_seq

    loop Reconcile
        Device->>State: Read unverified version_hlc
        Device->>Cloud: Verify or fetch ancestor
        Device->>Resolution: Resolve latest fingerprint
    end
```

[No sources needed since this diagram maps reconciliation concepts rather than a single function]

Key properties of version 8:

- The account stores both wall-clock (`hlc_wall_ms`) and counter (`hlc_counter`) components of the highest logical clock.
- A snapshot cursor distinguishes manifest coverage from delta catch-up.
- Sequence numbers allow incremental deltas while `snapshot_through_seq` marks snapshot depth.
- Version 7 separates authoring clocks from observations, so a bumped highest clock cannot be mistaken for the authoring clock of a specific record.
- Conflicts preserve both sides and enough remote reference information to reopen and resolve later.

Retention is governed by sequence recovery, resolution fingerprints, hold markers, and the distinction between accepted uploads and rejected ones. There is no age-based purge; entries remain until reconciliation or manual cleanup.

**Section sources**
- [DriveSyncDatabase.kt:20-55](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveSyncDatabase.kt#L20-L55)
- [DriveSyncDatabase.kt:56-186](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveSyncDatabase.kt#L56-L186)
- [DriveSyncDatabase schema 8.json:1-200](file://app/schemas/com.chmouel.liseur.drive.DriveSyncDatabase/8.json#L1-L200)

### HardcoverDatabase: edition ownership and evaluation convergence

```mermaid
flowchart TD
    Link{"Book has hardcover_book entry?"}
    Link -->|No| ChooseEdition["Ask user or match edition"]
    Link -->|Yes| SkipMatch["Keep existing edition unless chosen locally"]
    ChooseEdition --> Queue["Insert HardcoverPending"]
    SkipMatch --> Queue
    Queue --> Push["Push rating or review"]
    Push --> BaseLocal{"Has local base?"}
    BaseLocal -->|Yes| Compare["Compare with remote base"]
    BaseLocal -->|No| MarkBase["Record base_local"]
    Compare --> Equal["No change"]
    Compare --> Disagree["Mark conflict_local / conflict_remote"]
    MarkBase --> Done(["Stable evaluation row per book_url + field"])
    Compare --> Done
    Equal --> Done
    Disagree --> Done
```

[No sources needed since this diagram expresses reconciliation logic, not an exact controller method]

Evaluation retention depends on three things:

1. The composite `(book_url, field)` ensures each metric survives independently.
2. `base_local`/`base_remote` mark the agreed baseline.
3. `conflict_*` columns isolate differing values until resolution.

If Hardcover rejects the token, `token_refused` stays true and the Services page can report it without failing subsequent queries.

**Section sources**
- [HardcoverDatabase.kt:18-124](file://app/src/play/kotlin/com/chmouel/liseur/hardcover/HardcoverDatabase.kt#L18-L124)
- [HardcoverDatabase.kt:125-256](file://app/src/play/kotlin/com/chmouel/liseur/hardcover/HardcoverDatabase.kt#L125-L256)
- [HardcoverDatabase schema 3.json:10-280](file://app/schemas/com.chmouel.liseur.hardcover.HardcoverDatabase/3.json#L10-L280)

### TextFixDatabase: rule scoping and indexed lookup

The rule table is small but affects rendering performance because it can run per paragraph or per section depending on usage.

| Concern | Column | Effect |
|---|---|---|
| Identity | `id` | Autoincrement row ID returned by upsert. |
| Transformation | `find`, `replace` | Source text and replacement text. Empty replacement deletes the match. |
| Matching mode | `is_regex` | Controls whether the engine interprets `find` as a regular expression. |
| Scope | `book_url`, `book_title` | Global rule or one scoped to a specific local book. |
| Control | `enabled` | Quick toggle without changing rule content. |
| Ordering | `updated_at` | Recent edits appear first in both observers and snapshots. |

The `book_url` index accelerates scoped rule queries and book-scoped deletions.

**Section sources**
- [TextFixData.kt:12-60](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixData.kt#L12-L60)
- [TextFixDatabase schema 2.json:10-83](file://app/schemas/com.chmouel.liseur.mytextfix.TextFixDatabase/2.json#L10-L83)

### WebNovelDatabase: import, chapter persistence, and generated EPUB state

```mermaid
classDiagram
    class WebBookEntity {
        +String bookKey
        +String sourceId
        +String bookPath
        +String title
        +String author
        +Boolean shelved
        +Boolean favorite
        +Long lastOpenedAt
    }

    class WebChapterEntity {
        +String bookKey
        +int chapterIndex
        +String chapterPath
        +String contentText
    }

    class WebTranslationEntry {
        +String cacheKey
        +String translatedText
    }

    WebBookEntity "1" --> "many" WebChapterEntity : "owns chapters"
    WebBookEntity "1" --> "many" WebTranslationEntry : "may have cached translations"
```

[No sources needed since this diagram visualizes domain concepts present in the snapshot schema]

Primary keys and indexes provide predictable behavior:

- `web_books.book_key` uniquely identifies one imported source entry.
- `web_chapters.book_key` + `chapter_index` gives stable chapter identity.
- `index_web_books_epub_path` makes rebuild checks fast.
- `index_web_books_last_opened_at` backs the recent-activity view.

Chapters may exist without inline `content_text`, allowing skeleton listings before full downloads. Translations are treated as a lightweight cache whose freshness is managed at startup.

**Section sources**
- [WebNovel.kt:32-110](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovel.kt#L32-L110)
- [WebNovelDatabase schema 3.json:10-232](file://app/schemas/com.chmouel.liseur.mywebnovel.WebNovelDatabase/3.json#L10-L232)

### TranslationCacheDatabase: pruning, replication, and mode state

```mermaid
flowchart TD
    Load(["Open translation cache"]) --> CountBooks["Count cached sentences"]
    CountBooks --> Characters["Sum translation bytes"]
    Characters --> IsKept{"Book in kept_translations?"}
    IsKept -->|Yes| Keep["Never prune this book"]
    IsKept -->|No| PruneByUsed["Prune oldest rows by used_at then rowid"]
    PruneByUsed --> Budget{"Within memory budget?"}
    Budget -->|No| PruneByUsed
    Budget -->|Yes| Ready["Cache ready for reads and pushes"]
```

[No sources needed since this diagram shows a high-level retention strategy derived from multiple queries]

The most important durability decision is that `saved_at` distinguishes local saves from peer pulls. Because `putPulled` uses `OnConflictStrategy.IGNORE`, a local translation is never overwritten by an incoming copy, preserving both the locally authored text and the local save watermark.

The push watermark is the `(saved_at, rowid)` pair, not just the millisecond timestamp. Rows sharing a save timestamp are sent by ascending row id, so acknowledgments advance deterministically.

**Section sources**
- [SavedTranslations.kt:33-95](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L33-L95)
- [SavedTranslations.kt:96-369](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L96-L369)
- [SavedTranslations.kt:376-406](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L376-L406)
- [TranslationCacheDatabase schema 6.json:1-200](file://app/schemas/com.chmouel.liseur.translate.TranslationCacheDatabase/6.json#L1-L200)

## Dependency Analysis

### Cross-namespace dependencies

Most secondary databases are self-contained. The clearest explicit cross-namespace dependency is `CompanionDatabase` referring to `kept_translations`, a table belonging to `TranslationCacheDatabase`. Other implicit interactions are indirect:

- Home UI consumes `QuoteDatabase` after the reader writes new scans.
- Drive synchronization touches files represented by rows in the main database without owning those rows.
- Hardcover linkage connects `hardcover_book.book_url` to a local book URL, again pointing outward rather than defining a foreign key.

```mermaid
graph LR
    Companion["CompanionDatabase"]
    Translation["TranslationCacheDatabase"]
    Main["LiseurDatabase"]
    Quote["QuoteDatabase"]
    Drive["DriveSyncDatabase"]
    Hardcover["HardcoverDatabase"]
    TextFix["TextFixDatabase"]
    WebNovel["WebNovelDatabase"]

    Companion -.->|"reads kept_translations"| Translation
    Quote --> Main
    Hardcover --> Main
    Drive --> Main
    WebNovel --> Main
    TextFix --> Main
```

[No sources needed since this diagram represents structural coupling, not compiled Java/Kotlin type dependencies]

### External constraints

| Database | Build constraint | Backup constraint | Key external identity |
|---|---|---|---|
| Companion | Always available | Backed up | Companion server and model output formats |
| Quote | Always available | Excluded from backups | Work identifier embedded in scan and quote rows |
| Drive | Play source set only | Excluded from device transfer | `drive_install.device_id` |
| Hardcover | Play source set only | Linked to account tokens | Hardcover library and edition identifiers |
| TextFix | Always available | Owned by fork | None |
| WebNovel | Always available | Import artifact | Source ID and book path |
| TranslationCache | Always available | Excluded from backups | Peer identity and sentence key |

**Section sources**
- [CompanionStore.kt:150-198](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionStore.kt#L150-L198)
- [QuoteDatabase.kt:98-107](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/QuoteDatabase.kt#L98-L107)
- [DriveSyncDatabase.kt:1-19](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveSyncDatabase.kt#L1-L19)
- [SavedTranslations.kt:370-391](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L370-L391)

## Performance Considerations

These databases were designed around different access patterns, and their indexes reflect those patterns.

### Index justification

| Database | Index | Access pattern |
|---|---|---|
| Companion | `chapter_recap.used_at` | Backup pagination and oldest-first export. |
| Companion | `story_summary.used_at` | Summary aging and backup order. |
| TextFix | `text_fix_rules.book_url` | Scoped rule retrieval and per-book deletion. |
| TranslationCache | `translated_sentences.used_at` | Oldest-first pruning. |
| TranslationCache | `translated_sentences.saved_at` | Watermark queries for unsent translations. |
| WebNovel | `web_books.epub_path` | Fast existence check before rebuild. |
| WebNovel | `web_books.last_opened_at` | History ordering. |
| WebNovel | `web_chapters.book_key` | Per-book chapter queries. |

### Locking and concurrency

- `WebNovel` guards EPUB generation by `book_key` mutex so concurrent opening cannot trigger duplicate builds.
- `CompanionStore` uses a coroutine lock around recap operations.
- `HardcoverPending` serializes pushes so bursty reads do not generate bursty API traffic.
- Drive synchronization uses sequences and acknowledged batches rather than locking across devices.

### Storage growth controls

- Companion recaps are aged by `used_at` and purged by old content SHA and format.
- Quote data is regenerated, not retained indefinitely.
- Drive records retain reconciliation history until resolved or manually cleaned.
- Hardcover evaluation rows are per book per field and remain until reconciled.
- Text fix rules grow linearly with user-authored replacements.
- Web novel chapters can grow with imported content.
- Translation cache prunes non-kept books by `used_at`.

[No sources needed since this section provides architectural guidance rather than analyzing a specific file]

## Troubleshooting Guide

### Upgrade failures

Room reports migration problems through the schema version and `identity_hash`. When an upgrade fails:

1. Locate the target database class.
2. Read the `@Database.version` constant.
3. Compare it with the latest snapshot file in `app/schemas/<DatabaseName>/`.
4. Inspect the listed `Migration` objects, starting from version 1.
5. Check `autoMigrations`, which Drive version 8 already uses for 7 → 8.
6. Confirm whether each migration is actually registered in `MIGRATIONS` or passed to `.addMigrations(...)`.

| Database | Registration | Migration complexity |
|---|---|---|
| Companion | Registered by schema generation | Managed by DAO-layer inserts and explicit queries |
| Quote | Registered by schema generation | Intentionally small because content is recomputable |
| Drive | `MIGRATION_1_2` through `MIGRATION_6_7` via `addMigrations` | Verifies canonical JSON to assign `version_hlc` |
| Hardcover | Schema-driven version 3 | Mostly additions and defaults |
| TextFix | `MIGRATION_1_2` via `addMigrations` | Single nullable-to-default column |
| WebNovel | `MIGRATION_1_2`, `MIGRATION_2_3` via `addMigrations` | Import and chapter schema evolution |
| TranslationCache | `MIGRATION_1_2` through later migrations | Adds columns, indices, and auxiliary tables |

### Drive reconciliation stuck

Common causes include:

- `last_hlc` advanced past a record whose authoring clock could not be verified.
- A conflict was opened against a remote sequence that has since been compacted.
- `version_hlc` remained NULL because the record could not match its expected fingerprint.
- A dropped `drive_outbox` row left a gap between sent batches and acknowledged sequences.

Recovery relies on `drive_conflict.remote_op`, `remote_seq`, `remote_anc_json`, and `remote_res_refs_json` restoring context after compaction.

**Section sources**
- [DriveSyncDatabase.kt:56-186](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveSyncDatabase.kt#L56-L186)
- [DriveSyncDatabase schema 8.json:1-200](file://app/schemas/com.chmouel.liseur.drive.DriveSyncDatabase/8.json#L1-L200)

### Quotes shown for the wrong book

This usually occurs when a URL-replaced book keeps a `work_id` mismatch. The intended protection is already on the `QuoteRow.work_id` field, so the first diagnostic step is confirming both rows carry the same identifier and that `replace(scan, rows)` ran atomically.

**Section sources**
- [QuoteDatabase.kt:12-58](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/QuoteDatabase.kt#L12-L58)
- [QuoteDatabase.kt:59-100](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/QuoteDatabase.kt#L59-L100)

### Missing translations after peer pull

Check `saved_at`:

- `saved_at > 0` means this device saved it.
- `saved_at == 0` means it originated from a peer and should not be pushed back.
- A refreshed peer copy updates only rows with `saved_at == 0` and differing text.

The `(saved_at, rowid)` watermark determines what has already been acknowledged.

**Section sources**
- [SavedTranslations.kt:33-95](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L33-L95)
- [SavedTranslations.kt:96-180](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L96-L180)

## Conclusion

Seven secondary Room databases give each feature a durable graph matched to its retention and synchronization requirements:

- `CompanionDatabase.version 5` preserves generated story intelligence keyed by book and unit while aging by access time.
- `QuoteDatabase.version 3` stores recomputable quotes and scan progress safely across book replacements.
- `DriveSyncDatabase.version 8` carries sequence, snapshot, batch, conflict, device, and HLC state required for resilient Drive synchronization.
- `HardcoverDatabase.version 3` records account linkage, edition choice, pending pushes, and evaluation divergence.
- `TextFixDatabase.version 2` isolates editor rules from upstream schema changes.
- `WebNovelDatabase.version 3` manages imported books, chapters, and lightweight translation caches.
- `TranslationCacheDatabase.version 6` separates read-based caching, peer-pull semantics, push watermarks, and per-page translation mode.

The important consistency rule is that shared references, such as book URLs, remain logical pointers rather than relational constraints. Retention is expressed by timestamps, fingerprints, workflow state, and explicit removal queries instead of cascades. This makes the data easy to reason about locally while staying safe across drives, accounts, and reinstallations.