# Library Discovery & Management

<cite>
**Referenced Files in This Document**
- [AppContainer.kt](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt)
- [ServerConnections.kt](file://app/src/main/kotlin/com/chmouel/liseur/providers/ServerConnections.kt)
- [SERVER_CAPABILITIES.md](file://docs/SERVER_CAPABILITIES.md)
- [LibraryLayout.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibraryLayout.kt)
- [LibraryShelf.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibraryShelf.kt)
- [LibraryFilters.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibraryFilters.kt)
- [WorkIdentifiers.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/WorkIdentifiers.kt)
- [LocalLibraryRepository.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/library/LocalLibraryRepository.kt)
- [RemoteSources.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteSources.kt)
- [RemoteCatalogRepository.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteCatalogRepository.kt)
- [BrowseCatalogRepository.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/BrowseCatalogRepository.kt)
- [PositionSync.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/PositionSync.kt)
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
This document is the parent page for Library Discovery & Management. It explains how Liseur discovers books across local folders, calibre-web, Komga, BookOrbit, liseur-sync, kosync, and OPDS; how the presentation layer stays decoupled from source resolution through `AppContainer` repositories; and how the library's domain model, state machine, capability negotiation, and common issues relate.

The library screen does not query a single server directly. Instead, each provider exposes a catalog client, a file source, optional sync capabilities, and (when applicable) an upload/delete client. `AppContainer` wires these together behind stable repository types so the UI can ask "give me shelves with filters and sorting" without knowing whether a book came from a scanned folder, a remote catalogue, or an OPDS feed.

## Project Structure
The discovery path is split into four layers:

- Presentation: `ui/library/` contains screens, view models, styles, and shelf decoration. These only consume repository outputs; they do not import provider-specific clients beyond the shared repository types exposed by `AppContainer`.
- Domain model: `domain/` holds the shapes all sources agree on — metadata fields, series stacking/order/extras/completion/picker, work identifiers, layout, filters, and the starter-catalog progress threshold.
- Data layer: `data/` contains per-provider implementations (`komga`, `calibre`, `bookorbit`, `liseursync`, `kosync`, `opds`) plus `library` (local EPUB scanning, fingerprints, removal), `remote` (catalog/repository abstractions, identity, positioning, upload plumbing).
- Composition root: `AppContainer.kt` builds HTTP, database, publication opener, all providers' repositories, and exposes them as application-wide properties.

```mermaid
graph TB
    subgraph "Presentation"
        LibScreen["LibraryScreen"]
        LibViewModel["LibraryViewModel"]
        Styles["styles/* (grid/list/shelves)"]
        SeriesUi["SeriesOverview / SeriesPickerSheet"]
    end

    subgraph "Domain"
        Filters["LibraryFilters"]
        Layout["LibraryLayout"]
        Shelf["LibraryShelf"]
        Ident["WorkIdentifiers"]
        SeriesD["Series* models"]
    end

    subgraph "Repositories via AppContainer"
        LocalRepo["LocalLibraryRepository"]
        RemoteRepo["RemoteCatalogRepository"]
        BrowseRepo["BrowseCatalogRepository"]
        SyncRepo["CompositePositionSync / RoutedPositionSync"]
    end

    subgraph "Providers"
        Komga["KomgaCatalogClient + FileSource"]
        Calibre["CalibreCatalogClient + FileSource"]
        BookOrbit["BookOrbitCatalogClient + FileSource"]
        LsSync["LiseurSyncCatalogClient + PositionSync"]
        Opds["OpdsCatalogClient + KosyncPositionSync"]
    end

    LibScreen --> LibViewModel
    LibViewModel --> Filters
    LibViewModel --> Layout
    LibViewModel --> Shelf
    LibViewModel --> LocalRepo
    LibViewModel --> RemoteRepo
    LibViewModel --> BrowseRepo
    LibViewModel --> SyncRepo
    LocalRepo --> Ident
    RemoteRepo --> Ident
    BrowseRepo --> Ident
    SyncRepo --> Ident
    RemoteRepo --> Komga
    RemoteRepo --> Calibre
    RemoteRepo --> BookOrbit
    RemoteRepo --> LsSync
    RemoteRepo --> Opds
    LibViewModel --> SeriesUi
    SeriesUi --> SeriesD
```

**Diagram sources**
- [AppContainer.kt:100-200](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L100-L200)
- [RemoteSources.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteSources.kt)
- [LocalLibraryRepository.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/library/LocalLibraryRepository.kt#L1-L200)
- [LibraryFilters.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibraryFilters.kt#L1-L200)
- [LibraryLayout.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibraryLayout.kt#L1-L120)
- [LibraryShelf.kt:1-80](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibraryShelf.kt#L1-L80)

**Section sources**
- [AppContainer.kt:100-200](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L100-L200)
- [SERVER_CAPABILITIES.md:1-50](file://docs/SERVER_CAPABILITIES.md#L1-L50)

## Core Components
The library feature depends on five foundational pieces:

1. **`AppContainer`** — the manual composition root. It constructs the HTTP client, Room databases, `PublicationOpener`, reading sessions, and every provider's repository, then exposes them as properties. The UI never knows the concrete provider; it receives the repository interface. Capability flags such as `canUpload` come from each provider's setup flow.
2. **Domain model** — the set of types that all providers map into: `Book`-adjacent data (title, author, series, language, publisher, date, identifiers, page count), `SeriesMetadata`, `SeriesOrder`, `SeriesExtras`, `SeriesCompletion`, `SeriesPicker`, `SeriesShelf`, `SeriesOverview`, and `WorkIdentifier` / `WorkIdentifiers`. Work identifiers are resolved in fixed order: SHA256, partial MD5, source id, DC identifier, then normalised title-and-author.
3. **Filtering and layout** — `LibraryFilters` defines groups (`AVAILABILITY`, `PERSONAL`, `READING`, `PLACE`), option toggling, and bucketing of a book into unread / started / finished based on `progression` and any override. `startedAfter(pageCount)` produces a sane page-count-aware threshold clamped between `MIN_STARTED_PROGRESSION` and `MAX_STARTED_PROGRESSION`. `LibraryLayout` covers style (classic, home, shelves, list), scope (simple/detailed), grouping, backdrop, tone, and the compact grid/list toggles.
4. **Shelf folding** — `mixedShelf()` in `LibraryShelf.kt` merges series piles with singles into one grid, preserving the requested sort and treating a pile's recency as its most recent volume's rank. `shelvesOf()` cuts already-filtered/sorted books into shelves grouped by series, author, or status.
5. **Starter catalog progress** — starter collections such as free books use the same `startedAfter` rule so a user who taps a starter card lands in the correct bucket without needing a full download first.

Key contract points worth repeating:

- A book carries the catalog that issued it; two Custom servers both issuing the same numeric ID stay separate because `custom:{fingerprint}:{entry-id}` encodes the origin fingerprint.
- Series ordering conflicts must be decided by the owner: explicit `seriesIndex` wins over inferred order; extras such as prologues/epilogues/bonus material go through `SeriesExtras`; completion status goes through `SeriesCompletion`; picker selection flows through `SeriesPicker`.
- Position sync uses Readium locators where possible and falls back to percentages; the aggregator (`CompositePositionSync` / `RoutedPositionSync`) picks the authoritative provider per URL.

**Section sources**
- [AppContainer.kt:100-400](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L100-L400)
- [LibraryFilters.kt:1-266](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibraryFilters.kt#L1-L266)
- [LibraryLayout.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibraryLayout.kt#L1-L200)
- [LibraryShelf.kt:1-182](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibraryShelf.kt#L1-L182)
- [WorkIdentifiers.kt:1-108](file://app/src/main/kotlin/com/chmouel/liseur/domain/WorkIdentifiers.kt#L1-L108)

## Architecture Overview
Discovery and presentation are separated at the repository boundary. The library screen consumes filtered book lists, search planning, and shelf composition from view models; those pull from `LocalLibraryRepository` (scanned local folders) and `RemoteCatalogRepository`/`BrowseCatalogRepository` (providers). Providers declare which capabilities they expose during setup, and the UI reads those flags before showing upload, delete, or settings-backup controls.

```mermaid
sequenceDiagram
    participant UI as "LibraryScreen"
    participant VM as "LibraryViewModel"
    participant C as "AppContainer"
    participant Local as "LocalLibraryRepository"
    participant RC as "RemoteCatalogRepository"
    participant P as "Provider Catalog Client"
    participant FP as "WorkIdentifiers"

    UI->>VM: "load shelves with style, filters, sort, search"
    VM->>C: get repositories
    VM->>Local: observeAll() (flow)
    VM->>RC: refresh catalog(s)
    RC->>P: browse (paginated / letter-based / REST)
    P-->>RC: Book entries with identifiers
    RC->>FP: build identifiers list
    FP-->>RC: [sha256, partial-md5, source, dc, ta]
    RC-->>VM: aggregated Book list
    VM->>VM: apply LibraryFilters, mixedShelves, sort
    VM-->>UI: Shelves, search planning, capabilities
```

**Diagram sources**
- [AppContainer.kt:100-200](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L100-L200)
- [RemoteCatalogRepository.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteCatalogRepository.kt)
- [BrowseCatalogRepository.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/BrowseCatalogRepository.kt)
- [WorkIdentifiers.kt:40-108](file://app/src/main/kotlin/com/chmouel/liseur/domain/WorkIdentifiers.kt#L40-L108)

## Detailed Component Analysis

### Domain Model Shared Across Sources
Every provider converts its response into the same representation. This means the library, the reader, the search planner, and the position sync code share one vocabulary.

| Concern | Shared type | Notes |
|---|---|---|
| Metadata | `Book` fields (title, author, series, language, publisher, date, ISBN, page count, cover) | Provided by catalog client; also filled from the EPUB when a downloaded file is opened. |
| Series stacking / order | `SeriesMetadata`, `SeriesOrder`, `SeriesExtras`, `SeriesCompletion` | Series stacks group volumes; extras (prologue/epilogue/bonus) are distinct; completion tracks known/unknown/unreleased. Picker stores the user's choice. |
| Work identity | `WorkIdentifier`, `WorkIdentifiers` | Resolved in fixed order so re-encoded copies and originals match. |
| Starter catalog progress | `startedAfter(pageCount)` | Page-aware "started" threshold clamped to `MIN_STARTED_PROGRESSION`..`MAX_STARTED_PROGRESSION`; roughly one page for a novel. |
| Sanitizer rules | `MetadataSanitizer` / `TextFix` pipeline | Applies across imported, downloaded, and synced metadata; removes junk titles, normalises authors, and keeps identity-safe strings. |

```mermaid
classDiagram
    class WorkIdentifier {
        +string kind
        +string value
    }
    class WorkIdentifiers {
        +of(fingerprint, sourceId, dc, title, author) List~WorkIdentifier~
        +titleAuthor(title, author) String?
        +dcFrom(stored, title, author) String?
    }
    class SeriesMetadata {
        +string name
        +list chapters
    }
    class SeriesOrder {
        +float index
    }
    class SeriesExtras {
        +bool isPrologue
        +bool isEpilogue
        +bool isBonus
    }
    class SeriesCompletion {
        +string status
    }
    class SeriesPicker {
        +selectedIndex int
    }
    WorkIdentifiers --> WorkIdentifier : "builds"
    SeriesMetadata --> SeriesOrder : "uses"
    SeriesMetadata --> SeriesExtras : "augments"
    SeriesMetadata --> SeriesCompletion : "tracks"
    SeriesMetadata --> SeriesPicker : "picks by"
```

**Diagram sources**
- [WorkIdentifiers.kt:1-108](file://app/src/main/kotlin/com/chmouel/liseur/domain/WorkIdentifiers.kt#L1-L108)

**Section sources**
- [WorkIdentifiers.kt:1-108](file://app/src/main/kotlin/com/chmouel/liseur/domain/WorkIdentifiers.kt#L1-L108)
- [LibraryFilters.kt:1-266](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibraryFilters.kt#L1-L266)

### Library UI State Machine
The library view has a compact but non-trivial state machine combining three axes: display mode, active filters, and layout configuration. Search planning lives alongside this state and is recomposed only when the relevant inputs change.

```mermaid
stateDiagram-v2
    [*] --> Grid
    Grid --> List : "toggle view"
    List --> Grid : "toggle view"
    Grid --> Shelves : "select shelves style"
    List --> Shelves : "select shelves style"
    Shelves --> Grid : "select grid style"
    Shelves --> List : "select list style"
    Grid --> Grid : "toggle filter group"
    List --> List : "change sort direction"
    Shelves --> Shelves : "change backing group / tone"
    Grid --> Grid : "apply search term"
    List --> List : "apply search term"
    Shelves --> Shelves : "apply search term"
    Shelves --> SeriesView : "open a series pile"
    SeriesView --> Shelves : "back"
```

State held includes:

- Current `LibraryStyle` (classic grid, home desk, shelves, list), `LibraryScope` (simple vs detailed tab bar), `ShelfGrouping` (series/author/status), backdrop, tone, compact modes, and `startOnHome`.
- Active `LibraryFilters`: options within a group are OR-combined, groups AND-combined. `hidesFinished` is true when nothing in `READING` is ticked and the archive is not selected — this is the reason the archived box and the finish buckets exist as separate concerns.
- `groupedBySeries` (a view-mode flag, not a filter): it changes what a card stands for, not how many cards appear.
- Sort key and reversal, plus the search string used to plan queries. The planner distinguishes provider-side searches (Komga, calibre-web, liseur-sync) from local-only searches (BookOrbit library UI still uses the local shelf).

Shelf persistence works through preferences stored alongside layout config; shelf state itself (which shelves are expanded, scroll positions) is held in the view model and view state rather than the database, so it resets on process restart.

**Section sources**
- [LibraryLayout.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibraryLayout.kt#L1-L200)
- [LibraryShelf.kt:1-182](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibraryShelf.kt#L1-L182)
- [LibraryFilters.kt:1-266](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibraryFilters.kt#L1-L266)

### Capability Negotiation Path
Each provider answers two questions at setup time: *can I serve books?* and *what am I allowed to do with them?* The table below summarises the detection endpoints described in `docs/SERVER_CAPABILITIES.md`.

| Provider | Detection endpoint(s) | Capabilities derived |
|---|---|---|
| Komga | `GET /api/v2/users/me` | Role-based download; `canUpload` is never true for Komga. |
| BookOrbit | Login response, then `GET /api/v1/auth/me` after renewing session; `permissions` or `*` | Download, upload, delete, and metadata-editing permissions mapped to flags. |
| calibre-web | Probe `/opds` feed, probe a book download link, provision Kobo token via web session | Download enabled; upload/admin capability not detected. |
| liseur-sync | `GET /v1/token` scopes | `canUpload` when `library-upload` or admin present; `canDelete` scoped the same way. |
| Custom OPDS | Parse root Atom `<feed>`; require a well-formed feed | `canDownload` true even if the root lists only shelves; upload/delete not part of OPDS 1.x. |

The final paragraph of `docs/SERVER_CAPABILITIES.md` states the extension contract: adding a new server needs a `BookUploader` implementation, capability detection in that server's `ServerSetup`, and one entry in `AppContainer.uploaders`.

```mermaid
flowchart TD
    Start(["Add server"]) --> Detect["Probe discovery endpoint"]
    Detect --> Parse{"Response parsed?"}
    Parse -->|No| Fail["Report failure on field"]
    Parse -->|Yes| Roles["Resolve permissions/scopes/roles"]
    Roles --> Flags["Set canUpload / canDelete / canDownload flags"]
    Flags --> Save(["Save connection with negotiated flags"])
    Save --> Refresh["Refresh catalogs using flags"]
```

**Diagram sources**
- [SERVER_CAPABILITIES.md:200-280](file://docs/SERVER_CAPABILITIES.md#L200-L280)

**Section sources**
- [SERVER_CAPABILITIES.md:1-280](file://docs/SERVER_CAPABILITIES.md#L1-L280)
- [AppContainer.kt:100-400](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L100-L400)

### Adding a calibre Endpoint versus Adding a Custom OPDS URL
Both routes create a remote source, but their negotiation differs:

- **calibre-web**: configure username/password in Settings → Book server → calibre-web. Setup probes `/opds`, tries a book download link, and provisions a Kobo sync token through a web session. Only download is advertised reliably; deletion is supported through the web UI form path. Upload is not implemented because it would mean automating a browser login.
- **Custom OPDS**: Settings → Book server → Custom accepts an OPDS catalog root (the server root, not a books path) plus optional KOReader sync address. Each half is validated independently before saving; leaving one blank removes a previously-paired value. If the OPDS root parses as Atom, download is assumed possible even if the root currently lists only navigation shelves, since Liseur walks them breadth-first up to a bounded depth and request budget.

Identity differences matter during deduplication: calibre-web entries carry `source` identifiers (`calibre:<uuid>`); Custom OPDS entries encode the answering URL's fingerprint in the entry id, so two Custom servers issuing `1` remain distinct.

```mermaid
sequenceDiagram
    participant User as "Settings -> Book server"
    participant Conn as "ServerConnections"
    participant Setup as "Provider Setup Client"
    participant Server as "Provider API"
    participant DB as "AppSettingsRepository"
    participant Repo as "RemoteCatalogRepository"

    User->>Conn: submit credentials/address
    Conn->>Setup: validate()
    alt calibre-web
        Setup->>Server: GET /opds
        Server-->>Setup: feed
        Setup->>Server: probe download link
        Server-->>Setup: success/failure
        Setup->>Server: provision Kobo token
        Server-->>Setup: token
    else Custom OPDS
        Setup->>Server: fetch root
        Server-->>Setup: Atom feed or error
    end
    Setup-->>DB: save connection with flags
    DB-->>Repo: broadcast ServerList change
    Repo->>Server: initial catalog browse
    Server-->>Repo: books
```

**Diagram sources**
- [SERVER_CAPABILITIES.md:50-160](file://docs/SERVER_CAPABILITIES.md#L50-L160)
- [ServerConnections.kt:60-160](file://app/src/main/kotlin/com/chmouel/liseur/providers/ServerConnections.kt#L60-L160)

**Section sources**
- [SERVER_CAPABILITIES.md:1-200](file://docs/SERVER_CAPABILITIES.md#L1-L200)
- [ServerConnections.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/providers/ServerConnections.kt#L1-L200)

### Provider-Specific Reference Pages
- `docs/SERVER_CAPABILITIES.md` — complete matrix of supported endpoints, authentication method, download/search/position-sync/upload/delete status, and notes on limitations.
- `adr/0015-custom-server.md` — rationale and constraints for the standard-based Custom connection.
- `adr/0013-server-kind-picker.md` — why the UI presents a server kind picker instead of asking for raw URLs everywhere.
- `adr/0016-book-details.md` — what a catalog adds to the book details screen versus what the file itself provides.
- `adr/0023-position-sync-versus-whispersync.md` — behaviour-by-behaviour comparison of position sync against Kindle Whispersync.
- `adr/0038-bookorbit-as-a-remote-provider.md` — BookOrbit identity rules including `books.url`, `remote_uuid`, and `book_orbit_binding`.

**Section sources**
- [SERVER_CAPABILITIES.md:1-280](file://docs/SERVER_CAPABILITIES.md#L1-L280)

### Source Resolution Through AppContainer
`AppContainer` owns the HTTP client, database instances, publication opener, reading session manager, book removal orchestration, and every provider's repository. The important separation is that the library view model imports `RemoteCatalogRepository`, `BrowseCatalogRepository`, and `LocalLibraryRepository` — not `KomgaCatalogClient`, `CalibreCatalogClient`, or `OpdsCatalogClient`. This makes it possible to swap, add, or disable providers without changing the UI.

Two responsibilities deserve emphasis:

1. **Aggregation** — `RemoteCatalogRepository` combines all configured servers' catalogs so the library shows a unified shelf. Because each source tags its books with `WorkIdentifier`s, duplicates from overlapping providers can be matched even when neither side has downloaded the file yet.
2. **Capability propagation** — each provider's setup sets flags (download, upload, delete, settings backup, series claims). `AppContainer.uploaders` is the registry that lets the upload infrastructure route generic upload calls to the right provider.

**Section sources**
- [AppContainer.kt:100-400](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L100-L400)
- [SERVER_CAPABILITIES.md:270-280](file://docs/SERVER_CAPABILITIES.md#L270-L280)

## Dependency Analysis
Library discovery pulls through a small number of layered dependencies.

```mermaid
graph LR
    UI["ui/library/*"] --> VMOps["LibraryViewModel"]
    VMOps --> DomFilters["domain.LibraryFilters"]
    VMOps --> DomLayout["domain.LibraryLayout"]
    VMOps --> DomShelf["domain.LibraryShelf"]
    VMOps --> LocalRepo["data.library.LocalLibraryRepository"]
    VMOps --> RemoteRepo["data.remote.RemoteCatalogRepository"]
    VMOps --> BrowseRepo["data.remote.BrowseCatalogRepository"]
    VMOps --> PosSync["data.remote.PositionSync"]
    LocalRepo --> Idents["domain.WorkIdentifiers"]
    RemoteRepo --> Idents
    RemoteRepo --> Kind["data.remote.ServerKind"]
    BrowseRepo --> Idents
    PosSync --> Composite["CompositePositionSync / RoutedPositionSync"]
```

**Diagram sources**
- [LocalLibraryRepository.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/library/LocalLibraryRepository.kt#L1-L200)
- [RemoteSources.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteSources.kt)
- [WorkIdentifiers.kt:1-108](file://app/src/main/kotlin/com/chmouel/liseur/domain/WorkIdentifiers.kt#L1-L108)
- [PositionSync.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/PositionSync.kt)

**Section sources**
- [AppContainer.kt:100-400](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L100-L400)
- [RemoteCatalogRepository.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteCatalogRepository.kt)

## Performance Considerations
- Catalog walk bounds: Custom OPDS traversal is limited by a visited set, a depth of 4, and a request budget of 400 requests. When the budget is reached the result reports `complete = false` but prunes nothing, so stale intermediate shelves can linger until a later refresh clears them.
- Cover decoding: SVG covers are drawn rather than decoded, avoiding CPU spikes for large vector artwork.
- Identifier computation: `WorkIdentifiers.of()` builds the full identifier list once per book and caches it; the fuzzy `ta` fallback is intentionally dull because it is the interoperability contract across clients.
- Shelf sorting: `mixedShelf` precomputes ranking and recency into `FiledEntry` records so comparators do not walk series volumes repeatedly, which matters when a grid holds thousands of entries.
- Folder scans: `LocalLibraryRepository.addFolder` and `removeFolder` run under an `importLock` to avoid duplicate inserts when a cold-scan and a hand-opened import race. Folder grants are widened or released carefully to avoid dead-man locks between versions.

[No sources needed since this section provides general guidance grounded in the referenced files above]

## Troubleshooting Guide

| Symptom | Likely cause | Where to look |
|---|---|---|
| Capability detection fails | Root is a login page that happens to return 200; OPDS root failed to parse as Atom; provider roles missing | `OpdsSetupClient` requires a parsed Atom `<feed>`; Komga checks `FILE_DOWNLOAD` role; BookOrbit needs `permissions` or `*` |
| Catalog appears empty after update | Browse bound was hit and the tree was stopped early; index row remains partially populated | Custom OPDS reports `complete = false` under budget; trigger another browse |
| Duplicate books after enabling multiple providers | Overlapping providers serve the same file without matching identifiers, or a Custom feed shares entry ids with another Custom origin | Check `WorkIdentifier` list; `custom:{fingerprint}:{entry-id}` keeps different origins apart |
| Series ordering conflicts | Inferred `seriesIndex` clashes with explicit placement, or extras are being treated as volumes | Review `SeriesOrder`/`SeriesExtras` mapping; `SeriesPicker` overrides for ambiguous cases |
| Stale search results | Provider-side search is not wired for BookOrbit; library search falls back to local index | BookOrbit `search()` is implemented but the library UI still searches its local shelf |
| Position sync drifts | Provider returns percentages where full locators are expected (calibre-web Kobo sync) | `PositionSync`/`RoutedPositionSync` select by capability tag; calibre-web uses percentages |
| Folder cannot be removed or re-added | Scoped Storage grant was read-only from an older version | `addFolder` widens the grant; remove releases flags individually |

Common root causes and resolutions:

- **Failed capability detection** — Re-enter credentials and ensure the root you pasted is the server root (not a books path) for Custom OPDS. For Grimmory users, enable `OPDS_SERVER_ENABLED=true` before reconnecting or migrating the account.
- **Stale catalog indexes** — Trigger a fresh browse of the offending provider. For Custom OPDS, remember the walk is capped at depth 4 and 400 requests; very deep feeds will report `complete = false`.
- **Duplicate books from overlapping providers** — Prefer one primary provider for a given physical copy, or verify that each server supplies usable `source` identifiers. Custom OPDS relies on the fingerprinted entry id.
- **Series ordering conflicts** — Authoritative order comes from the source's `seriesIndex`; extras are excluded from sequence numbering by `SeriesExtras`. When a source has none, `seriesKey` plus the series stack decides placement.

**Section sources**
- [SERVER_CAPABILITIES.md:50-200](file://docs/SERVER_CAPABILITIES.md#L50-L200)
- [LocalLibraryRepository.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/library/LocalLibraryRepository.kt#L1-L200)
- [WorkIdentifiers.kt:40-108](file://app/src/main/kotlin/com/chmouel/liseur/domain/WorkIdentifiers.kt#L40-L108)
- [LibraryFilters.kt:1-266](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibraryFilters.kt#L1-L266)

## Conclusion
Library Discovery & Management in Liseur is built around a clean dependency boundary: `AppContainer` wires provider clients behind repository interfaces, `domain/` defines the shared vocabulary (metadata, series stacking/order/extras/completion/picker, work identifiers, starter progress), and `ui/library/` owns presentation and state. Capability negotiation lives per provider and is documented centrally in `docs/SERVER_CAPABILITIES.md`, which also describes the extension contract for new servers. Most production problems reduce to three classes — capability detection gaps, index freshness, and overlapping-provider deduplication — each of which has a diagnostic path rooted in the files cited above.