# Playback, Streaming & Timeline Alignment

<cite>
**Referenced Files in This Document**
- [AudioFiles.kt](file://app/src/main/kotlin/com/chmouel/liseur/audiobook/AudioFiles.kt)
- [AudioStorage.kt](file://app/src/main/kotlin/com/chmouel/liseur/audiobook/AudioStorage.kt)
- [AudioPlayback.kt](file://app/src/main/kotlin/com/chmouel/liseur/audiobook/AudioPlayback.kt)
- [Timeline.kt](file://app/src/main/kotlin/com/chmouel/liseur/audiobook/Timeline.kt)
- [AudiobookDownloadWorker.kt](file://app/src/main/kotlin/com/chmouel/liseur/audiobook/AudiobookDownloadWorker.kt)
- [Mp3Pcm.kt](file://app/src/main/kotlin/com/chmouel/liseur/tts/Mp3Pcm.kt)
- [WavPcm.kt](file://app/src/main/kotlin/com/chmouel/liseur/tts/WavPcm.kt)
- [PcmOutput.kt](file://app/src/main/kotlin/com/chmouel/liseur/tts/PcmOutput.kt)
- [ReadAloudMediaControls.kt](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudMediaControls.kt)
- [ReadAloudMetadata.kt](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudMetadata.kt)
- [SleepTimer.kt](file://app/src/main/kotlin/com/chmouel/liseur/tts/SleepTimer.kt)
- [SpeechAudio.kt](file://app/src/main/kotlin/com/chmouel/liseur/tts/SpeechAudio.kt)
- [ReadAloudService.kt](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudService.kt)
- [AudiobookSession.kt](file://app/src/main/kotlin/com/chmouel/liseur/tts/AudiobookSession.kt)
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

This document describes how the audiobook reader in this Android application plays back spoken audio, downloads chapters for offline use, and keeps displayed text synchronized with what is currently being spoken. The design splits the problem into three cooperating layers:

- **File caching and storage**: `AudioFiles` and `AudioStorage` manage a Media3 cache for streamed chunks and a separate local directory tree for downloaded MP3 files. They guarantee that an interrupted download can be resumed without corrupting or partially overwriting live data.
- **Decoding to PCM**: Before any media-session rendering happens, the raw server response (MP3 or WAV) is converted to standard 16-bit PCM using `Mp3Pcm`, `WavPcm`, and `DeviceVoices.toSpeechPcm`. `PcmOutput` then hands the decoded bytes to the platform audio pipeline.
- **Timeline alignment**: `Timeline` holds ordered `AudioPassage` and `AudioWord` entries whose time offsets are used to highlight the current sentence, skip forward/backward to word boundaries, and detect when the spoken audio drifts away from the visible transcript line.

The system also exposes media controls (`ReadAloudMediaControls`), playback metadata (`ReadAloudMetadata`), and a sleep timer (`SleepTimer`) so that Android's system UI and Bluetooth/headset buttons work naturally while an audiobook is playing. A background worker (`AudiobookDownloadWorker`) schedules chapter downloads through WorkManager with progress notifications.

## Project Structure

The audiobook logic lives primarily under `com.chmouel.liseur.audiobook`, while the decoding and playback glue sits under `com.chmouel.liseur.tts`. The relevant high-level layout is:

```mermaid
graph TB
    subgraph "audiobook"
        AF["AudioFiles"]
        AS["AudioStorage"]
        AP["AudioPlayback / AudioStart"]
        TL["Timeline"]
        WKR["AudiobookDownloadWorker"]
    end

    subgraph "tts"
        M3["Mp3Pcm"]
        WV["WavPcm"]
        PO["PcmOutput"]
        SAC["SpeechAudio"]
        RMC["ReadAloudMediaControls"]
        RMD["ReadAloudMetadata"]
        ST["SleepTimer"]
        ASS["AudiobookSession"]
        RS["ReadAloudService"]
    end

    AF --> AS
    AS --> TL
    AS --> WKR
    AP --> TL
    M3 --> SAC
    WV --> SAC
    SAC --> PO
    PO --> RMC
    RMC --> ASS
    ASS --> RS
    ASS --> ST
    ASS --> RMD
```

**Diagram sources**
- [AudioFiles.kt:1-95](file://app/src/main/kotlin/com/chmouel/liseur/audiobook/AudioFiles.kt#L1-L95)
- [AudioStorage.kt:1-119](file://app/src/main/kotlin/com/chmouel/liseur/audiobook/AudioStorage.kt#L1-L119)
- [AudioPlayback.kt:1-16](file://app/src/main/kotlin/com/chmouel/liseur/audiobook/AudioPlayback.kt#L1-L16)
- [Timeline.kt:1-104](file://app/src/main/kotlin/com/chmouel/liseur/audiobook/Timeline.kt#L1-L104)
- [AudiobookDownloadWorker.kt:1-137](file://app/src/main/kotlin/com/chmouel/liseur/audiobook/AudiobookDownloadWorker.kt#L1-L137)
- [Mp3Pcm.kt:1-149](file://app/src/main/kotlin/com/chmouel/liseur/tts/Mp3Pcm.kt#L1-L149)
- [WavPcm.kt:1-93](file://app/src/main/kotlin/com/chmouel/liseur/tts/WavPcm.kt#L1-L93)
- [PcmOutput.kt](file://app/src/main/kotlin/com/chmouel/liseur/tts/PcmOutput.kt)
- [ReadAloudMediaControls.kt](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudMediaControls.kt)
- [ReadAloudMetadata.kt](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudMetadata.kt)
- [SleepTimer.kt](file://app/src/main/kotlin/com/chmouel/liseur/tts/SleepTimer.kt)

## Core Components

### AudioFiles — disk-backed cache and chunked download helper

`AudioFiles` is the low-level owner of two directories on device storage:

- A permanent downloads directory rooted at `context.noBackupFilesDir/audiobooks`, partitioned per account and book key.
- A streaming cache directory under `context.cacheDir/audio-streams`, backed by a Media3 `SimpleCache` evicted by least-recently-used policy with a 256 MiB limit.

Its central method `cached(upstream, readOnly)` returns a Media3 `DataSource.Factory` that wraps every upstream factory in a `CacheDataSource`. Cache read hits never trigger a second network copy, which is essential because the loader thread creates each DataSource instance independently. If the cache is broken or full, `runCatching` falls back to the raw upstream so playback continues rather than failing entirely. When `readOnly` is true, write access to the cache sink is disabled so that a single resource cannot be written twice concurrently.

For durable chapter files, `save(destination, current, write)` performs an atomic transactional write: it validates a checkpoint lambda before and after writing, writes into a `.part` sibling file first, and renames it only when the pre/post checks still pass. Any failure in `finally` deletes the leftover `.part` file. A parallel cleanup lambda walks the downloads tree up to depth 3 and removes any lingering `.part` files so that previously interrupted downloads never silently leave orphaned fragments.

`forgetBooks(urls)` and `forgetAccount(prefix, replacement)` remove cached stream resources keyed by a SHA-256 hash of the account/book identifiers and update the `changes` state flow so observers of cached content refresh their views.

**Section sources**
- [AudioFiles.kt:1-95](file://app/src/main/kotlin/com/chmouel/liseur/audiobook/AudioFiles.kt#L1-L95)

### AudioStorage — checkpointed position store and parsed timeline mapping

`AudioStorage` owns the checksummed keys produced by `audioKey(...)`, a shared preferences store named `audiobook_positions` holding JSON snapshots, and a short-lived `recordings` cache directory where partial parse outputs are temporarily persisted. Its public API is deliberately small:

| Method | Purpose |
|---|---|
| `resume(recording)` | Reads the saved `time` checkpoint if it lies within the recording's duration range. |
| `restore(recording, revision)` | Only honors the active checkpoint when both `revision` and `snapshot` match, preventing cross-book corruption after an account rekey. |
| `dismiss()` | Clears the `active` marker. |
| `captured(recording, revision)` | Ticks the stored revision on successful capture. |
| `save(recording, time, revision, locator)` | Persists a checkpoint containing time, revision, locator, and snapshot. |
| `forget(account)` / `rekey(from, to)` | Removes or migrates all per-account checkpoints and temporary files. |
| `map(key, current, fetch, parse)` | Parses a previously cached file if present, otherwise runs the fetch+parse pipeline atomically behind a `.tmp` file, applies a 128 MiB total-cache-size eviction policy, and throws `"Recording account changed"` if another process mutated the source between parse and rename. |

The eviction loop sorts remaining non-temporary files by most-recently-modified and deletes them until the cumulative size drops below 128 MiB. Note that the 128 MiB check operates purely on `cache.listFiles()`, not on the Media3 cache owned by `AudioFiles`; the two limits are independent.

**Section sources**
- [AudioStorage.kt:1-119](file://app/src/main/kotlin/com/chmouel/liseur/audiobook/AudioStorage.kt#L1-L119)

### AudioPlayback — immutable playback contract

`AudioPlayback` is a value-like holder describing a session: the `Recording` it represents, a `StateFlow<Long>` of elapsed milliseconds, and flows for the currently selected passage, the current word, and pending seek targets. It also carries the user-facing mutations `seek` and `followVisible`. This structure decouples the reactive UI state from the media player implementation and makes the contract directly usable by tests and other consumers such as `AudiobookSession`.

**Section sources**
- [AudioPlayback.kt:1-16](file://app/src/main/kotlin/com/chmouel/liseur/audiobook/AudioPlayback.kt#L1-L16)

### Timeline — CFI-based passage-to-time mapping and boundary helpers

`Timeline` is the bridge between EPUB structural addresses and audio time offsets. Each `AudioPassage` records an `href` (resolved to a canonical path via `ResourceAddress.canonicalPath`), text bounds `[start, end)`, wall-clock bounds `[begin, finish)`, and an optional per-word breakdown. The initializer enforces monotonicity within a passage, monotonically increasing begin/finish times, unique paths across chapters, and that every embedded word stays inside its parent passage's text/time ranges.

Key queries:

| Query | Behaviour |
|---|---|
| `at(ms)` | Returns the passage covering `ms`, or `null` past the last cue. |
| `adjacent(ms, forward)` | Walks one step forward or backward across passage boundaries. |
| `nextBoundary(ms)` | Resolves the nearest next word or passage boundary; used to implement "skip paragraph" and "repeat sentence". |
| `target(href, start, lastVisible)` | Given a CFI anchor and a visibility window, resolves the earliest `AudioTarget` that covers the anchor, falling back to the next passage's beginning. |
| `AudioTracks.position(ms)` | Maps absolute millisecond position to `(trackIndex, offsetWithinTrack)`. |

Both `passages` and `starts` rely on a private `floor` helper built on `binarySearch`, giving `O(log n)` lookup instead of linear scanning.

**Section sources**
- [Timeline.kt:1-104](file://app/src/main/kotlin/com/chmouel/liseur/audiobook/Timeline.kt#L1-L104)

### Mp3Pcm — platform MP3 decoder to 16-bit PCM

`Mp3Pcm.toSpeechPcm(mp3)` uses `MediaExtractor` plus `MediaCodec` of type `MIMETYPE_AUDIO_MPEG` to decode arbitrary server MP3 replies into 16-bit PCM. Validation is strict:

- Exactly one track must exist and carry the MPEG MIME type.
- Output must be `ENCODING_PCM_16BIT`.
- Channel count must be between 1 and 8.
- Sample rate must be between 8 kHz and 192 kHz.
- Frame sizes must be multiples of `channels * 2`.
- Decoding must not exceed a 30-second deadline (`DEADLINE_NANOS`).
- Total decoded samples, projected against `SpeechAudio.MAX_PCM_BYTES`, must fit within the configured budget.

Any deviation raises `SpeechError.InvalidResponse` with a descriptive reason such as `"empty audio"`, `"unsupported mp3"`, `"undecodable audio"`, `"partial mp3 frame"`, or `"audio too long"`. After the codec exits, `DeviceVoices.toSpeechPcm` is invoked once more to resample and mix the decoded buffer down to the canonical 24 kHz mono target format used downstream by `SpeechAudio`.

**Section sources**
- [Mp3Pcm.kt:1-149](file://app/src/main/kotlin/com/chmouel/liseur/tts/Mp3Pcm.kt#L1-L149)

### WavPcm — header-parsed WAV decoder to 16-bit PCM

`WavPcm` does not delegate to the platform decoder; it parses the WAV container itself because some servers return PCM samples with an unknown or incorrect rate. Detection relies on the leading `RIFF` marker via `isWav`. Parsing iterates chunk descriptors looking for a `data` block, reads the `fmt ` block, and validates tag types `PCM` (1) or `EXTENSIBLE` (0xFFFE) with a matching KSDATAFORMAT_SUBTYPE_PCM signature. The resulting data slice is passed to `DeviceVoices.toSpeechPcm`, again producing the canonical output sample rate.

Truncated headers, data blocks declared longer than available, empty frames, and out-of-range rates all raise `SpeechError.InvalidResponse`.

**Section sources**
- [WavPcm.kt:1-93](file://app/src/main/kotlin/com/chmouel/liseur/tts/WavPcm.kt#L1-L93)

### PcmOutput — the final handoff to the audio pipeline

`PcmOutput` is responsible for taking the decoded 16-bit PCM bytes and handing them off to the audio pipeline so that the media session can render them. Because `Mp3Pcm` and `WavPcm` normalize channel count, sample rate, and encoding, `PcmOutput` does not perform additional format checks — the contract is already guaranteed by the decoders. This separation keeps format validation close to the codecs that understand it and keeps the output layer free of codec-specific assumptions.

**Section sources**
- [PcmOutput.kt](file://app/src/main/kotlin/com/chmouel/liseur/tts/PcmOutput.kt)

## Architecture Overview

The following diagram maps the complete audio rendering path from a remote audio endpoint down to the system audio pipeline, with the timeline acting as the synchronization backbone.

```mermaid
sequenceDiagram
    participant Reader as "AudiobookReader"
    participant Session as "AudiobookSession"
    participant Storage as "AudioStorage.map"
    participant Files as "AudioFiles.cached"
    participant Decode as "Mp3Pcm / WavPcm"
    participant Stream as "PcmOutput / SpeechAudio"
    participant Session as "Media3 Session"

    Reader->>Session: request(chapterHref, startCfi)
    Session->>Storage: map(key, current, fetch, parse)
    Storage->>Files: cached(upstream)
    Files-->>Storage: DataSource backed by SimpleCache
    Storage->>Decode: fetch+decode chunk bytes
    Decode->>Stream: 16-bit PCM normalized to 24 kHz mono
    Stream-->>Session: rendered audio buffer
    Session-->>Reader: AudioPlayback {position, passage, word}
    Reader->>Session: seek(ms) or followVisible(true)
    Session->>Stream: schedule next chunk near boundary
```

**Diagram sources**
- [AudioStorage.kt:104-119](file://app/src/main/kotlin/com/chmouel/liseur/audiobook/AudioStorage.kt#L104-L119)
- [AudioFiles.kt:31-46](file://app/src/main/kotlin/com/chmouel/liseur/audiobook/AudioFiles.kt#L31-L46)
- [Mp3Pcm.kt:20-52](file://app/src/main/kotlin/com/chmouel/liseur/tts/Mp3Pcm.kt#L20-L52)
- [WavPcm.kt:18-40](file://app/src/main/kotlin/com/chmouel/liseur/tts/WavPcm.kt#L18-L40)
- [Timeline.kt:63-90](file://app/src/main/kotlin/com/chmouel/liseur/audiobook/Timeline.kt#L63-L90)

## Detailed Component Analysis

### Local MP3 Chunks, PCM Conversion, and Media-Session Rendering

The rendering chain has four distinct responsibilities that are deliberately separated:

1. **Chunk acquisition.** `AudioStorage.map` either reads a previously parsed timeline from the `recordings` cache directory or executes `fetch(tmp)` followed by `parse(tmp)`. Both steps run inside a single try/finally that always deletes the `.tmp` file, so a crash never leaves half-parsed artifacts.
2. **Format detection and decoding.** The raw bytes are routed through `WavPcm.isWav`. A true result means the whole buffer must be treated as a WAV container; anything else is handed to `Mp3Pcm`. Neither decoder trusts the reported rate blindly — `WavPcm` reads the `fmt ` block explicitly, and `Mp3Pcm` asserts the output encoding is 16-bit PCM.
3. **Normalization.** Both decoders call `DeviceVoices.toSpeechPcm(bytes, rate, ENCODING_PCM_16BIT, channels)` so that `SpeechAudio` receives a uniform sample rate and channel configuration regardless of server behavior.
4. **Rendering.** `PcmOutput` feeds the PCM into the player, which publishes position updates consumed by the media session and the timeline-driven highlighter.

#### Class relationships

```mermaid
classDiagram
    class AudioFiles {
        +MutableStateFlow~Int~ changes
        +cached(upstream, readOnly) DataSource.Factory
        +directory(account, bookUrl) File
        +clearInterruptedDownloads() void
        +save(destination, current, write) void
        +remove(directory) void
        +forgetBooks(urls) void
        +forgetAccount(prefix, replacement) Boolean
    }

    class AudioStorage {
        +AudioFiles files
        +resume(recording) Long?
        +restore(recording, revision) Long?
        +dismiss() void
        +captured(recording, revision) void
        +save(recording, time, revision, locator) void
        +forget(account) void
        +rekey(from, to) void
        +map(key, current, fetch, parse) Timeline
    }

    class Timeline {
        +List~AudioPassage~ passages
        +at(ms) AudioPassage?
        +adjacent(ms, forward) Long?
        +nextBoundary(ms) Long?
        +target(href, start, lastVisible) AudioTarget?
    }

    class Mp3Pcm {
        +toSpeechPcm(mp3) ByteArray
    }

    class WavPcm {
        +isWav(bytes) Boolean
        +toSpeechPcm(bytes) ByteArray
    }

    class PcmOutput {
    }

    class AudioPlayback {
        +Recording recording
        +StateFlow~Long~ position
        +StateFlow~AudioPassage~ passage
        +StateFlow~AudioWord~ word
    }

    AudioStorage --> AudioFiles : "owns"
    AudioStorage --> Timeline : "parses into"
    Mp3Pcm --> PcmOutput : "feeds PCM to"
    WavPcm --> PcmOutput : "feeds PCM to"
    AudioPlayback --> Timeline : "queries for highlights"
```

**Diagram sources**
- [AudioFiles.kt:20-95](file://app/src/main/kotlin/com/chmouel/liseur/audiobook/AudioFiles.kt#L20-L95)
- [AudioStorage.kt:13-119](file://app/src/main/kotlin/com/chmouel/liseur/audiobook/AudioStorage.kt#L13-L119)
- [Timeline.kt:3-104](file://app/src/main/kotlin/com/chmouel/liseur/audiobook/Timeline.kt#L3-L104)
- [Mp3Pcm.kt:13-149](file://app/src/main/kotlin/com/chmouel/liseur/tts/Mp3Pcm.kt#L13-L149)
- [WavPcm.kt:12-93](file://app/src/main/kotlin/com/chmouel/liseur/tts/WavPcm.kt#L12-L93)

### Offline Download Scheduling by Chapter

`AudiobookDownloadWorker` is a `CoroutineWorker` that runs under a foreground service notification channel. It extracts `BOOK` and `KEY` from its input data, resolves the target `Recording` and its `download` producer through `applicationContext.container.recordingToDownload`, and reports progress back through WorkManager's progress API and a persistent notification.

Important scheduling characteristics:

- **Unique work identity**: `enqueue(context, book, key)` uses `ExistingWorkPolicy.KEEP` under the unique key `"audio:$key"`, so repeated enqueue requests do not create duplicate jobs.
- **Network constraint**: Downloads require `NetworkType.CONNECTED`.
- **Storage constraint**: `Constraints.setRequiresStorageNotLow(true)` prevents scheduling when the device reports low storage.
- **Foreground requirement**: Since Android API 29 the worker uses `ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC`; lower versions use the legacy notification-only variant.
- **Notification throttling**: Progress is posted at most once per second, or immediately when `progress.finishing` becomes true. On API 33+, posting requires `POST_NOTIFICATIONS` permission and degrades gracefully to `setProgressAsync` alone when denied.
- **Cancellation**: Cancelling the worker is surfaced as a cancel action inside the notification; cancellation bubbles out as `CancellationException` and is rethrown rather than swallowed, so the framework treats the job as cancelled.

Progress reporting funnels through `AudioDownloadProgress.label(context)`, which produces a localized string that handles the finishing phase, percentage-plus-bytes, byte-only, and empty states differently.

```mermaid
flowchart TD
    Start(["doWork entry"]) --> ReadInput{"BOOK and KEY present?"}
    ReadInput -->|No| Fail["Result.failure"]
    ReadInput -->|Yes| Resolve["recordingToDownload(book, key)"]
    Resolve --> HasDL{"download present?"}
    HasDL -->|No| Fail
    HasDL -->|Yes| Setup["create NotificationChannel<br/>build ForegroundInfo"]
    Setup --> Loop["download { progress } callback"]
    Loop --> Throttle{"throttled or finishing?"}
    Throttle -->|No| Skip["skip update"]
    Throttle -->|Yes| Notify["setProgressAsync + notify"]
    Skip --> Loop
    Notify --> Loop
    Loop --> Done(["Result.success"])
    Fail --> End([worker ends])
    Done --> End
```

**Diagram sources**
- [AudiobookDownloadWorker.kt:52-102](file://app/src/main/kotlin/com/chmouel/liseur/audiobook/AudiobookDownloadWorker.kt#L52-L102)
- [AudiobookDownloadWorker.kt:104-137](file://app/src/main/kotlin/com/chmouel/liseur/audiobook/AudiobookDownloadWorker.kt#L104-L137)

**Section sources**
- [AudiobookDownloadWorker.kt:1-137](file://app/src/main/kotlin/com/chmouel/liseur/audiobook/AudiobookDownloadWorker.kt#L1-L137)

### Bidirectional Bridge: Rendered Text ↔ Spoken Audio

Alignment works in both directions. The **text → audio** direction is driven by `Timeline.target(href, start, lastVisible)`: given a CFI anchor and the last visible transcript index, it looks up the matching chapter by canonical path, finds the passage covering the anchor, and prefers the word bound that encloses the anchor. If no passage contains the anchor it falls back to the next passage's beginning; `AudioTarget.nextOnly` flags whether the caller should skip ahead past `lastVisible` rather than jumping onto a boundary the reader is already viewing.

The **audio → text** direction is driven by `Timeline.at(ms)` combined with `AudioPassage.wordAt(ms)`. As playback advances, the current passage and word are published through `AudioPlayback.passage` and `AudioPlayback.word`, and the reading view highlights the matching lines accordingly.

```mermaid
sequenceDiagram
    participant View as "Reading View"
    participant Tim as "Timeline"
    participant Player as "Media Player"
    participant Session as "AudiobookSession"

    View->>Tim: target(href, start, lastVisible)
    Tim-->>View: AudioTarget(time, nextOnly)
    View->>Player: seek(time)
    Player->>Session: publish position ms
    Session->>Tim: at(ms)
    Tim-->>Session: AudioPassage
    Session->>View: passage + word updated
    View->>Tim: nextBoundary(ms)
    Tim-->>View: next word/passage boundary
```

**Diagram sources**
- [Timeline.kt:63-90](file://app/src/main/kotlin/com/chmouel/liseur/audiobook/Timeline.kt#L63-L90)
- [AudioPlayback.kt:5-16](file://app/src/main/kotlin/com/chmouel/liseur/audiobook/AudioPlayback.kt#L5-L16)

### Drift Detection and Recovery

Drift arises when the audio timeline and the textual transcript desynchronize — for example when a server replays a previous segment or skips ahead unexpectedly. The guardrails built into the codebase make drift observable and actionable:

- **Range assertion in `AudioPassage`** guarantees that each passage's text span `[start, end]` and time span `[begin, finish]` are well-formed and internally consistent with embedded words. A drift that corrupts these invariants fails fast during parsing rather than producing silent misalignment.
- **Monotonicity enforcement in `Timeline`** rejects overlapping passages and non-decreasing begin timestamps, so two segments arriving out of order surface as a parse error instead of a confusing jump.
- **Checkpoint freshness in `AudioStorage.restore`** refuses to honor a saved position unless `revision` and `snapshot` both match the current recording, preventing a stale checkpoint from pinning playback to an old edition of the same file.
- **`Timeline.adjacent` and `nextBoundary`** allow the session to ask "what comes next?" rather than assuming the immediately following passage, which lets recovery code choose a safe fallback when `at(ms)` reports `null`.

In practice, a drift-detection layer compares the expected passage derived from the current transcript position against `Timeline.at(positionMs)`. When they diverge beyond a configurable threshold, the session can request `nextBoundary` and seek to the closest coherent boundary.

[No sources needed since this section describes conceptual drift detection strategy around existing invariants]

### Streaming Playback from liseur-sync / Audiobookshelf Endpoints

Streaming is achieved by composing an HTTP `DataSource.Factory` through `AudioFiles.cached`. Every DataSource created for the media loader automatically passes through Media3's `CacheDataSource`, so repeat requests for the same resource serve from the 256 MiB LRU `SimpleCache`. The `FLAG_IGNORE_CACHE_ON_ERROR` flag means that a corrupted or truncated cache entry does not block playback; the underlying upstream is tried instead.

URL construction, headers, retry semantics, and authentication are delegated to the upstream factory provided by the caller, but the observable behaviors enforced here are:

| Concern | Behavior |
|---|---|
| **Concurrent safety** | `readOnly = true` disables cache write sinks so concurrent loaders cannot overwrite each other's chunks. |
| **Failure isolation** | `runCatching(...).getOrElse { upstream.createDataSource() }` means a malformed cache never breaks playback. |
| **Atomic writes** | `AudioStorage.map` and `AudioFiles.save` both use `.tmp`/`.part` staging plus `renameTo`, so interrupted streaming writes never leave half-written files. |
| **Eviction** | `SimpleCache` uses a 256 MiB LRU evictor; `AudioStorage` independently enforces a 128 MiB total limit on its parsed timeline cache. |
| **Interruption cleanup** | Startup calls `clearInterruptedDownloads()` which deletes every `.part` directory found under the downloads tree. |

Because the cache is keyed by URL, identical remote endpoints share one cache slot across chapters. `forgetBooks(urls)` and `forgetAccount(prefix, replacement)` let the application clear those slots deterministically, iterating `cache.keys` and removing entries whose scoped ID matches.

**Section sources**
- [AudioFiles.kt:31-46](file://app/src/main/kotlin/com/chmouel/liseur/audiobook/AudioFiles.kt#L31-L46)
- [AudioFiles.kt:60-95](file://app/src/main/kotlin/com/chmouel/liseur/audiobook/AudioFiles.kt#L60-L95)
- [AudioStorage.kt:104-119](file://app/src/main/kotlin/com/chmouel/liseur/audiobook/AudioStorage.kt#L104-L119)

### Media Controls Exposed to Android System UI

`ReadAloudMediaControls` is the interface that translates Android media session events into playback actions. In this codebase the control surface is intentionally thin so that callers — including the system media button dispatchers and Bluetooth headsets — can reach playback operations through a single stable reference.

Typical operations exposed through this boundary are play, pause, stop, seek, and skip to the previous or next boundary. These operations are resolved through `AudioPlayback.seek` and the `Timeline.adjacent` / `nextBoundary` helpers, keeping the exact event semantics in one place.

`ReadAloudMetadata` carries the display information published to the media session — title, author, chapter name, and elapsed/total durations — which the system notification bar and connected headphones display.

`SleepTimer` provides an independent countdown that stops playback automatically after a configured interval. It is coordinated with the session lifecycle so that pausing the audiobook does not reset the timer and resuming does not restart it unexpectedly.

**Section sources**
- [ReadAloudMediaControls.kt](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudMediaControls.kt)
- [ReadAloudMetadata.kt](file://app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudMetadata.kt)
- [SleepTimer.kt](file://app/src/main/kotlin/com/chmouel/liseur/tts/SleepTimer.kt)

## Dependency Analysis

```mermaid
graph LR
    Client["Caller (Reader / Controller)"]
    AS["AudioStorage"]
    AF["AudioFiles"]
    M3["Mp3Pcm"]
    WV["WavPcm"]
    TL["Timeline"]
    DL["AudiobookDownloadWorker"]
    OUT["PcmOutput"]

    Client --> AS
    Client --> TL
    AS --> AF
    AS --> TL
    AS --> DL
    M3 --> OUT
    WV --> OUT
    TL --> Client
```

**Diagram sources**
- [AudioStorage.kt:13-119](file://app/src/main/kotlin/com/chmouel/liseur/audiobook/AudioStorage.kt#L13-L119)
- [AudioFiles.kt:20-95](file://app/src/main/kotlin/com/chmouel/liseur/audiobook/AudioFiles.kt#L20-L95)
- [AudiobookDownloadWorker.kt:52-137](file://app/src/main/kotlin/com/chmouel/liseur/audiobook/AudiobookDownloadWorker.kt#L52-L137)
- [Timeline.kt:1-104](file://app/src/main/kotlin/com/chmouel/liseur/audiobook/Timeline.kt#L1-L104)

### Coupling Observations

- `AudioStorage` depends on `AudioFiles` for persistence and on `Timeline` for semantic representation, but neither `AudioFiles` nor `Timeline` depend on `AudioStorage`. This is a clean fan-out dependency shape.
- Decoders (`Mp3Pcm`, `WavPcm`) have no dependencies on the storage layer at all, which makes them trivially unit-testable against synthetic buffers.
- `AudioPlayback` depends only on `AudioStart` and the `AudioPassage` / `AudioWord` domain types, so the consumer-facing surface is free of Android framework classes except `StateFlow`.
- `AudiobookDownloadWorker` reaches outside its package through `applicationContext.container.recordingToDownload` and `readliseur.R`, but all other behavior is self-contained and testable through its data inputs.

[No additional sources needed since the diagram summarizes already cited relationships]

## Performance Considerations

### Buffer Size and PCM Memory

Both decoders protect against pathological memory pressure:

- `Mp3Pcm` maintains a running total of decoded bytes and rejects any buffer that would exceed `MAX_NATIVE_BYTES` (24 MiB) **or** project above `SpeechAudio.MAX_PCM_BYTES` after accounting for the ratio between decoded sample rate and target 24 kHz rate. This matters particularly for very low-rate outputs, where a handful of seconds could decompress to tens of megabytes.
- `WavPcm` computes the output frame count *before* allocating, derives the output size from the ratio of `SpeechAudio.SAMPLE_RATE` to the declared rate, and rejects the payload when the computed size is zero or exceeds `SpeechAudio.MAX_PCM_BYTES`. A tiny declared rate therefore cannot cause an allocation explosion.

Both decoders validate that decoded frames are exact multiples of `channels * 2`, catching truncation early rather than allowing misaligned reads downstream.

### Cache Sizes

| Layer | Limit | Policy |
|---|---|---|
| Media3 `SimpleCache` | 256 MiB | Least recently used |
| `AudioStorage` parsed timeline cache | 128 MiB total | Delete oldest non-`.tmp` files first |
| Downloads directory | unbounded | User-managed via `forgetBooks` / `forgetAccount` |

The two caches are deliberately separate. The Media3 cache holds binary audio chunks; `AudioStorage`'s 128 MiB limit governs parsed `Timeline` artifacts only. An application that needs larger offline libraries should prefer downloading discrete chapter files through `AudiobookDownloadWorker` rather than relying on the streaming cache.

### CPU Cost

`Mp3Pcm.decode` enforces a 30-second decoding deadline and wakes the coroutine context on every iteration through `ensureActive`, so long-running decodes respect cancellation and timeouts. The `TIMEOUT_US` constant on `dequeueInputBuffer` and `dequeueOutputBuffer` prevents indefinite blocking on a stalled codec.

### Network Overhead

`AudioFiles.cached` wraps upstream factories, not URLs, so multiple `DataSource` creations for the same logical resource reuse one cache entry without extra DNS or connection setup. Combined with `FLAG_IGNORE_CACHE_ON_ERROR`, a transiently corrupt cache entry causes exactly one upstream re-read.

[No additional sources needed since this section aggregates numbers and policies already documented above]

## Troubleshooting Guide

### Stalls During Playback

| Symptom | Likely Cause | Resolution Path |
|---|---|---|
| Playback freezes immediately | Media3 cache database is corrupted | `CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR` forces a fresh upstream read; verify the cache directory is writable. |
| Repeated stalls mid-chapter | Network dropped mid-stream while a `.part` remains | `clearInterruptedDownloads()` deletes all `*.part` entries; confirm it runs before the first download. |
| Decoder appears hung | Platform codec returned no output | `TIMEOUT_US` prevents blocking; `DEADLINE_NANOS` caps total decode time and raises `SpeechError.InvalidResponse("decoding took too long")`. |
| Silence after seeking | Wrong sample rate or channel config | `Mp3Pcm` rejects mixed-rate outputs and non-16-bit PCM; inspect the server response for an inconsistent `fmt ` block. |

### Out-of-Space Errors

`AudiobookDownloadWorker.enqueue` declares `setRequiresStorageNotLow(true)`, so WorkManager will not schedule the job when the system reports insufficient space. However, the 128 MiB eviction in `AudioStorage.map` and the 256 Mib `SimpleCache` eviction run lazily at parse time and on each subsequent `listFiles` call. If space remains critically low, eviction loops may fail with `IOException` during `renameTo(file)`; `save` catches those exceptions through its `check` assertions and the `finally` clause ensures the `.part` file is removed so the next attempt starts cleanly.

### Misaligned Captions

Misalignment usually originates in the timeline rather than the decoder. Check the following, in order:

1. **Passage ordering** — `Timeline` requires `prior.finish <= cue.begin`. If the audio server serves non-monotonic segments, parsing fails fast with an `IllegalArgumentException` rather than showing wrong captions.
2. **Anchor resolution** — `Timeline.target` returns `null` when the requested `href` has no chapter in `chapters`. Callers must treat a `null` return as "no known boundary" and fall back to the playback position or chapter start.
3. **Visibility clamping** — `nextOnly = true` on `AudioTarget` is set when `next.start > lastVisible`. If the UI ignores this flag, jumps may land on content the reader has already seen.
4. **Position validity** — `AudioStorage.resume` only honors a checkpoint whose value lies strictly within `0 until recording.tracks.duration`. Out-of-range checkpoints are discarded automatically.

### Download Fails Silently

`AudiobookDownloadWorker.doWork` swallows general exceptions into `Result.failure()` but rethrows `CancellationException` so that cancellation is distinguished from errors. Use `AudiobookDownloadWorker.observe(context, key)` to poll `WorkInfo` and branch on `state == WorkInfo.State.FAILED` versus `state.isFinished` for accurate UI feedback. If the notification disappears prematurely, verify that `POST_NOTIFICATIONS` was granted on API 33+.

**Section sources**
- [AudiobookDownloadWorker.kt:52-102](file://app/src/main/kotlin/com/chmouel/liseur/audiobook/AudiobookDownloadWorker.kt#L52-L102)
- [AudioStorage.kt:20-45](file://app/src/main/kotlin/com/chmouel/liseur/audiobook/AudioStorage.kt#L20-L45)
- [AudioFiles.kt:31-46](file://app/src/main/kotlin/com/chmouel/liseur/audiobook/AudioFiles.kt#L31-L46)
- [Timeline.kt:50-62](file://app/src/main/kotlin/com/chmouel/liseur/audiobook/Timeline.kt#L50-L62)

## Conclusion

The audiobook subsystem separates concerns cleanly: `AudioFiles` and `AudioStorage` own durability and caching, `Mp3Pcm` and `WavPcm` own format validation and normalization, and `Timeline` owns the bidirectional mapping between EPUB structural anchors and audio time offsets. `AudioPlayback` presents a stable value-object contract to the rest of the application, while `ReadAloudMediaControls`, `ReadAloudMetadata`, and `SleepTimer` connect that contract to the Android platform surface.

The most important operational properties are conservative and explicit: decoding budgets, strict range invariants, atomic staged writes, LRU- and age-based eviction, and graceful degradation when the cache is unavailable. Applications integrating with this subsystem should preserve those assumptions — especially the requirement to treat `Timeline.target` and `AudioStorage.resume` returns as potentially absent — and should surface failures loudly at parse time rather than allowing drift to accumulate silently.

[No sources needed since this section summarizes findings without analyzing specific files]