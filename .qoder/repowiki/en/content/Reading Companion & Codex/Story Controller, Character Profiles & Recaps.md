# Story Controller, Character Profiles & Recaps

<cite>
**Referenced Files in This Document**
- [StoryController.kt](file://app/src/main/kotlin/com/chmouel/liseur/companion/StoryController.kt)
- [CompanionViewModel.kt](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionViewModel.kt)
- [CodexViewModel.kt](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexViewModel.kt)
- [RecapScheduler.kt](file://app/src/main/kotlin/com/chmouel/liseur/companion/RecapScheduler.kt)
- [0051-character-profiles-use-only-earlier-chapters.md](file://docs/adr/0051-character-profiles-use-only-earlier-chapters.md)
- [0057-codex-tells-the-story-so-far.md](file://docs/adr/0057-codex-tells-the-story-so-far.md)
- [0058-codex-hosts-the-character-profile.md](file://docs/adr/0058-codex-hosts-the-character-profile.md)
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

This document explains how Liseur builds character profiles and recaps for a book currently open in the reader. The services live under the companion package: `StoryController` owns the Story tab, background chapter recaps, and the running summary; `CompanionViewModel` owns the user-initiated lookup flow and the lifetime of both services; `CodexViewModel` owns the on-device name index, relationships graph, character pages, and scan progress; `RecapScheduler` orders requested recaps, background recaps from reading progress, and automatic summaries.

The safety rule from ADR-0051 is central: every profile and recap boundary must use only chapters strictly before the asking place. ADR-0057 adds the Story tab and the running summary; ADR-0058 moves character profiles into Codex rather than keeping them in their own panel.

The view-model layer is deliberately split. `CompanionViewModel` handles requests initiated by the reader — lookups, profile asks, where-am-I checks, and Story consent actions. `CodexViewModel` holds content that can also be built without any AI service, plus the UI state shown when Codex is visible.

## Project Structure

The relevant Kotlin files are organized by responsibility rather than by feature directory.

| File | Responsibility |
|---|---|
| `StoryController.kt` | Builds earlier chapters for one frozen scope, shows timeline rows, plans and writes the running summary, and queues recap requests. |
| `CompanionViewModel.kt` | Lives as long as the book is open, builds character lookups, manages the scheduler, and exposes `panel`, `story`, and `recaps` flows. |
| `CodexViewModel.kt` | Scans the book into `companion.db`, indexes names, rebuilds the relationships graph, and drives character page detail. |
| `RecapScheduler.kt` | Orders requested recaps first, then running summaries, then finished background recaps, and publishes `RecapActivity`. |
| `0051-character-profiles-use-only-earlier-chapters.md` | Records the ceiling rule for all character data. |
| `0057-codex-tells-the-story-so-far.md` | Adds the Story tab, frozen scope, timeline, automatic writing, and storage for the running summary. |
| `0058-codex-hosts-the-character-profile.md` | Makes Codex the single sheet and gives character pages Profile and Mentions panes. |

```mermaid
graph TB
    Companion["CompanionViewModel"]
    Codex["CodexViewModel"]
    Story["StoryController"]
    Scheduler["RecapScheduler"]
    Reader["Reader Activity"]
    Store["CompanionStore and CodexStore"]
    Catalog["PublicationCatalog"]

    Reader --> Companion
    Reader --> Codex
    Companion --> Story
    Companion --> Scheduler
    Companion --> Catalog
    Codex --> Catalog
    Codex --> Store
    Story --> Scheduler
    Story --> Store
    Scheduler --> Store
```

[No diagram sources needed since this diagram shows repository structure at file level rather than internal class details.]

**Section sources**
- [StoryController.kt:1-60](file://app/src/main/kotlin/com/chmouel/liseur/companion/StoryController.kt#L1-L60)
- [CompanionViewModel.kt:1-90](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionViewModel.kt#L1-L90)
- [CodexViewModel.kt:1-80](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexViewModel.kt#L1-L80)
- [RecapScheduler.kt:1-60](file://app/src/main/kotlin/com/chmouel/liseur/companion/RecapScheduler.kt#L1-L60)

## Core Components

### StoryController

`StoryController` represents one open Book combined with one frozen `AskingScope`. Its constructor receives the coroutine scope, a recap book, the live publication catalog, the shared `RecapScheduler`, the reader’s choice and detail flows, an `allowed` consent flow, the setter that records `story_auto_ok`, and an optional usage reporter.

The controller maintains:

- An ordered map of up to four previously asked scopes to their already resolved earlier chapters, so repeated tabs do not reload chapters.
- Saved story summaries returned from `store.forBook.summaries.tops()`.
- A current `SummaryStep`, inputs fed back from stored recaps, and a list of rows produced from those recaps.
- One active collection job per shown scope. Showing a different scope cancels the previous job, clears rows, resets the current top, and either keeps or replaces the `StoryView`.

#### Building a character-facing earlier-chapter set

Each shown scope is bounded by `asked.lo`, the lowest unit it allows. When the tab opens, `StoryController.show` resolves `catalog.chaptersBefore(asked)` through `ChapterMap.startsBefore`, then memoizes the result. A listed chapter is included only if its number is below the asking chapter and its start is provably before the reading place.

The controller builds each row through `Story.chapters`, passing `decoder::of` and `decoder::names`. A chapter becomes readable once its stored recap decodes; unreadable chapters are retried through “Recap again”. Rows include a status derived from the stored recap, decoded text, summary sentences, and whether the unit may still be sent.

#### Summarizing story arcs and producing recaps

The controller plans a running summary through `StorySummaries.plan`. It caches the planned step when the stored recap inputs and `CompanionDetail.length` have not changed. A summary step has a window key, levels, dependencies, last unit, and a maximum size. If no explicit window is required because the newest recaps fit within the top limit, planning returns `null` and no request is made.

A summary is written automatically when:

1. A writable step exists.
2. The saved summary does not yet cover it.
3. Consent is granted and the event has not been declined or stopped.
4. No requested recap is waiting and nothing is being summarized.
5. A fresh read of `book.watch()` still matches the value used during the check.

That final two-check pattern guards against a race where the background lane drains after the read but before the write begins. When it passes, the step key is recorded in `autoWritten`, so reopening or re-entering the same scope never pays again.

Automatic summary failure is kept as `summaryFailure`, paired with the owning step key. `failedView` attaches the chosen host and model before showing the same error widget used by character lookups.

#### User-facing control points

| Method | Effect |
|---|---|
| `show(scope)` | Cancels previous work, refreshes earlier chapters if missing, starts collection, and updates `view`. |
| `hide()` | Cancels only the collection job; queued or in-flight scheduler work continues while the book is open. |
| `allow()` | Sets `story_auto_ok`, accepts automatic picks for this scope, and bumps the stage counter. |
| `decline()` | Declines automatic picks for this scope and increments the stage counter. |
| `summarize(unit)` | Queues one missing or failed chapter. |
| `summarizeMissing()` | Queues every missing unit nearest to the ceiling. |
| `write()` | Reports `COMPANION_SUMMARY_REQUESTED` and schedules the writable step. |
| `stop()` | Stops the current event for the scope and clears the whole queue. |

`request` maps units to `RecapRequest` objects, sets `replace = true` for unreadable rows, applies the frozen ceiling, and reports `COMPANION_RECAP_REQUESTED` only for non-automatic requests. Automatic requests carry the identity needed later to determine whether revocation should drop them.

**Section sources**
- [StoryController.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/companion/StoryController.kt#L1-L120)
- [StoryController.kt:120-267](file://app/src/main/kotlin/com/chmouel/liseur/companion/StoryController.kt#L120-L267)
- [0057-codex-tells-the-story-so-far.md:1-120](file://docs/adr/0057-codex-tells-the-story-so-far.md#L1-L120)

### CompanionViewModel

`CompanionViewModel` lives for one book. It composes three things:

1. Local and on-device passages through `CompanionLookups`.
2. Background recaps through `RecapScheduler`.
3. The Story tab through `StoryController`.

It creates a `BookFingerprintStore` identity once the book is attached and `attachment` finds a usable SHA. Without an identity, `noScheduler` stays `true`, pending places are cleared, and `storyAvailable` remains `false`. Lookups still run because they search earlier chapters directly.

#### State flows

| Flow | Source | Meaning |
|---|---|---|
| `choice` | `server.choice` | Current companion server and model. |
| `detail` | `server.detail` | Summary length, prompt capacity, and related settings. |
| `recapsHere` | `choice` combined with per-book `store.recapChoice(bookUrl)`. | Null until a service is chosen. |
| `storyAvailable` | Non-null choice plus non-blank content SHA. | Whether Story should appear. |
| `recaps` | `contentSha.flatMapLatest` to `store.forBook(bookUrl, sha).watch()`. | Saved recaps regardless of current server or model. |
| `story` | `storyController.view.combine(whereWasI.view)`. | Visible Story rows plus the live “where was I” indicator. |

The `lookups` field is constructed with `aside { block -> scheduler?.aside(block) }`. That means character lookups temporarily pause recapping so a long query cannot push out chapter recaps. Character failures log `CompanionError.describe` and surface through `lookups.panel`.

#### Attachment sequence

`attach(publication)`:

1. Completes the in-memory `PublicationCatalog` only once.
2. Wraps it with `CodexBackedCatalog`, using the live catalog for unindexed content and `CodexStore.stored(...)` when Codex is enabled.
3. Computes the content SHA from the book’s fingerprints.
4. Skips scheduler creation when the SHA is missing.
5. Creates `RecapScheduler(viewModelScope, store.forBook(bookUrl, sha), scanned, recapSettings, foreground, storyAllowed)`.
6. Creates `StoryController` with the same recap book, catalog, scheduler, choice, detail, and `storyAllowed`.
7. Replays already reported screen placements.
8. Starts collecting `tracking`; tracked work resumes with `movement = false` once a known page is placed.

`shown(place, movement)` records `lastPlace`, skips when no scheduler or completed catalog is available, forgets the place when tracking is off, and translates it only if the reader advanced by reading on rather than jumping. Jumping avoids enqueuing the finished chapter recap.

`peeking(origin)` narrows the ceiling so a peeked source cannot cause anything at or past the asking chapter to be sent. When the origin is unknown, the origin gate is pinned at chapter 0 until the origin is successfully placed.

#### Calling StoryController from the reader layer

External readers call these methods through `CompanionViewModel`:

- `showStory(scope)`
- `hideStory()`
- `allowStory()`
- `declineStory()`
- `summarizeChapter(unit)`
- `summarizeMissing()`
- `writeStory()`
- `stopStory()`

For example, a summary request is performed as:

1. Open the Story tab.
2. Wait for `viewModel.story` to emit a non-null `StoryView`.
3. Confirm the view contains a writable step.
4. Call `viewModel.writeStory()`.
5. Observe `activity.summarizing`, the best saved summary, and any `summaryFailure`.

The view model forwards `writeStory()` to `StoryController.write()`, which reports `COMPANION_SUMMARY_REQUESTED`, selects a writable step, marks the scheduler as summarizing, and calls `scheduler.summarize(SummaryWork)`.

**Section sources**
- [CompanionViewModel.kt:1-150](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionViewModel.kt#L1-L150)
- [CompanionViewModel.kt:150-300](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionViewModel.kt#L150-L300)
- [CompanionViewModel.kt:300-438](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionViewModel.kt#L300-L438)

### CodexViewModel

`CodexViewModel` hosts both character data and the Story tab when an AI service is available. Unlike `CompanionViewModel`, it can keep Names and Relationships open without any server choice.

Its main flows are:

| Field | Purpose |
|---|---|
| `enabled` | Whether Codex is enabled in app settings. |
| `profiles` | Whether a companion service is chosen. |
| `aiHint` | Whether the setup hint is still shown. |
| `panel` | Ceiling, titles, entries, relationships graph, detail page, tab, and search state. |
| `progress` | `CodexProgress` with `PREPARING`, `SCANNING`, `PAUSED`, `COMPLETE`, or `FAILED`. |

#### Character profile state

A character page is represented by `CodexDetail`:

| Property | Meaning |
|---|---|
| `name` | Display name. |
| `other` | Second name for relationship pairs. |
| `passages` | Committed mentions from the indexed chapters. |
| `loading` | Scan or more-loading is in progress. |
| `more` | There are additional indexed chapters below the ceiling. |
| `failed` | The relationships build failed; the scan itself may still be healthy. |
| `scanned` | Number of committed chapters when the detail was refreshed. |
| `pane` | `Profile` or `Mentions`. |
| `focus` | An alias whose mentions are shown instead. |
| `note` | Origin selection for saving follow-up answers. |

Profile and Mentions switching is driven by `CharacterPane`. Opening a character when a service is chosen defaults to Profile unless the caller selected Mentions explicitly.

#### Scan and refresh flow

`start(...)`:

1. Cancels existing opening, detail, and graph jobs.
2. Resolves the ceiling and scope from the supplied locator.
3. Writes initial panel state.
4. Lazily scans and refreshes once placement succeeds.
5. Calls `resume()` unless the view was paused by foreground/background transitions.

`resume()`:

1. Returns immediately if disabled, out of foreground, or a scan is already running.
2. Refreshes and loads more when a complete scan is already done.
3. Enters `scanLock`, computes the `CodexBookRow`, calls `store.prepare`, finds the first incomplete unit, and starts `source.scan(first)`.
4. Saves extracted stats, advances `completed`, and refreshes committed panels.
5. Throttles Compose side effects with a 250 ms bound and updates only chapters below the ceiling.

`pause()` cancels the scan and sets `CodexStage.PAUSED` when appropriate.

#### Relationship graph behavior

Relationship rebuilding coalesces rapid changes: if a build is already active, later name changes set `graphStale = true` instead of starting another concurrent job. The loop reruns once when the current tab is still Relationships. Failures set `graphFailed = true` without cancelling the running scan. A change to the ceiling, entry set, or a committed chapter triggers another rebuild.

#### Integration with Story

When the Story tab is shown through `showStory()`, the current `CodexTab` becomes STORY and the character `detail` is cleared so the Story list occupies the view. Opening a character from a Story row preserves the original scope and passes the frozen `AskingScope` to lookups.

**Section sources**
- [CodexViewModel.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexViewModel.kt#L1-L200)
- [CodexViewModel.kt:200-487](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexViewModel.kt#L200-L487)
- [0058-codex-hosts-the-character-profile.md:1-75](file://docs/adr/0058-codex-hosts-the-character-profile.md#L1-L75)

### RecapScheduler

`RecapScheduler<P>` serializes one of three lanes for a single opened book:

1. Explicitly requested recaps.
2. One running summary.
3. Finished background recaps from normal reading.

#### Lane rules

- A requested recap is chosen first, subject to its ceiling, the lowest of the current place, peek origin, and request ceiling.
- A summary is chosen next only when its highest unit is still before the ceiling and consent is granted when it was created automatically.
- Background work is picked third, ignoring chapters already marked failed.
- Background work yields between batches when an explicit request or summary appears.
- A chapter is not counted as requested again if it already exists in the lane.
- Automatic stories are dropped entirely when consent is revoked.

#### Cadence and trigger points

Background recaps are enqueued when:

- The reader moved to chapter `lo` by reading on (`movement = true`).
- Chapter `lo - 1` belongs to the queued book.
- Recap settings are enabled for the book.
- `moved` is called while the scheduler tracks activity.

The `tracking` flow is `settings.enabled OR lane non-empty OR summary present`. When tracking is false, `displayed` is cleared so stale place values cannot influence future ceiling decisions.

There is no external periodic cadence: scheduling happens when reading movement is reported. The scheduler’s loop waits on `combine(gates, wake)` so a new request, summary, tracking change, or foreground transition restarts iteration.

#### Failure propagation

`RecapScheduler` publishes three important states:

| Field | Success behavior | Failure behavior |
|---|---|---|
| `waiting` | Removed after a successful requested recap. | Retained so retry is possible. |
| `working` / `batch` | Cleared after each task finishes. | Set for each batch so the UI shows progress. |
| `failed` | Empty after success. | Maps chapter unit to `RecapFailure`. |

Exceptions from explicit requests become `RecapFailure(CompanionError.failureOf(e), FailureDetails.of(e, requests = counted.requests))`. Exceptions in background work add the unit key to `failed` and log a non-redacted message. Cancellation propagates upward without becoming a failure. `SummaryWork` catches exceptions during summary writing and stores a `RecapFailure` keyed by its step, while always refreshing cached tops.

**Section sources**
- [RecapScheduler.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/companion/RecapScheduler.kt#L1-L200)
- [RecapScheduler.kt:200-400](file://app/src/main/kotlin/com/chmouel/liseur/companion/RecapScheduler.kt#L200-L400)
- [RecapScheduler.kt:400-481](file://app/src/main/kotlin/com/chmouel/liseur/companion/RecapScheduler.kt#L400-L481)

## Architecture Overview

The open-book companion is layered by lifetime and intent.

```mermaid
graph TB
    Reader["Reader Activity"]
    CompanionVM["CompanionViewModel"]
    CodexVM["CodexViewModel"]
    Lookups["CompanionLookups"]
    WhereWasI["WhereWasIRunner"]
    StoryCtrl["StoryController"]
    RecapSch["RecapScheduler"]
    RecapWorker["RecapWorker"]
    Chat["CompanionChat"]
    Store["CompanionStore"]
    CodexStore["CodexStore"]
    Catalog["PublicationCatalog"]

    Reader --> CompanionVM
    Reader --> CodexVM
    CompanionVM --> Lookups
    CompanionVM --> WhereWasI
    CompanionVM --> StoryCtrl
    CompanionVM --> RecapSch
    CodexVM --> Catalog
    StoryCtrl --> RecapSch
    RecapSch --> RecapWorker
    RecapWorker --> Catalog
    RecapWorker --> Store
    RecapSch --> Chat
    StoryCtrl --> Store
    Lookups --> Store
    WhereWasI --> Store
```

[No diagram sources needed since this diagram describes runtime collaboration rather than individual file internals.]

The important contract is:

- `CompanionViewModel` controls lifetimes and surfaces flows to UI screens.
- `CodexViewModel` controls local indexing and character pages.
- `StoryController` owns only one shown scope and its Story tab.
- `RecapScheduler` is shared across both view models but belongs to the book lifetime.
- All AI output that could reveal later plot points is constrained by the frozen ceiling.

```mermaid
stateDiagram-v2
    [*] --> NotTracking
    NotTracking --> Tracking : "recaps enabled, requested recaps, or summary"
    Tracking --> NotTracking : "nothing needs place and tracking stops"
    Tracking --> Requested : "explicit or allowed automatic recap"
    Requested --> Summarizing : "no requested recap and writable step"
    Summarizing --> RunningBackground : "no requested recap and no summary"
    RunningBackground --> Requested : "manual request arrives"
    RunningBackground --> Summarizing : "writable step and no requests"
    Requested --> Waiting : "cancelled, replaced by automatic one, or still below ceiling"
    Summarizing --> RunningBackground : "step written and removed"
    Waiting --> Requested : "reader retries manual request"
```

[No sources needed since this diagram summarizes scheduler state without mapping to exact methods.]

## Detailed Component Analysis

### Character profile constraints from ADR-0051

ADR-0051 requires that a character profile be built only from chapters strictly before the chapter the reader asked from. The enforcing rules implemented in code are:

1. Chapters come from the publication contents mapped onto reading order.
2. Ambiguous boundary text is withheld rather than assumed to belong to the answering chapter.
3. The asking place is frozen when Codex or the story tab opens.
4. Following a source peeks without moving the saved place.
5. Background recap wording is never sent to a profile lookup.
6. Recaps are used only as indices and citations.

These rules affect every component:

| Component | Enforcement point |
|---|---|
| `StoryController` | Uses `catalog.chaptersBefore(asked)` and `ChapterMap.startsBefore`. |
| `CompanionViewModel.shown` | Records `movement` and only enqueues chapter `lo - 1` after real page turns. |
| `CompanionViewModel.peeking` | Pins the origin to chapter 0 before resolving it. |
| `RecapScheduler.moved` | Forgets the displayed chapter when tracking is off. |
| `RecapScheduler.Gate.current` | Chooses the minimum of displayed chapter, peek origin, and request ceiling. |

```mermaid
flowchart TD
    Place["Reader moves to Locator"] --> Track{"Any recap or summary pending?"}
    Track -->|No| Forget["Forget displayed chapter"]
    Track -->|Yes| Scope{"Completed catalog available?"}
    Scope -->|No| QueuePlace["Remember place for later placement"]
    Scope -->|Yes| Unit{"movement and settings enabled?"}
    Unit -->|No| UpdateOnly["Set displayed chapter"]
    Unit -->|Yes| Enqueue["Enqueue finished chapter"]
    Enqueue --> Wake["Wake scheduler"]
    UpdateOnly --> Gate["Update recap activity gate"]
    Wake --> Gate
    Forget --> Gate
```

**Diagram sources**
- [CompanionViewModel.kt:240-340](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionViewModel.kt#L240-L340)
- [RecapScheduler.kt:260-320](file://app/src/main/kotlin/com/chmouel/liseur/companion/RecapScheduler.kt#L260-L320)

### Two view models compared

| Aspect | `CompanionViewModel` | `CodexViewModel` |
|---|---|---|
| Primary lifecycle | One book from attach to cancellation. | One book from `attach` until close or service loss. |
| Main UI contract | `panel`, `story`, `recaps`. | `panel`, `progress`, `enabled`, `profiles`. |
| Character data source | `CompanionLookups` over live publication and stored Codex passages. | Local name extraction and `CodexStore`. |
| Summary data | Built from saved `Recaps.FORMAT` recaps. | Stored name index and relationships graph. |
| Story tab | Created only after a valid content SHA. | Switches to STORY when the tab is selected. |
| AI setup hint | Not responsible. | Shows `aiHint` when no service is chosen and hint dismissed is false. |

Both view models use `distinctUntilChanged()` where stability matters. Neither lets an unrelated setting cancel background work that depends on the same server and model.

#### Sequence diagram: summary request

```mermaid
sequenceDiagram
    participant Screen as "UI Screen"
    participant VM as "CompanionViewModel"
    participant Controller as "StoryController"
    participant Scheduler as "RecapScheduler"
    participant Writer as "SummaryWriter"
    participant Store as "CompanionStore"

    Screen->>VM: writeStory()
    VM->>Controller: write()
    Controller->>Controller: select writable SummaryStep
    Controller->>Scheduler: summarize(SummaryWork)
    Scheduler->>Scheduler: mark summarizing
    Scheduler->>Writer: invoke step.write(chat, allowed)
    Writer->>Store: save summary node
    Store-->>Writer: persisted
    Writer-->>Scheduler: completes
    Scheduler-->>Controller: removes summary work
    Controller->>Store: refresh tops
    Controller->>VM: view emits updated StoryView
```

**Diagram sources**
- [CompanionViewModel.kt:290-340](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionViewModel.kt#L290-L340)
- [StoryController.kt:205-267](file://app/src/main/kotlin/com/chmouel/liseur/companion/StoryController.kt#L205-L267)
- [RecapScheduler.kt:350-400](file://app/src/main/kotlin/com/chmouel/liseur/companion/RecapScheduler.kt#L350-L400)

### RecapScheduler sequencing and overlap prevention

```mermaid
flowchart TD
    Start([Loop iteration]) --> CheckRequest{"Explicit request below ceiling?"}
    CheckRequest -->|Yes| DoRequest["Run explicit request"]
    CheckRequest -->|No| CheckSummary{"Writability and consent?"}
    CheckSummary -->|Yes| DoSummary["Write running summary"]
    CheckSummary -->|No| ChooseBackground["Choose earliest finished background unit"]
    ChooseBackground --> Found{"Unit before current ceiling?"}
    Found -->|No| Idle["Mark idle and wait on gates"]
    Found -->|Yes| DoBackground["Queue background recap"]
    DoRequest --> Finish([Clear working metadata])
    DoSummary --> Finish
    DoBackground --> Finish
    Idle --> Start
```

**Diagram sources**
- [RecapScheduler.kt:260-420](file://app/src/main/kotlin/com/chmouel/liseur/companion/RecapScheduler.kt#L260-L420)

The guard function prevents overlapping execution in several ways:

- `guarded({ allowed(it) })` cancels the active job as soon as any gate changes.
- `run()` clears `working`, `batch`, and `batches` in a `finally` block.
- `requested` removes the request key from the lane only after completion.
- `dropAutomatic` filters automatic requests from the lane and cancels the automatic summary atomically.
- `stop` clears both lanes and resets `waiting`.

**Section sources**
- [RecapScheduler.kt:200-481](file://app/src/main/kotlin/com/chmouel/liseur/companion/RecapScheduler.kt#L200-L481)

### View model state flows

```mermaid
flowchart TD
    Attach["attach(publication)"] --> Catalog["Complete PublicationCatalog"]
    Catalog --> Fingerprint["Compute content SHA"]
    Fingerprint --> HasSha{"SHA non-blank?"}
    HasSha -->|No| NoScheduler["noScheduler = true"]
    HasSha -->|Yes| CreateScheduler["Create RecapScheduler"]
    CreateScheduler --> CreateController["Create StoryController"]
    CreateController --> Replay["Replay pending placements"]
    Replay --> Collect["Collect tracking flow"]
    Collect --> Shown["shown(place, movement)"]
    Shown --> Moved["scheduler.moved(lo, movement)"]
```

**Diagram sources**
- [CompanionViewModel.kt:190-320](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionViewModel.kt#L190-L320)

**Section sources**
- [CompanionViewModel.kt:180-360](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionViewModel.kt#L180-L360)

## Dependency Analysis

```mermaid
classDiagram
    class CompanionViewModel {
        +StateFlow~CompanionPanel?~ panel
        +StateFlow~StoryView?~ story
        +StateFlow~List~
        +attach(publication)
        +shown(place, movement)
        +showStory(scope)
        +writeStory()
        +stopStory()
    }
    class CodexViewModel {
        +StateFlow~CodexPanel?~ panel
        +StateFlow~CodexProgress~ progress
        +attach(publication)
        +open(place, translated, selection, story)
        +resume()
        +pause()
    }
    class StoryController {
        +StateFlow~StoryView?~ view
        +show(scope)
        +hide()
        +allow()
        +decline()
        +write()
        +stop()
    }
    class RecapScheduler {
        +StateFlow~RecapActivity~ activity
        +request(requests)
        +summarize(work)
        +moved(lo, movement)
        +peoking(origin)
        +dropAutomatic()
        +stop()
    }
    CompanionViewModel --> StoryController : "creates and forwards"
    CompanionViewModel --> RecapScheduler : "creates and controls"
    CodexViewModel --> CompanionViewModel : "opens profiles through"
    StoryController --> RecapScheduler : "uses for recaps and summaries"
```

**Diagram sources**
- [CompanionViewModel.kt:80-150](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionViewModel.kt#L80-L150)
- [StoryController.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/companion/StoryController.kt#L1-L120)
- [CodexViewModel.kt:120-210](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexViewModel.kt#L120-L210)
- [RecapScheduler.kt:60-200](file://app/src/main/kotlin/com/chmouel/liseur/companion/RecapScheduler.kt#L60-L200)

Coupling patterns worth noting:

- `CompanionViewModel` depends on both `StoryController` and `RecapScheduler`, making it the owner of book-scoped AI work.
- `StoryController` depends on `RecapScheduler` only through narrow public operations, reducing coupling.
- `CodexViewModel` does not depend on `StoryController` or `RecapScheduler`; communication goes through `CompanionViewModel` or through shared storage.
- External services are received through parameters rather than globals, allowing replacement by tests.

**Section sources**
- [CompanionViewModel.kt:60-180](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionViewModel.kt#L60-L180)
- [StoryController.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/companion/StoryController.kt#L1-L120)

## Performance Considerations

### Chapter resolution memoization

`StoryController` stores earlier chapters for up to four asking scopes using an access-ordered linked hash map with eviction. This makes repeated tab visits cheap while still freeing memory from old scopes.

### Summary planning cache

Planning uses `planned` triple keys `(stored inputs, CompanionDetail.length, existing step)`. The `plan` function returns immediately when the stored recaps and detail length have not changed. This prevents recomputing windows when only UI state rotates.

### Codex refresh throttling

During a Codex scan, UI refresh is delayed until at least 250 ms has passed or the scanning unit reaches `ceiling - 1`. The heavy IO and JSON path stays on background threads, while `withContext(Dispatchers.Main.immediate)` performs the Compose-side update.

### Graph build coalescing

`rebuildGraph()` defers multiple rapid name changes into one subsequent pass. Only the most recent build after the last successful graph wins, unless the user closes Relationships before the next iteration.

### Bounded AI payloads

ADR-0057 constrains:

- Each chapter’s summary sentences to 600 characters.
- Window summaries to about 500 characters.
- Top summaries to about 1,200 characters.
- Windows to eight chapters.
- A request to carry at most seven items per level plus seven chapters.

These bounds reduce latency and token cost for long books.

### Avoiding redundant reads

`topUpDetail()` avoids reloading when a detail is loading, already failed, showing more, or running behind an active detail job. A committed chapter can move shared entries, so the `committed` flag forces another graph rebuild rather than bypassing refresh entirely.

[No sources needed since this section generalizes existing implementation characteristics without quoting method bodies.]

## Troubleshooting Guide

### Incomplete character profiles when chapters were read out of order

**Symptom:** Profile or mentions show fewer chapters than expected, or some chapters are missing after a non-linear reading session.

**Cause:** A chapter is listed only if its number is below the asking chapter and its start is provably before the reading place. Books with poor anchors or chapters that repeat in a file may lose later chapters, and ambiguous boundary text is withheld rather than guessed.

**Resolution steps:**

1. Check the Story tab’s timeline. Chapters marked “not recapped”, “no summary in the recap”, or “unresolved anchor” indicate gaps.
2. Confirm Codex scanned above the affected chapter: `CodexViewModel.progress.completed` must exceed the chapter number.
3. Tap “Recap missing chapters” on the Story timeline for that book.
4. If the chapter title is missing or duplicated, the listing problem is in `PublicationCatalog`/`ChapterMap`, not in the recap logic.
5. Remember that out-of-order reading does not move backward: chapters behind the asking place are eligible, but later chapters are never included.

**Section sources**
- [0051-character-profiles-use-only-earlier-chapters.md:1-51](file://docs/adr/0051-character-profiles-use-only-earlier-chapters.md#L1-L51)
- [CodexViewModel.kt:230-340](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexViewModel.kt#L230-L340)
- [StoryController.kt:80-160](file://app/src/main/kotlin/com/chmouel/liseur/companion/StoryController.kt#L80-L160)

### Summarization timeouts

**Symptom:** The running summary stalls, or `StoryView.work.writing` stays true while no chapter progresses.

**Cause:** The summary lane is blocked while:

- A requested recap is waiting.
- Consent was revoked after the step was planned.
- The window cannot be formed because enough earlier chapters lack recaps.
- The scheduler gave way to background work.
- The write threw, producing a step-keyed `RecapFailure`.

**Resolution steps:**

1. Read `StoryView.work.waiting`, `work.working`, `work.batch`, `work.batches`, and `work.summarizing`.
2. If manual requests are blocking the summary, retry or cancel them through `summarizeChapter` or `summarizeMissing`.
3. If a specific step failed, inspect `StoryView.soFar.failed`. It contains the same failure view as character lookups, with host and model attached where available.
4. Call `writeStory()` again after storage recovers. The step key remains identifiable.
5. Use `stopStory()` when the entire Story event must end, including automatic work.
6. Verify `CompanionDetail` is present; a null or short length can prevent automatic planning from selecting a suitable step.

**Section sources**
- [StoryController.kt:180-267](file://app/src/main/kotlin/com/chmouel/liseur/companion/StoryController.kt#L180-L267)
- [RecapScheduler.kt:300-420](file://app/src/main/kotlin/com/chmouel/liseur/companion/RecapScheduler.kt#L300-L420)

### Stale recaps after library re-import

**Symptom:** After importing a modified EPUB, recaps or summaries remain associated with old chapters or do not match the new content.

**Cause:** Stored recaps and summaries are tied to `RecapIdentity`, which includes the content fingerprint, chapter boundaries, server ID, model, and format. A re-import that changes the EPUB usually produces a new content SHA.

**Resolution steps:**

1. Ensure the importer recomputes the book fingerprint and updates `BookFingerprintStore`.
2. Confirm `CompanionViewModel.attach` recomputes the SHA and creates a fresh `RecapScheduler`.
3. Note that the Story tab and summaries are scoped to the new SHA; the old ones stay in storage but will not match a different identity.
4. Be aware that `store.forBook(bookUrl, sha).watch()` switches streams when the SHA changes. Any collector created by an earlier book instance should be cancelled with the ViewModel.
5. After re-import, verify `CodexStage.SCANNING` returns to `COMPLETE`. A stalled scan leaves both `detail.scanned` and the story ceiling based on older progress.

**Section sources**
- [CompanionViewModel.kt:190-320](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionViewModel.kt#L190-L320)
- [CodexViewModel.kt:220-340](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexViewModel.kt#L220-L340)
- [0057-codex-tells-the-story-so-far.md:120-197](file://docs/adr/0057-codex-tells-the-story-so-far.md#L120-L197)

### Summary appears to overwrite itself or disappear

**Symptom:** A richer older summary is replaced, or the latest summary disappears after toggling settings or changing AI choices.

**Cause:** A saved summary is reused only when the node key, formats, content SHA, level, window, ordered inputs, and unit keys all remain valid. It must also lie below the ceiling for the current frozen scope. Changing the server, model, content SHA, or the asking place invalidates previously shown summaries.

**Resolution steps:**

1. Confirm the current frozen scope has not changed after navigation or peek.
2. Check whether the window now covers newer chapters and therefore needs rewriting.
3. Use `writeStory()` to regenerate the current window.
4. Avoid assuming the top-level summary is permanent; the Story card labels which chapters and dependency ranges it read.

**Section sources**
- [StoryController.kt:140-220](file://app/src/main/kotlin/com/chmouel/liseur/companion/StoryController.kt#L140-L220)
- [0057-codex-tells-the-story-so-far.md:80-160](file://docs/adr/0057-codex-tells-the-story-so-far.md#L80-L160)

### RecapScheduler confusion: WorkManager integration claim

**Important clarification:** The current `RecapScheduler` is **not** backed by Android `androidx.work.WorkManager`. It is an in-process coroutine loop driven by `CoroutineScope`, triggered by:

- `CompanionViewModel.attached` creation.
- `CompanionViewModel.shown(place, movement)`.
- `CompanionViewModel.peeking(origin)`.
- `RecapScheduler.request`, `summarize`, and `dropAutomatic`.
- Changes to tracking, foreground, settings, or consent.

If product requirements require background survival past process death, the integration should be added explicitly:

1. Define a unique work name per book and content SHA.
2. Schedule a constraint such as `WORKER_FOREGROUND_REQUIRED` or a network/connectivity condition depending on policy.
3. Persist recap queue state in Room before leaving the process.
4. On startup, restore the content SHA and reschedule only queued work.
5. Prevent overlapping executions by combining `UniqueWork` with `enqueueUniqueWork` and by storing a running-flag row.
6. Preserve the existing permission gate: only send material before the ceiling, even when work runs in the background.
7. Keep manual requested recaps separate from automatic story work so revocation of `story_auto_ok` does not delete what the reader tapped for.

Because this repository’s `RecapScheduler` lacks that bridge, callers should not assume WorkManager persistence. Test coverage should explicitly assert the coroutine-based loop and the `guard` cancellation semantics before introducing a worker.

**Section sources**
- [RecapScheduler.kt:200-481](file://app/src/main/kotlin/com/chmouel/liseur/companion/RecapScheduler.kt#L200-L481)
- [CompanionViewModel.kt:190-340](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionViewModel.kt#L190-L340)

## Conclusion

The story- and character-facing companion is safest because the frozen ceiling is applied early and checked repeatedly: when listing chapters, planning summaries, building the request gate, checking summary writability, and guarding every scheduled task. `CompanionViewModel` owns the book lifecycle and presents unified flows; `CodexViewModel` owns the device-local index and character pages; `StoryController` concentrates Story-tab state and summary automation; `RecapScheduler` guarantees a single running task across requests, summaries, and background recaps.

The most common operational issues arise from reading order, invalid chapter anchors, process restarts changing content identities, and overly optimistic assumptions about background scheduling. All of them have corresponding observables: `StoryView.chapter` statuses, `RecapActivity`, `CodexProgress`, failed entries, and SHA-backed identity changes. Once those fields are monitored, recovery is mostly about replaying the correct action — re-scanning, retapping Recap, rewriting the summary window, or restoring queue state when a background scheduler is introduced.