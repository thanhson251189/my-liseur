# Translation

<cite>
**Referenced Files in This Document **
- [TranslateFeature.kt](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslateFeature.kt)
- [TranslationService.kt](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslationService.kt)
- [ServiceTranslate.kt](file://app/src/main/kotlin/com/chmouel/liseur/translate/ServiceTranslate.kt)
- [SavedTranslations.kt](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt)
- [AccountTranslationClears.kt](file://app/src/main/kotlin/com/chmouel/liseur/translate/AccountTranslationClears.kt)
- [PageTranslationModes.kt](file://app/src/main/kotlin/com/chmouel/liseur/translate/PageTranslationModes.kt)
- [BookFacts.kt](file://app/src/main/kotlin/com/chmouel/liseur/translate/BookFacts.kt)
- [WholeBookPreparation.kt](file://app/src/main/kotlin/com/chmouel/liseur/translate/WholeBookPreparation.kt)
- [SessionFallbackPageTranslationCache.kt](file://app/src/main/kotlin/com/chmouel/liseur/translate/mypretranslate/SessionFallbackPageTranslationCache.kt)
- [PreTranslatePlan.kt](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslatePlan.kt)
- [PreTranslateService.kt](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateService.kt)
- [TranslateFeatureFactory.kt (Play)](file://app/src/play/kotlin/com/chmouel/liseur/translate/TranslateFeatureFactory.kt)
- [TranslateFeatureFactory.kt (Foss)](file://app/src/foss/kotlin/com/chmouel/liseur/translate/TranslateFeatureFactory.kt)
- [TranslationCacheDatabase/6.json](file://app/schemas/com.chmouel.liseur.translate.TranslationCacheDatabase/6.json)
- [0010-translation-on-selection.md](file://docs/adr/0010-translation-on-selection.md)
- [0045-translated-pages-save-coarse-positions.md](file://docs/adr/0045-translated-pages-save-coarse-positions.md)
- [0046-translated-sentences-are-kept-on-the-phone.md](file://docs/adr/0046-translated-sentences-are-kept-on-the-phone.md)
- [0048-page-translation-stays-on-for-the-book.md](file://docs/adr/0048-page-translation-stays-on-for-the-book.md)
- [0050-clearing-translations-reaches-the-account.md](file://docs/adr/0050-clearing-translations-reaches-the-account.md)
- [0062-whole-book-translations-stay-on-the-phone.md](file://docs/adr/0062-whole-book-translations-stay-on-the-phone.md)
- [mypretranslate.md](file://docs/fork/mypretranslate.md)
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

The Translation subsystem lets a reader translate selected passages and, for supported services, translate a whole book page-by-page or in one background pass. It is built around two cooperating ideas:

- A **flavor-neutral abstraction** (`TranslateFeature`) that exposes translation to the reader toolbar, settings screen, and pages without revealing which provider is behind it.
- A **provider registry** implemented by `ServiceTranslate`, which resolves the user's chosen service from settings at call time, wraps each call with request-owner accounting, and wires the shared sentence cache plus the liseur-sync account-clear pipeline.

Two behavior modes are exposed to readers:

| Mode | Invocation path | Result surface | Persistence |
| --- | --- | --- | --- |
| On-selection translation | Long-press text → selection popup → Translate action | Bottom sheet (same place as dictionary lookups) | Not saved; each call is a fresh network call |
| Page-by-page / whole-book translation | From the translation bar (`PageBar`) → choose languages → Start | Page reflows with injected translations; a bar shows status and Stop | Sentences cached in `translations.db`; "page stays on" flag persisted per book URL |

Results land in a separate Room database (`translations.db`) that tracks individual translated sentences, the "page translation mode" (source/target pair) kept per local book URL, liseur-sync push/pull watermarks, account-clear requests, and peer rekey moves. The plan directory `mypretranslate/` sits outside this core: it owns the pre-translation planner, foreground job orchestration, fallback cache stamping, and preference storage used by fork-specific "translate N chapters ahead" and "whole book" jobs.

Behavioral guarantees are documented in ADRs: ADR-0010 (selection translation, opt-in, no default endpoint), ADR-0045 (translated pages save coarse positions), ADR-0046 (sentences kept on the phone, capped store), ADR-0048 (page translation persists across app death until Stop), ADR-0050 (clearing reaches the lisezr-sync account via `translation_account_clears`), and ADR-0062 (whole-book translations stay on the phone with a background job).

**Section sources**
- [TranslateFeature.kt:1-154](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslateFeature.kt#L1-L154)
- [TranslationService.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslationService.kt#L1-L200)
- [0010-translation-on-selection.md:1-55](file://docs/adr/0010-translation-on-selection.md#L1-L55)
- [0046-translated-sentences-are-kept-on-the-phone.md:1-49](file://docs/adr/0046-translated-sentences-are-kept-on-the-phone.md#L1-L49)

## Project Structure

```mermaid
graph TB
    subgraph "Flavor providers"
        Play["TranslateFeatureFactory<br/>(play)"]
        Foss["TranslateFeatureFactory<br/>(foss)"]
    end

    subgraph "Translation core<br/>app/src/main/.../translate"
        Feature["TranslateFeature interface"]
        Service["ServiceTranslate"]
        Tls["TranslationService interface"]
        Saved["SavedTranslations"]
        Account["AccountTranslationClears"]
        Modes["PageTranslationModes"]
        Facts["BookFacts"]
        Prep["WholeBookPreparation"]
    end

    subgraph "Fork planner<br/>app/src/main/.../mypretranslate"
        Plan["PreTranslatePlan"]
        PService["PreTranslateService"]
        SessionFallback["SessionFallbackPageTranslationCache"]
    end

    DB["translations.db"]

    Play --> Service
    Foss --> Service
    Feature --> Service
    Service --> Tls
    Service --> Saved
    Service --> Account
    Service --> Modes
    Service --> Facts
    Service --> Prep
    Prep --> Saved
    PService --> Plan
    SessionFallback --> Saved
    Saved --> DB
```

**Diagram sources **
- [TranslateFeature.kt:1-154](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslateFeature.kt#L1-L154)
- [ServiceTranslate.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/translate/ServiceTranslate.kt#L1-L200)
- [TranslateFeatureFactory.kt (Play):1-34](file://app/src/play/kotlin/com/chmouel/liseur/translate/TranslateFeatureFactory.kt#L1-L34)
- [TranslateFeatureFactory.kt (Foss):1-31](file://app/src/foss/kotlin/com/chmouel/liseur/translate/TranslateFeatureFactory.kt#L1-L31)
- [PreTranslateService.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateService.kt#L1-L200)

The structure follows a thin flavor-layer + shared-core pattern:

- `app/src/play/.../translate/TranslateFeatureFactory.kt` builds the service list including `MlKitTranslationService` (Google ML Kit on-device) and `GeminiTranslationService`.
- `app/src/foss/.../translate/TranslateFeatureFactory.kt` omits those Play-only providers so only `DeviceTranslationService`, fork-provided translators (`MoxhiTranslationService`, `QtTranslationService`), and `ServerTranslationService` ship.
- `ServiceTranslate` is the single composition root for both flavors; it receives `saved`, `accountClears`, `requestFullSync`, and `offersSetup` through constructor arguments rather than importing build-scoped classes.

**Section sources**
- [TranslateFeatureFactory.kt (Play):1-34](file://app/src/play/kotlin/com/chmouel/liseur/translate/TranslateFeatureFactory.kt#L1-L34)
- [TranslateFeatureFactory.kt (Foss):1-31](file://app/src/foss/kotlin/com/chmouel/liseur/translate/TranslateFeatureFactory.kt#L1-L31)

## Core Components

### TranslateFeature — flavor-neutral entry point

`TranslateFeature` is the interface the reader sees: whether a service has been explicitly chosen (`chosen`), whether it is currently able to translate (`ready`), the selection-bar label (`action`), and the UI building blocks (`Sheet`, `SettingsEntry`, `SettingsScreen`, `PageBar`). Its `None` sentinel is never offered to readers — when nothing can translate, no translate row or button is drawn.

Key methods the caller depends on:

- `openPage(source, target, bookUrl)` returns a `SentenceTranslator` that translates sentence-by-sentence for a page run, or `null` when there is no service configured.
- `pageLanguages(declared, app)` resolves the source/target pair a page can be read in, or `null` when the reader must set something up first.
- `refresh()` forces the current service to re-check its configuration, which is needed after system language packs finish installing.
- `Sheet(...)` renders the bottom sheet for an isolated passage translation and, when supplied with `onTranslatePage`, offers to continue translating from that spot into the full page.

**Section sources**
- [TranslateFeature.kt:1-154](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslateFeature.kt#L1-L154)

### ServiceTranslate — resolver, request router, and cache owner

`ServiceTranslate` holds the chosen service id and resolves it fresh from `AppSettings` at each use, which means changing settings mid-operation takes effect immediately. It implements `TranslateFeature` and also owns:

- `service: Flow<TranslationService>` — the resolved provider, rebuilt whenever settings change.
- `provider: Flow<String?>` and `chosen: StateFlow<Boolean>` — whether the reader explicitly named a provider.
- `ready: StateFlow<Boolean>` — the chosen provider reports itself configured; translation is offered only then.
- `bookContext`, `target`, `context`, `takesContext`, `takesBook` — flows describing what extra context a sentence carries.
- `choose(service)` and `chooseServer(id)` — persist the reader's choice.
- `translate(...)` — opens a run on the chosen service, wrapped by `TranslationRequests` keyed by the service's owner (used for per-account retries); errors flow through `beginPassage()` usage reporting.
- `wholeBookIdentity(...)` and `wholeBookConfiguration(...)` — stable keys for pinned whole-book runs, combining service, model, languages, context, prompt version, preferences identity, and the liseur-sync generation.

A subtle but important detail: a server that is not listed, or a service this build lacks, falls back to the device translator; however, the device translator is only used because `configured` is true — the Play build lists it explicitly, while the foss build relies on it as the no-op default.

**Section sources**
- [ServiceTranslate.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/translate/ServiceTranslate.kt#L1-L200)

### TranslationService — per-provider contract

Every provider implements `TranslationService`. Common responsibilities include:

- Identity and discovery: `id`, `label`, `summary`, `icon`, `detectsLanguage`, `configured`.
- Resolution helpers: `owner(s)`, `model(s)`, `savedModel`, `readyWith`, `saveModel`, `offers`, `ModelMenu`, `hasModels`.
- Context flags: `usesContext` and `usesBook`, controlling whether prior sentences and the book template travel with each request.
- Language discovery: `targets(source)` returning a `Map<String, PairState>` where `PairState` is `Ready`, `NeedsDownload`, or `Unsupported`.
- Translation APIs: `translate(passage, source, target, context, book)` and the streaming `open(source, target, s, preferences)` returning a `TranslationRun`.
- Whole-book readiness: `supportsPinned`, `openPinned(...)`, `wholeBookPrice(...)`, `requestCharacters(...)`, `credited`, `Credit`, `consent`, `action`, `pageAction`.

`TranslationRun` exposes `translate(sentence, context, book)` plus optional `translateBatch(sentences, context, book)` gated on the `batches` flag. Batching is how Gemini and OpenAI-compatible servers pack several sentences into a single request for whole-book work.

**Section sources**
- [TranslationService.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslationService.kt#L1-L200)

### PageTranslationModes — remembered per-book pair

`PageTranslationModes` remembers a `(source?, target)` pair for a local book URL, with `remember(mode)`, `forget(onFailed)`, and `saved()`. `MemoryPageTranslationModes` keeps the same data in memory for the lifetime of an open book. A concrete implementation backed by `page_translation_modes` persists the same shape across processes and restarts (ADR-0048).

Note that the stored values contain only the two language codes and no text, so clearing them does not remove sentence content.

**Section sources**
- [PageTranslationModes.kt:1-35](file://app/src/main/kotlin/com/chmouel/liseur/translate/PageTranslationModes.kt#L1-L35)

### BookFacts and TranslationBookContext — what gets sent to AI translators

`BookFacts` carries title, author, chapter, percent, and language — any may be null. `byResource(...)` builds a map keyed by the canonical resource path of each `PageSentence`, carrying forward the previous chapter when a resource has no title.

`TranslationBookContext` defines the placeholder tokens `{title}`, `{author}`, `{chapter}`, `{percent}`, `{language}` and the default template, enforces a 1,000-character maximum, and provides `render(template, facts)` which drops lines whose placeholders have no value so no line reads "Author: ". Changing the template changes the answer key, so old cached answers stop being served.

**Section sources**
- [BookFacts.kt:1-105](file://app/src/main/kotlin/com/chmouel/liseur/translate/BookFacts.kt#L1-L105)

### WholeBookPreparation — stage-gated validation

`WholeBookPreparation` wraps a supplier of `WholeBookPreview` (sentence-level coverage over the EPUB) and drives three stages: `OPENING`, `VALIDATING`, `SCANNING`, and `FINISHING`. Consumers observe `state` and can call `prepare(retryFailures)`, `validate()`, or `cancel()`. The `retryFailures` flag lets the scanner skip known refusals on a second pass instead of failing outright, which is what the "check" step in the whole-book UI uses.

**Section sources**
- [WholeBookPreparation.kt:1-80](file://app/src/main/kotlin/com/chmouel/liseur/translate/WholeBookPreparation.kt#L1-L80)

## Architecture Overview

The runtime flow splits into a warm path (selection and page translation) and a cold path (whole-book preparation and background execution).

```mermaid
sequenceDiagram
    participant Reader as "Reader toolbar"
    participant Feature as "TranslateFeature"
    participant Svc as "ServiceTranslate"
    participant Res as "TranslationService"
    participant Cache as "SavedTranslations"
    participant Acc as "AccountTranslationClears"
    participant Server as "Provider server / ML Kit"

    Reader->>Feature: Sheet(passage, declared, onDismiss, onTranslatePage)
    Feature->>Svc: chosen + service
    Svc->>Res: targets(source)
    Res-->>Svc: Ready / NeedsDownload / Unsupported
    Feature-->>Reader: Sheet showing Translate and Start page

    Note over Reader,Svc: On selection, translate(pathage)
    Reader->>Svc: translate(service, passage, source, target, book)
    Svc->>Res: open(source, target, settings, prefs)
    Res-->>Svc: TranslationRun
    Svc->>Res: run.translate(passage, null, about)
    Res->>Server: HTTP / device translator call
    Server-->>Res: translated text
    Res-->>Svc: result
    Svc-->>Reader: result displayed in sheet

    Note over Reader,Svc: If the reader taps "start translating the page"
    Reader->>Feature: pageLanguages(declared, app)
    Feature-->>Reader: Mode(source, target) if supported

    Note over Acc,Server: When removal or finishing occurs
    Acc->>Acc: forBook(bookUrl) -> peer + workId
    Acc->>Server: DELETE v1/works/{id}/translations (async)
```

**Diagram sources **
- [TranslateFeature.kt:1-154](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslateFeature.kt#L1-L154)
- [ServiceTranslate.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/translate/ServiceTranslate.kt#L1-L200)
- [AccountTranslationClears.kt:1-57](file://app/src/main/kotlin/com/chmouel/liseur/translate/AccountTranslationClears.kt#L1-L57)

The sequence shows the two explicit entry points:

1. **On-selection translation** — `Feature.Sheet(...)` → `ServiceTranslate.translate(...)`, which opens a `TranslationRun`, calls `translate` once, and surfaces the result. Nothing is cached on this path; passing `book` still travels the book template unmodified.
2. **Page-by-page translation** — `Feature.openPage(...)` returns a `SentenceTranslator` whose underlying `TranslationRun` is reused for the whole page; each sentence goes through the same `requests.run{ }` block but is deduplicated across callers.

## Detailed Component Analysis

### On-selection translation

ADR-0010 is the authority here: translate is off by default because selecting a default endpoint turns an opt-in feature into opt-out. The client lives beside the dictionary lookup — one POST on `Dispatchers.IO`, every failure surfacing as a quiet message inside the result sheet rather than an error dialog interrupting reading. Selections leave the device only for the endpoint the reader configured.

Because the sheet is a sibling of the dictionary sheet, the translate action is hidden unless an endpoint exists or an explicit service is configured. The visibility rule mirrors the dictionary action exactly.

**Section sources**
- [0010-translation-on-selection.md:1-55](file://docs/adr/0010-translation-on-selection.md#L1-L55)
- [TranslateFeature.kt:60-100](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslateFeature.kt#L60-L100)

### Page-by-page translation

When page translation is running, the page text is replaced sentence-by-sentence as translations arrive, typically a few sentences ahead of the reader. Injected JavaScript records each changed node's original text so stopping translation restores the book verbatim. Positions saved while the page is translated retain `href`, progression, and the element selector but deliberately do **not** quote translated text — quoted text would point at words the book does not contain, breaking highlights, bookmarks, and the CFI shipped to BookOrbit. Highlights, notes, and new bookmarks are disabled while translating; read-aloud instead plays the translations sentence by sentence.

**Section sources**
- [0045-translated-pages-save-coarse-positions.md:1-63](file://docs/adr/0045-translated-pages-save-coarse-positions.md#L1-L63)

### Translation persistence and the sentence cache

Sentences translated during a page run are written to `translations.db` under the `translated_sentences` table, keyed by the local book URL and a hash derived from service, model, languages, prompt version, previous sentence, and the sentence itself. Two timestamps drive the lifecycle:

- `used_at` — last access time, used for least-recently-evicted ordering.
- `saved_at` — write time, only set for translations produced on this phone; rows pulled from a peer keep `saved_at = 0` so they are never pushed back (ADR-0052) and their own watermark is preserved.

The store is bounded: at most 50,000 sentences and about 20 million characters, dropping the least recently read first. The sentence cap is enforced on every save; the character budget is checked once per 100 saves. Removing a book sweeps out its rows. `cacheCount()` and `cacheCharacters()` count only rows whose book is *not* a kept whole-book translation; `keptBytes()` sums bytes for kept books. `dropOldest` removes by oldest `used_at` among non-kept rows.

A secondary invariant lives in the same database: `page_translation_modes` stores the retained `(source?, target)` pair for each local book URL, so a book reopened while translation is active starts translating again from wherever it lands. Removing the book deletes its row; clearing saved translations does not, because it is a choice rather than a cache (ADR-0048).

**Section sources**
- [SavedTranslations.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L1-L200)
- [TranslationCacheDatabase/6.json:1-200](file://app/schemas/com.chmouel.liseur.translate.TranslationCacheDatabase/6.json#L1-L200)
- [0046-translated-sentences-are-kept-on-the-phone.md:1-49](file://docs/adr/0046-translated-sentences-are-kept-on-the-phone.md#L1-L49)
- [0048-page-translation-stays-on-for-the-book.md:1-53](file://docs/adr/0048-page-translation-stays-on-for-the-book.md#L1-L53)

### Clearing translations and the account-clear pipeline

`AccountTranslationClears` is the bridge between local actions and the lisezr-sync account:

- `peer()` resolves the connected lisezr-sync account key, or `null`.
- `forBook(bookUrl)` looks up the alias the account knows the book by and returns a `TranslationAccountClear`; empty when there is no connected account or the alias is unusable — a guessed name is deliberately refused because clearing another book would be worse than leaving this one.
- `observeConnected()` and `observeBooks()` expose flows that gate the UI offer to clear the account copy.
- `everyWork()` returns the account-wide clear when an account is connected.

Clears owed to the account are recorded as rows in `translation_account_clears` (database version 4 and above): `peer_id`, `work_id`, and a `generation` counter. The clear is idempotent — a later success settles the row only if it matches the generation that was sent — so a clear asked again while the first is still in flight is retried. Rows are keyed by peer, so `RemoteAccountRepository`'s rekey and disconnect carry or drop them with the rest of the peer's bookkeeping.

The translation pass sends owed clears before it pulls anything from the account: a successful response settles the row; a `404` whose error indicates the work was not found settles it; a `404` with any other error keeps it; any failure without a `404` keeps it and the pass skips every work the row covers so stale rows cannot be pulled back before the clear arrives. Against a server older than ADR-0053, clears are dropped and logged rather than accumulating forever.

**Section sources**
- [AccountTranslationClears.kt:1-57](file://app/src/main/kotlin/com/chmouel/liseur/translate/AccountTranslationClears.kt#L1-L57)
- [0050-clearing-translations-reaches-the-account.md:1-93](file://docs/adr/0050-clearing-translations-reaches-the-account.md#L1-L93)

### Separation between the translate core and `mypretranslate/`

The `mypretranslate/` package is intentionally outside the core translation layer and owned by the fork. Its contract is expressed through `PreTranslatePlan`:

- `PreTranslateMode.OFF`, `AHEAD_CHAPTERS`, `WHOLE_BOOK` describe intent.
- `orderedChapterIndices(currentIndex, totalChapters, mode, aheadChapters)` computes the order: ahead mode yields `[currentIndex .. min(currentIndex + N, total - 1)]`; whole-book yields `[currentIndex .. total - 1]` followed by `[0 .. currentIndex - 1]` so upcoming chapters complete first.
- `shouldAutoPreTranslate(mode, onDeviceOnly, destination)` gates automatic background execution — paid/cloud services are skipped when `onDeviceOnly` is true (the default), protecting against unintended billing.
- `isOnDeviceProvider(destination)` classifies a destination as on-device when it is null.
- `preTranslateIdentityKey(snapshot)` hashes only the settings that change raw translation output, deliberately excluding display-only toggles like bilingual formatting, italic dialogue, or text-fix revision.
- `classifyPreTranslateError(error)` maps `TranslationError` subclasses into pause-vs-continue decisions: `Refused`, `Empty`, `Truncated`, `Malformed` are isolated sentence failures that pre-translation skips; `Network`, `RateLimited`, `NotDownloaded` cause pauses; setup problems (`NotSetUp`, `InvalidKey`, `NoEndpoint`, `ModelNotFound`, `LocalNetworkBlocked`, `Unsupported`) fall under `NotSetUp`; everything else becomes `Other`.
- `isWebNovelEpubPath(filePath, webNovelDir)` validates that an EPUB resides under the web-novel directory so out-of-library files can have their cache persisted.

`PreTranslateService` is an Android foreground service of type `dataSync` that keeps a whole-book pre-translation alive when the reader switches apps or locks the screen, holding a 6-hour partial wake lock matching Android's `dataSync` time limit. Notifications allow Pause and Stop, and the service releases its wake lock and stops itself when the observed state is no longer `Running`.

`SessionFallbackPageTranslationCache` wraps a delegate `PageTranslationCache` (backed by `SavedTranslations.BookCache`) with an in-memory `LinkedHashMap` keyed by identity and guarded by a monotonic stamp. When the delegate advances its stamp — triggered by `SavedTranslations.clear()`, `clearBook()`, or a model switch — all entries are discarded. Reads miss through when `stamp == MISSED_STAMP`; writes bypass the fallback entirely in that case. Default capacity is 2,000 entries. This matters specifically for EPUBs opened outside the library: `SavedTranslations` drops writes for unshelved URLs, so without the fallback a stopped-and-restarted page translation would redownload cached sentences.

**Section sources**
- [PreTranslatePlan.kt:1-185](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslatePlan.kt#L1-L185)
- [PreTranslateService.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateService.kt#L1-L200)
- [SessionFallbackPageTranslationCache.kt:1-72](file://app/src/main/kotlin/com/chmouel/liseur/translate/mypretranslate/SessionFallbackPageTranslationCache.kt#L1-L72)

```mermaid
flowchart TD
    Start(["Reader opens book"]) --> CheckMode["Load PageTranslationModes.saved()<br/>page_translation_modes"]
    CheckMode --> HasMode{"Source/target stored?"}
    HasMode -->|Yes| ResolveService["Resolve TranslationService from AppSettings"]
    HasMode -->|No| Idle(["Book opens normally"])

    ResolveService --> OpenRun["open(source, target, settings, preferences)"]
    OpenRun --> ScanCache["Scan SavedTranslations for matching keys"]
    ScanCache --> FillPage["Replace matching sentences in the page"]
    FillPage --> Active({"Active?"})

    Active -->|Yes| Stream["Stream remaining sentences<br/>translate() per sentence"]
    Stream --> Save["Persist with used_at + saved_at"]
    Save --> Stream

    Active -->|Stopped| Forget["PageTranslationModes.forget()"]
    Forget --> Restore["Restore original text nodes"]
    Restore --> Idle

    Save --> TrimCheck{"Reached sentence or<br/>character budget?"}
    TrimCheck -->|Yes| Evict["dropOldest by used_at<br/>among non-kept rows"]
    Evict --> Save
    TrimCheck -->|No| Save
```

**Diagram sources **
- [PageTranslationModes.kt:1-35](file://app/src/main/kotlin/com/chmouel/liseur/translate/PageTranslationModes.kt#L1-L35)
- [ServiceTranslate.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/translate/ServiceTranslate.kt#L1-L200)
- [SavedTranslations.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L1-L200)

### Play-only vs fork-provided translators

The two `TranslateFeatureFactory` implementations differ in their `services` list:

| Provider | Build | Purpose | Notes |
| --- | --- | --- | --- |
| `DeviceTranslationService` | Both | OS-provided translation | Sends nothing off-device; always available if the device supports the language pair |
| `MoxhiTranslationService` | Both (fork hook) | Fork-provided translator | On-device MoxhiMT Chinese→Vietnamese; flagged as an on-device provider because its destination is null |
| `QtTranslationService` | Both (fork hook) | Fork-provided QT Translator | Chinese→Vietnamese path through the bundled QT bundle |
| `MlKitTranslationService` | Play only | Google ML Kit on-device | Gated behind the `play` source set; requires language packs downloaded on the phone |
| `GeminiTranslationService` | Play only | Google Gemini via the reader's API key | Requires a Gemini account configured and counts as a paid service |
| `ServerTranslationService` | Both | Any listed OpenAI-compatible server | Driven by `ServerConnections` + `AppSettings.translationServerConnection`; user-configured endpoint |

Two behaviors follow from this split. First, `offersSetup` is `true` in the Play factory because a setup wizard is relevant when gemini credentials or ML Kit languages may be missing; the F-Droid build sets it to the field default of `false` since setup reduces to entering a server endpoint. Second, `MlKitTranslationService` requires on-device language packs before `PairState.NeedsDownload` becomes `Ready`, and its availability is driven by the download completion observer.

Fork-provided translators signal whether they should be used automatically through their destination value: `isOnDeviceProvider(destination == null)` is the check `PreTranslatePlan.shouldAutoPreTranslate` applies, so both `MoxhiTranslationService` and `QtTranslationService` may run in the background even with `onDeviceOnly` enabled, whereas Gemini and generic servers are excluded unless the reader opts out.

**Section sources**
- [TranslateFeatureFactory.kt (Play):1-34](file://app/src/play/kotlin/com/chmouel/liseur/translate/TranslateFeatureFactory.kt#L1-L34)
- [TranslateFeatureFactory.kt (Foss):1-31](file://app/src/foss/kotlin/com/chmouel/liseur/translate/TranslateFeatureFactory.kt#L1-L31)
- [PreTranslatePlan.kt:130-185](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslatePlan.kt#L130-L185)

### How whole-book translation differs from page-by-page

Page-by-page translation walks the publication in reading order and replaces text nodes as answers arrive. Whole-book translation instead builds a plan: `WholeBookPreparation` scans the EPUB and produces `WholeBookPreview` (per-sentence coverage), then either checks coverage or launches a background job that translates every sentence and marks the book as kept. Because the whole book may span many sessions, a separate "kept" book table protects its sentences from normal cache trimming, and the reader uses the existing sentence cache for its own reading view — successful whole-book answers take precedence over live answers, and saved refusals are skippable.

**Section sources**
- [WholeBookPreparation.kt:1-80](file://app/src/main/kotlin/com/chmouel/liseur/translate/WholeBookPreparation.kt#L1-L80)
- [0062-whole-book-translations-stay-on-the-phone.md:1-74](file://docs/adr/0062-whole-book-translations-stay-on-the-phone.md#L1-L74)

## Dependency Analysis

```mermaid
classDiagram
    class TranslateFeature {
        +bool isAvailable
        +Flow~boolean~ chosen
        +Flow~boolean~ ready
        +Flow~int~ action
        +openPage(source, target, bookUrl) SentenceTranslator
        +pageLanguages(declared, app) Mode
        +Sheet(passage, declared, onDismiss, onTranslatePage, book, bookUrl)
        +PageBar(translator, state, answeredBy, theme, controls, onRetry, onStop, onChange)
        +PageCredit(answeredBy, theme, modifier)
    }

    class ServiceTranslate {
        +Flow~TranslationService~ service
        +Flow~string~ provider
        +StateFlow~boolean~ chosen
        +StateFlow~boolean~ ready
        +translate(service, passage, source, target, book, bookUrl) string
        +wholeBookIdentity(source, target, bookUrl) string
        +wholeBookConfiguration(source, target, bookUrl) string
        +preferences(bookUrl, target) BookTranslationPreferences
    }

    class TranslationService {
        +string id
        +bool detectsLanguage
        +targets(source) Map
        +sources() Set
        +translate(passage, source, target, context, book) string
        +open(source, target, settings, preferences) TranslationRun
        +supportsPinned bool
        +openPinned(source, target, settings, beforeRequest, preferences) TranslationRun
    }

    class SavedTranslations {
        +count() int
        +characters() long
        +books() List
        +forget(bookUrls) int
        +clear() void
        +put(row)
    }

    class AccountTranslationClears {
        +peer() string
        +forBook(bookUrl) List
        +observeConnected() Flow
        +observeBooks() Flow
        +everyWork() List
    }

    class PageTranslationModes {
        +saved() Mode
        +remember(mode) void
        +forget(onFailed) void
    }

    TranslateFeature <|.. ServiceTranslate
    ServiceTranslate --> TranslationService : "resolves"
    ServiceTranslate --> SavedTranslations : "owns"
    ServiceTranslate --> AccountTranslationClears : "owns"
    ServiceTranslate --> PageTranslationModes : "reads"
```

**Diagram sources **
- [TranslateFeature.kt:1-154](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslateFeature.kt#L1-L154)
- [ServiceTranslate.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/translate/ServiceTranslate.kt#L1-L200)
- [TranslationService.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslationService.kt#L1-L200)
- [SavedTranslations.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L1-L200)
- [AccountTranslationClears.kt:1-57](file://app/src/main/kotlin/com/chmouel/liseur/translate/AccountTranslationClears.kt#L1-L57)
- [PageTranslationModes.kt:1-35](file://app/src/main/kotlin/com/chmouel/liseur/translate/PageTranslationModes.kt#L1-L35)

Coupling observations:

- `ServiceTranslate` depends on four collaborators but only through constructor parameters, which lets both flavor factories construct it without conditional imports.
- `ServiceTranslate` depends on `AccountTranslationClears` solely to surface `forBook` / `everyWork` results; it does not perform the network call itself. The translation pass performs the DELETE, so failures are handled centrally.
- `TranslationService` is fully decoupled from persistence. Only providers that need a token or credential reach `AppSettings`; providers without one are free-standing (device, ML Kit, Qt/Moxhi wrappers).
- `mypretranslate/` depends on the core only via `PreTranslatePlan.isWebNovelEpubPath`, `classifyPreTranslateError`, and `PreTranslateState` shapes; it does not import `SavedTranslations` directly except through the delegate `PageTranslationCache` it wraps.

Potential coupling risks worth guarding:

- `ServiceTranslate.preferences(bookUrl, target)` queries `bookAiPreferencesDao()`; if the database is closed this throws, which is why the factory supplies it as an optional argument and callers must guard against `null`.
- `AccountTranslationClears` reads `identityDao.alias(bookUrl, peer)`; an unavailable peer silently short-circuits to an empty list, which means the clear offer disappears rather than erroring — acceptable for UI, but callers must treat empty as "no clear owed" rather than "error".

**Section sources**
- [ServiceTranslate.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/translate/ServiceTranslate.kt#L1-L200)
- [AccountTranslationClears.kt:1-57](file://app/src/main/kotlin/com/chmouel/liseur/translate/AccountTranslationClears.kt#L1-L57)

## Performance Considerations

Several bounds matter in practice:

- **Sentence cache cap.** The cache holds at most 50,000 sentences and roughly 20 million characters. The sentence count is checked on every save; the byte sum is recomputed only once per 100 saves. `dropOldest` evicts by `used_at`, ordered by rowid for ties, and skips rows belonging to kept whole-book translations.
- **Character budget timing.** Because `cacheCharacters()` sums `LENGTH(translation)` across the whole table, calling it on every insert would be O(n) per save. The 100-save sampling window avoids that.
- **Push watermark precision.** `unsynced` sorts by `saved_at` then `rowid` and uses a `(savedAt, rowId)` pair as the watermark, so a page's batch of sentences — all written within the same millisecond — cannot strand the last row. `lastSaved` returns the highest save in reverse order, and `booksToPush` joins against `translation_sync_state`.
- **Whole-book batching.** For OpenAI-compatible servers (except TranslateGemma, or when a reply token cap is set) and Gemini, up to 40 consecutive sentences per request run concurrently. Refusals degrade to halves, then single sentences, whose refusals become failure markers. Retries grow waits up to a 30-minute envelope from the first failure; the server's own requested wait is honored without consuming a try count. A retried request may be billed twice.
- **Wake lock duration.** PreTranslate acquires a 6-hour `PARTIAL_WAKE_LOCK`, matching Android 15's `dataSync` allowance and the upstream `WholeBookTranslationService` limit. This prevents the process from being killed while sleeping, at the cost of draining the battery during long backgrounds.
- **Foreground notification rate.** Notifications are throttled to once per ~700 ms and only when notifications are allowed, avoiding binder thrash on busy chapters.

[No sources needed since this section provides general guidance grounded in the referenced ADRs and code]

## Troubleshooting Guide

### Blank translations

Blank output usually originates from the provider rather than the reader. `classifyPreTranslateError` treats `TranslationError.Empty` as an isolated sentence failure, so pre-translation skips the sentence and continues. For page translation, an empty result still replaces the node with nothing, producing a visible gap. Common causes:

- The configured endpoint is unreachable — see the network retry section below.
- The target language pack for ML Kit has not finished downloading; `targets(...)` will report `NeedsDownload` and the sheet offers a Download button.
- The provider returned a refusal rather than an empty string — check the provider's terms and consent; some models refuse certain content categories.
- The source language could not be detected and the service does not accept a detected source.

Check `used_at` and `saved_at` in `translated_sentences` to confirm whether an answer was ever written.

**Section sources**
- [PreTranslatePlan.kt:160-185](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslatePlan.kt#L160-L185)
- [SavedTranslations.kt:30-60](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L30-L60)

### Expired or invalidated credentials

Credentials are resolved lazily through `owner(s)` and `connections.generation(owner)`. `ServiceTranslate.translate` wraps each call in `TranslationRequests` keyed by owner, so when a credential expires the next attempt is retried under the new generation. For whole-book work, `wholeBookConfiguration` embeds the generation into the identity, so credential rotation invalidates the pinned recipe and a new pass begins.

If a provider reports `TranslationError.InvalidKey` or `NotSetUp`, `classifyPreTranslateError` returns `PreTranslateErrorKind.NotSetUp`, which pauses the whole background job rather than skipping individual sentences. Verify the server endpoint and API key in Settings, Translation, Services.

**Section sources**
- [ServiceTranslate.kt:120-200](file://app/src/main/kotlin/com/chmouel/liseur/translate/ServiceTranslate.kt#L120-L200)
- [PreTranslatePlan.kt:160-185](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslatePlan.kt#L160-L185)

### Network retries and timeouts

Retries are layered:

- Per-request retries are governed by `TranslationRequests` and the owning service's `server` flow, which triggers a new request when the connection generation changes.
- Whole-book retries extend to a 30-minute growth window from the first failure, respecting a server-requested backoff without counting toward the try quota. A lost connection, 429, 408, or 5xx is retried; 402 and other refusals do not.
- PreTranslate's classification decides whether the failure should pause the entire job (`Network`, `RateLimited`, `NotDownloaded`) or merely skip the sentence (`Refused`, `Empty`, `Truncated`, `Malformed`).

A common symptom — a paused whole-book job that resumes automatically when the app comes to the foreground — is expected: Android kills, time limits, lost connections, and transient 429/408/5xx resume automatically, while a reader-chosen pause, a 402 refusal, changed settings, or a storage failure require an explicit resumption.

**Section sources**
- [ServiceTranslate.kt:120-200](file://app/src/main/kotlin/com/chmouel/liseur/translate/ServiceTranslate.kt#L120-L200)
- [PreTranslatePlan.kt:130-185](file://app/src/main/kotlin/com/chmouel/liseur/mypretranslate/PreTranslatePlan.kt#L130-L185)
- [0062-whole-book-translations-stay-on-the-phone.md:1-74](file://docs/adr/0062-whole-book-translations-stay-on-the-phone.md#L1-L74)

### Cache bloat

Three independent spaces can grow:

1. **Sentence cache (`translated_sentences`).** Bounded at 50,000 sentences and ~20 MB of translation text, trimmed by least-recently-used among non-kept rows. To force a trim, clear all saved translations from Settings, Translation.
2. **Kept whole-book translations (`kept_translations`).** These are protected from trimming by design; removing the book sweeps its rows. Backups carry kept answers, so restoring a large archived book re-introduces its translations.
3. **Account-clear queue (`translation_account_clears`).** Stale rows occur when the account is unreachable. Each row blocks all pull/push for its work until the clear succeeds or is settled. A `404` with an unexpected error keeps the row; a plain "page not found" or `405` from a pre-ADR-0053 server is dropped and logged, which is the intended escape hatch.

If the cache appears to hold more than 50,000 rows, verify whether those rows belong to a kept whole-book translation — they are not subject to the sentence cap. Use `cacheCount()` and `cacheCharacters()` to distinguish book-owned from global totals.

**Section sources**
- [SavedTranslations.kt:150-200](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L150-L200)
- [0050-clearing-translations-reaches-the-account.md:1-93](file://docs/adr/0050-clearing-translations-reaches-the-account.md#L1-L93)

### "Page stays on but I didn't ask for it"

If a book opens already translated, check `page_translation_modes` for a stored `(source, target)` row. That row survives closing the app and reopening; it is cleared only by tapping Stop on the translation bar, by finishing the book, by removing the book, or by the account-clear pipeline. A failed `forget` is reported through the `onFailed` callback so the caller can warn — a silently failed forget is the usual cause of a book reopening translated after the reader expects otherwise.

**Section sources**
- [0048-page-translation-stays-on-for-the-book.md:1-53](file://docs/adr/0048-page-translation-stays-on-for-the-book.md#L1-L53)
- [PageTranslationModes.kt:1-35](file://app/src/main/kotlin/com/chmouel/liseur/translate/PageTranslationModes.kt#L1-L35)

## Conclusion

The Translation subsystem is organized as a small flavor-aware factory wiring a single `ServiceTranslate` instance to a set of `TranslationService` implementations, a shared sentence cache, and an account-clear coordinator. Two user-visible modes share the same persistence layer but differ sharply in scope: on-selection translation is a one-shot, never-cached call surfaced from the selection popup; page-by-page and whole-book translation walk the publication, cache per-sentence answers in `translations.db`, remember the retained language pair per book, and — in the fork — schedule a background pre-translation planner in `mypretranslate/`.

The clearest operational boundary to keep in mind is ownership: the core knows about caching and persistence; `mypretranslate/` knows about scheduling, wake locks, and the session-fallback stamp cache. Providers know only the `TranslationService` contract. Configuration toggles (`keep translation for the book`, coarse-position saving, sentence retention) and the `foss`/`play` build differences are all expressible through constructor wiring rather than conditional logic inside the core, which is what allows both flavors to share the same test base.

For behavioral guarantees, consult the ADRs collectively: ADR-0010 for opt-in selection translation, ADR-0045 for coarse position saving during page translation, ADR-0046 for the bounded sentence cache, ADR-0048 for the persistent page-mode flag, ADR-0050 for account-clear semantics, and ADR-0062 for whole-book pre-translation guarantees.

[No sources needed since this section summarizes without analyzing specific files]