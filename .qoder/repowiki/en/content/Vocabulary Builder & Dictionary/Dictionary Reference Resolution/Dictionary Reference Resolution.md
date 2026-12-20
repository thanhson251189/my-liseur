# Dictionary Reference Resolution

<cite>
**Referenced Files in This Document**
- [DictionaryUrl.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/DictionaryUrl.kt)
- [WiktionaryEditions.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/WiktionaryEditions.kt)
- [DictionaryReference.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/DictionaryReference.kt)
- [Wiktionary.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/Wiktionary.kt)
- [WiktionaryClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryClient.kt)
- [WiktionaryHtml.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryHtml.kt)
- [WiktionaryTranslations.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryTranslations.kt)
- [OfflineDictionary.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/OfflineDictionary.kt)
- [StarDict.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/StarDict.kt)
- [DefinitionQuery.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/DefinitionQuery.kt)
- [DefinitionSheet.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/DefinitionSheet.kt)
- [VocabularyDefinition.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/VocabularyDefinition.kt)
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
This document describes the Dictionary Reference Resolution subsystem. It explains how a word lookup request is dispatched through the `DictionaryReference` abstraction, how each resolver (offline StarDict packs and online Wiktionary editions) produces a `DefinitionResult` shape, and how the presentation layer (`DefinitionSheet`) displays definitions, translations, and actions. It also covers URL construction for dictionary servers, edition selection and fallback, retry-and-fallback behavior on remote pages, offline `.adb`/`.idx` bundle loading, case folding and prefix matching, batched queries with caching and cancellation, and the flow from definition results back into vocabulary capture and review screens.

## Project Structure
The subsystem lives under `com.chmouel.liseur.reader.dictionary`, with shared domain types under `com.chmouel.liseur.domain`. The layers are:

- Domain: `DictionaryUrl`, `WiktionaryEditions`.
- Abstraction + resolvers: `DictionaryReference`, `OfflineDictionary`, `StarDict`.
- Online resolver: `WiktionaryClient` plus `Wiktionary` JSON parsing, `WiktionaryHtml` Parsoid HTML parsing, and `WiktionaryTranslations` translation-table parsing.
- Service layer: `DefinitionQuery` builds the query and its fallback words.
- Presentation: `DefinitionSheet` composable that renders results and drives lookups.
- Vocabulary integration: `VocabularyDefinition` converts structured entries to lines suitable for vocabulary lists.

```mermaid
graph TB
    subgraph "Domain"
        DU["DictionaryUrl"]
        WE["WiktionaryEditions"]
    end

    subgraph "Abstraction + Resolvers"
        DR["DictionaryReference"]
        OD["OfflineDictionary"]
        SD["StarDict"]
    end

    subgraph "Online Resolver"
        WC["WiktionaryClient"]
        WK["Wiktionary (JSON)"]
        WH["WiktionaryHtml"]
        WT["WiktionaryTranslations"]
    end

    subgraph "Service Layer"
        DQ["DefinitionQuery"]
    end

    subgraph "Presentation"
        DS["DefinitionSheet"]
        VD["VocabularyDefinition"]
    end

    DS --> DQ
    DQ --> OD
    DQ --> WC
    OD --> SD
    WC --> DU
    WC --> WE
    WC --> WH
    WC --> WT
    WK --> DR
    WH --> DR
    DS --> DU
    DS --> WE
    DS --> VD
    VD --> SD
```

**Diagram sources**
- [DictionaryUrl.kt:1-82](file://app/src/main/kotlin/com/chmouel/liseur/domain/DictionaryUrl.kt#L1-L82)
- [WiktionaryEditions.kt:1-84](file://app/src/main/kotlin/com/chmouel/liseur/domain/WiktionaryEditions.kt#L1-L84)
- [DictionaryReference.kt:1-92](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/DictionaryReference.kt#L1-L92)
- [OfflineDictionary.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/OfflineDictionary.kt#L1-L200)
- [StarDict.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/StarDict.kt#L1-L200)
- [WiktionaryClient.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryClient.kt#L1-L200)
- [Wiktionary.kt:1-84](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/Wiktionary.kt#L1-L84)
- [WiktionaryHtml.kt:1-175](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryHtml.kt#L1-L175)
- [WiktionaryTranslations.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryTranslations.kt#L1-L200)
- [DefinitionQuery.kt:1-42](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/DefinitionQuery.kt#L1-L42)
- [DefinitionSheet.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/DefinitionSheet.kt#L1-L200)
- [VocabularyDefinition.kt:1-25](file://app/src/main/kotlin/com/chmouol/liseur/reader/dictionary/VocabularyDefinition.kt#L1-L25)

**Section sources**
- [DictionaryUrl.kt:1-82](file://app/src/main/kotlin/com/chmouel/liseur/domain/DictionaryUrl.kt#L1-L82)
- [WiktionaryEditions.kt:1-84](file://app/src/main/kotlin/com/chmouel/liseur/domain/WiktionaryEditions.kt#L1-L84)
- [DictionaryReference.kt:1-92](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/DictionaryReference.kt#L1-L92)
- [OfflineDictionary.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/OfflineDictionary.kt#L1-L200)
- [StarDict.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/StarDict.kt#L1-L200)
- [WiktionaryClient.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryClient.kt#L1-L200)
- [Wiktionary.kt:1-84](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/Wiktionary.kt#L1-L84)
- [WiktionaryHtml.kt:1-175](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryHtml.kt#L1-L175)
- [WiktionaryTranslations.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryTranslations.kt#L1-L200)
- [DefinitionQuery.kt:1-42](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/DefinitionQuery.kt#L1-L42)
- [DefinitionSheet.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/DefinitionSheet.kt#L1-L200)
- [VocabularyDefinition.kt:1-25](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/VocabularyDefinition.kt#L1-L25)

## Core Components
- **DictionaryUrl**: Pure functions that build URLs for definitions, entry HTML, browser entry pages, and host names. It normalizes and enforces HTTPS, and encodes search terms.
- **WiktionaryEditions**: A curated list of supported Wiktionary language editions, plus helpers to resolve a stored base URL to an edition code.
- **DictionaryReference**: A small AST node representing a grammatical link extracted from a parsed sense; it enables cross-referencing between senses.
- **Definitions shape**: `DictionarySense`, `ResolvedDefinition`, and `DefinitionProblem` describe one sense with definitions and optional resolved references.
- **WiktionaryClient**: HTTP client over OkHttp that fetches JSON or Parsoid HTML, parses them into `DictionarySense`, resolves internal references up to a budget, and handles retries/fallbacks across endpoints and lowercase variants.
- **WiktionaryHtml**: Parses Parsoid HTML per language section and per part-of-speech, extracting definitions and grammatical links.
- **WiktionaryTranslations**: Extracts translation tables per section and merges inline tables with moved subpage sections.
- **OfflineDictionary**: Manages installed StarDict packs, selection by book language, download/import lifecycle, and lookup dispatch.
- **StarDict**: Loads `ifo`/`idx`/`syn`/`dict` files, performs case-folded prefix index lookup, inflection synonym fallback, HTML/plain entry parsing, and suggestions via edit distance.
- **DefinitionQuery**: Cleans selection text, computes fallback words based on grammar rules, and exposes the resulting query.
- **DefinitionSheet**: Composable UI that presents definitions, translates, opens external links, copies text, and drives queries.
- **VocabularyDefinition**: Converts offline and online results into flat definition lines consumed by vocabulary lists.

**Section sources**
- [DictionaryUrl.kt:1-82](file://app/src/main/kotlin/com/chmouel/liseur/domain/DictionaryUrl.kt#L1-L82)
- [WiktionaryEditions.kt:1-84](file://app/src/main/kotlin/com/chmouel/liseur/domain/WiktionaryEditions.kt#L1-L84)
- [DictionaryReference.kt:1-92](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/DictionaryReference.kt#L1-L92)
- [Wiktionary.kt:1-84](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/Wiktionary.kt#L1-L84)
- [WiktionaryClient.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryClient.kt#L1-L200)
- [WiktionaryHtml.kt:1-175](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryHtml.kt#L1-L175)
- [WiktionaryTranslations.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryTranslations.kt#L1-L200)
- [OfflineDictionary.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/OfflineDictionary.kt#L1-L200)
- [StarDict.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/StarDict.kt#L1-L200)
- [DefinitionQuery.kt:1-42](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/DefinitionQuery.kt#L1-L42)
- [DefinitionSheet.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/DefinitionSheet.kt#L1-L200)
- [VocabularyDefinition.kt:1-25](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/VocabularyDefinition.kt#L1-L25)

## Architecture Overview
The lookup request starts at the reader surface as a selected word and ends in either a local pack or a remote Wiktionary edition.

```mermaid
sequenceDiagram
    participant Reader as "ReaderViewModel / Reader UI"
    participant Sheet as "DefinitionSheet"
    participant Query as "DefinitionQuery"
    participant Offline as "OfflineDictionary"
    participant Stars as "StarDict"
    participant Client as "WiktionaryClient"
    participant Wiki as "Wiktionary REST/Parsoid"

    Reader->>Sheet: show(word, languages)
    Sheet->>Query: definitionQuery(original, displayed, language)
    Query-->>Sheet: DefinitionQuery(word, language) + fallbackWords()
    Sheet->>Offline: lookup(packs, languages, term)
    Offline->>Stars: matchFor() -> lookup(word)
    Stars-->>Offline: List<StarDictEntry>
    Offline-->>Sheet: Result<Lookup?>
    alt no offline result or user wants online
        Sheet->>Client: define(word, languages, baseUrl, fallbackWords)
        Client->>Wiki: page/definition (JSON)
        Wiki-->>Client: senses or 501
        alt 501 mirror without endpoint
            Client->>Wiki: page/html (Parsoid)
        end
        Client-->>Sheet: Found(senses, term) or NotFound or Failed
    end
    Sheet->>Client: translations(term, baseUrl, target)
    Client-->>Sheet: Found(sections) or Empty or Failed
    Sheet-->>Reader: rendered card, copy, open-in-browser, add-to-vocab
```

**Diagram sources**
- [DefinitionQuery.kt:1-42](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/DefinitionQuery.kt#L1-L42)
- [OfflineDictionary.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/OfflineDictionary.kt#L1-L200)
- [StarDict.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/StarDict.kt#L1-L200)
- [WiktionaryClient.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryClient.kt#L1-L200)

## Detailed Component Analysis

### DictionaryUrl: URL construction and encoding
`DictionaryUrl` provides pure functions for building dictionary server URLs:

- `normalise(input)` sanitizes a site root, requires `https`, drops scheme-less custom schemes, strips query/fragment/trailing slash, validates host contains a dot and is not empty.
- `orDefault(stored)` returns a valid stored root or the default English Wiktionary base.
- `definitionApi(baseUrl, term)` builds the JSON definition API path.
- `pageHtmlApi(baseUrl, term)` builds the Parsoid HTML path used by non-English editions.
- `entryPage(baseUrl, term)` builds a browser-readable entry.
- `hostOf(baseUrl)` extracts just the host for display.
- `encode(term)` URL-encodes UTF-8 search terms, substituting `+` to `%20`.

Because these are pure functions, edge-case inputs have unit tests rather than runtime surprises.

**Section sources**
- [DictionaryUrl.kt:1-82](file://app/src/main/kotlin/com/chmouel/liseur/domain/DictionaryUrl.kt#L1-L82)

### WiktionaryEditions: Edition selection and fallback chains
`WiktionaryEditions` provides a curated list of supported editions and helper methods:

- `all`: list of known editions with native names.
- `editionOf(baseUrl)`: matches a stored host against a listed edition; returns `null` for mirrors/proxies/custom sites.
- `isWiktionaryHost(baseUrl)`: determines if a base URL points at any Wikimedia-hosted Wiktionary.
- `codeOf(baseUrl)`: returns the language code for Wikimedia hosts, useful for translating or deciding which endpoint to use.
- `WiktionaryEdition.baseUrl`: builds the canonical base URL per edition.

Fallback chain logic lives in the client: non-English or unknown hosts fall back to Parsoid HTML; when the JSON endpoint returns 501, the client retries via page HTML; when the HTML returns nothing, a lowercase candidate is tried next.

```mermaid
flowchart TD
    Start(["choose base url"]) --> CheckKnown{"Wiktionary host?"}
    CheckKnown -->|No| Custom["Use as-is<br/>JSON first"]
    CheckKnown -->|Yes| NonEnglish{"Non-English or unknown code?"}
    NonEnglish -->|Yes| Htmlopt["Request page/html"]
    NonEnglish -->|No| JsonOpt["Request page/definition"]
    Custom --> JsonCheck{"Returns 501?"}
    JsonCheck -->|Yes| Htmlopt
    JsonCheck -->|No| ParseJson["Parse JSON to senses"]
    Htmlopt --> HttmEmpty{"HTML senses empty?"}
    HttmEmpty -->|Yes| Lowercase["Retry term.lowercase()"]
    Lowercase --> Done(["Found | NotFound | Failed"])
    HttmEmpty -->|No| ParseHtml["Parse HTML to senses"]
    ParseHtml --> Done
```

**Diagram sources**
- [WiktionaryEditions.kt:1-84](file://app/src/main/kotlin/com/chmouel/liseur/domain/WiktionaryEditions.kt#L1-L84)
- [WiktionaryClient.kt:200-300](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryClient.kt#L200-L300)

**Section sources**
- [WiktionaryEditions.kt:1-84](file://app/src/main/kotlin/com/chmouel/liseur/domain/WiktionaryEditions.kt#L1-L84)

### DictionaryReference: Grammatical link extraction
`dictionaryReference(item, edition, language, partOfSpeech)` identifies only grammatical links qualifying as lookups — plain meaning links inside a paragraph are excluded. It:

- Guards on valid language and recognized part-of-speech.
- Removes styling/lists/references from the node before inspection.
- For each supported edition (`en`, `fr`, `es`, `nl`), checks edition-specific note patterns such as inflections, plural forms, participles, or gerunds.
- Normalizes relative links like `./term` and `/wiki/term`, decodes Wiki titles, rejects invalid characters, and optionally validates a target language fragment.
- Returns a `DictionaryReference(term, language)` suitable for later cross-resolution.

`grammaticalPart()` and `dictionaryLanguage()` map headings to normalized codes.

```mermaid
flowchart TD
    Entry([node element]) --> ValidLang{"language valid?"}
    ValidLang -->|No| Null(["return null"])
    ValidLang -->|Yes| GPart{"partOfSpeech known?"}
    GPart -->|No| Null
    GPart -->|Yes| Detect["remove style/ul/ol/dl/ref nodes"]
    Detect --> Edition{"Which edition?"}
    Edition --> EN["en: form-of-definition + inflection pattern"]
    Edition --> FR["fr: forme de / pluriel / participe"]
    Edition --> ES["es: forma plural/persona/participio"]
    Edition --> NL["nl: meervoud / tijd / deelwoord"]
    EN --> Link["extract href"]
    FR --> Link
    ES --> Link
    NL --> Link
    Link --> Normalize["normalize ./ and /wiki/ prefix"]
    Normalize --> Decode["URL-decode wiki title"]
    Decode --> Clean{"title clean?"}
    Clean -->|No| Null
    Clean -->|Yes| Ret(["DictionaryReference(title, lang)"])
```

**Diagram sources**
- [DictionaryReference.kt:1-92](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/DictionaryReference.kt#L1-L92)

**Section sources**
- [DictionaryReference.kt:1-92](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/DictionaryReference.kt#L1-L92)

### WiktionaryClient: Fetching, parsing, retry-and-fallback, and reference expansion
`WiktionaryClient` encapsulates all network operations:

- `define(word, languages, baseUrl, strict, fallbackWords, onInitialResult)`: runs on IO dispatcher, normalizes input, tries the primary term then lowercase variant, invokes an initial result callback for streaming display, and expands references afterward.
- `lookupWithLowercase` adds a second attempt when the exact casing yields `NotFound`.
- `translations(term, baseUrl, target, fresh)`: requests the Parsoid HTML for the entry, parses translations, optionally follows a subpage for large English translation sets, and limits total requests.
- `probe(baseUrl)`: checks whether a configured site answers the definition endpoint using a well-known word, surfacing mis-typed URLs early.
- Internal `fetch` maps HTTP codes to `NotFound` (404), `Failed` (other non-2xx), or parsed `Found` results. It catches `IOException` and reports `Failed` with the hosting site name.
- Expansion: after a successful `Found`, each grammatical reference within the definition limit is resolved recursively, matching the same part of speech and language where possible, and bounded by a per-request budget to prevent runaway network calls.

Error/success mapping uses:
- `DictionaryState.Disabled` when definitions are off.
- `DictionaryState.Loading`, `DictionaryState.Found`, `DictionaryState.NotFound`, and `DictionaryState.Failed`.
- `TranslationsState` variants: `Loading`, `Found`, `Empty`, `Failed`.

```mermaid
classDiagram
    class WiktionaryClient {
        +define(word, languages, baseUrl, strict, fallbackWords, onInitialResult) DictionaryState
        +translations(term, baseUrl, target, fresh) TranslationsState
        +probe(baseUrl) String?
        -lookup(term, languages, baseUrl, expansion, cache, strict) DictionaryState
        -lookupWithLowercase(term, languages, baseUrl, expansion, cache, strict) Pair~String,DictionaryState~
        -lookupDefinitions(...) DictionaryState
        -lookupEntryPage(...) DictionaryState
        -fetch(url, baseUrl, accept, expansion, cache, parse) DictionaryState
        -respond(url, accept, expansion, cache) DictionaryResponse
        +languagesFor(publicationLanguage) List<String>
    }

    class DictionaryState {
        <<sealed>>
    }
    class Loading
    class Found
    class NotFound
    class Failed
    DictionaryState <|.. Loading
    DictionaryState <|.. Found
    DictionaryState <|.. NotFound
    DictionaryState <|.. Failed

    class TranslationsState {
        <<sealed>>
    }
    class TLLoading
    class TLFound
    class TLEmpty
    class TLFailed
    TranslationsState <|.. TLLoading
    TranslationsState <|.. TLFound
    TranslationsState <|.. TLEmpty
    TranslationsState <|.. TLFailed
```

**Diagram sources**
- [WiktionaryClient.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryClient.kt#L1-L200)
- [WiktionaryClient.kt:200-401](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryClient.kt#L200-L401)

**Section sources**
- [WiktionaryClient.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryClient.kt#L1-L200)
- [WiktionaryClient.kt:200-401](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryClient.kt#L200-L401)

### Wiktionary.kt and WiktionaryHtml.kt: Parsing JSON and Parsoid HTML
- `parseWiktionaryDefinitions(json, languages)` reads the language-keyed object, iterates parts of speech, extracts definition fragments, strips display markup while retaining grammatical links, and maps indices to `DictionaryReference` values for later resolution. It caps visible definitions per card.
- `WiktionaryHtml.parseWiktionaryEntryHtml(html, languages, edition, strict)` parses the Parsoid structure: selects `section > h2` blocks for languages, sorts them by heading match against wanted display names, identifies the page's edition when needed, picks senses per part of speech subsections, and collects numbered items from `<ol>` lists, German-style `<dd>[n]` glossaries, or Spanish-style `<dt><dd>` pairs. It also extracts grammatical references for cross-link resolution.

Both parsers are pure functions on strings so malformed pages become fixtures rather than field reports.

**Section sources**
- [Wiktionary.kt:1-84](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/Wiktionary.kt#L1-L84)
- [WiktionaryHtml.kt:1-175](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryHtml.kt#L1-L175)

### WiktionaryTranslations.kt: Translation sections per edition
`parseWiktionaryTranslations(html, language, target)`:

- Determines which Wikipedia code set corresponds to the target language.
- Selects the right language section by comparing the `h2` heading against known names in multiple locales.
- Iterates translation boxes grouped by part of speech: data-gloss boxes, French `.boite`, and German `.uetabelle`.
- For each group, collects words tagged with the target language and filtered by script (Latn, Cyrl, Hans/Han).
- Captures `subpage` pointer when the table is moved (e.g., `house/translations`); callers merge the subpage's sections into placeholder slots.

`EntryTranslations.plus(other)` merges inline and moved sections correctly, preserving order and ensuring the last placeholder consumes remaining subpage content.

Helper helpers:
- `altLanguageFor(setting, bookLanguage, appLanguage)`: resolves effective target language setting, supporting explicit, automatic, and disabled modes.
- `translationTarget(senses, edition, altLanguage)`: returns a target language only if the senses include a sense in the edition's own language and the target differs.
- `translationSite(baseUrl, target)`: returns the correct Wikimedia host for the target language when the chosen base is a Wikimedia Wiktionary.
- `wiktionaryCodes(target)` and `scriptOf(target)` normalize multi-script variants like Chinese and Serbo-Croatian.

**Section sources**
- [WiktionaryTranslations.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryTranslations.kt#L1-L200)

### OfflineDictionary.kt: Pack discovery, selection, lifecycle, and lookup dispatch
`OfflineDictionary` manages device-side dictionaries:

- `Pack` describes a dictionary pack (id, name, language, enabled flag, size, word count, source kind).
- `Operation` tracks `Idle`, `Downloading(language, downloadedBytes, totalBytes)`, `Unpacking(label)`, and `Failed(reason, language?)`.
- `matchFor(context, languages, bookLanguage)` selects the best enabled pack:
  1. Enabled pack whose primary language matches one of the book’s declared languages in order.
  2. Enabled pack with no declared language (imported StarDict ZIP applies to any book).
  3. When only a single enabled pack is installed and the book did not declare a specific language, that pack is used automatically.
- Download/import flows run on an application-scoped supervisor so leaving Settings does not abort unpacking large archives.
- `state()` and `packs()` expose reactive state; `setEnabled` persists changes; `clearFailure` resets transient failure banners; `cancel()` interrupts the current job and network call.

**Section sources**
- [OfflineDictionary.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/OfflineDictionary.kt#L1-L200)

### StarDict.kt: Index loading, case folding, prefix matching, and structured entries
`StarDict`:

- Reads metadata (`ifo`), infers language (bookname description, stem, or `language` file), detects reader.dict sources, and validates entry offsets.
- `lookup(word)`:
  - Normalizes input (NFC) and creates variants including lowercased and title-cased forms.
  - Looks up direct matches via an in-memory-mapped binary index using case-folded comparison, returning up to a fixed number of entries.
  - Falls back to the synonym table for inflected forms preferring single-word lemmas over idioms.
  - Reads raw entry blobs via `RandomAccessFile`; sizes are bounded to avoid OOM.
- HTML vs plain format is detected via metadata `sametypesequence`; entries are parsed accordingly:
  - `parseStarDictHtml` filters dangerous tags, splits headings/notes/lists, collapses nested lists, and falls back to cleaned inline HTML when there are no structured sections.
  - `parseStarDictPlain` treats each non-empty line as a sense item.
- `suggestions(word)` performs edit-distance-based autocomplete across the index with a bounded max distance, respecting cancellations.
- The private `Index` class memory-maps the index file, computes field boundaries, performs binary searches with case-folded byte comparison, and bounds word lengths to avoid allocating large strings during scanning.

```mermaid
flowchart TD
    In(["word"]) --> NFC["Normalize NFC"]
    NFC --> Variants["Build variants: word, lower, title"]
    Variants --> Direct["Binary index.search(variants)"]
    Direct --> HasDirect{"Any exact headword?"}
    HasDirect -->|Yes| DirectOut["Keep exact matches"]
    HasDirect -->|No| SynFav["Prefer single-word lemma synonyms"]
    DirectOut --> Limit["Apply caps per mode"]
    SynFav --> Limit
    Limit --> Read["Seek dict rows and decode"]
    Read --> Format{"html or plain?"}
    Format -->|html| Parsed["Sections, notes, pronunciation"]
    Format -->|plain| Lines["Each line becomes sense"]
    Parsed --> Out(["List of StarDictEntry"])
    Lines --> Out
```

**Diagram sources**
- [StarDict.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/StarDict.kt#L1-L200)
- [StarDict.kt:201-681](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/StarDict.kt#L201-L681)

**Section sources**
- [StarDict.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/StarDict.kt#L1-L200)
- [StarDict.kt:201-681](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/StarDict.kt#L201-L681)

### DefinitionQuery: Batch queries, memoization/cache, cancellation
`DefinitionQuery`:

- Stores the cleaned word and optional language tag.
- `fallbackWords()` derives alternate spellings:
  - Strips English possessive suffixes (`'s`).
  - Applies French elision stripping rules.
  - Deduplicates and excludes the original word.
- `definitionQuery(...)` decides whether to use original text or displayed text depending on context, trims, and returns `null` for blank input.

Batching and caching happen higher in the client:

- `pages` map caches HTTP responses across a lookup so repeated translation calls reuse the same entry page.
- `expansion` budgets cap recursive definition expansions and total requests.
- Cancellation propagates from the coroutine to the underlying OkHttp `Call`.

Note: `VocabularyDefinition` further reduces results to plain-line representations suitable for vocabulary lists, preferring senses matching the book language and excluding multi-language filler entries.

**Section sources**
- [DefinitionQuery.kt:1-42](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/DefinitionQuery.kt#L1-L42)
- [VocabularyDefinition.kt:1-25](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/VocabularyDefinition.kt#L1-L25)

### DefinitionSheet: Display layout, links, copy/export actions
`DefinitionSheet` is a large Jetpack Compose screen that:

- Chooses whether to use online lookup based on offline selection and presence/results.
- Resolves the active definition language based on the book language, definition pack language, explicit selection, and available online editions.
- Drives queries via `DefinitionQuery`, shows loading indicators, and displays `DictionarySense` items with their definitions and any already-resolved references.
- Renders links into vocabulary lists for referenced terms.
- Offers copy/export actions for the resolved text and opens the entry page externally via `DictionaryUrl.entryPage`.
- Supports translation lookup per edition with `WiktionaryClient.translations` and merges inline/moved sections via `EntryTranslations.plus`.

Integration with vocabulary capture/review screens occurs by converting results to plain text lines via `VocabularyDefinition` and linking back into the vocabulary database.

**Section sources**
- [DefinitionSheet.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/DefinitionSheet.kt#L1-L200)
- [VocabularyDefinition.kt:1-25](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/VocabularyDefinition.kt#L1-L25)

## Dependency Analysis
The subsystem has clear layering and avoids circular coupling. Domain types are depended on by resolvers; resolvers depend on OkHttp and Jsoup; service/presentation depend on resolvers and domain utilities.

```mermaid
graph LR
    DU["DictionaryUrl"] --> WC["WiktionaryClient"]
    WE["WiktionaryEditions"] --> WC
    DR["DictionaryReference"] --> WK["Wiktionary"]
    DR --> WH["WiktionaryHtml"]
    OD["OfflineDictionary"] --> SD["StarDict"]
    DS["DefinitionSheet"] --> DQ["DefinitionQuery"]
    DS --> WC
    DS --> OD
    DS --> DU
    DS --> WE
    VD["VocabularyDefinition"] --> SD
    VD --> WK
    WC --> WH
    WC --> WT["WiktionaryTranslations"]
```

**Diagram sources**
- [DictionaryUrl.kt:1-82](file://app/src/main/kotlin/com/chmouel/liseur/domain/DictionaryUrl.kt#L1-L82)
- [WiktionaryEditions.kt:1-84](file://app/src/main/kotlin/com/chmouel/liseur/domain/WiktionaryEditions.kt#L1-L84)
- [DictionaryReference.kt:1-92](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/DictionaryReference.kt#L1-L92)
- [Wiktionary.kt:1-84](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/Wiktionary.kt#L1-L84)
- [WiktionaryClient.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryClient.kt#L1-L200)
- [WiktionaryHtml.kt:1-175](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryHtml.kt#L1-L175)
- [WiktionaryTranslations.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryTranslations.kt#L1-L200)
- [OfflineDictionary.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/OfflineDictionary.kt#L1-L200)
- [StarDict.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/StarDict.kt#L1-L200)
- [DefinitionQuery.kt:1-42](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/DefinitionQuery.kt#L1-L42)
- [DefinitionSheet.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/DefinitionSheet.kt#L1-L200)
- [VocabularyDefinition.kt:1-25](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/VocabularyDefinition.kt#L1-L25)

**Section sources**
- [DictionaryUrl.kt:1-82](file://app/src/main/kotlin/com/chmouel/liseur/domain/DictionaryUrl.kt#L1-L82)
- [WiktionaryEditions.kt:1-84](file://app/src/main/kotlin/com/chmouel/liseur/domain/WiktionaryEditions.kt#L1-L84)
- [DictionaryReference.kt:1-92](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/DictionaryReference.kt#L1-L92)
- [Wiktionary.kt:1-84](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/Wiktionary.kt#L1-L84)
- [WiktionaryClient.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryClient.kt#L1-L200)
- [WiktionaryHtml.kt:1-175](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryHtml.kt#L1-L175)
- [WiktionaryTranslations.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryTranslations.kt#L1-L200)
- [OfflineDictionary.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/OfflineDictionary.kt#L1-L200)
- [StarDict.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/StarDict.kt#L1-L200)
- [DefinitionQuery.kt:1-42](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/DefinitionQuery.kt#L1-L42)
- [DefinitionSheet.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/DefinitionSheet.kt#L1-L200)
- [VocabularyDefinition.kt:1-25](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/VocabularyDefinition.kt#L1-L25)

## Performance Considerations
- **Slow dictionary loads**: `StarDict.lookup` uses a memory-mapped index so only small int arrays reside in heap; reading raw bytes directly from `RandomAccessFile` avoids duplicating large dicts. Keep dictionary bundles modest in size and prefer reader.dict catalogs with known approximate sizes shown to users prior to downloading.
- **Empty results for obscure words**: the client retries with lowercase; StarDict falls back to synonym tables for inflected forms. Use `probe` early to validate base URLs and ensure at least the English fallback is reachable.
- **Network failures behind proxies**: `User-Agent` header is always set so Wikimedia does not reject anonymous clients; timeouts are configured explicitly. Probes surface errors near the settings field instead of late in the reader. If a mirror serves only pages, the 501-triggered fallback to HTML still works.
- **Corrupted dict files**: validation asserts on `ifo` fields, index offsets, synonym pointers, and archive expansion budgets; unpack rejects oversized or mismatched entries and guards against infinite zip expansion.
- **Locale/edition mismatches**: `headingLanguage` and `displayNamesOf` match headings across multiple locales and editions; `strict` mode prevents finding another language’s sense unintentionally. Translation targets filter out scripts not matching the requested language.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common issues and how the subsystem responds:

- **Offline dictionary loads slowly**: Monitor `OfflineDictionary.Operation.Downloadin/Unpacking` states. Ensure the selector prefers packs matching the book’s declared language so irrelevant large packs are avoided. Cancel ongoing downloads via `cancel()`.
- **Empty results for obscure words**: Verify the selected pack includes the headword and that synonym tables exist. Try enabling online lookup; the client will retry lowercase and fallback to other editions. Use `probe(baseUrl)` to confirm accessibility.
- **Network failures behind proxies**: Confirm the configured `baseUrl` passes `DictionaryUrl.normalise` (HTTPS required). Check `DictionaryState.Failed.host` to point readers to the correct setting field. Proxies should forward TLS; do not configure cleartext mirrors.
- **Corrupted dict files**: Errors propagate as `OfflineDictionary.FailureReason.DOWNLOAD/IMPORT/REMOVE`; clear failures with `clearFailure()` and re-import. Unpack checks expansion budgets and refuses oversized or inconsistent files.
- **Locale/edition mismatches**: When a page appears but the wrong language’s sense is returned, enable `strict` mode or choose a more specific definition language. For translations, verify `translationTarget` returns a meaningful target language different from the edition language, and check that the target language has a supported edition.

**Section sources**
- [OfflineDictionary.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/OfflineDictionary.kt#L1-L200)
- [WiktionaryClient.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryClient.kt#L1-L200)
- [DictionaryUrl.kt:1-82](file://app/src/main/kotlin/com/chmouel/liseur/domain/DictionaryUrl.kt#L1-L82)

## Conclusion
The Dictionary Reference Resolution subsystem cleanly separates concerns across domain URL utilities, resolvers, parsing, service composition, and presentation. It supports robust offline StarDict packs with indexed lookups and inflection handling, resilient online Wiktionary lookup across editions with JSON/Parsoid fallback and safe expansion limits, and a rich compose UI that connects definitions and translations back into vocabulary workflows. By validating configuration early, bounding resources, and producing structured results, it remains predictable and maintainable even under diverse network and locale conditions.

[No sources needed since this section summarizes without analyzing specific files]