# Vocabulary Review Engine & Spaced Repetition

<cite>
**Referenced Files in This Document**
- [VocabularyMerge.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt)
- [VocabularySync.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/VocabularySync.kt)
- [VocabularySchedule.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularySchedule.kt)
- [VocabularyReviewScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyReviewScreen.kt)
- [VocabularyFiles.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyFiles.kt)
- [VocabularyDao.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyDao.kt)
- [VocabularyRepository.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyRepository.kt)
- [LiseurSyncVocabulary.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncVocabulary.kt)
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

This document describes the **Vocabulary Review Engine and Spaced Repetition** subsystem of Liseur. It explains the complete lifecycle of a captured word, from the initial reader selection through persistence, staged review scheduling, spaced-repetition intervals, and Anki CSV export. It focuses on three pillars:

- **Capture to merge:** how a user selection becomes a `VocabularyWord` row, then a merged entry via `VocabularyMerge.kt`.
- **Staged reviews and sync:** how `VocabularySync` rows are transformed into review items, including the `vocabulary_staged_review` table.
- **Spaced repetition:** how the interval/streak/due-date state is computed and scheduled.

The design is intentionally decoupled: domain logic (`VocabularyMerge`) holds no Android/Room dependencies, while UI screens (`VocabularyReviewScreen`) only drive operations through a repository abstraction (`VocabularyRepository`). The data layer lives in Room entities (`VocabularyWord`, `VocabularyOccurrence`, `VocabularyReview`) plus a peer-specific sync schema defined in `VocabularySync.kt`.

## Project Structure

The vocabulary subsystem spans several packages:

| Package | Responsibility |
|---|---|
| `com.chmouel.liseur.domain` | Pure Kotlin merge/reconcile logic (`VocabularyMerge`), no framework imports. |
| `com.chmouel.liseur.data.db` | Room entities for peer sync state (`VocabularyWordSync`, `VocabularyReviewSync`, `VocabularyStagedReview`) and `VocabularySyncDao`. |
| `com.chmouel.liseur.vocabulary` | Domain model, DAO, repository, scheduler, UI screens, file I/O (CSV/JSON export). |
| `com.chmouel.liseur.reader.dictionary`, `reader.footnotes` | Capture sources (dictionary definition, footnotes) that create vocabulary rows. |
| `com.chmouel.liseur.data.liseursync` | Peer sync orchestrator that applies remote words/reviews and attaches staged reviews. |

```mermaid
graph TB
    subgraph "Capture"
        Selection["Reader Selection / Dictionary / Footnotes"]
    end
    subgraph "Domain"
        Merge["VocabularyMerge<br/>mergeWordMetadata / mergeOccurrences / reconcileSchedule"]
        Schedule["VocabularySchedule<br/>scheduleVocabulary / Recall"]
    end
    subgraph "Data Layer"
        Entities["Room Entities:<br/>VocabularyWord / Occurrence / Review"]
        SyncSchema["Peer Sync Schema:<br/>vocabulary_word_sync / vocabulary_review_sync / vocabulary_staged_review"]
        Dao["VocabularyDao / VocabularySyncDao"]
    end
    subgraph "Sync"
        LiseurSync["LiseurSyncVocabulary"]
    end
    subgraph "UI"
        ReviewScreen["VocabularyReviewScreen"]
        Screen["VocabularyScreen / Stats / Settings"]
    end
    subgraph "Export"
        Files["VocabularyFiles<br/>CSV + JSON writer"]
    end

    Selection --> Merge
    Merge --> Entities
    Schedule --> ReviewScreen
    Entities --> Dao
    SyncSchema --> Dao
    LiseurSync --> SyncSchema
    LiseurSync --> Entities
    ReviewScreen --> Dao
    Screen --> Dao
    Files --> Entities
```

**Diagram sources**
- [VocabularyMerge.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt#L1-L120)
- [VocabularySync.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/db/VocabularySync.kt#L1-L200)
- [VocabularySchedule.kt:1-37](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularySchedule.kt#L1-L37)
- [VocabularyReviewScreen.kt:90-130](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyReviewScreen.kt#L90-L130)
- [VocabularyFiles.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyFiles.kt#L1-L120)

**Section sources**
- [VocabularyMerge.kt:1-611](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt#L1-L611)
- [VocabularySync.kt:1-236](file://app/src/main/kotlin/com/chmouel/liseur/data/db/VocabularySync.kt#L1-L236)
- [VocabularySchedule.kt:1-37](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularySchedule.kt#L1-L37)

## Core Components

### VocabularyMerge — Three-way merge engine

`VocabularyMerge` is a pure object responsible for reconciling local, remote, and base snapshots. It defines the following core structures:

- `Baseline` — persisted SRS state carried across sessions (`dueAt`, `reviewedAt`, `streak`, `intervalMinutes`, `repetitions`).
- `WordMetadata` — per-word summary (`word`, `definition`, `translationLanguage`, `notes`, timestamps, `baseline`).
- `Occurrence` — one occurrence of the word in a text (`occurrenceKey`, `workId`, `bookTitle`, `locationKey`, `locator`, `sentence`, `lastSeenAt`, `encounters`).
- `ReviewEvent` — an immutable rating event bound to a `syncId` and word generation.
- `ReconciledSchedule` — the outcome of `reconcileSchedule` (final due/reviewed/streak/interval/repetitions and optional `firstReviewSyncId`).

#### Duplicate detection fields

Duplicate detection for word metadata compares **three** fields in this precedence order:

1. `word` (the normalized target word string)
2. `definitionEdited` — whether the user edited the definition
3. `definitionUpdatedAt` — timestamp used as tiebreaker

For occurrences, duplicates are detected by `occurrenceKey`; when a canonical key collides with a provisional key for the same `(workId, wireLocationKey)`, the canonical entry wins and the two are merged.

#### Precedence rules when a later capture overwrites an earlier one

The rule is **"remote wins unless the local side made a deliberate change."** Concretely:

- For `word`: if the base exists and only one side changed relative to it, that winner wins; otherwise the later capture's value wins, falling back to the earlier value if blank.
- For `definition` / `translationLanguage` / `definitionEdited`: if only one side changed relative to base, that side wins. If neither changed, the newer timestamp wins. If both changed and exactly one was user-edited, the edited side wins; if both or neither were edited, the newer `definitionUpdatedAt` wins; as a final tiebreak, lexicographic comparison of `{definition, translationLanguage}` decides.
- A special early return prefers the non-blank side when `base == null` and neither side reports `definitionEdited`.
- For `notes`, the same three-way-change pattern applies, with an empty-string fallback preferring the non-blank value during unconfirmed merges.
- For `occurrence.sentence`, identical logic governs edits and timestamps, again preferring the non-blank sentence during unconfirmed merges.

#### Handling of empty or null definitions

- During `base == null` merges, if one side has a definition and the other does not, the non-null/non-blank side is chosen regardless of timestamps.
- Merged results may still carry `null` definitions; consumers must tolerate them.

#### Multiple captures producing a single merged entry

`mergeOccurrences` builds a linked map keyed by `occurrenceKey`, merging any `(local, remote)` pair via `mergeOccurrencePair`. Two occurrences that resolve to the same `(workId, wireLocationKey)` are deduplicated by replacing the provisional key with the canonical key and re-merging fields such as `lastSeenAt`, `encounters`, `sentence`, and `locator`. The final list is sorted descending by `lastSeenAt` then ascending by `occurrenceKey`.

#### SRS reconciliation

`reconcileSchedule` sorts live `ReviewEvent`s by `reviewedAt` then `syncId`, filters to reviews after the baseline cutoff, and replays `scheduleVocabulary` for each. It recomputes streak, interval, due date, repetitions, and records `firstReviewSyncId` only when there was no baseline history.

**Section sources**
- [VocabularyMerge.kt:40-120](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt#L40-L120)
- [VocabularyMerge.kt:120-210](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt#L120-L210)
- [VocabularyMerge.kt:210-300](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt#L210-L300)
- [VocabularyMerge.kt:300-420](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt#L300-L420)
- [VocabularyMerge.kt:420-520](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt#L420-L520)

### VocabularySchedule — Spaced repetition interval engine

`VocabularySchedule.kt` implements a simple SM-2–style algorithm. `Recall` enum values drive progression:

- `AGAIN` → streak resets to 0, interval = 5 minutes.
- `HARD` → next streak ≤ 14, interval = half the baseline interval (minimum 10 min).
- `GOOD` → next streak ≤ 13, interval = baseline interval.
- `EASY` → next streak ≤ 12, interval = baseline interval + bonus day.

Baseline intervals grow exponentially starting at streak 8 (30 days × 2^(streak−8)). The helper `vocabularyDayStart` normalizes times to the beginning of the day in a given timezone.

**Section sources**
- [VocabularySchedule.kt:1-37](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularySchedule.kt#L1-L37)

### VocabularySync tables — Word, review, and staged review schemas

Three Room entities track peer synchronization for vocabulary:

| Entity | Table | Primary Key | Purpose |
|---|---|---|---|
| `VocabularyWordSync` | `vocabulary_word_sync` | `peer_id, language, normalized` | Per-peer per-word lifecycle (four-state machine), revision tracking, pending/base fingerprints, tombstoning. |
| `VocabularyReviewSync` | `vocabulary_review_sync` | `peer_id, review_id` | Immutable review events indexed by `(peer_id, language, normalized)` and `(peer_id, local_review_id)`. |
| `VocabularyStagedReview` | `vocabulary_staged_review` | `peer_id, review_id` | Reviews pulled before their parent word arrived; attached once the matching word lands. |

Key fields in `VocabularyWordSync` include `rev`, `generation`, `seq`, `lifecycle` (`SYNCED`, `LOCAL_DELETE_PENDING`, `DELETE_THEN_RESURRECT`, `RESURRECT_PENDING`), and the `acked_*` / `pending_*` snapshot pair used to settle push acknowledgements.

Key fields in `VocabularyReviewSync` include `language`, `normalized`, `word_generation`, `ackedDeleted`, `pendingDeleted`, and `refusedReason`.

Key fields in `VocabularyStagedReview` include `rating`, `reviewed_at`, `interval_minutes`, `due_at`, `seq`, and `word_generation`. These map directly onto review items consumed by the review screen.

**Section sources**
- [VocabularySync.kt:1-236](file://app/src/main/kotlin/com/chmouel/liseur/data/db/VocabularySync.kt#L1-L236)

### VocabularyRepository — Queue and review orchestration

`VocabularyRepository` exposes:

- `reviewQueue(book, newLimit, reviewLimit)` — a `Flow<VocabularyQueue?>` yielding the current card plus a `dueCount` and `completedToday`.
- `review(card, rating, newLimit, reviewLimit)` — records a rating, updates the word's baseline, inserts a `VocabularyReview`, and returns an undo token if applicable.
- `addReview(review)` — low-level insert path used by sync to replay remote ratings.

The queue composition uses `newLimit` for newly added words and `reviewLimit` for existing due words. The DAO query uses `(w.repetitions = 0)` ordering to prefer genuinely new cards, capped by `reviewLimit`.

**Section sources**
- [VocabularyRepository.kt:333-411](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyRepository.kt#L333-L411)
- [VocabularyDao.kt:119](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyDao.kt#L119)

## Architecture Overview

```mermaid
sequenceDiagram
    participant Reader as "Reader Selection"
    participant Repo as "VocabularyRepository"
    participant DAO as "VocabularyDao"
    participant Merge as "VocabularyMerge"
    participant DB as "Room Database"
    participant UI as "VocabularyReviewScreen"

    Reader->>Repo: capture(word, book, location)
    Repo->>DB: insert word row
    Note over Repo,DB: VocabularyWord + VocabularyOccurrence rows

    Repo->>Merge: mergeWordMetadata(base, local, remote)
    Merge-->>Repo: merged WordMetadata
    Repo->>Merge: mergeOccurrences(baseLocals, local, remote)
    Merge-->>Repo: merged occurrences

    UI->>Repo: reviewQueue(book, newLimit, reviewLimit)
    Repo->>DAO: dueCard(now, book, newLimit, reviewLimit)
    DAO-->>Repo: VocabularyDueCard
    Repo-->>UI: VocabularyQueue

    UI->>Repo: review(card, rating, newLimit, reviewLimit)
    Repo->>DB: addReview(review)
    Repo->>DB: update word baseline (streak, interval, dueAt)
    Repo->>Merge: scheduleVocabulary(streak, recall, now)
    Merge-->>Repo: VocabularySchedule
    Repo-->>UI: VocabularyReviewUndo?

    note over UI,DB: Staged reviews arrive and attach when the owning word appears
```

**Diagram sources**
- [VocabularyRepository.kt:333-411](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyRepository.kt#L333-L411)
- [VocabularyMerge.kt:300-420](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt#L300-L420)
- [VocabularyReviewScreen.kt:90-130](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyReviewScreen.kt#L90-L130)

## Detailed Component Analysis

### End-to-End Lifecycle of a Captured Word

1. **Capture.** The reader's selection bar, dictionary lookup, or footnote view creates a vocabulary candidate. Sources write a `VocabularyWord` row plus one or more `VocabularyOccurrence` rows keyed by `occurrenceKey` (canonical or provisional).
2. **Persist.** `VocabularyDao` persists the word and its occurrences; `addedAt` is set.
3. **Merge.** On sync, `VocabularyMerge.mergeWordMetadata` and `mergeOccurrences` reconcile against a base snapshot (the previously acknowledged server state). Field-winner decisions follow the precedence rules documented above.
4. **Stage reviews.** Remote reviews whose parent word has not yet landed are written to `vocabulary_staged_review`. When the parent word arrives, `LiseurSyncVocabulary.attachStagedReviews` matches them by `(language, normalized, word_generation)` and promotes them into live review rows.
5. **Reconcile schedule.** `VocabularyMerge.reconcileSchedule` replays all applicable reviews over the `Baseline` to produce a `ReconciledSchedule`.
6. **Schedule.** `VocabularySchedule.scheduleVocabulary` converts a `Recall` rating into a new streak, `intervalMinutes`, and absolute `dueAt`.
7. **Queue.** `VocabularyRepository.reviewQueue` reads `VocabularyDueCard`, which embeds `VocabularyWord` and the count of eligible due cards.
8. **Review.** `VocabularyReviewScreen` swipes/rates; `VocabularyRepository.review` writes a `VocabularyReview`, updates the word's baseline, and computes the next due time.
9. **Export.** `VocabularyFiles.writeVocabularyCsv` produces columns `word`, `definition`, `sentence`, `book`, `language`; `writeVocabularyJson` serializes the full record set.

**Section sources**
- [VocabularyFiles.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyFiles.kt#L1-L200)
- [VocabularyReviewScreen.kt:90-200](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyReviewScreen.kt#L90-L200)
- [VocabularyRepository.kt:333-411](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyRepository.kt#L333-L411)

### Merge Strategy in VocabularyMerge.kt — Complete Rules

```mermaid
flowchart TD
    Start(["mergeWordMetadata(base, local, remote)"]) --> CheckBase{"base != null?"}
    CheckBase -->|Yes| CompareWord["Compare 'word' field<br/>against base on both sides"]
    CheckBase -->|No| PickLater["Pick remote.word,<br/>fallback to local.word if blank"]
    CompareWord --> MergeDef["mergeDefinition(...)"]
    PickLater --> MergeDef
    MergeDef --> MergeNotes["mergeNotes(...)"]
    MergeNotes --> MergeBaseline["mergeBaseline(local.baseline, remote.baseline)"]
    MergeBaseline --> Result(["Merged WordMetadata"])

    subgraph DefinitionRules
        DefNone{"Neither side changed?"}
        DefLocalOnly{"Only local changed?"}
        DefRemoteOnly{"Only remote changed?"}
        BothChanged{"Both changed?"}
        DefEdit{"Exactly one side<br/>user-edited?"}
        DefTS{"Timestamps differ?"}
    end
```

**Diagram sources**
- [VocabularyMerge.kt:80-210](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt#L80-L210)

#### Exact field comparison for duplicates

- **Words:** `word` string equality.
- **Occurrences:** `occurrenceKey` equality; additionally, canonical-vs-provisional collision resolution on `(workId, wireLocationKey)`.
- **Baseline:** ordered tuple comparison `(reviewedAt != null, reviewedAt ?: 0, repetitions, streak, intervalMinutes, dueAt)`.

#### Precedence when a later capture overwrites

For both definitions and notes, the algorithm is:

- If `base != null` and exactly one side changed → that side wins outright.
- If neither side changed → pick the side with the newer update timestamp (for definitions) or the newer `notesUpdatedAt` (for notes), preserving the other side's unchanged values.
- If both changed → compare `definitionEdited` / notes-edit flags first, then timestamps, then a deterministic lexicographic fallback.
- For `base == null` (unconfirmed initial merge) → prefer the non-empty definition/notes side, else fall back to timestamps.

#### How previous reviews are preserved

Reviews are immutable. They live in `vocabulary_review_sync` with a `review_id` primary key and an index on `(peer_id, language, normalized)`. `VocabularyReviewSync.row` is never retargeted to another generation; an undo is recorded as a delete request. When computing `ReconciledSchedule`, `reconcileSchedule` filters to reviews strictly after `baseline.reviewedAt`, so earlier historical reviews remain part of the cumulative schedule without being duplicated.

#### How `VocabularySync` rows transform into review items

A `VocabularyReviewSync` row carries `language`, `normalized`, `word_generation`, `rating`, `reviewed_at`, `interval_minutes`, and `due_at`. During pull, `LiseurSyncVocabulary` materializes a staged review in `vocabulary_staged_review`. Once the matching `VocabularyWordSync` row appears, staged reviews are promoted and become visible to the review queue through the DAO queries.

**Section sources**
- [VocabularyMerge.kt:40-120](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt#L40-L120)
- [VocabularyMerge.kt:120-210](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt#L120-L210)
- [VocabularyMerge.kt:300-420](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt#L300-L420)
- [VocabularySync.kt:120-200](file://app/src/main/kotlin/com/chmouel/liseur/data/db/VocabularySync.kt#L120-L200)

### Spaced-Repetition Intervals

```mermaid
flowchart TD
    Entry([Rating received]) --> Rating{"Which Recall value?"}
    Rating -->|AGAIN| Again["streak = 0<br/>interval = 5 min"]
    Rating -->|HARD| Hard["next = clamp(streak, 0, 14)<br/>interval = intervalFor(next)/2 min, min 10"]
    Rating -->|GOOD| Good["next = clamp(streak, 0, 13) + 1<br/>interval = intervalFor(next)"]
    Rating -->|EASY| Easy["next = clamp(streak, 0, 12) + 2<br/>interval = intervalFor(next)"]
    Again --> Due([dueAt = now + interval*60_000])
    Hard --> Due
    Good --> Due
    Easy --> Due
```

**Diagram sources**
- [VocabularySchedule.kt:10-37](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularySchedule.kt#L10-L37)

### Review Queue Semantics

- **Items queued per session:** determined by `newLimit` (new words) and `reviewLimit` (existing due words). The `dueCard` SQL caps total candidates by `reviewLimit`, and `reviewQueue` computes remaining capacity as `max(0, limit - today.total)`.
- **Completion recording:** each swipe calls `repository.review(card, rating, newLimit, reviewLimit)`, which inserts a `VocabularyReview`, advances the word's baseline (`streak`, `intervalMinutes`, `dueAt`, `repetitions`, `reviewedAt`), and returns an undo token.
- **After all items are reviewed:** the screen renders a "done" state (`vocabulary_review_done`) with a back button. The `dueCount` drops to zero and the next `dueCard` query yields `null`.

**Section sources**
- [VocabularyReviewScreen.kt:90-200](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyReviewScreen.kt#L90-L200)
- [VocabularyRepository.kt:333-411](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyRepository.kt#L333-L411)
- [VocabularyDao.kt:119](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyDao.kt#L119)

### Exporting a Deck

`VocabularyFiles.writeVocabularyCsv` writes a tab-separated (with `#separator:comma`) header line followed by one row per occurrence:

| Column | Source |
|---|---|
| `word` | `VocabularyWord.word` |
| `definition` | `VocabularyWord.definition` (blank if absent) |
| `sentence` | `VocabularyOccurrence.sentence` |
| `book` | `VocabularyOccurrence.bookTitle` |
| `language` | `VocabularyWord.language` |

For records with no occurrences, a single row is emitted with empty `sentence` and `book`. The JSON writer includes additional fields such as `occurrences`, `reviews`, `baseline*`, `definitionUpdatedAt`, and `notesUpdatedAt`.

**Section sources**
- [VocabularyFiles.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyFiles.kt#L1-L200)

## Dependency Analysis

```mermaid
classDiagram
    class VocabularyMerge {
        +wireLocationKey(locationKey) String
        +canonicalOccurrenceKey(workId, locationKey) String
        +provisionalOccurrenceKey(bookUrl, bookTitle, locationKey) String
        +mergeWordMetadata(base, local, remote) WordMetadata
        +mergeOccurrences(base, local, remote) List
        +mergeBaseline(local, remote) Baseline
        +reconcileSchedule(addedAt, baseline, reviews) ReconciledSchedule
        +onLocalDelete(sync) VocabularyWordSync?
        +onLocalCollect(sync) VocabularyWordSync?
        +decideRemoteWord(remoteDeleted, remoteGeneration, sync, localWordId) RemoteWordAction
        +onPushWordAck(sync, resRev, resGeneration, resSeq) VocabularyWordSync
    }

    class VocabularySchedule {
        <<enum>>
        Recall
        +scheduleVocabulary(streak, rating, now) VocabularySchedule
        +vocabularyDayStart(now, zone) Long
    }

    class VocabularyWordSync {
        +peerId String
        +language String
        +normalized String
        +rev Long
        +generation Long
        +lifecycle String
        +ackedFingerprint String
        +pendingJson String?
        +pendingIntent String?
    }

    class VocabularyReviewSync {
        +peerId String
        +reviewId String
        +language String
        +normalized String
        +wordGeneration Long
        +rating String
        +reviewedAt Long
        +intervalMinutes Int
        +dueAt Long
    }

    class VocabularyStagedReview {
        +peerId String
        +reviewId String
        +language String
        +normalized String
        +wordGeneration Long
        +rating String
        +reviewedAt Long
        +intervalMinutes Int
        +dueAt Long
    }

    VocabularyMerge --> VocabularySchedule : "replays ratings"
    VocabularyMerge --> VocabularyWordSync : "updates lifecycle"
    VocabularyMerge --> VocabularyReviewSync : "reconciles schedule"
    VocabularySyncDao --> VocabularyWordSync : "persists"
    VocabularySyncDao --> VocabularyReviewSync : "persists"
    VocabularySyncDao --> VocabularyStagedReview : "persists"
```

**Diagram sources**
- [VocabularyMerge.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt#L1-L120)
- [VocabularySchedule.kt:1-37](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularySchedule.kt#L1-L37)
- [VocabularySync.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/db/VocabularySync.kt#L1-L200)

### Coupling Summary

- `VocabularyMerge` depends on nothing but stdlib (`MessageDigest`, `Base64`) and the `Recall` enum. This makes it unit-testable without Android.
- `VocabularySchedule` is likewise framework-free.
- `VocabularySyncDao` couples Room entity types to DAO methods; it is generated at build time (`VocabularyDao_Impl`).
- `LiseurSyncVocabulary` is the integration point between sync network traffic and the local schema.

**Section sources**
- [VocabularyMerge.kt:1-10](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt#L1-L10)
- [VocabularySchedule.kt:1-8](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularySchedule.kt#L1-L8)
- [VocabularySync.kt:200-236](file://app/src/main/kotlin/com/chmouel/liseur/data/db/VocabularySync.kt#L200-L236)

## Performance Considerations

- **Hashing keys:** `wireLocationKey` truncates long location keys to 128 bytes before SHA-256 encoding to keep wire payloads small.
- **Deduplication:** `mergeOccurrences` uses associative maps (`associateBy`) for O(n) grouping, avoiding quadratic scans.
- **Interval growth:** exponential base means high-streak reviews are evaluated far less frequently, keeping daily review counts manageable.
- **File I/O bounds:** `readVocabulary` enforces a 32 MB maximum file size before parsing, preventing memory exhaustion.
- **Database indexing:** `VocabularyReviewSync` maintains an index on `(peer_id, language, normalized)` so review lookups per word are fast.

## Troubleshooting Guide

### Empty review queues

If the review screen shows "done" immediately:

1. Verify `newLimit` and `reviewLimit` settings are non-zero.
2. Confirm `VocabularyWord.dueAt <= now` for at least one word (the DAO filters by `dueAt`).
3. Ensure the word has a non-null `reviewedAt` or a valid `streak` — `dueCard` eligibility requires an updated baseline.
4. Check that `sessionCount`/`today.total` did not cap the session before items were fetched.

**Section sources**
- [VocabularyRepository.kt:349-388](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyRepository.kt#L349-L388)
- [VocabularyDao.kt:470-481](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyDao.kt#L470-L481)

### Duplicate entries across sessions

Causes and fixes:

- **Provisional vs canonical keys:** if a book is imported under different URLs/titles, occurrences collide only when `workId` matches. Ensure `workId` is consistent across imports so canonical keys de-duplicate correctly.
- **Missing `workId`:** occurrences without a `workId` skip de-duplication entirely and appear as separate rows.
- **Sync rev/gen mismatch:** if `acked_base_json` lags behind the server, `decideRemoteWord` may choose `MERGE_WITH_REMOTE` where a replacement would have been expected. Verify `onPushWordAck` settled the acknowledgement.

**Section sources**
- [VocabularyMerge.kt:1-40](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt#L1-L40)
- [VocabularyMerge.kt:210-300](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt#L210-L300)
- [VocabularyMerge.kt:520-611](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt#L520-L611)

### Missing definitions

- Definitions may legitimately be `null` until populated. Consumers should treat `word.definition.orEmpty()` as safe.
- During an unconfirmed merge (`base == null`), if both sides report `definitionEdited == false` and one side is blank, the non-blank side wins automatically.
- If the word's `definitionUpdatedAt` is older than the remote's, the remote version wins even if the local side made no edits.

**Section sources**
- [VocabularyMerge.kt:80-210](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt#L80-L210)
- [VocabularyFiles.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyFiles.kt#L1-L120)

### Exported decks do not match expected Anki columns

`writeVocabularyCsv` emits exactly five columns: `word`, `definition`, `sentence`, `book`, `language`. If you expect extra columns, add them to the `csvColumns` list and the row-writing loop in `writeVocabularyCsv`. Note that records with zero occurrences produce a single row with empty `sentence`/`book`, while multiple occurrences emit one row per occurrence — this is why the output can contain multiple rows per word.

**Section sources**
- [VocabularyFiles.kt:150-200](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyFiles.kt#L150-L200)

## Conclusion

The Vocabulary Review Engine separates concerns cleanly: `VocabularyMerge` holds all three-way merge and SRS reconciliation logic in framework-free code, `VocabularySchedule` encapsulates the interval algorithm, and the Room sync schema (`VocabularyWordSync`, `VocabularyReviewSync`, `VocabularyStagedReview`) models the four-state lifecycle plus immutable review events. Capture flows through well-defined stages — persist → merge → stage → reconcile → schedule → queue → review → export — with explicit precedence rules governing every field conflict. By understanding the duplicate-key fields, the "remote-unless-local-edited" rule, and the staged-review attachment mechanism, developers can diagnose empty queues, duplicate entries, missing definitions, and misaligned exports quickly.