# Focus Reading

<cite>
**Referenced Files in This Document**
- [FocusReadingController.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadingController.kt)
- [FocusReadingCursor.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadingCursor.kt)
- [FocusReadingSpeed.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadingSpeed.kt)
- [FocusTranslatedReading.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusTranslatedReading.kt)
- [FocusReadingHud.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadingHud.kt)
- [FocusReadingOverlay.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/FocusReadingOverlay.kt)
- [ReaderScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt)
- [ReaderViewModel.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt)
</cite>

## Table of Contents

1. Introduction
2. Project Structure for Focus Reading
3. Core Components
4. Architecture Overview
5. Detailed Component Analysis
6. Sentence Discovery, Positioning, and Cursor Drift
7. Dependency and Integration Analysis
8. Usage Examples: Enable, Navigate, Follow Read Aloud, Disable
9. Performance Considerations
10. Troubleshooting Guide
11. Conclusion

## Introduction

Focus Reading is a reading assistance mode that isolates one sentence at a time over the current book page. The screen is dimmed, the active sentence is centered using the reader's typography and theme, and an overlay accepts taps, turns, and swipe gestures. A controller owns the session lifecycle, advances the sentence cursor on timed intervals, supports manual stepping, persists speed and auto-advance settings, and can optionally mirror read-aloud playback or show the translated sentence when a page translation is active.

The most important design boundary is separation of concerns:

- `FocusReadingController` manages timing, WPM, cursor ownership, and state generation.
- `FocusReadingCursor` owns bidirectional sentence traversal across the publication content service.
- `FocusReadingSpeed` defines supported speeds, word counting, and sentence duration.
- `FocusReadingOverlay` paints the focused sentence and handles user interaction.
- `FocusReadingHud` provides controls for auto-advance, speed, previous, next, and exit.
- `FocusTranslatedReading` exposes translator-based display text without changing the original locator.
- `ReaderViewModel` and `ReaderScreen` connect focus reading to the reader composition, navigator, furthest-position recording, and read-aloud subsystems.

[No sources needed since this section summarizes feature intent rather than analyzing specific lines]

## Project Structure for Focus Reading

The feature lives under two related packages:

| Responsibility | File | Role |
|---|---|---|
| Session orchestration | [FocusReadingController.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadingController.kt) | Owns the active cursor, timer loop, auto-advance, WPM persistence, play/pause/step lifecycle, and read-aloud following |
| Bidirectional navigation | [FocusReadingCursor.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadingCursor.kt) | Opens forward and backward content iterators, tokenizes sentences, keeps an in-memory history, and aligns the first visible sentence with a starting locator |
| Timing constants | [FocusReadingSpeed.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadingSpeed.kt) | Defines minimum, maximum, default WPM, available steps, effective word count, clause pauses, terminal pauses, and sentence duration |
| Translation integration | [FocusTranslatedReading.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusTranslatedReading.kt) | Provides `FocusSentenceTranslator`, bilingual display-text format, plain and translated cursor source wrappers, and `PageFocusTranslator` |
| User controls | [FocusReadingHud.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadingHud.kt) | Renders chapter title, progress, exit icon, auto-advance toggle, play/pause, speed adjustment, and sentence stepping |
| Full-screen rendering | [FocusReadingOverlay.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/FocusReadingOverlay.kt) | Applies theme colors, bilingual coloring, font sizing, scrolling, hit testing, swipe thresholds, and accessibility actions |
| Compositor wiring | [ReaderScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt) | Composes overlay and HUD, syncs navigator positioning, handles pending focus exits, bridges to read-aloud following, and binds actions |
| ViewModel bridge | [ReaderViewModel.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt) | Creates the controller, stops read-aloud when focus reading starts, tracks the state flow into positions, and exposes public commands |

```mermaid
graph TB
    ReaderScreen["ReaderScreen<br/>Composition, navigator sync, actions"] --> ReaderViewModel["ReaderViewModel<br/>Session and command bridge"]
    ReaderViewModel --> Controller["FocusReadingController<br/>State, WPM, timers, step lifecycle"]
    Controller --> Cursor["FocusReadingCursor<br/>Forward/backward sentence iterator"]
    Controller --> Speed["FocusReadingSpeed<br/>WPM, word count, durationMs"]
    Controller --> Translator["FocusSentenceTranslator<br/>Original or translated display text"]
    Cursor --> TranslatedSource["TranslatedFocusSource<br/>Wraps base cursor"]
    Translator --> PageTranslator["PageFocusTranslator<br/>Uses SentenceTranslations"]
    ReaderScreen --> Overlay["FocusReadingOverlay<br/>Dimming, typography, gestures"]
    ReaderScreen --> Hud["FocusReadingHud<br/>Controls and status"]
```

**Diagram sources**
- [ReaderScreen.kt:4920-4996](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L4920-L4996)
- [ReaderViewModel.kt:235-245](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L235-L245)
- [FocusReadingController.kt:1-150](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadingController.kt#L1-L150)
- [FocusReadingCursor.kt:1-156](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadingCursor.kt#L1-L156)
- [FocusReadingSpeed.kt:1-98](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadingSpeed.kt#L1-L98)
- [FocusTranslatedReading.kt:1-127](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusTranslatedReading.kt#L1-L127)
- [FocusReadingOverlay.kt:61-160](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/FocusReadingOverlay.kt#L61-L160)
- [FocusReadingHud.kt:102-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadingHud.kt#L102-L200)

**Section sources**
- [FocusReadingController.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadingController.kt#L1-L200)
- [FocusReadingCursor.kt:1-156](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadingCursor.kt#L1-L156)
- [FocusReadingSpeed.kt:1-98](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadingSpeed.kt#L1-L98)
- [FocusTranslatedReading.kt:1-127](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusTranslatedReading.kt#L1-L127)
- [FocusReadingHud.kt:102-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadingHud.kt#L102-L200)
- [FocusReadingOverlay.kt:61-302](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/FocusReadingOverlay.kt#L61-L302)
- [ReaderScreen.kt:4920-4996](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L4920-L4996)
- [ReaderViewModel.kt:235-245](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L235-L245)

## Core Components

### FocusReadingState

`FocusReadingState` is the single immutable snapshot exposed to the UI. It contains the displayed sentence, its publication locator, auto-advance enablement, playing flag, current WPM, end-of-document marker, optional read-aloud following mode, and the original line length for bilingual displays. Because it is a data class, state updates create new snapshots that replace the previous value in the underlying `MutableStateFlow`.

The `followingReadAloud` field is significant because some operations—manual auto-advance change, play, pause, step, and WPM step—are no-ops while focus reading mirrors read aloud. In that mode, read aloud drives the sentence and playback instead of the focus timer.

**Section sources**
- [FocusReadingController.kt:1-60](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadingController.kt#L1-L60)

### FocusReadingController

The controller coordinates four things:

1. **Lifecycle.** `start`, `startWithCursor`, and `startFollowingReadAloud` each increment `sessionGeneration`, cancel previous timers and step jobs, discard the old cursor if necessary, and initialize `FocusReadingState`.
2. **Auto-advance timer.** `play` records a requested-while-paused flag, marks the state as playing, and restarts the private timer loop if a step job is not already active.
3. **Manual stepping.** `next`, `previous`, and the shared `step` cancel existing jobs, launch a new step coroutine, move through the cursor, update state, and restart the timer only if auto-advance was requested.
4. **Persistence coordination.** WPM and auto-advance flows are merged from `AppSettingsRepository` with `distinctUntilChanged`, and writes use `pendingWpmWrites`/`pendingAutoWrites` counters so an immediate programmatic update does not overwrite itself during configuration load.

`stop` cancels all in-flight work, nulls the cursor, clears the state, and returns the last known locator for position restoration.

**Section sources**
- [FocusReadingController.kt:60-260](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadingController.kt#L60-L260)
- [FocusReadingController.kt:260-425](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadingController.kt#L260-L425)

### FocusReadingCursor

`FocusReadingCursor` builds two `Content.Iterator` streams from the same adjusted element locator: one for forward motion and one for backward motion. Forward traversal caches newly discovered sentences in a `ArrayDeque`; backward traversal fills earlier elements when the start point has been reached. An in-memory buffer makes backward stepping fast until the buffer limit is reached, after which the backward iterator is consulted again.

The tokenizer uses `BoundedSentenceTokenizer.factory` with `sentencesPerRequest = 1`, ensuring only one sentence is pulled per call. Empty textual segments are ignored by `focusSentence`, which requires at least one letter or digit character. When the cursor is opened, forward elements are consumed until at least one non-empty sentence list is produced; then `alignInitialElement` finds the closest matching sentence to the initial locator. Close matching considers the sentence prefix, followed by a loose match, and finally index zero.

Because the initial `Locator.Text()` points to the exact insertion offset, alignment is based on `SelectionTarget.of(startLocator, sentenceTokenizer)` rather than an exact string comparison. This matters when a paragraph spans multiple rendered pages or when whitespace differs between tokenization and stored locator text.

**Section sources**
- [FocusReadingCursor.kt:1-156](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadingCursor.kt#L1-L156)

### FocusReadingSpeed

`FocusReadingSpeed` encapsulates the pacing model used by both auto-advance and WPM configuration:

| Constant | Meaning |
|---|---|
| `DEFAULT_WPM` | Default 300 words per minute |
| `MIN_WPM` | Lower bound applied to duration calculation |
| `MAX_WPM` | Upper bound applied to duration calculation |
| `MIN_SENTENCE_MS` | Minimum sentence stay duration |
| `STEPS` | Discrete offered values from 150 to 800 |

Duration calculation counts effective words, adds clause punctuation pauses up to five entries, adds terminal punctuation pause when present, coerces the result against `MIN_SENTENCE_MS`, and scales the base sentence time from WPM. Effective word counting treats CJK ideographs, kana, and Hangul as half a word while preserving combining marks, contractions, and hyphenated word grouping.

This distinction prevents CJK-heavy sentences from being skipped too quickly while avoiding extremely short durations for empty or punctuation-only input.

**Section sources**
- [FocusReadingSpeed.kt:1-98](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadingSpeed.kt#L1-L98)

### FocusTranslatedReading

Translation support is expressed as an optional pipeline rather than a replacement for the cursor:

1. `FocusSentenceTranslator` describes whether the translation service is bilingual and supplies `display(original, locator)`.
2. `PlainFocusSource` exposes the unmodified cursor directly.
3. `TranslatedFocusSource` walks the base cursor but replaces returned text with `FocusDisplayText`.
4. `PageFocusTranslator` resolves the sentence through `SentenceTranslations` using `SpeechKey.sentenceAt`, falls back to the original text on failure, and preserves cancellation exceptions.

`originalLength` stores the byte or character offset of the newline separating original and translated lines when bilingual. The original locator is never replaced, so page synchronization and furthest-position tracking continue to refer to the book's language.

**Section sources**
- [FocusTranslatedReading.kt:1-127](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusTranslatedReading.kt#L1-L127)

### FocusReadingOverlay

The overlay dims the current page using three alpha levels: E Ink mode uses the highest dim, scrolling increases dim, and normal LCD mode uses the middle level. Tap handling delegates center and edge regions to `ReaderTapZones.actionAt`, turning tap zones into either chrome visibility, inert areas, or next/previous navigation. Horizontal drag distance determines direction, corrected for RTL progression.

Accessibility exposes custom actions for previous sentence, next sentence, and toggling chrome. Bilingual coloring splits annotated strings by `originalLength`: the segment before the newline uses `originalColor`, the remainder uses `translationColor`. If translation is unavailable or fails, the sentence remains unchanged.

Font sizing begins from a scaled base, measures candidate sizes up to `MAX_MEASURE`, steps down by small increments to fit height constraints, and finally falls back to scrolling at the configured minimum size. Scrolling is reset when the sentence changes via `LaunchedEffect(text)`.

**Section sources**
- [FocusReadingOverlay.kt:61-302](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/FocusReadingOverlay.kt#L61-L302)

### FocusReadingHud

The HUD renders a top-area close button, a minimal top app bar with chapter or book title and percentage, and a bottom floating pill containing manual/auto selection, play or pause, slower or faster speed steps, previous, and next buttons.

Animations are suppressed in E Ink mode to avoid refresh artifacts. The exit button closes focus reading through the provided callback. Typography opening pauses focus reading unless it is mirroring read aloud. Auto-advance changes propagate through the action layer into the controller, while speed changes use the stepped discrete scale.

**Section sources**
- [FocusReadingHud.kt:102-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadingHud.kt#L102-L200)

## Architecture Overview

The runtime control flow combines a state-driven Compose layer with coroutines for asynchronous sentence discovery and scheduling.

```mermaid
flowchart TD
    StartUserAction["User enables Focus Reading"] --> StopAloud["ReaderViewModel.stop() Read Aloud"]
    StopAloud --> StartController["FocusReadingController.start(...)"]
    StartController --> OpenCursor["FocusReadingCursor.open(...)"]
    OpenCursor --> LoadSentences["Tokenize and align initial sentence"]
    LoadSentences --> SetState["Replace FocusReadingState"]
    SetState --> RenderOverlay["FocusReadingOverlay draws sentence"]
    SetState --> RenderHud["FocusReadingHud draws controls"]
    SetState --> SyncNavigator["ReaderScreen LaunchedEffect sets navigator target"]
    PlayAction["Play or Auto-Advance Enabled"] --> TimerLoop["restartTimerLoop"]
    TimerLoop --> WaitDuration["awaitSentenceDuration"]
    WaitDuration --> NextSentence["cursor.next()"]
    NextSentence --> UpdateState["Replace sentence and locator"]
    UpdateState --> ResumeOrFinish{"autoAdvance and playing?"}
    ResumeOrFinish -->|Yes| TimerLoop
    ResumeOrFinish -->|No| MarkEnd["playing=false, atEnd=true"]
```

**Diagram sources**
- [ReaderViewModel.kt:1895-1925](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L1895-L1925)
- [FocusReadingController.kt:120-425](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadingController.kt#L120-L425)
- [FocusReadingCursor.kt:80-156](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadingCursor.kt#L80-L156)
- [ReaderScreen.kt:2855-2890](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L2855-L2890)

## Detailed Component Analysis

### Lifecycle Ownership and Session Generation

`sessionGeneration` is central to thread- and sequence-safety. Every entry point—`start`, `startWithCursor`, `startFollowingReadAloud`, `stop`, `setAutoAdvance`, and the internal timer loop and step coroutine—records or increments it. Inside suspended operations, checks compare the recorded generation against the current one; if they differ, the operation returns early without touching state or the cursor.

This means:

- Starting focus reading while another session is still finalizing ignores stale results.
- Stopping mid-step avoids updating state after `mutableState.value = null`.
- WPM changes do not race with an ongoing sentence display.
- Following read aloud cannot accidentally transition back into independent auto-advance once focus reading has been stopped or restarted.

```mermaid
stateDiagram-v2
    [*] --> Inactive
    Inactive --> Active : "start or startFollowingReadAloud"
    Active --> Paused : "pause, background pause, or auto-advance disabled"
    Paused --> Active : "play or resume"
    Active --> Completed : "forward step reaches end"
    Completed --> Active : "manual previous step"
    Active --> Inactive : "stop"
    Inactive --> Inactive : "no-op while inactive"
```

**Diagram sources**
- [FocusReadingController.kt:120-425](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadingController.kt#L120-L425)

**Section sources**
- [FocusReadingController.kt:60-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadingController.kt#L60-L200)

### Sentence Duration and Coroutine Scheduling

`awaitSentenceDuration` implements an interruptible countdown. Its main loop recomputes `totalMs` from the latest `currentWpm` so changing speed during a sentence affects the remaining time rather than restarting entirely. Each iteration launches two concurrent tasks inside a `coroutineScope`:

1. `sleep(remainingMs)`
2. `mutableWpm.first { it != currentWpm }`

`select` completes when either task finishes. If the WPM watcher finishes first, the elapsed duration is added to `progress` so the sentence does not lose time unfairly; if the sleeper finishes, progress reaches one and the loop ends.

This produces smooth behavior:

- Increasing speed reduces the remaining sleep duration proportionally.
- Decreasing speed extends the current sentence duration without cancelling it.
- Changing the persisted WPM while focus reading is active merges into `mutableWpm` and immediately affects the next computation.
- Cancelled jobs never update state or advance the cursor past the intended boundary.

**Section sources**
- [FocusReadingController.kt:360-425](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadingController.kt#L360-L425)
- [FocusReadingSpeed.kt:1-98](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadingSpeed.kt#L1-L98)

### Manual vs Automatic Advancement

Both manual and automatic paths converge at the cursor movement stage. After a successful step, `keepPlaying` is true only when `playRequested` and `autoAdvance` are both enabled. This lets users switch between Manual and Auto without jumping unexpectedly: `setAutoAdvance(true)` explicitly resets `playRequested`, and auto-advance stays paused until the user presses play.

If auto-advance is enabled when reaching the end, the controller transitions to `atEnd = true` and `playing = false`. Pressing next again does nothing further; pressing previous returns toward earlier sentences and can restore `atEnd` depending on how many buffered elements remain.

**Section sources**
- [FocusReadingController.kt:200-360](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadingController.kt#L200-L360)

### Focus Sentence Styling and Hit Testing

The overlay computes styling as follows:

| Aspect | Decision Source |
|---|---|
| Background dim | E Ink, scrolling, or LCD mode |
| Font family | Current reader font family plus imported fonts |
| Base size | Reader font multiplied by a focal scaling factor, reduced for very long sentences |
| Final size | Measured candidates constrained by screen width and height |
| Line height | Reader preference clamped between 1.25 and 2.2 |
| Letter spacing | Preview mapping of reader letter spacing |
| FontWeight | Preview mapping of reader font weight |
| Alignment | Centered block with vertical scroll fallback |
| Bilingual color | `originalColor` and `translationColor` separated at `originalLength` |
| Swipe threshold | Density-adjusted 48dp threshold, RTL-corrected |
| Action zone | `ReaderTapZones.actionAt` with no scrolling |
| Accessibility | Previous sentence, next sentence, and show/hide chrome |

Hit testing deliberately excludes scrolling from `actionAt` even though the text box may be vertically scrollable. Taps therefore behave like page gestures rather than text-drag gestures, while horizontal swipes are independently accumulated across `detectHorizontalDragGestures`.

**Section sources**
- [FocusReadingOverlay.kt:61-302](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/FocusReadingOverlay.kt#L61-L302)

## Sentence Discovery, Positioning, and Cursor Drift

### Discovery Inside the Current Viewport

`FocusReadingCursor.open` adjusts the starting locator to remove its stored text range, then creates forward and backward `Content` iterators from the publication content service. Forward iteration consumes elements until `tokenizeSentences` returns at least one non-empty list, filtering out segments without letters or digits. Once sentences exist, `alignInitialElement` positions the internal index relative to the starting locator.

Backward motion pulls previous elements through `backwardElements.previousOrNull()`, tokenizes them, prepends their sentences, and adjusts the current index accordingly. This buffering strategy gives instant backwards stepping until the buffer is exhausted, after which additional prior elements are loaded lazily.

### Paragraphs Spanning Multiple Pages

When a paragraph spans several resources, two cases matter:

1. The starting locator points into an early resource. `open` moves forward until sentences are found, ignoring empty resources along the way.
2. The starting locator's text range matches the beginning of a later split. `alignInitialElement` uses `SelectionTarget.of(startLocator, sentenceTokenizer)` to compute the intended match region, allowing close and loose prefix matching instead of requiring an exact substring.

As a result, focus reading does not silently fail simply because the exact Locator text is longer than the visible page fragment. It still depends on sentence boundaries recognized by `TextContentTokenizer` and `BoundedSentenceTokenizer`, so malformed or single-token content may return fewer aligned results.

### Navigator Synchronization and Furthest Positions

`ReaderScreen` maintains a `lastFocusLocator` variable updated whenever focus reading reports a non-null locator. When focus reading becomes inactive, the most recent non-null locator is placed into `pendingFocusExitLocator`, guarded by a generation counter and application-move counter. A separate `LaunchedEffect` waits until reflow is idle and then navigates to that locator.

`focusExitStillWanted` compares the pending utterance against the current navigator location and confirms the guard generation has not advanced past the expected application moves. This protects against outdated exit requests caused by rapid focus sessions, navigator activity, or page translations.

Furthest-position recording is coupled indirectly. `ReaderViewModel` collects the controller state, maps it to a resolved progression through `positions::resolve`, filters distinct values, and forwards them to `sessions::onPageTurned`. As long as the locator remains stable, page turns recorded by other reader interactions also feed progress tracking; a rapidly changing focus locator generates a fresh progression point.

**Section sources**
- [FocusReadingCursor.kt:80-156](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadingCursor.kt#L80-L156)
- [ReaderScreen.kt:2822-2890](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L2822-L2890)
- [ReaderViewModel.kt:1845-1870](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L1845-L1870)

### Known Compatibility Concerns

#### Cursor drift on fast scrolls

The controller does not measure viewport geometry or pixel offset. When the user scrolls quickly while auto-advance runs, the next locator may describe a position that has already scrolled away from view. `ReaderScreen` reacts by asking the navigator to navigate to the current focus locator whenever it changes; however, this happens outside gesture animations and can compete with native swipe settling.

Recommendations:

- Let rapid scroll events settle before continuing scheduled navigation.
- Revalidate `spokenShowing(nav, utterance)` before invoking navigation.
- Treat the navigator target as a hint when focus reading is only mirroring read aloud; in that mode, `ReaderScreen` explicitly skips navigator sync because read aloud owns positioning.

#### Missed sentences after manual navigation

A direct jump or library navigation can place the reader at a locator that no longer belongs to the currently buffered sentence. On the next `next()` or `previous()` call, `FocusReadingCursor` loads content from the iterator; if the jump skips ahead past the cached history, there is no immediate backward buffer. The subsequent tokenizer call discovers new sentences, but previously skipped intermediate sentences are not retroactively inserted into the in-memory history.

Mitigations include forcing a cursor refresh through a new `start` call and treating the initial alignment as a coarse anchor rather than proof of contiguous coverage.

#### Fixed-layout books

Fixed layout affects resource layout and pagination, but focus reading relies on logical `Content` elements and sentence boundaries rather than visual pages. Consequently, logical sentence advancement generally works; however, measured font-size calculations depend on Compose layout constraints during overlay rendering. Extremely large fixed pages may hit `MAX_MEASURE` measurement bounds and fall back to scrolling, which is already handled. Bilingual display remains unaffected because it depends on `originalLength` rather than layout metrics.

**Section sources**
- [FocusReadingCursor.kt:100-156](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadingCursor.kt#L100-L156)
- [ReaderScreen.kt:2855-2890](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L2855-L2890)
- [FocusReadingOverlay.kt:200-302](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/FocusReadingOverlay.kt#L200-L302)

## Dependency and Integration Analysis

### Reader ViewModel Bridge

The reader creates a single `FocusReadingController` using the view-model scope and optional `AppSettingsRepository`. State exposure goes through `focusReadingState`, which the UI observes. Public commands stop read aloud before entering focus reading, start or follow focus reading, stop, step, play, pause, adjust auto-advance, and step WPM. Progress tracking converts controller locators into progression records sent to the session recorder.

```mermaid
sequenceDiagram
    participant Screen as "ReaderScreen"
    participant VM as "ReaderViewModel"
    participant Controller as "FocusReadingController"
    participant Cursor as "FocusReadingCursor"
    participant Service as "Publication Content Service"

    Screen->>VM: "startFocusReading(selection)"
    VM->>Screen: "readAloud.stop()"
    VM->>Controller: "start(publication, selection)"
    Controller->>Cursor: "open(publication, startLocator)"
    Cursor->>Service: "content(elementLocator)"
    Service-->>Cursor: "forward and backward iterators"
    Cursor->>Service: "iterator.nextOrNull() until sentence exists"
    Cursor-->>Controller: "aligned first sentence"
    Controller->>Screen: "state emits FocusReadingState"
```

**Diagram sources**
- [ReaderViewModel.kt:1900-1925](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L1900-L1925)
- [FocusReadingController.kt:120-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadingController.kt#L120-L200)
- [FocusReadingCursor.kt:120-156](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadingCursor.kt#L120-L156)

**Section sources**
- [ReaderViewModel.kt:235-245](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L235-L245)
- [ReaderViewModel.kt:1900-1945](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L1900-L1945)

### Read-Aloud Coupling

Two modes coexist without replacing the other:

1. **Independent focus reading.** `startFocusReading` calls `readAloud.stop()` before launching the controller. Play and pause control the focus timer.
2. **Mirrored read aloud.** `startFollowingFocusReading` and `updateFollowingFocusReading` set `followingReadAloud` and keep read aloud running. While mirrored, `ReaderScreen` feeds spoken text and play state into the controller instead of advancing focus with its own timer.

In mirrored mode, overlay and HUD actions that would normally touch the focus timer instead delegate to the read-aloud feature: previous and next skip backward/forward, and play/pause become `resume` and `pause`.

**Section sources**
- [ReaderScreen.kt:3248-3275](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L3248-L3275)
- [ReaderScreen.kt:4948-4996](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L4948-L4996)
- [FocusReadingController.kt:187-220](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadingController.kt#L187-L220)

### Menu and Chrome Entry Flow

Entry points begin in higher layers such as the reader chrome or overflow menu and funnel through `ReaderScreen`'s `onFocusReadingAction`. The screen decides between:

- Normal start from the current selection locator.
- Translated start when a `PageFocusTranslator` is successfully created for the active page translation run.
- Following start when a voice session for the same book is active.

Each variant calls into `ReaderViewModel`, which stops any active read-aloud session unless mirrored mode is intentionally chosen afterward. Exit routes through `exitFocusReading`, which records the pending locator, hides the HUD, and invokes `onFocusReadingAction.stop`.

**Section sources**
- [ReaderScreen.kt:3200-3245](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L3200-L3245)
- [ReaderViewModel.kt:1900-1945](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L1900-L1945)

## Usage Examples: Enable, Navigate, Follow Read Aloud, Disable

### Enable Focus Reading from Selection

The clean path is:

1. The user selects a sentence or tap zone within the reader.
2. `ReaderScreen` builds a locator from that selection.
3. If a page translation exists, the screen tries `PageFocusTranslator` and calls the translated-start hook when successful.
4. `ReaderViewModel.startFocusReading` or `startFocusReading(..., translator)` stops read aloud and launches `FocusReadingController.start`.
5. The controller opens the cursor, loads the first sentence, and emits a non-null `FocusReadingState`.
6. `ReaderScreen` renders `FocusReadingOverlay` and `FocusReadingHud`, and begins navigator synchronization.

If the selector points to content with no sentences, `FocusReadingCursor.open` returns `null` and `start` returns `false`, leaving the focus state null.

**Section sources**
- [ReaderScreen.kt:3208-3245](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L3208-L3245)
- [ReaderViewModel.kt:1900-1925](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L1900-L1925)
- [FocusReadingController.kt:120-190](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadingController.kt#L120-L190)

### Navigate Manually

Manual navigation disables the auto-advance timer by calling `step`, which cancels `timerJob` and performs exactly one cursor transition. If auto-advance was already requested, the timer resumes after a successful step. At the document end, forward steps produce `atEnd = true` and stop playing. Backward steps keep or restore `playing` according to the previous request.

### Toggle Auto-Advance

`setAutoAdvance` updates the in-memory flag, immediately clears playing and cancels the timer, and schedules a write to `AppSettingsRepository`. Pending write counters prevent a background settings loader from reverting the just-applied change. Any live settings stream update likewise skips writing when the local and persisted values already agree.

### Increase or Decrease Speed

`stepWpm` snaps the delta through `FocusReadingSpeed.step`, updates the current WPM snapshot, propagates it into the active state, and schedules persistence. During auto-advance, `awaitSentenceDuration` reads the live WPM and resumes its interrupted countdown with the new duration.

### Mirror Read-Aloud Sentences

When the voice session for the book is active, `ReaderScreen` computes bilingual display text and invokes `updateFollowingFocusReading`. `updateFollowingReadAloud` rejects early if fields equal the current state. It updates sentence, locator, play state, `atEnd`, and original length without starting the timer. Navigation in mirrored mode calls read aloud skip methods instead of the focus cursor.

### Disable Focus Reading

`stopFocusReading` calls `stop` on the controller, retrieves the last known locator, and lets `ReaderScreen` schedule the navigator move. If read aloud is running, focus reading should have already stopped or switched to mirrored mode; otherwise it releases the cursor and clears the state.

**Section sources**
- [FocusReadingController.kt:200-360](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadingController.kt#L200-L360)
- [ReaderScreen.kt:3225-3275](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L3225-L3275)

## Performance Considerations

| Aspect | Behavior | Recommendation |
|---|---|---|
| Sentence loading | One sentence per forward or backward request | Keep `sentencesPerRequest = 1` unless paging needs change |
| History buffer | `ArrayDeque` grows only when navigating beyond cached content | Monitor memory for documents with many unread paragraphs |
| Tokenizer overhead | `TextContentTokenizer` wraps each element | Prefer existing `text` segments where possible |
| WPM update latency | Watcher interrupts sleep immediately | Avoid excessively frequent WPM churn in loops |
| Auto-advance precision | Progress accumulates partial second elapsed time | Accept sub-1ms jitter; use `coerceAtLeast(1L)` for sleep remaining |
| Long sentence measurement | Candidate size search steps down by 0.5sp | Limit iterations through the `fits` predicate |
| Bilingual split | `originalLength` substring split | Validate `split` and delimiter before splitting |
| E Ink overlays | Animation disabled | No extra redraw cost beyond visible state change |
| Accessibility | Three custom actions | Ensure action labels remain consistent with visible chrome |

[No sources needed since this section consolidates observed behaviors into guidance]

## Troubleshooting Guide

### Feature does not start

Possible causes:

- `publication` is null in `startFocusReading`.
- `FocusReadingCursor.open` returns null because content iterator could not be obtained.
- Initial forward element iteration exhausts content without producing any sentence.
- A newer session generation canceled the open result.

Verify that the selector locator is valid and that the resource contains recognizable textual content.

**Section sources**
- [FocusReadingController.kt:120-190](file://app/src/main/kokemono/com/chmouel/liseur/reader/focus/FocusReadingController.kt#L120-L190)
- [FocusReadingCursor.kt:120-156](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadingCursor.kt#L120-L156)

### Cursor drift after scroll

Causes include competing gesture animations, stale navigator targets, or `re.flow` active during a scheduled navigator move. The screen waits for gate state and reflow to finish before navigating, but extremely fast user scrolling can still leave the navigator slightly behind the focus locator.

Fixes:

- Avoid triggering focus auto-advance during ongoing gesture animations.
- Recheck `spokenShowing` before moving the navigator.
- For mirrored read-aloud mode, allow read aloud to drive positioning and skip navigator sync.

**Section sources**
- [ReaderScreen.kt:2855-2890](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L2855-L2890)

### Missed sentences after manual navigation

Causes include jumps past the in-memory history and locator text differing from tokenized sentence text. Alignment uses prefix matching rather than full-range equality, but no mechanism refills earlier history except through explicit backward stepping.

Fixes:

- Restart focus reading at the new location to rebuild the initial alignment.
- Step backward to force history cache population before continuing forward.
- Verify that `SelectionTarget.of` produces a non-null target.

**Section sources**
- [FocusReadingCursor.kt:80-120](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadingCursor.kt#L80-L120)

### Auto-advance does not resume after changing WPM

The waiting coroutine cancels the sleeper and recomputes progress from elapsed time rather than restarting. This is intentional. If the timer appears frozen, confirm that `autoAdvance` and `playing` are both true and that `playRequested` is set. `pause()` clears `playRequested`, so returning to Auto must occur through `setAutoAdvance(true)`.

**Section sources**
- [FocusReadingController.kt:260-425](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadingController.kt#L260-L425)

### Translated sentence does not appear

Causes include missing translation, empty translated result, failed resolution, and cancelled translation request. `PageFocusTranslator` returns the original text on most failures, and cancellation is rethrown so higher-level components can react.

Bilingual mode only formats dual lines when the translated result differs from the trimmed original.

**Section sources**
- [FocusTranslatedReading.kt:40-90](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusTranslatedReading.kt#L40-L90)
- [FocusTranslatedReading.kt:92-127](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusTranslatedReading.kt#L92-L127)

### Overlay gesture conflicts

Center taps hide chrome; left/right regions trigger turns; edges show chrome. If swipes do not turn pages, verify that total drag crosses the density-adjusted threshold and that RTL correction matches `readingProgression`. Accessibility actions bypass gesture logic and should still invoke previous/next callbacks.

**Section sources**
- [FocusReadingOverlay.kt:61-160](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/FocusReadingOverlay.kt#L61-L160)

## Conclusion

Focus Reading separates the reading timeline from the physical page. `FocusReadingController` is responsible for when and why the sentence changes; `FocusReadingCursor` is responsible for what sentences exist; `FocusReadingSpeed` is responsible for how long each sentence deserves to remain; and `ReaderScreen` keeps the visual navigator, focus overlay, HUD, read-aloud session, and furthest-position tracker coordinated.

The design favors predictable cancellation over busy polling: every lifecycle method raises a generation number, both the timer loop and step coroutine check it, and `awaitSentenceDuration` uses a selectable watcher to respond to WPM changes without losing elapsed progress. Translation is layered as a display wrapper rather than a rewrite of the cursor, preserving original locators for session and positioning semantics.

Common issues arise mainly at the boundary between logical sentence advancement and physical layout. Cursor drift stems from overlapping gesture animation and navigator updates; missed sentences come from assumptions about contiguous history after manual navigation; and fixed-layout compatibility mostly depends on measurement fallbacks rather than cursor logic. Understanding these boundaries makes fixes targeted rather than broad.

[No sources needed since this section summarizes findings without quoting specific implementation lines]