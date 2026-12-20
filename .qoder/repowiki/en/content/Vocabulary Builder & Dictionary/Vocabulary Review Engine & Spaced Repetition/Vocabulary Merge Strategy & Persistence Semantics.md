# Vocabulary Merge Strategy & Persistence Semantics

<cite>
**Referenced Files in This Document**
- [VocabularyMerge.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt)
- [VocabularySync.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/VocabularySync.kt)
- [LiseurDatabase.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt)
- [VocabularyDao.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyDao.kt)
- [VocabularySchedule.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularySchedule.kt)
- [LiseurSyncVocabulary.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncVocabulary.kt)
- [VocabularyMergeTest.kt](file://app/src/test/kotlin/com/chmouel/liseur/domain/VocabularyMergeTest.kt)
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

This document explains two tightly coupled subsystems that implement vocabulary synchronization and spaced-repetition scheduling in Liseur:

- **`VocabularyMerge`** — a pure, deterministic reconciliation module. It answers "what should the database contain" given three snapshots: the `base` (server's previously confirmed state), `local` (this device's edits), and `remote` (a server event). It also computes a stable spaced-repetition schedule from an optional baseline plus a list of live review events, using the card-recall curve.
- **Persistence Semantics** — the Room entity contract for sync state (`VocabularyWordSync`, `VocabularyReviewSync`, `VocabularyStagedReview`), how push acknowledgements settle pending rows, and how reviews pulled before their parent word arrive are staged and later attached.

The goal is to make the merge policy explicit so callers (pull/push conflict handlers) can be read as prose about intent rather than opaque conditionals.

## Project Structure

The relevant source trees and tests are grouped by responsibility:

| Layer | Package | Responsibility |
| --- | --- | --- |
| Domain logic | `com.chmouel.liseur.domain` | Deterministic merge and scheduling algorithms |
| Schema / DAO | `com.chmouel.liseur.data.db` | Room entities for word, review, and staged-review sync metadata |
| Sync protocol | `com.chmouel.liseur.data.liseursync` | Pull/push orchestration, feed parsing, attach/stage/reconcile |
| Domain model persistence | `com.chmouel.liseur.vocabulary` | `VocabularyWord`, `VocabularyOccurrence`, `VocabularyReview`, schedule |
| Tests | `app/src/test/kotlin/.../domain/VocabularyMergeTest.kt` | Branch coverage for every public merge function |

```mermaid
graph TB
    subgraph "Domain"
        VM["VocabularyMerge"]
        VS["VocabularySchedule<br/>Recall, intervalFor"]
    end

    subgraph "Schema / DAO"
        VWS["VocabularyWordSync"]
        VRS["VocabularyReviewSync"]
        VSR["VocabularyStagedReview"]
        VSDao["VocabularySyncDao"]
        VDao["VocabularyDao"]
    end

    subgraph "Protocol Orchestration"
        LSV["LiseurSyncVocabulary"]
    end

    VM --> VS
    LSV --> VM
    LSV --> VSDao
    LSV --> VDao
    VSDao --> VWS
    VSDao --> VRS
    VSDao --> VSR
    VDao --> VWS
    VDao --> VRS
    VDao --> VSR
```

**Diagram sources**
- [VocabularyMerge.kt:1-611](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt#L1-L611)
- [VocabularySync.kt:1-236](file://app/src/main/kotlin/com/chmouel/liseur/data/db/VocabularySync.kt#L1-L236)
- [LiseurSyncVocabulary.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncVocabulary.kt#L1-L200)

**Section sources**
- [VocabularyMerge.kt:1-611](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt#L1-L611)
- [VocabularySync.kt:1-236](file://app/src/main/kotlin/com/chmouel/liseur/data/db/VocabularySync.kt#L1-L236)

## Core Components

### VocabularyMerge Public API

`VocabularyMerge` exposes key-value helpers, three-way merge functions, and a four-state lifecycle machine.

| Function | Purpose | Parameters | Return Value | Key Branches |
| --- | --- | --- | --- | --- |
| `wireLocationKey` | Truncate long location keys to 128 bytes | `locationKey: String` | Normalized location key string | If length ≤ 128 bytes return original; else SHA-256 Base64Url hash |
| `canonicalOccurrenceKey` | Derive a server-side canonical occurrence ID | `workId: String, locationKey: String` | Deterministic SHA-256 Base64Url string | Prefixes with `work:<len>:<workId>:<wireLen>:<wire>` |
| `provisionalOccurrenceKey` | Derive a per-book local occurrence ID | `bookUrl: String, bookTitle: String, locationKey: String` | Deterministic SHA-256 Base64Url string | Prefixes with `local:<urlLen>:<url>:<titleLen>:<title>:<wireLen>:<wire>` |
| `mergeWordMetadata` | Reconcile word, definition, translation language, notes, timestamps, addedAt, baseline | `base: WordMetadata?`, `local: WordMetadata`, `remote: WordMetadata` | Merged `WordMetadata` | Three-way comparison per field; falls back to remote if base is null |
| `mergeDefinition` | Internal definition/translationLanguage/editor-flag resolution | Same signature via helper | `MergedDefinition` tuple | Local-only → local; remote-only → remote; both changed → editor flag then updatedAt then alphabetical tiebreak |
| `mergeNotes` | Internal notes reconciliation | Same signature | Pair `(notes, notesUpdatedAt)` | Similar three-way plus blank-vs-nonblank prefilter when base is null |
| `mergeBaseline` | Choose newer SRS baseline | `local: Baseline?`, `remote: Baseline?` | Chosen `Baseline?` | Null-oracle early outs; then compare on reviewedAt presence, reviewedAt value, repetitions, streak, intervalMinutes, dueAt |
| `mergeOccurrences` | Three-way set merge of occurrences | `base: List<Occurrence>`, `local: List<Occurrence>`, `remote: List<Occurrence>` | Deduplicated, sorted `List<Occurrence>` | Union of local+remote keys; pair-merge where both exist; then collapse provisional+canonical on same `(workId, wireLocationKey)` |
| `mergeOccurrencePair` | Three-way merge of one occurrence | `base: Occurrence?`, `local: Occurrence`, `remote: Occurrence` | Merged `Occurrence` | Sentence merge + bookTitle three-way + locator max + lastSeen/encounters max |
| `reconcileSchedule` | Fold baseline + live reviews into a schedule | `addedAt: Long`, `baseline: Baseline?`, `reviews: List<ReviewEvent>` | `ReconciledSchedule` | Sort reviews by `(reviewedAt, syncId)`, iterate only those after baseline cutoff |
| `onLocalDelete` | Record a local deletion against sync row | `sync: VocabularyWordSync?` | New or unchanged `VocabularyWordSync?` | Cancels resurrect-pending deletes; sets `LOCAL_DELETE_PENDING`; otherwise clears syncedWordId |
| `onLocalCollect` | Undo a pending delete by re-collecting | `sync: VocabularyWordSync?` | New or unchanged `VocabularyWordSync?` | `LOCAL_DELETE_PENDING` → `DELETE_THEN_RESURRECT`; else no-op |
| `decideRemoteWord` | Resolve pull/push conflict for a remote event | `remoteDeleted: Boolean`, `remoteGeneration: Long`, `sync: VocabularyWordSync?`, `localWordId: Long?` | `RemoteWordAction` enum | Confirmed-live replacement, pending-lifecycle passes-through, tombstone branches |
| `onPushWordAck` | Settle push acknowledgement against pending snapshot | `sync: VocabularyWordSync`, `resRev: Long`, `resGeneration: Long`, `resSeq: Long` | Settled `VocabularyWordSync` | Delete-intent goes to `RESURRECT_PENDING` or `SYNCED`; upsert clears pending and adopts acked fields |

**Section sources**
- [VocabularyMerge.kt:1-611](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt#L1-L611)
- [VocabularyMergeTest.kt:1-374](file://app/src/test/kotlin/com/chmouel/liseur/domain/VocabularyMergeTest.kt#L1-L374)

### VocabularySchedule (recall curve)

The recall curve maps a rating and streak into the next streak, interval minutes, and `dueAt`. `AGAIN` resets the streak; `HARD` caps streak at 14 and halves the normal interval; `GOOD` advances normally; `EASY` fast-tracks one extra step. Default intervals grow exponentially from day 1 past streak 7.

```mermaid
flowchart TD
    Start(["scheduleVocabulary(streak, rating, now)"]) --> RatingSwitch{"rating"}
    RatingSwitch -->|AGAIN| Next0["next = 0"]
    RatingSwitch -->|HARD| Next1["next = streak.coerceIn(0,14)"]
    RatingSwitch -->|GOOD| Next2["next = streak.coerceIn(0,13) + 1"]
    RatingSwitch -->|EASY| Next3["next = streak.coerceIn(0,12) + 2"]
    Next0 --> IntVal["interval = AGAIN ? 5 : HARD ? halfInterval : intervalFor(next)"]
    Next1 --> IntVal
    Next2 --> IntVal
    Next3 --> IntVal
    IntVal --> Due["dueAt = now + interval * 60_000"]
    Due --> End(["return VocabularySchedule(next, interval, dueAt)"])
```

**Diagram sources**
- [VocabularySchedule.kt:1-37](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularySchedule.kt#L1-L37)

**Section sources**
- [VocabularySchedule.kt:1-37](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularySchedule.kt#L1-L37)

## Architecture Overview

The lifecycle machine lives entirely in the domain layer but is exercised through two paths: the user touch path (`onLocalDelete`, `onLocalCollect`) and the network feedback path (`decideRemoteWord`, `onPushWordAck`). The sync orchestrator `LiseurSyncVocabulary` wires these together around the database.

```mermaid
sequenceDiagram
    participant User as "User"
    participant Merge as "VocabularyMerge"
    participant SyncDao as "VocabularySyncDao"
    participant WordDao as "VocabularyDao"
    participant Server as "Remote Server"

    User->>Merge: onLocalDelete(sync)
    Merge-->>SyncDao: upsertWord(LOCAL_DELETE_PENDING)

    User->>Merge: onLocalCollect(sync)
    Merge-->>SyncDao: upsertWord(DELETE_THEN_RESURRECT)

    User->>Server: UPSERT (new word)
    Server-->>User: ACK (rev, generation, seq)

    User->>Merge: onPushWordAck(...)
    Merge-->>SyncDao: upsertWord(SYNCED or RESURRECT_PENDING)

    Merge->>Server: decideRemoteWord(remote, sync, localWordId)
    Server-->>Merge: RemoteWordAction
    alt REPLACE_LOCAL_WITH_REMOTE
        Merge->>WordDao: updateWord + replaceOccurrences
        Merge->>SyncDao: upsertWord(SYNCED, ackedFingerprint)
    else MERGE_WITH_REMOTE
        Merge->>WordDao: applyMetadata + replaceOccurrences
        Merge->>SyncDao: upsertWord(SYNCED, ackedBaseJson)
    end

    Merge->>SyncDao: attachStagedReviews(...)
    Merge->>WordDao: reconcileWordSchedule(wordId)
```

**Diagram sources**
- [LiseurSyncVocabulary.kt:201-500](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncVocabulary.kt#L201-L500)
- [VocabularyMerge.kt:520-611](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt#L520-L611)

## Detailed Component Analysis

### VocabularyMerge: Canonical vs Provisional Occurrence Keys

Two key derivation functions exist because the same physical sentence can be discovered from many books while belonging to exactly one logical `workId`:

- `provisionalOccurrenceKey(bookUrl, bookTitle, locationKey)` — computed per insert, unique per book URL/title combination. It encodes lengths of all parts, so two strings with identical content produce identical hashes regardless of input order.
- `canonicalOccurrenceKey(workId, locationKey)` — derived only after a `workId` is known, collapsing all entries pointing at the same work and wire location.

Both normalize the raw `locationKey` through `wireLocationKey`, which truncates anything longer than 128 bytes. This means duplicate-probe semantics are based on the *normalised* representation, not the raw form.

```mermaid
flowchart LR
    RawLoc["raw locationKey"] --> Wire["wireLocationKey<br/>(<= 128 bytes, else SHA-256 B64Url)"]
    Wire --> Prov["provisionalOccurrenceKey<br/>workId = bookUrl + bookTitle"]
    Wire --> Canon["canonicalOccurrenceKey<br/>workId = resolved workId"]
    Prov --> MergeKeys["mergeOccurrences keys"]
    Canon --> MergeKeys
    MergeKeys --> Collapsed["Collapsible pair on (workId, wireLocationKey)"]
```

**Diagram sources**
- [VocabularyMerge.kt:12-47](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt#L12-L47)
- [VocabularyMerge.kt:270-340](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt#L270-L340)
- [VocabularyDao.kt:90-120](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyDao.kt#L90-L120)

**Section sources**
- [VocabularyMerge.kt:12-47](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt#L12-L47)

### VocabularyMerge: `mergeOccurrences` and Collapse Logic

`mergeOccurrences` builds a union over all `occurrenceKey`s present in either side, applies pair-merge where both sides contribute, and then performs a second-pass collapse.

Key details of the collapse pass:

- Entries without a `workId` bypass collapse entirely — they are kept verbatim.
- The deduplication token is `(workId, wireLocationKey(occ.locationKey))`. Note that `occ.locationKey` is already wire-normalized at the entity level, so this call is idempotent against persisted data.
- When a collision is found, the existing entry is removed from the map and re-merged with the incoming entry as `(existing.copy(occurrenceKey = keptKey), occ.copy(occurrenceKey = keptKey))`, preserving the *canonical* `occurrenceKey` when one of the colliding rows has it.
- Final output is sorted descending by `lastSeenAt` then ascending by `occurrenceKey`, making the order stable for presentation.

```mermaid
flowchart TD
    Start(["mergeOccurrences(base, local, remote)"]) --> BuildMaps["baseByKey / localByKey / remoteByKey"]
    BuildMaps --> AllKeys["union of local + remote occurrenceKey"]
    AllKeys --> ForEach{"each key exists in..."}
    ForEach -->|local only| KeepLocal["keep local"]
    ForEach -->|remote only| KeepRemote["take remote"]
    ForEach -->|both| Pair["mergeOccurrencePair(b,l,r)"]
    KeepLocal --> Dedup["second-pass collapse"]
    KeepRemote --> Dedup
    Pair --> Dedup
    Dedup --> HasWorkId{"workId null?"}
    HasWorkId -->|Yes| Direct["insert verbatim"]
    HasWorkId -->|No| Token["token = (workId, wireLocationKey)"]
    Token --> Seen{"token seen?"}
    Seen -->|No| Insert["byWorkLoc[token] = key"]
    Seen -->|Yes| Combined["remove existing, keep canonical key,<br/>mergeOccurrencePair(existing, occ)"]
    Direct --> Sorted["sort desc lastSeenAt then asc occurrenceKey"]
    Combined --> Sorted
    Insert --> Sorted
    Sorted --> End(["deduplicated list"])
```

**Diagram sources**
- [VocabularyMerge.kt:270-340](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt#L270-L340)

**Section sources**
- [VocabularyMerge.kt:270-340](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt#L270-L340)
- [VocabularyMergeTest.kt:180-230](file://app/src/test/kotlin/com/chmouel/liseur/domain/VocabularyMergeTest.kt#L180-L230)

### VocabularyMerge: `mergeDefinition`, `mergeNotes`, `mergeSentence`

These three private helpers share the same shape: given `base`, compute `localChanged` and `remoteChanged` relative to `base`, then take the exclusive-or branch, fall back to whichever timestamp is newer when neither changed, and finally break ties deterministically.

- **`mergeDefinition`**: compares `(definition, translationLanguage, definitionEdited)` triples. Conflict resolution prefers the side marked `definitionEdited`, then falls back to the larger `definitionUpdatedAt`. When `base == null` and neither side is marked edited and definitions differ, the non-blank side wins; if both are non-blank it falls through to lexicographic comparison of `(definition.orEmpty(), translationLanguage.orEmpty())` so convergence is independent of arrival order.
- **`mergeNotes`**: compares plain `notes` strings. For `base == null` it additionally short-circuits on blank-vs-nonblank before falling back to `notesUpdatedAt`, and uses `maxOf(local.notes, remote.notes)` when timestamps tie.
- **`mergeSentence`**: compares `(sentence, sentenceEdited)`. Its initial-merge special case keeps the non-blank local sentence even when both sides agree the sentence was not edited, matching the "recover unedited local sentence" scenario.

Tiebreaking in the absence of a base is deliberately symmetric — `compareValuesBy` ordering guarantees `merge(left, right)` equals `merge(right, left)`, which is what the tests assert across both orders of arguments.

```mermaid
flowchart TD
    Entry(["mergeX(base, local, remote)"]) --> HasBase{"base != null?"}
    HasBase -->|No| NoBaseBranch["null-base rules:<br/>blank vs non-blank,<br/>timestamp, lexicographic"]
    HasBase -->|Yes| Changed["compute localChanged / remoteChanged"]
    Changed --> OnlyLocal{"only local changed?"}
    OnlyLocal -->|Yes| TakeLocal["take local values"]
    OnlyLocal -->|No| OnlyRemote{"only remote changed?"}
    OnlyRemote -->|Yes| TakeRemote["take remote values"]
    OnlyRemote -->|No| Neither{"neither changed?"}
    Neither -->|Yes| TakeRemoteNewer["take remote values + max(timestamps)"]
    Neither -->|No| Conflict["conflict resolution:<br/>editor flag > timestamp > lexicographic"]
    TakeLocal --> Done(["pair result"])
    TakeRemote --> Done
    TakeRemoteNewer --> Done
    Conflict --> Done
    NoBaseBranch --> Done
```

**Diagram sources**
- [VocabularyMerge.kt:120-215](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt#L120-L215)
- [VocabularyMerge.kt:341-440](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt#L341-L440)

**Section sources**
- [VocabularyMerge.kt:120-215](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt#L120-L215)
- [VocabularyMergeTest.kt:231-310](file://app/src/test/kotlin/com/chmouel/liseur/domain/VocabularyMergeTest.kt#L231-L310)

### VocabularyMerge: `mergeBaseline`

`mergeBaseline` is a pure comparator-based chooser. It returns early when one side is null, then ranks by the ordered projection `(reviewedAt != null, reviewedAt, repetitions, streak, intervalMinutes, dueAt)`. Because `reviewedAt` being non-null sorts first, any baseline that has been reviewed wins over a never-reviewed one, which makes imported baselines dominate freshly-created ones.

**Section sources**
- [VocabularyMerge.kt:216-269](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt#L216-L269)

### VocabularyMerge: `reconcileSchedule`

`reconcileSchedule` turns `addedAt`, an optional `Baseline`, and a `List<ReviewEvent>` into a `ReconciledSchedule`. Algorithm:

1. Sort reviews by `(reviewedAt, syncId)`. The `syncId` secondary key makes the sort completely deterministic for parallel offline review sessions.
2. Seed `streak`, `intervalMinutes`, `dueAt`, `reviewedAt`, `repetitions` from the baseline (falling back to defaults such as `dueAt = addedAt` and `repetitions = 0`).
3. Compute `baselineCutoff = baseline?.reviewedAt`. Only reviews with `reviewedAt > baselineCutoff` are replayed.
4. For each applicable review, parse its rating through `Recall.valueOf(review.rating)` — invalid ratings are silently skipped (`runCatching { ... }.getOrNull() ?: continue`), so malformed remote payloads cannot corrupt the schedule.
5. Call `scheduleVocabulary(streak, recall, reviewedAt)` and accumulate `repetitions += 1`.
6. `firstReviewSyncId` is populated only when the baseline had zero repetitions; in that case it points at the earliest review in the *full* sorted list (including pre-cutoff ones). When a baseline existed, `firstReviewSyncId` is `null`.

```mermaid
flowchart TD
    Start(["reconcileSchedule(addedAt, baseline, reviews)"]) --> Sort["sorted = reviews.sortedBy(reviewedAt, syncId)"]
    Sort --> Seed["seed streak/interval/dueAt/reviewedAt/repetitions from baseline"]
    Seed --> Cutoff["baselineCutoff = baseline?.reviewedAt"]
    Cutoff --> Applicable{"baselineCutoff != null?"}
    Applicable -->|Yes| Filter["apply = reviews where reviewedAt > baselineCutoff"]
    Applicable -->|No| ApplyAll["apply = all reviews"]
    Filter --> Loop["for each review"]
    ApplyAll --> Loop
    Loop --> Parse{"Recall.valueOf(rating) ok?"}
    Parse -->|No| Next["skip review"]
    Parse -->|Yes| Step["next = scheduleVocabulary(streak, recall, reviewedAt)<br/>advance state + repetitions++"]
    Step --> More{"more reviews?"}
    Next --> More
    More -->|Yes| Loop
    More -->|No| FirstId{"baseline.repetitions == 0?"}
    FirstId -->|Yes| SetFirst["firstReviewSyncId = sorted.first().syncId"]
    FirstId -->|No| SkipFirst["firstReviewSyncId = null"]
    SetFirst --> Done(["ReconciledSchedule"])
    SkipFirst --> Done
```

**Diagram sources**
- [VocabularyMerge.kt:441-518](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt#L441-L518)
- [VocabularySchedule.kt:1-37](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularySchedule.kt#L1-L37)

**Section sources**
- [VocabularyMerge.kt:441-518](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt#L441-L518)
- [VocabularyMergeTest.kt:311-374](file://app/src/test/kotlin/com/chmouel/liseur/domain/VocabularyMergeTest.kt#L311-L374)

### VocabularyWordSync: Four-State Lifecycle Machine

`VocabularyWordSync` holds, per peer/language/normalized triple, the agreement state between this device and a remote server. The `lifecycle` column is a string constant chosen from four values.

| State Constant | Meaning | Transitions Into |
| --- | --- | --- |
| `SYNCED` | Normal live or tombstoned agreement. | Push acknowledgement (upsert), pull `REPLACE_LOCAL_WITH_REMOTE`, `MERGE_WITH_REMOTE`, `KEEP_LOCAL_DELETED_UPDATE_REV` |
| `LOCAL_DELETE_PENDING` | Local word was deleted; the server still sees it alive. | `onLocalDelete` |
| `DELETE_THEN_RESURRECT` | Deleted then re-collected locally; must retire old generation before resurrecting. | `onLocalCollect` from `LOCAL_DELETE_PENDING` |
| `RESURRECT_PENDING` | Delete was acknowledged while in `DELETE_THEN_RESURRECT`; ignore own tombstones until resurrection is acked. | `onPushWordAck` on delete acknowledgement |

The table's primary key is `(peer_id, language, normalized)`, so one row covers all incarnations of the same logical word. Auxiliary columns:

- `rev` / `generation` / `seq` — monotonic server handles used for cursor advancement and stale-event filtering.
- `syncedWordId` — foreign reference to the live `vocabulary_words.id` once this device owns a confirmed incarnation; `null` when tombstoned or pending.
- `acked_fingerprint` / `acked_base_json` — the snapshot of the server's confirmed state used as `base` for the next three-way merge. `FINGERPRINT_DELETED` (`"DELETED"`) marks a tombstone.
- `pending_json` / `pending_rev` / `pending_fingerprint` / `pending_base_json` / `pending_intent` / `pending_word_id` — the optimistic copy pushed to the server, retained until acknowledgement arrives so the merge can reconstruct the correct `base`.
- `refused_fingerprint` / `refused_reason` — why the server rejected the last attempt, preventing a busy loop.

```mermaid
stateDiagram-v2
    [*] --> SYNCED : "initial / acked"
    SYNCED --> LOCAL_DELETE_PENDING : "onLocalDelete (server alive or in-flight UPSERT)"
    SYNCED --> SYNCED : "onLocalDelete (no server record -> clear syncedWordId)"
    LOCAL_DELETE_PENDING --> DELETE_THEN_RESURRECT : "onLocalCollect"
    DELETE_THEN_RESURRECT --> RESURRECT_PENDING : "onPushWordAck (delete ACK, INTENT_DELETE)"
    RESURRECT_PENDING --> SYNCED : "onPushWordAck (UPSERT ACK)"
    LOCAL_DELETE_PENDING --> SYNCED : "onPushWordAck (INTENT_UPSERT)"
    SYNCED --> SYNCED : "decideRemoteWord KEEP_LOCAL_DELETED_UPDATE_REV"
    SYNCED --> SYNCED : "decideRemoteWord KEEP_LOCAL_WORD_UPDATE_REV"
```

**Diagram sources**
- [VocabularySync.kt:1-75](file://app/src/main/kotlin/com/chmouel/liseur/data/db/VocabularySync.kt#L1-L75)
- [VocabularyMerge.kt:520-611](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt#L520-L611)

**Section sources**
- [VocabularySync.kt:1-75](file://app/src/main/kotlin/com/chmouel/liseur/data/db/VocabularySync.kt#L1-L75)

#### `decideRemoteWord` Branch Reference

| Condition | Returned Action | Effect in `applyRemoteWord` |
| --- | --- | --- |
| Not remote-deleted AND `sync.syncedWordId == localWordId && generation > 0` AND `remoteGeneration > sync.generation` | `REPLACE_LOCAL_WITH_REMOTE` | Delete old reviews, replace word/occurrences, store new `ackedBaseJson`, attach staged reviews, schedule reconciliation |
| Any other not-deleted case where `lifecycle == LOCAL_DELETE_PENDING` | `KEEP_LOCAL_DELETED_UPDATE_REV` | Advance `rev/generation/seq`, clear pending fields, keep `ackedFingerprint` unless already tombstoned |
| `lifecycle == DELETE_THEN_RESURRECT` | `KEEP_LOCAL_WORD_UPDATE_REV` | Same advance/field-clear as above; word stays local |
| Otherwise | `MERGE_WITH_REMOTE` | Three-way merge using `confirmedBase` derived from `ackedBaseJson` (or echoed `pendingBaseJson` when the remote rev matches the lost-pending rev + 1), then write merged state back |
| Remote tombstone AND `lifecycle == RESURRECT_PENDING` AND `remoteGeneration <= sync.generation` | `IGNORE_OWN_TOMBSTONE` | Delete staged reviews up to `remote.generation`; advance `seq` only |
| Remote tombstone AND `lifecycle == DELETE_THEN_RESURRECT` | `TRANSITION_TO_RESURRECT_PENDING` | Same staged cleanup; persist row in `RESURRECT_PENDING` with tombstoned fingerprint |
| Tombstone AND `localWordId != null` AND (`sync == null` OR `syncedWordId == null` OR `generation == 0`) | `KEEP_UNCONFIRMED_LOCAL_RECORD_TOMBSTONE` | Persist tombstoned row without touching the local word |
| All remaining tombstone cases | `DELETE_LOCAL_AND_RECORD_TOMBSTONE` | Delete local word if present, persist tombstoned row |

```mermaid
flowchart TD
    Start(["decideRemoteWord(remoteDeleted, remoteGeneration, sync, localWordId)"]) --> Deleted{"remoteDeleted?"}
    Deleted -->|No| LiveCheck{"confirmedLiveIncarnation?<br/>syncedWordId==localWordId && generation>0"}
    LiveCheck -->|Yes| Replace{"remoteGeneration > sync.generation?"}
    Replace -->|Yes| R1["REPLACE_LOCAL_WITH_REMOTE"]
    Replace -->|No| Next1{"lifecycle == LOCAL_DELETE_PENDING?"}
    LiveCheck -->|No| Next1
    Next1 -->|Yes| R2["KEEP_LOCAL_DELETED_UPDATE_REV"]
    Next1 -->|No| Next2{"lifecycle == DELETE_THEN_RESURRECT?"}
    Next2 -->|Yes| R3["KEEP_LOCAL_WORD_UPDATE_REV"]
    Next2 -->|No| R4["MERGE_WITH_REMOTE"]
    Deleted -->|Yes| TombCheck1{"lifecycle == RESURRECT_PENDING && remoteGeneration <= sync.generation?"}
    TombCheck1 -->|Yes| T1["IGNORE_OWN_TOMBSTONE"]
    TombCheck1 -->|No| TombCheck2{"lifecycle == DELETE_THEN_RESURRECT?"}
    TombCheck2 -->|Yes| T2["TRANSITION_TO_RESURRECT_PENDING"]
    TombCheck2 -->|No| TombCheck3{"localWordId != null AND (sync==null || syncedWordId==null || generation==0)?"}
    TombCheck3 -->|Yes| T3["KEEP_UNCONFIRMED_LOCAL_RECORD_TOMBSTONE"]
    TombCheck3 -->|No| T4["DELETE_LOCAL_AND_RECORD_TOMBSTONE"]
```

**Diagram sources**
- [VocabularyMerge.kt:520-611](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt#L520-L611)
- [LiseurSyncVocabulary.kt:201-500](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncVocabulary.kt#L201-L500)

**Section sources**
- [VocabularyMerge.kt:520-611](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt#L520-L611)
- [VocabularyMergeTest.kt:115-180](file://app/src/test/kotlin/com/chmouel/liseur/domain/VocabularyMergeTest.kt#L115-L180)

### VocabularyReviewSync: Immutability Contract

`VocabularyReviewSync` stores one immutable event per `review_id`, bound to a single `word_generation`. The comment in the declaration is explicit: "A row is never retagged to another generation; an undo persists a delete request here." Columns:

- `peer_id`, `review_id` — composite primary key.
- `local_review_id` — transient local id while waiting for the parent word; `null` once attached.
- `language`, `normalized` — indexes the review back onto the owning word without joining the words table.
- `word_generation` — the generation under which the review was recorded; **never updated**.
- `seq` — latest monotonic handle for deduplication.
- `acked_deleted` — true when the server acknowledged deletion.
- `pending_json`, `pending_deleted` — optimistic copy and delete-flag before acknowledgement.
- `refused_reason` — why the last upload attempt failed.

The uniqueness index on `(peer_id, local_review_id)` is important: a deleted-and-recreated review gets a fresh `local_review_id`, so the old row remains reachable for rollback. `updateReview` is intentionally absent from the DAO; deletion only ever occurs through `deleteReview(peerId, reviewId)`, keeping the immutability guarantee enforced at the schema boundary.

**Section sources**
- [VocabularySync.kt:76-130](file://app/src/main/kotlin/com/chmouel/liseur/data/db/VocabularySync.kt#L76-L130)

### VocabularyStagedReview: Transient Attachment Points

`VocabularyStagedReview` is a temporary holding table for reviews whose parent word has not yet arrived — which happens across page boundaries in a paginated feed. Columns mirror the persistent review fields plus the `word_generation` needed for attachment, and a `seq` field for ordering.

Attachment happens in `LiseurSyncVocabulary.applyRemoteWord` inside the `REPLACE_LOCAL_WITH_REMOTE` and `MERGE_WITH_REMOTE` branches, calling `attachStagedReviews(peer, language, normalized, generation, wordId)`. Rows are consumed atomically with the word and then deleted; `deleteStagedUpToGeneration(peer, language, normalized, maxGeneration)` prunes them when a tombstone arrives, so stale stage rows never leak into a reconciled schedule.

```mermaid
erDiagram
    VOCABULARY_WORDS ||--o{ VOCABULARY_OCCURRENCES : "has"
    VOCABULARY_WORDS ||--o{ VOCABULARY_REVIEWS : "has"
    VOCABULARY_WORD_SYNC ||--|| VOCABULARY_WORDS : "owned by"
    VOCABULARY_WORD_SYNC ||..|| VOCABULARY_STAGED_REVIEW : "owns (language,normalized,generation)"
    VOCABULARY_WORD_SYNC ||..|| VOCABULARY_REVIEW_SYNC : "owns (language,normalized)"

    VOCABULARY_WORDS {
        int id PK
        string word
        string normalized
        string language
        string definition
        string notes
        long addedAt
        long dueAt
        long reviewedAt
        int streak
        int intervalMinutes
        int repetitions
        boolean definitionEdited
        string ownerAccount
        long definitionUpdatedAt
        long notesUpdatedAt
        long baselineDueAt
        long baselineReviewedAt
        int baselineStreak
        int baselineIntervalMinutes
        int baselineRepetitions
    }

    VOCABULARY_OCCURRENCES {
        int id PK
        long wordId FK
        string bookUrl
        string bookTitle
        string locationKey
        string locator
        string sentence
        long lastSeenAt
        int encounters
        string workId
        string occurrenceKey
        boolean sentenceEdited
        long sentenceUpdatedAt
    }

    VOCABULARY_REVIEWS {
        int id PK
        long wordId FK
        string rating
        long reviewedAt
        int intervalMinutes
        long dueAt
        boolean firstReview
        string syncId
    }

    VOCABULARY_WORD_SYNC {
        string peer_id PK
        string language PK
        string normalized PK
        long rev
        long generation
        long seq
        long syncedWordId
        string lifecycle
        string ackedFingerprint
        string ackedBaseJson
        string pendingJson
        long pendingRev
        string pendingFingerprint
        string pendingBaseJson
        string pendingIntent
        long pendingWordId
        string refusedFingerprint
        string refusedReason
    }

    VOCABULARY_STAGED_REVIEW {
        string peer_id PK
        string review_id PK
        string language
        string normalized
        long word_generation
        string rating
        long reviewed_at
        int interval_minutes
        long due_at
        long seq
    }

    VOCABULARY_REVIEW_SYNC {
        string peer_id PK
        string review_id PK
        long local_review_id
        string language
        string normalized
        long word_generation
        long seq
        boolean acked_deleted
        string pending_json
        boolean pending_deleted
        string refused_reason
    }
```

**Diagram sources**
- [VocabularyDao.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyDao.kt#L1-L120)
- [VocabularySync.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/db/VocabularySync.kt#L1-L200)

**Section sources**
- [VocabularySync.kt:131-200](file://app/src/main/kotlin/com/chmouel/liseur/data/db/VocabularySync.kt#L131-L200)
- [LiseurSyncVocabulary.kt:201-500](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LisezSyncVocabulary.kt#L201-L500)

### VocabularyMerge: `onPushWordAck` Settlement Rules

`onPushWordAck` is the terminal settlement point for a push. It behaves differently for `INTENT_DELETE` versus `INTENT_UPSERT`:

**Delete path** (`pendingIntent == INTENT_DELETE`):
- If the current lifecycle is `DELETE_THEN_RESURRECT`, the next lifecycle becomes `RESURRECT_PENDING` (the old generation is now retired; the device waits for its resurrection UPSERT to land).
- Otherwise it becomes `SYNCED`.
- `syncedWordId` is always cleared to `null`; `ackedFingerprint` becomes `FINGERPRINT_DELETED`; `ackedBaseJson` is nulled; the full pending/refused snapshot is cleared.

**Upsert path** (everything else):
- `syncedWordId` is copied from `pendingWordId` only when the previous lifecycle was `LOCAL_DELETE_PENDING` or `DELETE_THEN_RESURRECT`; otherwise the existing `syncedWordId` is preserved.
- `ackedFingerprint` comes from `pendingFingerprint`, `ackedBaseJson` from `pendingBaseJson`.
- If the previous lifecycle was a delete-path state, lifecycle stays as-is; otherwise it resets to `SYNCED`.

```mermaid
flowchart TD
    Start(["onPushWordAck(sync, resRev, resGeneration, resSeq)"]) --> Intent{"pendingIntent == INTENT_DELETE?"}
    Intent -->|Yes| DeleteNext{"lifecycle == DELETE_THEN_RESURRECT?"}
    DeleteNext -->|Yes| D1["next = RESURRECT_PENDING"]
    DeleteNext -->|No| D2["next = SYNCED"]
    D1 --> DSet["set rev/generation/seq/syncedWordId=null<br/>ackedFingerprint=DELETED<br/>ackedBaseJson=null<br/>clear pending + refused"]
    D2 --> DSet
    Intent -->|No| PendingDelete{"was LOCAL_DELETE_PENDING or DELETE_THEN_RESURRECT?"}
    PendingDelete -->|Yes| U1["syncedWordId = pendingWordId<br/>lifecycle = sync.lifecycle"]
    PendingDelete -->|No| U2["syncedWordId = preserve existing<br/>lifecycle = SYNCED"]
    U1 --> USet["set rev/generation/seq<br/>ackedFingerprint = pendingFingerprint<br/>ackedBaseJson = pendingBaseJson<br/>clear pending + refused"]
    U2 --> USet
    DSet --> End(["returned VocabularyWordSync"])
    USet --> End
```

**Diagram sources**
- [VocabularyMerge.kt:587-611](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt#L587-L611)

**Section sources**
- [VocabularyMerge.kt:587-611](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt#L587-L611)

## Dependency Analysis

```mermaid
graph LR
    VLS["LiseurSyncVocabulary"] --> VM["VocabularyMerge"]
    VLS --> VSD["VocabularySyncDao"]
    VLS --> VDAO["VocabularyDao"]
    VLS --> WID["WorkIdentityDao"]
    VLS --> RS["RemoteServerDao"]
    VM --> VS["VocabularySchedule.scheduleVocabulary"]
    VM --> RL["Recall.valueOf"]
    VDAO --> VSW["VocabularyWord<br/>.withSearchText<br/>.baselineOrNull"]
    VDAO --> VOA["VocabularyOccurrence"]
    VDAO --> VR["VocabularyReview"]
    VSD --> VW["VocabularyWordSync"]
    VSD --> RV["VocabularyReviewSync"]
    VSD --> SV["VocabularyStagedReview"]
```

**Diagram sources**
- [LiseurSyncVocabulary.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncVocabulary.kt#L1-L200)
- [VocabularyMerge.kt:1-12](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt#L1-L12)
- [VocabularyDao.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyDao.kt#L1-L120)

Coupling notes:

- `VocabularyMerge` depends only on `VocabularySchedule` and the `Recall` enum; it has no SQL, no JSON, no I/O. This makes it trivially testable and pure, which is why every branch is covered by `VocabularyMergeTest`.
- `LiseurSyncVocabulary` is the sole place that mutates `VocabularyWordSync` outside the test harness, and it routes all branch decisions through `VocabularyMerge.decideRemoteWord`, so behavior changes require editing only one method.
- `VocabularyWord.baselineOrNull()` converts the five `baseline*` columns back into a `VocabularyMerge.Baseline`, gated on `baselineRepetitions > 0`. This prevents an empty baseline from polluting the reconciliation.
- `VocabularyDao`'s `searchText` is rebuilt through `withSearchText()` after every metadata change, so the merge result propagates immediately into search indices.

**Section sources**
- [LiseurSyncVocabulary.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncVocabulary.kt#L1-L200)
- [VocabularyDao.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyDao.kt#L1-L120)

## Performance Considerations

- `wireLocationKey` performs a single UTF-8 encoding and a byte-length check; hashing costs only when the key exceeds 128 bytes, which is rare and only during initial key derivation.
- `canonicalOccurrenceKey` and `provisionalOccurrenceKey` each perform a SHA-256 digest plus a URL-safe Base64 encode with padding stripped. These run once per insertion/merge, not per review, so amortized cost is negligible.
- `mergeOccurrences` allocates two hash maps over the union of local and remote keys, then a second pass over the merged map. Complexity is O(n + m) where n and m are the number of distinct occurrences on each side — linear in the size of the page, which is bounded by the fetch limit.
- `reconcileSchedule` sorts the review list by two integer/tuple keys and then walks it once. Complexity is O(r log r) where r is the number of applicable reviews. Since `r` is bounded by the page limit and reviews are typically small per word, this is effectively linear for practical inputs.
- `scheduleVocabulary` calls `intervalFor`, which is a small `when` chain with `coerceIn` — O(1).
- `reconcileWordSchedule` is called only at transaction commit time inside `applyRemoteWord`'s `reconcileIds` accumulator, so schedule recomputation is amortized across all words touched by a single page.
- Database-level: `vocabulary_words` indexes `normalized + language + ownerAccount` uniquely and `dueAt` for scheduling queries; `vocabulary_occurrences` indexes `(wordId, occurrenceKey)` and `bookUrl`; `vocabulary_reviews` indexes `wordId`, `reviewedAt`, `(wordId, syncId)`, and `syncId`. These match the access patterns of the scheduler and the sync code paths.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide

### Empty review queues because `reviewedAt` equals `dueAt` or no reviews exist

If `dueAt` equals the current time exactly, the queue evaluation may treat the card as already satisfied depending on the caller's `<` vs `<=` comparison, producing an apparent "empty queue". Similarly, a brand-new word with no reviews and a baseline of `null` yields `dueAt = addedAt`, which can land exactly on the threshold. Verify that `reconcileSchedule` seeded `dueAt` correctly and that the reviewer's readiness predicate does not exclude the exact-equals case.

**Section sources**
- [VocabularySchedule.kt:9-30](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularySchedule.kt#L9-L30)
- [VocabularyMerge.kt:461-475](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt#L461-L475)

### Duplicate entries created by re-collecting while `LOCAL_DELETE_PENDING`

The intended guard is `onLocalCollect`, which transitions `LOCAL_DELETE_PENDING` → `DELETE_THEN_RESURRECT`. If a UI path inserts a new word directly into `vocabulary_words` without going through `onLocalCollect`, you can get two rows with the same `normalized`. Ensure re-collection always passes through `onLocalCollect` and that the `UPSERT` is emitted; on the resulting `SYNCED` lifecycle the duplicate will be collapsed by `mergeOccurrences` during the next merge.

**Section sources**
- [VocabularyMerge.kt:558-575](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt#L558-L575)
- [VocabularySync.kt:52-75](file://app/src/main/kotlin/com/chmouel/liseur/data/db/VocabularySync.kt#L52-L75)

### Missing definitions when both sides edited differently

When both `local.definition` and `remote.definition` differ from `base.definition`, `mergeDefinition` takes the side whose `definitionEdited` flag is true; if both or neither flags agree it falls through to comparing `definitionUpdatedAt`, and finally to lexicographic comparison of `(definition.orEmpty(), translationLanguage.orEmpty())`. If a client clears `definitionUpdatedTimestamp` on both sides, the tie-break picks the lexicographically larger definition — this is deterministic but may appear surprising. The `definitionEdited` flag is therefore essential: ensure the editor always sets it to `true` on writes.

**Section sources**
- [VocabularyMerge.kt:120-215](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt#L120-L215)
- [VocabularyMergeTest.kt:231-310](file://app/src/test/kotlin/com/chmouel/liseur/domain/VocabularyMergeTest.kt#L231-L310)

### Exported decks that do not match expected columns

`exportWords`, `exportOccurrences`, and `exportReviews` in `VocabularyDao` are filtered by owner-account heuristics that check whether a `LISEUR_SYNC` remote server is configured. The `VocabularyWord` entity carries `ownerAccount`, `definitionUpdatedAt`, `notesUpdatedAt`, and the five `baseline*` columns, while `VocabularyOccurrence` carries `workId`, `occurrenceKey`, `sentenceEdited`, and `sentenceUpdatedAt`. A mismatch between a generated deck schema and these entity shapes will surface as a missing-column error at import time. Confirm the exporter reads these exact types.

**Section sources**
- [VocabularyDao.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyDao.kt#L1-L120)
- [VocabularyDao.kt:150-220](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyDao.kt#L150-L220)

### `syncId` assignment for legacy reviews during import

Legacy reviews produced outside the sync path have `syncId == null`. `enrollUnowned` assigns a freshly generated UUID to each such row so that `reviewsWithoutSyncId(ownerAccount)` can enumerate and fix them in a single sweep, avoiding a per-word scan. During enrollment, reviews from the merged-unowned row are attached to the surviving row only when `existingSyncIds.add(sid)` succeeds — i.e., duplicates by `syncId` are silently dropped rather than duplicated. Any new review inserted without a `syncId` will be picked up by this sweep on the next sync.

**Section sources**
- [LiseurSyncVocabulary.kt:88-150](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncVocabulary.kt#L88-L150)
- [VocabularyDao.kt:180-200](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyDao.kt#L180-L200)

### Tombstone conflicts after a `DELETE_THEN_RESURRECT` cycle

A tombstone arriving while in `DELETE_THEN_RESURRECT` transitions the row to `RESURRECT_PENDING`. From there, a pull of a tombstone whose `generation` is less than or equal to the stored `generation` returns `IGNORE_OWN_TOMBSTONE`, which advances `seq` without deleting the newly re-collected word. If the resurrection UPSERT fails and the server increments its generation, subsequent pulls will carry a newer tombstone and hit `DELETE_LOCAL_AND_RECORD_TOMBSTONE` — confirm the server version is compatible and that the `acknowledged` fingerprint is advancing as expected.

**Section sources**
- [VocabularyMerge.kt:520-611](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt#L520-L611)

### Invalid review ratings corrupting the schedule

Because `reconcileSchedule` uses `runCatching { Recall.valueOf(review.rating) }.getOrNull() ?: continue`, a malformed rating does **not** throw — it skips the review. If the entire queue appears to do nothing, inspect whether all remote reviews carry an unknown rating. The safe behavior is intentional; diagnose by enumerating `rating` values returned by the remote.

**Section sources**
- [VocabularyMerge.kt:441-518](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt#L441-L518)

## Conclusion

The `VocabularyMerge` module is a deliberately small, pure decision surface: every merge rule — for definitions, notes, sentences, baselines, and occurrences — reduces to a well-defined three-way comparison followed by a deterministic tie-break. The four-state `VocabularyWordSync` lifecycle machine captures the only genuinely asynchronous aspect of vocabulary synchronization, and its transitions are fully settled by `onPushWordAck`. Together, these pieces let `LiseurSyncVocabulary` implement pull and push as straightforward dispatch tables whose body is almost entirely persistence plumbing, while the interesting semantics live in one file and one class. The documented branch references, lifecycle diagram, and troubleshooting checklist are the recommended starting point for anyone extending or debugging the system.

[No sources needed since this section summarizes without analyzing specific files]