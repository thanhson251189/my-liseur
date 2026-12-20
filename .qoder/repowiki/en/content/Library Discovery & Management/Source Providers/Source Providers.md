# Source Providers

<cite>
**Referenced Files in This Document**
- [SERVER_CAPABILITIES.md](file://docs/SERVER_CAPABILITIES.md)
- [AppContainer.kt](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt)
- [LibraryViewModel.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/LibraryViewModel.kt)
- [RemoteRouter.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteRouter.kt)
- [RemoteCatalogRepository.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteCatalogRepository.kt)
- [WorkIdentity.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/WorkIdentity.kt)
- [KomgaSetupClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaSetupClient.kt)
- [KomgaCatalogClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaCatalogClient.kt)
- [BookOrbitSetupClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitSetupClient.kt)
- [CalibreSetupClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreSetupClient.kt)
- [CalibreCatalogClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreCatalogClient.kt)
- [OpdsSetupClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsSetupClient.kt)
- [OpdsCatalogClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsCatalogClient.kt)
- [LirezSyncServerSetup.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LisezSyncServerSetup.kt)
- [LirezSyncCatalogClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/lisezsync/LisezSyncCatalogClient.kt)
</cite>

## Table of Contents
1. [Introduction](#introduction)
2. [Project Structure](#project-structure)
3. [Core Components](#core-components)
4. [Architecture Overview](#architecture-overview)
5. [Detailed Component Analysis](#detailed-component-analysis)
6. [Capability Negotiation Flow](#capability-negotiation-flow)
7. [Duplicate Resolution and Work Identity](#duplicate-resolution-and-work-identity)
8. [Supported Features per Provider](#supported-features-per-provider)
9. [Connection and Catalog Walk Examples](#connection-and-catalog-walk-examples)
10. [Dependency Analysis](#dependency-analysis)
11. [Performance Considerations](#performance-considerations)
12. [Troubleshooting Guide](#troubleshooting-guide)
13. [Conclusion](#conclusion)

## Introduction

A source provider is Liseur's implementation of a book library backend: it answers "what books are available on this server", "how do I download the file?", and, for servers that offer more, "where did I leave off?". The providers under `data/{komga,bookorbit,calibre,opds,liseursync,kosync}` each speak one protocol or API family but present themselves through the same repository contracts. `ui/library/LibraryViewModel` and `LibraryScreen` never name Komga, calibre-web, BookOrbit, liseur-sync, or a custom OPDS catalog; they ask a router for a catalog source, a file source, or a position sync strategy for the currently connected server kind.

The common contract is implemented by classes such as `CatalogSource`, `FileSource`, `PositionSync`, `SeriesClaimSync`, `BookDeleter`, `BookUploader`, and `LiveChanges`. A single `RemoteRouter` maps `ServerKind.KOMGA`, `ServerKind.CALIBRE`, `ServerKind.BOOK_ORBIT`, `ServerKind.OPDS`, and `ServerKind.LISEUR_SYNC` to their concrete clients. A `ServerSetup` implementation performs capability detection and returns `ServerCapabilities`, which decides whether buttons like Download, Upload, Delete, Position Sync, and Annotations appear in the UI without the screen layer learning protocol details.

This document explains how every provider fulfils those contracts, how its setup client discovers capabilities, what authentication and wire endpoints are involved, which features it supports, how failures degrade the library view instead of failing it entirely, and how overlapping catalogs are deduplicated.

## Project Structure

The provider subsystem sits under `app/src/main/kotlin/com/chmouel/liseur/data/`, grouped by server family:

| Layer | Responsibility | Example implementations |
|-------|----------------|-------------------------|
| Capability detection | Validate the address, authenticate, return `ServerCapabilities` | `KomgaSetupClient`, `CalibreSetupClient`, `BookOrbitSetupClient`, `OpdsSetupClient`, `LisezSyncServerSetup` |
| Catalog browsing | Implement `CatalogSource.allBooks()` and optionally `search()` | `KomgaCatalogClient`, `CalibreCatalogClient`, `BookOrbitCatalogClient`, `OpdsCatalogClient`, `LisezSyncCatalogClient` |
| File download | Implement `FileSource` | `KomgaFileSource`, `CalibreFileSource`, `BookOrbitFileSource`, `OpdsFileSource`, `LisezSyncFileSource` |
| Position, status, annotations | Implement `PositionSync` and related clients | `KomgaProgressionClient`, `KoboSyncRepository`, `BookOrbitPositionSync`, `LirezSyncPositionSync`, `KosyncPositionSync` |
| Deletion and upload | Optional `BookDeleter` and `BookUploader` registrations | `CalibreDeleteClient`, `BookOrbitDeleteClient`, `LirezSyncUploadClient` |
| Routing | Select the correct provider from `ServerKind` | `RemoteRouter` |
| Catalog orchestration | Fetch pages, reconcile with the database, publish `CatalogStatus` | `RemoteCatalogRepository` |
| UI consumer | Present browse, search, downloads, filters, and provider-specific affordances | `LibraryViewModel`, `LibraryScreen` |

```mermaid
graph TB
    LibraryUI["LibraryViewModel / LibraryScreen"]
    Router["RemoteRouter"]
    RemoteRepo["RemoteCatalogRepository"]
    OpdsProvider["OPDS provider"]
    CalibreProvider["calibre-web provider"]
    KomgaProvider["Komga provider"]
    BookOrbitProvider["BookOrbit provider"]
    LirezSyncProvider["lisez-sync provider"]
    KossyncProvider["KOReader sync helper"]
    Database["Local library database"]

    LibraryUI --> Router
    Router --> RemoteRepo
    RemoteRepo --> OpdsProvider
    RemoteRepo --> CalibreProvider
    RemoteRepo --> KomgaProvider
    RemoteRepo --> BookOrbitProvider
    RemoteRepo --> LirezSyncProvider
    Router --> KossyncProvider
    RemoteRepo --> Database
```

**Diagram sources**
- [RemoteRouter.kt:1-183](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteRouter.kt#L1-L183)
- [RemoteCatalogRepository.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteCatalogRepository.kt#L1-L200)

**Section sources**
- [RemoteRouter.kt:1-183](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteRouter.kt#L1-L183)
- [RemoteCatalogRepository.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteCatalogRepository.kt#L1-L200)
- [AppContainer.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L1-L200)

## Core Components

### Common server contracts

Each provider implements one or more of these server-facing interfaces:

- `ServerSetup`: validate and negotiate connection, then return `ServerCapabilities`.
- `CatalogSource`: enumerate all books, walk pagination, and optionally run server-side search.
- `FileSource`: open or download a remote EPUB entry by URL.
- `PositionSync`: exchange exact positions, percentages, CFI locators, finished state, or annotation data.
- `SeriesClaimSync`, `BookDeleter`, `BookUploader`, `AudiobookSource`, `LiveChanges`: optional features registered in the routing map.

`ServerCapabilities` contains only the fields the application needs to decide behaviour: `baseUrl`, `canDownload`, `accountId`, `displayName`, plus feature flags such as `canUpload`, `canDelete`, `canAdmin`, `canReadInsights`, `canManageLibrary`, and protocol-specific tokens. Feature-gating here is intentional: a broken capability probe should not be confused with a missing book, and a failed capability check should suppress buttons rather than throw while a user is tapping Download.

### The router

`RemoteRouter` holds the current `ServerKind` once read from the stored server row. It exposes typed lookup functions so that code asking for `catalogFor(ServerKind.KOMGA)` cannot accidentally obtain the catalogue of another server. When no provider is registered for the kind, or the router cannot look up the current server kind, operations such as `positionSync()` answer "not applicable" instead of propagating an error through the library stack.

### Repository integration

`RemoteCatalogRepository.refreshLocked()` reads one persisted `RemoteServer` row, obtains credentials from it, asks the router for its catalog, requires a catalog root when a refresh is requested, rejects offline connections, refuses local networks that Liseur blocks, then begins walking the catalog through `CatalogSource.allBooks()`. On success, it publishes `CatalogRefresh` and lets later reconciliation apply reading-state matches; on failure, it publishes a typed `CatalogStatus` describing why.

**Section sources**
- [RemoteRouter.kt:1-183](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteRouter.kt#L1-L183)
- [RemoteCatalogRepository.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteCatalogRepository.kt#L1-L200)

## Architecture Overview

```mermaid
sequenceDiagram
    participant User as "Reader"
    participant UI as "LibraryViewModel"
    participant Repo as "RemoteCatalogRepository"
    participant Router as "RemoteRouter"
    participant Setup as "ServerSetup"
    participant Client as "CatalogSource"
    participant Server as "Remote Server"
    participant DB as "Local Database"

    User->>UI: Add server or trigger library refresh
    UI->>Setup: connect(baseUrl, credentials)
    Setup->>Server: Probe capability endpoint
    Server-->>Setup: Roles, permissions, feeds, or token scopes
    Setup-->>UI: ServerCapabilities
    User->>UI: Open library
    UI->>Repo: refresh()
    Repo->>Router: catalogFor(kind)
    Router-->>Repo: CatalogSource
    Repo->>Client: allBooks(baseUrl, credentials)
    Client->>Server: Paginated catalogue request
    Server-->>Client: Books and navigation pages
    Client-->>Repo: Streamed page list and completion flag
    Repo->>DB: Merge entries and keep existing rows
    Repo-->>UI: CatalogStatus + refreshed shelf
```

**Diagram sources**
- [RemoteCatalogRepository.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteCatalogRepository.kt#L1-L200)
- [RemoteRouter.kt:1-183](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteRouter.kt#L1-L183)
- [KomgaSetupClient.kt:1-179](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaSetupClient.kt#L1-L179)
- [OpdsCatalogClient.kt:1-260](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsCatalogClient.kt#L1-L260)

Every provider follows this same pattern: `connect()` proves the identity and capability, after which `allBooks()` enumerates and `search()` narrows results, and additional clients handle files, syncing, uploads, or deletion. The UI stays at the level of `LibraryState`, `CatalogStatus`, and feature flags instead of parsing JSON responses from five different APIs.

## Detailed Component Analysis

### Komga

Komga connects with an API key. `KomgaSetupClient.connect()` first rejects any credential type other than an API key, normalises the URL into candidate base URLs, and probes `GET /api/v2/users/me`. Only responses containing a roles array are accepted as real Komga endpoints. From the roles object, it sets `canDownload` when `FILE_DOWNLOAD` is present. An HTTP rejection carrying `Unauthorised` or `Forbidden` is reported as `BadCredentials`; timeout or network errors become `Unreachable`; anything else becomes `WrongServer`. HTTPS is always tried before plain HTTP, and if the HTTPS probe fails only because the server was unreachable, the retry can fall back to HTTP only when the caller permits it.

Browse uses `POST /api/v1/books/list` with a condition limiting results to media profile `EPUB` and status `READY`. That filter is evaluated server-side, so a mixed comics-and-books library does not force the phone to download unreadable metadata. Search appends full-text search over the same endpoint. Pagination stops after a bounded number of pages so a server that never reports completion cannot block startup. The client also offers a direct `/api/v1/books/{id}` call used when a single book's progress must be found without paging the whole catalogue.

Position sync goes through `KomgaProgressionClient` and the broader `KomgaSyncRepository`: progression objects use Readium locators, and there is also support for read-progress patch/delete operations and position listing. Because each book's reading state is returned inline during the browse walk, the following sync step can inspect movement without fetching each book again.

**Section sources**
- [KomgaSetupClient.kt:1-179](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaSetupClient.kt#L1-L179)
- [KomgaCatalogClient.kt:1-147](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaCatalogClient.kt#L1-L147)

### calibre-web

calibre-web relies on Basic authentication: the username and password form the browser-like session that both catalogue access and the separate Kobo token provisioning depend on. `CalibreSetupClient.connect()` expects `RemoteCredentials.Basic`, normalises the URL, and fetches `/opds`. Only a parseable OPDS feed is accepted, so a login page returning 200 HTML is rejected even though it is well-formed text.

Once the feed is found, the client extracts the first acquisition link and issues a small range request against it. If the server responds with 401 or 403, the account cannot download even though browsing succeeds; reporting the problem during setup avoids surprising a reader mid-download. The setup routine then provisions a Kobo token through a simulated web login: it logs in via `CalibreWebSession.logIn()`, reads the user id from `/me`, requests the Kobo auth token route for that user, and stores only the resulting token and identifier. Failing at any stage simply leaves position sync disabled; it never corrupts the successful catalog connection.

Browse walks `/opds/books/letter/00` and follows `next` links. The feed is paged at roughly 60 entries, and each page is streamed through `onPage`. Duplicate page hrefs make the walk report `complete = false` rather than looping forever. Search calls `/opds/search?query=` and encodes the query string.

Delete is supported through the web interface form using a session cookie and CSRF handling, while upload is deliberately not implemented because it would require mimicking a browser form submission and depends on admin permission.

**Section sources**
- [CalibreSetupClient.kt:1-198](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreSetupClient.kt#L1-L198)
- [CalibreCatalogClient.kt:1-102](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreCatalogClient.kt#L1-L102)

### BookOrbit

BookOrbit accepts a password at setup and returns a short-lived access token plus a longer refresh token. The password itself is not persisted. `BookOrbitSetupClient` supports both fresh `Basic` credentials and replaying through a prior connection with a stored refresh token. Before recording the account, the probe verifies the response actually comes from a BookOrbit server. Capability detection reads user information from the login response, or renews the session and queries the authenticated user, then maps declared permissions onto download, upload, delete, and metadata-editing capability flags. If `allowHttp` is false, the second HTTPS-only failure is surfaced without silently trying plain HTTP where the password crosses the wire unencrypted.

Browse uses `POST /api/v1/books/query` with zero-based pages and a maximum of 200 books. Entries lacking an EPUB payload are skipped, since they cannot be opened locally. The client keeps its own scope class so that installation-scoped identifiers can include the server address digest and account id, making a book's `books.url` and `remote_uuid` stable across installs and rescans that promote a different EPUB.

Position and status sync use `GET`/`POST /api/v1/books/files/{fileId}/progress` and either the book detail or status routes. Position sync retains exact CFIs and selected-file identity; status changes use a separate PATCH path. Upload is handled by a dedicated upload client using capability negotiation and session-based chunking; deletion is scoped to whole-book removal through `DELETE /api/v1/books`. Status mappings translate between Liseur and BookOrbit values.

**Section sources**
- [BookOrbitSetupClient.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitSetupClient.kt#L1-L200)

### Custom OPDS

Custom is the standard-based provider for servers with no dedicated client: calibre content server, COPS, Kavita, Grimmory's OPDS gateway, a NAS-mounted static feed, or a public catalog. There is no special shim and no capability route to ask; the entire capability check is "does this address respond with an OPDS Atom feed?". `OpdsSetupClient` requires the root to parse as `<feed>`, guards credential origins, refuses to store a redirect destination when non-anonymous credentials would sign that redirected host on later requests, and accepts both spellings of trailing slash when the first merely refused. `canDownload` is true even when the root lists only shelves, because a real catalogue may reach books through one navigation step.

`OpdsCatalogClient` starts from the configured root and performs a breadth-first walk of navigation entries and `next` chains. The walk is kept finite by three mechanisms: a visited set, a depth limit of four, and a request budget of approximately 400 requests. Anything stopped early reports `CatalogWalk.complete = false`, so partial scans are not mistaken for a fully empty library. Each page is mapped to `RemoteBook`, children are enqueued with their depth, and Gutenberg-style book feeds are expanded into individual books rather than folders containing one book. OpenSearch discovery is advertised per server but deliberately not wired: the document format and location vary between servers, and a local scan already reaches every listed book anyway. Downloads use the entry's acquisition link, restricted to open EPUB types.

The OPDS half never carries position state, so positioning with a Custom connection is paired separately through the KOReader (`kosync`) path.

**Section sources**
- [OpdsSetupClient.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsSetupClient.kt#L1-L200)
- [OpdsCatalogClient.kt:1-260](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsCatalogClient.kt#L1-L260)

### lisez-sync

lisez-sync authenticates with either a username/password pair or a bearer token minted elsewhere. In the ordinary flow, a temporary session mints a device token requesting every scope the app needs; the server records the scopes, and the application then inspects `GET /v1/token` to learn exactly what that token may do. If the token lacks `sync`, the operation is rejected explicitly, and lack of `library-read` is distinguished so the reader sees the precise cause rather than a generic failure.

`LirezSyncCatalogClient` enumerates folders watched by the server and walks each folder with cursor pagination, carrying contributors, series membership, cover URL, size, update time, SHA-256, and detailed metadata in the page itself. Its search runs folder by folder over the REST catalog endpoints. Upload targets watch-folder roots, adopt a local book by linking its URL to the remote copy, and avoid rewriting local metadata unnecessarily. Delete applies only where the server grants the relevant per-folder permission.

Position sync uses an append-only op log with cursor-based delivery. Because both operation and session identifiers are derived deterministically, retries produce duplicate operations that the server recognises as duplicates rather than double-applying them. The cursor advances within the same transaction covering the write, preserving ordering guarantees. Series claims and settings backup are delivered through the dedicated client families.

**Section sources**
- [LirezSyncServerSetup.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/lisezsync/LirezSyncServerSetup.kt#L1-L200)
- [LirezSyncCatalogClient.kt:1-240](file://app/src/main/kotlin/com/chmouel/liseur/data/lisezsync/LirezSyncCatalogClient.kt#L1-L240)

### KOReader sync helper

KOReader sync (`data/kosync`) is not usually a top-level server kind chosen by itself; it is normally the positional companion of a Custom OPDS connection, or the bridge used by other sync flows. Its purpose is narrower than the catalogue providers: given a known book edition, it determines a CRe XPath anchor or percentage position, matches it by file hash, and records the cross-device result without needing a catalogue. It therefore contributes position synchronisation while OPDS itself advertises none.

**Section sources**
- [AppContainer.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L1-L200)

## Capability Negotiation Flow

Capability negotiation happens once, during connection. A `ServerSetup.connect()` call validates the base URL and credential type, makes at most one diagnostic request against the server, and returns `ServerCapabilities`. Nothing persistent about the live account is adopted until the connection is written; therefore a wrong address or expired credential cannot disturb the previously working account.

| Provider | Probe endpoint or document | Fields probed | Unsupported-operation handling |
|----------|----------------------------|---------------|--------------------------------|
| Komga | `GET /api/v2/users/me` | `roles`, `id`, `email` | Only `FILE_DOWNLOAD` is tested today; unknown roles are ignored and defaults apply |
| calibre-web | GET `/opds`, range test against a book's acquisition link, optional Kobo auth flow | Feed presence, 401/403 on the first download link, Kobo token shape | Non-feed responses fail setup; missing Kobo routes skip sync silently |
| BookOrbit | Login response or `GET /api/v1/auth/me` after token renewal | `permissions` or wildcard mapping | Missing permission disables the specific capability; malformed addresses reject fast |
| OPDS | Root Atom/OPDS 1.x feed | Feed parser, 401/403 refusal, title, books, navigation | A non-feed 200 response becomes `WrongServer`; anonymous refusals become `SignInRequired` |
| lisez-sync | `GET /v1/token` after signin or bare introspection | `scopes`, `device_id`, `name`, optional `account_id` | Missing required scope throws `InsufficientScopes`; extra scopes are allowed |

If the network is unreachable, the setup client converts that into `SetupFailure.Unreachable`. A bad certificate, closed port, or dropped DNS resolution is reported as unreachable unless a response arrived whose semantics clearly contradict the expected endpoint, in which case `WrongServer` or `BadCredentials` is more useful. Rate-limited or throttled authentication attempts are treated similarly to bad credentials so that repeated automated retries do not worsen the block.

```mermaid
flowchart TD
    Start(["Connect(rawUrl, credentials, allowHttp)"]) --> Normalise["Normalise and split base URL candidates"]
    Normalise --> CandidatesEmpty{"Any valid candidate?"}
    CandidatesEmpty -->|No| WrongServer["Return WrongServer"]
    CandidatesEmpty -->|Yes| FirstScheme["Probe preferred scheme first"]
    FirstScheme --> Answered{"Real server answer received?"}
    Answered -->|No and HTTPS unreachable| OfferHTTP{"allowHttp and original was HTTPS?"}
    OfferHTTP -->|Yes| RetryHTTP["Retry same host over HTTP"]
    OfferHTTP -->|No| Unreachable["Return Unreachable"]
    Answered -->|Yes| ParseCapabilities["Read role, permission, scopes, or feed"]
    ParseCapabilities --> Valid{"Valid server response?"}
    Valid -->|No| WrongServer
    Valid -->|Yes| Success["Return ServerCapabilities and stored baseUrl"]
    RetryHTTP --> RetryOK{"Answered with capabilities?"}
    RetryOK -->|Yes| Success
    RetryOK -->|No| KeepHTTPSFailure["Keep the more useful HTTPS failure reason"]
```

**Diagram sources**
- [KomgaSetupClient.kt:1-179](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaSetupClient.kt#L1-L179)
- [CalibreSetupClient.kt:1-198](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreSetupClient.kt#L1-L198)
- [BookOrbitSetupClient.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitSetupClient.kt#L1-L200)
- [OpdsSetupClient.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsSetupClient.kt#L1-L200)
- [LirezSyncServerSetup.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/lisezsync/LirezSyncServerSetup.kt#L1-L200)

## Duplicate Resolution and Work Identity

Two unrelated problems are often described as "the same book appears twice":

1. **Overlapping catalog exposure.** A calibre account, a Komga account, and a Custom OPDS feed may all describe *Hamlet* or *Dune*. These entries share a device-local `Book` row keyed by `book.url`, which is distinct per provider: `komga:{id}`, `calibre:{id}`, `custom:{fingerprint}:{entryId}`, `bookorbit:{scopeId}`, and so on. The router ensures only one provider supplies the current browse view, but multiple accounts can exist, and downloading the same logical work from two providers produces two distinct local records unless something binds them.

2. **Reading-state collision across devices.** When the same physical EPUB is read on two phones, a pure filename match is unsafe. Lirez-Sync and related cross-device flows need a durable work identity that survives renaming, rescanning, and format promotion.

`WorkIdentity` separates local identity from peer identity:

- `BookFingerprintRow` hashes the file's SHA-256, partial MD5, size, modification timestamp, and computed time. It is kept out of the main `Book` table because a reindex may rewrite the row.
- `WorkAlias` ties a `book_url` to a `peer_id` and the server's `work_id`, together with `confidence`, `confirmed`, `seeded`, `source_sent`, the `edition_sha` the alias was resolved for, and timestamps controlling annotation reconciliation and furthest-position floor clearing.
- `WorkAmbiguity` records candidates when a server could not decide which work matched. Until the reader confirms or rejects, reading state is merged cautiously.

A match is usable for synchronization when it is confirmed or classified as high confidence. Low-confidence matches wait for an explicit reader decision, and rejections are remembered as low confidence rather than erased so the same question is not asked repeatedly. The `confirmed` flag therefore controls whether potentially incorrect state is merged automatically, while the `source_identifier` sent to the server anchors the resolved book to a catalogue entry whenever the server knows one.

**Section sources**
- [WorkIdentity.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/db/WorkIdentity.kt#L1-L200)
- [RemoteCatalogRepository.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteCatalogRepository.kt#L1-L200)

## Supported Features per Provider

| Capability | Komga | calibre-web | BookOrbit | lirez-sync | Custom OPDS / kosync |
|------------|-------|-------------|-----------|------------|----------------------|
| Browse | Yes: `POST /api/v1/books/list` | Yes: `/opds/books/letter/00` | Yes: `POST /api/v1/books/query` | Yes: paginated REST | Yes: root feed breadth-first walk |
| Server-side search | Full-text search on list endpoint | `/opds/search?query=` | Same query endpoint with `q` | Per-folder REST search | Not implemented; local search over walked results |
| Downloads | `GET /api/v1/books/{id}/file` | OPDS acquisition link or `/opds/download/{id}/epub/` | `/api/v1/books/files/{fileId}/download` | `/v1/books/{id}/download` | Acquisition link limited to open EPUB MIME types |
| Annotations | Through progression/metadata layer | Via Kobo/session-derived paths | Dedicated annotation client | Annotation repository and delta reconciliation | Not part of OPDS; kosync handles positional alignment only |
| Position sync | R2 progression and position endpoints | Percentage-only Kobo protocol | Exact CFIs with EPUB binding | Cursor-backed append-only op log | None in OPDS; kosync derives position from anchor or percentage |
| Status sync | Partial metadata-driven support | Percentage/status carried through Kobo | Explicit status PATCH | Most metadata and per-book state | No catalog means no server-held status |
| Upload | Not implemented | Not implemented | Uploading session-based multipart | Watch-folder POST with adoption | Not possible |
| Delete | Hidden by design | Web UI form through session | Whole-book deletion | Folder-scoped REST delete | Not possible |
| Series extras | Series detail endpoint | Partly from catalog metadata | Limited | Separate series client | Occasional `SERIES:` marker in content |
| Settings backup | Not possible | Not possible | Not implemented | Scoped key/value pairs | Not possible |

The `LibraryViewModel` exposes derived UI flags such as `canDownload`, `canDeleteFromServer`, `serverDeletesWholeBook`, `canUploadToServer`, and `canForgetServerReading` based on this capability matrix. The model also keeps a `serverDeleteNeedsReconnect` flag because capability discovery is performed at connect time; granting delete capability later in a server's web UI does not retroactively refresh that cached view of permissions until the account reconnects.

**Section sources**
- [LibraryViewModel.kt:1-320](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/LibraryViewModel.kt#L1-L320)
- [RemoteRouter.kt:1-183](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteRouter.kt#L1-L183)
- [REMOTE_ROUTER_DELETES_AND_UPLOADERS]("see router registration maps")

## Connection and Catalog Walk Examples

### Connecting to a calibre-web endpoint

```mermaid
sequenceDiagram
    participant Reader as "Reader"
    participant Setup as "CalibreSetupClient"
    participant Session as "CalibreWebSession"
    participant Server as "calibre-web"

    Reader->>Setup: rawUrl + username + password
    Setup->>Server: GET /opds
    Server-->>Setup: Atom feed or login/HTML page
    alt Non-feed response
        Setup-->>Reader: WrongServer or BadCredentials
    else Real feed
        Setup->>Server: Range request against first acquisition link
        Server-->>Setup: 200, 401, or 403
        Setup->>Session: logIn(baseUrl, username, password)
        Session->>Server: Browser-style login
        Server-->>Session: Session cookie
        Setup->>Server: GET /me
        Server-->>Setup: Profile page
        Setup->>Server: GET /kobo_auth/generate_auth_token/{userId}
        Server-->>Setup: Kobo token
        Setup-->>Reader: Connected, canDownload, koboToken
    end
```

**Diagram sources**
- [CalibreSetupClient.kt:1-198](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreSetupClient.kt#L1-L198)
- [CalibreCatalogClient.kt:1-102](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreCatalogClient.kt#L1-L102)

Validation failures include an invalid base URL, a URL that cannot be normalised, a non-OPDS 200 response, or a credential refusal answered directly as 401. The Kobo token provisioning is intentionally forgiving: a missing route is logged and sync is left disabled rather than aborting catalog discovery.

### Connecting to a custom OPDS URL

The reader enters the server root, not a `/books` path. Two independent addresses may be recorded:

1. **OPDS catalog root** — fed into `OpdsSetupClient`, which parses the root as `<feed>` and walks navigation.
2. **KOReader sync address** — a separate pairing that stores its own credentials.

If both are supplied, the account behaves as a conventional catalogue plus sync connection. If only one is supplied, the remaining side still works. The setup client checks each address independently and returns only the outcome tied to the address that succeeded. What is saved as `baseUrl` is the URL that answered, which is important when a canonical root redirects once and a signed credential must continue signing the same origin.

```mermaid
flowchart TD
    Input(["OPDS root + optional username/password"]) --> Normalize["RemoteUrl.normaliseBase(keepQuery = true, keepTrailingSlash = true)"]
    Normalize --> Valid{"Valid scheme and authority?"}
    Valid -->|No| Failure["WrongServer"]
    Valid -->|Yes| TryFirst["Try base URL exactly as typed"]
    TryFirst --> Result{"Parseable Atom <feed>?"}
    Result -->|Yes| Done(["ServerCapabilities with hasBooks and displayName"])
    Result -->|No and 200 response| TryFlipped["Flip trailing slash and try once"]
    TryFlipped --> FlippedFeed{"Parseable?"}
    FlippedFeed -->|Yes| Done
    FlippedFeed -->|No| Failure
    TryFirst --> Refused{"401 or 403?"}
    Refused --> Anonymous{"Anonymous credentials?"}
    Anonymous -->|Yes| SignInRequired["SignInRequired"]
    Anonymous -->|No| BadCredentials["BadCredentials"]
```

**Diagram sources**
- [OpdsSetupClient.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsSetupClient.kt#L1-L200)

### Scanning a partial catalog

A custom OPDS catalog larger than the budget does not fail the library. Instead, `OpdsCatalogClient.allBooks()` records `complete = false` and keeps whatever it successfully downloaded. `CatalogStatus.Partial` documents that nothing went wrong; it advises narrowing the entry point to a smaller shelf rather than retrying, since the same root will walk the same pages again. A feed that points back at itself, an unresolvable link, a federation hop outside the catalog origin rule, a depth limit, or a failed non-root page is all treated consistently as incomplete rather than deleting the already-seen books.

**Section sources**
- [OpdsCatalogClient.kt:1-260](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsCatalogClient.kt#L1-L260)
- [RemoteCatalogRepository.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteCatalogRepository.kt#L1-L200)

## Dependency Analysis

```mermaid
classDiagram
    class ServerSetup {
        <<interface>>
        +connect(url, credentials, allowHttp) SetupResult
        +reconnect(url, credentials, allowHttp, prior) SetupResult
    }
    class ServerCapabilities {
        +String baseUrl
        +boolean canDownload
        +String accountId
        +String displayName
        +boolean canUpload
        +boolean canDelete
    }
    class CatalogSource {
        <<interface>>
        +allBooks(baseUrl, credentials, onPage) CatalogWalk
        +search(baseUrl, credentials, query) List~RemoteBook~
    }
    class FileSource {
        <<interface>>
        +open(remoteBook) InputStream
    }
    class PositionSync {
        <<interface>>
        +syncAll(snapshot) SyncOutcome
        +syncBook(bookUrl) SyncOutcome
    }
    class RemoteRouter {
        +catalogFor(kind) CatalogSource
        +filesFor(kind) FileSource
        +positionSync() PositionSync
    }
    class RemoteCatalogRepository {
        +refresh() CatalogRefresh
        +status CatalogStatus
    }
    class LibraryViewModel {
        +catalogStatus CatalogStatus
        +canDownload boolean
        +canUploadToServer boolean
    }

    RemoteRouter --> ServerSetup : "uses once during connect"
    RemoteRouter --> CatalogSource : "route by ServerKind"
    RemoteRouter --> FileSource : "route by ServerKind"
    RemoteRouter --> PositionSync : "route by ServerKind"
    RemoteCatalogRepository --> RemoteRouter : "delegates provider lookup"
    LibraryViewModel --> RemoteCatalogRepository : "reads refresh and status"
    LibraryViewModel --> RemoteRouter : "queries capability-derived flags"
```

**Diagram sources**
- [RemoteRouter.kt:1-183](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteRouter.kt#L1-L183)
- [RemoteCatalogRepository.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteCatalogRepository.kt#L1-L200)
- [AppContainer.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L1-L200)

Coupling is concentrated in two places:

- `AppContainer` registers each provider under its `ServerKind`.
- `RemoteRouter` dispatches the current connection's `kind` to the corresponding implementation.

`LibraryViewModel` owns UI-facing derivation: combining library state, catalog status, download progress, upload held books, upload refusals, series rename notifications, and deletion warnings. It does not parse provider JSON. Similarly, `RemoteCatalogRepository` owns durability: one server row at a time, credential isolation during a concurrent sign-in, and a retry lock so refreshing does not fan out duplicate network walks.

There is no circular dependency between the router and the individual catalog clients. A provider knows its network layer, URL helper, and parser; it does not know about `LibraryViewModel`, `Book`, or `CatalogStatus`. The boundary is crossed only through the `remote/*` contract types produced by `toRemote(...)` helpers in each catalog family.

**Section sources**
- [RemoteRouter.kt:1-183](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteRouter.kt#L1-L183)
- [RemoteCatalogRepository.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteCatalogRepository.kt#L1-L200)
- [AppContainer.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L1-L200)

## Performance Considerations

Catalog scanning is the heaviest interaction with a provider. Liseur mitigates this in several ways:

- **Streaming pages to the UI:** `onPage` in `CalibreCatalogClient`, `KomgaCatalogClient`, and OPDS allows the shelf to render earlier pages without waiting for the last one.
- **Finite OPDS traversal:** a visited set, a depth limit of four, and a request budget prevent infinite or excessively deep catalog trees.
- **Guarded iteration:** `MAX_PAGES` limits Komga and lisez-sync pages, and similar guards protect folder enumeration.
- **One refresh at a time:** `RemoteCatalogRepository.refresh()` holds a mutex around `refreshLocked()`, and `refreshDetached()` cooperates with the running task instead of starting another.
- **Offline and blocked-network short circuits:** a `CatalogStatus.Failed(SyncFailure.Offline)` or `SyncFailure.LocalNetworkBlocked` is set before any slow request, avoiding fifteen-second spinners behind firewall rules.
- **Selective detail retrieval:** Komga returns reading progress during the catalogue walk, removing the need for one request per book before the following sync pass.
- **Bounded parallelism for cheap federation expansion:** Gutenberg-style nested feeds are read with a fixed semaphore rather than unlimited parallel tasks.

Downloads themselves are delegated to workers and streams associated with each provider's file source. Position and annotation deltas are cursor-based rather than full snapshots, and lisez-sync derives operation and session IDs so retries are idempotent.

[No sources needed since this section summarizes performance characteristics already cited above]

## Troubleshooting Guide

| Symptom | Likely cause | Where to look |
|---------|--------------|---------------|
| Capability detection fails immediately | Invalid base URL, unsupported credential type, or non-capability endpoint | `KomgaSetupClient.probe(...)`, `CalibreSetupClient.fetchCatalog(...)`, `BookOrbitSetupClient.probeOne(...)`, `OpdsSetupClient.probe(...)`, `LisezSyncServerSetup.introspect()` |
| Server says "no answer" | Closed port, TLS mismatch, firewall, DNS failure, or genuinely unreachable host | `IOException` handlers in every setup client; `SetupFailure.Unreachable.httpMayWork` distinguishes likely transport problems |
| Authentication errors shown instead of connectivity errors | HTTP 401/403 detected while a feed or capability endpoint parsed | `CalibreSetupClient.fetchCatalog`, `OpdsSetupClient.refusal(...)`, `KomgaSetupClient.komgaSetupFailure()` |
| OPDS connection says wrong server | Response is well-formed HTML, XML, or another 2xx, but not an OPDS `<feed>` | `OpdsSetupClient.probe`, `SAXException` branch |
| Library shows fewer books than on the server | Budget, depth limit, self-referencing feed, or federation refusal stopped the walk early | `OpdsCatalogClient.allBooks(...)`, `KomgaCatalogClient.MAX_PAGES`, `CatalogStatus.Partial` |
| Download fails despite successful browse | Role or permission missing, DRM, missing EPUB selection, or authentication revoked | Komga `FILE_DOWNLOAD` role in `/users/me`; calibre download-range probe; BookOrbit `library_download` |
| Position sync unavailable on calibre-web | Kobo token provisioning failed after login | `CalibreSetupClient.provisionKoboToken(...)` and the surrounding catch-return-to-disabled-default |
| Custom OPDS catalog disappears after reload | Credential now signs a different origin, or saved root differs from the host answering redirects | `OpdsSetupClient` stores the URL that answered; OPDS origin checks reject silently changing signer hosts |
| Overlapping logical books create duplicates | Multiple provider accounts expose the same title | Check `book.url` prefixes: `komga:`, `calibre:`, `custom:`, `bookorbit:`, `local:` |
| Cross-device reading-state merges into the wrong work | Low-confidence match, rejected alias, or changed file | `WorkAlias.confirmed`, `WorkAlias.confidence`, `WorkAmbiguity.work_ids`, `edition_sha` |
| Delete button disappears after granting permission | Permissions were detected at connection time | `LibraryViewModel.serverDeleteNeedsReconnect` logic and capability flags derived from `ServerCapabilities` |

Recommended diagnosis order:

1. Verify the base URL is reachable as typed.
2. Confirm the response body matches the expected capability document, not just the HTTP status.
3. Confirm credentials answer the right endpoint.
4. Inspect `CatalogStatus` instead of assuming a silent empty library.
5. For large OPDS catalogs, prefer a narrower shelf URL so the walk completes rather than stopping at its budget.
6. For repeat failures of an apparently healthy server, remember that `Partial` is not a failure and a retry will repeat the same bound.

**Section sources**
- [RemoteCatalogRepository.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteCatalogRepository.kt#L1-L200)
- [OpdsSetupClient.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsSetupClient.kt#L1-L200)
- [CalibreSetupClient.kt:1-198](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreSetupClient.kt#L1-L198)
- [KomgaSetupClient.kt:1-179](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaSetupClient.kt#L1-L179)
- [OpdsCatalogClient.kt:1-260](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsCatalogClient.kt#L1-L260)

## Conclusion

Liseur's provider layer achieves uniform library presentation by isolating five very different protocols behind seven shared contracts: capability detection, catalog enumeration, file access, reading-state exchange, and optional mutations such as upload and deletion. `ServerSetup.connect()` answers a narrowly scoped compatibility question and surfaces rich failure categories so the UI can guide a reader to the right fix. `CatalogSource.allBooks()` returns streaming pages plus a completeness flag so the library can be partially scanned safely. `RemoteRouter` and `RemoteCatalogRepository` centralize configuration, routing, and durability without pushing protocol details into `LibraryViewModel`.

The result is that a broken OPDS feed, an unreachable Komga server, or a BookOrbit account that lost a role degrades quietly: capability-gated buttons disappear, a failed capability is separated from a missing book, and a large catalog is reported as partially walked rather than deleted. Cross-provider identity remains stable because each local book record carries its provider prefix, and cross-device identity is anchored by `WorkIdentity` fingerprints, aliases, ambiguity records, and confirmation discipline. Any new provider needs only a capable `ServerSetup`, matching `CatalogSource`/`FileSource` implementations, and the appropriate registration entries inside `AppContainer`.