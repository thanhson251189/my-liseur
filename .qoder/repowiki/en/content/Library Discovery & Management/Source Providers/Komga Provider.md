# Komga Provider

<cite>
**Referenced Files in This Document**
- [KomgaHttp.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaHttp.kt)
- [KomgaUrl.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaUrl.kt)
- [KomgaSetupClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaSetupClient.kt)
- [KomgaCatalogClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaCatalogClient.kt)
- [KomgaFileSource.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaFileSource.kt)
- [KomgaSeriesClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaSeriesClient.kt)
- [KomgaProgressionClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaProgressionClient.kt)
- [KomgaBooks.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaBooks.kt)
- [KomgaTime.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaTime.kt)
- [KomgaLocator.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaLocator.kt)
- [KomgaSyncRepository.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaSyncRepository.kt)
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

The Komga provider connects Liseur to a Komga library through HTTP calls rather than direct filesystem access. It is built for the usual remote-reader workflow: confirm that the supplied API key works, discover the real server base URL, list EPUBs that are ready to read, download individual book files, read and write full Readium locators and completion markers, and reconcile local and server-side reading positions through bidirectional reconciliation.

Every request carries an API key as the `X-API-Key` header. Authentication never uses password exchange inside this provider — setup requires `RemoteCredentials.ApiKey`, and Komga's role response is inspected immediately so that missing `FILE_DOWNLOAD` permission can be reported during setup instead of failing mid-download. Browsing is server-filtered to `EPUB` + `READY`, pagination has a hard ceiling, progression endpoints accept or reject positions by strict comparison, and upload/delete are intentionally unavailable because Komga owns its filesystem.

## Project Structure

All Komga behavior lives under `com.chmouel.liseur.data.komga`. The package contains no UI: it is a pure client layer around the shared `RemoteHttp`, `RemoteCredentials`, and `ServerCapabilities` contracts. Tests live alongside the implementation so that each JSON payload shape, timestamp spelling, locator transformation, and error mapping can be checked without a running server.

| File | Responsibility |
|---|---|
| `KomgaHttp.kt` | Signing requests with `X-API-Key`, rejecting non-success status codes, parsing JSON, and exposing small primitives for higher clients. |
| `KomgaUrl.kt` | Base-URL candidate generation, normalization, scheme swapping, and API-path construction. |
| `KomgaSetupClient.kt` | Connecting with an API key, probing `/api/v2/users/me`, checking roles, and producing capabilities. |
| `KomgaCatalogClient.kt` | Paginated `POST /api/v1/books/list` browsing and full-text search, filtering to readable EPUBs. |
| `KomgaFileSource.kt` | Building the authenticated GET request for `/api/v1/books/{id}/file`. |
| `KomgaSeriesClient.kt` | Optional series metadata resolved on demand after the catalog has been fetched. |
| `KomgaProgressionClient.kt` | Reading, pushing, completing, clearing, and reconciling R2 progression through the dedicated progression and position endpoints. |
| `KomgaBooks.kt` | Models for one book, its inline read progress, and a paginated page plus parse functions for real payloads. |
| `KomgaTime.kt` | Lenient parsing of Komga's inconsistent UTC and locally-offset timestamps, plus strict formatting for writes. |
| `KomgaLocator.kt` | Bidirectional translator between stored Readium locators and Komga's stricter wire format, including snap-to-known-position. |
| `KomgaSyncRepository.kt` | Orchestrates catalog fetching, position fetch/push, baseline/ownership decisions, and `reconcileReadingState`. |

```mermaid
graph TB
    Setup["KomgaSetupClient<br/>connect"] --> Http["KomgaHttp"]
    Catalog["KomgaCatalogClient<br/>browse and search"] --> Http
    Browse["KomgaFileSource<br/>downloadRequest"] --> RemoteHttp["RemoteHttp"]
    Series["KomgaSeriesClient<br/>series"] --> Http
    Progress["KomgaProgressionClient<br/>progression"] --> Http
    Sync["KomgaSyncRepository<br/>syncAll, syncBook"] --> Catalog
    Sync --> Progress
    Sync --> Repository["Position reconciliation<br/>via ReconcileReadingState"]
    Http --> RemoteHttp
    RemoteHttp --> Network["HTTP transport"]
```

**Diagram sources**
- [KomgaSetupClient.kt:1-179](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaSetupClient.kt#L1-L179)
- [KomgaCatalogClient.kt:1-147](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaCatalogClient.kt#L1-L147)
- [KomgaFileSource.kt:1-39](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaFileSource.kt#L1-L39)
- [KomgaSeriesClient.kt:1-53](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaSeriesClient.kt#L1-L53)
- [KomgaProgressionClient.kt:1-210](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaProgressionClient.kt#L1-L210)
- [KomgaSyncRepository.kt:1-861](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaSyncRepository.kt#L1-L861)
- [KomgaHttp.kt:1-165](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaHttp.kt#L1-L165)

**Section sources**
- [KomgaHttp.kt:1-165](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaHttp.kt#L1-L165)
- [KomgaUrl.kt:1-61](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaUrl.kt#L1-L61)
- [KomgaSyncRepository.kt:1-861](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaSyncRepository.kt#L1-L861)

## Core Components

### API-key authentication via `X-API-Key`

`RemoteCredentials.signInto(...)` attaches the API key to every constructed request, including `X-API-Key`. `KomgaHttp` then wraps that request with OkHttp configured not to follow redirects, because cross-origin or HTTPS-to-HTTP redirection would leak the custom header. The same restriction applies in `KomgaFileSource`, where an independent transport is also created with redirect following disabled.

This means the API key must belong to a usable account before any other call is attempted. A rejected key is detected early by `KomgaSetupClient`, while an unauthenticated or malformed request becomes a `RemoteHttpFailure` that flows up from `KomgaHttp.body`, `getObjectOrNull`, `postObject`, or `send`.

### `KomgaUrl` routing helpers

`baseUrlCandidates(input, defaultScheme)` generates at most six candidates starting from the deepest plausible prefix down to the bare origin. It does not embed a fixed list of Komga web pages, so changes to those routes do not break URL guessing; walking from longest path to shortest preserves reverse-proxied installations such as `example.com/komga`. `api(baseUrl, path)` builds paths like `/api/v1/books/42/file` against whichever base URL was accepted by probing.

### Capability probing at setup

`KomgaSetupClient.connect` rejects anything that is not `RemoteCredentials.ApiKey`, asks for URL candidates, and probes them in order. Each probe requests `/api/v2/users/me` and verifies that the response actually contains a `roles` array — merely reaching a server is not enough, since another JSON endpoint could answer successfully. The first candidate returning a genuine Komga user stops probing immediately.

Once a candidate answers, `capabilities(baseUrl, me)` reads every role into a set. If `FILE_DOWNLOAD` is present, `canDownload` becomes true. When it is absent, setup succeeds but reports downloads as off, so the application can warn the user before attempting to open the book instead of failing silently in the middle of downloading. Both `BadCredentials` and unreachable responses are surfaced separately, and HTTP-only fallback is requested only when every HTTPS probe failed and the user explicitly permits insecure traffic.

### Catalog browsing

`allBooks(baseUrl, credentials, onPage)` walks `/api/v1/books/list` with `page` and `size=200`, sorted by `metadata.titleSort,asc`. Every page body is filtered server-side through `allOf(mediaProfile = "EPUB", mediaStatus = "READY")`, so comics, PDFs, and unpack-in-progress books never reach the phone. The page boundary is carried by `last`; if a server forgets to set it, iteration stops after 200 pages. Each page is mapped to `RemoteBook` objects and streamed back through `onPage`.

The returned `CatalogWalk` includes a `KomgaCatalogSnapshot` that remembers exactly which `KomgaBook`s were read. Because `KomgaBook` already carries `KomgaReadProgress`, the following sync pass can compute moved books without re-fetching the whole catalog over the network again. Search reuses the same listing endpoint but appends `fullTextSearch` to the POST body instead of paging through a query result set.

### Full-text search

`search(baseUrl, credentials, query)` POSTs the same `/api/v1/books/list` route with `page=0`, `size=200`, title sort, and the query inside `fullTextSearch`. Filtering still defaults to EPUBs in READY state, so search results contain only books the reader can actually open. Results are mapped straight to `RemoteBook` without a snapshot, because search does not participate in the subsequent refresh-driven reconciliation.

### File retrieval

`KomgaFileSource.downloadRequest(server, credentials, book)` returns `null` when the persisted `remoteUuid` is missing, allowing the caller to fall back to a local or cached copy. Otherwise it returns an authenticated request for `/api/v1/books/{remoteUuid}/file`. Because the path is derived from the stable identifier rather than from stored metadata, rows saved by older versions continue resolving. The transport refuses redirects so the `X-API-Key` remains attached to the real file URL even when the server responds with a location header.

On-demand series metadata goes through `KomgaSeriesClient.series(baseUrl, credentials, seriesId)`. Its GET request is wrapped in `runCatching`, so a missing or broken series never aborts a series opening flow. Title falls back to the top-level `name`, `totalBookCount` ignores zero and negative values, and all fields are nullable.

### Progression and position synchronization

The progression API is centered on three template endpoints, all under `/api/v1/books/{id}`:

| Endpoint | Method | Input | Outcome | Notes |
|---|---|---|---|---|
| `{id}/progression` | GET | None | R2Progression wrapper containing `locator`, or empty | 204 means “nowhere yet”; 404 means the book is unknown. Only the nested `locator` is trusted. |
| `{id}/progression` | PUT | Device object, locator, and formatted `modified` | 200 accepted, 400 unplaceable, 409 conflict | 400 triggers nearest-position retry; 409 becomes a `Stale` outcome. |
| `{id}/read-progress` | PATCH | `{"completed": true}` | Accepted when valid | Marks a book finished without needing a locator. |
| `{id}/read-progress` | DELETE | Empty body | Accepted when valid | Forgets the server-side position. |
| `{id}/positions` | GET | None | Wrapper with a `positions` array | Returned only after a 400 rejection so the index is not downloaded eagerly. |

`KomgaProgressionClient.read` strips the R2Progression wrapper and returns only the inner `locator` wrapped as `RemoteResult<JSONObject?>`. `push` first converts the stored Readium locator through `KomgaLocator.toKomga`; if conversion fails, the position is immediately `Unplaceable` because there is no `href` to repair. Successful pushes map 409 to `Stale` and 400 to a nearby-position retry, then map everything else to `Accepted`.

`retryNearby` fetches `{id}/positions` exactly once per refusal, snaps the wanted position to the nearest known location inside the same resource (or by total book progression), rewrites it through `toKomga`, and resubmits. Two refusals in a row become `Unplaceable` rather than entering a loop. Position comparison tolerates Komga's own rounding through `EPSILON = 1e-6`, which prevents rejecting a location Komga itself just offered.

### Readium locator transformation

`KomgaLocator` deliberately manipulates the raw JSON because that is what travels across the network and what already exists in the database. On the Readium → Komga direction it removes leading slashes from `href`, guarantees both `locations.fragments` and `locations.progression`, copies optional `title` and `text`, and uses `application/xhtml+xml` as the default type. Missing hrefs return null instead of silently creating an invalid locator.

`KomgaLocator.snap` first filters positions to the exact resource name, takes the last one at or before the wanted progression, and falls back to the last available position if nothing matches within epsilon. If the resource is unknown entirely, it searches by overall `totalProgression` against the wanted value. When neither strategy finds anything, `snap` returns null, meaning no place may be written. This refusal-by-absence is deliberate: writing an assumed location is worse than losing a single save.

### Result models

`KomgaBooks.parseBook` constructs a `RemoteBook` from Komga's DTO. Important choices include using `metadata.title` over `name` or `id`, deriving `coverHref` and `downloadHref` directly from the ID so they stay correct regardless of surrounding data, interpreting `sizeBytes`, `lastModified`, and `pagesCount` cautiously, and omitting series information for one-shot books. Contributors are extracted with writer preference, identifiers come from ISBN, and tags survive as subjects. `parseProgress` produces `KomgaReadProgress.page`, `completed`, `readDate`, and `deviceId`.

### Timestamp handling

`KomgaTime.parse(value)` tries ISO-8601 offset-aware parsing first, then falls back to treating a naive local date-time as UTC. `KomgaTime.format(epochMillis)` always emits UTC with milliseconds because Komga compares these instants when choosing newer writes. The catalog's `readProgress.readDate` is preferred over the `modified` field reported with `GET /progression`, which may carry a duplicated server offset applied twice.

### Upload and delete policy

This provider deliberately does not implement file upload or book deletion. Komga is filesystem-first: books arrive through the server's library scanner, not through Liseur. Hiding write operations from remote clients therefore avoids confusing errors when the underlying storage is owned elsewhere. Any operation beyond what the above endpoints describe should remain unavailable through this integration.

## Architecture Overview

The provider layers a focused HTTP client beneath specialized domain clients, with orchestration kept in the sync repository.

```mermaid
classDiagram
    class KomgaHttp {
        +getObject(url, credentials) JSONObject
        +getObjectOrNull(url, credentials) JSONObject?
        +postObject(url, credentials, json) JSONObject
        +send(url, credentials, method, json, rejected) Int
    }

    class KomgaUrl {
        +baseUrlCandidates(input, defaultScheme) List~String~
        +normaliseBaseUrl(input, defaultScheme) String?
        +withHttp(baseUrl) String
        +api(baseUrl, path) String
    }

    class KomgaSetupClient {
        +connect(rawUrl, credentials, allowHttp) SetupResult
        -probeAll(candidates, credentials, allowHttp) Probe
        -firstThatAnswers(candidates, credentials) Probe
        -probe(baseUrl, credentials) Probe
        -capabilities(baseUrl, me) ServerCapabilities
    }

    class KomgaCatalogClient {
        +allBooks(baseUrl, credentials, onPage) CatalogWalk
        +allKomgaBooks(baseUrl, credentials, onPage) KomgaWalk
        +book(baseUrl, credentials, bookId) KomgaBook
        +search(baseUrl, credentials, query) List~RemoteBook~
        -fetchPage(baseUrl, credentials, page) JSONObject
        -epubsThatAreReady() JSONObject
    }

    class KomgaFileSource {
        +downloadRequest(server, credentials, book) Request.Builder?
        +downloadHttp() RemoteHttp
    }

    class KomgaSeriesClient {
        +series(baseUrl, credentials, seriesId) KomgaSeries?
        +parse(json) KomgaSeries
    }

    class KomgaProgressionClient {
        +read(baseUrl, credentials, bookId) RemoteResult~JSONObject?~
        +push(baseUrl, credentials, bookId, locator, modifiedAt, device) RemoteResult~PushOutcome~
        +markCompleted(baseUrl, credentials, bookId) RemoteResult~Unit~
        +clear(baseUrl, credentials, bookId) RemoteResult~Unit~
        -retryNearby(baseUrl, credentials, bookId, locator, modifiedAt, device) PushOutcome
    }

    class KomgaBooks {
        +parsePage(json) KomgaPage
        +parseBook(json) KomgaBook?
        +parseProgress(json) KomgaReadProgress
    }

    class KomgaTime {
        +parse(value) Long?
        +format(epochMillis) String
    }

    class KomgaLocator {
        +toKomga(readium) JSONObject?
        +toReadium(komga) JSONObject?
        +snap(positions, wanted) JSONObject?
        +positionsOf(json) List~JSONObject~
    }

    KomgaSetupClient --> KomgaHttp : "probes"
    KomgaCatalogClient --> KomgaHttp : "lists books"
    KomgaCatalogClient --> KomgaBooks : "parses"
    KomgaProgressionClient --> KomgaHttp : "reads and pushes"
    KomgaProgressionClient --> KomgaLocator : "converts positions"
    KomgaProgressionClient --> KomgaTime : "formats modified time"
    KomgaSetupClient --> KomgaUrl : "builds API path"
    KomgaCatalogClient --> KomgaUrl : "builds list path"
    KomgaSeriesClient --> KomgaUrl : "builds series path"
    KomgaFileSource --> KomgaUrl : "builds file path"
```

**Diagram sources**
- [KomgaHttp.kt:1-165](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaHttp.kt#L1-L165)
- [KomgaUrl.kt:1-61](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaUrl.kt#L1-L61)
- [KomgaSetupClient.kt:1-179](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaSetupClient.kt#L1-L179)
- [KomgaCatalogClient.kt:1-147](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaCatalogClient.kt#L1-L147)
- [KomgaFileSource.kt:1-39](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaFileSource.kt#L1-L39)
- [KomgaSeriesClient.kt:1-53](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaSeriesClient.kt#L1-L53)
- [KomgaProgressionClient.kt:1-210](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaProgressionClient.kt#L1-L210)
- [KomgaBooks.kt:1-154](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaBooks.kt#L1-L154)
- [KomgaTime.kt:1-52](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaTime.kt#L1-L52)
- [KomgaLocator.kt:1-133](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaLocator.kt#L1-L133)

## Detailed Component Analysis

### Authentication and capability discovery

Connection begins with an API key. Any other credential form becomes `SetupFailure.WrongServer` immediately. Candidate bases are generated from the input, probe results are short-circuited on rejection rather than tried repeatedly on every sibling path, and the first genuinely responding Komga wins. Plain HTTP is considered only after all HTTPS attempts fail, only if the original attempt was HTTPS, and only when the caller allows it.

```mermaid
sequenceDiagram
    participant Caller as "Caller"
    participant Setup as "KomgaSetupClient"
    participant Url as "KomgaUrl"
    participant Http as "KomgaHttp"
    participant Server as "Komga API"

    Caller->>Setup: connect(rawUrl, apikey, allowHttp)
    Setup->>Setup: verify ApiKey credential
    Setup->>Url: baseUrlCandidates(rawUrl)
    Url-->>Setup: ordered base candidates
    Setup->>Server: GET /api/v2/users/me
    Server-->>Setup: 200 with roles
    Setup->>Setup: read roles, build capabilities
    Setup-->>Caller: SetupResult.Success
```

**Diagram sources**
- [KomgaSetupClient.kt:1-179](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaSetupClient.kt#L1-L179)
- [KomgaUrl.kt:1-61](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaUrl.kt#L1-L61)
- [KomgaHttp.kt:1-165](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaHttp.kt#L1-L165)

### Catalog browsing sequence

Browsing is asynchronous, paged, filtered, and capped. `allKomgaBooks` streams each page to the caller, collects `KomgaBook` entries, and decides whether the walk completed. `book(bookId)` deliberately issues a separate GET rather than searching, because one opened book should not force a complete catalog traversal.

```mermaid
sequenceDiagram
    participant Client as "Remote catalog consumer"
    participant Catalog as "KomgaCatalogClient"
    participant Http as "KomgaHttp"
    participant Server as "Komga /books/list"

    Client->>Catalog: allBooks(baseUrl, credentials, onPage)
    loop until last or MAX_PAGES
        Catalog->>Server: POST /api/v1/books/list
        Server-->>Catalog: content + last flag
        Catalog->>Catalog: filter EPUB + READY
        Catalog->>Catalog: parsePage()
        Catalog->>Client: onPage(books)
    end
    Catalog-->>Client: CatalogWalk(complete, snapshot)
```

**Diagram sources**
- [KomgaCatalogClient.kt:1-147](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaCatalogClient.kt#L1-L147)

### Book model construction

`KomgaBooks.parseBook` translates Komga's flattened DTO into a clean `RemoteBook` plus optional progress. Several conversions deserve attention:

| Source field | Rule |
|---|---|
| `metadata.title` | Preferred over top-level `name`, which falls back to `id`. |
| `media.pagesCount` | Kept only when greater than zero. |
| `seriesTitle`, `seriesIndex`, `seriesId` | All discarded for one-shot books. |
| `seriesIndex` | Prefers numeric `numberSort`; falls back to string `number`. |
| `authors` | Writer role chosen first, then the first listed contributor. |
| `readProgress.readDate` | Parsed through `KomgaTime.parse` and kept as epoch milliseconds. |
| `lastModified` | Parsed through `KomgaTime.parse`, not compared directly. |

```mermaid
flowchart TD
    Entry(["Parse Komga book JSON"]) --> HasId["Require id field"]
    HasId -->|"Missing"| NullReturn(["Return null"])
    HasId --> Meta["Read metadata object"]
    Meta --> Title["Prefetch metadata.title,<br/>name, then id"]
    Title --> Cover["Build thumbnail and file hrefs"]
    Cover --> Size["Interpret sizeBytes only when positive"]
    Size --> PageCount["Interpret pagesCount only when positive"]
    PageCount --> Series["Keep series fields only for non-one-shot"]
    Series --> Progress["Attach readProgress if present"]
    Progress --> Return(["Return KomgaBook"])
```

**Diagram sources**
- [KomgaBooks.kt:1-154](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaBooks.kt#L1-L154)

**Section sources**
- [KomgaSetupClient.kt:1-179](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaSetupClient.kt#L1-L179)
- [KomgaCatalogClient.kt:1-147](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaCatalogClient.kt#L1-L147)
- [KomgaBooks.kt:1-154](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaBooks.kt#L1-L154)
- [KomgaSeriesClient.kt:1-53](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaSeriesClient.kt#L1-L53)

### Locator snapping algorithm

Because Komga validates each location against its internal EPUB index, positions accepted by Readium are not always acceptable to Komga. The snapping logic handles three situations carefully.

```mermaid
flowchart TD
    Start(["Position refused by Komga"]) --> Fetch["GET /positions"]
    Fetch --> HasIndex{"Positions returned?"}
    HasIndex -->|"No"| Unplaceable(["PushOutcome.Unplaceable"])
    HasIndex --> Yes["Find wanted href"]
    Yes --> ResourceHit{"Same-resource positions exist?"}
    ResourceHit -->|"Yes"| Filter["Take last position at or before wanted"]
    ResourceHit -->|"No"| Total["Fall back to closest totalProgression"]
    Filter --> Rewrite["Convert snapped locator to Komga"]
    Total --> Rewrite
    Rewrite --> Resubmit{"RESUBMIT"}
    Resubmit -->|"Conflict 409"| Stale(["PushOutcome.Stale"])
    Resubmit -->|"Rejection 400"| Fail(["PushOutcome.Unplaceable"])
    Resubmit -->|"Success"| Accepted(["PushOutcome.Accepted"])
```

**Diagram sources**
- [KomgaProgressionClient.kt:1-210](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaProgressionClient.kt#L1-L210)
- [KomgaLocator.kt:1-133](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaLocator.kt#L1-L133)

### Progression reconciliation flow

`KomgaSyncRepository` orchestrates fetching the current remote position, comparing it with the local baseline, deciding ownership, and calling either push or acceptance. The actual rules come from `reconcileReadingState`, which keeps baselines, dirty rows, and revision semantics in one place. Komga differs from calibre-web primarily in carrying a full locator instead of a percentage, though both sides still compare percentage for agreement.

```mermaid
sequenceDiagram
    participant Reader as "Reader"
    participant Repo as "KomgaSyncRepository"
    participant Catalog as "KomgaCatalogClient"
    participant Progress as "KomgaProgressionClient"
    participant Server as "Komga API"

    Reader->>Repo: syncBook(bookUrl)
    Repo->>Catalog: allKomgaBooks(...)
    Catalog->>Server: POST /books/list (paginated)
    Server-->>Catalog: EPUB books + inline progress
    Repo->>Progress: read(bookId)
    Progress->>Server: GET /{id}/progression
    Server-->>Progress: R2Progression locator
    Repo->>Repo: reconcileReadingState(local, remote)
    alt Position accepted
        Repo->>Progress: push(locator, modified, device)
        Progress->>Server: PUT /{id}/progression
    else Conflict
        Progress-->>Repo: PushOutcome.Stale
    else Unplaceable
        Progress->>Server: GET /{id}/positions
        Server-->>Progress: known positions
        Progress->>Server: PUT nearest position
    end
    Repo->>Repo: persist final decision
```

**Diagram sources**
- [KomgaSyncRepository.kt:1-861](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaSyncRepository.kt#L1-L861)
- [KomgaCatalogClient.kt:1-147](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaCatalogClient.kt#L1-L147)
- [KomgaProgressionClient.kt:1-210](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaProgressionClient.kt#L1-L210)

## Dependency Analysis

The dependency graph separates concerns clearly. Low-level networking is isolated in `KomgaHttp`; URL assembly lives outside HTTP calls; each client has one job; and `KomgaSyncRepository` is the only part assembling more than one client. This arrangement reduces coupling and makes testing simpler: callers can override `http` in constructors, and tests can supply captured JSON without touching the network.

| Layer | Depends on | Coupling rationale |
|---|---|---|
| `KomgaHttp` | `RemoteHttp`, `RemoteCredentials`, `RemoteHttpFailure`, `SyncFailure` | Pure request primitives with no domain knowledge. |
| `KomgaUrl` | `RemoteUrl` | Shared base-URL normalization reused by all server providers. |
| `KomgaSetupClient` | `KomgaHttp`, `KomgaUrl`, credential and setup failure types | Owns connection policy and role inspection. |
| `KomgaCatalogClient` | `KomgaHttp`, `KomgaUrl`, `KomgaBooks` | Listing and filtering logic only. |
| `KomgaFileSource` | `RemoteHttp`, `KomgaUrl`, database model contract | Single-file transfer policy. |
| `KomgaSeriesClient` | `KomgaHttp`, `KomgaUrl` | Nonessential decoration. |
| `KomgaProgressionClient` | `KomgaHttp`, `KomgaUrl`, `KomgaLocator`, `KomgaTime`, identity model | Position translation and retry policy. |
| `KomgaSyncRepository` | All clients plus persistence and reconciliation helpers | Integration surface; should remain the only multi-client orchestrator. |

```mermaid
graph LR
    Repo["KomgaSyncRepository"] --> Catalog["KomgaCatalogClient"]
    Repo --> Progress["KomgaProgressionClient"]
    Catalog --> Books["KomgaBooks"]
    Catalog --> Http["KomgaHttp"]
    Progress --> Locator["KomgaLocator"]
    Progress --> Time["KomgaTime"]
    Progress --> Http
    Setup["KomgaSetupClient"] --> Http
    FileSource["KomgaFileSource"] --> Url["KomgaUrl"]
    Series["KomgaSeriesClient"] --> Http
```

**Diagram sources**
- [KomgaSyncRepository.kt:1-861](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaSyncRepository.kt#L1-L861)
- [KomgaCatalogClient.kt:1-147](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaCatalogClient.kt#L1-L147)
- [KomgaProgressionClient.kt:1-210](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaProgressionClient.kt#L1-L210)
- [KomgaHttp.kt:1-165](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaHttp.kt#L1-L165)
- [KomgaUrl.kt:1-61](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaUrl.kt#L1-L61)

## Performance Considerations

- **Server-side EPUB + READY filtering.** Filtering inside the Komga request body means a large mixed library is never fully transferred. Only matching books are parsed on the device.
- **Inlined read progress.** Because the listing endpoint already returns `readProgress`, the sync pass can detect moved books without issuing one additional request per book.
- **Lazy series metadata.** `KomgaSeriesClient` is called only when a series is opened, avoiding one network hop per series during every catalog refresh.
- **Paginated listing cap.** `MAX_PAGES = 200` bounds infinite catalogs, while `PAGE_SIZE = 200` limits each response. Both values are constants that can be tuned if a server consistently behaves differently.
- **One position-index fetch per refusal.** `{id}/positions` is typically thousands of entries and is retrieved only after `REJECTED`, not during normal saves.
- **Epsilon comparison.** `EPSILON = 1e-6` avoids rejecting the very progression Komga rounded and issued.
- **Redirect refusal.** Both general and download transports disable redirect following so headers remain intact and no hidden second request is made behind a redirect.
- **Context cancellation.** The catalog walk calls `ensureActive()` at each page boundary, so a cancelled operation releases resources promptly.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide

### API key problems

**Wrong key.** Setup probes `/api/v2/users/me`. If the server answers with a status indicating unauthorized or forbidden access, `IOException.komgaSetupFailure()` maps it to `SetupFailure.BadCredentials` instead of `WrongServer`, giving a meaningful message rather than suggesting the address is wrong.

**Expired key.** An expired key produces the same `BadCredentials` classification. Reconnecting with the new key from Komga's own `/account/api-keys` page resolves it; the application sees the same failure until the replacement arrives.

**No roles.** A reachable account with an empty or missing `roles` array is treated as `SetupFailure.WrongServer`. That keeps misrouted connections distinct from denied credentials and from servers that happen to respond with unrelated JSON.

**Unreachable server.** Connectivity failures become `SetupFailure.Unreachable`. If HTTPS fails and `allowHttp` is permitted, setup retries with `http://`; otherwise the original HTTPS reason is returned so users know why secure traffic failed.

### Catalog problems

**Library contains many formats.** The `allOf(mediaProfile = "EPUB", mediaStatus = "READY")` filter prevents comics and processed-but-unsuccessful books from reaching the phone. If something expected is missing, check whether Komga reports it as `READY`.

**Server forgets `last`.** After 200 pages, catalog scanning stops and records `complete = false`. This protects against a badly behaving server, but it also means a very large library can appear truncated; inspect logs for the stopping message.

**Search returns fewer results.** Search reuses `/books/list` with `page=0` and `size=200`. Unlike regular browsing, search does not keep a snapshot and does not iterate further pages.

**Non-JSON response.** `KomgaHttp.asObject` catches unchecked `JSONException` and rethrows `SyncFailure.Malformed`, ensuring that a proxy error page or an unexpected backend does not escape past normal try/catch blocks.

### Download problems

**Missing remote ID.** `KomgaFileSource.downloadRequest` returns `null` when `remoteUuid` is absent. This allows the caller to use a local copy instead of failing outright.

**Redirect breaks authentication.** Redirection is disabled specifically so `X-API-Key` is not rewritten by intermediate locations. A server that requires a signed redirect outside the controlled API root will not work through this source.

**Role denial.** If `FILE_DOWNLOAD` is absent, setup completes but sets `canDownload = false`. Downloads are then blocked earlier, producing a clear message rather than a failure mid-transfer.

### Progression problems

**Unreadable positions.** A locator without `href` cannot be repaired and immediately becomes `PushOutcome.Unplaceable`.

**Position out of index.** A 400 forces a single round trip to `{id}/positions`, followed by snapping to the nearest known progression. If the resource name is still unknown, snapping by total progression is used as a less precise fallback.

**Another device saved first.** A 409 becomes `PushOutcome.Stale`; the app reads the server's version on the next pass rather than discarding its own.

**Two consecutive rejections.** `retryNearby` treats a second refusal as `Unplaceable`, preventing loops.

**Stale timestamp interpretation.** The `modified` field accompanying `GET /progression` may have a duplicated server offset and must not replace the catalog's `readProgress.readDate`. Writes are always sent as UTC through `KomgaTime.format`.

**Missing progression endpoints.** If a server implements listing but not `{id}/progression`, those calls surface as remote failures through `remoteCall`. The repository cannot assume the progression APIs exist unless higher-level readiness checks succeed.

**Empty server response.** `getObjectOrNull` accepts 204 with an empty body as "no position", but distinguishes it from an unknown book, which remains a failure.

## Conclusion

The Komga provider implements a compact but complete remote-reader bridge. It authenticates strictly with `X-API-Key`, discovers the correct base URL and user roles, lists only readable EPUBs through a server-side filter, retrieves individual files through a stable identifier-based path, and persists full Readium locators with careful snapping and conflict handling. Capability probing fails fast on bad keys and wrong addresses, downloads are gated by `FILE_DOWNLOAD`, timestamps tolerate Komga's inconsistent output, and upload/delete remain intentionally hidden. Together these choices keep the provider predictable, testable, and resilient against the quirks of a filesystem-first library server.

[No sources needed since this section summarizes without analyzing specific files]