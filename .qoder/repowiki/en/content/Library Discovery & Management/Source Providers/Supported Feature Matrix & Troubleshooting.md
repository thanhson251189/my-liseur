# Supported Feature Matrix & Troubleshooting

<cite>
**Referenced Files in This Document**
- [RemoteSources.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteSources.kt)
- [ServerSetup interface / ServerCapabilities](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteSources.kt#L260-L379)
- [KomgaSetupClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaSetupClient.kt)
- [BookOrbitSetupClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitSetupClient.kt)
- [CalibreSetupClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreSetupClient.kt)
- [OpdsSetupClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsSetupClient.kt)
- [LiseurSyncServerSetup.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncServerSetup.kt)
- [AppContainer.kt](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt)
- [WorkIdentifiers.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/WorkIdentifiers.kt)
- [BookOrbitScope.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitScope.kt)
- [OpdsCatalogClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsCatalogClient.kt)
- [KomgaCatalogClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaCatalogClient.kt)
- [CalibreCatalogClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreCatalogClient.kt)
- [BookOrbitCatalogClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitCatalogClient.kt)
- [LiseurSyncCatalogClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncCatalogClient.kt)
- [KOMGA_PROGRESSION](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaProgressionClient.kt)
- [KoboSyncRepository.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/KoboSyncRepository.kt)
- [BookOrbitPositionSync.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitPositionSync.kt)
- [LiseurSyncPositionSync.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncPositionSync.kt)
- [KosyncPositionSync.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncPositionSync.kt)
- [SERVER_CAPABILITIES.md](file://docs/SERVER_CAPABILITIES.md)
</cite>

## Table of Contents

1. [Introduction](#introduction)
2. [Project Structure](#project-structure)
3. [Supported Capability Matrix](#supported-capability-matrix)
4. [Architecture Overview](#architecture-overview)
5. [Detailed Component Analysis](#detailed-component-analysis)
6. [Dependency Analysis](#dependency-analysis)
7. [Performance Considerations](#performance-considerations)
8. [Troubleshooting Guide](#troubleshooting-guide)
9. [Conclusion](#conclusion)

## Introduction

This document compares the five supported server providers used by Liseur — **Komga**, **calibre-web**, **BookOrbit**, **liseur-sync**, and the generic **Custom (OPDS)** connection — against a fixed set of capabilities. It explains which provider class implements each capability, why gaps exist, how an unsupported operation degrades into a safe no-op or a visible denial, and what keeps book identity stable when the same physical EPUB is served by different servers.

The capability matrix is the central reference. Every row below corresponds to a single `ServerSetup` implementation that answers "is this real, and what may this account do?" The table then distributes the remaining features across catalog, file, and progress clients for each server kind.

## Project Structure

Provider code lives under `app/src/main/kotlin/com/chmouel/liseur/` and groups by server family:

- `data/remote/` — the shared contract: `ServerSetup`, `ServerCapabilities`, `ServerDeleteResult`, `ServerUploadResult`, `BookDeleter`, and `PriorConnection`.
- `data/komga/`, `data/calibre/`, `data/bookorbit/`, `data/opds/`, `data/liseursync/` — per-server implementations of setup, catalog, file, delete, upload, and position sync.
- `domain/WorkIdentifiers.kt` — the cross-provider identity vocabulary (`sha256`, `partial-md5`, `source`, `dc`, `ta`).
- `data/bookorbit/BookOrbitScope.kt` — stable naming for BookOrbit's per-installation ids.
- `AppContainer.kt` — wiring of deleters and uploaders to `ServerKind`.

```mermaid
graph TB
    subgraph "Shared contract"
        RS["RemoteSources<br/>ServerSetup / ServerCapabilities"]
    end

    subgraph "Setup probes"
        KC["KomgaSetupClient"]
        BC["BookOrbitSetupClient"]
        CsC["CalibreSetupClient"]
        OC["OpdsSetupClient"]
        LS["LiseurSyncServerSetup"]
    end

    subgraph "Catalog clients"
        KCC["KomgaCatalogClient"]
        CCC["CalibreCatalogClient"]
        BOC["BookOrbitCatalogClient"]
        LSC["LiseurSyncCatalogClient"]
        OPC["OpdsCatalogClient"]
    end

    subgraph "File sources"
        KFS["KomgaFileSource"]
        CFS["CalibreFileSource"]
        BOFS["BookOrBitFileSource"]
        LFS["LiseurSyncFileSource"]
        OPS["OpdsFileSource"]
    end

    subgraph "Position sync"
        KPC["KomgaProgressionClient"]
        KSR["KoboSyncRepository"]
        BOPS["BookOrbitPositionSync"]
        LPS["LiseurSyncPositionSync"]
        KP["KosyncPositionSync"]
    end

    KC --> KCC
    BC --> BOC
    CsC --> CCC
    OC --> OPC
    LS --> LSC

    KCC --> KFS
    CCC --> CFS
    BOC --> BOFS
    LSC --> LFS
    OPC --> OPS

    KPC -. "via KomgaSyncRepository" .-> KSR
    KPC --> KFS
    BOPS --> BOFS
```

**Diagram sources**
- [RemoteSources.kt:260-379](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteSources.kt#L260-L379)
- [KomgaSetupClient.kt:28-179](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaSetupClient.kt#L28-L179)
- [AppContainer.kt:1106-1131](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L1106-L1131)

**Section sources**
- [RemoteSources.kt:260-379](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteSources.kt#L260-L379)
- [AppContainer.kt:1106-1131](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L1106-L1131)

## Supported Capability Matrix

| Capability | Komga | calibre-web | BookOrbit | liseur-sync | Custom (OPDS) | Implementing classes |
|---|---|---|---|---|---|---|
| Catalog browse | Implemented | Implemented | Implemented | Implemented | Implemented | `KomgaCatalogClient`, `CalibreCatalogClient`, `BookOrbitCatalogClient`, `LiseurSyncCatalogClient`, `OpdsCatalogClient` |
| Search | Implemented | Implemented | Client implemented; library uses local shelf | Implemented | Local only (`search()` returns empty list) | `KomgaCatalogClient.search()`, `CalibreCatalogClient.search()`, `BookOrbitCatalogClient.search()`, `LiseurSyncCatalogClient.search()`, `OpdsCatalogClient.search()` |
| File download | Implemented | Implemented | Implemented | Implemented | Implemented (DRM-free EPUB only) | `KomgaFileSource`, `CalibreFileSource`, `BookOrBitFileSource`, `LiseurSyncFileSource`, `OpdsFileSource` |
| Position sync | Full Readium locators | Percentage only | Exact CFIs | Full Readium locators | KOReader kosync (exact when anchored), else percentage | `KomgaProgressionClient` via `KomgaSyncRepository`, `KoboSyncRepository`, `BookOrbitPositionSync`, `LiseurSyncPositionSync`, `KosyncPositionSync` |
| Book upload | Not possible (filesystem-first design) | Not feasible (web UI form) | Implemented | Implemented | Not possible | `BookOrbitUploadClient`, `LiseurSyncUploadClient` |
| Book delete | Not possible | Implemented via web session | Implemented (whole book) | Implemented (per-folder permission) | Not possible | `CalibreDeleteClient` / `CalibreBookDeleter`, `BookOrbitDeleteClient`, `LiseurSyncDeleteClient` |
| Series claims | N/A | N/A | N/A | Implemented | N/A | `LiseurSyncSeriesClaimClient` |
| Settings backup | Not possible | Not possible | Not implemented | Implemented | Not possible | `LiseurSyncSettings` |
| Book details richness | Partial | Partial | Partial | Most | Feed-dependent | Catalog parsers + metadata routes per provider |

### What "book details" means here

Book details are what the catalog adds to the details screen on top of what the downloaded file itself reports:

- **Komga**: description, release date, tags, ISBN, contributors with roles.
- **calibre-web**: description, publisher, date, language, tags, and the book id.
- **BookOrbit**: language, publisher, and ISBN-13.
- **liseur-sync**: subtitle, description, publisher, date, contributors with roles, subjects, languages, and identifiers.
- **Custom (OPDS)**: summary or content, plus publisher, date, language, categories and identifiers when the feed carries them.

For position-sync parity with Kindle Whispersync by behaviour, see ADR 0023.

**Section sources**
- [SERVER_CAPABILITIES.md:1-200](file://docs/SERVER_CAPABILITIES.md#L1-L200)

## Architecture Overview

Capability detection is unified through one interface. Each provider implements `ServerSetup.connect(rawUrl, credentials, allowHttp)` and optionally `reconnect(...)` so that reconnects can re-use a stored device identifier or refresh token. The probe returns either `SetupResult.Success(ServerCapabilities)` or `SetupResult.Failure(SetupFailure)`.

The key fields of `ServerCapabilities` that gate behaviour are `baseUrl`, `canDownload`, `accountId`, `displayName`, `koboToken`, `liseurToken`, `canManageLibrary`, `canUpload`, `canDelete`, `canReadInsights`, `canAdmin`, and `hasBooks`. Only when the success path writes an account row does the connection become live — so a failed probe cannot disturb an existing account.

```mermaid
sequenceDiagram
    participant User as "User"
    participant Setup as "ServerSetup.connect()"
    participant Http as "Provider HTTP layer"
    participant DB as "Account row"

    User->>Setup: connect(url, credentials, allowHttp)
    Setup->>Setup: validate URL and credential shape
    Setup->>Http: GET /api/v2/users/me   (Komga)
    alt Answer arrives
        Http-->>Setup: JSON with roles
        Setup->>Setup: map roles -> ServerCapabilities
        Setup->>DB: write account row with flags
    else No answer or bad JSON
        Http-->>Setup: IOException / malformed
        Setup-->>User: SetupFailure.Unreachable / WrongServer / BadCredentials
    end
```

**Diagram sources**
- [KomgaSetupClient.kt:52-179](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaSetupClient.kt#L52-L179)
- [RemoteSources.kt:292-330](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteSources.kt#L292-L330)

## Detailed Component Analysis

### Setup and Capability Probes

Each probe answers two questions at connection time: *"Is this really the server I said it was?"* and *"What can my account do?".*

| Provider | Probe endpoint(s) | Capability decision |
|---|---|---|
| Komga | `GET /api/v2/users/me` | `FILE_DOWNLOAD` role grants `canDownload`; `canUpload` is never true |
| BookOrbit | Login response, then `GET /api/v1/auth/me` after renewing a session | Maps `permissions` (or `*`) onto download/upload/delete/metadata-editing capabilities |
| calibre-web | `GET /opds` for the feed, then a range request against a book download link | Flags download rights and provisions a Kobo sync token |
| OPDS (Custom) | Root Atom `<feed>` | Parses must be XML/Atom; `canDownload = true` even if the root lists only shelves |
| liseur-sync | `GET /v1/token` | Scopes drive `canDownload`, `canManageLibrary`, `canUpload`, `canDelete`, `canReadInsights`, `canAdmin` |

Two behavioural notes apply to all probes:

1. **HTTPS first, HTTP second.** Every provider tries HTTPS, and only falls back to plain HTTP when nothing answered at all and `allowHttp` is true. This prevents quietly downgrading a saved account because of a transient outage.
2. **Bad credentials outrun other candidates.** A rejected key, a throttle, or an unreachable host is reported immediately rather than tried down alternative paths, because alternative candidates usually name the same host.

**Section sources**
- [KomgaSetupClient.kt:52-179](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaSetupClient.kt#L52-L179)
- [BookOrbitSetupClient.kt:40-200](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitSetupClient.kt#L40-L200)
- [CalibreSetupClient.kt:22-198](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreSetupClient.kt#L22-L198)
- [OpdsSetupClient.kt:36-200](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsSetupClient.kt#L36-L200)
- [LiseurSyncServerSetup.kt:60-180](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncServerSetup.kt#L60-L180)

#### Why a broken provider degrades individually

Because each provider owns its own `ServerSetup`, an unreachable Komga server does not prevent connecting a Working calibre instance, and vice versa. The failure is isolated to the affected account row, and the library continues to show books from accounts that connected successfully.

The Custom connection is a special case: it holds **two** addresses (OPDS catalog root and KOReader sync address), each probed independently, returning a `CustomSetupResult` where either half may fail. Whatever form field succeeds is persisted; leaving the sync address blank removes a pairing left by a previous server. See [RemoteSources.kt:260-280](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteSources.kt#L260-L280).

```mermaid
flowchart TD
    Start(["connect(rawUrl, credentials, allowHttp)"]) --> Kind{"Which ServerKind?"}
    Kind -->|Komga| KProbe["GET /api/v2/users/me"]
    Kind -->|calibre-web| CProbe["GET /opds"]
    Kind -->|BookOrbit| BOProbe["Login, then auth/me"]
    Kind -->|OPDS| OProbe["Parse root as Atom feed"]
    Kind -->|liseur-sync| LSProbe["GET /v1/token"]
    KProbe --> Ok{"OK and has roles?"}
    CProbe --> Ok2{"Is it a valid feed?"}
    BOProbe --> Ok3{"IsBookOrbit(user)?"}
    OProbe --> Ok4{"SAX parses as feed?"}
    LSProbe --> Ok5{"scopes contain sync?"}
    Ok -->|Yes| Cap["Build ServerCapabilities"]
    Ok2 -->|Yes| Cap
    Ok3 -->|Yes| Cap
    Ok4 -->|Yes| Cap
    Ok5 -->|Yes| Cap
    Ok -->|No| Fail["SetupFailure.WrongServer"]
    Ok2 -->|No| Fail2["SetupFailure.WrongServer"]
    Ok3 -->|No| Fail3["SetupFailure.WrongServer"]
    Ok4 -->|No| Fail4["SetupFailure.WrongServer"]
    Ok5 -->|No| Insuf["InsufficientScopes"]
```

**Diagram sources**
- [KomgaSetupClient.kt:100-145](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaSetupClient.kt#L100-L145)
- [OpdsSetupClient.kt:140-190](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsSetupClient.kt#L140-L190)
- [LiseurSyncServerSetup.kt:140-180](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncServerSetup.kt#L140-L180)

#### How duplicate catalog exposure is resolved

OPDS entry ids are opaque and unique only within their own feed. If two Custom servers both issue `id = 1`, they must not collide. The solution is that a book carries the catalog that issued it:

- For OPDS, `books.url` becomes `custom:{fingerprint}:{entry-id}`, where the fingerprint derives from the catalog's origin and path.
- For BookOrbit, the bare server-assigned integer is prefixed with a short SHA-256 digest of the canonical base address and the account id, producing `[a-z0-9_]` characters suitable for filenames. Two devices browsing the same catalogue agree before any file is downloaded; two people sharing one installation are separated by account.

See [BookOrbitScope.kt:1-97](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitScope.kt#L1-L97) and [OpdsSetupClient.kt:140-200](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsSetupClient.kt#L140-L200).

### Cross-Provider Identity Stability

Identity resolution happens in two places.

**`WorkIdentifiers`** builds a ranked list from strongest to weakest:

1. `sha256` of the full file fingerprint.
2. `partial-md5` of the partial fingerprint.
3. `source` — the catalog server's own id (`komga:<id>`, `calibre:<uuid>`).
4. `dc` — the EPUB's own `dc:identifier` (ISBN, UUID, calibre id).
5. `ta` — normalised title and author, with accents, punctuation and repeated spaces stripped.

The server resolves in exactly this order and registers every identifier it was given against whichever one matched. This is how a re-encoded copy and the original end up known as the same book, so it is always worth sending all of them rather than only the strongest. The title-author value is deliberately dull because two clients that spell it differently will never agree.

**`BookOrbitScope.remoteId(baseUrl, accountId, bookId)`** produces the stable string written into `books.remote_uuid` and behind `ServerKind.remoteUrl` into `books.url`. Because BookOrbit numbers books per installation starting at one, the prefix makes a bare id safe.

```mermaid
classDiagram
    class WorkIdentifier {
        +string kind
        +string value
    }
    class WorkIdentifiers {
        +of(fingerprint, sourceId, dcIdentifier, title, author) List~WorkIdentifier~
        +titleAuthor(title, author) String?
        +dcFrom(storedWorkId, title, author) String?
    }
    class BookOrbitScope {
        +fingerprint(baseUrl, accountId) String
        +remoteId(baseUrl, accountId, bookId) String
        +canonicalBase(baseUrl) String
        +sameServer(first, second) Boolean
    }
    WorkIdentifiers --> WorkIdentifier : "produces"
    BookOrbitScope ..> WorkIdentifier : "stable names mirror the same ordering"
```

**Diagram sources**
- [WorkIdentifiers.kt:1-108](file://app/src/main/kotlin/com/chmouel/liseur/domain/WorkIdentifiers.kt#L1-L108)
- [BookOrbitScope.kt:1-97](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitScope.kt#L1-L97)

**Section sources**
- [WorkIdentifiers.kt:1-108](file://app/src/main/kotlin/com/chmouel/liseur/domain/WorkIdentifiers.kt#L1-L108)
- [BookOrbitScope.kt:1-97](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitScope.kt#L1-L97)

### Catalog Clients

All catalog clients implement `CatalogSource`, exposing `browseSection(...)` and `search(...)`:

| Client | Browse strategy | Search | Notes |
|---|---|---|---|
| `KomgaCatalogClient` | `POST /api/v1/books/list` paginated, server-side filter to READY EPUBs | Full-text via the same route with query | Filtered at the server |
| `CalibreCatalogClient` | `/opds/books/letter/00` with `next` pagination | `/opds/search?query=` | Uses the acquired download href with a derived fallback |
| `BookOrbitCatalogClient` | `POST /api/v1/books/query`, pages of up to 200, scoped to the account libraries | Same endpoint with `q` | Skips anything with no EPUB file |
| `LiseurSyncCatalogClient` | Paginated REST API | REST API | Full text over the lirezr-sync protocol |
| `OpdsCatalogClient` | Breadth-first walk from the root, following navigation entries and `next` chains | Returns empty list | Budget of 400 requests, depth limit of 4, visited set; a bound stop reports `complete = false` |

The OPDS client intentionally leaves search unimplemented because OpenSearch description documents are advertised per server at unpredictable paths. Instead, the library searches locally over the entire catalog that was walked into the database during refresh.

**Section sources**
- [OpdsCatalogClient.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsCatalogClient.kt#L1-L120)
- [OpdsCatalogClient.kt:227-237](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsCatalogClient.kt#L227-L237)
- [SERVER_CAPABILITIES.md:1-200](file://docs/SERVER_CAPABILITIES.md#L1-L200)

### File Sources

File sources expose a `download(book, ...)` style contract. Their behaviour diverges where the underlying network cannot guarantee continuation:

| Source | Transfer characteristic | Failure behaviour |
|---|---|---|
| `KomgaFileSource` | Range-capable server-side download | Interrupted transfer resumes |
| `CalibreFileSource` | Stored `downloadHref` with derived fallback | Range resume where supported |
| `BookOrBitFileSource` | No range support | Interrupted transfer restarts from zero |
| `LiseurSyncFileSource` | Standard HTTP download | Standard retry |
| `OpdsFileSource` | DRMs checked per entry; only `application/epub+zip`, `application/x-kobo-epub+zip`, or links declaring no type | DRM/buy/borrow/sample/subscribe entries listed without a download button rather than dropped |

**Section sources**
- [SERVER_CAPABILITIES.md:1-200](file://docs/SERVER_CAPABILITIES.md#L1-L200)

### Position Sync

Position sync is implemented across five paths, each with different precision:

| Path | Precision | Direction | Implementation |
|---|---|---|---|
| `KomgaProgressionClient` | Full Readium locators | Bidirectional | Via `KomgaSyncRepository`; uses shared `reconcileReadingState` |
| `KoboSyncRepository` | Percentages only | Bidirectional | Via `KoboClient`; shares `reconcileReadingState` |
| `BookOrbitPositionSync` | Exact CFIs | Both directions | Retains exact CFIs and selected-file identity; `syncAbility = EXACT` |
| `LiseurSyncPositionSync` | Full Readium locators | Append-only op log | Cursor-based, cursor advances inside the transaction it covers, retry-safe |
| `KosyncPositionSync` | Exact CRe XPath when anchored, otherwise percentage | Matches on file hash | Paired alongside the OPDS connection |

The `KosyncPositionSync` pairing requires both an OPDS catalog address and a kosync address; with no OPDS address the pairing still covers books already on the device.

**Section sources**
- [KomgaProgressionClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaProgressionClient.kt)
- [KoboSyncRepository.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/KoboSyncRepository.kt)
- [BookOrbitPositionSync.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitPositionSync.kt)
- [LiseurSyncPositionSync.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncPositionSync.kt)
- [KosyncPositionSync.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncPositionSync.kt)
- [SERVER_CAPABILITIES.md:1-200](file://docs/SERVER_CAPABILITIES.md#L1-L200)

### Upload and Delete Wiring

Upload and delete are not part of the `ServerSetup` contract; they are registered in `AppContainer.uploaders` and `AppContainer.deleters` keyed by `ServerKind`. An empty entry means the action is hidden rather than offered and failing at runtime.

| `ServerKind` | Deleter | Uploader |
|---|---|---|
| `CALIBRE` | `CalibreDeleteClient` / `CalibreBookDeleter` | none |
| `BOOKORBIT` | `BookOrbitDeleteClient` | `BookOrBitUploadClient` |
| `LISEUR_SYNC` | `LiseurSyncDeleteClient` | `LiseurSyncUploadClient` |
| `KOMGA`, `OPDS` | none | none |

`BookOrbitDeleteClient.delete()` deletes the whole book on the server — every format, the cover, and every reader's progress — and the confirmation dialog says so explicitly. Per-file deletion is not used. `LiseurSyncDeleteClient` applies only to books in folders marked as accepting uploads.

**Section sources**
- [AppContainer.kt:1106-1131](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L1106-L1131)
- [RemoteSources.kt:331-379](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteSources.kt#L331-L379)

## Dependency Analysis

```mermaid
graph LR
    ServerSetup --> KomgaSetupClient
    ServerSetup --> BookOrbitSetupClient
    ServerSetup --> CalibreSetupClient
    ServerSetup --> OpdsSetupClient
    ServerSetup --> LiseurSyncServerSetup

    ServerCapabilities --> KomgaSetupClient
    ServerCapabilities --> BookOrbitSetupClient
    ServerCapabilities --> CalibreSetupClient
    ServerCapabilities --> OpdsSetupClient
    ServerCapabilities --> LiseurSyncServerSetup

    CatalogSource --> KomgaCatalogClient
    CatalogSource --> CalibreCatalogClient
    CatalogSource --> BookOrBitCatalogClient
    CatalogSource --> LiseurSyncCatalogClient
    CatalogSource --> OpdsCatalogClient

    BookDeleter --> CalibreDeleteClient
    BookDeleter --> BookOrbitDeleteClient
    BookDeleter --> LiseurSyncDeleteClient

    WorkIdentifiers --> KosyncPositionSync
    BookOrbitScope --> BookOrbitPositionSync
    BookOrbitScope --> OpdsCatalogClient
```

**Diagram sources**
- [RemoteSources.kt:260-379](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteSources.kt#L260-L379)
- [AppContainer.kt:1106-1131](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L1106-L1131)
- [WorkIdentifiers.kt:1-108](file://app/src/main/kotlin/com/chmouel/liseur/domain/WorkIdentifiers.kt#L1-L108)
- [BookOrbitScope.kt:1-97](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitScope.kt#L1-L97)

Key observations about coupling:

- **One interface, many probes.** Adding a sixth provider means adding one `ServerSetup` implementation and one entry in `AppContainer` for any uploader or deleter it supports — no changes to callers.
- **Capability-driven visibility.** Upload and delete rows are populated from `canUpload` and `canDelete` produced by the setup probe. Setting a flag higher than the server can honour would promise an action the caller expects; keeping them conservative keeps missing endpoints from surfacing as silent successes.
- **Identity is independent of transport.** `WorkIdentifiers` and `BookOrbitScope` depend only on byte digests and normalised addresses, so they survive catalog refreshes, server migrations, and library moves.

## Performance Considerations

- **OPDS walks are bounded.** `OpdsCatalogClient` limits the depth to 4 and total requests to 400, using a visited set to break cycles. A stopped walk reports `complete = false` so the library does not treat a truncation as proof that everything else was deleted.
- **Parallelism is gated.** OPDS book feeds are expanded through a semaphore of `BOOK_FEED_PARALLELISM` permits to avoid hammering the catalog while still reading Gutenberg-style per-book feeds efficiently.
- **Range versus restart.** `BookOrBitFileSource` lacks range support, so interrupted transfers restart. This matters mainly for large books on slow links — expect a full retransfer after a pause longer than the server allows.
- **Position sync cost.** `LiseurSyncPositionSync` appends to an ordered op log and advances a cursor inside the same transaction as the write it covers, making retries idempotent. `KosyncPositionSync` matches by exact CRe XPath first and only falls back to percentage matching, so anchor stability is the primary performance concern after content changes.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide

### Quick diagnostics checklist

Before filing an issue, collect these seven items:

1. **Which probe endpoint was last called?** Look for the log lines emitted by the setup probe you believe you are testing:
   - `Connected to Komga; downloads on/off` — `KomgaSetupClient`
   - `Connected to an OPDS catalog at <host>` — `OpdsSetupClient`
   - `That address did not answer with an OPDS feed` — `OpdsSetupClient`
   - `Position sync is not available on this server` — `CalibreSetupClient`

2. **Which capability flag prevented the operation?** Check `ServerCapabilities` values surfaced on the account screen or logged by the probe. A missing `canDownload` hides downloads entirely; a missing `canUpload` or `canDelete` hides those actions. Note that Komga's `canUpload` is deliberately never true.

3. **What does the failure value say?** Distinguish `WrongServer` (address or kind mismatch), `Unreachable` (nothing answered), `BadCredentials` (refused key/password), `RateLimited`, and `SignInRequired` (the server wants a sign-in page, but the root could also simply not be your catalog).

4. **Which server kind is active for the book that fails?** The library search is local for Custom servers; a search that seems to ignore the remote catalog is therefore expected, not a bug.

5. **Was the catalog index stale?** After a server change, force a full catalog refresh. OPDS `complete = false` means the walk was truncated by bounds — not that every other book disappeared.

6. **What are the download headers?** For calibre, a missing download right shows up as 401 or 403 on the range probe. Komga refuses a file download outright without the `FILE_DOWNLOAD` role, which is why that role is checked during setup rather than mid-download.

7. **Are there redirect hops involved?** For Custom connections, `OpdsSetupClient` stores the URL *that answered*, not the one typed, so a redirected root is not redirected again on every refresh. Verify the stored base URL matches the host you expect; the credential origin is the catalog origin, not any link target.

### Failed capability detection

If a provider appears "not detected":

- Confirm the address is the **root**, not a sub-path. For Custom, entering `/api/v1/opds` with Grimmory credentials is correct; for calibre-web, enter the server root.
- Confirm the credential shape matches the provider: Komga expects an API key (`RemoteCredentials.ApiKey`); calibre-web and liseur-sync expect Basic; BookOrbit accepts Basic at setup time but exchanges it for a bearer session.
- Remember that some probes return `WrongServer` for anything that is reachable but not the expected protocol — including a login page serving 200 HTML. OPDS sidesteps this by requiring SAX parsing of an `<feed>`.

### Unreachable servers

Unreachability surfaces as `SetupFailure.Unreachable`, optionally with `httpMayWork = true` when the same address answered on the other scheme. This signal tells the user whether trying plain HTTP might help. Never ignore it silently — an HTTPS-only catalog that briefly fails must not be quietly retried over cleartext.

### Stale catalog indexes

A catalog refresh that stops early reports `complete = false` rather than treating truncation as deletion evidence. If shelves seem frozen:

- Trigger another refresh rather than assuming removal.
- Verify the catalog's `next` chains actually resolve; a chain the scope refuses to follow also sets `complete = false`.
- Check the request budget. A catalog deeper than four levels or wider than 400 requests will stop early by design.

### Authentication and capability errors

- **`BadCredentials`** — wrong API key, password, or bearer token. Retry only after correcting the credential; the probe bails early on a bad credential so alternative candidate URLs are not asked repeatedly.
- **`RateLimited`** — usually a too-frequent sign-in attempt or Kobo-token generation rate limit. Wait and retry once.
- **`InsufficientScopes`** (lisezr-sync) — the token exists but lacks `sync`; mint a new token with the required scopes.

### Missing endpoints

When a newer server version drops or renames a route, the probe should return `WrongServer` or a specific capability denial rather than a raw exception. Log output near `AppContainer`'s uploader/deleter maps shows whether a provider was wired at all — an absent map entry is the usual cause of a hidden action.

### OPDS sign-in pages mistaken for catalogs

A sign-in page answering 200 with HTML would be accepted by a naive 200 check, which is why `OpdsSetupClient` requires XML/Atom parsing. If you see `That address did not answer with an OPDS feed`, the server answered but not with a feed — most often a login page or a landing page. Use `SignInRequired` or `BadCredentials` accordingly.

### Redirect misrouting

`OpdsSetupClient` explicitly refuses to store a redirect target when the credential is not anonymous: signing a later request with a stranger's origin would move the reader's password to a server they did not choose. The reader gets the one-address-away message instead. If you need the redirected address, type it directly.

### Non-EPUB acquisition entries

`OpdsFileSource` downloads only DRM-free EPUB — recognized as `application/epub+zip`, `application/x-kobo-epub+zip`, or a link that states no type. Entries of type `buy`, `borrow`, `sample`, and `subscribe` are **not** downloads; they are listed without a download button rather than dropping the book from the listing. If a book disappears, confirm the feed entry carries a usable acquisition link.

### koreader anchoring failures after content changes

`KosyncPositionSync` matches a stored exact anchor by CRe XPath first, falling back to percentage. After content changes, the XPath no longer matches and the percentage fallback may disagree between devices. Collect:

- The stored exact anchor and file hash at the moment of the first read-after-change.
- The percentage recorded for the same position.
- Whether the file itself changed (which would invalidate the hash entirely).

Send both values rather than only the fallback; the server prefers the stronger match.

### Partial sync results

A partial result usually means one side of a bidirectional sync won:

- **Komga**: uses full Readium locators and shares `reconcileReadingState` — expect consistent results unless one peer skipped reconciliation due to an earlier error.
- **Kobo**: percentages only, no full locators. A percentage-only result is the intended shape, not a loss of precision.
- **BookOrbit**: exact CFIs retained together with selected-file identity. If the binding promoted a different EPUB, the old binding still wins for existing readers.
- **lisezr-sync**: append-only op log. Because the cursor advances in the same transaction as the write, retries land as duplicates rather than creating second writes. A gap between cursor positions means some ops were never applied — inspect the server op log around the reported sequence number.

```mermaid
flowchart TD
    Symptom(["Unexpected result"]) --> Q1{"Did the setup probe succeed?"}
    Q1 -->|No| FixCred["Fix credentials or address"]
    Q1 -->|Yes| Q2{"Which capability flag is false?"}
    Q2 -->|canDownload| WarnUser["Tell the user downloads are disabled"]
    Q2 -->|canUpload| HideAction["Hide the upload action"]
    Q2 -->|canDelete| HideAction
    Q2 -->|none| Q3{"Is this a Custom server?"}
    Q3 -->|Yes| Q4{"Search vs browse"}
    Q4 -->|search| LocalOnly["Local search only; server search is unimplemented"]
    Q4 -->|browse| CheckWalk["Check catalog walk completeness and bounds"]
    Q3 -->|No| Q5{"Is sync partial?"}
    Q5 -->|Yes| InspectOps["Inspect op log around the last cursor position"]
    Q5 -->|No| FileIssue["Collect probe endpoint, capability flags, logs, and identity values"]
```

**Diagram sources**
- [RemoteSources.kt:260-379](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteSources.kt#L260-L379)
- [OpdsCatalogClient.kt:227-237](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsCatalogClient.kt#L227-L237)
- [LiseurSyncServerSetup.kt:140-180](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncServerSetup.kt#L140-L180)

### Logs to inspect before filing an issue

| Where to look | Meaning |
|---|---|
| `KomgaSetup` | Key validation and download-flag outcome |
| `CalibreSetup` | Feed discovery, download-right probing, and Kobo-token provisioning |
| `OpdsSetup` | Whether the root parsed as an OPDS feed and where it landed |
| `BookOrbit setup probe refused at <baseUrl>` | Which reason the probe received before the next candidate |
| `A book feed could not be read; leaving it as a folder` | Per-entry fetch failure during OPDS expansion |
| `Position sync is not available on this server` | Kobo token provision failed |
| `That address did not answer with an OPDS feed` | Non-feed 200 response (often a sign-in page) |

The most useful issue report includes the exact probe endpoint tested, the resulting `SetupFailure` value, which `ServerCapabilities` field was false, and the log lines above. Without the probe endpoint and capability flag, the failure surface is too broad to narrow reliably.

**Section sources**
- [KomgaSetupClient.kt:100-179](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaSetupClient.kt#L100-L179)
- [CalibreSetupClient.kt:140-198](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreSetupClient.kt#L140-L198)
- [OpdsSetupClient.kt:140-200](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsSetupClient.kt#L140-L200)
- [BookOrbitSetupClient.kt:140-200](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitSetupClient.kt#L140-L200)

## Conclusion

The five providers share one setup contract and a single capability model, which is what lets the app offer uniform library, download, and progress features while hiding server-specific gaps safely. Browse is the one universal feature; search and detail richness scale down along the axis of what the catalog advertises; download is guaranteed except for non-EPUB OPDS entries; position sync converges toward full Readium locators except for calibre's Kobo legacy (percentages only) and OPDS kosync (percentage fallback when anchors drift); upload and delete are opt-in features gated by explicit capability flags; and identity stays stable across providers through `WorkIdentifiers` and `BookOrbitScope`. When diagnosing problems, pinning the failed probe, the denied capability flag, and the relevant log line almost always narrows the issue faster than reproducing the server behaviour.