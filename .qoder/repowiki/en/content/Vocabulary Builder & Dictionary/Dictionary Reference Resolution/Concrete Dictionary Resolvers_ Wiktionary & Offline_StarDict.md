# Concrete Dictionary Resolvers: Wiktionary & Offline/StarDict

<cite>
**Referenced Files in This Document**
- [WiktionaryClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryClient.kt)
- [Wiktionary.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/Wiktionary.kt)
- [WiktionaryHtml.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryHtml.kt)
- [WiktionaryTranslations.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryTranslations.kt)
- [OfflineDictionary.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/OfflineDictionary.kt)
- [StarDict.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/StarDict.kt)
- [DictionaryUrl.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/DictionaryUrl.kt)
- [WiktionaryEditions.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/WiktionaryEditions.kt)
- [DictionaryReference.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/DictionaryReference.kt)
- [WiktionaryClientTest.kt](file://app/src/test/kotlin/com/chmouel/liseur/reader/dictionary/WiktonaryClientTest.kt)
- [WiktionaryTest.kt](file://app/src/test/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryTest.kt)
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
This document explains the concrete dictionary resolver implementations that power definition lookup in the reader: the remote Wiktionary family and the offline StarDict-backed dictionary system. It describes how HTTP requests are built and tuned, how HTML responses are parsed into structured definitions, how translations are grouped and filtered, how `.adb`/`.idx` bundles are discovered, opened and kept resident, and how binary index access gives fast case-insensitive, prefix-based lookups. It closes with practical code examples (by path), common failure modes and their graceful handling, and performance notes relevant to low-RAM Android devices.

## Project Structure
The resolvers live under `app/src/main/kotlin/com/chmouel/liseur/reader/dictionary`, with domain helpers in `com.chmouel.liseur.domain`. Tests mirror the structure under `app/src/test`.

```mermaid
graph TB
    subgraph "Domain"
        DU["DictionaryUrl.kt"]
        WE["WiktionaryEditions.kt"]
    end

    subgraph "Remote (online)"
        WTC["WiktionaryClient.kt"]
        WT["Wiktionary.kt"]
        WTH["WiktionaryHtml.kt"]
        WTT["WiktionaryTranslations.kt"]
        DRF["DictionaryReference.kt"]
    end

    subgraph "Offline (on-device)"
        OD["OfflineDictionary.kt"]
        SD["StarDict.kt"]
    end

    DU --> WTC
    WE --> WTC
    WTC --> WT
    WTC --> WTH
    WTC --> WTT
    WTC --> DRF
    OD --> SD
```

**Diagram sources**
- [DictionaryUrl.kt:1-82](file://app/src/main/kotlin/com/chmouel/liseur/domain/DictionaryUrl.kt#L1-L82)
- [WiktionaryEditions.kt:1-84](file://app/src/main/kotlin/com/chmouel/liseur/domain/WiktionaryEditions.kt#L1-L84)
- [WiktionaryClient.kt:1-401](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryClient.kt#L1-L401)
- [Wiktionary.kt:1-84](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/Wiktionary.kt#L1-L84)
- [WiktionaryHtml.kt:1-175](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryHtml.kt#L1-L175)
- [WiktionaryTranslations.kt:1-220](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryTranslations.kt#L1-L220)
- [OfflineDictionary.kt:1-570](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/OfflineDictionary.kt#L1-L570)
- [StarDict.kt:1-681](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/StarDict.kt#L1-L681)

**Section sources**
- [DictionaryUrl.kt:1-82](file://app/src/main/kotlin/com/chmouel/liseur/domain/DictionaryUrl.kt#L1-L82)
- [WiktionaryEditions.kt:1-84](file://app/src/main/kotlin/com/chmouel/liseur/domain/WiktionaryEditions.kt#L1-L84)

## Core Components
- **DictionaryUrl** — pure URL builders (`definitionApi`, `pageHtmlApi`, `entryPage`, `hostOf`) and a safe normaliser that enforces HTTPS and rejects invalid inputs.
- **WiktionaryEditions** — canonical edition list, host checking and language-code extraction from a base URL.
- **WiktionaryClient** — HTTP client plus orchestration: request building, cache, retries, expansion of inline references, translation fetching and fallback routing between JSON and Parsoid HTML endpoints.
- **Wiktionary (parsing)** — JSON parsing of the English `page/definition` endpoint into `DictionarySense` with HTML stripping and grammatical reference extraction.
- **WiktionaryHtml** — Parsoid HTML parsing for non-English editions; section/language recognition, part-of-speech headers, definition lists, German `<dl>`/[1]-numbered styles and Spanish `<dt>`/`<dd>` numbered forms.
- **WiktionaryTranslations** — translation tables per sense, grouping by target language, cross-page move handling and script filtering.
- **OfflineDictionary** — pack discovery, state machine for install/import/remove/match, resolution ordering, async download with progress, caching of `StarDict` instances.
- **StarDict** — binary ADB/IDX/SYN format loader, index memory-mapping, case-folding search with inflection/synonym resolution, unpacking with size limits, corruption-safe validation, plain-text and HTML entry parsing.

**Section sources**
- [DictionaryUrl.kt:1-82](file://app/src/main/kotlin/com/chmouel/liseur/domain/DictionaryUrl.kt#L1-L82)
- [WiktionaryEditions.kt:1-84](file://app/src/main/kotlin/com/chmouel/liseur/domain/WiktionaryEditions.kt#L1-L84)
- [WiktionaryClient.kt:1-401](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryClient.kt#L1-L401)
- [Wiktionary.kt:1-84](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/Wiktionary.kt#L1-L84)
- [WiktionaryHtml.kt:1-175](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryHtml.kt#L1-L175)
- [WiktionaryTranslations.kt:1-220](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryTranslations.kt#L1-L220)
- [OfflineDictionary.kt:1-570](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/OfflineDictionary.kt#L1-L570)
- [StarDict.kt:1-681](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/StarDict.kt#L1-L681)

## Architecture Overview
At a high level, two independent resolver paths produce a unified result consumed by the definition card:

```mermaid
sequenceDiagram
    participant Reader as "Definition Card"
    participant Client as "WiktionaryClient"
    participant Edition as "WiktionaryEditions"
    participant Url as "DictionaryUrl"
    participant Net as "OkHttp"
    participant Json as "parseWiktionaryDefinitions"
    participant Html as "parseWiktionaryEntryHtml"
    participant Trans as "parseWiktionaryTranslations"

    Reader->>Client: define(word, languages, baseUrl)
    Client->>Edition: isWiktionaryHost(baseUrl)?
    alt English edition or known REST shape
        Client->>Url: definitionApi(baseUrl, term)
        Client->>Net: GET Accept: application/json
        Net-->>Client: 200 + JSON
        Client->>Json: parseWiktionaryDefinitions(body, languages)
        Json-->>Client: List<DictionarySense>
        Client->>Client: expand(term, senses, baseUrl)
    else Non-English edition or mirror
        Client->>Url: pageHtmlApi(baseUrl, term)
        Client->>Net: GET Accept: text/html
        Net-->>Client: 200 + HTML
        Client->>Html: parseWiktionaryEntryHtml(html, languages, edition)
        Html-->>Client: List<DictionarySense>
        Client->>Client: expand(term, senses, baseUrl)
    end
    Note over Client: On 404 -> NotFound; on error -> Failed(message, host)
    Client-->>Reader: Found(senses, term) / NotFound / Failed

    Reader->>Client: translations(term, baseUrl, target)
    Client->>Trans: parseWiktionaryTranslations(entryHtml, language, target)
    Trans-->>Client: EntryTranslations(sections, subpage?)
    Client-->>Reader: Found(sections) / Empty / Failed
```

**Diagram sources**
- [WiktionaryClient.kt:1-401](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryClient.kt#L1-L401)
- [Wiktionary.kt:1-84](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/Wiktionary.kt#L1-L84)
- [WiktionaryHtml.kt:1-175](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryHtml.kt#L1-L175)
- [WiktionaryTranslations.kt:1-220](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryTranslations.kt#L1-L220)
- [DictionaryUrl.kt:1-82](file://app/src/main/kotlin/com/chmouel/liseur/domain/DictionaryUrl.kt#L1-L82)
- [WiktionaryEditions.kt:1-84](file://app/src/main/kotlin/com/chmouel/liseur/domain/WiktionaryEditions.kt#L1-L84)

## Detailed Component Analysis

### WiktionaryClient — Remote HTTP Resolver
**Responsibility**: build and execute definition and translation requests, choose endpoint strategy (JSON vs Parsoid HTML), expand inline grammatical references, and normalize all errors into typed states.

**Request construction from DictionaryUrl**:
- `DictionaryUrl.definitionApi(baseUrl, term)` for the English-style JSON endpoint.
- `DictionaryUrl.pageHtmlApi(baseUrl, term)` for Parsoid HTML used by other editions.
- `DictionaryUrl.hostOf(baseUrl)` surfaces the human-readable host for error messages.

**Headers and identity**:
- `Accept: application/json` for JSON endpoint, `text/html` for HTML endpoint.
- Every request carries a `User-Agent` of the form `Lisezr/<version> (https://github.com/chmouel/liseur; ebook reader)` so Wikimedia does not reject anonymous requests (confirmed by test expectations).

**Timeouts and retries**:
- `default()` builds an `OkHttpClient` with a **10 second connect timeout** and **15 second read timeout**.
- Expansion reuses a secondary client built with redirect following disabled and a network interceptor enforcing a per-expansion request limit. The primary client has no retry policy of its own; transient failures surface as `IOException` caught at `fetch`.

**Error surfacing**:
- `404` → `DictionaryState.NotFound` (not a failure).
- Any other non-2xx → `DictionaryState.Failed("HTTP <code>", host)`.
- IO exception → `DictionaryState.Failed(error.message, host)`.
- Host availability can be probed with `probe(baseUrl)`, returning null when ok or an error message on first contact.

**Endpoint fallback logic**:
- For English-known hosts, try `page/definition` first; on `HTTP 501` fall back to `page/html` for the same term. Non-English or unknown hosts go straight to `page/html`.
- When no senses remain after parsing, returns `NotFound`.

**Expansion of inline grammatical references**:
- Each sense carries `references: Map<Int, DictionaryReference>`. These map source-order indices to target headwords, e.g. "plural of harness".
- `expand` resolves up to `MAX_CARD_DEFINITIONS` (4) references concurrently using `lookupWithLowercase`, deduplicating entries by key, translating each resolved response to a `ResolvedDefinition`, marking `LIMIT` when the per-expansion cap (4) is reached, `UNRESOLVED` when nothing sensible was found, `MISSING` for 404 targets, and `FAILED` otherwise.
- Senses whose definitions were fully replaced by referenced entries drop them from the original definitions map to avoid duplication.

**Translation fetch and fallback**:
- `translations(term, baseUrl, target, fresh = false)` optionally clears the fetched-page cache to force a new hit.
- Builds an `Expansion` budget, pulls the entry page (`text/html`), maps 404 to `Empty` and other codes to `Failed`.
- Parses translation sections, then checks whether the table was moved to a subpage matching `<term>__translation`; if so, fetches that subpage and merges the additional sections into placeholders. Filters out empty sections and returns either `Found`, `Empty` or the captured `Failed`.

**Caching and ordering**:
- A `@Volatile MutableMap<String, DictionaryResponse>` (`pages`) holds last-lookup pages so translation lookups do not repeat the already-fetched entry page.
- Per-call `cache` map inside `lookup` ensures one physical request per unique URL during a single define call.
- `languagesFor(publicationLanguage)` returns `[primary, "en"]` distinct, ensuring a French-first book still falls back to English.

**Key types**:
- `DictionaryState`: `Disabled`, `Loading`, `Found`, `NotFound`, `Failed`.
- `TranslationsState`: `Loading`, `Found(List<TranslationSection>)`, `Empty`, `Failed`.

```mermaid
flowchart TD
    Start(["define(word, langs, baseUrl)"]) --> Trim{"Trimmed term blank?"}
    Trim -->|Yes| NotFound(["DictionaryState.NotFound"])
    Trim -->|No| Choose{"Wiktionary host and not 'en'?"}
    Choose -->|Yes| Page["lookupEntryPage(pageHtmlApi)"]
    Choose -->|No| Def["lookupDefinitions(page/definition)"]
    Def --> Check501{"Response HTTP 501?"}
    Check501 -->|Yes| Page
    Check501 -->|No| ParseDef
    Page --> ParseHtml["Parse Parsoid HTML"]
    ParseDef --> ParseHtml2["Parse JSON definitions"]
    ParseHtml --> Expand["expand(term, senses, baseUrl)"]
    ParseHtml2 --> Expand
    Expand --> Done(["DictionaryState.Found / NotFound / Failed"])

    style NotFound fill:#fff
    style Done fill:#fff
```

**Diagram sources**
- [WiktionaryClient.kt:80-260](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryClient.kt#L80-L260)
- [WiktionaryClient.kt:261-401](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryClient.kt#L261-L401)

**Section sources**
- [WiktionaryClient.kt:1-401](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryClient.kt#L1-L401)

### Wiktionary — JSON Definition Parsing
**Responsibility**: turn the English `page/definition` JSON response into `DictionarySense` objects while preserving grammatical links extracted before markup is stripped.

**Parsing flow**:
- Root is a JSON object keyed by language code; each language holds an array of part-of-speech entries.
- `parseWiktionaryDefinitions(json, languages)` iterates requested languages in order, skips languages without entries, and for each entry collects `definitions` fragments whose display is non-blank.
- `stripHtml()` removes tags and decodes named entities (`&amp;`, `&lt;`, `&gt;`, `&quot;`, `&#39;`), collapsing whitespace to a single space and trimming.
- Grammatical references are extracted from each fragment's raw HTML via `dictionaryReference(...)` before tag removal, capturing both `term` and the `language` context. Parts of speech with zero definitions are dropped.
- `JSONArray?.definitionFragments()` safely returns an empty list when the field is missing, so malformed bodies fail open rather than throwing.

**Error behavior**:
- Malformed root JSON yields an empty list.
- Missing language arrays yield an empty list.
- `partOfSpeech` defaults to empty string when absent.

**Data model**:
- `DictionarySense`: `partOfSpeech`, `definitions`, `language`, `references` (index→reference), `resolved` (index→`ResolvedDefinition`).
- `DictionaryReference(term, language)` — only qualifying grammatical links.
- `ResolvedDefinition(term, senses, problem)` — `problem ∈ {MISSING, FAILED, LIMIT, UNRESOLVED}`.
- `DefinitionProblem` enum enumerates the four possible outcomes of a failed resolution step.

**Section sources**
- [Wiktionary.kt:1-84](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/Wiktionary.kt#L1-L84)
- [DictionaryReference.kt:1-92](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/DictionaryReference.kt#L1-L92)

### WiktionaryHtml — Parsoid HTML Entry Parsing
**Responsibility**: extract definitions, parts of speech, and grammatical references from Parsoid HTML pages served by non-English Wiktionary editions.

**Selectors and rules**:
- `section:has(> h2)` selects top-level language sections; if none exist, return empty.
- Sections are ranked by heading match against display names of requested languages across many locales (HEADING_LOCALES covers ~25 common languages), then matched strictly when `strict = true`.
- Within a section, subsections under `h3`/`h4` become `DictionarySense` entries. Headings are normalized to remove trailing numbers (e.g. "Nom commun 1" → "nom commun").
- Definition items are gathered from:
  - Top-level `ol` or `p ~ ol` lists (most editions).
  - German-style `<dl><dd>[1] …</dd></dl>` where dd content matches `^\[\d+[a-z]?].*`.
  - Spanish-style `<dl><dt>1 …</dt><dd>…</dd></dl>` where dt matches `^\d+[a-z]?`.
  - Reference blocks (`class="references"`, `typeof=mw:Extension/references`) and `cite_note` IDs are explicitly skipped.
- Quotations, usage examples and nested lists are excluded from the card definition text but belong to the full entry.

**Language and edition recognition**:
- `displayNamesOf(languageCode)` produces every edition's written name for the same language so cross-edition headings match even when the page comes from a different wiki.
- `headingLanguage(heading, edition)` returns the ISO language code when a heading names it alone ("Français") or in parentheses after the word ("Haus (Deutsch)", "dom (język polski)"). Pure parenthesised matches are guarded against false positives like "Vieil anglais".
- `headingNames` distinguishes exact naming (with optional parenthetical) from substring containment to avoid misidentifying compound headings.

**Strict mode semantics**:
- With `strict = true`, a section counts only if its heading names one of the requested languages exactly; a French entry asked in English returns empty rather than silently returning French definitions.

```mermaid
flowchart TD
    Parse["Jsoup.parse(html)"] --> HasSection{"Has h2 section?"}
    HasSection -->|No| Empty(["emptyList()"])
    HasSection -->|Yes| Rank["Rank sections by heading match"]
    Rank --> Loop["Iterate ordered sections"]
    Loop --> DetectLang["Detect language from heading/edition"]
    DetectLang --> StrictCheck{"strict AND lang mismatch?"}
    StrictCheck -->|Yes| NextSection["Skip to next section"]
    StrictCheck -->|No| Sense["Extract subsections<br/>as DictionarySense"]
    Sense --> Items["Gather items from ol/p~ol / dl/dd / dl/dt+dd"]
    Items --> FilterRef["Skip .references / cite_note"]
    FilterRef --> StripNumber["Strip leading [n] markers"]
    StripNumber --> ReturnSenses(["List<DictionarySense>"])
    NextSection --> Loop
```

**Diagram sources**
- [WiktionaryHtml.kt:1-175](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryHtml.kt#L1-L175)

**Section sources**
- [WiktionaryHtml.kt:1-175](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryHtml.kt#L1-L175)

### WiktionaryTranslations — Translation Grouping
**Responsibility**: find translation tables inside the correct language section, group words by sense gloss, filter by target language and script, and merge inline tables with a moved subpage.

**Recognition**:
- Target codes come from `wiktionaryCodes(target)`, which expands variants such as `zh` → `{zh, cmn}`, `no`/`nb` → `{nb, no}`, `sr/c/hr/bs` → `{sr,hr,bs,sh}`. Words are tagged by their `lang` attribute.
- Only the section whose heading names the entry's own language is inspected.
- Tables are recognized under `section:has(> $SUBHEADINGS)` where the header is a translation-style heading; boxes are selected as `[data-gloss]`, falling back to `.boite` (French) or `.uetabelle` (German).

**Grouping and normalization**:
- Each box becomes a `TranslationGroup(gloss, terms)`. Gloss comes from `data-gloss`, `.nav-head-title`, `.glosse` or `.NavHead`.
- Terms are taken from `[lang]` descendants tagged with one of the target codes, excluding ancestors that carry the same code (to prefer the innermost tagged node) and duplicates are removed.
- Script filtering excludes words whose script class or `lang-*` suffix does not match the target script; Han script aliases cover Chinese (`Hani`).

**Subpage merge**:
- A table that only points at a subpage (and produced no terms) is marked `moved = true`. `plus(other)` places each subpage section into the preceding placeholder of the same part of speech; if a later placeholder exists only one subpage section is placed there, and the final placeholder takes the rest. Unplaced subpage sections are appended.

**Target language derivation**:
- `altLanguageFor(setting, bookLanguage, appLanguage)` — returns `null` (automatic off), the chosen setting language, or the app language when it differs from the book's declared language.
- `translationTarget(senses, edition, altLanguage)` — null unless there is an alt language and at least one sense belongs to the edition's own language (only those words carry tables).
- `translationSite(baseUrl, target)` — null unless `baseUrl` is a real Wikimedia Wiktionary host and the target language has a known edition.

```mermaid
sequenceDiagram
    participant Caller as "Caller"
    participant Client as "WiktionaryClient"
    participant Parser as "parseWiktionaryTranslations"
    participant Merge as "EntryTranslations.plus"

    Caller->>Client: translations(term, baseUrl, target, fresh)
    Client->>Parser: parseWiktionaryTranslations(entryBody, language, target)
    Parser->>Parser: pick section by heading
    Parser->>Parser: groupsOf(box, codes, script)
    Parser-->>Client: EntryTranslations(sections, subpage?)
    alt subpage present
        Client->>Client: fetch subpage body
        Client->>Parser: parseWiktionaryTranslations(subBody, ...)
        Client->>Merge: sections.plus(moreSections)
        Merge-->>Client: merged sections
    end
    Client-->>Caller: Found / Empty / Failed
```

**Diagram sources**
- [WiktionaryClient.kt:140-210](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryClient.kt#L140-L210)
- [WiktionaryTranslations.kt:1-220](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryTranslations.kt#L1-L220)

**Section sources**
- [WiktionaryTranslations.kt:1-220](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryTranslations.kt#L1-L220)

### OfflineDictionary — Pack Discovery and Resolution Ordering
**Responsibility**: enumerate installed dictionary packs, track download/import/unpacking operations, select the best enabled pack for a book, and resolve words through the cached `StarDict` instance.

**Pack discovery and storage**:
- Packs are persisted to SharedPreferences as a JSON array under `KEY_PACKS` (`offline_dictionary` preferences).
- `ensureLoaded(context)` reads this list once per process, filters packs whose directory still exists, and deletes leftover directories not in the list (recovering from a killed install).
- Legacy single-dictionary prefs are migrated automatically on first load.

**Resolution priority** (`matchFor(languages, bookLanguage)`):
1. Enabled pack whose primary language matches one of the book's declared language chain, in order.
2. Enabled pack with no declared language (custom imported ZIP applies to any book).
3. If only one enabled pack exists and the book declared no specific language, use it.
- Primary language extraction ignores script subtags and normalizes `nb`/`nn` → `no` and `fil` → `tl`.

**Lookup semantics**:
- `lookup(id, word, fallbackWords)` tries the primary term first, then each fallback, scanning all candidate packs until one returns non-empty entries.
- Candidate packs include the selected pack plus any other enabled pack sharing the same primary language, or languageless packs when the selected pack is languageless.

**Download and import lifecycle**:
- `startDownload(context, language)` requires `language` to be in the shipped catalog, sets `Operation.Downloading`, downloads from `reader-dict.com`, reports progress in 128 KB steps via `ProgressInputStream`, and delegates to `installPack`.
- `startImport(context, uri, displayName)` opens an `InputStream` from the content resolver and passes it to `installPack`.
- `remove(context, id)` updates persistence atomically, drops the cached dictionary, and deletes the directory afterward.
- `cancel()` marks intent, cancels the active job and the underlying OkHttp call.

**Caching**:
- A bounded `LinkedHashMap<String, StarDict>` keyed by pack id keeps dictionaries resident; on miss it opens `StarDict(dir)`, then caps entries at `MAX_CACHED_DICTIONARIES = 2` evicting the oldest.
- Before validating a new pack, the cache is cleared so two never sit in memory.

**Catalog metadata**:
- `catalog` lists ~30 supported languages with approximate compressed sizes in bytes to pre-set user expectations for mobile data usage.

```mermaid
stateDiagram-v2
    [*] --> Idle
    Idle --> Downloading : "startDownload(language)"
    Idle --> Unpacking : "startImport(uri)"
    Downloading --> Unpacking : "archive received"
    Unpacking --> Idle : "pack saved"
    Downloading --> Failed : "download error"
    Unpacking --> Failed : "unpack error"
    Failed --> Idle : "clearFailure()"
```

**Diagram sources**
- [OfflineDictionary.kt:201-350](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/OfflineDictionary.kt#L201-L350)

**Section sources**
- [OfflineDictionary.kt:1-570](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/OfflineDictionary.kt#L1-L570)

### StarDict — Binary Index/Data Loader
**Responsibility**: validate and open StarDict package files, memory-map indexes for fast O(log n) lookups, resolve synonyms and inflected forms, and parse plain/text or HTML entries into structured `StarDictEntry` objects.

**File layout and validation**:
- Expects `ifo`, `idx`, and `dict` files; optional `syn` (synonyms) and `dict.dz` (gzipped data).
- In constructor, validates `bookname` non-blank, required keys, `version` in `{"2.4.2","3.0.0"}`, `idxoffsetbits` in `{null,"32"}`, `sametypesequence` in `{"h","m"}`, `idxfilesize` equals actual index size, and synonym count consistency.
- Post-construction loop asserts every index row's offset/size pair stays within `dict` bounds and that synonym offsets point inside the index table.
- Corruption degrades behavior gracefully: `requirePack` throws `IOException`/`IllegalArgumentException` during validation, which callers translate to `null` results or UI failures rather than crashes.

**Memory usage**:
- `Index` memory-maps the `idx` file (`FileChannel.map(MAP_MODE_READ_ONLY)`), so bytes stay in the OS page cache and only an `IntArray` of field offsets lives on the app heap.
- Each `lookup` call opens `RandomAccessFile(data, "r")` per batch and reads only the requested entries' payloads; individual entries are capped at `MAX_ENTRY` (2 MB), ignored zip members at `MAX_IGNORED_ENTRY` (64 MB), total archive expansion at `MAX_EXPANDED_ARCHIVE` (1200 MB), and zip entry at `MAX_ZIP_ENTRY` (1 GB).

**Index format expectations**:
- The index is an interleaved sequence of NUL-terminated byte-string fields followed by a 4-byte big-endian integer offset:
  - Row 0 starts at file offset 0; subsequent rows start at previous `field + fieldWidth`.
  - Each entry stores `word (NUL-terminated)` + `4-byte offset` + `4-byte size`.
  - Field width is 8 for `idx` (16 bits for `syn`) — passed via `fieldWidth`.

**Lookup algorithm and case folding**:
- Input is NFC-normalized and trimmed; three variants are tried: normalized itself, lower-cased (`Locale.ROOT`), and title-cased.
- `index.find(query)` performs a binary search over folded bytes for prefix-like matches (lower-case fold of ASCII A–Z). Matches are sorted by exact equality first, then returned up to 16 candidates.
- Synonym targets are resolved when no direct matches exist; synonyms are preferred as shorter lemmas (single-word idioms skipped) when the query looks inflected.
- Direct headword hits additionally pull short single-word lemma synonyms when the spelling is itself an inflection.

**Limits**:
- `MAX_INFLECTION_ENTRIES = 4`, `MAX_DIRECT_LEMMAS = 2`, `MAX_TOTAL_ENTRIES = 5` bound how many payloads are ever read.
- Suggestion queries restrict length (3–32 chars), character set (letters, `'`, `-`), and apply edit-distance pruning (≤ 2 for short queries, ≤ 1 otherwise) with periodic cancellation checkpoints.

**Unpacking**:
- `unpack(input, directory, checkCancelled)` streams a ZIP, validates that all members share one stem, enforces per-entry size limits, and syncs after writing.
- `dict.dz` entries are routed through `CheckedZipEntryInputStream` + `GZIPInputStream` and drained past the first member so trailing bytes remain bounded.
- Other members beyond `MAX_IGNORED_ENTRY` are discarded into a sink stream.

**Entry parsing**:
- When `sametypesequence == "h"`, HTML content is cleaned (scripts, styles, media removed), pronunciation detected heuristically (first pronounceable token with no sections yet), and blocks classified into sections (list contents) or notes. Inline markup uses a whitelisted safelist.
- Plain-text entries are split by lines and escaped.
- Edge cases: a bare `<b>School</b>` without a list becomes a single-item section; empty sections with no notes fall back to a cleaned HTML string stored in `fallbackHtml`.

```mermaid
classDiagram
    class StarDict {
        -File metadataDir
        -String name
        -String author
        -Int wordCount
        -String language
        -Boolean html
        -Index index
        -Index synonyms
        +lookup(word) List~StarDictEntry~
        +suggestions(word, checkCancellation) List~String~
    }

    class Index {
        -ByteBuffer bytes
        -Int[] fields
        -Int fieldWidth
        +Int size
        +find(query) Set~Int~
        +word(row, maxBytes) String?
        +number(position) Long
    }

    class StarDictEntry {
        +String headword
        +String pronunciation
        +List~Section~ sections
        +List~String~ notes
        +String fallbackHtml
    }

    class Section {
        +String heading
        +List~String~ items
    }

    StarDict --> Index : "main index"
    StarDict --> Index : "optional synonym index"
    StarDict --> StarDictEntry : "produces"
    StarDictEntry --> Section : "contains"
```

**Diagram sources**
- [StarDict.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/StarDict.kt#L1-L200)
- [StarDict.kt:200-562](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/StarDict.kt#L200-L562)

**Section sources**
- [StarDict.kt:1-681](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/StarDict.kt#L1-L681)

## Dependency Analysis
The resolvers depend on a small set of shared domain types and parse utilities:

```mermaid
graph LR
    DU["DictionaryUrl"] --> WTC["WiktionaryClient"]
    WE["WiktionaryEditions"] --> WTC
    DRF["DictionaryReference"] --> WT["Wiktionary (parse)"]
    DRF --> WTH["WiktionaryHtml"]
    WTC --> WT
    WTC --> WTH
    WTC --> WTT["WiktionaryTranslations"]
    WTC --> DU
    WTC --> WE
    OD["OfflineDictionary"] --> SD["StarDict"]
```

**Diagram sources**
- [DictionaryUrl.kt:1-82](file://app/src/main/kotlin/com/chmouel/liseur/domain/DictionaryUrl.kt#L1-L82)
- [WiktionaryEditions.kt:1-84](file://app/src/main/kotlin/com/chmouel/liseur/domain/WiktionaryEditions.kt#L1-L84)
- [WiktionaryClient.kt:1-401](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryClient.kt#L1-L401)
- [Wiktionary.kt:1-84](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/Wiktionary.kt#L1-L84)
- [WiktionaryHtml.kt:1-175](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryHtml.kt#L1-L175)
- [WiktionaryTranslations.kt:1-220](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryTranslations.kt#L1-L220)
- [OfflineDictionary.kt:1-570](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/OfflineDictionary.kt#L1-L570)
- [StarDict.kt:1-681](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/StarDict.kt#L1-L681)

**Section sources**
- [DictionaryUrl.kt:1-82](file://app/src/main/kotlin/com/chmouel/liseur/domain/DictionaryUrl.kt#L1-L82)
- [WiktionaryEditions.kt:1-84](file://app/src/main/kotlin/com/chmouel/liseur/domain/WiktionaryEditions.kt#L1-L84)
- [WiktionaryClient.kt:1-401](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryClient.kt#L1-L401)

## Performance Considerations
- **First-open cost (index scanning)**: `OfflineDictionary.ensureLoaded` reads the persisted pack list and walks the directory once per process; the expensive work is opening `StarDict` for each pack, which memory-maps the `idx` file. Because only one int per entry is retained on the app heap and the raw bytes stay in the OS page cache, this is mostly I/O-bound. Capping cached dictionaries at two avoids holding many mapped files simultaneously.
- **Slow dictionary loads**: Downloads run on an application-scoped supervisor so navigating away from Settings mid-installation does not abort a large archive; `start = CoroutineStart.ATOMIC` prevents a race between launch and cancel. Progress is reported every 128 KB so UI remains responsive.
- **High memory pressure**: The `idx` file mapping is read-only and does not allocate duplicate copies; only the `fields` index array (one Int per entry) and the small `DictionaryResponse` caches live on the heap. Entries larger than `MAX_ENTRY` (2 MB) are rejected outright, and unzipping is bounded by `MAX_EXPANDED_ARCHIVE` (1200 MB).
- **Network latency**: Connection and read timeouts are bounded (10 s / 15 s). Per-call caching of URL → `DictionaryResponse` within a single `define` call avoids duplicate round-trips, and translation lookups reuse the entry page already loaded by `define`.
- **Expansion overhead**: Expansion is gated at `MAX_EXPANSION_REQUESTS = 4` per sense and `MAX_TRANSLATION_REQUESTS = 2` per translation call, preventing runaway networks for entries with long chains of cross-references.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide

**Slow dictionary loads on first open**
- Cause: `ensureLoaded` discovers packs and opens `StarDict`, which memory-maps the `idx` file for each pack.
- Behavior: work runs on a background IO scope; UI continues responding. Progress is not shown for local packs because they are loaded synchronously on demand.
- Mitigation: keep the number of installed packs small (cache capped at 2); avoid very large dictionaries on low-RAM devices.

**Empty results caused by locale/edition mismatch**
- Symptom: asking for French on `fr.wiktionary.org` returns nothing.
- Cause: strict mode rejects sections whose heading does not name the requested language exactly, and non-English editions only publish translation tables for words native to that edition.
- Resolution: pass the correct edition, relax strictness, or ensure the book declares a `bookLanguage` that matches the storey's language; `TranslationLanguages.same` pairs related codes (e.g. Bokmål ↔ Norwegian).

**Network failures behind proxies**
- Symptom: `TranslationsState.Failed` or `DictionaryState.Failed` showing the proxy host and a message from the stack trace.
- Cause: `IOException` from `respond` (DNS failure, unreachable host, TLS rejection, proxy handshake failure).
- Mitigation: verify the custom baseUrl is HTTPS and reachable; use `probe(baseUrl)` early so a typo is surfaced as a field-level error rather than a bare HTTP code in the reader.

**Corrupted or partially written dict files**
- Symptom: crash or silent disappearance of a dictionary.
- Behavior: `StarDict` constructor runs `requirePack` assertions on metadata keys and row bounds; violations throw immediately and are translated into a `Failed` operation (for imports) or a null lookup result. Partially written archives that lack `ifo`/`idx`/`dict` are rejected by the explicit `requirePack` after ZIP iteration.
- Mitigation: reinstall or re-import; uncommitted installs leave the temporary directory deleted by the `finally` block in `installPack`.

**High memory pressure on low-RAM devices**
- Cause: loading multiple StarDict packs or huge unpacked archives.
- Mitigation: keep only one or two packs enabled; `OFFLINE_DICTIONARY.MAX_CACHED_DICTIONARIES = 2` bounds live mappings. `StarDict.unpack` enforces per-member and total expanded-size limits; anything beyond is discarded.

**Section sources**
- [OfflineDictionary.kt:480-570](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/OfflineDictionary.kt#L480-L570)
- [StarDict.kt:60-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/StarDict.kt#L60-L200)
- [StarDict.kt:260-420](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/StarDict.kt#L260-L420)

## Practical Code Examples

### Resolve a word against a StarDict file
- Call `OfflineDictionary.lookup(context, packId, "water", fallbackWords = listOf("waters"))` from an IO coroutine; it returns `Lookup(pack, entries)` where each `StarDictEntry` exposes `headword`, optional `pronunciation`, structured `sections`, `notes` and optional `fallbackHtml`.
- To obtain suggestions instead of a hard lookup, call `OfflineDictionary.suggestions(context, packId, "wat")`, which runs edit-distance pruning across the index with periodic cancellation.

### Fall back to Wiktionary with a chosen edition
- Determine editions via `WiktionaryEditions.all` and build URLs with `DictionaryUrl.defaultBaseURL` or `DictionaryUrl.entryPage(base, word)`.
- Build the request list with `WiktionaryClient.languagesFor(publicationLanguage)`, which places the book's primary language first and always appends `"en"` as a distinct fallback.
- For non-English editions, route to the Parsoid HTML endpoint and rely on `parseWiktionaryEntryHtml` with `strict = false` to tolerate imperfect headings.

### Construct a DefinitionResult for rendering
- Use `DictionarySense.partOfSpeech`, `definitions`, and `language` directly.
- Render grammatical cross-references through `DictionarySense.resolved[index]` (type `ResolvedDefinition`), carrying the `DefinitionProblem` hint when a cross-reference could not be resolved.
- Translate definitions with `WiktionaryClient.translations(term, baseUrl, target)` using the target derived from `translationTarget(senses, edition, altLanguage)`, then display `TranslationSection.groups[i].terms` alongside the sense's gloss.

**Section sources**
- [WiktionaryClient.kt:80-210](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/WiktionaryClient.kt#L80-L210)
- [OfflineDictionary.kt:350-420](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/OfflineDictionary.kt#L350-L420)
- [StarDict.kt:60-150](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/StarDict.kt#L60-L150)
- [Wiktionary.kt:1-84](file://app/src/main/kotlin/com/chmouel/liseur/reader/dictionary/Wiktionary.kt#L1-L84)
- [WiktionaryEditions.kt:50-84](file://app/src/main/kotlin/com/chmouel/liseur/domain/WiktionaryEditions.kt#L50-L84)

## Conclusion
The remote Wiktionary side and the offline StarDict side share a common goal: produce clean, structured definitions ready for the reader's typography, rather than raw HTML dumps. `WiktionaryClient` owns transport details — identity headers, timeouts, caching, endpoint routing and unified error states — while `Wiktionary` and `WiktionaryHtml` handle the two distinct wire formats. `WiktionaryTranslations` bridges the absence of a translation API by reading, grouping, merging and script-filtering tables inline and via subpage moves. On device, `OfflineDictionary` tracks the stateful lifecycle of dictionary packs, picks the best match per book language, and keeps only the smallest viable number of packed indices resident. `StarDict` implements the ADB/IDX/SYN binary contract defensively: validated on load, memory-mapped for speed, bounded for safety, and degraded gracefully when content is corrupted. Together these layers provide robust, low-memory definition lookup across online and offline scenarios.

[No sources needed since this section summarizes without analyzing specific files]