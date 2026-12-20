# Web Novel Source Feature

<cite>
**Referenced Files in This Document**
- [WebNovelSourceRegistry.kt](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelSourceRegistry.kt)
- [PiaotiaSource.kt](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/PiaotiaSource.kt)
- [Sudugu520Source.kt](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/Sudugu520Source.kt)
- [Txt520Source.kt](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/Txt520Source.kt)
- [WebNovelModels.kt](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelModels.kt)
- [WebNovelHttp.kt](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelHttp.kt)
- [WebNovelThrottle.kt](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelThrottle.kt)
- [WebNovelDownloader.kt](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelDownloader.kt)
- [WebNovelEpubBuilder.kt](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelEpubBuilder.kt)
- [WebNovelData.kt](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelData.kt)
- [WebNovelQueryTranslator.kt](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelQueryTranslator.kt)
- [WebNovelDisplayTranslator.kt](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelDisplayTranslator.kt)
- [WebNovelPreferences.kt](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelPreferences.kt)
- [WebNovelScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelScreen.kt)
- [WebNovelDetailScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelDetailScreen.kt)
- [WebNovelSettingsSheet.kt](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelSettingsSheet.kt)
- [WebNovelDialogs.kt](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelDialogs.kt)
- [WebNovelFeature.kt](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelFeature.kt)
- [WebNovelContainer.kt](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelContainer.kt)
- [WebNovel.kt](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovel.kt)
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

The `mywebnovel` module is a web novel scraping and conversion feature that lets users browse, search, download, translate, and read novels hosted on third-party Chinese-language sites. It registers a small set of site-specific adapters (`PiaotiaSource`, `Sudugu520Source`, `Txt520Source`) through a registry, normalizes their catalog and chapter data into shared domain models, caches chapters locally in Room, builds offline EPUBs, and overlays those EPUBs onto the app's Readium reader via a custom container. Two translation bridges — `WebNovelQueryTranslator` and `WebNovelDisplayTranslator` — route user search keywords and chapter text through configured translation services (MoxhiMT, Qt, ML Kit, server providers) before the results reach the UI or the EPUB.

The feature exposes its own settings sheet, detail screen, main list screen, and dialogs, while registering itself as a discoverable capability through `WebNovelFeature` and `WebNovelContainer` so that existing reading infrastructure can open generated EPUBs without knowing anything about scraping.

## Project Structure

All source code for the feature lives under a single package: `com.chmouel.liseur.mywebnovel`. The directory contains three groups of files:

- **Domain and contracts**: `WebNovelModels.kt` defines enums (`ContentType`, `SourceLanguage`, `SourceTag`, `BrowseKind`), data classes (`WebNovelSummary`, `WebNovelChapterRef`, `WebNovelDetail`, `WebNovelBrowseSection`, `SourceFilter`), and helpers for URL/SLUG normalization.
- **Source adapters**: `PiaotiaSource.kt`, `Sudugu520Source.kt`, `Txt520Source.kt` implement `WebNovelSource` and contain site-specific HTML parsing with Jsoup.
- **Infrastructure**: `WebNovelHttp.kt` wraps OkHttp, `WebNovelThrottle.kt` implements `SmartThrottlePolicy`, `WebNovelDownloader.kt` orchestrates background downloads, `WebNovelEpubBuilder.kt` assembles EPUBs, and `WebNovelData.kt` holds Room entities.
- **Translation bridges**: `WebNovelQueryTranslator.kt` translates search queries; `WebNovelDisplayTranslator.kt` translates displayed chapter/synopsis text.
- **State and persistence**: `WebNovelPreferences.kt` manages SharedPreferences-backed configuration, and `WebNovel.kt` is the process-wide singleton owning HTTP, DAO, scope, and directories.
- **UI**: `WebNovelScreen.kt` (main host/list), `WebNovelDetailScreen.kt` (detail screen), `WebNovelSettingsSheet.kt`, `WebNovelDialogs.kt`.
- **Reader integration**: `WebNovelFeature.kt` and `WebNovelContainer.kt` bridge scraped EPUBs back into the app's reader.

```mermaid
graph TB
    subgraph "User Interface"
        Screen["WebNovelHost / List Screen"]
        Detail["Detail Screen"]
        Settings["Settings Sheet"]
        Dialogs["Dialogs"]
    end

    subgraph "Feature Orchestrator"
        WebNovel["WebNovel (singleton)"]
        Downloader["WebNovelDownloader"]
        Pref["WebNovelPreferences"]
    end

    subgraph "Translation Bridges"
        QTrans["WebNovelQueryTranslator"]
        DTrans["WebNovelDisplayTranslator"]
    end

    subgraph "Sources"
        Registry["WebNovelSourceRegistry"]
        Piaotia["PiaotiaSource"]
        Sudugu["Sudugu520Source"]
        Txt520["Txt520Source"]
    end

    subgraph "Infrastructure"
        Http["WebNovelHttp"]
        Throttle["SmartThrottlePolicy"]
        Builder["WebNovelEpubBuilder"]
        Data["Room DB"]
    end

    subgraph "Reader Integration"
        Feature["WebNovelFeature"]
        Container["WebNovelContainer"]
    end

    Screen --> WebNovel
    Detail --> WebNovel
    Settings --> Pref
    Dialogs --> WebNovel
    WebNovel --> Registry
    Registry --> Piaotia
    Registry --> Sudugu
    Registry --> Txt520
    WebNovel --> Http
    WebNovel --> Data
    WebNovel --> Downloader
    Downloader --> Throttle
    WebNovel --> Builder
    QTrans --> Http
    DTrans --> WebNovel
    WebNovel --> QTrans
    WebNovel --> DTrans
    Feature --> WebNovel
    Container --> WebNovel
```

**Diagram sources**
- [WebNovel.kt:24-80](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovel.kt#L24-L80)
- [WebNovelSourceRegistry.kt:5-28](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelSourceRegistry.kt#L5-L28)
- [WebNovelFeature.kt:13-31](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelFeature.kt#L13-L31)
- [WebNovelContainer.kt:26-40](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelContainer.kt#L26-L40)

**Section sources**
- [WebNovel.kt:24-80](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovel.kt#L24-L80)
- [WebNovelSourceRegistry.kt:5-28](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelSourceRegistry.kt#L5-L28)

## Core Components

### Registry Pattern in `WebNovelSourceRegistry`

`WebNovelSourceRegistry` is a Kotlin `object` holding a `List<WebNovelSource>` of built-in sources plus an index map keyed by source id. Every new site must be declared here to become searchable and browsable. The registry also provides:

- `sources`: the ordered list of all registrations.
- `findById(id)`: lookup by source id.
- `matchUrl(url, effectiveBaseUrlFor)`: iterates every source's `matchBookPath`, passing each source's effective (or default) base URL, and returns a `UrlMatch(source, bookPath)` when one matches.

This is the central extension point for discovering which site owns a pasted URL. Each source contributes its own `id`, `name`, `defaultBaseUrl`, `contentType`, `language`, `tags`, `browseSections`, and parsing methods.

**Section sources**
- [WebNovelSourceRegistry.kt:5-28](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelSourceRegistry.kt#L5-L28)

### Domain Models

`WebNovelModels.kt` defines the shared contract surfaces used across the module:

- Enums: `ContentType` (TEXT, COMIC), `SourceLanguage` (ZH, EN, VI, JA, OTHER) with BCP-47 mapping, `SourceTag` (ADULT_18, RAW, TRANSLATED, TXT_DOWNLOAD), and `BrowseKind` (LATEST, RANKING, COMPLETED).
- `SourceFilter` — filter axes combining OR within an axis and AND across axes, with toggle helpers and adult-hiding.
- `WebNovelSummary` — lightweight browse/search row.
- `WebNovelChapterRef` — ordered chapter entry with relative `chapterPath`.
- `WebNovelDetail` — full metadata plus table of contents.
- `WebNovelBrowseSection` — a browse category.

It also ships utility functions such as `bookKeyOf`, `fileSlugOf`, `normalizeBaseUrl`, `resolveUrl`, `toRelativePath`, `extractNormalizedPath`, `extractHost`, and `matchedRelativePath` which are reused by both sources and `WebNovel`.

**Section sources**
- [WebNovelModels.kt:1-201](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelModels.kt#L1-L201)

### HTTP Layer — `WebNovelHttp`

`WebNovelHttp` is a lightweight OkHttp wrapper exposing `getHtml`, `postForm`, `getBytes`, `getText`, and `ping`. Key behaviors:

- Sets a realistic `User-Agent`, `Accept`, `Accept-Language`, and optional `Referer` headers.
- `getHtml` decodes charset either from response headers, or by scanning the first 4 KiB for `<meta charset=...>` / `http-equiv`, supporting GBK/GB18030 and UTF-8.
- Response bodies are bounded (`MAX_HTML_BYTES = 8 MB`, `MAX_COVER_BYTES = 5 MB`, `MAX_JSON_BYTES = 256 KB`); oversized responses throw `WebNovelHttpException(message = "Response too large")`.
- `ping` verifies reachability from the Edit Source dialog.
- All calls respect coroutine cancellation; leaving a screen cancels the underlying call immediately.
- A private `InMemoryCookieJar` keeps per-host cookies so EmpireCMS/Jieqi search redirects work.

**Section sources**
- [WebNovelHttp.kt:1-314](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelHttp.kt#L1-L314)

### Throttling — `SmartThrottlePolicy`

`SmartThrottlePolicy` (in `WebNovelThrottle.kt`) implements an adaptive, stateful backoff policy used by offline downloads:

- `nextNormalDelayMs()` jitters around `(baseDelayMs + extraPenaltyMs)` by ±25%, clamped to `[MIN_POSITIVE_DELAY_MS, MAX_TOTAL_DELAY_MS]`.
- `onRetryableAttemptFailure(attempt, retryAfterSeconds)` computes exponential randomized backoff up to `MAX_ATTEMPTS = 3` attempts, honoring larger server `Retry-After`, boosting `extraPenaltyMs`, and returning `null` once limits are exceeded.
- `onChapterFailed()` increments a consecutive failure counter; at `MAX_CONSECUTIVE_FAILED_CHAPTERS = 3` it recommends pausing safely.
- `onChapterSucceeded()` resets failures and after `SUCCESS_STREAK_TO_RECOVER = 10` successive clean chapters, decays `extraPenaltyMs` step by step.
- Pure `randomDouble` dependency is injectable for unit testing.

**Section sources**
- [WebNovelThrottle.kt:1-98](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelThrottle.kt#L1-L98)

### Download Orchestration — `WebNovelDownloader`

`WebNovelDownloader` is an app-scoped background downloader that survives navigation and configuration changes. Responsibilities:

- `start(bookKey, range)`, `pause(bookKey)`, `resume(bookKey)`, `clearStatus(bookKey)`, `pauseAll()` manage concurrent jobs keyed by `bookKey`.
- `runDownload` enumerates uncached chapters within the requested range, applies `SmartThrottlePolicy` delays, retries each chapter up to 3 attempts, and rebuilds the EPUB every `REBUILD_INTERVAL_CHAPTERS = 50` fetched chapters.
- Permanent HTTP codes (`PERMANENT_HTTP_CODES = {404, 410}`) skip retries; rate-limited/blocked errors trigger pause recommendations.
- Progress is exposed as `StateFlow<Map<String, BookDownloadProgress>>` with status `RUNNING | PAUSED | COMPLETED | FAILED`, current chapter index, delay, completion fraction, and error message.

**Section sources**
- [WebNovelDownloader.kt:1-259](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelDownloader.kt#L1-L259)

### EPUB Assembly — `WebNovelEpubBuilder`

`WebNovelEpubBuilder` builds offline EPUBs from cached chapters. It is called by `WebNovel.rebuildEpubLocked` and by the downloader whenever chapters land, wrapping chapters with readable titles and chapter filenames consumed by the overlaying container.

**Section sources**
- [WebNovelEpubBuilder.kt](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelEpubBuilder.kt)

### Domain Persistence — `WebNovelData`

`WebNovelData` declares the Room entities backing the module (`WebBookEntity`, chapter rows, etc.), the `WebNovelDatabase` with migrations, and the DAO used throughout `WebNovel` for saving books, chapters, favorites, and opening timestamps.

**Section sources**
- [WebNovelData.kt](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelData.kt)

### Translation Bridges

#### `WebNovelQueryTranslator`

Routes user search keywords into the target language *before* hitting the site. Decisions:

- `needsQueryTranslation(query, target)` decides whether a query actually needs translation based on Han/Kanji/Latin composition.
- `inferQuerySourceTag(query, locale)` guesses the source language tag (vi/ja/zh-Hans/en).
- `translateViaGoogleWeb(http, query, target)` fetches Google Translate auto->target JSON and parses segments.
- `translate(context, webNovel, query, target)` selects the provider from `WebNovelPreferences.queryTranslateProvider`: `QUERY_PROVIDER_GOOGLE_WEB` falls back to in-app services, `QUERY_PROVIDER_AUTO` tries the preferred in-app order, otherwise the explicit provider.
- App fallback order: `mlkit`, `ServerSettings.DEVICE_TRANSLATION_PROVIDER`, `gemini`, `ServerSettings.SERVER_PROVIDER`.

Returns a sealed `QueryTranslateResult` (`Success`, `NeedsLanguagePack`, `Unavailable`, `Failed`).

**Section sources**
- [WebNovelQueryTranslator.kt:1-237](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelQueryTranslator.kt#L1-L237)

#### `WebNovelDisplayTranslator`

Routes displayed chapter and synopsis text through configured translators. Key elements:

- `DISPLAY_TARGET_LANGUAGES` lists supported display targets.
- `needsDisplayTranslation(text, sourceLang, targetTag)` checks if translation is needed.
- `selectDisplayServiceIds(sourceLang, targetTag, chosenZhProvider, chosenOtherProvider, availableIds)` picks an explicit or auto pipeline; ZH→VI prefers Qt then MoxhiMLK then device providers.
- `translationCacheKey(...)` and `displaySessionKey(...)` generate stable keys mixing engine identity, languages, Moxhi model/context/terms revision, Qt revision, cache epoch, multiline flag, and trimmed text.
- `translateDescriptionParts(parts, ...)` splits synopsis lines so one failed/timeout line does not discard the rest.
- Provides Compose-exposed `rememberDisplayTranslateSnapshot(webNovel)` so the UI reacts to setting changes.

**Section sources**
- [WebNovelDisplayTranslator.kt:1-665](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelDisplayTranslator.kt#L1-L665)

### Preferences

`WebNovelPreferences` persists settings in `SharedPreferences` and exposes them as `StateFlow`:

- `enabled`, `hideAdultSources`, `translateSearchQuery`, `queryTranslateProvider`, `translateDisplay`, `displayTargetLang`, `zhDisplayProvider`, `otherDisplayProvider`.
- `onlinePrefetchCount`, `onlineDelaySeconds`, `offlineDelaySeconds`, `offlineSmartThrottle`.
- Per-source overrides stored as `SourceOverrideConfig` (`enabled`, `customBaseUrl`, `defaultUrlWhenEdited`), resolved by `resolveEffectiveBaseUrl` and accessed through `effectiveBaseUrl(source)`.
- Migration: `migrateOutdatedCustomUrls(sources)` clears overridden defaults when the app update changed `defaultBaseUrl`.

**Section sources**
- [WebNovelPreferences.kt:1-289](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelPreferences.kt#L1-L289)

### Main Host/List Screen — `WebNovelScreen`

`WebNovelScreen` hosts the feature's navigation (`WebNovelNavState`: Home → BrowseSource → BookDetail). It includes:

- `WebNovelUiViewModel` carrying `homeState` (search input, federated results, translated terms, job) and per-source `browseStates` (section, query, search mode, loading/error, items, translated term).
- Federated search runs across all enabled sources concurrently, translating terms when `translateSearchQuery` is on via `WebNovelQueryTranslator`.
- Browse sections use `browseSections` from each source to render tabs.
- The home tab shows History (`observeHistoryBooks()`) and Saved (`observeFavoriteBooks()`) flows.
- Entry point is `WebNovelHost(onBack, onOpenTranslationSettings)`.

**Section sources**
- [WebNovelScreen.kt:1-1799](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelScreen.kt#L1-L1799)

### Detail Screen — `WebNovelDetailScreen`

Renders the selected book: title, author, cover, description, chapter list, download controls, and shelve action. It calls `loadDetailAndSave(...)`, triggers `download`, updates progress, and rebuilds the EPUB.

**Section sources**
- [WebNovelDetailScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelDetailScreen.kt)

### Settings Sheet and Dialogs

- `WebNovelSettingsSheet` exposes toggles for enable/adult hide/query display translation, target language, online/offline delays, smart throttle, and per-source custom base URLs.
- `WebNovelDialogs` provides the Edit Source dialog and related confirmation prompts.

**Section sources**
- [WebNovelSettingsSheet.kt](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelSettingsSheet.kt)
- [WebNovelDialogs.kt](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelDialogs.kt)

## Architecture Overview

At runtime the app opens a publication; `WebNovelFeature.wrap(container, bookId)` intercepts EPUB paths under `files/mywebnovel/`, resolves the `WebBookEntity`, and constructs a `WebNovelContainer` wrapping the delegate Readium container. During reading, `WebNovelContainer.get(url)` intercepts chapter indices, renders cached bytes, and prefetches the next N chapters on demand.

```mermaid
sequenceDiagram
    participant Reader as "Reader ViewModel"
    participant Feature as "WebNovelFeature"
    participant WNovel as "WebNovel"
    participant Dao as "WebNovelDao"
    participant Container as "WebNovelContainer"
    participant Epub as "Epub File"

    Reader->>Feature: wrap(container, bookId)
    Feature->>Feature: resolveFilePath(bookId)
    Feature->>WNovel: dao.getBookByEpubPath(path)
    WNovel->>Dao: getBookByEpubPath(path)
    Dao-->>WNovel: WebBookEntity
    Feature->>Container: WebNovelContainer(container, bookKey, webNovel)
    Reader->>Container: entries / get(url)
    Container->>Container: parseChapterIndex(url)
    alt chapter cached
        Container-->>Reader: cached bytes
    else chapter uncached
        Container->>WNovel: fetchAndCacheChapter(index)
        WNovel->>WNovel: source.chapterContent(http, baseUrl, chapterPath)
        WNovel->>Dao: saveChapterAndUpdateCount(...)
        WNovel-->>Container: content
        Container->>Container: renderCachedBytes(title, content)
        Container-->>Reader: bytes
        Container->>Container: schedulePrefetch(index)
    end
```

**Diagram sources**
- [WebNovelFeature.kt:13-31](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelFeature.kt#L13-L31)
- [WebNovelContainer.kt:60-140](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelContainer.kt#L60-L140)
- [WebNovel.kt:140-180](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovel.kt#L140-L180)

## Detailed Component Analysis

### Source Adapters: `PiaotiaSource`

Adapts 飘天文学 (piaotia.com), a GBK-encoded Jieqi-style site. Metadata lives at `/bookinfo/a/b.html`; the chapter list lives at `/html/a/b/`.

Implementation highlights:

- `browse` maps section ids (`latest`, `completed`, default ranking) to fixed page paths and parses a grid table.
- `search` posts a form body to `/modules/article/search.php` with GBK-encoded parameters; when the response redirects to a book info page it returns a single summary instead of a grid list.
- `detail` loads both book info and TOC, merges them into a `WebNovelDetail`.
- `matchBookPath` accepts both `/bookinfo/a/b.html` and `/html/a/b/*.html` forms.
- `parseChapterContent` strips script/style/table/guild/shop/toplink/bottomlink/feit2/Commenddiv/h1 nodes, splits on `<br/>`, trims non-text markers, and removes site watermarks and "章节错误" lines.
- Regex helpers: `BOOKINFO_PATH_REGEX`, `HTML_PATH_REGEX`, `CHAPTER_HREF_REGEX`.

**Section sources**
- [PiaotiaSource.kt:1-258](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/PiaotiaSource.kt#L1-L258)

### Source Adapter: `Sudugu520Source`

Adapts 速读谷 (sudugu520.com), a UTF-8 site with clean layout and multi-page chapters (`-2.html`, `-3.html`).

Highlights:

- `browse` maps `ranking`, `completed`, default to `/paihang/`, `/wanjie/`, `/zuixin/`.
- `detail` walks TOC pages until `nextPagePath` is null, using `MAX_TOC_PAGES`, deduplicating by `chapterPath`.
- `chapterContent` follows `nextPagePath` links up to `MAX_SUBPAGES` to assemble a full chapter.
- `matchBookPath` matches `/a/` style paths and returns normalized book path.

**Section sources**
- [Sudugu520Source.kt:1-279](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/Sudugu520Source.kt#L1-L279)

### Source Adapter: `Txt520Source`

Adapts txt520.com, an EmpireCMS site with Traditional/Simplified Chinese content.

Highlights:

- `browse` serves home latest vs ranking depending on section.
- `search` POSTs to `/e/search/index.php` with fields `show=title,fantitle&classid=0&keyboard=...`.
- `detail` parses `.nav_name h1`, `.nav_autor`, `.desc`, and `.list li a[href]` for TOC.
- `parseChapterContent` strips script/style/ins, converts `<br>` to newline, prefers paragraph content, and filters out watermark lines.

**Section sources**
- [Txt520Source.kt:1-199](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/Txt520Source.kt#L1-L199)

### Shared Infrastructure Class Relationships

```mermaid
classDiagram
    class WebNovelSource {
        <<interface>>
        +String id
        +String name
        +String defaultBaseUrl
        +ContentType contentType
        +SourceLanguage language
        +Set~SourceTag~ tags
        +List~WebNovelBrowseSection~ browseSections
        +browse(client, baseUrl, sectionId) List~WebNovelSummary~
        +search(client, baseUrl, query) List~WebNovelSummary~
        +detail(client, baseUrl, bookPath) WebNovelDetail
        +chapterContent(client, baseUrl, chapterPath) String
        +matchBookPath(url, effectiveBaseUrl) String?
    }

    class PiaotiaSource
    class Sudugu520Source
    class Txt520Source

    class WebNovelHttp {
        +getHtml(url, charset, referer) HttpHtmlResponse
        +postForm(url, encodedBody, charset, referer) HttpHtmlResponse
        +getBytes(url, maxBytes) ByteArray?
        +getText(url, maxBytes) String
        +ping(baseUrl) Result~Int~
    }

    class SmartThrottlePolicy {
        +Long extraPenaltyMs
        +Int consecutiveSuccesses
        +Int consecutiveFailedChapters
        +nextNormalDelayMs() Long
        +onRetryableAttemptFailure(attempt, retryAfterSeconds) BackoffDecision?
        +onChapterFailed() BackoffDecision
        +onChapterSucceeded() void
    }

    class WebNovel {
        +prefs
        +http
        +dao
        +downloader
        +displayTranslator
        +fetchAndCacheChapter(bookKey, chapterIndex) String?
        +prepareBookForReading(bookKey) File?
        +rebuildEpubAndMaybeShelve(bookKey, addToShelf) File?
    }

    class WebNovelSourceRegistry {
        +sources
        +findById(id) WebNovelSource?
        +matchUrl(url, effectiveBaseUrlFor) UrlMatch?
    }

    WebNovelSource <|.. PiaotiaSource
    WebNovelSource <|.. Sudugu520Source
    WebNovelSource <|.. Txt520Source
    WebNovelSourceRegistry --> WebNovelSource : "holds"
    WebNovelHttp --> WebNovelSource : "used by"
    SmartThrottlePolicy --> WebNovelDownloader : "drives delay"
    WebNovel --> WebNovelSourceRegistry
    WebNovel --> WebNovelHttp
```

**Diagram sources**
- [WebNovelModels.kt:120-180](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelModels.kt#L120-L180)
- [WebNovelSourceRegistry.kt:5-28](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelSourceRegistry.kt#L5-L28)
- [WebNovelThrottle.kt:18-98](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelThrottle.kt#L18-L98)
- [WebNovel.kt:24-80](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovel.kt#L24-L80)

### Query Translation Flow

```mermaid
flowchart TD
    Start(["User enters query"]) --> CheckEmpty{"Query empty?"}
    CheckEmpty -->|Yes| Fail["Return Failed(null)"]
    CheckEmpty -->|No| ChooseProvider{"Provider config"}
    ChooseProvider -->|GOOGLE_WEB| Google["Call Google Translate GET /translate_a/single"]
    ChooseProvider -->|AUTO| InApp["Try app services: mlkit/device/gemini/server"]
    ChooseProvider -->|Explicit| InAppExplicit["Try only explicit provider"]
    Google --> GoogleOk{"Parsed result non-blank?"}
    GoogleOk -->|Yes| Success(["Return Success(translated, serviceLabelRes)"])
    GoogleOk -->|No| InApp
    InApp --> Ready{"Any ready service?"}
    Ready -->|No| Unavailable(["Return Unavailable"])
    Ready -->|Yes| TrySvc["Try service pair state with inferred source tag"]
    TrySvc --> Done(["Return Success / NeedsLanguagePack / Failed"])
```

**Diagram sources**
- [WebNovelQueryTranslator.kt:110-237](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelQueryTranslator.kt#L110-L237)

### Add a New Source Site

To register a new site you need to:

1. **Implement `WebNovelSource`** — create a Kotlin object with `id`, `name`, `defaultBaseUrl`, `contentType`, `language`, `tags`, `browseSections`, and override `browse`, `search`, `detail`, `chapterContent`, and `matchBookPath`. Use `Jsoup` to parse HTML and return instances of `WebNovelSummary`, `WebNovelChapterRef`, and `WebNovelDetail`. Reuse URL helpers like `resolveUrl`, `toRelativePath`, and `matchedRelativePath`.
2. **Register the adapter** in `WebNovelSourceRegistry.sources` (the `List<WebNovelSource>`) and it becomes discoverable automatically for browse, search, filtering, and URL matching.
3. **Verify with `WebNovelHttp.ping(baseUrl)`** from the Edit Source dialog to confirm reachability.

```mermaid
flowchart TD
    A["Create MySiteSource object"] --> B["Implement WebNovelSource methods"]
    B --> C["Use resolveUrl / toRelativePath / matchedRelativePath"]
    C --> D["Parse HTML into WebNovelSummary / WebNovelChapterRef / WebNovelDetail"]
    D --> E["Add MySiteSource to WebNovelSourceRegistry.sources"]
    E --> F["Rebuild EPUB and test via list/browse/search"]
```

[No sources needed since this diagram shows a conceptual onboarding workflow, not actual code structure]

### Filter Results, Start a Download, View EPUB

- **Filter results**: compose selections into a `SourceFilter(contentTypes, languages, tags)`. Call `filter.matches(source, hideAdult)` for each source; the UI exposes toggles on `toggleContentType`/`toggleLanguage`/`toggleTag`.
- **Start a download**: build a `BookDownloadProgress.range` from the chapter indexes shown in the detail screen, call `downloader.start(bookKey, range)`, observe `_progress`, and on completion rebuild EPUBs. The downloader handles throttling, retries, pause recommendations, and periodic EPUB rebuilds.
- **View the generated EPUB in the library**: `WebNovel.prepareBookForReading(bookKey)` guarantees the skeleton/full EPUB exists and marks the book opened; `WebNovelFeature.wrap(...)` turns it into a `WebNovelContainer` the reader can consume.

**Section sources**
- [WebNovelModels.kt:26-72](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelModels.kt#L26-L72)
- [WebNovelDownloader.kt:60-100](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelDownloader.kt#L60-L100)
- [WebNovel.kt:170-200](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovel.kt#L170-L200)
- [WebNovelFeature.kt:13-31](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelFeature.kt#L13-L31)

## Dependency Analysis

The feature has a layered dependency graph. The UI layer depends on `WebNovel` and `WebNovelPreferences`; `WebNovel` owns `WebNovelHttp`, Room DAO, `SmartThrottlePolicy`, `WebNovelDownloader`, and both translators. Sources depend only on the shared models and `WebNovelHttp`. No circular dependency exists between adapters and infrastructure.

```mermaid
graph LR
    Screen["WebNovelScreen / DetailScreen / SettingsSheet / Dialogs"] --> WebNovel["WebNovel"]
    Screen --> Pref["WebNovelPreferences"]
    WebNovel --> Http["WebNovelHttp"]
    WebNovel --> Dao["WebNovelDao"]
    WebNovel --> Downloader["WebNovelDownloader"]
    Downloader --> Throttle["SmartThrottlePolicy"]
    WebNovel --> TranslatorQ["WebNovelQueryTranslator"]
    WebNovel --> TranslatorD["WebNovelDisplayTranslator"]
    WebNovel --> Registry["WebNovelSourceRegistry"]
    Registry --> P["PiaotiaSource"]
    Registry --> S["Sudugu520Source"]
    Registry --> T["Txt520Source"]
    Feature["WebNovelFeature"] --> Container["WebNovelContainer"]
    Feature --> WebNovel
```

**Diagram sources**
- [WebNovel.kt:24-80](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovel.kt#L24-L80)
- [WebNovelSourceRegistry.kt:5-28](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelSourceRegistry.kt#L5-L28)
- [WebNovelFeature.kt:13-31](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelFeature.kt#L13-L31)

**Section sources**
- [WebNovel.kt:24-80](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovel.kt#L24-L80)
- [WebNovelSourceRegistry.kt:5-28](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelSourceRegistry.kt#L5-L28)
- [WebNovelFeature.kt:13-31](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelFeature.kt#L13-L31)

## Performance Considerations

- **Bandwidth and memory caps**: `WebNovelHttp` bounds HTML (8 MB), covers (5 MB), JSON (256 KB), and scans only the first 4 KiB for charset hints. Oversized responses throw rather than allocating unbounded buffers.
- **Channel concurrency**: `WebNovelContainer.inFlight` is a `ConcurrentHashMap<Int, Deferred<String?>>` keyed by chapter index, so concurrent reads of the same uncached chapter coalesce into a single network call.
- **Rendering cache**: `renderedCache` is a `LinkedHashMap` capped at `MAX_RENDERED_CACHE` (32 entries) with LRU eviction so rendering bytes stay small.
- **Prefetch throttling**: `schedulePrefetch` respects `onlineDelaySeconds` and only starts after the desired gap, cancelling previous prefetch when the user seeks elsewhere. Offline prefetch count is capped by `onlinePrefetchCount`.
- **Adaptive backoff**: `SmartThrottlePolicy` jitters delays (±25%), raises penalty on consecutive failures, and recovers penalty after 10 consecutive successes — reducing total time for flaky servers.
- **Rebuild interval**: EPUB rebuild happens every 50 cached chapters during batch downloads to avoid repeated heavy I/O.

[No sources needed since this section provides general guidance derived from analyzed components]

## Troubleshooting Guide

### Network Errors and Retry Policy

- `WebNovelHttpException` carries `statusCode`, `retryAfterSeconds`, and `cause`; `isRateLimitedOrBlocked` treats `403`, `429`, `503`, `SocketTimeoutException`, and missing status as retryable.
- Downloads retry up to `MAX_ATTEMPTS = 3` per chapter. Server `Retry-After` (parsed by `WebNovelHttp.parseRetryAfter`) extends the wait; permanent codes `{404, 410}` abort retries early.
- On failure, `onChapterFailed()` tracks consecutive failures; at 3 in a row the downloader sets `pausedForSafety` and reports `PAUSED` with a `rate limited` or the last error message.
- Cancellation during download schedules an EPUB rebuild inside `NonCancellable` so partial progress is preserved.

```mermaid
stateDiagram-v2
    [*] --> Running
    Running --> Paused : "3 consecutive failures<br/>PauseRecommended"
    Running --> Completed : "all chapters downloaded"
    Running --> Failed : "uncancelled exception"
    Running --> Paused : "user pause()"
    Paused --> Running : "resume()"
    Failed --> Running : "retry start()"
    Completed --> [*]
    Paused --> [*]
    Failed --> [*]
```

**Diagram sources**
- [WebNovelDownloader.kt:200-259](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelDownloader.kt#L200-L259)
- [WebNovelHttp.kt:22-31](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelHttp.kt#L22-L31)

### Partial-Download Recovery

- `WebNovelDownloader.start(bookKey, range)` reuses `existing.startIndex..existing.endIndex` on resume, skipping already-cached chapters (`ch.contentText != null`).
- `rebuildEpubAndMaybeShelve` is invoked periodically during fetching and always after the loop ends — so partially downloaded books still yield a usable EPUB.
- During `prepareBookForReading`, `epubLock(bookKey).withLock` ensures EPUB rebuilding is serialized per book, avoiding race conditions between readers and downloader.

**Section sources**
- [WebNovelDownloader.kt:60-100](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelDownloader.kt#L60-L100)
- [WebNovelDownloader.kt:170-200](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelDownloader.kt#L170-L200)
- [WebNovel.kt:190-210](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovel.kt#L190-L210)

### Legal and Ethical Considerations

Scraping third-party sites touches copyright and terms-of-service issues. When adding or using sources consider:

- Prefer sources that explicitly permit redistribution or provide RSS/API endpoints. Sites tagged `RAW` serve raw text without translation — verify whether copying whole catalogs is permitted.
- Respect `Retry-After` headers and keep throttle delays nonzero; aggressive scraping risks 403/429 blocks and IP bans.
- Avoid downloading copyrighted material without authorization; treat the EPUB as a convenience cache, not a distribution channel.
- Do not store login sessions beyond what scraping requires; the `InMemoryCookieJar` is intentionally memory-only and cleared on process restart.
- Provide users with clear attribution for the original source (titles/authors are retained in metadata) and remove local caches when requested.

[No sources needed since this section provides general ethical guidance]

## Conclusion

The `mywebnovel` feature separates concerns cleanly: site-specific adapters declare catalog/pagination/chapter extraction strategies, a registry indexes and matches them, a shared HTTP layer and throttle policy govern network discipline, the downloader coordinates retries and partial recovery, and the translation bridges let users see results in their preferred language. `WebNovelFeature` and `WebNovelContainer` integrate the resulting EPUBs seamlessly into the existing reader, so the scraping pipeline is entirely invisible once an EPUB is prepared. Adding a new source requires implementing the `WebNovelSource` interface and registering it, after which browsing, searching, filtering, downloading, and reading all work without further wiring.

[No sources needed since this section summarizes without analyzing specific files]

## Appendices

### Concrete Examples Summary

| Task | Where it happens | Key API |
|---|---|---|
| Add a new source site | Implement `WebNovelSource`, register in `WebNovelSourceRegistry` | `PiaotiaSource`/`Sudugu520Source`/`Txt520Source` patterns |
| Register in registry | `WebNovelSourceRegistry.sources` list | `matchUrl(url, effectiveBaseUrlFor)` |
| Filter results | UI composes `SourceFilter`, calls `matches` | `SourceFilter.toggleContentType/Language/Tag` |
| Start a download | Detail screen → `downloader.start` | `WebNovelDownloader.start(bookKey, range)` |
| View generated EPUB | Library opens file | `WebNovel.prepareBookForReading(bookKey)` |
| Translate a query | Search flow | `WebNovelQueryTranslator.translate(...)` |
| Translate displayed text | Reading flow | `WebNovelDisplayTranslator` snapshot + `selectDisplayServiceIds` |
| Verify custom URL | Edit Source dialog | `WebNovelHttp.ping(baseUrl)` |

[No sources needed since this appendix aggregates information referenced above]