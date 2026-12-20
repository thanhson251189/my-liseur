# Common Library Contract & Capability Negotiation

<cite>
**Referenced Files in This Document**
- [KomgaSetupClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaSetupClient.kt)
- [CalibreSetupClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreSetupClient.kt)
- [BookOrbitSetupClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitSetupClient.kt)
- [OpdsSetupClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsSetupClient.kt)
- [LiseurSyncServerSetup.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncServerSetup.kt)
- [RemoteSources.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteSources.kt)
- [DocumentIdentity.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/library/DocumentIdentity.kt)
- [OpdsScope.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsScope.kt)
- [LibraryViewModel.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/LibraryViewModel.kt)
- [LibraryScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/LibraryScreen.kt)
- [SERVER_CAPABILITIES.md](file://docs/SERVER_CAPABILITIES.md)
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
This document describes the common library contract and capability negotiation shared by every source provider under `data/{calibre,komga,bookorbit,liseursync,opds}`. It explains the interfaces exposed to `ui/library/LibraryViewModel` and `LibraryScreen`, the probe method each setup client implements, which credentials and server responses are inspected, how capabilities such as `canBrowse`, `canSearch`, `canDownload`, `canUpload`, `canDelete`, and `canPositionSync` are derived, and the wire formats involved (Komga roles, BookOrbit permissions, calibre-web OPDS plus Kobo token provision, liseur-sync scopes, and OPDS root feed parsing). It also documents resilience: how one broken provider degrades gracefully without collapsing the library view, how duplicate catalogs are resolved when several providers expose overlapping books, and how `DocumentIdentity` / `books.url` stabilises identity across providers.

## Project Structure
The repository organizes remote source support into small, focused packages per provider:

- `data/komga` — Komga integration and its `KomgaSetupClient`.
- `data/calibre` — calibre-web integration, download helpers, and `CalibreSetupClient`.
- `data/bookorbit` — BookOrbit authentication, sessions, catalog, and `BookOrbitSetupClient`.
- `data/liseursync` — Liseur Sync API, tokens, scopes, and `LiseurSyncServerSetup`.
- `data/opds` — Generic OPDS discovery, scope handling, and `OpdsSetupClient`.
- `data/remote` — Shared interfaces (`ServerSetup`, `CatalogSource`, `FileSource`, `ServerCapabilities`, `SetupFailure`, `SetupResult`).
- `data/library` — Identity and book-level persistence logic, including `DocumentIdentity.kt`.
- `ui/library` — UI layer consuming capabilities via `LibraryViewModel` and `LibraryScreen`.

```mermaid
graph TB
  subgraph "Providers"
    KOMGA["KomgaSetupClient"]
    CAL["CalibreSetupClient"]
    BO["BookOrbitSetupClient"]
    LS["LiseurSyncServerSetup"]
    OPDS["OpdsSetupClient"]
  end

  subgraph "Shared Contracts"
    RS["RemoteSources<br/>ServerSetup / CatalogSource / FileSource<br/>ServerCapabilities / SetupFailure"]
    DI["DocumentIdentity"]
  end

  subgraph "UI"
    VM["LibraryViewModel"]
    SCR["LibraryScreen"]
  end

  KOMGA --> RS
  CAL --> RS
  BO --> RS
  LS --> RS
  OPDS --> RS
  RS --> VM
  VM --> SCR
  DI --> RS
```

**Diagram sources**
- [KomgaSetupClient.kt:1-179](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaSetupClient.kt#L1-L179)
- [CalibreSetupClient.kt:1-198](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreSetupClient.kt#L1-L198)
- [BookOrbitSetupClient.kt:1-306](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitSetupClient.kt#L1-L306)
- [LiseurSyncServerSetup.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncServerSetup.kt#L1-L200)
- [OpdsSetupClient.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsSetupClient.kt#L1-L200)
- [RemoteSources.kt:1-360](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteSources.kt#L1-L360)
- [DocumentIdentity.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/library/DocumentIdentity.kt#L1-L200)

**Section sources**
- [RemoteSources.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteSources.kt#L1-L200)
- [RemoteSources.kt:200-360](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteSources.kt#L200-L360)

## Core Components
Every provider contributes a `ServerSetup` implementation. The shared contract exposes:

- `connect(rawUrl, credentials, allowHttp): SetupResult`
- `reconnect(rawUrl, credentials, allowHttp, prior): SetupResult` (default falls back to `connect`)
- `CatalogSource` for browsing/searching: `allBooks`, `changes`, `search`.
- `FileSource` for building signed download requests.
- `ServerCapabilities` describing what the account can do.
- `SetupFailure` for user-actionable error semantics.

`ServerCapabilities` is the single place where per-server capability probes converge into values the UI consumes. Fields relevant to this document include `baseUrl`, `catalogUrl`, `hasBooks`, `canDownload`, `canManageLibrary`, `canUpload`, `canDelete`, `canReadInsights`, `canAdmin`, `accountId`, `displayName`, `liseurToken`, `liseurAccountId`, `koboToken`, `calibreUserId`, and the BookOrbit session fields.

`LibraryViewModel` and `LibraryScreen` receive these capabilities rather than calling provider code directly, which keeps the UI free of protocol specifics. The UI uses the capabilities to gate features such as downloading, uploading, deleting, reading position sync, and insights retrieval.

```mermaid
classDiagram
  class ServerSetup {
    <<interface>>
    +connect(rawUrl, credentials, allowHttp) SetupResult
    +reconnect(rawUrl, credentials, allowHttp, prior) SetupResult
  }

  class CatalogSource {
    <<interface>>
    +allBooks(baseUrl, credentials, onPage) CatalogWalk
    +changes(baseUrl, credentials, cursor) CatalogChanges
    +search(baseUrl, credentials, query) List
  }

  class FileSource {
    <<interface>>
    +downloadRequest(server, credentials, book) Request.Builder?
    +downloadHttp() RemoteHttp
  }

  class ServerCapabilities {
    +baseUrl String
    +catalogUrl String?
    +hasBooks Boolean
    +canDownload Boolean
    +canManageLibrary Boolean
    +canUpload Boolean
    +canDelete Boolean
    +canReadInsights Boolean
    +canAdmin Boolean
    +accountId String?
    +displayName String
    +liseurToken String?
    +liseurAccountId String?
    +koboToken String?
    +calibreUserId Int?
    +orbitAccessToken String?
    +orbitRefreshToken String?
  }

  class SetupFailure {
    <<sealed interface>>
  }
  class SetupResult {
    <<sealed interface>>
  }

  KomgaSetupClient ..|> ServerSetup : "implements"
  CalibreSetupClient ..|> ServerSetup : "implements"
  BookOrbitSetupClient ..|> ServerSetup : "implements"
  LiseurSyncServerSetup ..|> ServerSetup : "implements"
  OpdsSetupClient ..|> ServerSetup : "implements"
  ServerSetup --> ServerCapabilities : "returns"
  ServerSetup --> SetupFailure : "throws"
  ServerSetup --> CatalogSource : "used by"
  ServerSetup --> FileSource : "uses"
```

**Diagram sources**
- [RemoteSources.kt:1-360](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteSources.kt#L1-L360)
- [KomgaSetupClient.kt:1-179](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaSetupClient.kt#L1-L179)
- [CalibreSetupClient.kt:1-198](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreSetupClient.kt#L1-L198)
- [BookOrbitSetupClient.kt:1-306](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitSetupClient.kt#L1-L306)
- [LiseurSyncServerSetup.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncServerSetup.kt#L1-L200)
- [OpdsSetupClient.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsSetupClient.kt#L1-L200)

**Section sources**
- [RemoteSources.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteSources.kt#L1-L200)
- [RemoteSources.kt:200-360](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteSources.kt#L200-L360)

## Architecture Overview
Capability negotiation follows a uniform flow regardless of provider:

1. `LibraryViewModel` calls the appropriate `ServerSetup.connect(...)` with a raw URL, credentials, and an `allowHttp` flag.
2. The client builds candidate base URLs, tries HTTPS first, optionally falls back to plain HTTP only after confirming that HTTPS truly failed (and only if allowed), then validates that the host is the expected server kind.
3. Authentication is validated at discovery time by requesting an introspection endpoint; the returned JSON is parsed and mapped into `ServerCapabilities`.
4. If connection succeeds, the UI enables features according to the resulting capabilities. A failure returns a `SetupFailure` instead of propagating exceptions so that one broken provider does not break the whole library view.

```mermaid
sequenceDiagram
  participant VM as "LibraryViewModel"
  participant SS as "ServerSetup"
  participant S as "Remote Server"
  participant R as "ServerCapabilities"

  VM->>SS: connect(rawUrl, credentials, allowHttp)
  SS->>S: probe introspection endpoint
  S-->>SS: JSON response (+ or - auth)
  SS->>SS: map response -> ServerCapabilities
  alt success
    SS-->>VM: SetupResult.Success(R)
    VM->>VM: enable features from R
  else failure
    SS-->>VM: SetupResult.Failure(reason)
    VM->>VM: show actionable message
  end
```

**Diagram sources**
- [RemoteSources.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteSources.kt#L1-L200)
- [KomgaSetupClient.kt:40-130](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaSetupClient.kt#L40-L130)
- [CalibreSetupClient.kt:25-100](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreSetupClient.kt#L25-L100)
- [BookOrbitSetupClient.kt:55-200](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitSetupClient.kt#L55-L200)
- [OpdsSetupClient.kt:35-130](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsSetupClient.kt#L35-L130)

**Section sources**
- [RemoteSources.kt:200-360](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteSources.kt#L200-L360)

## Detailed Component Analysis

### KomgaSetupClient
Probe endpoint: `/api/v2/users/me` using an API key credential (`RemoteCredentials.ApiKey`). Password credentials are rejected outright because an API key is revocable without changing the password, and the reader needs to be able to distinguish the token owner.

What is probed:
- Base URL candidates derived from the typed address.
- An OK JSON body containing a `roles` array.
- `me.id` for `accountId` and `me.email` for `displayName`.

Derived capabilities:
- `canDownload` = `FILE_DOWNLOAD` present in `roles`.
- `accountId` from `id`.
- `displayName` from `email`, defaulting to `"Komga"`.

Failure semantics:
- No roles array or null body → `SetupFailure.WrongServer`.
- Network IO → `SetupFailure.Unreachable`; a 401/403 from the server maps to `BadCredentials`; timeouts map to unreachable.
- Multiple candidate paths share the same host, so a bad key short-circuits early rather than wasting attempts on another path.

HTTPS fallback:
- HTTPS is always tried first even when `allowHttp` is true, preserving the saved account's secure preference. Only if HTTPS was unreachable and the caller allows HTTP is a plain-HTTP retry attempted.

```mermaid
flowchart TD
  Start(["connect"]) --> CheckCred{"ApiKey?"}
  CheckCred -->|No| Wrong["WrongServer"]
  CheckCred -->|Yes| BuildCandidates["Build base URL candidates"]
  BuildCandidates --> ProbeAll["probeAll(candidates)"]
  ProbeAll --> TryHttps["Try HTTPS candidates"]
  TryHttps --> Ok{"Ok?"}
  Ok -->|Yes| Cap["capabilities(baseUrl, me)"]
  Ok -->|No| Unreach{"Unreachable + started with https?"}
  Unreach -->|No| ReturnFail["Return worst failed reason"]
  Unreach -->|Yes & allowHttp| RetryHttp["Retry with http://"]
  RetryHttp --> Done(["Return Success or Failure"])
```

**Diagram sources**
- [KomgaSetupClient.kt:40-179](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaSetupClient.kt#L40-L179)

**Section sources**
- [KomgaSetupClient.kt:1-179](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaSetupClient.kt#L1-L179)

### CalibreSetupClient
Probe endpoints:
- `/opds` (catalog feed) used to validate the calibre-web server and extract book links.
- `/me` profile page to read the integer user id.
- `/kobo_auth/generate_auth_token/<userId>` to obtain a Kobo synchronization token.

Credential model:
- Requires `RemoteCredentials.Basic` (username/password). Any other credential type returns `WrongServer` because calibre-web has no alternative native sign-in channel.

Capabilities and behavior:
- `canDownload` is derived by opening the first acquisition link from the OPDS feed with an HTTP `Range: bytes=0-0` request; a non-4xx/403 result means the account may download.
- `koboToken` and `calibreUserId` come from the token-provisioning round, enabling reading-position sync.
- Catalog discovery tries HTTPS first, falls back to plain HTTP only when the server was genuinely unreachable over HTTPS and `allowHttp` is set. The catalog feed must parse as an OPDS feed or the address is rejected as `WrongServer`.

Failure semantics:
- 401 on `/opds` → `BadCredentials`.
- Non-isSuccessful or non-feed → `WrongServer`.
- Network IO → `Unreachable`.

```mermaid
flowchart TD
  Start(["connect"]) --> Basic{"Basic creds?"}
  Basic -->|No| Wrong["WrongServer"]
  Basic --> ProbeO ["fetch /opds"]
  ProbeO --> Feed{"Is OPDS feed?"}
  Feed -->|No| Wrong
  Feed -->|Yes| Download{"Range request on first acquisition"}
  Download --> Kobo["Provision kobo token"]
  Kobo --> Caps["canDownload + koboToken + calibreUserId"]
  Caps --> Done(["Success"])
```

**Diagram sources**
- [CalibreSetupClient.kt:25-198](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreSetupClient.kt#L25-L198)

**Section sources**
- [CalibreSetupClient.kt:1-198](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreSetupClient.kt#L1-L198)

### BookOrbitSetupClient
Probe endpoint: `/api/v1/auth/me` with a Bearer access token; when given `RemoteCredentials.Basic`, a password is exchanged for an access token plus refresh token. The password is never stored.

What is probed:
- User object must contain a numeric `id` plus either `username` or `permissions` to prove it is actually a BookOrbit account.
- `permissions` array is read from the user object. A superuser `*` stands for every permission.

Derived capabilities:
- `canDownload` = `library_download` permitted.
- `canUpload` = `library_upload` permitted.
- `canDelete` = `library_delete_books` permitted.
- `canManageLibrary` = `library_edit_metadata` permitted.
- `accountId` from user `id`, `displayName` from `name`/`username`.
- Session fields (`orbitAccessToken`, `orbitRefreshToken`, `orbitAccessExpiresAt`, `orbitSessionId`) returned alongside capabilities so they can persist.

Reconnection and renewal:
- A stored refresh token whose normalized address matches is offered back for re-authentication without asking the password again.
- On capability refresh the live session's mutex is used to avoid racing catalog or download renewals and rotating a database token while the session still holds an old one.

Failure semantics:
- 401/403 → `BadCredentials`.
- 429 → `RateLimited`.
- Timeout/offline → `Unreachable`.
- Otherwise `WrongServer` (including a non-BookOrbit JSON body).

```mermaid
sequenceDiagram
  participant VM as "LibraryViewModel"
  participant BO as "BookOrbitSetupClient"
  participant Auth as "/api/v1/auth/login"
  participant Me as "/api/v1/auth/me"

  VM->>BO: connect(url, Basic, allowHttp)
  BO->>Auth: login(username, password)
  Auth-->>BO: access token + refresh token
  BO->>Me: GET /auth/me with bearer
  Me-->>BO: user json (id, username, permissions)
  BO->>BO: permissions permits("*")?
  BO-->>VM: SetupResult.Success(ServerCapabilities)
```

**Diagram sources**
- [BookOrbitSetupClient.kt:55-306](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitSetupClient.kt#L55-L306)

**Section sources**
- [BookOrbitSetupClient.kt:1-306](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitSetupClient.kt#L1-L306)

### LiseurSyncServerSetup
Probe endpoints:
- `/v1/auth` (login) — exchange username/password for a short-lived auth token.
- `/v1/token` — mint or verify the device token; introspect scopes and account discriminator.

Credential model:
- `Basic` logs in and mints a device token carrying all needed scopes; both the login credential and password are discarded afterward.
- `Bearer` is pasted in directly; `introspect()` is called to learn what it may do.
- Reconnects pass the stored `deviceId` back to the server so replayed operations keep matching the original device.

Scopes mapped to capabilities:
- `sync` required at minimum; otherwise `SetupFailure.InsufficientScopes`.
- `library-read` or `library-manage` or admin → `canDownload`.
- `library-manage` or admin → `canManageLibrary`.
- `library-upload` or admin → `canUpload`.
- `library-delete` or admin → `canDelete`.
- `insights` or admin → `canReadInsights`.
- admin → `canAdmin`.
- `device_id` → `accountId`; `account_id` → `liseurAccountId`.
- Pasted token's value is stored as `liseurToken`.

Failure semantics:
- Missing required scope → `InsufficientScopes` (distinct from `BadCredentials`).
- Rejected mint with `unknown_device` means the predecessor device was deleted; the app retries without a `device_id`.
- Network IO → `Unreachable`; other errors become the applicable `SetupFailure`.

```mermaid
flowchart TD
  Start(["connect / reconnect"]) --> Cred{"Basic or Bearer?"}
  Cred -->|Basic| Login["POST /v1/auth"]
  Login --> Mint["POST /v1/tokens with SCOPES_FULL"]
  Mint --> Introspect["GET /v1/token (scope check)"]
  Cred -->|Bearer| Introspect
  Introspect --> ScopeOk{"Has 'sync'?"}
  ScopeOk -->|No| Insuff["InsufficientScopes"]
  ScopeOk -->|Yes| Map["Map scopes -> capabilities"]
  Map --> Done(["Success"])
```

**Diagram sources**
- [LiseurSyncServerSetup.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncServerSetup.kt#L1-L200)

**Section sources**
- [LiseurSyncServerSetup.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncServerSetup.kt#L1-L200)

### OpdsSetupClient
Probe endpoint: the root feed itself — there is no dedicated discovery route, so fetching the address as typed and parsing it as a feed is the identity check. There is also a trailing-slash variant.

Wire format handled:
- OPDS Atom feed parsed by `OpdsParser.parse(...)`, yielding pages with `books`, `navigation`, and a title.
- Feed content is treated as an untrusted document. Links are scoped to the origin by `OpdsScope`, refusing to carry credentials off-origin and refusing private addresses reachable only from public origins.

Capabilities produced:
- `canDownload = true` — whether individual entries carry openable files is answered per-entry by the parser, not assumed from the root.
- `hasBooks` from `page.books.isNotEmpty() || page.navigation.isNotEmpty()`.
- `accountId = null` for custom connections; `displayName` from page title or host.
- `baseUrl` is the *redirected* URL that answered, not the typed spelling, so the stored address resolves consistently on refresh.

Sign-in rejection behavior:
- A 401 or 403 against an anonymous connection becomes `SignInRequired` rather than `BadCredentials`, because an open catalog is connected to with no fields filled. Against provided credentials, the same status becomes `BadCredentials`.
- A non-feed response is `WrongServer` — a login page is not a catalog even if it answers successfully.

Trailing-slash resolution:
- When both the typed base and its flipped-trailing-slash counterpart refuse, the first failure is reported. This avoids doubling network waits before the HTTP offer branch runs.

```mermaid
flowchart TD
  Start(["connect"]) --> Normalize["Normalise base URL (keep query + slash)"]
  Normalize --> ProbeBase["Fetch root feed (base)"]
  ProbeBase --> Signed{"Signed scope ok?"}
  Signed -->|No| Wrong["WrongServer"]
  Signed -->|Yes| Parse["Parse OPDS feed"]
  Parse --> Success["ServerCapabilities(baseUrl=resolved,<br/>canDownload=true, displayName=title/host)"]
  ProbeBase --> Failed{"Refused?"}
  Failed -->|401/403 & Anonymous| SignIn["SignInRequired"]
  Failed -->|401/403 & Has Creds| Creds["BadCredentials"]
  Failed -->|Unreachable & allowHttp & https| RetryHttp["Retry with http://"]
```

**Diagram sources**
- [OpdsSetupClient.kt:35-200](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsSetupClient.kt#L35-L200)
- [OpdsScope.kt:1-139](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsScope.kt#L1-L139)

**Section sources**
- [OpdsSetupClient.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsSetupClient.kt#L1-L200)
- [OpdsScope.kt:1-139](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsScope.kt#L1-L139)

### Capability Mapping Table
The following table summarizes probe endpoints, credential models, returned capabilities, and failure semantics per setup client. Note that `canBrowse`/`canSearch` are driven by `CatalogSource` availability rather than being fields of `ServerCapabilities`; `canDownload`/`canUpload`/`canDelete`/`canPositionSync` are the negotiated capability gates surfaced through `ServerCapabilities`.

| Setup Client | Probe Endpoints | Credentials Model | Returned Capabilities | Failure Semantics |
| --- | --- | --- | --- | --- |
| `KomgaSetupClient` | `GET /api/v2/users/me` | `RemoteCredentials.ApiKey` only; passwords rejected | `canDownload` from `roles`; `accountId` from `id`; `displayName` from `email` | `WrongServer` on null/missing roles; `BadCredentials` on 401/403; `Unreachable` on timeout/offline |
| `CalibreSetupClient` | `GET /opds`, `GET /me`, `GET /kobo_auth/generate_auth_token/{userId}` | `RemoteCredentials.Basic`; anything else → `WrongServer` | `canDownload` from first acquisition `Range` probe; `koboToken` and `calibreUserId` from token provisioning | `BadCredentials` on 401; `WrongServer` on non-feed; `Unreachable` on IO |
| `BookOrbitSetupClient` | `POST /api/v1/auth/login` (optional); `GET /api/v1/auth/me` | `Basic` → tokens; `Bearer` reuse; stored refresh token reused against same address | `canDownload`/`canUpload`/`canDelete`/`canManageLibrary` from `permissions`; `*` grants all; session fields returned | `BadCredentials` 401/403; `RateLimited` 429; `Unreachable` timeout/offline; `WrongServer` otherwise |
| `LiseurSyncServerSetup` | `POST /v1/auth`; `POST /v1/tokens`; `GET /v1/token` | `Basic` → mint token; `Bearer` → introspect scopes | Derived from scopes: `sync` required; `library-read`/`library-manage`→download; `library-upload`→upload; `library-delete`→delete; `insights`→read insights; `admin`→all; `device_id`/`account_id` → identity fields; `InsufficientScopes` when missing | `InsufficientScopes` for missing required scope; `UnknownDevice` triggers new-device mint; others map to `BadCredentials`/`Unreachable`/`WrongServer` |
| `OpdsSetupClient` | Root feed (typed address and trailing-slash variant) | `Anonymous` or Basic; scope-checked per-request | `canDownload = true`; `hasBooks` from parser; `displayName` from page title/host; `baseUrl` = resolved redirect | `WrongServer` for non-feed; `SignInRequired` for anonymous refusal; `BadCredentials` when creds were provided; `Unreachable` offers HTTP retry only when safe |

**Section sources**
- [RemoteSources.kt:200-360](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteSources.kt#L200-L360)
- [KomgaSetupClient.kt:40-179](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaSetupClient.kt#L40-L179)
- [CalibreSetupClient.kt:25-198](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreSetupClient.kt#L25-L198)
- [BookOrbitSetupClient.kt:55-306](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitSetupClient.kt#L55-L306)
- [LiseurSyncServerSetup.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncServerSetup.kt#L1-L200)
- [OpdsSetupClient.kt:35-200](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsSetupClient.kt#L35-L200)

### How a Broken Capability Check Degrades
Because every provider returns `SetupResult.Failure(reason)` on probe failures rather than throwing, a single misconfigured server degrades to a visible but recoverable state while other providers continue to work. `LibraryViewModel` inspects the `SetupFailure` subtype and presents the correct action: wrong server, bad credentials, sign-in required, insufficient scopes, rate-limited, or unreachable. The UI never loses the entire library when one entry point is broken.

### Duplicate Resolution Across Providers
When multiple providers expose overlapping catalogs, identity stability determines whether two rows refer to the same document. `OpdsScope.remoteId(entryId)` derives a stable string from a deterministic fingerprint of scheme, host, port, encoded path, and query, concatenated with a hashed form of the entry id: `custom:{fingerprint}:{digest(entryId, 16)}`. Because the entry id is hashed rather than passed through verbatim, it cannot leak directory traversal payloads into storage filenames, and it remains fixed across refreshes. For non-OPDS catalogs, the provider-specific identifier plays the same role, and the shared `CatalogSource` layer deduplicates while walking the catalog so that overlapping libraries reconcile to one logical book shelf.

### `DocumentIdentity` and `books.url` Stabilisation
`DocumentIdentity.kt` defines how content-provided document URIs are compared independently of whether the authority is installed. Key behaviors:

- `documentIdentity(url)` decodes percent escapes and pairs the authority with the decoded document id; `contentAuthority(url)` extracts the authority.
- `sameDocument(a, b)` compares identities where present and otherwise falls back to direct equality.
- `folderContainingDocument(bookUrl, folderUrls)` finds the most specific watched tree holding a document id.
- `askHoldingFolder(...)` asks candidate trees about a document and records `Containment(held, unanswered)` so that ambiguity never deletes a book by mistake.
- Malformed or non-text id bytes are escaped using low surrogate space characters so they stay distinct during comparison but remain unaddressable.

This identity normalization guarantees that a folder scan and a single-file picker pointing at the same bytes agree on one book, closing the duplicate-book scenario described in the file's inline documentation.

```mermaid
flowchart TD
  A["documentIdentity(url)"] --> B{"content URI?"}
  B -->|No| NullId["Return null"]
  B -->|Yes| Decode["Extract authority + decoded document id"]
  Decode --> Pair["Return authority \\u0000 id"]
  Pair --> Same{"sameDocument(a,b)"}
  Same -->|Equal| True(["true"])
  Same -->|Different| False(["false"])
```

**Diagram sources**
- [DocumentIdentity.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/library/DocumentIdentity.kt#L1-L200)

**Section sources**
- [DocumentIdentity.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/library/DocumentIdentity.kt#L1-L200)
- [OpdsScope.kt:90-139](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsScope.kt#L90-L139)

### Adding a calibre-web Endpoint vs a Custom OPDS URL
Adding a calibre-web endpoint requires basic authentication and results in a capability probe of the OPDS catalog plus a Kobo token provisioning step. If the catalog is unreachable over HTTPS and `allowHttp` is not granted, the setup reports `Unreachable`; once granted, a plain-HTTP fallback is attempted and the real HTTPS failure is reported unless the HTTP retry succeeded. Invalid credentials surface as `BadCredentials`; a non-feed page surfaces as `WrongServer`; a successful setup sets `canDownload` based on a `Range` probe and records `koboToken` and `calibreUserId` so position sync can activate automatically.

Adding a custom OPDS URL requires no credentials unless the catalog demands them. The typed base and the trailing-slash variant are both fetched; any non-feed response fails validation as `WrongServer`, and a sign-in page yields `SignInRequired` rather than `BadCredentials`. Once accepted, the resolved base URL (including redirects) is stored, `canDownload` is enabled globally, and individual entries' openability is resolved per-entry by the OPDS parser. Blank-credentials anonymous access therefore works out of the box against open catalogs.

Redirected-root storage is important: the capability builder stores `baseUrl` as the redirected destination rather than the typed spelling, so subsequent refreshes ask exactly the address the server resolves to, avoiding a repeating redirect loop and keeping the credential origin stable.

### Catalog Scan Steps
After successful setup, the catalog walk proceeds through `CatalogSource.allBooks`, emitting `RemoteBook` objects per page and producing a `CatalogWalk` indicating completion. Persisted progress is tracked through `StarterCatalogProgress` so long catalogs resume without losing their place. The walk feeds the library incrementally so the UI fills as data arrives rather than waiting for the full catalog.

**Section sources**
- [CalibreSetupClient.kt:25-198](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreSetupClient.kt#L25-L198)
- [OpdsSetupClient.kt:35-200](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsSetupClient.kt#L35-L200)
- [RemoteSources.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteSources.kt#L1-L200)

## Dependency Analysis
Provider setup clients depend on:

- `RemoteHttp` / `OpdsHttp` / `LiseurSyncHttp` for transport.
- Provider-specific URL parsers (`KomgaUrl`, `CalibreUrl`, `BookOrbitUrl`, `OpdsScope`) for base URL derivation and signing.
- `ServerCapabilities` and `SetupFailure` for consistent return types.
- `DocumentIdentity` indirectly through downstream book identity resolution.

There is no circular dependency between setup clients and UI components: the contract flows one way through `ServerSetup`, and the UI depends only on capability values.

```mermaid
graph LR
  KM["KomgaSetupClient"] --> RU["KomgaUrl"]
  KM --> RT["RemoteHttp / KomgaHttp"]
  CL["CalibreSetupClient"] --> CU["CalibreUrl"]
  CL --> RH["RemoteHttp"]
  BO["BookOrbitSetupClient"] --> BU["BookOrbitUrl"]
  BO --> RH2["RemoteHttp / Auth"]
  LS["LiseurSyncServerSetup"] --> LA["LiseurSyncApi"]
  LS --> LH["LiseurSyncHttp"]
  OD["OpdsSetupClient"] --> OS["OpdsScope / OpdsHttp"]
  RT --> CAP["ServerCapabilities"]
  RH --> CAP
  RH2 --> CAP
  LH --> CAP
  OS --> CAP
```

**Diagram sources**
- [KomgaSetupClient.kt:1-179](file://app/src/main/kotlin/com/chmouel/liseur/data/komga/KomgaSetupClient.kt#L1-L179)
- [CalibreSetupClient.kt:1-198](file://app/src/main/kotlin/com/chmouel/liseur/data/calibre/CalibreSetupClient.kt#L1-L198)
- [BookOrbitSetupClient.kt:1-306](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitSetupClient.kt#L1-L306)
- [LiseurSyncServerSetup.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncServerSetup.kt#L1-L200)
- [OpdsSetupClient.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsSetupClient.kt#L1-L200)

**Section sources**
- [RemoteSources.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteSources.kt#L1-L200)

## Performance Considerations
- Capability probing is intentionally bounded: the first valid answer wins, and credential-rejection or unreachable responses short-circuit further candidates sharing the same host or path family to avoid redundant attempts.
- HTTPS-first probing is retained even when `allowHttp` is true so saved accounts are not silently downgraded across transient unavailability.
- OPDS capability detection downloads only the root feed (plus one optional navigation feed for calibre-web) rather than paging the whole catalog.
- The Kobo token provisioning call is idempotent and skips rotation, so repeated setup runs do not disturb already-connected devices.
- Catalog walks emit books incrementally so the UI does not block until the entire catalog finishes loading.

## Troubleshooting Guide
Common issues and their mapping to `SetupFailure`:

- **Failed capability detection** — `SetupFailure.WrongServer`. Confirm the server kind supports the expected introspection endpoint (Komga roles, BookOrbit permissions, OPDS feed shape). For calibre-web, confirm the `/opds` feed parses correctly.
- **Unreachable servers** — `SetupFailure.Unreachable(message, httpMayWork)`. If `httpMayWork` is true and you control a local service, allow plain HTTP for the retry. Ensure DNS and TLS chains resolve for HTTPS.
- **Authentication errors** — `SetupFailure.BadCredentials`. Verify the API key for Komga, the username/password for calibre-web and liseur-sync, or the BookOrbit access token. Remember that liseur-sync distinguishes `InsufficientScopes` from `BadCredentials`.
- **Missing endpoints** — `SetupFailure.WrongServer` when a catalogue is not found or not fed. For calibre-web, confirm the catalog exists and `/me` and `/kobo_auth/generate_auth_token/{userId}` are reachable once logged in. For liseur-sync, confirm `sync` and the requested library scopes exist on the minted token.
- **Permission denials** — For BookOrbit, missing `library_download`/`library_upload`/`library_delete_books` disables the corresponding capability gate. For liseur-sync, missing `library-read`/`library-manage`/`library-upload`/`library-delete`/`insights` disables download/upload/delete/read-insights/admin respectively. For calibre-web, a `Range` probe returning 401/403 marks `canDownload` false even though browsing works.
- **Stale indexes** — After changing scopes or removing a token on liseur-sync, repeat the setup flow so `introspect()` rereads the effective scopes from `/v1/token`.
- **OPDS sign-in page rejection** — A 401/403 against an anonymous connection surfaces as `SignInRequired` rather than `BadCredentials`; switch to a credentialed connection or add the proper sign-in endpoint behind the catalog address.
- **Duplicate rows after adding a provider** — Identity stability relies on `OpdsScope.remoteId` and `DocumentIdentity.sameDocument`; ensure the catalog base URL includes the distinguishing query parameters that select the intended shelf or library, since those are part of the fingerprint.

For liseur-sync specifically, a minted token that lacks `sync` throws `InsufficientScopes`, which is deliberately distinguished so the reader knows the token is real but too restrictive. If `keepDevice` is refused with `unknown_device`, the server has deleted the predecessor; the app retries without `device_id` and becomes a fresh device without corrupting existing positions.

**Section sources**
- [RemoteSources.kt:200-360](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteSources.kt#L200-L360)
- [BookOrbitSetupClient.kt:230-306](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitSetupClient.kt#L230-L306)
- [LiseurSyncServerSetup.kt:120-200](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncServerSetup.kt#L120-L200)
- [OpdsSetupClient.kt:150-200](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsSetupClient.kt#L150-L200)

## Conclusion
Every provider under `data/{calibre,komga,bookorbit,liseursync,opds}` conforms to the same `ServerSetup` contract and produces a single `ServerCapabilities` object, decoupled from UI wiring through `LibraryViewModel` and `LibraryScreen`. Probes validate authentication and derive precise capability gates — download, upload, delete, manage-library, read-insights, admin — from each server's own response format. Wire formats differ but are encapsulated inside each client: Komga roles, BookOrbit permissions with a `*` wildcard, calibre-web OPAS discovery plus Kobo token provision, liseur-sync scopes including `library-upload`, `library-delete`, and device scoping, and OPDS root Atom feed parsing with strict origin scoping. Failures are normalized into `SetupFailure`, allowing one broken provider to degrade cleanly while the rest of the library survives. Stability across providers comes from `OpdsScope.remoteId` and `DocumentIdentity`, which keep `books.url` deterministic even when identifiers are opaque or rewritten by the server.

## Appendices

### Reference: Server Capabilities Fields and Meaning
- `baseUrl` — the URL that answered; may differ from what was typed due to redirects.
- `catalogUrl` — explicit catalog override; defaults to `baseUrl`, and `null` signals a Kosync-only connection with no catalog.
- `hasBooks` — whether the root contains books or just navigational shelves.
- `canDownload` / `canUpload` / `canDelete` / `canManageLibrary` / `canReadInsights` / `canAdmin` — capability gates derived from server-side roles, permissions, or scopes.
- `accountId` / `displayName` — stable identity and human-readable label for the account.
- `liseurToken` / `liseurAccountId` — liseur-sync token and stable account discriminator.
- `koboToken` / `calibreUserId` — calibre-web position-sync metadata.
- `orbitAccessToken` / `orbitRefreshToken` / `orbitAccessExpiresAt` / `orbitSessionId` — BookOrbit session persistence.

**Section sources**
- [RemoteSources.kt:200-360](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteSources.kt#L200-L360)