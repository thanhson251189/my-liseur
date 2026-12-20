# Book Details, Status Choices & Evaluation

<cite>
**Referenced Files in This Document**
- [ADR 0016: Book details](file://docs/adr/0016-book-details.md)
- [ADR 0065: Marking a book unread](file://docs/adr/0065-marking-a-book-unread.md)
- [ADR 0072: Reading status choices](file://docs/adr/0072-reading-status-choices.md)
- [ADR 0073: Private ratings and reviews](file://docs/adr/0073-private-ratings-and-reviews.md)
- [ADR 0076: Hardcover catalogue details update](file://docs/adr/0076-hardcover-details-update.md)
- [ADR 0077: Hardcover rating and review sync](file://docs/adr/0077-hardcover-rating-review-sync.md)
- [BookDetailsScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/BookDetailsScreen.kt)
- [BookDetailsViewModel.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/BookDetailsViewModel.kt)
- [PersonalEvaluationCard.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/PersonalEvaluationCard.kt)
- [PersonalEvaluation.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/PersonalEvaluation.kt)
- [BookScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookScreen.kt)
- [BookMetadataOverride.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookMetadataOverride.kt)
- [BookAiPreferences.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookAiPreferences.kt)
- [WorkIdentity.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/WorkIdentity.kt)
</cite>

## Table of Contents

1. Introduction
2. Project Structure Relevant to This Topic
3. Core Components
4. Architecture Overview
5. Detailed Component Analysis
6. Dependency Analysis
7. Performance Considerations
8. Troubleshooting Guide
9. Conclusion

## Introduction

This document explains how Liseur represents the detail sheet for one book and how three closely related user intentions are modelled there:

1. **Reading status.** Whether the reader considers the book unread, reading, finished, or another explicit choice.
2. **Evaluation.** A personal star rating and optional plain-text review attached to the work itself, independently of metadata or progress.
3. **Detail augmentation.** Local overrides and per-book preferences that extend the book's public metadata without changing the source files.

The design follows six architectural decision records. ADR 0016 introduced the detail screen as a persistent, scrollable page whose fields come from separate authoritative snapshots rather than one fat row. ADR 0065 made “mark as unread” a dominant, revision-tracked act that resets position and stays consistent during sync. ADR 0072 expanded status from automatic progress-based classification into named choices, including custom values. ADR 0073 defined private, per-work ratings and reviews. ADR 0076 and ADR 0077 then added Hardcover-driven cover/title/author/description updates and two-way rating/review synchronisation where applicable.

The most important conceptual point is precedence. The detail sheet does not present one flat record; it layers sources:

| Layer | Source | Override behaviour |
|---|---|---|
| Catalog or file snapshot | EPUB index, OPDS, Komga, calibre-web, liseur-sync catalog | Replaced atomically; absence means the source no longer supplies the field |
| User override | `book_metadata` and related override tables | Persists across catalog refreshes until explicitly reset |
| Personal evaluation | Per-work rating and review | Separate from metadata; can remove either field |
| Explicit status choice | Position revision system and status acts | Wins over computed progress |

## Project Structure Relevant to This Topic

The detail sheet is composed at three levels:

- **UI layer**: `BookDetailsScreen.kt` renders metadata, actions, status, and evaluations.
- **State layer**: `BookDetailsViewModel.kt` combines books, metadata, progress, fingerprint, evaluations, remote configuration, and format offers into one observable state.
- **Persistence domain layer**: `WorkIdentity`, `BookMetadataOverride`, `BookAiPreferences`, `BookScreen`, `PersonalEvaluation`, and the corresponding DAOs describe durable identity, metadata precedence, AI preferences, and local display behavior.

```mermaid
graph TB
    Screen["BookDetailsScreen<br/>detail UI"]
    ViewModel["BookDetailsViewModel<br/>state combining"]
    BookEntity["Book entity<br/>library row"]
    MetadataSnapshot["MetadataSnapshot<br/>file and catalog snapshots"]
    Progress["ReadingProgressDao<br/>progression and override"]
    Identity["WorkIdentityDao<br/>fingerprint and aliases"]
    Evaluation["BookEvaluationDao<br/>rating and review"]
    OverrideRepo["BookMetadataOverrideRepository<br/>user text and cover overrides"]
    SyncRequest["requestBookSync"]
    ReaderChanged["readingTracker.bookChanged"]

    Screen --> ViewModel
    ViewModel --> BookEntity
    ViewModel --> MetadataSnapshot
    ViewModel --> Progress
    ViewModel --> Identity
    ViewModel --> Evaluation
    ViewModel --> OverrideRepo
    ViewModel --> SyncRequest
    ViewModel --> ReaderChanged
```

**Diagram sources**
- [BookDetailsScreen.kt:120-200](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/BookDetailsScreen.kt#L120-L200)
- [BookDetailsViewModel.kt:100-200](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/BookDetailsViewModel.kt#L100-L200)

**Section sources**
- [BookDetailsScreen.kt:120-280](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/BookDetailsScreen.kt#L120-L280)
- [BookDetailsViewModel.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/BookDetailsViewModel.kt#L1-L120)

## Core Components

### `BookDetailsUiState` and `BookDetails`

The view model exposes a sealed state. `Loading` indicates initial materialization, `Gone` closes the screen when the underlying book row disappears, and `Ready(details)` carries everything the sheet needs.

`BookDetails` is deliberately compact. It contains the live `Book` row, resolved metadata, provenance, optional folder name, progression, finished override, annotation count, an in-memory-fingerprint row, offered download formats, evaluations, liseur-sync evaluation capability, and the pre-overwrite description used by the editor. This separation matters because the same column can represent catalog information, file information, or a saved user value depending on which source currently wins.

A key implementation pattern is generation checking. When writing evaluations, the repository first reloads the book row and rejects the transaction if the stored generation no longer matches the caller's version. This protects against saving an edit against a library row already rewritten by re-indexing, server pull, or backup restore.

**Section sources**
- [BookDetailsViewModel.kt:45-90](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/BookDetailsViewModel.kt#L45-L90)
- [BookDetailsViewModel.kt:90-200](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/BookDetailsViewModel.kt#L90-L200)

### Status presentation

`BookDetailsScreen` obtains a status list through `readingStatus`, which derives its labels from progress, the finished override, and ETA availability rather than hardcoding fixed phrases. On wide windows, actions and status appear beside the cover; otherwise they follow it. Progress, time left, finishing date, and archive state flow from combined flows so changes while the screen is open do not require navigation.

`BookDetailsScreen` itself is not a cell, but it is the primary rendered detail representation of one book row. Cells use the same `shelfStateFor` and status derivation elsewhere in the library.

**Section sources**
- [BookDetailsScreen.kt:200-280](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/BookDetailsScreen.kt#L200-L280)

### Status modelling and persistence

ADR 0065 established that an unread mark is stronger than percentage completion because a deliberate action outweighs a derived consequence. ADR 0072 generalized this into named choices:

| Choice | Effect on position or history |
|---|---|
| Automatic | Withdraws explicit choice; recomputed from progress |
| Unread | Resets current locator and percentage; advances status and position revisions |
| Want to read | Does not move the stored passage |
| Reading | Does not move the stored passage |
| Paused | Does not move the stored passage |
| Did not finish | Does not move the stored passage |
| Finished | Drops any owed unread reset; explicit choice remains set |

Only the unread choice clears reading position and starts both position and status revisions. Other choices leave the existing passage untouched. Peer systems that cannot express the full choice receive the closest supported status or position; unknown choices remain pending until superseded.

The unread-reset tracking uses `unread_reset_revision`. Until each peer acknowledges it, sync keeps the preserved remote conflict on disk and pushes the local place rather than restoring the older remote position. An explicit finished mark clears that obligation.

**Section sources**
- [ADR 0065-marking-a-book-unread.md:1-75](file://docs/adr/0065-marking-a-book-unread.md#L1-L75)
- [ADR 0072-reading-status-choices.md:1-29](file://docs/adr/0072-reading-status-choices.md#L1-L29)

### Personal ratings and reviews

`PersonalEvaluation` centralizes validation rules:

| Field | Allowed values | Validation rule |
|---|---|---|
| Rating | `null`, 2–10 | Integer wire value equal to its own text; half stars map via multiplication by 2 |
| Review | `null` or nonblank UTF-8 | No NUL character; byte size at most `MAX_REVIEW_BYTES` (8192) |
| Other | Any other string | Invalid |

The UI maps the stored 2–10 integer rating onto five visual stars. Tapping a fully filled star above 1 star steps down by half a star; tapping again returns to the full star. Star 1 corresponds to wire value 2 and cannot be cleared below that unless the whole rating is removed.

When evaluated, the card shows a lock icon for local-only mode and a public icon when the review is published elsewhere, such as Hardcover. The card also displays whether liseur-sync is configured, since a synced evaluation can travel between devices even though the app treats it as private unless another endpoint publishes it.

ADR 0073 requires that removing a file still keep the evaluation, with its title and author retained after removal. Removing or replacing the file moves its evaluations to a retained identity independent of the reusable file URL. Draft editing verifies identity in the same transaction as the evaluation write.

```mermaid
flowchart TD
    Start([User touches star or opens review]) --> Validate["Validate field with PersonalEvaluation.valid"]
    Validate --> Valid{"Valid?"}
    Valid -->|No| Reject["Do not persist invalid value"]
    Valid -->|Yes| Reload["Reload book row and check generation"]
    Reload --> GenerationOk{"Generation unchanged?"}
    GenerationOk -->|No| Abort["Drop write; library row changed"]
    GenerationOk -->|Yes| Write["Edit evaluation in transaction"]
    Write --> Request["Request book sync and notify reader tracker"]
    Request --> End([Evaluation available to screens])
    Reject --> End
    Abort --> End
```

**Diagram sources**
- [PersonalEvaluationCard.kt:60-220](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/PersonalEvaluationCard.kt#L60-L220)
- [BookDetailsViewModel.kt:180-205](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/BookDetailsViewModel.kt#L180-L205)
- [PersonalEvaluation.kt:1-13](file://app/src/main/kotlin/com/chmouel/liseur/domain/PersonalEvaluation.kt#L1-L13)

**Section sources**
- [PersonalEvaluation.kt:1-13](file://app/src/main/kotlin/com/chmouel/liseur/domain/PersonalEvaluation.kt#L1-L13)
- [PersonalEvaluationCard.kt:60-220](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/PersonalEvaluationCard.kt#L60-L220)
- [ADR 0073-private-ratings-and-reviews.md:1-67](file://docs/adr/0073-private-ratings-and-reviews.md#L1-L67)

### Detail-sheet augmentations

#### `BookAiPreferences`

Per-book AI preferences store translation direction and narration direction. Each preference has exactly one row keyed by `book_url`. If no row exists, defaults apply. Helper methods obtain the existing row, copy it, and upsert only the modified field inside a Room transaction.

Because this is ordinary per-book storage, applying or forgetting preferences must respect the book's lifecycle and identity. It does not by itself carry sync metadata; it survives alongside `WorkIdentity` decisions rather than controlling them.

#### `BookMetadataOverride`

User edits to title, author, description, and cover occupy the `metadata_override_revision`, `metadata_override_sync`, and `metadata_override_poll` tables. The revision table records every change with a globally ascending revision and retired-revision bookkeeping. The sync table records per-peer acknowledgment state, the target work identifier, sent payload, adopted origin, and remote cover information.

The DAO provides next revision, tracked books, outstanding counts, poll management, account rekeying, retention of edits when a peer leaves, and deletion scoped to a single book. Revision numbering rises above all past values, including retired ones, so a later edit never reads older than an accepted write from another installation of the same work.

Metadata overrides are read through `resolveMetadata` and applied on top of catalog and file snapshots, following ADR 0016’s principle that each source contributes one replaceable snapshot and user edits form their own precedence layer.

#### Interaction with `WorkIdentity`

All identity and resolution logic lives in `WorkIdentity`:

- `book_fingerprint` describes bytes hashed at a known modification timestamp.
- `work_alias` links `book_url`, peer ID, server work ID, confidence, confirmation, seeding, source registration, edition SHA, annotation reconciliation time, furthest-position floor, and resolution time.
- `work_ambiguity` waits for the reader to resolve low-confidence conflicts.

The DAO validates generations before aliasing, ambiguity, or fingerprint writes. This guarantees that overrides, evaluations, and preferences continue to attach to the same logical book even when the server assigns a new `work_id` after matching or merge.

When a match changes or the link is forgotten, override and evaluation state may be moved or retired so they follow the retained identity instead of being silently dropped.

```mermaid
classDiagram
    class WorkAlias {
        +string bookUrl
        +string peerId
        +string workId
        +string confidence
        +bool confirmed
        +bool seeded
        +bool sourceSent
        +string? editionSha
        +long annotationsReconciledAt
        +long furthestFloor
        +long resolvedAt
        +usable bool
        +awaitingAnswer bool
    }

    class BookMetadataOverrideRevision {
        +string bookUrl
        +string field
        +long revision
        +long retiredRevision
        +long updatedAt
        +owed(state) bool
    }

    class BookMetadataOverrideSync {
        +string peerId
        +string bookUrl
        +string field
        +string workId
        +long ackedRevision
        +string? sentJson
        +long? sentRevision
        +long polledAt
        +string? remoteCoverSha256
        +long remoteCoverUpdatedAt
        +string? remoteHead
        +bool adopted
    }

    class BookAiPreferences {
        +string bookUrl
        +string translationDirection
        +string narrationDirection
    }

    class BookFingerprintRow {
        +string bookUrl
        +string sha256
        +string partialMd5
        +long fileSize
        +long? fileModifiedAt
        +long computedAt
    }

    WorkAlias --> BookFingerprintRow : "resolves under"
    BookMetadataOverrideRevision --> WorkAlias : "escapes changed work_id"
    BookMetadataOverrideSync --> WorkAlias : "tracks per peer and field"
    BookAiPreferences --> WorkAlias : "persists alongside identity"
```

**Diagram sources**
- [WorkIdentity.kt:1-130](file://app/src/main/kotlin/com/chmouel/liseur/data/db/WorkIdentity.kt#L1-L130)
- [BookMetadataOverride.kt:12-40](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookMetadataOverride.kt#L12-L40)
- [BookAiPreferences.kt:10-20](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookAiPreferences.kt#L10-L20)

**Section sources**
- [BookMetadataOverride.kt:1-187](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookMetadataOverride.kt#L1-L187)
- [BookAiPreferences.kt:1-38](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookAiPreferences.kt#L1-L38)
- [WorkIdentity.kt:1-130](file://app/src/main/kotlin/com/chmouel/liseur/data/db/WorkIdentity.kt#L1-L130)
- [ADR 0076-hardcover-details-update.md:1-57](file://docs/adr/0076-hardcover-details-update.md#L1-L57)

### How changes propagate to `WorkIdentity`

Change propagation is not a simple cascade from `books.url`; it depends on what is changing.

| Change | Propagation path |
|---|---|
| New or changed evaluation | Generate a persisted request, send it in order, acknowledge the latest receipt, and pull results into every copy |
| Metadata override | Apply against the generation reviewed, assign a higher revision, track per-field sync state, and retire stale edits |
| Hardcover cover or text update | Compare against original edition generation, avoid overwriting existing local values unless requested, and save through the override repository |
| Hardcover rating or review | Record `(baseLocal, baseRemote)`, detect conflicts, offer “Keep Liseur’s” or “Use Hardcover’s”, and reconcile both sides |
| Link forget, account rekey, or different Hardcover book | Retire outstanding local revisions and drop or clear agreements, retaining values locally |

The crucial rule is stability of writer identity. Evaluation receipts and per-field base values prevent an older delivery from overwriting a newer accepted edit. For metadata overrides, each field gets its own revision counter and sync state, so one successful cover change does not stall unrelated title edits.

**Section sources**
- [ADR 0073-private-ratings-and-reviews.md:25-67](file://docs/adr/0073-private-ratings-and-reviews.md#L25-L67)
- [ADR 0077-hardcover-rating-review-sync.md:20-75](file://docs/adr/0077-hardcover-rating-review-sync.md#L20-L75)
- [BookMetadataOverride.kt:40-187](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookMetadataOverride.kt#L40-L187)

## Architecture Overview

The detail sheet sits at the intersection of four concerns.

```mermaid
sequenceDiagram
    participant User as "Reader"
    participant Screen as "BookDetailsScreen"
    participant VM as "BookDetailsViewModel"
    participant DAO as "BookEvaluationDao / DAOs"
    participant Identity as "WorkIdentityDao"
    participant Repo as "BookMetadataOverrideRepository"
    participant Sync as "Sync and trackers"

    User->>Screen: Change status, rating, review, or override
    Screen->>VM: onSetReadingChoice or onSetEvaluation
    VM->>DAO: Validate and save inside transaction
    Note over VM,DAO: Check book generation before committing
    VM->>Identity: Use fingerprint or alias when needed
    VM->>Repo: Apply metadata override when applicable
    VM->>Sync: requestBookSync(bookUrl)
    VM->>Sync: readingTracker.bookChanged(bookUrl)
    Sync-->>Screen: Emitted state updates
    Screen->>Screen: Recompute metadata, status, evaluations, sync affordances
```

**Diagram sources**
- [BookDetailsScreen.kt:120-200](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/BookDetailsScreen.kt#L120-L200)
- [BookDetailsViewModel.kt:100-200](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/BookDetailsViewModel.kt#L100-L200)

### Status workflow during sync

Marking a book unread is the clearest example of intent preservation. The sequence is:

1. The status act is enqueued after earlier position and completion events.
2. The reset is recorded with `unread_reset_revision`.
3. Until a peer acknowledges that revision, opening the book keeps the preserved remote conflict.
4. Sync pushes the local place rather than the remote place.
5. Explicitly marking the book finished drops the owed reset.
6. The next legitimate reader movement clears the unread override in the same transaction as the new position.

```mermaid
flowchart TD
    Action["Mark as unread"] --> Enqueue["Enqueue after prior position events"]
    Enqueue --> ResetPosition["Reset locator and percentage"]
    ResetPosition --> RecordRevision["Record unread_reset_revision"]
    RecordRevision --> PeerPending{"Peer acknowledged revision?"}
    PeerPending -->|No| KeepConflict["Keep preserved remote conflict"]
    KeepConflict --> PushLocal["Push local place instead of remote"]
    PushLocal --> PeerPending
    PeerPending -->|Yes| UpdateDisplay["Update shelf, series, and detail consistently"]
    UpdateDisplay --> CanResume{"Explicit finished?"}
    CanResume -->|Yes| DropObligation["Drop owed reset"]
    CanResume -->|No| MaintainUnread["Maintain unread until next real position change"]
```

**Diagram sources**
- [ADR 0065-marking-a-book-unread.md:15-55](file://docs/adr/0065-marking-a-book-unread.md#L15-L55)

## Detailed Component Analysis

### Status choices and consistency guarantees

ADR 0072 defines the complete choice surface. Automatic withdrawal means unsetting the user's explicit choice causes classification to return to normal progress-based behaviour. Custom choices stay pending until either recognized or superseded. Backups include choices even when no position exists; restoration does not move the stored position.

ADR 0065 adds the strongest invariant: every screen must agree. The `shelfStateFor` function decides final status once, and the shelves, series piles, series volume row, reader, and details page consult it. Wherever a progress bar would otherwise imply continuation, the UI signals that the place is kept.

| Guarantee | Mechanism |
|---|---|
| Unread beats percentage | Deliberate act > derived consequence |
| One classification | Single pure function shared across screens |
| Undo safety limitation | Unread has no undo until cleanup wait policy is chosen |
| Sync safety | Position and status revisions advance together; unread reset is owed until acknowledged |
| Import compatibility | Imported marks preserve existing passage and are honoured by classification |

**Section sources**
- [ADR 0065-marking-a-book-unread.md:1-75](file://docs/adr/0065-marking-a-book-unread.md#L1-L75)
- [ADR 0072-reading-status-choices.md:1-29](file://docs/adr/0072-reading-status-choices.md#L1-L29)

### Evaluation rendering and validation

`PersonalEvaluationCard` extracts the numeric rating and review from `details.evaluations`, keys its composition on identity-sensitive properties, and renders:

- Title and privacy indicator.
- Star row.
- Numerical readout with clear button when a rating exists.
- Existing review, empty hint, edit/add button, and bottom-sheet editor.

It does not call persistence directly. The Composable invokes `onSet(field, normalizedValue)`, which the parent passes from the view model. This keeps the UI reactive and lets Hardcover, settings, and tests substitute the same callback without touching DAOs.

Validation prevents silent corruption: a malformed rating string, NUL in a review, blank review, or oversized review fails `valid` and is not written. Hardcover pulls guard separately by rejecting reviews larger than `MAX_REVIEW_BYTES` or failing the same validator, so remote input cannot break the local contract.

```mermaid
classDiagram
    class PersonalEvaluation {
        +string RATING
        +string REVIEW
        +int MAX_REVIEW_BYTES
        +valid(field, value) bool
    }

    class PersonalEvaluationCard {
        +BookDetails details
        +onSet(field, value) void
        +starFills(rating) List
        +nextStarRating(current, tappedStar) int
    }

    class BookDetails {
        +Book book
        +MetadataSnapshot metadata
        +Double? progression
        +int annotations
        +List~BookEvaluation~ evaluations
        +boolean liseurSyncConfigured
    }

    class BookEvaluation {
        +string field
        +string? value
        +string? title
        +string? author
        +long updated_at
    }

    PersonalEvaluationCard --> BookDetails : "reads rating and review"
    PersonalEvaluationCard --> PersonalEvaluation : "uses constants and validator"
    BookDetails --> BookEvaluation : "holds per-field evaluations"
```

**Diagram sources**
- [PersonalEvaluationCard.kt:60-220](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/PersonalEvaluationCard.kt#L60-L220)
- [PersonalEvaluation.kt:1-13](file://app/src/main/kotlin/com/chmouel/liseur/domain/PersonalEvaluation.kt#L1-L13)
- [BookDetailsViewModel.kt:45-90](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/BookDetailsViewModel.kt#L45-L90)

**Section sources**
- [PersonalEvaluationCard.kt:1-240](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/PersonalEvaluationCard.kt#L1-L240)
- [PersonalEvaluation.kt:1-13](file://app/src/main/kotlin/com/chmouel/liseur/domain/PersonalEvaluation.kt#L1-L13)

### `BookScreen` and the detail row context

Although named `BookScreen`, this entity currently stores per-book screen behaviour, primarily `keep_screen_on`. Its documentation explains the core contract clearly: one row means the answer has been given and persists across global setting changes; absence means the book follows the app-wide default.

This is important for understanding the detail sheet contract: a book-specific persistence entry is a *signal that something has been answered*, not merely a boolean flag. Any future status, preference, or evaluation row should make the same intentional distinction.

The DAO observes one book by URL and offers an upsert, making it safe to call repeatedly with the same value.

**Section sources**
- [BookScreen.kt:1-44](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookScreen.kt#L1-L44)

### Hardcover interactions

ADR 0076 adds “Update from Hardcover” to the Play build whenever an edition match exists. It fetches candidate fields, compares them to locally stored overrides, and presents checkboxes. Defaults tick covers and fields with blank local values; existing local values begin unchecked. Values exceeding override byte limits are omitted entirely.

ADR 0077 adds two-way rating and review synchronization when a Hardcover account is connected and the book is matched and not excluded. Base values per book and field detect independent edits. Conflicts disable background changes for that field until resolved. Reviews may become public on Hardcover, which the card surfaces with a public icon and descriptive note.

| Concern | Behaviour |
|---|---|
| Cover download | Downloaded once when the sheet opens; not redownloaded if hash is sufficiently close |
| Description language mismatch | Not offered when common words suggest a different language |
| Conflict resolution | Offer “Keep Liseum’s” or “Use Hardcover’s” |
| Base maintenance | Updated when neither side changes from stored base |
| Privacy | Rated and reviewed publicly on Hardcover by design |

**Section sources**
- [ADR 0076-hardcover-details-update.md:1-57](file://docs/adr/0076-hardcover-details-update.md#L1-L57)
- [ADR 0077-hardcover-rating-review-sync.md:1-75](file://docs/adr/0077-hardcover-rating-review-sync.md#L1-L75)
- [PersonalEvaluationCard.kt:100-180](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/PersonalEvaluationCard.kt#L100-L180)

## Dependency Analysis

The detail screen depends on several orthogonal data streams that must be observed together.

```mermaid
graph TB
    subgraph "Observable inputs"
        BookFlow["bookDao.observeByUrl"]
        MetaFlow["metadataDao.observe"]
        ProgressFlow["progressDao.observe"]
        FingerprintFlow["identityDao.observeFingerprint"]
        EvalFlow["evaluationDao.observe"]
        ServerFlow["remoteServerDao.observe"]
    end

    subgraph "Derived state"
        Folder["folderDisplayName"]
        Formats["DownloadFormats.decode"]
        PickedFormat["DownloadFormats.pick"]
        ResolvedMeta["resolveMetadata"]
        BookDetailsObj["BookDetails"]
    end

    subgraph "Output"
        StateFlow["BookDetailsUiState"]
    end

    BookFlow --> ResolvedMeta
    MetaFlow --> ResolvedMeta
    ProgressFlow --> BookDetailsObj
    FingerprintFlow --> BookDetailsObj
    EvalFlow --> BookDetailsObj
    ServerFlow --> BookDetailsObj
    Folder --> BookDetailsObj
    Formats --> BookDetailsObj
    PickedFormat --> BookDetailsObj
    ResolvedMeta --> BookDetailsObj
    BookDetailsObj --> StateFlow
```

**Diagram sources**
- [BookDetailsViewModel.kt:90-180](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/BookDetailsViewModel.kt#L90-L180)

### Cross-component integrity

| Relationship | Rule |
|---|---|
| Evaluation ↔ book row | Generation checked before commit |
| Evaluation ↔ work identity | Captures identifiers before clearing fingerprint so pending edits resolve |
| Metadata override ↔ book generation | Every write checks the reviewed generation |
| Hardcover rating/review ↔ base pair | Compares local and remote against last agreed base |
| Status act ↔ position events | Reads queue position before unread reset |
| Sync acknowledgements | Owed status or metadata changes stay unsent until peers catch up |

The most failure-prone boundary is device disagreement. The code resolves it through ordered receipt, stable writer IDs, per-field bases, acknowledgement tracking, and explicit reader choice for unresolved conflicts. It does not guess that one device always wins.

**Section sources**
- [BookDetailsViewModel.kt:160-205](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/BookDetailsViewModel.kt#L160-L205)
- [ADR 0073-private-ratings-and-reviews.md:25-67](file://docs/adr/0073-private-ratings-and-reviews.md#L25-L67)
- [BookMetadataOverride.kt:40-187](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookMetadataOverride.kt#L40-L187)

## Performance Considerations

Several decisions in these components are explicitly about avoiding unnecessary work on the detail thread:

1. **No eager hash computation.** ADR 0016 forbids computing hashes just to fill a detail row. Fingerprints are measured lazily and only shown when the stored `file_modified_at` equals the book's current modification time.
2. **Lazy detail lists.** Section keys prevent the scrolled section from jumping when metadata arrives from behind.
3. **Single classification.** Sharing one status function removes repeated branch logic across library, series, and details.
4. **Cover reuse.** Hardcover downloads the cover once when the update sheet opens and skips redundant saves based on differences.
5. **Ordered evaluation sync.** Requests are sent in revision order and limited to up to 20 works per pass; identical retries remain valid after reconnecting with a different device token for the same account.
6. **Generation guards.** Prevents unnecessary network or storage work against a stale book row.

Back-compatibility cost is also part of performance here: per-peer sync rows and retained identities grow only with books the user interacted with, not with every catalog entry.

[No sources needed since this section aggregates previously cited guidance]

## Troubleshooting Guide

### Status shows “Continue reading” despite being marked unread

Check whether the unread reset has been acknowledged by every peer. As long as `unread_reset_revision` remains owed, position history and the oldest accepted remote location can keep appearing until the peer reaches that revision. If reading was resumed legitimately, the next real movement clears the unread override in the same transaction.

Also verify that all status views use the same `shelfStateFor` or equivalent classification. If a custom screen computes status from raw percentage alone, it will contradict the shelf.

**Section sources**
- [ADR 0065-marking-a-book-unread.md:15-60](file://docs/adr/0065-marking-a-book-unread.md#L15-L60)

### Personal rating saved but appears invalid

Wire values must be integers between 2 and 10 and must equal their own ASCII text. Half stars are represented as `1 × 2 = 2` for full 1-star, `2 × 2 − 1 = 3` for half 1.5-stars, and so on. A string such as `"1.5"` is not a valid wire value; the UI converts taps into integers first.

Reviews fail if blank, contain `NUL`, or exceed 8192 UTF-8 bytes. Remove offending characters or shorten the text.

**Section sources**
- [PersonalEvaluation.kt:1-13](file://app/src/main/kotlin/com/chmouel/liseur/domain/PersonalEvaluation.kt#L1-L13)
- [PersonalEvaluationCard.kt:60-90](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/PersonalEvaluationCard.kt#L60-L90)

### Evaluation disappears after file replacement or account switch

A deleted or replaced file intentionally keeps its evaluation under a retained identity. However, drafts must capture identifiers before clearing the fingerprint and must verify identity in the same transaction as the evaluation write. If a merge or account rekey occurs, the application should retain local values without automatically uploading them to the newly selected account.

For metadata overrides and Hardcover evaluation bases, leaving an account retires outstanding local revisions and drops agreements while preserving the device-local value. That is expected; resynchronizing the old account does not retroactively resume those requests.

**Section sources**
- [ADR 0073-private-ratings-and-reviews.md:15-45](file://docs/adr/0073-private-ratings-and-reviews.md#L15-L45)
- [WorkIdentity.kt:100-130](file://app/src/main/kotlin/com/chmouel/liseur/data/db/WorkIdentity.kt#L100-L130)

### Hardcover review differs between devices after reconnecting

Hardcover retains request fingerprints and writer revisions. Identical retries remain valid after reconnecting with a different device token for the same account. If a conflict persists, the field stays locked until the reader chooses “Keep Liseau’s” or “Use Hardcover’s”. Do not force a second write while a base remains uncertain.

**Section sources**
- [ADR 0077-hardcover-rating-review-sync.md:20-60](file://docs/adr/0077-hardcover-rating-review-sync.md#L20-L60)

### Metadata update applies nothing

“Update from Hardcover” only suggests fields that differ. Blank fields and cover previews default to ticked, but an existing local value begins unchecked. Values beyond override byte limits are silently omitted. Always confirm the checkbox preview before confirming.

Also remember that a refreshed underlying edition replaces the cached generation; the update writes only succeed if the reviewed book generation is still current.

**Section sources**
- [ADR 0076-hardcover-details-update.md:10-57](file://docs/adr/0076-hardcover-details-update.md#L10-L57)
- [BookMetadataOverride.kt:40-120](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookMetadataOverride.kt#L40-L120)

## Conclusion

The detail sheet is a layered authority, not a flat record.

- `BookDetailsScreen` renders it; `BookDetailsViewModel` combines only the stable pieces the UI needs.
- Reading status comes from deliberate choices, with unread resetting position and staying consistent across every screen through a single classification function.
- Personal evaluation consists of a small, validated wire format that is independently removable, safely migrated with work identity, and synchronized by receipt order rather than by device timestamp.
- Metadata overrides and per-book AI preferences extend the book without editing the source file, and they escape changed `work_id` through explicit sync tracking.
- Device disagreement is resolved with stable writer identifiers, per-field bases, acknowledged receipts, and explicit reader choice—never by assuming one client is correct.

Future extensions should therefore preserve the same contracts: distinguish answers from defaults, validate immediately, scope persistence to a generation or identity, and record why a value is believed until peers can confirm it.

[No sources needed since this section summarizes without analyzing additional specific files]