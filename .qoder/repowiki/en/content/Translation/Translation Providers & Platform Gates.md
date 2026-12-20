# Translation Providers & Platform Gates

<cite>
**Referenced Files in This Document**
- [TranslateFeature.kt](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslateFeature.kt)
- [TranslationService.kt](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslationService.kt)
- [TranslationError.kt](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslationError.kt)
- [TranslationLanguages.kt](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslationLanguages.kt)
- [SentenceRequest.kt](file://app/src/main/kotlin/com/chmouel/liseur/translate/SentenceRequest.kt)
- [PageTranslationModes.kt](file://app/src/main/kotlin/com/chmouel/liseur/translate/PageTranslationModes.kt)
- [TranslationPrompt.kt](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslationPrompt.kt)
- [SentenceTranslations.kt](file://app/src/main/kotlin/com/chmouel/liseur/translate/SentenceTranslations.kt)
- [ServerTranslationService.kt](file://app/src/main/kotlin/com/chmouel/liseur/translate/ServerTranslationService.kt)
- [MlKitTranslationService.kt](file://app/src/play/kotlin/com/chmouel/liseur/translate/MlKitTranslationService.kt)
- [MlKitEngine.kt](file://app/src/play/kotlin/com/chmouel/liseur/translate/MlKitEngine.kt)
- [MlKitLanguages.kt](file://app/src/play/kotlin/com/chmouel/liseur/translate/MlKitLanguages.kt)
- [GeminiTranslationService.kt](file://app/src/play/kotlin/com/chmouel/liseur/translate/GeminiTranslationService.kt)
- [GeminiCacheDiagnostics.kt](file://app/src/play/kotlin/com/chmouel/liseur/translate/GeminiCacheDiagnostics.kt)
- [TranslateFeatureFactory (play)](file://app/src/play/kotlin/com/chmouel/liseur/translate/TranslateFeatureFactory.kt)
- [TranslateFeatureFactory (foss)](file://app/src/foss/kotlin/com/chmouel/liseur/translate/TranslateFeatureFactory.kt)
- [AppSettings.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/settings/AppSettings.kt)
- [ReaderScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt)
- [PageTranslationBar.kt](file://app/src/main/kotlin/com/chmouel/liseur/translate/PageTranslationBar.kt)
- [moxhimt.md](file://docs/fork/moxhimt.md)
- [myqt.md](file://docs/fork/myqt.md)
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
This document describes the translation provider abstraction used across Liseur. It defines the provider interface, input and output contracts, language handling, tokenization assumptions, rate-limit behavior, error shapes, and how readers and whole-book planners consume them. It then documents each implemented provider: device translator, Play-only ML Kit Translate, Gemini via the reader's own key, OpenAI-compatible servers, and fork-provided translators under `mymoxhimt/` (ONNX MoxhiMT) and `myqt/` (Qt binary dictionary). Where a provider is gated behind the `play` flavor, its setup requirements and credential lifecycle are explained. Configuration options, supported language pairs, limitations, and common failure modes are covered with concrete invocation examples from the reader and planner.

## Project Structure
Translation functionality is organized around two levels:

- A flavor-neutral `TranslateFeature` facade that the reader and UI depend on, plus a list of internal `TranslationService` implementations selected by the platform build.
- Per-provider implementation files: server translations, ML Kit Translate, Gemini, and fork integrations for MoxhiMT (`mymoxhimt`) and Qt dictionary (`myqt`).

```mermaid
graph TB
    Reader["Reader / Selection Sheet"] --> Feature["TranslateFeature facade"]
    Feature --> Factory["TranslateFeatureFactory"]
    Factory --> ServiceTranslate["ServiceTranslate (multi-service wrapper)"]
    ServiceTranslate --> Device["DeviceTranslationService"]
    ServiceTranslate --> MlKit["MlKitTranslationService (play only)"]
    ServiceTranslate --> Gemini["GeminiTranslationService (play only)"]
    ServiceTranslate --> Server["ServerTranslationService"]
    ServiceTranslate --> Moxhi["MoxhiTranslationService (fork)"]
    ServiceTranslate --> Qt["QtTranslationService (fork)"]
    MlKit --> MlKitEngine["MlKitEngine / SdkMlKitEngine"]
    Gemini --> GeminiClient["GeminiTranslationClient"]
    Server --> OpenAiChat["OpenAiChatClient"]
```

**Diagram sources**
- [TranslateFeature.kt:1-154](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslateFeature.kt#L1-L154)
- [TranslateFeatureFactory (play):1-34](file://app/src/play/kotlin/com/chmouel/liseur/translate/TranslateFeatureFactory.kt#L1-L34)
- [TranslateFeatureFactory (foss):1-31](file://app/src/foss/kotlin/com/chmouel/liseur/translate/TranslateFeatureFactory.kt#L1-L31)
- [MlKitTranslationService.kt:1-200](file://app/src/play/kotlin/com/chmouel/liseur/translate/MlKitTranslationService.kt#L1-L200)
- [GeminiTranslationService.kt:1-200](file://app/src/play/kotlin/com/chmouel/liseur/translate/GeminiTranslationService.kt#L1-L200)
- [ServerTranslationService.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/translate/ServerTranslationService.kt#L1-L200)

**Section sources**
- [TranslateFeature.kt:1-154](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslateFeature.kt#L1-L154)
- [TranslateFeatureFactory (play):1-34](file://app/src/play/kotlin/com/chmouel/liseur/translate/TranslateFeatureFactory.kt#L1-L34)
- [TranslateFeatureFactory (foss):1-31](file://app/src/foss/kotlin/com/chmouel/liseur/translate/TranslateFeatureFactory.kt#L1-L31)

## Core Components
The central abstraction is `TranslationService`. Every provider implements it; callers read capabilities, query targets/sources, and translate passage text or sentences. `TranslateFeature` wraps one chosen service and exposes a higher-level surface to UI components.

Key responsibilities of `TranslationService`:
- Capability queries: `id`, `label`, `summary`, `icon`, `configured`, `detectsLanguage`, `usesContext`, `usesBook`, `hasModels`, `supportsPinned`, `credited`, `consent`, `action`, `pageAction`, `wholeBookPrice`.
- Language discovery: `sources()` and `targets(source)` return available source/target tags and their readiness (`PairState.Ready`, `NeedsDownload`, `Unsupported`).
- Translation: `translate(passage, source, target, context?, book?)` returns translated text or throws `TranslationError`.
- Streaming page run: `open(source, target, s, preferences)` returns a `TranslationRun` used for per-sentence translation; optional `openPinned(...)` opens a cached, batch-capable run for whole books.
- Model selection helpers: `model(s)`, `savedModel(s, server)`, `saveModel(server, model)`, `readyWith(...)`, `offers(server)`, `requestsCharacters(...)`.
- Settings UI hooks: `SettingsRows`, `AdvancedSettings`, `Page`, `Downloads`, `ModelMenu`, `Credit`.

The `TranslationRun` contract adds:
- `translate(sentence, context?, book?)` — throws `TranslationError`.
- Optional `batches` flag; when true, `translateBatch(sentences, context?, book?)` translates several sentences in one request and returns them in order.
- `cached(count)` hint for local cache hits, consumed by diagnostics and pricing.

`TranslateFeature.None` is the placeholder used when no provider is configured; it returns no pages, no languages, and nothing to draw.

Language normalization is centralized in `TranslationLanguages`, which keeps script and region where they change meaning (`zh-Hans`/`zh-Hant`, `pt-BR`/`pt-PT`), maps equivalent codes, names languages for display, and computes same-language comparisons.

**Section sources**
- [TranslationService.kt:1-218](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslationService.kt#L1-L218)
- [TranslateFeature.kt:1-154](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslateFeature.kt#L1-L154)
- [TranslationLanguages.kt:1-133](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslationLanguages.kt#L1-L133)

## Architecture Overview
All services are registered by `TranslateFeatureFactory`, which differs between builds:

- Play build includes device, MoxhiMT, Qt dictionary, ML Kit Translate, Gemini, and the listed OpenAI server.
- F-Droid build excludes Google-specific providers but still includes MoxhiMT and Qt dictionary.

```mermaid
classDiagram
    class TranslateFeature {
        +boolean isAvailable
        +Flow~Boolean~ chosen
        +Flow~Boolean~ ready
        +SettingsEntry(onClick)
        +SettingsScreen(onBack, services)
        +Sheet(passage, declared, onDismiss, onTranslatePage, book, bookUrl)
        +openPage(source, target, bookUrl) SentenceTranslator
        +pageLanguages(declared, app) Mode
        +PageBar(translator, state, answeredBy, theme, controls, onRetry, onStop, onChange, modifier)
        +PageCredit(answeredBy, theme, modifier)
    }
    class TranslationService {
        <<interface>>
        +String id
        +Flow~Boolean~ configured
        +targets(source) Map
        +sources() Set
        +translate(passage, source, target, context, book) String
        +open(source, target, s, preferences) TranslationRun
        +openPinned(source, target, s, beforeRequest, preferences) TranslationRun
        +supportsPinned bool
        +wholeBookPrice(s) TextPrice
    }
    class TranslationRun {
        <<interface>>
        +translate(sentence, context, book) String
        +batches bool
        +translateBatch(sentences, context, book) List~String~
        +cached(count) void
    }
    class PairState {
        <<enumeration>>
        Ready
        NeedsDownload
        Unsupported
    }
    TranslateFeature --> TranslationService : "wraps chosen"
    TranslationService --> TranslationRun : "creates"
    TranslationService --> PairState : "returns"
```

**Diagram sources**
- [TranslateFeature.kt:1-154](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslateFeature.kt#L1-L154)
- [TranslationService.kt:1-218](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslationService.kt#L1-L218)

## Detailed Component Analysis

### Provider Interface Contract
| Aspect | Contract | Notes |
|---|---|---|
| Input accepted | `passage: String`, optional `source: String?`, required `target: String`, optional `context: String?`, optional `book: String?` | Caller truncates and guards length through the caller layer |
| Source language detection | When `detectsLanguage == true`, null source means the service will detect; otherwise the caller supplies it | Some providers set `null` sources/targets and treat any language as supported |
| Tokenization | Varies per provider; `TranslationPrompt` encodes instructions and markers, not raw token boundaries | `maxTokens` limits can cause truncated output |
| Rate limiting | Errors carry `retryAfterMillis`; services report quota states | Consumers show retry hints |
| Return value | Translated `String`, possibly empty; `Empty` or `Truncated` errors distinguish empty vs cut-off results | Callers enforce size sanity checks |
| Page runs | `open(...)` yields a `TranslationRun` | Batching is opt-in per service |
| Whole-book runs | `supportsPinned` gate and `openPinned(...)` with `beforeRequest` guard | Pinned runs avoid transport retries |

**Section sources**
- [TranslationService.kt:1-218](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslationService.kt#L1-L218)
- [TranslationPrompt.kt:1-80](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslationPrompt.kt#L1-L80)
- [TranslationError.kt:1-119](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslationError.kt#L1-L119)

### Play-only Provider: ML Kit Translate
ML Kit Translate runs on-device and never sends passages off the phone, although Google reports usage per privacy notes. The `play` flavor gates this provider; the `SdkMlKitEngine` defers ML Kit startup until first use.

Setup and credential lifecycle:
- No API key. Instead, language models are downloaded per language via `MlKitEngine.download(code, wifiOnly)`.
- Download state flows through `models` and `changes`, guarded so a download and a delete never overlap. Downloads run on a background scope, and cancellations leave ML Kit work to finish or drop.
- Wifi detection is performed at runtime; if Wi-Fi is absent, the dialog switches to mobile mode.
- Once both directions are present, `ready(source, target)` resolves the pair code. Missing models raise `NotDownloaded`, and unsupported pairs raise `Unsupported`.

Supported languages:
- Source lists are derived from ML Kit-reported codes plus aliases (`nb → no`, `fil → tl`, `iw → he`, `in → id`) and mapping tables for Chinese writing systems and default scripts.
- Target readiness is `Ready` when both source and target models are installed, else `NeedsDownload`.

Timeout and polish:
- Each translation request uses a 30-second timeout. Timed-out calls become `Failed("timed out")`, and empty outputs become `Empty`.
- Credit badge and legal acknowledgement dialogs are provided for terms and cloud notices.

Configuration:
- `id = "mlkit"`. `consent` renders a consent row; settings rows show language count, download status, and failed listing indicators.

Invocation example (from reader):
- Reader asks `pageLanguages(declared, app)` for the list of available targets, then calls `openPage(source?, target, bookUrl?)` to obtain a `SentenceTranslator`. Sentences flow through `SentenceTranslations.resolve(sentence, context?)`, which deduplicates concurrent requests, caches accepted answers, and rethrows `TranslationError`.

Limitations:
- Language pairs missing either direction cannot translate; deleting or losing a model mid-run stops further sentences.
- Network connectivity affects downloads; space-related failures surface as `Reason.Space`.

**Section sources**
- [MlKitTranslationService.kt:1-485](file://app/src/play/kotlin/com/chmouel/liseur/translate/MlKitTranslationService.kt#L1-L485)
- [MlKitEngine.kt:1-165](file://app/src/play/kotlin/com/chmouel/liseur/translate/MlKitEngine.kt#L1-L165)
- [MlKitLanguages.kt:1-95](file://app/src/play/kotlin/com/chmouel/liseur/translate/MlKitLanguages.kt#L1-L95)
- [SentenceTranslations.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/translate/SentenceTranslations.kt#L1-L200)

### Play-only Provider: Gemini (Reader-Owned Key)
Gemini uses a key owned by the reader, surfaced under the Services page. Models come from the account, with the model name persisted per settings.

Setup and credential lifecycle:
- `account.configured` drives `configured`, and `account.key()` provides the frozen key pinned to a run. Keys changing mid-request surface as `Changed`.
- Model list is requested once per screen lifetime; an empty list shows a specific message, invalid-key errors map to a refusal string, and network issues get their own label.

Behavior:
- Always detects language, supports pinned runs with batches, and sends both context and book information.
- Pinned runs pass `allowTransportRetry = false` and record per-run diagnostics including cached content, thought tokens, and sentence-local cache hits.

Invocation example (whole book):
- Planner calls `openPinned(source, target, s, beforeRequest, preferences)` and reuses `translateBatch(...)` unless the model is a single-passage format. On close, diagnostics snapshots log attempts, responses, elapsed time, and shared-prefix statistics.

Configuration:
- `hasModels = true`; `savedModel(s, null)` returns the stored model; `saveModel(null, model)` writes the trimmed model name.

**Section sources**
- [GeminiTranslationService.kt:1-200](file://app/src/play/kotlin/com/chmouel/liseur/translate/GeminiTranslationService.kt#L1-L200)
- [GeminiCacheDiagnostics.kt:1-106](file://app/src/play/kotlin/com/chmouel/liseur/translate/GeminiCacheDiagnostics.kt#L1-L106)

### Fork Provider: ONNX-Based MoxhiMT Translator (`mymoxhimt`)
MoxhiMT is an on-device Chinese→Vietnamese translator built around an ONNX model. It does not go through the core `TranslationService` abstraction directly in upstream; instead it registers alongside the others via the factory and presents itself using the established translator surface. Its documentation clarifies setup and behavior.

Setup and model store:
- Four selectable model sets: `MOXHI60`, `MOXHI30`, `HACHIMI30`, `HACHIMI60`.
- Models download from Hugging Face repos into separate folders under `noBackupFilesDir/mymoxhimt/`, staged to temporary files, checksum-verified against known SHA-256 values, then atomically swapped with backups.
- Update detection compares repo manifests; new commits do not auto-download and must be vetted before being committed.

Tokenizer:
- NFKC normalization, whitespace split, BPE merges, UTF-8 fallback bytes, and sentence-end marking mirror the reference tokenizer exactly, verified against sample inputs.

Beam search and execution:
- Runs encoder once per sentence, then decoder step-by-step. Graph types differ between merged and split variants; the runner selects inputs based on the graph's real names and skips unused cache branches.
- Context mode joins preceding text up to the position budget while reserving a guard zone for the current sentence. If the decoder output cannot be parsed back into the expected number of sentences, the affected sentence is retried alone.

Polish:
- Output sentence splitting follows explicit tail rules requiring matching counts and punctuation endings; bad splits fall back to translating without context.

Supported languages:
- Intended as `zh → vi`, following the fork integration constraints described for Qt; the MoxhiMT documentation describes Chinese simplification handling and Vietnamese restoration.

Configuration:
- Choice toggles between the four model sets; `contextWindow` enables joining prior sentences; cache identity changes when context is toggled so previously saved translations are refreshed.

Invocation example (page translation):
- Reader obtains a translator per-page via the usual `openPage(...)`, and the page’s `SentenceTranslations` layer handles caching and concurrent request merging.

Limitations:
- Running multiple threads concurrently is avoided for memory reasons; per-run logs help diagnose slow parsing and mismatched output segmentation.

**Section sources**
- [moxhimt.md:1-200](file://docs/fork/moxhimt.md#L1-L200)
- [TranslateFeatureFactory (play):1-34](file://app/src/play/kotlin/com/chmouel/liseur/translate/TranslateFeatureFactory.kt#L1-L34)
- [TranslateFeatureFactory (foss):1-31](file://app/src/foss/kotlin/com/chmouel/liseur/translate/TranslateFeatureFactory.kt#L1-L31)

### Fork Provider: Qt Binary Dictionary Service (`myqt`)
`myqt` provides extremely fast Chinese→Vietnamese dictionary-based translation, pure Kotlin/FOSS, on both `play` and `foss`, without networks, APIs, or ONNX keys.

Setup and bundle:
- The compiled dictionary index (`qt_dict.qtgz`, compressed from the `QTDB` v1 binary schema) ships inside the app assets alongside metadata. A fingerprint file lets the runtime validate the bundled data.
- At runtime, the index is decompressed atomily into `files/myqt/qt_dict_<fp>.bin`, mapped read-only, and validated through header magic, version, fingerprint, and bounds checks. Corrupt files trigger atomic repair using a `.part` staging file.
- User overrides (`names.txt`, `vietphrase.txt`, `luatnhan.txt`) are bounded to 16 MiB, imported atomically, and tracked by `settingsRevision`.

Translation pipeline:
- Traditional-to-Simplified conversion, numbered/date patterns, person-reference rules, layered longest-match lookup over user and core names plus pronouns and VietPhrase, followed by Han–Việt pronunciation and punctuation/capitalization normalization.

Supported languages:
- One-way `zh → vi`. The service filters itself out of keyword searching and other source lists.

Configuration:
- Mode/style toggles, bilingual rendering, italics, and override import affect cache identity through a `v2-` prefix, ensuring stale cache entries are invalidated when algorithms or toggles change.

Invocation example (webnovel display):
- `WebNovelDisplayTranslator` prioritizes `myqt` for automatic Chinese→Vietnamese display and bypasses the ONNX concurrency gate, so it never competes for the ONNX runtime.

**Section sources**
- [myqt.md:1-120](file://docs/fork/myqt.md#L1-L120)
- [PageTranslationModes.kt:1-35](file://app/src/main/kotlin/com/chmouel/liseur/translate/PageTranslationModes.kt#L1-L35)

### Listed OpenAI-Compatible Server
`ServerTranslationService` represents a server the reader has already added, along with the model the reader picked for translation.

Capabilities:
- Detects language, supports pinned runs, and exposes a model menu keyed by server connection and per-connection model name.
- Optionally sends context and book facts when the selected model is not the single-message TranslateGemma variant.
- Computes whole-book pricing from server metadata when available.

Rate limiting and retry:
- Requests include `allowTransportRetry = !pinned`, so page-wise requests may be retried by the transport layer while pinned whole-book runs deliberately avoid transport retries.
- HTTP headers carrying a `Retry-After` value are captured into `retryAfterMillis`; refusal, malformed, truncated, empty, and endpoint errors are distinct error shapes.

Invocation example:
- Page reading calls `open(...)`; whole-book planning calls `openPinned(...)` and invokes `translateBatch(...)` when batching is enabled, passing `beforeRequest` to refresh credentials before every submission.

Configuration:
- Stored per-server in `translationStates`; temperature, instructions, max tokens, and keep-alive are edited through the settings editor.

**Section sources**
- [ServerTranslationService.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/translate/ServerTranslationService.kt#L1-L200)
- [TranslationError.kt:1-119](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslationError.kt#L1-L119)

### Common Invocation Patterns

#### From the reader: select language and start
```mermaid
sequenceDiagram
    participant R as "ReaderScreen"
    participant F as "TranslateFeature"
    participant S as "chosen service"
    participant T as "TranslationRun"
    R->>F: pageLanguages(declared, uiLocale)
    F-->>R: Mode(source?, target)
    R->>F: openPage(source?, target, bookId?)
    F-->>R: SentenceTranslator
    R->>T: translate(sentence, context?, book?)
    T-->>R: translated text or TranslationError
```

**Diagram sources**
- [TranslateFeature.kt:1-154](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslateFeature.kt#L1-L154)
- [TranslationService.kt:1-218](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslationService.kt#L1-L218)
- [ReaderScreen.kt:3292, 6689](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L3292)

#### From the planner: pinned batch run
```mermaid
sequenceDiagram
    participant P as "WholeBookPlanner"
    participant S as "server/gemini service"
    participant C as "client"
    P->>S: openPinned(source, target, settings, beforeRequest, preferences)
    S->>S: resolve model and key
    S-->>P: TranslationRun (supports batches)
    loop each batch
        P->>S: translateBatch(sentences, context?, book?)
        S->>C: translateBatch(key, model, source, target, sentences, ...)
        C-->>S: List<String>
        S-->>P: ordered translations
    end
```

**Diagram sources**
- [TranslationService.kt:1-218](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslationService.kt#L1-L218)
- [ServerTranslationService.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/translate/ServerTranslationService.kt#L1-L200)
- [GeminiTranslationService.kt:1-200](file://app/src/play/kotlin/com/chmouel/liseur/translate/GeminiTranslationService.kt#L1-L200)

### Parameter and Return Value Tables

| Method | Parameters | Returns | Throws |
|---|---|---|---|
| `translate` | `passage`, `source?`, `target`, `context?`, `book?` | Translated `String` | `TranslationError.*` |
| `open` | `source?`, `target`, `AppSettings`, `preferences` | `TranslationRun` | none |
| `openPinned` | `source?`, `target`, `AppSettings`, `beforeRequest`, `preferences` | `TranslationRun` | `NotSetUp` when missing configuration |
| `targets(source?)` | `source?` | `Map<language, PairState>?` | none |
| `sources()` | — | `Set<language>?` | none |
| `requestCharacters` | `settings`, `source?`, `target`, `SentenceRequest`, `preferences` | `Int` | none |

`TranslationRun.translate` takes `sentence`, `context?`, `book?` and returns `String`, throwing `TranslationError`. `TranslationRun.batches` indicates whether `translateBatch` is implemented.

**Section sources**
- [TranslationService.kt:1-218](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslationService.kt#L1-L218)
- [TranslationError.kt:1-119](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslationError.kt#L1-L119)

### Settings and Configuration Options
| Setting | Location | Purpose |
|---|---|---|
| Server connection URL and key | `ServerConnections` + per-account storage | Resolves base URL and auth per origin |
| Per-server model | `translationModels[server.id]` | Selects model name used for translation |
| Per-server tuning | `translationStates[id]` | Temperature, instructions, max tokens, keep alive |
| Context window size | `translationContext` | Number of previous sentences and character window included |
| Gemini model | `translation_gemini_model` | Selected model shown in Gemini settings |
| Device pair state | Derived from downloaded models | Ready vs needs download vs unsupported |
| MoxhiMT model set | `MoxhiPreferences.modelChoice` | Selects among MOXHI60/MOXHI30/HACHIMI30/HACHIMI60 |
| MoxhiMT context window | `MoxhiPreferences.contextWindow` | Joins prior text into prompt |
| Qt toggle flags | `QtPreferences` (+ `settingsRevision`) | Style, bilingual, italic, overrides |

Configuration values influence prompt generation, model resolution, whether context is sent, batching behavior, and cache identity. Changing any of these triggers cache invalidation or page refresh depending on the provider.

**Section sources**
- [AppSettings.kt:457-1641](file://app/src/main/kotlin/com/chmouel/liseur/data/settings/AppSettings.kt#L457-L1641)
- [ServerTranslationService.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/translate/ServerTranslationService.kt#L1-L200)
- [TranslationPrompt.kt:1-80](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslationPrompt.kt#L1-L80)

### Error Shapes and Rate-Limit Behavior
All providers propagate `TranslationError`. Consumer surfaces such as the page bar render appropriate actions per error type:

- `NotDownloaded` → offer language download.
- `Unsupported` → guide users to choose another service.
- `NotSetUp` / `LocalNetworkBlocked` / `ModelNotFound` → point to services or address validation.
- `InvalidKey` / `NoEndpoint` → direct to services or address correction.
- `RateLimited` / `Quota reached` → show `retryAfterMillis`.
- `Malformed` / `Protocol` / `Refused` / `Truncated` / `Empty` / `Network` / `Service` / `Failed` / `DeviceFailed` carry specific semantics.

Rate limits are represented in `retryAfterMillis` after calling `retryingAfter(Retry-After header, now)`; server messages are extracted safely and bounded so secrets never leak into messages.

**Section sources**
- [TranslationError.kt:1-119](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslationError.kt#L1-L119)
- [PageTranslationBar.kt:75-239](file://app/src/main/kotlin/com/chmouel/liseur/translate/PageTranslationBar.kt#L75-L239)

## Dependency Analysis
Providers register in the factory according to flavor, giving the reader a consistent facade while hiding platform differences.

```mermaid
flowchart TD
    Start(["Build selected"]) --> Play{"Play flavor?"}
    Play -->|Yes| RegisterPlay["Register: device<br/>MoxhiMT, Qt, ML Kit,<br/>Gemini, Server"]
    Play -->|No| RegisterFoss["Register: device<br/>MoxhiMT, Qt, Server"]
    RegisterPlay --> Use["ServiceTranslate wraps chosen service"]
    RegisterFoss --> Use
    Use --> Reader["Reader / Whole Book planner"]
```

**Diagram sources**
- [TranslateFeatureFactory (play):1-34](file://app/src/play/kotlin/com/chmouel/liseur/translate/TranslateFeatureFactory.kt#L1-L34)
- [TranslateFeatureFactory (foss):1-31](file://app/src/foss/kotlin/com/chmouel/liseur/translate/TranslateFeatureFactory.kt#L1-L31)

Coupling points:
- `TranslationService` is the stable consumer surface; providers vary in tokenization and model management.
- `TranslationPrompt` couples model capability decisions (`isTranslateGemma`) with prompt construction.
- `SentenceTranslations` couples caller requests with `SentenceTranslator.contextSize`, `book`, and identity.
- Settings tie provider behavior to persistence: server URLs/models, Gemini model name, context size, MoxhiMT choice, and Qt revision.

**Section sources**
- [TranslateFeature.kt:1-154](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslateFeature.kt#L1-L154)
- [TranslationPrompt.kt:1-80](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslationPrompt.kt#L1-L80)
- [SentenceRequest.kt:1-59](file://app/src/main/kotlin/com/chmouel/liseur/translate/SentenceRequest.kt#L1-L59)

## Performance Considerations
- **Batching**: Server and Gemini support batching for whole books, reducing network round trips. ML Kit Translate creates a single translator object per run and closes it once, avoiding repeated native initialization.
- **Caching**: `SentenceTranslations` deduplicates identical incoming requests sharing context and source. Local sentence hit counting is reported via `cached(count)`.
- **Token budgets**: `TranslationPrompt.MAX_CHARACTERS` protects long passages; exceeding server-side token caps yields `Truncated`.
- **Model load and downloads**: ML Kit downloads block only within a guarded background async; deletions and downloads serialize through a mutex so earlier listings settle last.
- **Context cost**: MoxhiMT context joins prior sentences into the input buffer and can double per-sentence latency; parse failures force a second run.
- **Memory safety**: Qt dictionary uses an immutable index accessed only by absolute offsets on the mapped buffer, avoiding locks during parallel webnovel lookup.

## Troubleshooting Guide

| Symptom | Likely Cause | Resolution |
|---|---|---|
| Provider reports "unsupported language" | The provider has no source/target pair or script alias for the chosen tag | Choose a supported language or rely on a provider with broader `targets` |
| Expired or missing credentials | `InvalidKey`, changed account generation, or unconfigured connection | Re-enter the API key or server URL; pin a fresh key in `openPinned` |
| ONNX model download fails | Disk full, CDN mismatch, or commit drift | Verify staging and SHA-256; redownload from the committed manifest; check disk space |
| Qt dictionary not found | Corrupt or incomplete `qt_dict_<fp>.bin`, invalid header | Runtime repairs via `.part`; confirm fingerprint and reinstall the bundle |
| Network retries return partial output | Non-pinned requests allow transport retry; some services split batches | Prefer pinned runs for whole books, tune `maxTokens`, and parse output segments carefully |

**Section sources**
- [MlKitEngine.kt:1-165](file://app/src/play/kotlin/com/chmouel/liseur/translate/MlKitEngine.kt#L1-L165)
- [TranslationError.kt:1-119](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslationError.kt#L1-L119)
- [ServerTranslationService.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/translate/ServerTranslationService.kt#L1-L200)
- [myqt.md:1-120](file://docs/fork/myqt.md#L1-L120)
- [moxhimt.md:1-200](file://docs/fork/moxhimt.md#L1-L200)

## Conclusion
Liseur isolates translation behind `TranslationService` and `TranslateFeature`, letting the reader and planner speak in terms of passages, sentences, contexts, and books rather than individual providers. Flavor factories decide which implementations participate, while errors, language normalization, and prompt construction remain shared. On-device ML Kit Translate requires no credentials but demands model downloads; Gemini requires a reader-owned key; servers require endpoints and model names; MoxhiMT manages model stores, tokenizers, beam search, and context; and the Qt dictionary delivers fast offline bilingual lookups. Understanding the error taxonomy, retry policies, and batch versus pinned run semantics allows operators to pick the right provider and debug failures confidently.

## Appendices

### How to Implement a New Translator on the Provider Surface
1. Create a class implementing `TranslationService`.
2. Provide `id`, `label`, `summary`, `icon`, and capability booleans such as `detectsLanguage`, `usesContext`, `usesBook`, `hasModels`, and `supportsPinned`.
3. Implement `targets(source?)` returning `Map<language, PairState>` or `null` for “any”.
4. Implement `sources()` returning `Set<language>` or `null` for “any”.
5. Implement `translate(...)`, throwing `TranslationError` subclasses for failures.
6. If streaming per-sentence translation is needed, implement `open(...)` and optionally `openPinned(...)` with `batches` support.
7. Expose settings UI through `SettingsRows`, `ModelMenu`, and `Page`.
8. Register the service in `TranslateFeatureFactory` for the intended flavor(s).

**Section sources**
- [TranslationService.kt:1-218](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslationService.kt#L1-L218)
- [TranslateFeatureFactory (play):1-34](file://app/src/play/kotlin/com/chmouel/liseur/translate/TranslateFeatureFactory.kt#L1-L34)
- [TranslateFeatureFactory (foss):1-31](file://app/src/foss/kotlin/com/chmouel/liseur/translate/TranslateFeatureFactory.kt#L1-L31)