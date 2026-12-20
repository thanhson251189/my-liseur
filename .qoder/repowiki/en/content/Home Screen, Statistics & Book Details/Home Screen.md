# Home Screen

<cite>
**Referenced Files in This Document**
- [MainActivity.kt](file://app/src/main/kotlin/com/chmouel/liseur/MainActivity.kt)
- [LibraryScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/LibraryScreen.kt)
- [HomeLibrary.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/styles/HomeLibrary.kt)
- [LibraryViewModel.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/LibraryViewModel.kt)
- [HomeQuotes.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/HomeQuotes.kt)
- [MemorableLines.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/quotes/MemorableLines.kt)
- [DailyQuote.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/quotes/DailyQuote.kt)
- [LibraryLayout.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibraryLayout.kt)
- [AppSettings.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/settings/AppSettings.kt)
- [LibraryStyleSheet.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/styles/LibraryStyleSheet.kt)
- [MainTabBar.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/navigation/MainTabBar.kt)
- [0071-home-quotes-come-from-what-was-read.md](file://docs/adr/0071-home-quotes-come-from-what-was-read.md)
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
10. [Appendices](#appendices)

## Introduction
The Home screen is the default tab of the library surface. It shows a short desk: a card about the book being read, shelf tiles for Reading, To Read, Series, and Finished, a strip of recently added books, and optionally a quote from what has been read plus a vocabulary word due for review. It does not host its own navigation tree — it is one of three views rendered by `LibraryScreen` under the shared `LibraryViewModel`, and it is reached through `MainActivity`'s bottom bar via the `MainTab.HOME` route. A key distinguishing behaviour is that Home draws from the whole shelf rather than from any Library filter, so narrowing the Library never empties Home.

## Project Structure
The Home feature is split across four layers:

- Presentation: `MainActivity` owns tabs; `LibraryScreen` decides which view to show; `HomeLibrary` renders the desk (hero/start hero, tiles, strips, quote card, vocabulary card).
- View model: `LibraryViewModel` exposes the current home desk and a `StateFlow` of the day's quote and vocabulary item.
- Data: `HomeQuotes` computes and caches quotable lines from reading progress and annotations.
- Domain: `MemorableLines` scores candidate sentences offline with heuristics; `DailyQuote` picks one line seeded by day and nonce.

```mermaid
graph TB
  MainActivity["MainActivity<br/>bottom bar & tabs"] --> MainTabBar["MainTabBar<br/>HOME / LIBRARY / SERIES / STATS / SETTINGS"]
  MainActivity --> LibraryScreen["LibraryScreen<br/>selects HOME / CLASSIC style"]
  LibraryScreen --> HomeLibrary["HomeLibrary<br/>desk: hero, tiles, strips, quote, vocab"]
  LibraryScreen --> LibraryViewModel["LibraryViewModel<br/>home desk + flow states"]
  LibraryViewModel --> HomeQuotes["HomeQuotes<br/>quote sourcing & cache"]
  HomeQuotes --> MemorableLines["MemorableLines<br/>offline scoring"]
  HomeQuotes --> DailyQuote["DailyQuote<br/>daily seed pick"]
  LibraryViewModel --> LibraryLayout["LibraryLayout<br/>startOnHome, homeQuote, homeVocabulary"]
  LibraryViewModel --> AppSettings["AppSettings<br/>persist settings rows"]
```

**Diagram sources**
- [MainActivity.kt:466-489](file://app/src/main/kotlin/com/chmouel/liseur/MainActivity.kt#L466-L489)
- [MainTabBar.kt:52-54](file://app/src/main/kotlin/com/chmouel/liseur/ui/navigation/MainTabBar.kt#L52-L54)
- [LibraryScreen.kt:597-622](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/LibraryScreen.kt#L597-L622)
- [HomeLibrary.kt:109-137](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/styles/HomeLibrary.kt#L109-L137)
- [LibraryViewModel.kt:1353-1384](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/LibraryViewModel.kt#L1353-L1384)
- [HomeQuotes.kt:80-115](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/HomeQuotes.kt#L80-L115)
- [LibraryLayout.kt:120-125](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibraryLayout.kt#L120-L125)
- [AppSettings.kt:763-765](file://app/src/main/kotlin/com/chmouel/liseur/data/settings/AppSettings.kt#L763-L765)

**Section sources**
- [MainActivity.kt:466-489](file://app/src/main/kotlin/com/chmouel/liseur/MainActivity.kt#L466-L489)
- [LibraryScreen.kt:597-622](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/LibraryScreen.kt#L597-L622)
- [HomeLibrary.kt:109-137](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/styles/HomeLibrary.kt#L109-L137)

## Core Components
- `MainActivity` builds the bottom tab bar, resolves the initial tab (`tabs.pickedHome ?: layout.startOnHome`), and injects `homeQuote` / `homeVocabulary` into `LibraryScreen`. It also holds an entry point that surfaces the current `HomeQuote` from `LibraryViewModel.homeQuote`.
- `LibraryScreen` switches between classic and home styles based on `layout.style`, `forcedView`, and whether the Home tab is active. In the Home branch it delegates rendering to `HomeLibrary`, passing the `HeroDetail`, `HomeQuote`, `HomeVocabulary`, callbacks for opening quotes and vocabulary, and a `LazyListState`.
- `HomeLibrary` renders the "desk": a hero card for the continuing book, a starter card when nothing is under way, shelf tiles, recently added strips, and the quote/vocabulary cards. It scrolls as a single `LazyColumn` and never shows the catalogue grid.
- `LibraryViewModel` derives the home desk, and computes `homeQuote` and `homeVocabulary` as state flows bound to the current tab and layout configuration.
- `HomeQuotes` is the data service behind the quote. It combines invalidation triggers, observed quote rows, and a daily nonce into a `Flow<HomeQuote?>`, and it schedules background walks of unread scanned books.
- `MemorableLines` performs pure, offline sentence scoring with language-specific lexicons.
- `DailyQuote` picks a single line per day, seeded by the day and a nonce, with support for shuffling and remembering the chosen line.

**Section sources**
- [MainActivity.kt:1948-1981](file://app/src/main/kotlin/com/chmouel/liseur/MainActivity.kt#L1948-L1981)
- [LibraryScreen.kt:282-295](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/LibraryScreen.kt#L282-L295)
- [LibraryScreen.kt:1155-1168](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/LibraryScreen.kt#L1155-L1168)
- [HomeLibrary.kt:109-137](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/styles/HomeLibrary.kt#L109-L137)
- [LibraryViewModel.kt:1353-1384](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/LibraryViewModel.kt#L1353-L1384)
- [HomeQuotes.kt:80-115](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/HomeQuotes.kt#L80-L115)
- [MemorableLines.kt:17-33](file://app/src/main/kotlin/com/chmouel/liseur/domain/quotes/MemorableLines.kt#L17-L33)

## Architecture Overview
The Home surface is composed of a tab-resolved view selection inside `LibraryScreen`, a presentation layer in `HomeLibrary`, and a data pipeline in `HomeQuotes` that depends only on local database tables and a Readium publication iterator — there is no remote network call involved in producing a quote.

```mermaid
sequenceDiagram
    participant User as "Reader"
    participant Tabs as "MainActivity / MainTabBar"
    participant LS as "LibraryScreen"
    participant VM as "LibraryViewModel"
    participant HQ as "HomeQuotes"
    participant DB as "LiseurDatabase"
    participant ML as "MemorableLines"

    User->>Tabs: Tap HOME tab
    Tabs->>LS: Route.Library with forcedView = HOME
    LS->>VM: read state.flow (includes homeQuote / homeVocabulary)
    LS->>LS: decide showHome = true, activeStyle = HOME
    LS->>LS: render HomeLibrary(hero, quote, vocabulary)
    VM->>HQ: collect quote Flow (bound to tab & layout)
    HQ->>DB: observe invalidation on books/annotations/reading_progress
    HQ->>DB: observe all cached QuoteRows
    HQ->>ML: score paragraphs of each due book (background)
    HQ-->>VM: HomeQuote? (null when none eligible)
    VM-->>LS: StateFlow value updated
    LS-->>User: Quote card rendered or empty state shown
```

**Diagram sources**
- [MainActivity.kt:466-489](file://app/src/main/kotlin/com/chmouel/liseur/MainActivity.kt#L466-L489)
- [MainTabBar.kt:52-54](file://app/src/main/kotlin/com/chmouel/liseur/ui/navigation/MainTabBar.kt#L52-L54)
- [LibraryScreen.kt:597-622](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/LibraryScreen.kt#L597-L622)
- [LibraryViewModel.kt:1353-1384](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/LibraryViewModel.kt#L1353-L1384)
- [HomeQuotes.kt:80-115](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/HomeQuotes.kt#L80-L115)

## Detailed Component Analysis

### Home Surface Rendering (`HomeLibrary`)
`HomeLibrary` renders a single-column desk that is intentionally decoupled from the Library filter set: everything comes from the whole shelf. The composition order is a listening header (if present), then the top row containing either a continuing-book hero or a starter hero, followed by shelf tiles and recently added strips. When the user taps the quote card, the library opens the book at the quoted passage; tapping the note field edits the annotation note instead. The hero slot falls back to a starter hero whenever the reader is not currently mid-way through a book.

Key responsibilities:
- Render a hero card for the continuing book with its chapter and time-left detail.
- Render a starter hero offering a free shelf book when nothing is being read.
- Render shelf tiles (Reading, To Read, Series or All, Finished).
- Render recently added strips up to the configured limit.
- Render the quote card with open/edit callbacks and the "Another quote" action.
- Render the vocabulary card and integrate its swipe deck.

```mermaid
flowchart TD
    Start(["HomeLibrary enters"]) --> Desk["Read state.home desk"]
    Desk --> HeroCheck{"Current book exists?"}
    HeroCheck -->|Yes| HeroCard["HomeHero with chapter detail"]
    HeroCheck -->|No| StarterCard["StarterHero from unread.firstOrNull()"]
    HeroCard --> Tiles["ShelfTiles: reading/to-read/series-or-all/finished"]
    StarterCard --> Tiles
    Tiles --> Strips["Recently added strips (bounded)"]
    Strips --> Quote["Quote card if layout.homeQuote enabled"]
    Quote --> Vocab["Vocabulary card if layout.homeVocabulary enabled"]
    Vocab --> End(["Desk ready to scroll"])
```

**Diagram sources**
- [HomeLibrary.kt:109-137](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/styles/HomeLibrary.kt#L109-L137)
- [HomeLibrary.kt:1155-1168](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/styles/HomeLibrary.kt#L1155-L1168)
- [LibraryLayout.kt:430-476](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibraryLayout.kt#L430-L476)

**Section sources**
- [HomeLibrary.kt:109-137](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/styles/HomeLibrary.kt#L109-L137)
- [HomeLibrary.kt:1155-1168](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/styles/HomeLibrary.kt#L1155-L1168)
- [LibraryLayout.kt:366-376](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibraryLayout.kt#L366-L376)

### Navigation Placement in `MainActivity`
Home is not a separate page in the stack. It is a view *of* the Library route. `MainActivity` resolves the initial tab as `MainTab.HOME` when `tabs.pickedHome` is set or `layout.startOnHome` is true. Selecting the Home tab clears the series view, while switching away sets a flag that preserves the choice. The library route content receives a `forcedView` parameter so `LibraryScreen` can be told explicitly to render the home view even when the library UI would otherwise hide it.

```mermaid
stateDiagram-v2
    [*] --> Resolved : "Activity starts"
    Resolved --> HomeTab : "pickedHome=true or startOnHome=true"
    Resolved --> LibTab : "otherwise"
    HomeTab --> LibTab : "swipe to LIBRARY/SERIES"
    LibTab --> HomeTab : "tap HOME in bottom bar"
    LibTab --> StatsTab : "tab STATS"
    LibTab --> SettingsTab : "tab SETTINGS"
    StatsTab --> LibTab : "back"
    SettingsTab --> LibTab : "back"
```

**Diagram sources**
- [MainActivity.kt:466-489](file://app/src/main/kotlin/com/chmouel/liseur/MainActivity.kt#L466-L489)
- [MainActivity.kt:554-562](file://app/src/main/kotlin/com/chmouel/liseur/MainActivity.kt#L554-L562)
- [MainTabBar.kt:52-54](file://app/src/main/kotlin/com/chmouel/liseur/ui/navigation/MainTabBar.kt#L52-L54)

**Section sources**
- [MainActivity.kt:466-489](file://app/src/main/kotlin/com/chmouel/liseur/MainActivity.kt#L466-L489)
- [MainActivity.kt:554-562](file://app/src/main/kotlin/com/chmouel/liseur/MainActivity.kt#L554-L562)

### Quote Sourcing Mechanism
The quote originates purely from what the reader has already read. `HomeQuotes.quote` is a `Flow<HomeQuote?>` that combines three streams: the database invalidation trigger for `books`, `annotations`, and `reading_progress`; the observed cached quote rows from `QuoteDao`; and a daily nonce stream derived from `DataStore`. Whenever any of these change, `pick()` runs on an IO dispatcher and returns either a `HomeQuote` or `null`.

`pick()` produces candidates from two sources:
1. Highlights and notes attached to passages (`AnnotationKind.HIGHLIGHT`, `AnnotationKind.NOTE`), limited to marks whose locator stays within the book's read ceiling.
2. Previously scored lines from `quotes.db`, filtered to still belong to the same work now stored under the URL and strictly within the read ceiling.

Highlights take precedence. If a book has no highlights reachable from this device, `scanSoon()` schedules a walk through its text up to the furthest point recorded. `scanDue()` filters out books that are quoted from marks anyway, requires a minimum reading fraction, requires either a full-book completion or a known ceiling locator, and skips books whose file now holds a different work. The walk extracts blocks up to the ceiling via Readium's content iterator, scores them with `MemorableLines`, and persists the top results alongside a watermark (`scannedThrough`), scorer version, and originating `work_id`. On replay, `isDue()` recomputes when the scorer version changed or the reader moved past the old watermark by more than `MIN_READ` (with a small step guard); a replaced file always rewalks because `stillSameWork()` fails.

Imported reading sessions are deliberately excluded from quote derivation: a book is only considered for scanning when it also appears in `readingBooks(books)` — the intersection of `bookDao().allOnce()` and `readingProgressDao().getAll()`. If the progress row points outside a library-held URL (typical of imported progress without an owning local file), it cannot contribute, keeping the surface from surfacing a progression that cannot be acted upon. More importantly, the read ceiling used to cut off lines is derived from a locator written by *this* device or from a peer's position, so a highlight pulled from another device cannot reveal pages this device has not actually opened; the ceiling is computed from the same place used to scan, and lines past the current read point are discarded at pick time.

`DailyQuote.pick()` selects exactly one candidate using the day and nonce as a stable seed, so the same quote persists across restarts and recomputations. Tapping "Another quote" increments the nonce and forgets the chosen line, forcing a new pick for the rest of the day without moving the reader's place.

```mermaid
flowchart TD
    PickStart(["pick(rows, day, nonce, chosen)"]) --> Books["quoteableBooks(): URLs with openableUrl, not hidden"]
    Books --> Read["readBooks(): progress > 0% with ceiling locator"]
    Read --> Highlights["marksWithin(read): highlights within ceiling"]
    Read --> Cached["cached rows: same work, within ceiling"]
    Highlights --> Candidates["Combined QuoteCandidate list"]
    Cached --> Candidates
    Candidates --> Seed["DailyQuote.pick(highlights + lines, day, nonce)"]
    Seed --> HasPicked{"Quote chosen?"}
    HasPicked -->|No| Null(["Return null"])
    HasPicked -->|Yes| Remember["remember(picked, day, nonce) in DataStore"]
    Remember --> ResolveBook["Resolve Book from URL"]
    ResolveBook --> QuoteOk{"Book found?"}
    QuoteOk -->|No| Null
    QuoteOk -->|Yes| Build["Build HomeQuote(book, shortened text, chapter, locator, highlight flag)"]
    Build --> Done(["Return HomeQuote"])
```

**Diagram sources**
- [HomeQuotes.kt:80-115](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/HomeQuotes.kt#L80-L115)
- [HomeQuotes.kt:247-312](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/HomeQuotes.kt#L247-L312)
- [DailyQuote.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/quotes/DailyQuote.kt)

**Section sources**
- [HomeQuotes.kt:80-115](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/HomeQuotes.kt#L80-L115)
- [HomeQuotes.kt:201-230](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/HomeQuotes.kt#L201-L230)
- [HomeQuotes.kt:247-312](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/HomeQuotes.kt#L247-L312)
- [HomeQuotes.kt:314-331](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/HomeQuotes.kt#L314-L331)
- [HomeQuotes.kt:337-405](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/HomeQuotes.kt#L337-L405)
- [HomeQuotes.kt:420-544](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/HomeQuotes.kt#L420-L544)

### Scoring Algorithm (`MemorableLines`)
`MemorableLines.find()` accepts a list of `QuoteParagraph` and produces at most 30 `MemorableLine`s. Pre-scoring rejects boilerplate paragraphs and splits text into sentences. Each candidate is first run through `acceptable()` — length limits, ending punctuation, presence of at least one letter, balanced brackets, and a junk filter — before scoring. The score rewards standing alone, paragraph end, first-in-paragraph, chapter edges, CJK-appropriate lengths, general/present-tense wording, turns/balances/repetition, and rarer words for the book; it penalises dialogue, speech verbs, names, pronouns pointing backwards, past narration, digits, trailing exclamations and questions. Known languages use shipped lexicon tables for turns, references, third-person markers, and name-like tokens; unknown languages fall back to language-neutral signals only. The final `best()` pass keeps the top-k while deduplicating across paragraphs and keeping at most one line per paragraph.

`VERSION` is bumped whenever scoring changes, so previously scanned books are re-scanned on next due check.

**Section sources**
- [MemorableLines.kt:17-33](file://app/src/main/kotlin/com/chmouel/liseur/domain/quotes/MemorableLines.kt#L17-L33)
- [MemorableLines.kt:43-102](file://app/src/main/kotlin/com/chmouel/liseur/domain/quotes/MemorableLines.kt#L43-L102)
- [MemorableLines.kt:131-192](file://app/src/main/kotlin/com/chmouel/liseur/domain/quotes/MemorableLines.kt#L131-L192)
- [MemorableLines.kt:194-205](file://app/src/main/kotlin/com/chmouel/liseur/domain/quotes/MemorableLines.kt#L194-L205)

### Configuration Options Exposed Through Settings Rows
Three settings on the library layout directly influence Home behaviour:

| Setting | Default | Effect on Home | Persisted key |
|---|---:|---|---|
| `startOnHome` | `true` | Selects Home as the initial tab when the bottom bar is visible | `LIBRARY_START_HOME` |
| `homeQuote` | `true` | Enables the quote card on the desk; when false the flow is disabled and the UI section is omitted | `LIBRARY_HOME_QUOTE` |
| `homeVocabulary` | `true` | Shows the vocabulary card beneath the quote | `LIBRARY_HOME_VOCABULARY` |

These values are loaded from preferences by `AppSettings`, surfaced by `LibraryLayout`, wired into the sheet rows by `LibraryStyleSheet`, and consumed by `LibraryViewModel` when binding the Home tab.

**Section sources**
- [LibraryLayout.kt:120-125](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibraryLayout.kt#L120-L125)
- [AppSettings.kt:763-765](file://app/src/main/kotlin/com/chmouel/liseur/data/settings/AppSettings.kt#L763-L765)
- [AppSettings.kt:1014-1016](file://app/src/main/kotlin/com/chmouel/liseur/data/settings/AppSettings.kt#L1014-L1016)
- [LibraryStyleSheet.kt:175-210](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/styles/LibraryStyleSheet.kt#L175-L210)

### Empty or Loading States and Starter Shelf Guidance
When no book is currently being read, the hero slot is populated from `desk.starter`, which `LibraryLayout.compute()` sets to `unread.firstOrNull()` when the continuation book is absent. The comment in `LibraryLayout` documents the intent: the starter card is offered in the hero's place so a freshly stocked library still opens on something to read. When there is no starter either, the hero area simply renders empty and Home continues down to the shelf tiles and strips. The Home tab is hidden entirely when the library is archived, or when the forced view is `LIBRARY`/`SERIES`.

For quote absence specifically, `HomeQuotes.pick()` returns `null` when there are no readable candidates; `LibraryViewModel` surfaces this as a `null` `StateFlow`, and the composition layer simply does not render the quote card in that case rather than showing an error. There is no loading spinner for quotes — the `scanSoon()` schedule is background-only, and the flow coalesces incoming changes with `distinctUntilChanged()`.

**Section sources**
- [LibraryLayout.kt:460-476](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibraryLayout.kt#L460-L476)
- [HomeQuotes.kt:247-312](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/HomeQuotes.kt#L247-L312)
- [LibraryScreen.kt:597-604](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/LibraryScreen.kt#L597-L604)

### Kotlin Call-Side Examples (paths, not code)
To obtain the day's quote inside the Composable, bind the flow exposed by `LibraryViewModel`:
- Read the flow property on the view model and collect it with `collectAsStateWithLifecycle()` so that recompositions get the latest `HomeQuote?` without leaking collectors. See the observation at `MainActivity` where `homeQuote` is collected and forwarded.
- Handle the empty case by branching on `null`; when null, do not render the quote card. This mirrors the design where a missing quote yields a quiet empty desk rather than an error state.
- Forward the `onOpenQuote` callback from `HomeLibrary` into `LibraryScreen.openBook(...)` so tapping the card navigates into the reader at the quoted locator, leaving the saved reading place untouched; the annotation note edit is forwarded to `onEditQuoteNote` when available.
- For "Another quote", call the `another()` function on the view model's backed `HomeQuotes` instance, which advances the nonce in `DataStore` and re-picks for the remainder of the day.

Concrete source paths:
- Flow observation and forwarding: [MainActivity.kt:1948-1981](file://app/src/main/kotlin/com/chmouel/liseur/MainActivity.kt#L1948-L1981)
- ViewModel flow derivation: [LibraryViewModel.kt:1353-1384](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/LibraryViewModel.kt#L1353-L1384)
- Composition invocation site in `LibraryScreen`: [LibraryScreen.kt:282-295](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/LibraryScreen.kt#L282-L295) and [LibraryScreen.kt:1155-1168](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/LibraryScreen.kt#L1155-L1168)

**Section sources**
- [MainActivity.kt:1948-1981](file://app/src/main/kotlin/com/chmouel/liseur/MainActivity.kt#L1948-L1981)
- [LibraryViewModel.kt:1353-1384](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/LibraryViewModel.kt#L1353-L1384)
- [LibraryScreen.kt:282-295](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/LibraryScreen.kt#L282-L295)
- [LibraryScreen.kt:1155-1168](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/LibraryScreen.kt#L1155-L1168)

## Dependency Analysis
The Home surface has a deliberately narrow dependency footprint focused on local persistence.

```mermaid
graph LR
  LS["LibraryScreen"] --> HL["HomeLibrary"]
  LS --> LVM["LibraryViewModel"]
  LVM --> HQ["HomeQuotes"]
  HQ --> QDB["QuoteDao / quotes.db"]
  HQ --> LDB["LiseurDatabase (books, annotations, reading_progress)"]
  HQ --> RL["Readium Publication (content iterator)"]
  HQ --> DS["DataStore (day, nonce, chosen)"]
  HQ --> ML["MemorableLines (pure scoring)"]
  HQ --> DQ["DailyQuote (seed pick)"]
  HQ --> QR["QuoteRules (ceiling helpers)"]
  LVM --> LL["LibraryLayout (startOnHome/homeQuote/homeVocabulary)"]
  LVM --> AS["AppSettings (persisted keys)"]
```

**Diagram sources**
- [HomeQuotes.kt:80-115](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/HomeQuotes.kt#L80-L115)
- [HomeQuotes.kt:420-544](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/HomeQuotes.kt#L420-L544)
- [LibraryViewModel.kt:1353-1384](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/LibraryViewModel.kt#L1353-L1384)
- [LibraryLayout.kt:120-125](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibraryLayout.kt#L120-L125)

There are no direct imports from remote-sync or Drive sync packages into the quote path. `HomeQuotes` reads from `database.bookDao()`, `database.readingProgressDao()`, `database.annotationDao()`, and its own `QuoteDao` — all local tables. The only I/O beyond the databases is opening a publication through `TranslationPublicationOpener.withPublication` for scanning, which accesses files on disk or content providers; no HTTP request touches the quote pipeline, which is why the feature works identically in both flavors and offline.

**Section sources**
- [HomeQuotes.kt:80-115](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/HomeQuotes.kt#L80-L115)
- [HomeQuotes.kt:420-544](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/HomeQuotes.kt#L420-L544)
- [0071-home-quotes-come-from-what-was-read.md:1-57](file://docs/adr/0071-home-quotes-come-from-what-was-read.md#L1-L57)

## Performance Considerations
Rendering many quotes on low-end devices is guarded at several levels:

- **Lazy composition.** `HomeLibrary` uses a single `LazyColumn`; only the visible rows are laid out. The shelf tiles and strips are themselves `LazyRow`s scoped to their own `LazyListState`, keeping the hero stable while strips scroll.
- **Bounded lists.** `compute()` caps the recently added strip via `HOME_STRIP_LIMIT` and the series sets via `HOME_SERIES_LIMIT`, preventing unbounded list construction from large libraries.
- **Background walking.** `scanSoon()` uses an `AtomicBoolean` to serialise scans, queues a second pass when a new request arrives during an ongoing scan, and dispatches the loop onto the app scope. `log` writes a warning on unexpected failures but swallows cancellations so they propagate correctly.
- **One book at a time.** `scanDue()` sorts due books by `lastOpenedAt` descending and iterates sequentially, calling `currentCoroutineContext().ensureActive()` before each book so a cancellation aborts the sweep immediately. A failed `IOException` leaves the previous watermark intact so the book is retried later rather than being permanently skipped.
- **Caching.** Each book's top 30 scored lines are persisted alongside `scannedThrough`, scorer `VERSION`, and `work_id`. A book is rewalked only when the reader moves by more than `STEP` (2%) or the scorer version changes, or when the file was replaced and `stillSameWork()` fails.
- **Coalescing.** The quote `Flow` chains `.conflate()` and `.mapLatest(...).distinctUntilChanged()`, so rapid invalidations collapse into one recomputation and unchanged outputs skip layout entirely.
- **Memory bounds.** `QuoteScanner` caps extracted text at `MAX_TEXT_CHARS` and blocks at `MAX_BLOCKS`, bounding the in-memory representation of a long EPUB during extraction.
- **Offline only.** Because the pipeline touches no network, Home never contends with sync bandwidth or server latency.

**Section sources**
- [HomeQuotes.kt:337-405](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/HomeQuotes.kt#L337-L405)
- [HomeQuotes.kt:405-544](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/HomeQuotes.kt#L405-L544)
- [LibraryLayout.kt:451-476](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibraryLayout.kt#L451-L476)
- [HomeLibrary.kt:109-137](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/styles/HomeLibrary.kt#L109-L137)
- [0071-home-quotes-come-from-what-was-read.md:39-57](file://docs/adr/0071-home-quotes-come-from-what-was-read.md#L39-L57)

## Troubleshooting Guide
| Symptom | Likely cause | Where to look |
|---|---|---|
| Quote card never appears | `layout.homeQuote` is `false`, or there is no qualifying progress | [LibraryLayout.kt:123](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibraryLayout.kt#L123), [HomeQuotes.kt:247-312](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/HomeQuotes.kt#L247-L312) |
| Quote shows text from a later page | Ceiling miscomputed when a peer wrote only a total progression | [HomeQuotes.kt:405-420](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/HomeQuotes.kt#L405-L420), [HomeQuotes.kt:540-570](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/HomeQuotes.kt#L540-L570) |
| Lines belong to a replaced file | Work id no longer matches `stillSameWork()`; old lines should have been swept | [HomeQuotes.kt:270-280](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/HomeQuotes.kt#L270-L280), [HomeQuotes.kt:544-570](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/HomeQuotes.kt#L544-L570) |
| Background walk silently stops | File unmounted, grant lost, or not a readable EPUB | [HomeQuotes.kt:420-450](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/HomeQuotes.kt#L420-L450) |
| Quotes stale after advancing | Watermark not passed by `STEP`; or peak does not stand after reset | [HomeQuotes.kt:570-632](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/HomeQuotes.kt#L570-L632) |
| Home shows progress belonging to an imported session without a local file | Progress URL not present in `quoteableBooks()` intersection | [HomeQuotes.kt:196-215](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/HomeQuotes.kt#L196-L215) |
| Scoring quality regressed after a change | Bump `MemorableLines.VERSION` to force a re-sweep | [MemorableLines.kt:28](file://app/src/main/kotlin/com/chmouel/liseur/domain/quotes/MemorableLines.kt#L28), [HomeQuotes.kt:486-500](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/HomeQuotes.kt#L486-L500) |
| "Another quote" reverts after midnight | Day rolled over cleared the stored nonce | [HomeQuotes.kt:100-140](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/HomeQuotes.kt#L100-L140) |

**Section sources**
- [HomeQuotes.kt:100-140](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/HomeQuotes.kt#L100-L140)
- [HomeQuotes.kt:196-215](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/HomeQuotes.kt#L196-L215)
- [HomeQuotes.kt:270-280](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/HomeQuotes.kt#L270-L280)
- [HomeQuotes.kt:420-500](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/HomeQuotes.kt#L420-L500)
- [HomeQuotes.kt:544-632](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/HomeQuotes.kt#L544-L632)
- [MemorableLines.kt:28](file://app/src/main/kotlin/com/chmouel/liseur/domain/quotes/MemorableLines.kt#L28)

## Conclusion
The Home screen is a locally sourced, offline-first desk. It composes a hero card for the continuing book or a starter suggestion, shelf tiles, a recent strip, and optionally a quote drawn from the reader's own highlights and scored sentences, plus a vocabulary card. It lives inside `LibraryScreen` rather than as its own page, is selected through `MainActivity`'s tab resolution, and is governed by three persisted layout settings. Its quote pipeline depends only on local database tables and a Readium content iterator; it never calls a remote service. Provenance, exclusion of imported-only progress, caching semantics, and the offline heuristic-based scoring approach are documented in ADR-0071 and implemented in `HomeQuotes`, `MemorableLines`, and `DailyQuote`.

[No sources needed since this section summarizes without analyzing specific files]

## Appendices

### Quote provenance reference
ADR-0071 establishes that the Home quote is taken from what the reader has already read, produced without any AI or network dependency. The decision records the preference for highlights first, the fallback walk bounded by the furthest reached point, the 30-line cache with versioning, the day-and-nonce seed, and the consequence that the feature works offline in both app flavors.

**Section sources**
- [0071-home-quotes-come-from-what-was-read.md:1-57](file://docs/adr/0071-home-quotes-come-from-what-was-read.md#L1-L57)