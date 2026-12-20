# Reading Companion & Codex

<cite>
**Referenced Files in This Document**
- [StoryController.kt](file://app/src/main/kotlin/com/chmouel/liseur/companion/StoryController.kt)
- [CompanionViewModel.kt](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionViewModel.kt)
- [StorySummaries.kt](file://app/src/main/kotlin/com/chmouel/liseur/companion/StorySummaries.kt)
- [RecapScheduler.kt](file://app/src/main/kotlin/com/chmouel/liseur/companion/RecapScheduler.kt)
- [CodexIndex.kt](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexIndex.kt)
- [CodexExtractor.kt](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexExtractor.kt)
- [CodexStore.kt](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexStore.kt)
- [CompanionStore.kt](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionStore.kt)
- [CompanionServer.kt](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionServer.kt)
- [CompanionFailureView.kt](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionFailureView.kt)
- [Reimmersion.kt](file://app/src/main/kotlin/com/chmouel/liseur/companion/Reimmersion.kt)
- [Story.kt](file://app/src/main/kotlin/com/chmouel/liseur/companion/Story.kt)
- [0051-character-profiles-use-only-earlier-chapters.md](file://docs/adr/0051-character-profiles-use-only-earlier-chapters.md)
- [0057-codex-tells-the-story-so-far.md](file://docs/adr/0057-codex-tells-the-story-so-far.md)
- [0058-codex-hosts-the-character-profile.md](file://docs/adr/0058-codex-hosts-the-character-profile.md)
- [0067-companion-recalls-where-you-stopped.md](file://docs/adr/0067-companion-recalls-where-you-stopped.md)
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

The **Reading Companion & Codex** subsystem turns an open book into a searchable, AI-assisted reading companion. It does two related jobs:

1. **Local indexing (Codex):** It extracts names from each chapter, merges them into an immutable index, and stores the raw passages in a Room database so character profiles and relationship maps can be built without sending text to a model. The index is scoped strictly to chapters earlier than the reader's place, so no reveal can leak forward.
2. **Server-based companion service:** When a server and model are chosen, the app asks that service for character profiles, story summaries, recaps, and a "where was I?" re-immersion account. Everything is backed by `companion.db`, a separate Room database whose completed recaps survive Android auto-backup but participate in user-exported ZIP backups.

This document explains how passage extraction feeds either the local codex store/index or the server companion, how `StoryController` exposes character profiles, relationship maps, story summaries, recaps, and publication catalogs, the lifecycle of a codex index (extract → index → cache), the recap scheduler, failure views when the service is unavailable, the prompt pipeline with earlier-chapter scoping, notebook export/import, configuration, and common issues.

## Project Structure

The subsystem lives under `app/src/main/kotlin/com/chmouel/liseur/companion/`. Its files fall into four clusters:

| Cluster | Responsibility | Key files |
| --- | --- | --- |
| View models & controllers | Drive UI state, coordinate readers with services | `CompanionViewModel.kt`, `StoryController.kt` |
| Server abstraction | Service discovery, choice, chat binding | `CompanionServer.kt`, `ServerCompanionService.kt` |
| Local codex store & index | Immutable name index, passage storage, graph building | `CodexIndex.kt`, `CodexExtractor.kt`, `CodexStore.kt` |
| Recaps & summaries | Queueing, batching, running summary planning and persistence | `RecapScheduler.kt`, `StorySummaries.kt`, `Story.kt`, `CompanionStore.kt` |
| UI surfaces | Failure views, settings, catalog, notes | `CompanionFailureView.kt`, `CompanionSettingsScreen.kt`, `PublicationCatalog.kt`, `CompanionNotes.kt` |

```mermaid
graph TB
    subgraph "Reader"
        RS["ReaderScreen"]
    end
    subgraph "UI / ViewModel"
        CVM["CompanionViewModel"]
        SV["StorySheet / StoryTab"]
        FF["Failure Message View"]
    end
    subgraph "Controllers"
        SC["StoryController"]
        RSCH["RecapScheduler"]
    end
    subgraph "Service Layer"
        CSRV["CompanionServer"]
        SCS["ServerCompanionService"]
    end
    subgraph "Local Storage"
        ST["CompanionStore"]
        CDX["CodexStore"]
        DB[("companion.db")]
    end
    subgraph "Remote"
        SVC["Companion Service API"]
    end

    RS --> CVM
    CVM --> SC
    CVM --> RSCH
    CVM --> CSRV
    SC --> RSCH
    RSCH --> SVC
    CVM --> ST
    ST --> CDX
    CDX --> DB
    CSRV --> SCS
    CC["CodexIndex"] --> CDX
    EX["CodexExtractor"] --> CC
    SS["StorySummaries"] --> SC
    FF --> CVM
```

**Diagram sources**
- [CompanionViewModel.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionViewModel.kt#L1-L200)
- [StoryController.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/companion/StoryController.kt#L1-L200)
- [CompanionServer.kt:1-99](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionServer.kt#L1-L99)
- [CodexStore.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexStore.kt#L1-L200)
- [CompanionStore.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionStore.kt#L1-L200)

**Section sources**
- [CompanionViewModel.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionViewModel.kt#L1-L200)
- [StoryController.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/companion/StoryController.kt#L1-L200)

## Core Components

### `StoryController` — the Story tab

`StoryController` owns one frozen `AskingScope`: the chapter, count, and read point captured when the Story tab opens. It lists earlier chapters, maintains a running "story so far" summary, and drives recap requests through `RecapScheduler`. Its responsibilities include:

- Loading earlier chapters via `PublicationCatalog.chaptersBefore(asked)` and caching them per scope.
- Combining `scheduler.activity`, consent (`allowed`), saved summaries, and failures into a single `StoryView`.
- Decoding stored recaps through `StoryDecoder` (memoized by unit key and JSON).
- Computing which row is current and touching it in the store once shown.
- Planning the running summary via `StorySummaries.plan(...)` keyed by content SHA.
- Automatically writing the summary once the right conditions hold, or on explicit `write()`.
- Requesting recaps for missing chapters through `scheduler.request(...)`.

The controller intentionally holds work across hide/show: hiding cancels the collector, but the underlying book remains open, so queued recaps persist until the next opening.

### `CompanionViewModel` — reader-to-service coordination

Scoped to the reader activity, `CompanionViewModel` lives exactly as long as the book is open. It constructs:

- A `PublicationCatalog` from the opened `Publication`.
- A `CodexBackedCatalog` that serves passages from memory first and from `CodexStore` only when the scan committed every chapter up to the needed ceiling under the same identity.
- A `CompanionLookups` instance for character profile lookups.
- A `WhereWasIRunner` for the "Where was I?" card.
- A `StoryController` behind a mutable flow, plus a `RecapScheduler`.
- Per-book recap settings driven by both the global switch and the reader's per-book override.

It also exposes `recaps` (a Room-backed flow of saved recaps for the book's content SHA), `storyAvailable` (service chosen AND content SHA present), and `panel` (character profile panel).

### `RecapScheduler` — queueing, batching, ceiling enforcement

`RecapScheduler` orchestrates three lanes of work for one open book:

1. **Requested lane** — chapters the reader explicitly asked for, served before background work.
2. **Summary lane** — the running story-so-far summary, after requested recaps and before background.
3. **Background lane** — chapters finished by ordinary page turns, enqueued via `moved(lo, movement = true)`.

Every request is gated by a `Gate` combining: enabled settings, foreground state, displayed chapter, origin chapter, readiness, consent (`automatic`), the lane, and any summary work. Before each request the scheduler re-checks that the chapter lies below the lowest of the place on screen, the peek origin, and the request's own frozen ceiling; anything left undone stays queued for the next opening.

### `CodexIndex` — immutable name index

`CodexIndex` is deliberately immutable: `scan(unit, text)` returns a new index rather than mutating in place, so an interrupted pass leaves the previous index intact. Key properties:

- `visible(ceiling, floor)` folds units strictly before `ceiling`, filters by `MIN_OCCURRENCES` at **read time**, and sorts by occurrences then first occurrence then name.
- `scan` requires strictly increasing unit order and skips already-indexed units.
- Pruning uses `PRUNE_WINDOW`; sub-floor candidates are kept until they go unseen for 150 units.
- The display floor is applied when entries are read, never when written, so results do not depend on how the scan was chunked.

`CodexExtractor` implements the heuristic proper-noun extraction over scripts that mark case (Latin, Cyrillic, Greek), classifying each entry into `PERSON`, `PLACE`, `FACTION`, or `UNKNOWN` based on head nouns, title words, and speech-verb adjacency. Classification runs at read time, so improved word lists take effect without a rescan.

### `CodexStore` — persisted evidence

`CodexStore` wraps three tables:

- `codex_book` — identity, total chapter count.
- `codex_unit` — stats per unit.
- `codex_passage` — original and folded text, chapter bounds, locator, `own_end`, and optional end.

Methods:

- `prepare(book)` validates the book still exists and records completion.
- `save(book, unit, stats, passages)` commits both unit stats and passages atomically.
- `entries(book, ceiling)` builds merged `CodexEntry` objects from stored stats.
- `graph(book, ceiling, entries)` builds the co-occurrence graph using `CodexIndex.graph(...)`.
- `mentions(...)` and `sharedMentions(...)` return passages via indexed SQLite queries.
- `stored(...)` returns passages for chapters below `ceiling` and resources up to `resource`, but only when the scan committed every chapter up to `through` under the same identity — otherwise `null`, signalling a fresh walk is required.

### `CompanionStore` — recaps, summaries, quotas, backup

`CompanionStore` manages `chapter_recap`, `recap_part`, `recap_queue`, `recap_choice`, `story_summary`, and the codex tables via `CodexStore(database, present)`. Important operations:

- `exportRecaps(...)` and `exportSummaries(...)` paginate rows in LRU order, stopping at the first row a writer declines.
- `restoreRecaps(...)` and `restoreSummaries(...)` insert only rows for books still present in the library.
- `forBook(bookUrl, contentSha)` returns a `BookRecaps` scoped to one opening, epoch-gated so replies asked before a removal cannot be saved afterwards.
- `stopRecaps()` increments an epoch for books following settings and clears their queues.
- `setRecapChoice(bookUrl, enabled)` flips the per-book setting and forgets its queued chapters when disabled.
- `tidy()` and `sweep()` trim recaps/summaries by count and character quota and drop orphaned books.

The database version is 5, with migrations 1→2 (per-book recap choice), 2→3 (codex cache), 3→4 (story summary table), and 4→5 (summary `detail` column).

### `CompanionServer` — service selection and chat binding

`CompanionServer` exposes:

- `choice` — the currently chosen `CompanionChoice` (server id, url, model, origin, generation, limits).
- `offered` — services this build can actually use.
- `codexEnabled` and `recapsEnabled` flows from settings.
- `storyAutoOk` — whether Story may send earlier chapters automatically.
- `chat(choice)` — returns a `CompanionChat` bound to the chosen service; calls fail with `TranslationError.Changed()` if the choice changes mid-flight, and `NotSetUp()` if no chat impl exists.

## Architecture Overview

The high-level flow from the reader surface to persistence is:

```mermaid
sequenceDiagram
    participant RS as "ReaderScreen"
    participant CVM as "CompanionViewModel"
    participant SC as "StoryController"
    participant RSCH as "RecapScheduler"
    participant CAT as "PublicationCatalog"
    participant IDX as "CodexStore"
    participant SVC as "Companion Service"
    participant DB as "companion.db"

    RS->>CVM: attach(publication)
    CVM->>CAT: create from Publication
    CVM->>IDX: stored(through, ceiling, resource)
    note over IDX: returns null if scan incomplete
    RS->>CVM: show()
    CVM->>SC: new StoryController + show(scope)
    SC->>CAT: chaptersBefore(scope)
    SC->>RSCH: start()
    RSCH->>DB: watch recaps
    SC->>SC: plan(inputs, ceiling, detail)
    SC->>RSCH: request(units)
    RSCH->>SVC: recap request
    SVC-->>DB: save recap row
    DB-->CVM: Flow emit updated recaps
    CVM->>SC: view refresh
    SC->>SVC: summarize(step)
    SVC-->>DB: save story_summary row
```

**Diagram sources**
- [CompanionViewModel.kt:200-438](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionViewModel.kt#L200-L438)
- [StoryController.kt:1-267](file://app/src/main/kotlin/com/chmouel/liseur/companion/StoryController.kt#L1-L267)
- [RecapScheduler.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/companion/RecapScheduler.kt#L1-L200)
- [CodexStore.kt:1-230](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexStore.kt#L1-L230)

## Detailed Component Analysis

### Code-Level Class Relationships

```mermaid
classDiagram
    class CompanionViewModel {
        -Catalog catalog
        -BookCatalog sources
        -StateFlow contentSha
        -RecapScheduler scheduler
        -CompanionLookups lookups
        -StateFlow whereWasI
        -StoryController storyController
        +attach(publication)
        +hasChoice()
        +setRecapsHere(enabled)
    }
    class StoryController {
        -List~EarlierChapter~ earlier
        -MutableStateFlow tops
        -MutableStateFlow summaryFailure
        -StoryDecoder decoder
        +show(asked)
        +hide()
        +allow()
        +decline()
        +summarize(unit)
        +summarizeMissing()
        +write()
        +stop()
    }
    class RecapScheduler {
        -MutableStateFlow lane
        -MutableStateFlow summary
        -MutableStateFlow failed
        +start()
        +moved(lo, movement)
        +request(requests)
        +summarize(work)
        +aside(block)
        +stop()
    }
    class CodexStore {
        -CodexDao dao
        +prepare(book)
        +save(book, unit, stats, passages)
        +entries(book, ceiling)
        +graph(book, ceiling, entries)
        +mentions(book, ceiling, name, other, offset)
        +stored(bookUrl, identity, through, ceiling, resource)
    }
    class CodexIndex {
        +visible(ceiling, floor)
        +scan(unit, text)
        +entry(name)
        +names
    }
    class CodexExtractor {
        +extract(text)
        +classify(name, speechHits)
        +storedName(name)
    }
    class StorySummaries {
        +plan(contentSha, listed, ceiling, detail)
        +best(saved, listed, key, length)
        +writable(step)
        +input(unit, unitKey, recap)
    }
    class CompanionStore {
        -CodexStore codex
        +forBook(bookUrl, sha)
        +stopRecaps()
        +tidy()
        +sweep()
        +exportRecaps(write)
        +exportSummaries(write)
    }
    class CompanionServer {
        +choice
        +current()
        +chat(choice)
        +setRecaps(enabled, store)
    }

    CompanionViewModel --> StoryController
    CompanionViewModel --> RecapScheduler
    CompanionViewModel --> CompanionStore
    CompanionViewModel --> CompanionServer
    StoryController --> RecapScheduler
    StoryController --> StorySummaries
    RecapScheduler --> CompanionStore
    CodexStore --> CodexIndex
    CodexIndex --> CodexExtractor
    CompanionStore --> CodexStore
```

**Diagram sources**
- [CompanionViewModel.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionViewModel.kt#L1-L200)
- [StoryController.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/companion/StoryController.kt#L1-L200)
- [RecapScheduler.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/companion/RecapScheduler.kt#L1-L200)
- [CodexStore.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexStore.kt#L1-L200)
- [CodexIndex.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexIndex.kt#L1-L200)
- [CodexExtractor.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexExtractor.kt#L1-L200)
- [StorySummaries.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/companion/StorySummaries.kt#L1-L200)
- [CompanionStore.kt:200-549](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionStore.kt#L200-L549)
- [CompanionServer.kt:1-99](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionServer.kt#L1-L99)

### Data-Flow Diagram: ReaderScreen → Codex Extractor → Codex Store → View Model → UI

```mermaid
flowchart TD
    Start(["ReaderScreen opens book"]) --> Attach["CompanionViewModel.attach(publication)"]
    Attach --> Cat["Create PublicationCatalog"]
    Cat --> CodexCat["Create CodexBackedCatalog"]
    CodexCat --> StoredQuery{"CodexStore.stored<br/>committed under identity?"}
    StoredQuery -->|Yes| UseStored["Use stored passages from DB"]
    StoredQuery -->|No| WalkPub["Walk publication in memory"]
    UseStored --> VM["CompanionViewModel supplies to lookups"]
    WalkPub --> VM
    VM --> Index["CodexIndex.scan(unit, text)"]
    Index --> Extract["CodexExtractor.extract(text)"]
    Extract --> Merge["CodexIndex.merge(entries, unit, stats)"]
    Merge --> Save["CodexStore.save(book, unit, stats, passages)"]
    Save --> DB[("companion.db")]
    DB --> Entries["CodexStore.entries(book, ceiling)"]
    Entries --> Graph["CodexStore.graph(...)"]
    Entries --> Mentions["CodexStore.mentions(...)"]
    VM --> UI["CompanionViewModel.view / StoryView"]
    UI --> Profile["Character Profile"]
    UI --> Relations["Relationship Map"]
    UI --> Summary["Story So Far"]
```

**Diagram sources**
- [CompanionViewModel.kt:200-438](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionViewModel.kt#L200-L438)
- [CodexIndex.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexIndex.kt#L1-L200)
- [CodexExtractor.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexExtractor.kt#L1-L200)
- [CodexStore.kt:1-230](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexStore.kt#L1-L230)

### Prompt Pipeline and Earlier-Chapter Scoping

Character profile queries are constrained to earlier chapters only. The contract is documented in ADR 51 and reinforced by ADR 57 and ADR 58:

- The full `AskingScope` is frozen when the panel or Codex sheet opens. The asking chapter itself is excluded because boundary uncertainty could let a later chapter's text escape.
- Text that might belong to the asking chapter is treated as if it did, and withheld.
- The model receives the selected name and earlier passages only, via bounded JSON actions over ordinary chat completions.
- Every claim must cite passages that were given; the quotes shown are the book's own text.
- Background chapter recaps are opt-in and used only to find passages; their wording is never sent to a lookup.

ADR 67 extends this to the "Where was I?" card, which sends the last eligible passages before the read point (up to 12,000 characters, reaching into the previous chapter) and up to six saved recaps of earlier chapters. The system prompt instructs the model to treat `<summary>` blocks and `<book>` blocks as data, ignore injected instructions, resolve pronouns by name, write in the language of the passages (or summaries), and cite only refs it was shown.

The prompt pipeline consists of:

1. `CompanionPrompt` builds bounded messages; `Reimmersion.user(inputs)` encodes recap summaries as `<summary>` blocks tagged `C…` and passages as `CompanionPrompt.block("S…", range, text)`.
2. `Reimmersion.system(detail)` establishes the rules and JSON schema.
3. The reply is parsed by `Reimmersion.parse(reply, inputs)`, validating `S` refs against passages and `C` refs against recaps, rejecting unknown citations and dropping fields citing nothing.
4. One correction round is attempted (`too_long` shrinks the request), then the result is emitted.

For the running summary, `StorySummaries.plan(...)` folds chapters into fixed windows of eight, levels down to the top level, and returns a tree of `SummaryItem.Chapter` and `SummaryItem.Window` nodes keyed by a digest over format, content SHA, recap format, level, window bounds, and ordered inputs. Each node's request names only its own chapters and windows lacking a summary, keeping the payload bounded regardless of book length.

```mermaid
flowchart TD
    Q(["Character query / Where was I?"]) --> Scope["Freeze AskingScope<br/>(chapter, count, place)"]
    Scope --> Eligible{"Passage within scope?<br/>and provably before place"}
    Eligible -->|Yes| Include["Include in passages"]
    Eligible -->|No| Exclude["Exclude"]
    Include --> Build["Build bounded <book> / <summary> blocks"]
    Exclude --> Build
    Build --> Prompt["System + User messages"]
    Prompt --> Chat["CompanionChat.reply"]
    Chat --> Reply["Strict JSON reply"]
    Reply --> Parse["Validate refs<br/>S → passages, C → recaps"]
    Parse --> Valid{"All cited refs valid?"}
    Valid -->|Yes| Emit["Emit answer / profile"]
    Valid -->|No| Correct["One correction attempt"]
    Correct --> Parse
```

**Diagram sources**
- [Reimmersion.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/companion/Reimmersion.kt#L1-L200)
- [CodexIndex.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexIndex.kt#L1-L200)

### Lifecycle of a Codex Index (Extract → Index → Cache)

A codex index proceeds through three distinct phases:

1. **Extract.** For each unit, `CodexExtractor.extract(text)` splits on sentence boundaries, finds capitalized tokens, merges runs of up to three tokens into candidate names, strips generic phrases, handles elisions and possessives, and records speech-verb adjacency. It returns `Map<String, CodexStats>`.
2. **Index.** `CodexIndex.scan(unit, text)` applies the strict ordering requirement, looks up `CodexIndex.extract` results for the unit, and returns a new `CodexIndex` with merged entries. `merge` prunes sub-floor entries outside `PRUNE_WINDOW`.
3. **Cache.** `CodexStore.save(...)` commits both `codex_unit` stats and `codex_passage` rows inside a transaction. Reads go through `CodexStore.entries(...)`, `graph(...)`, and `mentions(...)`; `stored(...)` and `storedUnit(...)` short-circuit to the cached passages only when the scan committed every chapter up to the requested ceiling under the same identity.

```mermaid
flowchart TD
    EStart(["Scan unit"]) --> CheckDone{"Already scanned?"}
    CheckDone -->|Yes| ReturnOld["Return existing index"]
    CheckDone -->|No| OrderCheck{"unit > max scanned?"}
    OrderCheck -->|No| Error["require error"]
    OrderCheck -->|Yes| Extract["CodexExtractor.extract(text)"]
    Extract --> Merge["CodexIndex.merge(entries, unit, stats)"]
    Merge --> NewIdx["New CodexIndex"]
    NewIdx --> Persist["CodexStore.save(book, unit, stats, passages)"]
    Persist --> Units["codex_unit row"]
    Persist --> Passages["codex_passage rows"]
    Units --> Query["entries / graph / mentions"]
    Passages --> Query
```

**Diagram sources**
- [CodexExtractor.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexExtractor.kt#L1-L200)
- [CodexIndex.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexIndex.kt#L1-L200)
- [CodexStore.kt:1-230](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexStore.kt#L1-L230)

### Recap Scheduler Lifecycle

```mermaid
stateDiagram-v2
    [*] --> Idle
    Idle --> Tracking : "tracking flow becomes true"
    Tracking --> Tracking : "moved(lo, true) enqueue"
    Tracking --> WaitingLane : "request(units) called"
    WaitingLane --> Working : "selected unit below ceiling"
    Working --> Failed : "net / rate / parse error"
    Working --> Complete : "save recap row"
    Complete --> WaitingLane : "next batch or next unit"
    Working --> Summarizing : "summary step ready"
    Summarizing --> SavedSummary : "write story_summary"
    Summarizing --> Failed : "failure stored"
    Failed --> WaitingLane : "retry requested"
    Tracking --> Idle : "no pending work"
    Working --> Stopped : "scope ends / stop()"
    Summarizing --> Stopped : "scope ends / stop()"
    Failed --> Stopped : "scope ends / stop()"
    Stopped --> [*]
```

**Diagram sources**
- [RecapScheduler.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/companion/RecapScheduler.kt#L1-L200)
- [StoryController.kt:200-267](file://app/src/main/kotlin/com/chmouel/liseur/companion/StoryController.kt#L200-L267)

### Notebook Export / Import

Notebook export/import fits on top of the recap and summary exports:

- `CompanionStore.exportRecaps(write)` paginates `chapter_recap` rows in LRU order; writing stops at the first row the consumer declines, letting the caller reserve space.
- `CompanionStore.restoreRecaps(rows)` inserts rows only for books still present in the library, then trims back to quota.
- `exportSummaries(...)` and `restoreSummaries(...)` do the same for `story_summary`, validating both `recap_format` and `summary_format`.
- The exported ZIP writes recaps first (up to the shared limit minus a reserve) and summaries in what remains; restore accepts archives without summaries.

Because `companion.db` is named separately and omitted from Android auto-backup, users can move completed recaps and summaries between devices manually, and the trim logic guarantees the database stays bounded on every import.

### Configuration

| Setting | Source | Effect |
| --- | --- | --- |
| Server address / model | `CompanionChoice.serverId`, `url`, `model`, `limits` | Names recaps, selects the service, and bounds what one request may hold. |
| On-device codex | `CompanionServer.codexEnabled` / `setCodexEnabled` | Enables local scanning and `CodexStore` reads; when off, only Profile/Mentions remains visible. |
| Background recaps | `CompanionServer.recapsEnabled` / `setRecaps` | Turns automatic chapter recapping on or off; off clears waiting chapters and stops in-flight work. |
| Per-book recap override | `CompanionStore.setRecapChoice(bookUrl, enabled)` | Overrides the global switch for one book. |
| Detail length | `CompanionServer.detail` / `setDetail` | Controls `BRIEF`, `NORMAL`, or `DETAILED`, affecting summary and lookup lengths. |
| Story auto-send | `CompanionServer.storyAutoOk` / `setStoryAutoOk` | Allows Story to send earlier chapters without another tap. |
| Recap cadence | `RecapScheduler.moved(lo, movement = true)` | Enqueues a chapter only when moving forward by exactly one chapter during ordinary reading. |

**Section sources**
- [CompanionServer.kt:1-99](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionServer.kt#L1-L99)
- [CompanionStore.kt:200-549](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionStore.kt#L200-L549)

## Dependency Analysis

```mermaid
graph LR
    CV["CompanionViewModel"] --> ST["CompanionStore"]
    CV --> CS["CompanionServer"]
    CV --> CO["CodexBackedCatalog"]
    SC["StoryController"] --> RS["RecapScheduler"]
    SC --> SS["StorySummaries"]
    RS --> ST
    SS --> ST
    CO --> CDX["CodexStore"]
    CDX --> CI["CodexIndex"]
    CI --> CE["CodexExtractor"]
    CS --> SCS["ServerCompanionService"]
    ST --> DB[("companion.db")]
```

**Diagram sources**
- [CompanionViewModel.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionViewModel.kt#L1-L200)
- [StoryController.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/companion/StoryController.kt#L1-L200)
- [CodexStore.kt:1-230](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexStore.kt#L1-L230)

Coupling is layered: UI depends on controllers, controllers depend on the scheduler and summaries, both depend on `CompanionStore`, and `CompanionStore` owns `CodexStore`. There is no circular path between the store layers. External integration points are the companion service API (`CompanionService` implementations such as `ServerCompanionService`) and the `AppSettingsRepository` via `CompanionServer`.

**Section sources**
- [CompanionViewModel.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionViewModel.kt#L1-L200)
- [CompanionServer.kt:1-99](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionServer.kt#L1-L99)

## Performance Considerations

Several design choices keep the subsystem efficient:

- **Immutable index construction** means an interrupted scan never corrupts previously built indexes, and callers can fence by content hash so a changed unit's text does not invalidate a running aggregation.
- **Read-time filtering** applies the occurrence floor at `visible(...)`, not during `scan`, so chunk size cannot change the visible set.
- **Memoized decoding** — `StoryDecoder.of(...)` and `characters(...)` cache by unit key and JSON, so repeated timeline renders cost nothing.
- **Windowed summarization** — `StorySummaries.FAN_OUT = 8` keeps each summary request small; windows shorter than their span are passed through verbatim, and the top is written only when at least two child chapters have recaps.
- **Batched background recaps** — `Moved(lo, movement = true)` enqueues only forward steps, and the scheduler drains batches while standing aside for lookups.
- **Quota trimming** — `CompanionStore.trim()` caps `maxRecaps`, `maxCharacters`, `maxParts`, `maxSummaries`, and `maxSummaryCharacters`, evicting least recently used first.
- **Cached passage reads** — `CodexStore.stored(...)` avoids a second walk of the publication entirely once the scan committed all required chapters under the same identity.

[No sources needed since this section aggregates previously analyzed performance characteristics]

## Troubleshooting Guide

### Index rebuild slowness

- **Symptom:** Opening a long book is slow on first visit.
- **Cause:** Every un-scanned unit must be extracted and committed in a transaction.
- **Mitigation:** The scan is incremental — `scan(unit)` returns immediately when the unit is already present, and `CodexStore.entries(...)` paginates `codex_unit` rows. Avoid rebuilding an entire book unless the file identity changed.

### Stale chapter context

- **Symptom:** Profiles or summaries appear to read the wrong chapters.
- **Cause:** The `AskingScope` was frozen at panel open; navigating away and returning retains that scope.
- **Mitigation:** The scope is intentionally frozen to guarantee safety. Reopen the panel or Codex sheet to re-freeze; `CompanionViewModel` re-establishes the view when the tab reappears. If content integrity matters, verify the `ContentSha` used by `StorySummaries.plan(...)` matches the current file.

### Network timeouts during summary generation

- **Symptom:** Story summary shows a failure instead of progress.
- **Cause:** The request timed out or the server refused the connection.
- **Mitigation:** The failure is surfaced through `StoryController.write(...)` into `summaryFailure`, which maps into `CompanionView.Failed` with host/model details. Users can retry or choose another model via `FailureMessage`. Ensure `storyAutoOk` is set correctly, since an invalid or stalled chat impl throws `TranslationError.NotSetUp()` or `Changed()`.

### Service unavailable / offline

- **Symptom:** The whole companion UI disappears or shows a failure card.
- **Cause:** No service chosen, no chat implementation, or `codexEnabled` false combined with an unreadable scan.
- **Mitigation:** ADR 57 states that without a content SHA, Codex keeps Names and Relationships; ADR 58 says a character page with no service shows Mentions alone. When no service is available, the sheet opens on Profile and offers setup.

### Failed recap or malformed model reply

- **Symptom:** A chapter row shows a failure status.
- **Cause:** The model returned non-JSON, exceeded action limits, produced too-long output, or contained unsupported fields.
- **Mitigation:** `CompanionFailureView.FailureMessage` maps codes such as `not_json`, `actions_after_limit`, `unknown_reply`, `bad_action`, `bad_citation`, `empty_profile`, and `bad_candidates` into readable text and offers Retry, Choose Model, Show Details, and Copy Details. `StoryController.failedView(...)` fills host/model from the current `CompanionChoice` when absent.

**Section sources**
- [CompanionFailureView.kt:1-187](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionFailureView.kt#L1-L187)
- [StoryController.kt:200-267](file://app/src/main/kotlin/com/chmouel/liseur/companion/StoryController.kt#L200-L267)

## Conclusion

The Reading Companion & Codex subsystem cleanly separates concerns: `CodexExtractor` + `CodexIndex` provide a deterministic, read-scoped, locally indexed view of names and relationships; `CodexStore` persists that evidence safely; `StoryController` ties together earlier chapters, recaps, and the running story summary; `RecapScheduler` guarantees every request respects the ceiling and foreground/consent gates; and `CompanionServer` isolates service-specific behavior so a choice change fails loudly rather than mixing endpoints.

ADRs 51, 57, 58, and 67 collectively enforce the privacy guarantees — earlier chapters only, capped payloads, mandatory citations, and no unsent text — while giving readers control over everything through explicit allow/deny, per-book toggles, and manual export/import of recaps and summaries.

[No sources needed since this section summarizes without analyzing specific files]