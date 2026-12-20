# Library UI State & Controls

<cite>
**Referenced Files in This Document **
- [LibraryViewModel.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/LibraryViewModel.kt)
- [LibraryScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/LibraryScreen.kt)
- [LibraryFilters.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibraryFilters.kt)
- [LibrarySearch.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibrarySearch.kt)
- [LibraryShelf.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibraryShelf.kt)
- [LibrarySort.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibrarySort.kt)
- [LibraryLayout.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibraryLayout.kt)
- [0016-book-details.md](file://docs/adr/0016-book-details.md)
- [0033-a-shelf-of-free-books-to-start-with.md](file://docs/adr/0033-a-shelf-of-free-books-to-start-with.md)
- [StarterCatalogLabels.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/StarterCatalogLabels.kt)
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

The library presentation layer is the app's primary entry point into a reader's books. It combines data from local file scanning, downloaded files, catalog feeds, read progress, series grouping and downloads into one observable state object that `LibraryScreen` reads but never writes directly. That responsibility belongs to `LibraryViewModel`, which owns filter selections, sort keys, layout preferences, search text and the resulting book lists.

The most important property of this layer is how it turns many independent settings — whether to show only downloaded books, whether to group by series, whether sorting is reversed, what query is typed — into one deterministic state tree. The state is built from `StateFlow`s and `combine`, so adding or changing any source automatically recomputes the view model output without explicit setters at every UI node. The view layer then chooses between classic cover grid, list rows and the shelve wall using `LibraryLayout`, and mounts different style implementations (`HomeLibrary`, `ListLibrary`, `ShelvesLibrary`).

This document explains:

- How `LibraryViewModel` composes filters, search results, sorting and shelves into a single `LibraryUiState`.
- How grid/list/shelves navigation works and how the series view differs from a saved layout choice.
- How filter groups combine with AND while options inside one group combine with OR.
- How `searchLibrary` decides between a pure local index lookup and remote catalog queries when those are available.
- How shelf grouping persists and survives app restarts and device updates through the persistence-backed settings store rather than transient ViewModel storage.
- How `LibraryLayout` maps its style and scope values onto screen width and tab availability.
- How the book details route is launched from the library actions sheet and where the free starter catalog fits into a first-time user's experience.

## Project Structure

The library feature spans two cooperating layers:

| Layer | Responsibility | Representative Files |
|---|---|---|
| Domain logic | Pure transformation functions for filtering, searching, shelving and sorting | `LibraryFilters.kt`, `LibrarySearch.kt`, `LibraryShelf.kt`, `LibrarySort.kt`, `LibraryLayout.kt` |
| Presentation state | Composes flows into `LibraryUiState` and surfaces user commands to use cases | `LibraryViewModel.kt` |
| Presentation UI | Reads state and emits user events upward as lambdas | `LibraryScreen.kt` plus the style modules under `ui/library/styles` |
| Architecture decisions | Long-lived behaviour contracts not tied to one class | ADR documents such as [0016-book-details.md](file://docs/adr/0016-book-details.md) and [0033-a-shelf-of-free-books-to-start-with.md](file://docs/adr/0033-a-shelf-of-free-books-to-start-with.md) |

```mermaid
graph TB
    subgraph "Domain"
        Filters["LibraryFilters"]
        Search["LibrarySearch"]
        Shelf["LibraryShelf"]
        Sort["LibrarySort"]
        Layout["LibraryLayout"]
    end

    subgraph "Presentation"
        VM["LibraryViewModel"]
        Screen["LibraryScreen"]
        Styles["Style Modules"]
    end

    subgraph "Data Sources"
        Local["Local Library"]
        Catalog["Remote Catalog"]
        Progress["Progress Store"]
        Settings["App Settings"]
        Downloads["Downloads"]
    end

    Local --> VM
    Catalog --> VM
    Progress --> VM
    Settings --> VM
    Downloads --> VM

    Filters --> VM
    Search --> VM
    Shelf --> VM
    Sort --> VM
    Layout --> VM

    VM --> Screen
    Screen --> Styles
```

**Diagram sources **
- [LibraryViewModel.kt:241-584](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/LibraryViewModel.kt#L241-L584)
- [LibraryScreen.kt:200-260](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/LibraryScreen.kt#L200-L260)

The domain classes are intentionally side-effect free. They receive `Book` objects, strings, booleans and numeric progression values and return new values. Only `LibraryViewModel` coordinates services like `LocalLibraryRepository`, `RemoteCatalogRepository`, progress tables, download streams and app settings. This separation means filtering, searching and shelving can be tested without Android dependencies, as shown by the dedicated domain test files referenced throughout this project.

**Section sources**
- [LibraryViewModel.kt:241-584](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/LibraryViewModel.kt#L241-L584)
- [LibraryScreen.kt:200-260](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/LibraryScreen.kt#L200-L260)

## Core Components

### `LibraryUiState`

`LibraryUiState` is the single value consumed by `LibraryScreen`. It contains both computed view content and the current configuration slice needed by every visual style:

- Book collections: raw filtered books, arranged series, mixed shelf entries and framed covers.
- Query controls: `sort`, `sortReversed`, `searchQuery` and `isSearchActive`.
- Filter model: `filters`, `libraryIsEmpty`, `hasArchived` and `hasFinished`.
- Connection metadata: server presence, delete/upload capabilities and catalog status.
- Layout model: `layout` carrying style, scope, grouping, backdrop tone and tab-related flags.
- Auxiliary signals: `continueReading`, `catalogStatus`, `downloadMap`, `refreshing`, `seriesView`, `progressions` and more.

Keeping layout alongside the live book list is deliberate: the same book collection must be rendered through several mutually exclusive display strategies without rebuilding the underlying sequence twice.

**Section sources**
- [LibraryViewModel.kt:241-584](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/LibraryViewModel.kt#L241-L584)

### `LibraryFilters`

`LibraryFilters` captures three things: a set of selected `LibraryFilterOption` values, whether series grouping is forced on, and derived predicates such as `archived`, `isEmpty` and `hidesFinished`.

`LibraryFilterOption` is partitioned by `FilterGroup`:

| Group | Meaning | Combination Rule |
|---|---|---|
| `AVAILABILITY` | Downloaded or not downloaded | OR within the group |
| `PERSONAL` | Rated or unrated | OR within the group |
| `READING` | Unread, in progress, finished and similar progress-based states | OR within the group |
| `PLACE` | Archive visibility | Treated specially; archived books leave all other views entirely |

Different groups combine with AND. This is the mechanism that lets an application ask for “a downloaded book I have not finished” — something an older row of exclusive chips could not express.

Two special rules deserve attention during integration testing:

1. Hidden books are rejected before any group check. Hiding asks for disappearance, not narrowing.
2. The archive branch is evaluated before personal and availability checks. An archived book belongs only to the archived view regardless of what else is selected.

`accepts` also needs the caller's knowledge of per-book progression and rating, because that information lives outside the filter model itself. `shelfStateFor` is the shared function used by the filter menu, series piles and individual book rows so they agree about unread versus started status.

**Section sources**
- [LibraryFilters.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibraryFilters.kt#L1-L200)

### `LibrarySearch`

`LibrarySearch` provides purely local matching over a supplied book list. It does not connect to a network; its name describes the operation it performs, not the storage backend it may later hand a query off to.

Key behaviours:

- Queries are folded for accents and split into words.
- Every word must match somewhere in title, author, series and additional series names, or exactly equal the volume number.
- Exact word matches beat substring matches inside titles, and prefix matches rank above them.
- Matching ignores hidden books.
- Searching does not apply shelf filters: a search result is a lookup across the whole collection.
- A blank query returns no search results, because an empty box is not a request to list everything.
- `matchesLibrarySearch` supports boolean-like short-circuit checks such as “does this book answer this query at all”.
- `searchMatchRanges` builds merged, accent-safe ranges against original text for highlighting matched substrings.
- Series volume numbers are matched whole so that a query for volume 3 does not accidentally surface volumes 13, 23 and 30+.

```mermaid
flowchart TD
    Start(["searchLibrary(query, books)"]) --> Split["Split and fold query<br/>into non-empty words"]
    Split --> Empty{"Any words?"}
    Empty -->|No| ReturnNone["Return empty list"]
    Empty -->|Yes| FilterHidden["Skip hidden books"]
    FilterHidden --> MapBooks["Compute match tier for each book"]
    MapBooks --> TierCheck{"Any field answers?"}
    TierCheck -->|No| Discard["Drop book"]
    TierCheck -->|Yes| Rank["Rank by title prefix, title, series, author,<br/>or spread hit"]
    Rank --> SortTier["Sort by tier"]
    SortTier --> SortSeries["Then series key and index"]
    SortSeries --> SortTitle["Then title"]
    SortTitle --> SortId["Then stable id"]
    SortId --> ReturnResults["Return matched books"]
    ReturnNone --> End(["Function exit"])
    ReturnResults --> End
```

**Diagram sources **
- [LibrarySearch.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibrarySearch.kt#L1-L200)

**Section sources**
- [LibrarySearch.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibrarySearch.kt#L1-L200)

### `LibraryShelf`

`LibraryShelf` produces the mixed grid that puts series piles next to standalone books as if they were placed on one wooden shelf. It emits two entry kinds:

| Entry Kind | When Used | Stable Grid Key |
|---|---|---|
| `ShelfEntry.Pile` | Series containing more than one visible volume | `series:<key>` |
| `ShelfEntry.Single` | Books with no series, or whose series is too small to show | `book:<id>` |

`mixedShelf` assumes its inputs are already narrowed by filter and search logic. It avoids re-testing match conditions and instead merges ordered series piles with singles, applying sort once per entry and ordering by `(name, gridKey)` to preserve launch-to-launch stability. Sorting is consistent with the separate flat library sort, including RECENT's series-aware recent rule and SERIES' in-series ordering protection.

Series pile membership is decided using the same shrink rule that keeps a tiny group out of a dedicated plank: a single-volume group goes back to the `Other` bucket instead of becoming its own shelf.

**Section sources**
- [LibraryShelf.kt:1-182](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibraryShelf.kt#L1-L182)

### `LibrarySort`

`LibrarySort` supplies five named orders plus their normal and reversed direction:

| Sort Value | Primary Key | Secondary Tie-Breakers |
|---|---|---|
| `RECENT` | Recent rank, then recency timestamp | Name, book id |
| `TITLE` | Folded, article-stripped title | Book id |
| `AUTHOR` | Author name, unknown-author-last | Title, book id |
| `ADDED` | Added date, direction reversible | Title, book id |
| `SERIES` | Series name, ungrouped last | Series index then title |

Titles and authors are folded, lowercased and stripped of leading articles for English and French. RECENT also distinguishes “already opened or remotely tracked”, “local copy” and “remote-only” tiers so a book picked up elsewhere still rises appropriately.

**Section sources**
- [LibrarySort.kt:1-198](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibrarySort.kt#L1-L198)

### `LibraryLayout`

`LibraryLayout` carries the persistent look-and-feel of the library. Its most relevant members for this presentation layer are:

| Property | Role |
|---|---|
| `style` | `CLASSIC`, `HOME`, `SHELVES` or `LIST` |
| `scope` | Whether the full five-tab shell surrounds the library |
| `shelfGrouping` | What labels shelves in `SHELVES` mode |
| `shelfBackdrop`, `shelfBackdropUri`, `shelfTone` | Visual decorations unique to the shelve wall |
| `compactList`, `compactGrid` | Density switches for the corresponding styles |
| `tabs` | Derived convenience reading `scope` |
| `startOnHome`, `homeQuote`, `homeVocabulary` | Home-tab behaviour when tabs are enabled |

`LibraryStyle.HOME` is only offered when `LibraryScope.DETAILED` is active. When scope is `SIMPLE`, the home desk collapses into library overflow actions and does not become a separate top-level style.

Shelf labelling in `SHELVES` is expressed by `ShelfGrouping.SERIES`, `.AUTHOR` and `.STATUS`. A status label refers to a `LibraryFilterOption`, so moving from one shelf grouping to another does not mutate the underlying filter set.

Window width does not currently select a style enum at runtime; it selects the *implementation* chosen by the style plus the surrounding scope. Classic grid, list rows and shelve wall each implement responsive column counts and card sizing inside their style modules. `LibraryLayout.scope` additionally controls whether the bottom tab bar exists, which is what decides whether HOME is valid at all.

**Section sources**
- [LibraryLayout.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibraryLayout.kt#L1-L200)

## Architecture Overview

`LibraryViewModel` exposes one `state` flow built from roughly twenty input sources. The largest `combine` call pulls together book listings, continue-reading hints, catalog status, running downloads, the current account, refresh progress, app settings, read-at positions, progressions, uploads, refused upload metadata, catalog-partial dismissal tracking, browse servers, the temporary series-view flag, rated books, paused listening state and external sync activity. The search query, its active flag and prompt dismissals compose at the outer layer.

The recomputation order matters more than individual fields:

1. Remove duplicates and hidden books.
2. Separate on-shelf from archived books.
3. Build series collections.
4. Prune persisted filters to only those still meaningful.
5. Sort the filtered book list.
6. Apply `LibraryFilters.accepts`.
7. Optionally build `searchResults`.
8. Arrange series independently.
9. Narrow multi-volume series by filter coverage.
10. Mount `LibraryUiState`.

```mermaid
flowchart TD
    Inputs["Books<br/>Catalog status<br/>Account<br/>Settings<br/>Progress<br/>Downloads<br/>Uploads<br/>Search input<br/>Refresh"] --> Combine["Single combine block"]
    Combine --> Dedup["Deduplicate and hide"]
    Dedup --> Shelves["Build series groups"]
    Shelves --> PruneFilters["Prune stored filter options"]
    PruneFilters --> Sort["Sort all visible books"]
    Sort --> ApplyFilters["Apply LibraryFilters"]
    ApplyFilters --> SearchDecision{"Search active<br/>and non-blank?"}
    SearchDecision -->|Yes| LocalSearch["searchLibrary<br/>over the full collection"]
    SearchDecision -->|No| UseFiltered["Use filtered list"]
    LocalSearch --> ArrangeSeries["Arrange series<br/>for grid and tabs"]
    UseFiltered --> ArrangeSeries
    ArrangeSeries --> NarrowSeries["Keep series only if<br/>at least one volume passes filters"]
    NarrowSeries --> BuildState["Mount LibraryUiState"]
```

**Diagram sources **
- [LibraryViewModel.kt:978-1197](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/LibraryViewModel.kt#L978-L1197)

**Section sources**
- [LibraryViewModel.kt:978-1197](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/LibraryViewModel.kt#L978-L1197)

## Detailed Component Analysis

### View Model Composition and State Transitions

#### State transitions in the grid, list and shelve selection

The user-visible layout path has two layers:

- Persistent preference stored in `settings.libraryLayout.style` and carried as `LibraryUiState.layout`.
- Temporary view flag `_seriesView` written when the Series tab or a grouping switch opens grouped series.

The combined state flattens `_seriesView` only when `libraryLayout.tabs` is true. Turning off the tab bar clears the override automatically, preventing the Series view from leaking into simple-library mode.

```mermaid
stateDiagram-v2
    [*] --> GridReady
    GridReady --> ListReady : "Switch to list style"
    ListReady --> GridReady : "Switch back"
    GridReady --> ShelvesReady : "Select shelves style"
    ShelvesReady --> GridReady : "Change style"
    ShelvesReady --> SeriesOverride : "Enable series view"
    SeriesOverride --> ShelvesReady : "Disable series view"
    SeriesOverride --> GridReady : "Hide tab bar"
    GridReady --> Filtered : "Pick availability option"
    Filtered --> GridReady : "Clear filters"
    GridReady --> Searched : "Enter non-blank query"
    Searched --> GridReady : "Clear search"
    ShelvesReady --> Archived : "Open archive filter"
    Archived --> ShelvesReady : "Close archive"
```

The important invariant is that `_seriesView` is not stored inside the persisted `libraryLayout`. Changing grouping mode does not rewrite the saved preference unless persistence semantics explicitly decide to. This allows the series grouping to serve as a tab-level view while the user's own style setting remains stable.

#### Filter chain composition

A filter chain is composed in four stages:

1. Persisted filter options are copied into a fresh mutable set.
2. Options depending on connection state are removed when that state has changed — specifically `DOWNLOADED` and `NOT_DOWNLOADED` when no server is connected.
3. The `ARCHIVED` option is removed when nothing is actually archived, so restoring an archived state does not land the reader in an empty place.
4. Series grouping is disabled while viewing the archive even if it was previously saved.

The sorted book list is filtered immediately after filtering and before searching. Search then runs over the full book collection, not the filtered subset, so typing does not discard results that a previously applied filter would exclude.

#### Sort key composition

Sort keys are composed separately from filter choices. This prevents a change to filtering from resetting the sort preference unnecessarily, and keeps the expensive folding pass outside the frequently-changing filter predicate. Reversal is a second preference layered on top of the base sort key, again read from `appSettings`.

#### Search planning: local index versus remote capability

The current `searchLibrary` implementation performs a local scan over the supplied book list. It does not itself call remote APIs, so the planning decision lives around its invocation rather than inside it:

| Condition | Behaviour |
|---|---|
| Search inactive or query blank | No local search is performed. |
| Search active and non-blank | `searchLibrary` scans all non-hidden books from the live collection. |
| Remote catalog present | Network catalog operations remain available through the catalog service, but this view-model step does not issue catalog searches automatically. |

This means the library search is fast and deterministic, while deeper catalog-wide lookup stays under the control of the browsing or catalog subsystems that advertise the appropriate capability. If a future extension adds remote search, the correct extension point is the recomputation path that currently branches on `searchActive && query.isNotBlank()` and its associated `isSearchActive` / `searchResults` fields.

A practical implication for users: if the catalog server advertises advanced search but the user types only into the library search bar, the app will still find local-indexable fields instantly. Only when the app connects the search flow to the catalog API would results differ.

#### Fallback when no search capability is advertised

When no catalog or remote search capability is active, the local index remains the single fallback. This is intentional because:

- A search should always return predictable, client-side results.
- Network failures must not leave the search field permanently empty.
- Hidden and archived exclusion rules stay under the app's control rather than being delegated to a potentially unavailable endpoint.

The one case that requires care is when a user expects cross-server catalog search. The UI should distinguish “the index found nothing” from “nothing is searchable right now”. At present, absence is reported as an ordinary empty result, not as a capability error.

#### Shelf persistence across restarts and device updates

Shelf state is stored through `AppSettings` rather than `SavedStateHandle`. Relevant differences:

| Aspect | Where Stored | Survives Process Restart? | Crosses App Update? |
|---|---|---|---|
| Style, scope, grouping, compact modes | App settings | Yes | Yes, if schema compatibility is maintained |
| Active sort key and reversal | App settings | Yes | Yes, if compatible |
| Temporary series-view flag | `SavedStateHandle` | Only across recomposition within the process | No |
| Current filter selection | App settings | Yes | Yes, after pruned for current connection state |
| Refresh/dismissal history | App settings | Yes | Yes |

Pruning stored filters against current context is essential for cross-update safety. A saved `NOT_DOWNLOADED` filter is meaningless without a connected remote catalog, so it is dropped at state-composition time rather than left as a confusing permanent empty state.

A restored `ARCHIVED` filter is similarly validated by checking that the library still holds archived books. Without the check, restarting with the same settings would open the archive tab even when there is nothing there.

The view model's `SavedStateHandle` usage is deliberately narrow: it mainly preserves the series tab toggle while the app is alive and the navigation graph is rebuilt. That is a UI-state concern, not a user preference.

**Section sources**
- [LibraryViewModel.kt:850-1197](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/LibraryViewModel.kt#L850-L1197)
- [LibraryViewModel.kt:2278-2315](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/LibraryViewModel.kt#L2278-L2315)

### Concrete Examples

#### Applying a filter chain

A reader wants to see only downloaded books that have been started:

1. `downloading` or `not_downloaded` applies to `AVAILABILITY`.
2. `in_progress` applies to `READING`.
3. Because the groups differ, both are combined with AND.
4. Filtering removes books whose download state disagrees or whose progression is below `startedAfter(book.remotePageCount)`.
5. If no server is connected, `DOWNLOADED` and `NOT_DOWNLOADED` cannot be selected, so they are removed before the filter is applied.
6. Sorting happens before filtering, so the final list is already in position order.
7. If series grouping is on, multi-volume series survive as long as at least one surviving volume passes all filter checks.

#### Switching layout mid-session

Mid-session layout switching does not reset progress or filter state. It changes `LibraryUiState.layout` and triggers recomputation of `styleShelves` and `shelfEntries`:

- Grid mode uses `filteredBooks` directly.
- List mode reuses the same filtered collection and draws detail rows instead of cover cards.
- Shelves mode computes `shelvesOf(filteredBooks, grouping, shownSeries, stateOf)` plus `framedCovers` and per-series track lengths.
- Series mode forces `groupBySeries` only while the tab bar is visible.

Changing `compactGrid` or `compactList` affects layout density without rebuilding the underlying book sequence.

#### Entering a search term that resolves locally and then remotely

The simplest supported path is local scanning:

1. User types into the search bar.
2. `searchTerm` becomes the query source and `isSearchActive` becomes true.
3. The combined flow recomputes `searchResults` using `searchLibrary`.
4. `LibraryScreen` shows search results until the query becomes blank or inactive.

A remote-delegated path would add a catalog-search operation into the recomputation. It should follow this sequence rather than bypassing it:

1. Debounce the input so partial typing does not trigger every keystroke.
2. Run the cheap local index result immediately.
3. Send the normalized query to the catalog if its search capability is known.
4. Merge, deduplicate and re-rank catalog hits against local hits.
5. Keep `libraryIsEmpty` describing the empty library, not an empty remote search.
6. Report network failures as retryable search state rather than permanent emptiness.

#### Restoring shelf state after a configuration restore

After a configuration restore, the library:

1. Loads persisted filter options and sort preferences.
2. Builds a filtered book list.
3. Removes options no longer applicable to the active connection.
4. Disables grouping while viewing the archive.
5. Recomputes series grouping and grid entries.
6. Keeps `seriesView` false unless the app is in tabbed scope and the Series tab was mounted.

If a restore brings settings from a newer version that references categories, layouts or server options the current code does not yet understand, the `fromId` helpers fall back to their documented defaults rather than crashing.

**Section sources**
- [LibraryViewModel.kt:850-1197](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/LibraryViewModel.kt#L850-L1197)
- [LibraryFilters.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibraryFilters.kt#L1-L200)
- [LibraryShelf.kt:1-182](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibraryShelf.kt#L1-L182)

### Interaction Flow

```mermaid
sequenceDiagram
    participant User as "Reader"
    participant Screen as "LibraryScreen"
    participant VM as "LibraryViewModel"
    participant Filters as "LibraryFilters"
    participant Search as "LibrarySearch"
    participant Shelf as "LibraryShelf"
    participant Settings as "App Settings"

    User->>Screen: Change sort or pick a filter
    Screen->>VM: Emit configuration command
    VM->>Settings: Write new preference
    VM->>Settings: Observe updated settings
    VM->>Filters: Compute accepts against Book + progression + override
    Filters-->>VM: True or False
    VM->>Search: searchLibrary(full book list, query)
    Search-->>VM: Matched books
    VM->>Shelf: mixedShelf(filtered, series, sort, reversed)
    Shelf-->>VM: ShelfEntry list
    VM-->>Screen: New LibraryUiState
    Screen->>Screen: Redraw selected style
```

**Diagram sources **
- [LibraryViewModel.kt:978-1197](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/LibraryViewModel.kt#L978-L1197)
- [LibrarySearch.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibrarySearch.kt#L1-L200)
- [LibraryShelf.kt:1-182](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibraryShelf.kt#L1-L182)

### Book Details Route Launch

ADR-0016 decides that a book's details are a full screen pushed onto `MainActivity`'s back stack rather than another item in a growing actions sheet. The route is launched wherever the existing actions sheet already opens, primarily from the library and series screens. From there, reading stats push further into the same navigation stack, so Back returns to the details view rather than escaping directly into the reader.

The ADR also sets the content contract: metadata is read-only, absent fields are omitted, sections with no data are skipped, and expensive hash computation is deferred until sync requires it. Reading status links away rather than repeating charts, because the moment it needs charts it belongs to the dedicated stats screen.

The library delegates that navigation through callbacks such as `onOpenBookDetails` or `onEditBookDetails`, passing the chosen `Book`. The screen receives the callback and hands it to its host, which owns the routing table and can then push `Route.BookDetails(...)` into the back stack.

```mermaid
sequenceDiagram
    participant Reader as "Reader"
    participant Library as "LibraryActionsSheet"
    participant Screen as "LibraryScreen"
    participant Host as "Navigation Host"
    participant Router as "Router"
    participant DetailVM as "BookDetailsViewModel"

    Reader->>Library: Tap book details row
    Library->>Screen: onOpenBookDetails(book)
    Screen->>Host: Navigate to book details
    Host->>Router: Push Route.BookDetails
    Router->>DetailVM: Create instance
    DetailVM-->>Screen: Loading, Ready or Gone
    Screen-->>Reader: Metadata screen
    Reader->>DetailVM: Open reading stats
    DetailVM-->>Router: Push Route.BookStats
    Reader->>Router: Press Back
    Router-->>Screen: Show details again
```

**Diagram sources **
- [0016-book-details.md:120-164](file://docs/adr/0016-book-details.md#L120-L164)
- [LibraryScreen.kt:200-260](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/LibraryScreen.kt#L200-L260)

### Free Starter Catalog Integration

ADR-0033 is marked superseded. Its historical design proposed a fourth onboarding card that connected Project Gutenberg anonymously and shelved curated free books. The current design keeps the idea simpler: starting with free books opens Project Gutenberg as a saved browse catalog under Remote libraries, letting the reader pick a language and shelf and then download individual books.

Important legacy interactions:

- On first start, an old main library configured as the former starter catalog is converted into the saved Gutenberg catalog.
- Downloaded books keep their copies; undownloaded ones are dropped from the old shelf.
- The `starter_catalog_progress` table and `remote_server.shelf_limit` column are preserved only for conversion purposes.
- Startup reads `shelf_limit` to recognise an old shelf.
- A catalog refresh before the conversion leaves the shelf untouched while the legacy column is set.
- Forgetting an account deletes its `starter_catalog_progress` rows.
- Nothing sets `shelf_limit` or adds progress rows anymore.

For a library presentation consumer, the practical consequence is that a newly connected remote browse catalog can appear beside regular local libraries. When the reader picks a category, `OpdsScope.fingerprint` includes both path and query, so categories live in their own book URL namespace. Picking a different category retires the previous category’s undownloaded rows rather than sharing them.

Because the card only appears on an empty library with no server, the choice is effectively irrevocable through that card: later changes go through the address editor, which documents the cost of disconnecting a catalog.

```mermaid
flowchart TD
    Empty["Empty library<br/>no server"] --> Card["Start with free books card"]
    Card --> Language["Choose language"]
    Language --> Catalog["Connect saved Gutenberg catalog"]
    Catalog --> Shelf["Choose curated shelf"]
    Shelf --> Limit["Cap walks by requested size"]
    Limit --> Browse["Browse OPDS feeds"]
    Browse --> Download["Download single books"]
    Download --> Library["Books appear in the library"]
    Note["Category = different account<br/>with its own book URL namespace"]
```

**Diagram sources **
- [0033-a-shelf-of-free-books-to-start-with.md:1-120](file://docs/adr/0033-a-shelf-of-free-books-to-start-with.md#L1-L120)

**Section sources**
- [0033-a-shelf-of-free-books-to-start-with.md:1-120](file://docs/adr/0033-a-shelf-of-free-books-to-start-with.md#L1-L120)
- [LibraryViewModel.kt:241-584](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/LibraryViewModel.kt#L241-L584)

## Dependency Analysis

The library layer depends on three broad categories of collaborators:

| Dependency Type | Examples | Why It Matters |
|---|---|---|
| Data sources | Local library repository, catalog repositories, progress DAOs, download progress stream | Drive the book collections that all downstream transforms depend upon |
| Settings and persistence | `AppSettings`, `SavedStateHandle` | Decide what survives restarts, updates and process recreation |
| Remote routers | `RemoteRouter`, `ServerKind` | Determine what the UI can ask a connection to do without hard-coding server families |

```mermaid
graph LR
    LocalLib["Local Library Repository"] --> State["LibraryViewModel.state"]
    CatalogRepo["Remote Catalog Repository"] --> State
    ProgressDao["Progress DAO"] --> State
    Downloads["Download Progress"] --> State
    Account["Remote Account"] --> State
    Settings["App Settings"] --> State
    Refusals["Refused Uploads"] --> State
    State --> Ui["LibraryUiState"]
    Ui --> Screen["LibraryScreen"]
    Screen --> Styles["Style Implementations"]
```

**Diagram sources **
- [LibraryViewModel.kt:978-1197](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/LibraryViewModel.kt#L978-L1197)
- [LibraryScreen.kt:200-260](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/LibraryScreen.kt#L200-L260)

There is no direct circular dependency among the domain classes: `LibraryFilters`, `LibrarySearch`, `LibraryShelf` and `LibrarySort` import only `Book` and shared helper types. `LibraryViewModel` imports all four. `LibraryScreen` imports none of the domain transformer packages directly beyond the public shape needed by style modules, keeping the data plane free of UI coupling.

One subtle coupling deserves review: `LibraryFilters` and `LibraryShelf` both depend on reading state through `shelfStateFor`, `recentRank` and related functions. They therefore implicitly require a notion of progression and finished overrides even though neither manages persistence. Changes to `FinishedOverride` or `BookReadAt` should therefore consider impact on these transformations as well as on the DAO and UI layers.

**Section sources**
- [LibraryViewModel.kt:978-1197](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/LibraryViewModel.kt#L978-L1197)
- [LibraryFilters.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibraryFilters.kt#L1-L200)
- [LibraryShelf.kt:1-182](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibraryShelf.kt#L1-L182)

## Performance Considerations

Several parts of this layer are explicitly designed around large libraries:

- `sortKey` folds a title or author once instead of recomputing it per comparison.
- `FiledBook` and `FiledEntry` cache folding results so a comparator does not rescan every string on every comparison.
- `recentRank` and `recentAt` avoid repeatedly walking series volumes by caching rank and timestamp on the filed entry.
- `SearchHit` stores the precomputed tier, so ranking sorts once instead of recomputing string comparisons per comparison.
- `FoldedText` tracks source character indices so accent-safe highlight ranges cannot drift when combining marks reduce string length.
- Large library tests exist for file indexing, fingerprint stores and cover sampling, indicating that repeated full-file reads are a known sensitivity area.
- The ADR documenting book details explicitly refuses to compute hashes while displaying metadata, deferring full-document reads until sync needs them.

Recommended scaling practices:

1. Never recompute heavy string folds inside comparators.
2. Prefer precomputed ranked entries for RECENT ordering.
3. Keep search input debounced when extending it with remote requests.
4. Avoid rebuilding series collections for every keystroke; run the local search over the cached book list and let the series arrangement flow react only to real book-list changes.
5. Treat a missing catalog connection as a signal that remote search cannot be used rather than triggering a failed remote request.
6. Use distinct empty messages for “local index found nothing” and “remote search is unavailable”.
7. Cap batched catalog loads early, as the superseded ADR demonstrates with a 200-book ceiling that respects Gutenberg's per-book feed cost.
8. Preserve stable keys across list mutations so Android grids and lazy lists do not scroll unpredictably while typing or refreshing.

## Troubleshooting Guide

### Filters do not persist

Symptoms: reopening the app restores filters that should have been saved, or reconnecting a server makes them disappear unexpectedly.

Likely causes:

- `DOWNLOADED` or `NOT_DOWNLOADED` is removed when no server is connected, because the question has no meaning without a catalog.
- `ARCHIVED` is removed when the library holds no archived books, to avoid trapping the reader in an empty archive view.
- Series grouping is disabled while viewing the archive, because grouping only makes sense for visible series.
- Stored options may come from an older schema and fall back to a safe default through `fromId`.

Resolution: confirm the active connection matches the expectation behind the filter, confirm the archive actually contains books, and inspect the pruned filter set reconstructed during state composition rather than assuming the persisted string is used verbatim.

### Results become empty after changing the sort key

Symptoms: changing the sort key temporarily hides books the user believes should still be there.

Checks:

1. Confirm the sort key is stored separately from filter options.
2. Confirm reverse direction is layered on top of the base sort.
3. Verify that `LIBRARY_FILTER_GROUP.AVAILABILITY` and `PERSONAL` still apply after sorting.
4. Check whether series grouping collapsed a visible book into its pile.
5. Ensure hidden books did not enter the list through another path — they are excluded before filtering and search.
6. Remember that search is a separate list. If results disappeared after typing, verify `isSearchActive` is not blocking the normal filtered view.

### Search returns no matches

Most often this is not a bug but a constraint of the current implementation:

- Blank queries return no search results.
- Hidden books are excluded by definition.
- Volume-number queries match the exact integer, not as a substring.
- The current search is local index scanning; it does not automatically query a remote catalog.
- A connected catalog with search capability is not necessarily wired into the library search path.

If remote search is expected, add a capability check and a user-facing distinction between empty local results and unavailable remote search. Otherwise, clarify that the field searches what is already indexed on the device.

### Performance problems scanning large catalogs

Symptoms: slow startup, sluggish typing, delayed shelf redraws, excessive network requests or memory pressure with thousands of books.

Likely causes and mitigations:

| Cause | Mitigation |
|---|---|
| Full catalog walk per query | Debounce input and cache book lists before filtering/searching |
| Repeated folding per comparison | Cache folded keys in `FiledBook` or `FiledEntry` |
| Expensive per-row hash computation | Defer fingerprint work until sync requests it |
| Rebuilding series piles for every keystroke | Run search over existing books and let series arrange downstream |
| Catalog feeds listing one book per entry | Respect a capped walk budget and queue retryable feeds only |
| Series pile recomputation touching every volume | Cache recent rank and added time for piles |
| Navigation creating many temporary states | Use `SavedStateHandle` only for transient UI toggles, not for large collections |

**Section sources**
- [LibraryFilters.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibraryFilters.kt#L1-L200)
- [LibrarySort.kt:1-198](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibrarySort.kt#L1-L198)
- [LibrarySearch.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibrarySearch.kt#L1-L200)
- [0033-a-shelf-of-free-books-to-start-with.md:1-120](file://docs/adr/0033-a-shelf-of-free-books-to-start-with.md#L1-L120)

## Conclusion

The library presentation layer separates cleanly between immutable transformation logic and stateful composition. Domain classes decide what qualifies as filtered, searched, sorted or shelved; `LibraryViewModel` decides when those results should be recomputed and which combination survives restarts.

The most valuable architectural properties are:

- One observable state output keeps every style module consistent.
- Filter groups combine logically while within-group options combine as alternatives.
- Series grouping is view-mode, not filter, preserving the reader's narrowing across style switches.
- Search plans locally first, leaving remote delegation for explicit capability-driven extensions.
- Shelf state lives in durable settings except for the Series tab override, which deliberately stays transient across UI process recreation.
- Legacy features such as the starter free catalog are retained as converted records and backward-compatible columns, while the on-screen interaction moves to standard browse catalogs.
- Layout configuration drives rendering strategy without mutating the underlying book collection.

Future extensions should extend the recomputation branch around search activation rather than replacing the local index, keep filter pruning conservative during configuration restoration, and clearly separate three distinct emptiness conditions: no books at all, no search matches and no remote search capability.