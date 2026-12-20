# Hardcover Integration (Play Only)

<cite>
**Referenced Files in This Document**
- [HardcoverDatabase.kt](file://app/src/play/kotlin/com/chmouel/liseur/hardcover/HardcoverDatabase.kt)
- [HardcoverClient.kt](file://app/src/play/kotlin/com/chmouel/liseur/hardcover/HardcoverClient.kt)
- [HardcoverEvaluationPlan.kt](file://app/src/play/kotlin/com/chmouel/liseur/hardcover/HardcoverEvaluationPlan.kt)
- [HardcoverDetailsUpdate.kt](file://app/src/play/kotlin/com/chmouel/liseur/hardcover/HardcoverDetailsUpdate.kt)
- [PersonalEvaluation.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/PersonalEvaluation.kt)
- [BookEvaluation.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookEvaluation.kt)
- [HardcoverDatabase v1 schema](file://app/schemas/com.chmouel.liseur.hardcover.HardcoverDatabase/1.json)
- [HardcoverDatabase v2 schema](file://app/schemas/com.chmouel.liseur.hardcover.HardcoverDatabase/2.json)
- [HardcoverDatabase v3 schema](file://app/schemas/com.chmouel.liseur.hardcover.HardcoverDatabase/3.json)
- [ADR 0075 – Hardcover reading tracker](file://docs/adr/0075-hardcover-reading-tracker.md)
- [ADR 0076 – Hardcover catalogue details update](file://docs/adr/0076-hardcover-details-update.md)
- [ADR 0077 – Hardcover rating and review sync](file://docs/adr/0077-hardcover-rating-review-sync.md)
</cite>

## Table of Contents

1. [Introduction](#introduction)
2. [Project Structure](#project-structure)
3. [Core Components](#core-components)
4. [Architecture Overview](#architecture-overview)
5. [Detailed Component Analysis](#detailed-component-analysis)
6. [Data Model: `HardcoverDatabase`](#data-model-hardcoverdatabase)
7. [Domain Contracts](#domain-contracts)
8. [Dependency Analysis](#dependency-analysis)
9. [Performance Considerations](#performance-considerations)
10. [Troubleshooting Guide](#troubleshooting-guide)
11. [Conclusion](#conclusion)

## Introduction

The Hardcover integration is available only on the Google Play build because it communicates with a fixed proprietary service, whose presence mirrors other Play-only features such as Gemini-powered read-aloud. The integration consists of three cooperating areas:

1. **Push-only reading tracker:** Liseur reports status, progress pages, start/finish dates, edition linkage, and ratings/reviews to Hardcover. It never pulls the reader's shelf state into `liseur.db`.
2. **Bidirectional rating and review synchronization:** local ratings and reviews are uploaded through Hardcover's evaluation APIs, resolved against existing server evaluations with a per-field base, and merged back into the local evaluation records without stale-server overwrites.
3. **Metadata override:** title, author, cover, description, and series information supplied by the user or pulled from the public Hardcover catalogue become ordinary `BookMetadataOverride` rows, so they remain editable locally and travel across devices independently of the Hardcover account.

All Hardcover storage lives in a separate Room database (`hardcover.db`, class `HardcoverDatabase`) so that the main library schema and its `foss` variant stay unchanged. Identity between local EPUBs and Hardcover works is keyed by the local book URL, and every network call is rate-lpaced at approximately one request per second.

**Section sources**
- [ADR 0075 – Hardcover reading tracker](file://docs/adr/0075-hardcover-reading-tracker.md)
- [ADR 0076 – Hardcover catalogue details update](file://docs/adr/0076-hardcover-details-update.md)
- [ADR 0077 – Hardcover rating and review sync](file://docs/adr/0077-hardcover-rating-review-sync.md)

## Project Structure

| Area | Location | Responsibility |
|---|---|---|
| Database entities and DAOs | [`HardcoverDatabase.kt`](file://app/src/play/kotlin/com/chmouel/liseur/hardcover/HardcoverDatabase.kt) | `hardcover_account`, `hardcover_book`, `hardcover_links_owner`, `hardcover_pending`, `hardcover_forgetting`, `hardcover_evaluation` |
| Network client | [`HardcoverClient.kt`](file://app/src/play/kotlin/com/chmouel/liseur/hardcover/HardcoverClient.kt) | GraphQL endpoint, token handling, search, editions, shelf state, `insert_user_book`/`update_user_book`/`update_user_book_read` |
| Evaluation planning | [`HardcoverEvaluationPlan.kt`](file://app/src/play/kotlin/com/chmouel/liseur/hardcover/HardcoverEvaluationPlan.kt) | Field-based push/pull/conflict decisions and rating/base encodings |
| Catalogue metadata | [`HardcoverDetailsUpdate.kt`](file://app/src/play/kotlin/com/chmouel/liseur/hardcover/HardcoverDetailsUpdate.kt) | Cover/title/author/description/series proposals and wire-limit checks |
| Domain validation | [`PersonalEvaluation.kt`](file://app/src/main/kotlin/com/chmouel/liseur/domain/PersonalEvaluation.kt) | Allowed field names, rating range, and review size/validation rule |
| Local evaluation persistence | [`BookEvaluation.kt`](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookEvaluation.kt) | `book_evaluation`, sync agreements, retention and revision machinery |
| Schemas | `app/schemas/com.chmouel.liseur.hardcover.HardcoverDatabase/{1,2,3}.json` | Declared tables, columns, primary keys and defaults for each migration version |

```mermaid
graph TB
    subgraph "Play feature root"
        Repo["play hardcover package"]
    end

    subgraph "Persistence"
        HDRV["HardcoverDatabase<br/>Entity classes + DAO"]
        SCHEMA1["Schema version 1"]
        SCHEMA2["Schema version 2"]
        SCHEMA3["Schema version 3"]
    end

    subgraph "Network"
        CLIENT["HardcoverClient<br/>GraphQL, spacing, auth"]
    end

    subgraph "Sync logic"
        PLAN["HardcoverEvaluationPlan<br/>push / pull / conflict"]
        UPDATE["HardcoverDetailsUpdate<br/>catalogue overrides"]
    end

    subgraph "Domain contracts"
        EVAL["PersonalEvaluation<br/>RATING, REVIEW, MAX_REVIEW_BYTES"]
        BASEDB["BookEvaluation<br/>local evaluation and sync state"]
    end

    Repo --> HDRV
    Repo --> CLIENT
    Repo --> PLAN
    Repo --> UPDATE
    HDRV --> SCHEMA1
    HDRV --> SCHEMA2
    HDRV --> SCHEMA3
    PLAN --> EVAL
    PLAN --> BASEDB
    CLIENT --> HDRV
```

**Diagram sources**
- [HardcoverDatabase.kt](file://app/src/play/kotlin/com/chmouel/liseur/hardcover/HardcoverDatabase.kt)
- [HardcoverClient.kt](file://app/src/play/kotlin/com/chmouel/liseur/hardcover/HardcoverClient.kt)
- [HardcoverEvaluationPlan.kt](file://app/src/play/kotlin/com/chmouel/liseur/hardcover/HardcoverEvaluationPlan.kt)
- [HardcoverDetailsUpdate.kt](file://app/src/play/kotlin/com/chmouel/liseur/hardcover/HardcoverDetailsUpdate.kt)
- [PersonalEvaluation.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/PersonalEvaluation.kt)
- [BookEvaluation.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookEvaluation.kt)

**Section sources**
- [ADR 0075 – Hardcover reading tracker](file://docs/adr/0075-hardcover-reading-tracker.md)

## Core Components

### Push-only reading tracker

Reading changes are not applied directly by UI code. Instead, status changes, choosing an edition, closing/finishing a book, and editing a rating or review enqueue `HardcoverPending` entries. A single unique `WorkManager` job drains one pending book at a time behind a shared lock; manual pushes bypass the automatic-sync switch but share the same exclusions and queue.

A successful push sends a `HardcoverPlan` describing only changed fields:

- Status follows the local state; unread never removes a book.
- Rating and review follow ADR 0077 rules.
- Progress pages equal reader-share fraction times the matched edition's page count and never drop below what Hardcover already holds or use the final page before finishing.
- Start is the earliest local reading session and finish is `books.finished_at`; a `dates_pending` marker lets a retried push replace the date that Hardcover stamped.
- After five failures for the same book, further attempts stop until the queued entry changes again, so one failure cannot block later books.

Automatic runs follow the account's `auto_sync` flag. A refused token stops future automatic pushes until a new verified token is stored.

**Section sources**
- [ADR 0075 – Hardcover reading tracker](file://docs/adr/0075-hardcover-reading-tracker.md)

### Bidirectional rating and review synchronization

Each field is planned independently using `HardcoverEvaluationPlan`. The planning result is one of:

| Decision | Meaning |
|---|---|
| `NoChange` | Local and remote agree, or both still match their stored base. A newly normalized or migrated base may be recorded. |
| `PushToRemote(value?)` | Write the local value to Hardcover, then reload `shelfState` so Hardcover's representation becomes the new base. |
| `PullToLocal(value?, base)` | Write the remote value into `book_evaluation` under CAS protection, then set the agreed base without re-queuing `bookChanged`. |
| `Conflict(conflictLocal, conflictRemote, remoteTooLong?)` | Both sides diverged since the stored base, or the remote review cannot be imported; background sync skips this field until the reader resolves it. |

The stored base is `(baseLocal, baseRemote)`; when there is no stored base, a previously pushed rating migrates into a symmetric base. Equality normalizes review line endings and trims text, and maps a Hardcover half-star rating through `ratingToLocal` so lossy round-tripping does not produce false conflicts.

Rating writes are folded into `insert_user_book`/`update_user_book`; review writes add `review_markdown` and `reviewed_at`. Pulls validate reviews through `PersonalEvaluation.valid` and reject values longer than `MAX_REVIEW_BYTES`.

**Section sources**
- [ADR 0077 – Hardcover rating and review sync](file://docs/adr/0077-hardcover-rating-review-sync.md)
- [HardcoverEvaluationPlan.kt](file://app/src/play/kotlin/com/chmouel/liseur/hardcover/HardcoverEvaluationPlan.kt)
- [HardcoverClient.kt](file://app/src/play/kotlin/com/chmouel/liseur/hardcover/HardcoverClient.kt)

### Metadata override flow

When a book has a Hardcover match, Book details can offer to import catalogue details. `HardcoverDetailsUpdate.proposeUpdates` compares current local metadata against `HardcoverEditionDetails` and returns checkable proposals. The default is checked when a field is currently empty; existing non-empty fields require explicit confirmation. Each proposal uses `MetadataOverrideFields.TITLE`, `.AUTHOR`, `.DESCRIPTION`, or `.SERIES`, while the cover becomes a user cover override fetched through the token-free `HardcoverImages` loader.

Values exceeding the wire limit are omitted entirely. Applied changes behave like manual edits and can be reset to either catalogue or file values. Every write verifies the current book generation so a replaced file keeps its own details unless the user approves them.

**Section sources**
- [ADR 0076 – Hardcover catalogue details update](file://docs/adr/0076-hardcover-details-update.md)
- [HardcoverDetailsUpdate.kt](file://app/src/play/kotlin/com/chmouel/liseur/hardcover/HardcoverDetailsUpdate.kt)

## Architecture Overview

```mermaid
sequenceDiagram
    participant User as "Reader or Worker"
    participant Plan as "HardcoverEvaluationPlan"
    participant DB as "HardcoverDatabase"
    participant Client as "HardcoverClient"
    participant Server as "Hardcover GraphQL API"
    participant BaseDB as "local book_evaluation"

    User->>Plan: planRating/onShelf, local, remote, base
    Plan-->>User: NoChange / PushToRemote / PullToLocal / Conflict
    alt PushToRemote
        User->>DB: record base change after server write
        User->>Client: updateEntry(bookId, editionId, statusId, rating, review)
        Client->>Server: insert_user_book or update_user_book
        Server-->>Client: user_book id / error
        Client-->>User: RemoteResult<Long or Failure>
        User->>Client: shelfState(userId, bookId)
        Client->>Server: query user_books + latest read
        Server-->>Client: HardcoverShelfState
        Client-->>User: Shelf state with rating, review, read
        User->>BaseDB: compare-and-set write using expected local value
    else PullToLocal
        User->>Client: shelfState(userId, bookId)
        Client->>Server: query shelf and latest read
        Server-->>Client: HardcoverShelfState
        Client-->>User: Rated/read data
        User->>BaseDB: CAS write into book_evaluation
        User->>BaseDB: requestBookSync to propagate edit
    else Conflict
        User->>DB: mark conflict(row), stop background writes
        Note over User,DB: Reader resolves through Book details card
    end
```

**Diagram sources**
- [HardcoverEvaluationPlan.kt](file://app/src/play/kotlin/com/chmouel/liseur/hardcover/HardcoverEvaluationPlan.kt)
- [HardcoverClient.kt](file://app/src/play/kotlin/com/chmouel/liseur/hardcover/HardcoverClient.kt)
- [BookEvaluation.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookEvaluation.kt)

## Detailed Component Analysis

### Push ordering and batching guarantees

Reading updates must never let newer local state disappear after an older server response arrives. The design enforces this through several independent mechanisms rather than one global timestamp:

```mermaid
flowchart TD
    Start(["Local book changed"]) --> CheckExcluded{"Is excluded<br/>or unmatched?"}
    CheckExcluded -->|Yes| Drop(["Ignore change"])
    CheckExcluded -->|No| Enqueue["Upsert<br/>hardcover_pending"]
    Enqueue --> Drain["Single worker takes<br/>one pending row"]
    Drain --> ReadEntry["Read library entry<br/>and latest read"]
    ReadEntry --> StatusFirst{"Status needs updating?"}
    StatusFirst -->|Yes| UpdateStatus["update_entry(status_id)"]
    StatusFirst -->|No| PagesNext
    UpdateStatus --> PagesNext["Compute pages,<br/>edition pages"]
    PagesNext --> DatePending{"Dates need correction?"}
    DatePending -->|Yes| MarkPending["Mark dates_pending = 1"]
    MarkPending --> CorrectRead["update_user_book_read<br/>progress_pages, started_at, finished_at"]
    DatePending -->|No| SyncEval
    CorrectRead --> SyncEval["Evaluate rating/review base"]
    SyncEval --> ClearPending["Clear dates_pending and chosen flags"]
    ClearPending --> Success["setPushed(at, rating)"]
    Success --> Next(["Continue next book"])
```

**Diagram sources**
- [HardcoverDatabase.kt](file://app/src/play/kotlin/com/chmouel/liseur/hardcover/HardcoverDatabase.kt)
- [HardcoverClient.kt](file://app/src/play/kotlin/com/chmouel/liseur/hardcover/HardcoverClient.kt)

Key properties:

- Pending rows de-duplicate by `book_url`; later queue operations overwrite `queued_at`, so concurrent UI actions submit one effective attempt per book.
- One worker prevents duplicate adds, and a manual push shares that mutex.
- `pushed_at` and `pushed_rating` describe what was last accepted, not just what was attempted.
- `dates_pending` survives retries, so the final corrected dates are reapplied rather than left at the timestamp the server originally attached.
- Five consecutive failures drop the entry until something about the book changes, avoiding permanent queue starvation.

**Section sources**
- [ADR 0075 – Hardcover reading tracker](file://docs/adr/0075-hardcover-reading-tracker.md)
- [HardcoverDatabase.kt](file://app/src/play/kotlin/com/chmouel/liseur/hardcover/HardcoverDatabase.kt)

### Edition identity mapping

Local identity is `hardcover_book.book_url`. The matching process records only whether the link is definitive:

| Condition | Stored values | Consequence |
|---|---|---|
| File's `dc:identifier` is an ISBN | `hardcover_book_id`, `edition_id`, `edition_title`, `edition_pages` | Exact edition match; used automatically |
| Title and author both agree | Same fields | Match accepted if reader confirms |
| Less certain | `excluded = true` | Queued only when the reader chooses an edition |
| Library removal or file replacement | Row retained temporarily with forgetting marks | Pushes wait for removal settlement |
| No match ever found | `excluded = true` without IDs | Keeps the book off Hardcover |

A confirmed choice stays only until the push moves the Hardcover entry and its latest read onto the selected edition; a silently discovered hit never replaces an edition the user already chose. Removal is written to `hardcover_forgetting` before the library transaction commits, so a restart cannot resurrect an orphaned link.

**Section sources**
- [ADR 0075 – Hardcover reading tracker](file://docs/adr/0075-hardcover-reading-tracker.md)
- [HardcoverDatabase.kt](file://app/src/play/kotlin/com/chmouel/liseur/hardcover/HardcoverDatabase.kt)

### Hardcover client and rate limiting

Every GraphQL method routes through a private `call` helper that validates the token before networking, then serializes requests through `awaitTurn`:

- Token header bytes must be printable ASCII within `'!'..'~'`; otherwise the request fails immediately as unauthorized.
- Two tokens variants (`Bearer ` and `bearer `) are stripped before transmission.
- The client is configured not to follow redirects, so a redirect response becomes the application failure instead of leaking the bearer header downstream.
- `SPACING_MILLIS = 1_000L` spaces completed requests one second apart.
- `me`, `searchBooks`, `shelveState`, and mutation calls have distinct GraphQL queries and variables.
- A cancelled coroutine cancels the underlying OkHttp call, preventing idle lookups from blocking indefinitely.

```mermaid
flowchart LR
    Token["Pasted token"] --> Validate["Remove Bearer prefix<br/>validate printable ASCII"]
    Validate --> Valid{"Valid?"}
    Valid -->|No| Unauthorized["Return Unauthorised"]
    Valid -->|Yes| Pace["awaitTurn<br/>spacingMillis = 1000ms"]
    Pace --> Request["POST https://api.hardcover.app/v1/graphql"]
    Request --> HTTPOK{"HTTP success?"}
    HTTPOK -->|No| MapFailure["failureFor(code)<br/>redirect → Malformed"]
    HTTPOK -->|Yes| Body["Parse JSON body"]
    Body --> Errors{"Has errors array?"}
    Errors -->|Yes| GraphQLError["unauthorized or malformed"]
    Errors -->|No| Data["Read named payload"]
    Data --> Result["RemoteResult<T>"]
```

**Diagram sources**
- [HardcoverClient.kt](file://app/src/play/kotlin/com/chmouel/liseur/hardcover/HardcoverClient.kt)

**Section sources**
- [HardcoverClient.kt](file://app/src/play/kotlin/com/chmouel/liseur/hardcover/HardcoverClient.kt)

## Data Model: `HardcoverDatabase`

The schema is split across three declared versions. Version 1 introduces the account, book link, owner reference, pending queue and forgetting table. Version 2 adds the cover-import identity columns needed to avoid offering already-applied covers. Version 3 adds the `hardcover_evaluation` table for bidirectional rating and review base tracking.

| Entity | Table | Primary key | Notable constraints |
|---|---|---|---|
| `HardcoverAccount` | `hardcover_account` | `id = SINGLE_ID` | `user_id` NOT NULL; defaults `auto_sync = 1`, `token_refused = 0` |
| `HardcoverBookLink` | `hardcover_book` | `book_url` | Nullable foreign-like IDs for Hardcover book and edition; boolean flags for exclusion, pushed state and chosen edition |
| `HardcoverLinksOwner` | `hardcover_links_owner` | `id = SINGLE_ID` | Tracks the owning account independently of the live token |
| `HardcoverPending` | `hardcover_pending` | `book_url` | `queued_at` timestamp for newer-request preference |
| `HardcoverForgetting` | `hardcover_forgetting` | `book_url` | Temporary removal guard |
| `HardcoverEvaluation` | `hardcover_evaluation` | `book_url + field` | Optional `(baseLocal, baseRemote)` plus `has_base`, `conflict`, `remote_too_long` state |

Representative column groups for the most relevant entities are summarized below.

### `hardcover_account`

| Column | Type | Role |
|---|---|---|
| `id` | INTEGER NOT NULL | Always `1` |
| `user_id` | INTEGER NOT NULL | Filters all library queries |
| `username` | TEXT NOT NULL | Display name |
| `token_cipher` | TEXT NOT NULL | Keystore-sealed token secret |
| `added_at` | INTEGER NOT NULL | Connect time |
| `auto_sync` | INTEGER NOT NULL DEFAULT 1 | Automatic tracker behavior |
| `token_refused` | INTEGER NOT NULL DEFAULT 0 | Token invalid scope or session |

### `hardcover_book`

| Column | Type | Role |
|---|---|---|
| `book_url` | TEXT NOT NULL | Local EPUB/book identity |
| `hardcover_book_id` | INTEGER | Matches to a Hardcover work |
| `edition_id` | INTEGER | Chosen edition, absent while excluded |
| `edition_title` | TEXT | Human-readable edition label |
| `edition_pages` | INTEGER | Needed to convert percentage to pages |
| `excluded` | INTEGER NOT NULL DEFAULT 0 | Keep book off Hardcover |
| `pushed_at` | INTEGER | Last accepted write timestamp |
| `pushed_rating` | REAL | Last locally authored rating served as base source |
| `dates_pending` | INTEGER NOT NULL DEFAULT 0 | Final dates still await correction |
| `edition_chosen` | INTEGER NOT NULL DEFAULT 0 | Manual selection awaiting push |
| `imported_cover_url` | TEXT | Source cover still applied as local cover |
| `imported_cover_sha256` | TEXT | Prevents re-offering identical cover imports |

### `hardcover_evaluation`

| Column | Type | Role |
|---|---|---|
| `book_url` | TEXT | Part of composite primary key |
| `field` | TEXT | Either `rating` or `review` |
| `base_local` | TEXT | Previous locally accepted form |
| `base_remote` | TEXT | Previous remotely accepted form |
| `has_base` | INTEGER NOT NULL DEFAULT 0 | Base exists |
| `conflict` | INTEGER NOT NULL DEFAULT 0 | Background writer should stop here |
| `conflict_local` | TEXT | Candidate local resolution value |
| `conflict_remote` | TEXT | Candidate remote resolution value |
| `remote_too_long` | INTEGER NOT NULL DEFAULT 0 | Remote review exceeds `MAX_REVIEW_BYTES` |

The composite key `{book_url, field}` means rating and review conflict states evolve independently. Migration v3 also preserves `hardcover_book.pushed_rating` while evaluating `pushed_rating` as the original base source for installations created before the base table existed.

**Section sources**
- [HardcoverDatabase.kt](file://app/src/play/kotlin/com/chmouel/liseur/hardcover/HardcoverDatabase.kt)
- [HardcoverDatabase v1 schema](file://app/schemas/com.chmouel.liseur.hardcover.HardcoverDatabase/1.json)
- [HardcoverDatabase v2 schema](file://app/schemas/com.chmouel.liseur.hardcover.HardcoverDatabase/2.json)
- [HardcoverDatabase v3 schema](file://app/schemas/com.chmouel.liseur.hardcover.HardcoverDatabase/3.json)
- [ADR 0077 – Hardcover rating and review sync](file://docs/adr/0077-hardcover-rating-review-sync.md)

## Domain Contracts

### `PersonalEvaluation`

This small domain object defines the contract enforced everywhere ratings and reviews cross boundaries.

| Contract | Value | Meaning |
|---|---|---|
| `RATING` | `"rating"` | Numeric star scale |
| `REVIEW` | `"review"` | Markdown/plain review text |
| `MAX_REVIEW_BYTES` | `8192` | Maximum UTF-8 byte length |

Validation rules:

- **Rating**: null is accepted as absence; non-null strings must parse to integers in `[2, 10]` whose stringified form equals the input, rejecting floats, leading zeros and out-of-range codes.
- **Review**: null is accepted; non-null values must be non-blank, contain no embedded zero-byte character, and stay at or under 8192 UTF-8 bytes.
- **Unknown fields**: any identifier other than `rating` or `review` returns `false`.

These rules gate both `book_evaluation.edit` and every remote review considered for pull.

**Section sources**
- [PersonalEvaluation.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/PersonalEvaluation.kt)

### `BookEvaluation` and related entities

| Entity | Key | Important fields | Behavior |
|---|---|---|---|
| `BookEvaluation` | `book_url + field` | `value`, `title`, `author`, `revision`, `retiredRevision`, `updatedAt` | Revised on change; `owed(state)` compares against highest seen retired or acked revision |
| `EvaluationSync` | `peer_id + book_url + field` | `work_id`, `acked_revision`, `sent_json`, `applied_write_id`, `polled_at` | Per-peer delivery and acknowledgment bookkeeping |
| `EvaluationPoll` | `peer_id` | `started_at` | Current polling window guard |
| `RetainedEvaluation` | `book_url` | `original_url`, `identifiers` | Keeps high-value edits when identity path changes |

`edit` validates through `PersonalEvaluation`, short-circuits identical values, marks the corresponding sync field's applied write invalidated, and bumps the monotonic revision. Retention first persists identities via `evaluation_sync.retainIdentities`, then renames the evaluation row to a stable retention identifier so lost-but-matched paths can recover edited ratings or reviews.

**Section sources**
- [BookEvaluation.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookEvaluation.kt)

### Rating round-trip example

The following describes one complete rating exchange without reproducing payloads verbatim:

| Step | Direction | Data |
|---|---:|---|
| 1 | Local → Planner | `onShelf = true`, local `RATING` value `"2"`, remote `0.5` |
| 2 | Planner → Planner | `normalizeRemoteRating(0.5)` → `0.5`; `ratingsEquivalent("2", 0.5)` → true |
| 3 | Planner → Writer | `NoChange(recordBase = ("2", "0.5"))` |
| 4 | Later, local changed | `planRating(onShelf, "4", 0.5, previousBase)` → `PushToRemote("4")` |
| 5 | Writer → Server | `insert_user_book`/`update_user_book` carries book ID, edition ID, status and `rating = 2.0` |
| 6 | Server → Writer | New `user_book.id` or updated `user_book` |
| 7 | Writer → Server | `shelfState(userId, bookId)` returns `rating = 2.0` |
| 8 | Writer → Local | Normalized `0.5 → "2"` written with CAS; base becomes `("2", "0.5")` |

If both sides changed differently after the base, step 3 instead produces `Conflict(local = "X", remote = "Y")`, and background writers skip that field until the reader selects "Keep Liseur's" or "Use Hardcover's".

### Review round-trip example

| Situation | Planner decision | Base behavior |
|---|---|---|
| Local review added, remote missing | `PushToRemote(local)` | Writes after server accept |
| Remote review missing zero-bytes, valid text | `PullToLocal(remote, base = (remote, remote))` | Reads once, no deletion |
| Remote review exceeds `MAX_REVIEW_BYTES` | If local unchanged: `NoChange(recordBase = base.local, remote)`; otherwise `Conflict(remoteTooLong = true)` | Keeps remote untouched until both sides diverge |
| Both reviewers edited the same field differently | `Conflict(local, remote)` | Old base is preserved |

Note that review privacy, `private_notes`, and Hardcover's general visibility settings are never touched by the sync layer; ADR 0077 explicitly documents that synced reviews appear publicly on Hardcover.

**Section sources**
- [HardcoverEvaluationPlan.kt](file://app/src/play/kotlin/com/chmouel/liseur/hardcover/HardcoverEvaluationPlan.kt)
- [HardcoverClient.kt](file://app/src/play/kotlin/com/chmouel/liseur/hardcover/HardcoverClient.kt)
- [ADR 0077 – Hardcover rating and review sync](file://docs/adr/0077-hardcover-rating-review-sync.md)

## Dependency Analysis

```mermaid
classDiagram
    class PersonalEvaluation {
        <<object>>
        +string RATING
        +string REVIEW
        +int MAX_REVIEW_BYTES
        +valid(field, value) bool
    }

    class BookEvaluation {
        +string bookUrl
        +string field
        +string? value
        +string title
        +string author
        +long revision
        +long retiredRevision
        +long updatedAt
        +owed(state) bool
    }

    class HardcoverAccount {
        +long id
        +long userId
        +string username
        +string tokenCipher
        +long addedAt
        +boolean autoSync
        +boolean tokenRefused
        +token : String?
    }

    class HardcoverBookLink {
        +string bookUrl
        +long? hardcoverBookId
        +long? editionId
        +string? editionTitle
        +int? editionPages
        +boolean excluded
        +long? pushedAt
        +double? pushedRating
        +boolean datesPending
        +boolean editionChosen
        +string? importedCoverUrl
        +string? importedCoverSha256
        +matched : bool
    }

    class HardcoverEvaluation {
        +string bookUrl
        +string field
        +string? baseLocal
        +string? baseRemote
        +boolean hasBase
        +boolean conflict
        +string? conflictLocal
        +string? conflictRemote
        +boolean remoteTooLong
        +base : HardcoverEvaluationBase?
    }

    class HardcoverClient {
        +ENDPOINT : string
        +TOKEN_PAGE : string
        +me(token) RemoteResult
        +shelfState(token, userId, bookId) RemoteResult
        +addToLibrary(token, ...) RemoteResult
        +updateEntry(token, ...) RemoteResult
        +updateRead(token, ...) RemoteResult
    }

    class HardcoverEvaluationPlan {
        +planRating(...) HardcoverEvaluationDecision
        +planReview(...) HardcoverEvaluationDecision
        +ratingsEquivalent(local, remote) bool
        +reviewsEquivalent(local, remote) bool
    }

    HardcoverEvaluationPlan --> PersonalEvaluation : "validates"
    HardcoverEvaluationPlan --> HardcoverEvaluationBase : "records"
    HardcoverClient --> HardcoverAccount : "reads token"
    HardcoverEvaluation --> HardcoverEvaluationPlan : "drives"
    BookEvaluation --> PersonalEvaluation : "validated"
```

**Diagram sources**
- [PersonalEvaluation.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/PersonalEvaluation.kt)
- [BookEvaluation.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookEvaluation.kt)
- [HardcoverDatabase.kt](file://app/src/play/kotlin/com/chmouel/liseur/hardcover/HardcoverDatabase.kt)
- [HardcoverClient.kt](file://app/src/play/kotlin/com/chmouel/liseur/hardcover/HardcoverClient.kt)
- [HardcoverEvaluationPlan.kt](file://app/src/play/kotlin/com/chmouel/liseur/hardcover/HardcoverEvaluationPlan.kt)

Coupling observations:

- `HardcoverEvaluationPlan` depends on `PersonalEvaluation` but not on `HardcoverClient`; it can therefore be unit-tested in isolation.
- `HardcoverClient` manages its own HTTP lifecycle and exposes only structured results, letting higher layers handle CAS and base updates.
- Database relationships are keyed by plain identifiers; no SQLite foreign keys constrain `hardcover_book` to a deleted account, which avoids cascade surprises while keeping ownership testable through `hardcover_links_owner`.
- `BookEvaluation` depends on `PersonalEvaluation` to keep allowed field shapes consistent across the local protocol and the Hardcover adapter.

**Section sources**
- [PersonalEvaluation.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/PersonalEvaluation.kt)
- [BookEvaluation.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookEvaluation.kt)
- [HardcoverEvaluationPlan.kt](file://app/src/play/kotlin/com/chmouel/liseur/hardcover/HardcoverEvaluationPlan.kt)
- [HardcoverClient.kt](file://app/src/play/kotlin/com/chmouel/liseur/hardcover/HardcoverClient.kt)

## Performance Considerations

- Network throughput is limited to one authenticated GraphQL request per second, matching the service's refill rate. Batched UI actions degrade to serialized requests rather than bursts.
- Status changes precede read corrections, so the status implied by the server is correct before the read's dates are rewritten.
- Pending entries reduce a burst of reads or ratings to one successful run per book.
- A failing book is dropped from the queue after repeated failures; subsequent books continue without waiting for the stalled entry to resolve naturally.
- Metadata proposals skip unchanged values and omit anything larger than the wire limit before any image download occurs.
- Catalogue cover proposals reuse the initial preview load and compare the remote URL against the persisted cover hash, avoiding repeat downloads and unnecessary saves.
- `hardcover.db` is intentionally excluded from standard Android backup; only connection credentials travel through the companion connection backup, so recovery requires rematching.

[No sources needed since this section provides general guidance derived from earlier sections]

## Troubleshooting Guide

| Symptom | Likely cause | Where to inspect |
|---|---|---|
| Token is rejected | Pasted token has unexpected characters, wrong scope, expired JWT, or 403/401 response | `HardcoverClient.bearer`, `graphQlFailure`, `account.token_refused` |
| No push happens automatically | Account `auto_sync` is disabled or automatic syncing is paused | `hardcover_account.auto_sync` and trigger state |
| Page percentage does not convert | Linked edition lacks `edition_pages` | `hardcover_book.edition_pages` |
| Dates revert after restart | Retry detected `dates_pending = 1` and reapplied `started_at`/`finished_at` | `hardcover_book.dates_pending` and pending read |
| Rating stays unchanged | Remote and local agree with the stored base, or a conflict is recorded | `hardcover_evaluation.conflict`, `base_local`, `base_remote` |
| Long remote review disappears | Exceeds `MAX_REVIEW_BYTES`; kept only while local review is unchanged | `hardcover_evaluation.remote_too_long` |
| Import offers wrong cover | Remote URL differs or previous `imported_cover_sha256` is stale | `hardcover_book.imported_cover_*` |
| Removed book reappears in queue | Forgetting mark did not commit with the library transaction | `hardcover_forgetting` vs committed library removal |

Retry safety relies on comparing expected values during local evaluation writes; when a server or peer brings back older data, CAS failure prevents silent overwrite. Conflicts become explicit choices rather than implicit replacements.

**Section sources**
- [ADR 0077 – Hardcover rating and review sync](file://docs/adr/0077-hardcover-rating-review-sync.md)
- [HardcoverClient.kt](file://app/src/play/kotlin/com/chmouel/liseur/hardcover/HardcoverClient.kt)
- [HardcoverEvaluationPlan.kt](file://app/src/play/kotlin/com/chmouel/liseur/hardcover/HardcoverEvaluationPlan.kt)

## Conclusion

The Play-only Hardcover integration separates three concerns cleanly:

- Tracking reads remains a publisher-style flow where Liesel owns progress and status while Hardcover retains its own representation.
- Ratings and reviews become two-way, field-scoped agreements backed by `(baseLocal, baseRemote)` pairs. Changes win only when one side moved relative to the stored base; otherwise conflicts surface explicitly for the reader.
- Catalogue metadata becomes durable local overrides indistinguishable from user edits, protected by per-generation checks and a cover-hash cache.

Combined with one-per-second pacing, a dedicated pending queue, and a self-contained Room schema, the design ensures neither side silently overwrites the other while remaining resilient to transient network failures, removed books, and changed identities.

[No sources needed since this section summarizes without analyzing specific files]