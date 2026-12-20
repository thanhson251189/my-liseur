# Codex Indexing & Local Store

<cite>
**Referenced Files in This Document**
- [CodexExtractor.kt](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexExtractor.kt)
- [CodexIndex.kt](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexIndex.kt)
- [CodexStore.kt](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexStore.kt)
- [CodexViewModel.kt](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexViewModel.kt)
- [PassageCatalogBuilder.kt](file://app/src/main/kotlin/com/chmouel/liseur/companion/PassageCatalogBuilder.kt)
- [0057-codex-tells-the-story-so-far.md](file://docs/adr/0057-codex-tells-the-story-so-far.md)
- [0058-codex-hosts-the-character-profile.md](file://docs/adr/0058-codex-hosts-the-character-profile.md)
- [CodexStoreTest.kt](file://app/src/test/kotlin/com/chmouel/liseur/companion/CodexStoreTest.kt)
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
The codex is Liseur's on-device search and relationship layer for an open Readium publication. It extracts candidate proper nouns from text, merges them into per-name aggregates, persists chapter units and searchable passages into a Room database, and serves reader queries against only the chapters before the current reading position. The three core classes are:

- `CodexExtractor`: scans sentence-like fragments and produces vocabulary statistics per unit.
- `CodexIndex`: builds immutable, read-scoped name aggregates and co-occurrence graphs.
- `CodexStore`: persists book identity, completed units, and passages, then rehydrates entries and mentions under the same content fingerprint.

A reader query is routed to `CodexStore` methods that filter by `book_url`, `ceiling`, and folded passage text. Stale context is resolved by comparing the stored book identity with the live content hash and chapter map, rejecting writes or cached reads that do not match.

**Section sources**
- [CodexExtractor.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexExtractor.kt#L1-L120)
- [CodexIndex.kt:1-110](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexIndex.kt#L1-L110)
- [CodexStore.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexStore.kt#L1-L120)

## Project Structure
The codex layer lives under the companion package alongside the catalog builders, story controller, and profile screens. Its runtime path is:

```mermaid
flowchart LR
    VM["CodexViewModel"]
    SRC["PublicationCodexSource"]
    EXC["CodexExtractor"]
    IDX["CodexIndex"]
    DB["CompanionDatabase<br/>codex_* tables"]
    STK["CodexStore"]
    CAT["PassageCatalogBuilder"]
    QRY["Reader Query"]

    QRY --> VM
    VM --> SRC
    SRC --> CAT
    CAT --> SRC
    SRC -->|Unit Text + Passages| EXC
    EXC -->|Stats Map| IDX
    VM -->|Save Stats + Passages| STK
    STK --> DB
    VM -->|Entries + Mentions| STK
    STK --> VM
    IDX --> VM
```

**Diagram sources**
- [CodexViewModel.kt:250-340](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexViewModel.kt#L250-L340)
- [CodexIndex.kt:60-140](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexIndex.kt#L60-L140)
- [CodexStore.kt:112-230](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexStore.kt#L112-L230)
- [PassageCatalogBuilder.kt:1-90](file://app/src/main/kotlin/com/chmouel/liseur/companion/PassageCatalogBuilder.kt#L1-L90)

**Section sources**
- [CodexViewModel.kt:1-245](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexViewModel.kt#L1-L245)
- [PassageCatalogBuilder.kt:1-97](file://app/src/main/kotlin/com/chmouel/liseur/companion/PassageCatalogBuilder.kt#L1-L97)

## Core Components

### CodexExtractor
`CodexExtractor.extract` walks a unit through split sentences, collects capitalized candidates, merges short capitalized runs into one name up to three tokens, drops stopwords and contractions, strips leading French/Italian elisions, removes trailing possessives, and tracks speech-gesture verb adjacency. It returns a `Map<String, CodexStats>` where each name records occurrences and speech hits. The classifier then derives `CodexKind.PERSON`, `FACTION`, `PLACE`, or `UNKNOWN` at read time using head-noun lists and speech evidence without rescanning.

Key responsibilities:
- Sentence boundary splitting across languages.
- Candidate normalization through NFC, apostrophe handling, contraction, all-caps, and stopword filtering.
- Name-run merging limited to three tokens.
- Speech-verb hit accumulation.
- Read-time classification so vocabulary changes cost no rescan.

Complexity per unit is proportional to the number of word matches and the size of each capitalized run. The regex sets and stopword unions initialize once inside the extractor object.

**Section sources**
- [CodexExtractor.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexExtractor.kt#L1-L120)
- [CodexExtractor.kt:200-388](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexExtractor.kt#L200-L388)

### CodexIndex
`CodexIndex` holds three pieces of state: merged `CodexEntry` values, the set of already scanned unit ids, and per-unit `CodexStats`. It is deliberately immutable during scan: `scan` returns a new instance. Visibility is scoped by `ceiling` and `floor`; it folds prior units strictly below the ceiling, applies the occurrence floor, and sorts by occurrences, first appearance, then name. Sub-floor candidates survive until they have not recurred within the prune window; full pruning is applied when merging unless a caller requests raw accumulation. Graph construction uses the top eligible names, their committed chapter membership, and filters edges by minimum weight and maximum edge count.

Important behaviors:
- `scan(unit, text)` rejects unordered input and skips repeated units.
- `visible(ceiling, floor)` ignores later evidence and never mutates existing data.
- `MIN_OCCURRENCES` and `PRUNE_WINDOW` are read-side constants rather than write-time filters.
- Split continuity preserves compound names cut at passage boundaries via `Continued.folded`.

```mermaid
classDiagram
    class CodexEntry {
        +string name
        +int occurrences
        +int unitCount
        +int firstUnit
        +int lastUnit
        +int speechHits
        +CodexKind kind()
    }

    class CodexNode {
        +string name
        +int occurrences
        +set~int~ units
    }

    class CodexEdge {
        +int a
        +int b
        +int weight
    }

    class CodexGraph {
        +list~CodexNode~ nodes
        +list~CodexEdge~ edges
        +int maxWeight
        +int ceiling
    }

    class CodexIndex {
        -map~string,CodexEntry~ entries
        -set~int~ scanned
        -map~int,Map~
        +entry(name): CodexEntry?
        +names: int
        +visible(ceiling, floor): list~CodexEntry~
        +scan(unit, text): CodexIndex
    }

    class Continued {
        +Passage passage
        +string folded
        +bool mentions(name): bool
    }

    CodexIndex --> CodexEntry : "holds"
    CodexIndex --> ContinuationStats : "per-unit maps"
    CodexGraph --> CodexNode : "contains"
    CodexGraph --> CodexEdge : "connected by"
```

**Diagram sources**
- [CodexIndex.kt:1-110](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexIndex.kt#L1-L110)
- [CodexIndex.kt:145-207](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexIndex.kt#L145-L207)

**Section sources**
- [CodexIndex.kt:1-140](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexIndex.kt#L1-L140)

### CodexStore
`CodexStore` is the persistence boundary. It stores one book metadata row, one stats row per completed unit, and passage rows carrying normalized text, SQLite-friendly folded text, matching limits, locators, and optional end positions. Every completed chapter and its passages are written in a single transaction and guarded by the book identity. Queries use paginated statements and fold results back into `Passage<Locator>` objects.

Responsibilities include:
- `prepare(book)` clears previous data for a different identity and returns outstanding unit numbers.
- `save(book, unit, stats, passages)` validates identity, unit range, and resource assignment, skipping already-completed units.
- `entries(book, ceiling)` paginates unit stats and aggregates under `MinOccurrences`.
- `cachedNames`, `graph`, `mentions`, and `stored*` provide typed read paths.
- `identity(sha, map)` binds storage to the book sha, format version, passage format version, and chapter keys, enabling invalidation after catalog or publication updates.

```mermaid
sequenceDiagram
    participant Reader as "Reader / ViewModel"
    participant VM as "CodexViewModel"
    participant Store as "CodexStore"
    participant DAO as "CompanionDatabase DAO"
    participant Source as "PublicationCodexSource"

    Reader->>VM: Open with Locator
    VM->>Store: prepare(CodexBookRow)
    Store->>DAO: check existing book row
    DAO-->>Store: completed unit ids
    VM->>Source: scan(firstMissingUnit)
    loop For each finished unit
        Source-->>VM: UnitText + Passages
        VM->>VM: CodexExtractor.extract(UnitText)
        VM->>Store: save(book, unit, stats, passages)
        Store->>DAO: putPassages + putUnit (transaction)
        Store-->>VM: saved
    end
    Reader->>VM: Query Name or Pair
    VM->>Store: entries / mentions / graph
    Store->>DAO: Paginated SQL
    DAO-->>Store: Rows
    Store-->>VM: Passages, Entries, Graph
```

**Diagram sources**
- [CodexViewModel.kt:250-330](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexViewModel.kt#L250-L330)
- [CodexStore.kt:112-198](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexStore.kt#L112-L198)

**Section sources**
- [CodexStore.kt:1-112](file://app/src/main/kotlin/com/chmououel/liseur/companion/CodexStore.kt#L1-L112)
- [CodexStore.kt:112-230](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexStore.kt#L112-L230)

### Index Entry Model
An index entry consists of:

- Chapter key: tracked indirectly by `unit`, which corresponds to the unit passed during scan and equals the chapter id for whole-chapter units.
- Passage offsets: stored passage rows record `lo`, `end`, `range`, and a 1-based matching limit `ownEnd` for the next part's continuation.
- Vocabulary token counts: persisted per unit as JSON-encoded `CodexStats` and rehydrated during `entries`.
- Cached character mentions: selected at query time by `instr(folded, pattern)` against bounded positions; the relation set is derived by intersecting chapter membership for two names.

Cached mention resolution prefers the first passage in reading order per shared chapter and excludes passages whose chapter membership is uncertain.

**Section sources**
- [CodexStore.kt:1-90](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexStore.kt#L1-L90)
- [CodexIndex.kt:145-207](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexIndex.kt#L145-L207)

## Architecture Overview
At runtime, the view model coordinates scanning and UI refreshes, the extractor turns unit text into name statistics, the store commits those statistics and passage rows, and read-side operations rebuild visible entries and filtered passage excerpts.

```mermaid
graph TB
    A["CodexViewModel<br/>scanning lifecycle"] --> B["PublicationCodexSource<br/>chapter walk"]
    B --> C["PassageCatalogBuilder<br/>passage construction"]
    C --> D["CodexExtractor<br/>stats extraction"]
    D --> E["CodexStore.save<br/>Room transaction"]
    A --> F["CodexStore.entries<br/>rebuild visible names"]
    A --> G["CodexStore.mentions<br/>query folded passages"]
    F --> H["CodexIndex<br/>aggregate logic"]
    G --> I["SQLite<br/>codex_passage"]
    E --> I
```

**Diagram sources**
- [CodexViewModel.kt:250-330](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexViewModel.kt#L250-L330)
- [PassageCatalogBuilder.kt:20-90](file://app/src/main/kotlin/com/chmouel/liseur/companion/PassageCatalogBuilder.kt#L20-L90)
- [CodexStore.kt:112-198](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexStore.kt#L112-L198)

**Section sources**
- [CodexViewModel.kt:201-360](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexViewModel.kt#L201-L360)
- [CodexStore.kt:1-230](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexStore.kt#L1-L230)

## Detailed Component Analysis

### Initial Extraction After First Open
When the view model opens with a location, it computes a content identity, prepares the store, discovers already-completed units, starts scanning from the first missing unit, and saves each finished unit's extracted stats and passages. After committing below the panel ceiling, it refreshes visible entries and may reload detail passages if still empty.

```mermaid
flowchart TD
    Start([Open Location]) --> Identity["Compute Content Identity"]
    Identity --> Prepare["CodexStore.prepare"]
    Prepare --> Missing{"Any Completed Units?"}
    Missing -->|No| ScanStart["Start at Unit 0"]
    Missing -->|Yes| ScanResume["Start at First Missing Unit"]
    ScanStart --> Extract["Extract Unit Text"]
    ScanResume --> Extract
    Extract --> Save["Store.save Transaction"]
    Save --> Refresh{"Below Ceiling?"}
    Refresh -->|Yes| UpdateUI["Update Visible Names"]
    Refresh -->|No| Continue([Continue Scanning])
    UpdateUI --> More{"Detail Empty?"}
    More -->|Yes| LoadDetail["Load Stored Passages"]
    More -->|No| Continue
```

**Diagram sources**
- [CodexViewModel.kt:245-330](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexViewModel.kt#L245-L330)
- [CodexStore.kt:112-145](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexStore.kt#L112-L145)

**Section sources**
- [CodexViewModel.kt:242-360](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexViewModel.kt#L242-L360)
- [CodexStoreTest.kt:60-110](file://app/src/test/kotlin/com/chmouel/liseur/companion/CodexStoreTest.kt#L60-L110)

### Incremental Rebuild on Reading Progress
Scanned chapters commit independently. Once a chapter is saved, the view model can batch UI refreshes and rebuild the relationship graph if needed. Reads through `entries` or `stored` ignore newer evidence because scope is bounded by `ceiling`.

Key aspects:
- Each pass adds exactly one unit to `scanned` and returns a new index, protecting interrupted work.
- Pruning only applies when `merge(... prune = true)`, used during index mutation.
- Read-time folding in `entries` recomputes visible names for the exact ceiling seen by the panel.
- Detail loading refetches completed chapters through `stored` and orders by reading sequence.

**Section sources**
- [CodexIndex.kt:60-140](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexIndex.kt#L60-L140)
- [CodexStore.kt:150-198](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexStore.kt#L150-L198)
- [CodexViewModel.kt:300-360](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexViewModel.kt#L300-L360)

### Invalidation When New Chapters Are Downloaded
The store refuses writes whose `CodexBookRow` does not equal the row currently held by the database. Changing any part of the computed identity — content sha, format, passage format, or chapter keys — causes `prepare` to forget old data, while later `save` calls reject stale rows. This guarantees that an index cannot silently describe a publication whose contents have changed.

Validation surfaces include:
- `prepare` replacing the stored book row after forgetting stale units and passages.
- `save` throwing an exception when the identity mismatch occurs.
- `stored` returning `null` when the identity or completeness does not satisfy the scope.
- Tests confirming stale writes fail and changed identities produce empty results.

```mermaid
stateDiagram-v2
    [*] --> Idle
    Idle --> Preparing : "Identity differs"
    Preparing --> Cleared : "forgetBooks / forgetUnits / forgetPassages"
    Cleared --> Complete : "write new book row"
    Complete --> Validating : "save with unit and passages"
    Validating --> Complete : "identity matches"
    Validating --> Failed : "identity mismatch"
    Failed --> Cleared : "next prepare call"
```

**Diagram sources**
- [CodexStore.kt:112-145](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexStore.kt#L112-L145)
- [CodexStore.kt:205-220](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexStore.kt#L205-L220)

**Section sources**
- [CodexStore.kt:112-145](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexStore.kt#L112-L145)
- [CodexStoreTest.kt:210-250](file://app/src/test/kotlin/com/chmouel/liseur/companion/CodexStoreTest.kt#L210-L250)

### Cache Policies and Eviction
The in-memory index prunes sub-floor entries once they fall out of the recent window and retain per-unit stats so earlier scopes can reconstruct their own aggregations. Persistent cache policy centers on identity binding rather than eviction timing:

- In-memory pruning threshold: entries must reach `MIN_OCCURRENCES` or appear within `PRUNE_WINDOW` units before being dropped during merging.
- Per-unit statistics are retained so a narrow ceiling can still reconstruct stable entries even after later pruning decisions occur elsewhere.
- Database rows are not age-evicted; they are removed only when a new identity is prepared or a book is swept from the library.
- `cachedNames` returns nothing unless every required unit before the ceiling is complete and the identity matches.

This avoids drift between chunking strategies and guarantees that early-scope results stay deterministic despite later scans adding more evidence.

**Section sources**
- [CodexIndex.kt:60-140](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexIndex.kt#L60-L140)
- [CodexStore.kt:150-166](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexStore.kt#L150-L166)
- [CodexStoreTest.kt:110-175](file://app/src/test/kotlin/com/chmouel/liseur/companion/CodexStoreTest.kt#L110-L175)

### Concrete Example: Routing a Reader Query to Indexed Passages
Consider a reader opening at chapter 10 and searching for a character named `"Mira"` or looking for mentions shared with `"Tobin"`. The routing path is:

1. The view model determines the frozen `ceiling` from the current locator.
2. `CodexStore.entries` pages unit stats, merges them, and applies the minimum occurrence threshold.
3. A `mentions` call issues a SQL statement filtering by `book_url`, `ceiling`, and the folded needle bound by `own_end`.
4. Shared mentions additionally intersect chapter membership of both names, selecting one representative passage per shared chapter in reading order.
5. The returned rows become `Passage<Locator>` instances sorted by reading order, ready for timeline or relationship views.

```mermaid
sequenceDiagram
    participant Panel as "CodexPanel"
    participant VM as "CodexViewModel"
    participant Store as "CodexStore"
    participant Dao as "CodexDao"
    participant DB as "SQLite"

    Panel->>VM: showName("Mira")
    VM->>Store: entries(book, ceiling)
    Store->>Dao: units(bookUrl, ceiling, after)
    Dao-->>Store: Paged unit rows
    Store->>Store: merge -> visible
    Store-->>VM: List<CodexEntry>
    Panel->>VM: search term or pair
    VM->>Store: mentions(book, ceiling, name, other, offset)
    Store->>Dao: mentions or sharedMentions
    Dao-->>DB: instr(folded, needle) with own_end
    DB-->>Dao: Paged PassageRows
    Store-->>VM: List<Passage<Locator>>
```

**Diagram sources**
- [CodexViewModel.kt:300-330](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexViewModel.kt#L300-L330)
- [CodexStore.kt:150-198](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexStore.kt#L150-L198)

**Section sources**
- [CodexStoreTest.kt:140-205](file://app/src/test/kotlin/com/chmouel/liseur/companion/CodexStoreTest.kt#L140-L205)
- [CodexStore.kt:150-198](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexStore.kt#L150-L198)

### Concrete Example: Resolving Stale Context
A user resumes reading after a catalog update changes the chapter boundaries or the publisher replaces chapters. During `prepare`, the store compares the incoming `CodexBookRow` with the existing row. If the identity differs, previous unit and passage rows are deleted and the new book row is inserted. Any subsequent `save` with the old identity throws, preventing silent corruption. Code-paths that return stored passages first verify the identity and that every chapter up to the requested point is complete; otherwise they return `null` so callers can fall back to walking the current publication.

Tests assert:
- Old results disappear after identity change.
- Stale `save` calls are rejected.
- Removed books are cleared from the codex database.

**Section sources**
- [CodexStore.kt:112-145](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexStore.kt#L112-L145)
- [CodexStoreTest.kt:210-250](file://app/src/test/kotlin/com/chmouel/liseur/companion/CodexStoreTest.kt#L210-L250)

## Dependency Analysis
The codex components depend on surrounding modules but keep their own semantics minimal and testable:

```mermaid
graph LR
    VM["CodexViewModel"] --> STORE["CodexStore"]
    VM --> SRC["PublicationCodexSource"]
    SRC --> MAP["ChapterMap"]
    SRC --> CAT["PassageCatalogBuilder"]
    STORE --> DB["CompanionDatabase"]
    STORE --> EXTRACTOR["CodexExtractor"]
    INDEX["CodexIndex"] --> EXTRACTOR
    TESTS["CodexStoreTest"] --> STORE
    TESTS --> INDEX
    ADR["ADRs"] --> VM
```

**Diagram sources**
- [CodexViewModel.kt:1-80](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexViewModel.kt#L1-L80)
- [CodexStore.kt:1-30](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexStore.kt#L1-L30)
- [CodexIndex.kt:1-30](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexIndex.kt#L1-L30)

The primary coupling points are:
- `CodexViewModel` depends on `CodexStore`, `AppSettingsRepository`, `BookDao`, `BookFingerprintStore`, and a publication catalog.
- `CodexStore` depends on `CompanionDatabase`, `Passage`, `Locator`, and the extractor's unit statistics.
- `CodexIndex` depends on `CodexExtractor.classify` and on `PassageText` helpers for normalization and matching.
- `PassageCatalogBuilder` depends on `ChapterMap` and `ResourceOutline` to compute chapter ranges and refs.

There are no direct circular dependencies among these components. Cross-cutting concerns such as background scanning, cancellation, and UI updates flow through coroutines and the view model instead of from store to index or vice versa.

**Section sources**
- [CodexViewModel.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexViewModel.kt#L1-L120)
- [CodexStore.kt:1-30](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexStore.kt#L1-L30)
- [PassageCatalogBuilder.kt:1-40](file://app/src/main/kotlin/com/chmouel/liseur/companion/PassageCatalogBuilder.kt#L1-L40)

## Performance Considerations
The design favors correctness over eager memory growth. Several characteristics matter during indexing and querying:

- Per-unit extraction is synchronous and proportional to word matches. Long texts should be split before `extract`, which `PassageCatalogBuilder` and the source code generally accomplish by producing passages tied to selectors and anchors.
- The view model batches UI refreshes and runs extraction on a default dispatcher while keeping progress updates off the slow IO worker.
- Persistence writes group passages and unit stats in transactions and page unit reads to avoid loading entire books into memory.
- `PRUNE_WINDOW` bounds growth of sub-floor candidates in memory, though persistence keeps every committed passage row indefinitely until identity change or sweep.
- Mention queries paginate by 50, and shared mention queries pick one passage per shared chapter using a grouped SQL strategy that avoids window functions.
- Graph computation caps node count, occurrence threshold, edge weight, and total edges, while unit-set intersection is performed only on eligible, well-positioned passages.

Recommended operational practices:
- Ensure chapters are indexed incrementally rather than requesting massive single-pass rebuilds.
- Keep the active `ceiling` close to the reading position so `entries` and mention queries scan fewer unit pages.
- Avoid rebuilding the relationships graph while the user scrolls aggressively; the view model already queues a single rerun while a build job is active.
- Prefer `storedUnit` or `stored` checks before assuming the database has all needed passages; falling back to live walking prevents large redundant copies during profile rendering.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide

### Slow First Extraction on Large Books
First extraction pays for every unit before the ceiling plus passage serialization and SQLite writes. To reduce latency:
- Allow the scan to resume from the first incomplete unit instead of discarding all progress; `prepare` already returns completed units for this purpose.
- Keep `ceiling` tight while reading so refreshes trigger only on chapters directly relevant to the current view.
- Batch UI refreshes; the view model throttles main-thread refreshes to roughly 250 ms unless the newly completed chapter is immediately before the ceiling.
- Verify that `PassageCatalogBuilder` receives resources in reading order and that element selectors resolve anchors; unresolved elements yield no range and are excluded.

### Missing Passages After Catalog Updates
If passages disappear after a catalog update, the most likely cause is identity change. Compare the current sha, format, passage format version, and chapter keys; `CodexStore.identity` binds all four. On mismatch:
- Old results should vanish because `prepare` forgets previously stored rows.
- New passes start empty until enough chapters are reindexed.
- Callers relying on `stored` receive `null` until every chapter up to `through` is complete under the new identity.

### Out-of-Memory Failures During Index Build
In-memory state grows with candidates and per-unit stats, while the persistent index always retains committed passages. Mitigations include:
- Breaking long text into smaller passage parts before calling `extract` and `save`.
- Ensuring `CodexExtractor.extract` receives reasonable-size strings rather than whole-file text.
- Keeping the visible ceiling near the active chapter so `visible` and `entries` iterate fewer unit pages.
- Not forcing unnecessary relationship rebuilds; graph building is already queued when a build is active.
- Sweeping removed books promptly, since `companion.db` rows remain until `forget` is called.

### Incorrect Matches or Missing Compound Names
Split continuations rely on `Continued.folded` and `ownEnd`. If a name appears across a part boundary, ensure the passage has a multi-part reference and that the search uses the folded form. The tests confirm cross-part matches such as `"Elder Chen"` while excluding matches that would falsely credit a neighboring excerpt.

### Future Evidence Affecting Earlier Scope
Future chapters must never change entries or excerpts at an earlier ceiling. Verify that queries use the ceiling from the frozen panel, that graph construction selects nodes from `visible(scope.lo)`, and that mention queries exclude passages with uncertain chapter membership.

**Section sources**
- [CodexViewModel.kt:245-340](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexViewModel.kt#L245-L340)
- [CodexStore.kt:112-198](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexStore.kt#L112-L198)
- [CodexStoreTest.kt:140-250](file://app/src/test/kotlin/com/chmouel/liseur/companion/CodexStoreTest.kt#L140-L250)

## Conclusion
The codex layer separates extraction, immutable aggregation, and persistent storage while constraining every read to a frozen, verified scope. `CodexExtractor` supplies read-time-normalized vocabulary statistics. `CodexIndex` provides deterministic, scoping-aware entry and graph views with bounded pruning. `CodexStore` binds persistence to content identity and exposes paginated, ceiling-bound retrieval. Together they answer reader queries against indexed chapters, reconstruct characters and relationships safely, and invalidate or recover cleanly when chapter structure or content changes. Careful passage batching, ceiling discipline, and identity fencing remain the best defenses against large-book slowness, catalog-update gaps, and memory pressure.