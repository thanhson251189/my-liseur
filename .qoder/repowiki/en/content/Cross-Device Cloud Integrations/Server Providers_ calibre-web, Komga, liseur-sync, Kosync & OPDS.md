# Server Providers: calibre-web, Komga, liseur-sync, Kosync & OPDS

<cite>
**Referenced Files in This Document **
- [ServerKind.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/ServerKind.kt)
- [RemoteOrigin.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteOrigin.kt)
- [RemoteServer.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/RemoteServer.kt)
- [NetworkAvailability.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/NetworkAvailability.kt)
- [LocalNetworkAccess.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/LocalNetworkAccess.kt)
- [BrowseCatalogRepository.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/BrowseCatalogRepository.kt)
- [CalibreSetupClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreSetupClient.kt)
- [KoboClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/KoboClient.kt)
- [CredentialCipher.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CredentialCipher.kt)
- [KomgaSetupClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaSetupClient.kt)
- [KomgaSyncRepository.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaSyncRepository.kt)
- [KomgaSeriesClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaSeriesClient.kt)
- [LiseurSyncServerSetup.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncServerSetup.kt)
- [LisezrSyncCatalogClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncCatalogClient.kt)
- [LiseurSyncPositionSync.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncPositionSync.kt)
- [LiseurSyncLive.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncLive.kt)
- [LiseurSyncSnapshots.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncSnapshots.kt)
- [LisezrSyncVocabulary.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncVocabulary.kt)
- [LiseurSyncEvaluations.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncEvaluations.kt)
- [LiseurSyncInsights.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncInsights.kt)
- [WorkResolver.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/WorkResolver.kt)
- [CreXPath.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/CreXPath.kt)
- [KosyncAccountRepository.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncAccountRepository.kt)
- [KosyncPositionSync.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncPositionSync.kt)
- [KosyncProgressPointer.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncProgressPointer.kt)
- [OpdsSetupClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsSetupClient.kt)
- [OpdsCatalogClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsCatalogClient.kt)
- [StarterCatalog.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/StarterCatalog.kt)
- [GutenbergBrowse.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/GutenbergBrowse.kt)
- [SERVER_CAPABILITIES.md](file://docs/SERVER_CAPABILITIES.md)
- [adr/0012-grimmory-komga-shim.md](file://docs/adr/0012-grimmory-komga-shim.md)
- [adr/0066-choosing-an-opds-download-format.md](file://docs/adr/0066-choosing-an-opds-download-format.md)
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

This document explains the five non-Drive/Hardcover remote provider families that Liseur supports: **calibre-web**, **Komga**, **liseur-sync**, **Kosync (KOReader sync)**, and **OPDS (Custom server)**. It focuses on the shared contract every provider must satisfy, the concrete classes that implement it, capability negotiation during setup, how `RemoteServer` encodes identity, and how network availability plus the Android 17 local-network permission gate access.

Each provider family is organized under its own package within `data/`, and each follows the same interface shapes exposed through `data/remote/`: a `ServerSetup` for discovery and credential exchange, a `CatalogSource` for browse/search, one or more `FileSource` implementations for downloads, a `PositionSync` implementation for reading progress, and optional services for series metadata and book details overrides.

## Project Structure

The providers live under `app/src/main/kotlin/com/chmouel/liseur/data/`, grouped by server family. A small set of shared contracts lives in `data/remote/`, and the database model in `data/db/` holds the serialized connection record.

```mermaid
graph TB
    subgraph "Shared Contracts"
        Remote["data/remote/*<br/>ServerSetup, CatalogSource,<br/>FileSource, PositionSync"]
        Kind["ServerKind<br/>and SyncAbility"]
        Origin["RemoteOrigin"]
        Availability["NetworkAvailability"]
        LocalNet["LocalNetworkAccess"]
    end

    subgraph "Providers"
        Calibre["data/calibre/*<br/>Calibre* + KoboClient"]
        Komga["data/komga/*<br/>Komga* + KomgaSeriesClient"]
        Lirezr["data/liseursync/*<br/>LisezrSync* full stack"]
        Kosync["data/kosync/*<br/>Account repo + position sync"]
        Opds["data/opds/*<br/>Opds* + StarterCatalog"]
    end

    subgraph "Persistence"
        Db["data/db/*<br/>RemoteServer, Book, SeriesExtra"]
        Cipher["data/calibre/CredentialCipher"]
    end

    Kind --> Remote
    Origin --> Remote
    Availability --> Remote
    LocalNet --> Remote
    Db --> Remote
    Cipher --> Calibre
    Kind --> Calibre
    Kind --> Komga
    Kind --> Lirezr
    Kind --> Kosync
    Kind --> Opds
```

**Diagram sources **
- [ServerKind.kt:1-224](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/ServerKind.kt#L1-L224)
- [RemoteOrigin.kt:1-74](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteOrigin.kt#L1-L74)
- [RemoteServer.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/db/RemoteServer.kt#L1-L200)

**Section sources**
- [ServerKind.kt:1-224](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/ServerKind.kt#L1-L224)
- [RemoteServer.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/db/RemoteServer.kt#L1-L200)

## Core Components

### The Shared Contract

Every provider implements the same surface through interfaces in `data/remote/`:

- **`ServerSetup.connect(rawUrl, credentials, allowHttp)`** — discovers the real base URL, validates credentials, probes capabilities, and returns a `ServerCapabilities` object describing what the server can do.
- **`CatalogSource.allBooks(baseUrl, credentials, onPage)`** — walks the catalog and yields pages of `RemoteBook`s, returning a `CatalogWalk` indicating whether the walk was complete.
- **`CatalogSource.search(baseUrl, credentials, query)`** — returns matching books for free-text queries.
- **`FileSource` / download** — fetches the actual EPUB bytes using the acquisition links found in the catalog entry.
- **`PositionSync`** — bidirectional reading-position synchronization, varying from exact CFI to percentage-only.
- **Optional services** — series metadata, annotation sync, evaluations, insights, vocabulary, snapshots, and book-detail overrides.

### Capability Negotiation During Setup

Each provider's `ServerSetup` performs a distinct negotiation sequence tailored to its protocol. All of them return either `SetupResult.Success(ServerCapabilities)` or `SetupResult.Failure(SetupFailure)`.

| Provider | Negotiation Steps |
|----------|------------------|
| calibre-web | Validate Basic credentials → probe `/opds` feed → parse as Atom feed → probe download rights via first acquisition link → provision Kobo token through web session → report `accountId`, `displayName`, `koboToken`. |
| Komga | Require `ApiKey` credential → build base URL candidates → call `/api/v2/users/me` → read `roles` JSON array → set `canDownload` only when `FILE_DOWNLOAD` is present. |
| liseur-sync | Accepts `Basic` (username/password) or `Bearer` (device token). With `Basic`, signs in once, mints a long-lived device token with all needed scopes, then calls `GET /v1/token` to introspect scopes into `canDownload`, `canManageLibrary`, `canUpload`, `canDelete`, `canReadInsights`, `canAdmin`. With `Bearer`, introspects directly. Rejects missing `sync` scope early. |
| OPDS (Custom) | Normalize raw URL preserving trailing slash and query → try address as typed → if failed and the address starts with `https://`, retry with plain HTTP; otherwise fail immediately. Parse response as Atom `<feed>`; a sign-in page answering 200 HTML but well-formed XML still counts as a feed, so parsing is the real check. Set `canDownload = true` even for shelves-only catalogs because books are reachable by walking. |

**Section sources**
- [CalibreSetupClient.kt:1-198](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreSetupClient.kt#L1-L198)
- [KomgaSetupClient.kt:1-179](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaSetupClient.kt#L1-L179)
- [LisezrSyncServerSetup.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncServerSetup.kt#L1-L200)
- [OpdsSetupClient.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsSetupClient.kt#L1-L200)

### How `RemoteServer` Encodes Kind, URL, Credentials, and Discovery Results

The `RemoteServer` entity is the persisted representation of a saved connection. Its fields carry everything the app needs to reconstruct a connection later:

| Field Group | Purpose |
|-------------|---------|
| `kind` | Selects which implementation half of the row is meaningful; also decides `urlPrefix` used in `books.url`. |
| `baseUrl` | The primary connection endpoint. |
| `catalogUrl` | Where the catalog lives, or null when the connection has no catalog. Null is not an error and does not fall back to `baseUrl`. |
| `username`, `passwordCipher`, `apiKeyCipher` | Credential material; secrets stored as Keystore-encrypted bytes. |
| `accountId`, `userId` | Who the server reports us as. |
| `canDownload`, `canManageLibrary`, `canUpload`, `canDelete`, `canReadInsights`, `canAdmin` | Capabilities discovered during setup. |
| `preferredFormat` | Last-picked `DownloadFormat.key` for this catalog. |
| `orbit_*` | BookOrbit session rotation state. |
| `syncCursorSeq`, `annotationCursorSeq`, `vocabularyCursorSeq` | Lisezr-sync reconciliation checkpoints advanced in the same transaction that writes the page they cover. |
| `liseurAccountId` | Stable account discriminator surviving credential rotation. |

Secrets are stored encrypted at rest but must be decrypted on every request (one for Basic auth, one for a header, one because it is part of the sync URL), so they are protected at rest only. The `signsWithStoredPassword` property distinguishes kinds that actually keep the password (`CALIBRE`, `CUSTOM`) from those that trade it for a renewable session or token.

**Section sources**
- [RemoteServer.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/db/RemoteServer.kt#L1-L200)

### Network Availability and Local-Network Permission Gates

Two separate checks gate provider access:

1. **`NetworkAvailability.isAvailable()`** — a cheap snapshot asking whether Android currently has any usable transport. It answers `true` conservatively: a false negative silently kills a LAN library, while a false positive only costs the timeout that would happen anyway. It accepts any `LOCAL_TRANSPORTS` (Wi‑Fi, Ethernet, VPN, Bluetooth) or `NET_CAPABILITY_INTERNET`; notably it does *not* require `VALIDATED`, because self-hosted servers frequently sit on a LAN with no internet route.

2. **`LocalNetworkAccess`** — asks whether the phone will let the app reach a specific address. On Android 17+ (`Build.VERSION_CODES.CINNAMON_BUN`), Android blocks local network traffic until the reader grants `android.permission.ACCESS_LOCAL_NETWORK`. Below 17 nothing is blocked and the API answers `required = false`. The real `AndroidLocalNetworkAccess` enumerates every interface's link addresses (excluding VPN and cellular transports, since Android's restriction does not apply to those), consults `OnLinkPrefixes.contains()`, and exposes a `grants` flow that fires when the permission state changes so a live stream held on screen can reopen after a grant.

```mermaid
flowchart TD
    Start(["Add library"]) --> Kind["Detect kind from ServerKind picker"]
    Kind --> Connect["Run ServerSetup.connect"]
    Connect --> AvailCheck{"NetworkAvailability?"}
    AvailCheck -->|No| FailUnavailable["Fail: Unreachable"]
    AvailCheck -->|Yes| LocalGate{"LocalNetworkAccess.blocks(url)?"}
    LocalGate -->|Yes| Prompt["Show ACCESS_LOCAL_NETWORK prompt"]
    Prompt --> Recheck{"Granted?"}
    Recheck -->|No| FailBlocked["Fail: Connection blocked"]
    Recheck -->|Yes| Probe["Probe catalog / API"]
    LocalGate -->|No| Probe
    Probe --> Parse{"Parsed as valid response?"}
    Parse -->|No| FailWrongServer["Fail: WrongServer / BadCredentials"]
    Parse -->|Yes| Caps["Return ServerCapabilities + store RemoteServer"]
    Caps --> Done(["Library available"])
    FailUnavailable --> Done
    FailBlocked --> Done
    FailWrongServer --> Done
```

**Diagram sources **
- [NetworkAvailability.kt:1-56](file://app/src/main/kotlin/com/chmouel/liseur/data/NetworkAvailability.kt#L1-L56)
- [LocalNetworkAccess.kt:1-172](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/LocalNetworkAccess.kt#L1-L172)
- [OpdsSetupClient.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsSetupClient.kt#L1-L200)

## Architecture Overview

The add-library flow is common to all five paths: detect kind, validate network, run the provider-specific setup, scan the catalog into the database, and expose the resulting `RemoteServer` to the browser.

```mermaid
sequenceDiagram
    participant UI as "Settings UI"
    participant Repo as "BrowseCatalogRepository"
    participant Setup as "ServerSetup"
    participant Net as "NetworkAvailability"
    participant Gate as "LocalNetworkAccess"
    participant DB as "RemoteServerDao"

    UI->>Repo: connect(kind, address, username, password, apiKey, deviceToken, allowHttp)
    Repo->>Net: isAvailable()
    Net-->>Repo: true/false
    alt unavailable
        Repo-->>UI: Failure(Unavailable)
    else available
        Repo->>Gate: blocks(address)
        Gate-->>Repo: true/false
        alt blocked
            Repo-->>UI: Prompt permission
        else ok
            Repo->>Setup: connect(rawUrl, credentials, allowHttp)
            Setup->>Setup: probe catalog / API
            Setup-->>Repo: Success(ServerCapabilities)
            Repo->>DB: upsert RemoteServer
            Repo->>Repo: scan catalog (browse path per kind)
            Repo-->>UI: BrowseConnectionResult
        end
    end
```

**Diagram sources **
- [BrowseCatalogRepository.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/BrowseCatalogRepository.kt#L1-L200)
- [RemoteServer.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/db/RemoteServer.kt#L1-L200)

**Section sources**
- [BrowseCatalogRepository.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/BrowseCatalogRepository.kt#L1-L200)

## Detailed Component Analysis

### calibre-web (`data/calibre/*`)

**Responsibility.** OPDS catalog browse, search and file download, plus reading-position sync over the Kobo protocol.

**Concrete classes and roles:**

| Class | Role |
|-------|------|
| `CalibreSetupClient` | Probes `/opds`, parses as Atom feed, probes download rights against the first acquisition link, provisions Kobo token via `CalibreWebSession.logIn()` and reads the user id off `/me`, then calls `/kobo_auth/generate_auth_token/$userId`. Returns `ServerCapabilities` with `accountId` and `koboToken`. |
| `CalibreCatalogClient` | Walks `/opds/books/letter/00` with `next` pagination; search via `/opds/search?query=`. |
| `CalibreFileSource` | Downloads using the stored `downloadHref` from the OPDS feed, falling back to a derived `/opds/download/{id}/epub/` link. |
| `CalibreDeleteClient` | Web-UI form deletion: `POST /delete/{bookId}` behind session cookie and CSRF, validated through `CalibreWebSession.logIn()`. |
| `KoboClient` | Implements the slice of the Kobo protocol calibre-web supports: `pullReadingStates` walks `/v1/library/sync` with a cursor token, `readState` pulls one book's position, `pushState` writes a `ProgressPercent` bookmark together with empty `Statistics` and `StatusInfo` (all three keys must be present or the server returns 400). Positions are percentages, not locators. |
| `CredentialCipher` | Keystore-backed encryption for secrets stored in `RemoteServer.password_cipher` / `koboToken`. |
| `KoboSyncRepository` | Bridges `KoboClient` into the generic position-sync layer. |

**Key behaviour.** calibre-web's delete goes through a web UI form, not a documented API, so it is considered fragile and is not extended to upload. The setup client deliberately does not detect upload or admin capability; only catalog presence, download rights and the Kobo token are probed.

**Section sources**
- [CalibreSetupClient.kt:1-198](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreSetupClient.kt#L1-L198)
- [KoboClient.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/KoboClient.kt#L1-L200)
- [CredentialCipher.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CredentialCipher.kt)

### Komga (`data/komga/*`)

**Responsibility.** Full REST-API catalog browse, search, download, position sync and series metadata.

**Concrete classes and roles:**

| Class | Role |
|-------|------|
| `KomgaSetupClient` | Requires `ApiKey` credential, builds candidate base URLs, probes `/api/v2/users/me`, reads `roles` array, sets `canDownload = FILE_DOWNLOAD in granted`. Fails fast on `BadCredentials` rather than trying further candidates. |
| `KomgaCatalogClient` | Paginated `POST /api/v1/books/list` filtered to EPUBs in `READY` state; search uses the same endpoint with a query. |
| `KomgaFileSource` | `GET /api/v1/books/{id}/file`, gated on the `FILE_DOWNLOAD` role. |
| `KomgaProgressionClient` | Reads and writes `R2Progression` at `/api/v1/books/{id}/progression`, plus `PATCH/DELETE .../read-progress` and position listing at `.../positions`. Bidirectional, uses shared `reconcileReadingState`. |
| `KomgaSeriesClient` | On-demand series lookups via `GET /api/v1/series/{id}`. |
| `KomgaSyncRepository` | Wires progression and series clients into the position-sync pipeline. |

**Capability detection note.** Only `FILE_DOWNLOAD` is currently checked; `canUpload` is never set to true for Komga because Komga is filesystem-first and has no remote book-upload API reachable from a client.

#### Grimmory Shim (ADR-0012)

ADR-0012 documents the historical Grimmory shim. Grimmory advertises a Komga-compatible API but differs in six ways: Basic auth with a dedicated OPDS user (no API key), mounted at `/komga/api` instead of `/api`, `POST /v1/books/list` returning 501, hardcodes `roles: ["USER"]`, and lacks reading-position endpoints entirely. A dedicated `ServerKind.GRIMMORY` was designed so these differences stay isolated rather than becoming `when` branches inside code that real Komga runs. No position sync exists because `/progression`, `/read-progress` and `/positions` all fall through to 404, so the position pipeline answers `NotApplicable` and nothing is offered. The ADR is retained as a historical record of the former implementation.

**Section sources**
- [KomgaSetupClient.kt:1-179](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaSetupClient.kt#L1-L179)
- [KomgaSeriesClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaSeriesClient.kt)
- [KomgaSyncRepository.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaSyncRepository.kt)
- [adr/0012-grimmory-komga-shim.md:1-275](file://docs/adr/0012-grimmory-komga-shim.md#L1-L275)

### liseur-sync (`data/liseursync/*`)

**Responsibility.** The richest provider: REST catalog, REST search, download, append-only op-log position sync, uploads, deletes, series claims, settings backup, annotations, evaluations, insights, vocabulary, snapshots and work resolution.

**Concrete classes and roles:**

| Class | Role |
|-------|------|
| `LisezrSyncServerSetup` | Two ways in: `Basic` username/password mints a device token with every scope the app needs, then introspects via `GET /v1/token`; `Bearer` device token introspects directly. Reports scopes mapped onto `canDownload`, `canManageLibrary`, `canUpload`, `canDelete`, `canReadInsights`, `canAdmin`. |
| `LisezrSyncCatalogClient` | Walks one watched folder at a time, paginating each. Contributors, series and file are inline so shelf rows draw without a second request per book. `search` hits `/folderSearch` per folder. |
| `LisezrSyncFileSource` | `GET /v1/books/{id}/download`. |
| `LisezrSyncPositionSync` | Append-only operation log with cursor-based replay; retry-safe because operation and session ids are derived. |
| `LisezrSyncAnnotations` / `AnnotationWire` | Annotation sync wire format and persistence. |
| `LisezrSyncEvaluations` / `EvaluationWriterIdentity` | Per-device evaluation writer identity and evaluation exchange. |
| `LisezrSyncInsights` / `RemoteStatsCache` | Reading statistics and caching. |
| `LisezrSyncVocabulary` | Vocabulary feed reconciliation. |
| `LisezrSyncMetadataOverrides` / `LiseurSyncSeriesClient` | Series claims and metadata overrides. |
| `LisezrSyncLive` | Live change notifications. |
| `LisezrSyncSnapshots` | Snapshot persistence. |
| `WorkResolver` | Resolves works across devices and sessions. |

**Key behaviour.** The catalog is every folder's pages concatenated. Folders are listed once and the catalog is shared among signed-in readers, while reading state is per-person. A guard of `MAX_PAGES` prevents infinite walks. The position sync advances `syncCursorSeq` in the same transaction that writes the page it covers.

**Section sources**
- [LisezrSyncServerSetup.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncServerSetup.kt#L1-L200)
- [LisezrSyncCatalogClient.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncCatalogClient.kt#L1-L200)
- [LiseurSyncPositionSync.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncPositionSync.kt)
- [LiseurSyncLive.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncLive.kt)
- [LiseurSyncSnapshots.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncSnapshots.kt)
- [LisezrSyncVocabulary.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncVocabulary.kt)
- [LiseurSyncEvaluations.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncEvaluations.kt)
- [LiseurSyncInsights.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncInsights.kt)
- [WorkResolver.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/WorkResolver.kt)

### Kosync (`data/kosync/*`)

**Responsibility.** KOReader sync pairing — the mechanism that lets an OPDS-only Custom connection share reading positions with another device, without a native server-side position store.

**Concrete classes and roles:**

| Class | Role |
|-------|------|
| `KosyncAccountRepository` | Manages paired kosync accounts independently of the catalog side of a Custom connection. |
| `KosyncClient` | Low-level HTTP client for the kosync protocol. |
| `KosyncPositionSync` | Matches positions by CRe XPath derived from the stored exact anchor, or falls back to percentage when anchored data is absent; keyed by file hash so a replaced EPUB stays matched. |
| `KosyncProgressPointer` | Tracks how far the pointer has advanced. |
| `CreXPath` | Parses and normalizes CRe XPaths consumed by the match. |

**Why it pairs with Custom.** `ServerKind.hostsKosyncPeer` is true only for `CUSTOM`, and the reason is explicit: offering it alongside calibre-web, Komga or lisez-sync would leave one book with two sources of truth and an unresolvable conflict. A Custom connection whose catalog carries no reading position gets a kosync partner on the same screen; with no OPDS address the pairing covers books already on the device rather than a catalog's.

**Section sources**
- [CreXPath.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/CreXPath.kt)
- [KosyncAccountRepository.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncAccountRepository.kt)
- [KosyncPositionSync.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncPositionSync.kt)
- [KosyncProgressPointer.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncProgressPointer.kt)

### OPDS / Custom (`data/opds/*`)

**Responsibility.** A standards-based connection for any server exposing OPDS 1.x, plus the starter free-book catalogs.

**Concrete classes and roles:**

| Class | Role |
|-------|------|
| `OpdsSetupClient` | Normalizes the URL, tries it as typed then with the alternate trailing-slash spelling, parses the response as Atom, enforces the origin rule (never follow a redirect across origins for credential-bearing connections), and sets `canDownload = true` because books may be a walk away. |
| `OpdsCatalogClient` | Breadth-first navigation feed walk bounded by a visited set, a depth limit of 4 and a budget of 400 requests; stopped-by-bound walks report `complete = false` without pruning. Search comes from an OpenSearch description document advertised per server. |
| `OpdsFileSource` | Uses the entry's acquisition link; only DRM-free EPUB types (`application/epub+zip`, `application/x-kobo-epub+zip`, or an explicit no-type link). `buy`, `borrow`, `sample` and `subscribe` are not downloads. |
| `OpdsParser` | Parses OPDS feeds, including calibre-style `SERIES: Name [n]` parsed opportunistically for series metadata. |
| `OpdsScope` | Scopes and origin checking for OPDS requests. |
| `StarterCatalog` | Free-book anchors: the curated popular shelf, the root navigateable catalog, language mappings and category-to-URL mapping. |
| `GutenbergBrowse` | Browsing helpers for Project Gutenberg's OPDS endpoints. |
| `FreeCatalog` | Aggregates starter and other free catalogs offered on the empty library screen. |

**The download-format choice (ADR-0066).** An OPDS entry can offer the same book multiple times — standard Ebooks lists a compatible EPUB, an advanced EPUB 3 and a Kobo file, and calibre-web lists EPUB and KEPUP once kepubify is set up. Lisezr keeps every readable link as a `DownloadFormat` list in feed order (EPUB first, Kobo last), stores the reader's pick as a `DownloadFormat.key` on the *catalog server row* (not on the book), resolves it at download start with fallback to the default, and re-applies immediately for every book from that catalog without ever rewriting the stored `download_href`.

**Section sources**
- [OpdsSetupClient.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsSetupClient.kt#L1-L200)
- [OpdsCatalogClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsCatalogClient.kt)
- [StarterCatalog.kt:1-181](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/StarterCatalog.kt#L1-L181)
- [GutenbergBrowse.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/GutenbergBrowse.kt)
- [adr/0066-choosing-an-opds-download-format.md:1-35](file://docs/adr/0066-choosing-an-opds-download-format.md#L1-L35)

## Dependency Analysis

### Provider Matrix

The table below summarises what each provider actually exposes according to `SERVER_CAPABILITIES.md`, how authentication is handled, and the characterisation given there for each feature.

| Capability | calibre-web | Komga | liseur-sync | OS (OPDS / custom) |
|------------|-------------|-------|-------------|---------------------|
| Auth style | Basic (username/password); Kobo sync token provisioned at setup | API key via `X-API-Key` | Bearer token minted during setup from a password | Basic or none; anonymous credential for blank username/password |
| Catalog browse | Implemented — OPDS `/opds/books/letter/00` with `next` | Implemented — `POST /api/v1/books/list` | Implemented — paginated REST per folder | Implemented — breadth-first navigation walk, bound by visited set, depth 4, 400-request budget |
| Search | Implemented — `/opds/search?query=` | Implemented — same endpoint with query | Implemented — per-folder search | Client only (OpenSearch description); library search is local and covers the whole walked catalog |
| File download | Implemented — acquisition links with `/opds/download/{id}/epub/` fallback | Implemented — `GET /api/v1/books/{id}/file` gated on `FILE_DOWNLOAD` | Implemented — `GET /v1/books/{id}/download` | Implemented — acquisition link, only DRM-free EPUB types |
| Position sync | Implemented (%) — Kobo protocol, percentages only | Implemented (full) — `R2Progression`, Readium locators, position snapping | Implemented (full) — append-only op log, cursor-based, retry-safe | None; paired separately via kosync (percentage when anchored) |
| Book upload | Not feasible — web-UI form requires session cookie and CSRF | Not possible | Implemented — multipart `application/epub+zip` | Not possible |
| Book delete | Implemented — web-UI form `POST /delete/{bookId}` | Not possible | Implemented — per-folder permission | Not possible |
| Series claims | N/A | N/A | Implemented | N/A |
| Settings backup | Not possible | Not possible | Implemented — key/value per device | Not possible |
| Book details | Partial — description, publisher, date, language, tags, book id | Partial — description, release date, tags, ISBN, contributors with roles | Most — subtitle, description, publisher, date, contributors, subjects, languages, identifiers | Feed-dependent — summary/content, publisher, date, language, categories, identifiers |

### Latency and Concurrency Characteristics

| Aspect | calibre-web | Komga | liseur-sync | OS (OPDS) |
|--------|-------------|-------|-------------|-----------|
| Protocol overhead | OPDS feed parsing plus optional web-session login for Kobo token; download-probe is a single `Range: bytes=0-0` HEAD-like request | Single `/api/v2/users/me` probe plus role check; no feed parsing | Token mint + introspection; scoped exactly | Root feed parse + origin check |
| Catalog walk pattern | Linear `next` chain over letter-feed pages | Single paginated `POST` endpoint per page | One folder-listing pass followed by per-folder paginated listing | Breadth-first navigation walk bounded by visited set, depth 4, 400-request budget |
| Concurrency | Sequential `next` chains; no special parallelism in the catalog client | Page-oriented; one request per page | Folder iteration sequential, but the caller may fan out across folders | Explicitly guarded against runaway walks (`MAX_PAGES` guards, depth/budget caps) |
| Download behaviour | Ranges supported via acquired href; interrupted transfer restarts | Requires `FILE_DOWNLOAD` role checked at setup | Simple GET, resume semantics per source | Only DRM-free EPUB; no range handling noted |
| Position sync latency | Percentages only; shares `reconcileReadingState` | Exact locators with position snapping; shared reconcile | Cursor-advance in the same transaction as the write it covers — atomicity guaranteed | Pairing is decoupled from catalog browsing |

### How Capability Detection Failures Cause Catalog Fallback

When capability detection fails, the provider path short-circuits before any catalog is scanned:

- **calibre-web** — If `/opds` does not parse as an Atom feed, or returns 401, the result surfaces `WrongServer` or `BadCredentials`; the setup offers a downgrade to plain HTTP only when HTTPS was unreachable and the user consented. The download-right probe is skipped when no first acquisition link can be found, so connectivity alone is reported as successful.
- **Komga** — If `/api/v2/users/me` is missing `roles`, the whole walk reports `WrongServer`; a `BadCredentials` rejection stops the candidate loop immediately rather than trying the next candidate on the same host.
- **liseur-sync** — Missing `sync` scope throws `InsufficientScopes` before reporting capabilities; the `library-read` scope controls whether the catalog is showable at all.
- **OPDS** — If the response is not a parsable Atom feed, a `SAXException` becomes `WrongServer`; a sign-in page answering 200 with HTML that is nevertheless well-formed XML counts as a feed, which is why parsing is the decisive check. A redirect that crosses origins is refused, so the stored URL is always the address that answered.

For browsing versus search specifically, OPDS makes the split most visible: searching requires an OpenSearch description document that the parser cannot reliably locate, so `OpdsCatalogClient.search()` returns nothing while browsing continues to work by walking the navigation feed. In `SERVER_CAPABILITIES.md` this is recorded as "Local only" for search on custom OPDS, whereas browse is "Implemented".

```mermaid
flowchart TD
    Setup["ServerSetup.connect"] --> Result{"Success?"}
    Result -->|No| Report["Surface SetupFailure:<br/>WrongServer / BadCredentials / Unreachable"]
    Result -->|Yes| Store["Persist RemoteServer with<br/>capabilities + url/catalogUrl"]
    Store --> BrowseScan{"Catalog present?<br/>catalogUrl != null"}
    BrowseScan -->|No| Standalone["Stand-alone connection;<br/>no catalog path"]
    BrowseScan -->|Yes| ProviderPath["Dispatch to provider CatalogSource<br/>per ServerKind"]
    ProviderPath --> OpsFallback{"Provider search<br/>returns nothing?"}
    OpsFallback -->|Yes| LocalSearch["Fall back to local search<br/>over walked books"]
    OpsFallback -->|No| Return["Return browsable results"]
```

**Diagram sources **
- [OpdsSetupClient.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsSetupClient.kt#L1-L200)
- [BrowseCatalogRepository.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/BrowseCatalogRepository.kt#L1-L200)

**Section sources**
- [SERVER_CAPABILITIES.md:1-280](file://docs/SERVER_CAPABILITIES.md#L1-L280)
- [OpdsSetupClient.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsSetupClient.kt#L1-L200)

## Performance Considerations

[General guidance for provider performance tuning]

- Prefer keeping the catalog walk bounded. Both `LisezrSyncCatalogClient` and the OPDS walker cap pages, depth and request budgets specifically to prevent runaway scans.
- Avoid downloading unreadable formats. Komga and Grimmory shims filter on `mediaType` rather than `mediaProfile` precisely because profile misreporting could shelve unreadable files; adding new known-but-unreadable formats costs one line in the type lists rather than a full parser branch.
- Use the stored `preferredFormat` key so changing a download preference takes effect across the whole catalog in one pass rather than requiring a catalog refresh to rewrite stored `download_href` values.
- Keep `NetworkAvailability` decisions cheap and optimistic — a false positive only burns a timeout that would have happened anyway, while a false negative drops an entire LAN library.

## Troubleshooting Guide

Common failure modes and where their diagnostics originate:

| Symptom | Likely cause | Where to look |
|---------|--------------|---------------|
| `WrongServer` on every provider | Address is valid networking-wise but the expected route did not answer with the expected shape | Provider setup probe (`probeCatalog` for calibre, `probe` for Komga, Atom parse for OPDS) |
| `BadCredentials` on Komga | `X-API-Key` rejected; the loop aborts before trying deeper candidates | `firstThatAnswers` returning the worst `BadCredentials` immediately |
| `Unreachable` with `httpMayWork = true` | HTTPS head failed but user allowed plain HTTP and the retry succeeded (calibre, Komga, OPDS) | Each setup client's HTTP-fallback branch returning the capped `Unreachable` with `httpMayWork` |
| `SignInRequired` on OPDS | Open catalog returned 401/403 with no credentials supplied | `refusal(credentials)` returning `SignInRequired` when credentials are anonymous |
| Kosync pairing never activates | Kind is not `CUSTOM`, or the server already exposes native position sync | `ServerKind.hostsKosyncPeer` is false for `CALIBRE`, `KOMGA`, `LISEUR_SYNC`, `BOOKORBIT` |
| Library disappears on Android 17+ | `ACCESS_LOCAL_NETWORK` denied; connections hang instead of failing | `AndroidLocalNetworkAccess.blocks` and the `grants` flow |
| Catalog walk reports `complete = false` | A bound was hit — page count, depth, request budget, or an unrecognized media type | `MAX_PAGES` guards, OPDS visited-set and depth limits |
| Download rights show as unavailable | Account lacks "Allow Downloads" on calibre-web, or `FILE_DOWNLOAD` role missing on Komga | Download-right probe in calibre setup; role check in Komga setup |

**Section sources**
- [OpdsSetupClient.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsSetupClient.kt#L1-L200)
- [KomgaSetupClient.kt:1-179](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaSetupClient.kt#L1-L179)
- [LocalNetworkAccess.kt:1-172](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/LocalNetworkAccess.kt#L1-L172)

## Conclusion

The five provider families share one contract — discover-and-capability-negotiate, browse, search, download, sync positions, and optionally extend series and metadata — but differ substantially in authentication style, capability surface and operational characteristics. calibre-web relies on OPDS plus a legacy Kobo-position protocol; Komga is a cohesive REST API where download gating is role-driven; liseur-sync is the most capable, minting scoped tokens and driving an append-only op log; kosync is a peer-layer companion used only with OPDS/Custom connections; and OPDS itself provides the standards bridge for any feed-conforming server, with OPDS serving both as the general case and as the launchpad for starter free-book catalogs. `RemoteServer` centralizes how kind, URL, credentials and discovered capabilities are encoded, while `NetworkAvailability` and `LocalNetworkAccess` provide the two gates that decide whether a given address is reachable and whether the operating system will permit reaching it. Capability detection failures deliberately short-circuit catalog scanning so that browsing gaps are reported early rather than surfaced as confusing empty libraries.