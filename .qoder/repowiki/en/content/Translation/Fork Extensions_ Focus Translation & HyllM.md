# Fork Extensions: Focus Translation & HyllM

<cite>
**Referenced Files in This Document**
- [focus-translation.md](file://docs/fork/focus-translation.md)
- [hyllm.md](file://docs/fork/hyllm.md)
- [MY_CHANGES.md](file://MY_CHANGES.md)
- [AppContainer.kt](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt)
- [TranslationPresence.kt](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/TranslationPresence.kt)
- [MoxhiReaderHooks.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiReaderHooks.kt)
</cite>

## Table of Contents

1. [Introduction](#introduction)
2. [Fork Extension Model](#fork-extension-model)
3. [Project Structure for the Two Features](#project-structure-for-the-two-features)
4. [Focus Translation Architecture](#focus-translation-architecture)
5. [Focus Translation Flow](#focus-translation-flow)
6. [Follow-Read-Aloud Mode](#follow-read-aloud-mode)
7. [Text Measurement and Rendering Fixes](#text-measurement-and-rendering-fixes)
8. [HyllM Translator Contract](#hyllm-translator-contract)
9. [Pre-Translation Planner Wiring](#pre-translation-planner-wiring)
10. [Contrast with MoxhiMT, `foss`, and `play`](#contrast-with-moxhimt-foss-and-play)
11. [Configuration Examples](#configuration-examples)
12. [Troubleshooting Guide](#troubleshooting-guide)
13. [Merge and Compatibility Advice](#merge-and-compatibility-advice)
14. [Conclusion](#conclusion)

## Introduction

This document explains two fork-added translation behaviors documented under `docs/fork/`:

1. **Focus translation** — reading only the currently visible sentence through the page translation service while keeping the original EPUB locator so page synchronization, progress tracking, and exit behavior remain correct.
2. **HyllM integration** — a now-removed local multilingual on-device translator that used llama.cpp through an embedded library, retained only as documentation because it failed under real Android execution.

The repository keeps these changes small and reversible. Every change is described in `docs/fork/<feature>.md` and marked by a matching entry and hook table in `MY_CHANGES.md`. The upstream code is not refactored; the fork adds minimal extension points marked `Fork hook` or documented as fork-specific behavior.

## Fork Extension Model

The fork follows explicit rules rather than broad rewriting:

| Rule | Meaning |
|---|---|
| New feature module | Keep implementation in its own package and expose toggles instead of editing shared logic. |
| Minimal coupling | Only add the smallest connection point into upstream code so the feature can be removed without breaking baseline behavior. |
| Disabled = upstream | Turning off the feature must reproduce normal operation. |
| One change per update | Each update makes one small, explainable change so upstream commits stay mergeable. |
| Per-feature file | Technical details live in `docs/fork/<name>.md`; `MY_CHANGES.md` stays short. |
| Release identity | The fork uses a fixed application ID, namespace, display name, and private signing key. |

The focus translation and hyllm features both respect this model: they add new source files, small overloads or fields where necessary, and removal instructions that restore the original call graph.

## Project Structure for the Two Features

```mermaid
graph TB
    User["Reader User"] --> ReaderScreen["ReaderScreen.kt"]
    ReaderScreen --> ViewModel["ReaderViewModel.kt"]
    ViewModel --> Activity["ReaderActivity.kt"]
    ViewModel --> Controller["FocusReadingController.kt"]

    SubGraph["Focus Translation Feature"]
        PageTranslator["PageFocusTranslator.kt<br/>FocusSentenceTranslator"]
        SentenceSource["FocusSentenceSource.kt<br/>PlainFocusSource / TranslatedFocusSource"]
        ReadAloud["FocusReadAloud.kt"]

    SubGraph2["Translation Pipeline"]
        PageTranslation["PageTranslation.kt"]
        SentenceTranslate["SentenceTranslations.kt"]
        Service["Active SentenceTranslator"]

    Cursor["FocusReadingCursor"] --> Controller
    Cursor --> SentenceSource
    PageTranslator --> SentenceTranslate
    SentenceTranslate --> Service
    Controller --> Cursor
    ViewModel --> Controller
    Controller --> ReadAloud
    PageTranslation --> SentenceTranslate
    ReaderScreen --> PageTranslation
```

**Diagram sources**
- [AppContainer.kt:240-370](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L240-L370)
- [TranslationPresence.kt:1-35](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/TranslationPresence.kt#L1-L35)
- [MoxhiReaderHooks.kt:1-125](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiReaderHooks.kt#L1-L125)

## Focus Translation Architecture

Focus translation does not replace the base reader cursor. Instead, it wraps the existing `FocusReadingCursor` behind `FocusSentenceSource`. The base cursor still returns original sentences with original locators; `PageFocusTranslator` asks the running page translation to return the text that should be displayed for that sentence.

### Core Types

| Type | Responsibility |
|---|---|
| `FocusDisplayText` | Returned text plus the optional original line length used for bilingual color alignment. |
| `FocusSentenceTranslator` | Public fork contract exposing bilingual mode and `display(original, locator)` with no assumptions about how the translation is produced. |
| `PageFocusTranslator` | Delegates to `SentenceTranslations.resolve(sentence, null)` using the active translator's cache, model, service, and `TextFix` rules. |
| `FocusSentenceSource` | Cursor abstraction for current, next, and previous sentence display text. |
| `PlainFocusSource` | Pass-through wrapper for ordinary focus reading without page translation. |
| `TranslatedFocusSource` | Moves the underlying cursor, pre-displays the first sentence, and translates each step before returning it. |

```mermaid
classDiagram
    class FocusDisplayText {
        +String text
        +Int? originalLength
    }

    class FocusSentenceTranslator {
        +Boolean bilingual
        +suspend display(original, locator) FocusDisplayText
    }

    class PageFocusTranslator {
        -SentenceTranslations translations
        +Boolean bilingual
        +suspend display(original, locator) FocusDisplayText
    }

    class FocusSentenceSource {
        <<interface>>
        +current() FocusSentence?
        +suspend next() FocusSentence?
        +suspend previous() FocusSentence?
    }

    class PlainFocusSource {
        -FocusReadingCursor cursor
        +current() FocusSentence?
        +next() FocusSentence?
        +previous() FocusSentence?
    }

    class TranslatedFocusSource {
        -FocusReadingCursor base
        -FocusSentenceTranslator translator
        -FocusSentence shown
        +open(base, translator) TranslatedFocusSource?
        +current() FocusSentence?
        +next() FocusSentence?
        +previous() FocusSentence?
        -show(sentence) FocusSentence
    }

    class FocusReadingState {
        +String sentence
        +Locator locator
        +Boolean autoAdvance
        +Boolean playing
        +Int wpm
        +Boolean atEnd
        +Boolean followingReadAloud
        +Int? originalLength
    }

    PageFocusTranslator ..|> FocusSentenceTranslator
    PlainFocusSource ..|> FocusSentenceSource
    TranslatedFocusSource ..|> FocusSentenceSource
    TranslatedFocusSource --> FocusReadingCursor : "moves"
    TranslatedFocusSource --> PageFocusTranslator : "asks"
    FocusReadingController --> FocusSentenceSource : "holds one"
```

### Coupling to Focus Reading

`FocusReadingController.start` remains compatible with upstream behavior through three decisions:

1. `cursor` is declared as `FocusSentenceSource`, allowing both plain and translated behavior.
2. When the caller passes a non-null `FocusSentenceTranslator`, the controller opens `TranslatedFocusSource`; otherwise it uses `PlainFocusSource`.
3. `step`, timer loop, `play`, `pause`, `setAutoAdvance`, and `setWpm` work against the same state shape, so UI code does not need two control paths unless it implements follow mode.

The controller preserves the invariant that `FocusReadingState.locator` always comes from the EPUB original. This is what keeps page swapping, `TranslatedPages.isShowing`, progress persistence, and exit selection consistent.

## Focus Translation Flow

When the page has been translated and Focus Reading is opened, the chain is:

```mermaid
sequenceDiagram
    participant UI as "ReaderScreen"
    participant VM as "ReaderViewModel"
    participant ACT as "ReaderActivity"
    participant CTRL as "FocusReadingController"
    participant CUR as "FocusReadingCursor"
    participant SRC as "TranslatedFocusSource"
    participant TR as "PageFocusTranslator"
    participant SENT as "SentenceTranslations"
    participant Svc as "Active Translator"

    UI->>VM: startTranslated(locator, PageFocusTranslator)
    VM->>CTRL: start(publication, locator, translator)
    CTRL->>CUR: open(startLocator)
    CUR-->>CTRL: FocusSentence
    CTRL->>SRC: open(cursor, translator)
    SRC->>TR: display(firstSentence.text, locator)
    TR->>SENT: resolve(sentenceAt(trimmed), null)
    SENT->>Svc: translate(sentence, context, identity, book)
    Svc-->>SENT: Translated
    SENT-->>TR: translation or fallback
    TR-->>SRC: original or bilingual lines
    SRC-->>CTRL: FocusSentence with display text
    CTRL-->>UI: FocusReadingState with original locator
    Note over UI,CTRL: Auto-advance and step use the wrapped source; locator never changes to translated text
```

### On-Demand Translation

Only the current or requested sentence is translated. Translation happens when:

- `TranslatedFocusSource.open` translates the initial sentence.
- `next()` advances the underlying cursor and displays the result.
- `previous()` moves back and redisplay the previous sentence.

A missing, empty, or failing translation returns the trimmed original text instead of stopping Focus Reading. Cancellation is rethrown because coroutine cancellation is user-controlled shutdown, not a normal failure.

Bilingual output joins the trimmed original and translated string with a newline and records `originalLength` when both sides differ. If the service did not actually produce a different translation, the display falls back to the single-line original.

### Integration with Page Translation Pause

A crucial safety measure is added inside `PageTranslation.walk`:

- `forkPaused` becomes true when Focus Reading opens.
- `PageTranslation` pauses the walk and waits on `wake.receive()` instead of translating pages while Focus Reading also calls `SentenceTranslations.resolve`.
- Closing Focus Reading clears `forkPaused` and signals the channel so the page walk continues.

This prevents two consumers from driving translation timing for the same `SentenceTranslations` run at once.

```mermaid
flowchart TD
    Start(["Focus Reading opens"]) --> Open["Open locator and wrap cursor"]
    Open --> Display["Display first translated sentence"]
    Display --> Wait{"User steps,<br/>auto-advances,<br/>or exits?"}
    Wait -->|Step next| Next["Move base cursor"]
    Next --> Translate["Ask PageFocusTranslator.display"]
    Translate --> Fallback{"Translation usable?"}
    Fallback -->|No| ShowOriginal["Show original sentence"]
    Fallback -->|Yes| ShowLines["Show original plus translation<br/>when bilingual"]
    ShowOriginal --> Wait
    ShowLines --> Wait
    Wait -->|Exit| Close["Release cursor and pause signal"]
    Close --> Resume["Resume PageTranslation.walk"]
    Resume --> End(["Page translation continues"])
```

## Follow-Read-Aloud Mode

Follow mode is separate from ordinary focus translation. It lets Focus Reading mirror the sentence selected by Read aloud, including translated read-aloud, without losing audio playback.

| Aspect | Behavior |
|---|---|
| Entry | Opening Focus Reading while `listening != null` calls `startFollowingReadAloud` instead of starting normal focus navigation. |
| Source of display text | `focusReadAloudText` plus bilingual joining when the active translator requires it. |
| Movement | No cursor movement or WPM-driven stepping. Navigation buttons call Read aloud's `skipBackward`, `skipForward`, `pause`, and `resume`. |
| State | `followingReadAloud` blocks auto-advance, play/pause, step, and timer-driven updates. |
| Exit | Exits Focus Reading but does not stop Read aloud. |
| Page sync | Effect that would resync the reader during follow is skipped because Read aloud already moves the page. |

```mermaid
stateDiagram-v2
    [*] --> Idle
    Idle --> Following : "Open Focus Reading while listening"
    Following --> Updating : "Read aloud sentence, locator, or playing state changes"
    Updating --> Following : "Next utterance"
    Following --> Paused : "User pauses Read aloud"
    Paused --> Following : "Resume Read aloud"
    Following --> Idle : "Stop Focus Reading"
    Paused --> Idle : "Stop Focus Reading"
    Idle --> Idle : "Normal auto-advance focus mode"
```

## Text Measurement and Rendering Fixes

Long or bilingual Focus sentences previously exceeded the overlay height because vertical padding was large and font reduction used fixed thresholds. The fix uses `TextMeasurer` inside `BoxWithConstraints`:

1. Measure text against maximum width (`min(screen, 640.dp)`) minus HUD and padding.
2. Choose the largest base size that fits vertically, decreasing by `0.5sp` until the minimum floor of `12sp`.
3. If even `12sp` does not fit, keep scrolling behavior.
4. Reduce default vertical padding to `40.dp` when HUD is hidden and horizontal padding to `24.dp`.

The corresponding test checks that measurement picks the largest fitting size, decreases by `0.5sp`, and stops at `12sp`.

## HyllM Translator Contract

The hyllm feature documented in `docs/fork/hyllm.md` was removed from the application after testing revealed that ~1.8B local model translation reached roughly six characters per second on MediaTek hardware. The documentation remains as a postmortem.

### Original Design Intent

HyllM aimed to provide:

- A second on-device translation path.
- Support for many target languages beyond Chinese-to-Vietnamese.
- Offline text that never leaves the device.
- A GGUF model downloaded once and held in app process memory.

### Why the Original Process Approach Failed

The attempt to download and exec `llama-server` failed under Android SELinux restrictions, producing permission-denied errors on Android 10+ devices with strict policies such as ColorOS. Binary execution from app-writable data was blocked even when the file appeared readable and executable.

### Embedded Library Design

The replacement design loaded llama.cpp libraries already packaged as `.so` files and ran inference inside the app process through llama-bro. The only runtime download was the ~1.35 GB model file, which was verified by SHA-256 before replacing older versions.

### Contract Elements That Differed From Upstream Translation

Even though hyllm itself is removed, its intended contract illustrates a complete extension of the translation layer:

| Element | HyllM intent | Baseline difference |
|---|---|---|
| Model lifecycle | Load GGUF into app process and hold until explicitly unloaded. | MoxhiMT already manages ONNX models; network services manage HTTP sessions. |
| Capability reporting | Required download reported as `NeedsDownload`; configured once SHA matched. | Other services may depend on API keys, server capabilities, or language availability. |
| Context handling | Stateless `chat` per sentence with recommended sampling parameters. | Upstream translators may use previous-sentence context, book facts, batch requests, or protocol retries. |
| Prompts | Built per target language, including a special xianxia style for Vietnamese. | MoxhiMT prompts are model-oriented and much smaller. |
| Settings surface | Download status, progress button, unload button, and delete model. | Most other translators expose provider, language, and model rows. |

#### Request Model Compared With MoxhiMT

| Concern | HyllM | MoxhiMT |
|---|---|---|
| Execution | llama.cpp via embedded library in app process. | ONNX runner in app process. |
| Primary payload | GGUF model. | ONNX model set. |
| Language support | Multilingual targets chosen in prompt. | Primarily Chinese to Vietnamese. |
| Timing issue | Too slow on tested mobile chip. | Validated and actively used. |
| License | Apache-2.0 model, MIT llama.cpp, Apache-2.0 llama-bro. | Defined separately in the MoxhiMT documentation. |
| Status | Removed 12/2026 after performance testing. | In use. |

## Pre-Translation Planner Wiring

The Pre-Translation Planner (MyPreTranslate) builds cached sentence sets for the whole book and for the companion's chapter recaps. Both caches receive the same helper used to decide whether an address is worth keeping:

- The whole-book cache is built by `SavedTranslationsCacheFactory`, passing `present = com.chmouel.liseur.mywebnovel.translationPresentUrls(context, database.bookDao())`.
- The companion cache is built by `companionStoreOpening`, passing the identical `present = com.chmouel.liseur.mywebnovel.translationPresentUrls(context, database.bookDao())`.

The inline closure that used to detect EPUB presence was replaced by the named lambda defined in `com.chmouel.liseur.mywebnovel.TranslationPresence.kt`. That function is internal to the `mywebnovel` package and is reused directly by `AppContainer` rather than being repeated in two anonymous closures.

`translationPresentUrls(context, books)` works as follows:

1. Ask `BookDao.presentUrls(urls)` for addresses already present on a shelf.
2. For every requested address absent from the shelved set, check whether its absolute path matches a web-novel EPUB under `context.filesDir` + `WebNovel.EPUB_DIR`.
3. Run the per-file disk check on `Dispatchers.IO`.
4. Return the union of shelved and still-existing web-novel addresses.

The consequence is that unshelved web novels retain their cached sentences across runs even when the EPUB is not installed into the main library. The caller receives the filtered list back into `sessionFallbackCaches`, keyed by `bookUrl`, and then calls `notifyCacheCleared()` whenever a clean sweep occurs so listeners drop expired entries.

```mermaid
flowchart LR
    Caller["AppContainer<br/>SavedTranslationsCacheFactory / companionStoreOpening"] --> Helper["mywebnovel.translationPresentUrls(context, database.bookDao())"]
    Helper --> Shelves["BookDao.presentUrls(urls)<br/>shelf-backed addresses"]
    Helper --> Disk["File.stat(path) under WebNovel.EPUB_DIR"]
    Shelves --> Merge["+"]
    Disk --> Merge
    Merge --> Result["sessionFallbackCaches by bookUrl"]
    Result --> Notify["notifyCacheCleared()"]
```

**Section sources**
- [AppContainer.kt:240-370](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L240-L370)
- [TranslationPresence.kt:1-35](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/TranslationPresence.kt#L1-L35)

## Contrast with MoxhiMT, `foss`, and `play`

### MoxhiMT vs HyllM

| Dimension | MoxhiMT | HyllM |
|---|---|---|
| Domain | Mostly Chinese-to-Vietnamese. | General multilingual target selection. |
| Size | Models up to ~234 MB. | ~1.35 GB model plus native engine. |
| Runtime | ONNX device translator. | Embedded llama.cpp library. |
| Download cost | Low enough for typical mobile testing. | Heavy enough to require charging and longer transfer time. |
| Performance outcome | Accepted and expanded with vocabulary, polishing, speed test, bilingual, and multi-model comparison. | Removed after reaching ~6 tok/s on MediaTek. |
| Current status | Active. | Documentation only. |

### Fork vs `foss` vs `play`

| Path | Purpose | Translation relevance |
|---|---|---|
| `main` | Base upstream-compatible code maintained together with fork additions. | Defines shared translation interfaces, caching, walking, and state. |
| `foss` | Non-Play distribution variant. | Contains its own `TranslateFeatureFactory` entry point. Removing hyllm removes one import and one factory registration here. |
| `play` | Google Play variant. | Contains its own `TranslateFeatureFactory` and Play-specific translation services. Adding or removing providers means touching both factories symmetrically. |

Because hyllm registered itself through both `src/foss/.../TranslateFeatureFactory` and `src/play/.../TranslateFeatureFactory`, removing it required matching those registration rows. This matches the general rule: changes touching translation discovery appear in exactly two factories plus strings.

For focus translation, the contrast is cleaner: the main branch gains nullable overloads and a `forkPaused` field guarded by fork comments, while the rest of the translation system keeps its interface unchanged.

MoxhiMT extends this wiring further. `rememberLatestTranslationSettings()` combines bilingual toggle, italic-dialogue toggle, selected model, context window, terms revision, Qt settings revision, text-fix revision, and cache-clear revision into a single `PageTranslationSettingsSnapshot`, and `MoxhiRetranslatePageEffect` reruns an active page translation when applied settings diverge from the latest live values. That composable is kept out of `ReaderScreen` so the screen stays under the JVM's 64 KB method limit, matching the broader extension principle of moving heavy composition into isolated packages.

## Configuration Examples

### Enabling Focus Translation Through Reader Settings

Focus translation is not enabled by a standalone setting toggle. It activates when these conditions match:

1. The book page is translated.
2. `pageTranslation` is available.
3. The reader offers Focus Reading (reflowable content).
4. The user opens Focus Reading from the current selector.
5. The screen detects that the selected passage is within the translated region.
6. The view model forwards `Locator` plus `PageFocusTranslator(run.translations)`.

Once opened, the reader sets `forkPaused(true)` for the active `PageTranslation` instance and clears it when Focus Reading exits. Bilingual display depends on `pageTranslation.translator.bilingual`, so users switch bilingual behavior through the active translation service configuration rather than through the Focus Reading menu.

The minimum practical verification sequence is:

- Enable page translation for the book.
- Confirm some sentences have translations.
- Open Focus Reading from the translated page.
- Verify current sentence shows translation, not blank text.
- Step forward and backward.
- Toggle bilingual if supported by the service.
- Exit Focus Reading and confirm the page translation resumes.

### Configuring a HyllM Translator Through Settings Rows

HyllM settings rows were intended to show:

- Whether the model is installed and ready.
- A download row with megabyte progress.
- An unload action freeing RAM.
- A model-delete action.

After removal, the equivalent modern approach is:

1. Use the existing translation setup UI.
2. Select an available provider.
3. Configure model, source, target, and caching as required by that provider.
4. Verify capability before requesting translation.

For the remaining device-native path, MoxhiMT provides working model selection directly through translation settings: multiple models, independent install/delete, and cache clearing when switching models.

### Pre-Translation Planner Verification

To confirm that web-novel caches remain reachable after the planner refactor:

1. Build a book whose EPUB lives in the web-novel directory without adding it to the shelf.
2. Translate at least one page so a cache row exists.
3. Reload the app and verify `translationPresentUrls` still reports the address as present.
4. Verify both the whole-book and companion caches use the same helper instead of repeating EPUB detection inline.

## Troubleshooting Guide

### Focus Translation Produces Blank Lines

A blank Focus line usually means the translation request returned empty or the renderer cannot find the sentence boundary. Check:

| Condition | Cause | Resolution |
|---|---|---|
| Translation succeeded but is empty | Cache returned an empty translation. | Treat empty response as original. |
| Renderer lacks sentence boundaries | `SpeechKey.sentenceAt` relies on locator-aligned sentence information. | Ensure page translation has produced the current sentence and focus started from a valid locator. |
| Bilingual join shows only one line | Original equals returned translation. | Fall back to original text without adding an extra newline. |
| Page translation is paused | `forkPaused` holds the walker while Focus Reading is open. | Expected; close Focus Reading to resume. |
| Underlying cursor returns null | Locator has no match. | `start` returns false and focus does not open. |

The safest assumption is that Focus Reading should never lose the original sentence. A failed or empty translation falls back to `trimmed(original)`.

### HyllM Misconfiguration

Although hyllm was removed, its documentation records three recurring misconfigurations worth remembering:

| Problem | Likely cause | Corrective action |
|---|---|---|
| App cannot load model immediately | Native binaries were tried under SELinux restrictions. | Use embedded library with `.so` bundled in APK. |
| Download finishes but installation fails | SHA mismatch or old file left on disk. | Verify destination, checksum, atomic staging, and metadata file before replacing the model. |
| Inference crashes or runs too slowly | Hardware does not support expected GPU path. | Avoid Vulkan/OpenCL/Hexagon optimization unless device vendor confirmed support; prefer CPU-thread tuning validated on target hardware. |
| Provider reports `NeedsDownload` | Model directory or metadata incomplete. | Treat download as mandatory prerequisite before configuring the service. |

### MyPreTranslate Cache Not Reusing Unshelved EPUBs

| Symptom | Likely cause | Corrective action |
|---|---|---|
| Cached sentences vanish after restart for web novels | EPUB detection moved out of an inline closure. | Ensure `mywebnovel.translationPresentUrls(context, database.bookDao())` is passed for both caches in `AppContainer`. |
| Companion cache misses a book still on disk | Missing `file` scheme or path outside `WebNovel.EPUB_DIR`. | Check that addresses use `file://` URIs and that the directory prefix matches the value exported by the web novel feature. |
| Plausible slowdown on startup | Per-address `File.stat` executes for every missing shelf URL. | Accept the `Dispatchers.IO` cost; avoid calling the helper with excessively large URL lists in tight loops. |

### Compatibility Pitfalls When Merging Upstream Commits

| Risk | Where to check | Fix |
|---|---|---|
| Focus cursor type changed | `FocusReadingController` cursor field and all callers. | Preserve the `FocusSentenceSource` indirection; do not hardcode `FocusReadingCursor`. |
| `focusReadingFromHere` signature changes | `ReaderScreen` and `ReaderFocusReadingActions`. | Update overload only where needed; keep traditional focus behavior intact. |
| Page translation run replaced by new instance | `ReaderScreen` composition around `pageTranslationStarts`. | Keep passing the same `run` to Focus translation and HUD. |
| Walk loop gains new early exit | `PageTranslation.walk`. | Respect `forkPaused` before advancing. |
| Translation feature list changed | Both `TranslateFeatureFactory` variants. | Add or remove providers symmetrically. |
| Strings gain language keys | All affected `strings.xml` resources. | Remove `hy_*` keys consistently if reverting hyllm. |
| Signing identity conflicts | Build and release notes. | Do not swap keystore properties; verify APK certificate on install. |
| Pre-translate planner wired again inline | `AppContainer` saved-translation construction sites. | Keep using `com.chmouel.liseur.mywebnovel.translationPresentUrls(...)` rather than reimplementing EPUB existence checks at each site. |
| Moxhi settings snapshot loses a key | `rememberLatestTranslationSettings` combine chain | Match the same keys in both `combine` blocks and preserve `distinctUntilChanged`. |

## Merge and Compatibility Advice

To reduce merge friction:

1. Keep focus translation through `FocusSentenceSource` so upstream can receive display text without changing internal cursor types.
2. Keep `startTranslated` nullable so tests and future forks can opt out cleanly.
3. Keep `PageTranslation.forkPaused` narrow: only stop the walk while a fork consumer needs exclusive access to `SentenceTranslations`.
4. Never store translated text in the saved `Locator`. Save original EPUB position.
5. Put every extension into its own package with clear `Fork hook` comments at connection points.
6. Record hooks in `MY_CHANGES.md` so an upstream upgrade review knows exactly which lines may have drifted.
7. Keep `foss` and `play` translations symmetric; changing one side alone causes split builds or missing providers.
8. Remove or preserve entire feature modules atomically rather than leaving unused configuration scattered.
9. Run focus, translation, Play, FOSS unit tests, Lint, and release builds after every meaningful change.
10. Route EPUB-presence helpers through `mywebnovel` so the same lazy IO check serves both the whole-book and companion caches instead of duplicating the logic inline.
11. Move heavy composable chains such as `rememberLatestTranslationSettings` and `MoxhiRetranslatePageEffect` into dedicated files to keep `ReaderScreen` below the 64 KB method-count ceiling.

## Conclusion

Focus translation and hyllm demonstrate opposite outcomes of the same fork strategy:

- Focus translation extends reader focus by wrapping the existing cursor, translating only the visible sentence, preserving the original locator, pausing the page translator, and staying fully reversible.
- HyllM attempted broader device-local translation power, but the real-world throughput on mobile hardware made it unsuitable for continuous reading. Its removal leaves documentation, contracts, and careful dependency tables as evidence rather than compiled engine code.
- MyPreTranslate now centralizes the web-novel EPUB-presence decision in `mywebnovel.translationPresentUrls`, so the same fork-owned helper serves both `AppContainer` cache constructions and the logic stays in one place.
- Moxhi reader hooks demonstrate the preferred pattern: isolate combined settings snapshots and retranslation effects, keep their keys stable, and attach them through clearly documented `Fork hook` comments.

Both features are easiest to maintain when the extension lives in clearly named packages and couples to upstream only through documented, minimal hooks. That design keeps `foss`, `play`, and `main` coherent and makes future upstream merges predictable.