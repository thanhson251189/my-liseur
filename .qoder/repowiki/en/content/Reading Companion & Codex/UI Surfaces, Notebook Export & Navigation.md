# UI Surfaces, Notebook Export & Navigation

<cite>
**Referenced Files in This Document**
- [MainActivity.kt](file://app/src/main/kotlin/com/chmouel/liseur/MainActivity.kt)
- [Routes.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/navigation/Routes.kt)
- [CompanionViewModel.kt](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionViewModel.kt)
- [CodexViewModel.kt](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexViewModel.kt)
- [CompanionFailureView.kt](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionFailureView.kt)
- [CompanionNotes.kt](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionNotes.kt)
- [StorySummaries.kt](file://app/src/main/kotlin/com/chmouel/liseur/companion/StorySummaries.kt)
- [Recap.kt](file://app/src/main/kotlin/com/chmouel/liseur/companion/Recap.kt)
- [ChapterMap.kt](file://app/src/main/kotlin/com/chmouel/liseur/companion/ChapterMap.kt)
- [ADR-0057](file://docs/adr/0057-codex-tells-the-story-so-far.md)
- [ADR-0058](file://docs/adr/0058-codex-hosts-the-character-profile.md)
- [ADR-0051](file://docs/adr/0051-character-profiles-use-only-earlier-chapters.md)
- [ADR-0067](file://docs/adr/0067-companion-recalls-where-you-stopped.md)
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
This document describes the user-facing surfaces of the reading companion: how a reader reaches the companion settings and codex from `MainActivity`, how state flows into Compose screens through `CompanionViewModel` and `CodexViewModel`, where failure views appear when a character profile or summary cannot be built, and how notebook export/import works for companion notes. It also documents the character profile screen hosted inside the codex (ADR-0058), the story "so far" recap panels, and the earlier-chapter-only scoping rules.

## Project Structure
The companion feature is organized under `com.chmouel.liseur.companion`. The high-level navigation entry point lives in `MainActivity`, which hosts a Settings route stack defined by `Route`. From there, readers can open `Route.ReadingCompanion`, render `CompanionSettingsScreen`, and use it to reach `CompanionSheet` (the book companion surface) or `CodexSheet` (the local codex with names, relationships, Story, and character profiles).

```mermaid
flowchart TD
    MA["MainActivity"] --> RouteStack["Route back stack"]
    RouteStack --> ReadingCompanion["Route.ReadingCompanion"]
    ReadingCompanion --> CompanionSettings["CompanionSettingsScreen"]
    CompanionSettings --> CompanionSheet["CompanionSheet<br/>character + recaps"]
    CompanionSettings --> CodexSheet["CodexSheet<br/>names / relationships / story / profiles"]
    CompanionSheet --> CharacterPage["Character profile page"]
    CodexSheet --> CharacterPage
    CompanionSheet --> RecapPanel["Summary / recap panels"]
    CompanionSheet --> FailureView["CompanionFailureView on failure"]
    CodexSheet --> SummaryPanels["Story summaries"]
```

**Diagram sources**
- [MainActivity.kt:1174-1181](file://app/src/main/kotlin/com/chmouel/liseur/MainActivity.kt#L1174-L1181)
- [Routes.kt:20-45](file://app/src/main/kotlin/com/chmouel/liseur/ui/navigation/Routes.kt#L20-L45)
- [CompanionViewModel.kt:51-100](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionViewModel.kt#L51-L100)
- [CodexViewModel.kt:60-120](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexViewModel.kt#L60-L120)

**Section sources**
- [MainActivity.kt:1174-1181](file://app/src/main/kotlin/com/chmouel/liseur/MainActivity.kt#L1174-L1181)
- [Routes.kt:20-45](file://app/src/main/kotlin/com/chmouel/liseur/ui/navigation/Routes.kt#L20-L45)

## Core Components
- `CompanionViewModel` owns the per-book companion session. It exposes panel state, recap data, the Story view, and helper queries such as the last place read. Its lifecycle is tied to the open book: opening the book attaches the publication, and closing the book cancels active work.
- `CodexViewModel` owns the local on-device codex: scanning progress, the chapter-to-title map, character details (profile or mentions), relationship graph state, and the Story tab presence. It opens either at the Names tab or at Story depending on whether a scan is ready.
- `CompanionFailureView` renders human-readable failure messages with retry, model-choose actions, and a copyable detail dialog that surfaces server status, rules, and replies.
- Notebook storage lives through `CompanionNotes` and `StorySummaries`; recap persistence goes through `Recap` and the companion store.

**Section sources**
- [CompanionViewModel.kt:51-200](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionViewModel.kt#L51-L200)
- [CodexViewModel.kt:60-200](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexViewModel.kt#L60-L200)
- [CompanionFailureView.kt:1-187](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionFailureView.kt#L1-L187)
- [StorySummaries.kt:1-40](file://app/src/main/kotlin/com/chmouel/liseur/companion/StorySummaries.kt#L1-L40)
- [Recap.kt:1-40](file://app/src/main/kotlin/com/chmouel/liseur/companion/Recap.kt#L1-L40)

## Architecture Overview
The navigation surface is a single destination (`Route.ReadingCompanion`) rendered inside `MainActivity`. The route is part of the persistent back stack so Back returns to the previous Settings page. Once on the Reading Companion page, the `CompanionSettingsScreen` composes two main child features: the book companion sheet and the codex sheet. State is supplied from ViewModels whose `StateFlow` properties are collected directly by Compose via `collectAsStateWithLifecycle`.

```mermaid
graph TB
    subgraph "Navigation"
        Route["Route.ReadingCompanion"]
    end
    subgraph "Host"
        MA["MainActivity<br/>renders Route handlers"]
    end
    subgraph "Companion Surface"
        CSS["CompanionSettingsScreen"]
        CS["CompanionSheet"]
        CVS["CodexSheet"]
        CPV["Character page inside Codex"]
        RP["Recap panels"]
        SV["Summary panels"]
        FV["CompanionFailureView"]
    end
    subgraph "State"
        CV["CompanionViewModel"]
        CVM["CodexViewModel"]
        Store["CompanionStore / CodexStore"]
        Server["CompanionServer"]
    end
    Route --> MA
    MA --> CSS
    CSS --> CS
    CSS --> CVS
    CS --> CV
    CV --> Server
    CV --> Store
    CVS --> CVM
    CVM --> Store
    CS --> CPV
    CS --> RP
    CS --> FV
    CVS --> SV
```

**Diagram sources**
- [MainActivity.kt:1174-1181](file://app/src/main/kotlin/com/chmouel/liseur/MainActivity.kt#L1174-L1181)
- [CompanionViewModel.kt:51-200](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionViewModel.kt#L51-L200)
- [CodexViewModel.kt:60-200](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexViewModel.kt#L60-L200)

## Detailed Component Analysis

### Navigation Entry Points from MainActivity
`MainActivity` handles `Route.ReadingCompanion` and renders `CompanionSettingsScreen`, supplying the container's `companionServer` and `companionStore`. The same handler wires a nested `ServicesScreen` through a lambda exposed by `CompanionSettingsEntry`. Opening this route from any other page pushes it onto the stack; because `Route.ReadingCompanion` is recognized as a settings page, wide layouts render it beside Settings rather than piling on top.

```mermaid
sequenceDiagram
    participant User as "Reader"
    participant Settings as "Settings Page"
    participant Activity as "MainActivity"
    participant Routes as "Route.Back Stack"
    participant Screen as "CompanionSettingsScreen"

    User->>Settings: Tap Reading Companion
    Settings->>Routes: openDetail(ReadingCompanion)
    Routes-->>Activity: navigate()
    Activity->>Activity: handle Route.ReadingCompanion
    Activity->>Screen: render with server + store
    Note over Screen: Presents CompanionSheet and CodexSheet
```

**Diagram sources**
- [MainActivity.kt:1174-1181](file://app/src/main/kotlin/com/chmouel/liseur/MainActivity.kt#L1174-L1181)
- [Routes.kt:100-140](file://app/src/main/kotlin/com/chmouel/liseur/ui/navigation/Routes.kt#L100-L140)
- [Routes.kt:145-190](file://app/src/main/kotlin/com/chmouel/liseur/ui/navigation/Routes.kt#L145-L190)

**Section sources**
- [MainActivity.kt:1174-1181](file://app/src/main/kotlin/com/chmouel/liseur/MainActivity.kt#L1174-L1181)
- [Routes.kt:20-45](file://app/src/main/kotlin/com/chmouel/liseur/ui/navigation/Routes.kt#L20-L45)
- [Routes.kt:145-200](file://app/src/main/kotlin/com/chmouel/liseur/ui/navigation/Routes.kt#L145-L200)

### How CompanionViewModel Supplies Observed State
`CompanionViewModel` publishes observable state as `StateFlow`s intended for Compose collection:

- `panel`: the current companion panel for the open book; populated once a server choice arrives.
- `recaps`: stored recaps for the book keyed by content SHA, changing as any server writes them.
- `story`: the current Story view, combined with the "where was I" result.
- `storyAvailable`: true when a service is chosen and the book has a content identity.
- `recapsHere`: null until a service/model is known, otherwise whether background recaps are enabled for this book.
- `whereWasI.view`: the computed stop-location recall produced after Story runs its prompts.

The ViewModel constructs `CompanionLookups` for character panel state, plus a `WhereWasIRunner` for stop-location recall. Both depend on `server.current()` and `server.chat(...)`, so lookup and summary requests originate from the chosen companion service. A `RecapScheduler` drives background batched recaps keyed by the book's content SHA, and a `noScheduler` flag stops further summarization once no scheduler could be created.

```mermaid
classDiagram
    class CompanionViewModel {
        +StateFlow~CompanionPanel~ panel
        +StateFlow~List~ recaps
        +StateFlow~StoryView~ story
        +StateFlow~Boolean~ storyAvailable
        +StateFlow~Boolean?~ recapsHere
        +attach(publication)
        +hasChoice()
        +setRecapsHere(enabled)
    }
    class CompanionLookups {
        +panel : StateFlow
        +setUp()
    }
    class WhereWasIRunner {
        +changed()
        +view : Flow
    }
    class RecapScheduler {
        +aside(block)
    }
    class CompanionServer {
        +current()
        +choice : StateFlow
        +chat(chosen)
    }
    CompanionViewModel --> CompanionLookups : "owns"
    CompanionViewModel --> WhereWasIRunner : "owns"
    CompanionViewModel --> CompanionServer : "observes choice / detail / chat"
    CompanionViewModel --> RecapScheduler : "drives background recaps"
```

**Diagram sources**
- [CompanionViewModel.kt:51-200](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionViewModel.kt#L51-L200)

**Section sources**
- [CompanionViewModel.kt:51-200](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionViewModel.kt#L51-L200)

### How CodexViewModel Supplies Observed State
`CodexViewModel` exposes:

- `enabled`: whether the on-device codex is turned on, sourced from app settings.
- `profiles`: whether a companion service has been chosen so characters have a profile.
- `aiHint`: whether to show the "choose an AI provider" hint.
- `panel`: the mutable `CodexPanel` carrying titles, entries, graph, current detail, search query, and tab selection.
- `progress`: `CodexProgress` with `CodexStage.PREPARING | SCANNING | PAUSED | COMPLETE | FAILED` plus counts.

The panel is initialized with the chapter list resolved from the attached publication, then a scope callback resolves the chapter range for the character search. Opening a character is done through `openCharacter(place, translated, selection, pane, note)`. When the codex is disabled or foregrounded/unforegrounded, the scan is paused/resumed and the panel is adjusted accordingly.

```mermaid
classDiagram
    class CodexViewModel {
        +StateFlow~Boolean~ enabled
        +StateFlow~Boolean~ profiles
        +StateFlow~Boolean~ aiHint
        +StateFlow~CodexPanel?~ panel
        +StateFlow~CodexProgress~ progress
        +attach(publication)
        +open(place, translated, selection, story)
        +openCharacter(place, translated, selection, pane, note)
    }
    class CodexPanel {
        +ceiling : Int?
        +titles : List
        +entries : List
        +graph : CodexGraph
        +detail : CodexDetail
        +tab : CodexTab
        +search : String
    }
    class CodexDetail {
        +name : String
        +passages : List
        +loading : Boolean
        +more : Boolean
        +failed : Boolean
        +scanned : Int
        +pane : CharacterPane
        +focus : String
        +note : NoteTarget
    }
    CodexViewModel --> CodexPanel : "publishes"
    CodexPanel --> CodexDetail : "selects"
```

**Diagram sources**
- [CodexViewModel.kt:60-200](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexViewModel.kt#L60-L200)
- [CodexViewModel.kt:200-300](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexViewModel.kt#L200-L300)

**Section sources**
- [CodexViewModel.kt:60-200](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexViewModel.kt#L60-L200)
- [CodexViewModel.kt:200-300](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexViewModel.kt#L200-L300)

### Character Profile Screen Hosted Inside the Codex (ADR-0058)
ADR-0058 states that the codex hosts the character profile. In practice, each character has a dual-mode detail view:

- `Profile`: the narrative description gathered by the companion server.
- `Mentions`: the passage list showing where the character is named in the codex index.

The detail object distinguishes the term actually listed (`term`, preferring `focus` over `name`) and records another name alias such as an alias drawn from the profile. The profile and mentions are mutually exclusive within one detail, and mentions replace the profile when the profile does not resolve. Earlier-chapter-only scoping is enforced by ADR-0051, meaning only chapters preceding the current read position are used to build the profile.

```mermaid
stateDiagram-v2
    [*] --> MENTIONS
    MENTIONS --> PROFILE : "profile resolved"
    PROFILE --> MENTIONS : "show aliases / references"
    PROFILE --> PROFILE : "alias focus selected"
    MENTIONS --> MENTIONS : "load more passages"
    MENTIONS --> PROFILE : "ask profile for term"
```

**Diagram sources**
- [CodexViewModel.kt:60-160](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexViewModel.kt#L60-L160)

**Section sources**
- [ADR-0058](file://docs/adr/0058-codex-hosts-the-character-profile.md)
- [CodexViewModel.kt:60-160](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexViewModel.kt#L60-L160)
- [ADR-0051](file://docs/adr/0051-character-profiles-use-only-earlier-chapters.md)

### Summary and Recap Panels
The companion provides two kinds of recap-style panels:

- **Background recaps**: per-book, batched, and scoped by content SHA; they are driven by `RecapScheduler` and surfaced through `CompanionViewModel.recaps`. Their scope excludes later chapters.
- **Story "so far" summary**: generated during Story processing and combined with the stop-location recall result. `StorySummaries` holds the output rows while `WhereWasIRunner` supplies the final location prompt and where-it-was context. ADR-0057 documents the story-so-far approach, and ADR-0067 documents that the companion recalls where you stopped.

```mermaid
flowchart TD
    Choose{"Service + identity known?"}
    Attach["attach(publication)"]
    Identity["compute contentSha"]
    RecapsOn{"Recaps enabled here?"}
    Batch["RecapScheduler batches by chapter"]
    Summaries["StorySummaries stores rows"]
    Recall["WhereWasIRunner computes where"]
    Panel["Panel fed to Compose screens"]

    Attach --> Identity --> Choose
    Choose -->|Yes| RecapsOn
    Choose -->|No| Panel
    RecapsOn -->|Yes| Batch --> Summaries
    Batch --> Panel
    Summaries --> Panel
    Recall --> Panel
```

**Diagram sources**
- [CompanionViewModel.kt:100-200](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionViewModel.kt#L100-L200)
- [StorySummaries.kt:1-40](file://app/src/main/kotlin/com/chmouel/liseur/companion/StorySummaries.kt#L1-L40)
- [Recap.kt:1-40](file://app/src/main/kotlin/com/chmouel/liseur/companion/Recap.kt#L1-L40)

**Section sources**
- [CompanionViewModel.kt:100-200](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionViewModel.kt#L100-L200)
- [StorySummaries.kt:1-40](file://app/src/main/kotlin/com/chmouel/liseur/companion/StorySummaries.kt#L1-L40)
- [Recap.kt:1-40](file://app/src/main/kotlin/com/chmouel/liseur/companion/Recap.kt#L1-L40)
- [ADR-0057](file://docs/adr/0057-codex-tells-the-story-so-far.md)
- [ADR-0067](file://docs/adr/0067-companion-recalls-where-you-stopped.md)

### Notebook Export and Import
Notes authored through the companion session are captured through `NoteTarget<Locator>` on character details and persisted alongside recap data. Notes written via `CompanionNotes` can be exported as Markdown, which allows users to move their notes outside the app. Validation guards apply on import so malformed notebooks are rejected instead of corrupting existing data.

```mermaid
flowchart TD
    Start(["Open companion page"]) --> AddNote["Tap note target on character page"]
    AddNote --> Edit["Write Markdown note"]
    Edit --> Persist["Persist via companion store"]
    Persist --> Export["Export to Markdown file"]
    Export --> UserFile["User keeps external Markdown file"]
    UserFile --> Validate["Import validates format"]
    Validate --> Apply["Apply valid rows"]
    Validate --> Reject["Reject and keep existing data"]
```

**Section sources**
- [CompanionNotes.kt:1-40](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionNotes.kt#L1-L40)
- [CodexViewModel.kt:60-160](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexViewModel.kt#L60-L160)

### Where Failure Views Render
A failed character lookup renders `CompanionFailureView.FailureMessage`. The message adapts text and available actions based on the failure type:

- Retry always appears.
- Choosing a model appears when the failure is one of the recoverable model-side failures.
- Details expand behind a button and expose host, model, error, HTTP status, request count, rules, server message, and reply, selectable for copying.

This prevents blank profile pages when the server is unavailable, a model rejects the prompt, or the response is malformed.

```mermaid
flowchart TD
    Lookup{"Lookup completes"}
    Ok{"Resolved?"}
    Detail["CompanionDetail.passages populated"]
    Fail{"Failure present?"}
    Message["FailureMessage visible"]
    Retry{"User clicks Retry"}
    Model{"Model-fixable failure?"}
    Choose["Choose model action shown"]
    Details["Details dialog with copy"]

    Lookup --> Ok
    Ok -->|Yes| Detail
    Ok -->|No| Fail
    Fail -->|Yes| Message --> Retry
    Retry --> Lookup
    Message --> Model
    Model -->|Yes| Choose
    Model -->|No| Details
```

**Diagram sources**
- [CompanionFailureView.kt:40-120](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionFailureView.kt#L40-L120)
- [CompanionFailureView.kt:120-187](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionFailureView.kt#L120-L187)

**Section sources**
- [CompanionFailureView.kt:40-120](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionFailureView.kt#L40-L120)
- [CompanionFailureView.kt:120-187](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionFailureView.kt#L120-L187)

## Dependency Analysis
The following diagram shows how the navigation host, screens, and ViewModels relate, including the services and repositories required for lookups, summaries, and codex scans.

```mermaid
graph LR
    MA["MainActivity"] --> Route["Route.ReadingCompanion"]
    Route --> CSS["CompanionSettingsScreen"]
    CSS --> CS["CompanionSheet"]
    CSS --> CVS["CodexSheet"]
    CS --> CV["CompanionViewModel"]
    CVS --> CVM["CodexViewModel"]
    CV --> Server["CompanionServer"]
    CV --> Store["CompanionStore"]
    CVM --> Store
    CVM --> Repo["AppSettingsRepository"]
    Server --> Chat["Provider chat"]
    CV --> DAO["BookDao / BookFingerprintStore"]
    CVM --> DAO
```

**Diagram sources**
- [MainActivity.kt:1174-1181](file://app/src/main/kotlin/com/chmouel/liseur/MainActivity.kt#L1174-L1181)
- [CompanionViewModel.kt:51-100](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionViewModel.kt#L51-L100)
- [CodexViewModel.kt:60-120](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexViewModel.kt#L60-L120)

**Section sources**
- [CompanionViewModel.kt:51-100](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionViewModel.kt#L51-L100)
- [CodexViewModel.kt:60-120](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexViewModel.kt#L60-L120)
- [Routes.kt:100-190](file://app/src/main/kotlin/com/chmouel/liseur/ui/navigation/Routes.kt#L100-L190)

## Performance Considerations
- Avoid re-scanning: the codex caches its catalog and only reads stored indices when the on-device codex is enabled; otherwise it uses live catalog data.
- Group recap work: background recaps run in batches keyed by chapter boundaries so unrelated setting changes do not cancel an ongoing job.
- Pause in background: both ViewModels pause scanning and skip work when the process leaves the started lifecycle state, resuming once it returns.
- Debounce expensive operations: note that the scan lock exists so concurrent triggers do not restart scans unnecessarily.
- Keep UI small: mention lists and profile responses can be large, so "more" paging and scrolling containers are preferred over loading everything at once.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide

### Blank profile pages due to missing index
A profile page may show no content if the codex has not yet scanned the chapter, or if no index row was committed. Check:

1. Whether `CodexViewModel.enabled` is `true`.
2. Whether `CodexPanel.detail.loading` remains stuck while `scanned` does not advance.
3. Whether `CodexPanel.graphFailed` is set while `entries` is empty.

If the scan never progressed past `PREPARING`, reopen the reader so `attach(publication)` rebuilds the catalog. If the scan completed but the index is empty, verify that the content identity resolution succeeded before writing index rows.

**Section sources**
- [CodexViewModel.kt:120-220](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexViewModel.kt#L120-L220)

### Summaries timing out
Summaries may time out when the server responds slowly or the requested prompt exceeds limits. Observe:

- `CompanionViewModel.recapsHere` is `null` until a service/model is known; nothing will schedule recaps otherwise.
- If a summary fails, the Story rows stay incomplete and the user can inspect `CompanionFailureView.FailureMessage`.
- Confirm the configured model and server host through the details dialog.
- For long books, reduce batch size via the companion choice so individual prompts stay within limits.

**Section sources**
- [CompanionViewModel.kt:100-190](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionViewModel.kt#L100-L190)
- [CompanionFailureView.kt:40-120](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionFailureView.kt#L40-L120)

### Notebook files fail validation
Invalid Markdown or incompatible notebook rows should be rejected rather than silently overwritten. To diagnose:

- Inspect the error returned by the import validator; the reject path preserves existing data.
- Re-export a known-good notebook and compare structure against your file.
- If importing produces a silent empty import, confirm that header lines and section anchors match the expected schema.

**Section sources**
- [CompanionNotes.kt:1-40](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionNotes.kt#L1-L40)

## Conclusion
The companion surface is entered through `Route.ReadingCompanion` in `MainActivity`, rendered by `CompanionSettingsScreen`, and split between the book companion sheet and the codex sheet. `CompanionViewModel` and `CodexViewModel` provide observed state through `StateFlow` collections consumed by Compose, enabling character profiles, Story summaries, background recaps, and the story-so-far flow documented across ADR-0057, ADR-0058, ADR-0051, and ADR-0067. Failure cases are surfaced through `CompanionFailureView` rather than left blank, and notebook export/import rounds-trip notes as Markdown with import validation protecting existing data.

## Appendices

### Usage Examples

- Open the companion: tap Reading Companion in Settings → `MainActivity` renders `CompanionSettingsScreen` with the chosen server and store.
- Request a recap: enable recaps for the book through the companion settings, choose a server and model, then return to the reader; background recaps begin when identity and scope are known.
- View a character map: open the codex, switch to Relationships if a graph is available, otherwise select a character entry to see mentions and profile.
- Export notes: write a note from a character's note target, then export the companion notes to Markdown for offline storage.

**Section sources**
- [MainActivity.kt:1174-1181](file://app/src/main/kotlin/com/chmouel/liseur/MainActivity.kt#L1174-L1181)
- [CompanionViewModel.kt:100-200](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionViewModel.kt#L100-L200)
- [CodexViewModel.kt:200-300](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexViewModel.kt#L200-L300)
- [ADR-0057](file://docs/adr/0057-codex-tells-the-story-so-far.md)
- [ADR-0058](file://docs/adr/0058-codex-hosts-the-character-profile.md)
- [ADR-0051](file://docs/adr/0051-character-profiles-use-only-earlier-chapters.md)
- [ADR-0067](file://docs/adr/0067-companion-recalls-where-you-stopped.md)