# BookOrbit Provider

<cite>
**Referenced Files in This Document**
- [BookOrbitSession.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitSession.kt)
- [BookOrbitSetupClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitSetupClient.kt)
- [BookOrbitAuth.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitAuth.kt)
- [BookOrbitCatalogClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitCatalogClient.kt)
- [BookOrbitFileSource.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitFileSource.kt)
- [BookOrbitDeleteClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitDeleteClient.kt)
- [BookOrbitUploadClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitUploadClient.kt)
- [BookOrbitScope.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitScope.kt)
- [BookOrbitLocalPositionWriter.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitLocalPositionWriter.kt)
- [BookOrbitAdoptedSource.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitAdoptedSource.kt)
- [BookOrbitUrl.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitUrl.kt)
- [BookOrbitRequestContext.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitRequestContext.kt)
- [BookOrbitStatusMapping.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitStatusMapping.kt)
- [BookOrbitStatusSync.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitStatusSync.kt)
- [BookOrbitPositionSync.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitPositionSync.kt)
- [BookOrbitBinding.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrbitBinding.kt)
- [0038-bookorbit-as-a-remote-provider.md](file://docs/adr/0038-bookorbit-as-a-remote-provider.md)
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

The BookOrbit provider is Liseur's integration with BookOrbit, a self-hosted library and reading platform. Where earlier integrations talked to OPDS or KOReader-compatible endpoints, this provider speaks BookOrbit's own REST API at `/api/v1`, which is where files are separated from books, where eight-valued personal reading status lives, and where EPUB CFIs can be read and written. The provider deliberately does not pretend those surfaces offer guarantees they do not — range-based downloads are retried instead of seeking, and exact positions require verified CFIs.

The provider is organised as a `data/bookorbit/` package behind the same remote contracts every other provider implements (`CatalogSource`, `BookUploader`, `BookDeleter`, `PositionSync`, `ServerSetup`). It provides catalogue browsing, search, covers, downloads, exact position sync, status sync, uploads and deletions. The credential model is the notable departure from all previous providers: there is no scoped long-lived key, only the account password, which buys an access token lasting roughly fifteen minutes and a refresh token lasting a week that is replaced on every use. That replacement rule drives two load-bearing behaviours — serialised renewal and conditional writes — plus a "rejected token" cache.

This document explains how authentication works, how capabilities are discovered, how the catalogue is browsed and filtered, how downloads restart after interruption, how exact CFI positions are synchronised, how uploads link back to their server file, how deletions cascade, how identity is normalised across installations, and how errors surface.

## Project Structure

The BookOrbit implementation lives under `app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/`. The main collaborators sit alongside a small set of database entities and reader-facing components.

```mermaid
graph TB
    subgraph "Provider entry points"
        Setup["BookOrbitSetupClient<br/>connect / reconnect"]
        Catalog["BookOrbitCatalogClient<br/>allBooks / search"]
        Upload["BookOrbitUploadClient<br/>targets / upload / adopted"]
        Delete["BookOrbitDeleteClient<br/>delete"]
    end

    subgraph "Networking"
        Session["BookOrbitSession<br/>token / authorized"]
        Auth["BookOrbitAuth<br/>login / refresh / logout"]
        Http["BookOrbitHttp"]
    end

    subgraph "Identity"
        Scope["BookOrbitScope<br/>fingerprint / remoteId"]
        Url["BookOrbitUrl<br/>baseUrlCandidates / api"]
        Context["BookOrbitRequestContext<br/>epoch guard"]
    end

    subgraph "Persistence"
        Binding["BookOrbitBinding<br/>chosen file id"]
        LocalPos["BookOrbitLocalPositionWriter"]
    end

    subgraph "Reader collaboration"
        FileSrc["BookOrbitFileSource<br/>download request"]
        Adopted["BookOrbitAdoptedSource<br/>digest proof"]
        Status["BookOrbitStatusSync"]
        PosSync["BookOrbitPositionSync"]
    end

    Setup --> Auth
    Setup --> Session
    Catalog --> Http
    Upload --> Http
    Delete --> Http
    FileSrc --> Session
    Session --> Auth
    Setup --> Url
    Catalog --> Url
    Upload --> Url
    Delete --> Url
    Catalog --> Binding
    LocalPos --> Binding
    Upload --> Binding
    Status --> Adpoted
    Status --> Binding
    PosSync --> Binding
    Scope --> Url
    Context --> Url
```

**Diagram sources**
- [BookOrbitSetupClient.kt:1-306](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitSetupClient.kt#L1-L306)
- [BookOrbitCatalogClient.kt:1-361](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitCatalogClient.kt#L1-L361)
- [BookOrbitUploadClient.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitUploadClient.kt#L1-L200)
- [BookOrbitDeleteClient.kt:1-92](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitDeleteClient.kt#L1-L92)
- [BookOrbitSession.kt:1-378](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitSession.kt#L1-L378)
- [BookOrbitAuth.kt:1-137](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitAuth.kt#L1-L137)
- [BookOrbitScope.kt:1-97](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitScope.kt#L1-L97)
- [BookOrbitUrl.kt:1-138](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitUrl.kt#L1-L138)
- [BookOrbitRequestContext.kt:1-43](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitRequestContext.kt#L1-L43)
- [BookOrbitBinding.kt:1-161](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrBitBinding.kt#L1-L161)
- [BookOrbitFileSource.kt:1-53](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitFileSource.kt#L1-L53)
- [BookOrbitAdoptedSource.kt:1-145](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitAdoptedSource.kt#L1-L145)
- [BookOrbitStatusSync.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitStatusSync.kt#L1-L200)
- [BookOrbitPositionSync.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitPositionSync.kt#L1-L200)

**Section sources**
- [0038-bookorbit-as-a-remote-provider.md:1-167](file://docs/adr/0038-bookorbit-as-a-remote-provider.md#L1-L167)
- [BookOrbitSession.kt:1-20](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitSession.kt#L1-L20)

## Core Components

### Authentication and session lifecycle

`BookOrbitSession` is the single place where a BookOrbit access token is minted, renewed and spent. BookOrbit is the first provider whose credential expires on its own: the access token lasts about fifteen minutes and the refresh token lasts a week, and every refresh replaces the refresh token. Two consequences drive the design.

First, **renewal is serialised**. Two refreshes spending the same refresh token leave one caller holding a session the server has already forgotten; everything goes through the `renewing` mutex so only one refresh is in flight per connection at a time. Second, **a write is conditional**. A refresh that finishes after the reader switched accounts must not put its tokens onto the new account. The cached row carries the epoch it was read under, and a write whose `WHERE` no longer matches is dropped rather than retried — implemented via `serverDao.rotateOrbitTokens(..., expected = server.orbitRefreshCipher)`.

A third subtlety: **tokens refused by the server are remembered separately**, because a stated expiry may still be in the future when a session is revoked or the clock disagrees, and re-reading the row would hand the same rejected token straight back. `noteRejection` and `invalidate` clear it, and `afterRejection` is used by OkHttp's authenticators after a download or cover is rejected.

`BookOrbitSession.authorized` wraps any block with a retry: the requested operation is tried once, and if the server returns `401 Unauthorised` the rejected token is discarded and the block is retried with a fresh token. The block must be safe to repeat. Downloads and covers reach the session this way precisely because they run on threads (the downloader, the image loader) where a blocking token lookup at the last moment is the only point before megabytes of data is transferred where an expired token can still be detected.

`BookOrbitAuth` exposes the sign-in routes directly, without touching any session — because setup must probe a candidate address with the password the reader just typed, and that attempt cannot touch the session the connected account already uses. `login` sends `clientKind: "native"` to get refresh tokens in the response body instead of cookies, and `refresh` trades the refresh token for a fresh pair, carrying the next refresh token in the reply since it is replaced on every use.

| Operation | Route | Credential needed | Notes |
|---|---|---|---|
| Sign in | `POST /auth/login` | username + password + deviceLabel | Returns access token, refresh token, expiration times and user object |
| Renew | `POST /auth/refresh` | refreshToken | Replaces the refresh token on every use |
| Logout | `POST /auth/logout` | refreshToken | Best effort; failure never fails the caller |
| Me | `GET /auth/me` | accessToken | Used to validate and discover account identity and permissions |
| App info | `GET /app-info` | none | Advisory only; not required for capability discovery |

**Section sources**
- [BookOrbitSession.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitSession.kt#L1-L200)
- [BookOrbitSession.kt:201-378](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitSession.kt#L201-L378)
- [BookOrbitAuth.kt:1-137](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitAuth.kt#L1-L137)

### Capability discovery

`BookOrbitSetupClient` probes an address, signs in if credentials were supplied, validates that the answer is actually a BookOrbit installation, and maps the account's permission set into `ServerCapabilities`. Capability refresh uses the live session's mutex rather than going directly against the network, so it cannot race a catalog or download renewal and rotate the database token while the session still holds the old one.

The capability probe reads `/api/v1/auth/me` and inspects two fields. `permissions` is a JSON array of strings; a superuser supplies `*`, which `permits` treats as every possible permission. Mapping rules are:

| Remote field | Local capability | Meaning to the reader |
|---|---|---|
| `library_download` | `canDownload` | Covers and EPUB downloads |
| `library_upload` | `canUpload` | Uploading from this device |
| `library_delete_books` | `canDelete` | Deleting a book and all its formats |
| `library_edit_metadata` | `canManageLibrary` | Editing book metadata |

The response also carries `accountId`, `displayName`, and the token set stored in the account row. Note that `/api/v1/app-info` is advisory only — the actual capability decisions above come from `permissions`, not from app-level feature flags.

```mermaid
flowchart TD
    Start(["connect / reconnect"]) --> Candidates["Strip known API suffix,<br/>walk parent paths up to 6 candidates"]
    Candidates --> Found{"Any candidate answers?"}
    Found -->|No| Fail("WrongServer / Unreachable")
    Found -->|Yes| ProbeOne["Attempt signIn or<br/>session-backed /auth/me"]
    ProbeOne --> IsBook{"id present AND<br/>(username OR permissions)"}
    IsBook -->|No| WrongServer("WrongServer")
    IsBook -->|Yes| Capabilities["Read /auth/me and map permissions"]
    Capabilities --> Result(["SetupResult.Success(ServerCapabilities)"])
```

**Diagram sources**
- [BookOrbitSetupClient.kt:50-200](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitSetupClient.kt#L50-L200)
- [BookOrBitSetupClient.kt:201-306](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitSetupClient.kt#L201-L306)

**Section sources**
- [BookOrBitSetupClient.kt:1-306](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitSetupClient.kt#L1-L306)

### Catalogue browsing and search

`BookOrbitCatalogClient.allBooks` walks one route, `POST /api/v1/books/query`. The server already scopes results to the libraries the signed-in account may see, so there is no per-library loop and no per-shelf walk. Pages start at zero and are capped at two hundred; the client also caps the walk at `MAX_PAGES = 200` (so at most 40,000 entries), reporting the walk incomplete when the hard cap is hit.

Two responsibilities belong to this client rather than a plain mapper:

1. **It refuses to list a book it cannot open.** BookOrbit holds audiobooks, comics and podcasts beside its EPUBs. A card with no usable EPUB file is skipped rather than shown as a tile that fails on tap. The optional server-side filter `"format": {"operator": "includesAny", "value": ["epub"]}` is attempted first; if the server replies `400 Bad Request` the whole walk restarts without the filter, and that rejection is cached for later pages too.
2. **It remembers which file a book is read as.** The file id is what a download, a position and a session all name. If a binding already exists, the chosen file is preserved even if the server promoted a different EPUB primary; if the bound file has vanished the book keeps its identity but loses its download link, recorded as `BookOrbitBindingState.MISSING` rather than being silently moved.

Search runs `POST /api/v1/books/query` with a `q` field and a page size of 50. Because a search result is not yet in the library, bindings are not persisted from search results — picking an edition here must not force a later adoption into keeping it.

```mermaid
sequenceDiagram
    participant Caller as "Caller"
    participant Catalog as "BookOrbitCatalogClient"
    participant Server as "BookOrbit /api/v1/books"
    participant DB as "BookOrBitBindingDao"

    Caller->>Catalog: allBooks(baseUrl, credentials, onPage)
    Catalog->>DB: check current connection
    Catalog->>Server: POST /books/query {page:0, size:200, sort:title asc}
    Server-->>Catalog: cards + total
    Catalog->>DB: heldUrls for each card
    Catalog->>DB: bindIfUnbound(proposed binding)
    Catalog-->>Caller: RemoteBook list (EPUB-only)
    Catalog->>Server: POST /books/query {page:1,...}
    Server-->>Catalog: cards
    alt empty page or enough books
        Catalog-->>Caller: CatalogWalk(complete=true)
    else more pages
        Catalog->>Server: POST ...
    end
```

**Diagram sources**
- [BookOrBitCatalogClient.kt:60-200](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitCatalogClient.kt#L60-L200)
- [BookOrBitCatalogClient.kt:201-361](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitCatalogClient.kt#L201-L361)

**Section sources**
- [BookOrBitCatalogClient.kt:1-361](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitCatalogClient.kt#L1-L361)

### Resumable-ish downloads

`BookOrBitFileSource` asks BookOrbit for a book's bytes. The file id comes from the stored binding through `Book.downloadHref`, which the app wrote when it chose the file — not from the server's idea of which EPUB is primary today. A book whose chosen file has gone from the server has no link and returns "nothing to fetch".

Because the request is built on the worker's IO thread and the session lookup is intentionally blocking there, the download is the one place where an expired token can be detected before megabytes flow. The transport disables redirect following entirely, because an authenticated redirect is another server's decision about where a bearer goes; the canonical address is stored instead of being followed. BookOrbit's `GET /api/v1/books/files/{fileId}/download` sets `Accept-Ranges` but does not implement range requests, so an interrupted transfer is restarted from scratch. This is documented explicitly in the ADR as an upstream limitation worth filing.

```mermaid
flowchart TD
    Start(["download(book)"]) --> Href{"Book.downloadHref<br/>has fileId?"}
    Href -->|No| NoFile("Return null — nothing to fetch")
    Href -->|Yes| Build["Build GET /api/v1/books/files/{fileId}/download<br/>attach BookOrbitRequestContext tag"]
    Build --> Token["Blockingly ask session.token()<br/>on worker IO thread"]
    Token --> Ok{"Token valid?"}
    Ok -->|No| Reject["session.afterRejection(rejected)"]
    Reject --> Token
    Ok -->|Yes| Fetch["RemoteHttp.newCall(request).execute()"]
    Fetch --> Done(["InputStream returned"])
```

**Diagram sources**
- [BookOrBitFileSource.kt:1-53](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitFileSource.kt#L1-L53)

**Section sources**
- [BookOrBitFileSource.kt:1-53](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitFileSource.kt#L1-L53)

### Exact position synchronisation

Exact CFI sync is the deepest part of the provider. It rests on three facts that the ADR records plainly.

First, **positions are written against a selected file**. BookOrbit keeps the EPUB, a JPEG cover and an OPF sidecar on the same record, and a rescan can make a different EPUB the primary one. Liseur writes reading positions and highlights against *a file*, so the file is chosen once and written into `book_orbit_binding`; a refresh reads that choice back rather than choosing again, and a bound file the server no longer offers keeps its identity and loses its download link.

Second, **a text write is authoritative**. Readium's `ExactLocatorAnchor` uses a selector and text quote, so outgoing CFIs are paired with the exact saved local revision. In `saveProgress`, a text write speaks for the text position outright, including clearing a CFI that was not sent. Pushing a percentage-only position would therefore **delete the exact position the web reader had recorded** for every book touched, so such pushes are blocked until a verified CFI exists.

Third, **a server place that already has no CFI is read, never written**. Liseur opens at it as an approximate fraction and agrees it on the reader's first saved move, which is then pushed with a CFI. Any other percentage-only place is offered to the open reader as an approximate catch-up and pushed over once the reader follows or declines it.

`sycnAbility = EXACT` describes this precision. `syncAll` walks the `book_orbit_binding` table page by page (bounded by `PAGE_SIZE + 1`), skipping bindings that have been removed, rebound or changed state or format since the traversal was captured. Each step is guarded by `checkConnection`, which throws if the reader signed out and signed in on the same address while work was queued. Traversal state is durable across process boundaries so a continuation never starts work for a replacement connection.

`BookOrBitLocalPositionWriter.save` persists the local locator and its verified CFI inside one transaction. It pairs the CFI with the binding that produced it — checking `context.bookUrl`, `candidate.locatorJson`, canonical href equality, the current server context and the current binding row — and discards anything stale or mismatched. The approximate-baseline agreements, pull agreements and decline agreements are all committed in that same transaction so a restart cannot separate them.

`BookOrBitPositionSync` additionally runs status sync around position work when explicit finished overrides are involved, and `BookOrBitStatusSync.sync` reconciles the book-level status independently of its saved passage, using `PATCH /api/v1/books/{id}/status` with one-shot semantics: the server-side route replaces progress-derived fields, so there is no conditional write on progress and a concurrent read elsewhere would be lossy. `BookOrBitStatusMapping` converts between Liseur's `FinishedOverride` values and BookOrbit's string states: `read`, `unread`, `want_to_read`, `on_hold`, `abandoned`, and `reading` (only when progression is non-zero and maps to `ReadingStatus.READING`). Automatic/manual source distinction matters: a `manual` override wins unconditionally; a `auto` status coming from the server is adopted into the local finished state.

```mermaid
stateDiagram-v2
    [*] --> Unbound : "catalog binds file id"
    Unbound --> Selected : "first EPUB chosen"
    Selected --> Downloaded : "bytes fetched"
    Selected --> Missing : "server no longer offers file"
    Downloaded --> Downloaded : "refresh preserves binding"
    Missing --> Missing : "identity kept, download link lost"
    Selected --> Selected : "revision bumped on change"
```

**Diagram sources**
- [BookOrBitBinding.kt:1-161](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrBitBinding.kt#L1-L161)

```mermaid
sequenceDiagram
    participant Reader as "Reader"
    participant Writer as "BookOrbitLocalPositionWriter"
    participant DB as "LiseurDatabase"
    participant Sync as "BookOrbitPositionSync"
    participant Status as "BookOrbitStatusSync"
    participant Api as "BookOrbit /api/v1"

    Reader->>Writer: save(update, status)
    Writer->>DB: recordLocal(progress)
    Writer->>DB: commit approximate / pull / decline agreements
    Writer->>DB: verify candidate against current binding
    Writer->>DB: write BookOrBitLocalCfi
    Reader->>Sync: sync(context, allowPush)
    Sync->>Status: syncStatus if explicit override
    Sync->>Api: PATCH /api/v1/books/{id}/status
    Sync->>Api: GET /api/v1/books/{id} for preflight
    Sync->>Api: POST /api/v1/books/files/{fileId}/progress
    Api-->>Sync: acknowledged or uncertain
```

**Diagram sources**
- [BookOrBitLocalPositionWriter.kt:1-75](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitLocalPositionWriter.kt#L1-L75)
- [BookOrBitStatusSync.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitStatusSync.kt#L1-L200)
- [BookOrBitPositionSync.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitPositionSync.kt#L1-L200)

**Section sources**
- [BookOrBitLocalPositionWriter.kt:1-75](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitLocalPositionWriter.kt#L1-L75)
- [BookOrBitPositionSync.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitPositionSync.kt#L1-L200)
- [BookOrBitStatusSync.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitStatusSync.kt#L1-L200)
- [BookOrBitStatusMapping.kt:1-50](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitStatusMapping.kt#L1-L50)

### Upload capabilities, chunked sessions and linking

`BookOrBitUploadClient` sends a book as a resumable upload session: create it, send bytes in chunks starting at the offset the server reports, then ask it to import. The session is named by an idempotency key derived from what is being sent — scope, book URL, library id, filename, size and sha256 — so a worker that died halfway through asks for the same key again, is handed the same session back and carries on from the server's offset instead of starting over or storing the book twice.

Capability discovery drives targets: `targets` returns no libraries when `canUpload` is absent, and returns only folders accepting EPUBs sorted by id. `maxFileSizeBytes` and `chunkSize` come from the same capability query and gate large uploads.

Linking happens only after the server file is proved, by size and then by digest if size is ambiguous. The SHA-256 is stored in `book_orbit_binding.localSha256` and nowhere else; `holdsUploaded` compares the current local file against it. When proof fails the book is reported as uploaded but unlinked, and nothing is guessed — `forgetId` will refuse to delete it. The client cycles through bounded generations of the idempotency key when the server rejects an existing session, giving up after `MAX_GENERATIONS`.

```mermaid
flowchart TD
    Start(["upload(folder, file, sha256)"]) --> Valid["Validate folderId and accountKey"]
    Valid --> SizeCheck{"size > 0 ?"}
    SizeCheck -->|No| Rejected("Rejected(null)")
    SizeCheck -->|Yes| Cap["Query capabilities<br/>maxFileSizeBytes, chunkSize"]
    Cap --> TooLarge{"over maxFileSizeBytes?"}
    TooLarge -->|Yes| TooLargeR("TooLarge")
    TooLarge -->|No| BuildKey["idempotencyKey(scope, bookUrl,<br/>libraryId, filename, size, sha256)"]
    BuildKey --> Session["session(context, key, sent)"]
    Session --> NextGen{"NextGeneration?"}
    NextGen -->|Yes| BuildKey
    NextGen -->|No| Adoptable["adoptable(accountId, bookId, sent)"]
    Adoptable --> Prove{"size match and<br/>digest match?"}
    Prove -->|Yes| Link["Write binding with localSha256<br/>state=SELECTED"]
    Prove -->|No| Unlinked("Uploaded but unlinked")
```

**Diagram sources**
- [BookOrBitUploadClient.kt:70-200](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitUploadClient.kt#L70-L200)

**Section sources**
- [BookOrBitUploadClient.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitUploadClient.kt#L1-L200)

### Deletion and cascading effects

`BookOrBitDeleteClient.delete` removes a BookOrbit book, not a file. The request takes the book, and every format of it, its cover and every reader's progress go with it. The confirmation says so explicitly. The id sent is the one in the entry's own scoped identity, validated against `bo_{fingerprint(baseUrl, accountId)}_` — BookOrbit numbers its books per installation, so the same integer on another server or under another login is somebody else's book.

Before posting, the binding is compared: a binding that names a different book is a disagreement about what this entry is, and deleting either would be a guess, so the deletion is abandoned. Accepted codes are `204`, `200` and `404` (not found is treated as success, because a retry after a lost answer lands here). On refusal, `forgetDeleted` removes the binding locally along with everything cascading from it. The dialog warns that the action deletes all formats, cover and reader progress.

**Section sources**
- [BookOrBitDeleteClient.kt:1-92](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitDeleteClient.kt#L1-L92)

### Identity normalisation and file binding

BookOrbit numbers its books per installation, starting again at one. A bare integer therefore names a different book on another installation, and because a downloaded book keeps its `books.url` when a server is disconnected, a bare id would let one server's book adopt the row, the file and the reading history of another's — the same hazard `OpdsScope` exists for. `BookOrBitScope.fingerprint(baseUrl, accountId)` produces a short hex digest of a length-delimited material string combining the canonical base URL and the account id, so two spellings cannot accidentally concatenate into the same material. The whole name is `[a-z0-9_]`, because `books.remote_uuid` is also spelled into a filename by the download repository.

The identity written into `books.remote_uuid` and behind `ServerKind.BOOKORBIT.remoteUrl` into `books.url` is `${PREFIX}_${fingerprint(baseUrl, accountId)}_${bookId}`. Canonical base URLs lowercase the scheme and host while preserving whatever reverse-proxy prefix the reader is actually reaching the server under, dropping the trailing slash so both spellings of one server map to the same scope. `sameServer` then decides whether a move kept the account apart from a different server entirely.

`BookOrBitBinding` is keyed by `account_key` plus `book_url`, because the same book URL can outlive a change of account and a file id means something only to the installation that issued it. `bindIfUnbound` chooses the first edition seen and leaves subsequent overlaps alone, so a refresh that finds a different primary EPUB cannot move reading already attached to the current one — changing the file is the reader's decision.

`BookOrBitAdoptedSource.holdsUploaded` answers whether a locally-owned book still holds the bytes the server took. It opens the URI, hashes the bytes, and compares both hash and stamp. Results are cached per book for five minutes (`VERIFIED_FOR_MS`) against the stamp, so a sync on every page turn does not read the full file each time. A replaced file is also remembered, so a race that swapped bytes mid-read does not keep asserting the wrong thing.

```mermaid
classDiagram
    class BookOrBitScope {
        +fingerprint(baseUrl, accountId) String
        +remoteId(baseUrl, accountId, bookId) String
        +canonicalBase(baseUrl) String
        +sameServer(first, second) Boolean
    }

    class BookOrBitBinding {
        +accountKey String
        +bookUrl String
        +bookId Long
        +fileId Long?
        +fileFormat String?
        +fileSize Long?
        +fileName String?
        +revision Long
        +state String
        +updatedAt Long
        +localSha256 String?
        +stateValue BookOrBitBindingState
    }

    class BookOrBitAdoptedSource {
        +stamp(uri) Stamp
        +open(uri) InputStream
        +holds(bookUrl, uri, expected) Boolean
        +holdsUploaded(database, context) Boolean
        +spool(uri, dir) File
    }

    class BookOrBitBindingDao {
        +get(accountKey, bookUrl) BookOrBitBinding
        +bindIfUnbound(binding) BookOrBitBinding
        +write(binding) void
        +unlinkedUploads(accountKey) List
    }

    BookOrBitBindingDao --> BookOrBitBinding : "persists"
    BookOrBitAdoptedSource --> BookOrBitBindingDao : "reads digest"
    BookOrBitScope ..> BookOrBitBinding : "scopes bookUrl"
```

**Diagram sources**
- [BookOrBitScope.kt:1-97](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitScope.kt#L1-L97)
- [BookOrBitBinding.kt:1-161](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrBitBinding.kt#L1-L161)
- [BookOrBitAdoptedSource.kt:1-145](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitAdoptedSource.kt#L1-L145)

**Section sources**
- [BookOrBitScope.kt:1-97](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitScope.kt#L1-L97)
- [BookOrBitBinding.kt:1-161](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrBitBinding.kt#L1-L161)
- [BookOrBitAdoptedSource.kt:1-145](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitAdoptedSource.kt#L1-L145)

## Architecture Overview

The provider separates four concerns cleanly: connection handling, catalog operations, mutation operations (upload and delete) and position/status reconciliation. Every HTTP call flows through `BookOrBitHttp`, which carries a `BookOrBitRequestContext` capturing the account, the connection epoch and the baseUrl at request construction time. This epoch guard is what stops a queued catalog page or cover from being re-sent under a new account after the reader switches connections.

```mermaid
graph LR
    UI["Reader UI"] --> SetupClient["BookOrBitSetupClient"]
    UI --> CatalogClient["BookOrBitCatalogClient"]
    UI --> UploadClient["BookOrBitUploadClient"]
    UI --> DeleteClient["BookOrBitDeleteClient"]
    SetupClient --> Session["BookOrBitSession"]
    CatalogClient --> Http["BookOrBitHttp"]
    UploadClient --> Http
    DeleteClient --> Http
    Http --> Context["BookOrBitRequestContext"]
    Session --> Auth["BookOrBitAuth"]
    SetupClient --> Auth
    Http --> Server[("BookOrbit /api/v1")]
```

**Diagram sources**
- [BookOrBitSetupClient.kt:1-306](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitSetupClient.kt#L1-L306)
- [BookOrBitCatalogClient.kt:1-361](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitCatalogClient.kt#L1-L361)
- [BookOrBitUploadClient.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitUploadClient.kt#L1-L200)
- [BookOrBitDeleteClient.kt:1-92](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitDeleteClient.kt#L1-L92)
- [BookOrBitSession.kt:1-378](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitSession.kt#L1-L378)
- [BookOrBitRequestContext.kt:1-43](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitRequestContext.kt#L1-L43)

## Detailed Component Analysis

### Authentication flow

```mermaid
sequenceDiagram
    participant User as "User"
    participant Setup as "BookOrBitSetupClient"
    participant Auth as "BookOrBitAuth"
    participant Session as "BookOrBitSession"
    participant Server as "BookOrbit /api/v1"

    User->>Setup: connect(baseUrl, Basic(username,password))
    Setup->>Setup: baseUrlCandidates(normalise)
    Setup->>Server: POST /auth/login
    Server-->>Setup: accessToken, refreshToken, user
    Setup->>Setup: capabilities(GET /auth/me)
    Setup-->>User: ServerCapabilities
    Setup->>Session: adopt(server, access, expires, refresh, sessionId)
    Session->>Server: POST /auth/refresh (later)
    Server-->>Session: new accessToken + new refreshToken
    Session->>Server: POST /auth/logout (on close)
```

**Diagram sources**
- [BookOrBitSetupClient.kt:60-120](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitSetupClient.kt#L60-L120)
- [BookOrBitAuth.kt:40-90](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitAuth.kt#L40-L90)
- [BookOrBitSession.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitSession.kt#L1-L120)

### Connection example

A concrete connection path is: read the raw URL, pass it through `BookOrBitUrl.baseUrlCandidates` to strip known API suffixes and walk parent paths, then probe each candidate. If the credential is `Basic`, `signIn` calls `BookOrBitAuth.login` with `clientKind: "native"` and a device label truncated to 100 characters. If a prior connection carried a refresh token naming the same normalised address, `renewThroughSessionOrDirect` obtains a fresh token through the session's mutex and calls `/auth/me` instead of signing in again, avoiding the costly password exchange. If the credential is already a `Bearer`, only `/auth/me` is consulted.

The result is then validated with `isBookOrbit(user)`, which requires an `id` field and either `username` or `permissions`. Anything that answers 200 to anything must be tested this way. Finally `capabilities` maps the `permissions` array (treating `*` as superuser) into `ServerCapabilities` and returns `SetupResult.Success`.

```mermaid
flowchart TD
    Enter(["probe(baseUrl, credentials, prior)"]) --> Strip["baseUrlCandidates(strip API suffix, walk parents)"]
    Strip --> Empty{"candidates empty?"}
    Empty -->|Yes| FailWS["Failure(WrongServer)"]
    Empty -->|No| Loop["for each candidate"]
    Loop --> CredType{"credentials type?"}
    CredType -->|Basic| Login["POST /auth/login -> user + tokens"]
    CredType -->|HasPriorRefreshSameAddr| Me["session.authorized -> GET /auth/me"]
    CredType -->|Bearer| Me
    CredType -->|Other| BadCred["Failure(BadCredentials)"]
    Login --> Validate{"isBookOrbit(user)?"}
    Me --> Validate
    Validate -->|No| WrongServer["Failure(WrongServer)"]
    Validate -->|Yes| Caps["capabilities(baseUrl, user, tokens)"]
    Caps --> Success(["Probe.Ok(capabilities)"])
    BadCred --> CheckNext{"other candidates?"}
    WrongServer --> CheckNext
    CheckNext -->|More| Loop
    CheckNext -->|None| Worst["Return worst failure"]
```

**Diagram sources**
- [BookOrBitSetupClient.kt:80-160](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitSetupClient.kt#L80-L160)
- [BookOrBitSetupClient.kt:160-200](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitSetupClient.kt#L160-L200)

### Catalog scan example

A scan builds `POST /books/query` with a title-ascending sort, `pagination.page = 0`, `pagination.size = 200`, `collapseSeries = false`, and an EPUB filter that is only added if the server accepts it. The body becomes `JSONObject` fields: `sort`, `pagination`, `collapseSeries`, optionally `q` (non-blank) and `filter`. For each page, held URLs are looked up for every card, then `cardFor` produces a `RemoteBook`, persisting the binding under the local URL only if it is still unbound and the account has not changed. The page is reported to the caller via `onPage`, and iteration continues until either an empty page, `page * size >= total`, or `MAX_PAGES = 200` is reached.

```mermaid
flowchart TD
    Start(["allBooks(baseUrl, credentials, onPage)"]) --> Conn["Get RemoteServer, build BookOrBitRequestContext"]
    Conn --> Page0["fetchPage(context, 0, qi=null, filtered=true)"]
    Page0 --> Parse["parsePage(cards)"]
    Parse --> Held["heldUrls -> Map<remoteId, bookUrl>"]
    Held --> Cards["mapNotNull: cardFor(context, server, card, persistBinding=true)"]
    Cards --> Emit["onPage(mapped) + add refs"]
    Emit --> More{"more pages?"}
    More -->|Yes| NextPage["fetchPage(page+1, ...)"]
    More -->|No| Snapshot["return CatalogWalk(complete, snapshot)"]
    Page0 -.-> FilterFail{"400 on first page with filter?"}
    FilterFail -->|Yes| RetryNoFilter["useFilter=false, retry page 0 without filter"]
```

**Diagram sources**
- [BookOrBitCatalogClient.kt:75-140](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitCatalogClient.kt#L75-L140)
- [BookOrBitCatalogClient.kt:140-200](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitCatalogClient.kt#L140-L200)

### Upload example

An upload begins by stripping the `TARGET_PREFIX` from `folderId` and validating it is a positive long; anything else fails immediately. The account key is verified to match the context's server account — this is the one check preventing a book from being sent to another reader's library on the same server. If `caps.maxFileSizeBytes` is present and exceeded, the upload is rejected rather than attempted. Then the idempotency key is composed and the session loop begins.

Inside `session`, every turn acts on the session as the server last described it, never on what the client thinks happened. An answer lost on the way back is read back rather than assumed. Steps include negotiating chunk size, uploading chunks up to `sent.chunkSize`, requesting import, adopting the resulting book, and proving the uploaded file by size and digest. A `NextGeneration` result signals the server rejected the current key (likely due to a conflicting active session); the client increments the generation counter and retries, bounded by `MAX_GENERATIONS`.

### Deletion example

A deletion validates that the current server is a BookOrbit server with the same base URL, extracts the book id from the scoped remote uuid (prefix `bo_${fingerprint(baseUrl, accountId)}_`), checks that the binding — if present — names exactly that id, and then sends `DELETE /books` with a `bookIds` array containing only that id. Codes `204`, `200` and `404` all resolve to `Deleted`; `403` to `NotAllowed`; anything else to `Failed`. `forgetDeleted` unconditionally clears the binding afterwards, because everything cascading from the deleted book goes with it.

## Dependency Analysis

The provider has deliberately low external coupling beyond the shared remote layer. `BookOrBitHttp` is the single outbound dependency, wrapping OkHttp calls. `BookOrBitSession` depends on `RemoteServerDao` for token rotation and on `BookOrBitAuth` for the sign-in routes. `BookOrBitCatalogClient` depends on `BookOrBitBindingDao` and `RemoteServerDao`. `BookOrBitUploadClient` depends on all three — `BookOrBitHttp`, `RemoteServerDao` and `BookOrBitBindingDao`. `BookOrBitDeleteClient` mirrors that trio minus the HTTP wrapper. `BookOrBitLocalPositionWriter` depends on `LiseurDatabase`. `BookOrBitAdoptedSource` depends on `LiseurDatabase` and the Android content resolver. `BookOrBitStatusSync` depends on `BookOrBitStatusClient` and `BookOrBitCfiRepository`.

```mermaid
graph TD
    Auth["BookOrBitAuth"] --> Http["RemoteHttp"]
    Setup["BookOrBitSetupClient"] --> Auth
    Setup --> Session["BookOrBitSession"]
    Session --> Auth
    Session --> Dao["RemoteServerDao"]
    Catalog["BookOrBitCatalogClient"] --> Http
    Catalog --> Bind["BookOrBitBindingDao"]
    Catalog --> Dao
    Upload["BookOrBitUploadClient"] --> Http
    Upload --> Bind
    Upload --> Dao
    Delete["BookOrBitDeleteClient"] --> Http
    Delete --> Bind
    Delete --> Dao
    Position["BookOrBitPositionSync"] --> Exchange["BookOrBitPositionExchange"]
    Position --> Bind
    Position --> Traverse["BookOrBitPositionTraversalDao"]
    Status["BookOrBitStatusSync"] --> CfiRepo["BookOrBitCfiRepository"]
    Status --> Dao
    PositionWriter["BookOrBitLocalPositionWriter"] --> Database["LiseurDatabase"]
    Adopted["BookOrBitAdoptedSource"] --> Database
```

**Diagram sources**
- [BookOrBitAuth.kt:1-137](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitAuth.kt#L1-L137)
- [BookOrBitSetupClient.kt:1-306](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitSetupClient.kt#L1-L306)
- [BookOrBitCatalogClient.kt:1-361](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitCatalogClient.kt#L1-L361)
- [BookOrBitUploadClient.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitUploadClient.kt#L1-L200)
- [BookOrBitDeleteClient.kt:1-92](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitDeleteClient.kt#L1-L92)
- [BookOrBitPositionSync.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitPositionSync.kt#L1-L200)
- [BookOrBitStatusSync.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitStatusSync.kt#L1-L200)

There are no circular imports within the package: the flow is strictly downward from clients through `BookOrBitHttp` to the server, with `BookOrBitSession` as the only shared mutable holder and `BookOrBitRequestContext` as the immutable request ownership ticket. The only indirect loop is that `BookOrBitCatalogClient` and `BookOrBitLocalPositionWriter` both touch `BookOrBitBindingDao`, but they do so through different DAO methods with different intents (read-and-bind versus verify-and-persist).

**Section sources**
- [BookOrBitCatalogClient.kt:1-361](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitCatalogClient.kt#L1-L361)
- [BookOrBitLocalPositionWriter.kt:1-75](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitLocalPositionWriter.kt#L1-L75)
- [BookOrBitBinding.kt:1-161](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookOrBitBinding.kt#L1-L161)

## Performance Considerations

Several behaviours trade a small amount of additional work for correctness or resilience.

- **Catalog scanning is paginated at 200 per page with a hard cap of 200 pages.** This bounds memory and network cost for any plausible personal library. The walk is reported incomplete when the cap is hit, so callers never act on partial data.
- **EPUB filtering is attempted server-side first.** The `format includesAny epub` filter avoids downloading full cards for non-EPUB holdings on large shelves. If the server returns `400`, the whole walk restarts without the filter, caching the failure for later pages.
- **Token freshness is cheap.** `inHand` short-circuits on `cached.accessExpiresAt - now() > SKEW_MS` before any decryption or network round trip, so cold starts after a successful write do not trigger a refresh. `SKEW_MS` is 60 seconds, which is longer than any request this app makes.
- **Cover and download tokens are resolved lazily.** `cachedBearer()` and `cachedCredentialsForUrl()` return only when the cached access token is still fresh, so stale credentials are never sent and the cost of building a credential is deferred to the interceptor.
- **Digest verification of uploaded books is cached for five minutes** (`VERIFIED_FOR_MS`) against the URI's size and modification-time stamp, preventing a full file read on every page turn during position sync.
- **Renewals are serialised per connection**, so heavy catalog or download batches do not each spend a refresh. The `withLock` around `refresh` also lets a waiting caller pick up a token a peer already obtained.
- **Traversals are durable.** `BookOrBitPositionTraversal` persists the last visited `afterUrl`, succeeded flag and last failure reason, so a restart or service rotation resumes rather than restarting from zero.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide

### Token renewal failures

**Symptom:** downloads or covers repeatedly fail with `Unauthorised`, and the account appears disconnected even though the stored refresh token should be good.

**Cause and diagnosis:** A refresh that finishes after the reader switched accounts is supposed to drop its tokens, not overwrite the new account's. The audit is the `expected` clause passed to `serverDao.rotateOrbitTokens`; when it matches zero rows the token is dropped and a `SyncFailure.Unauthorised` propagates. Another common cause is a clock drift greater than `SKEW_MS`: `fresh(access, expiresAt)` treats a token as spent one minute before its stated expiry, which is intentional and prevents a request travelling over the boundary from failing late.

**Resolution steps:** verify the stored refresh ciphertext is non-empty and decrypts, confirm the connection's `orbitEpoch` matches the server row's, and re-sign in if the refresh token was rotated by another device or the server rejected the whole session. `Session.close` reads the refresh token from the row rather than the cache so a logout still works after a restart; a failed close is silent by design because the tokens are being discarded anyway.

**Section sources**
- [BookOrBitSession.kt:250-378](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitSession.kt#L250-L378)

### Permission errors

**Symptom:** catalogue or downloads work, but `canUpload`, `canDelete` or `canManageLibrary` report false.

**Cause and diagnosis:** These come purely from the `permissions` array returned by `/auth/me`. `*` is mapped to every capability; missing entries mean the account genuinely lacks them. A `403` from a mutation is surfaced as `SyncFailure.Forbidden` and mapped to `SetupFailure.BadCredentials` during setup, so a misconfigured admin role surfaces as a credential problem rather than a permission one.

**Resolution steps:** grant `library_upload`, `library_delete_books` and `library_edit_metadata` to the account. Confirm the mapping with `BookOrBitSetupClient.capabilities`, and note that `canUpload` returning false produces an empty target list rather than an error, which turns uploading off until the reader signs in again.

**Section sources**
- [BookOrBitSetupClient.kt:230-290](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitSetupClient.kt#L230-L290)

### Resync loops

**Symptom:** the library appears to keep rescanning or repushing position after position, or position sync stops mid-way and never resumes.

**Cause and diagnosis:** A resync loop usually comes from one of three things. First, a binding whose `bookId`, `fileId` or `revision` changed while a traversal was frozen is reported as `SyncFailure.PositionUnresolved` and the traversal is advanced past it rather than looping forever. Second, `uploadedBytesChanged` returns `SyncFailure.StatusUnresolved` when an uploaded book's local file was replaced — neither its status nor the server's crosses, and the correct fix is to re-upload. Third, a `StaleIdentity` or `StaleIdentity` failure means the owner or account of a row changed while sync was running; the sync simply aborts the current account's traversal.

**Resolution steps:** inspect the `book_orbit_binding` row for the affected book (accountKey, bookUrl, bookId, fileId, revision, state), ensure the traversal's `finished` flag reaches true so `setPositionSyncedAt` is recorded, and re-run `syncAll(carryingOn=false)` if the traversal itself corrupted.

**Section sources**
- [BookOrBitPositionSync.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitPositionSync.kt#L1-L200)
- [BookOrBitStatusSync.kt:150-200](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitStatusSync.kt#L150-L200)

### Identity collisions

**Symptom:** a book from one server or login appears in another's library, or highlights jump between books on the same shelf.

**Cause and diagnosis:** This only happens if the scoped fingerprint is being bypassed. `BookOrBitScope.remoteId` always prefixes the result with `bo_${fingerprint(baseUrl, accountId)}_`. Collisions are prevented by length-delimiting both the base URL and the account id before hashing, so the pathological case of address `https://a.example/1` with account `2` and address `https://a.example/12` with account `` do not collide. A collision normally indicates a manual edit to `books.remote_uuid` or a bug in `canonicalBase`.

**Resolution steps:** regenerate the scope for the affected books by re-scanning the library under the correct account; `book_orbit_scope` is recomputed on every catalog pass. Check `sameServer` on any migration logic, since a move under a new address is intentionally treated as a new scope.

**Section sources**
- [BookOrBitScope.kt:1-97](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitScope.kt#L1-L97)

### Interrupted downloads

**Symptom:** a download is resumed from the beginning after interruption rather than from the last byte received.

**Cause:** This is documented and expected. `GET /api/v1/books/files/{fileId}/download` sets `Accept-Ranges` but does not implement range requests, so an interrupted transfer restarts. Using `/serve`, which implements ranges, would bypass the `library_download` permission check, so it is not used as a shortcut.

**Resolution:** rely on the automatic token-retry path: `authorized` retries once after `401`, and `afterRejection` invalidates the refused token so a second download rebuilds the request with a fresh bearer. Do not expect resume-from-offset semantics.

**Section sources**
- [BookOrBitFileSource.kt:1-53](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitFileSource.kt#L1-L53)
- [0038-bookorbit-as-a-remote-provider.md:130-167](file://docs/adr/0038-bookorbit-as-a-remote-provider.md#L130-L167)

### Mismatched book identities

**Symptom:** `BookOrBitLocalPositionWriter` discards a CFI with "Discarded a stale or mismatched local CFI", or a status sync aborts with `StaleIdentity`.

**Cause:** The writer verifies six conditions together: `context.bookUrl` equals the update's book URL, the candidate's `locatorJson` matches, the canonical path resolves and agrees, the `request` still matches the database server row, and the `binding` still matches the row for that account and URL. Any break — a catalog refresh that changed the binding revision, a switch of connected account, or a local row edited by another app — causes the discard. Similarly, status sync refuses to proceed if `ownedByAnother` returns true or if the local status revision changed between capture and execution.

**Resolution:** re-open the book from the library so a fresh `capture` produces a context matching the current row. If the binding is orphaned, `BookOrBitBindingDao.unlinkedUploads` enumerates bindings whose remote-only book was removed, allowing cleanup.

**Section sources**
- [BookOrBitLocalPositionWriter.kt:40-75](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitLocalPositionWriter.kt#L40-L75)
- [BookOrBitStatusSync.kt:60-130](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitStatusSync.kt#L60-L130)

## Conclusion

The BookOrbit provider is a carefully bounded integration over a server whose credentials expire, whose book identifiers are per-installation integers, and whose APIs do not provide range downloads, conditional progress writes or idempotent annotation creation. Its design responds directly to those constraints.

Authentication is centralised in `BookOrBitSession`, which serialises renewals, remembers rejected tokens and refuses to overwrite another account's connection on a timed-out refresh. Capabilities are discovered from `permissions` on `/auth/me`, not from an advisory app-info endpoint, and are mapped to download, upload, delete and metadata-editing controls. Catalogue browsing is a single paginated query scoped to the signed-in account's libraries, with EPUB-only filtering and per-book file identity locked into `book_orbit_binding` before the server is trusted. Downloads are rebuilt per-request with a blocking token lookup on the worker thread so an expired token is caught before megabytes flow; interrupted transfers restart from the beginning because range support is absent. Exact CFI positions are accepted only when a verified local CFI is paired with the current binding revision, and incoming percentage-only placements are offered as approximate catch-ups rather than overwriting a CFI the web reader recorded. Uploads are idempotent by key, link back to the server file only after size-plus-digest proof, and carry a five-minute digest-verification cache so position sync stays responsive. Deletions validate the scoped book identity and cascade the binding away. And every persistent mutation survives a connection switch by writing against the epoch and refresh token it started with.

The two API limitations the maintainer declined to work around — no range downloads on the authenticated route, and no conditional write on progress — remain the ones worth filing upstream. Everything else in the provider documents what it can safely promise.

[No sources needed since this section summarizes without analyzing specific files]