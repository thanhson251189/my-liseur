# Spaced Repetition Queue & Anki Export

<cite>
**Referenced Files in This Document **
- [VocabularySchedule.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularySchedule.kt)
- [VocabularyRepository.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyRepository.kt)
- [SwipeDeck.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/SwipeDeck.kt)
- [VocabularyMenu.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyMenu.kt)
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
This document explains the spaced repetition system and Anki export area. It covers:

- The SRS schedule used by `VocabularySchedule`: rating enum, streak progression, interval calculation, and day boundary computation.
- The queue selection logic in `VocabularyRepository`: today limits, invalidation-aware refresh, due-card query, and queue shape.
- Review entry points: home-specific review, generic review, undo, enrichment limits, and export/import flows.
- Swipe deck interaction: thresholds, hysteresis, fling detection, accessibility actions, e-ink fallback, and animation callbacks.

The goal is to make these features understandable and usable without requiring deep prior knowledge of the codebase.

## Project Structure
The vocabulary feature lives under `com.chmouel.liseur.vocabulary`. This document focuses on four files that together implement scheduling, queuing, review, export, and swipe interaction:

- `VocabularySchedule.kt` — SRS algorithm constants and helpers.
- `VocabularyRepository.kt` — Data access, scheduling application, queue flow, import/export, and undo.
- `SwipeDeck.kt` — Compose swipe gesture, thresholds, animations, and TalkBack custom actions.
- `VocabularyMenu.kt` — JSON/CSV export and CSV/JSON import UI entry point.

```mermaid
graph TB
    Schedule["VocabularySchedule<br/>Recall, scheduleVocabulary, intervalFor, vocabularyDayStart"]
    Repo["VocabularyRepository<br/>reviewQueue, homeCard, review, undoReview,<br/>enrich, export, import"]
    Deck["SwipeDeck<br/>swipeRating, swipeArmed,<br/>SwipeDeck composable"]
    Menu["VocabularyMenu<br/>export/import actions"]

    Menu --> Repo
    Repo --> Schedule
    Deck --> Schedule
    Deck --> Repo
```

**Diagram sources**
- [VocabularySchedule.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularySchedule.kt)
- [VocabularyRepository.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyRepository.kt)
- [SwipeDeck.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/SwipeDeck.kt)
- [VocabularyMenu.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyMenu.kt)

**Section sources**
- [VocabularySchedule.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularySchedule.kt)
- [VocabularyRepository.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyRepository.kt)
- [SwipeDeck.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/SwipeDeck.kt)
- [VocabularyMenu.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyMenu.kt)

## Core Components
- `VocabularySchedule`: Defines the `Recall` enum and computes new `streak`, `intervalMinutes`, and `dueAt` for a card.
- `VocabularyRepository`: Manages reviews, enriches definitions, exports/import data, builds the review queue based on day boundaries, and exposes both streaming and one-shot review helpers.
- `SwipeDeck`: Implements drag-and-fling ratings with distinct thresholds for the review screen versus home card preview.
- `VocabularyMenu`: Launches file pickers and writes either JSON or CSV vocabulary exports, and reads them back through import.

**Section sources**
- [VocabularySchedule.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularySchedule.kt)
- [VocabularyRepository.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyRepository.kt)
- [SwipeDeck.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/SwipeDeck.kt)
- [VocabularyMenu.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyMenu.kt)

## Architecture Overview
SRS scheduling runs entirely in Kotlin. Reviews update persisted cards and per-review history. A repository-based flow rebuilds the queue when database tables change or after a timeout, ensuring the Home card reflects updated schedules even while idle. Swipe interactions are isolated in a Compose component and translate gestures into `Recalla` values, which are applied by repository methods.

```mermaid
sequenceDiagram
    participant UI as "UI"
    participant Deck as "SwipeDeck"
    participant Repo as "VocabularyRepository"
    participant DB as "Room DAO"
    participant Sch as "VocabularySchedule"

    UI->>Deck: user drags/releases card
    Deck->>Deck: swipeRating()
    Deck-->>UI: Recall value
    UI->>Repo: review(home or card, recall)
    Repo->>DB: wordIfVisible(), reviewsBetween()
    DB-->>Repo: word + daily counts
    Repo->>Sch: scheduleVocabulary(streak, rating, now)
    Sch-->>Repo: next streak, minutes, dueAt
    Repo->>DB: updateWord(), addReview()
    Repo-->>UI: VocabularyReviewUndo
```

**Diagram sources**
- [SwipeDeck.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/SwipeDeck.kt)
- [VocabularyRepository.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyRepository.kt)
- [VocabularySchedule.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularySchedule.kt)

## Detailed Component Analysis

### SRS Algorithm: VocabularySchedule
- `Recall` enum models the user’s confidence: `AGAIN`, `HARD`, `GOOD`, `EASY`.
- `scheduleVocabulary(streak, rating, now)` maps each rating to:
  - A `next` streak using clamping rules:
    - `AGAIN → 0`
    - `HARD → streak.coerceIn(0, 14)`
    - `GOOD → streak.coerceIn(0, 13) + 1`
    - `EASY → streak.coerceIn(0, 12) + 2`
  - An `intervalMinutes` computed via `intervalFor(next)`:
    - `AGAIN` always returns 5 minutes.
    - `HARD` returns at least 10 minutes; if the resulting streak is still 0, it also returns 10 minutes instead of halving `intervalFor(0)`. Otherwise it uses half of `intervalFor(next)`, coerced to at least 10 minutes.
    - `GOOD` and `EASY` use the full `intervalFor(next)`.
  - `dueAt = now + intervalMinutes * 60_000L`.

- `intervalFor(streak)` grows from minutes to days and then doubles each step beyond streak 7:
  - Streak 1 = 30 minutes,
  - Streak 2 = 12 hours,
  - Streak 3 = 1 day,
  - Streak 4 = 2 days,
  - Streak 5 = 4 days,
  - Streak 6 = 7 days,
  - Streak 7 = 15 days,
  - Higher streaks double each additional step up to six doubling steps.

- `vocabularyDayStart(now, zone)` converts an epoch millisecond timestamp into the start-of-day instant for the given zone (system default otherwise).

```mermaid
flowchart TD
    Start([Enter scheduleVocabulary]) --> ChooseStreak["Choose next streak from rating<br/>AGAIN=0<br/>HARD=[0..14]<br/>GOOD=[0..13]+1<br/>EASY=[0..12]+2"]
    ChooseStreak --> ChooseInterval{"rating?"}
    ChooseInterval -->|AGAIN| IntervalAgain["interval = 5 minutes"]
    ChooseInterval -->|HARD| IntervalHard{"next == 0?"}
    IntervalHard -->|Yes| HardZero["interval = 10 minutes"]
    IntervalHard -->|No| HalfMin["interval = max(10, intervalFor(next)/2)"]
    ChooseInterval -->|GOOD or EASY| IntervalGrowth["interval = intervalFor(next)"]
    IntervalAgain --> ComputeDue["dueAt = now + interval * 60_000"]
    HardZero --> ComputeDue
    HalfMin --> ComputeDue
    IntervalGrowth --> ComputeDue
    ComputeDue --> End([Return VocabularySchedule])
```

**Diagram sources**
- [VocabularySchedule.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularySchedule.kt)

**Section sources**
- [VocabularySchedule.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularySchedule.kt)

### Review Queue: VocabularyRepository.reviewQueue and homeCard
- `reviewQueue(book, newLimit, reviewLimit)` returns a Kotlin `Flow` that:
  - Observes Room invalidation for `vocabulary_reviews`, `vocabulary_words`, `vocabulary_occurrences`, and `remote_server`.
  - Combines this with a ticker that emits the current time every 15 seconds.
  - On each combined trigger, reads today’s stats via `dao.reviewsBetween(vocabularyDayStart(now), now)`.
  - Computes remaining slots:
    - `remainingNew = max(0, newLimit - today.newWords)`, unless `newLimit == 0`, in which case `-1` means no new-cap enforcement.
    - `remainingAll = max(0, reviewLimit - today.total)`, unless `reviewLimit == 0`, meaning no overall review cap.
  - Calls `dao.dueCard(now, book, remainingNew, remainingAll)` and maps results to `VocabularyQueue(card.word?, card.dueCount ?: 0, today.total)`.

- `homeCard(newLimit, reviewLimit)` wraps `reviewQueue(null, newLimit, reviewLimit)` and derives `HomeVocabulary` from the first queue entry whose `dueCount > 0`. It also attaches the latest occurrence context and applies `distinctUntilChanged()` to avoid redundant recompositions.

Practical usage paths:
- Use `repo.homeCard(newLimit, reviewLimit)` to render a single preview card and attach its `repetitions` and `id` to the tap handler.
- For batched reviews, collect the same flow repeatedly or call `repo.reviewQueue(...)` directly when you need all due words rather than only the top card.

```mermaid
flowchart TD
    Inval["Invalidation Flow"] --> Combine["Combine with 15 s Time Ticker"]
    Now["now = System.currentTimeMillis()"] --> Stats["reviewsBetween(dayStart, now)"]
    Stats --> Limits["remainingNew / remainingAll"]
    Limits --> Due["dao.dueCard(now, book, remainingNew, remainingAll)"]
    Due --> Map["map to VocabularyQueue"]
    Map --> Out["Flow emits VocabularyQueue"]
```

**Diagram sources**
- [VocabularyRepository.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyRepository.kt)

**Section sources**
- [VocabularyRepository.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyRepository.kt)

### Review Entry Points: review, home-specific review, and undo
- `review(card, rating, newLimit, reviewLimit, now)`:
  - Guards that the persisted card still matches `card.repetitions` and that `word.dueAt <= now`; returns `null` otherwise.
  - Reads today’s review counts and blocks the review if:
    - `reviewLimit > 0` and `today.total >= reviewLimit`, or
    - It is the first review (`first`) and `newLimit > 0` with `today.newWords >= newLimit`.
  - Calls `scheduleVocabulary` to compute the next schedule and updates the word’s `dueAt`, `reviewedAt`, `streak`, `intervalMinutes`, and increments `repetitions`.
  - Persists a review record including a generated `syncId` and a `firstReview` flag.
  - Returns `VocabularyReviewUndo(id, previousWordState)`.

- `review(home, rating, newLimit, reviewLimit)`:
  - Fetches the current card state and requires `it.repetitions == home.repetitions`. If changed, return `null`.
  - Delegates to the generic review method.

- `undoReview(undo)`:
  - Requires the undone review is still the latest review for the word and that the persisted card has exactly `previous.repetitions + 1`.
  - Reverts word fields from the stored snapshot, removes the review, and marks related sync rows for deletion.
  - Returns a boolean indicating whether the undo was accepted.

```mermaid
sequenceDiagram
    participant Caller as "Caller"
    participant Repo as "VocabularyRepository"
    participant Dao as "DAO"
    participant Sch as "VocabularySchedule"

    Caller->>Repo: review(home, recall)
    Repo->>Dao: wordIfVisible(id)
    alt repetitions mismatch
        Repo-->>Caller: null
    else card valid
        Repo->>Dao: reviewsBetween(dayStart, now)
        alt daily limit reached
            Repo-->>Caller: null
        else within limits
            Repo->>Sch: scheduleVocabulary(streak, recall, now)
            Sch-->>Repo: next schedule
            Repo->>Dao: updateWord()
            Repo->>Dao: addReview()
            Repo-->>Caller: VocabularyReviewUndo
        end
    end
```

**Diagram sources**
- [VocabularyRepository.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyRepository.kt)
- [VocabularySchedule.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularySchedule.kt)

**Section sources**
- [VocabularyRepository.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyRepository.kt)
- [VocabularySchedule.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularySchedule.kt)

### Enrichment: Definition Limit and Size Ceiling
- Public `enrich(id, definition, translationLanguage, now)` skips blank input and persists changes only when visibility allows.
- Private `enrich(word, ...)` performs:
  - No-op if already edited-by-user or blank.
  - Respects existing translation language conflicts.
  - Merges non-blank lines into an immutable set and adds at most `(50 - known.size)` non-duplicate additions.
  - Concatenates base and additions, then truncates the final string to 24 KB (24000 bytes).
  - Updates `translationLanguage`, `definitionUpdatedAt`, search text, and persists only when changed.

Constraints summary:
- Maximum 50 definition lines after merging.
- Final merged definition is truncated to a 24 KB ceiling before persistence.

```mermaid
flowchart TD
    Start([Enrich word]) --> BlankCheck{"definition blank?"}
    BlankCheck -->|Yes| Exit[No change]
    BlankCheck -->|No| EditedCheck{"user-edited?"}
    EditedCheck -->|Yes| Exit
    EditedCheck -->|No| Merge["Merge known vs new<br/>Take up to 50 lines"]
    Merge --> Truncate["Truncate to 24 KB"]
    Truncate --> Update["Update metadata and search text"]
    Update --> Persist{"changed?"}
    Persist -->|Yes| Save["dao.updateWord"]
    Persist -->|No| Exit
    Save --> Exit
```

**Diagram sources**
- [VocabularyRepository.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyRepository.kt)

**Section sources**
- [VocabularyRepository.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyRepository.kt)

### Swipe Interaction: Thresholds, Hysteresis, and Fling Detection
- Threshold configuration:
  - `ReviewSwipe(commit = 0.35f, fling = 0.25f)` — the dedicated review screen needs quick flick support.
  - `HomeSwipe(commit = 0.40f, fling = null)` — the Home card requires a deliberate drag; flings alone never rate there.

- `swipeRating(offset, armed, velocity, width, minFlingVelocity, thresholds)`:
  - Returns `null` if width is invalid or no offset.
  - Computes fractional travelled distance and decides a fling only when fling mode is enabled and meets both distance and speed criteria.
  - If not armed and below commit threshold, returns `null`.
  - Left is `Recall.AGAIN`; right is `Recall.GOOD`.

- `swipeArmed(wasArmed, offset, width, thresholds)`:
  - Uses hysteresis so entering/exiting the commitment line does not cause flicker:
    - If previously armed, threshold becomes `commit − SWIPE_HYSTERESIS`.
    - Otherwise, threshold is exactly `commit`.

- `SwipeDeck` composable behavior:
  - Detects side-way gestures past touch slop and takes ownership when horizontal movement dominates.
  - Shows a tilt according to travel fraction and displays a hint pill with the pending action label and next interval.
  - On release, animates out toward the edge when rated, otherwise springs back.
  - Uses `NonCancellable` for the actual rating so the action survives if the card leaves the window during flight.
  - Accessibility: provides two custom actions (`AGAIN`, `GOOD`) when not flying, enabling TalkBack users to review without gestures.
  - E-ink fallback: when `LocalEInk.current` or animations were removed, `still` disables swiping; buttons must perform the rating.

```mermaid
stateDiagram-v2
    [*] --> Dragging
    Dragging --> Armed : "travelled >= commit"
    Armed --> Armed : "below commit - hysteresis drops back"
    Armed --> Rated : "release above commit or fast fling"
    Armed --> Idle : "lift below commit and not flung"
    Rated --> Flying : "animate off-screen"
    Flying --> Committed : "onSwipe accepted"
    Flying --> Idle : "onSwipe refused -> spring back"
    Idle --> Dragging : "down"
    Committed --> [*]
    Idle --> [*]
```

**Diagram sources**
- [SwipeDeck.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/SwipeDeck.kt)

**Section sources**
- [SwipeDeck.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/SwipeDeck.kt)

### Export and Import: VocabularyRepository.export and VocabularyMenu
- `repository.export()`:
  - Within a transaction, reads occurrences grouped by word, reviews grouped by word, and all words.
  - Any review missing a `syncId` gets a newly generated UUID and is immediately persisted so re-import is stable.
  - Produces `List<VocabularyRecord>` combining word, occurrences, and reviews.

- `VocabularyMenu` actions:
  - JSON export writes UTF-8 output by calling `writeVocabularyJson(records, writer)`.
  - CSV export calls `writeVocabularyCsv(records, writer)`.
  - Import reads a buffered UTF-8 input, parses with `readVocabulary(reader)`, then delegates to `repository.import(records)` and reports the imported count.
  - File pickers use `CreateDocument` for export and `OpenDocument` for import, guarding against concurrent operations with `busy`.

```mermaid
sequenceDiagram
    participant User as "User"
    participant Menu as "VocabularyMenu"
    participant FS as "ContentResolver"
    participant Repo as "VocabularyRepository"
    participant IO as "Writer/Reader"

    User->>Menu: Tap Export JSON or CSV
    Menu->>FS: CreateDocument(...)
    FS-->>Menu: Uri
    Menu->>Repo: export()
    Repo-->>Menu: records
    Menu->>IO: openOutputStream(uri, UTF-8)
    alt JSON
        Menu->>IO: writeVocabularyJson(records, ...)
    else CSV
        Menu->>IO: writeVocabularyCsv(records, ...)
    end
    Menu-->>User: Show exported message

    User->>Menu: Tap Import
    Menu->>FS: OpenDocument(...)
    FS-->>Menu: Uri
    Menu->>IO: openInputStream(uri, UTF-8)
    Menu->>Menu: readVocabulary(reader)
    Menu->>Repo: import(records)
    Repo-->>Menu: importedCount
    Menu-->>User: Show imported count
```

**Diagram sources**
- [VocabularyMenu.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyMenu.kt)
- [VocabularyRepository.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyRepository.kt)

**Section sources**
- [VocabularyMenu.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyMenu.kt)
- [VocabularyRepository.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyRepository.kt)

### Concrete Usage Examples

#### Add a Single Review
- Gather the displayed `HomeVocabulary.id` and its `repetitions`.
- Call `repo.review(home, Recall.valueOf(ratingName), newLimit, reviewLimit)` inside a coroutine.
- Handle `null` as “cannot review now” and otherwise act on `VocabularyReviewUndo` for undo support.

#### Run a Batch Review Through the Queue
- Collect `repo.reviewQueue(null, newLimit, reviewLimit)` and process each emitted `VocabularyQueue` until the desired number of reviews are completed.
- Alternatively, call `repo.homeCard(newLimit, reviewLimit)` when the UI only needs the next card plus its `dueCount`, `repetitions`, and latest sentence/book context.

#### Export JSON or CSV
- From `VocabularyMenu`, selecting export shows a save dialog and writes JSON or CSV based on the selected menu item. Internally this calls `repository.export()` and the corresponding serializer.
- To automate outside the menu, call `repository.export()` directly and serialize the result yourself.

#### Import Back Into Liseur
- Use `VocabularyMenu` import or call `readVocabulary(inputStream)` followed by `repository.import(records)`. The import merges definitions, occurrences, and reviews, generates missing `syncId`s, and reconciles baseline schedules when needed.

**Section sources**
- [VocabularyRepository.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyRepository.kt)
- [VocabularyMenu.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyMenu.kt)

## Dependency Analysis
- `SwipeDeck` depends on `VocabularySchedule` for computing preview intervals and on `VocabularyRepository` for applying ratings.
- `VocabularyRepository` depends on `VocabularySchedule` for every review and on Room DAOs for queues, occurrences, and reviews. It also depends on synchronization primitives for merge/reconcile behaviors during import.
- `VocabularyMenu` coordinates with the content resolver for IO and delegates all persistence work to `VocabularyRepository`.

```mermaid
graph LR
    Menu["VocabularyMenu"] --> Repo["VocabularyRepository"]
    Deck["SwipeDeck"] --> Repo
    Deck --> Schedule["VocabularySchedule"]
    Repo --> Schedule
```

**Diagram sources**
- [VocabularyMenu.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyMenu.kt)
- [SwipeDeck.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/SwipeDeck.kt)
- [VocabularyRepository.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyRepository.kt)
- [VocabularySchedule.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularySchedule.kt)

## Performance Considerations
- The queue combines Room invalidation with a 15-second timer. This avoids tight polling while guaranteeing periodic refresh of today’s statistics after long periods without schema mutations.
- `reviewQueue` passes `remainingNew`/`remainingAll` down to `dao.dueCard`, reducing unnecessary card retrieval beyond requested caps.
- `homeCard` applies `distinctUntilChanged()` to prevent repeated recomposition when the underlying data has not materially changed.
- `enrich` limits definitions to 50 lines and truncates the final definition to 24 KB to bound memory growth on large glossaries.
- Review validation guards short-circuit database writes early when `repetitions` or `dueAt` indicate a stale or expired card, avoiding pointless transactions.
- Swipes compute lightweight fractions and distances; only committed releases animate and invoke the network-free repository call wrapped in `NonCancellable`.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide

- Empty review queue after starting the app:
  - Cause: the new-word limit was hit or no new cards are eligible. Check whether `newLimit == 0` or `today.newWords >= newLimit`. With `newLimit == 0`, the internal `remainingNew` becomes `-1` to mean “do not enforce”.
  - Cause: the overall review limit reached. If `reviewLimit > 0` and `today.total >= reviewLimit`, `remainingAll` can be zero and `dueCard` may not return a card.
  - Cause: nothing is due yet because all cards have future `dueAt`. Verify the schedule and last review timestamps.

- Card reviewed out of order because `repetitions` guard failed:
  - Both the generic and home-specific review methods require `word.repetitions == card.repetitions`. If the UI read an older `repetitions` value, the call returns `null`. Refresh the card and retry.

- `HOME` card becomes stale between reads and taps:
  - Because `homeCard` includes `repetitions` and is compared on every review, passing an outdated `HomeVocabulary.repetitions` causes a silent fail. Always read the card immediately before presenting and ensure the tap handler captures the latest state, not a stale lambda closure value.

- Exported decks missing definitions or duplicates after re-import:
  - Definitions are merged with deduplication up to 50 lines and a 24 KB ceiling. Lines exceeding those bounds will not appear.
  - Import normalizes occurrences and merges duplicate review histories using legacy content keys, which can consolidate old records. Ensure the exported format contains required columns and that the import path supports the versioned schema.

- Decks that fail to import back into Anki:
  - If importing into another tool such as Anki, ensure column names and row layout match what the target application expects. The provided `writeVocabularyCsv` and `writeVocabularyJson` produce formats consumed by `readVocabulary`, but third-party importers may reject extra, missing, or misnamed columns. Validate the CSV header and expected column positions before importing elsewhere.

- Undo rejected:
  - `undoReview` requires the undo review to remain the latest review for the word and the card to have exactly `previous.repetitions + 1`. Subsequent reviews invalidate the undo snapshot.

**Section sources**
- [VocabularyRepository.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyRepository.kt)
- [SwipeDeck.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/SwipeDeck.kt)
- [VocabularyMenu.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyMenu.kt)

## Conclusion
The SRS queue pairs a strict, bounded scheduling algorithm with an invalidation-aware refresh flow and a flexible swipe interaction model. Correct review behavior depends on keeping UI snapshots fresh, respecting daily limits, and understanding the mapping from `Recall` to streak and interval. Export and import provide stable round-trips for vocabulary data, while enrichment enforces sensible size and duplication controls. Following the troubleshooting tips ensures reliable review sessions even under concurrency, device constraints, or cross-application imports.

[No sources needed since this section summarizes without analyzing specific files]