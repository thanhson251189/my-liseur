# Calibre-web Provider

<cite>
**Referenced Files in This Document**
- [CalibreUrl.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreUrl.kt)
- [CredentialCipher.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CredentialCipher.kt)
- [CalibreWebSession.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreWebSession.kt)
- [CalibreSetupClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreSetupClient.kt)
- [CalibreParsing.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreParsing.kt)
- [CalibreCatalogClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreCatalogClient.kt)
- [CalibreFileSource.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreFileSource.kt)
- [CalibreDeleteClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreDeleteClient.kt)
- [KoboClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/KoboClient.kt)
- [KoboSyncRepository.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/KoboSyncRepository.kt)
- [BulkDownload.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/BulkDownload.kt)
- [BulkDownloadStore.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/BulkDownloadStore.kt)
- [BulkDownloadCleanupWorker.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/BulkDownloadCleanupWorker.kt)
</cite>

## Table of Contents

1. Introduction
2. Project Structure
3. Core Components
4. Architecture Overview
5. Detailed Component Analysis
6. Dependency Analysis
7. Performance Considerations
8. Troubleshooting Guide
9. Conclusion

## Introduction

The calibre-web provider bridges Liseur to a calibre-web server that exposes three overlapping access paths: the OPDS catalog, the Kobo reading-position protocol under `/kobo`, and web-UI-only routes for authentication-backed administration. The implementation is deliberately cautious. It does not assume every OPDS link survives long-term storage, refuses to treat a 200 login page as success, caps plausible catalog sizes, avoids blindly trusting HTTP status codes after form submissions, and keeps bulk-download state durable even when WorkManager discards its own work rows.

This document explains how credentials are represented and encrypted, how endpoints are constructed, how browsing and search walk the OPDS catalog, how downloads are located and retried, how positions sync over Kobo with percentage-only values, how setup provisions a token through the web UI, why upload is absent and delete goes through the web form route, and how errors are surfaced rather than hidden.

## Project Structure

The calibre-web code lives under `data/calibre` and pairs small, single-purpose classes with focused test coverage. URL construction is pure, parsing is isolated behind regular expressions so template changes are obvious, and network logic is layered: session management feeds catalog and setup clients, which drive download and sync workflows.

```mermaid
graph TB
    Setup["CalibreSetupClient<br/>capability detection"]
    Session["CalibreWebSession<br/>form login and CSRF"]
    Catalog["CalibreCatalogClient<br/>OPDS browse and search"]
    File["CalibreFileSource<br/>EPUB download request"]
    Delete["CalibreDeleteClient<br/>web form deletion"]
    Setup --> Session
    Setup --> Catalog
    Delete --> Session
    Catalog --> Parse["CalibreParsing<br/>HTML and OP scraping"]
    File --> Url["CalibreUrl<br/>endpoint building"]
    Catalog --> Url
    Setup --> Url
    Session --> Parse
    Sync["KoboClient + KoboSyncRepository<br/>percentage position sync"]
    Bulk["BulkDownload + BulkDownloadStore<br/>batch pricing and membership"]
    Cleanup["BulkDownloadCleanupWorker<br/>batch teardown"]
    Bulk --> Cleanup
```

**Diagram sources**
- [CalibreSetupClient.kt:21-198](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreSetupClient.kt#L21-L198)
- [CalibreWebSession.kt:20-127](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreWebSession.kt#L20-L127)
- [CalibreCatalogClient.kt:19-102](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreCatalogClient.kt#L19-L102)
- [CalibreFileSource.kt:14-31](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreFileSource.kt#L14-L31)
- [CalibreDeleteClient.kt:21-82](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreDeleteClient.kt#L21-L82)
- [CalibreParsing.kt:7-82](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreParsing.kt#L7-L82)
- [KoboClient.kt:21-200](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/KoboClient.kt#L21-L200)
- [KoboSyncRepository.kt:60-200](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/KoboSyncRepository.kt#L60-L200)
- [BulkDownload.kt:1-209](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/BulkDownload.kt#L1-L209)
- [BulkDownloadStore.kt:31-120](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/BulkDownloadStore.kt#L31-L120)
- [BulkDownloadCleanupWorker.kt:33-137](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/BulkDownloadCleanupWorker.kt#L33-L137)

**Section sources**
- [CalibreUrl.kt:7-46](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreUrl.kt#L7-L46)
- [CalibreParsing.kt:7-82](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreParsing.kt#L7-L82)

## Core Components

| Component | Responsibility | Key inputs | Key outputs |
|---|---|---|---|
| `CalibreUrl` | Scheme normalization, trailing-slash removal, relative-link resolution | User input, base URL, relative `href` | Safe base URL or `null`; absolute URL |
| `CredentialCipher` | AES/GCM encryption of stored passwords using Android Keystore | Plaintext password | Ciphertext or failure; plaintext on decryption |
| `CalibreWebSession` | Form-based login, per-session cookie jar, same-host redirect policy, CSRF extraction | Base URL, username, password | Login session or `null` |
| `CalibreSetupClient` | Connection capability detection, download-right probe, Kobo token provisioning | Base URL, `RemoteCredentials.Basic`, HTTPS preference | `ServerCapabilities` |
| `CalibreCatalogClient` | Full-catalog walking via `/opds/books/letter/00` with `next` pagination and single-query OPDS search | Base URL, credentials, optional query | Paged `RemoteBook` lists |
| `CalibreFileSource` | Builds a signed EPUB download request from an OPDS acquisition `downloadHref` or a `/opds/download/{id}/epub/` fallback | `RemoteServer`, `RemoteCredentials`, persisted `Book` | OkHttp request builder or `null` |
| `CalibreDeleteClient` | Deletes a book through the `/delete/{bookId}` web form | Username, password, integer book ID | Deletion result |
| `KoboClient` | Reads and writes percentage positions through the Kobo protocol | `/kobo/{token}` base URL, book UUID, `ReadingState` | Reading states or acknowledgment |
| `KoboSyncRepository` | Reconciles local and server positions, previews conflicts, enforces transactional token advancement | Server row, book URL, reading progress | Sync outcome or preview |
| `BulkDownload` | Filters eligible books, estimates storage cost, prices partial runs | Book list, free space, reported sizes | Batch plan |
| `BulkDownloadStore` | Stores current batch id, totals, settled flag, counts, and stop reason | WorkManager batch id | Durable `BulkBatch` view |
| `BulkDownloadCleanupWorker` | Cancels tagged WorkManager work and resets unfinished rows | Batch id | Settle result |

**Section sources**
- [CalibreUrl.kt:7-46](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreUrl.kt#L7-L46)
- [CredentialCipher.kt:8-35](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CredentialCipher.kt#L8-L35)
- [CalibreWebSession.kt:20-127](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreWebSession.kt#L20-L127)
- [CalibreSetupClient.kt:21-198](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreSetupClient.kt#L21-L198)
- [CalibreCatalogClient.kt:19-102](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreCatalogClient.kt#L19-L102)
- [CalibreFileSource.kt:14-31](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreFileSource.kt#L14-L31)
- [CalibreDeleteClient.kt:21-82](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreDeleteClient.kt#L21-L82)
- [KoboClient.kt:21-200](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/KoboClient.kt#L21-L200)
- [KoboSyncRepository.kt:60-200](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/KoboSyncRepository.kt#L60-L200)
- [BulkDownload.kt:1-209](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/BulkDownload.kt#L1-L209)
- [BulkDownloadStore.kt:31-120](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/BulkDownloadStore.kt#L31-L120)
- [BulkDownloadCleanupWorker.kt:33-137](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/BulkDownloadCleanupWorker.kt#L33-L137)

## Architecture Overview

Connection handling begins at setup. The setup client normalizes the user’s URL, probes `/opds`, validates that the response is genuine OPDS rather than a login page, attempts a tiny range request to validate download permission, and then provisions the Kobo token by logging in once through the browser-compatible web flow. Browsing uses a separate authenticated `RemoteHttp` connection to the OPDS catalog; file downloading reuses credentials but derives the actual link from stored metadata. Position sync never touches OPDS — it reads and writes percentage records through the Kobo path using the provisioned token.

```mermaid
sequenceDiagram
    participant User as "User"
    participant Setup as "CalibreSetupClient"
    participant Ops as "Opds Feed"
    participant Session as "CalibreWebSession"
    participant Web as "calibre-web Web UI"
    participant Kobo as "Kobo Protocol"

    User->>Setup: "connect(baseUrl, credentials)"
    Setup->>Ops: "GET /opds (Basic-auth)"
    Ops-->>Setup: "200 OPDS or failure"
    Setup->>Setup: "validate feed contains Atom and <feed>"
    Setup->>Setup: "probe first acquisition link with Range: bytes=0-0"
    alt Account can download
        Setup->>Session: "logIn(baseUrl, username, password)"
        Session->>Web: "GET /login"
        Web-->>Session: "Login page with csrf_token"
        Session->>Web: "POST /login with form"
        Web-->>Session: "Redirect away from login page"
        Session->>Session: "Accept session cookie and CSRF token"
        Session->>Web: "GET /me"
        Web-->>Session: "Numeric user id"
        Session->>Web: "GET /kobo_auth/generate_auth_token/{userId}"
        Web-->>Session: "32-character sync token"
        Setup->>User: "Success(ServerCapabilities, koboToken)"
        User->>Kobo: "v1/library/sync and v1/library/{uuid}/state"
    else Account lacks download permission
        Setup->>User: "Success with canDownload = false"
    else Unreachable
        Setup->>User: "Unreachable, may offer plain HTTP"
    end
```

**Diagram sources**
- [CalibreSetupClient.kt:32-198](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreSetupClient.kt#L32-L198)
- [CalibreWebSession.kt:39-127](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreWebSession.kt#L39-L127)
- [CalibreParsing.kt:24-82](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreParsing.kt#L24-L82)

## Detailed Component Analysis

### Basic-auth credentials model and ciphering

The provider accepts only the basic-auth credentials kind during setup. A successful connection produces capabilities including the account display name, optional `accountId`, `calibreUserId`, and the Kobo sync token, but not the password itself. The password is separately encrypted into persistent storage through `CredentialCipher`, which delegates to `SecretCipher` backed by an Android Keystore key named `liseur.calibre.credentials`. Decryption returns `null` when the secret cannot be recovered, such as after key loss.

Because HTTP Basic auth requires the plaintext secret for every outgoing request, encryption covers data at rest only. It does not prevent the app from holding decrypted credentials while running.

| Aspect | Behaviour |
|---|---|
| Accepted credential kind | `RemoteCredentials.Basic` |
| Stored value | Encrypted ciphertext |
| Algorithm | AES/GCM through Android Keystore |
| Decrypt failure | Returns `null` rather than throwing |
| Runtime availability | Decrypted immediately before each authenticated request |
| Security boundary | Does not replace a user passphrase |

**Section sources**
- [CalibreSetupClient.kt:35-48](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreSetupClient.kt#L35-L48)
- [CredentialCipher.kt:8-35](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CredentialCipher.kt#L8-L35)

### CalibreUrl endpoint construction

`CalibreUrl` turns raw user input into a safe base URL and resolves every relative link returned by the server. `normaliseBaseUrl` adds the requested scheme when none is present, retains reverse-proxy path prefixes, removes trailing slashes, rejects empty input, and rejects input containing a non-`http://` or non-`https://` scheme. `withHttp` is used only when the user explicitly requests a retry over plain HTTP, swapping a leading `https://` prefix while leaving everything else untouched. `resolve` delegates to shared remote URL resolution, so catalogue navigation links stay consistent across providers.

| Input pattern | Result |
|---|---|
| Empty string | `null` |
| `example.com` | `https://example.com` |
| `https://library.example/calibre` | `https://library.example/calibre` |
| `http://local:8080/` | `http://local:8080` |
| `ftp://server` | `null` |
| Relative catalogue link | Resolved against the saved base URL |

**Section sources**
- [CalibreUrl.kt:7-46](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreUrl.kt#L7-L46)

### CalibreWebSession login flow and refusal check

`CalibreWebSession.logIn` performs a browser-like session establishment. It fetches `/login`, parses out the `csrf_token`, posts the username, password, submit marker, and next path, then asks OkHttp to execute the call directly rather than relying on automatic redirects alone. Success requires both a successful status line **and** a body that is not a login page.

Calibre-web deliberately renders a fresh login page with status `200` when credentials are rejected. Treating that as acceptance would let every subsequent request pass without real authentication. Therefore the login routine inspects the HTML body. It also builds a dedicated `OkHttpClient` for this session, attaching a `SessionCookieJar` and a `SameHostRedirects` interceptor. The cookie jar stores one active cookie per matching name/domain/path combination and honors expiry and scope; the interceptor blocks cross-host redirects by removing their `Location` header instead of silently following them into another host’s realm.

```mermaid
flowchart TD
    Start(["logIn(baseUrl, username, password)"]) --> GetLogin["GET /login"]
    GetLogin --> Csrf["Extract csrf_token from HTML"]
    Csrf --> PostLogin["POST /login with username, password, submit, next, csrf_token"]
    PostLogin --> CheckStatus{"HTTP status successful?"}
    CheckStatus -->|No| ReturnNull["Return null"]
    CheckStatus -->|Yes| ParseBody["Parse response body"]
    ParseBody --> IsPage{"isLoginPage()?"}
    IsPage -->|Yes| ReturnNull
    IsPage -->|No| CreateSession["Create CalibreWebSession with cookie jar and redirect policy"]
    CreateSession --> End(["Returned login session"])
```

**Diagram sources**
- [CalibreWebSession.kt:46-93](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreWebSession.kt#L46-L93)
- [CalibreParsing.kt:70-82](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreParsing.kt#L70-L82)

**Section sources**
- [CalibreWebSession.kt:20-127](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreWebSession.kt#L20-L127)
- [CalibreParsing.kt:24-82](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreParsing.kt#L24-L82)

### Capability-detection sequence

During `connect`, the setup client rejects any non-basic credential set, normalizes the URL, then probes `/opds`. A `401` becomes bad credentials; anything else unsuccessful becomes wrong-server; otherwise the body must contain an `<feed>` element and the Atom namespace. On an unreachable network, the setup result includes an `Unreachable` failure. If HTTPS fails, the plain-HTTP alternative is retried only when `allowHttp` is true and the original address began with `https://`; the report still describes the HTTPS failure because that is usually the more actionable clue.

After establishing a working catalog URL, the setup client looks for the first OPDS acquisition link. If the root feed has none, it falls back to `/opds/new`. A byte-range preflight follows that link. Non-`401`/`403` responses mean downloads are allowed. Network problems here are logged but do not disable downloads outright, because probing failure should not permanently block a potentially valid account.

Finally, provisioning sets up position sync without disturbing existing tokens. The route is idempotent, returns the existing token, and only supplies two pieces of information used elsewhere: the numeric user id and the 32-character lowercase token parsed from the Kobo setup page’s generated link.

```mermaid
flowchart TD
    Connect(["connect(rawUrl, credentials, allowHttp)"]) --> Basic{"RemoteCredentials.Basic?"}
    Basic -->|No| Wrong["WrongServer"]
    Basic -->|Yes| Normalise["Normalise baseUrl"]
    Normalise --> Bad{"Valid URL?"}
    Bad -->|No| Wrong
    Bad -->|Yes| ProbeOpds["GET /opds with Basic-auth"]
    ProbeOpds --> Status{"Response status"}
    Status -->|"401"| BadCreds["BadCredentials"]
    Status -->|"Not successful"| Wrong
    Status -->|"Success"| CheckFeed{"OPDS Atom <feed>?"}
    CheckFeed -->|No| Wrong
    CheckFeed -->|Yes| RightFeed["Probe OK with feed"]
    RightFeed --> Acquire["Find first acquisition link"]
    Acquire --> Range["HEAD or GET with Range: bytes=0-0"]
    Range --> Download{"401 or 403?"}
    Download -->|Yes| CanDownload["canDownload = false"]
    Download -->|No| CanDownloadTrue["canDownload = true"]
    CanDownload --> Provision["Provision Kobo token"]
    CanDownloadTrue --> Provision
    Provision --> Finish(["ServerCapabilities with koboToken, accountId, displayName"])
```

**Diagram sources**
- [CalibreSetupClient.kt:32-198](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreSetupClient.kt#L32-L198)
- [CalibreParsing.kt:43-50](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreParsing.kt#L43-L50)

**Section sources**
- [CalibreSetupClient.kt:32-198](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreSetupClient.kt#L32-L198)

### Catalogue browsing and search

`CalibreCatalogClient.allBooks` starts at `/opds/books/letter/00` and walks `next` links. Each page yields a `CatalogWalk` chunk so the library can render incrementally. A repeated `href` indicates a loop, so the walk stops early and marks the operation incomplete rather than iterating forever. Search issues a single encoded request to `/opds/search?query=` and does not follow pages; the implementation assumes calibre-web returns all matches in one response.

Page fetching classifies failures carefully: non-successful status codes become typed `RemoteHttpFailure`, malformed XML becomes `SyncFailure.Malformed`, and the parser error is deliberately kept distinct so callers do not confuse an unauthenticated feed with a network outage. Every non-null `RemoteBook` entry is emitted into the caller’s `onPage` handler as they arrive.

| Endpoint | Purpose | Pagination | Error mapping |
|---|---|---|---|
| `/opds` | Capability probe | None | `401` → bad credentials; other failures → wrong-server or unreachable |
| `/opds/books/letter/00` | Library start | Follows `next` | Invalid response → `SyncFailure.Malformed`; network → network failure |
| `/opds/new` | Fallback feed for acquisition-link discovery | Not walked | Logged as unreadable book feed |
| `/opds/search?query=` | Text search | None | Same feed-classification rules as catalog pages |

**Section sources**
- [CalibreCatalogClient.kt:19-102](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreCatalogClient.kt#L19-L102)

### Download link handling and fallback strategy

The EPUB download request comes from the `Book` row’s `downloadHref`. When a row was created by an older version of the app, that field may be missing, but the integer `remoteBookId` is usually still present. In that case the code falls back to `/opds/download/{id}/epub/`. Both strategies produce an OkHttp request built with the server’s saved base URL and current credentials. If neither source exists, no download request can be produced and the caller treats the book as unavailable for this provider.

This design reflects historical drift: the application now prefers durable OPDS acquisition entries, but legacy rows must still resolve. Because the fallback derives a stable path from the integer identifier, it remains usable without rescanning the catalogue every time.

```mermaid
flowchart TD
    Start(["downloadRequest(server, credentials, book)"]) --> HasHref{"book.downloadHref present?"}
    HasHref -->|Yes| UseHref["Use stored OPDS acquisition link"]
    HasHref -->|No| HasId{"book.remoteBookId present?"}
    HasId -->|No| NullRequest["Return null - cannot download"]
    HasId -->|Yes| BuildFallback["Build /opds/download/{id}/epub/"]
    UseHref --> Request["Build request with saved base URL and credentials"]
    BuildFallback --> Request
    Request --> End(["Request.Builder"])
```

**Diagram sources**
- [CalibreFileSource.kt:14-31](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreFileSource.kt#L14-L31)
- [CalibreUrl.kt:36-46](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreUrl.kt#L36-L46)

**Section sources**
- [CalibreFileSource.kt:14-31](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreFileSource.kt#L14-L31)

### Upload behaviour and the absence of a write path

Upload is intentionally not implemented for calibre-web. Writing through the web interface’s upload form would require handling its anti-forgery form fields in the same way the login and delete flows do. Rather than build a general-purpose UI-form automation layer, the provider limits itself to read, download, and explicit web-form deletion.

| Operation | Implementation | Reason |
|---|---|---|
| Browse and search | Implemented via OPDS | Supported by standard calibre-web catalog |
| Download | Implemented via OPDS acquisition or integer-id fallback | Existing client path is stable and testable |
| Read position sync | Implemented via Kobo protocol | Token is provided by setup |
| Delete | Implemented via `/delete/{bookId}` form route | Only delete route exposed by the web UI |
| Upload | Not implemented | Would require full CSRF-aware form submission machinery |

**Section sources**
- [CalibreDeleteClient.kt:21-82](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreDeleteClient.kt#L21-L82)

### Delete through the web form route

`CalibreDeleteClient.delete` reuses the browser-style login session, extracts a fresh CSRF token, POSTs an empty form to `/delete/{bookId}`, and applies the token through the `X-CSRFToken` header. A `401` or `403` is treated as “not allowed”; other failures carry the HTTP status text; and a successful-looking response that still contains a login page is treated as not allowed. This last check prevents deleting the last remaining copy when a stale or missing session causes calibre-web to serve the login form instead of confirmation output.

`CalibreBookDeleter` adapts that client to the shared `BookDeleter` contract, rejecting non-basic accounts and books lacking a numeric identifier before attempting the web route.

```mermaid
sequenceDiagram
    participant Caller as "Caller"
    participant Deleter as "CalibreDeleteClient"
    participant Session as "CalibreWebSession"
    participant Web as "calibre-web Web UI"

    Caller->>Deleter: "delete(baseUrl, username, password, remoteBookId)"
    Deleter->>Session: "logIn(baseUrl, username, password)"
    Session-->>Deleter: "Login session or null"
    alt Login failed
        Deleter-->>Caller: "NotAllowed"
    else Login succeeded
        Deleter->>Session: "csrfToken()"
        Session-->>Deleter: "CSRF token"
        Deleter->>Web: "POST /delete/{remoteBookId} with X-CSRFToken"
        Web-->>Deleter: "Response"
        alt 401 or 403
            Deleter-->>Caller: "NotAllowed"
        else Response is login page
            Deleter-->>Caller: "NotAllowed"
        else Not successful
            Deleter-->>Caller: "Failed(HTTP status)"
        else Real success
            Deleter-->>Caller: "Deleted"
        end
    end
```

**Diagram sources**
- [CalibreDeleteClient.kt:25-82](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreDeleteClient.kt#L25-L82)
- [CalibreWebSession.kt:46-93](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreWebSession.kt#L46-L93)

**Section sources**
- [CalibreDeleteClient.kt:21-82](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreDeleteClient.kt#L21-L82)

### Kobo position-sync data model

The Kobo client talks only percentages. `ProgressPercent` and `ContentSourceProgressPercent` are both written as the progression multiplied by 100 and clamped between zero and one hundred. A null `Location` is deliberately sent so a kepub anchor held by the server is not cleared. `Statistics` is sent as `NULL`, while `StatusInfo.Status` carries the serialized reading status. The `LastModified` field comes from `ReadingState.updatedAt`, falling back to the current clock when no timestamp is available.

On the read side, the client parses `EntitlementId` into the book’s Kobo UUID, converts `CurrentBookmark.ProgressPercent` back into a zero-to-one progression, and reads status plus modification time. Because the wire representation is a percentage, every device’s understanding of “halfway” stays comparable even when chapters, rendering engines, and formats differ. Positions are therefore coarse enough for navigation and consistent enough for sync, but fine-grained Readium locators are not exchanged.

| Field | Direction | Notes |
|---|---|---|
| `EntitlementId` | Bidirectional | Maps to the Kobo-path UUID used in `/v1/library/{uuid}/...` |
| `CurrentBookmark.ProgressPercent` | Bidirectional | Zero to one hundred; converted to fractional progression internally |
| `ContentSourceProgressPercent` | Write only | Mirrors overall progression |
| `Location` | Write only | Explicitly null to avoid clearing server anchors |
| `Statistics` | Write only | Sent as `NULL` to satisfy required payload shape |
| `StatusInfo.Status` | Bidirectional | Serializes `ReadingStatus` |
| `LastModified` | Bidirectional | UTC formatted string; used by some forks |

**Section sources**
- [KoboClient.kt:21-200](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/KoboClient.kt#L21-L200)

### Sync repository reconciliation and bidirectionality

`KoboSyncRepository` implements the shared `PositionSync` contract. It reports whether syncing is applicable based on the presence of a Kobo token and the book’s `remoteUuid`, then reconciles every locally known position with every server-reported position. The default full sync drops its snapshot argument because the Kobo incremental feed already asks only for changed records.

Reconciliation preserves both local and server states when they disagree rather than silently accepting either. That disagreement becomes a preserved conflict visible through `preservedConflict`, letting a person on a handheld decide which reading place matters most. Preview mode reads the server’s current position without applying it, persisting it as pending so a delayed choice survives process death. `takeRemotePosition` applies the latest server state only if the local revision has not advanced since the preview was captured.

The repository is not responsible for mutual exclusion; coordination belongs to `PositionSyncCoordinator`, which ensures only one run is active. Transaction wrapping around token advancement protects the destructive advance-and-accept step from crashes.

```mermaid
flowchart TD
    Start(["syncAll or syncBook(bookUrl)"]) --> LoadServer{"Server row with koboToken?"}
    LoadServer -->|No| NotApplicable["Not applicable"]
    LoadServer -->|Yes| FetchStates["Pull v1/library/sync"]
    FetchStates --> Parse{"Readable JSON?"}
    Parse -->|No| Fail["Fail without committing new sync token"]
    Parse -->|Yes| Merge["Compare with local positions"]
    Merge --> Agree{"Positions agree?"}
    Agree -->|Yes| Commit["Commit server state and sync token"]
    Agree -->|No| Dispute["Preserve local and remote without choosing"]
    Commit --> Advance["Advance destructive sync token atomically"]
    Advance --> Done(["SyncOutcome"])
    Dispute --> Done
```

**Diagram sources**
- [KoboSyncRepository.kt:60-200](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/KoboSyncRepository.kt#L60-L200)
- [KoboClient.kt:38-120](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/KoboClient.kt#L38-L120)

**Section sources**
- [KoboSyncRepository.kt:60-200](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/KoboSyncRepository.kt#L60-L200)
- [KoboClient.kt:21-200](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/KoboClient.kt#L21-L200)

### Bulk-download orchestration

A bulk download begins as a planned batch. `booksToDownload` filters to remote or failed books that are not archived and have both a `remoteUuid` and a non-blank `downloadHref`. `estimateBulkDownload` trims implausibly large or zero-sized sizes, computes the median of plausible sizes, substitutes the median where individual values are missing, sums charges without wrapping past `Long.MAX_VALUE`, and reserves an extra 256 MiB beyond the calculated total. `limitedTo` allows the quoted price to match a smaller run without re-contacting the server.

The live batch state is split between `BulkDownloadStore`, which survives WorkManager pruning, and tagged WorkManager work items, which are authoritative during execution. When something forces the batch to stop — cancellation, insufficient space, or an account change — `recordStopReason` captures the cause before cancelling siblings. `BulkDownloadCleanupWorker` then reads outstanding tags, cancels them, recounts results after cancellation settles, resets queued or downloading rows to the remote-available state, and settles closing counts.

```mermaid
sequenceDiagram
    participant Reader as "Reader"
    participant Plan as "BulkDownload"
    participant Store as "BulkDownloadStore"
    participant Work as "WorkManager"
    participant Worker as "BookDownloadWorker"
    participant Cleanup as "BulkDownloadCleanupWorker"

    Reader->>Plan: "Estimate size and select books"
    Plan->>Store: "start(id, selectionTotal)"
    Reader->>Work: "Enqueue tagged download jobs"
    Store->>Plan: "setTotal(actualTotal)"
    Worker-->>Work: "done or failed"
    alt Run finishes normally
        Work-->>Cleanup: "Tagged work ends"
        Cleanup->>Cleanup: "Cancel tag, reset unfinished rows, settle"
    else Failure or cancellation
        Worker->>Store: "recordStopReason(...)"
        Cleanup->>Cleanup: "Cancel tag, reconcile counts, settle"
    end
    Cleanup->>Store: "settle(done, failed)"
    Reader-->>Store: "Observe settled summary"
```

**Diagram sources**
- [BulkDownload.kt:1-209](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/BulkDownload.kt#L1-L209)
- [BulkDownloadStore.kt:31-120](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/BulkDownloadStore.kt#L31-L120)
- [BulkDownloadCleanupWorker.kt:33-137](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/BulkDownloadCleanupWorker.kt#L33-L137)

**Section sources**
- [BulkDownload.kt:1-209](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/BulkDownload.kt#L1-L209)
- [BulkDownloadStore.kt:31-120](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/BulkDownloadStore.kt#L31-L120)
- [BulkDownloadCleanupWorker.kt:33-137](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/BulkDownloadCleanupWorker.kt#L33-L137)

### Concrete connection examples

| Scenario | Expected sequence | Outcome when incorrect |
|---|---|---|
| Reverse-proxy calibre-web | Save `https://reader.example/calibre-library`; `/opds` responds under that prefix; links resolve relatively | Trailing slash normalization prevents accidental double-slash joins; relative links use `CalibreUrl.resolve` |
| Plain-local instance | Save `http://192.168.1.50:8083`; enable HTTP support if HTTPS is requested and the server binds only HTTP | Unreachable HTTPS is retried over HTTP when requested; the original HTTPS error is still reported |
| Authenticated read and download | Basic-auth succeeds on `/opds`; `Range: bytes=0-0` returns non-401/403; EPUB comes from stored acquisition or `/opds/download/{id}/epub/` | Missing `downloadHref` falls back to the integer-id path; missing both means no download request |
| One-device read, multi-device sync | Setup provisions the 32-character token; devices exchange percentage positions through `/v1/library/{uuid}/state` | Token expiry surfaces as a Kobo protocol failure; percentage disagreement appears as a preserved conflict |
| Full library export | Filter remote or failed books; estimate with capped sizes and reserve; enqueue tagged jobs; settle counts after cleanup | Out-of-space or cancelled runs record a durable stop reason and restore unfinished rows to available |

## Dependency Analysis

```mermaid
graph LR
    RemoteHttp["RemoteHttp"]
    CalibreUrl["CalibreUrl"]
    CredentialCipher["CredentialCipher"]
    CalibreWebSession["CalibreWebSession"]
    CalibreParsing["CalibreParsing"]
    CalibreSetupClient["CalibreSetupClient"]
    CalibreCatalogClient["CalibreCatalogClient"]
    CalibreFileSource["CalibreFileSource"]
    CalibreDeleteClient["CalibreDeleteClient"]
    KoboClient["KoboClient"]
    KoboSyncRepository["KoboSyncRepository"]
    BulkDownloadStore["BulkDownloadStore"]
    BulkDownloadCleanupWorker["BulkDownloadCleanupWorker"]

    CalibreWebSession --> CalibreUrl
    CalibreWebSession --> CalibreParsing
    CalibreWebSession --> RemoteHttp
    CalibreSetupClient --> CalibreUrl
    CalibreSetupClient --> CalibreParsing
    CalibreSetupClient --> CalibreWebSession
    CalibreSetupClient --> RemoteHttp
    CalibreCatalogClient --> CalibreUrl
    CalibreCatalogClient --> RemoteHttp
    CalibreFileSource --> CalibreUrl
    CalibreFileSource --> RemoteHttp
    CalibreDeleteClient --> CalibreWebSession
    CalibreDeleteClient --> CalibreParsing
    CalibreDeleteClient --> CalibreUrl
    KoboClient --> RemoteHttp
    KoboSyncRepository --> KoboClient
    BulkDownloadCleanupWorker --> BulkDownloadStore
```

**Diagram sources**
- [CalibreUrl.kt:7-46](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreUrl.kt#L7-L46)
- [CalibreWebSession.kt:20-127](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreWebSession.kt#L20-L127)
- [CalibreSetupClient.kt:21-198](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreSetupClient.kt#L21-L198)
- [CalibreCatalogClient.kt:19-102](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreCatalogClient.kt#L19-L102)
- [CalibreFileSource.kt:14-31](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreFileSource.kt#L14-L31)
- [CalibreDeleteClient.kt:21-82](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreDeleteClient.kt#L21-L82)
- [KoboClient.kt:21-200](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/KoboClient.kt#L21-L200)
- [KoboSyncRepository.kt:60-200](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/KoboSyncRepository.kt#L60-L200)
- [BulkDownloadStore.kt:31-120](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/BulkDownloadStore.kt#L31-L120)
- [BulkDownloadCleanupWorker.kt:33-137](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/BulkDownloadCleanupWorker.kt#L33-L137)

There are no circular imports inside the package. Direct dependencies are mostly top-down: URL handling is leaf logic, parsing is leaf logic, sessions depend on parsing, and higher layers such as setup, catalog, and delete clients consume those leaves. `KoboClient` depends only on generic HTTP and JSON helpers. Bulk orchestration reaches only `BulkDownloadStore` for persistence; WorkManager membership is obtained through WorkManager APIs, not through an internal module graph.

**Section sources**
- [CalibreWebSession.kt:20-127](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreWebSession.kt#L20-L127)
- [KoboSyncRepository.kt:60-200](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/KoboSyncRepository.kt#L60-L200)

## Performance Considerations

The most significant cost factors are catalog paging, bulk download I/O, and JSON parsing during sync.

Catalog walking emits pages incrementally, so memory grows with the number of buffered results rather than the entire library. A loop guard prevents infinite iteration when a buggy feed points back at itself. Search is executed once and is not paginated; very large result sets depend on the server’s single-page contract.

Download estimation deliberately clips individual sizes to a four-gigabyte ceiling, sorts only plausible values, and saturates summation past `Long.MAX_VALUE`. This keeps hostile or mangled catalog entries from corrupting the median or producing a negative-size verdict.

Sync parsing throws on unreadable JSON instead of treating it as an empty feed. That decision protects the one-way sync token from being committed after losing unread records; a caller must recover and try again rather than accept silent data loss.

Position updates send all required Kobo payload keys even when null, avoiding a `400` caused by missing keys. Percentages are computed once and clamped, so the network envelope stays small and predictable.

Bulk teardown chunks SQL lookups to about 500 URLs. SQLite before API 31 refuses queries bound with more than 999 variables, so a larger batch must be split into multiple statements. Chunking reduces contention, and the member list is captured before cancellation because WorkManager rows disappear after the tag is cleared.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide

| Symptom | Likely cause | Where to look | Resolution |
|---|---|---|---|
| Capability detection fails immediately | No OPDS route, or non-Atom response | `/opds` probe in setup | Confirm the server exposes `/opds`, the base URL retains proxy paths, and HTTP versus HTTPS matches the listener |
| “Unable to reach the server” | Firewall, TLS problem, or DNS failure | Unreachable probe in `probeCatalog` | Verify networking, certificate chain, and proxy binding; retry over HTTP only when explicitly allowed |
| Bad credentials after correct username | Non-basic credential kind, or Basic-auth disabled on the server | Credential kind check and `/opds` `401` | Add `RemoteCredentials.Basic`; ensure the server requires or supports Basic authentication |
| Catalog loads but download never starts | Account lacks Allow Downloads | Download-right probe | Change the calibre-web user’s permissions, or proceed knowing `canDownload` is false |
| Malformed catalog | Response is login HTML, gzip text, or non-Atom markup | `fetchPage` SAX exception handling | Open the configured base URL in a browser; confirm authentication is cached or re-entered |
| Infinite catalog refresh | A `next` link points back at an earlier page | Loop detector in `allBooks` | Treat as incomplete; fix the server index or ignore the repeating page |
| Login succeeds but actions behave unauthenticated | Refused login rendered as 200 | `isLoginPage` check | Retry with different credentials or clear cached cookies |
| Delete claims “deleted” without removing the book | Stale session caused the login page to be returned as 200 | `CalibreDeleteClient` body inspection | Rely on the refusal branch; ensure a fresh login is used |
| Kobo sync reports a temporary failure on every attempt | Sync token expired or path mismatch | `/v1/library/{uuid}/state` response handling | Re-run setup to obtain a fresh token; check `/kobo/{token}` is reachable |
| Progress differs between devices but never reconciles | Both sides moved after the same background run | Preserved conflict reporting | Use `preservedConflict` or preview, then choose `takeRemotePosition` |
| Partial bulk download leaves several books stuck | Process death or disk full before completion | Cleanup worker run | Allow retry; the worker is enqueued uniquely per batch and retries on failure |
| Offline bulk download stalls | Device considers storage full | `SpaceVerdict.WILL_NOT_FIT` and reserve calculation | Free space above the reserve threshold and restart |
| Older book never downloaded | Old row without `downloadHref` or `remoteBookId` | `CalibreFileSource` lookup | Rescan the catalogue so an OPDS acquisition link is recorded |
| Large batch update fails with SQL variable limits | More than 999 URLs in one bind | Cleanup chunking constant | Reduce affected rows per transaction; current chunking is well below the bound |

**Section sources**
- [CalibreSetupClient.kt:76-198](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreSetupClient.kt#L76-L198)
- [CalibreCatalogClient.kt:70-102](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreCatalogClient.kt#L70-L102)
- [CalibreDeleteClient.kt:25-82](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreDeleteClient.kt#L25-L82)
- [KoboClient.kt:57-120](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/KoboClient.kt#L57-L120)
- [BulkDownloadCleanupWorker.kt:64-137](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/BulkDownloadCleanupWorker.kt#L64-L137)

## Conclusion

The calibre-web provider integrates three incompatible contracts cleanly: a Basic-auth-scoped OPDS catalog, a Kobo path carrying only percentage positions, and web-form-only administration. Its defensive choices are the distinguishing feature. Login refusal is verified by inspecting the returned page; download rights are proactively distinguished from browsing rights; catalog pagination is guarded against loops; parse failures keep failures typed; bulk pricing guards against unrealistic sizes; and sync-token commitment wraps both store writes and token advancement in the supplied transaction callback.

The trade-offs are also explicit. Upload is omitted because automating a CSRF-bound UI form would broaden the surface and introduce fragile assumptions. Kobo sync sends only percentages, which is sufficient for reopening a book at the right place but insufficient for exact anchor synchronization. The Kobo token is provisioned through the browser login path because that is currently the only published route.

For operators, the practical requirements are an accessible `/opds` route, a user account with basic authentication, optional download permission, a readable profile page, and a working `/kobo_auth/generate_auth_token/{userId}` route. For readers, connection problems map cleanly to unreachable networks, wrong servers, rejected credentials, malformed feeds, and expired sync tokens; partial downloads are restored by a durable cleanup worker rather than left orphaned by WorkManager.

[No sources needed since this section summarizes without analyzing specific files]