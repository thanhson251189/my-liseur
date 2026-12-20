# Pre-Translation Planner & Session Fallback Cache

<cite>
**Referenced Files in This Document**
- [PreTranslatePlan.kt](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslatePlan.kt)
- [PreTranslateEngine.kt](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateEngine.kt)
- [PreTranslateController.kt](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateController.kt)
- [PreTranslateService.kt](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateService.kt)
- [SessionFallbackPageTranslationCache.kt](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/SessionFallbackPageTranslationCache.kt)
- [PreTranslatePreferences.kt](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslatePreferences.kt)
- [PreTranslateReaderHooks.kt](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateReaderHooks.kt)
- [PreTranslateUi.kt](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateUi.kt)
- [AppContainer.kt](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt)
- [mypretranslate.md](file://docs/fork/mypretranslate.md)
- [0046-translated-sentences-are-kept-on-the-phone.md](file://docs/adr/0046-translated-sentences-are-kept-on-the-phone.md)
- [0050-clearing-translations-reaches-the-account.md](file://docs/adr/0050-clearing-translations-reaches-the-account.md)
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

## Introduction

The pre-translation planner keeps translation work ahead of the reader so that turning a page rarely waits for an online request. It is organized under the `mypretranslate` package and adds two related behaviors:

- **Planning window**: decide which chapters should be translated next, respect how much farther to look ahead, pause while the current page is being rendered or translated, and resume at the same chapter when the user resumes after stopping.
- **Session fallback cache**: remember recent translations even when the normal translation cache refuses writes for books not yet shelved in the library. When the real model changes, the memory cache is cleared with the correct stamp so reads do not continue reusing stale content.

Two planning modes are supported:

| Mode | What it does |
|---|---|
| `OFF` | No background planning starts automatically. |
| `AHEAD_CHAPTERS` | Translate the current chapter and up to `aheadChapters` subsequent chapters; drop chapters from the list when the window moves forward as reading advances. |
| `WHOLE_BOOK` | Translate all remaining chapters first, then return to earlier chapters, running as an Android foreground service until complete. |

Errors are classified by `PreTranslateErrorKind`. Some failures are treated as single-sentence skips, while others cause the whole job to move to a `Paused` state where the reason is exposed to the user through `PreTranslateUi`.

The planner writes raw sentence translations into the book translation store. Because both pages and read-aloud read the same entries, completed background work appears instantly on the next page turn without restarting any translator call.

**Section sources**
- [PreTranslatePlan.kt:1-185](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslatePlan.kt#L1-L185)
- [PreTranslateController.kt:1-541](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateController.kt#L1-L541)
- [PreTranslateEngine.kt:1-115](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateEngine.kt#L1-L115)
- [SessionFallbackPageTranslationCache.kt:1-72](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/SessionFallbackPageTranslationCache.kt#L1-L72)
- [mypretranslate.md:1-84](file://docs/fork/mypretranslate.md#L1-L84)

## Project Structure

```mermaid
graph TB
    ReaderScreen["ReaderScreen<br/>navigation and UI container"]
    Hooks["PreTranslateReaderHooks<br/>reader wiring"]
    Controller["PreTranslateController<br/>singleton process coordinator"]
    Plan["PreTranslatePlan<br/>modes, ordering, identity, classification"]
    Engine["preTranslateChapter<br/>per-chapter coroutine loop"]
    Service["PreTranslateService<br/>Android dataSync foreground service"]
    Preferences["PreTranslatePreferences<br/>SharedPreferences + StateFlow"]
    Ui["PreTranslateUi<br/>settings card and reader strip"]
    Cache["SessionFallbackPageTranslationCache<br/>RAM fallback per session stamp"]
    AppContainer["AppContainer<br/>book URL → session cache mapping"]
    Translator["SentenceTranslator<br/>provider selected by source, target and book"]
    Sentences["PublicationContext.sentences<br/>chapter sentence stream"]
    SavedTranslations["SavedTranslations<br/>book-level translation storage"]

    ReaderScreen --> Hooks
    Hooks --> Controller
    Hooks --> Preferences
    Hooks --> Ui
    Controller --> Plan
    Controller --> Service
    Controller --> AppContainer
    Controller --> Engine
    Engine --> Translator
    Engine --> Sentences
    Engine --> SavedTranslations
    AppContainer --> Cache
    CachedStore["pageTranslations(bookUrl)<br/>delegate cache"] --> AppContainer
```

The planner is intentionally layered:

- `PreTranslatePlan` contains pure Kotlin logic used by both the reader window controller and the background run.
- `PreTranslateController` is the singleton state machine that owns cancellation, counters, paused state, and whether the window is still relevant to the open publication.
- `PreTranslateEngine` executes one chapter. It checks visible-page priority before every network call.
- `PreTranslateService` exists only for `WHOLE_BOOK`, because Android suspends or kills long-running work behind screens.
- `SessionFallbackPageTranslationCache` sits directly around the per-book cache object returned from `AppContainer.pageTranslations(bookUrl)`.

**Diagram sources**
- [PreTranslatePlan.kt:1-185](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslatePlan.kt#L1-L185)
- [PreTranslateController.kt:1-541](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateController.kt#L1-L541)
- [PreTranslateEngine.kt:1-115](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateEngine.kt#L1-L115)
- [PreTranslateService.kt:1-242](file://app/src/main/kotlin/com/chmouel/liseur/mypypretranslate/PreTranslateService.kt#L1-L242)
- [SessionFallbackPageTranslationCache.kt:1-72](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/SessionFallbackPageTranslationCache.kt#L1-L72)
- [PreTranslateReaderHooks.kt:1-117](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateReaderHooks.kt#L1-L117)
- [PreTranslateUi.kt:1-369](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateUi.kt#L1-L369)
- [AppContainer.kt:464-473](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L464-L473)

**Section sources**
- [PreTranslateReaderHooks.kt:1-117](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateReaderHooks.kt#L1-L117)
- [PreTranslateUi.kt:1-369](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateUi.kt#L1-L369)
- [AppContainer.kt:298](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L298)
- [AppContainer.kt:464](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L464)
- [AppContainer.kt:473](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L473)

## Core Components

### PreTranslatePlan

`PreTranslateMode` defines the three scheduling behaviors. The public contract begins here: settings UI, hooks, and controller both derive their behavior from these values rather than calling separate methods for each mode.

| Type | Responsibility |
|---|---|
| `PreTranslateMode` | `OFF`, `AHEAD_CHAPTERS`, `WHOLE_BOOK`. |
| `ChapterTranslateStats` | Counters returned by the per-chapter engine: translated, cached, failed. |
| `PreTranslateErrorKind` | Network, NotDownloaded, NotSetUp, RateLimited, OnDeviceOnly, Other. |
| `PreTranslatePauseReason` | UserPaused carries no extra detail; Error carries its kind. |
| `PreTranslateState` | Idle, Running, Paused, Completed. |
| `orderedChapterIndices` | Builds the scheduled index list from the current position. |
| `isOnDeviceProvider` | Treats a null destination as an on-device translator such as MoxhiMT or ML Kit. |
| `shouldAutoPreTranslate` | Honors `onDeviceOnly` before allowing automatic planning. |
| `isWebNovelEpubPath` | Restricts unshelved EPUB handling to files under `files/mywebnovel/`. |
| `preTranslateIdentityKey` | Extracts fields that change raw output; display-only toggles do not restart jobs. |
| `classifyPreTranslateError` | Returns `null` for sentence-isolated errors and an error kind for fatal pauses. |

#### Window sizing and lookahead depth

For `AHEAD_CHAPTERS`, the planner computes:

`end = min(currentIndex + aheadChapters, totalChapters - 1)`

and schedules every chapter index from `currentIndex` through `end`. When the reader moves forward, `syncReaderWindow` recomputes this window from the current `currentChapterIndex` and replaces the previous schedule through `startJobLocked`. No special index offset is computed separately: the new window already begins at the reader's current chapter.

For `WHOLE_BOOK`, the ordered list is:

1. `currentIndex .. totalChapters - 1`
2. `0 .. currentIndex - 1`

This ordering finishes upcoming material first, so chapters near the end of the book become immediately available if the user navigates backward.

#### Priority ordering

Priority is not expressed as an explicit queue but through execution order:

- Reading order comes from `publication.readingOrder`.
- The ordered chapter indices drive iteration.
- Within a chapter, `preTranslateChapter` processes sentences in document order.
- While working, it repeatedly waits for `visiblePageBusy` to become false before making another provider call.

If the current page becomes busy again, the background loop suspends instead of flooding the provider. Cancellation is checked at the top of both the outer chapter loop and inner sentence-resolution loop.

**Section sources**
- [PreTranslatePlan.kt:1-185](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslatePlan.kt#L1-L185)
- [PreTranslateController.kt:287-368](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateController.kt#L287-L368)
- [PreTranslateEngine.kt:1-115](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateEngine.kt#L1-L115)

### PreTranslateEngine

`preTranslateChapter` is the worker for one chapter. It accepts the full sentence sequence, the canonical `targetHref` for that chapter, a `SentenceTranslator`, a `SentenceRequests` builder, the cache, and a `visiblePageBusy` `StateFlow`.

It maintains:

- Per-sentence counters.
- The previous sentence with the same href so context can include it when requested.
- A resolution loop that distinguishes three outcomes:
  1. Already present → mark cached.
  2. Explicit refusal → mark failed.
  3. Missing → prepare a request, check the cache once more, then translate if the provider has not changed.

Before translating, it calls `translator.answering()` twice and inside the cache request block again. If the active provider identity changed between those checkpoints, the method returns the partial `ChapterTranslateStats`. `runWithPublication` catches the early return and allows `updateStateIfOwner` to report completion using accumulated counters instead of continuing with outdated settings.

Length validation fails a sentence without propagating an exception, so one malformed translation does not cancel the entire job. A network or configuration failure that `classifyPreTranslateError` considers severe escapes to the controller, which moves the whole run to `Paused`.

Debouncing is achieved by:

- Using the cache lookup key before invoking the translator.
- Checking `visiblePageBusy.value`; if true, awaiting `visiblePageBusy.first { !it }`.
- Rechecking `translator.answering()` after every suspension to avoid translating for a setting that no longer applies.

Complexity per chapter is proportional to the number of sentences belonging to `targetHref`, plus one network round trip for cache-miss sentences. Space is dominated by the sentence sequence returned by `PublicationContext.sentences` and the caller's shared translation cache.

**Section sources**
- [PreTranslateEngine.kt:1-115](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateEngine.kt#L1-L115)
- [PreTranslateController.kt:370-480](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateController.kt#L370-L480)

### PreTranslateController

`PreTranslateController` coordinates window scheduling, pausing, resuming, and book scoping. It exposes:

| Public method | Effect |
|---|---|
| `setVisiblePageBusy` | Tells workers that the currently visible page needs priority. |
| `syncReaderWindow` | Starts or refreshes window-based planning. |
| `stopAheadForBook` | Cancels only the reader-scoped `AHEAD_CHAPTERS` job for a specific book. |
| `stopForBook` | Cancels any active or paused job tied to that book. |
| `pause` | Records `resumeChapterIndex`, `resumePosition`, and `anchorChapterIndex`, then cancels the live job. |
| `resume` | Rebuilds counters and restarts from `resumePosition`. |
| `stop(suppressCurrentBook)` | Optionally records `suppressedBookUrl` so future immediate reschedules are ignored. |
| `onModeChanged` / `onAheadChaptersChanged` / `onOnDeviceOnlyChanged` | Clear suppression and cancel mismatched runs. |

Internally it guards against concurrent mutations with `stateLock`, keeps only a `WeakReference` to the current reader `Publication`, and validates that any later state mutation belongs to `activeJob === ownerJob`. This prevents a cancelled run from overwriting state owned by a newer run.

Pausing captures:

- `resumeChapterIndex`: the chapter the worker reached last.
- `resumePosition`: the index inside `orderedChapterIndices` where execution stopped.
- `anchorChapterIndex`: the starting anchor (`0` for whole book, current chapter for ahead chapters).

Resuming constructs a fresh `RunCounters` from paused state and calls `startJobLocked` with `initialCounters`, so progress is not restarted from zero.

The controller also tracks `activeDestination`. If `onDeviceOnly` becomes true while an active cloud destination is detected, it clears the active spec. If a whole-book job is started while `onDeviceOnly` is enabled and the resolved translator has a non-null destination, the run moves directly to `Paused(OnDeviceOnly)` without issuing further requests.

| Field | Purpose |
|---|---|
| `activeJob` | Current cancellation scope; replaced on every restart. |
| `activeSpec` | Book URL, mode, anchor, ahead chapters, source, target, and identity key. |
| `activeCounters` | Cumulative translated/cached/failed counts and current position. |
| `activeDestination` | Used by `onOnDeviceOnlyChanged` and diagnostics. |
| `openPublicationRef` | Weak reference scoped to the reader window. |
| `suppressedBookUrl` | Blocks an immediate reschedule triggered by settings changes after stop. |

**Section sources**
- [PreTranslateController.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateController.kt#L1-L200)
- [PreTranslateController.kt:200-370](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateController.kt#L200-L370)
- [PreTranslateController.kt:370-541](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateController.kt#L370-L541)

### PreTranslateService

`PreTranslateService` is declared as a `dataSync` foreground service. Its responsibilities are narrow:

1. Create a low-priority notification channel.
2. Promote itself to a foreground service when the state is `Running`.
3. Hold a partial wake lock for up to six hours.
4. Collect controller state updates.
5. Publish a notification when progress changes at most once every 700 milliseconds.
6. Forward `ACTION_PAUSE` and `ACTION_STOP` intents to `PreTranslateController`.
7. Release wake lock and stop when the controller leaves the `Running` state or the app reaches a timeout callback.

Unlike the controller, the service does not iterate chapters. It remains alive so `PreTranslateController` can continue launching and owning `WHOLE_BOOK` coroutines across screen-off and app-switch events. Notification actions send intents back to the same service class rather than calling the controller directly, avoiding a crash when onPause/ onStop is invoked while the service is not yet promoted to foreground.

| Constant | Meaning |
|---|---|
| `CHANNEL` | `mypretranslate` notification channel. |
| `ID` | `4104` notification identifier. |
| `WAKE_LOCK_TIMEOUT_MS` | 6 hours. |
| `ACTION_PAUSE` | Pauses the controller and stops foreground if needed. |
| `ACTION_STOP` | Stops the controller and cleans up service state. |

**Section sources**
- [PreTranslateService.kt:1-242](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateService.kt#L1-L242)

### SessionFallbackPageTranslationCache

This class wraps an existing `PageTranslationCache` implementation in RAM. It exists because `SavedTranslations.BookCache` may reject writes for URLs outside the local library database. Without protection, a user could translate part of an open EPUB, stop translation, and reopen the same book only to decode everything again.

It stores up to `DEFAULT_CAPACITY` (2000) string entries with least-recently-used eviction, protected by a coroutine `Mutex`. Each operation compares the delegate stamp against a locally tracked `lastStamp`:

| Event | Cache behavior |
|---|---|
| Delegate returns an actual translation or refusal | Use original result; do not consult memory. |
| Delegates returns `MISSED_STAMP` (-1) | Read from memory if present. |
| Delegate stamps increase past `lastStamp` | Clear memory, record new stamp. |
| `put` with `stamp == MISSED_STAMP` | Store only in memory, never delegate. |
| `put` with older stamp than `lastStamp` | Ignore memory update. |

The critical design point is monotonic stamp comparison: only `lookup.stamp > current lastStamp` causes a reset. A newer model cannot overwrite stale results produced by an older model within the same session. When the underlying cache is advanced—after clearing translations, clearing a book, or switching models—the reader path observes a new stamp and drops the old entries.

This complements ADR-0046 and ADR-0050. Translation sentences remain on the device, but account-wide clearing semantics must invalidate caches so that the app does not keep responses belonging to removed credentials. `AppContainer` therefore calls the translation settings tracker to notify cache clearing when book or global translations are cleared.

| Property | Value or Behavior |
|---|---|
| Default capacity | 2000 entries |
| Initial map capacity | 64 |
| Load factor | 0.75 |
| Miss stamp | -1 |
| Eviction policy | Least recently used above default capacity |
| Consistency rule | Newer stamps clear older memory state; older stamps are ignored |

**Section sources**
- [SessionFallbackPageTranslationCache.kt:1-72](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/SessionFallbackPageTranslationCache.kt#L1-L72)
- [AppContainer.kt:298](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L298)
- [AppContainer.kt:464](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L464)
- [AppContainer.kt:473](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L473)
- [0046-translated-sentences-are-kept-on-the-phone.md:46-49](file://docs/adr/0046-translated-sentences-are-kept-on-the-phone.md#L46-L49)
- [0050-clearing-translations-reaches-the-account.md](file://docs/adr/0050-clearing-translations-reaches-the-account.md)

### PreTranslatePreferences

Preferences are kept in a private `mypretranslate` `SharedPreferences` file so backup and sync systems do not see them. Three properties expose live `StateFlow` values:

| Preference | Key | Default | Allowed range |
|---|---|---|---|
| `mode` | `mode` | `OFF` | `OFF`, `AHEAD_CHAPTERS`, `WHOLE_BOOK` |
| `aheadChapters` | `ahead_chapters` | 5 | 1 through 20 |
| `onDeviceOnly` | `on_device_only` | true | Boolean |

The companion holds singleton mutable flows so all readers and settings screens observe the same instance. Setting a value both persists it and pushes the updated value into the flow; bounds checking happens before persistence.

**Section sources**
- [PreTranslatePreferences.kt:1-75](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslatePreferences.kt#L1-L75)

### PreTranslateReaderHooks

`PreTranslateReaderHooks` is a composable wiring block separated out of `ReaderScreen` to respect the JVM method-size limit. It collects:

- Current mode, ahead-chapter count, and `onDeviceOnly` preference.
- Navigator locator converted into a `currentChapterIndex`.
- Current `PageTranslationState`.
- Visible-page-busy signal derived from a missing state or `Translating`.
- Identity key built from translation settings.

Inside a single `LaunchedEffect`, it calls either `syncReaderWindow` or `stopAheadForBook`. It avoids unnecessary restarts by listing the exact inputs that matter: page translation instance, reflow capability, book URL, chapter index, mode, ahead chapters, `onDeviceOnly`, and identity key.

When the composition is disposed, it resets `visiblePageBusy` and stops ahead-mode scheduling unless the activity is changing configuration. Rotation therefore does not force a full restart from chapter zero.

**Section sources**
- [PreTranslateReaderHooks.kt:1-117](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateReaderHooks.kt#L1-L117)

### PreTranslateUi

`PreTranslateSettingsGroup` presents the three modes, chapter-count control, on-device safeguard, and a status card for `Running`, `Paused`, or `Completed`. The status card maps `PreTranslateErrorKind` to localized strings and exposes pause, resume, stop, and close actions.

`PreTranslateReaderStrip` shows a compact pill above the page bar:

- Running: chapter count, total chapter count, and translated sentence count.
- Paused: chapter count plus error reason when present.
- Controls: play or pause icon and stop/close button.

Visibility is animated except on e-ink displays, where transitions are disabled to prevent flicker during redraw.

**Section sources**
- [PreTranslateUi.kt:1-369](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateUi.kt#L1-L369)

## Architecture Overview

```mermaid
sequenceDiagram
    participant Hook as "PreTranslateReaderHooks"
    participant Ctrl as "PreTranslateController"
    participant Plan as "PreTranslatePlan"
    participant Eng as "preTranslateChapter"
    participant Trans as "SentenceTranslator"
    participant Cache as "Delegate PageTranslationCache"
    participant Sess as "SessionFallbackPageTranslationCache"
    participant Svc as "PreTranslateService"

    Hook->>Ctrl: syncReaderWindow(...)
    Ctrl->>Plan: orderedChapterIndices(current, total, mode, ahead)
    Plan-->>Ctrl: chapter index list
    alt WHOLE_BOOK
        Ctrl->>Svc: start(context)
    else AHEAD_CHAPTERS
        Note over Ctrl: Keep weak reference to reader publication
    end
    Ctrl->>Eng: preTranslateChapter(sentences, targetHref, ...)
    loop Every candidate sentence
        Eng->>Sess: get(key)
        alt miss
            Eng->>Trans: answering()
            Eng->>Trans: translate(sentence.text, context, facts, identity)
            Trans-->>Eng: answer
            Eng->>Cache: put(key, text, stamp)
        else hit or refuse
            Eng->>Eng: update cached or failed counter
        end
        Note over Eng: Wait for visiblePageBusy if true
    end
    Eng-->>Ctrl: ChapterTranslateStats
```

**Diagram sources**
- [PreTranslateReaderHooks.kt:73-111](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateReaderHooks.kt#L73-L111)
- [PreTranslateController.kt:200-370](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateController.kt#L200-L370)
- [PreTranslatePlan.kt:72-106](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslatePlan.kt#L72-L106)
- [PreTranslateEngine.kt:20-115](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateEngine.kt#L20-L115)
- [PreTranslateService.kt:60-200](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateService.kt#L60-L200)

## Detailed Component Analysis

### Planning model

```mermaid
flowchart TD
    Start(["orderedChapterIndices"]) --> Validate["Validate totalChapters >= 1<br/>and currentIndex is valid"]
    Validate --> Valid{"Valid?"}
    Valid -->|No| Empty["Return emptyList()"]
    Valid -->|Yes| ModeCheck{"Mode?"}
    ModeCheck -->|OFF| Empty
    ModeCheck -->|AHEAD_CHAPTERS| ComputeEnd["end = min(currentIndex + aheadChapters,<br/>totalChapters - 1)"]
    ComputeEnd --> Range["currentIndex..end"]
    Range --> ReturnRange["Return List<Int>"]
    ModeCheck -->|WHOLE_BOOK| Forward["forward = currentIndex..totalChapters - 1"]
    Forward --> Preceding["preceding = 0..currentIndex - 1"]
    Preceding --> Concat["Forward followed by Preceding"]
    Concat --> ReturnRange
```

**Diagram sources**
- [PreTranslatePlan.kt:72-106](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslatePlan.kt#L72-L106)

The model deliberately separates identity from mode:

- `preTranslateIdentityKey` includes model choice, context window, terms revision, cache clear revision, provider, server, translation states, Gemini model, target language, context, and book context.
- Display settings such as bilingual mode, italic dialogue, or text-fix revision are excluded.
- Changing only display formatting should not cancel a running background job.

`shouldAutoPreTranslate` adds the second gate: `AHEAD_CHAPTERS` or `WHOLE_BOOK` is allowed only if the translator is on-device when `onDeviceOnly` is true.

### Job scheduling and debouncing

```mermaid
stateDiagram-v2
    [*] --> Idle
    Idle --> Running : "syncReaderWindow succeeds"
    Running --> Paused : "user pause, translation error,<br/>or on-device-only violation"
    Running --> Completed : "all scheduled indices finished"
    Paused --> Running : "resume or settings match<br/>restart from resumePosition"
    Completed --> Idle : "stop(suppressCurrentBook = false)"
    Paused --> Idle : "stop"
    Running --> Idle : "stop or on-mode-change"
```

**Diagram sources**
- [PreTranslateController.kt:200-370](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateController.kt#L200-L370)
- [PreTranslateController.kt:370-541](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateController.kt#L370-L541)

The debounce strategy combines several layers:

1. `syncReaderWindow` returns early when the current state is a matching paused run with equal spec.
2. An identical `JobSpec` with an already-active job or a completed/paused state is ignored.
3. `startJobLocked` always cancels the previous `activeJob` before starting a new one.
4. Every sentence loop checks `ensureActive()` and suspends when `visiblePageBusy` is true.
5. The translation identity is checked after every suspend to detect provider changes.

### Whole-book service lifecycle

```mermaid
flowchart TD
    Request["WHOLE_BOOK syncReaderWindow"] --> StartService["PreTranslateService.start"]
    StartService --> CreateChannel["Create notification channel"]
    CreateChannel --> RunCommand["onStartCommand"]
    RunCommand --> HasState{"State is Running?"}
    HasState -->|No| StopImmediately["Stop foreground and return START_NOT_STICKY"]
    HasState -->|Yes| AcquireLock["Acquire PARTIAL_WAKE_LOCK<br/>for 6 hours"]
    AcquireLock --> Promote["Promote to foreground"]
    Promote --> Collect["Collect controller.state"]
    Collect --> Notify{"Every 700 ms<br/>and notifications allowed"}
    Notify --> UpdateNotification["Update progress notification"]
    UpdateNotification --> StateChange{"State left Running?"}
    StateChange -->|No| Notify
    StateChange -->|Yes| Release["Release wake lock<br/>stop foreground"]
    RequestPause["ACTION_PAUSE"] --> PauseController["controller.pause()"]
    PauseController --> StopFG{"inForeground?"}
    StopFG -->|Yes| RemoveFG["stopForeground"]
    StopFG -->|No| ReleaseWakeOnly["releaseWakeLock and stopSelfResult"]
    RequestStop["ACTION_STOP"] --> StopController["controller.stop()"]
    StopController --> StopFG
```

**Diagram sources**
- [PreTranslateController.kt:300-370](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateController.kt#L300-L370)
- [PreTranslateService.kt:1-242](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateService.kt#L1-L242)

### Error classification and pause behavior

```mermaid
flowchart TD
    Throw(["TranslationError thrown"]) --> Classify["classifyPreTranslateError"]
    Classify --> Kind{"Kind?"}
    Kind -->|Network| PauseNetwork["Paused(Network)"]
    Kind -->|RateLimited| PauseRate["Paused(RateLimited)"]
    Kind -->|NotDownloaded| PauseMissing["Paused(NotDownloaded)"]
    Kind -->|NotSetUp| PauseSetup["Paused(NotSetUp)"]
    Kind -->|Other| PauseOther["Paused(Other)"]
    Kind -->|Refused| Skip["failed++<br/>continue next sentence"]
    Kind -->|Empty| Skip
    Kind -->|Truncated| Skip
    Kind -->|Malformed| Skip
    PauseNetwork --> ShowUI["Expose reason in Paused state"]
    PauseRate --> ShowUI
    PauseMissing --> ShowUI
    PauseSetup --> ShowUI
    PauseOther --> ShowUI
    Skip --> NextSentence["Advance to next sentence"]
```

**Diagram sources**
- [PreTranslatePlan.kt:157-185](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslatePlan.kt#L157-L185)
- [PreTranslateEngine.kt:60-110](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateEngine.kt#L60-L110)
- [PreTranslateController.kt:400-430](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateController.kt#L400-L430)
- [PreTranslateUi.kt:345-369](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateUi.kt#L345-L369)

### Stored entry inspection

Inspection is best understood by examining the keys that reach the cache:

1. The planner resolves the reader's `currentChapterIndex`.
2. For web novels under `files/mywebnovel/`, it obtains a `webKey` and verifies that the corresponding chapter has downloadable content. Unavailable chapters increment `skippedChapters` and advance `resumePosition` without requesting translation.
3. `SentenceRequests.prepare(sentence, previousText, identity)` produces a key that reflects the current translation identity, text, context, and facts.
4. `SessionFallbackPageTranslationCache.get` reports an in-memory hit only when the delegate stamp is absent or equal to `MISSED_STAMP`, the cache is tracking that stamp, and the entry is still newer than the stored `lastStamp`.
5. `put` with a real stamp writes to the delegate and mirrors the entry under the matching stamp. Stamps older than the observed delegate stamp are discarded.

Because the cache stores plain translated strings keyed by request key, inspecting the application's `mypretranslate` preferences reveals only scheduling options, not translation payloads. Payload visibility depends entirely on the concrete `PageTranslationCache` supplied by `AppContainer.pageTranslations(bookUrl)`.

| What you can inspect directly | Where |
|---|---|
| Mode, ahead chapters, on-device-only flag | `PreTranslatePreferences.mypretranslate` |
| Live counters, chapter progress, skipped chapters | `PreTranslateController.state` |
| In-memory fallback entries | Debug access to the per-book `SessionFallbackPageTranslationCache` |
| Persistent sentence storage | Implementation behind `PageTranslationCache` provided by the translation layer |

**Section sources**
- [PreTranslateController.kt:370-480](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateController.kt#L370-L480)
- [SessionFallbackPageTranslationCache.kt:24-70](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/SessionFallbackPageTranslationCache.kt#L24-L70)

### Concrete examples

#### Configure a lookahead of N pages or chapters

Although users select a number of **chapters**, each chapter typically contains multiple sentences spanning several screen pages. To set a lookahead of N chapters:

1. Open the translation settings where `PreTranslateSettingsGroup` is inserted.
2. Select `AHEAD_CHAPTERS`.
3. Increase or decrease `aheadChapters` between 1 and 20. Default is 5.
4. Verify through `PreTranslateController.state` that the scheduler begins at the current chapter and extends through `min(currentChapterIndex + aheadChapters, totalChapters - 1)`.

Changing the slider invokes `onAheadChaptersChanged`, which clears `suppressedBookUrl` so the next window-sync pass rebuilds the ordered list from the current position.

#### Start pre-translation for a book

For rolling ahead translation:

1. Ensure page translation is enabled for the current reader session.
2. Set mode to `AHEAD_CHAPTERS` or `WHOLE_BOOK`.
3. Confirm the translator destination matches the chosen `onDeviceOnly` policy.
4. Navigate into the book so `PreTranslateReaderHooks` can resolve a valid `currentChapterIndex`.
5. Watch the state flow transition from `Idle` to `Running`.

For whole-book translation:

1. Start the controller with `WHOLE_BOOK`.
2. `syncReaderWindow` calls `PreTranslateService.start`.
3. The service promotes itself, acquires the wake lock, and begins collecting the controller's `Running` state.
4. Progress updates arrive through `PreTranslateUi` and the system notification.

#### Force fallback when cache miss occurs

Cache fallback is not forced through a public API; it is selected by the delegate stamp. When writing:

1. Call `put(key, value, MISSED_STAMP)` only for sessions whose parent cache rejected real writes.
2. Subsequent reads with the same `MISSED_STAMP` will obtain the remembered value from memory.
3. Any real write from the parent cache advances the stamp and clears old in-memory entries.

This means fallback is safe: it never overrides a confirmed provider response and never survives a model switch that increments the delegation stamp.

#### Inspect stored entries

To confirm that a session fallback retained entries:

1. Begin translation without the book imported into the local library database.
2. Allow at least one sentence to miss the delegated cache.
3. Observe that `get(key)` returns the value from the `LinkedHashMap`.
4. Advance the delegated stamp or replace the delegate, and confirm that `entries.clear()` executes on the next successful stamp observation.
5. Check `sessionFallbackCaches` mapped by `bookUrl` in the dependency-injection layer when debugging the lifetime of per-book instances.

## Dependency Analysis

```mermaid
classDiagram
    class PreTranslateMode {
        <<enumeration>>
        OFF
        AHEAD_CHAPTERS
        WHOLE_BOOK
    }

    class PreTranslateErrorKind {
        <<enumeration>>
        Network
        NotDownloaded
        NotSetUp
        RateLimited
        OnDeviceOnly
        Other
    }

    class PreTranslateState {
        <<sealed interface>>
    }

    class PreTranslatePlan {
        +orderedChapterIndices()
        +isOnDeviceProvider()
        +shouldAutoPreTranslate()
        +preTranslateIdentityKey()
        +classifyPreTranslateError()
    }

    class PreTranslateController {
        -activeJob
        -activeSpec
        -activeCounters
        -openPublicationRef
        -suppressedBookUrl
        +syncReaderWindow()
        +pause()
        +resume()
        +stop()
        +stopAheadForBook()
        +stopForBook()
    }

    class PreTranslateService {
        +onStartCommand()
        +onDestroy()
        +promote()
        +acquireWakeLock()
    }

    class SessionFallbackPageTranslationCache {
        -lastStamp
        -entries
        +get()
        +put()
    }

    PreTranslateController --> PreTranslatePlan : "computes indices and classification"
    PreTranslateController --> PreTranslateService : "launches WHOLE_BOOK"
    PreTranslateController --> SessionFallbackPageTranslationCache : "delegates per-book cache"
    PreTranslateService --> PreTranslateController : "pause and stop via process singleton"
```

**Diagram sources**
- [PreTranslatePlan.kt:1-185](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslatePlan.kt#L1-L185)
- [PreTranslateController.kt:1-541](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateController.kt#L1-L541)
- [PreTranslateService.kt:1-242](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateService.kt#L1-L242)
- [SessionFallbackPageTranslationCache.kt:1-72](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/SessionFallbackPageTranslationCache.kt#L1-L72)

### Concurrency behavior

| Concern | Behavior |
|---|---|
| Coordinator lock | `stateLock` protects state transitions, suppressed book URL, counters, and active-spec replacement. |
| Coroutine cancellation | `CancellationException` is rethrown after `ensureActive()` rather than silently marking the job paused. |
| Owner validation | `updateStateIfOwner` compares `activeJob === ownerJob`, preventing later jobs from mutating state owned by a cancelled predecessor. |
| Visible-page priority | Background loop awaits `visiblePageBusy` only when it is true, then rechecks provider identity before requesting. |
| Process singleton | `PreTranslate.get` initializes once with an application context and returns the same controller. |
| Service observer | Foreground-service observer uses `SupervisorJob` so notification callbacks survive individual launch failures. |
| Wake lock sharing | Only one held wake lock is retained per service instance, released safely from promotion, timeout, pause, stop, destroy, and collection paths. |
| Memory map access | Entries use a `Mutex` so concurrent reads and writes do not corrupt LRU behavior. |
| Publication lifetime | Only a `WeakReference` prevents retaining the reader `Publication` solely because of background scheduling. |

### Cancellation semantics

The most important invariant is ownership. Every place where `_state.value` is assigned from a background computation goes through `updateStateIfOwner`. This prevents four categories of bugs:

1. A finished background job overwriting state created by a newer job.
2. Settings UI reading partially written running/paused state during rapid mode changes.
3. Service notification rendering stale values after controller destruction.
4. Paused counters carrying progress from a previous book when a new book is opened.

Cancelling is preferred over returning mid-loop wherever the computation has side effects worth preserving. When `runWithPublication` detects a changed identity, it breaks out of the loop and lets completion use accumulated counters instead of reporting incorrect partial totals.

### Interaction with translation account clearing and ADR-0050

ADR-0046 says translated sentences stay on the phone. ADR-0050 says clearing translations can reach a configured liseur-sync account and that the local database records which clears were owed to that account. The planner participates through its fallback wrapper:

1. Existing translation queries go through `AppContainer.pageTranslations(bookUrl)`.
2. That cache object may be wrapped by `SessionFallbackPageTranslationCache`.
3. When translations are cleared globally or for a book, `AppContainer` triggers cache invalidation notifications.
4. When the delegate cache raises or replaces its stamp, the memory wrapper clears `entries` and records `lastStamp`.
5. Future reads ask the delegate again; they no longer receive responses associated with the previously cleared account state.

This means pre-translation does not bypass account-scoped clearing. Even though the reader's open-session RAM cache remembers recent results, it is bounded by a new stamp and cannot serve stale account responses indefinitely.

**Section sources**
- [PreTranslateController.kt:330-370](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateController.kt#L330-L370)
- [PreTranslateController.kt:395-410](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateController.kt#L395-L410)
- [PreTranslateService.kt:150-200](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateService.kt#L150-L200)
- [SessionFallbackPageTranslationCache.kt:30-70](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/SessionFallbackPageTranslationCache.kt#L30-L70)
- [AppContainer.kt:298](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L298)
- [AppContainer.kt:473](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L473)
- [0046-translated-sentences-are-kept-on-the-phone.md:46-49](file://docs/adr/0046-translated-sentences-are-kept-on-the-phone.md#L46-L49)
- [0050-clearing-translations-reaches-the-account.md](file://docs/adr/0050-clearing-translations-reaches-the-account.md)

## Performance Considerations

### Time complexity

- `orderedChapterIndices` builds its result list in O(N) where N is the number of scheduled chapters.
- `preTranslateChapter` iterates sentences in document order and issues at most one translation request per cache-miss sentence.
- Total work for a chapter is proportional to the number of sentences in that chapter plus network latency for missed items.
- Whole-book scheduling visits every ordered chapter exactly once.

### Memory behavior

- `SessionFallbackPageTranslationCache` caps in-memory translated strings at 2000 entries.
- Map eviction is least-recently-used, favoring the nearest future reads.
- Older stamps clear the entire fallback map rather than searching for individual deletions.
- The controller keeps only one `WeakReference` to the reader publication and one cancellation tree rooted at `activeJob`.

### Thread discipline

The controller uses `Dispatchers.IO` for background work. Notifications and UI updates route through `PreTranslateService`'s main-thread scope, which collects the controller's `StateFlow` and limits update frequency to 700 milliseconds. Heavy work such as file parsing, network translation, and chapter downloading occurs off the main thread.

### Optimization opportunities

- The ordered chapter list is rebuilt on every `syncReaderWindow` invocation. Since it derives purely from immutable inputs, memoization by `(currentIndex, totalChapters, mode, aheadChapters)` could avoid recreating lists, though allocation cost is modest.
- Web novel fetching for `AHEAD_CHAPTERS` already supports a configurable `onlineDelaySeconds`. This acts as an explicit rate limiter for chapters fetched just-in-time.
- `PROGRESS_EMIT_EVERY = 5` throttles running-state emission; lowering it would improve responsiveness at the cost of more recompositions and notifications.
- Cache eviction uses a default LRU policy. If most misses occur in older chapters during backward navigation, consider replacing the generic `LinkedHashMap` with an explicit index-backed window keyed by chapter and offset.

## Troubleshooting Guide

| Symptom | Likely cause | Where to investigate |
|---|---|---|
| Pre-translation restarts from chapter zero after rotation | `DisposableEffect` ran even during configuration change | `PreTranslateReaderHooks.onDispose` |
| Resumed job shows zero translated sentences | Resume did not reuse `RunCounters` | `PreTranslateController.resume` |
| Background crash when pressing pause or stop in the notification | Service attempted `promote()` while not yet foreground | `PreTranslateService.onStartCommand` and `onTimeout` |
| Cloud service selected despite `onDeviceOnly` being on | Job started before destination was known | `shouldAutoPreTranslate` and `runWithPublication` |
| Translation disappears after clearing book translations | Session fallback did not observe the new delegate stamp | `SessionFallbackPageTranslationCache.put` and `AppContainer.cache clearing` |
| Unshelved web novel chapter skipped silently | Chapter content was unavailable or fetch was cancelled | `runWithPublication` web-novel branch and `skippedChapters` |
| Fast scroll leaves untranslated middle sections | Skipped sentences were marked already passed | Related backfill behavior documented alongside this module |
| Entire job paused because translator switched identity | Mid-sentence configuration change detected | `preTranslateChapter` identity checks |

**Section sources**
- [PreTranslateReaderHooks.kt:100-117](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateReaderHooks.kt#L100-L117)
- [PreTranslateController.kt:200-270](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateController.kt#L200-L270)
- [PreTranslateController.kt:370-480](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateController.kt#L370-L480)
- [PreTranslateService.kt:60-150](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateService.kt#L60-L150)
- [SessionFallbackPageTranslationCache.kt:30-70](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/SessionFallbackPageTranslationCache.kt#L30-L70)
- [mypretranslate.md:60-84](file://docs/fork/mypretranslate.md#L60-L84)

## Conclusion

The pre-translation planner separates *what* to translate from *when* to translate it. `PreTranslatePlan` expresses window sizing, lookahead depth, identity stability, and error severity. `PreTranslateController` owns the state machine and cancellation boundaries. `preTranslateChapter` handles sentence-level caching, provider-selection stability, and visible-page priority. `PreTranslateService` exists solely to satisfy Android requirements for long-running whole-book work. `SessionFallbackPageTranslationCache` guarantees that in-session translation results survive stop-and-restart operations while honoring stamp-based invalidation required by ADR-0046 and ADR-0050.

The safest usage pattern is to select a mode, keep `onDeviceOnly` enabled for paid providers, let the controller track the current chapter and visible-page status, and treat `Running`, `Paused`, and `Completed` as observable terminal states. Errors expose their category through `PreTranslatePauseReason.Error`, allowing users and automated tests to distinguish transient network problems, missing downloaded chapters, misconfigured services, rate limits, and on-device-only policy violations.