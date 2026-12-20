# Dictionary Reference Abstraction & Resolution Dispatch

<cite>
**Referenced Files in This Document**
- [DictionaryReference.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/DictionaryReference.kt)
- [DictionaryUrl.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/DictionaryUrl.kt)
- [WiktionaryEditions.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/WiktionaryEditions.kt)
- [DefinitionQuery.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/DefinitionQuery.kt)
- [DefinitionSheet.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/DefinitionSheet.kt)
- [WiktionaryClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryClient.kt)
- [OfflineDictionary.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/OfflineDictionary.kt)
- [SelectionActionLayout.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/SelectionActionLayout.kt)
- [TextIntents.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/TextIntents.kt)
- [SmartTextActions.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/SmartTextActions.kt)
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
This document explains the dictionary lookup feature inside Lisezr's EPUB reader. The reader offers a "Define" action on selected text. When the reader taps Define, an orchestration layer queries one or more resolvers — a local StarDict file and online Wiktionary editions — and renders results in a bottom-sheet card. The core interface that every resolver implements is `DictionaryReference`, which describes how to recognise a dictionary reference inside parsed wiki markup. The resolution dispatch layer (`DefinitionQuery` plus `WiktionaryClient`) batches calls across resolvers, memoizes responses, handles cancellation and errors, and composes results into a single ordered list presented by `DefinitionSheet`.

The most important practical contract for callers is: build a `DefinitionQuery` from user selection, run it through `definitionQuery(...)`, then ask the client for definitions. Online behaviour depends on the chosen Wiktionary edition (modelled by `WiktionaryEditions`) and its REST endpoints (constructed by `DictionaryUrl`). Offline behaviour depends on installed StarDict packs exposed by `OfflineDictionary`.

## Project Structure
The dictionary feature spans three layers:

- Domain types: `DictionaryUrl` and `WiktionaryEditions` describe where definitions come from and what editions are available.
- Reader dictionary layer: `DictionaryReference`, `DefinitionQuery`, `WiktionaryClient`, `OfflineDictionary`, and `DefinitionSheet` perform lookups and render results.
- Selection chrome: `SelectionActionLayout`, `TextIntents`, and `SmartTextActions` expose "Define" in the reader toolbar and convert selection into a query.

```mermaid
graph TB
    subgraph "Reader Chrome"
        SAL["SelectionActionLayout"]
        TI["TextIntents"]
        STA["SmartTextActions"]
    end

    subgraph "Domain"
        DU["DictionaryUrl"]
        WE["WiktionaryEditions"]
    end

    subgraph "Dictionary Layer"
        DR["DictionaryReference"]
        DQ["DefinitionQuery"]
        OWD["OfflineDictionary"]
        WKC["WiktionaryClient"]
        DS["DefinitionSheet"]
    end

    SAL --> DS
    TI --> DS
    STA --> DS

    DS --> DQ
    DS --> OWD
    DS --> WKC

    WKC --> DU
    WKC --> WE
    OWD --> DR
```

**Diagram sources**
- [SelectionActionLayout.kt:1-176](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/SelectionActionLayout.kt#L1-L176)
- [TextIntents.kt:1-140](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/TextIntents.kt#L1-L140)
- [DictionaryUrl.kt:1-82](file://app/src/main/kotlin/com/chmouel/liseur/domain/DictionaryUrl.kt#L1-L82)
- [WiktionaryEditions.kt:1-84](file://app/src/main/kotlin/com/chmouel/liseur/domain/WiktionaryEditions.kt#L1-L84)
- [DictionaryReference.kt:1-92](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/DictionaryReference.kt#L1-L92)
- [DefinitionQuery.kt:1-42](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/DefinitionQuery.kt#L1-L42)
- [OfflineDictionary.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/OfflineDictionary.kt#L1-L200)
- [WiktionaryClient.kt:1-401](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryClient.kt#L1-L401)
- [DefinitionSheet.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/DefinitionSheet.kt#L1-L200)

**Section sources**
- [SelectionActionLayout.kt:1-176](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/SelectionActionLayout.kt#L1-L176)
- [TextIntents.kt:1-140](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/TextIntents.kt#L1-L140)
- [SmartTextActions.kt:1-181](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/SmartTextActions.kt#L1-L181)
- [DictionaryUrl.kt:1-82](file://app/src/main/kotlin/com/chmouel/liseur/domain/DictionaryUrl.kt#L1-L82)
- [WiktionaryEditions.kt:1-84](file://app/src/main/kotlin/com/chmouel/liseur/domain/WiktionaryEditions.kt#L1-L84)

## Core Components
- `DictionaryReference`: parses wiki markup nodes into `(title, language)` pairs that can be looked up as dictionary entries. Only grammatical links qualify; ordinary meaning links do not.
- `DictionaryUrl`: pure functions for URL building, validation, encoding, and host extraction. It returns null rather than throwing for bad input.
- `WiktionaryEditions`: canonical model of available Wiktionary languages plus helpers to detect whether a base URL points at a Wikimedia Wiktionary and which language code it targets.
- `DefinitionQuery`: normalises a selection into a word plus fallback words (e.g. stripping `'s` for English, French elisions).
- `WiktionaryClient`: the online resolver. Calls REST endpoints, memoizes page HTML and JSON, expands inline references with bounded fan-out, and returns `DictionaryState`.
- `OfflineDictionary`: scans installed StarDict packs, matches the best pack for the book's language, and performs fast disk lookups.
- `DefinitionSheet`: presents results, translations, language switching, and actions such as open-in-browser, open-in-dictionary-app, copy, and add-to-vocabulary.

**Section sources**
- [DictionaryReference.kt:1-92](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/DictionaryReference.kt#L1-L92)
- [DictionaryUrl.kt:1-82](file://app/src/main/kotlin/com/chmouel/liseur/domain/DictionaryUrl.kt#L1-L82)
- [WiktionaryEditions.kt:1-84](file://app/src/main/kotlin/com/chmouel/liseur/domain/WiktionaryEditions.kt#L1-L84)
- [DefinitionQuery.kt:1-42](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/DefinitionQuery.kt#L1-L42)
- [WiktionaryClient.kt:1-401](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryClient.kt#L1-L401)
- [OfflineDictionary.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/OfflineDictionary.kt#L1-L200)
- [DefinitionSheet.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/DefinitionSheet.kt#L1-L200)

## Architecture Overview
The definition flow has two parallel tracks that merge before rendering:

1. Offline track — `DefinitionSheet` asks `OfflineDictionary` for a matching pack and immediately looks up the term in its index. If the pack returns no entry and online lookup is enabled, the sheet falls back to the network.
2. Online track — `WiktionaryClient.define` first tries the JSON endpoint on the English edition, and otherwise fetches Parsoid HTML from the edition's own page. Results expand inline cross-references within a request budget.

```mermaid
sequenceDiagram
    participant User as "Reader"
    participant SHELL as "DefinitionSheet"
    participant OFF as "OfflineDictionary"
    participant CL as "WiktionaryClient"
    participant URL as "DictionaryUrl"
    participant ED as "WiktionaryEditions"

    User->>SHELL: "Define" on selected word
    SHELL->>OFF: matchFor(languages, bookLanguage)
    OFF-->>SHELL: Pack?
    SHELL->>OFF: lookup(pack.id, term, fallbackWords)
    OFF-->>SHELL: Lookup(entries?)
    alt offline hit
        SHELL-->>User: offline sense cards
    else offline empty and enabled
        SHELL->>CL: define(term, languages, baseUrl)
        CL->>ED: editionOf(baseUrl)
        ED-->>CL: edition?
        CL->>URL: definitionApi(page/definition/json)
        URL-->>CL: url
        alt 501 mirror
            CL->>URL: pageHtmlApi(page/html)
            URL-->>CL: url
        end
        CL->>CL: expand(senses, references)
        CL-->>SHELL: Found(senses)
        SHELL-->>User: enriched sense cards
    end
```

**Diagram sources**
- [DefinitionSheet.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/DefinitionSheet.kt#L1-L200)
- [WiktionaryClient.kt:1-401](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryClient.kt#L1-L401)
- [DictionaryUrl.kt:1-82](file://app/src/main/kotlin/com/chmouel/liseur/domain/DictionaryUrl.kt#L1-L82)
- [WiktionaryEditions.kt:1-84](file://app/src/main/kotlin/com/chmouel/liseur/domain/WiktionaryEditions.kt#L1-L84)
- [OfflineDictionary.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/OfflineDictionary.kt#L1-L200)

## Detailed Component Analysis

### DictionaryReference
`DictionaryReference` is the single entry point used by every resolver to decide whether a markup node represents a real dictionary lookup target. Its main function signature accepts an element, an edition string, a language tag, and a part-of-speech heading, and returns a nullable reference holding only the decoded title and the resolved language.

Key behaviours:
- Guards on blank language and on unknown grammatical parts.
- Prunes lists, styles, and reference blocks so plain text parsing stays stable.
- Per-edition matching rules:
  - English: requires a `.form-of-definition` node whose note matches known inflection prefixes (plural/singular/inflection/comparative/superlative/person-tense forms).
  - French: requires `Pluriel de ...` or person/particip/féminin/masculin verb notes and a direct anchor child.
  - Spanish: requires a `.definicion-impropia` node whose note mentions plural/person/participio/gerundio.
  - Dutch: requires a meervoud/time/participle form prefix pattern.
- Normalises relative links: drops `./` and `/wiki/` prefixes, rejects non-page paths like `.` / `..`, and forbids control characters, slashes, colons, quotes, and hash in titles.
- Honours fragment-based language disambiguation (`...#en`) only when the fragment maps to the same language.
- Honours per-link `lang=` attributes if present and non-conflicting.

Two helper utilities complement it: `grammaticalPart` maps multi-language part-of-speech headings into noun/verb/adjective/adverb, and `dictionaryLanguage` maps multi-language language names back to `en`/`fr`/`es`/`nl`.

```mermaid
flowchart TD
    Start(["dictionaryReference(item, edition, language, partOfSpeech)"]) --> Validate["language blank or grammar unknown?"]
    Validate -->|Yes| NullReturn["return null"]
    Validate -->|No| Clean["clone item and strip ul/ol/dl/style/.references"]
    Clean --> Edition{"edition"}
    Edition -->|en| EnRule["Find .form-of-definition<br/>check inflection prefix regex"]
    Edition -->|fr| FrRule["Check Pluriel de / participe / personne<br/>require child <a href>"]
    Edition -->|es| EsRule["Require definicion-impropia<br/>and plural/person/participio/gerundio"]
    Edition -->|nl| NlRule["Match meervoud / tijd / deelwoord prefix"]
    Edition -->|other| NullReturn
    EnRule --> Extract["extract link[href] and relative path"]
    FrRule --> Extract
    EsRule --> Extract
    NlRule --> Extract
    Extract --> Normalize["drop ./ and /wiki/, reject dots and invalid chars"]
    Normalize --> Fragment{"fragment language? "}
    Fragment -->|present but different lang| NullReturn
    Fragment -->|ok| LangAttr["check parent lang attribute"]
    LangAttr --> LangOk{"lang conflicts? "}
    LangOk -->|yes| NullReturn
    LangOk -->|no| OkReturn["return DictionaryReference(title, language)"]
```

**Diagram sources**
- [DictionaryReference.kt:1-92](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/DictionaryReference.kt#L1-L92)

**Section sources**
- [DictionaryReference.kt:1-92](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/DictionaryReference.kt#L1-L92)

### DictionaryUrl value type
`DictionaryUrl` is a stateless object providing six public helpers. Its design intent is explicitly documented in source comments: the stored value is always the *site root*, never the API path, because the same setting must drive both the definition request and the "open full entry" link.

- `DEFAULT_BASE_URL = "https://en.wiktionary.org"`.
- `normalise(input)`: strips query/fragment, refuses bare HTTP, requires a scheme or prepends `https://`, rejects hosts without a dot, and trims trailing slashes. Returns null on unparseable input.
- `orDefault(stored)`: applies only cheap trimming, returning the default when nothing usable is stored. Validation happens once at settings write time; downstream code assumes a valid HTTPS base.
- `definitionApi(baseUrl, term)`: builds `/<base>/api/rest_v1/page/definition/<encoded>`. Used for the English-style JSON endpoint.
- `pageHtmlApi(baseUrl, term)`: builds `/<base>/api/rest_v1/page/html/<encoded>`. Used for every other edition (the JSON endpoint returns 501 elsewhere).
- `entryPage(baseUrl, term)`: builds `/<base>/wiki/<encoded>` for opening in browser.
- `hostOf(baseUrl)`: extracts `example.wiktionary.org`.
- Internal `encode(term)` uses `URLEncoder.encode(term, "UTF-8")` and converts `+` to `%20` so spaces do not become `+`.

Because all builders take the stored base as the only mutable piece, callers can construct identical-looking identifiers for caching and memoisation simply by hashing the returned URL string. Tests can also replace the base with a local socket without touching validation logic.

**Section sources**
- [DictionaryUrl.kt:1-82](file://app/src/main/kotlin/com/chmouel/liseur/domain/DictionaryUrl.kt#L1-L82)

### WiktionaryEditions model
`WiktionaryEdition` is a small data pair: a subdomain code and a native-name label (for example `"fr"` → `"Français"`). Its `baseUrl` is always `https://{code}.wiktionary.org`.

`WiktionaryEditions.all` is the definitive list of editions offered by the settings picker (26 major languages from English through Chinese), intentionally curated so users cannot misspell a stored host again. Anything not listed still works via the custom URL field.

Helpers:
- `editionOf(baseUrl)`: derives the host via `DictionaryUrl.hostOf`, strips `.wiktionary.org`, and case-insensitively matches a listed code. Returns null for mirrors, proxies, or hand-typed addresses. This lets the picker show the right name while falling back to the custom field.
- `isWiktionaryHost(baseUrl)`: returns true when the host is a real Wikimedia subdomain of `.wiktionary.org`. Callers use this to decide whether to render the friendly Wiktionary branding vs a generic host hint.
- `codeOf(baseUrl)`: returns the language code (lowercased) for any Wikimedia Wiktionary, even unlisted ones like `eo`; returns null otherwise.

Precedence and fallback chain used elsewhere in the app:
1. Prefer the edition discovered from the saved base URL.
2. Fall back to English whenever no better language is known.
3. Accept any hosted `*.wiktionary.org` site, but treat non-Wikimedia sites as unknown hosts where the endpoint shape may differ.

**Section sources**
- [WiktionaryEditions.kt:1-84](file://app/src/main/kotlin/com/chmouel/liseur/domain/WiktionaryEditions.kt#L1-L84)

### DefinitionQuery service layer
`DefinitionQuery(word, language)` is intentionally tiny. Its value is the normalised search term plus derived fallback candidates produced by `fallbackWords()`:

- Strips Unicode whitespace categories to regular spaces, trims, normalises typographic apostrophes, removes pronunciation diacritic marks, and drops decorative punctuation/quotes/spaces at edges using a `[^\p{L}\p{N}\p{M}]` edge decoration regex.
- For English primary language, also emits the stem without `'s`.
- For French primary language, removes elision prefixes (`[lsdmntjc]|qu'`) case-insensitively.
- Returns distinct non-empty values excluding the original word so repeated retries are skipped.

The companion `definitionQuery(originalText, displayedText, language, useDisplayedText)` is the actual caller-facing constructor: it chooses between raw original text and displayed text based on `useDisplayedText`, trims and validates, and returns null when the result is unusable.

This object is the orchestrator's input, and its derived `fallbackWords()` feeds directly into both `OfflineDictionary.lookup` and `WiktionaryClient.define`.

**Section sources**
- [DefinitionQuery.kt:1-42](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/DefinitionQuery.kt#L1-L42)

### WiktionaryClient: batch queries, memoization, cancellation, composition
`WiktionaryClient` is the online resolver. Its `define(word, languages, baseUrl, strict, fallbackWords, onInitialResult)` method returns a `DictionaryState` and invokes `onInitialResult` eagerly with an intermediate `Found` result when available. Internally:

- Runs on `Dispatchers.IO`.
- Rejects blank terms immediately as `NotFound`.
- Creates a fresh per-call `cache` map of `(url -> DictionaryResponse)`; pages already fetched during expansion share this cache.
- Iterates `listOf(term) + fallbackWords` and stops on the first successful lookup, emitting the first intermediate `Found` via `onInitialResult` before expanding references.
- `lookupWithLowercase` retries once with the lowercase term when the exact form yields `NotFound`.
- Language ordering respects publication metadata: `languagesFor(publicationLanguage)` returns the stripped publication primary language followed by `"en"`, ensuring the book's language senses appear first.
- Route selection: non-English Wikimedia editions go straight to `pageHtmlApi`; English goes to `definitionApi` JSON first, and on 501 (mirror without the endpoint) falls back to the page.
- Response handling: 404 → `NotFound`; non-2xx → `Failed(host)`; parse error or empty parse → `NotFound`; success → `Found(senses)`.
- Expansion: each sense's `references` map is expanded into `ResolvedDefinition`s with problem flags (`UNRESOLVED`, `MISSING`, `FAILED`, `LIMIT`). An `Expansion` guard limits requests (default 4 total) and throws `ExpansionLimitReached`, which bubbles out so the sheet does not spin forever.
- Cancellation: every OkHttp call is wrapped in `suspendCancellableCoroutine`; `invokeOnCancellation` cancels the underlying async call, so pressing back or changing terms aborts mid-flight work.

```mermaid
classDiagram
    class WiktionaryClient {
        +define(word, languages, baseUrl, strict, fallbackWords, onInitialResult) DictionaryState
        +translations(term, baseUrl, target, fresh) TranslationsState
        +probe(baseUrl) String?
        -lookup(term, languages, baseUrl, expansion, cache, strict) DictionaryState
        -lookupDefinitions(term, ...) DictionaryState
        -lookupEntryPage(term, ...) DictionaryState
        -fetch(url, baseUrl, accept, expansion, cache, parse) DictionaryState
        -respond(url, accept, expansion, cache) DictionaryResponse
        -expand(term, original, baseUrl) DictionaryState.Found
        -lookupWithLowercase(term, ...) Pair~String, DictionaryState~
        +languagesFor(publicationLanguage) List~String~
    }

    class DictionaryState {
        <<sealed>>
        +Disabled
        +Loading
        +Found(senses, term)
        +NotFound
        +Failed(message, host)
    }

    class TranslationsState {
        <<sealed>>
        +Loading
        +Found(sections)
        +Empty
        +Failed(message, host)
    }

    class DictionaryUrl {
        +DEFAULT_BASE_URL
        +normalise(input) String?
        +orDefault(stored) String
        +definitionApi(baseUrl, term) String
        +pageHtmlApi(baseUrl, term) String
        +entryPage(baseUrl, term) String
        +hostOf(baseUrl) String
    }

    class WiktionaryEditions {
        +all : List~WiktionaryEdition~
        +editionOf(baseUrl) WiktionaryEdition?
        +isWiktionaryHost(baseUrl) Boolean
        +codeOf(baseUrl) String?
    }

    WiktionaryClient --> DictionaryUrl : "builds request URLs"
    WiktionaryClient --> WiktionaryEditions : "selects route and language code"
    WiktionaryClient ..> DictionaryState : "returns"
    WiktionaryClient ..> TranslationsState : "returns"
```

**Diagram sources**
- [WiktionaryClient.kt:1-401](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryClient.kt#L1-L401)
- [DictionaryUrl.kt:1-82](file://app/src/main/kotlin/com/chmouel/liseur/domain/DictionaryUrl.kt#L1-L82)
- [WiktionaryEditions.kt:1-84](file://app/src/main/kotlin/com/chmouel/liseur/domain/WiktionaryEditions.kt#L1-L84)

**Section sources**
- [WiktionaryClient.kt:1-401](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryClient.kt#L1-L401)

### OfflineDictionary: StarDict resolution
`OfflineDictionary` manages multiple on-device StarDict packs published by reader.dict or imported locally. Relevant contracts:

- `state(context)` exposes a `StateFlow` of packs plus an `Operation` progress stream (Idle, Downloading, Unpacking, Failed).
- `matchFor(context, languages, bookLanguage)` picks the best enabled pack in priority order: (1) pack whose primary language matches the book's declared primary language, (2) a languageless imported pack applicable to any book, (3) the sole enabled pack when no specific language was requested.
- `lookup(pack.id, term, fallbackWords)` performs the indexed search and returns entries; `suggestions(...)` offers spelling alternatives when the exact term fails.
- A private `LinkedHashMap` caches `StarDict` instances across calls, and `cancel()` aborts in-flight download/unpack jobs.

Because offline lookups read from a memory-cached handle, a slow load normally indicates either a missing pack (so `offline == null` and the sheet jumps straight to online) or a very large pack being unpacked for the first time (visible through the `Unpacking` operation state).

**Section sources**
- [OfflineDictionary.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/OfflineDictionary.kt#L1-L200)

### DefinitionSheet presentation composable
`DefinitionSheet` is the top-level compose entry point. Its parameters include the queried word, fallback words, language list, book language, `strictLanguage`, callbacks for enabling lookup, opening in a dictionary app, opening in a browser, dismissing, suggestion lookup, selection toggles, and optional vocabulary integration closures.

Key presentation areas:
- **Header row**: rendered word (or offline headword) with optional pronunciation line, plus an optional badge driven by `vocabularyAction`.
- **Mode control**: two selectable segments toggle between "definition" view and "select text" mode, guarded by `onSelectText`.
- **Language chip**: shows the active language; opens a dropdown when more than one language is available, calling `onLanguageSelected`.
- **Offline content branches**:
  - No result yet → `Loading()`.
  - IO failure → `LookupResult` with an "open in browser" handler when online is enabled; otherwise an explicit `offline_dictionary_error` message.
  - No entries → shows `LookupResult(DictionaryState.NotFound, term)` when online is disabled, or prompts to open the full entry when enabled.
  - Suggestions → a `FlowRow` of chips that call `onLookupSuggestion(suggestion, offline.language)`.
  - Matching entries → `OfflineEntriesContent`.
- **Online content branches**: `DictionaryState.Disabled` renders the two-source card (offline choose vs online enable); every other state passes through `LookupResult`, which renders senses, `NotFound`, or `Failed` messages.
- **Translations pill**: shown when a translation target is computable; tapping it opens `TranslationsSheet` and triggers a second request to the target site's own Wiktionary for the entry written in that language. Loading, empty, failed, and partial states are all surfaced.
- **Secondary actions**: "open in dictionary app" and "open full entry".
- **Selection actions**: when `selectedDefinitionActions` is provided, focus management ensures the selection bar participates in the sheet's focus graph and reports the correct selection language (offline pack language vs online source language).

State helpers at module level determine policy:
- `shouldUseOnlineLookup`: only reach online when offline is absent, or when offline returned no entries *and* the reader has online lookup enabled.
- `definitionSourceLanguage`: prefers the offline pack's primary language when resolved, otherwise Wiktionary host code, otherwise English.
- `resolveSelectedDefinitionLanguage`, `definitionLookupLanguages`, `activeDefinitionLanguage`, and `availableDefinitionLanguages` implement the language preference pipeline.

```mermaid
stateDiagram-v2
    [*] --> Disabled
    Disabled --> Loading : "enable && offline empty"
    Loading --> Found : "definitions resolved"
    Loading --> NotFound : "all candidates exhausted"
    Loading --> Failed : "network or parse error"
    Found --> Found : "sense expansion complete"
    NotFound --> Loaded : "retry on next change"
    Failed --> Loaded : "change base URL or retry"
    Loaded --> Disabled : "disable online"
```

**Diagram sources**
- [DefinitionSheet.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/DefinitionSheet.kt#L1-L200)
- [WiktionaryClient.kt:1-401](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryClient.kt#L1-L401)

**Section sources**
- [DefinitionSheet.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/DefinitionSheet.kt#L1-L200)

### How "Define" is invoked from SelectionActionLayout / TextIntents
`SelectionActionLayout` declares the set of built-in selection actions including `LOOK_UP("look_up", BOOK)`. It also supports arbitrary `Website` targets keyed by `custom_<uuid>` ids, serialises labels/icons/templates, partitions visible and hidden zones, and persists the configuration. Deleting cannot be hidden.

`TextIntents` provides the runtime bridge between a selected passage and external tools:
- `lookUpExternally(text, dictionaryBaseUrl)`: posts an `ACTION_PROCESS_TEXT` intent; if no handler exists, falls back to `openDictionaryEntry` using `DictionaryUrl.entryPage`.
- `browserLookupTerm(text)`: for a short single-line selection returns the whole phrase (up to 5 words); longer selections return just the first word, avoiding accidental full-chapter lookups.
- `openDictionaryEntry(word, dictionaryBaseUrl)`: navigates to the configured site via `DictionaryUrl.entryPage`.

These functions are what `DefinitionSheet` invokes from its secondary-actions row and from `TextIntents` when the reader wants to leave the app entirely.

**Section sources**
- [SelectionActionLayout.kt:1-176](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/SelectionActionLayout.kt#L1-L176)
- [TextIntents.kt:1-140](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/TextIntents.kt#L1-L140)

### Concrete Kotlin usage examples
Examples below illustrate the intended call surface. Refer to the cited lines for the actual signatures.

- Call the offline resolver for a StarDict file:
  - Build a query with `definitionQuery(originalText, displayedText, language, useDisplayedText)`.
  - Use `DefinitionQuery.fallbackWords()` to obtain alternate spellings.
  - Ask `OfflineDictionary.lookup(pack.id, term, fallbackWords)` and render `OfflineEntriesContent`.
  - See [DefinitionQuery.kt:1-42](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/DefinitionQuery.kt#L1-L42) and [OfflineDictionary.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/OfflineDictionary.kt#L1-L200).

- Call the Wiktionary resolver with an explicit edition:
  - Construct the base URL with `DictionaryUrl.normalise(input)` (null-safe) or use `DictionaryUrl.orDefault(stored)`.
  - Derive `baseUrl` and pass it to `WiktionaryClient.define(word, languages, baseUrl, strict = ..., fallbackWords = ...)`.
  - Read the returned `DictionaryState.Found.senses`; failures surface as `DictionaryState.Failed(host)` where `host` comes from `DictionaryUrl.hostOf`.
  - See [WiktionaryClient.kt:1-401](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryClient.kt#L1-L401) and [DictionaryUrl.kt:1-82](file://app/src/main/kotlin/com/chmouel/liseur/domain/DictionaryUrl.kt#L1-L82).

- Compose the sheet:
  - Pass `word`, `fallbackWords`, `languages`, `bookLanguage`, `enabled`, `baseUrl`, and handlers for `onEnable`, `onOpenInBrowser`, `onOpenInDictionaryApp`, `onDismiss`, and `onLookupSuggestion`.
  - Optionally pass `vocabularyAction` to inject a capture/review badge, and `selectedDefinitionActions` to render a focused select-text bar after a sense is picked.
  - See [DefinitionSheet.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/DefinitionSheet.kt#L1-L200).

## Dependency Analysis

```mermaid
graph LR
    SAL["SelectionActionLayout"] --> CLI["TextIntents"]
    CLI --> DU["DictionaryUrl"]
    SHELL["DefinitionSheet"] --> DQ["DefinitionQuery"]
    SHELL --> OWD["OfflineDictionary"]
    SHELL --> WKC["WiktionaryClient"]
    WKC --> DU
    WKC --> WE["WiktionaryEditions"]
    OWD --> DR["DictionaryReference"]
```

Coupling observations:
- `DefinitionSheet` depends on every other component but is itself consumed only from higher-level reader screens. It knows nothing about navigation.
- `WiktionaryClient` depends only on `DictionaryUrl` and `WiktionaryEditions`, keeping the HTTP stack isolated and unit-testable.
- `DictionaryReference` is a leaf utility used during HTML parsing and offline entry rendering; it has no Android or coroutine dependencies.
- `DictionaryUrl` is fully pure and dependency-free beyond JDK net utilities.

Potential circularities: none. `DictionaryReference` is imported by offline rendering, never by the client, so the online path remains decoupled from wiki markup parsing.

**Diagram sources**
- [WiktionaryClient.kt:1-401](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryClient.kt#L1-L401)
- [DictionaryUrl.kt:1-82](file://app/src/main/kotlin/com/chmouel/liseur/domain/DictionaryUrl.kt#L1-L82)
- [WiktionaryEditions.kt:1-84](file://app/src/main/kotlin/com/chmouel/liseur/domain/WiktionaryEditions.kt#L1-L84)
- [OfflineDictionary.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/OfflineDictionary.kt#L1-L200)
- [DictionaryReference.kt:1-92](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/DictionaryReference.kt#L1-L92)
- [SelectionActionLayout.kt:1-176](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/SelectionActionLayout.kt#L1-L176)
- [TextIntents.kt:1-140](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/TextIntents.kt#L1-L140)

**Section sources**
- [WiktionaryClient.kt:1-401](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryClient.kt#L1-L401)
- [DictionaryUrl.kt:1-82](file://app/src/main/kotlin/com/chmouel/liseur/domain/DictionaryUrl.kt#L1-L82)
- [WiktionaryEditions.kt:1-84](file://app/src/main/kotlin/com/chmouel/liseur/domain/WiktionaryEditions.kt#L1-L84)
- [DefinitionSheet.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/DefinitionSheet.kt#L1-L200)

## Performance Considerations
- Offline-first design means the expensive network request is avoided entirely when a StarDict pack answers.
- `OfflineDictionary` caches `StarDict` instances in an LRU `LinkedHashMap` keyed by pack id, so repeated reads in the same session are near-instant.
- `WiktionaryClient` allocates a fresh per-call response cache scoped to the `define` invocation, shared between the initial lookup and all expansion requests. This prevents duplicate downloads when expanding several cross-references.
- Expansion request count is capped (`MAX_EXPANSION_REQUESTS = 4`) via `Expansion.requests` against `expansion.limit`; reaching the limit raises `ExpansionLimitReached` instead of looping forever.
- Translation retrieval is additionally capped at `MAX_TRANSLATION_REQUESTS = 2` and is gated behind user interaction (opening the translations pill).
- The sheet computes `localResult` and `suggestions` inside `key(...)`, so a previous word's `NotFound` is never leaked into the new term, and cancellation of `LaunchedEffect` cancels the inner coroutines automatically.
- All network I/O is dispatched onto `Dispatchers.IO` and cancellations propagate through `invokeOnCancellation`.

[No sources needed since this section provides general guidance backed by analysis above]

## Troubleshooting Guide

### Slow dictionary loads due to missing cache
Symptom: the first lookup of a word takes noticeably longer than subsequent ones.
Cause: the matched StarDict pack's `StarDict` handle has not been loaded into `OfflineDictionary.cached` yet, or the archive was unpacked recently and the on-disk index is being scanned.
What the code does: `OfflineDictionary` holds a `LinkedHashMap<String, StarDict>(2, 0.75f, true)` and loads handles lazily on first access. Subsequent lookups reuse the handle. The `key(...)` scopes in `DefinitionSheet` ensure the lookup is re-run only when the pack, term, or fallback list changes.
Resolution: keep the pack enabled and let the first search populate the handle. If a pack appears perpetually slow, verify that `OfflineDictionary.packs(context)` returns the expected `Pack` rather than `null` (which forces an immediate online fallback instead).

### Empty results for obscure words caused by wrong edition/locale
Symptom: a word that clearly exists in a dictionary returns `NotFound`.
Cause: the base URL points at an edition whose lemma spelling or capitalisation differs, or the JSON endpoint is unavailable and the fall-back branch did not apply.
Diagnosis steps:
1. Confirm `WiktionaryEditions.editionOf(baseUrl)` returns the expected edition; otherwise `WiktionaryEditions.codeOf(baseUrl)` may return a language you did not intend.
2. Check whether `DictionaryUrl.normalise(input)` rejected the stored base (null return) — a typo here silently routes to `DEFAULT_BASE_URL`.
3. Verify `definitionQuery`'s `fallbackWords()` actually produced useful stems for the language (English `'s` removal and French elision removal only apply to those primaries).
4. Confirm `WiktionaryClient.languagesFor(publicationLanguage)` yielded the book's primary language followed by `"en"`.
5. Remember that `lookupDefinitions` treats a 501 as a signal to switch to `lookupEntryPage`; a genuine network failure surfaces as `DictionaryState.Failed(host)`.

### Network failures behind corporate proxies
Symptom: the sheet shows a bare HTTP error and the reader cannot diagnose which host failed.
Why it is recoverable: `DictionaryState.Failed` carries the `host` extracted from `DictionaryUrl.hostOf(baseUrl)`, and `DefinitionSheet` renders a message mentioning that host so the reader can correct their stored dictionary site. Additionally, `WiktionaryClient.probe(baseUrl)` pre-validates the endpoint with a universally known word, failing visibly under the settings field rather than later in the reader.

Mitigation checklist:
- Ensure `DictionaryUrl.normalise` accepts your proxy; it refuses bare HTTP and requires a dotted hostname. A proxy without TLS will be rejected outright.
- Configure `WiktionaryClient.default()`'s `OkHttpClient` timeouts (connect 10 s, read 15 s) if your network is sluggish; these are exposed in the companion factory method.
- Because the client sets a descriptive `User-Agent`, Wikimedia will reject anonymous requests with 403 if misconfigured — probe will surface this as a message, not a silent blank card.
- After correcting the base URL, re-enter the sheet: `LaunchedEffect` observes `baseUrl` and re-runs the lookup.

**Section sources**
- [DictionaryUrl.kt:1-82](file://app/src/main/kotlin/com/chmouel/liseur/domain/DictionaryUrl.kt#L1-L82)
- [WiktionaryEditions.kt:1-84](file://app/src/main/kotlin/com/chmouel/liseur/domain/WiktionaryEditions.kt#L1-L84)
- [DefinitionQuery.kt:1-42](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/DefinitionQuery.kt#L1-L42)
- [WiktionaryClient.kt:1-401](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryClient.kt#L1-L401)
- [DefinitionSheet.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/DefinitionSheet.kt#L1-L200)
- [OfflineDictionary.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/OfflineDictionary.kt#L1-L200)

## Conclusion
The dictionary lookup feature is layered deliberately: `DictionaryReference` defines a strict, multi-language contract for recognising real lookup targets; `DictionaryUrl` and `WiktionaryEditions` provide pure domain services for endpoint construction and edition discovery; `DefinitionQuery` produces a canonical, fuzz-resilient search term plus fallbacks; `WiktionaryClient` and `OfflineDictionary` implement the online and offline resolvers with shared memoisation, bounded expansion, and full coroutine cancellation; and `DefinitionSheet` composes everything into an accessible, keyboard-focusable card with clear loading, empty, and failure messaging. Callers need only build a `DefinitionQuery`, run it through the appropriate resolver(s), and hand the resulting `DictionaryState` to the sheet for rendering.