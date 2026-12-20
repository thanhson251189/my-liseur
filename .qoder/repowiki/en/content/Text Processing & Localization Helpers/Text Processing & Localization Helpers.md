# Text Processing & Localization Helpers

<cite>
**Referenced Files in This Document**
- [TextFixData.kt](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixData.kt)
- [TextFixEngine.kt](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixEngine.kt)
- [TextFixContainer.kt](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixContainer.kt)
- [TextFixFeature.kt](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixFeature.kt)
- [TextFixTransfer.kt](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixTransfer.kt)
- [JunkDetect.kt](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/JunkDetect.kt)
- [TextFixRuleDialog.kt](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixRuleDialog.kt)
- [QtBinaryDict.kt](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtBinaryDict.kt)
- [QtEngine.kt](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtEngine.kt)
- [QtLuatNhan.kt](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtLuatNhan.kt)
- [QtNumberRules.kt](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtNumberRules.kt)
- [QtPreferences.kt](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtPreferences.kt)
- [QtTranslationService.kt](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtTranslationService.kt)
- [MoxhiTokenizer.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTokenizer.kt)
- [MoxhiTextConverter.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTextConverter.kt)
- [MoxhiOnnxTranslator.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiOnnxTranslator.kt)
- [MoxhiModelStore.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelStore.kt)
- [MoxhiTranslationService.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTranslationService.kt)
- [WebNovelContainer.kt](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelContainer.kt)
- [WebNovelDownloader.kt](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelDownloader.kt)
- [WebNovelDisplayTranslator.kt](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelDisplayTranslator.kt)
- [WebNovelQueryTranslator.kt](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelQueryTranslator.kt)
- [WebNovelEpubBuilder.kt](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelEpubBuilder.kt)
- [ImportController.kt](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportController.kt)
- [ImportCleaner.kt](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportCleaner.kt)
- [BilingualColors.kt](file://app/src/main/kotlin/com/chmouel/liseur/bilingualcolors/BilingualColors.kt)
- [BilingualColorSettings.kt](file://app/src/main/kotlin/com/chmouel/liseur/bilingualcolors/BilingualColorSettings.kt)
- [ServiceTranslate.kt](file://app/src/main/kotlin/com/chmouel/liseur/translate/ServiceTranslate.kt)
- [TextFixManagerScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixManagerScreen.kt)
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

This document is the parent page for **Text Processing & Localization Helpers**. These tools rewrite or enrich EPUB content before it reaches the reader, and they also provide the fast translation layer that feeds the reading pipeline. The umbrella covers:

- **Text-fix rule engine and HTML cleanup** (`mytextfix`): user-authored find/replace rules with regex support, junk detection (repeated ads, duplicate chapter headers), and paragraph repair, all applied on display without modifying source files.
- **Quinary dictionary translation with Lua rules and number normalization** (`myqt`): an offline, lock-free Quick Translator backed by a memory-mapped binary `QTDB` index, with phonetic readings, name matching, pronoun matching, and user overrides.
- **ONNX-based MoxhiMT translation** (`mymoxhimt`): on-device Chinese→Vietnamese beam-search inference, tokenizer, model download/verification, context window, glossary terms, and bilingual text conversion.
- **Web novel import and bulk-import tools** (`myimport` + `mywebnovel`): raw `.txt`/`.md`/`.html` parsing, encoding detection, chapter splitting, EPUB 3 assembly with atomic writes, offline downloader, deduplication, and ad cleanup.
- **Bilingual color overrides** (`bilingual-colors`): separate original and translation text colors for parallel pages and Focus Reading.
- **Focus translation, mytts, hyllm**, and **user-imported fonts**: extension points wired into the reader so every translated or normalized resource shares the same rendering path.

The reader pipeline is layered: a `Container<Resource>` wraps each publication so that every XHTML resource flows through simplification, junk cleanup, and optional rule rewriting before Readium parses it. Translation services are discovered through `TranslationService`, so new translators register as a service and get picked up automatically.

[No sources needed since this section provides conceptual overview]

## Project Structure

The implementation lives under `app/src/main/kotlin/com/chmouel/liseur/` organized by tool family, with shared plumbing under `reader/` and `translate/`. Asset payloads ship inside `app/src/main/assets/`:

| Directory | Purpose |
|---|---|
| `assets/myqt/qt_dict.qtgz` | Gzip-compressed `QTDB` v1 index (VietPhrase, names, phien am, pronouns, number rules). Uses `.qtgz` extension to avoid AAPT2 stripping the suffix. |
| `assets/myqt/qt_dict.meta` | SHA-256 fingerprint and per-table entry counts for integrity checks during extraction. |
| `assets/mymoxhimt/trad_simp.txt` | Traditional→Simplified one-to-one character map consumed by `MoxhiTextConverter` at startup. |
| `assets/fonts/` | Bundled fonts surfaced through user-imported font settings. |

Tool modules and their primary files:

| Module | Entry / Engine | Persistence |
|---|---|---|
| `mytextfix` | `TextFixEngine`, `TextFixFeature.wrap`/`cleanManifest`, `TextFixContainer` | Room DB `mytextfix.db` (`TextFixDatabase`, `TextFixRuleDao`) |
| `myqt` | `QtEngine`, `QtTranslationService.ID = "myqt"` | SharedPreferences `myqt`, asset-backed `QtDictStore` + `files/myqt/overrides/` |
| `mymoxhimt` | `MoxhiTranslationService`, `MoxhiOnnxTranslator` | Preferences `mymoxhimt`, models under `noBackupFilesDir/mymoxhimt/` |
| `mywebnovel` | `WebNovelFeature`, `WebNovelContainer`, `WebNovelDownloader` | Room DB `mywebnovel.db` (`WebNovelDatabase`), EPUBs under `files/mywebnovel/` |
| `myimport` | `ImportController`, `ImportCleaner`, `ImportEpubBuilder` | SharedPreferences `myimport`; EPUB under `files/myimport/<sha256>.epub` |
| `bilingualcolors` | `BilingualColorPreferences` | SharedPreferences `bilingual_colors` |

```mermaid
graph TB
    subgraph "Reader Pipeline"
        RV["ReaderViewModel.onCreatePublication"]
        WNP["WholeBookPublication"]
        WC["WebNovelContainer"]
        MSC["MoxhiScriptConversion"]
        TFC["TextFixContainer"]
        R2["Readium Container"]
    end

    subgraph "Translation Layer"
        SV["ServiceTranslate"]
        MT["MoxhiTranslationService"]
        QT["QtTranslationService"]
        TS["TranslationService interface"]
    end

    subgraph "Content Tools"
        MYI["myimport ImportController"]
        WN["mywebnovel WebNovelDownloader"]
        BC["bilingual-colors BilingualColorPreferences"]
    end

    RV --> WNP
    WNP --> WC
    WC --> MSC
    MSC --> TFC
    TFC --> R2
    SV --> MT
    SV --> QT
    MT --> TS
    QT --> TS
    MYI --> WNP
    WN --> WNP
    BC --> R2
```

**Diagram sources**
- [TextFixFeature.kt](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixFeature.kt)
- [QtTranslationService.kt:1-149](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtTranslationService.kt#L1-L149)
- [MoxhiTranslationService.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTranslationService.kt#L1-L200)
- [WebNovelContainer.kt](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelContainer.kt)

**Section sources**
- [TextFixFeature.kt](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixFeature.kt)
- [TextFixData.kt:1-75](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixData.kt#L1-L75)
- [QtTranslationService.kt:1-149](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtTranslationService.kt#L1-L149)
- [MoxhiTranslationService.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTranslationService.kt#L1-L200)
- [ServiceTranslate.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/translate/ServiceTranslate.kt#L1-L120)

## Core Components

### Text-fix rule engine (`mytextfix`)

The rule engine matches and replaces substrings in plain text nodes, optionally by Java regular expression, using case-insensitive comparison and NFC normalization. Rules longer than others win when they overlap; book-scoped rules beat global ones; newer rules beat older ones; and the highest `id` breaks ties.

Key structures:

| Type | Role |
|---|---|
| `TextFixRule` | Parsed find/replace pair; `regex` flag marks a Java pattern; `bookUrl` scopes it to one book, otherwise applies globally; `enabled` toggles application |
| `TextFixEngine` | Immutable snapshot of rules; `findMatches` returns half-open intervals; `apply` mutates text left-to-right once |
| `TextFixContainer` | `Container<Resource>` decorator that rewrites only `.xhtml`/`.html`/`.htm` resources |
| `TextFixMatch` | Match region and replacement produced by the engine |

Persistence uses a private Room database named `mytextfix.db`. `TextFixRuleDao` exposes flow observation, `all()`, `upsert`, `upsertAll`, `setEnabled`, `delete`, and `deleteBook(bookUrl)`. Migration `MIGRATION_1_2` adds the `is_regex` column defaulting to `0` so existing databases remain compatible.

Application hooks:

- `TextFixFeature.wrap(container)` decorates the publication container so every page passes through rule rewriting and junk removal.
- `TextFixFeature.cleanManifest(...)` hides duplicate-chapter entries from the table of contents while leaving the underlying chapters readable, filtering duplicates where title plus first bytes match, with safeguards against groups larger than 150.
- On translation paths, a `correct` parameter keeps the raw string in cache/accepted state and applies corrections only on output, so simultaneous text-to-speech and screen rendering stay consistent.

**Section sources**
- [TextFixData.kt:1-75](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixData.kt#L1-L75)
- [TextFixEngine.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixEngine.kt#L1-L200)
- [TextFixContainer.kt:1-65](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixContainer.kt#L1-L65)

### Qt binary dictionary translator (`myqt`)

The on-device Chinese→Vietnamese dictionary engine compiles a gzip-compressed binary index shipped as `assets/myqt/qt_dict.qtgz` and unpacked atomically into `files/myqt/qt_dict_<fingerprint>.bin` with read-only `MappedByteBuffer` tables. Index format: magic `QTDB`, version `1`, eight tables (`vietphrase`, `modern_override`, `names_core`, `names_ext`, `phien_am`, `luat_nhan`, `rules_number`, `pronouns`); each table stores `entryCount + 1` `uint32` offsets followed by `[keyByteLen][keyUtf8][valUtf8]` records pre-sorted for binary search.

Pipeline order (pure Kotlin, lock-free):

1. Traditional→Simplified via `MoxhiTextConverter` consuming `assets/mymoxhimt/trad_simp.txt`.
2. Number rules (`Rules_Number`, 396 rules for day/chapter/volume ranges plus Sino-Vietnamese numeral conversion).
3. Person-rules (`LuatNhan`, 297 `{0}` infix/postfix/subject patterns, user overrides winning).
4. Longest-match phase: Names (`User > Core > Extended`) and Pronouns vs VietPhrase (`User > ModernOverride > Base`).
5. Han–Viet phonetics (16,776 single characters), optional dropping of one-character particles, punctuation normalization, and sentence/dialogue capitalization.

Configuration surfaces:

- `QtMode {VIETPHRASE, HAN_VIET}` selects full translation versus pure phonetic reading.
- `QtStyle {CLASSIC, MODERN}` selects wording style.
- `QtOptions.useExtendedNames`, `dropParticles`, plus user overrides imported via SAF.
- `QtPreferences` stores everything in SharedPreferences `myqt` with a `settingsRevision` counter and combined `StateFlow` observers used by `ReaderScreen` and `WebNovelDisplayTranslator`.
- `QtTranslationService.model(...)` returns `v2-<fp>-<mode>-<style>-ext<e>-dp<d>-ov<r>` so any algorithm or setting change invalidates cached sentences.

Service contract: `ID = "myqt"`, one-way `zh → vi`, excludes itself from keyword translation providers and non-display provider lists.

**Section sources**
- [QtBinaryDict.kt](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtBinaryDict.kt)
- [QtEngine.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtEngine.kt#L1-L120)
- [QtLuatNhan.kt](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtLuatNhan.kt)
- [QtNumberRules.kt](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtNumberRules.kt)
- [QtTranslationService.kt:1-149](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtTranslationService.kt#L1-L149)

### ONNX MoxhiMT translation (`mymoxhimt`)

The fork's on-device translator implements the `TranslationService` contract over one of four bundled model sets:

| Model set | Notes |
|---|---|
| `MOXHI60` | int8 export (~87 MB), default |
| `MOXHI30` | FP32 original (~234 MB) |
| `HACHIMI30` | int8 (~57 MB), fastest |
| `HACHIMI60` | fp16 community favorite (~150 MB), segment-level translation |

Per-model layout under `noBackupFilesDir/mymoxhimt/<model-60\|model-30\|model-hachimi30\|model-hachimi60>/`: `config.json`, `tokenizer.json`, two ONNX graphs, and — for `HACHIMI60` — `trim_meta.json`. Each file carries a SHA-256 and size; checksums are validated against committed values before activation, so no unverified bytes ever reach the model directory. Download ordering: staging directory → verify size + digest → swap `.part` → delete leftover `.meta.bak`/`.meta.part`.

Tokenizer steps (Chinese→IDs then IDs→Vietnamese): NFKC normalization, whitespace split with `▁` prefix per SentencePiece convention, BPE merge pass (22,585 pairs, lowest-first), UTF-8 byte fallback for unknown tokens (or `<unk>` when disabled), and trailing `</s>`. Output stops at `</s>`, drops padding/special tokens, decodes remaining UTF-8 fragments, and collapses the leading space.

Inference runs sentence-by-sentence: one encoder call per passage, then sequential decoder steps producing the next token each time without KV-cache reuse. Context mode prepends a bounded number of preceding tokens reserved around the current sentence (`MoxhiContext.RESERVE`); mismatched sentence counts trigger a retry without context rather than mixing outputs.

Caching identity includes the running model set, generation suffix, context window, and terms revision so changing any of these serves fresh translations.

**Section sources**
- [MoxhiTokenizer.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTokenizer.kt)
- [MoxhiTextConverter.kt:1-138](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTextConverter.kt#L1-L138)
- [MoxhiOnnxTranslator.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiOnnxTranslator.kt)
- [MoxhiModelStore.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelStore.kt)
- [MoxhiTranslationService.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTranslationService.kt#L1-L200)

### Web novel import and bulk import (`myimport` + `mywebnovel`)

Import reads a user-selected URI through SAF with strict bounds, detects encoding via BOM and then by scanning for GBK-family markers or treating UTF-8 strictly, strips Markdown inline markers, converts headings to lines, parses metadata, splits chapters by recognized heading patterns or a user-provided regex, and emits an EPUB 3 with stable deterministic identifiers.

EPUB build guarantees:

- Atomic write: temp file then `Files.move(REPLACE_EXISTING)`.
- `dc:identifier = urn:myimport:<sha256>`; chapter `href`s fixed by index.
- mimetype STORED before OPF/nav/NCX; XML escaping per Unicode code point so emoji and CJK-ext-B glyphs survive.
- No changes to the user's source file; failure leaves no partially-written EPUB.

Bulk import under `mywebnovel` separates online reading from offline downloading: `WebNovelContainer` blocks network access before `publicationOpener.open(...)` finishes and serves estimated sizes for uncached chapters; `WebNovelDownloader` runs on the application scope with SmartThrottlePolicy (±25% jitter, random backoff, rate-limit detection). Deduplication, ad-line detection, repeated-title stripping, and repeated-content elimination are configurable options gated by `ImportCleanOptions`, all pure-JVM.

Display and query translation are intentionally decoupled from `AppSettings.translationProvider`: display services choose machine-local providers first (`myqt`, then `moxhimt`, then device/local ML Kit), and keyword search gets its own independent provider selection so search never silently calls a paid cloud API unless the user configures it explicitly.

**Section sources**
- [ImportController.kt:1-80](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportController.kt#L1-L80)
- [ImportCleaner.kt:1-80](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportCleaner.kt#L1-L80)
- [WebNovelContainer.kt](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelContainer.kt)
- [WebNovelDownloader.kt](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelDownloader.kt)
- [WebNovelDisplayTranslator.kt](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelDisplayTranslator.kt)
- [WebNovelQueryTranslator.kt](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelQueryTranslator.kt)
- [WebNovelEpubBuilder.kt](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelEpubBuilder.kt)

### Bilingual color overrides (`bilingual-colors`)

Two opaque ARGB color preferences — original and translation — are stored under SharedPreferences key `bilingual_colors` and exposed as a shared `StateFlow`. When bilingual mode is enabled, `TranslatedPages.follow` merges these colors and calls JavaScript `PageSwaps.setColors(original, translation)` on the WebView page. PageSwaps maintains styled spans for each swapped segment instead of replacing italic-dialogue handling directly, so changing colors updates in place without re-translating.

Focus Reading consumes the same preference: `FocusReadingOverlay` reads `BilingualColorPreferences`, receives the original line length, and builds the displayed annotated string with the selected original and translation colors, falling back to `theme.foreground` when a preference is unset.

**Section sources**
- [BilingualColors.kt](file://app/src/main/kotlin/com/chmouel/liseur/bilingualcolors/BilingualColors.kt)
- [BilingualColorSettings.kt](file://app/src/main/kotlin/com/chmouel/liseur/bilingualcolors/BilingualColorSettings.kt)

## Architecture Overview

The following diagram shows how user input moves through the pipeline from page load, through optional translation, into rendered output.

```mermaid
flowchart TD
    Start(["Open publication"]) --> Wrap["TextFixFeature.wrap(container)"]
    Wrap --> Normalize{"Is script traditional?"}
    Normalize -->|Yes| Simplify["MoxhiTextConverter.convertHtml(...)"]
    Normalize -->|No| Junk{"Apply junk cleanup?"}
    Simplify --> Junk
    Junk --> RuleApply["TextFixEngine.apply(text-node)"]
    RuleApply --> Display{"Need translation?"}
    Display -->|No| Render["Render XHTML to Reader"]
    Display -->|Yes| Resolve["Resolve TranslationService from ServiceTranslate"]
    Resolve --> Translate["translate(passage, source, target)"]
    Translate --> Colors{"Bilingual mode?"}
    Colors -->|Yes| ApplyColors["setColors(original, translation)"]
    Colors -->|No| Render
    ApplyColors --> Render
```

**Diagram sources**
- [TextFixFeature.kt](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixFeature.kt)
- [MoxhiTextConverter.kt:1-138](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTextConverter.kt#L1-L138)
- [TextFixEngine.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixEngine.kt#L1-L200)
- [ServiceTranslate.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/translate/ServiceTranslate.kt#L1-L120)

### Translation resolution and caching

`ServiceTranslate` owns the list of available `TranslationService` instances and resolves the active one from `AppSettings`. Both `MoxhiTranslationService` and `QtTranslationService` implement the same interface, so the rest of the reader sees them uniformly. `Model()` produces a cache key encoding everything that changes meaning: model set, generation, beam width, context window, glossary revision, and — for `myqt` — dictionary fingerprint, mode, style, extended-names flag, particle drop flag, and override revision.

```mermaid
classDiagram
    class TranslationService {
        <<interface>>
        +String id
        +Boolean detectsLanguage
        +Flow configured
        +String destination(s)
        +String owner(s)
        +String model(s)
        +Set sources()
        +Map targets(source)
        +String translate(passage, source, target, context, book)
        +Boolean usesContext(s)
    }

    class MoxhiTranslationService {
        +StateFlow selected
        +StateFlow bilingual
        +StateFlow italicDialogue
        +learnTerm(source, wanted) Boolean
        +stores
        +refresh()
    }

    class QtTranslationService {
        +QPreferences preferences
        +store
        +bilingual
        +italicDialogue
        +importOverride(kind, uri) Int
        +clearOverride(kind)
    }

    class ServiceTranslate {
        +List~TranslationService~ services
        +Flow service
        +Flow provider
        +StateFlow chosen
        +StateFlow ready
        +suspend refresh()
    }

    TranslationService <|.. MoxhiTranslationService
    TranslationService <|.. QtTranslationService
    ServiceTranslate --> TranslationService : "resolves"
```

**Diagram sources**
- [MoxhiTranslationService.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTranslationService.kt#L1-L200)
- [QtTranslationService.kt:1-149](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtTranslationService.kt#L1-L149)
- [ServiceTranslate.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/translate/ServiceTranslate.kt#L1-L120)

## Detailed Component Analysis

### Text-fix engine analysis

`TextFixEngine` normalizes input by removing invisible noise (`\u200B`, `\u00AD`, `\uFEFF`), converting soft/hideographic/NBSP spaces to ASCII spaces, trimming rule inputs but preserving intentional spacing in replacement strings, and normalizing to NFC. For non-normalized or noisy text it maps each original cluster start/end index to the normalized stream, so matches land on the correct original positions even after composition.

Matching strategy:

- When there are no regex rules and no invisible-space or NFC normalization is required, it performs a fast forward scan using `regionMatches` with case insensitivity — allocation-light for hot text-node walks.
- Otherwise it gathers candidates through regex, then picks the best hit starting at the current position: longest span wins, then book-scoped beats global, then earlier update time wins, then higher `id` wins.
- Regex replacements support `$1`/`${name}` group references and `\$$` literal dollars.

HTML handling preserves tag/script/style/comment bodies and escapes only the replacement fragment so entities such as `&nbsp;` or `&amp;` outside matched spans survive unchanged. Paragraph repair flattens nested `<p>` elements before block stripping, which prevents WebView error boxes from appearing.

```mermaid
flowchart TD
    Entry(["findMatches(text)"]) --> Empty{"empty || text empty?"}
    Empty -->|Yes| ReturnEmpty["Return []"]
    Empty -->|No| FastPath{"regex empty AND no slow normalization?"}
    FastPath -->|Yes| ScanFast["Forward scan with regionMatches ignoreCase"]
    FastPath -->|No| Map["normalizeWithOffsets(text)"]
    Map --> Candidates["regexCandidates(source)"]
    Candidates --> Loop{"more text?"}
    ScanFast --> AddHit["Add TextFixMatch"]
    AddHit --> Advance["advance by match length"]
    Advance --> Loop
    Loop -->|No| ReturnHits["Return matches"]
    Loop -->|No| ReturnHits
```

**Diagram sources**
- [TextFixEngine.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixEngine.kt#L1-L200)

**Section sources**
- [TextFixEngine.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixEngine.kt#L1-L200)
- [TextFixContainer.kt:1-65](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixContainer.kt#L1-L65)
- [TextFixTransfer.kt](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixTransfer.kt)
- [TextFixManagerScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixManagerScreen.kt)

### Qt translation pipeline analysis

The Qt translation service composes the base dictionary with user overrides into a single `QtDictionarySource`. Each lookup table (`QtLookupTable`) is implemented as either a locked-indexed byte buffer over the mapped archive or an in-memory table for small override sets. Name matching is staged: user-defined names first, then core names, then extended vBook names. Phrase matching is staged the opposite way: user VietPhrase first, then modern overrides, then base VietPhrase.

```mermaid
flowchart TD
    Input(["Input text"]) --> T2S{"Traditional chars present?"}
    T2S -->|Yes| Convert["MoxhiTextConverter.convertText(...)"]
    T2S -->|No| PassThrough["Keep original"]
    Convert --> Rules["Rules_Number <n:a-b>/<y:a-b>/<L>"]
    PassThrough --> Rules
    Rules --> LuatNhan["LuatNhan '{0}' postfix/infix/prefix"]
    LuatNhan --> Names["Longest-Match Names: User > Core > Ext"]
    Names --> Phrase["Longest-Match Phrase: User > ModernOverride > Base"]
    Phrase --> PhienAm["Phonetics: 16776 characters, optional particle drop"]
    PhienAm --> Format["Punctuation normalize, capitalise start"]
    Format --> Output(["Translated line"])
```

**Diagram sources**
- [QtEngine.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtEngine.kt#L1-L120)
- [QtNumberRules.kt](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtNumberRules.kt)
- [QtLuatNhan.kt](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtLuatNhan.kt)

**Section sources**
- [QtEngine.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtEngine.kt#L1-L120)
- [QtBinaryDict.kt](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtBinaryDict.kt)
- [QtTranslationService.kt:1-149](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtTranslationService.kt#L1-L149)
- [QtPreferences.kt](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtPreferences.kt)

### MoxhiMT tokenizer and inference analysis

Tokenization is deterministic and must reproduce upstream reference behavior exactly:

1. NFKC normalization.
2. Whitespace split with `▁` prefix per word boundary.
3. BPE merge iteration until no pairs can be joined.
4. Unknown-token byte fallback or `<unk>` when disabled.
5. Append `</s>`.

Output decoding reverses the process and handles split-graph semantics: merged graphs accept empty past-key-value placeholders and compute every step from scratch; split graphs receive `decoder_input_ids` plus the encoder image and emit only the kept logit columns referenced by `trim_meta.json`.

```mermaid
sequenceDiagram
    participant Reader as "MoxhiTranslationService"
    participant Tokenizer as "MoxhiTokenizer"
    participant Graph as "ONNX Runtime"
    participant Polish as "MoxhiPolish"

    Reader->>Tokenizer: tokenize(passages, context?)
    Tokenizer-->>Reader: int[] encoded
    Reader->>Graph: encode(encoded)
    Graph-->>Reader: hidden_states
    loop decode each step
        Reader->>Graph: decode(hidden_states, past_inputs)
        Graph-->>Reader: logit column slice
        Tokenizer->>Graph: keep_ids lookup
        Graph-->>Tokenizer: vocabulary index
    end
    Tokenizer-->>Reader: Vietnamese tokens
    Reader->>Polish: polish(tokens)
    Polish-->>Reader: final sentence
```

**Diagram sources**
- [MoxhiTokenizer.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTokenizer.kt)
- [MoxhiOnnxTranslator.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiOnnxTranslator.kt)

**Section sources**
- [MoxhiTokenizer.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTokenizer.kt)
- [MoxhiOnnxTranslator.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiOnnxTranslator.kt)
- [MoxhiModelStore.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelStore.kt)
- [MoxhiTextConverter.kt:1-138](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTextConverter.kt#L1-L138)

### Web novel import flow

```mermaid
flowchart TD
    Select["User selects file via SAF"] --> BoundsCheck{"Size within limits?"}
    BoundsCheck -->|No| Fail["Report unsupported or too large"]
    BoundsCheck -->|Yes| Decode["ImportTextDecoder: BOM, UTF-8 strict, GB18030/Big5"]
    Decode --> Parse{"TXT or MD or HTML?"}
    Parse -->|TXT| KeepTxt["Keep paragraphs as-is"]
    Parse -->|MD| StripMd["Strip inline markers"]
    Parse -->|HTML| Jsoup["Jsoup extract text, h1-h3 become headings"]
    KeepTxt --> DetectMeta["detectMetadata / stripMetadata"]
    StripMd --> DetectMeta
    Jsoup --> DetectMeta
    DetectMeta --> Split["ImportChapterSplitter.split(pattern)"]
    Split --> Clean{"Auto clean enabled?"}
    Clean -->|Yes| Cleaner["ImportCleaner.clean(options)"]
    Clean -->|No| EpubBuild
    Cleaner --> EpubBuild["ImportEpubBuilder: atomic temp then move"]
    EpubBuild --> ImportLib["importExternalBook(file://...)"]
    ImportLib --> Library["Appear in library"]
```

**Diagram sources**
- [ImportController.kt:1-80](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportController.kt#L1-L80)
- [ImportCleaner.kt:1-80](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportCleaner.kt#L1-L80)

**Section sources**
- [ImportController.kt:1-80](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportController.kt#L1-L80)
- [ImportCleaner.kt:1-80](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportCleaner.kt#L1-L80)
- [WebNovelDownloader.kt](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelDownloader.kt)
- [WebNovelEpubBuilder.kt](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelEpubBuilder.kt)

### Bilingual color rendering flow

```mermaid
sequenceDiagram
    participant Settings as "BilingualColorPreferences"
    participant Reader as "ReaderScreen"
    participant Pages as "TranslatedPages"
    participant JS as "PageSwaps.setColors"
    participant Overlay as "FocusReadingOverlay"

    Settings->>Reader: colors StateFlow
    Reader->>Pages: follow(colors)
    Pages->>JS: setColors(original, translation)
    JS->>Pages: unwrapStyled + replace spans
    Overlay->>Settings: read originalLength + colors
    Overlay->>Overlay: build AnnotatedString
```

**Diagram sources**
- [BilingualColors.kt](file://app/src/main/kotlin/com/chmouel/liseur/bilingualcolors/BilingualColors.kt)
- [BilingualColorSettings.kt](file://app/src/main/kotlin/com/chmouel/liseur/bilingualcolors/BilingualColorSettings.kt)

**Section sources**
- [BilingualColors.kt](file://app/src/main/kotlin/com/chmouel/liseur/bilingualcolors/BilingualColors.kt)
- [BilingualColorSettings.kt](file://app/src/main/kotlin/com/chmouel/liseur/bilingualcolors/BilingualColorSettings.kt)

## Dependency Analysis

Tools depend on shared infrastructure rather than on each other. `myqt` depends only on `MoxhiTextConverter` for the simplified conversion table and on its own assets and `QtPreferences`. `mymoxhimt` does not depend on `myqt`; both depend on `ReaderScreen` and the `translate` package only for wiring. `mywebnovel` depends on `mytextfix` only through the wrapper ordering in `ReaderViewModel.onCreatePublication`. `myimport` stands alone except for `LocalLibraryRepository.importExternalBook`.

```mermaid
graph LR
    Translate["translate/ServiceTranslate"]
    Reader["reader/ReaderScreen, ReaderViewModel"]
    TxFix["mytextfix"]
    Qt["myqt"]
    Moxy["mymoxhimt"]
    WebN["mywebnovel"]
    Imp["myimport"]
    BC["bilingualcolors"]

    Reader --> TxFix
    Reader --> Qt
    Reader --> Moxy
    Reader --> BC
    Translate --> Qt
    Translate --> Moxy
    WebN --> TxFix
    WebN --> Qt
    WebN --> Moxy
    Imp -.-> Reader
```

**Diagram sources**
- [ServiceTranslate.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/translate/ServiceTranslate.kt#L1-L120)
- [WebNovelContainer.kt](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelContainer.kt)
- [TextFixContainer.kt:1-65](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixContainer.kt#L1-L65)

### Cross-references

| Concept | Translation section | Vocabulary section |
|---|---|---|
| Dictionary sources | `QTDB` tables (`qt_dict.qtgz`) and `QtUserOverrides` for `myqt` | `VocabularyMerge`, `VocabularyEntity`, and the `vocabulary` package define term storage independently of dictionary packs |
| Tokenization | `MoxhiTokenizer` (`tokenizer.json` merges, byte-fallback, `trim_meta.json` keep IDs) | Term lookup in the vocabulary package operates on decoded text, not graph IDs |
| Caching | `SavedTranslations` keyed by model fingerprint plus context/window/terms revision | Vocabulary rows are keyed by passage and book identifier separately |
| Normalization | NFC normalization in `TextFixEngine.normalizeRuleInput` and NFKC in `MoxhiTokenizer` | Character-level comparisons in vocabulary use standard `equals` |

[No sources needed since this table aggregates concepts already cited above]

## Performance Considerations

- `TextFixEngine.findMatches` takes the fast path when there are no regex rules and no invisible-space or NFC anomalies, avoiding allocation for typical clean pages.
- `QtIndexedTable` is strictly positional over a `MappedByteBuffer`: no mutable `position` changes and no mutex, so parallel web-novel title and chapter-name lookups do not deadlock.
- Override imports cap input at `MAX_QT_OVERRIDE_BYTES` (16 MiB) and swap via `Files.move(REPLACE_EXISTING)`, avoiding partial files if the writer fails.
- MoxhiMT encodes once per passage and decodes sequentially on a background dispatcher, never running two passages concurrently, which constrains peak RAM consumption.
- `MoxhiDownloadService` uses a `WAKE_LOCK_TIMEOUT_MS` aligned to Android `dataSync` limits so long downloads survive sleep across devices.
- `WebNovelContainer.length()` returns an estimate instead of blocking; prefetch uses `onlineDelaySeconds` (default 8 s) and a sliding window of `onlinePrefetchCount` (default 3) chapters, with an LRU capped at 20 cached chapters.
- `WebNovelHttp.detectCharset` limits streamed reads to bounded sizes (image 5 MB, HTML 8 MB, JSON 256 KB), preventing OOM on chunked responses.
- `QtTranslationService.engine()` caches the compiled engine per `overrideRevision`; any override import or clear bumps the revision and forces recompilation.

[No sources needed since this section provides general guidance grounded in analyzed implementations]

## Troubleshooting Guide

| Symptom | Likely cause | Where to look |
|---|---|---|
| Rule replacements break the page white | Replacement contains `&`, `<`, or `>` | `TextFixEngine.apply` passing `escapeXmlText` through `formatReplacement`; see `TextFixHtml` escaping |
| Nested `<p><p>` throws a WebView error box | Paragraph repair ran after block stripping or stopped at two levels | `TextFixHtml` and `JunkDetect` fix `repairParagraphs` ordering and the `NESTED_CLOSE` pattern |
| Short dialogue or scene separators deleted | Junk detector had no length/adjacency guard | `stripRepeats` now requires minimum length and adjacency windows |
| Book-specific rule loses to global rule | Sort order gave priority to creation order | Sorting by `find.length`, then `bookUrl != null`, then `updatedAt`, then `id DESC` |
| Rule dialog accidentally saved deletion | Save button sat next to Cancel | `TextFixRuleDialog` moved save into the dialog body and separated dismiss |
| Hidden TOC item lost child chapters | `mediaType` filter dropped links | `TextFixFeature.dropHiddenLinks` returns children when a parent is hidden |
| Qt dictionary translation changed unexpectedly | Old session cached under previous algorithm or model | Cache key `v2-<fp>-...` invalidates when fingerprint, mode, style, or override revision changes |
| Qt override file not applied | Revision not bumped or file truncated mid-write | `importOverride` caps bytes, uses `REPLACE_EXISTING` move; `bumpOverrideRevision` always follows |
| ONNX graph mismatch after update | File digest differs from committed value | `MoxhiModelStore` raises `MoxhiChecksumMismatch` and reloads from staging |
| Language detected as Japanese instead of Chinese for a TXT with lone katakana | KANA range included punctuation | `ImportDocumentParser.detectLanguage` narrowed KANA to hiragana/katakana letter ranges |
| Duplicate chapters removed during bulk import | Identical title and normalized text hash | `ImportCleaner.duplicates` compares hash of normalized text, keeps the first |
| Description translation cut short | Timeout between segments reached budget | `WebNovelDisplayTranslator.translateDescriptionParts` grants per-paragraph timeout and skips punctuation-only lines |
| Bookshelf freezes while opening | `length()` or preflight contacted network | `WebNovelContainer.networkAllowed` stays false until `enableNetwork()` completes |

**Section sources**
- [TextFixEngine.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixEngine.kt#L1-L200)
- [TextFixContainer.kt:1-65](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixContainer.kt#L1-L65)
- [JunkDetect.kt](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/JunkDetect.kt)
- [QtBinaryDict.kt](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtBinaryDict.kt)
- [MoxhiModelStore.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelStore.kt)
- [ImportCleaner.kt:1-80](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportCleaner.kt#L1-L80)
- [WebNovelDisplayTranslator.kt](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelDisplayTranslator.kt)

## Conclusion

Text Processing & Localization Helpers form a layered pre-rendering surface: the reader's container chain applies script simplification, junk cleanup, and user rules; translation services provide machine-learning or dictionary-driven substitution behind a uniform `TranslationService` contract; import/export utilities turn raw text into durable EPUBs with atomic writes; and bilingual colors make parallel originals and translations visually distinct everywhere the reader renders text.

Security considerations matter most around evaluating untrusted fixes and loading native-like components:

- Text-fix rules run on arbitrary HTML fragments; the engine always escapes replacements and only normalizes, never evaluates the whole document as code.
- Regex-enabled rules accept arbitrary Java patterns from users; `TextFixTransfer.encode`/`decode` bound file size, rule count, and find/replace lengths, rejecting oversized uploads.
- Qt override files are bounded (16 MiB) and swapped atomically; malformed or corrupted archives trigger `openOrRepairQtdb` header checks and re-extraction from `.qtgz`, never a live corrupt index.
- ONNX model files carry committed digests; verification failures abort before replacing the working directory, so unverified weights never execute.
- Downloaders follow redirects without attaching secret keys; model metadata queries the public API tree endpoint, and updates require explicit action rather than silent auto-download.
- All persisted user data (rule DB, Qt preferences, web novel database, import preferences, bilingual colors) is isolated in dedicated databases or preference namespaces, keeping these tools removable without touching the primary `LiseurDatabase` or sync accounts.

Cross-reference the **Translation** section for shared service discovery, caching keys, and terminology glossary mechanics, and the **Vocabulary** section for term persistence and tokenization boundaries. New translators should extend `TranslationService` and register themselves through the flavor-specific factory so both `play` and `foss` builds discover them; new fix pipelines should wrap the publication container like `TextFixFeature.wrap` and apply only to XHTML resources, returning the original container for non-HTML paths.

[No sources needed since this section summarizes findings already cited]

## Appendices

### Example: writing a text-fix rule

1. Highlight the unwanted text in the page.
2. Open the selection bar and choose the word-fix action.
3. The dialog auto-fills the find field with the highlighted text; fill or leave blank the replace field (blank removes).
4. Choose scope: every book or this book only.
5. Save to persist the rule into `mytextfix.db`; toggle the rule from the manager screen in Reading settings.
6. Reload the page or open a different chapter for the correction to apply; rule application is read from the snapshot taken at open time.

**Section sources**
- [TextFixRuleDialog.kt](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixRuleDialog.kt)
- [TextFixManagerScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixManagerScreen.kt)
- [TextFixData.kt:1-75](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixData.kt#L1-L75)

### Example: loading a Qt dictionary

1. Place the packed index as `assets/myqt/qt_dict.qtgz` and its fingerprint metadata as `assets/myqt/qt_dict.meta`.
2. Run the packaging script (`QT Translator/pack_qt_bin.py`) to produce the compressed index.
3. On first use, `QtDictStore.openOrRepairQtdb` extracts it into `files/myqt/qt_dict_<fingerprint>.bin` and verifies the magic, version, fingerprint, and section-directory bounds.
4. Import override files through `QtTranslationService.importOverride(kind, uri)` from Settings; each import bumps the override revision so readers and display translators re-translate immediately.

**Section sources**
- [QtBinaryDict.kt](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtBinaryDict.kt)
- [QtTranslationService.kt:1-149](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtTranslationService.kt#L1-L149)

### Example: running a web-novel chapter split and import

1. In the library menu, choose "Import text books".
2. Pick a file through SAF; the controller reads a bounded stream and detects the encoding.
3. Configure chapter splitting — choose a built-in heading pattern or paste a regex.
4. Preview the result, then enable "auto clean during import" if you want title echoes, known ad patterns, and repeated statistics removed before the EPUB is assembled.
5. Confirm to build the EPUB atomically and add it through `importExternalBook`.

**Section sources**
- [ImportController.kt:1-80](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportController.kt#L1-L80)
- [ImportCleaner.kt:1-80](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportCleaner.kt#L1-L80)

### Example: enabling bilingual color mapping

1. Enable MoxhiMT or QT Translator and toggle bilingual mode.
2. Under the bilingual row, open "Original color" and "Translation color".
3. Adjust the RGB sliders or type a hex code; press Reset to return to the reader theme foreground.
4. The selection persists in SharedPreferences `bilingual_colors`; existing translated pages re-styled in place through `PageSwaps.setColors`, and Focus Reading derives its colors from the same preference.

**Section sources**
- [BilingualColorSettings.kt](file://app/src/main/kotlin/com/chmouel/liseur/bilingualcolors/BilingualColorSettings.kt)
- [BilingualColors.kt](file://app/src/main/kotlin/com/chmouel/liseur/bilingualcolors/BilingualColors.kt)

### Extension points for new translators

Implement `TranslationService` and expose:

- A stable `id` (avoid colliding with `"myqt"` and `"moxhimi"` families).
- `targets(source)` declaring accepted source→target pairs.
- `sources()` and `usesContext(settings)` if the service benefits from preceding sentences.
- `model(settings)` returning an identity string that changes whenever behavior changes, so the reader invalidates the cache.
- `configured` emitting readiness so the UI shows a setup button before the model is available.
- `SettingsRows(onManageServices, onOpenPage)` for configuration UI registered alongside existing rows.

Register the instance in the flavor-specific translation feature factory so both `play` and `foss` builds resolve it through `ServiceTranslate.services`. To participate in display-only translation for web novels, exclude yourself from keyword translation providers and rely on the display provider selection logic if your service does not consume the reading context.

**Section sources**
- [MoxhiTranslationService.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTranslationService.kt#L1-L200)
- [QtTranslationService.kt:1-149](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtTranslationService.kt#L1-L149)
- [ServiceTranslate.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/translate/ServiceTranslate.kt#L1-L120)