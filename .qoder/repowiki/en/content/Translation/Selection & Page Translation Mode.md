# Selection & Page Translation Mode

<cite>
**Referenced Files in This Document**
- [ReaderTranslateEntry.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderTranslateEntry.kt)
- [SelectionToolbarSheet.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/SelectionToolbarSheet.kt)
- [PageTranslation.kt](file://app/src/main/kotlin/com/chmouel/liseur/translate/PageTranslation.kt)
- [PageTranslationStart.kt](file://app/src/main/kotlin/com/chmouel/liseur/translate/PageTranslationStart.kt)
- [SavedTranslations.kt](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt)
- [TranslateFeature.kt](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslateFeature.kt)
- [PageTranslationBar.kt](file://app/src/main/kotlin/com/chmouel/liseur/translate/PageTranslationBar.kt)
- [PageTranslationSheet.kt](file://app/src/main/kotlin/com/chmouel/liseur/translate/PageTranslationSheet.kt)
- [AppContainer.kt](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt)
- [0010-translation-on-selection.md](file://docs/adr/0010-translation-on-selection.md)
- [0045-translated-pages-save-coarse-positions.md](file://docs/adr/0045-translated-pages-save-coarse-positions.md)
- [0046-translated-sentences-are-kept-on-the-phone.md](file://docs/adr/0046-translated-sentences-are-kept-on-the-phone.md)
- [0048-page-translation-stays-on-for-the-book.md](file://docs/adr/0048-page-translation-stays-on-for-the-book.md)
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

The selection and page translation mode turns a highlighted passage into readable text in another language without leaving the reader. A user can translate a single selection in a sheet, or start translating the rest of the current page sentence by sentence while they read. Both paths share the same pipeline:

1. The selection is captured by the reader's chrome.
2. A menu entry offers Setup, Translate, or Stop.
3. The active `TranslateFeature` resolves to an available provider.
4. Each sentence is looked up, requested through that provider if missing, persisted into a separate Room database, and overlaid onto the page.
5. Whether each row stays translated for the rest of the book depends on ADR-0048.
6. A bar under the page shows progress, lets the user retry, change the service or languages, or stop.

This document explains how those parts connect, what the caller should pass, how to read the response, which settings control behavior, and what to check when results are empty, credentials expire mid-page, or slow network returns only part of the page.

## Project Structure

The relevant code lives in three areas:

- **Reader chrome**: selection capture and the three menu entries.
- **Translation feature abstraction**: a flavor-neutral interface separating UI from providers.
- **Translator runtime**: the sentence walker, cache, persistence, provider client, and page overlay.

```mermaid
graph TB
  subgraph "Reader Chrome"
    STS["SelectionToolbarSheet"]
    RTE["ReaderTranslateEntry"]
  end

  subgraph "Translation Abstraction"
    TF["TranslateFeature"]
    PTM["PageTranslationModes"]
  end

  subgraph "Translator Runtime"
    PTS["PageTranslationStart"]
    PTSentence["SentenceTranslator<br/>PageTranslationCache"]
    SVD["SavedTranslations / TranslationCacheDatabase"]
    BAR["PageTranslationBar"]
  end

  subgraph "Providers"
    MLK["Play build: MlKitEngine"]
    GEM["Play build: GeminiTranslationService"]
    FSS["Foss build: device-only path"]
  end

  STS --> TF
  RTE --> TF
  TF --> PTS
  PTS --> PTSentence
  PTSentence --> SVD
  PTSentence --> MLK
  PTSentence --> GEM
  PTSentence --> FSS
  PTS --> BAR
```

**Diagram sources**
- [SelectionToolbarSheet.kt:1-39](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/SelectionToolbarSheet.kt#L1-L39)
- [ReaderTranslateEntry.kt:1-33](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderTranslateEntry.kt#L1-L33)
- [TranslateFeature.kt:1-154](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslateFeature.kt#L1-L154)
- [PageTranslationStart.kt:1-38](file://app/src/main/kotlin/com/chmouel/liseur/translate/PageTranslationStart.kt#L1-L38)
- [PageTranslation.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/translate/PageTranslation.kt#L1-L200)
- [PageTranslationBar.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/translate/PageTranslationBar.kt#L1-L200)

**Section sources**
- [SelectionToolbarSheet.kt:1-39](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/SelectionToolbarSheet.kt#L1-L39)
- [ReaderTranslateEntry.kt:1-33](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderTranslateEntry.kt#L1-L33)
- [TranslateFeature.kt:1-154](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslateFeature.kt#L1-L154)

## Core Components

| Component | Responsibility | Key contract |
|---|---|---|
| `ReaderTranslateEntry` | Converts availability state into one visible reader menu item | `of(available, reflowable, translated, languages)` returns `Setup`, `Into`, `Stop`, or `null` |
| `SelectionToolbarSheet` | Renders the selection actions inside a modal bottom sheet | Wraps `ReadingSelectionActions` and forwards change/dismiss callbacks |
| `TranslateFeature` | Flavor-neutral translation API for UI | `openPage(source, target, bookUrl)`, `pageLanguages(...)`, `Sheet(...)`, `PageBar(...)` |
| `SentenceTranslator` | Single-service sentence translation with cache access | `translate(sentence, context, identity, book)` → `Translated?` |
| `PageTranslationCache` | In-memory and disk lookup keys for a run | `get(key)`, `put(key, value, stamp)`, `request(identity, work)` |
| `PageSentences` | Sentence extraction aligned with read aloud | `next()` → `PageSentence` or `null` |
| `startPageTranslation` | Lifecycle guard for opening, preparing position, then installing | Returns `true` once the translator is installed; closes otherwise |
| `TranslationCacheDatabase` | Separate Room database named `translations.db` | Persists sentences, kept modes, sync state, and account-clear rows |

**Section sources**
- [ReaderTranslateEntry.kt:1-33](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderTranslateEntry.kt#L1-L33)
- [SelectionToolbarSheet.kt:1-39](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/SelectionToolbarSheet.kt#L1-L39)
- [TranslateFeature.kt:1-154](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslateFeature.kt#L1-L154)
- [PageTranslation.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/translate/PageTranslation.kt#L1-L200)
- [PageTranslationStart.kt:1-38](file://app/src/main/kotlin/com/chmouel/liseur/translate/PageTranslationStart.kt#L1-L38)
- [SavedTranslations.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L1-L200)

## Architecture Overview

The selection-to-overlay lifecycle has five stages.

```mermaid
sequenceDiagram
  participant User as "Reader user"
  participant Chrome as "SelectionToolbarSheet"
  participant Menu as "ReaderTranslateEntry"
  participant Feature as "TranslateFeature"
  participant Runner as "startPageTranslation"
  participant Translator as "SentenceTranslator"
  participant Cache as "TranslationCacheDatabase"
  participant Overlay as "Current page renderer"

  User->>Chrome: Tap selected text
  Chrome-->>Menu: Build Select action list
  Menu->>Feature: Choose Setup / Into(target) / Stop
  Feature->>Runner: openPage(source, target, bookUrl)
  Runner->>Translator: open or resolve provider
  Runner->>Translator: prepare() finds starting place
  alt Provider chosen
    Runner->>Translator: install(translator, position)
    loop Per on-screen sentence
      Translator->>Cache: get(key)
      alt Cache miss
        Translator->>Translator: translate(sentence, context, identity)
        Translator->>Cache: put(key, translation, stamp)
      end
      Translator-->>Overlay: PageSwap(id, sentence, translation)
    end
  else No provider
    Runner-->>Feature: return null
    Feature-->>Chrome: Show setup instead of translation
  end
```

**Diagram sources**
- [SelectionToolbarSheet.kt:1-39](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/SelectionToolbarSheet.kt#L1-L39)
- [ReaderTranslateEntry.kt:1-33](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderTranslateEntry.kt#L1-L33)
- [TranslateFeature.kt:1-154](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslateFeature.kt#L1-L154)
- [PageTranslationStart.kt:1-38](file://app/src/main/kotlin/com/chmouel/liseur/translate/PageTranslationStart.kt#L1-L38)
- [PageTranslation.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/translate/PageTranslation.kt#L1-L200)
- [SavedTranslations.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L1-L200)

## Detailed Component Analysis

### Selection Capture and Toolbar Rendering

A user highlight does not call the translator directly. The reader's chrome renders `SelectionToolbarSheet`, which hosts `ReadingSelectionActions`. That component presents annotation actions such as highlights and notes together with the translation entry resolved by the current screen.

Two separate flows reach translation from here:

| Entry point | Caller | Result shown |
|---|---|---|
| `TranslateFeature.Sheet` | A dedicated translation action from the selection popup | A result sheet plus an option to continue with page translation |
| `ReaderTranslateEntry.Into` or `SetUp` | The reader overflow menu | Either immediate page translation or the configuration sheet |

For a plain selection, the caller builds a `book` lambda returning `BookFacts` when known. If the user requests page translation, the feature passes source/target choices back to the reader through `onTranslatePage`.

The toolbar itself is presentation-only: it wraps the modal sheet, applies content width caps, and forwards change callbacks for palette, tint toggles, and default tint changes. It does not contain translation logic.

**Section sources**
- [SelectionToolbarSheet.kt:1-39](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/SelectionToolbarSheet.kt#L1-L39)
- [TranslateFeature.kt:35-74](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslateFeature.kt#L35-L74)

### Reader Menu Entries: Setup, Into, and Stop

`ReaderTranslateEntry.of` is the single decision surface for the menu item. It returns exactly one of four values:

| Parameters | Returned entry | Visible effect |
|---|---|---|
| `reflowable = false` | `null` | Hides the item because fixed-layout pages cannot be translated in this mode |
| Already translated | `Stop` | Restores original text and clears the book's saved translation choice |
| Not available, but reflowable | `SetUp` | Opens Translation settings until a page translation can start |
| Available with explicit `languages` | `Into(languages)` | Starts translation immediately into the given target |
| Available without `languages` | `SetUp` | Same as unavailable, except availability differs across flavors |

This design keeps three distinct states readable at once: no translation capability, an unconfigured capability, and an already-active translation.

**Section sources**
- [ReaderTranslateEntry.kt:1-33](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderTranslateEntry.kt#L1-L33)

### Request Lifecycle Guard

`startPageTranslation` owns resource ownership between three phases:

1. **Open**: ask the feature for a `SentenceTranslator`.
2. **Prepare**: compute where the run begins.
3. **Install**: commit the translator and position only if `wanted()` still agrees.

If `open` returns `null`, or the reader navigates before `install` runs, the translator is closed. This is critical because services may keep expensive handles—device translators, session tokens, or large model instances.

There are two overloads. The shorter one uses `SentenceTranslator.close`, while the longer one accepts any disposable handle so shared objects such as read-aloud translations can outlive the initial installation safely.

**Section sources**
- [PageTranslationStart.kt:1-38](file://app/src/main/kotlin/com/chmouel/liseur/translate/PageTranslationStart.kt#L1-L38)

### Translation Provider Resolution

All UI talks to one abstract interface rather than individual implementations.

`TranslateFeature` exposes:

- `isAvailable` — whether the build offers some translation.
- `chosen` and `ready` — whether the reader explicitly selected a service and it is currently able to translate.
- `action` — the label used in the selection bar.
- `openPage(source, target, bookUrl)` — returns a running `SentenceTranslator` or `null`.
- `pageLanguages(declared, app)` — returns ready modes, or `null` when the reader must configure something first.
- `Sheet` — translates one passage and optionally offers page continuation.
- `PageBar` and `PageCredit` — render the runner controls and service attribution.

A flavor-neutral `None` implementation always returns `null` from `openPage`, so the same reader code can run without Play dependencies or a configured server.

**Section sources**
- [TranslateFeature.kt:1-154](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslateFeature.kt#L1-L154)
- [AppContainer.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L1-L200)

### Translated Sentence Storage

Each retained page translation is a row in a separate database rather than the main reader database.

| Entity or type | Purpose |
|---|---|
| `TranslatedSentence` | Book URL, hashed key, translation, last use time, and local save watermark |
| `TranslationCacheDatabase` | Base Room database holding tables including translated sentences and page translation modes |
| `TranslatedSentenceDao` | Lookup, bulk find, touch, replace, pull conflict handling, unsynced scan, trimming, export, and cleanup |
| `PageTranslationModeRow` | Book-local record of which source/target combination was left translated |
| `MemoryPageTranslationCache` | Per-open capacity cache checked before disk lookups |
| `Lookup` | Value, stamp, and refusal flag consumed by the runner |

The hash includes everything that can change meaning: service, server, model, languages, prompt version, previous sentence, and current sentence. Renaming a server preserves answers, but changing model, service, pair, or prompt version intentionally misses them. The primary index is `(book_url, key)`; indexes on `used_at` and `saved_at` support least-recently-used trimming and push ordering.

Trimming keeps at most 50,000 sentences. The character budget checks every 100 saves so repeated close-and-read cycles do not query size on every write. A separate table records kept books; trimmed rows belong to books outside that set.

**Section sources**
- [SavedTranslations.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L1-L200)
- [PageTranslation.kt:120-200](file://app/src/main/kotlin/com/chmouel/liseur/translate/PageTranslation.kt#L120-L200)

### Response Model and Calling Conventions

#### Kotlin-level call pattern

Callers should not instantiate providers directly. Instead, they follow this sequence:

1. Obtain the injected `TranslateFeature`.
2. Check `feature.chosen` before offering page translation.
3. Call `feature.pageLanguages(declared, app)`.
4. On success, call `feature.openPage(source, target, bookUrl)`.
5. If it returns a non-null `SentenceTranslator`, begin the page walk and display its bar.
6. If it returns `null`, offer `feature.SettingsScreen(...)` or `feature.SetupSheet(...)`.

#### Interpreting translation output

Each sentence produces either:

- A `Translated` object containing the translation text and the provider name used, or
- `null`, indicating that the service declined to answer because the caller's settings no longer match the saved `identity`.

A successful runner also receives a `PageSwap`, which adds the ordered id and flags needed by the page renderer: bilingual display and italic dialogue wrapping where the provider enables them. Failures appear as `Halted(PageTranslationState)`, which carries a `TranslationError` the reader can show behind the controls or after a short delay.

#### Batch behavior

Some providers set `batches = true`. When that flag is present, the runner sends several sentences together. Individual misses still go through normal per-sentence lookup, so caching remains consistent. A batch request returns ordered results matching the input order, so later sentences are rendered in correct placement even when earlier ones are served from cache.

**Section sources**
- [PageTranslation.kt:40-120](file://app/src/main/kotlin/com/chmouel/liseur/translate/PageTranslation.kt#L40-L120)
- [TranslateFeature.kt:74-120](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslateFeature.kt#L74-L120)

### Configuration Toggles

| Setting or decision | Behavior | Supporting element |
|---|---|---|
| ADR-0048 | The book stays translated between the same two languages across sessions until the user stops it | `PageTranslationModeRow` and the Stop menu entry |
| ADR-0045 | Coarse positions survive translation instead of quoting translated words | `href`, progression, and selector remain usable; BookOrbit CFI is withheld |
| ADR-0046 | Translated sentences persist on disk and are not backed up | `translated_sentences`, trim policies, and `cacheCount`/`cacheCharacters` |

ADR-0048 means reopening the book restarts translation from the restored position. Saved sentences frequently make that cost free, but a stale cache, changed prompt, evicted service, or missing provider forces live requests. The bar appears briefly when automatic restart occurs without fresh user interaction.

ADR-0045 avoids corrupted navigation: highlights, bookmarks, and EPUB CFIs are built from original extracted words. While a page is translated, new highlights, notes, and bookmarks are disabled and existing overlays are hidden until Stop restores the page.

ADR-0046 separates persistent text from transient session memory. Passages translated purely through the selection sheet are not saved; only page-mode sentences qualify for persistence.

**Section sources**
- [0048-page-translation-stays-on-for-the-book.md:1-53](file://docs/adr/0048-page-translation-stays-on-for-the-book.md#L1-L53)
- [0045-translated-pages-save-coarse-positions.md:1-63](file://docs/adr/0045-translated-pages-save-coarse-positions.md#L1-L63)
- [0046-translated-sentences-are-kept-on-the-phone.md:1-49](file://docs/adr/0046-translated-sentences-are-kept-on-the-phone.md#L1-L49)
- [ReaderTranslateEntry.kt:15-33](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderTranslateEntry.kt#L15-L33)

### Play vs Foss Provider Behavior

The difference is resolved at feature resolution, not in the reader page.

| Aspect | `play` build | `foss` build |
|---|---|---|
| Available feature | Full translation flow, including Gemini where enabled | Translation infrastructure remains present |
| Default provider path | Device translator, servers, and optional Gemini are discoverable | Only device-available options are offered unless the fork wires another provider |
| `openPage(null, target)` | May select device or provider according to current settings | Device path is expected to succeed only where a compatible translator exists |
| When nothing works | Still reachable via settings, but `ready` and `action` reflect readiness | `TranslateFeature.None` or unconfigured state hides page translation entirely |
| Credits | Service names include provider-specific identifiers | Device providers show their own destination name |

The important behavioral consequence is that both branches must treat `null` as a real result. A UI that assumes `openPage` never fails will show a blank overlay instead of offering setup or settings. The `None` implementation makes this safe even when the play features are stripped.

**Section sources**
- [TranslateFeature.kt:1-40](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslateFeature.kt#L1-L40)
- [TranslateFeature.kt:100-154](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslateFeature.kt#L100-L154)

## Dependency Analysis

```mermaid
classDiagram
  class TranslateFeature {
    +Boolean isAvailable
    +StateFlow~Boolean~ chosen
    +StateFlow~Boolean~ ready
    +openPage(source, target, bookUrl)
    +pageLanguages(declared, app)
    +Sheet(passage, declared, onDismiss, onTranslatePage, book, bookUrl)
    +PageBar(translator, state, answeredBy, theme, controls, onRetry, onStop, onChange, modifier)
  }

  class SentenceTranslator {
    +String? source
    +String target
    +answering() String
    +destination String?
    +model String?
    +contextSize(identity) TranslationContextSize?
    +book(identity, facts) String?
    +translate(sentence, context, identity, book) Translated?
    +batches Boolean
    +translateBatch(sentences, context, identity, book) List~Translated~?
    +cached(count) void
    +close() void
  }

  class PageTranslationCache {
    +request(identity, work) T
    +get(key) Lookup
    +put(key, value, stamp) void
  }

  class MemoryPageTranslationCache {
    -LinkedHashMap~String,String~ entries
    +get(key) Lookup
    +put(key, value, stamp) void
  }

  class TranslationCacheDatabase {
    +TranslatedSentenceTable
    +PageTranslationModeTable
  }

  class TranslatedSentenceDao {
    +find(bookUrl, key) String?
    +findAll(bookUrl, keys) List
    +touch(bookUrl, key, now) void
    +put(row) void
    +drop(ids) void
    +clear() void
  }

  class PageSentence {
    +String text
    +String href
    +String? selector
    +String? before
    +follows(previous, matched) Boolean
  }

  class PageSwap {
    +Int id
    +PageSentence sentence
    +String translation
    +String by
    +Boolean bilingual
    +Boolean italic
  }

  TranslateFeature --> SentenceTranslator : "creates"
  SentenceTranslator --> PageTranslationCache : "reads and writes"
  PageTranslationCache <|-- MemoryPageTranslationCache
  TranslationCacheDatabase --> TranslatedSentenceDao : "exposes DAOs"
  SentenceTranslator --> TranslatedSentenceDao : "persists"
  SentenceTranslator --> PageSentence : "consumes"
  PageSwap --> PageSentence : "references"
```

**Diagram sources**
- [TranslateFeature.kt:1-154](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslateFeature.kt#L1-L154)
- [PageTranslation.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/translate/PageTranslation.kt#L1-L200)
- [SavedTranslations.kt:30-200](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L30-L200)

Coupling is deliberately bounded:

- UI depends only on `TranslateFeature`; provider implementations stay behind it.
- The runner depends on `PageSentences`, `SentenceTranslator`, and `PageTranslationCache`, never on a specific provider.
- Persistence depends on DAO abstractions; migrations evolve `TranslationCacheDatabase` separately from the reader database.
- Identity strings centralize cache keys, so provider changes do not silently reuse unrelated answers.

Indirect dependencies worth tracking during troubleshooting are `BookFacts`, which travel with each network sentence for context, and the credential store referenced indirectly by `ServiceTranslate` clients. Those affect failure symptoms more than the selection trigger itself.

## Performance Considerations

Several decisions reduce perceived latency during reading:

| Optimization | Impact |
|---|---|
| `PageTranslationCache` with 2,000 entries | Repeated pages, scrolling backward, or reopen reads avoid network cost |
| Two-tier cache (memory first, then disk) | First few scans of a chapter often hit RAM |
| Character-based trimming checked every 100 saves | Avoids `SUM(LENGTH(...))` on every write |
| `used_at` index supports deterministic oldest-first eviction | Eviction order remains predictable after crashes |
| Batching enabled per provider | Reduces round-trips for long pages |
| `answer()` string compared before sending requests | Prevents accidentally sending text to a different configured service |

Because translation replaces visible words, layout can shift as new translations arrive. The runner tolerates readers moving within or beyond the sentence stream, restarting only when the page has settled and the intended start is still valid.

**Section sources**
- [PageTranslation.kt:150-200](file://app/src/main/kotlin/com/chmouel/liseur/translate/PageTranslation.kt#L150-L200)
- [SavedTranslations.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L1-L200)

## Troubleshooting Guide

### Empty results because no provider is configured

**Symptom:** The translator returns `null`, the selection sheet offers setup, or the page translation never starts.

**Checklist:**

1. Confirm `TranslateFeature.isAvailable` reflects the build.
2. Read `TranslateFeature.ready`. Translation is opt-in even where the device translator exists.
3. Confirm `pageLanguages(...)` is not `null`; unresolved source or target leaves setup required.
4. Verify `chosen` is `true` before treating `openPage` failure as unexpected.
5. Inspect the error shown by `PageTranslationState.Halted` after retries are exhausted.

**Resolution:** Use `TranslateFeature.SetupSheet(...)` when the reader has not yet committed to a service. After configuration, call `refresh()` before retrying, because readiness can change based on network status, device packages, or account credentials.

**Section sources**
- [TranslateFeature.kt:15-35](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslateFeature.kt#L15-L35)
- [ReaderTranslateEntry.kt:20-33](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderTranslateEntry.kt#L20-L33)

### Credentials expiring mid-page

**Symptom:** Earlier sentences render from cache while later sentences return `null`, or the runner switches to `Halted` after some progress.

**Behavior:** A cached response is reused only when its `identity` still matches the current caller identity. Changed credentials change identity, so later sentences are treated as misses and may fail. Successful responses still update cache timestamps, so recovering quickly avoids repeating the whole page.

**Recommended flow:**

```mermaid
flowchart TD
  Start(["Sentence arrived"]) --> CheckCache["Read cached Lookup"]
  CheckCache --> Hit{"Identity and key match?"}
  Hit -->|Yes| Render["Render cached translation"]
  Hit -->|No| Ask["Send translate request"]
  Ask --> Success{"Request succeeded?"}
  Success -->|Yes| Persist["Persist with fresh identity"]
  Success -->|No| State["Record Halted state"]
  State --> RetryPrompt["Offer retry when reader is available"]
  Persist --> Render
  Render --> End(["Advance to next sentence"])
  RetryPrompt --> End
```

**Section sources**
- [PageTranslation.kt:90-120](file://app/src/main/kotlin/com/chmouel/liseur/translate/PageTranslation.kt#L90-L120)
- [SavedTranslations.kt:20-60](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L20-L60)

### Slow network causing partial pages

**Cause:** Network latency, per-sentence quotas, or timeouts leave only the front portion translated.

**Expected behavior:** The reader continues walking sentences even when some fail. A halted runner can resume from the last successful boundary rather than restarting the entire page.

**Mitigations:**

- Prefer providers reporting `batches = true` for long contiguous pages.
- Ensure context is configured correctly; services that expect preceding context may refuse isolated late sentences.
- Keep `TranslationContextSize.OFF` only for providers whose documentation says they need none.
- Let `PageTranslationCache` absorb quick retrials of previously failed identities after credentials recover.
- Do not cancel and immediately restart the same book while `wanted()` becomes invalid during navigation; let `startPageTranslation` drop the abandoned instance.

**Section sources**
- [PageTranslationStart.kt:9-38](file://app/src/main/kotlin/com/chmouel/liseur/translate/PageTranslationStart.kt#L9-L38)
- [PageTranslation.kt:80-120](file://app/src/main/kotlin/com/chmouel/liseur/translate/PageTranslation.kt#L80-L120)

### Retrying or clearing only cached pages for the active book

Use the following mapping of user intent to the appropriate operation:

| User intent | Correct operation | Effect |
|---|---|---|
| Retry a failed sentence | Invoke the page bar `onRetry` callback | Re-runs the pending run while keeping the current translator and position |
| Clear all translations | Clear `translated_sentences` through `SavedTranslations` | Drops saved sentences outside `kept_translations` |
| Remove translations for one book only | Use book-scoped deletion keyed by `book_url` | Preserves other books' cached pages |
| Keep a book translated | Leave its `PageTranslationModeRow` alone | ADR-0048 chooses the mode separately from raw cache contents |
| Clear settings but keep book choice | Do not clear `page_translation_modes` | Book reopens translated again, subject to provider availability |
| Fix wrong provider being reused | Change service, model, or language pair | Changes identity, forcing new requests for subsequent sentences |

`cacheCount()` and `cacheCharacters()` exclude kept books, making them reliable when judging whether a “clear” will actually reduce space. Conversely, `keptBytes()` measures bytes belonging to books left translated, which survive a general clear.

**Section sources**
- [SavedTranslations.kt:100-170](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L100-L170)
- [0048-page-translation-stays-on-for-the-book.md:30-53](file://docs/adr/0048-page-translation-stays-on-for-the-book.md#L30-L53)
- [PageTranslationBar.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/translate/PageTranslationBar.kt#L1-L200)

## Conclusion

The selection and page translation mode connects a small, well-defined selection surface to a larger translator subsystem while isolating provider differences behind `TranslateFeature`. A user's highlight reaches a single menu entry; the entry decides between setup, immediate translation, or stop. Once a provider opens successfully, `startPageTranslation` guarantees that a disposed translator is released whenever preparation fails or the reader moves away.

Caching is layered and auditable: memory holds recent answers for the current open, Room stores hashed answers by book, and ADR-0048 separates the *choice* to stay translated from the *content* of those translations. The practical testing checklist is therefore simple: verify feature readiness, confirm the provider returned, validate the identity map, inspect cached versus live rows, and exercise retry and clear boundaries independently.