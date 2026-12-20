# Qt Binary Dictionary Integration

<cite>
**Referenced Files in This Document**
- [QtEngine.kt](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtEngine.kt)
- [QtBinaryDict.kt](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtBinaryDict.kt)
- [QtLuatNhan.kt](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtLuatNhan.kt)
- [QtNumberRules.kt](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtNumberRules.kt)
- [QtPreferences.kt](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtPreferences.kt)
- [QtSettingsRows.kt](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtSettingsRows.kt)
- [QtTranslationService.kt](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtTranslationService.kt)
- [QtEngineTest.kt](file://app/src/test/kotlin/com/chmouel/liseur/myqt/QtEngineTest.kt)
- [QtBinaryDictTest.kt](file://app/src/test/kotlin/com/chmouel/liseur/myqt/QtBinaryDictTest.kt)
- [myqt.md](file://docs/fork/myqt.md)
- [ReaderScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt)
- [WebNovelDisplayTranslator.kt](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelDisplayTranslator.kt)
- [WebNovelQueryTranslator.kt](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelQueryTranslator.kt)
- [WebNovelScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelScreen.kt)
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
9. [Security Considerations](#security-considerations)
10. [Conclusion](#conclusion)

## Introduction
This document explains the `myqt` module, an on-device Chinese (Simplified and Traditional) to Vietnamese Quick Translator. It is implemented in pure Kotlin/JVM, uses a memory-mapped binary dictionary (`QTDB` v1) shipped as a gzipped `.qtgz` asset, and provides:

- Offline bilingual lookup and word translation with sub-millisecond per-line latency.
- A Lua-like rule engine (`LuatNhan`) for suffix/infix/prefix grammar rules and diacritics/tokenization behavior.
- A number-to-text normalization subsystem (`Rules_Number`) that converts digits, dates, and classifier phrases into spelled-out words — essential for TTS readability and search indexing.
- User-loadable override dictionaries for names, VietPhrase, and LuatNhan rules.
- Configuration exposed via `QtPreferences` and a Compose settings UI in `QtSettingsRows`.
- A public API surface (`QtTranslationService`) used by the reader's smart text actions and the definition sheet.

The module ships a base dictionary automatically and expects users to import user overrides manually from plain text files via Safe Action Framework (SAF).

## Project Structure
The `myqt` module lives under `app/src/main/kotlin/com/chmouel/liseur/myqt/`, with tests under the matching test source set and bundled resources under `assets/myqt/`.

```mermaid
graph TB
    subgraph "Assets"
        ASSET_QTGZ["myqt/qt_dict.qtgz<br/>(gzipped QTDB v1, ~11.85 MB)"]
        META["myqt/qt_dict.meta<br/>(fingerprint + counts)"]
    end

    subgraph "myqt package"
        STORE["QtDictStore<br/>unpack .part → qt_dict_<fp>.bin<br/>read-only mmap"]
        BIN["QtBinaryDict / QtIndexedTable"]
        SRC["QtCompositeSource"]
        ENGINE["QtEngine"]
        RULES["QtNumberRules"]
        LUAT["QtLuatNhan"]
        PREFS["QtPreferences"]
        SERVICE["QtTranslationService"]
        UI["QtSettingsRows"]
    end

    subgraph "Consumers"
        READER["ReaderScreen<br/>(settingsRevision observer)"]
        WEBDISP["WebNovelDisplayTranslator<br/>(priority #1 for zh→vi)"]
        WEBQUERY["WebNovelQueryTranslator<br/>(excludes myqt)"]
        SHEET["TranslationSheet"]
    end

    ASSET_QTGZ --> STORE
    META --> STORE
    STORE --> BIN
    STORE --> PREFS
    BIN --> SRC
    SRD --> ENGINE
    RULES --> ENGINE
    LUAT --> ENGINE
    ENGINE --> SERVICE
    PREFS --> SERVICE
    PREFS --> UI
    UI --> STORE
    SERVICE --> READER
    SERVICE --> WEBDISP
    SERVICE --> WEBQUERY
    SERVICE --> SHEET
```

**Diagram sources**
- [QtBinaryDict.kt:380-601](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtBinaryDict.kt#L380-L601)
- [QtEngine.kt:1-40](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtEngine.kt#L1-L40)
- [QtLuatNhan.kt:1-30](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtLuatNhan.kt#L1-L30)
- [QtNumberRules.kt:1-30](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtNumberRules.kt#L1-L30)
- [QtPreferences.kt:1-40](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtPreferences.kt#L1-L40)
- [QtTranslationService.kt:1-60](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtTranslationService.kt#L1-L60)

**Section sources**
- [QtBinaryDict.kt:380-601](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtBinaryDict.kt#L380-L601)
- [myqt.md:1-117](file://docs/fork/myqt.md#L1-L117)

## Core Components
- `QtBinaryDict` — parses the `QTDB` v1 binary container, validates magic/header/version/fingerprint, exposes 8 dictionary sections, and provides `hasValidHeader`, `fromGzipStream`, plus metadata helpers.
- `QtIndexedTable` — immutable, lock-free, absolute-index read-only indexed lookup table over a `ByteBuffer`; every read uses explicit offsets so concurrent threads never contend.
- `QtMemoryTable` — in-memory, first-char-bucketed longest-match table for small user overrides and tests.
- `QtDictStore` — unpacks the gzipped asset atomically (`qt_dict_<fp>.bin`), memory-maps it read-only, caches a single instance, loads user overrides, and enforces a 16 MiB size limit.
- `QtEngine` — pure-Kotlin translation engine supporting `VIETPHRASE` and `HAN_VIET` modes, style (`CLASSIC`/`MODERN`), extended names, particle dropping, punctuation normalization, and sentence/dialogue capitalization.
- `QtLuatNhan` — Lua-style rule matcher for suffix (`{0}妻子=vợ của {0}`) and infix/prefix (`一边{0}一边=vừa {0} vừa`, `我的{0}={0} của ta`) rules.
- `QtNumberRules` — compiled and indexed matcher for numeric/date/unit rules (`<n:a-b>`, `<y:a-b>`, `<L>`) with Han digit support and specificity ordering.
- `QtPreferences` — fork-isolated `SharedPreferences("myqt")` with shared live `StateFlow`s and `overrideRevision`/`settingsRevision` counters.
- `QtSettingsRows` — Compose settings UI exposing mode, style, toggles, and SAF import/clear for overrides.
- `QtTranslationService` — `TranslationService` implementation implementing `id = "myqt"`, `zh -> vi` only, model fingerprinting, and caching.

**Section sources**
- [QtBinaryDict.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtBinaryDict.kt#L1-L200)
- [QtEngine.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtEngine.kt#L1-L200)
- [QtLuatNhan.kt:1-132](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtLuatNhan.kt#L1-L132)
- [QtNumberRules.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtNumberRules.kt#L1-L200)
- [QtPreferences.kt:1-134](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtPreferences.kt#L1-L134)
- [QtTranslationService.kt:1-149](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtTranslationService.kt#L1-L149)

## Architecture Overview
The runtime pipeline is a strict layered composition: asset unpacking → mmap → parse → composite source → engine → service. The engine layer resolves tokens through number rules, Lua rules, layered longest-match tables (names vs VietPhrase), then pinyin fallback.

```mermaid
sequenceDiagram
    participant Caller as "Caller (e.g., ReaderScreen)"
    participant Service as "QtTranslationService"
    participant Store as "QtDictStore"
    participant Mmap as "RandomAccessFile.map READ_ONLY"
    participant Parse as "QtBinaryDict"
    participant Source as "QtCompositeSource"
    participant Engine as "QtEngine"

    Caller->>Service: translate(passage, source, target, context, book)
    Service->>Service: model() computes v2-fp-mode-style-ext-drop-ov
    Service->>Store: openBaseDict() (cached)
    Store->>Mmap: map file qt_dict_<fp>.bin read-only
    Mmap-->>Store: mapped ByteBuffer
    Store->>Parse: new QtBinaryDict(buffer)
    Parse-->>Store: sections (vietPhrase, namesCore, phienAm, luatNhan, rulesNumber, pronouns)
    Store-->>Service: QtBinaryDict
    Service->>Service: engine() builds QtEngine(QtCompositeSource(dict, overrides))
    Service->>Engine: translate(simplified, preferences.options())
    Engine->>Engine: Rules_Number.matchAt
    Engine->>Engine: LuatNhan.matchInfix/matchSuffix
    Engine->>Source: matchBestToken (Names vs VietPhrase)
    Engine-->>Service: translated line
    Service-->>Caller: String
```

**Diagram sources**
- [QtTranslationService.kt:60-149](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtTranslationService.kt#L60-L149)
- [QtBinaryDict.kt:201-379](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtBinaryDict.kt#L201-L379)
- [QtEngine.kt:41-200](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtEngine.kt#L41-L200)

## Detailed Component Analysis

### QtBinaryDict and QTDB v1 Bundle Loading
`QtBinaryDict` wraps a big-endian `ByteBuffer` and validates the `QTDB` header magic, version (`1`), and fingerprint before reading the section directory. It exposes eight sections (`vietPhrase`, `modernOverride`, `namesCore`, `namesExt`, `phienAm`, `luatNhan`, `rulesNumber`, `pronouns`). `QtIndexedTable` performs binary search within a pre-sorted bucket and returns `QtMatch` values; every access is index-based (`get`, `getInt`, `getShort`) so no thread-local state changes occur. `QtDictStore.openOrRepairQtdb` checks `hasValidHeader` before reuse, removes stale fingerprints, writes to a `.part` file, and atomically `renameTo`s it; any parse or `OutOfMemoryError` triggers a repair-and-unpack path. Gzip assets are unpacked through `fromGzipStream`, and the base asset name was changed to `.qtgz` to avoid AAPT2 stripping `.gz`.

```mermaid
flowchart TD
    Start(["openOrRepairQtdb"]) --> Check["hasValidHeader(target, expectedFingerprint)"]
    Check -->|Valid| Map["RandomAccessFile.map READ_ONLY"]
    Check -->|Invalid| Repair["delete target, ensureFile(forceUnpack=true)"]
    Repair --> Unpack["copyFromAsset(asset 'myqt/qt_dict.qtgz') to .part"]
    Unpack --> Rename["Files.move(REPLACE_EXISTING)"]
    Rename --> Map
    Map --> Parse["new QtBinaryDict(mappedBuffer)"]
    Parse --> Sections["Read sections dict / kv list / phienAm"]
    Sections --> End(["Return QtBinaryDict"])
```

**Diagram sources**
- [QtBinaryDict.kt:520-601](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtBinaryDict.kt#L520-L601)
- [QtBinaryDict.kt:380-520](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtBinaryDict.kt#L380-L520)

Key responsibilities:
- Header validation and version gating.
- Section-directory parsing and per-section offset resolution.
- KV-list and `phienAm` decoding.
- Atomic unpacking and repair-on-error semantics.
- 16 MiB override size bound via `MAX_QT_OVERRIDE_BYTES` and `readBoundedUtf8`.

**Section sources**
- [QtBinaryDict.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtBinaryDict.kt#L1-L200)
- [QtBinaryDict.kt:380-601](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtBinaryDict.kt#L380-L601)

### QtEngine Entry Point and Translation Pipeline
`QtEngine.translate(text, options)` is the main entry point. It splits on `\n`, delegates to `translateHanVietLine` or `translateVietPhraseLine` based on `options.mode`, and formats output tokens. Per-line logic:

1. Number rule match (`Rules_Number`).
2. Infix/suffix prefix-subject rule match (`LuatNhan`).
3. Best token match across layered tables: `userNames` > `namesCore` > `namesExt` for names, and `userVietPhrase` > `modernOverride` > `base vietPhrase` for phrases. Pronouns fall back after subject resolution.
4. Punctuation normalization (`PUNCT_MAP`), ASCII word scanning, optional particle drop (`的/了/着` when length 1 and no user override exists at that position).
5. Fallback to `phienAm` single-character readings, producing spaced output.

`QtMode` controls `HAN_VIET` (character-by-character pinyin with spacing) versus `VIETPHRASE`. `QtStyle` switches between `CLASSIC` and `MODERN` outputs. `QtOptions` carries `useExtendedNames` and `dropParticles`.

```mermaid
flowchart TD
    Entry(["translate(line, options)"]) --> Empty{"line empty?"}
    Empty -->|Yes| ReturnEmpty(["Return empty"])
    Empty -->|No| Mode{"mode == HAN_VIET?"}
    Mode -->|Yes| HV["translateHanVietLine"]
    Mode -->|No| VP["translateVietPhraseLine"]
    VP --> Num{"Rules_Number.matchAt?"}
    Num -->|Yes| AddNum["Append normalized number"]
    Num -->|No| Infix{"LuatNhan.matchInfix?"}
    Infix -->|Yes| AddInfix["Append infix result"]
    Infix -->|No| Token["matchBestToken (Names vs VietPhrase)"]
    Token --> Found{"Found?"}
    Found -->|No| Punct{"PUNCT_MAP match?"}
    Punct -->|No| Ascii{"ASCII word char?"}
    Ascii -->|Yes| AppendAscii["Append ascii word"]
    Ascii -->|No| Particle{"dropParticles && DROP_PARTICLES?"}
    Particle -->|Yes| Skip["pos++"]
    Particle -->|No| PhienAm["Fallback phienAm[ch]"]
    PhienAm --> Format["formatTokens(capitalizeStart)"]
    Format --> Done(["Return line"])
```

**Diagram sources**
- [QtEngine.kt:41-200](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtEngine.kt#L41-L200)

**Section sources**
- [QtEngine.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtEngine.kt#L1-L200)

### QtLuatNhan — Lua-Based Rule Processing
`QtLuatNhan` compiles base rules plus user-provided rules into two buckets: suffix rules grouped by their leading character (sorted longest-first) and infix rules grouped by their leading character (sorted by combined prefix+suffix length). User rules are inserted first so exact pattern ties win over built-in rules. Key methods:

- `matchSuffix(text, afterSubjectPos, subjectTranslated)` — matches a literal suffix following a subject token.
- `matchInfix(text, startPos, translateInner, matchSubjectAt)` — matches prefix+subject+suffix patterns, recursively translating inner spans bounded by clause breakers.
- `findSuffixWithinClause(text, innerStart, suffix)` — scans up to `MAX_INFIX_SPAN` respecting `CLAUSE_BREAKERS` (`\n`, `\r`, `，`, `。`, `！`, `？`, `；`, `：`, `“`, `”`, `「`, `」`).

Placeholder replacement is `{0}`. This engine drives diacritics-aware normalization and phrase-level reordering without touching the binary index.

**Section sources**
- [QtLuatNhan.kt:1-132](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtLuatNhan.kt#L1-L132)

### QtNumberRules — Number-to-Text Normalization
`QtNumberRules` compiles `<n:a-b>` (numbers), `<y:a-b>` (decimal digits), and `<L>` (classifiers) into regexes with group kinds (`NUMBER`, `DECIMAL_DIGITS`, `CLASSIFIER`). Rules are sorted by `specificity` computed as `literalCount * 10 + pattern.length`, then bucketed by first literal character. At runtime `matchAt` queries the char bucket, and if none matches but the start character is numeric, falls back to digit-start rules. Groups are formatted through `formatNumberToken` and `formatDecimalDigits`, falling back to `CLASSIFIER_MAP` for classifiers. Han digit mapping supports both full and simple forms. The `EMPTY` sentinel allows callers without rules.

Why it matters:
- TTS: converting "第123章" to "Chương 123" yields natural speech rather than reading digit-by-digit.
- Search: spelling out numbers normalizes variants so "123", "一二三", and "第123章" can be indexed consistently.
- Formatting: dates, decimals, and unit/classifier combinations produce locale-friendly rendered strings.

**Section sources**
- [QtNumberRules.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtNumberRules.kt#L1-L200)

### QtPreferences and Settings Rows
`QtPreferences(context)` holds fork-isolated preferences under `SharedPreferences("myqt")`, exposes `StateFlow` values (`mode`, `style`, `useExtendedNames`, `dropParticles`, `bilingual`, `italicDialogue`, `overrideRevision`, `settingsRevision`), and provides `options()` that materialize a `QtOptions` snapshot. Every setter writes and increments `settingsRevision`; `bumpOverrideRevision` bumps both `overrideRevision` and `settingsRevision` synchronously to force cache invalidation. Shared state maps keep one live `MutableStateFlow` per key across instances.

`QtSettingsRows(service)` is the Compose settings screen: it binds mode selection (segmented choice `VIETPHRASE`/`HAN_VIET`), style (only shown in `VIETPHRASE`), toggles (`extended_names`, `drop_particles`, `bilingual`, `italic`), bilingual color rows, and override management (import via `OpenDocument` launcher, count display per `QtOverrideKind`, clear, and failure status handling). It consumes `service.preferences` flows and calls `service.importOverride`/`clearOverride`. `QtOverrideKind.entries` cover `NAMES`, `VIETPHRASE`, and `LUAT_NHAN` files.

**Section sources**
- [QtPreferences.kt:1-134](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtPreferences.kt#L1-L134)
- [QtSettingsRows.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtSettingsRows.kt#L1-L200)

### QtTranslationService — Public API Surface
`QtTranslationService` implements the upstream `TranslationService` contract. Notable behavior:

- `id = "myqt"`, label/summary/icons, `detectsLanguage = false`, `configured = flowOf(true)`.
- `sources()` returns `{"zh"}`, `targets` returns `{"vi": Ready}` only when input source matches `zh`.
- `model(s)` builds a cache key prefixed with `v2-` including fingerprint, mode, style, `ext`, `dp`, and `ov` (override revision).
- `translate(passage, source, target, context, book)` rejects unsupported source/target languages, converts to Simplified Chinese using `MoxhiTextConverter` (asset `mymoxhimt/trad_simp.txt`) on `Dispatchers.IO`, and calls `engine().translate(...)`.
- Error handling re-throws `CancellationException` and `TranslationError` untouched; any other `Throwable` becomes `TranslationError.Failed("myqt ...")`.
- Caching: `cachedEngine` holds `(overrideRevision, QtEngine)` pair; the `synchronized(engineLock)` block double-checks after acquiring the lock so a concurrent import does not discard a freshly created engine.
- `importOverride(kind, uri)` opens the SAF URI stream, delegates to `store.importOverride`, and bumps `overrideRevision`.
- `clearOverride(kind)` clears the stored file and bumps `overrideRevision`.

Integration points (with consumers):
- `ReaderScreen` observes `QtPreferences.settingsRevision` to refresh page translations.
- `WebNovelDisplayTranslator` puts `QtTranslationService.ID` at priority `#1` for zh→vi auto-display and bypasses the ONNX `concurrencyGate`, attaching a `qtRevision` snapshot field.
- `WebNovelQueryTranslator` excludes `QtTranslationService.ID` from keyword search translation providers.
- `WebNovelScreen` observes `settingsRevision` in `DisplayTranslateBar`.

```mermaid
classDiagram
    class TranslationService {
        <<interface>>
        +id : String
        +label
        +summary
        +icon
        +detectsLanguage : Boolean
        +configureFlow
        +destination(s) : String?
        +owner(s) : String?
        +model(s) : String
        +sources() Set~String~
        +targets(source) Map~String,PairState~
        +translate(passage,source,target,context,book) String
        +SettingsRows(onManage,onOpen)
    }

    class QtTranslationService {
        +id : String = "myqt"
        +detectedLanguage : false
        +translations : Flow<Boolean> = flowOf(true)
        +store : QtDictStore
        +cachedEngine : Pair<Int,QtEngine>?
        +preferences : QtPreferences
        +bilingual : StateFlow<Boolean>
        +italicDialogue : StateFlow<Boolean>
        +sources()
        +targets(source)
        +model(s) : String
        +translate(passage,source,target,context,book) : String
        +importOverride(kind,uri) Int
        +clearOverride(kind)
        +SettingsRows(onManage,onOpen)
        -engine() QtEngine
    }

    class QtDictStore {
        +meta : QtDictMeta
        +openBaseDict() QtBinaryDict
        +overrideCount(kind) Int
        +loadOverrides() QtUserOverrides
        +importOverride(kind,stream) Int
        +clearOverride(kind)
    }

    class QtBinaryDict {
        +fingerprint : String
        +vietPhrase : QtLookupTable
        +modernOverride : QtLookupTable
        +namesCore : QtLookupTable
        +namesExt : QtLookupTable
        +phienAm : Map
        +luatNhan : List<Pair>
        +rulesNumber : List<Pair>
        +pronouns : Map
    }

    class QtEngine {
        +translate(text,options) String
        -translateHanVietLine(line) String
        -translateVietPhraseLine(line,options,allowInfix,capitalizeStart) String
        -matchBestToken(line,pos,options) QtMatch?
    }

    TranslationService <|.. QtTranslationService
    QtTranslationService --> QtDictStore : "uses"
    QtTranslationService --> QtEngine : "builds & caches"
    QtEngine --> QtBinaryDict : "reads sections"
```

**Diagram sources**
- [QtTranslationService.kt:1-149](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtTranslationService.kt#L1-L149)
- [QtBinaryDict.kt:201-379](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtBinaryDict.kt#L201-L379)
- [QtEngine.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtEngine.kt#L1-L200)

Concrete usage examples (paths to reference implementations):
- Load a Qt dictionary file: see `openOrRepairQtdb` unpack path and `hasValidHeader` header check.
- Look up a term: `QtEngine.translate("萧炎微微一笑，她说道。", QtOptions(style = QtStyle.CLASSIC, useExtendedNames = true))` and the assertion-based harness in the test file.
- Run a Lua rule chain against raw text: `QtLuatNhan(luatNhan, userLuatNhan)` followed by `translate(...)` where `{0}的妻子` and `一边{0}一边` patterns apply.
- Enable number spelling in settings: toggle `drop_particles` and `bilingual` through `QtSettingsRows`; number spelling is always active when rules exist because `QtNumberRules.matchAt` participates unconditionally in the `VIETPHRASE` pipeline.

**Section sources**
- [QtTranslationService.kt:60-149](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtTranslationService.kt#L60-L149)
- [QtEngineTest.kt:1-169](file://app/src/test/kotlin/com/chmouel/liseur/myqt/QtEngineTest.kt#L1-L169)

## Dependency Analysis
The module has minimal external dependencies beyond Android SDK primitives, kotlinx-coroutines, and a small Moxhi text converter asset. Internal coupling is one-directional:

```mermaid
graph LR
    SERVICE["QtTranslationService"] --> PREFS["QtPreferences"]
    SERVICE --> STORE["QtDictStore"]
    STORE --> BIN["QtBinaryDict"]
    BIN --> IDX["QtIndexedTable"]
    STORE --> MEM["QtMemoryTable"]
    ENGINE["QtEngine"] --> NUM["QtNumberRules"]
    ENGINE --> LUAT["QtLuatNhan"]
    ENGINE --> COMP["QtCompositeSource"]
    COMP --> BIN
    COMP --> MEM
```

**Diagram sources**
- [QtTranslationService.kt:1-149](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtTranslationService.kt#L1-L149)
- [QtBinaryDict.kt:201-379](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtBinaryDict.kt#L201-L379)
- [QtEngine.kt:1-40](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtEngine.kt#L1-L40)

Consumer couplings:
- `ReaderScreen` subscribes to `QtPreferences.settingsRevision`.
- `WebNovelDisplayTranslator` orders `QtTranslationService.ID` as priority `#1` for zh→vi and strips `concurrencyGate`.
- `WebNovelQueryTranslator` explicitly excludes `QtTranslationService.ID`.
- `WebNovelScreen` observes `settingsRevision` in the translation bar.

**Section sources**
- [ReaderScreen.kt:3052-3070](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L3052-L3070)
- [WebNovelDisplayTranslator.kt:84-89](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelDisplayTranslator.kt#L84-L89)
- [WebNovelQueryTranslator.kt:180](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelQueryTranslator.kt#L180)
- [WebNovelScreen.kt:1684-1685](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelScreen.kt#L1684-L1685)

## Performance Considerations
- **Binary dictionary size**: the unpacked `qt_dict_<fp>.bin` is about 35 MB, with the compressed asset at roughly 11.85 MB. Memory-mapping read-only avoids copying into heap. On low-memory devices, the `OutOfMemoryError` branch in `openOrRepairQtdb` forces a rebuild path.
- **Index lookup cost**: `QtIndexedTable.findLongestMatch` is O(log n) per table with fixed allocations and no `position()` mutation, enabling safe parallel reads from `mywebnovel`.
- **Rule compilation**: `compileRule` emits a single `Regex` per rule; `specificity` ensures deterministic ordering. Heavy regex sets increase cold-start CPU cost.
- **Caching**: `QtTranslationService` caches the compiled `QtEngine` keyed by `overrideRevision`, while `QtPreferences.settingsRevision` pushes recomputation downstream. The `v2-` model prefix invalidates stale cached translation strings whenever algorithmic flags change.
- **Throughput**: benchmarks run approximately 500 lines in ~44 ms (≈ 0.089 ms per line) on the referenced device, confirming the sub-millisecond budget cited in the documentation.

## Troubleshooting Guide
Common issues and remediation paths derived from the code and release notes:

- **Dictionary mismatch or corrupted bundle**: `hasValidHeader` rejects wrong magic/version/fingerprint or out-of-bounds section directories. `openOrRepairQtdb` detects this, removes stale `.bin` files, re-unpacks from the asset, and retries. If the initial map fails, the catch blocks trigger `repairAndParse`.
- **Override too large**: imports bounded by `readBoundedUtf8(MAX_QT_OVERRIDE_BYTES = 16 MiB)` throw `QtOverrideTooLargeException`; `QtSettingsRows` surfaces `TOO_LARGE`.
- **Override empty**: `parseUserOverrideEntries` skips blank/comment lines and requires `key=value`; empty results throw `QtOverrideEmptyException`.
- **Particle drop surprises**: single-char `的/了/着` items are skipped unless overridden in `userNames`/`userVietPhrase`; add an explicit override to force inclusion.
- **Cache not refreshing**: ensure `QtPreferences.settingsRevision` or `overrideRevision` is bumped after changing toggles or importing/clearing overrides; consumers watch these flows for immediate re-translates.
- **AAPT2 stripping `.gz`**: the asset was renamed to `.qtgz`; confirm the asset name in `QtDictStore` matches.

**Section sources**
- [QtBinaryDict.kt:520-601](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtBinaryDict.kt#L520-L601)
- [QtSettingsRows.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtSettingsRows.kt#L1-L200)
- [QtEngine.kt:120-200](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtEngine.kt#L120-L200)

## Security Considerations
Because `myqt` trusts arbitrary user-provided dictionary archives, the following guards are enforced:

- **Size bounding**: `readBoundedUtf8(input, MAX_QT_OVERRIDE_BYTES)` aborts reads beyond 16 MiB with a typed exception instead of inflating memory indefinitely.
- **Atomic writes**: overrides are written to a `.part` file and replaced atomically with `Files.move(..., REPLACE_EXISTING)`; on any error the `.part` is deleted, preventing a half-written dictionary.
- **Header vetting**: `QtBinaryDict.hasValidHeader` validates magic bytes, version, and section-directory bounds before any further parsing, rejecting malformed or truncated binaries early.
- **Parsing isolation**: index lookups never call back into user code during matching; user content is parsed once into static data structures (tables, lists, regexes) and used purely as data.
- **Resource limits**: the base asset is unpacked only once and cached; repeated imports do not re-unpack unless a header check fails.

When loading untrusted dictionary archives, restrict the import source to known, signed feeds and validate SHA-256 fingerprints against a trusted manifest before calling `store.importOverride`, mirroring the existing `expectedFingerprint` path used for base bundles.

[No sources needed since this section provides general security guidance derived from the guarded behaviors documented above]

## Conclusion
The `myqt` integration delivers a fast, fully offline Chinese→Vietnamese lookup layer backed by a memory-mapped `QTDB` v1 index. Its architecture cleanly separates bundle packing (`pack_qt_bin.py`), binary parsing (`QtBinaryDict`), rule engines (`QtLuatNhan`, `QtNumberRules`), the translation pipeline (`QtEngine`), configuration (`QtPreferences`, `QtSettingsRows`), and the consumer-facing API (`QtTranslationService`). Correct integration hinges on atomic unpacking, header validation, bounded overrides, and proper cache-key revisioning so that readers and web-novel translators react instantly to setting changes. For producers, shipping the `.qtgz` asset and ensuring the base dictionary fingerprint aligns with the embedded metadata is the primary packaging concern; for operators, sizing and validating user overrides remains the most important ongoing operational task.