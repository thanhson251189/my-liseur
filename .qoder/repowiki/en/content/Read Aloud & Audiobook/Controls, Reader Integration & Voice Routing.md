# Controls, Reader Integration & Voice Routing

<cite>
**Referenced Files in This Document**
- [ReaderNarrateEntry.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderNarrateEntry.kt)
- [ReaderReadAloud.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderReadAloud.kt)
- [SpokenMarkTaps.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/SpokenMarkTaps.kt)
- [SpokenPassage.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/SpokenPassage.kt)
- [ReadAloudFeature.kt](file://app/src/main/kotlin/com/chmouel/liseur/readaloud/ReadAloudFeature.kt)
- [ReadAloudProblem.kt](file://app/src/main/kotlin/com/chmouel/liseur/readaloud/ReadAloudProblem.kt)
- [ReadAloudReporter.kt](file://app/src/main/kotlin/com/chmouel/liseur/readaloud/ReadAloudReporter.kt)
- [ListeningCheckpoints.kt](file://app/src/main/kotlin/com/chmouel/liseur/readaloud/ListeningCheckpoints.kt)
- [PausedListening.kt](file://app/src/main/kotlin/com/chmouel/liseur/readaloud/PausedListening.kt)
- [VoiceResolver.kt](file://app/src/main/kotlin/com/chmouel/liseur/tts/VoiceResolver.kt)
- [OpenAiSpeechService.kt](file://app/src/main/kotlin/com/chmouel/liseur/tts/OpenAiSpeechService.kt)
- [DeviceSpeechService.kt](file://app/src/main/kotlin/com/chmouel/liseur/tts/DeviceSpeechService.kt)
- [SpeechKey.kt](file://app/src/main/kotlin/com/chmouel/liseur/tts/SpeechKey.kt)
- [ApiKeystore.kt](file://app/src/main/kotlin/com/chmouel/liseur/tts/ApiKeystore.kt)
- [ServerKeys.kt](file://app/src/main/kotlin/com/chmouel/liseur/tts/ServerKeys.kt)
- [SpeechLocalNetworkPrompt.kt](file://app/src/main/kotlin/com/chmouel/liseur/tts/SpeechLocalNetworkPrompt.kt)
- [SpeechReadAloud.kt](file://app/src/main/kotlin/com/chmouel/liseur/tts/SpeechReadAloud.kt)
- [ReadAloudSettingsScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudSettingsScreen.kt)
- [ReadAloudControllerPolicy.kt](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudControllerPolicy.kt)
- [ReadAloudSpeed.kt](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudSpeed.kt)
- [AppContainer.kt](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt)
- [0043-openai-compatible-read-aloud.md](file://docs/adr/0043-openai-compatible-read-aloud.md)
- [0052-read-aloud-finds-its-place-in-long-elements.md](file://docs/adr/0052-read-aloud-finds-its-place-in-long-elements.md)
- [0053-read-aloud-skips-notes-ruby-readings-and-hidden-text.md](file://docs/adr/0053-read-aloud-skips-notes-ruby-readings-and-hidden-text.md)
- [0056-read-aloud-can-repeat-a-sentence-and-skip-a-paragraph.md](file://docs/adr/0056-read-aloud-can-repeat-a-sentence-and-skip-a-paragraph.md)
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
This document explains how read aloud is wired from the reader chrome into playback, voice routing, and diagnostics. The reader menu decides whether the entry shows as **Start** or **SetUp**. When it plays, a reader-facing overlay owns the player controls; tappable spoken marks open that overlay by selecting their segment. A separate toggle opens the same flow for translated pages. Speed, repeat, paragraph skip, transcript jump, and concurrent-controller rules all sit behind a single feature interface backed by device voices, a self-hosted OpenAI-compatible server, or the Play build's Gemini path. Voice selection is resolved per language and scope, keys are encrypted per-server, and failures are reported as categorized notices with a small reporter hook.

## Project Structure
The read-aloud surface crosses three cooperating areas:

- Reader chrome and tap handling: where the action starts and where page-tap questions land.
- Speech services and session management: which voice provider is used, how sessions are created and controlled, and how failures propagate.
- Diagnostics and persistence: saved places, problem lifecycle, and usage reporting.

```mermaid
graph TB
  subgraph "Reader chrome"
    RN["ReaderNarrateEntry"]
    RRA["ReaderReadAloud"]
    SMT["SpokenMarkTaps"]
    SP["SpokenPassage"]
  end

  subgraph "Playback control"
    RAF["ReadAloudFeature"]
    SRA["SpeechReadAloud"]
    RLCP["ReadAloudControllerPolicy"]
    RS["ReadAloudSpeed"]
    PLS["PausedListening"]
    LCK["ListeningCheckpoints"]
    RAP["ReadAloudProblem"]
  end

  subgraph "Voice routing"
    VR["VoiceResolver"]
    DSS["DeviceSpeechService"]
    OAS["OpenAiSpeechService"]
    AKS["ApiKeyStore"]
    SKS["ServerKeys"]
    SLNP["SpeechLocalNetworkPrompt"]
    RASS["ReadAloudSettingsScreen"]
  end

  RN --> RRA
  RRA --> RAF
  SMT --> RAF
  SP --> RAF
  RAF --> SRA
  SRA --> DSS
  SRA --> OAS
  OAS --> SKS
  SKS --> AKS
  RAF --> PLS
  RAF --> LCK
  RAF --> RAP
  SRA --> VR
  RAF --> RS
  OAS --> SLNP
  SRA --> RASS
```

**Diagram sources**
- [ReaderNarrateEntry.kt:1-22](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderNarrateEntry.kt#L1-L22)
- [ReaderReadAloud.kt:1-92](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderReadAloud.kt#L1-L92)
- [SpokenMarkTaps.kt:1-168](file://app/src/main/kotlin/com/chmouel/liseur/reader/SpokenMarkTaps.kt#L1-L168)
- [SpokenPassage.kt:1-129](file://app/src/main/kotlin/com/chmouel/liseur/reader/SpokenPassage.kt#L1-L129)
- [ReadAloudFeature.kt:1-263](file://app/src/main/kotlin/com/chmouel/liseur/readaloud/ReadAloudFeature.kt#L1-L263)
- [SpeechReadAloud.kt:75-180](file://app/src/main/kotlin/com/chmouel/liseur/tts/SpeechReadAloud.kt#L75-L180)
- [OpenAiSpeechService.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/tts/OpenAiSpeechService.kt#L1-L200)
- [ServerKeys.kt:1-75](file://app/src/main/kotlin/com/chmouel/liseur/tts/ServerKeys.kt#L1-L75)

**Section sources**
- [ReaderNarrateEntry.kt:1-22](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderNarrateEntry.kt#L1-L22)
- [ReaderReadAloud.kt:1-92](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderReadAloud.kt#L1-L92)
- [ReadAloudFeature.kt:1-263](file://app/src/main/kotlin/com/chmouel/liseur/readaloud/ReadAloudFeature.kt#L1-L263)

## Core Components

### ReaderNarrateEntry
This enum is the menu entry decision for an unread book. `of(available, reflowable, configured)` returns:

- `null` when read aloud is unavailable for the build, or the book has no reflowable text.
- `Start` when settings already allow reading.
- `SetUp` when a voice has not been configured yet.

**Section sources**
- [ReaderNarrateEntry.kt:1-22](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderNarrateEntry.kt#L1-L22)

### ReaderReadAloud
`ReaderReadAloud` is what the reader screen receives to start narration without knowing the provider. It passes:

- The chosen `ReadAloudFeature`.
- Book identifier.
- `start(locator, speechTranslation?)`, which takes over any held sentence translation once its starting locator is ready.
- `awaitingCapture()` / `captured(...)`, so a pending pause place is measured after the page loads.
- `continueListening(...)` and a `unblocked` flow, so Continue listening waits for a BookOrbit choice or catch-up guard.
- Recording and resume-time helpers when Audiobook recording is available.

Two helpers coordinate deferred actions: `continueListeningWhenUnblocked` holds the resume request until unblocked; `readAloudStartLocator` prefers the original locator unless translated content supplies a coarse anchor.

**Section sources**
- [ReaderReadAloud.kt:1-92](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderReadAloud.kt#L1-L92)

### ReadAloudFeature interface
This is the abstraction the reader uses regardless of provider. Its state flows include `session`, `starting`, `problem`, and `notices`, plus operations such as `start`, `pause`, `resume`, `stop`, `skipForward`, `skipBackward`, `skipChapter`, `Player`, `VoiceSheet`, `SettingsScreen`, and translation lookup. `None` is the no-op implementation when the build offers nothing.

**Section sources**
- [ReadAloudFeature.kt:1-263](file://app/src/main/kotlin/com/chmouel/liseur/readaloud/ReadAloudFeature.kt#L1-L263)

### SpokenMarkTaps
A page-painted spoken mark needs special tap handling because no decoration listener claims the event. `SpokenMarkTaps`:

- Claims the tap only when `gate() && !pinching && !decorationOwnsMark` and either a translated sentence is active or an audiobook highlight is painted.
- Asks the page, within a fixed window (`DECIDE_MS = 250` ms), whether the finger hit the marked words.
- If the answer arrives before the reader changes page, toggles the chrome if on-mark; otherwise hands the tap to the normal zone behavior.
- Converts window coordinates to a fractional point inside the matching web view for the current canonical path.

`webMarksAt` evaluates a script against the attached WebView carrying the sentence's resource address.

**Section sources**
- [SpokenMarkTaps.kt:1-168](file://app/src/main/kotlin/com/chmouel/liseur/reader/SpokenMarkTaps.kt#L1-L168)

### SpokenPassage
`SpokenPassage` keeps the visible portion aligned with the voice without scrolling for every sentence:

- `startingPoint(navigator, selection)` augments the selection with the first visible element's CSS selector when they share a chapter, so the search does not restart at chapter top.
- `isShowing` checks whether the resource shown by the navigator still renders the page, then runs a DOM walk that reconstructs whitespace-normalized text, finds the selected block, matches the highlight, and reports whether its rectangles intersect the viewport.

**Section sources**
- [SpokenPassage.kt:1-129](file://app/src/main/kotlin/com/chmouel/liseur/reader/SpokenPassage.kt#L1-L129)

### ReadAloudSpeed
The offered speed steps widen above 2 so labels and media buttons stay readable. `of(stored)` maps a previously saved float to the nearest step instead of rejecting it outright, and `MAX` sizes output buffers.

**Section sources**
- [ReadAloudSpeed.kt:1-26](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudSpeed.kt#L1-L26)

## Architecture Overview

The reader asks `ReadAloudFeature.start(handle, selection, reader, translation?)`. In `SpeechReadAloud`, this creates a `NarrationSession` whose audio comes from the selected `SpeechService` (device TTS or OpenAI-compatible). `VoiceResolver` resolves the effective voice and language before synthesis. Failures become `ReadAloudNotice` events that pass through `beginOutcome`, while the problem facade surfaces them per-book. Playback checkpoints persist stable positions; pauses are stored independently so Continue listening can restore them later.

```mermaid
sequenceDiagram
  participant Menu as "ReaderMenu"
  participant Entry as "ReaderNarrateEntry"
  participant RRL as "ReaderReadAloud"
  participant Feature as "ReadAloudFeature"
  participant Impl as "SpeechReadAloud"
  participant Provider as "SpeechService"
  participant Resolve as "VoiceResolver"

  Menu->>Entry: compute(available, reflowable, configured)
  Note over Entry: null | Start | SetUp

  Menu->>RRL: onReadAloudFromHere()
  RRL->>Feature: start(handle, locator, reader, translation?)
  Feature->>Impl: create NarrationSession
  Impl->>Resolve: resolve(bookLanguage, catalogue, preferences)
  alt NeedsChoice
    Resolve-->>Feature: NeedsChoice
    Feature-->>Menu: show VoiceSheet
  else Resolved
    Resolve-->>Provider: synthesize(filteredSentenceText)
    Provider-->>Impl: SpeechAudio
    Impl-->>Feature: session playing
  end
```

**Diagram sources**
- [ReaderNarrateEntry.kt:1-22](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderNarrateEntry.kt#L1-L22)
- [ReaderReadAloud.kt:1-92](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderReadAloud.kt#L1-L92)
- [ReadAloudFeature.kt:1-263](file://app/src/main/kotlin/com/chmouel/liseur/readaloud/ReadAloudFeature.kt#L1-L263)
- [SpeechReadAloud.kt:75-180](file://app/src/main/kotlin/com/chmouel/liseur/tts/SpeechReadAloud.kt#L75-L180)
- [VoiceResolver.kt:1-180](file://app/src/main/kotlin/com/chmouel/liseur/tts/VoiceResolver.kt#L1-L180)

## Detailed Component Analysis

### Chrome entry: ReaderNarrateEntry
The reader menu hides the item entirely when `available` is false or the book lacks reflowable content. Otherwise it branches on configuration rather than forcing a dedicated flow on every tap.

```mermaid
flowchart TD
  A["Compute ReaderNarrateEntry"] --> B{"available && reflowable?"}
  B -->|No| C["Return null<br/>hide entry"]
  B -->|Yes| D{"configured?"}
  D -->|Yes| E["Start"]
  D -->|No| F["SetUp"]
```

**Diagram sources**
- [ReaderNarrateEntry.kt:1-22](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderNarrateEntry.kt#L1-L22)

**Section sources**
- [ReaderNarrateEntry.kt:1-22](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderNarrateEntry.kt#L1-L22)

### Control overlay: ReaderReadAloud and Player wiring
`ReaderReadAloud` isolates navigation concerns from the player implementation. `continueListeningWhenUnblocked` ensures the shelf's Continue-listening intent waits while a BookOrbit guard is active. `handoffPageTranslationToReadAloud` acquires the held translation, resolves the starting locator, and releases it only on failure paths.

The feature's `Player` composable paints the cover-layer controls only when raised by the chrome, exposes return-to-voice and read-from-here actions, and defers a fresh start when a new service was chosen mid-session.

```mermaid
classDiagram
  class ReaderReadAloud {
    +bookId String
    +start(Locator, SpeechTranslation?) void
    +awaitingCapture() Locator?
    +captured(Locator) void
    +continueListening() suspend Unit
    +unblocked Flow~Unit~
    +recordings() Flow~Recording~
    +restoreTime(Recording) suspend Long?
    +resumeTime(Recording) Long?
    +startRecording(AudioStart) void
  }

  class ReadAloudFeature {
    <<interface>>
    +isAvailable Boolean
    +configured StateFlow~Boolean~
    +session StateFlow~ReadAloudUi?~
    +starting StateFlow~String?~
    +problem StateFlow~ReadAloudProblem?~
    +notices SharedFlow~ReadAloudBookNotice~
    +start(handle, selection, reader, translation)
    +pause()
    +resume()
    +stop()
    +skipForward()
    +skipBackward()
    +skipChapter(forward)
    +Player(...) Composable
    +VoiceSheet(...) Composable
    +SettingsScreen(onBack) Composable
  }

  ReaderReadAloud --> ReadAloudFeature : "drives"
```

**Diagram sources**
- [ReaderReadAloud.kt:1-92](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderReadAloud.kt#L1-L92)
- [ReadAloudFeature.kt:1-263](file://app/src/main/kotlin/com/chmouel/liseur/readaloud/ReadAloudFeature.kt#L1-L263)

**Section sources**
- [ReaderReadAloud.kt:1-92](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderReadAloud.kt#L1-L92)

### Tap behavior: SpokenMarkTaps and SpokenPassage
The page-painted mark avoids double-handling when a Readium decoration owns it. `claims` computes ownership from pinching state, translated-page sentence presence, decoration ownership, and audiobook highlight. `onMark(answer)` treats only `"true"` as a hit, so a missing answer falls through to zones. `DECIDE_MS = 250` caps the decision time so slow pages do not hang a subsequent tap.

For passage following, `SpokenPassage.isShowing` runs a JavaScript DOM traversal that:

- walks text nodes, skipping zero-width and soft-hyphen characters,
- collapses whitespace consistently with the navigator,
- locates the target range using the remembered `before` prefix and exact highlight,
- returns whether the range intersects the viewport.

On long elements, placement uses ADR-0052's pre-location cursor and bounded navigator stepping; notes on excluded content are handled next.

```mermaid
flowchart TD
  Start(["Tap received"]) --> Gate{"gate() && !pinching &&<br/>!decorationOwnsMark"}
  Gate -->|No| Delegate["Delegate to normal zones"]
  Gate -->|Yes| Decide["Ask page within DECIDE_MS"]
  Decide --> Current{"isCurrent() && !pinching?"}
  Current -->|No| Delegate
  Current -->|Yes| Hit{"onMark(answer)?"}
  Hit -->|Yes| Toggle["Toggle reader chrome"]
  Hit -->|No| Delegate
  Delegate --> End(["Done"])
  Toggle --> End
```

**Diagram sources**
- [SpokenMarkTaps.kt:1-168](file://app/src/main/kotlin/com/chmouel/liseur/reader/SpokenMarkTaps.kt#L1-L168)

**Section sources**
- [SpokenMarkTaps.kt:1-168](file://app/src/main/kotlin/com/chmouel/liseur/reader/SpokenMarkTaps.kt#L1-L168)
- [SpokenPassage.kt:1-129](file://app/src/main/kotlin/com/chmouel/liseur/reader/SpokenPassage.kt#L1-L129)

### Why notes, ruby readings, and hidden text are excluded
ADR-0053 keeps the navigator walking the full publication so saved places, translations, highlights, and synchronization stay consistent. Only the text sent to each speech synthesizer is filtered:

- Footnote, endnote, rear-note, and note references — except in a true notes resource — are excluded.
- Ruby base annotations and fallback parentheses are skipped so only the base text speaks.
- Elements marked `hidden`, `aria-hidden="true"`, or with `display: none` in their own style are removed along with their descendants.
- `SpokenText` builds per-resource character-range exclusions, filters utterance text, and marks silent results. Silent utterances bypass cache preparation and synthesis but still advance checkpoints.

This preserves the shared `SpeechKey` contract between navigator requests and the prefetcher while preventing repeated or misleading vocalizations.

**Section sources**
- [0053-read-aloud-skips-notes-ruby-readings-and-hidden-text.md:1-162](file://docs/adr/0053-read-aloud-skips-notes-ruby-readings-and-hidden-text.md#L1-L162)

### Speed, repeat-sentence, skip-paragraph, and jump-from-transcript
- **Speed** is one of `ReadAloudSpeed.STEPS`; values older than the list normalize with `of(stored)`. Media players and the narrator both use the same step set.
- **Repeat-sentence** belongs to the session layer. While enabled, the engine replays the last piece of audio instead of moving on; the navigator position and saved place remain unchanged. Pause during repetition preserves the state, and a stop emits exactly one terminal completion. Repeat is off by default and is not saved across books.
- **Skip-paragraph** converts previous/next gestures into a block-level step. Paragraph ordinals come from `PublicationUtteranceCursor`; blocks sharing a CSS selector are treated as one paragraph. ADR-0052 is required for accurate movement, and silent-only blocks are ignored.
- **Jump from transcript** moves the reader to the sentence named by the transcript click, using the same locator pipeline as normal reads; ADR-0052 prevents falling back to chapter start for large elements.

**Section sources**
- [ReadAloudSpeed.kt:1-26](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudSpeed.kt#L1-L26)
- [0056-read-aloud-can-repeat-a-sentence-and-skip-a-paragraph.md:1-109](file://docs/adr/0056-read-aloud-can-repeat-a-sentence-and-skip-a-paragraph.md#L1-L109)
- [0052-read-aloud-finds-its-place-in-long-elements.md:1-136](file://docs/adr/0052-read-aloud-finds-its-place-in-long-elements.md#L1-L136)

### Controller policy and paused-listening state
`ReadAloudControllerPolicy` limits who may drive the media session. Calls must be from the app itself, trusted platform controllers, or Media3's own notification controller. Because the underlying service is not exported, the token boundary alone is insufficient — the policy is checked per call.

`PausedListening` stores the paused book together with the voice, language, and the revision of the saved position at pause time. Every write goes through the position writer queue so the baseline stays ordered. On restore, `toRestore` compares the stored revision and locator; any newer reader move discards the pause record. `captured` bumps the baseline once the page showing the heard sentence has landed.

```mermaid
stateDiagram-v2
  [*] --> Paused : "stop()"
  Paused --> Restoring : "toRestore(bookId)"
  Restoring --> Resumed : "revision still matches"
  Restoring --> Discarded : "reader moved"
  Resumed --> Playing : "resume()"
  Playing --> Paused : "pause()"
  Playing --> Failed : "notice"
  Failed --> Paused : "dismiss or retry"
  Discarded --> [*]
```

**Diagram sources**
- [ReadAloudControllerPolicy.kt:1-15](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudControllerPolicy.kt#L1-L15)
- [PausedListening.kt:1-172](file://app/src/main/kotlin/com/chmouel/liseur/readaloud/PausedListening.kt#L1-L172)
- [ReadAloudFeature.kt:1-263](file://app/src/main/kotlin/com/chmouel/liseur/readaloud/ReadAloudFeature.kt#L1-L263)

**Section sources**
- [ReadAloudControllerPolicy.kt:1-15](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudControllerPolicy.kt#L1-L15)
- [PausedListening.kt:1-172](file://app/src/main/kotlin/com/chmouel/liseur/readaloud/PausedListening.kt#L1-L172)

### AI voice routing: VoiceResolver, VoiceLabel, and OpenAI-compatible requests
`VoiceScope` binds a preference to a provider, context, and model so device-engine choices never leak to servers. `CatalogueVoice` answers whether it speaks a normalized language tag, returns an accent region when available, and supports exact-region match. `VoiceResolver.resolve` short-circuits when the book has no declared language, several candidates, or no compatible voice, producing `NeedsChoice` with a precise reason. `voiceFor` prefers a remembered voice scoped to the catalogue, then the global saved voice, then exact-region matches, then any matching voice.

OpenAI-compatible routing is implemented by `OpenAiSpeechService`:

- `owner(settings)` identifies the active server by origin.
- `commitServer(id)` stops the current session and selects a listed connection atomically.
- `voice(settings, voice?)` builds a `SessionVoice` with `maxConcurrent = 1`, since self-hosted servers under load degrade with parallel requests.
- Synthesis calls `requireAccess(base.toString())`, which drives the local-network prompt when Android denies network access.
- Keys come from `ServerKeys.origin(url)`, a scheme+host+port tuple.

Each key is encrypted under `noBackupFilesDir` through `ApiKeyStore`. Reads, writes, and removals take a mutex so a removal cannot race an outstanding save. Legacy single-key files are deleted on first modern access.

The Play build additionally provides device TTS through `DeviceSpeechService`, offering only offline voices and keeping the chosen engine package as part of the voice scope.

```mermaid
classDiagram
  class VoiceResolver {
    +resolve(book, catalogue, preferences) VoiceResolution
    +voiceFor(language, catalogue, preferences) String?
    +remembered(language, catalogue, preferences) String?
    +settingsLanguage(languages, session) String?
    +languages(catalogue, preferences, book, session, device) List~String~
    +sessionTag(language, book, voice) String
  }

  class OpenAiSpeechService {
    +id String
    +label Int
    +owner(s) String?
    +configured Flow~Boolean~
    +voiceName() String
    +sourceLabel() String
    +commitServer(serverId) void
    +unsettled(url) suspend Boolean
    +voice(s, voice) SessionVoice?
  }

  class ServerKeys {
    +store(origin) ApiKeyStore
    +get(origin) String?
    +set(origin, key) void
    +clear(origin) void
    +origin(url) String
  }

  class ApiKeyStore {
    +configured StateFlow~Boolean~
    +get() String?
    +set(key) void
    +clear() void
  }

  class DeviceSpeechService {
    +id String
    +catalogue(s) VoiceCatalogue?
    +setVoice(voice) suspend void
    +voices() Result~List~DeviceVoice~~
  }

  OpenAiSpeechService --> ServerKeys : "reads key per server"
  ServerKeys --> ApiKeyStore : "one encrypted store per origin"
  VoiceResolver <.. OpenAiSpeechService : "resolves choice"
  VoiceResolver <.. DeviceSpeechService : "resolves device voice"
```

**Diagram sources**
- [VoiceResolver.kt:1-180](file://app/src/main/kotlin/com/chmouel/liseur/tts/VoiceResolver.kt#L1-L180)
- [OpenAiSpeechService.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/tts/OpenAiSpeechService.kt#L1-L200)
- [ServerKeys.kt:1-75](file://app/src/main/kotlin/com/chmouel/liseur/tts/ServerKeys.kt#L1-L75)
- [ApiKeystore.kt:1-70](file://app/src/main/kotlin/com/chmouel/liseur/tts/ApiKeystore.kt#L1-L70)
- [DeviceSpeechService.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/tts/DeviceSpeechService.kt#L1-L200)

**Section sources**
- [VoiceResolver.kt:1-180](file://app/src/main/kotlin/com/chmouel/liseur/tts/VoiceResolver.kt#L1-L180)
- [OpenAiSpeechService.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/tts/OpenAiSpeechService.kt#L1-L200)
- [ServerKeys.kt:1-75](file://app/src/main/kotlin/com/chmouel/liseur/tts/ServerKeys.kt#L1-L75)
- [ApiKeystore.kt:1-70](file://app/src/main/kotlin/com/chmouel/liseur/tts/ApiKeystore.kt#L1-L70)
- [DeviceSpeechService.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/tts/DeviceSpeechService.kt#L1-L200)
- [0043-openai-compatible-read-aloud.md:1-186](file://docs/adr/0043-openai-compatible-read-aloud.md#L1-L186)

### Permission and settings gating
Local LAN access is gated per request. `SpeechLocalNetworkPrompt` observes `access.grants` and `access.blocks(url)`. When blocked, it requests the system permission once; on permanent denial it links to the app details settings page instead of repeating the request.

`ReadAloudSettingsScreen` collects service, server, model, voice, and key inputs. It is opened both from main settings and from the reader when no voice is configured. Settings rows report the active provider label and voice summary, or the fact that no voice is set up.

API keys are read immediately before each request, keyed by the server's origin, so changing servers never leaks the previous key. An unsettled server waits for its own model and voice lists before accepting typed input.

**Section sources**
- [SpeechLocalNetworkPrompt.kt:1-87](file://app/src/main/kotlin/com/chmouel/liseur/tts/SpeechLocalNetworkPrompt.kt#L1-L87)
- [ReadAloudSettingsScreen.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudSettingsScreen.kt#L1-L200)
- [OpenAiSpeechService.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/tts/OpenAiSpeechService.kt#L1-L200)

### Diagnostics: ReadAloudProblem, ReadingCheckpoints, and Reporter
`ReadAloudProblem` records the book, notice type, and whether it is recoverable. The pure reducer `ReadAloudProblems.next` transitions between:

- `Notice` when a failure occurs,
- `Started` when the start action is observed,
- `Playing` when audio actually begins and no failure happened afterward,
- `Dismissed` when the reader closes the panel,
- `SettingsChanged`, which clears the problem.

`PlayNow` is specialized to drop the visible problem only if the failure count has not grown while playback began — meaning the buffered audio never reached the output.

`ListeningCheckpoints.save` prepares the locator through the handle, resolves it against published positions, publishes a non-paced `PositionUpdate`, and marks the book as listened to. `share` signals an explicit sync request; periodic checkpoints suppress it.

`ReadAloudReporter.readAloudReporter(beginSession)` wraps a telemetry callback: completed reads, network/auth/service failures, and other errors map to distinct `UsageEvent` values.

```mermaid
flowchart LR
  Failure["ReadAloudNotice"] --> Reduce["ReadAloudProblems.next"]
  Reduce --> Visible{"recoverable?"}
  Visible -->|Yes| Show["Show in reader"]
  Visible -->|No| Stop["Stop session"]
  Show --> Playing["Audio reaches Output"]
  Playing --> Check{"failure count unchanged?"}
  Check -->|Yes| Dismiss["Clear problem"]
  Check -->|No| Keep["Keep visible"]
  Keep --> Retry{"retry succeeds?"}
  Retry -->|Yes| Dismiss
  Retry -->|No| Show
```

**Diagram sources**
- [ReadAloudProblem.kt:1-61](file://app/src/main/kotlin/com/chmouel/liseur/readaloud/ReadAloudProblem.kt#L1-L61)
- [Listenin gCheckpoints.kt:1-67](file://app/src/main/kotlin/com/chmouel/liseur/readaloud/ListeningCheckpoints.kt#L1-L67)
- [ReadAloudReporter.kt:1-18](file://app/src/main/kotlin/com/chmouel/liseur/readaloud/ReadAloudReporter.kt#L1-L18)

**Section sources**
- [ReadAloudProblem.kt:1-61](file://app/src/main/kotlin/com/chmouel/liseur/readaloud/ReadAloudProblem.kt#L1-L61)
- [ListeningCheckpoints.kt:1-67](file://app/src/main/kotlin/com/chmouel/liseur/readaloud/ListeningCheckpoints.kt#L1-L67)
- [ReadAloudReporter.kt:1-18](file://app/src/main/kotlin/com/chmouel/liseur/readaloud/ReadAloudReporter.kt#L1-L18)

## Dependency Analysis
```mermaid
graph LR
  RN["ReaderNarrateEntry"] --> RR["ReaderMenu"]
  RR --> RRA["ReaderReadAloud"]
  RRA --> RAF["ReadAloudFeature"]
  RAF --> SRA["SpeechReadAloud"]
  SRA --> VS["VoiceResolver"]
  SRA --> DS["DeviceSpeechService"]
  SRA --> OS["OpenAiSpeechService"]
  OS --> SK["ServerKeys"]
  SK --> AK["ApiKeyStore"]
  OS --> LNP["SpeechLocalNetworkPrompt"]
  RAF --> PLS["PausedListening"]
  RAF --> LCP["ListeningCheckpoints"]
  SRA --> RAR["ReadAloudReporter"]
  SRA --> RASP["ReadAloudSettingsScreen"]
```

**Diagram sources**
- [AppContainer.kt:1373-1395](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L1373-L1395)
- [SpeechReadAloud.kt:75-180](file://app/src/main/kotlin/com/chmouel/liseur/tts/SpeechReadAloud.kt#L75-L180)
- [OpenAiSpeechService.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/tts/OpenAiSpeechService.kt#L1-L200)
- [ServerKeys.kt:1-75](file://app/src/main/kotlin/com/chmouel/liseur/tts/ServerKeys.kt#L1-L75)

**Section sources**
- [AppContainer.kt:1373-1395](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L1373-L1395)

## Performance Considerations
- Per-sentence OpenAI-compatible synthesis runs one request at a time with a 120-second read timeout. Self-hosted servers benefit from serial work because parallel requests compete for the same CPU.
- `ReadAloudSpeed.MAX` sizes the PCM buffer; staying inside `STEPS` keeps latency predictable.
- Prefetching skips fully silent utterances produced by ADR-0053 filtering, avoiding wasted synthesis for footnote or hidden-text sentences.
- Placement in oversized chapters switches from unbounded navigator stepping to a plain-text cursor pre-search, capping expensive reflows.
- Speaker keys combine normalized text, locator address, selector, and optional before-prefix so near-duplicate sentences can still cache independently.
- The API key store batches file access behind a mutex and a background dispatcher so UI reads do not block IO.

[No sources needed since this section provides general guidance derived from earlier analyzed sections]

## Troubleshooting Guide

### Mismatched chapter targets
If play starts far behind the expected page, check that `SpokenPassage.startingPoint` could attach a visible-element selector and that `SpokenPassage.isShowing` confirms the same resource is displayed. For very large elements, rely on ADR-0052 pre-location; the cached selector is cleared on jump or voice change.

**Section sources**
- [SpokenPassage.kt:1-129](file://app/src/main/kotlin/com/chmouel/liseur/reader/SpokenPassage.kt#L1-L129)
- [0052-read-aloud-finds-its-place-in-long-elements.md:1-136](file://docs/adr/0052-read-aloud-finds-its-place-in-long-elements.md#L1-L136)

### Voice selection failures
A `NeedsChoice` notice means the resolver could not decide: missing declaration, ambiguous tags, no compatible voice, or failed catalogue fetch. Verify:

- The book declares a single primary language, or pick explicitly from `VoiceSheet`.
- The selected service lists voices compatible with that language; `CatalogueVoice.speaksExact(tag)` requires matching primary and regional tags.
- Remembered preferences match the catalogue scope; a changed model or server invalidates the old choice.
- For hosted providers, confirm the address contains a valid `v1` root, the model supports speech, and the voice exists on that model.

**Section sources**
- [VoiceResolver.kt:1-180](file://app/src/main/kotlin/com/chmouel/liseur/tts/VoiceResolver.kt#L1-L180)
- [0043-openai-compatible-read-aloud.md:1-186](file://docs/adr/0043-openai-compatible-read-aloud.md#L1-L186)

### Local-network and key gating
When a self-hosted server is blocked, `SpeechLocalNetworkPrompt` requests the permission once and escalates to system settings on permanent denial. Confirm:

- The prompt appears only for blocked URLs.
- The correct key is fetched via `ServerKeys.origin(url)`.
- Decryption failure deletes the corrupted file and clears `configured`.
- `OpenAiSpeechService.voice` performs `requireAccess` before synthesis, so a blocked URL fails before audio is requested.

**Section sources**
- [SpeechLocalNetworkPrompt.kt:1-87](file://app/src/main/kotlin/com/chmouel/liseur/tts/SpeechLocalNetworkPrompt.kt#L1-L87)
- [ApiKeystore.kt:1-70](file://app/src/main/kotlin/com/chmouel/liseur/tts/ApiKeystore.kt#L1-L70)
- [ServerKeys.kt:1-75](file://app/src/main/kotlin/com/chmouel/liseur/tts/ServerKeys.kt#L1-L75)
- [OpenAiSpeechService.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/tts/OpenAiSpeechService.kt#L1-L200)

### Reporter noise
Only the five documented notices plus completion are emitted by `readAloudReporter`. Excess categories usually mean a lower-level exception escaped into another path rather than being translated into a recognized `ReadAloudNotice`. Inspect:

- Whether the error came through `beginOutcome` as `Network`, `RateLimited`, `Service`, `Output`, `InvalidKey`, `InvalidVoice`, `TermsRequired`, `NoSpeech`, `NotSetUp`, `SelectionNotFound`, `Unavailable`, or `AudiobookUnavailable`.
- Whether a transient failure incorrectly becomes a terminal notice; recoverable problems should stay visible until `event.Playing` clears them.
- Whether checkpoint publishing accidentally recorded pace data, which `ListeningCheckpoints.save` deliberately leaves null.

**Section sources**
- [ReadAloudReporter.kt:1-18](file://app/src/main/kotlin/com/chmouel/liseur/readaloud/ReadAloudReporter.kt#L1-L18)
- [ReadAloudProblem.kt:1-61](file://app/src/main/kotlin/com/chmouel/liseur/readaloud/ReadAloudProblem.kt#L1-L61)
- [ListeningCheckpoints.kt:1-67](file://app/src/main/kotlin/com/chmouel/liseur/readaloud/ListeningCheckpoints.kt#L1-L67)

## Conclusion
The reader-to-TTS integration separates concerns cleanly: the chrome decides whether to start or set up, `ReaderReadAloud` coordinates positioning and translation handoff, `SpokenMarkTaps` handles page-painted marks, and `ReadAloudFeature` hides provider differences. `VoiceResolver` scopes choices safely, `ServerKeys`/`ApiKeyStore` protect secrets, and `ReadAloudProblem` with `ReadAloudReporter` gives diagnostic visibility without leaking internal exceptions. Repeat, paragraph skip, speed normalization, and `PausedListening` give listeners precise control, while ADR-0052 and ADR-0053 keep placement and vocabulary reliable for long or annotated books.