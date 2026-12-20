# Search

<cite>
**Referenced Files in This Document**
- [SearchScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/search/SearchScreen.kt)
- [ReaderViewModel.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt)
- [ReaderScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt)
- [ROADMAP.md](file://docs/ROADMAP.md)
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

In-book search lets a reader locate occurrences of a query inside the currently opened publication and jump to them without leaving reading mode. The implementation is deliberately incremental: as the underlying iterator yields page-sized results, the user sees matches improve rather than waiting for an opaque “searching” phase to finish at the end of a large book.

The screen owns query input, result listing, and match highlighting. The view model owns the search lifecycle, the hit buffer, and the hard cap that prevents a full-text scan from consuming unbounded memory or hanging interaction. Reader integration keeps the search scoped to one published book instance, so clearing it does not leak state into other books through unrelated progress data.

The documented behavior here reflects the actual code paths: `SearchState`, the streaming search loop, `MAX_SEARCH_HITS = 500`, truncation signaling, sentence-scoped hit snippets, and the navigator jump triggered when a hit is chosen. The roadmap entry for “Admit the search cap” remains relevant because it records the deliberate choice to stop early and explains where that decision lives; improving its user-facing message is tracked separately.

**Section sources**
- [SearchScreen.kt:75-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/search/SearchScreen.kt#L75-L200)
- [ReaderViewModel.kt:2970-3040](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L2970-L3040)

## Project Structure

| File | Responsibility |
| --- | --- |
| `app/src/main/kotlin/com/chmouel/liseur/reader/search/SearchScreen.kt` | Query field, predictive back handling, hit list, truncated-count message, per-hit sentence snippet, and highlight drawing parameters. |
| `app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt` | `SearchState`, streaming search execution, hit accumulation, the `MAX_SEARCH_HITS` constant, and `clearSearch()`. |
| `app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt` | Reader chrome search entry point, side-pane embedding of `SearchScreen`, navigation action bundle, and decoration drawing for the selected hit. |
| `docs/ROADMAP.md` | Roadmap entries including “Admit the search cap”, which documents the current hard limit and its visibility problem. |

```mermaid
graph TB
    Reader["ReaderScreen<br/>opens search overlay"]
    Screen["SearchScreen<br/>query + hits UI"]
    ViewModel["ReaderViewModel<br/>SearchState + search()"]
    Publication["Publication.search()<br/>Readium iterator"]
    Navigator["Navigator<br/>locate(hit)"]

    Reader --> Screen
    Screen --> ViewModel
    ViewModel --> Publication
    Screen -->|onHitSelected(locator)| Reader
    Reader --> Navigator
    Navigator -->|navigateLater(hit)| Navigator
```

**Diagram sources**
- [ReaderScreen.kt:6825-6880](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L6825-L6880)
- [SearchScreen.kt:75-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/search/SearchScreen.kt#L75-L200)
- [ReaderViewModel.kt:2998-3040](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L2998-L3040)

**Section sources**
- [SearchScreen.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/search/SearchScreen.kt#L1-L200)
- [ReaderViewModel.kt:2970-3040](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L2970-L3040)
- [ReaderScreen.kt:6825-6880](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L6825-L6880)

## Core Components

### SearchState lifecycle

`SearchState` has four shapes, each carrying the latest query string so the screen can always report about the intended term even before results arrive:

| State | When it is produced | Visible consequence |
| --- | --- | --- |
| `Idle` | Initial value, empty trimmed input, `clearSearch()`, or query unchanged after trimming. | Prompt text; no results shown. |
| `Running(query, hits)` | First iteration step and every successful `iterator.next()` before the cap is reached. | Busy indicator plus progressively growing hit list. |
| `Done(query, hits, truncated)` | Iterator drains normally or the hit cap is met. | Exact count or capped count, followed by listed hits. |
| `Failure(message, query)` | Publication exposes no search service, or `iterator.next()` fails with an exception. | Single failure message tied to the query. |

The public `search()` method cancels any outstanding search job before starting, trims whitespace, returns immediately to `Idle` for blank input, checks that the publication provides a search service, and then streams hits one page at a time. Each yielded page is appended until either the cap is satisfied — producing `Done` with `truncated = true` and only the first `MAX_SEARCH_HITS` elements — or the iterator is exhausted, which produces an unconstrained `Done`. A `finally` block closes the iterator regardless of normal completion, early termination at the cap, or transient failure.

This design guarantees two properties important for reader UX: the first useful hit appears as soon as the iterator returns it, and no partially consumed iterator is left attached to the stream after an early stop.

**Section sources**
- [ReaderViewModel.kt:2970-3040](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L2970-L3040)

### Hit snapshotting through `forQuery`

`SearchState.forQuery(query)` avoids rebuilding work when the typed text has not changed. It compares the stored query against the trimmed current input; if they are equal it returns the existing `SearchState`, otherwise it resets to `Idle`. `SearchScreen` calls this on every composition so the same object identity is preserved during typing and revalidation becomes simple equality.

Because the comparison uses trimmed strings, trailing whitespace entered while typing will reset the running state — this is intentional: it forces a fresh run when the effective query changes but also means the terminal whitespace itself is discarded from the persisted query.

**Section sources**
- [SearchScreen.kt:380-391](file://app/src/main/kotlin/com/chmouel/liseur/reader/search/SearchScreen.kt#L380-L391)
- [ReaderViewModel.kt:2984-2987](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L2984-L2987)

### Maximum hit count

`MAX_SEARCH_HITS` is defined alongside the search constants in `ReaderViewModel` with a value of `500`. The guard is checked immediately after appending each page’s locators, so the buffer never exceeds the configured size and the final `hits.take(MAX_SEARCH_HITS)` ensures the submitted `Done` state cannot exceed it even if `page.locators` contains more than one remaining locator batch.

The constant should remain near the search implementation so that tests and maintainers can locate the capacity decision without scanning the entire view model.

| Limit | Value | Where enforced | User signal |
| --- | --- | --- | --- |
| Hard hit cap | `500` | Immediately after accumulating each page’s locators | Result count uses the capped plural string and includes a special “capped” marker. |
| Per-hit context length | `BEFORE_CHARS = 40`, `AFTER_CHARS = 90` | `tail(max)` and `head(max)` | Snippet omits surrounding newline characters and adds ellipsis around clipped edges. |

**Section sources**
- [ReaderViewModel.kt:3020-3032](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L3020-L3032)
- [ReaderViewModel.kt:3805](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L3805)
- [SearchScreen.kt:333-377](file://app/src/main/kotlin/com/chmouel/liseur/reader/search/SearchScreen.kt#L333-L377)

## Architecture Overview

```mermaid
sequenceDiagram
    participant Reader as "ReaderScreen"
    participant Screen as "SearchScreen"
    participant VM as "ReaderViewModel"
    participant Pub as "Publication.search()"
    participant Nav as "Navigator"

    Reader->>Screen: open(searchFor = initial query)
    Screen->>VM: search(trimmed query)
    VM->>Pub: create search iterator
    Pub-->>VM: iterator or null
    alt no search service
        VM->>Screen: Failure(state)
    else iterator available
        VM->>Screen: Running(query, early hits)
        loop page yield
            Pub-->>VM: Locator page
            alt hits reached MAX_SEARCH_HITS
                VM->>Screen: Done(truncated = true)
            else not yet at cap
                VM->>Screen: Running(query, extended hits)
            end
        end
        Pub-->>VM: iterator exhaustion
        VM->>Screen: Done(truncated = false)
    end
    Screen->>Reader: onHitSelected(locator)
    Reader->>Nav: navigateLater(locator)
    Nav-->>Reader: jump completes
```

**Diagram sources**
- [SearchScreen.kt:75-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/search/SearchScreen.kt#L75-L200)
- [ReaderViewModel.kt:2998-3040](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L2998-L3040)
- [ReaderScreen.kt:6825-6880](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L6825-L6880)

## Detailed Component Analysis

### Search input and submission

`SearchScreen` composes a transparent `TextField` over the app bar with the search hint placeholder, single-line editing, and `ImeAction.Search`. Submitting presses the explicit search icon when the field is non-blank, and the IME search action invokes the same callback. Predictive back is wired so returning gestures dismiss the screen unless cancellation breaks out of the flow.

An initial empty query focuses the field instead of searching; a non-empty initial query triggers `onSearch(initialQuery)` directly. Because `onSearch` delegates to `ReaderViewModel.search()`, the actual iterator creation happens off the composition thread inside the view model coroutine scope.

```mermaid
flowchart TD
    Start(["Open search screen"]) --> HasInitial{"initialQuery blank?"}
    HasInitial -->|"Yes"| Focus["Focus text field"]
    HasInitial -->|"No"| RunInitial["Call search(initialQuery)"]
    Focus --> UserInput["User types and submits"]
    RunInitial --> Trim["Trim input"]
    UserInput --> Trim
    Trim --> Empty{"trimmed empty?"}
    Empty -->|"Yes"| Idle["SearchState.Idle"]
    Empty -->|"No"| CheckPublication{"publication exists?"}
    CheckPublication -->|"No"| Noop["Return without changing state"]
    CheckPublication -->|"Yes"| Running["SearchState.Running(query, [])"]
    Running --> Iterate["Read iterator.pages()"]
    Iterate --> More{"More locators?"}
    More -->|"Yes"| Accumulate["Append to hits"]
    Accumulate --> Capped{"hits >= 500?"}
    Capped -->|"Yes"| DoneCapped["SearchState.Done(truncated = true)"]
    Capped -->|"No"| UpdateRunning["SearchState.Running(current hits)"]
    More -->|"No"| DoneAll["SearchState.Done(truncated = false)"]
    DoneCapped --> End(["UI shows limited result count"])
    DoneAll --> End
    Idle --> End
    Noop --> End
```

**Diagram sources**
- [SearchScreen.kt:105-170](file://app/src/main/kotlin/com/chmouel/liseur/reader/search/SearchScreen.kt#L105-L170)
- [ReaderViewModel.kt:2998-3040](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L2998-L3040)

**Section sources**
- [SearchScreen.kt:105-170](file://app/src/main/kotlin/com/chmouel/liseur/reader/search/SearchScreen.kt#L105-L170)

### Result display and match highlighting

Each result is a `Locator` returned by the publication search service, and the screen renders a short contextual paragraph around it rather than a bare chapter heading. The visible snippet is assembled from `hit.text.before`, `hit.text.highlight`, and `hit.text.after`; the matched fragment is drawn in bold while the surrounding context retains normal weight. Before-context text is taken from its end using `tail(BEFORE_CHARS)` and after-context text from its start using `head(AFTER_CHARS)`. Both helpers normalize embedded newlines, collapse line boundaries into spaces, and insert ellipses when clipping occurs.

The headline text above the lazy list shows either the exact pluralized count or the capped form. The capped branch deliberately states that the list was stopped early, because a long common term could exhaust the buffer before the document ends.

A stable key composed from the hit’s href, progression id, position, highlighted text, and pre-sentence length avoids unnecessary recomposition of identical LOCATOR instances when the list is rebuilt.

| Snippet element | Source | Rendering rule |
| --- | --- | --- |
| Context before match | `hit.text.before` | Trims trailing lines, replaces newlines, takes up to 40 characters from the tail, preserves leading space boundary. |
| Matched segment | `hit.text.highlight` | Bold span only; may be empty when only surrounding text survived extraction. |
| Context after match | `hit.text.after` | Trims leading lines, replaces newlines, takes up to 90 characters from the head, preserves trailing space boundary. |
| Chapter or title row | `hit.title` | Optional, single-line, faded label; omitted entirely when blank. |

**Section sources**
- [SearchScreen.kt:333-377](file://app/src/main/kotlin/com/chmouel/liseur/reader/search/SearchScreen.kt#L333-L377)
- [SearchScreen.kt:379-392](file://app/src/main/kotlin/com/chmouel/liseur/reader/search/SearchScreen.kt#L379-L392)

### Jumping between hits

Choosing a hit sets three things in order: the local `searchFor` overlay flag is cleared, the chosen `Locator` is stored as `searchHit`, chrome visibility is turned off, `onProgressAction.onJump()` is invoked, and finally `navigateLater(hit, NavigatorPositionEvent.LOCAL_JUMP)` queues the navigator movement. Clearing the overlay first matters because the overlay sits above the reading surface; keeping it open while moving would obscure the destination page momentarily.

The active hit is later passed into `ReaderHighlights`, which draws decorations under its own named group. The group name is separated from regular highlights and annotations so that a jump target can be styled without conflicting with user-created marks.

```mermaid
sequenceDiagram
    participant User as "Reader tap"
    participant Row as "SearchHitRow"
    participant Screen as "SearchScreen"
    participant Reader as "ReaderScreen"
    participant Nav as "Navigator"

    User->>Row: select hit
    Row->>Screen: onClick(hit)
    Screen->>Reader: onHitSelected(locator)
    Reader->>Reader: searchFor = null
    Reader->>Reader: searchHit = hit
    Reader->>Reader: chromeVisible = false
    Reader->>Reader: onProgressAction.onJump()
    Reader->>Nav: navigateLater(hit, LOCAL_JUMP)
    Nav-->>Reader: current page updated
```

**Diagram sources**
- [SearchScreen.kt:75-110](file://app/src/main/kotlin/com/chmouel/liseur/reader/search/SearchScreen.kt#L75-L110)
- [ReaderScreen.kt:6825-6880](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L6825-L6880)
- [ReaderScreen.kt:7270-7295](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L7270-L7295)

**Section sources**
- [ReaderScreen.kt:6825-6880](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L6825-L6880)
- [ReaderScreen.kt:7270-7295](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L7270-L7295)

### Integration with reader state and progress

The search overlay is owned by `ReaderScreen` as a conditional pane, not a separate activity. Its `state` comes from the view model’s public `search: StateFlow<SearchState>` observation, and its navigation actions come from a dedicated action bundle. Closing the overlay runs `closeSearch`, which clears both the overlay flag and the stored hit, then calls `onSearchAction.clear()`. That last call propagates `clearSearch()` down to `ReaderViewModel`, cancelling the search job and resetting the shared `MutableStateFlow` to `Idle`.

Because the overlay consumes the shared search flow scoped to the current reader session, a different book instance holding its own `ReaderViewModel` carries its own search history. Moving forward through the reader does not automatically change the search results; only closing the overlay or invoking a new search explicitly refreshes state. When the user chooses a hit, the selection and navigator jump update the active progress independently, so the next open of the search screen again reflects whatever state the reader holds at that moment.

The reader highlights composable receives the `searchHit` directly, so navigating away leaves the decoration available for redraw on the target page. Any subsequent search starts a new `searchJob`, cancelling the previous one before the publication iterator advances further.

```mermaid
stateDiagram-v2
    [*] --> Idle
    Idle --> Running : "non-blank query submitted"
    Running --> Running : "more iterator pages"
    Running --> Done : "iterator finished"
    Running --> Done : "reached 500 hits"
    Running --> Failure : "iterator error"
    Idle --> Failure : "no search service found"
    Done --> Idle : "clearSearch or new search"
    Failure --> Idle : "clearSearch or new search"
    Done --> Running : "new query differing after trim"
    Failure --> Running : "retry with new query"
```

**Diagram sources**
- [ReaderViewModel.kt:2970-3040](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L2970-L3040)
- [SearchScreen.kt:105-170](file://app/src/main/kotlin/com/chmouel/liseur/reader/search/SearchScreen.kt#L105-L170)
- [ReaderScreen.kt:6825-6880](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L6825-L6880)

**Section sources**
- [ReaderViewModel.kt:2984-3040](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L2984-L3040)
- [ReaderScreen.kt:6825-6880](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L6825-L6880)

## Dependency Analysis

```mermaid
graph LR
    ReaderScreen["ReaderScreen.kt"]
    SearchScreen["SearchScreen.kt"]
    ReaderViewModel["ReaderViewModel.kt"]
    R2Publications["org.readium.r2.shared.publication.services.search.search"]
    Locator["org.readium.r2.shared.publication.Locator"]

    ReaderScreen --> SearchScreen
    SearchScreen --> ReaderViewModel
    ReaderViewModel --> R2Publications
    SearchScreen --> Locator
    ReaderViewModel --> Locator
```

**Diagram sources**
- [ReaderScreen.kt:313](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L313)
- [SearchScreen.kt:47](file://app/src/main/kotlin/com/chmouel/liseur/reader/search/SearchScreen.kt#L47)
- [ReaderViewModel.kt:2998-3032](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L2998-L3032)

There is a directed dependency from the UI layer into the view model and from both into the Readium publication API. The view model owns all mutable search state, so there is no second write path outside it. `SearchScreen` depends only on the immutable state snapshots exposed by `StateFlow`, which limits how far downstream mutation can leak. The one coupling worth monitoring is the direct reference to `Locator.hitKey()` extension from `SearchScreen`; adding fields to the locator representation requires updating both the producer and consumer of the computed identifier.

The search feature does not reach directly into library-level metadata repositories; it acts on an already-opened `Publication`. Scoping is therefore achieved implicitly through the per-session `ReaderViewModel` rather than an explicit book-id parameter on the search function.

**Section sources**
- [SearchScreen.kt:379-392](file://app/src/main/kotlin/com/chmouel/liseur/reader/search/SearchScreen.kt#L379-L392)
- [ReaderViewModel.kt:2998-3040](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L2998-L3040)

## Performance Considerations

A full-document search is fundamentally a linear scan over the publication’s searchable content. Several structural characteristics affect responsiveness:

| Characteristic | Current behavior | Practical implication |
| --- | --- | --- |
| Incremental result delivery | `Running` is emitted after each page iteration | Early hits are usable before long publications complete. |
| Unbounded buffer risk | Explicit check at `>= MAX_SEARCH_HITS` | Prevents uncontrolled growth when a common term matches nearly every page. |
| Final truncation copy | `hits.take(MAX_SEARCH_HITS)` | Limits delivered payload despite early exit, but still copies the first slice. |
| Page-by-page accumulation | Appending `page.locators` | Each append shifts references; the hit list grows monotonically until completion. |
| Iterator ownership | Closed in `finally` | Avoids holding an ongoing stream open after `clearSearch()` or truncation. |
| Composable keying | `"$href\|...|${text.highlight}|${text.before?.length}"` | Reuses item slots across searches when the underlying locator identity repeats. |
| Query normalization | `query.trim()` used everywhere | Prevents repeated work on trailing whitespace while discarding the trimmed version from storage. |

Recommended adjustments, in increasing cost order, are: introduce a debounced prefix query for future interactive refinement, replace the accumulated mutable list with a lazily materialized sequence once the cap is confirmed, cache stable locator snapshots, and surface an explicit progress estimate only after the publication has reported meaningful scan coverage. None of these changes should alter the externally observable transition ordering already described, since the state machine is the contract most downstream code depends upon.

[No sources needed since this section provides general guidance grounded in previously analyzed files]

## Troubleshooting Guide

### Search shows only “search_prompt” and no hits

This is the expected initial shape. `SearchState.Idle` displays the prompt; submit a non-blank query to move to `Running`, and then either `Done` or `Failure`. If the field is focused but nothing happens, confirm that the IME search action or the trailing icon actually reaches `onSearch`, whose argument is delegated straight to `ReaderViewModel.search()`.

### Results appear but the counter stops below the real occurrence count

The hard cap is the likely cause. Common words in very large books can hit `MAX_SEARCH_HITS = 500` mid-scan, producing `Done` with `truncated = true`. The counter switches to the capped string in that case. See the roadmap entry noting that the application should explicitly admit the cap at the end of results.

### Search fails immediately

`Failure` is produced when the publication does not expose a search service, or when a page iteration throws. The current message string is left empty in the no-service path, which makes failure harder to distinguish at the UI layer. Tests should verify the `message` value for genuine failures versus the empty sentinel used when the operation cannot begin.

### Highlighted word does not look prominent

The match span is inserted as a bold style around `hit.text.highlight`. If the surrounding text dominates visually, increase the emphasis only within `SearchHitRow`’s annotated string builder. Do not widen `BEFORE_CHARS` or `AFTER_CHARS` purely to make the match stand out; those widths control sentence framing, not match prominence.

### Navigating to a hit lands somewhere unexpected

Confirm that the `Locator.href` and progression identify the correct resource. The stable hit key mixes href, progression, position, highlighted text, and before-length; changing only the presentation of a hit without preserving these parts can break list reuse across queries. Also verify that the target reader session still holds the publication instance used to produce the iterator.

### Searching a different book does not carry over previous hits

That is correct by design: each `ReaderViewModel` maintains its own `MutableStateFlow` and `_searchJob`. Only explicit `clearSearch()` transitions back to `Idle` and cancels the background work.

**Section sources**
- [ReaderViewModel.kt:2970-3040](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L2970-L3040)
- [ReaderViewModel.kt:3805](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L3805)
- [SearchScreen.kt:333-392](file://app/src/main/kotlin/com/chmouel/liseur/reader/search/SearchScreen.kt#L333-L392)

## Conclusion

In-book search is split cleanly between a presentational screen and a stateful view model backed by the publication’s iterator. The view model owns the streaming process, its lifecycle, the hit buffer, and the constant governing result volume; the screen converts each snapshot into progressive feedback and safe navigation. Truncation is signaled explicitly rather than hidden, and hit snippets preserve enough surrounding prose to distinguish closely spaced matches without requiring the user to land directly on the page first.

The most consequential limitation remains the fixed hit ceiling. For dictionaries, omnibus volumes, and heavily cross-referenced documents, the difference between zero matches and exactly 500 can misrepresent completeness. Maintainers tracking improvements should follow the “Admit the search cap” roadmap entry and keep its location comment synchronized with the constant and the truncation path it guards. Future enhancements should extend the user-visible story without weakening the iterator cleanup, truncation invariant, or the externally observable `SearchState` transitions that other components rely on.

**Section sources**
- [ReaderViewModel.kt:2970-3040](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L2970-L3040)
- [SearchScreen.kt:333-377](file://app/src/main/kotlin/com/chmouel/liseur/reader/search/SearchScreen.kt#L333-L377)
- [ROADMAP.md:47-59](file://docs/ROADMAP.md#L47-L59)