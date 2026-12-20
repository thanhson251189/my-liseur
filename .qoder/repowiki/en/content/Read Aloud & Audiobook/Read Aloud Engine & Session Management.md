# Read Aloud Engine & Session Management

<cite>
**Referenced Files in This Document**
- [ReadAloudPlayer.kt](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudPlayer.kt)
- [ReadAloudSession.kt](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudSession.kt)
- [AudiobookSession.kt](file://app/src/main/kotlin/com/chmouel/liseur/tts/AudiobookSession.kt)
- [VoiceResolver.kt](file://app/src/main/kotlin/com/chmouel/liseur/tts/VoiceResolver.kt)
- [SpeechService.kt](file://app/src/main/kotlin/com/chmouel/liseur/tts/SpeechService.kt)
- [DeviceSpeechService.kt](file://app/src/main/kotlin/com/chmouel/liseur/tts/DeviceSpeechService.kt)
- [GradiumTts.kt](file://app/src/main/kotlin/com/chmouel/liseur/tts/GradiumTts.kt)
- [OpenAiSpeechService.kt](file://app/src/main/kotlin/com/chmouel/liseur/tts/OpenAiSpeechService.kt)
- [PublicationUtteranceCursor.kt](file://app/src/main/kotlin/com/chmouel/liseur/tts/PublicationUtteranceCursor.kt)
- [BoundedSentenceTokenizer.kt](file://app/src/main/kotlin/com/chmouel/liseur/tts/BoundedSentenceTokenizer.kt)
- [SpokenText.kt](file://app/src/main/kotlin/com/chmouel/liseur/tts/SpokenText.kt)
- [ReadAloudSettingsScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudSettingsScreen.kt)
- [SpeechReadAloud.kt](file://app/src/main/kotlin/com/chmouel/liseur/tts/SpeechReadAloud.kt)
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
This document describes the API-level contract of the Read Aloud engine: how audio is started, paused, resumed, seeked, and stopped; how a voice is selected per book language; how utterances are scheduled from the current chapter; and what happens on coroutine cancellation, chapter boundaries, and when the application is backgrounded. It focuses on `ReadAloudPlayer`, `ReadAloudSession`, `AudiobookSession`, and the supporting services that resolve voices for device TTS, Gradium server-based TTS, and OpenAI-compatible servers.

## Project Structure
The Read Aloud feature is implemented under the `tts` package with clear separation between orchestration (`SpeechReadAloud`), runtime sessions (`ReadAloudSession`, `AudiobookSession`), service selection (`SpeechService`, `DeviceSpeechService`, `OpenAiSpeechService`, `GradiumTts`), text cutting and prefetching (`PublicationUtteranceCursor`, `BoundedSentenceTokenizer`, `SpokenText`), and UI entry points (`ReadAloudPlayer`, `ReadAloudSettingsScreen`).

```mermaid
graph TB
  subgraph "UI"
    Player["ReadAloudPlayer"]
    Settings["ReadAloudSettingsScreen"]
  end
  subgraph "Orchestration"
    Feature["SpeechReadAloud"]
    Control["SessionControl"]
  end
  subgraph "Sessions"
    Sess["ReadAloudSession"]
    Audiobook["AudiobookSession"]
  end
  subgraph "Services"
    DevSvc["DeviceSpeechService"]
    OaiSvc["OpenAiSpeechService"]
    Grad["GradiumTts"]
    Resolver["VoiceResolver"]
  end
  subgraph "Text Pipeline"
    Cursor["PublicationUtteranceCursor"]
    Tokenizer["BoundedSentenceTokenizer"]
    Spoken["SpokenText"]
  end
  Player --> Feature
  Settings --> Feature
  Feature --> Control
  Feature -->|start / pause / resume| Sess
  Feature -->|start recording| Audiobook
  Feature --> Resolver
  Sess --> Cursor
  Sess --> Tokenizer
  Sess --> Spoken
  OaiSvc --> Grad
  DevSvc --> Resolver
  OaiSvc --> Resolver
```

**Diagram sources**
- [ReadAloudPlayer.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudPlayer.kt#L1-L200)
- [SpeechReadAloud.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/tts/SpeechReadAloud.kt#L1-L200)
- [ReadAloudSession.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudSession.kt#L1-L200)
- [AudiobookSession.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/tts/AudiobookSession.kt#L1-L200)
- [VoiceResolver.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/tts/VoiceResolver.kt#L1-L120)
- [DeviceSpeechService.kt:1-100](file://app/src/main/kotlin/com/chmouel/liseur/tts/DeviceSpeechService.kt#L1-L100)
- [OpenAiSpeechService.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/tts/OpenAiSpeechService.kt#L1-L200)
- [GradiumTts.kt:1-42](file://app/src/main/kotlin/com/chmouel/liseur/tts/GradiumTts.kt#L1-L42)
- [PublicationUtteranceCursor.kt:1-52](file://app/src/main/kotlin/com/chmouel/liseur/tts/PublicationUtteranceCursor.kt#L1-L52)
- [BoundedSentenceTokenizer.kt:1-107](file://app/src/main/kotlin/com/chmouel/liseur/tts/BoundedSentenceTokenizer.kt#L1-L107)
- [SpokenText.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/tts/SpokenText.kt#L1-L200)

**Section sources**
- [ReadAloudPlayer.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudPlayer.kt#L1-L200)
- [SpeechReadAloud.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/tts/SpeechReadAloud.kt#L1-L200)

## Core Components
- `SpeechReadAloud`: single-entry orchestrator holding the active session, resolving service per settings, managing pending voice choice, and bridging `start`, `resume`, `pause`, `stop`, and audiobook recording start to the correct session.
- `NarrationSession`: shared interface behind all spoken sessions (text-to-speech and audiobook).
- `ReadAloudSession`: main TTS-backed session that fetches, synthesizes, prefetches, schedules, and plays sentences, tracking checkpoints and chapter boundaries.
- `AudiobookSession`: media3-backed playback of pre-recorded audio chapters, with similar lifecycle semantics.
- `SpeechService`, `DeviceSpeechService`, `OpenAiSpeechService`, `GradiumTts`: service contracts and concrete providers for choosing voices and synthesizing speech.
- `VoiceResolver`: selects a remembered or default voice per language within a scope.
- `PublicationUtteranceCursor`, `BoundedSentenceTokenizer`, `SpokenText`: pipeline that cuts book content into speakable utterances consistent with the navigator and filters silent markup.

Key public surface exposed to callers through `SpeechReadAloud` and `NarrationSession`:

- Start read aloud from a location
- Pause
- Resume
- Skip forward/backward
- Skip next or previous chapter
- Stop
- Put away (background-safe pause)
- Switch voice at runtime
- Query active chapter/utterance via the session’s `ui` state
- Start audiobook playback

**Section sources**
- [SpeechReadAloud.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/tts/SpeechReadAloud.kt#L1-L200)
- [AudiobookSession.kt:1-140](file://app/src/main/kotlin/com/chmouel/liseur/tts/AudiobookSession.kt#L1-L140)
- [ReadAloudSession.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudSession.kt#L1-L200)
- [SpeechService.kt:1-96](file://app/src/main/kotlin/com/chmouel/liseur/tts/SpeechService.kt#L1-L96)

## Architecture Overview
The following diagram maps orchestration, services, sessions, and text-pipeline dependencies as they exist in code.

```mermaid
classDiagram
  class SpeechReadAloud {
    +session : StateFlow~ReadAloudUi?~
    +problem : StateFlow~ReadAloudProblem?~
    +notices : SharedFlow~ReadAloudBookNotice~
    +pause()
    +resumeIfPaused(bookId) boolean
    +start(handle, selection, reader, translation)
    +startRecording(handle, reader, start)
    +putAway()
  }
  class NarrationSession {
    <<interface>>
    +handle
    +reader
    +ui : StateFlow~ReadAloudUi~
    +players : Flow~Player?~
    +pause()
    +resume()
    +stop()
    +putAway()
    +skipForward()
    +skipBackward()
    +skipChapter(forward)
    +stopAtChapterEnd(enabled)
  }
  class ReadAloudSession {
    +choice : StateFlow~VoicePick~
    +played : SharedFlow~Int~
    +failureCount : int
    +starting : StateFlow~bool~
    +start(selection, play, restoring, resumeAfterRestore)
    +pause()
    +resume()
    +switchVoice(voice, language)
    +skipForward()
    +skipBackward()
    +skipChapter(forward)
    +stop()
    +putAway()
  }
  class AudiobookSession {
    +ui : StateFlow~ReadAloudUi~
    +start()
    +onEvents(player, events)
    +onPlayerError(error)
    +onPositionDiscontinuity(...)
  }
  class SpeechService {
    <<interface>>
    +id : string
    +label : int
    +summary : int
    +icon : ImageVector
    +configured : Flow~bool~
    +voiceName() string
    +owner(settings) string?
    +noticeName(settings) string?
    +voice(settings, voice) SessionVoice?
    +catalogue(settings) VoiceCatalogue?
    +remember(scope, language, voice) bool
    +voiceLabel(voice) string
    +sourceLabel() string
    +AccessPrompt(theme)
    +SettingsRows(feature, onManageServices)
  }
  class DeviceSpeechService {
    +id = DEVICE_SPEECH_PROVIDER_ID
    +voices() Result~List~
    +voice(s, voice) SessionVoice?
    +catalogue(s) VoiceCatalogue?
  }
  class OpenAiSpeechService {
    +id = "openai"
    +voice(s, voice) SessionVoice?
    +catalogue(s) VoiceCatalogue?
    +supportsContext(s) bool
  }
  class GradiumTts {
    +MODEL = "default"
    +HOSTS
    +isGradium(base)
    +refusedKey(text) bool
    +voicesUrl(base, skip, limit)
  }
  class VoiceResolver {
    +resolve(book, catalogue, preferences) VoiceResolution
    +voiceFor(language, catalogue, preferences) String?
    +reminded(...)
    +languages(...)
    +sessionTag(language, book, voice) String
  }
  class PublicationUtteranceCursor {
    +next() UtteranceText?
    +nextLocated() Pair~Utt, Locator~?
  }
  class BoundedSentenceTokenizer {
    +tokenize(data) List~IntRange~
    +factory(sentencesPerRequest)
  }
  class SpokenText {
    +resolve(text, locator) String
  }
  SpeechReadAloud --> NarrationSession : "holds one"
  NarrationSession <|.. ReadAloudSession
  NarrationSession <|.. AudiobookSession
  SpeechReadAloud --> SpeechService : "resolves"
  SpeechService <|.. DeviceSpeechService
  SpeechService <|.. OpenAiSpeechService
  OpenAiSpeechService --> GradiumTts : "uses API helpers"
  ReadAloudSession --> PublicationUtteranceCursor : "prefetch"
  ReadAloudSession --> BoundedSentenceTokenizer : "cuts utterances"
  ReadAloudSession --> SpokenText : "filters silent text"
  SpeechReadAloud --> VoiceResolver : "per-language pick"
```

**Diagram sources**
- [SpeechReadAloud.kt:1-543](file://app/src/main/kotlin/com/chmouel/liseur/tts/SpeechReadAloud.kt#L1-L543)
- [ReadAloudSession.kt:1-619](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudSession.kt#L1-L619)
- [AudiobookSession.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/tts/AudiobookSession.kt#L1-L200)
- [SpeechService.kt:1-96](file://app/src/main/kotlin/com/chmouel/liseur/tts/SpeechService.kt#L1-L96)
- [DeviceSpeechService.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/tts/DeviceSpeechService.kt#L1-L200)
- [OpenAiSpeechService.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/tts/OpenAiSpeechService.kt#L1-L200)
- [GradiumTts.kt:1-42](file://app/src/main/kotlin/com/chmouel/liseur/tts/GradiumTts.kt#L1-L42)
- [VoiceResolver.kt:1-180](file://app/src/main/kotlin/com/chmouel/liseur/tts/VoiceResolver.kt#L1-L180)
- [PublicationUtteranceCursor.kt:1-52](file://app/src/main/kotlin/com/chmouel/liseur/tts/PublicationUtteranceCursor.kt#L1-L52)
- [BoundedSentenceTokenizer.kt:1-107](file://app/src/main/kotlin/com/chmouel/liseur/tts/BoundedSentenceTokenizer.kt#L1-L107)
- [SpokenText.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/tts/SpokenText.kt#L1-L200)

## Detailed Component Analysis

### Runtime control surface
`SpeechReadAloud` exposes a stable surface that caller code uses to control narration:

- `start(handle, selection, reader, translation?)` — begin reading at `selection`; may ask for a voice if unresolved.
- `restorePaused(handle, record, selection, reader, resumeAfterRestore)` — resume a previously paused session.
- `resumeIfPaused(bookId)` — convenience to resume only when a pause belongs to the given book.
- `pause()` — pause the active session immediately.
- `putAway()` — put the app away; leaves a recoverable pause rather than fully stopping.
- `startRecording(handle, reader, start)` — switch from TTS to recorded audiobook playback.
- State flows: `session`, `problem`, `notices`, `current`, `service`, `servers`.

Internally it:
- resolves the `SpeechService` from saved settings,
- resolves the voice via `VoiceResolver`,
- constructs `ReadAloudSession` (or `AudiobookSession`),
- starts the foreground service so playback survives the reader closing,
- reports notices and problems.

**Section sources**
- [SpeechReadAloud.kt:200-543](file://app/src/main/kotlin/com/chmouel/liseur/tts/SpeechReadAloud.kt#L200-L543)

### ReadAloudSession: TTS-backed session lifecycle
`ReadAloudSession` represents one book being read aloud. Key lifecycle methods and semantics:

- `start(selection, play=true, restoring=false, resumeAfterRestore=false)` — plan where to start; once it lands, either begin playing or report a notice. A restored pause only resumes automatically if it lands exactly on the expected sentence.
- `pause()` — pause; the place heard is queued and handed back before this returns.
- `resume()` — resume from the same sentence; a failure emits `Unavailable` and settles.
- `switchVoice(voice, language)` — swap synthesizer and replay the current sentence in the new voice/language without changing speed or sleep timer.
- `skipForward()` / `skipBackward()` — jump to previous/next utterance.
- `skipChapter(forward)` — suspend while finding the target chapter; only the latest move stands and subsequent taps drop the earlier one.
- `stop()` — ends session, saves place, closes playback, cancels scope.
- `putAway()` — background-save mode: keeps the pause recoverable instead of full stop semantics.

State and observability:
- `ui: StateFlow<ReadAloudUi>` — playing, current utterance and its text, preparing/waiting, translated flag.
- `played: SharedFlow<Int>` — failure count accumulated since each request began playing.
- `failureCount: Int`, `playRequested`, `starting`, `endedAt`.
- Translated mode tracks `mutableTranslatedText` mapping sentence locators to displayed text.

Chapter handling:
- Chapter-end listener calls `settle()` then `onChapterEnded`.
- `endsAt` captures the last heard place or where it started from.
- Checkpoint job writes a local checkpoint every `CHECKPOINT_MILLIS` (30 seconds) while owning the handle.

Thread safety:
- Session state, prefetched utterances, and navigator access run under a single `CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)`. All mutation of session state occurs on this main-thread scope, which serializes concurrent operations such as voice switches, skips, and pauses. Coroutine cancellation is observed by checking `moved != moves` before applying chapter jumps and by cancelling the checkpoint job inside `end()`.

**Section sources**
- [ReadAloudSession.kt:1-619](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudSession.kt#L1-L619)

### AudiobookSession: recorded audio chapter player
`AudiobookSession` wraps an ExoPlayer `Player` and publishes the same `NarrationSession` surface for consistency:

- `start()` sets audio attributes, media sources, optional playback-speed collection, and prepares; resumes if requested, otherwise updates UI.
- `onEvents` — handles ready/end transitions; claims listening when playing, settles when paused; restarts the update clock.
- `onPlayerError` — marks failure, decides whether to `putAway` or `stop` based on error classification and HTTP status codes.
- `onPositionDiscontinuity` — clears capture, updates position, notifies chapter-end tracker, increments seeks counter, and saves.

It also maps current player position into a `Locator` against reading order resources so UI can highlight the corresponding chapter passage.

**Section sources**
- [AudiobookSession.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/tts/AudiobookSession.kt#L1-L200)

### Voice resolution and service selection
`VoiceResolver.resolve(book, catalogue, preferences)` returns either a resolved `VoicePick` or a `NeedsChoice` reason:
- `Missing` — no language declared.
- `Ambiguous` — multiple languages declared.
- `NoVoice` — none of the voices speaks the chosen language.
- `CatalogueFailed` — listing failed and no remembered voice applies.

Selection order: remembered voice for primary language, global preference within scope, exact regional match, fallback to primary language, then service default. `settingsLanguage` picks a meaningful display language for a voice when several primaries are available. `sessionTag` decides the tag used for the session after choice.

Services:
- `SpeechService` is the provider interface: identity, human-readable labels, configuration readiness, catalogue retrieval, remembering choices, and UI rows.
- `DeviceSpeechService` offers offline device voices discovered through Android’s TTS engine. Configuration is derived from whether offline voices exist. Its voice label shows the device-internal number.
- `OpenAiSpeechService` represents a user-chosen OpenAI-compatible server plus model and voice. It derives a `SessionVoice` whose synthesizer delegates to `OpenAiTtsClient.synthesize`. It supports context when the server/model reports so, and it guards concurrent setting changes using a mutex and a per-server generation counter.
- `GradiumTts` provides protocol-specific constants and helpers for Gradium-compatible servers (model name, hosts, key refusal detection, and paged voice listing URL).

**Section sources**
- [VoiceResolver.kt:1-180](file://app/src/main/kotlin/com/chmouel/liseur/tts/VoiceResolver.kt#L1-L180)
- [SpeechService.kt:1-96](file://app/src/main/kotlin/com/chmouel/liseur/tts/SpeechService.kt#L1-L96)
- [DeviceSpeechService.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/tts/DeviceSpeechService.kt#L1-L200)
- [OpenAiSpeechService.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/tts/OpenAiSpeechService.kt#L1-L200)
- [GradiumTts.kt:1-42](file://app/src/main/kotlin/com/chmouel/liseur/tts/GradiumTts.kt#L1-L42)

### Utterance scheduling pipeline
Text from the publication is turned into ordered, locate-bound sentences:

- `PublicationUtteranceCursor` iterates over content elements starting at a `Locator` and yields pairs of utterance text and locator, filtered to non-empty alpha-numeric segments. It uses Readium’s tokenizer factory and language settings so output matches the navigator exactly.
- `BoundedSentenceTokenizer` composes a base sentence tokenizer, merges short fragments, splits long ones at clause or space breaks, and groups them according to `sentencesPerRequest` and `maxLength`. It guarantees ranges stay within a segment so locator coordinates remain valid.
- `SpokenText` parses the resource HTML, indexes blocks, and resolves a speech token back to clean source text by excluding silent markup such as ruby, hidden nodes, notes, and aria-hidden segments.

`ReadAloudSession` wires these together: it builds a `PublicationUtteranceCursor` inside the prefetcher, feeds the same `BoundedSentenceTokenizer.factory(...)` used by the navigator, and computes `SpeechKey`s with optional translation and speech-context identities. The cache deduplicates synthesis by key, runs synthesis concurrently up to `maxConcurrent` per voice, and feeds the TTS navigator.

**Section sources**
- [PublicationUtteranceCursor.kt:1-52](file://app/src/main/kotlin/com/chmouel/liseur/tts/PublicationUtteranceCursor.kt#L1-L52)
- [BoundedSentenceTokenizer.kt:1-107](file://app/src/main/kotlin/com/chmouel/liseur/tts/BoundedSentenceTokenizer.kt#L1-L107)
- [SpokenText.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/tts/SpokenText.kt#L1-L200)
- [ReadAloudSession.kt:200-340](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudSession.kt#L200-L340)

### UI integration
- `ReadAloudPlayer` collects `feature.session`, `feature.problem`, `feature.notices`, `feature.pendingChoice`, and displays controls, problems, and the voice-selection sheet when needed. It exposes a `start(Locator, SpeechTranslation?)` callback used by reader chrome.
- `ReadAloudSettingsScreen` renders the read-aloud entry, service picker, server and voice management, and opens the Services page when required.

**Section sources**
- [ReadAloudPlayer.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudPlayer.kt#L1-L200)
- [ReadAloudSettingsScreen.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudSettingsScreen.kt#L1-L200)

## Dependency Analysis
The central dependency graph connects orchestration to sessions, services, and the text pipeline:

```mermaid
graph LR
  Feature["SpeechReadAloud"] --> Service["SpeechService"]
  Service --> Dev["DeviceSpeechService"]
  Service --> OAI["OpenAiSpeechService"]
  OAI --> Grad["GradiumTts"]
  Feature --> Resolver["VoiceResolver"]
  Feature --> Sess["ReadAloudSession"]
  Feature --> Audio["AudiobookSession"]
  Sess --> Curs["PublicationUtteranceCursor"]
  Sess --> Tok["BoundedSentenceTokenizer"]
  Sess --> Spk["SpokenText"]
```

**Diagram sources**
- [SpeechReadAloud.kt:1-543](file://app/src/main/kotlin/com/chmouel/liseur/tts/SpeechReadAloud.kt#L1-L543)
- [SpeechService.kt:1-96](file://app/src/main/kotlin/com/chmouel/liseur/tts/SpeechService.kt#L1-L96)
- [DeviceSpeechService.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/tts/DeviceSpeechService.kt#L1-L200)
- [OpenAiSpeechService.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/tts/OpenAiSpeechService.kt#L1-L200)
- [GradiumTts.kt:1-42](file://app/src/main/kotlin/com/chmouel/liseur/tts/GradiumTts.kt#L1-L42)
- [ReadAloudSession.kt:1-340](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudSession.kt#L1-L340)
- [PublicationUtteranceCursor.kt:1-52](file://app/src/main/kotlin/com/chmouel/liseur/tts/PublicationUtteranceCursor.kt#L1-L52)
- [BoundedSentenceTokenizer.kt:1-107](file://app/src/main/kotlin/com/chmouel/liseur/tts/BoundedSentenceTokenizer.kt#L1-L107)
- [SpokenText.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/tts/SpokenText.kt#L1-L200)

**Section sources**
- [SpeechReadAloud.kt:1-543](file://app/src/main/kotlin/com/chmouel/liseur/tts/SpeechReadAloud.kt#L1-L543)
- [SpeechService.kt:1-96](file://app/src/main/kotlin/com/chmouel/liseur/tts/SpeechService.kt#L1-L96)

## Performance Considerations
- Sentences per request: `BoundedSentenceTokenizer.grouped` batches small fragments and splits large ones to balance network round trips and latency. Tune `sentencesPerRequest` via settings to trade off latency versus bandwidth.
- Max utterance length is bounded to prevent blocking the renderer; the tokenizer splits at clauses, spaces, or surrogate-aware boundaries.
- Prefetch concurrency: each voice’s cache limits concurrent syntheses by `maxConcurrent` (device TTS uses 1; remote services can be tuned).
- Checkpointing: intervals are set to `CHECKPOINT_MILLIS` (30 seconds) while holding the open book; during pauses the job is cancelled and restarted on resumption.
- Network vs local wake modes: `AudiobookSession` configures `ExoPlayer` with appropriate wake mode and load-control buffer durations for streaming versus local files.

## Troubleshooting Guide

### Starting read aloud from a chapter target
- Call `SpeechReadAloud.start(handle, selection, reader, translation?)`. The orchestrator:
  - acquires the book handle,
  - reads settings, resolves `SpeechService` and catalogue,
  - resolves a voice through `VoiceResolver`,
  - obtains the concrete `SessionVoice`,
  - creates `ReadAloudSession`,
  - starts the foreground service, and
  - calls `session.start(selection, ...)` where the landing determines immediate play, pausing while waiting, or showing a problem.

Reference the orchestration path in [SpeechReadAloud.kt:200-543](file://app/src/main/kotlin/com/chmouel/liseur/tts/SpeechReadAloud.kt#L200-L543) and session start in [ReadAloudSession.kt:340-420](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudSession.kt#L340-L420).

### Stopping and resuming across chapters
- `skipChapter(forward)` on `ReadAloudSession` lazily finds the target chapter and retries `playback.start` with a still-wanted predicate; concurrent taps cancel earlier work. On completion, the speaker emits `onChapterEnded`, allowing the caller to reset timers or advance state.
- `pause()` followed by `resume()` returns to the same sentence; failures report `Unavailable` and settle.
- When the underlying navigator reaches `Ended`, `ReadAloudSession.onCompleted` is invoked and the session stops.

References: [ReadAloudSession.kt:420-619](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudSession.kt#L420-L619).

### Switching voices at runtime
- Call `ReadAloudSession.switchVoice(voice, language)`. It swaps the cache’s synthesizer, resets the voice pick, and replays the current sentence. Speed and sleep-timer state are preserved.
- Changing settings while reading triggers `SessionControl.stop()` or `switchVoice()` through `SpeechReadAloud`, which calls the same transition paths.

Reference: [ReadAloudSession.kt:470-520](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudSession.kt#L470-L520) and [SpeechReadAloud.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/tts/SpeechReadAloud.kt#L1-L200).

### Querying the active chapter
- Subscribe to `SpeechReadAloud.session` (`StateFlow<ReadAloudUi?>`). `ui.utteranceLocator` names the current chapter/element, while `utteranceText` contains the displayed sentence (translated text when enabled).
- For audiobooks, `AudiobookSession.ui` includes a live `audiobook` helper backed by `AudioPlayback`.

References: [ReadAloudSession.kt:300-340](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudSession.kt#L300-L340) and [AudiobookSession.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/tts/AudiobookSession.kt#L1-L200).

### Thread-safety and coroutine cancellation
- `ReadAloudSession` owns a single `SupervisorJob` on the main dispatcher. Mutations to navigator, prefetcher, cached keys, and UI state are serialized by this scope.
- `beginMove()` generates monotonically increasing tokens used to discard stale chapter-skips and preserve the most recent user intent.
- Cancellation propagates cleanly: the `finally` block releases handles, clears startup transient fields, drops translation holds, and closes the playback scope.

References: [ReadAloudSession.kt:200-260](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudSession.kt#L200-L260) and [ReadAloudSession.kt:520-619](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudSession.kt#L520-L619).

### What happens when the application is backgrounded
- Call `SpeechReadAloud.putAway()`, which forwards to `NarrationSession.putAway()`. In `ReadAloudSession`, `putAway()` records `endedAt` but does not mark the session ended; it releases the hold, cancels the checkpoint job, and keeps a resumable pause so the session can rejoin on return.
- `AudiobookSession.onEvents` releases the listen claim when playback is no longer ready and restarts its update loop accordingly.

References: [ReadAloudSession.kt:520-619](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudSession.kt#L520-L619) and [AudiobookSession.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/tts/AudiobookSession.kt#L1-L200).

### Configuration defaults and pitfalls
- Speech language and default speed are read through settings at session creation and passed into `SpeechContext`, `BoundedSentenceTokenizer.factory(...)`, and `AudioTrackPcmOutput(speed)`. The session observes `speed` at runtime so changing playback speed takes effect immediately without restarting the navigator.
- Missing device TTS engines: `DeviceSpeechService.voices()` catches `SpeechError` and sets `configurable` to false until offline voices become available.
- Rejected network requests: `OpenAiSpeechService.synthesize` enforces network access and `GradiumTts.refusedKey` treats specific upstream errors as key-invalidated. These map to `ReadAloudNotice` values reported through `SpeechReadAloud.problems` and `notices`.
- Startup failures: a `RuntimeException` when starting the service results in `readaloud.ReadAloudNotice.Output`; for persisted restores the session is put away instead of stopping, preserving the chance to retry.

References: [ReadAloudSession.kt:200-260](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudSession.kt#L200-L260), [OpenAiSpeechService.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/tts/OpenAiSpeechService.kt#L1-L200), [GradiumTts.kt:1-42](file://app/src/main/kotlin/com/chmouel/liseur/tts/GradiumTts.kt#L1-L42), [SpeechReadAloud.kt:500-543](file://app/src/main/kotlin/com/chmouel/liseur/tts/SpeechReadAloud.kt#L500-L543).

## Conclusion
The Read Aloud engine layers a resilient session model over three concerns: service-driven voice selection, consistent text segmentation and prefetching, and robust lifecycle semantics across chapters, cancellations, and backgrounding. Callers should treat `SpeechReadAloud` as the entry point, observe `session`, `problem`, and `notices` for UI updates, rely on `pause`/`resume`/`stop`/`putAway` for lifecycle control, and use `switchVoice` for hot swapping. Prefer `publication.locatorFromLink` or `ChapterTarget` targets for chapter navigation and always handle `Unavailable`/`InvalidKey`/`Network` notices gracefully to keep the user experience coherent.