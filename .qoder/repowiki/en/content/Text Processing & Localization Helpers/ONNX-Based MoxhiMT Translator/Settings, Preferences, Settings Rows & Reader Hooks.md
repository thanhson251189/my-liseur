# Settings, Preferences, Settings Rows & Reader Hooks

<cite>
**Referenced Files in This Document **
- [MoxhiPreferences.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiPreferences.kt)
- [MoxhiConfig.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiConfig.kt)
- [MoxhiModelFiles.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFiles.kt)
- [MoxhiReaderHooks.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiReaderHooks.kt)
- [PageTranslationRefresh.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/PageTranslationRefresh.kt)
- [MoxhiSettingsRows.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiSettingsRows.kt)
- [MoxhiModelStore.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelStore.kt)
- [PageTranslationRefreshTest.kt](file://app/src/test/kotlin/com/chmouel/liseur/mymoxhimt/PageTranslationRefreshTest.kt)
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

This document describes the configuration and user-interface integration surface of the MoxhiMT translation subsystem inside the Liseur e-reader application. MoxhiMT is a fork-added, on-device Chinese-to-Vietnamese translator that lets users download small ONNX models, choose between several model sets, and translate reader pages directly from the reading screen without a network request.

The subsystem is split across two conceptual layers:

- A **settings/persistence layer** — `MoxhiPreferences` holds the user's switches (model choice, context window toggle, glossary flags, display flags) in a private `SharedPreferences` file named `mymoxhimt`, so these values never leak into the upstream settings store and are not touched by backup or sync of the original app.
- A **runtime schema/validation layer** — `MoxhiConfig` reads the few numbers from each model's `config.json` (`max_length` family, vocabulary size, padding/bos/eos ids), and `MoxhiModelFiles` describes the pinned files for every downloadable model set so that running graphs match exactly what was tested.

A third piece ties the two together at runtime: `MoxhiReaderHooks` observes the latest combination of all switches that affect translation output, and cooperates with `PageTranslationRefresh` (which owns `TranslationSettingsTracker`) so that translations are invalidated and re-rendered only when something genuinely relevant changed — page visible state, provider change, or saved translations cleared.

The navigation path into this surface is *Cài đặt › hàng MoxhiMT* (Settings › MoxhiMT row), where `MoxhiSettingsRows` renders the model picker, download controls, benchmark dialog, and the individual preference rows.

## Project Structure

The MoxhiMT subsystem lives under `com.chmouel.liseur.mymoxhimt`. The relevant files and their responsibilities are summarized below.

```mermaid
graph TB
    subgraph "Persistence"
        Prefs["MoxhiPreferences<br/>SharedPreferences 'mymoxhimt'"]
        Store["MoxhiModelStore<br/>per-model-set download cache"]
    end
    subgraph "Schema"
        Config["MoxhiConfig<br/>config.json shape"]
        Files["MoxhiModelFiles<br/>pinned file list + enums"]
    end
    subgraph "Runtime"
        Refresh["PageTranslationRefresh<br/>refresh contract"]
        Hooks["MoxhiReaderHooks<br/>reader hooks"]
        Rows["MoxhiSettingsRows<br/>UI rows"]
        Service["MoxhiTranslationService<br/>(external dependency)"]
    end
    Rows --> Service
    Rows --> Prefs
    Hooksvalue --> Refresh
    Refresh --> Config
    Refresh --> Files
    Service --> Store
```

**Diagram sources **
- [MoxhiPreferences.kt:1-151](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiPreferences.kt#L1-L151)
- [MoxhiModelFiles.kt:1-216](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFiles.kt#L1-L216)
- [PageTranslationRefresh.kt:1-151](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/PageTranslationRefresh.kt#L1-L151)
- [MoxhiReaderHooks.kt:1-125](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiReaderHooks.kt#L1-L125)
- [MoxhiSettingsRows.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiSettingsRows.kt#L1-L200)

**Section sources**
- [MoxhiPreferences.kt:1-151](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiPreferences.kt#L1-L151)
- [MoxhiModelFiles.kt:1-216](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFiles.kt#L1-L216)
- [PageTranslationRefresh.kt:1-151](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/PageTranslationRefresh.kt#L1-L151)
- [MoxhiReaderHooks.kt:1-125](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiReaderHooks.kt#L1-L125)
- [MoxhiSettingsRows.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiSettingsRows.kt#L1-L200)

## Core Components

The following components form the configuration and UI integration surface. Each one is described in detail later in this document.

| Component | Role | Key Members |
| --- | --- | --- |
| `MoxhiPreferences` | Per-switch persistence backed by `SharedPreferences` key `mymoxhimt`, with shared `StateFlow` instances per switch. | `bilingual`, `simplifyReading`, `italicDialogue`, `modelChoice`, `contextWindow`, `terms`, `termsRevision`; setters plus static keys. |
| `MoxhiModelSet` | Enumerated downloadable model set, mapping to folder name, HF repo, revision, beam width, and generation tag. | `MOXHI60`, `MOXHI30`, `HACHIMI30`, `HACHIMI60`. |
| `MoxhiModelFile` / `MoxhiDownloadedVersion` | Describes one pinned file (repo, revision, path, sha256, size) plus the sidecar record stored next to downloaded bytes. | `fileName`, `url`, `isWhole(...)`, `encode()`, `parse(...)`. |
| `MoxhiModelFiles` | Canonical lookup of the files that make up a model set; role-based accessors: `encoderOf`, `decoderOf`, `configOf`, `tokenizerOf`, `trimMetaOf`. | `filesFor(set)`. |
| `MoxhiConfig` | Schema loaded from each model's `config.json`: pad/bos/eos ids, decoder layers/heads, `d_model`, `max_position_embeddings`, vocab size, head dimension. | `fromJson(json)`, `headDim`. |
| `PageTranslationSettingsSnapshot` | Immutable subset of settings/revisions that determine how a translated reader page is rendered or which translations belong on it. | See table below. |
| `TranslationSettingsTracker` | Tracks whether any `TranslationSettingsScreen` is open and the cache-clear revision. | `enterSettings`, `exitSettings`, `notifyCacheCleared`, `isOpen`, `cacheClearRevision`. |
| `PageTranslationRefresh` helpers | Resolve active mode and decide whether to re-translate. | `activePageTranslationMode`, `resolveRetranslateMode`, `shouldRetranslatePage`, `pageTranslationSettingsSnapshot`. |
| `MoxhiReaderHooks` | Reader-side composable hooks: collects the latest settings snapshot, and triggers retranslation effects. | `rememberLatestTranslationSettings`, `MoxhiRetranslatePageEffect`. |
| `MoxhiSettingsRows` | Renders the model picker, download, update check, delete, benchmark, and preference rows inside *Cài đặt › hàng MoxhiMT*. | `MoxhiSettingsRows`, `MoxhiDownloadDialog`, `MoxhiDownloadControls`. |

### PageTranslationSettingsSnapshot fields

This data class is the central identity used to derive refresh decisions rather than ad hoc comparisons:

| Field | Meaning | When it changes the page |
| --- | --- | --- |
| `bilingual` | Whether the sheet shows the original sentence above the translation. | Display |
| `italicDialogue` | Whether quoted dialogue is wrapped in real italics. | Display |
| `modelChoice` | Which downloadable model set translates now. | Runtime model graph |
| `contextWindow` | Whether preceding sentences go into the model together. | Runtime prompt shape |
| `termsRevision` | Bumped whenever the terms list changes; mixed into cache identity. | Cache key |
| `textFixRevision` | Revision of the text fix stage. | Input text |
| `cacheClearRevision` | Bumped when saved translations are cleared via settings. | Cache key |
| `qtRevision` | Revision of Qt preferences. | Input text |
| `provider` | Current translation provider (`String?`). | Runtime provider |
| `server` | Current translation server (`String?`). | Runtime server |
| `translationStates` | Map from server id to `ServerTranslationState`. | Provider behaviour |
| `geminiModel` | Selected Gemini model id (`String?`). | Runtime model |
| `target` | Translation target language (`String?`). | Language pair |
| `context` | Context size setting (`TranslationContextSize`). | Prompt scope |
| `bookContext` | Book-level context snippet (`String?`). | Prompt scope |

**Section sources**
- [PageTranslationRefresh.kt:70-110](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/PageTranslationRefresh.kt#L70-L110)

## Architecture Overview

The flow from a user action in the settings screen to a live reader re-translation spans four stages: the settings screen mutates `MoxhiPreferences`, the reader hook recomposes a fresh `PageTranslationSettingsSnapshot`, the tracker decides whether it is safe to tear down and re-run, and finally `MoxhiRetranslatePageEffect` asks `onChangeTranslation` to switch the active language pair.

```mermaid
sequenceDiagram
    participant User as "User"
    participant Settings as "MoxhiSettingsRows"
    participant Prefs as "MoxhiPreferences"
    participant Hook as "MoxhiReaderHooks"
    participant Tracker as "TranslationSettingsTracker"
    participant Refresh as "PageTranslationRefresh"
    participant Reader as "Reader Screen"

    User->>Settings: Toggle a preference (e.g. context window)
    Settings->>Prefs: setXxx(value)
    Prefs->>Prefs: prefs.edit().putXxx(...).apply()
    Prefs->>Hook: StateFlow emits new value
    Hook->>Hook: combine chain rebuilds PageTranslationSettingsSnapshot
    Hook->>Refresh: compare applied vs latest
    alt Settings not open and page active
        Refresh-->>Reader: onChangeTranslation(nextMode.source, nextMode.target)
        Reader->>Reader: invalidate old translation, re-decode
    else Settings still open or page idle
        Refresh-->>Hook: return early, no-op
    end
```

**Diagram sources **
- [MoxhiSettingsRows.kt:300-380](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiSettingsRows.kt#L300-L380)
- [MoxhiReaderHooks.kt:20-70](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiReaderHooks.kt#L20-L70)
- [PageTranslationRefresh.kt:110-151](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/PageTranslationRefresh.kt#L110-L151)

## Detailed Component Analysis

### MoxhiPreferences — settings persistence

`MoxhiPreferences` is a fork-only switch container deliberately kept out of the upstream settings store. Every instance shares one `StateFlow` per switch through companion-object factories, so the settings screen, the translation sheet, and the reader each create their own instance but observe the same backing state. The backing store is the private Android preference file `mymoxhimt` opened with `MODE_PRIVATE`.

#### Backing keys and defaults

| Preference | Public property | Setter | Backing key | Default value | Notes |
| --- | --- | --- | --- | --- | --- |
| Bilingual display | `bilingual` | `setBilingual(Boolean)` | `KEY_BILINGUAL = "bilingual"` | `true` | Shows original sentence above translation. |
| Simplify reading | `simplifyReading` | `setSimplifyReading(Boolean)` | `KEY_SIMPLIFY_READING = "simplify_reading"` | `true` | Traditional books open in simplified characters. |
| Italic dialogue | `italicDialogue` | `setItalicDialogue(Boolean)` | `KEY_ITALIC_DIALOGUE = "italic_dialogue"` | `false` | Quoted dialogue wrapped in real italics. |
| Model choice | `modelChoice` | `setModelChoice(MoxhiModelSet)` | `KEY_MODEL_CHOICE = "model_set"` | `MoxhiModelSet.MOXHI60` | Parsed by `valueOf(name)`; fallback is the newest model set. |
| Context window | `contextWindow` | `setContextWindow(Boolean)` | `KEY_CONTEXT_WINDOW = "context_window"` | `false` | Sends preceding sentences with the passage; off means single-sentence training. |
| Terms (glossary) | `terms` | `addTerm(term)` / `removeTerm(term)` | `KEY_TERMS` | Decoded JSON `[]` | Ordered list of `MoxhiTerm`; encoded via `MoxhiGlossary`. |
| Terms revision | `termsRevision` | computed | `KEY_TERMS_REVISION` | `0` | Bumped whenever the term list changes. |

The terms operations are synchronized and atomically bump the revision before writing both the encoded terms string and the integer revision, ensuring the cache invalidation signal always follows the data change.

#### Persistence location

`SharedPreferences("mymoxhimt", MODE_PRIVATE)` writes to the application's private storage, which is excluded from the upstream app's backup/sync. The comment in the class states the explicit intent: "Every instance shares one flow per switch ... a toggle written through one must be seen by the others at once."

**Section sources**
- [MoxhiPreferences.kt:20-60](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiPreferences.kt#L20-L60)
- [MoxhiPreferences.kt:62-90](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiPreferences.kt#L62-L90)
- [MoxhiPreferences.kt:92-151](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiPreferences.kt#L92-L151)

### MoxhiConfig — canonical model schema

`MoxhiConfig` holds the small set of numbers that any MoxhiMT-family model needs to run. It is constructed by `fromJson(String)` using a local `intOr` helper that reads from a `JSONObject`, falling back to sensible defaults when a key is absent.

| Config key | Property | Default fallback | Purpose |
| --- | --- | --- | --- |
| `pad_token_id` | `padId` | `0` | Padding token id. |
| `bos_token_id` | `bosId` | `1` | Beginning-of-sequence token id. |
| `eos_token_id` | `eosId` | `2` | End-of-sequence token id. |
| `decoder_start_token_id` | `decoderStartId` | `padId` | Where decoding begins. |
| `decoder_layers` | `decoderLayers` | `2` | Depth of the decoder. |
| `decoder_attention_heads` | `decoderHeads` | `8` | Number of attention heads. |
| `d_model` | `dModel` | `448` | Embedding/vector width. |
| `max_position_embeddings` | `maxPositionEmbeddings` | `512` | Maximum position embedding length. |
| `decoder_vocab_size` / `vocab_size` | `vocabSize` | `24000` | Vocabulary size, trying the narrower name first. |

An additional derived property, `headDim = dModel / decoderHeads`, gives the size of one attention head's key/value vector.

The comment states the purpose plainly: "The few numbers from the model's `config.json` that running it needs." Validation against `MoxhiModelFiles` expectations happens through role-based accessors such as `configOf(set)` in `MoxhiModelFiles`, which returns the file whose role matches `"config.json"`. Because `filesFor(set)` pins exact paths, revisions, and SHA-256 digests, a config read at runtime must come from the pinned bytes — there is no opportunity to substitute an arbitrary file.

```mermaid
classDiagram
    class MoxhiConfig {
        +int padId
        +int bosId
        +int eosId
        +int decoderStartId
        +int decoderLayers
        +int decoderHeads
        +int dModel
        +int maxPositionEmbeddings
        +int vocabSize
        +int headDim
        +fromJson(json) MoxhiConfig
    }
    class MoxhiModelFile {
        +string repo
        +string revision
        +string path
        +string sha256
        +long size
        +string fileName
        +string url
        +isWhole(stored, diskBytes) bool
    }
    class MoxhiModelFiles {
        +filesFor(set) List~MoxhiModelFile~
        +encoderOf(set) MoxhiModelFile
        +decoderOf(set) MoxhiModelFile
        +configOf(set) MoxhiModelFile
        +tokenizerOf(set) MoxhiModelFile
        +trimMetaOf(set) MoxhiModelFile
    }
    MoxhiModelFiles --> MoxhiModelFile : "returns"
    MoxhiModelFile --> MoxhiConfig : "path resolves config.json"
```

**Diagram sources **
- [MoxhiConfig.kt:1-39](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiConfig.kt#L1-L39)
- [MoxhiModelFiles.kt:115-195](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFiles.kt#L115-L195)

**Section sources**
- [MoxhiConfig.kt:1-39](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiConfig.kt#L1-L39)
- [MoxhiModelFiles.kt:115-195](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFiles.kt#L115-L195)

### MoxhiModelFiles — model set catalog and file pinning

`MoxhiModelSet` is the enum of downloadable families. Each entry carries the folder name, Hugging Face repo, checked commit revision, beam width, and generation tag. The comment explains why these last three matter: the revision pins the exact graph that ran against the author's sample sentence, and `gen` bumps when decoding or answer repair changes what a sentence comes out as.

| Enum constant | Folder | Repo | Beam | Gen | Notes |
| --- | --- | --- | --- | --- | --- |
| `MOXHI60` | `model-60` | `yennguyen45/moxhimt-60-web` | 4 | 2 | int8 ONNX export, newest and strongest (~87 MB). |
| `MOXHI30` | `model-30` | `DanVP/MoxhiMT-30-onnx` | 4 | 2 | FP32 export, the fork's first model (~234 MB). |
| `HACHIMI30` | `model-hachimi30` | `DanVP/HachimiMT-30-zh-vi-onnx` | 4 | 2 | int8 export, smallest and fastest (~57 MB). |
| `HACHIMI60` | `model-hachimi60` | `DungxND/HachimiMT-60-QT-ONNX` | 4 | 3 | fp16 split export with trimmed OUTPUT vocabulary (~150 MB); q8 sibling avoided because its decoder returns EOS on the first step. |

`MoxhiModelFiles.filesFor(set)` returns the exact list of `MoxhiModelFile` entries for that set. A notable exception is `HACHIMI60`, which ships no tokenizer of its own: its SentencePiece tables are byte-identical to `MOXHI60`'s, so the ready fast-tokenizer file is fetched from `MOXHI60`'s repo instead. `trimMetaOf(set)` returns the optional trimmed-vocabulary table present only for split exports like HachimiMT-60-QT.

Verification is enforced at runtime: `MoxhiModelFile.isWhole(stored, diskBytes)` requires both the stored SHA-256 and the stored size to match the current file. A digest mismatch raises `MoxhiChecksumMismatch`, and a `.meta` file written by an older app that pinned nothing no longer counts — the file is fetched again. `MoxhiDownloadedVersion.encode()`/`parse()` serialize a `size=` plus `sha256=` sidecar beside each downloaded file, with unknown keys ignored for forward compatibility.

**Section sources**
- [MoxhiModelFiles.kt:12-60](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFiles.kt#L12-L60)
- [MoxhiModelFiles.kt:62-112](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFiles.kt#L62-L112)
- [MoxhiModelFiles.kt:115-216](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFiles.kt#L115-L216)

### MoxhiSettingsRows — the settings tree row

`MoxhiSettingsRows` is the composable that renders the MoxhiMT section inside the settings tree under *Cài đặt › hàng MoxhiMT*. It receives a `MoxhiTranslationService` and wires the service's flows into Compose state.

The sequence of rows rendered by this component is:

1. **Model picker** — an `OutlinedButton` opening a `DropdownMenu` over `MoxhiModelSet.entries`, showing brand name plus the downloaded size of each candidate when available. Switching to another set is gated behind an `AlertDialog` titled by `R.string.moxhi_switch_title` asking for confirmation, because switching models intentionally re-translates the active page.
2. **Model description and download status** — shown via `moxhiDetailRes(set)` and a label using `R.string.moxhi_downloaded` / `R.string.moxhi_not_downloaded`.
3. **Download controls** — `MoxhiDownloadControls(service)` when the set is not yet configured, with progress observed from `service.downloadState`.
4. **Update check and delete buttons** — `MoxhiCheckUpdates` checks availability against the pinned revision and reports `Checking`, `Available`, `UpToDate`, or `Failed`.
5. **Benchmark button** — launches `MoxhiBenchmarkDialog`.
6. **Other downloaded sets** — listed with a delete icon; deleting the current set resets `updateState` to `Idle`.
7. **Preference rows** — `SwitchRow` entries for bilingual, simplify reading, italic dialogue, and context window, followed by `MoxhiTermsSection(service, downloaded)` and the model credit line.

The model-picker row uses `produceState` keyed on `diskRevision` so that scanned disk contents refresh without recomposing the whole row list, and the download/progress state is owned by the service so that leaving the screen or switching apps never cancels a transfer.

```mermaid
flowchart TD
    Start(["MoxhiSettingsRows invoked"]) --> ReadState["Read selected, diskRevision, configured, downloadState"]
    ReadState --> CheckDownloaded{"downloaded?"}
    CheckDownloaded -->|No| DownloadControls["Render MoxhiDownloadControls"]
    CheckDownloaded -->|Yes| UpdateDelete["Render update check and delete buttons"]
    UpdateDelete --> Bench["Render benchmark button"]
    Bench --> OtherSets["List other downloaded sets with delete icons"]
    OtherSets --> Prefs["Render preference rows:<br/>bilingual, simplify, italic, context"]
    Prefs --> Glossary["Render MoxhiTermsSection"]
    Glossary --> Credit["Render model credit line"]
    Credit --> End(["Row complete"])
```

**Diagram sources **
- [MoxhiSettingsRows.kt:85-160](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiSettingsRows.kt#L85-L160)
- [MoxhiSettingsRows.kt:300-380](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiSettingsRows.kt#L300-L380)

**Section sources**
- [MoxhiSettingsRows.kt:85-200](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiSettingsRows.kt#L85-L200)
- [MoxhiSettingsRows.kt:300-420](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiSettingsRows.kt#L300-L420)

### MoxhiReaderHooks — reading screen integration

`MoxhiReaderHooks` provides two composables exposed to the reader. Both are explicitly documented as fork hooks whose sole purpose is keeping `ReaderScreen` under the JVM's 64 KB method limit by moving the heavy logic here.

#### rememberLatestTranslationSettings

Collects a combined snapshot of every setting that affects translation output or display. The `combine` chain merges three groups with `distinctUntilChanged` so recomposition only happens when the aggregate tuple actually differs:

- Group 1: `bilingual`, `italicDialogue`, `modelChoice` → `Triple(bilingual, italic, model)`.
- Group 2: `contextWindow`, `termsRevision`, `qtSettingsRevision` → `Triple(window, terms, qtRev)`.
- Group 3: `textFixStore.revision`, `TranslationSettingsTracker.cacheClearRevision`, `AppSettingsRepository.settings`.

The result is converted to a `PageTranslationSettingsSnapshot` via `pageTranslationSettingsSnapshot(...)`.

#### MoxhiRetranslatePageEffect

Runs a `LaunchedEffect` keyed on the full set of influences: `latest`, `applied`, `translationSettingsOpen`, `trackerSettingsOpen`, `explicitPageChanges`, `pageTranslated`, `pageTranslation`, `restoringPageTranslation`, and `lifecycleStarted`. Inside the effect:

1. Guard: if `shouldRetranslatePage(...)` returns false, the effect returns early with no operation.
2. Determine the effective mode via `activePageTranslationMode(activeMode, restoringMode, savedMode)`, which prefers the live run, then the restoring run, then falls back to `savedMode()`.
3. Compute `nextMode` via `resolveRetranslateMode(currentMode, applied, latest, uiLocale)`.
4. Call `onChangeTranslation(nextMode.source, nextMode.target)` to trigger a re-translation with the resolved language pair.

The `LaunchedEffect` keys ensure that closing the settings screen (changing `translationSettingsOpen` from true to false) restarts the effect body, which is when the actual retranslation decision is evaluated.

```mermaid
flowchart TD
    Start(["MoxhiRetranslatePageEffect body"]) --> Guard["Call shouldRetranslatePage(applied, latest,<br/>pageActive, settingsOpen, explicitChangesInFlight,<br/>lifecycleStarted)"]
    Guard --> Decision{"True?"}
    Decision -->|No| EarlyReturn["return@LaunchedEffect (no-op)"]
    Decision -->|Yes| Mode["activePageTranslationMode(<br/>activeMode, restoringMode, savedMode)"]
    Mode --> ModeOk{"Mode found?"}
    ModeOk -->|No| EarlyReturn
    ModeOk -->|Yes| Next["resolveRetranslateMode(<br/>currentMode, applied, latest, uiLocale)"]
    Next --> Change["onChangeTranslation(nextMode.source, nextMode.target)"]
    Change --> Rebuild["Reader recomposes with new translation"]
```

**Diagram sources **
- [MoxhiReaderHooks.kt:70-125](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiReaderHooks.kt#L70-L125)
- [PageTranslationRefresh.kt:120-151](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/PageTranslationRefresh.kt#L120-L151)

**Section sources**
- [MoxhiReaderHooks.kt:20-125](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiReaderHooks.kt#L20-L125)

### PageTranslationRefresh — the refresh contract

`PageTranslationRefresh` is the place where refresh decisions are derived rather than scattered. It consists of four cooperating parts:

#### TranslationSettingsTracker

A process-wide object that tracks whether any `TranslationSettingsScreen` is open (`openCount`, mutex-protected) and exposes:

- `isOpen: StateFlow<Boolean>` — true while `openCount > 0`.
- `cacheClearRevision: StateFlow<Int>` — bumped via `notifyCacheCleared()`.
- `enterSettings()` / `exitSettings()` — balance increments/decrements.
- `resetForTest()` — internal test reset.

The tracking exists so that an active translated page waits until settings close before tearing down and re-translating, avoiding mid-edit churn.

#### PageTranslationSettingsSnapshot

The immutable view of everything that affects rendering or belonging. It is built by `pageTranslationSettingsSnapshot(app, ..., qtRevision)` pulling `provider`, `server`, `translationStates`, `geminiModel`, `target`, `context`, and `bookContext` straight from `AppSettings`.

#### resolveRetranslateMode

The key optimization: it compares `latest.target == applied.target` and, if unchanged, returns `currentMode` verbatim instead of copying it. Only when the target language itself changed does it compute a new mode with `TranslationLanguages.target(latest.target, uiLocale)`. This is how redundant work is avoided when the underlying languages did not actually change.

#### shouldRetranslatePage

Returns true only when all of the following hold:

- `pageActive` — a page is currently translated or being restored.
- `!settingsOpen` — the settings screen is fully closed.
- `explicitChangesInFlight == 0` — no explicit page-change request is in flight.
- `lifecycleStarted` — the lifecycle is at least STARTED.
- `applied != null && latest != null && latest != applied` — snapshots exist and differ.

The combination of these guards means a change made while the settings sheet is still open produces no immediate re-decode, and a page that is no longer visible does not waste work.

```mermaid
stateDiagram-v2
    [*] --> Idle
    Idle --> WaitingSettings : "settings open, change made"
    WaitingSettings --> Resolved : "settings closed"
    Resolved --> Active : "page visible, no conflicts"
    Resolved --> Idle : "page not visible or conflicts remain"
    Active --> Stale : "language pair changes"
    Stale --> Active : "re-translate completes"
    Active --> Idle : "page hidden"
```

[No sources needed since this diagram shows conceptual workflow, not actual code structure]

**Section sources**
- [PageTranslationRefresh.kt:14-45](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/PageTranslationRefresh.kt#L14-L45)
- [PageTranslationRefresh.kt:70-110](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/PageTranslationRefresh.kt#L70-L110)
- [PageTranslationRefresh.kt:120-151](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/PageTranslationRefresh.kt#L120-L151)

### Mapping each preference row to MoxhiPreferences fields

The table below maps every row rendered by `MoxhiSettingsRows` to its corresponding `MoxhiPreferences` field and the navigation path that reaches it.

| Navigation path | Row label resource | Underlying field | Backing key | Default |
| --- | --- | --- | --- | --- |
| *Cài đặt › hàng MoxhiMT › Model picker* | `R.string.moxhi_model` | `modelChoice` | `KEY_MODEL_CHOICE = "model_set"` | `MOXHI60` |
| *Cài đặt › hàng MoxhiMT › Bilingual* | `R.string.moxhi_bilingual` | `bilingual` | `KEY_BILINGUAL = "bilingual"` | `true` |
| *Cài đặt › hàng MoxhiMT › Simplify reading* | `R.string.moxhi_simplify` | `simplifyReading` | `KEY_SIMPLIFY_READING = "simplify_reading"` | `true` |
| *Cài đặt › hàng MoxhiMT › Italic dialogue* | `R.string.moxhi_italic` | `italicDialogue` | `KEY_ITALIC_DIALOGUE = "italic_dialogue"` | `false` |
| *Cài đặt › hàng MoxhiMT › Context window* | `R.string.moxhi_context` | `contextWindow` | `KEY_CONTEXT_WINDOW = "context_window"` | `false` |
| *Cài đặt › hàng MoxhiMT › Glossary section* | controlled by `MoxhiTermsSection` | `terms` / `termsRevision` | `KEY_TERMS` / `KEY_TERMS_REVISION` | `[]` / `0` |

The model picker additionally exposes download, update check, delete, and benchmark rows that do not map to `MoxhiPreferences` fields but to `MoxhiTranslationService` flows.

**Section sources**
- [MoxhiSettingsRows.kt:300-380](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiSettingsRows.kt#L300-L380)
- [MoxhiPreferences.kt:20-90](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiPreferences.kt#L20-L90)

## Dependency Analysis

The subsystem has a clear unidirectional dependency order: `MoxhiSettingsRows` depends on `MoxhiTranslationService` (external) and `MoxhiPreferences`; `MoxhiReaderHooks` depends on `MoxhiPreferences`, `QtPreferences`, `TextFixStore`, `AppSettingsRepository`, and `TranslationSettingsTracker`; `PageTranslationRefresh` depends on `AppSettings` and `TranslationLanguages`. Nothing in the persistence layer depends on the UI or runtime layers, and the runtime layer knows about persistence only through the snapshot it consumes.

```mermaid
graph LR
    SubPrefs["MoxhiPreferences"] --> Hook
    Settings["MoxhiTranslationService"] --> Rows
    Rows --> SubPrefs
    Qt["QtPreferences"] --> Hook
    TextFix["TextFixStore"] --> Hook
    AppSet["AppSettingsRepository"] --> Hook
    Tracker["TranslationSettingsTracker"] --> Hook
    Hook --> Refresh
    Refresh --> AppSet
    Refresh --> Languages["TranslationLanguages"]
    Config["MoxhiConfig"] --> Refresh
    ModelFiles["MoxhiModelFiles"] --> Refresh
```

**Diagram sources **
- [MoxhiPreferences.kt:1-20](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiPreferences.kt#L1-L20)
- [MoxhiReaderHooks.kt:1-20](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiReaderHooks.kt#L1-L20)
- [PageTranslationRefresh.kt:1-15](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/PageTranslationRefresh.kt#L1-L15)

Cross-references:

- **Model choice lives in**: `MoxhiPreferences.modelChoice` (persisted) plus `MoxhiModelStore` and `MoxhiModelFiles` (downloaded set resolution). See `moxhimit-model-store-and-download`.
- **Settings affect behaviour at runtime in**: `MoxhiOnnxTranslator`, `MoxhiContext`, and the inference pipeline described in `moxhimit-inference-and-decoding`. In particular, `contextWindow` changes the prompt shape passed into the decoder, and `modelChoice` selects which encoder/decoder graphs are loaded.

**Section sources**
- [MoxhiPreferences.kt:1-20](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiPreferences.kt#L1-L20)
- [MoxhiReaderHooks.kt:1-20](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiReaderHooks.kt#L1-L20)
- [PageTranslationRefresh.kt:1-15](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/PageTranslationRefresh.kt#L1-L15)
- [MoxhiModelFiles.kt:115-195](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFiles.kt#L115-L195)

## Performance Considerations

Several design choices in this subsystem exist specifically to avoid unnecessary work:

- **Shared `StateFlow` per switch**: `MoxhiPreferences` caches a single `MutableStateFlow` per preference behind `@Synchronized` companion factories. Multiple readers across the app therefore share one emitter instead of creating independent listeners, and a write through any instance is seen immediately by all others.
- **`distinctUntilChanged` on the combined snapshot**: `rememberLatestTranslationSettings` wraps the entire nested `combine` in `distinctUntilChanged`, so a recomposition cascade stops at the boundary unless the aggregate tuple truly changed.
- **`resolveRetranslateMode` short-circuits**: When `latest.target == applied.target`, the function returns the existing `currentMode` without constructing a copy, so the downstream `onChangeTranslation` call sees identical modes and can skip rebuilding.
- **`shouldRetranslatePage` gate**: Even a different snapshot does not force a re-decode while the settings screen is open, while a page is hidden, or while an explicit page-change request is in flight.
- **`produceState` keyed on `diskRevision`**: The downloaded-size scan in `MoxhiSettingsRows` runs only on background dispatch and is keyed on the service's `diskRevision`, avoiding repeated IO on every recomposition.
- **Pin-by-commit model files**: Verifying SHA-256 and size of each downloaded file means a stale or partially written model is never used, avoiding misdecodes that would otherwise require a manual reinstall.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide

Common symptoms and their likely causes, based on the implementation:

| Symptom | Likely cause | Where to look |
| --- | --- | --- |
| Changing a preference in settings does not re-translate | The settings screen is still open, or the page is not currently translated, so `shouldRetranslatePage` returns false. | `shouldRetranslatePage` in `PageTranslationRefresh`. |
| Changing a preference twice produces no second re-translation | The resulting `PageTranslationSettingsSnapshot` equals the previous one, so `distinctUntilChanged` suppresses the emission. | `rememberLatestTranslationSettings` in `MoxhiReaderHooks`. |
| Switching models silently does nothing | The model is not yet downloaded; `switchModelAsync` is invoked but completion is awaited through `downloadState`. | `MoxhiSettingsRows` pending-switch confirmation and `MoxhiDownloadDialog`. |
| Downloaded model fails to load | SHA-256 or size mismatch raised `MoxhiChecksumMismatch`; the file will be refetched. | `MoxhiModelFile.isWhole` and `MoxhiDownloadedVersion.parse`. |
| Model outputs wrong Vietnamese after update | Generation tag (`gen`) differs; verify the pinned revision of the chosen `MoxhiModelSet` against the repo. | `MoxhiModelSet.gen` and the pinned revision in `MoxhiModelFiles`. |
| Old translations remain shown after adding a glossary term | The terms list changed but the cache key also includes `termsRevision`; a new revision forces retranslation, so missing output implies the revision did not advance. | `saveTerms` and `termsRevision` in `MoxhiPreferences`. |
| Translation re-runs repeatedly while editing | `explicitPageChanges` is non-zero, indicating a page-change request is in flight; the guard prevents re-entry. | `shouldRetranslatePage` parameters. |

The unit test for this subsystem — `PageTranslationRefreshTest` — exercises the refresh decision surface, including the tracker open/close semantics and the cache-clear revision, so it is the first place to inspect when diagnosing refresh regressions.

**Section sources**
- [PageTranslationRefresh.kt:14-45](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/PageTranslationRefresh.kt#L14-L45)
- [MoxhiReaderHooks.kt:70-125](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiReaderHooks.kt#L70-L125)
- [MoxhiModelFiles.kt:62-112](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFiles.kt#L62-L112)

## Conclusion

The MoxhiMT configuration surface is built around a small number of clearly separated concerns:

- `MoxhiPreferences` persists seven user-facing switches in a dedicated `SharedPreferences` file, exposing each as a shared `StateFlow` so every consumer observes changes instantly.
- `MoxhiConfig` and `MoxhiModelFiles` together define the canonical schema for a downloadable model set — the numbers read from `config.json` and the exact pinned file graph they must match.
- `MoxhiSettingsRows` renders the full row list under *Cài đặt › hàng MoxhiMT*, connecting each row to the correct `MoxhiPreferences` field.
- `MoxhiReaderHooks` gathers the complete, distinct-until-changed snapshot of those fields and decides when it is safe to ask the reader to re-translate.
- `PageTranslationRefresh` centralizes the refresh contract — the tracker, the snapshot, the mode resolver, and the boolean guard — so that redundancy is eliminated by construction rather than patched by hand.

Together these pieces make it possible to add a new preference, wire it into the settings screen, observe a refresh triggered by changing `translationTarget`, and handle the case where the user switches models while a translation is in flight, all without touching the reader's core rendering path.

[No sources needed since this section summarizes without analyzing specific files]

## Appendices

### Appendix A: Concrete example — add a new preference

To add a new preference:

1. Add a `val` getter returning a `StateFlow` and a `setXxx(value)` setter to `MoxhiPreferences`, reading and writing the corresponding key in `SharedPreferences`, and registering the setter on the matching `SwitchRow` in `MoxhiSettingsRows`.
2. Add the preference's value to the `combine` chain in `rememberLatestTranslationSettings` so the snapshot includes it.
3. If the value affects the cache key, include its revision alongside `termsRevision` and `cacheClearRevision` so that prior cached results are invalidated on change.
4. If the value affects language selection, let `resolveRetranslateMode` take it into account; the existing `latest.target == applied.target` short-circuit handles the no-op case automatically.

### Appendix B: Concrete example — observe a refresh triggered by changing translationTarget

When `AppSettings.translationTarget` changes, the `pageTranslationSettingsSnapshot` builder picks it up as the `target` field. On the next snapshot comparison, `resolveRetranslateMode` detects `latest.target != applied.target`, computes a new `PageTranslationModes.Mode` with `TranslationLanguages.target(latest.target, uiLocale)`, and passes it to `onChangeTranslation`. The `shouldRetranslatePage` guard still applies: the settings screen must be closed, the page must be active, and no explicit page-change request may be in flight.

### Appendix C: Concrete example — user switches models while a translation is in flight

`MoxhiSettingsRows` refuses to switch instantly when the new model is already downloaded. It stores the desired set in `pendingSwitch` and shows an `AlertDialog` whose confirm handler calls `service.switchModelAsync(wanted)`. While a decode is in flight, `shouldRetranslatePage` rejects re-entry because `explicitChangesInFlight` is non-zero, preventing a partial decode from being silently discarded. On download failure the `PendingChange.Failure` branch records the failure; on success the model becomes active and subsequent reader recompositions pick up the new `modelChoice`.

[No sources needed since this section provides general guidance]