# Read Aloud & Audiobook

<cite>
**Referenced Files in This Document**
- [ReadAloudSession.kt](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudSession.kt)
- [ReadAloudPlayer.kt](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudPlayer.kt)
- [AudiobookSession.kt](file://app/src/main/kotlin/com/chmouel/liseur/tts/AudiobookSession.kt)
- [ReaderNarrateEntry.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderNarrateEntry.kt)
- [ReaderReadAloud.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderReadAloud.kt)
- [AudiobookReader.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/AudiobookReader.kt)
- [SpokenPassage.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/SpokenPassage.kt)
- [ReadAloudAway.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReadAloudAway.kt)
- [0003-read-aloud-tts.md](file://docs/adr/0003-read-aloud-tts.md)
- [0042-gemini-read-aloud.md](file://docs/adr/0042-gemini-read-aloud.md)
- [0043-openai-compatible-read-aloud.md](file://docs/adr/0043-openai-compatible-read-aloud.md)
- [0044-read-aloud-in-the-f-droid-build.md](file://docs/adr/0044-read-aloud-in-the-f-droid-build.md)
- [0053-read-aloud-skips-notes-ruby-readings-and-hidden-text.md](file://docs/adr/0053-read-aloud-skips-notes-ruby-readings-and-hidden-text.md)
- [0054-read-aloud-retries-a-failed-request-before-it-stops.md](file://docs/adr/0054-read-aloud-retries-a-failed-request-before-it-stops.md)
- [0055-speech-audio-is-kept-and-chapters-can-be-downloaded.md](file://docs/adr/0055-speech-audio-is-kept-and-chapters-can-be-downloaded.md)
- [0056-read-aloud-can-repeat-a-sentence-and-skip-a-paragraph.md](file://docs/adr/0056-read-aloud-can-repeat-a-sentence-and-skip-a-paragraph.md)
- [0074-read-aloud-player-controls.md](file://docs/adr/0074-read-aloud-player-controls.md)
- [0062-gradium-through-the-speech-server.md](file://docs/adr/0062-gradium-through-the-speech-server.md)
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
This page is the parent for Liseur’s two listening modes:

- **Read aloud**: spoken audio built from the publication’s text by a speech service and played through Media3 plus ExoPlayer, with transcript alignment.
- **Audiobook**: streamed media from `liseur-sync` or an Audiobookshelf server, with the reader drawing transcript highlights under its own timeline.

The same TTS stack handles device voices, Gemini (Play build), OpenAI-compatible servers, Gradium presets, downloads, retries, repeat, paragraph skip, voice selection, and playback problems. The audiobook path shares presentation and alignment helpers but drives media differently.

[No sources needed since this section summarizes without analyzing specific files]

## Project Structure
Read aloud and audiobook code spans two areas:

| Area | Responsibility | Representative files |
|---|---|---|
| `reader/` | Reader chrome entry points, session wiring, landing, visibility checks, away detection | `ReaderNarrateEntry.kt`, `ReaderReadAloud.kt`, `AudiobookReader.kt`, `SpokenPassage.kt`, `ReadAloudAway.kt` |
| `tts/` | TTS sessions, ExoPlayer-backed playback, audio storage, retry and caching, read-aloud UI controls | `ReadAloudSession.kt`, `AudiobookSession.kt`, `ReadAloudPlayer.kt` |
| `docs/adr/` | Design decisions controlling retry, storage, F-Droid behavior, control UX, voice routing and content filtering | ADR-0042, 0043, 0044, 0053–0056, 0062, 0074 |

```mermaid
graph TB
    Reader["Reader chrome<br/>more menu and overlays"] --> Narrate["ReaderNarrateEntry<br/>Show Start or Setup"]
    Narrate --> Wiring["ReaderReadAloud<br/>Locator handed to feature"]
    Wiring --> TTSSession["ReadAloudSession<br/>TTS navigator + prefetching"]
    TTSSession --> Cache["Speech cache,<br/>retry, stored PCM or AAC"]
    TTSSession --> Player["ReadAloudPlayer / Media3<br/>speed, pause, retry"]

    ReadingOrder["AudioDocument / Timeline"] -.-> AudioSession["AudiobookSession<br/>ExoPlayer stream"]
    ReadingOrder --> Stream["liseur-sync or<br/>Audiobookshelf recording"]
    AudioSession --> Transcript["AudiobookHighlights<br/>transcript painting"]
    Transcript --> ReaderUI["Reader chrome<br/>timeline controls"]
```

**Diagram sources**
- [ReaderNarrateEntry.kt:1-22](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderNarrateEntry.kt#L1-L22)
- [ReaderReadAloud.kt:1-92](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderReadAloud.kt#L1-L92)
- [ReadAloudSession.kt:1-260](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudSession.kt#L1-L260)
- [AudiobookReader.kt:1-280](file://app/src/main/kotlin/com/chmouel/liseur/reader/AudiobookReader.kt#L1-L280)
- [AudiobookSession.kt:1-240](file://app/src/main/kotlin/com/chmouel/liseur/tts/AudiobookSession.kt#L1-L240)

**Section sources**
- [ReaderNarrateEntry.kt:1-22](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderNarrateEntry.kt#L1-L22)
- [ReaderReadAloud.kt:1-92](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderReadAloud.kt#L1-L92)
- [AudiobookReader.kt:1-280](file://app/src/main/kotlin/com/chmouel/liseur/reader/AudiobookReader.kt#L1-L280)
- [AudiobookSession.kt:1-240](file://app/src/main/kotlin/com/chmouel/liseur/tts/AudiobookSession.kt#L1-L240)

## Core Components
- **`ReaderNarrateEntry`** decides whether the reader’s ⋮ menu shows nothing, `Start`, or `SetUp`. It hides read aloud when it is unavailable or the book is not reflowable text, otherwise it offers direct reading when configured and setup first when not.
- **`ReaderReadAloud`** is the bridge between the reader screen and the shared `ReadAloudFeature`. Its `start` carries a locator, optional page-translation hold, recorded session discovery, restore/resume time helpers, and the `startRecording` callback used by audiobooks.
- **`ReadAloudSession`** is one book’s TTS session. It owns the voice, language, prefetcher, translated speech preparation, metadata cover, and the underlying `TtsNavigator`. Playback exposes Media3 players, chapter-end handling, checkpoints, translation output, and voice change.
- **`AudiobookSession`** is an ExoPlayer-based narrative for recordings that already have audio tracks. It maps track positions to utterance timeline cues and keeps passage, word, chapter, and seek state in sync while driving `AudioPlayback`.
- **`ReadAloudPlayer`** draws the over-page chrome: problem card, preparing indicator, voice selector, pause/play, previous/next, chapter jump, repeat, speed, sleep timer, and return-to-voice or start-from-here actions.
- **`AudiobookReader`** provides the document/script layer (`AudioDocument`) that marks, anchors, paints, and hits transcript segments, plus the `AudioHighlights` composable that follows the current passage.

**Section sources**
- [ReaderNarrateEntry.kt:1-22](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderNarrateEntry.kt#L1-L22)
- [ReaderReadAloud.kt:1-92](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderReadAloud.kt#L1-L92)
- [ReadAloudSession.kt:1-260](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudSession.kt#L1-L260)
- [AudiobookSession.kt:1-240](file://app/src/main/kotlin/com/chmouel/liseur/tts/AudiobookSession.kt#L1-L240)
- [ReadAloudPlayer.kt:1-260](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudPlayer.kt#L1-L260)
- [AudiobookReader.kt:1-280](file://app/src/main/kotlin/com/chmouel/liseur/reader/AudiobookReader.kt#L1-L280)

## Architecture Overview
Two paths share listener expectations but differ at the audio source:

```mermaid
sequenceDiagram
    participant User as "User"
    participant Reader as "Reader chrome"
    participant Feature as "ReadAloudFeature / ReaderReadAloud"
    participant Session as "ReadAloudSession"
    participant Cache as "SpeechCache<br/>retry + stored clips"
    participant Service as "Gemini / OpenAI-compatible / Device voice"
    participant Navigator as "Media3 TTS navigator"
    participant Exo as "ExoPlayer"
    participant Server as "liseur-sync / Audiobookshelf"

    User->>Reader: Tap ⋮ → Start or Choose voice
    Reader->>Feature: start(locator, optional translation)
    Feature->>Session: Create session with voice/language/cache
    Session->>Navigator: Create navigator and begin utterance walk
    Session->>Service: Synthesize request (one sentence or pieces)
    Service-->>Cache: Return PCM; cache or store clip
    Cache-->>Navigator: Decoded audio segment
    Navigator-->>User: Play through speakers or media session

    alt Audiobook mode
        Reader->>Feature: start(Audiobook audioStart)
        Feature->>Exo: Set media sources from recording
        Exo->>Server: Stream media items
        Exo-->>Reader: Update position, passage, word
        Reader-->>User: Paint transcript passages
    end
```

**Diagram sources**
- [ReaderReadAloud.kt:1-92](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderReadAloud.kt#L1-L92)
- [ReadAloudSession.kt:1-260](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudSession.kt#L1-L260)
- [AudiobookSession.kt:1-240](file://app/src/main/kotlin/com/chmouel/liseur/tts/AudiobookSession.kt#L1-L240)
- [AudiobookReader.kt:1-280](file://app/src/main/kotlin/com/chmouel/liseur/reader/AudiobookReader.kt#L1-L280)

## Detailed Component Analysis

### TTS playback stack and transcript alignment
`ReadAloudSession` builds a `TtsNavigator` through `TtsNavigatorFactory`, supplies its tokenizer, `ReadAloudMetadata`, and a provider backed by `SpeechTtsEngine`. Each utterance becomes a key using the speaker-filtered text or, for translations, the translation identity and context; silent utterances are marked before synthesis. The prefetcher walks forward sentences from the current location, and the navigator advances through them. `ReadAloudPlayer` displays the currently selected session’s UI and feeds user commands back into the session and media player.

Alignment uses the navigator’s utterance locators. The saved position comes from the spoken locator rather than an unrelated highlight, so reading progress and transcription remain on the same sentence boundary. For translated reads, the page translation is prepared once per place and the cached translation stays bound to the spoken request.

```mermaid
classDiagram
    class ReadAloudSession {
        +Choice StateFlow
        +Translation SpeechTranslation?
        +Playback ReadAloudPlayback
        +Speak key()
        +Voice change()
        +ChapterEnd(bool)
    }

    class UtterancePrefetcher {
        +Walk publisher from locator
        +Key(text, locator, tId, cId)
        +Silent filter()
    }

    class SpeechCache {
        +request(key)
        +Retry rules()
        +Store AAC clips()
        +Memory limit()
    }

    class SpeechTtsEngineProvider {
        +Assemble AudioTrackPcmOutput
        +Offer voices()
        +Handle silence()
    }

    class TtsNavigatorFactory {
        +CreateNavigator()
        +Set preferences()
    }

    ReadAloudSession --> UtterancePrefetcher : "walks forward"
    ReadAloudSession --> SpeechCache : "claims synthesized clips"
    ReadAloudSession --> SpeechTtsEngineProvider : "creates engines"
    ReadAloudSession --> TtsNavigatorFactory : "owns navigator"
```

**Diagram sources**
- [ReadAloudSession.kt:1-260](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudSession.kt#L1-L260)
- [ReadAloudPlayer.kt:1-260](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudPlayer.kt#L1-L260)

**Section sources**
- [ReadAloudSession.kt:1-260](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudSession.kt#L1-L260)
- [ReadAloudPlayer.kt:1-260](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudPlayer.kt#L1-L260)

### Audiobook streaming and transcript painting
`AudiobookSession` owns an `ExoPlayer` constructed from the `Application`, applies speech usage attributes, listens to readiness and error events, and sets play speed from the session flow. Track indices and local offsets map to absolute recording positions. The internal clock calls `update()` while playing, computing the position, matching it against the record’s timeline, publishing `passage`, `word`, and visible-region information, and saving checkpoints. Chapter boundaries pause at the target unless stopped explicitly. Errors either finish the session or stop it depending on recoverability.

`AudiobookReader.AudioDocument` talks to the WebView to paint the current passage, find an anchor, check hit coordinates, and report viewport bounds. `AudioHighlights` subscribes to the passage and word, clears when idle, repaints while the listener lands, and reports seeks back into the reader UI.

```mermaid
sequenceDiagram
    participant Timeline as "Recording timeline"
    participant Exo as "ExoPlayer"
    participant Session as "AudiobookSession"
    participant Doc as "AudioDocument"
    participant Viewer as "WebView"

    Session->>Exo: setMediaSources(tracks, index, local)
    Exo-->>Session: STATE_READY, duration
    Session->>Timeline: locate(position)
    Timeline-->>Session: passage and words
    Session->>Doc: anchor(passage, word, locator)
    Doc->>Viewer: evaluateJavascript(anchor args)
    Viewer-->>Doc: Javascript anchor result
    loop While playing
      Session->>Exo: query currentTime / index
      Exo-->>Session: current position
      Session->>Doc: paint(passage, word)
      Doc-->>Session: painted or pending
    end
    Exo-->>Session: onPositionDiscontinuity
    Session->>Exo: seekTo(index, local)
```

**Diagram sources**
- [AudiobookSession.kt:1-240](file://app/src/main/kotlin/com/chmouel/liseur/tts/AudiobookSession.kt#L1-L240)
- [AudiobookReader.kt:1-280](file://app/src/main/kotlin/com/chmouel/liseur/reader/AudiobookReader.kt#L1-L280)

**Section sources**
- [AudiobookSession.kt:1-240](file://app/src/main/kotlin/com/chmouel/liseur/tts/AudiobookSession.kt#L1-L240)
- [AudiobookReader.kt:1-280](file://app/src/main/kotlin/com/chmouel/liseur/reader/AudiobookReader.kt#L1-L280)

### Content filtering per ADR-0053
Before audio is requested, each resource’s HTML is parsed once and non-speaking blocks are mapped to character ranges. When synthesizing the spoken portion of an utterance, the helper removes those ranges and normalizes whitespace. If all characters fall out, the utterance is silent: the cache skips synthesis, the engine drops output, and the narrator still publishes its location so checkpoints, chapter timers, and following logic work normally.

What is excluded includes note bodies linked by `epub:type="note"` or equivalent roles, unlabelled note references and empty superscripts, ruby elements, hidden attributes, `aria-hidden="true"`, and inline `display: none` blocks. Note resources whose body is mostly notes do read their bodies. Styles computed only inside the WebView cannot be detected.

```mermaid
flowchart TD
    Start(["Synthesizer key"]) --> Parse["Parse resource HTML"]
    Parse --> Ranges["Record left-out character ranges"]
    Ranges --> Select["Select utterance block by selector"]
    Select --> Text{"Range exists?"}
    Text -->|No| SpeakOriginal["Speak original text safely"]
    Text -->|Yes| Filter["Remove hidden ranges"]
    Filter --> AllHidden{"All characters removed?"}
    AllHidden -->|Yes| MarkSilent["Mark key silent"]
    AllHidden -->|No| Request["Request synthetic audio"]
    MarkSilent --> SkipOutput["Skip output and complete"]
    Request --> Success{"Network or cache success?"}
    Success -->|Yes| Play["Queue PCM segment"]
    Success -->|No| RetryOrStop{"Retry policy allows retry?"}
    RetryOrStop -->|Yes| Wait["Wait and retry up to three times"]
    RetryOrStop -->|No| Pause["Pause session on failed sentence"]
```

**Diagram sources**
- [0053-read-aloud-skips-notes-ruby-readings-and-hidden-text.md:1-162](file://docs/adr/0053-read-aloud-skips-notes-ruby-readings-and-hidden-text.md#L1-L162)
- [0054-read-aloud-retries-a-failed-request-before-it-stops.md:1-90](file://docs/adr/0054-read-aloud-retries-a-failed-request-before-it-stops.md#L1-L90)

**Section sources**
- [0053-read-aloud-skips-notes-ruby-readings-and-hidden-text.md:1-162](file://docs/adr/0053-read-aloud-skips-notes-ruby-readings-and-hidden-text.md#L1-L162)

### Voice routing: Focus-AI hooks, Gemini, OpenAI-compatible, Gradium
Voice routing combines three layers:

1. **Feature-level selection** – The Read aloud settings screen picks the active service, model, and book-specific voice, then passes a `SpeechSynthesizer` into the session.
2. **Client-level normalization** – `OpenAiSpeechService`/`OpenAiTtsClient` normalize address roots, add `/v1` when missing, list models and voices, send bearer keys, decode WAV or MP3 replies, and route host-specific behavior.
3. **Host-specific adjustments** – Gradium uses an `x-api-key` header, region roots, its `/api` request shape, WAV-only decoding, and a stricter refused-key classification. Gemini stays Play-only for its network billing. OpenAI-compatible servers cover self-hosted Kokoro, hosted providers, and services whose API accepts the same endpoint style.

Focus-AI-style hooks come from the `mytts` fork path such as fine-grained speed buttons exposed inside `ReadAloudPlayer`, and from the open ability to choose per-book voices, languages, models, speeds, and context configuration through the session factory. These extensions sit on top of the shared session, cache, and player rather than replacing the navigation flow.

```mermaid
flowchart LR
    Settings["Read aloud settings"] --> Route["OpenAiSpeechService<br/>address, key, model"]
    Route --> Client["OpenAiTtsClient<br/>/v1 normalized"]
    Client --> Host{"Known host?"}
    Host -->|Gradium| Gradium["Region root,<br/>x-api-key, WAV"]
    Host -->|OpenAI-family| OpenAI["Models and voices,<br/>WAV then MP3 fallback"]
    Host -->|Generic| Generic["Typed model and voice"]
    Client --> Gemini["GeminiSpeech<br/>Play-only"]
    Client --> Device["DeviceSpeechEngine"]
    Route --> Session["ReadAloudSession<br/>uses chosen synthesizer"]
```

**Diagram sources**
- [0042-gemini-read-aloud.md:1-149](file://docs/adr/0042-gemini-read-aloud.md#L1-L149)
- [0043-openai-compatible-read-aloud.md:1-186](file://docs/adr/0043-openai-compatible-read-aloud.md#L1-L186)
- [0062-gradium-through-the-speech-server.md:1-70](file://docs/adr/0062-gradium-through-the-speech-server.md#L1-L70)
- [ReadAloudSession.kt:1-260](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudSession.kt#L1-L260)

**Section sources**
- [0042-gemini-read-aloud.md:1-149](file://docs/adr/0042-gemini-read-aloud.md#L1-L149)
- [0043-openai-compatible-read-aloud.md:1-186](file://docs/adr/0043-openai-compatible-read-aloud.md#L1-L186)
- [0062-gradium-through-the-speech-server.md:1-70](file://docs/adr/0062-gradium-through-the-speech-server.md#L1-L70)
- [ReadAloudSession.kt:1-260](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudSession.kt#L1-L260)

### Controls, repeat, paragraph skip, and chapter jumps
Controls include play/pause, previous/next sentence, repeat toggle, paragraph skip via long press, chapter jump by reading order, speed slider, sleep timer, and problem recovery. Repeat replays the currently spoken audio segment without moving the navigator or changing the saved place. Paragraph skip finds the ordinal text element containing the current sentence and rewinds or forwards across `<br>` runs and resource boundaries. Silent paragraphs are skipped, and TalkBack labels provide explicit paragraph actions. Chapter navigation uses the publication’s `readingOrder`, not arbitrary TOC links.

```mermaid
flowchart TD
    Control["User control"] --> Type{"Control type"}
    Type -->|Repeat| ToggleRepeat["Toggle ReadAloudSession.repeat"]
    ToggleRepeat --> On{"Repeat on?"}
    On -->|Yes| Reuse["Replay last PCM segment"]
    On -->|No| Advance["Finish engine and advance navigator"]
    Type -->|Long-press Previous/Next| Paragraph["Count element ordinals"]
    Paragraph --> Target["Find previous or next non-silent element"]
    Target --> Reopen["Reopen navigator at element"]
    Type -->|Chapter button| Chapter["Use readingOrder chapter bounds"]
    Chapter --> Seek["Seek to chapter start/end"]
    Type -->|Speed| Speed["Update playback speed flow"]
```

**Diagram sources**
- [0056-read-aloud-can-repeat-a-sentence-and-skip-a-paragraph.md:1-109](file://docs/adr/0056-read-aloud-can-repeat-a-sentence-and-skip-a-paragraph.md#L1-L109)
- [0074-read-aloud-player-controls.md:1-89](file://docs/adr/0074-read-aloud-player-controls.md#L1-L89)
- [ReadAloudPlayer.kt:1-260](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudPlayer.kt#L1-L260)

**Section sources**
- [0056-read-aloud-can-repeat-a-sentence-and-skip-a-paragraph.md:1-109](file://docs/adr/0056-read-aloud-can-repeat-a-sentence-and-skip-a-paragraph.md#L1-L109)
- [0074-read-aloud-player-controls.md:1-89](file://docs/adr/0074-read-aloud-player-controls.md#L1-L89)
- [ReadAloudPlayer.kt:1-260](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudPlayer.kt#L1-L260)

### Landing from a transcript line and speak-mark semantics
Starting from the reader means starting from a locator. `SpokenPassage.startingPoint` injects the first visible CSS selector when the selection has none, preventing a search from starting too far up the chapter. `isShowing` evaluates a lightweight script that walks the visible DOM, collapses whitespace exactly as Readium does, and verifies the quoted span appears within the viewport.

`speak-mark` semantics are about where listening begins and how much of the visual selection matters:

- If the book already has an exact anchor for the spoken sentence, use it.
- If translating, take the coarse selected location and translate from there.
- Otherwise use the locator as given.

This keeps “read from here” predictable while allowing transcript taps to land precisely without requiring a fresh layout measurement every time.

```mermaid
flowchart TD
    Tap["Transcript tap or Speak mark"] --> Selection{"Has exact anchor?"}
    Selection -->|Yes| Exact["Anchor the Locator"]
    Selection -->|No| Visible["Query first visible element"]
    Visible --> Inject["Inject CSS selector into Locations"]
    Inject --> Start["Call ReaderReadAloud.start"]
    Start --> Session["Session prepares key,<br/>filter, language, cache"]
    Exact --> Start
    Start --> Align["Align navigator and passage"]
    Align --> Begin["Begin speaking or audio stream"]
```

**Diagram sources**
- [SpokenPassage.kt:1-129](file://app/src/main/kotlin/com/chmouel/liseur/reader/SpokenPassage.kt#L1-L129)
- [ReaderReadAloud.kt:1-92](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderReadAloud.kt#L1-L92)

**Section sources**
- [SpokenPassage.kt:1-129](file://app/src/main/kotlin/com/chmouel/liseur/reader/SpokenPassage.kt#L1-L129)
- [ReaderReadAloud.kt:1-92](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderReadAloud.kt#L1-L92)

### Integration of `ReaderNarrateEntry` and `ReaderReadAloud`
The reader menu resolves `ReaderNarrateEntry.of(available, reflowable, configured)`. The chrome binds these cases:

- `null` → hide read aloud.
- `Start` → call `onReadAloudFromHere()`, which computes the starting locator and invokes `ReaderReadAloud.start`.
- `SetUp` → open the Read aloud settings sheet first, then resume the intended start after configuration.

`ReaderReadAloud` exposes the start pipeline plus continue-listening guards, recording discovery, and `startRecording` for audiobooks. Audiobooks use `AudioStart` directly, while ordinary read aloud uses text-driven TTS. The distinction lives in the caller rather than the navigator, so both share `ReadAloudFeature`, session lifecycle, and UI integration.

```mermaid
classDiagram
    class ReaderNarrateEntry {
        <<enum>>
        Start
        SetUp
        +of(available, reflowable, configured): Entry?
    }

    class ReaderReadAloud {
        +feature: ReadAloudFeature
        +bookId: String
        +start(locator, translation?)
        +continueListening()
        +recordings(): Flow
        +startRecording(AudioStart)
    }

    class ReaderOverlays {
        +MoreMenu()
        +ResolveNarrateEntry()
    }

    class ReadAloudFeature {
        +session
        +service
        +problem
        +starting
        +resume()
        +skipForward()
        +stop()
    }

    ReaderOverlays --> ReaderNarrateEntry : "resolves menu item"
    ReaderOverlays --> ReaderReadAloud : "starts reading"
    ReaderReadAloud --> ReadAloudFeature : "delegates session"
```

**Diagram sources**
- [ReaderNarrateEntry.kt:1-22](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderNarrateEntry.kt#L1-L22)
- [ReaderReadAloud.kt:1-92](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderReadAloud.kt#L1-L92)

**Section sources**
- [ReaderNarrateEntry.kt:1-22](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderNarrateEntry.kt#L1-L22)
- [ReaderReadAloud.kt:1-92](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderReadAloud.kt#L1-L92)

### Away detection and focus semantics
Away detection distinguishes three states:

- Not a voice → never away.
- Playing → away only when detached from this reader.
- Paused → away when the spoken sentence is not shown.

`readAloudAway(voice, playing, followDetached, pausedShowing)` centralizes this logic. `pausedShowing` is only available after the page has confirmed the passage’s visibility because a paused session does not actively follow; therefore the player falls back on `SpokenPassage.isShowing` to decide whether to show focused voice controls.

```mermaid
flowchart TD
    Inputs(["Voice, playing,<br/>followDetached,<br/>pausedShowing?"]) --> Check{"Voice active?"}
    Check -->|No| NotAway["Not away"]
    Check -->|Yes| Playing{"Playing?"}
    Playing -->|Yes| Detached{"FollowDetached?"}
    Detached -->|Yes| AwayAway["Away if detached"]
    Detached -->|No| Together["Together"]
    Playing -->|No| Visible{"Paused showing known?"}
    Visible -->|No| Unknown["Await page answer"]
    Visible -->|Yes| Showing{"Shown?"}
    Showing -->|No| AwayAway
    Showing -->|Yes| Together
```

**Diagram sources**
- [ReadAloudAway.kt:1-18](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReadAloudAway.kt#L1-L18)
- [SpokenPassage.kt:1-129](file://app/src/main/kotlin/com/chmouel/liseur/reader/SpokenPassage.kt#L1-L129)

**Section sources**
- [ReadAloudAway.kt:1-18](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReadAloudAway.kt#L1-L18)
- [SpokenPassage.kt:1-129](file://app/src/main/kotlin/com/chmouel/liseur/reader/SpokenPassage.kt#L1-L129)

### Usage examples

1. **Start read aloud from reader chrome**
   - Open a reflowable book.
   - Tap the ⋮ menu; select **Start** if voices are configured, or **SetUp** to select Gemini, OpenAI-compatible, Gradium, or a device voice.
   - The reader computes the current locator, hands it to `ReaderReadAloud.start`, and the session walks from that sentence.

2. **Start from a transcript line**
   - In audiobook mode, ensure `AudioDocument` has painted the current passage.
   - Tap the passage; if it can anchor, `exact` anchor resolution wins, otherwise `SpokenPassage.startingPoint` injects the visible CSS selector.
   - The reader starts a new session anchored at that line instead of the last checkpoint.

3. **Download chapters offline**
   - Discover recordings through `ReaderReadAloud.recordings()`.
   - Restore a paused recording automatically, subject to `unblocked` and gated availability.
   - Download using `startRecording(AudioStart)`; kept clips are AAC-LC in `files/speech/`, bounded by the default 200 MB budget and configurable at 100 MB, 500 MB, 1 GB, or 2 GB. Pinned clips survive the budget sweep.

4. **Jump by paragraph or repeat a sentence**
   - Use the repeat button to replay the current segment.
   - Long press the previous or next sentence button to move to the adjacent non-silent paragraph.
   - Use chapter buttons for reading-order based jumping.

**Section sources**
- [ReaderNarrateEntry.kt:1-22](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderNarrateEntry.kt#L1-L22)
- [ReaderReadAloud.kt:1-92](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderReadAloud.kt#L1-L92)
- [SpokenPassage.kt:1-129](file://app/src/main/kotlin/com/chmouel/liseur/reader/SpokenPassage.kt#L1-L129)
- [AudiobookReader.kt:1-280](file://app/src/main/kotlin/com/chmouel/liseur/reader/AudiobookReader.kt#L1-L280)
- [0055-speech-audio-is-kept-and-chapters-can-be-downloaded.md:1-160](file://docs/adr/0055-speech-audio-is-kept-and-chapters-can-be-downloaded.md#L1-L160)
- [0074-read-aloud-player-controls.md:1-89](file://docs/adr/0074-read-aloud-player-controls.md#L1-L89)

### Configuration reference
- **Default speed** – Playback speed is collected through the session’s `speed` source and applied to both TTS playback and audiobook sessions; `MySpeedButton` extends granularity for supported forks.
- **Sentence length** – Sentences per request, vocabulary context, and translation splitting are driven by the session’s tokenizer factory and `TranslatedSpeech`; a single-sentence mode avoids extra piece boundaries.
- **Retry behavior** – Network failures and HTTP 408/500/502/503/504 retries happen up to three times with one-second and three-second waits and a 30-second first-start cap. Blocked requests, 429 quotas, invalid credentials, and invalid responses are not retried.
- **Audio destination** – Device voices go through `AudioTrackPcmOutput`; synthesized clips are decoded PCM or stored AAC-LC at 48 kbit/s; audiobook streams are routed through Media3 ExoPlayer. F-Droid/FFmpeg differences affect codec availability and network stacks; see ADR-0044 and 0062.
- **Storage budget** – Memory cache limits synthetic audio to about 16 MB; disk storage defaults to 200 MB and can be changed in Read aloud settings. Both exclude backup and sync.
- **Destination priority** – Cached memory clips bypass the network; local database hits avoid waiting for admission; truncated or undecodable clips are replaced by fresh requests.

**Section sources**
- [ReadAloudSession.kt:1-260](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudSession.kt#L1-L260)
- [AudiobookSession.kt:1-240](file://app/src/main/kotlin/com/chmouel/liseur/tts/AudiobookSession.kt#L1-L240)
- [0054-read-aloud-retries-a-failed-request-before-it-stops.md:1-90](file://docs/adr/0054-read-aloud-retries-a-failed-request-before-it-stops.md#L1-L90)
- [0055-speech-audio-is-kept-and-chapters-can-be-downloaded.md:1-160](file://docs/adr/0055-speech-audio-is-kept-and-chapters-can-be-downloaded.md#L1-L160)
- [0044-read-aloud-in-the-f-droid-build.md](file://docs/adr/0044-read-aloud-in-the-f-droid-build.md)
- [0062-gradium-through-the-speech-server.md:1-70](file://docs/adr/0062-gradium-through-the-speech-server.md#L1-L70)

## Dependency Analysis
The TTS path depends on Readium’s navigator and `TtsNavigatorFactory`, the application container, the speech service clients, and the audio output implementation. Audiobook rendering depends on `EpubNavigatorFragment`, a WebView asset script, and `AudioPlayback`. Both share `ReadAloudUi`, `ListeningCheckpoints`, and publication locators.

```mermaid
graph LR
    Reader["Reader chrome"] --> ReaderReadAloud["ReaderReadAloud"]
    ReaderReadAloud --> ReadAloudSession["ReadAloudSession"]
    ReadAloudSession --> Prefetch["PublicationUtteranceCursor"]
    ReadAloudSession --> Cache["SpeechCache"]
    Cache --> Clients["Gemini / OpenAI / Gradium / Device"]
    ReadAloudSession --> Navigator["TtsNavigatorFactory"]
    Navigator --> Player["Media3 + AudioTrack"]

    AudioDoc["AudioDocument"] --> Viewer["WebView"]
    AudioDoc --> Timeline["Recording timeline"]
    Timeline --> AudiobookSession["AudiobookSession"]
    AudiobookSession --> Exo["ExoPlayer"]
    Exo --> Server["liseur-sync / Audiobookshelf"]
```

**Diagram sources**
- [ReaderReadAloud.kt:1-92](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderReadAloud.kt#L1-L92)
- [ReadAloudSession.kt:1-260](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudSession.kt#L1-L260)
- [AudiobookReader.kt:1-280](file://app/src/main/kotlin/com/chmouel/liseur/reader/AudiobookReader.kt#L1-L280)
- [AudiobookSession.kt:1-240](file://app/src/main/kotlin/com/chmouel/liseur/tts/AudiobookSession.kt#L1-L240)

**Section sources**
- [ReadAloudSession.kt:1-260](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudSession.kt#L1-L260)
- [AudiobookSession.kt:1-240](file://app/src/main/kotlin/com/chmouel/liseur/tts/AudiobookSession.kt#L1-L240)
- [AudiobookReader.kt:1-280](file://app/src/main/kotlin/com/chmouel/liseur/reader/AudiobookReader.kt#L1-L280)

## Performance Considerations
- Keep `sentencesPerRequest` moderate when using paid or slow servers: larger batches reduce request overhead but increase retry costs and make repeat behave over longer audio segments.
- Prefer cached or downloaded clips on slow networks; the cache consults memory, then Room, then the server, so repeats should rarely re-synthesize.
- Avoid frequent voice changes during playback, as they cancel speculative prefetches and rebuild engines.
- For audiobooks, buffer durations in `DefaultLoadControl` favor streaming stability; disable following while scrolling to prevent redundant JS queries.
- Silence filtering happens once per resource per session, but keep large annotated books aware of the extra parse cost during key computation.
- Measured Gemini benchmarks showed first audio around three seconds, p95 gap below 6 ms between sentences, and no wake lock under a foreground service.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide

| Symptom | Likely cause | What to check |
|---|---|---|
| Synchronization drift between spoken audio and rendered text | Hidden/note content excluded from speech but included in navigator walk, or translation split boundary mismatch | Confirm ADR-0053 filtering; verify translator key includes translation identity; for audiobooks, confirm `Timeline` progression matches track boundaries |
| Playback stalls on a sentence | Network drop, 502/503, quota blocked, missing response format, or corrupt clip | Retry behavior is automatic for short-lived errors; verify 429, invalid key, or terms errors stay paused; clear cached clip if the row decodes incorrectly |
| F-Droid or FFmpeg build cannot play audio | F-Droid flavor excludes Gemini; codec/decoder mismatches affect stored AAC/L leading samples | Use device voices or a self-hosted OpenAI-compatible server; verify decoder delay measurement succeeded and the sample count is intact |
| Transcript tap selects the wrong line | Missing CSS selector, invisible characters collapsed differently, or WebView URL differs from requested href | Check `SpokenPassage.isShowing` selector injection; confirm `ResourceAddress` canonical paths match |
| Repeat does nothing | Active utterance was silent, or a newer move cancelled the landing | Silent utterances are skipped; long-press paragraph moves supersedes earlier single-jump operations |
| Audiobook chapter ends unexpectedly | Chapter end detection enabled or track duration shorter than expected | Call `stopAtChapterEnd(false)` until manually stopped; verify precise mode threshold and `tracks.position` mapping |

```mermaid
stateDiagram-v2
    [*] --> Starting
    Starting --> Preparing : "Synth or prepare audio"
    Preparing --> Playing : "First PCM queued"
    Playing --> Paused : "Pause, error, or chapter end"
    Paused --> Playing : "Resume, retry, or manual play"
    Playing --> Stopping : "Stop, voice change, or completed"
    Paused --> Stopping : "Dismiss, voice change, or failed permanently"
    Stopping --> [*]
```

**Section sources**
- [0054-read-aloud-retries-a-failed-request-before-it-stops.md:1-90](file://docs/adr/0054-read-aloud-retries-a-failed-request-before-it-stops.md#L1-L90)
- [0055-speech-audio-is-kept-and-chapters-can-be-downloaded.md:1-160](file://docs/adr/0055-speech-audio-is-kept-and-chapters-can-be-downloaded.md#L1-L160)
- [0053-read-aloud-skips-notes-ruby-readings-and-hidden-text.md:1-162](file://docs/adr/0053-read-aloud-skips-notes-ruby-readings-and-hidden-text.md#L1-L162)
- [AudiobookSession.kt:1-240](file://app/src/main/kotlin/com/chmouel/liseur/tts/AudiobookSession.kt#L1-L240)

## Conclusion
Read aloud and audiobook modes share user concepts—locators, sessions, problems, chapters, checkpoints—but meet different audio sources. Read aloud filters non-speaking text, routes voices through Gemini or any OpenAI-compatible server, retries transient failures, stores clips affordably, and aligns navigator utterances with saved progress. Audiobooks let a streaming recording drive the reader, with precise passage painting and separate ExoPlayer management. Keeping the feature interface-based makes voice routing, retry policy, storage, and player controls reusable across both.

[No sources needed since this section summarizes without analyzing specific files]

## Appendices

### Cross-reference summary
- Player controls and problem persistence: ADR-0074.
- Retry policy: ADR-0054.
- Speech storage and chapter downloads: ADR-0055.
- Notes, ruby, and hidden text: ADR-0053.
- Gemini voice routing: ADR-0042.
- OpenAI-compatible voice routing: ADR-0043.
- F-Droid constraints: ADR-0044.
- Gradium as a speech-server preset: ADR-0062.
- Original TTS design: ADR-0003.

[No sources needed since this section lists references rather than analyzing specific files]