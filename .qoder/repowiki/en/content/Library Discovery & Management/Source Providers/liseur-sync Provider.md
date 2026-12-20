# liseur-sync Provider

<cite>
**Referenced Files in This Document**
- [LiseurSyncServerSetup.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncServerSetup.kt)
- [LiseurSyncCatalogClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncCatalogClient.kt)
- [LiseurSyncPositionSync.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncPositionSync.kt)
- [LiseurSyncUploadClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncUploadClient.kt)
- [LiseurSyncDeleteClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncDeleteClient.kt)
- [LiseurSyncApi.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncApi.kt)
- [LiseurSyncHttp.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncHttp.kt)
- [LiseurSyncSettings.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncSettings.kt)
- [LiseurSyncSeriesClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncSeriesClient.kt)
- [WorkResolver.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/WorkResolver.kt)
- [RemoteStatsRefresh.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/RemoteStatsRefresh.kt)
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
The liseur-sync provider turns a remote liseur-sync server into a Liseur library, reading position log, settings backup store, and optional upload/delete target. Its design separates three ideas:

- Identity is established once through setup and remembered as a bearer token.
- Every operation first asks whether the current token allows it; refusal is surfaced as capability rather than hidden network noise.
- Reads are discoverable (catalog, positions, settings, insights) and writes reach only resources the caller is permitted to touch.

This document explains connection creation, token scope inspection, catalog browsing and search, book download, append-only position replay, upload orchestration, delete restrictions, personal series claims, per-device settings, audio streaming hooks, annotations, translations, vocabulary, insights, work identity, statistics refresh, and the HTTP layer. It also provides concrete example flows and common troubleshooting guidance.

## Project Structure
The implementation is grouped under one package. A small API object collects paths and scope names; an HTTP wrapper normalizes authorization, response parsing, and refusal mapping; feature clients implement protocol-specific responsibilities; and the setup client owns the credential lifecycle.

```mermaid
graph TB
    Setup["LiseurSyncServerSetup<br/>connect / reconnect"]
    Catalog["LiseurSyncCatalogClient<br/>folders / books / search"]
    Positions["LiseurSyncPositionSync<br/>cursor-based replay"]
    Upload["LiseurSyncUploadClient<br/>multipart epub upload"]
    Delete["LiseurSyncDeleteClient<br/>folder-bound delete"]
    Settings["LiseurSyncSettings<br/>per-device backup"]
    Series["LiseurSyncSeriesClient<br/>personal claims"]
    Resolver["WorkResolver<br/>work identity"]
    Http["LiseurSyncHttp<br/>sign / parse / reject"]
    Api["LiseurSyncApi<br/>paths & scopes"]
    Stats["RemoteStatsRefresh<br/>widget cache"]

    Setup --> Http
    Catalog --> Http
    Positions --> Http
    Upload --> Http
    Delete --> Http
    Settings --> Http
    Series --> Http
    Resolver --> Http
    Stats --> Http

    Http --> Api
    Catalog --> Api
    Upload --> Api
    Delete --> Api
    Settings --> Api
    Series --> Api
    Positions --> Api
    Stats --> Api
```

**Diagram sources**
- [LiseurSyncServerSetup.kt:30-200](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncServerSetup.kt#L30-L200)
- [LiseurSyncCatalogClient.kt:32-133](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncCatalogClient.kt#L32-L133)
- [LiseurSyncPositionSync.kt:80-138](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncPositionSync.kt#L80-L138)
- [LiseurSyncUploadClient.kt:35-184](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncUploadClient.kt#L35-L184)
- [LiseurSyncDeleteClient.kt:28-71](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncDeleteClient.kt#L28-L71)
- [LiseurSyncSettings.kt:24-200](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncSettings.kt#L24-L200)
- [LiseurSyncSeriesClient.kt:11-143](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncSeriesClient.kt#L11-L143)
- [WorkResolver.kt:44-605](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/WorkResolver.kt#L44-L605)
- [RemoteStatsRefresh.kt:11-50](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/RemoteStatsRefresh.kt#L11-L50)
- [LiseurSyncHttp.kt:120-361](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncHttp.kt#L120-L361)
- [LiseurSyncApi.kt:9-310](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncApi.kt#L9-L310)

**Section sources**
- [LiseurSyncServerSetup.kt:30-200](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncServerSetup.kt#L30-L200)
- [LiseurSyncApi.kt:9-310](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncApi.kt#L9-L310)
- [LiseurSyncHttp.kt:120-361](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncHttp.kt#L120-L361)

## Core Components

| Component | Responsibility | Principal endpoints or mechanisms | Key guard |
|---|---|---|---|
| `LiseurSyncServerSetup` | Connects using username/password or an external bearer token, mints and retains the application token, inspects scopes, and derives server capabilities. | `POST /v1/login`, `POST /v1/tokens`, `GET /v1/token` | Requires `sync`; missing scope yields a special setup failure. |
| `LiseurSyncCatalogClient` | Walks watched folders, lists book pages, searches every folder, exposes Spotify controls, and converts the server book shape into `RemoteBook`. | `GET /v1/folders`, `GET /v1/folders/{folder}/books`, `GET /v1/folders/{folder}/search` | Uses page-size and page guards; returns incomplete walk when pagination cannot finish. |
| `LiseurSyncPositionSync` | Replays append-only ops and sessions, reconciles reading state, coordinates annotations, translations, evaluations, vocabulary, and settings. | `GET /v1/ops`, `GET /v1/sessions`, `GET /v1/heads`, `/v1/me/settings` | Cursor advances only inside the same transaction as the stored value. |
| `LiseurSyncUploadClient` | Discovers upload-capable folders and streams an EPUB upload. | `GET /v1/folders`, `POST /v1/folders/{id}/books` | Only accepts folders with `accepts_uploads`; maps codes to `Pending`, `Uploaded`, or `NotAllowed`. |
| `LisezrSyncDeleteClient` | Deletes a book from its accepted folder. | `DELETE /v1/books/{id}` | Allowed only where uploads were allowed; no trash. |
| `LiseurSyncSettings` | Restores per-device settings the device never chose, then uploads changed local values. | `GET / v1/me/settings`, `PUT /v1/me/settings` | Skips servers whose reply does not contain `scope: device`. |
| `LiseurSyncSeriesClient` | Creates, resets, reorders, and renames personal or shared series. | `PUT /v1/books/{id}/series`, `PUT /v1/entities/series/{id}/order`, name routes | Renaming a taken name raises a semantic refusal rather than a generic failure. |
| `WorkResolver` | Maps local books to the server’s work identity. | `GET/POST /v1/works/resolve`, resolve-by-catalog route | Sends all identifiers so copies converge over time. |
| `LiseurSyncHttp` | Signs requests, parses JSON or structured refusals, and preserves byte-exact payloads where needed. | Generic GET/POST/PUT/DELETE and raw methods | Treats structured 400/409/413/410/405 bodies as recoverable rejections. |
| `LiseurSyncApi` | Centralizes paths, query escaping, scopes, and convenience builders. | All `/v1/*` builders used above | Scope list is requested in a single mint. |
| `RemoteStatsRefresh` | Refreshes the offline reading-stats widget cache from snapshots. | Snapshot discovery and windowed totals | Runs serially and skips stale context. |

**Section sources**
- [LiseurSyncServerSetup.kt:30-288](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncServerSetup.kt#L30-L288)
- [LiseurSyncCatalogClient.kt:32-295](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncCatalogClient.kt#L32-L295)
- [LiseurSyncPositionSync.kt:80-138](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncPositionSync.kt#L80-L138)
- [LiseurSyncUploadClient.kt:35-184](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncUploadClient.kt#L35-L184)
- [LiseurSyncDeleteClient.kt:28-71](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncDeleteClient.kt#L28-L71)
- [LiseurSyncSettings.kt:24-324](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncSettings.kt#L24-L324)
- [LiseurSyncSeriesClient.kt:11-143](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncSeriesClient.kt#L11-L143)
- [WorkResolver.kt:44-605](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/WorkResolver.kt#L44-L605)
- [LiseurSyncHttp.kt:120-361](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncHttp.kt#L120-L361)
- [LiseurSyncApi.kt:9-310](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncApi.kt#L9-L310)
- [RemoteStatsRefresh.kt:11-50](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/RemoteStatsRefresh.kt#L11-L50)

## Architecture Overview
The provider has one credential boundary. Setup converts a user-entered password into a short-lived auth token, then uses that only to mint a long-lived application token carrying every capability the app may need. After the password disappears, every other call signs with that bearer token, and the token itself is asked what it permits.

```mermaid
sequenceDiagram
    participant UI as "Setup UI"
    participant Setup as "LiseurSyncServerSetup"
    participant Http as "LiseurSyncHttp"
    participant Server as "liseur-sync server"

    UI->>Setup: connect(username, password)
    Setup->>Http: POST /v1/login
    Http->>Server: credential login
    Server-->>Http: {auth_token}
    Http-->>Setup: session
    Setup->>Http: POST /v1/tokens {name, scopes_full}
    Http->>Server: mint request
    Server-->>Http: {secret, device_id}
    Http-->>Setup: bearer token
    Setup->>Http: GET /v1/token
    Http->>Server: signed bearer request
    Server-->>Http: {scopes, device_id, account_id, name}
    Http-->>Setup: ServerCapabilities
    Note over Setup: Password is dropped; bearer token remains
```

**Diagram sources**
- [LiseurSyncServerSetup.kt:70-177](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncServerSetup.kt#L70-L177)
- [LiseurSyncHttp.kt:120-200](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncHttp.kt#L120-L200)
- [LiseurSyncApi.kt:15-68](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncApi.kt#L15-L68)

### Capability Derivation
Scope inspection happens in the token introspection call. The `sync` scope is mandatory; otherwise setup refuses before telling the app to try again. Other flags come directly from the response:

| Derived capability | Condition |
|---|---|
| Download and listing | `library-read` or `library-manage` or administrator |
| Manage library | `library-manage` or administrator |
| Upload | `library-upload` or administrator |
| Delete | `library-delete` or administrator |
| Read insights | `read-insights` or administrator |
| Admin feature flag | administrator |

The admin shortcut exists because administrators receive every logical scope implicitly. Each derived boolean is then exposed through `ServerCapabilities`, so callers decide whether to show an action or hide it.

**Section sources**
- [LiseurSyncServerSetup.kt:137-177](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncServerSetup.kt#L137-L177)
- [LiseurSyncApi.kt:37-68](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncApi.kt#L37-L68)

### Connection Flowchart
The connection routine always tries HTTPS first. If nothing answers at all and plain HTTP is explicitly allowed, it retries once on HTTP. A proxy responding to HTTPS with text is treated as unreachable unless plain HTTP reaches something useful.

```mermaid
flowchart TD
    Start(["Attempt connect"]) --> Normalize["Normalize base URL"]
    Normalize --> TryHttps{"HTTPS answered?"}
    TryHttps -->|"Yes"| Success(["Return capabilities"])
    TryHttps -->|"No"| Unreachable{"Failure is unreachable?"}
    Unreachable -->|"No"| Fail(["Return original failure"])
    Unreachable -->|"Yes"| HttpAllowed{"HTTP allowed?"}
    HttpAllowed -->|"No"| FailUnreachable(["Fail as unreachable"])
    HttpAllowed -->|"Yes"| TryHttp["Try normalized HTTP address"]
    TryHttp --> HttpSuccess{"HTTP succeeded?"}
    HttpSuccess -->|"Yes"| Success
    HttpSuccess -->|"No"| PreferHttps{"HTTPS failed but HTTP answered?"}
    PreferHttps -->|"Yes"| FailWithHttp(["Fail with HTTP complaint"])
    PreferHttps -->|"No"| FailWithHttps(["Fall back to HTTPS reason"])
```

**Diagram sources**
- [LiseurSyncServerSetup.kt:201-263](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncServerSetup.kt#L201-L263)

## Detailed Component Analysis

### Token Creation and Scope Inspection
Password sign-in creates a temporary bearer token and immediately mints an application token with `SCOPES_FULL`:

- `sync`
- `read-insights`
- `library-read`
- `library-manage`
- `library-upload`
- `library-delete`

Only this ephemeral token performs the mint; the password is not retained. When connecting again on the same phone and server, the prior `device_id` is offered so the replay identity stays stable. If the server reports `unknown_device`, the id was removed and the phone becomes a new device.

Introspection reads `{scopes, device_id, account_id, name}` and refuses early when `sync` is absent. An older or restricted server responds with the exact code the UI can present as “refused scopes”.

```mermaid
flowchart TD
    SignIn(["username + password"]) --> Login["POST /v1/login"]
    Login --> Mint["POST /v1/tokens<br/>scopes = SCOPES_FULL"]
    Mint --> Bearer["Bearer token"]
    Bearer --> Introspect["GET /v1/token"]
    Introspect --> HasSync{"Has 'sync'?"}
    HasSync -->|"No"| Insufficient["InsufficientScopes failure"]
    HasSync -->|"Yes"| Capabilities["Derive flags from scopes or admin"]
```

**Diagram sources**
- [LiseurSyncServerSetup.kt:70-177](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncServerSetup.kt#L70-L177)
- [LiseurSyncApi.kt:37-68](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncApi.kt#L37-L68)

**Section sources**
- [LiseurSyncServerSetup.kt:70-177](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncServerSetup.kt#L70-L177)
- [LiseurSyncApi.kt:37-68](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncApi.kt#L37-L68)

### Catalog Browsing and Search
A watched-folder listing is paged by `after` up to 200 entries, guarded by 200 pages. The public catalog walk concatenates pages from every folder with a per-folder cursor limited to 200 books. Pages carry the full book record inline, so a shelf row can render contributors and series without one extra request per book.

Search queries every folder because the library is shared while reading state is per person. A missing `removed` count compared to `books` length is treated as malformed change output. Both the folder traversal and the complete-book walk stop safely after 200 pages, reporting an incomplete walk rather than looping forever.

| Operation | Request pattern | Important behavior |
|---|---|---|
| Browse folders | `GET /v1/folders?limit=200&after={cursor}` | Returns human-friendly display names |
| List books | `GET /v1/folders/{folder}/books?limit=200&cursor={c}` | Concatenated across folders |
| Search | `GET /v1/folders/{folder}/search?q={query}` | Flattened results from all folders |
| Changes | `GET /v1/catalog/changes?cursor={c}` | 404/405 means changes are not available |

**Section sources**
- [LiseurSyncCatalogClient.kt:78-133](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncCatalogClient.kt#L78-L133)
- [LiseurSyncCatalogClient.kt:135-199](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncCatalogClient.kt#L135-L199)
- [LiseurSyncCatalogClient.kt:201-266](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncCatalogClient.kt#L201-L266)

### Book Download
A catalog book includes `download_href` only while the server still holds the file. When the status is `missing`, the app receives a readable entry but no downloadable bytes. A successful download follows the canonical path `/v1/books/{id}/download`.

```mermaid
sequenceDiagram
    participant Catalog as "LiseurSyncCatalogClient"
    participant Download as "FileSource / downloader"
    participant Http as "LiseurSyncHttp"
    participant Server as "liseur-sync server"

    Catalog->>Download: RemoteBook(downloadHref = "/v1/books/{id}/download")
    Download->>Http: GET /v1/books/{id}/download
    Http->>Server: Signed bearer request
    Server-->>Http: Application/octet stream
    Http-->>Download: Response bytes
    Download-->>Catalog: Stored file or failure
```

**Diagram sources**
- [LiseurSyncCatalogClient.kt:218-249](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncCatalogClient.kt#L218-L249)
- [LiseurSyncApi.kt:214-220](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncApi.kt#L214-L220)
- [LiseurSyncHttp.kt:231-255](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncHttp.kt#L231-L255)

### Position Replay and Cursor Sync
The position model is append-only. Each op and session carries an `op_id` and `session_id`, derived deterministically so duplicate transport events do not create conflicting records. The critical invariant is that `sync_cursor_seq` advances in the same database transaction as the write containing that sequence number. Because of this ordering, a restart replays exactly up to the last committed position, and retry logic lands on idempotent duplicates rather than lost updates.

If the cursor has fallen past the server’s compaction horizon, the replay handler falls back to the `heads` route, which returns the newest known position per work. That fallback is appropriate precisely because later history is unavailable.

```mermaid
flowchart TD
    Start(["Start sync"]) --> PullOps["Read ops since sync_cursor_seq"]
    PullOps --> Available{"More recent ops?"}
    Available -->|"Yes"| Advance["Write op in same transaction as seq"]
    Advance --> Apply["Apply op / session to DB"]
    Apply --> Commit["Commit transaction, cursor now advanced"]
    Commit --> PullOps
    Available -->|"No"| Compact{"Cursor compacted?"}
    Compact -->|"Yes"| Heads["GET /v1/heads"]
    Heads --> ReplayHeads["Replace cursor by newest head per book"]
    ReplayHeads --> Done([Finish])
    Compact -->|"No"| Done
```

**Diagram sources**
- [LiseurSyncPositionSync.kt:80-138](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncPositionSync.kt#L80-L138)
- [LiseurSyncApi.kt:112-126](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncApi.kt#L112-L126)

#### Replication Guards
| Guard | Purpose |
|---|---|
| Transaction-local cursor advance | Prevents losing history written while restarting |
| Deterministic op/session id | Makes transport retries idempotent |
| Head fallback | Repairs playback when compaction removes the cursor’s starting point |
| Network availability check | Avoids useless position polling while offline |
| Device identity stability | Keeps replay duplicates recognized after relink |

**Section sources**
- [LiseurSyncPositionSync.kt:80-138](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncPositionSync.kt#L80-L138)

### Book Upload Orchestration
An upload targets a specific folder, not a vague library. `targets()` walks the folder list and keeps only entries where `accepts_uploads` is true. A malformed answer is rejected deliberately: an empty folder set returned by proxy should not silently disable uploads.

`upload()` streams the file from disk as `application/epub+zip`, applies the bearer token, caps body inspection to 64 KB, and maps server feedback:

| Code | Interpretation | Next action |
|---|---|---|
| 200, 201 | Accepted | Uploaded with optional `duplicate` marker |
| 202 | Processing | Pending |
| 401, 403 | Not allowed | Do not offer the action |
| 413 | Too large | Abort and inform the user |
| 422 | Validation error | Show trimmed server reason |
| Other | Transport/parse failure | Log and report underlying failure |

A pending result is success-like: the bytes are safe, but the watcher has not yet created a catalog row. Retrying succeeds when the scan finishes, failing again only if the endpoint refuses.

```mermaid
flowchart TD
    Start(["Select book and account"]) --> Targets["Discover folders accepting uploads"]
    Targets --> Empty{"Any targets found?"}
    Empty -->|"No"| HideFeature["Hide upload until next sign-in"]
    Empty -->|"Yes"| Stream["POST /v1/folders/{id}/books multipart"]
    Stream --> Answer{"Code"}
    Answer -->|200/201| Confirmed["Uploaded"]
    Answer -->|202| Pending["Await scan completion"]
    Answer -->|401/403| NotAllowed["Permanently hide action"]
    Answer -->|413| TooLarge["Abort due to size limit"]
    Answer -->|422| Rejected["Show trimmed server message"]
    Answer -->|Other| Failed["Report network or parse failure"]
```

**Diagram sources**
- [LiseurSyncUploadClient.kt:65-184](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncUploadClient.kt#L65-L184)
- [LiseurSyncApi.kt:281-290](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncApi.kt#L281-L290)

**Section sources**
- [LiseurSyncUploadClient.kt:35-184](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncUploadClient.kt#L35-L184)

#### Adoption Without Rewriting the Local URL
When a locally authored book is adopted into a liseur-sync library, its local `book.url` remains unchanged so reading history keeps anchoring correctly. Instead, adoption adds the server’s work identifier and edition hash as a link. Work identity resolution therefore distinguishes catalog-originated books from uploaded ones, sending the correct identifiers so titles converge without confusing two distinct editions.

| Case | Local URL | Server identifier | Resolution strategy |
|---|---|---|---|
| Browsed library book | Library-relative id | Same string across devices | Resolve by catalog id |
| Uploaded book | Local path | Link added by adoption | Resolve by identifiers plus newly registered catalog id |
| No catalog match | Local path | None | Lower-confidence title/author matching requiring confirmation |

**Section sources**
- [WorkResolver.kt:129-203](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/WorkResolver.kt#L129-L203)
- [WorkResolver.kt:204-300](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/WorkResolver.kt#L204-L300)

### Delete Restrictions
Deletion mirrors the upload contract: a book may only be deleted from the same folder type that accepts uploads. There is no trash, so the file is gone for every device. Reading history is separate: forgetting it affects only the caller, and it is preserved by default so another device with the same book keeps its position.

| Server code | Meaning | Result |
|---|---|---|
| 204, 404 | Gone or unknown | `Deleted` |
| 401, 403 | Missing scope | `NotAllowed` |
| 409 | Busy or conflicting catalog state | `Failed` with server message |
| Other | Failure | `Failed` with code or message |

**Section sources**
- [LisezrSyncDeleteClient.kt:28-71](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiszurSyncDeleteClient.kt#L28-L71)
- [LiseurSyncDeleteClient.kt:28-71](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LisezrSyncDeleteClient.kt#L28-L71)

### Personal Series Claims
Personal series belong to the calling account. Shared and scanned layers remain readable, but personal changes go through `scope: personal`. Resend protection uses `client_ts` and `if_updated_at` timestamps, so concurrent rewrites can be detected. Reordering rejects mismatched series ids because an incorrect id would refile books onto another reader’s entire library shelf.

Renaming a taken name intentionally surfaces `SeriesNameTaken` rather than a generic failure. Resetting a personal or shared claim sends the corresponding scope back to the server.

| Claim operation | Scope | Outcome type |
|---|---|---|
| Set personal name/index | `personal` | Updated `SeriesLayers` |
| Reset personal series | `personal` | Cleared layer |
| Reset shared series | `shared` | Cleared layer |
| Reorder personal series | `personal` | Boolean indicating valid batch |
| Rename series | `personal` | `SeriesName` or `SeriesNameTaken` |

**Section sources**
- [LiseurSyncSeriesClient.kt:11-143](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncSeriesClient.kt#L11-L143)

### Per-Device Settings Backup and Restore
Settings follow a strict rule: only the server replies with `scope: device` are eligible. Such entries are keyed by device, so signing in as a new device clears the previous restore record and leaves restoration disabled for the old copy.

Processing order:

1. Fetch per-device settings.
2. Skip when the server lacks `scope: device`.
3. For each syncable setting, compare local value with the server copy.
4. Restore a server value only when this device never stored it.
5. Leave newer local values alone and upload the newer timestamped version.
6. Mark intent pending before writing, then record only keys the server kept exactly.
7. Drop the sync record when disconnected partway through.

A restore is skipped while a reader setting might reflow an open page. The question is asked per setting, not just once at startup, because a book can be opened while a request is in flight.

```mermaid
flowchart TD
    Fetch["GET /v1/me/settings"] --> Scoped{"scope == device?"}
    Scoped -->|"No"| Disabled["Skip per-device sync"]
    Scoped -->|"Yes"| Iterate["Iterate syncable settings"]
    Iterate --> Stored{"Key stored here?"}
    Stored -->|"No, server has it"| ApplyCheck{"Reader free?"}
    ApplyCheck -->|"Yes"| Apply["Apply server value"]
    ApplyCheck -->|"No"| Later["Re-check next pass"]
    Stored -->|"Yes and equal"| Record["Record if different from earlier copy"]
    Stored -->|"Local newer or sent"| Push["PUT changed key with new updated_at"]
    Push --> Kept{"Server kept as sent?"}
    Kept -->|"Yes"| Record
    Kept -->|"No"| RepeatNextPass["Offer again next pass"]
    Iterate --> Finished["Record remaining stored keys"]
```

**Diagram sources**
- [LisezrSyncSettings.kt:76-200](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LisezrSyncSettings.kt#L76-L200)
- [LiseurSyncSettings.kt:201-324](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LisezrSyncSettings.kt#L201-L324)

#### Settings Allowlist
Only keys produced by `syncableSettings()` travel on the wire. Keys larger than the server-side ceiling and those containing invalid characters are dropped individually so one bad value does not stall the whole batch. A disconnected or switched account drops the sync record to avoid rebuilding stale cross-account state.

**Section sources**
- [LiseurSyncSettings.kt:24-324](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncSettings.kt#L24-L324)

### Audio Streaming, Annotations, Translations, Vocabulary, Insights, and Statistics
- Audiobook streaming control is exposed through the catalog client’s Spotify-style callback: status, resume/align actions, listening or recording location, and an optional open URL.
- Annotations are batched, tombstone-aware, and pushed with byte-exact raw payloads so identical content retried along another path produces the same transmission.
- Sentence translation caches are paged by opaque cursors, batch-pushed per work, and cleared per-work or account-wide.
- Vocabulary words and review events are push-batched with revision compare-and-set semantics.
- Insights and snapshots cover summaries and calendar views over bounded day spans; unresolved bounds and echoed server ranges prevent misaligned windows.
- Statistics refresh runs serially with a mutex, discovers the current statistics context, and saves weekly/monthly/yearly totals while skipping snapshots whose zone or date no longer matches.

**Section sources**
- [LiseurSyncCatalogClient.kt:40-77](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncCatalogClient.kt#L40-L77)
- [LiseurSyncHttp.kt:195-230](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LisezrSyncHttp.kt#L195-L230)
- [LiseurSyncApi.kt:69-310](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncApi.kt#L69-L310)
- [RemoteStatsRefresh.kt:11-50](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/RemoteStatsRefresh.kt#L11-L50)

### HTTP Layer Contract
`LiseurSyncHttp` is the single place where four responsibilities meet:

1. Credential injection through `RemoteCredentials.signInto`.
2. Normalized JSON success response parsing.
3. Structured rejection wrapping for codes the client understands.
4. Transport errors mapped into app-wide `RemoteHttpFailure` reasons.

Notable behaviors:

- `readForWorks` attempts a bulk POST, remembers routes answering 404 or 405 as unscoped, and falls back to simple GET. A large-id batch can trigger 413 without throwing.
- `postRaw` sends precomputed request text literally, preserving field ordering so idempotent annotation and evaluation batches survive retries.
- Binary responses set `If-None-Match` conditionals and return `null` for `304`.
- HTML or non-JSON text is logged instead of crashing a statistics screen.
- `failureFor` upgrades a 403 mentioning insecure HTTP into a transport warning so the UI fixes the address rather than inventing a permission problem.

| Route category | Error strategy |
|---|---|
| `sync`, introspect, catalog | Refuse early on missing `sync`; 404/405 is meaningful elsewhere |
| Op/session replay | Treat 400/409/410/413/422 with their code/body as recovery signals |
| Uploads | Distinguish pending from allowed-from-refused-for-the-moment |
| Settings | A blank 404 disables per-device backup without losing the fault that has a body |

**Section sources**
- [LiseurSyncHttp.kt:21-361](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncHttp.kt#L21-L361)

## Dependency Analysis
Each client depends on one HTTP façade and shares the same URL and scope catalogue. This gives uniform error shaping and centralized escaping.

```mermaid
classDiagram
    class LiseurSyncHttp {
        +get(url, credentials, expected, timeout)
        +post(url, credentials, json, expected, timeout)
        +put(url, credentials, json, expected)
        +delete(url, credentials, expected)
        +postRaw(url, credentials, body, expected)
        +readForWorks(url, credentials, workIds, expected, stillCurrent)
    }

    class LiseurSyncApi {
        <<object>>
        +LOGIN
        +TOKEN
        +TOKENS
        +FOLDERS
        +SCOPE_LIBRARY_*
    }

    class LiseurSyncServerSetup
    class LiseurSyncCatalogClient
    class LiseurSyncPositionSync
    class LiseurSyncUploadClient
    class LiseurSyncDeleteClient
    class LiseurSyncSettings
    class LiseurSyncSeriesClient
    class WorkResolver
    class RemoteStatsRefresh

    LiseurSyncServerSetup --> LiseurSyncHttp : "uses"
    LiseurSyncCatalogClient --> LiseurSyncHttp : "uses"
    LiseurSyncPositionSync --> LiseurSyncHttp : "uses"
    LiseurSyncUploadClient --> LiseurSyncHttp : "uses"
    LiseurSyncDeleteClient --> LiseurSyncHttp : "uses"
    LiseurSyncSettings --> LiseurSyncHttp : "uses"
    LiseurSyncSeriesClient --> LiseurSyncHttp : "uses"
    WorkResolver --> LiseurSyncHttp : "uses"
    RemoteStatsRefresh --> LiseurSyncHttp : "indirect through snapshots"

    LiseurSyncServerSetup --> LiseurSyncApi : "builds"
    LiseurSyncCatalogClient --> LiseurSyncApi : "builds"
    LiseurSyncUploadClient --> LiseurSyncApi : "builds"
    LiseurSyncDeleteClient --> LiseurSyncApi : "builds"
    LiseurSyncSettings --> LiseurSyncApi : "builds"
    LiseurSyncSeriesClient --> LiseurSyncApi : "builds"
```

**Diagram sources**
- [LiseurSyncHttp.kt:120-361](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncHttp.kt#L120-L361)
- [LiseurSyncApi.kt:9-310](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncApi.kt#L9-L310)
- [LiseurSyncServerSetup.kt:30-288](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncServerSetup.kt#L30-L288)
- [LiseurSyncCatalogClient.kt:32-295](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncCatalogClient.kt#L32-L295)
- [LiseurSyncPositionSync.kt:80-138](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncPositionSync.kt#L80-L138)
- [LiseurSyncUploadClient.kt:35-184](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncUploadClient.kt#L35-L184)
- [LisezrSyncDeleteClient.kt:28-71](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LisezrSyncDeleteClient.kt#L28-L71)
- [LiseurSyncSettings.kt:24-324](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncSettings.kt#L24-L324)
- [LiseurSyncSeriesClient.kt:11-143](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncSeriesClient.kt#L11-L143)
- [RemoteStatsRefresh.kt:11-50](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/RemoteStatsRefresh.kt#L11-L50)

### Coupling Summary
- High cohesion: each client owns one protocol domain.
- Low coupling between clients: they share only HTTP and URL constants.
- Direct dependency: every feature client depends on `LiseurSyncHttp`.
- Indirect dependency: snapshot-based statistics depend on the HTTP façade through the snapshot layer.
- No circular import graph is visible among these feature modules; the shared façade absorbs routing details.

## Performance Considerations
- Catalog walking uses bounded page counts to bound CPU and memory under hostile servers.
- Folders are fetched once per walk; per-book detail is already included in the page.
- Uploads stream from disk and inspect only a small response prefix.
- Position replay advances atomically with its stored record, avoiding redundant resync when possible.
- Annotation and evaluation pushes reuse exact bytes to keep retries truly idempotent.
- Read-batch probing remembers servers that lack the optimized route, avoiding repeated rejected round trips.
- Statistics refreshing serializes access to prevent concurrent widget cache mutation.
- Setting pushes use timestamps anchored at least one millisecond ahead of the copied server value to beat stale-clock clock skew.

[No sources needed since this section summarizes already documented behavior]

## Troubleshooting Guide

| Symptom | Likely cause | Recommended action |
|---|---|---|
| Setup refuses even though credentials work | Token lacks `sync` | Offer the scoped-token flow again; do not ask for another password. |
| Setup fails with “refused scopes” | Restricted token mint did not include needed scopes | Use an unrestricted mint, or grant the missing scopes to the minting policy. |
| Download button appears for an item that cannot open | Catalog status is `missing` | Keep it as a placeholder or remove it; no `download_href` is available. |
| Upload offers nowhere to send | Folder listing is malformed or none has `accepts_uploads` | Treat a malformed list as a server problem and retry; do not assume the feature is permanently off. |
| Upload completes but book is not visible | Server returned `202 Pending` | Wait for the watch loop; do not rewrite the local link or prompt the reader as an error. |
| Upload repeatedly says “not allowed” | Token has no `library-upload` or folder refuses | Remove the action from the UI until the token scope or folder permission changes. |
| Delete reports `NotAllowed` | Delete scope is absent or called outside an upload-accepted folder | Restrict delete to the same qualified folder selection used for uploads. |
| Position progress jumps backward after restart | Cursor advanced before the record was committed | Investigate custom transaction wrapping around cursor advancement; the invariant must stay atomic. |
| Position sync stalls after upgrade | Cursor fell behind compaction | Ensure the compaction fallback uses `/v1/heads` and replaces the outdated cursor. |
| Settings disappear after reinstall | Sign-in created a fresh device id | Expect no restore; the next pass uploads current values. |
| Old settings reappear after sign-in switch | Sync record still attached to the departed device id | `claimDevice` must replace a different id before restoring or pushing. |
| Some settings never upload | Bad character or oversized value | Check per-key validation logs; the offending key is dropped while others proceed. |
| Setting restored while reading reflows the page | `canApplyReaderSettings` was not checked per-setting | Ensure the reader-free check is invoked before every apply attempt. |
| Renaming a series fails unexpectedly | Another shelf already uses the name | Surface `SeriesNameTaken` as a rename conflict rather than a network error. |
| Series reorder touches the wrong shelf | Mixed series ids in the reorder request | Reject the batch when all books do not agree on the same series id. |
| Work identity keeps asking for confirmation | Identifiers differ or low confidence | Send strong identifiers, let hashes arrive, and confirm only genuinely ambiguous matches. |
| Widget shows stale figures | Context expired or refresh skipped | Verify the statistics context is current, today matches, and the mutexed refresh ran. |
| Setup downgrades to HTTP unexpectedly | HTTPS reachable but unanswered and HTTP was explicitly allowed | Confirm the server enforces HTTPS and that the explicit allowance is intended. |

**Section sources**
- [LiseurSyncServerSetup.kt:137-177](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncServerSetup.kt#L137-L177)
- [LiseurSyncUploadClient.kt:65-184](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncUploadClient.kt#L65-L184)
- [LiseurSyncDeleteClient.kt:28-71](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncDeleteClient.kt#L28-L71)
- [LiseurSyncSettings.kt:76-200](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LisezrSyncSettings.kt#L76-L200)
- [LiseurSyncSeriesClient.kt:90-130](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncSeriesClient.kt#L90-L130)
- [WorkResolver.kt:129-203](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/WorkResolver.kt#L129-L203)
- [RemoteStatsRefresh.kt:20-50](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/RemoteStatsRefresh.kt#L20-L50)

## Conclusion
The liseur-sync provider combines a narrow identity boundary with explicit, inspectable capabilities. A password mint is used once; everything else relies on a retained bearer token validated against `/v1/token`. Catalog browsing and search operate over every watched folder; downloads and uploads honor file presence and per-folder permissions; position replay depends on an atomic cursor invariant and a well-defined head fallback; settings are strictly per-device and conditional on `scope: device`; and deletions mirror upload permissions. The HTTP layer standardizes authorization, JSON handling, structured rejection, and safe fallbacks, allowing each higher-level client to express business rules rather than transport detail.