# Pre-Translation Planner

<cite>
**Referenced Files in This Document**
- [PreTranslateController.kt](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateController.kt)
- [PreTranslateEngine.kt](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateEngine.kt)
- [PreTranslatePlan.kt](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslatePlan.kt)
- [SessionFallbackPageTranslationCache.kt](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/SessionFallbackPageTranslationCache.kt)
- [PreTranslateService.kt](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateService.kt)
- [PreTranslateReaderHooks.kt](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateReaderHooks.kt)
- [PreTranslateUi.kt](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateUi.kt)
- [AppContainer.kt](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt)
- [AccountTranslationClears.kt](file://app/src/main/kotlin/com/chmouel/liseur/translate/AccountTranslationClears.kt)
- [KeptTranslations.kt](file://app/src/main/kotlin/com/chmouel/liseur/translate/KeptTranslations.kt)
- [SavedTranslations.kt](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt)
- [0046-translated-sentences-are-kept-on-the-phone.md](file://docs/adr/0046-translated-sentences-are-kept-on-the-phone.md)
- [0050-clearing-translations-reaches-the-account.md](file://docs/adr/0050-clearing-translations-reaches-the-account.md)
- [0062-whole-book-translations-stay-on-the-phone.md](file://docs/adr/0062-whole-book-translations-stay-on-the-phone.md)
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
This document explains the pre-translation planner subsystem that prepares sentence-level translations for e-book reading. It covers bulk and whole-book translation planning, job orchestration, progress and cancellation propagation, and how results are written into the translation cache database alongside coarse positions. The design spans a reader-scoped "ahead chapters" loop that translates N upcoming chapters behind the visible page, and an independent foreground service-driven whole-book pass that walks the EPUB ahead of time.

## Project Structure
The pre-translation planner lives under the `mypretranslate` package and collaborates with the translation cache layer. Key responsibilities are split across classes so that planning, scheduling, UI exposure, persistence, and platform constraints stay separated:

- `PreTranslatePlan` declares modes, pause reasons, states, and ordering rules.
- `PreTranslateController` owns the coroutine scope, active spec, counters, and lifecycle methods exposed to settings and the reader hooks.
- `preTranslateChapter` (in `PreTranslateEngine`) is the per-chapter dispatch loop that drives sentence requests through the translator and cache.
- `SessionFallbackPageTranslationCache` is a stamp-aware in-memory fallback around `PageTranslationCache`.
- `PreTranslateReaderHooks` wires the reader's current locator, visibility state, and settings changes into controller calls.
- `PreTranslateService` keeps whole-book passes alive as a `dataSync` foreground service.
- `PreTranslateUi.kt` exposes mode selection, ahead chapter controls, on-device-only safeguard, and live status controls.

```mermaid
graph TB
    subgraph "UI Layer"
        UI["PreTranslateUi"]
        ReaderHooks["PreTranslateReaderHooks"]
    end

    subgraph "Planning & Orchestration"
        Controller["PreTranslateController"]
        Plan["PreTranslatePlan"]
        Engine["preTranslateChapter<br/>(PreTranslateEngine)"]
        Service["PreTranslateService"]
        Fallback["SessionFallbackPageTranslationCache"]
    end

    subgraph "Translation Runtime"
        Translator["SentenceTranslator / SentenceRequests"]
        Cache["PageTranslationCache (SavedTranslations)"]
    end

    UI --> Controller
    ReaderHooks --> Controller
    Service --> Controller
    Controller --> Plan
    Controller --> Engine
    Engine --> Translator
    Engine --> Cache
    Cache --> Fallback
```

**Diagram sources**
- [PreTranslateController.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateController.kt#L1-L200)
- [PreTranslateEngine.kt:1-115](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateEngine.kt#L1-L115)
- [PreTranslatePlan.kt:1-185](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslatePlan.kt#L1-L185)
- [SessionFallbackPageTranslationCache.kt:1-72](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/SessionFallbackPageTranslationCache.kt#L1-L72)
- [PreTranslateService.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateService.kt#L1-L200)
- [PreTranslateReaderHooks.kt:1-117](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateReaderHooks.kt#L1-L117)

**Section sources**
- [PreTranslateController.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateController.kt#L1-L200)
- [PreTranslateEngine.kt:1-115](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateEngine.kt#L1-L115)
- [PreTranslatePlan.kt:1-185](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslatePlan.kt#L1-L185)
- [SessionFallbackPageTranslationCache.kt:1-72](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/SessionFallbackPageTranslationCache.kt#L1-L72)
- [PreTranslateService.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateService.kt#L1-L200)
- [PreTranslateReaderHooks.kt:1-117](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateReaderHooks.kt#L1-L117)
- [PreTranslateUi.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateUi.kt#L1-L200)

## Core Components
The planner centers on four collaborating components:

- `PreTranslateController`: creates/specs jobs, computes execution order, tracks progress counters, propagates cancellation, exposes `syncReaderWindow`, `pause`, `resume`, `stop`, and `stopAheadForBook`.
- `PreTranslatePlan`: defines `PreTranslateMode` (`OFF`, `AHEAD_CHAPTERS`, `WHOLE_BOOK`), states (`Idle`, `Running`, `Paused`, `Completed`), pause reasons, identity keys, and the chapter ordering function `orderedChapterIndices`.
- `preTranslateChapter` (engine): iterates sentences, resolves identities, checks cache, handles refusals and length violations, yields while the visible page is busy, and writes successful answers back to the cache.
- `SessionFallbackPageTranslationCache`: mirrors writes to an in-memory LRU bounded by capacity and invalidates on delegate stamp advances, giving open-book restarts a fast retry path without re-decoding.

**Section sources**
- [PreTranslateController.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateController.kt#L1-L200)
- [PreTranslatePlan.kt:1-185](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslatePlan.kt#L1-L185)
- [PreTranslateEngine.kt:1-115](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateEngine.kt#L1-L115)
- [SessionFallbackPageTranslationCache.kt:1-72](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/SessionFallbackPageTranslationCache.kt#L1-L72)

## Architecture Overview
The pre-translation flow has two overlapping paths:

1. **Reader-aligned ahead chapters**: `PreTranslateReaderHooks` observes the reader locator, page translation state, and settings, then calls `PreTranslateController.syncReaderWindow`. The controller decides whether to start or replace a running job, computes the ordered indices, and delegates sentence-level work to `preTranslateChapter`. While the reader is actively translating a visible page, background chapters yield until `visiblePageBusy` becomes false.

2. **Whole-book foreground pass**: When the chosen mode is `WHOLE_BOOK`, the same controller triggers a self-contained service-backed run. `PreTranslateService` promotes the work to a `dataSync` foreground service, collects state updates to keep the notification current, and uses a wake lock bounded by Android's 6-hour data sync limit.

```mermaid
sequenceDiagram
    participant Reader as "PreTranslateReaderHooks"
    participant Ctrl as "PreTranslateController"
    participant Plan as "PreTranslatePlan"
    participant Eng as "preTranslateChapter"
    participant Svc as "PreTranslateService"
    participant T as "SentenceTranslator"
    participant C as "PageTranslationCache"

    Reader->>Ctrl: syncReaderWindow(bookUrl, publication, currentIndex, source, target, mode, ahead, identityKey)
    Ctrl->>Plan: orderedChapterIndices(currentIndex, totalChapters, mode, ahead)
    alt Mode == WHOLE_BOOK
        Ctrl->>Svc: promote foreground run
        Svc-->>Ctrl: collect state updates
    end
    loop For each ordered chapter
        Ctrl->>Eng: preTranslateChapter(sentences, targetHref, translator, requests, cache, visiblePageBusy, onSentenceDone)
        Eng->>T: translate(sentence.text, context, identity, facts)
        Eng->>C: cache.put(request.key, answer.text, lookup.stamp)
        Eng-->>Ctrl: ChapterTranslateStats(translated, cached, failed)
        Ctrl-->>Reader: StateFlow(Running/Paused/Completed)
    end
```

**Diagram sources**
- [PreTranslateReaderHooks.kt:1-117](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateReaderHooks.kt#L1-L117)
- [PreTranslateController.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateController.kt#L1-L200)
- [PreTranslatePlan.kt:1-185](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslatePlan.kt#L1-L185)
- [PreTranslateEngine.kt:1-115](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateEngine.kt#L1-L115)
- [PreTranslateService.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateService.kt#L1-L200)

## Detailed Component Analysis

### PreTranslatePlan — plan descriptions, ordering, and classification
`PreTranslatePlan` is the declarative contract for what to translate and in which direction:

- `PreTranslateMode` expresses intent: `OFF`, rolling `AHEAD_CHAPTERS`, or `WHOLE_BOOK`.
- `PreTranslateState` carries readout fields such as `currentChapterNumber`, `completedChapters`, `translatedSentences`, `cachedSentences`, `failedSentences`, and `skippedChapters`. `Paused` additionally stores `resumeChapterIndex`, `resumePosition`, and `reason`.
- `orderedChapterIndices` produces the execution order:
  - `AHEAD_CHAPTERS`: `[currentIndex .. min(currentIndex + aheadChapters, totalChapters - 1)]`.
  - `WHOLE_BOOK`: forward from `currentIndex` through `totalChapters - 1`, then preceding `[0 .. currentIndex - 1]`, so upcoming chapters complete first.
- `shouldAutoPreTranslate` gates auto-launch based on mode, `onDeviceOnly`, and destination.
- `preTranslateIdentityKey` extracts only settings that change raw translation output; display-only toggles do not restart a background job.
- `classifyPreTranslateError` maps `TranslationError` variants to `PreTranslateErrorKind`, returning `null` when a failure is isolated to one sentence so the pass continues.

```mermaid
flowchart TD
    Start(["orderedChapterIndices"]) --> Validate{"totalChapters > 0?<br/>and currentIndex in range?"}
    Validate -->|No| Empty["return emptyList()"]
    Validate -->|Yes| Branch{"mode"}
    Branch -->|OFF| Empty
    Branch -->|AHEAD_CHAPTERS| Ahead["[currentIndex .. min(currentIndex + aheadChapters, totalChapters - 1)]"]
    Branch -->|WHOLE_BOOK| Whole["forward [currentIndex..total-1]<br/>then preceding [0..currentIndex-1]"]
    Empty --> End([Exit])
    Ahead --> End
    Whole --> End
```

**Diagram sources**
- [PreTranslatePlan.kt:1-185](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslatePlan.kt#L1-L185)

**Section sources**
- [PreTranslatePlan.kt:1-185](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslatePlan.kt#L1-L185)

### PreTranslateController — orchestration, job spec, and state
The controller is the user-facing entry point and the process coordinator:

- Holds a `CoroutineScope(SupervisorJob() + Dispatchers.IO)` for background work.
- Tracks `activeSpec`, `RunCounters`, and `openPublicationRef` under a single lock to avoid races between starting and pausing.
- `syncReaderWindow` builds a `JobSpec`, guards against redundant starts for the same book/mode/source/target/identity, and delegates to `startJobLocked`.
- `stopAheadForBook` cancels only reader-scoped ahead-of-reader runs, leaving whole-book foreground jobs untouched.
- `stopForBook` stops any active mode tied to a specific book URL.
- `pause`, `resume`, and `onModeChanged` / `onAheadChaptersChanged` / `onOnDeviceOnlyChanged` drive state transitions and cancel/recreate jobs when configuration diverges.
- Exposes `StateFlow<PreTranslateState>` and `StateFlow<Boolean>` for `visiblePageBusy` so Compose consumers can observe progress and defer work while the visible page translates.

#### Class model
```mermaid
classDiagram
    class PreTranslateController {
        -appContext
        +prefs
        -scope
        -stateLock
        -_state
        -_visiblePageBusy
        -activeJob
        -activeSpec
        -activeCounters
        -activeDestination
        -suppressedBookUrl
        -openPublicationRef
        +syncReaderWindow(...)
        +stopAheadForBook(url)
        +stopForBook(url)
        +pause()
        +resume()
        +stop(suppressCurrentBook)
        +setVisiblePageBusy(busy)
        +onModeChanged(mode)
        +onAheadChaptersChanged()
        +onOnDeviceOnlyChanged(onDeviceOnly)
    }

    class JobSpec {
        +bookUrl : String
        +mode : PreTranslateMode
        +chapterAnchor : Int
        +aheadChapters : Int
        +source : String?
        +target : String
        +identityKey : List~Any~?
    }

    class RunCounters {
        +bookTitle : String?
        +totalChapters : Int
        +anchorChapterIndex : Int
        +resumePosition : Int
        +completedChapters : Int
        +translated : Int
        +cached : Int
        +failed : Int
        +skippedChapters : Int
        +currentChapterIndex : Int
    }

    class PreTranslatePlan {
        <<enum>> PreTranslateMode
        <<interface>> PreTranslateState
        <<function>> orderedChapterIndices(...)
        <<function>> shouldAutoPreTranslate(...)
        <<function>> classifyPreTranslateError(...)
        <<function>> preTranslateIdentityKey(snapshot)
    }

    PreTranslateController --> PreTranslatePlan : "uses"
```

**Diagram sources**
- [PreTranslateController.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateController.kt#L1-L200)
- [PreTranslatePlan.kt:1-185](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslatePlan.kt#L1-L185)

**Section sources**
- [PreTranslateController.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateController.kt#L1-L200)

### preTranslateChapter — sentence dispatch, caching, and error handling
The engine loop drives one chapter's worth of sentences and returns statistics:

- Reads sentences sequentially until the target href changes.
- Resolves translator identity at call site to detect mid-sentence setting/model switches; if the identity changed, the loop aborts early so the controller restarts with the new configuration.
- Checks the cache before calling the translator. Hits increment the cached counter; refusals increment the failed counter.
- When the visible page is busy, it awaits `visiblePageBusy.first { !it }` so reading priority wins.
- Wraps translation in `cache.request(identity)` with idempotent retries: if another caller obtained the identity first, it short-circuits; if translation fails due to transient errors classified as retriable, the request is retried automatically. Non-classified errors fail the sentence and continue.
- Applies `checkTranslationLength` after success; violations are counted as failures.
- Only writes through `cache.put` when the answer matches the expected identity.

```mermaid
flowchart TD
    Enter(["preTranslateChapter(sentences, targetHref, ...)"]) --> Next["sentence = sentences.next()"]
    Next --> HasNext{"Has next sentence?"}
    HasNext -->|No| Stats["Return ChapterTranslateStats"]
    HasNext -->|Yes| MatchHref{"sentence.href == targetHref?"}
    MatchHref -->|No| Stats
    MatchHref -->|Yes| CacheGet["lookup = cache.get(request.key)"]
    CacheGet --> Hit{"lookup.translation != null?"}
    Hit -->|Yes| Cached["cached++ ; onSentenceDone(cached=true)"]
    Hit -->|No| Refused{"lookup.refused?"}
    Refused -->|Yes| Failed["failed++ ; onSentenceDone(failed=true)"]
    Refused -->|No| BusyCheck{"visiblePageBusy?"}
    BusyCheck -->|Yes| WaitBusy["await visiblePageBusy.first { !it }"]
    BusyCheck -->|No| Identity{"translator.answering() still identity?"}
    WaitBusy --> Identity
    Identity -->|No| LoopNext["continue outer loop"]
    Identity -->|Yes| DoTranslate["cache.request{ translate(sentence, ...) }"]
    DoTranslate --> LengthOk{"checkTranslationLength ok?"}
    LengthOk -->|No| FailLen["failed++ ; break"]
    LengthOk -->|Yes| Write{"answer.by == identity && translator.answering() == identity?"}
    Write -->|Yes| Put["cache.put(key, text, stamp)<br/>translated++"]
    Write -->|No| Abort["return stats (restart with new config)"]
    Put --> LoopNext
    FetchFailed["classifiedTransient -> retry via cache.request"] --> DoTranslate
    FetchFailed2["non-classified -> mark failed"] --> Failed
    CacheGet --> RetryLoop["retries within 30 minutes / server wait"] --> DoTranslate
    Stats --> Exit(["Exit"])
    LoopNext --> Next
```

**Diagram sources**
- [PreTranslateEngine.kt:1-115](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateEngine.kt#L1-L115)

**Section sources**
- [PreTranslateEngine.kt:1-115](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateEngine.kt#L1-L115)

### SessionFallbackPageTranslationCache — stamp-aware in-memory fallback
Wraps `PageTranslationCache` to amortize lookups inside a single open book session:

- `get` first consults the delegate. If the delegate returned a miss (stamp-based), it looks in the internal `LinkedHashMap` whose eviction is bounded by `DEFAULT_CAPACITY`.
- `put` forwards the write to the delegate and also caches it locally unless the stamp equals `MISSED_STAMP`.
- On any delegate stamp advance (for example after clear, model switch, or `SavedTranslations.clear()`), the local map is cleared so stale keys are never served.
- Uses a `Mutex` to protect the map against concurrent reads/writes and a custom elision callback to enforce the capacity bound.

```mermaid
classDiagram
    class PageTranslationCache {
        <<interface>>
        +request(identity, work)
        +get(key) Lookup
        +put(key, value, stamp)
    }

    class SessionFallbackPageTranslationCache {
        -delegate : PageTranslationCache
        -lock : Mutex
        -lastStamp : Long?
        -entries : LinkedHashMap<String,String>
        +get(key) Lookup
        +put(key, value, stamp)
        +request(identity, work)
    }

    PageTranslationCache <|.. SessionFallbackPageTranslationCache : "wraps"
```

**Diagram sources**
- [SessionFallbackPageTranslationCache.kt:1-72](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/SessionFallbackPageTranslationCache.kt#L1-L72)

**Section sources**
- [SessionFallbackPageTranslationCache.kt:1-72](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/SessionFallbackPageTranslationCache.kt#L1-L72)

### PreTranslateService — foreground retention for whole-book passes
Keeps a whole-book pass alive when the reader switches apps or the screen turns off:

- Promotes to a `dataSync` foreground service with a low-importance notification channel.
- Collects `controller.state` to update the notification at most every ~700 ms and to stop itself when the state leaves `Running`.
- Acquires a `PARTIAL_WAKE_LOCK` bounded to Android 15's 6-hour data sync limit and releases it both on explicit pause/stop and in `finally`.
- Supports pause and stop intents from the notification and defers to the controller for semantic semantics.

```mermaid
stateDiagram-v2
    [*] --> Idle
    Idle --> Running : "onStartCommand(START)"
    Running --> Running : "collect state updates<br/>update notification"
    Running --> Paused : "ACTION_PAUSE -> controller.pause()"
    Paused --> Running : "resume()"
    Running --> Stopped : "ACTION_STOP -> controller.stop()"
    Paused --> Stopped : "releaseWakeLock + stopSelfResult()"
    Stopped --> [*]
```

**Diagram sources**
- [PreTranslateService.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateService.kt#L1-L200)

**Section sources**
- [PreTranslateService.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateService.kt#L1-L200)

### PreTranslateReaderHooks — wiring reader session into the planner
The composable hook avoids pushing logic into the heavy reader screen (to stay under the JVM method limit) and mirrors exactly the previous effect keys:

- Observes `pageTranslation`, `reflowableText`, `bookUrl`, current chapter index derived from `navigator.currentLocator`, mode, ahead count, and on-device flag.
- Emits `visiblePageBusy` into the controller whenever the active page translation state indicates translating.
- Calls `syncReaderWindow` when all gating conditions hold (reader active, reflowable, valid book and chapter, and automatic pre-translation allowed). Otherwise it calls `stopAheadForBook`.
- Cancels observer effects on disposal to reset `visiblePageBusy` and release the ahead job for the leaving book.

**Section sources**
- [PreTranslateReaderHooks.kt:1-117](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateReaderHooks.kt#L1-L117)

### PreTranslateUi — settings surface and live controls
Renders the mode segment (Off / Ahead Chapters / Whole Book), the adjustable ahead-chapters slider, the on-device-only toggle, and a status card with play/pause/stop actions. It subscribes to `controller.prefs.mode`, `aheadChapters`, `onDeviceOnly`, and `controller.state` using compose state collection, mapping mode choices into `setMode` + `onModeChanged` calls.

**Section sources**
- [PreTranslateUi.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateUi.kt#L1-L200)

## Dependency Analysis
The planner depends on translation runtime types, the Room-backed cache database, and the library/book identity machinery.

```mermaid
graph LR
    Hooks["PreTranslateReaderHooks"] --> Ctrl["PreTranslateController"]
    UI["PreTranslateUi"] --> Ctrl
    Svc["PreTranslateService"] --> Ctrl
    Ctrl --> Plan["PreTranslatePlan"]
    Ctrl --> Eng["preTranslateChapter"]
    Eng --> Trans["SentenceTranslator / SentenceRequests"]
    Eng --> Cache["PageTranslationCache"]
    Cache --> Saved["SavedTranslations"]
    Cache --> Fallback["SessionFallbackPageTranslationCache"]
    Saved --> DB["TranslationCacheDatabase"]
    Ctrl --> Account["AccountTranslationClears"]
    Ctrl --> Kept["KeptTranslations"]
    App["AppContainer"] --> TranslationOpener["TranslationPublicationOpener"]
```

**Diagram sources**
- [AppContainer.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L1-L200)
- [AccountTranslationClears.kt](file://app/src/main/kotlin/com/chmouel/liseur/translate/AccountTranslationClears.kt)
- [KeptTranslations.kt](file://app/src/main/kotlin/com/chmouel/liseur/translate/KeptTranslations.kt)
- [SavedTranslations.kt](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt)

**Section sources**
- [AppContainer.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L1-L200)

## Performance Considerations
- **Visibility-aware yielding**: While the visible page is translating, background sentences wait on `visiblePageBusy.first { !it }`, reducing contention on network and CPU for the active reader experience.
- **Batched replies**: Per ADR-0062, supported translators can receive up to 40 consecutive sentences per request with concurrency up to four, but fall back to single-sentence batching when a batch reply does not match every requested number in order.
- **Capacity control**: The fallback cache limits entries to `DEFAULT_CAPACITY` (2,000) and clears on stamp advance, preventing unbounded memory growth when opening books repeatedly.
- **Retry window**: Transient network errors are retried within roughly 30 minutes, honoring server-side waits instead of busy-looping.
- **Wake lock capping**: The foreground service bounds its wake lock to Android 15's 6-hour limit to avoid waking beyond OS allowances.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide

### Stalled jobs
- Check that `visiblePageBusy` can resolve; if the reader remains in a translating state indefinitely, background chapters will remain paused awaiting `first { !it }`.
- Verify `PreTranslateState` via `controller.state.collectAsState()`. A stuck `Running` without notification updates suggests the foreground service's collector lost the channel.
- Confirm the service is promoted: notifications only update for `Running`, and the service stops itself when the state changes.

### Missing provider
- `shouldAutoPreTranslate` refuses to launch when `onDeviceOnly` is true and the selected destination is not an on-device provider (`isOnDeviceProvider(destination) == false`).
- Ensure the destination is configured and not marked on-device-only unintentionally. Changing `onDeviceOnly` at runtime triggers `onOnDeviceOnlyChanged`, which cancels and clears active work.

### Large plans exhausting memory
- Whole-book plans iterate the full reading order; large EPUBs mean many chapter indices before preceding ones run. Reduce expectations by choosing `AHEAD_CHAPTERS` with a smaller ahead count.
- The fallback cache caps its in-memory entries; ensure delegate writes use correct stamps so entries do not linger past their validity.

### Recovering from an interrupted planning run
- `Pause` persists enough resume state (`resumeChapterIndex`, `resumePosition`, `anchorChapterIndex`, counters, source/target, reason) so restarting resumes where feasible.
- Settings changes produce a new identity key via `preTranslateIdentityKey`; the controller detects divergence and cancels the old run, starting a fresh plan that respects the latest snapshot.
- If the translator identity shifts mid-sentence, `preTranslateChapter` returns early so the outer loop restarts with the new configuration.

**Section sources**
- [PreTranslateController.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateController.kt#L1-L200)
- [PreTranslatePlan.kt:1-185](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslatePlan.kt#L1-L185)
- [PreTranslateEngine.kt:1-115](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateEngine.kt#L1-L115)
- [PreTranslateService.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateService.kt#L1-L200)

## Conclusion
The pre-translation planner separates planning (`PreTranslatePlan`), orchestration (`PreTranslateController`), per-sentence dispatch (`preTranslateChapter`), UI exposure (reader hooks and settings UI), and persistence (fallback cache over the shared translation cache database). Progress and cancellation propagate through coroutine scopes, `StateFlow` state, and notification callbacks, while accounting for platform constraints like foreground-service lifetime and on-device-only translation. Changes to account or model surface through identity keys and stamping so the planner and cache stay consistent without unnecessary restarts.

[No sources needed since this section summarizes without analyzing specific files]

## Appendices

### Plan creation example — building a plan for a chapter range
To compute the chapters to pre-translate, use `orderedChapterIndices` with the current reader chapter, total chapters, desired mode, and ahead-chapters depth. The function returns an empty list for `OFF`, a forward slice plus preceding chapters for `WHOLE_BOOK`, or a bounded forward slice for `AHEAD_CHAPTERS`. Combine it with `shouldAutoPreTranslate` and `preTranslateIdentityKey` before invoking `syncReaderWindow` so that the planned run reflects the active device/provider profile and settings snapshot.

**Section sources**
- [PreTranslatePlan.kt:1-185](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslatePlan.kt#L1-L185)
- [PreTranslateReaderHooks.kt:1-117](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateReaderHooks.kt#L1-L117)

### Observing progress updates via Flow/coroutines
Subscribe to `controller.state` and `controller.visiblePageBusy` through `collectAsState` in Compose. Updates are pushed on the controller's IO-backed scope and converted into immutable flows, making them safe to observe across lifecycle boundaries without manual cancellation in callers beyond the disposable effect boundary.

**Section sources**
- [PreTranslateController.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateController.kt#L1-L200)
- [PreTranslateUi.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateUi.kt#L1-L200)

### Interaction with accounts and ADR-0050
Changing the active account touches the account-bound clearing state in `translations.db`. Per ADR-0050, clearing operations record owed deletes in `translation_account_clears` keyed by peer and work id; these rows travel with peer rekey/disconnect and are settled once the server responds (including specific `404` behavior). Because they are keyed per peer, disconnecting or rekeying the account carries or drops them appropriately.

**Section sources**
- [0050-clearing-translations-reaches-the-account.md](file://docs/adr/0050-clearing-translations-reaches-the-account.md)
- [AccountTranslationClears.kt](file://app/src/main/kotlin/com/chmouel/liseur/translate/AccountTranslationClears.kt)

### Which rows survive — ADR-0046 and ADR-0062
- ADR-0046 keeps translated sentences on the phone, keyed by local book URL, service, model, languages, prompt version, previous sentence, and sentence. Removing a book sweeps those rows except where the sweep is deferred inside a caller transaction. The store caps 50,000 sentences and ~20 million characters.
- ADR-0062 allows whole-book kept translations to survive cache trimming and global cache clear, provided the book file fingerprint, service, and languages still match. Resume skips validation when these values are unchanged; changing the target language pauses the run as a changed setting.

**Section sources**
- [0046-translated-sentences-are-kept-on-the-phone.md](file://docs/adr/0046-translated-sentences-are-kept-on-the-phone.md)
- [0062-whole-book-translations-stay-on-the-phone.md](file://docs/adr/0062-whole-book-translations-stay-on-the-phone.md)
- [KeptTranslations.kt](file://app/src/main/kotlin/com/chmouel/liseur/translate/KeptTranslations.kt)

### Platform constraint — ML Kit is play-only and the foss build
In the Play build path, ML Kit availability gates certain services; in the foss build, the corresponding factory implementations are absent, so features depending on those clients short-circuit. The `TranslateFeatureFactory` and related entry points select behavior per build variant, so the foss build routes calls to non-ML Kit alternatives or disables capability-specific flows rather than crashing. Consumers must treat provider availability as dynamic and present appropriate UI states.

**Section sources**
- [PreTranslatePlan.kt:1-185](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslatePlan.kt#L1-L185)
- [PreTranslateController.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateController.kt#L1-L200)