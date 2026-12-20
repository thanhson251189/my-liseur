# Series & Metadata

<cite>
**Referenced Files in This Document **
- [Series.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/Series.kt)
- [SeriesMetadata.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/SeriesMetadata.kt)
- [SeriesExtras.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/SeriesExtras.kt)
- [SeriesOrder.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/SeriesOrder.kt)
- [SeriesCompletion.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/SeriesCompletion.kt)
- [SeriesPicker.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/SeriesPicker.kt)
- [SeriesShelf.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/SeriesShelf.kt)
- [MetadataSanitizer.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/MetadataSanitizer.kt)
- [SeriesExtra.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SeriesExtra.kt)
- [SeriesOrder.kt (data)](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SeriesOrder.kt)
- [BookMetadataOverride.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookMetadataOverride.kt)
- [StarterCatalogProgress.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/StarterCatalogProgress.kt)
- [LisezurDatabase.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt)
- [LibraryViewModel.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/LibraryViewModel.kt)
- [SeriesScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/SeriesScreen.kt)
- [SeriesOverview.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/SeriesOverview.kt)
- [RemoteAccountRepository.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteAccountRepository.kt)
- [MetadataSanitizerTest.kt](file://app/src/test/kotlin/com/chmouel/liseur/domain/MetadataSanitizerTest.kt)
- [SeriesOrderTest.kt](file://app/src/test/kotlin/com/chmouel/liseur/domain/SeriesOrderTest.kt)
- [SeriesCompletionTest.kt](file://app/src/test/kotlin/com/chmouel/liseur/domain/SeriesCompletionTest.kt)
- [0033-a-shelf-of-free-books-to-start-with.md](file://docs/adr/0033-a-shelf-of-free-books-to-start-with.md)
</cite>

## Table of Contents
1. Introduction
2. Project Structure
3. Core Components
4. Architecture Overview
5. Detailed Component Analysis
6. Dependency Analysis
7. Performance Considerations
8. Troubleshooting Guide
9. Conclusion
10. Appendices

## Introduction

This document explains how Liseur stores and presents book series information, and how a reader's own edits take precedence over metadata supplied by an external provider (calibre-web, Komga, or a plain folder of files). It covers three cooperating layers:

- **Domain models** (`domain/`) — pure data types describing a series name, index, extras, completion state, picker options, and the shelf that groups volumes together.
- **Persisted counterparts** (`data/db/`) — Room entities and DAOs for the extra server-decorated metadata, the per-book manual series ordering, and the per-field title/author overrides.
- **Sanitization and selection helpers** — the `MetadataSanitizer`, which normalizes titles and authors so that heterogeneous sources behave consistently across search, sorting, grouping, and display.

The design is driven by one rule repeated in every layer: **a locally edited value outranks remote or file-provided values**, and the precedence relationship is explicit rather than implicit. That makes series reordering, cover/title overriding, and completion classification robust against a catalog refresh that might otherwise silently undo work.

## Project Structure

Series-related code is split deliberately between two packages with different responsibilities:

| Layer | Package | Responsibility |
| --- | --- | --- |
| Domain | `com.chmouel.liseur.domain` | Value types, groupings, sanitizers, ordering math, and completion classification. No database access. |
| Persistence | `com.chmouel.liseur.data.db` | Room entities, generated DAO implementations, and raw queries that persist local edits and remote cache rows. |
| Presentation | `com.chmouel.liseur.ui.library` | Compose screens that consume domain models and invoke DAOs. |
| Remote account | `com.chmouel.liseur.data.remote` | Consumes starter-catalog progress and clears it when the account disappears. |

```mermaid
graph TB
    subgraph "Domain"
        SeriesModel["Series.kt<br/>seriesKey, seriesIndexLabel"]
        SeriesMeta["SeriesMetadata.kt<br/>SeriesMetadata, SeriesOverride,<br/>effectiveSeries, mergeSeries"]
        SeriesExtras["SeriesExtras.kt"]
        SeriesOrder["SeriesOrder.kt<br/>movedItem, renumbered"]
        SeriesComplete["SeriesCompletion.kt<br/>SeriesCompletion, seriesCompletion"]
        SeriesPick["SeriesPicker.kt<br/>SeriesPickOption, RankedSeries,<br/>rankSeriesOptions, suggestedSeries"]
        SeriesShelf["SeriesShelf.kt<br/>SeriesVolume, SeriesShelf,<br/>groupedIntoSeries, gapsBetween"]
        Sanitizer["MetadataSanitizer.kt"]
    end

    subgraph "Persistence"
        DBExtra["SeriesExtra.kt"]
        DBOrder["SeriesOrder.kt<br/>SeriesOrderDao"]
        DBOverride["BookMetadataOverride.kt"]
        DBStarter["StarterCatalogProgress.kt"]
    end

    subgraph "Presentation"
        LibraryVM["LibraryViewModel.kt"]
        SeriesScr["SeriesScreen.kt"]
        SeriesOv["SeriesOverview.kt"]
    end

    subgraph "Remote"
        RemoteRepo["RemoteAccountRepository.kt"]
    end

    Sanitizer --> SeriesShelf
    SeriesModel --> SeriesShelf
    SeriesModel --> SeriesPick
    SeriesMeta --> LibraryVM
    SeriesExtras --> SeriesComplete
    SeriesExtras --> SeriesScr
    SeriesOrder --> DBOrder
    SeriesShelf --> SeriesPick
    SeriesShelf --> SeriesOv
    SeriesShelf --> LibraryVM
    DBExtra --> SeriesScr
    DBOrder --> LibraryVM
    DBOverride --> LibraryVM
    SeriesComplete --> SeriesScr
    LibraryVM --> SeriesScr
    LibraryVM --> SeriesOv
    RemoteRepo --> DBStarter
```

**Diagram sources **
- [Series.kt:1-38](file://app/src/main/kotlin/com/chmouel/liseur/domain/Series.kt#L1-L38)
- [SeriesMetadata.kt:1-113](file://app/src/main/kotlin/com/chmouel/liseur/domain/SeriesMetadata.kt#L1-L113)
- [SeriesExtras.kt:1-18](file://app/src/main/kotlin/com/chmouel/liseur/domain/SeriesExtras.kt#L1-L18)
- [SeriesOrder.kt:1-41](file://app/src/main/kotlin/com/chmouel/liseur/domain/SeriesOrder.kt#L1-L41)
- [SeriesCompletion.kt:1-62](file://app/src/main/kotlin/com/chmouel/liseur/domain/SeriesCompletion.kt#L1-L62)
- [SeriesPicker.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/SeriesPicker.kt#L1-L200)
- [SeriesShelf.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/SeriesShelf.kt#L1-L200)
- [SeriesExtra.kt:1-43](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SeriesExtra.kt#L1-L43)
- [SeriesOrder.kt (data):1-135](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SeriesOrder.kt#L1-L135)
- [BookMetadataOverride.kt:1-187](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookMetadataOverride.kt#L1-L187)
- [StarterCatalogProgress.kt:1-102](file://app/src/main/kotlin/com/chmouel/liseur/data/db/StarterCatalogProgress.kt#L1-L102)
- [LibraryViewModel.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/LibraryViewModel.kt)
- [SeriesScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/SeriesScreen.kt)
- [SeriesOverview.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/SeriesOverview.kt)
- [RemoteAccountRepository.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteAccountRepository.kt)

**Section sources**
- [Series.kt:1-38](file://app/src/main/kotlin/com/chmouel/liseur/domain/Series.kt#L1-L38)
- [SeriesMetadata.kt:1-113](file://app/src/main/kotlin/com/chmouel/liseur/domain/SeriesMetadata.kt#L1-L113)
- [SeriesExtras.kt:1-18](file://app/src/main/kotlin/com/chmouel/liseur/domain/SeriesExtras.kt#L1-L18)
- [SeriesOrder.kt:1-41](file://app/src/main/kotlin/com/chmouel/liseur/domain/SeriesOrder.kt#L1-L41)
- [SeriesCompletion.kt:1-62](file://app/src/main/kotlin/com/chmouel/liseur/domain/SeriesCompletion.kt#L1-L62)
- [SeriesPicker.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/SeriesPicker.kt#L1-L200)
- [SeriesShelf.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/SeriesShelf.kt#L1-L200)
- [LisezurDatabase.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt)

## Core Components

### The six domain entities

**`SeriesMetadata`** records what a source managed to say about a book's series: a name, a numeric index, and an opaque server id. All fields are nullable and independently absent on purpose — a calibre-web feed may supply a name without an index, and an EPUB may carry an index for a series it never names. Both halves are real and both should survive as half an answer. It also exposes `isEmpty` and a shared `None` sentinel.

**`SeriesOverride`** is the reader's personal copy: a nullable name and a nullable index. A null `name` here is a deliberate *answer* ("this book belongs to no series") rather than a gap; that is why it is kept instead of falling back to whatever the file or server thought.

**`SeriesExtras`** captures decoration only: a summary, a status string (`ONGOING`, `ENDED`, `ABANDONED`, `HIATUS`), and an optional total book count. Everything else — which books belong here and what order they run — is derived from the books themselves. Only Komga supplies all of this.

**`SeriesShelf`** is the view of one series: its key, name, author, ordered `SeriesVolume`s, the next-up volume, a list of whole-number gaps, and counts. Gaps are computed only between present volumes, and are capped by `MAX_GAP_SPAN` to avoid walking thousands of missing integers when a mis-parsed index is encountered.

**`SeriesVolume`** wraps a `Book` with a progression, an override of its finished flag, and convenience accessors for `index`, `finished`, `inProgress`, `keptPlace`, `nextUpEligible`, and `onDevice`.

**`SeriesCompletion`** is the four-way classification: `IN_PROGRESS`, `COMPLETE`, `CAUGHT_UP`, and `ALL_KNOWN_READ`. It is computed by `seriesCompletion(shelf, extras)` once every volume has been looked at.

**`SeriesPickOption`** and **`RankedSeries`** describe one series row for the picker: a stable key, display name, author, volume count, cover book, last-read timestamp, and highest volume number.

**`SeriesOrder`** functions (`movedItem`, `renumbered`) implement the move-and-renumber algorithm in isolation so it can be unit-tested outside any UI code.

**Section sources**
- [SeriesMetadata.kt:1-113](file://app/src/main/kotlin/com/chmouel/liseur/domain/SeriesMetadata.kt#L1-L113)
- [SeriesExtras.kt:1-18](file://app/src/main/kotlin/com/chmouel/liseur/domain/SeriesExtras.kt#L1-L18)
- [SeriesShelf.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/SeriesShelf.kt#L1-L200)
- [SeriesCompletion.kt:1-62](file://app/src/main/kotlin/com/chmouel/liseur/domain/SeriesCompletion.kt#L1-L62)
- [SeriesPicker.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/SeriesPicker.kt#L1-L200)
- [SeriesOrder.kt:1-41](file://app/src/main/kotlin/com/chmouel/liseur/domain/SeriesOrder.kt#L1-L41)

## Architecture Overview

The resolution pipeline always flows **source → override → effective**. At each stage, a null means "ask the next layer", except where explicitly documented otherwise.

```mermaid
flowchart TD
    Source["Source SeriesMetadata<br/>(feed + OPF, field by field)"]
    File["File SeriesMetadata<br/>(EPUB/OPF)"]
    Merge["mergeSeries(catalog, file)<br/>field-by-field union"]
    Override["SeriesOverride<br/>(reader edit)"]
    Effective["effectiveSeries(name, index,<br/>indexOverridden, source)"]
    Shelf["SeriesShelf.groupedIntoSeries<br/>+ gaps + nextUp"]
    Extra["SeriesExtras (cache)"]
    Completion["seriesCompletion(shelf, extras)"]

    Source --> Merge
    File --> Merge
    Merge --> Override
    Override --> Effective
    Effective --> Shelf
    Shelf --> Completion
    Extra --> Completion
    Extra --> Shelf
```

**Diagram sources **
- [SeriesMetadata.kt:1-113](file://app/src/main/kotlin/com/chmouel/liseur/domain/SeriesMetadata.kt#L1-L113)
- [SeriesShelf.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/SeriesShelf.kt#L1-L200)
- [SeriesCompletion.kt:1-62](file://app/src/main/kotlin/com/chmouel/liseur/domain/SeriesCompletion.kt#L1-L62)

## Detailed Component Analysis

### Series naming and grouping

**`seriesKey(name)`** folds a name into a stable hash used for grouping. Folding drops accents, ignores case, and sets aside leading articles — so *L'Étranger* and *Etranger* group together, and *The Expanse* files under E. The cost is accepted in the source comment: two genuinely different series sharing a title collapse into one, which is rare, whereas grouping by server id would leave two piles of the same books (one from calibre-web/Komga, one from a loose EPUB already on the phone).

**`seriesIndexLabel(index)`** renders an index for display, stripping trailing zeros so `7.50` reads `#7.5` and converting finite whole numbers to their integer form while leaving fractional indices intact.

**Section sources**
- [Series.kt:1-38](file://app/src/main/kotlin/com/chmouel/liseur/domain/Series.kt#L1-L38)

### Series metadata merging and override

`mergeSeries(catalog, file)` performs a field-by-field union. When both halves agree nothing is surprising; when they disagree, the catalogue copy wins field by field because it is the copy the reader curates on the server. An index that arrives without a name is discarded — it would file the book under an empty series. The server id passes through unchanged, because it names a series *on the server* and the local override did not move anything there.

`SeriesOverride` expresses a local edit. Its semantics are documented directly in the type: a null name is "this book is in no series", and the absence of an override is distinct from an override whose name is null.

`effectiveSeries(name, index, indexOverridden, source)` resolves the final visible metadata. Three rules follow from the design:

1. A null effective name forces a null effective index.
2. A name override with no index override yields no index at all — a book filed elsewhere by hand is not in the source's series, so its source number cannot apply.
3. The server id is preserved, since the override only changes local filing.

```mermaid
classDiagram
    class SeriesMetadata {
        +String? name
        +Double? index
        +String? id
        +Boolean isEmpty
    }
    class SeriesOverride {
        +String? name
        +Double? index
    }
    class SeriesExtras {
        +String? summary
        +String? status
        +Int? totalBookCount
    }
    class SeriesVolume {
        +Book book
        +Double? progression
        +FinishedOverride override
        +Double? index
        +Boolean finished
        +Boolean inProgress
        +Double? keptPlace
        +Boolean nextUpEligible
        +Boolean onDevice
    }
    class SeriesShelf {
        +String key
        +String name
        +String? author
        +List~SeriesVolume~ volumes
        +SeriesVolume? nextUp
        +List~Double~ gaps
        +Int finishedCount
        +Int inProgressCount
        +List~SeriesVolume~ missing
        +Book cover
        +Boolean complete
    }
    class SeriesPickOption {
        +String key
        +String name
        +String? author
        +Int volumeCount
        +Book cover
        +Long? lastReadAt
        +Double? maxIndex
    }
    SeriesShelf "1" o-- "*" SeriesVolume : contains
    SeriesShelf ..> SeriesPickOption : displayed as
```

**Diagram sources **
- [SeriesMetadata.kt:1-113](file://app/src/main/kotlin/com/chmouel/liseur/domain/SeriesMetadata.kt#L1-L113)
- [SeriesExtras.kt:1-18](file://app/src/main/kotlin/com/chmouel/liseur/domain/SeriesExtras.kt#L1-L18)
- [SeriesShelf.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/SeriesShelf.kt#L1-L200)
- [SeriesPicker.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/SeriesPicker.kt#L1-L200)

**Section sources**
- [SeriesMetadata.kt:1-113](file://app/src/main/kotlin/com/chmouel/liseur/domain/SeriesMetadata.kt#L1-L113)

### Series extras persistence

`SeriesExtra` is an `Entity` named `series_extra` keyed by the server's own `seriesId`. Every field is optional because only Komga populates them, and the table is annotated as decoration-only in the source comments. `SeriesExtraDao` exposes `get`, `upsert`, and `clear`; `clear()` is noted as being dropped along with the account whose server named these series.

The important distinction is in the comments of both `SeriesExtra` and `SeriesShelf`: *nothing here decides which books belong to a series or what order they are in.* Those facts come from the books themselves, so calibre-web, Komga, and a folder of files render the same screen. Extras merely fill in what one of them happens to know.

**Section sources**
- [SeriesExtra.kt:1-43](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SeriesExtra.kt#L1-L43)

### Series ordering and manual renumbering

`SeriesOrderDao` is an abstract class (not an interface) because its interesting methods have bodies: `renumber(key, urlsInOrder)` and `clearOrder(key, urls)` guard their writes behind `stillHolds`, which verifies inside the same transaction that the shelf still holds exactly the books they were asked to number.

`stillHolds` works on the full shelved list, comparing via `seriesKey`. The source explains why it must read all rows rather than narrow by raw name first: SQL `=` or `COLLATE NOCASE` would treat *L'Épée* and *Epee* as different series and renumber half a shelf, whereas narrowing by raw name repeats the earlier wrong comparison and drops exactly the rows the folding exists to catch. Reading them is free because the library already holds every book in memory to group them.

The write query updates five columns: `user_series_index`, `series_index_override = 1`, `user_series_updated_at`, `series_claim_pending = 1`, and `series_claim_reset = 0`. Crucially it leaves `series_name` untouched — so a series renamed on the server is still renamed on a dragged book — and resets `series_index` only when `series_name` itself is null.

`clearIndexOverrides` does the reverse: it sets `user_series_index = NULL`, clears the override flag, and resets `series_claim_reset` based on whether `series_override` was set. A book that was numbered but not filed by hand loses its entire personal layer; a book the reader also filed by hand keeps the claim minus the number.

`renumbered(draft, original)` is the pure counterpart that computes which pairs to persist. Its contract is the most subtle part:

- If the draft equals the original, return **nothing** — opening the mode and closing it again must not renumber a shelf nobody moved.
- Otherwise return **every** volume numbered 1…n, not just changed ones. A row left alone keeps no override, so the next catalog refresh could move it back out of the order just set. Writing the whole sequence is what makes the order hold.
- Numbering is lossy by design: a series running 1, 1.5, 2 comes out 1, 2, 3, and the gaps close up. The novella keeps its place and loses its number.

```mermaid
flowchart TD
    Start([Start reorder]) --> Compare{"draft == original?"}
    Compare -->|Yes| ReturnEmpty["Return empty list<br/>(nothing written)"]
    Compare -->|No| Enumerate["Enumerate drafts 1..n"]
    Enumerate --> Emit["Emit (url, i+1) for every volume"]
    Emit --> Persist["SeriesOrderDao.renumber<br/>guard: stillHolds(key, urlsInOrder)"]
    Persist --> Held{"shelf still matches?"}
    Held -->|No| Aborted(["Aborted — written nothing"])
    Held -->|Yes| UpdateEach["UPDATE user_series_index,<br/>series_index_override=1,<br/>series_claim_pending=1,<br/>series_claim_reset=0"]
    UpdateEach --> Done([Done — order holds after refresh])
    ReturnEmpty --> Done
```

**Diagram sources **
- [SeriesOrder.kt (data):1-135](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SeriesOrder.kt#L1-L135)
- [SeriesOrder.kt:1-41](file://app/src/main/kotlin/com/chmouel/liseur/domain/SeriesOrder.kt#L1-L41)

**Section sources**
- [SeriesOrder.kt (data):1-135](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SeriesOrder.kt#L1-L135)
- [SeriesOrder.kt:1-41](file://app/src/main/kotlin/com/chmouel/liseur/domain/SeriesOrder.kt#L1-L41)
- [SeriesOrderTest.kt:1-74](file://app/src/test/kotlin/com/chmouel/liseur/domain/SeriesOrderTest.kt#L1-L74)

### Completion classification

`SeriesCompletion` distinguishes four states:

| State | Meaning | Conditions |
| --- | --- | --- |
| `IN_PROGRESS` | At least one known volume is unfinished | Any un-finished volume present |
| `COMPLETE` | The series is over and every volume read | Status `ENDED`, no gaps, exact total matching shelf size |
| `CAUGHT_UP` | Every published volume is read, more expected | Status `ONGOING` or `HIATUS`, no gaps |
| `ALL_KNOWN_READ` | Everything here is finished, that is all that is known | Anything else — abandoned, missing totals, missing gaps |

The `seriesCompletion` function short-circuits on any unfinished volume. Unknown extras are conservative: they do not guess at `COMPLETE` or `CAUGHT_UP`; they yield `ALL_KNOWN_READ`, and a later cache fill may promote the answer. This matters for the reading statistics screen, which surfaces the classification rather than computing it inline.

```mermaid
stateDiagram-v2
    [*] --> IN_PROGRESS : "any volume unfinished"
    IN_PROGRESS --> COMPLETE : "status ENDED, no gaps,<br/>total equals shelf size"
    IN_PROGRESS --> CAUGHT_UP : "status ONGOING/HIATUS,<br/>no gaps"
    IN_PROGRESS --> ALL_KNOWN_READ : "otherwise<br/>(abandoned, missing total, gaps)"
    ALL_KNOWN_READ --> CAUGHT_UP : "later cache fill<br/>supplies status & no gaps"
    ALL_KNOWN_READ --> COMPLETE : "later cache fill<br/>supplies ENDED, exact total"
    COMPLETE --> IN_PROGRESS : "new volume added or marked unfinished"
    CAUGHT_UP --> IN_PROGRESS : "new volume added"
```

**Diagram sources **
- [SeriesCompletion.kt:1-62](file://app/src/main/kotlin/com/chmouel/liseur/domain/SeriesCompletion.kt#L1-L62)

**Section sources**
- [SeriesCompletion.kt:1-62](file://app/src/main/kotlin/com/chmouel/liseur/domain/SeriesCompletion.kt#L1-L62)
- [SeriesCompletionTest.kt:1-112](file://app/src/test/kotlin/com/chmouel/liseur/domain/SeriesCompletionTest.kt#L1-L112)

### Book selector ranking and suggestions

`SeriesPicker` answers two related questions for the picker sheet.

`rankSeriesOptions(typed, options)` returns ranked results best first. An empty query returns the whole shelf alphabetically (for the sections and letter rail); a non-empty query splits words, computes tiers, and ranks. Tiers are distinguished as follows: an exact folded name match, then a prefix match, then a word-match tier, and finally an author match — because typing *Corey* to find *The Expanse* is a fallback rather than an intention. Within a tier, the series read most recently comes first; when nothing has been read, the bigger shelf wins because it has proved it gathers books.

`suggestedSeries(title, author, options, limit)` offers at most three guesses before the reader types anything — for example the rest of an author's work or a series announced by the volume title. These are offered, never chosen, so they never write.

`recentSeries(options, limit)` offers up to five series sorted by `lastReadAt` descending, placed above the alphabet because the shelf read yesterday is the one the reader is most likely filing into today, and because a list that opens on A makes the same reader scroll to the same place every time.

`suggestedVolume(option)` returns `floor(maxIndex) + 1.0`, or null when the shelf has no numbers at all — a reader who has never numbered these books is not asking to start now.

`seriesInitial(name)` derives the grouping bucket from `sortKey`, so *The Expanse* files under E exactly as it sorts, and digit- or symbol-starting names land in the `OTHER_INITIAL` bucket.

**Section sources**
- [SeriesPicker.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/SeriesPicker.kt#L1-L200)

### How the shelf is built

`SeriesShelf.worthShowing()` filters out single-volume shelves, because a series of one is just one book wearing a card. `MIN_SERIES_VOLUMES` is 2. Note the subtlety recorded in the source: this filtering applies only to *showing*, not to grouping. A series created by hand on its first book must remain offerable so the second volume can be added to it; a grouping that had already dropped it could never add it back.

`groupedIntoSeries(progressions, overrides)` filters to books that name a series, groups by `seriesKey`, then maps each group into `SeriesVolume`s sorted with `byVolume` — numbered volumes first in number order, then unplaced by title, then by URL. The series name is resolved by `commonest`, breaking ties toward whichever spelling came first so the answer stays settled between launches. `nextUp` is the first in-progress volume, or the first eligible-next volume, or nothing when the series is finished. `gaps` is `gapsBetween`, which considers only whole, non-negative indices and is capped at `MAX_GAP_SPAN`.

**Section sources**
- [SeriesShelf.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/SeriesShelf.kt#L1-L200)

### MetadataSanitizer rules

`sanitizeAuthor(raw)` handles three shapes of input from heterogeneous providers:

| Input shape | Output |
| --- | --- |
| `"Dick\|Philip K."` (two parts) | `"Philip K. Dick"` — surname piped before given name is reordered |
| `"Author A\|Author B\|Author C"` (three or more) | `"Author A, Author B, Author C"` — joined with commas |
| Plain name | Trimmed, returned as-is |
| Null or blank | Null |

`sanitizeTitle(raw)` trims and deduplicates subtitle segments separated by colons, keeping the first occurrence of each case-insensitive segment so `"The Warehouse: A Novel: A Novel"` becomes `"The Warehouse: A Novel"`.

Two extension properties expose it on `Book`: `displayTitle` and `displayAuthor`.

This normalization is necessary precisely because inputs differ: calibre-web emits `surname\|givenname` syntax, feeds duplicate subtitles, and may carry stray whitespace. Without a single normalization path shared by display, search folding, sort keys, and grouping, the same book would look and group inconsistently depending on how it arrived.

**Section sources**
- [MetadataSanitizer.kt:1-38](file://app/src/main/kotlin/com/chmouel/liseur/domain/MetadataSanitizer.kt#L1-L38)
- [MetadataSanitizerTest.kt:1-25](file://app/src/test/kotlin/com/chmouel/liseur/domain/MetadataSanitizerTest.kt#L1-L25)

### Starter catalog progress

`StarterCatalogProgress` is the persisted checkpoint for the former "free shelf of books to start with" feature. Its primary key is `(account_key, catalog_url)` and it holds a JSON queue of `CatalogStep` objects, a JSON array of seen URLs, an `exhausted` flag, and an update timestamp. The companion factory `of(...)` serializes a `CatalogContinuation` into those two JSON strings and deserializes them back through the `continuation` property.

The entity's source comment states the current situation clearly: the starter shelf and its "load more" are gone, so nothing writes this table anymore. It remains so the schema does not change, and account cleanup still deletes its rows. `StarterCatalogProgressDao` provides `get`, `observe`, `upsert`, `deleteForAccount`, and `deleteAll`.

The ADR describes the original behaviour in full detail — the Project Gutenberg catalog connection, curated subject shelves, language-aware collection with English fallback, the 25/50/100/200-size ceiling governed by the 400-request budget, continuation storage keyed by account and canonical address, retry logic for transient failures, and the fact that reconnecting the same catalog walks it from the root again rather than inheriting a verdict. The conversion logic on startup reads `shelf_limit` to recognise an old shelf, and a catalog refresh that runs before the conversion leaves the shelf's books alone while that column is set. Forgetting an account still deletes its `starter_catalog_progress` rows.

How ordinary catalogs differ: an ordinary provider catalog drives the normal library shelf with full caching and sync. The starter catalog is special only in being anonymous, unauthenticated, anchored to a hard-coded Gutenberg address, and backed by a small fixed catalog of curated categories with no discoverable ID index. Everything below that point — the `books.url` namespace, `SeriesShelf`, `SeriesExtras`, `SeriesExtra`, `SeriesOrder`, `BookMetadataOverride` — is identical. Nothing downstream knows it is special beyond `OpdsScope.fingerprint` taking in the path and the query so each category's books live in their own namespace.

```mermaid
erDiagram
    STARTER_CATALOG_PROGRESS {
        text account_key PK
        text catalog_url PK
        text queue_json
        text seen_json
        boolean exhausted
        long updated_at
    }
```

**Diagram sources **
- [StarterCatalogProgress.kt:1-102](file://app/src/main/kotlin/com/chmouel/liseur/data/db/StarterCatalogProgress.kt#L1-L102)

**Section sources**
- [StarterCatalogProgress.kt:1-102](file://app/src/main/kotlin/com/chmouel/liseur/data/db/StarterCatalogProgress.kt#L1-L102)
- [0033-a-shelf-of-free-books-to-start-with.md:1-200](file://docs/adr/0033-a-shelf-of-free-books-to-start-with.md#L1-L200)
- [RemoteAccountRepository.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteAccountRepository.kt)

### Per-book title/author/description/cover overrides

`MetadataOverrideFields` centralises the editable field names: `TITLE`, `AUTHOR`, `DESCRIPTION`, `COVER`, plus `TEXT_FIELDS` and `ALL_FIELDS` lists. Three entities participate:

| Entity | Key(s) | Purpose |
| --- | --- | --- |
| `MetadataOverrideRevision` | `(book_url, field)` | Each edit gets a monotonically rising revision; `retired_revision` records when it lost relevance during peer retirement |
| `MetadataOverrideSync` | `(peer_id, book_url, field)` | Tracks which peer sent it, the `work_id`, acked revision, cached JSON, remote cover SHA-256, head, and whether the device adopted a server value |
| `MetadataOverridePoll` | `peer_id` | In-flight poll handle so a single poll per peer is tracked |

The critical ordering invariant lives in `nextRevision()`: the server orders metadata writes by writer, work, and field, so a counter kept per book URL lets two copies of one work claim the same revision, and a later edit on one copy then reads as older than an accepted write from the other. Rising above every revision this device ever stored, retired included, keeps one order for all of them.

`owed(state)` and `owedRevisionCountForBook(bookUrl, currentPeerId)` decide whether a revision must still be pushed; `trackedBooks(peerId)` unions unsent revisions with entries that have outstanding sync state, covering both directions. `forgetKey(from, to)` and `rekeyStates`/`rekeyStates` move state when a peer id changes. `retireEdits()` promotes every revision's revision into its own `retired_revision`, effectively forgetting it.

Local edits win over remote values by construction: the revision counter only grows on the local device, so a newer local edit always compares ahead of any remotely-acked value unless the remote side explicitly adopts the local value through the `adopted` flag.

**Section sources**
- [BookMetadataOverride.kt:1-187](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookMetadataOverride.kt#L1-L187)
- [LisezurDatabase.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LisezurDatabase.kt)

## Dependency Analysis

The dependency graph is layered and mostly acyclic, with one intentional exception: the data layer imports `seriesKey` from the domain layer to compare shelf membership exactly as the domain does, avoiding a duplicate comparison that would break accent-folded grouping.

```mermaid
graph LR
    Sanitizer["MetadataSanitizer"] --> Book["Book"]
    SeriesMeta["SeriesMetadata / SeriesOverride"] --> LibraryVM["LibraryViewModel"]
    SeriesExtras["SeriesExtras"] --> SeriesScr["SeriesScreen"]
    SeriesOrderFn["movedItem / renumbered"] --> SeriesOrderDao["SeriesOrderDao"]
    SeriesOrderDao --> SeriesKey["seriesKey (domain)"]
    SeriesShelf --> SeriesScr
    SeriesShelf --> LibraryVM
    SeriesShelf --> SeriesOv["SeriesOverview"]
    SeriesPick --> LibraryVM
    SeriesComp["seriesCompletion"] --> SeriesScr
    DBExtra["SeriesExtraDao"] --> SeriesScr
    DBOverride["BookMetadataOverrideDao"] --> LibraryVM
    StarterDao["StarterCatalogProgressDao"] --> RemoteRepo["RemoteAccountRepository"]
```

**Diagram sources **
- [SeriesOrder.kt (data):1-135](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SeriesOrder.kt#L1-L135)
- [LibraryViewModel.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/LibraryViewModel.kt)
- [SeriesScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/SeriesScreen.kt)
- [SeriesOverview.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/SeriesOverview.kt)
- [RemoteAccountRepository.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteAccountRepository.kt)

Coupling characteristics:

- **Domain is independent.** None of the `domain/` files reference Room or Android frameworks, which is why `SeriesOrderTest`, `SeriesCompletionTest`, and `MetadataSanitizerTest` are plain JUnit tests.
- **DAO guards are in the same module as the domain logic they protect.** `stillHolds` mirrors `seriesKey` usage, keeping the guard honest.
- **UI depends on domain only.** `LibraryViewModel` consumes `SeriesShelf`, `SeriesPickOption`, `SeriesExtras`, and `SeriesCompletion` directly, and calls DAOs for persistence.
- **Remote account depends on the DAO, not on domain.** `RemoteAccountRepository` holds an injected `StarterCatalogProgressDao?` that is null in tests.

Potential circular risk: `SeriesOrderDao` imports `seriesKey` from `domain`. This is intentionally one direction — the data layer needs the same grouping key the domain defines — and it is the only cross-cutting import between the two packages that this area owns.

**Section sources**
- [SeriesOrder.kt (data):1-135](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SeriesOrder.kt#L1-L135)
- [SeriesOrderTest.kt:1-74](file://app/src/test/kotlin/com/chmouel/liseur/domain/SeriesOrderTest.kt#L1-L74)
- [SeriesCompletionTest.kt:1-112](file://app/src/test/kotlin/com/chmouel/liseur/domain/SeriesCompletionTest.kt#L1-L112)
- [MetadataSanitizerTest.kt:1-25](file://app/src/test/kotlin/com/chmouel/liseur/domain/MetadataSanitizerTest.kt#L1-L25)

## Performance Considerations

Several choices exist specifically to keep series screens fast:

- **Gap computation is bounded.** `gapsBetween` bails out when `last - first > MAX_GAP_SPAN`, treating a span into the thousands as a mis-parse rather than a library. Walking thousands of missing integers would hang the shelf drawing it.
- **Series grouping is free in practice.** `shelvedSeriesNames()` returns `SELECT url, series_name FROM books WHERE archived_at IS NULL`. The source comment explains the deliberate choice to fetch everything: the library already holds every book in memory to group them, so reading them here costs nothing new, and doing fewer columns would tempt a wrong SQL-side comparison.
- **Sizing and tiering in the picker are O(n) per typed event.** `rankSeriesOptions` folds every option's name once, computes a tier, and sorts; the constant factor is small because tiers cap the branching. An empty query short-circuits to a simple alphabetical sort.
- **`commonest` uses `groupingBy().eachCount()`**, an efficient histogram approach rather than nested comparisons.
- **Completion is lazy.** `seriesCompletion` runs once every volume has been looked at; `SeriesExtras` is optional and unknown values stay conservative rather than forcing a prompt.
- **Starter catalog requests are budgeted.** The walkthrough stops once it has handed over the requested number of books, because each book costs one request plus one per page of twenty-five; 200 is the ceiling precisely so the walk fits inside the 400-request budget.

[No sources needed since this section provides general guidance drawn from the annotated source comments above]

## Troubleshooting Guide

### Ordering conflicts between local edits and provider-provided order

**Symptom:** a series you manually rearranged snaps back to the provider order after a catalog refresh.

**Cause:** the order is stored as `series_index_override = 1` paired with `user_series_index`. If only some volumes were written, rows left behind have no override and the next refresh restores the source's number.

**Resolution:** ensure the whole sequence is written. `renumbered(draft, original)` returns **every** volume numbered 1…n whenever the draft differs from the original, including volumes whose position did not change. The test *every volume is written, not only the ones that changed* documents the invariant explicitly: a row left alone keeps no override, which means its source still owns it. If you see reversion, check that the caller passed the complete list rather than only changed items.

Additionally verify `stillHolds` succeeded — if the shelf no longer contains exactly the books it was asked to number, `renumber` aborts and writes nothing.

**Section sources**
- [SeriesOrder.kt:1-41](file://app/src/main/kotlin/com/chmouel/liseur/domain/SeriesOrder.kt#L1-L41)
- [SeriesOrder.kt (data):1-135](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SeriesOrder.kt#L1-L135)
- [SeriesOrderTest.kt:1-74](file://app/src/test/kotlin/com/chmouel/liseur/domain/SeriesOrderTest.kt#L1-L74)

### Missing series entries after provider migration

**Symptom:** a series that existed before a provider change no longer appears, or appears twice.

**Causes and checks:**

1. **Grouping is by `seriesKey`, not by server id.** The source in `Series.kt` states that grouping by name puts downloaded-calibre-web books and loose-phone EPUBs onto one shelf, whereas grouping by id would leave two piles. After a migration, ensure the name survived — a provider that returns a null or mangled series name will push the book out of the grouped result entirely, because `groupedIntoSeries` calls `filter { !it.seriesName.isNullOrBlank() }`.
2. **A name override with no index override yields no index.** `effectiveSeries` returns a null index when the effective name is null, which prevents filing under an empty series. Confirm the override was actually saved, and remember that a null `SeriesOverride.name` is the authoritative "no series" answer, not a gap.
3. **A stale `series_id` cache.** `SeriesExtra` is keyed by the server's own id. If the migration produced a new id set, the existing rows are unreachable through `get(seriesId)` and must be replaced by a fresh `upsert`. Use `SeriesExtraDao.clear()` when cleaning up after a migrating account, as the entity's DAO comment documents.
4. **`worthShowing()` hides singletons.** If only one volume ended up under a series key, it will not be rendered at all. `MIN_SERIES_VOLUMES` is 2. Adding a second volume brings it back.

**Section sources**
- [Series.kt:1-38](file://app/src/main/kotlin/com/chmouel/liseur/domain/Series.kt#L1-L38)
- [SeriesShelf.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/SeriesShelf.kt#L1-L200)
- [SeriesMetadata.kt:1-113](file://app/src/main/kotlin/com/chmouel/liseur/domain/SeriesMetadata.kt#L1-L113)
- [SeriesExtra.kt:1-43](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SeriesExtra.kt#L1-L43)

### Sanitization stripping expected characters

**Symptom:** diacritics, punctuation, or multi-part author names appear altered after a refresh.

**Checks:**

- `sanitizeAuthor` treats a pipe character specially. `"Dick|Philip K."` becomes `"Philip K. Dick"`, and three-or-more parts become comma-separated. A name containing `|` without exactly two trimmed parts falls through to the plain trim branch — so `"Doe|John|Jane"` produces `"Doe|John|Jane"` literally, which is probably not what you want. Verify the incoming format matches one of the documented shapes.
- `sanitizeTitle` only acts on `:` separators. Non-colon punctuation such as dashes, parentheses, or em-dashes pass through unchanged, which is correct.
- Trailing/leading whitespace is stripped everywhere. A filename-derived title padded with spaces will lose them.
- Subtitle deduplication is case-insensitive. `"The Warehouse: A Novel: A Novel"` collapses to one segment; `"The Warehouse: A novel: A Novel"` is treated as one segment too. If the provider intentionally uses different casing for stylistic reasons, expect it collapsed.
- Because `displayTitle` and `displayAuthor` go through the sanitizer, inconsistent formatting anywhere upstream will be homogenized — which is the intended effect, but a surprise if a downstream consumer expects raw input.

**Section sources**
- [MetadataSanitizer.kt:1-38](file://app/src/main/kotlin/com/chmouel/liseur/domain/MetadataSanitizer.kt#L1-L38)
- [MetadataSanitizerTest.kt:1-25](file://app/src/test/kotlin/com/chmouel/liseur/domain/MetadataSanitizerTest.kt#L1-L25)

### Completeness labels stuck at "All known read"

**Symptom:** a finished series shows `ALL_KNOWN_READ` instead of `COMPLETE` even though the server says `ENDED`.

**Checklist:**

1. Is the status uppercase? `seriesCompletion` uppercases it before comparing.
2. Are there gaps? `NO_GAPS` requires `shelf.gaps.isEmpty()`. Even one missing whole-number volume knocks the classification back to `ALL_KNOWN_READ`.
3. Is the total exact? A mismatched total — server says `ENDED` with `total = 14` while the shelf holds 2 — goes to `ALL_KNOWN_READ`.
4. Is `SeriesExtras` populated at all? With null extras the function takes the conservative branch. The comment notes that unknown extras are not a guess at `COMPLETE` or `CAUGHT_UP`; a later cache fill is allowed to promote the answer.

**Section sources**
- [SeriesCompletion.kt:1-62](file://app/src/main/kotlin/com/chmouel/liseur/domain/SeriesCompletion.kt#L1-L62)
- [SeriesCompletionTest.kt:1-112](file://app/src/test/kotlin/com/chmouel/liseur/domain/SeriesCompletionTest.kt#L1-L112)

### Resetting a starter catalog

The starter shelf and its "load more" have been removed, and nothing writes `starter_catalog_progress` anymore. The remaining operations are:

- **Forget an account** — `StarterCatalogProgressDao.deleteForAccount(accountKey)` deletes that account's rows. The ADR confirms this still fires on forget.
- **Clear all rows** — `StarterCatalogProgressDao.deleteAll()` is available if a full schema-level reset is required.
- **Reconnect** — reconnecting the same catalog walks it from the root again rather than inheriting a verdict about a shelf that has moved on, so no manual clearing is needed to get a clean discovery run.

If you need the old behaviour reproduced programmatically, the continuation model is fully supported through the `continuation` property on `StarterCatalogProgress` and the `StarterCatalogProgress.of(...)` factory, which round-trips a `CatalogContinuation` through JSON.

**Section sources**
- [StarterCatalogProgress.kt:1-102](file://app/src/main/kotlin/com/chmouel/liseur/data/db/StarterCatalogProgress.kt#L1-L102)
- [0033-a-shelf-of-free-books-to-start-with.md:1-200](file://docs/adr/0033-a-shelf-of-free-books-to-start-with.md#L1-L200)
- [RemoteAccountRepository.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteAccountRepository.kt)

## Conclusion

Series stacking in Liseur rests on three clear contracts:

1. **Grouping is by folded, accent-insensitive series key, not by provider id.** This merges the two physical copies a reader most often has into one shelf and accepts the rare collision of identical-titled series as the lesser evil.
2. **Local edits outrank remote values, explicitly.** `SeriesOverride` is a separate layer from `SeriesMetadata`; `effectiveSeries` composes them with precise rules for null names, absent indices, and preserved server ids. Manual renumbering is persisted as a full 1…n sequence with `series_index_override = 1`, so the order survives a catalog refresh.
3. **Decoration is kept separate from substance.** `SeriesExtras` carries only summary, status, and total count — all optional — so a server with none of it still shows a correctly structured shelf built entirely from the books themselves. Completion is computed conservatively from the shelf plus whatever extras are present, promoting only when the evidence is strong enough.

`MetadataSanitizer` provides the single normalization path that titles, authors, search, sorting, and grouping all depend on, which is why inconsistencies across providers cannot leak into the shelf representation. `StarterCatalogProgress` preserves the legacy schema for the discontinued free-shelf feature so migrations and account cleanup continue to work without a schema version bump.

## Appendices

### Example workflows

**Marking a series item as complete.** Set the `finished` flag on the relevant `SeriesVolume.book`, then observe `SeriesShelf.nextUp` and `seriesCompletion(shelf, extras)`. The `KEEP_PLACE` accessor will show the progressed fraction even while the row is classified as unread, so the row draws a bar rather than saying nothing was done.

**Overriding a cover or title per book.** Insert a row into `metadata_override_revision` via `BookMetadataOverrideDao.upsertRevision`, raising `nextRevision()` for the global ordering guarantee. The corresponding `metadata_override_sync` row tracks the remote `work_id`, `acked_revision`, and whether the device adopted a server value through the `adopted` flag. To remove the override, retire the edit through `retireEdits()` and delete the revision for the book.

**Reordering a manually edited series list.** Pass the desired draft and original lists to `renumbered`. If they are equal, nothing is written and the mode is a no-op. Otherwise the entire 1…n sequence is emitted and applied through `SeriesOrderDao.renumber(key, urlsInOrder)`, which validates the shelf still holds exactly those URLs inside the transaction.

**Resetting a starter catalog.** Call `deleteForAccount(accountKey)` or `deleteAll()` on `StarterCatalogProgressDao`, or reconnect the catalog — reconnecting walks from the root and does not inherit a stale "already exhausted" verdict.

**Section sources**
- [SeriesCompletion.kt:1-62](file://app/src/main/kotlin/com/chmouel/liseur/domain/SeriesCompletion.kt#L1-L62)
- [SeriesOrder.kt (data):1-135](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SeriesOrder.kt#L1-L135)
- [BookMetadataOverride.kt:1-187](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookMetadataOverride.kt#L1-L187)
- [StarterCatalogProgress.kt:1-102](file://app/src/main/kotlin/com/chmouel/liseur/data/db/StarterCatalogProgress.kt#L1-L102)