# Vocabulary Builder & Dictionary

<cite>
**Referenced Files in This Document**
- [VocabularyMerge.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt)
- [DictionaryUrl.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/DictionaryUrl.kt)
- [WiktionaryEditions.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/WiktionaryEditions.kt)
- [VocabularyRepository.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyRepository.kt)
- [VocabularySchedule.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularySchedule.kt)
- [VocabularyWordEditor.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyWordEditor.kt)
- [VocabularyDao.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyDao.kt)
- [VocabularyReviewScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyReviewScreen.kt)
- [VocabularyLookupAction.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyLookupAction.kt)
- [VocabularyFiles.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyFiles.kt)
- [VocabularyText.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyText.kt)
- [VocabularyReminderWorker.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyReminderWorker.kt)
- [VocabularySync.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/VocabularySync.kt)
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

The **Vocabulary Builder & Dictionary** subsystem turns a word that a reader encounters into a durable, reviewable study card — and back again into flashcards that can be sent to Anki. It is composed of three cooperating layers:

- **Capture layer**: extracts a word from the reading selection or manual editor, normalizes it, and persists it as a vocabulary row plus one-or-more "occurrences" tied to where it was seen in a book.
- **Dictionary layer**: resolves a definition for the word using multiple sources (Wiktionary REST API, StarDict files, offline dictionaries, and reference dictionaries), and merges definitions carefully so user edits always win over fetched text.
- **Spaced-repetition layer**: computes when a word is due, records each review rating (Again / Hard / Good / Easy), keeps a baseline schedule for sync, and exposes an export format suitable for Anki import.

This page explains how those layers connect, which data wins on conflict, how the review queue is derived, and how to configure dictionary URLs and edition selection. The adjacent *Translation* and *Text Processing* sections overlap at definition rendering and sentence extraction; refer to them for formatting and parser details.

## Project Structure

The subsystem lives under `app/src/main/kotlin/com/chmouel/liseur/` with domain logic separated from view models:

| Directory | Responsibility |
|---|---|
| `domain/` | Host-independent types and pure functions: merge strategy (`VocabularyMerge.kt`), dictionary URL normalization (`DictionaryUrl.kt`), Wiktionary edition lists (`WiktionaryEditions.kt`) |
| `vocabulary/` | Repository, DAO, scheduling, UI composable screens, worker, file handling, lookup action wiring |
| `data/db/VocabularySync.kt` | Room entities and indexes for vocabulary rows, occurrences, reviews, and the per-peer sync tables |
| `data/liseursync/LiseurSyncVocabulary.kt` | Sync protocol implementation: pending/acked state machine, server round-trips, duplicate prevention |

```mermaid
graph TB
    subgraph "Domain Layer"
        VM["VocabularyMerge"]
        DU["DictionaryUrl"]
        WE["WiktionaryEditions"]
    end
    subgraph "Data Access"
        VDAO["VocabularyDao"]
        SYNC["VocabularyWordSync + VocabReviewSync"]
    end
    subgraph "Repository"
        REPO["VocabularyRepository"]
        SCHEDULE["VocabularySchedule"]
    end
    subgraph "UI Layer"
        REVIEW["VocabularyReviewScreen"]
        EDIT["VocabularyWordEditor"]
        TEXT["VocabularyText"]
        LOOKUP["VocabularyLookupAction"]
    end
    REPO --> VDAO
    REPO --> SYNC
    REPO --> VM
    REPO --> SCHEDULE
    REVIEW --> REPO
    EDIT --> REPO
    LOOKUP --> REPO
    TEXT --> VDAO
    VM --> SYNC
```

**Diagram sources**
- [VocabularyMerge.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt#L1-L200)
- [DictionaryUrl.kt:1-82](file://app/src/main/kotlin/com/chmouel/liseur/domain/DictionaryUrl.kt#L1-L82)
- [WiktionaryEditions.kt:1-84](file://app/src/main/kotlin/com/chmouel/liseur/domain/WiktionaryEditions.kt#L1-L84)
- [VocabularyRepository.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyRepository.kt#L1-L200)

**Section sources**
- [VocabularyRepository.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyRepository.kt#L1-L200)
- [VocabularySchedule.kt:1-37](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularySchedule.kt#L1-L37)

## Core Components

### VocabularyMerge

`VocabularyMerge` is the deterministic reconciliation engine. Every upsert received from another device has a "base" version recorded at the moment it left the sender; comparing local and remote against that base determines who changed what and therefore who wins. Key responsibilities:

- **Key derivation**: `wireLocationKey`, `canonicalOccurrenceKey`, and `provisionalOccurrenceKey` turn a raw book location into short, stable keys. Location keys longer than 128 bytes are SHA-256 hashed (URL-safe Base64, no padding) to keep sync payloads small.
- **Baseline / metadata merging**: `mergeWordMetadata` returns a single `WordMetadata`. Field-level rules live in `mergeDefinition` and `mergeNotes`; the merged object also carries `addedAt`, `baseline`, and updated timestamps.
- **Baseline / schedule merging**: `mergeBaseline` compares `reviewedAt`, then `repetitions`, `streak`, `intervalMinutes`, and finally `dueAt`. If only one side holds a baseline, that side wins — useful because a freshly imported entry may have no local review history yet.
- **Occurrence merging**: `mergeOccurrences` unions occurrence keys from both peers, prefers canonical keys for deduplication, then falls back through `mergeSentence` and the book-title rules described below.

**Section sources**
- [VocabularyMerge.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt#L1-L200)
- [VocabularyMerge.kt:200-399](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt#L200-L399)

### DictionaryUrl and WiktionaryEditions

`DictionaryUrl` is a set of pure functions describing where dictionary requests go. The stored value is the *site root*, not an API path, so one setting drives both the definition fetch and the "open full entry" link. Normalization refuses plain HTTP and rejects inputs without a valid host containing a dot.

| Function | Purpose |
|---|---|
| `normalise(input)` | Sanitize and validate a site root, rejecting cleartext and malformed hosts; returns null on bad input |
| `orDefault(stored)` | Fall back to `DEFAULT_BASE_URL = "https://en.wiktionary.org"` |
| `definitionApi(baseUrl, term)` | `/api/rest_v1/page/definition/...` (English-only endpoint) |
| `pageHtmlApi(baseUrl, term)` | `/api/rest_v1/page/html/...` (all editions) |
| `entryPage(baseUrl, term)` | `/wiki/...` for browser opening |
| `hostOf(baseUrl)` | Bare hostname string used in labels |

`WiktionaryEditions` supplies the dropdown list of supported languages as `WiktionaryEdition(code, nativeName)` objects, each deriving its base URL from the code. `editionOf(baseUrl)` maps a stored URL back to an edition name, enabling the settings picker to show the correct label even if the URL was typed by hand. `isWiktonaryHost` and `codeOf` detect any Wikimedia-hosted wiktionary subdomain, distinguishing them from mirrors or proxies — important because the REST API shape (whether `page/definition` works) depends on being on real Wikimedia infrastructure.

**Section sources**
- [DictionaryUrl.kt:1-82](file://app/src/main/kotlin/com/chmouel/liseur/domain/DictionaryUrl.kt#L1-L82)
- [WiktionaryEditions.kt:1-84](file://app/src/main/kotlin/com/chmouel/liseur/domain/WiktionaryEditions.kt#L1-L84)

### VocabularyRepository and Schedule

`VocabularyRepository` is the coordinator. On `collect(...)` it inserts a new `VocabularyWord` row when the normalized word does not exist, updates timestamps, handles the "delete-then-resurrect" transition via `VocabularyMerge.onLocalCollect(...)`, appends occurrences linked to the book/work context, and reports a usage event once on creation. `enrich(...)` selectively appends newly fetched lines, capping the total definition at 24,000 characters and refusing overwrite when the user explicitly edited the definition or switched translation language.

`export()` builds `VocabularyRecord`s from words, occurrences, and reviews, auto-generating UUID-based `syncId`s for reviews lacking one (so imports stay consistent). `import(...)` guards against stale peer deletes and rewrites incomplete histories into baseline fields (`baselineDueAt`, `baselineReviewedAt`, `baselineStreak`, etc.) so they can be reconciled rather than lost.

`VocabularySchedule` implements the spaced-repetition math. `scheduleVocabulary(streak, rating, now)` returns next streak, interval in minutes, and absolute due timestamp. The default intervals follow the classic progression (30 min → 12 h → 24 h → 2 d → 4 d → 7 d → 15 d → exponential thereafter), and `AGAIN` resets to 5 minutes while `HARD` shortens to half the computed interval.

**Section sources**
- [VocabularyRepository.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyRepository.kt#L1-L200)
- [VocabularySchedule.kt:1-37](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularySchedule.kt#L1-L37)

## Architecture Overview

```mermaid
sequenceDiagram
    participant Reader as "Reader Selection"
    participant Lookup as "VocabularyLookupAction"
    participant Repo as "VocabularyRepository"
    participant Dict as "Dictionary Service"
    participant DB as "Room Database"
    participant Worker as "VocabularyReminderWorker"
    participant Screen as "VocabularyReviewScreen"

    Reader->>Lookup: "capture(word, language, occurrence)"
    Lookup->>Repo: collect(lookup, definition?, translationLanguage?)
    Repo->>DB: insert word / occurrence (withTransaction)
    Repo->>Repo: enrich(existing, definition, now)
    Repo-->>Lookup: id or null

    Screen->>Repo: observe scheduled words
    Repo->>DB: query dueAt <= now
    DB-->>Repo: cursor of due words
    Repo-->>Screen: flow of due items

    Note over Screen,DB: Review triggers scheduleVocabulary
    Screen->>Repo: record review(rating)
    Repo->>DB: insert review row + update baseline
    Repo->>Worker: enqueue reminder task

    Worker->>Screen: notification for next session
```

**Diagram sources**
- [VocabularyLookupAction.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyLookupAction.kt)
- [VocabularyRepository.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyRepository.kt#L1-L200)
- [VocabularySchedule.kt:1-37](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularySchedule.kt#L1-L37)
- [VocabularyReminderWorker.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyReminderWorker.kt)

## Detailed Component Analysis

### Merge Strategy in VocabularyMerge

The merge engine is best understood field by field. Below is the decision rule table derived from `mergeDefinition`, `mergeNotes`, and `mergeBaseline`.

| Field | When base exists, only local changed | When base exists, only remote changed | When neither changed | Both sides changed |
|---|---|---|---|---|
| Definition | Local wins, keep local timestamps | Remote wins, keep remote timestamps | Remote wins, take max of both timestamps | User edit wins; otherwise later timestamp wins; if neither edited and only one had content, prefer the non-blank one; otherwise compare lexicographically by definition then translation language |
| Notes | Local wins | Remote wins | Remote wins, max timestamp | Later timestamp wins; if equal length prefer longer content; otherwise latest timestamp; special case handles blank vs non-blank |
| Baseline | N/A (either side wins if the other is null) | N/A | N/A | Prefer reviewed-at presence first, then reviewed-at time, repetitions, streak, interval, dueAt |

For occurrences, the same pattern applies to sentences: user-edited sentence takes precedence, then timestamp, then a tie-breaker preferring the lexicographically larger string. Book title uses the same local-vs-remote-change pattern as definition.

Two auxiliary helpers make this testable and safe:

- `canonicalOccurrenceKey(workId, locationKey)` produces a deterministic ID shared across devices for the same in-text position.
- `provisionalOccurrenceKey(bookUrl, bookTitle, locationKey)` produces a device-local key when no work binding exists yet. During `mergeOccurrences`, provisional and canonical rows resolving to the same `(workId, wireLocationKey)` pair are collapsed into one, keeping the canonical key (or the first provisional if both are provisional with the same workId).

**Section sources**
- [VocabularyMerge.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt#L1-L200)
- [VocabularyMerge.kt:200-399](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt#L200-L399)

### Dictionary Abstractions

`DictionaryUrl` provides four endpoints from one normalized base URL. The distinction between `definitionApi` (English-only JSON definition) and `pageHtmlApi` (Parsoid HTML available everywhere) matters because many non-English Wiktionary editions return 501 for the JSON endpoint. `entryPage` builds a shareable link, and `hostOf` powers labels such as "connected to fr.wiktionary.org".

`WiktionaryEditions.all` enumerates the 26 editions offered by the settings picker, each with its native-language display name. `editionOf(baseUrl)` is what allows the selector to show the right name for a user-typed mirror (which will fall back to showing the custom URL field) and `isWiktonaryHost` decides whether REST-API behavior assumptions apply.

```mermaid
classDiagram
    class DictionaryUrl {
        <<object>>
        +String DEFAULT_BASE_URL
        +normalise(String) String?
        +orDefault(String?) String
        +definitionApi(String, String) String
        +pageHtmlApi(String, String) String
        +entryPage(String, String) String
        +hostOf(String) String
    }
    class WiktionaryEdition {
        +String code
        +String nativeName
        +baseUrl String
    }
    class WiktionaryEditions {
        <<object>>
        +List~WiktionaryEdition~ all
        +editionOf(String?) WiktionaryEdition?
        +isWiktonaryHost(String) Boolean
        +codeOf(String) String?
    }
    DictionaryUrl <.. WiktionaryEditions : "used by"
```

**Diagram sources**
- [DictionaryUrl.kt:1-82](file://app/src/main/kotlin/com/chmouel/liseur/domain/DictionaryUrl.kt#L1-L82)
- [WiktionaryEditions.kt:1-84](file://app/src/main/kotlin/com/chmouel/liseur/domain/WiktionaryEditions.kt#L1-L84)

### Persistence Model and Sync Tables

Words, occurrences, and reviews are persisted via Room. The vocabulary tables carry reviewer-visible state (`word`, `language`, `definition`, `translationLanguage`, `notes`, `addedAt`, `definitionUpdatedAt`, `notesUpdatedAt`, `lastSeenAt`, `encounters`, `baseline*`, `dueAt`, `ownerAccount`). Occurrences track provenance: `wordId`, `bookUrl`, `locationKey`, `locator`, `sentence`, `searchSentence`, plus the normalized `occurrenceKey` used for merge/dedup. Reviews carry `syncId`, `rating`, `reviewedAt`, `intervalMinutes`, `dueAt`.

The sync extension lives in `VocabularySync.kt`:

| Column | Meaning |
|---|---|
| `pending_deleted` | Marked for deletion locally but not yet acknowledged by the peer |
| `acked_deleted` | Peer confirmed the delete; row may be pruned |
| `refused_reason` | Server rejected the pending delete |
| Additional fields carry `peerId`, `revision`, and timestamps used by the sync protocol |

`LiseurSyncVocabulary.kt` walks these rows each sync cycle, applying the state machine transitions: `pendingDeleted` becomes `ackedDeleted` on acknowledgement, and deleted reviews with a null `refusedReason` are dropped from the outgoing payload. Words and reviews are grouped by owner/account before being sent, so multi-device setups do not cross-talk ownership boundaries.

```mermaid
stateDiagram-v2
    [*] --> Alive
    Alive --> PendingDelete : "onLocalDelete(sync)"
    PendingDelete --> AckedDelete : "server acknowledges"
    PendingDelete --> Alive : "server refuses delete"
    AckedDelete --> Prune : "local cleanup passes"
```

**Diagram sources**
- [VocabularySync.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/VocabularySync.kt)
- [LiseurSyncVocabulary.kt:460-568](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncVocabulary.kt#L460-L568)

### Spaced Repetition Queue Semantics

A word's next review time comes from two places, reconciled on read:

1. A live review chain ending in a `VocabularyReview` row (the most recent rating and interval).
2. A persisted baseline (`baselineDueAt`, `baselineReviewedAt`, `baselineStreak`, `baselineIntervalMinutes`, `baselineRepetitions`) carried over from older versions or from imports that lacked complete review history.

`VocabularyMerge`'s baseline comparison picks whichever side is more advanced according to the order listed above. `scheduleVocabulary` turns a `Recall` rating into the next interval. The review screen consumes this to render "Next review in …" and to gate the "Review now" button.

```mermaid
flowchart TD
    Start(["On review tapped"]) --> Pick["Pick Recall rating"]
    Pick --> Again{"Rating == AGAIN?"}
    Again -->|Yes| Zero["next streak = 0, interval = 5 minutes"]
    Again -->|No| Hard{"Rating == HARD?"}
    Hard -->|Yes| Half["next streak capped 0..14, interval = half(interval)"]
    Hard -->|No| Good{"Rating == GOOD?"}
    Good -->|Yes| GoodStep["next streak capped 0..13, interval = interval(next)"]
    Good -->|No| Easy["next streak capped 0..12, interval = interval(next)+1 step"]
    Zero --> Due["dueAt = now + interval * 60_000 ms"]
    Half --> Due
    GoodStep --> Due
    Easy --> Due
    Due --> Save(["Insert review + update baseline"])
```

**Diagram sources**
- [VocabularySchedule.kt:1-37](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularySchedule.kt#L1-L37)

### Example Workflows

**Capture a word from text**

1. The reader highlights a span. `VocabularyLookupAction` receives the selected text, normalizes it with the configured target language, and calls `VocabularyRepository.collect(...)`.
2. If the normalized word already exists, `enrich(...)` appends newly found definition lines (skipping blanks, duplicates, and entries past 24,000 characters).
3. An occurrence row is inserted (or updated via `recordEncounter`) bound to the current book `url` and `locationKey`, preserving the surrounding sentence for context.
4. If a definition was actually returned from the dictionary service, the row's `dueAt` is set so the review queue surfaces it promptly.

**Look up a definition from a StarDict file**

StarDict files are resolved offline through the repository's dictionary resolution path; the resulting definition string is passed as the `definition` argument of `collect(...)` or `enrich(...)`. Because the merge rules never overwrite an explicit user edit, a locally written meaning is preserved regardless of what the dictionary resolves.

**Schedule a spaced repetition review**

After capture, `VocabularySchedule.scheduleVocabulary(...)` computes the first due time based on the `AGAIN`-default behavior (streak stays zero, 5-minute interval). Each subsequent tap on "Again/Hard/Good/Easy" advances the streak and reschedules the next review. The reminder worker wakes the user on the next day boundary when the day changes.

**Export a deck**

`VocabularyRepository.export()` groups all occurrences and reviews by word, ensuring every review has a stable `syncId`, then serializes `VocabularyRecord`s. The companion format includes word, definition, notes, occurrence sentences, and the full review history, making it consumable by an Anki-import pipeline.

### Configuration Options

| Option | Where configured | Effect |
|---|---|---|
| Dictionary base URL | Settings / dictionary URL field | Site root used by `definitionApi`, `pageHtmlApi`, and `entryPage`; must be HTTPS and contain a dotted host |
| Selected Wiktionary edition | Dropdown populated by `WiktionaryEditions.all` | Pre-fills the dictionary URL; `editionOf` shows the matching native name for the stored URL |
| Custom dictionary URL | Free-form fallback | Accepted after `DictionaryUrl.normalise`; used when `editionOf` returns null (mirror/proxy/trope) |
| Anki target format | Export path consumed by external tooling | `VocabularyRecord` layout produced by `export()` |
| Day zone for scheduling | `VocabularySchedule.vocabularyDayStart` defaults to system default | Determines daily reminders and "review today" windows |

[No sources needed since this section aggregates options without analyzing specific source files]

## Dependency Analysis

```mermaid
graph LR
    DU["DictionaryUrl"] --> WE["WiktionaryEditions"]
    WE --> DU
    VM["VocabularyMerge"] --> DU
    REPO["VocabularyRepository"] --> VM
    REPO --> VDAO["VocabularyDao"]
    REPO --> SYNC["VocabularySyncDao"]
    REPO --> SCH["VocabularySchedule"]
    REV["VocabularyReviewScreen"] --> REPO
    EDIT["VocabularyWordEditor"] --> REPO
    TXT["VocabularyText"] --> VDAO
    REM["VocabularyReminderWorker"] --> REPO
```

**Diagram sources**
- [DictionaryUrl.kt:1-82](file://app/src/main/kotlin/com/chmouel/liseur/domain/DictionaryUrl.kt#L1-L82)
- [WiktionaryEditions.kt:1-84](file://app/src/main/kotlin/com/chmouel/liseur/domain/WiktionaryEditions.kt#L1-L84)
- [VocabularyRepository.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyRepository.kt#L1-L200)

Coupling observations:

- `DictionaryUrl` and `WiktonaryEditions` are intentionally decoupled; editions build their base URLs but rely on `DictionaryUrl.hostOf` to reverse-map a stored URL back to an edition name.
- `VocabularyMerge` depends only on stable hash helpers and the vocabulary model — no I/O.
- `VocabularyRepository` is the only component touching Room directly; all UI screens route through it, so change notifications (`notifyChanged`) flow uniformly.
- Sync state in `VocabularySync.kt` is owned by `LiseurSyncVocabulary.kt`; the repository interacts with it only through state-machine helper invocations during delete/collect paths.

Potential circular risk is limited to the `DictionaryUrl` ↔ `WiktonaryEditions` relationship, but because both are Kotlin `object`s calling each other's top-level functions (not constructor-injected collaborators), there is no runtime initialization loop.

**Section sources**
- [VocabularyRepository.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyRepository.kt#L1-L200)
- [VocabularySync.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/VocabularySync.kt)

## Performance Considerations

- **Definition merging is line-scoped**: `enrich` splits definitions into lines, filters blanks, deduplicates against the known set, and truncates at 24,000 characters. This prevents unbounded growth of large Wiktionary dump pages from bloating the room database.
- **Location key hashing**: long `locationKey` values are SHA-256 truncated in `wireLocationKey` before being stored or transmitted, keeping sync payloads bounded.
- **Deduplication inside merge**: `mergeOccurrences` builds hashes keyed by `(workId, wireLocationKey)` once and collapses duplicates in a single pass.
- **Transactional boundaries**: nearly every mutation wraps Room calls in `withTransaction`, reducing WAL churn during bulk captures or exports.
- **Batched reminders**: `VocabularyReminderWorker` coalesces due words into a single notification batch rather than firing per-word alarms.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide

| Symptom | Likely cause | What to check |
|---|---|---|
| Empty definition results | Cleartext rejected by `DictionaryUrl.normalise`, or non-Wikimedia host lacking `page/definition` | Confirm the stored URL begins with `https://` and contains a dotted host; prefer a listed edition so `isWiktonaryHost` returns true |
| English-style definition on a non-English edition | `definitionApi` is English-only; others return 501 | Switch to `pageHtmlApi` for non-English editions; `WiktonaryEditions.isWiktonaryHost` distinguishes supported hosts |
| User-edited definition disappears after sync | Expected: `mergeDefinition` treats any local `definitionEdited` flag as overriding remote | Remove the edit flag only if you want automatic refresh; see `mergeDefinition` rules |
| Word resurfacing after delete | `PendingDelete` awaiting server ack; or import re-created from a peer with a `syncId` | Inspect `pendingDeleted` / `ackedDeleted` on the sync row; wait for the next sync cycle |
| Slow dictionary load | Network latency, oversized definition page, or parsing HTML instead of JSON | Check whether the edition supports `page/definition`; limit cache size and verify network security config allows HTTPS only |
| Stale review schedule | Baseline and live review disagree | `mergeBaseline` orders by reviewed-at presence, then timestamp; ensure `baselineDueAt` is present for imported entries without complete history |

**Section sources**
- [DictionaryUrl.kt:1-82](file://app/src/main/kotlin/com/chmouel/liseur/domain/DictionaryUrl.kt#L1-L82)
- [WiktonaryEditions.kt:1-84](file://app/src/main/kotlin/com/chmouel/liseur/domain/WiktionaryEditions.kt#L1-L84)
- [VocabularyMerge.kt:200-399](file://app/src/main/kotlin/com/chmouel/liseur/domain/VocabularyMerge.kt#L200-L399)
- [VocabularyRepository.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyRepository.kt#L1-L200)
- [VocabularySync.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/VocabularySync.kt)

## Conclusion

The Vocabulary Builder & Dictionary subsystem separates concerns cleanly: domain logic (merge strategy, URL normalization, edition discovery) owns only in-memory computations and hashing; the repository coordinates persistence, scheduling, and sync state transitions; and the UI layer observes flows produced by the repository. The merge rules guarantee that user intent — editing a definition, keeping a sentence in context, or retaining a baseline schedule — always outranks remote or fetched updates. For readers integrating with the Translation and Text Processing subsystems, the shared touchpoints are the definition-rendering components and the sentence normalization helpers referenced from the lookup and editor screens.

[No sources needed since this section summarizes without analyzing specific files]